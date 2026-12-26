package li.gkd.app

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Application
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process.killProcess
import android.os.Process.myPid
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.crash.CrashMetadata
import li.gkd.app.crash.CrashRecorder
import li.gkd.app.crash.CrashRestartGuard
import li.gkd.app.crash.FileCrashStorage
import li.gkd.app.data.AndroidLogMetadata
import li.gkd.app.data.appinfo.PackageAppCatalog
import li.gkd.app.logging.LogUtils
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.matching.input.initMatchingRuleObservers
import li.gkd.app.matching.input.initScreenEvents
import li.gkd.app.notif.NotificationChannels
import li.gkd.app.platform.lifecycle.MainActivityVisibility
import li.gkd.app.platform.lifecycle.RuntimeStateSynchronizer
import li.gkd.app.platform.overlay.KeepAliveOverlayCoordinator
import li.gkd.app.priv.PrivilegeOwnerLifecycle
import li.gkd.app.priv.gkdPrivilegeUiConfig
import li.gkd.app.priv.initPrivilege
import li.gkd.app.priv.requestPrivilegeRecovery
import li.gkd.app.service.A11yService
import li.gkd.app.service.clearDebugSubscription
import li.gkd.app.settings.syncSystemLanguage
import li.gkd.app.subscription.EmbeddedSubscriptions
import li.gkd.app.subscription.SubscriptionDefaults
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.VendorSplashRules
import li.gkd.app.matching.input.topTaskAppId
import li.gkd.app.upload.FeedbackLogs
import li.gkd.app.upload.FeedbackReport
import li.gkd.app.util.AndroidStorage
import li.gkd.app.util.AndroidTarget
import li.gkd.app.util.AndroidToastUtils
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.launchLogged
import li.gkd.db.Db
import li.gkd.db.initialize
import org.lsposed.hiddenapibypass.HiddenApiBypass
import priv.kit.ui.PrivilegeUi

val appScope by lazy { MainScope() }

private lateinit var innerApp: App
val app: App
    get() = innerApp

// https://github.com/android-cs/16/blob/main/packages/SettingsLib/src/com/android/settingslib/accessibility/AccessibilityUtils.java#L41
private const val ENABLED_ACCESSIBILITY_SERVICES_SEPARATOR = ':'

class App : Application() {
    companion object {
        const val START_WAIT_TIME = 3000L
    }

    init {
        innerApp = this
    }

    val applicationInfoWithMetadata: ApplicationInfo by lazy {
        packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
    }

    val notificationSmallIcon: Int by lazy {
        getMetaInt("notificationSmallIcon")
    }

    val splashScreenLightTheme: Int by lazy {
        getMetaInt("splashScreenLightTheme")
    }

    val splashScreenNightTheme: Int by lazy {
        getMetaInt("splashScreenNightTheme")
    }

    fun getMetaString(key: String): String {
        return applicationInfoWithMetadata.metaData?.getString(key)
            ?: error("Missing meta-data: $key")
    }

    fun getMetaInt(key: String): Int {
        val resourceId = applicationInfoWithMetadata.metaData?.getInt(key) ?: 0
        check(resourceId != 0) { "Missing resource meta-data: $key" }
        return resourceId
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        installCrashHandler()
        if (AndroidTarget.P) {
            HiddenApiBypass.addHiddenApiExemptions("L")
        }
    }

    fun registerObserver(
        uri: Uri,
        observer: ContentObserver,
    ) {
        contentResolver.registerContentObserver(uri, false, observer)
    }

    fun unregisterObserver(observer: ContentObserver) {
        contentResolver.unregisterContentObserver(observer)
    }

    fun getSecureString(name: String): String? = Settings.Secure.getString(contentResolver, name)

    fun putSecureString(name: String, value: String?): Boolean {
        return Settings.Secure.putString(contentResolver, name, value)
    }

    fun putSecureInt(name: String, value: Int): Boolean {
        return Settings.Secure.putInt(contentResolver, name, value)
    }

    fun getSecureA11yServices(): MutableSet<ComponentName> {
        val value = getSecureString(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        if (value.isNullOrEmpty()) return mutableSetOf()
        return value
            .split(
                ENABLED_ACCESSIBILITY_SERVICES_SEPARATOR,
            )
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .toHashSet()
    }

    fun putSecureA11yServices(services: Set<ComponentName>): Boolean =
        putSecureString(
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            services.joinToString(ENABLED_ACCESSIBILITY_SERVICES_SEPARATOR.toString()) {
                it.flattenToShortString()
            },
        )

    fun resolveAppId(intent: Intent): String? {
        return intent.resolveActivity(packageManager)?.packageName
    }

    fun getPkgInfo(appId: String): PackageInfo? =
        try {
            packageManager.getPackageInfo(appId, PackageAppCatalog.packageFlags)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    fun resolveAppId(action: String, category: String? = null): String? {
        val intent = Intent(action)
        if (category != null) {
            intent.addCategory(category)
        }
        return resolveAppId(intent)
    }

    fun startLaunchActivity() {
        val intent = packageManager.getLaunchIntentForPackage(META.appId)!!
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TASK,
        )
        startActivity(intent)
    }

    fun checkGrantedPermission(permission: String) =
        ContextCompat.checkSelfPermission(
            this,
            permission,
        ) == PackageManager.PERMISSION_GRANTED

    val startTime = System.currentTimeMillis()
    var justStarted: Boolean = true
        get() {
            if (field) {
                field = System.currentTimeMillis() - startTime < START_WAIT_TIME
            }
            return field
        }

    val activityManager by lazy { app.getSystemService(ACTIVITY_SERVICE) as ActivityManager }
    val appOpsManager by lazy { app.getSystemService(APP_OPS_SERVICE) as AppOpsManager }
    val inputMethodManager by lazy {
        app.getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
    }
    val inputManager by lazy { app.getSystemService(INPUT_SERVICE) as InputManager }
    val mediaProjectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }
    val windowManager by lazy { app.getSystemService(WINDOW_SERVICE) as WindowManager }
    val displayManager by lazy { app.getSystemService(DISPLAY_SERVICE) as DisplayManager }
    val keyguardManager by lazy { app.getSystemService(KEYGUARD_SERVICE) as KeyguardManager }
    val clipboardManager by lazy { app.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager }
    val powerManager by lazy { getSystemService(POWER_SERVICE) as PowerManager }
    val a11yManager by lazy { getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager }
    val launcherApps by lazy { getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps }

    val compatDisplay: Display
        get() =
            if (AndroidTarget.R) {
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            } else {
                @Suppress("DEPRECATION") windowManager.defaultDisplay
            }

    override fun onCreate() {
        super.onCreate()
        AndroidStorage.initialize()
        syncSystemLanguage()
        AndroidToastUtils.init()
        Db.initialize(this, AndroidStorage.storage.database.absolutePath)
        AppInfoRepository.initialize()
        LogUtils.i()
        initializeRuntimeComponents()
    }

    private fun installCrashHandler() {
        val recorder =
            CrashRecorder(
                CrashMetadata(
                    AndroidLogMetadata.deviceDescription,
                    Build.VERSION.SDK_INT,
                    Build.VERSION.RELEASE,
                    META.versionCode,
                    META.versionName,
                ),
            ) { record ->
                // Do not depend on storage migration or application initialization here.
                listOf<() -> java.io.File?>(
                        { filesDir.resolve("crash") },
                        { filesDir.resolve("crash/temp") },
                        { getExternalFilesDir(null)?.resolve("crash-export") },
                    )
                    .forEach { directory ->
                        try {
                            directory()?.let { FileCrashStorage.save(record, it) }
                        } catch (failure: Exception) {
                            Log.e("SkipGuard", "Cannot save crash report", failure)
                        }
                    }
            }
        val restartGuard = CrashRestartGuard(filesDir.resolve("crash-restart-history"))
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            recorder.record(t, e)
            val allowRestart =
                try {
                    restartGuard.recordCrash(System.currentTimeMillis())
                } catch (failure: Exception) {
                    Log.e(
                        "SkipGuard",
                        "Cannot persist crash restart history; automatic restart disabled",
                        failure,
                    )
                    false
                }
            if (!allowRestart) {
                PrivilegeOwnerLifecycle.blockCrashRestart()
                Log.e("SkipGuard", "Automatic restart disabled for this crash")
            }
            ToastUtils.show(e.message ?: e.toString())
            LogUtils.e("UncaughtExceptionHandler", t, e)
            appScope.launchLogged(Dispatchers.IO) {
                try {
                    // v8.0.9：去掉崩溃自愈处理器的 delay(1500ms) 冻帧展示
                    // （v8.0.7 GKD 内核重构继承的时序）——异常捕获后立即走重启
                    // 流程。根因：崩溃 Activity 最后一帧冻屏 1.5 秒后才以
                    // CLEAR_TASK 新任务窗口切入，旧帧与新窗口叠加 → 崩溃后
                    // 「残影/叠帧」。崩溃报告落盘（recorder.record）与重启闸
                    // （CrashRestartGuard 60 秒 3 次上限）均在进入协程前已同步
                    // 完成，无等待日志落盘的需求；文件日志由 finally 里的
                    // LogUtils.close() 同步落盘后才 killProcess，时序不变
                    if (allowRestart && MainActivityVisibility.isVisible) {
                        startLaunchActivity()
                        PrivilegeOwnerLifecycle.prepareAppRestart()
                    }
                } finally {
                    try {
                        withContext(NonCancellable + Dispatchers.IO) { LogUtils.close() }
                    } finally {
                        killProcess(myPid())
                    }
                }
            }
        }
    }

    private fun initializeRuntimeComponents() {
        KeepAliveOverlayCoordinator.initialize()
        NotificationChannels.initialize()
        PackageAppCatalog.initialize()
        initMatchingRuleObservers()
        // v2.1.37：规则状态自愈哨兵（v35/v36 双召回终局）——设置归一 +
        // 零规则态自动重建（订阅解析失败/行丢失/内容空壳 → refresh 远程
        // 重建；纯用户开关面只告警不越权）。纯观察者，不碰引擎热路径。
        li.gkd.app.matching.RuleStateSelfHeal.start()
        initScreenEvents()
        initPrivilege()
        // v8.0.8：统一反馈报告的平台状态注入（引擎运行态/前台应用，见 FeedbackReport.Hooks）
        FeedbackReport.Hooks.engineRunningProvider = { A11yService.isRunning.value }
        FeedbackReport.Hooks.foregroundAppIdProvider = { topTaskAppId }
        appScope.launchLogged(Dispatchers.IO) {
            PrivilegeUi.prepareExternalShellScript(gkdPrivilegeUiConfig.manualShellScriptPath)
        }
        requestPrivilegeRecovery()
        appScope.launchLogged(Dispatchers.IO) {
            // v2.1.77：内部无障碍组件（触摸优化/伴生）按系统登记对账显隐——
            // 系统无障碍列表只暴露「开屏卫士」一个入口，避免误开「请勿手动开启」条目。
            runCatching { li.gkd.app.service.A11yRecovery.syncInternalComponents() }
            SubscriptionRepository.initialize(
                SubscriptionDefaults.fromResources().copy(
                    embeddedContents = readEmbeddedSubscriptionContents(),
                ),
            )
            clearDebugSubscription()
            // v2.1.1 厂商预装应用官方补充规则：一次性合入本地订阅
            // （12h 反馈 #2105/#2107/#2108/#2020——荣耀三件套/飞鸟听书不在
            // 两枚三方订阅覆盖内；见 VendorSplashRules 头注释）
            mergeVendorSplashRulesOnce()
            // v2.1.47：上游误触组治理自愈（每启动核验——#3075 实锤批次一次性
            // 写入可丢失：订阅删除重置/H5 恢复默认/批次异常路径都会让治理组
            // 覆写行缺失，用户开分类即复活上游误触组（头像启发式/back 键）。
            // 行存在（含显式开启）一概尊重；缺失即按组名锚定重写 off。
            // 见 VendorSplashRules.ensureUpstreamGroupGovernance 头注释。
            runCatching { VendorSplashRules.ensureUpstreamGroupGovernance() }
                .onFailure { LogUtils.e("Upstream group governance ensure failed", it) }
            // v2.1.76：朋友圈规则升级 v16（窗口栈真实树 + 参考实现同款 4 规则 + 本地优先评估），
            // 兼容 v6/v13/v14/v15 存量；用户改动过/手动停用过的组仍尊重不覆盖。
            runCatching { VendorSplashRules.ensureWechatMomentsV16() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "wechat_moments_v16_upgraded",
                            message =
                                "📦 微信朋友圈广告规则已升级至 v16（8.0.81 窗口适配）：" +
                                    "广告标记直点 + 关闭该广告 + 直接关闭 + 关闭原因弹窗；规则优先评估，不再被厂商慢规则拖到过期" +
                                    "——不想跳朋友圈广告可在订阅规则页停用本组",
                        )
                    }
                }
                .onFailure { LogUtils.e("WeChat Moments v16 ensure failed", it) }
            // v2.1.76：微信小程序规则升级 v11（保持 v10 跳过语义，提速：本地优先评估 +
            // 进入容器短窗快扫 + 首击失败 300ms 重试；兼容 v7/v9/v10 存量）。
            runCatching { VendorSplashRules.ensureWechatMiniProgramV11() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "wechat_miniprogram_v11_upgraded",
                            message =
                                "📦 微信小程序广告规则已升级至 v11（提速版）：" +
                                    "保持跳过/关闭广告/X 钮选择器不变，规则优先评估 + 进入小程序短窗快扫 + " +
                                    "首击失败 300ms 重试",
                        )
                    }
                }
                .onFailure { LogUtils.e("WeChat mini-program v11 ensure failed", it) }
            // v2.1.75（#3637）：多订阅微信小程序同名组并发抢点治理。
            runCatching { VendorSplashRules.ensureWechatMiniProgramGovernance() }
                .onFailure { LogUtils.e("WeChat mini-program governance ensure failed", it) }
        }
        appScope.launchLogged(Dispatchers.IO) {
            while (true) {
                delay(30 * 60 * 1000L)
                // 亮屏门（对齐旧版 7.15.14）：息屏/Doze 状态不做自动上传网络请求
                if (!powerManager.isInteractive) continue
                if (FeedbackLogs.canAutoUploadNow && A11yService.isRunning.value) {
                    runCatching { FeedbackLogs.autoUploadOnce() }
                }
            }
        }
        RuntimeStateSynchronizer.requestSync()
    }

    /**
     * v2.1.1 厂商预装应用官方补充规则一次性合入（守卫：vendor_rules prefs
     * merged_v{N} 标记——同批次只跑一次；用户删除后本批次不再回加，
     * VendorSplashRules.RULES_VERSION 抬升才合入新批次）。
     *
     * v2.1.18 批次 v4 起批次语义扩展为「合入 + 治理」双动作：除 APPS_JSON5
     * 合入本地订阅外，同批次执行豆瓣上游坐标组一次性默认停用
     * （disableUpstreamDoubanCoordinateGroup——#2237 误触治理；失败只记
     * 日志不回滚批次标记：667 不在场 = 用户本就没有坐标规则，无需停用）。
     *
     * v2.1.20 批次 v5 增第三动作 upgradeDoubanGroupToV5（#2283 修复）：
     * mergeApp 对同名组一概拒绝，存量 v4 豆瓣组必须走精确替换；上游停用
     * 仅对从未跑过 v4 批次的设备执行（merged_v4 缺失 = 跳版升级/新装），
     * v4 已执行过的设备绝不重写——用户可能已在订阅页手动重开上游组
     * （v2.1.18 日志明确告知可重开），重写即覆盖用户选择。
     *
     * v2.1.20 批次 v6 增第四动作 disableUpstreamWechatMomentsGroup
     * （#2302 误触治理）：上游 667 微信朋友圈组（头像启发式坐标 +
     * 任意页返回链）一次性默认停用 + 官方精准版组（本地订阅，默认关）
     * 同批合入。与豆瓣 v4 同构：失败只记日志不回滚批次标记（667 不在场
     * = 用户本就没有该组，无需停用）；批次 v7+ 绝不重写（尊重订阅页手动重开）。
     */
    private suspend fun mergeVendorSplashRulesOnce() {
        val prefs = getSharedPreferences("vendor_rules", Context.MODE_PRIVATE)
        val guardKey = "merged_v${VendorSplashRules.RULES_VERSION}"
        if (prefs.getBoolean(guardKey, false)) return
        try {
            val outcome = VendorSplashRules.mergeIntoLocalSubscription()
            VendorSplashRules.logOutcome(outcome)
            // v2.1.18 #2237：上游 667 豆瓣开屏坐标点击组默认停用（一次性治理，
            // 与合入同批次守卫；失败不影响批次标记——见函数头注释）。
            // v2.1.20：仅 v4 批次从未执行过的设备需要（merged_v4 缺失）——
            // v2.1.19 设备已在 v4 执行过，重写会覆盖用户「订阅页手动重开」的选择。
            if (!prefs.getBoolean("merged_v4", false)) {
                runCatching { VendorSplashRules.disableUpstreamDoubanCoordinateGroup() }
                    .onFailure { LogUtils.e("Douban upstream coordinate group disable failed", it) }
            }
            // v2.1.20 #2283：存量 v4 豆瓣组精确升级 v5（宽度分档坐标 + 互动
            // 广告标记 + 安全面原样）——用户删除/编辑/停用一概尊重，失败只记
            // 日志不回滚批次标记（用户改动过的设备本就不该自动升级）。
            runCatching { VendorSplashRules.upgradeDoubanGroupToV5() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.DoubanUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "douban_v5_upgraded",
                            message =
                                "📦 豆瓣开屏规则已升级至 v5（#2283 跳不过修复）：新增宽度分档" +
                                    "坐标点击（图标式跳过钮变体，AIsouler 快照校准）与互动广告标记，" +
                                    "安全文本/控件面原样保留——可在订阅页查看或停用",
                        )
                    }
                }
                .onFailure { LogUtils.e("Douban v5 group upgrade failed", it) }
            // v2.1.44 批次 v11（#2921 三重根因根治）：存量 v5 豆瓣组精确升级
            // v6（667 结构化跳过钮合入 + preKeys 坐标级联双梯官方化——上游
            // 级联组停用后 v5 单点失手即全军覆没的根治）。排在 v5 升级之后：
            // 跳版设备（≤v2.1.19 → v2.1.44）同批次先 v4→v5 再 v5→v6 两跳
            // 落位。用户删除/编辑/停用一概尊重，失败只记日志不回滚批次标记。
            runCatching { VendorSplashRules.upgradeDoubanGroupToV6() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.DoubanUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "douban_v6_upgraded",
                            message =
                                "📦 豆瓣开屏规则已升级至 v6（#2921 跳不过根治）：合入 667 结构化" +
                                    "跳过钮 + 坐标级联自愈（首点不中按 0.125/0.135/0.17/0.20 链式补点，" +
                                    "宽屏剔除 0.10 误触档）+ 点击时长加固（≥150ms 防短手势不注册），" +
                                    "安全文本/控件面原样保留——可在订阅页查看或停用",
                        )
                    }
                }
                .onFailure { LogUtils.e("Douban v6 group upgrade failed", it) }
            // v2.1.46 批次 v12（#3018/#2986 盲坐标误触根治）：存量 v6 豆瓣组
            // 精确升级 v7（keys20-24/30-33 坐标级联全量剪除——#3018 实锤同一
            // #2921 设备在 v6 上复发且恶化：级联逐档烧完 25+ 次 clickCenter 全
            // 部落在广告热区，用户被拉起淘宝/京东/网页游戏。盲坐标唯一安全
            // 形态是结构标记门控，纯容器坐标档永久出局）。排在 v6 升级之后：
            // 跳版设备（≤v2.1.19 → v2.1.46）同批次 v4→v5→v6→v7 三跳落位。
            // 用户删除/编辑/停用一概尊重，失败只记日志不回滚批次标记。
            runCatching { VendorSplashRules.upgradeDoubanGroupToV7() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.DoubanUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "douban_v7_upgraded",
                            message =
                                "📦 豆瓣开屏规则已升级至 v7（#3018/#2986 误触根治）：" +
                                    "盲坐标级联已全量剪除（点进广告根治——宁可不跳绝不点进广告），" +
                                    "保留安全点击/结构化跳过钮/互动广告标记三层——可在订阅页查看或停用",
                        )
                    }
                }
                .onFailure { LogUtils.e("Douban v7 group upgrade failed", it) }
            // v2.1.75 修正：存量六档/八档模板旧规则（matches 误用 AND）→ anyMatches
            // 迁移（荣耀音乐/视频/运动健康/飞鸟听书/今日油价/正气/豆瓣 v7/支付宝/
            // 云马校园/喜马拉雅）；旧原文精确比对，用户改动/删除一概不覆盖。
            runCatching { VendorSplashRules.upgradeSplashMatchesToAnyMatches() }
                .onSuccess { upgraded ->
                    if (upgraded.isNotEmpty()) {
                        EngineEventLogWriter.log(
                            kind = "splash_any_matches_upgraded",
                            message =
                                "📦 开屏补充规则已迁移为 anyMatches（${upgraded.size} 款：${upgraded.joinToString("、")}）：" +
                                    "修复六档/八档模板 matches 误用 AND 导致跳过/关闭档静默失配的问题" +
                                    "（荣耀/飞鸟/今日油价/正气/豆瓣/支付宝/云马/喜马拉雅）——可在订阅页查看或停用",
                        )
                    }
                }
                .onFailure { LogUtils.e("Splash anyMatches migration failed", it) }
            // v2.1.20 #2302：上游 667 微信朋友圈组一次性默认停用（头像启发式
            // 坐标 + 任意页返回链 = 误触源）；官方精准版组已随本批次合入本地
            // 订阅（默认关）。失败不影响批次标记（见函数头注释）。
            runCatching { VendorSplashRules.disableUpstreamWechatMomentsGroup() }
                .onFailure { LogUtils.e("WeChat Moments upstream group disable failed", it) }
            // v2.1.40 #2804：上游 667 拼多多「全屏广告-弹窗广告」组一次性默认
            // 停用（action:'back' 挂在首页主框架 activityIds 上——用户点个人
            // 中心 → 营销文案命中 → back → 弹回首页的误触源）；官方安全版组
            // （只点结构关闭钮，无 back）已随本批次合入本地订阅。失败不影响
            // 批次标记（与 v6 微信同构——667 不在场 = 用户本就没有该组）。
            runCatching { VendorSplashRules.disableUpstreamPddFullscreenPopupGroup() }
                .onFailure { LogUtils.e("PDD upstream popup-back group disable failed", it) }
            // v2.1.41 批次 v9：存量设备微信小程序两组精确升级（#2816 插屏
            // 提速——v7 组 actionDelay 800 是「5秒开屏2秒后才跳过」回归根因，
            // 提速版命中即点；#2817 激励视频 vid close 变体）。按组名定位 +
            // 键保号替换（v7 合入时组键被重映射，v5 豆瓣按键升级路径不可用）；
            // 用户删除/编辑的组一概尊重不覆盖，失败只记日志不回滚批次标记。
            runCatching { VendorSplashRules.upgradeWechatMiniProgramGroupsToV9() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "wechat_miniprogram_v9_upgraded",
                            message =
                                "📦 微信小程序广告规则已升级至 v9（#2816 提速 + #2817 变体）：" +
                                    "插屏广告命中即点（不再等 0.8 秒——恢复「开屏就跳」）+ 激励视频新增 " +
                                    "vid 关闭钮变体——可在订阅页查看或停用",
                        )
                    }
                }
                .onFailure { LogUtils.e("WeChat mini-program v9 upgrade failed", it) }
            // v2.1.46 批次 v13：存量设备朋友圈组默认开启升级（#3030/#2969/#2967
            // 「朋友圈广告还是跳过不了」终局——v6 opt-in 语义对普通用户不可发现，
            // 组停用即引擎不评估；#2302 治理后零误触反馈 vs 4 条不跳实锤，天平
            // 翻转）。按组名定位 + 键保号替换（与 v6 原文精确比对，用户改动/
            // 删除/手动开过一概尊重不覆盖）；失败只记日志不回滚批次标记。
            runCatching { VendorSplashRules.upgradeWechatMomentsGroupToV13() }
                .onSuccess { result ->
                    if (result == VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded) {
                        EngineEventLogWriter.log(
                            kind = "wechat_moments_v13_upgraded",
                            message =
                                "📦 微信朋友圈广告规则已默认开启（v13 批次，#3030/#2969/#2967 修复）：" +
                                    "精准点击 + 隐藏广告标记坐标限 3 次 + 返回键只救广告落地页（误触红线原样）——" +
                                    "不想跳朋友圈广告可在订阅规则页停用本组",
                        )
                    }
                }
                .onFailure { LogUtils.e("WeChat Moments v13 group upgrade failed", it) }
            // 空结果（订阅库异常态全拒）不落标记——下次启动重试
            if (outcome.rejectedApps.size < VendorSplashRules.APPS_JSON5.size) {
                prefs.edit().putBoolean(guardKey, true).apply()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtils.e("Vendor splash rules merge failed", e)
        }
    }

    /** Reads packaged subscription seed content from APK assets. */
    private fun readEmbeddedSubscriptionContents(): Map<Long, String> {
        val contents = mutableMapOf<Long, String>()
        EmbeddedSubscriptions.seeds.forEach { seed ->
            try {
                assets.open("subscriptions/${seed.id}.json5").use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }.let { contents[seed.id] = it }
            } catch (e: Exception) {
                LogUtils.e("Read embedded subscription failed: ${seed.id}", e)
            }
        }
        return contents
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncSystemLanguage()
    }
}
