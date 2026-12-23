package li.gkd.app.ui.webui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.provider.Settings
import android.webkit.JavascriptInterface
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import li.gkd.app.MainActivity
import li.gkd.app.META
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.network.DownloadFailures
import li.gkd.app.network.DownloadIntegrityException
import li.gkd.app.network.FeedbackUploader
import li.gkd.app.network.KtorDownloadSource
import li.gkd.app.network.MirrorRoutePlanner
import li.gkd.app.network.NetworkClients
import li.gkd.app.network.RouteScoreStore
import li.gkd.app.network.SettingsRouteScoreStore
import li.gkd.app.network.UpdateCheckFailures
import li.gkd.app.network.UpdateClient
import li.gkd.app.network.UpdateDownloader
import li.gkd.app.network.UpdateErrorTexts
import li.gkd.app.network.logNetworkFailure
import li.gkd.app.upload.FeedbackRecord
import li.gkd.app.upload.FeedbackReport
import li.gkd.app.upload.UserFeedback
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.platform.UpdateApkVerifier
import li.gkd.app.platform.requestAutomatorRestart
import li.gkd.app.service.A11yService
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.SettingsRepository.actionCount
import li.gkd.app.settings.SettingsRepository.settings
import li.gkd.app.settings.SubscriptionUpdateInterval
import li.gkd.app.storage.appStorage
import li.gkd.app.logging.LogUtils
import li.gkd.app.notif.UpdateDownloadNotifier
import li.gkd.app.subscription.CustomRules
import li.gkd.app.subscription.CustomRuleTester
import li.gkd.app.subscription.SnapshotRulePicks
import li.gkd.app.ui.androidState
import li.gkd.app.util.tryStartActivity
import li.gkd.db.Db

/** v8.2.0 启动心跳（JS init 完成 → bridge.bootOk()；MainActivity 看门狗
 *  据此判定页面是否卡死——卡死时自动 reload，「只能退出重进」由 App 代办）。
 *  v2.1.5 新增 [reset]：页面导航/重载前清零——旧心跳在重载后最多还能“新鲜”
 *  25s，看门狗要等它过期才判死，拖慢恢复节奏；重载即清零，新页面 JS 首次
 *  报到才能重新判活（加载宽限 8s 覆盖启动期，不会误杀）。 */
object WebUiBoot {
    @Volatile var bootOkAt: Long = 0L
        private set

    fun ok() {
        bootOkAt = System.currentTimeMillis()
    }

    /** v2.1.5：页面导航/重载前调用（markPageLoaded 同点）——旧心跳作废。 */
    fun reset() {
        bootOkAt = 0L
    }

    fun healthy(): Boolean {
        val at = bootOkAt
        return at > 0 && System.currentTimeMillis() - at < 25_000L
    }
}

/**
 * 7.15.14 H5 UI × GKD 内核桥接层（v8.0.5）
 * ─────────────────────────────────────────────
 * `addJavascriptInterface(this, "AndroidApp")` —— 方法名/签名/返回 JSON
 * 与 7.15.14 MainActivity.Bridge 完全一致（assets/www/app.js 零猜测对接），
 * 实现全部转发到 GKD 功能内核单例：
 *
 * · 服务状态：A11yService.isRunning / settings.enableAutomator（masterOn）
 * · 开关通道：setStateBool → enableMatch / updateSubsInterval（订阅自动同步）
 * · 订阅状态：WebUiState.subState（内置快照 + 当前库双源）
 * · 战绩快照：WebUiState.snapshotState（RuleTriggerStats/ActionLog 聚合）
 * · 白名单：SettingsRepository.blockMatchAppList（GKD 不匹配应用列表）
 * · 日志上传：FeedbackUploader（GitHub Issues，双重脱敏 + 15s 频控）
 * · 更新链路：UpdateClient（三源清单 + SHA-256 下载校验）→ 页内进度
 * · 保活体检：KeepAliveTargets（7.15.14 厂商直达表移植）
 */
@Suppress("unused")
class WebUiBridge(activity: MainActivity) {
    private val activityRef = WeakReference(activity)

    /** v8.2.0：kvSet 键形状闸（合法键全集：state / tip* 系列 / kaOemAck） */
    private val KEY_SHAPE = Regex("^[A-Za-z0-9_-]+$")

    /* ═══ v8.2.8 桥线程系统查询缓存（冻结根因之二根治）═══
     * @JavascriptInterface 方法跑在 WebView 唯一的 JavaBridge 线程——
     * SettingsProvider/PowerManager/NotificationManager 的 binder 调用
     * 在服务重绑/系统重载期可无界阻塞，一律改为「TTL 缓存直返 + 后台
     * 刷新」：命中直返；过期返陈旧值并后台重读（在途去重）；冷值由
     * [BridgeBoolCache.cold] 兑底。
     * 声明位置铁律：必须在 init 块之前——Kotlin 属性初始化按声明序执行，
     * init 里的预热协程若读到未初始化字段即 NPE。 */
    private val a11yEnabledCache =
        BridgeBoolCache(ttlMs = 2000L, cold = { A11yService.isRunning.value }) {
            val set = app.getSecureA11yServices()
            set.contains(A11yService.standardComponent) ||
                set.contains(A11yService.privilegedComponent)
        }

    private val batteryCache =
        BridgeBoolCache(ttlMs = 3000L, cold = { true }) {
            app.powerManager.isIgnoringBatteryOptimizations(app.packageName)
        }

    private val notifPermCache =
        BridgeBoolCache(ttlMs = 3000L, cold = { true }) {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.areNotificationsEnabled()
        }

    init {
        /* v8.2.8：推送出口注册（最新实例接管；Activity 重建后旧 sink 经
         * WeakReference 自然失效）+ 服务状态 watcher 启动（幂等，全局一次）。
         * hero 按钮从「纯轮询拉取」升级为「推送+拉取+乐观渲染」三层同步。 */
        WebUiPush.sink = { js -> pushRawJs(js) }
        WebUiSrvState.start()
        /* 系统查询缓存预热（a11y 登记/电池白名单/通知权限——后台线程填充，
         * 桥同步读冷启动即命中热缓存，永不落到冷值兜底）。 */
        appScope.launch(Dispatchers.IO) {
            a11yEnabledCache.warm()
            batteryCache.warm()
            notifPermCache.warm()
        }
    }

    // ───────── WebView 回调工具 ─────────

    private fun netCb(cb: String, json: String) {
        val a = activityRef.get() ?: return
        a.webViewOrNull()?.let { wv ->
            a.runOnUiThread {
                // v8.0.9：销毁防护——runOnUiThread 排队期间 WebView 可能已被
                // AndroidView.onRelease / onDestroy 兜底销毁，destroy 后
                // evaluateJavascript 抛 IllegalStateException（崩溃源）。
                // 仅当仍是当前注册实例时求值（releaseWebViewSafely 释放后置空
                // MainActivity.webView，webViewOrNull() 即失效）；destroy 后
                // evaluateJavascript 的 IllegalStateException 由 catch 兜底
                // （WebView 无公开 isDestroyed API，以实例身份 + 异常双闸防护）。
                if (a.webViewOrNull() === wv) {
                    try {
                        wv.evaluateJavascript(
                            "window.__netCb && window.__netCb(${WebUiState.jsonStr(cb)}, ${json})",
                            null,
                        )
                    } catch (_: IllegalStateException) {
                    }
                }
            }
        }
    }

    private fun startActivitySafe(intent: Intent): Boolean = try {
        activityRef.get()?.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * v8.2.3 桥线程限时保护：所有同步桥方法的 runBlocking 一律经此包裹
     * （默认 3s 上界）。JavaBridge 是 WebView 唯一的 JS 桥线程——任何一处
     * 无界阻塞（DB 争用/IO 挂起）都会把 JS 线程拖死：页面所有点击无响应、
     * 顶栏停在「v?」、用户只能划掉重进（用户实锤「点暂停防护后整个界面
     * 动也不能动」，小概率但极烦）。超时即返回 [fallback] 释放桥线程——
     * JS 侧全部调用点本就有 try/catch + 字段缺省，空形态零影响。
     * 被超时放弃的协程在 IO 线程自然结束（查询本身短小），不累积泄漏。
     */
    private fun <T> runBridge(
        fallback: T,
        timeoutMs: Long = 3000L,
        block: suspend () -> T,
    ): T =
        try {
            runBlocking { withTimeout(timeoutMs) { block() } }
        } catch (_: TimeoutCancellationException) {
            fallback
        } catch (_: Throwable) {
            fallback
        }

    // ───────── 版本 ─────────

    @JavascriptInterface
    fun versionName(): String = META.versionName

    @JavascriptInterface
    fun versionCode(): Int = META.versionCode

    // ───────── KV（页面本地状态；"state" 走 GKD 实时聚合）─────────

    private fun kvPrefs(): android.content.SharedPreferences =
        app.getSharedPreferences("webui_kv", Context.MODE_PRIVATE)

    @JavascriptInterface
    fun kvGet(key: String?): String? {
        if (key == "state") {
            /* v8.2.8 冻结根治（CLAUDE.md §十五铁律：同步桥方法严禁无界阻塞）：
             * 旧路径：memo 缺失（启动预热竞态 / AppInfoRepository 快照每次
             * 进卫士必失效一次）→ runBlocking + DB 查询跑在 JavaBridge
             * 线程 → 引擎日志写入争用时阻塞数秒，且 withTimeout 取消不了
             * 「已阻塞的同步 DB 调用」（取消仅在挂起点生效，IO 线程继续跑
             * 孤儿查询持续吃 DB 锁）→ 5s 轮询反复触发 = 冻死螺旋——用户
             * 实锤「点暂停防护后整个界面动也不能动」8.2.0~8.2.7 四轮未根
             * 除的真根因。
             * 现三段式：① memo 命中（陈旧可接受）直返；② 缺失 → 瞬时返
             * MINIMAL_STATE（带 minimal 标记，JS 沿用上次真实态）+ 后台
             * 补算，完成后经 __stateCb 推送；③ 下轮 5s 轮询自然命中 memo。 */
            WebUiState.stateMemoJson()?.let { return it }
            WebUiState.launchSnapshot { json ->
                pushRawJs("window.__stateCb && window.__stateCb(${WebUiState.jsonStr(json)})")
            }
            return WebUiState.MINIMAL_STATE
        }
        return kvPrefs().getString(key, null)
    }

    @JavascriptInterface
    fun kvSet(key: String?, value: String?) {
        /* v8.2.0 安全（沿 7.15.14 v7.3.0 语义的形状闸版）：key 形状白名单 +
         * value 长度上限——防 prefs 膨胀/DoS；页面合法键（state/tip* 系列/
         * kaOemAck）全部命中形状闸。Kotlin 侧 subUrl/subCache 等敏感字段
         * 不经此通道（存于 Settings/Db），无注入面。新增 tipUpdVer（新版本
         * 邮件提醒的版本钉——同一新版本只发一封，值恒为短版本号）。 */
        if (key.isNullOrBlank() || key.length > 32 || !KEY_SHAPE.matches(key)) return
        if (value != null && value.length > 262144) return
        if (key == "tipUpdVer" && value != null && value.length > 16) return
        kvPrefs().edit().putString(key, value).apply()
    }

    // ───────── 服务状态（hero 卡）─────────

    /** 无障碍服务是否已连接运行 */
    @JavascriptInterface
    fun isServiceRunning(): Boolean = A11yService.isRunning.value

    /** 卫士总开关（masterOn）：v2.1.34 公开版起为「真总闸」——同时写
     * enableAutomator（不执行点击）与 enableMatch（不评估不扫描）。
     * 根治 12h 反馈实锤「点击首页暂停防护还是会跳过广告，按钮没什么
     * 用」：旧版只写 enableAutomator，而引擎匹配管线只读 enableMatch——
     * 暂停后服务照跑、规则照评、广告照跳。现首页一键暂停 = 匹配+点击
     * 全停（引擎在 enableMatch 闸早退，事件到达即弃——暂停期间近零 CPU）。
     * 语义对齐用户指令：首页 logo 下按钮 = 规则匹配总开关本体（原弹窗
     * 防护页「高级」卡入口退役，见 H5 side）。 */
    @JavascriptInterface
    fun isMasterOn(): Boolean = SettingsRepository.settings.value.enableAutomator

    @JavascriptInterface
    fun setMasterOn(on: Boolean) {
        SettingsRepository.updateSettings {
            it.copy(enableAutomator = on, enableMatch = on)
        }
        EngineEventLogWriter.log(
            kind = "config_changed",
            message = if (on) "▶ 防护已恢复（匹配+点击全开）" else "⏸ 防护已暂停（暂停期间不匹配不点击）",
        )
    }

    /**
     * 开关专用通道（7.15.14 状态竞态根治的等价物：设置层为唯一数据源）。
     * popupShield → enableMatch（匹配总开关）；learning → 订阅自动同步
     * （updateSubsInterval：Daily / Paused）。
     */
    @JavascriptInterface
    fun setStateBool(key: String?, value: Boolean) {
        when (key) {
            // v2.1.34 无障碍也让路（GKD 局部关闭同源 H5 化）：白名单应用
            // 前台时无障碍服务整体下线（shutdown temp）、离开自动恢复。
            // 引擎链 v1.13.x 全备（onTopTaskAppChanged→updateScopedService），
            // 桥复用 GKD Compose VM 同款链路：设置本体 + 即时重评估
            // （正在前台的白名单应用当场生效）。解决银行 App 无障碍检测、
            // 游戏掉帧、界面异常三大实锤场景。
            "a11yWhitelist" -> {
                SettingsRepository.setBlockA11yAppListEnabled(value)
                requestAutomatorRestart()
            }
            "popupShield" -> SettingsRepository.updateSettings { it.copy(enableMatch = value) }
            "learning" -> SettingsRepository.updateSettings {
                it.copy(
                    updateSubsInterval = if (value) SubscriptionUpdateInterval.Daily
                    else SubscriptionUpdateInterval.Paused,
                )
            }
            // v8.2.7 后台隐藏（excludeFromRecents）：H5 开关 → 设置本体；
            // MainActivity 对该设置的 collect 会即时把当前任务标记为
            // excludeFromRecents（退到后台后最近任务不再显示卡片）。
            "hideRecents" -> SettingsRepository.updateSettings { it.copy(excludeFromRecents = value) }
            // v2.1.1 跳过触发提示开关（12h 反馈 #2092 实锤：用户想关「已跳过
            // 广告」底部提示却找不到入口——WebView UI 此前无任何开关暴露
            // toastWhenClick；默认开，嫌打扰可在此一键关闭）
            "actionToast" -> SettingsRepository.updateSettings { it.copy(toastWhenClick = value) }
            // v2.1.15 精简触发提示开关（反馈 #2195「做小一点」）：独立开关——
            // true=单行小气泡（H5 功能页行内开关，默认关），false=默认卫士玻璃
            // 大卡；与自定义文案（setActionToastText）互不联动，保存/清空文案
            // 不会自动切换该开关（样式选择与文案各自独立入口）
            "actionToastCompact" -> SettingsRepository.updateSettings { it.copy(actionToastCompact = value) }
            // v2.1.23 经典提示样式（反馈 #2365「跳过弹窗没以前的那种好看了……
            // 能不能加个开关自主选择」）：独立开关——true=触发提示（大卡与小
            // 气泡同步）回经典纯色底，false=玻璃材质（默认）。与精简小气泡/
            // 自定义文案互不联动（三入口各自独立）。
            "actionToastClassic" -> SettingsRepository.updateSettings { it.copy(actionToastClassic = value) }
            // v2.1.19 仅名单内生效模式（反馈 #2242「有广告的软件很少，只想
            // 针对特定软件跳过」）：名单语义反转——开启后名单内应用参与匹配，
            // 名单外一律不扫描不点击（兼功耗治理）。切换即时生效（引擎
            // 响应式读 settings）；切模式不清名单（同一 storage 两种模式共用）。
            "matchAllowMode" -> SettingsRepository.updateSettings { it.copy(matchAllowMode = value) }
            // v2.1.41 常驻通知模块（用户指令「把GKD的常驻通知模块拿来放在
            // 功能模块里」）：StatusService（GKD 同源前台服务）开关——启停
            // 与设置本体同写（ServiceController.setStatusEnabled 全链），
            // 常驻通知栏实时显示守护状态，防系统杀后台兼一眼知岗哨。
            "statusService" -> li.gkd.app.platform.service.ServiceController.setStatusEnabled(value)
        }
        if (key != null) {
            val label =
                when (key) {
                    "popupShield" -> "弹窗广告屏蔽"
                    "a11yWhitelist" -> "无障碍也让路（局部关闭）"
                    "learning" -> "订阅自动同步"
                    "hideRecents" -> "后台隐藏"
                    "actionToast" -> "跳过触发提示"
                    "actionToastCompact" -> "触发提示小气泡"
                    "actionToastClassic" -> "经典提示样式"
                    "matchAllowMode" -> "仅名单内生效"
                    else -> key
                }
            EngineEventLogWriter.log(
                kind = "config_changed",
                message = "⚙️ $label → ${if (value) "开" else "关"}",
            )
            /* v2.1.16 开关回弹根治第二层（用户实锤「功能里的多个按钮开启了
             * 有时候会自动关闭」）：写设置后强制刷新 state memo 并立即推送
             * 新鲜 state（__stateCb）——H5 勾选态与设置本体即刻收敛。旧路径
             * 依赖 5s 轮询 + memo 2s TTL，切换后短窗口内轮询命中陈旧快照
             * 会把刚开的开关翻回去（纯 UI 回弹，用户再点一次 = 真关）。
             * 与 H5 侧本地缓存即时合并（第一层）+ __stateCb 无条件应用
             * （第三层）共三层修复。 */
            if (key in H5_STATE_KEYS) {
                appScope.launch {
                    runCatching { WebUiState.snapshotState(force = true) }
                    WebUiState.stateMemoJson()?.let { fresh ->
                        pushRawJs("window.__stateCb && window.__stateCb(${WebUiState.jsonStr(fresh)})")
                    }
                }
            }
        }
    }

    /** 系统设置中无障碍是否仍登记本服务（精确解析，非 contains；TTL 缓存直返，声明见类头） */
    @JavascriptInterface
    fun a11yEnabledInSettings(): Boolean = a11yEnabledCache.get()

    // ───────── v2.1.15 自定义触发提示文案（反馈 #2195「可以让跳过通知变成可
    // 自定义吗 做小一点 这样可以改成格言之类的」）─────────
    // H5 功能页「跳过广告触发提示」的文案输入框：保存 → setActionToastText 写
    // 设置本体（留空=恢复默认「开屏卫士」）；预览 → actionToastPreview 用当前
    // 已保存设置真实弹一次（文案+精简开关+useSystemToast 全取设置本体）。变量
    // ${1}/${2}/${3} 由 ActionToastTemplate 原生渲染（与真实触发/系统 Toast 同源）。

    /**
     * v2.1.17 多行自定义文案归一化（#2195 追加「一次添加多个，每次随机显示」）：
     * 按行拆分 → 每行 trim + 截到 20 字（精简气泡单行 12.5sp、宽度封顶屏宽 82%，
     * 20 字内不触尾部省略，显示美观度上限）→ 滤空 → 取前 10 条 → 换行拼接。
     * 全空 → 「开屏卫士」（默认文案）。归一化后最长 10×20+9=209 字符。
     */
    private fun normalizeActionToastText(text: String): String {
        val lines =
            text
                .split('\n')
                .map { it.trim().take(20) }
                .filter { it.isNotEmpty() }
                .take(10)
        return if (lines.isEmpty()) "开屏卫士" else lines.joinToString("\n")
    }

    /**
     * 写入自定义触发提示文案（v2.1.17 起支持多行：每行一条，每条截到 20 字、
     * 最多 10 条，全部为空=恢复默认「开屏卫士」——触发时随机选一条显示）。
     * 只改 text：enabled/useSystemToast 读设置现值原样回写。落盘走
     * [SettingsRepository.saveActionToast]（含 awaitPersistence 的磁盘 IO）——
     * 一律丢后台协程，桥线程瞬时返回（铁律：JavaBridge 线程零磁盘 IO）。
     */
    @JavascriptInterface
    fun setActionToastText(text: String): Boolean {
        val normalized = normalizeActionToastText(text)
        appScope.launch(Dispatchers.IO) {
            try {
                // 只改 text：enabled/useSystemToast 读设置现值原样回写（保存瞬读，
                // 避免桥线程读取与落盘之间设置被改的窗口覆盖用户的样式选择）
                val current = settings.value
                SettingsRepository.saveActionToast(
                    enabled = current.toastWhenClick,
                    useSystemToast = current.useSystemToast,
                    text = normalized,
                )
            } catch (e: Throwable) {
                LogUtils.e("saveActionToast failed", e)
            }
        }
        EngineEventLogWriter.log(
            kind = "config_changed",
            message = "⚙️ 触发提示文案 → $normalized",
        )
        return true
    }

    /**
     * 用当前已保存设置预览一次触发提示（文案渲染 + 精简开关 + useSystemToast
     * 全取 settings.value；示例规则/分组名与 Compose 预览页同文案，计数取真实
     * 累计值）。UI 挂载由 AndroidToastUtils 内部 post 到主线程，桥线程零阻塞。
     */
    @JavascriptInterface
    fun actionToastPreview(text: String?) {
        val current = settings.value
        /* v2.1.16 预览草稿（用户实锤「点击试一试弹出的还是默认的」）：H5 传
         * 输入框当前值——所见即所试；留空/空白回落已保存文案（未保存/
         * 恢复默认场景），样式（精简小气泡/系统 Toast）仍按当前已存设置。 */
        val base = text?.trim().takeUnless { it.isNullOrEmpty() } ?: current.actionToast
        /* v2.1.17 多条随机：预览与真实触发同源——多行草稿先随机选一条再渲染
         * （连续点「试一试」能看到不同条目，即所见即所试）。 */
        val rendered =
            li.gkd.app.ui.util.ActionToastTemplate.render(
                li.gkd.app.ui.util.ActionToastTemplate.pick(base),
                "示例子规则",
                "示例规则",
                actionCount.value,
            )
        li.gkd.app.util.AndroidToastUtils.previewAction(rendered, current.useSystemToast, current.actionToastCompact)
    }

    /* ═══ v2.1.16 侧边返回手势旗标（H5 → 原生）═══
     * H5 每次导航/弹窗状态变化后推送 canBack：true = 功能子页栈有层或
     * 弹窗在场（返回 = 逐层返回，由 h5BackCallback 拦截并回调
     * window.__h5Back）；false = 根页（返回走系统默认退出）。主线程
     * 切换 isEnabled（dispatcher 非线程安全，桥线程零阻塞铁律不破）。 */
    @JavascriptInterface
    fun setH5CanBack(can: Boolean) {
        val a = activityRef.get() ?: return
        a.runOnUiThread { a.h5BackFlag(can) }
    }

    /** 直达无障碍设置开关页；{ok} / {ok,reason:still_registered}（7.15.14 契约） */
    @JavascriptInterface
    fun openA11yDetail(): String {
        // 预判竞态兜底：预判期间登记恢复（AMS 迟到重绑）→ 回落应用内自愈
        if (a11yEnabledInSettings() && !A11yService.isRunning.value) {
            return "{\"ok\":false,\"reason\":\"still_registered\"}"
        }
        val ok = startActivitySafe(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return if (ok) "{\"ok\":true}" else "{\"ok\":false}"
    }

    /* ───────── v2.1.30 触摸优化（特权服务）模块取消 ─────────
     * v2.1.29 引入的连接入口（privilegeStatusJson / openPrivilegeService /
     * PrivilegeServiceActivity / 清单注册 / strings）按用户指令整体下架。
     * 引擎 ClickCenter 的特权优先链（privilege.tap → a11y 手势回退，
     * ActionPerformer）为 v2.1.29 之前既有基础设施，原样保留不受影响。 */

    /** 同步版一键恢复（旧版兼容兜底，页面主路径走 tryAutoReviveDeep） */
    @JavascriptInterface
    fun tryAutoRevive(): String {
        if (!a11yEnabledInSettings()) return "{\"ok\":false,\"reason\":\"disabled\"}"
        if (A11yService.isRunning.value) return "{\"ok\":true}"
        // 登记仍在：系统会在进程存活期间自动重绑（GKD KeepAlive 机制协同），
        // 短轮询等待 5s
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 5000) {
            try {
                Thread.sleep(300)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            if (A11yService.isRunning.value) {
                return "{\"ok\":true,\"reviveMs\":${System.currentTimeMillis() - start}}"
            }
        }
        return "{\"ok\":false,\"reason\":\"need_toggle\"}"
    }

    /** 深度拉活（后台 15s 自适应轮询；成功后暂停自动解除）。
     *  v8.0.8：原实现在 appScope（主调度器）里 Thread.sleep，最长阻塞主线程 15s
     *  必致 ANR（无障碍掉线后用户打开首页即触发）。改用挂起 delay，逻辑节奏不变。
     *  v8.2.4 回调必达（12h 反馈 #1126「一键恢复点了没反应」）：协程体包
     *  try/catch——a11yEnabledInSettings() 等任何一环抛异常时旧版静默死亡、
     *  回调永不到达，JS 侧 reviving 永卡 true（按钮/看门狗全部吞掉）。
     *  现在异常也回调 disabled/failed 结论，UI 永远有反馈。 */
    @JavascriptInterface
    fun tryAutoReviveDeep(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val result = try {
                if (!a11yEnabledInSettings()) {
                    "{\"ok\":false,\"reason\":\"disabled\"}"
                } else {
                    val start = System.currentTimeMillis()
                    // 前 2s 每 300ms 快档，后段每 500ms（7.15.14 自适应梯度）
                    while (true) {
                        val elapsed = System.currentTimeMillis() - start
                        if (A11yService.isRunning.value) {
                            "{\"ok\":true,\"reviveMs\":$elapsed}"
                            break
                        }
                        if (elapsed >= 15000) break
                        kotlinx.coroutines.delay(if (elapsed < 2000) 300 else 500)
                    }
                    "{\"ok\":false,\"reason\":\"need_toggle\"}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 任何异常（设置读取失败/状态查询抛错）都给 UI 一个终局结论
                "{\"ok\":false,\"reason\":\"failed\"}"
            }
            netCb(cbName, result)
        }
    }

    /** 通知入口自动恢复已由页面接管（v5.2.0 语义保留） */
    @JavascriptInterface
    fun autoRestoreHandled() {
    }

    // ───────── 订阅状态（帮助页/使用报告/日志画像共用）─────────

    @JavascriptInterface
    fun subState(): String = runBridge("{}") { WebUiState.subState() }

    // ───────── 应用白名单（GKD 不匹配应用列表）─────────

    @JavascriptInterface
    fun whitelistJson(): String {
        /* v8.2.0 卡顿根治：热 memo（30s）直返；冷启动瞬时返 computing 占位
         * （桥线程零秒级占用——原 runBlocking 冷算是进卫士卡顿主病灶），
         * 后台重算完成后经 __wlCb 推送全量（JS 侧配合重渲染）。 */
        WebUiState.wlMemoFreshJson()?.let { return it }
        startWlCompute()
        return WebUiState.whitelistComputingJson()
    }

    /** v8.2.0：后台重算白名单（在途互斥）+ 完成后推 window.__wlCb */
    private fun startWlCompute() {
        WebUiState.computeWhitelistBackground { json ->
            pushRawJs("window.__wlCb && window.__wlCb(${WebUiState.jsonStr(json)})")
        }
    }

    /** v8.2.0：UI 线程裸 JS 推送（页面未就绪/未注册 __wlCb 时为无害空操作） */
    private fun pushRawJs(js: String) {
        val a = activityRef.get() ?: return
        a.runOnUiThread {
            a.webViewOrNull()?.let { wv ->
                if (a.webViewOrNull() === wv) {
                    try {
                        wv.evaluateJavascript(js, null)
                    } catch (_: IllegalStateException) {
                    }
                }
            }
        }
    }

    /** v8.2.0：JS 初始化完成心跳（MainActivity 启动看门狗的解除信号） */
    @JavascriptInterface
    fun bootOk() {
        WebUiBoot.ok()
    }

    @JavascriptInterface
    fun whitelistAdd(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val ok = runBridge(false) {
            SettingsRepository.updateBlockMatchAppList { it + pkg }
            true
        }
        WebUiState.invalidateWhitelist()
        return ok
    }

    @JavascriptInterface
    fun whitelistRemove(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val ok = runBridge(false) {
            SettingsRepository.updateBlockMatchAppList { it - pkg }
            true
        }
        WebUiState.invalidateWhitelist()
        return ok
    }

    // ───────── 白名单图标（批量 data URL · LRU 缓存 · 负缓存防重试）─────────

    private val iconCacheLock = Any()
    private val iconCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>): Boolean = size > 160
    }

    /** 批量图标：入参 JSON 数组包名，返回 {pkg: dataUrl}（缺失=无图标，前端回退字母块） */
    @JavascriptInterface
    fun appIconDataUrls(pkgsJson: String?): String {
        if (pkgsJson.isNullOrBlank()) return "{}"
        val pkgs = try {
            val arr = org.json.JSONArray(pkgsJson)
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Throwable) {
            return "{}"
        }
        val snapshot = li.gkd.app.app.AppInfoRepository.snapshot ?: return "{}"
        val out = org.json.JSONObject()
        for (pkg in pkgs) {
            val cached = synchronized(iconCacheLock) { iconCache[pkg] }
            if (cached != null) {
                if (cached.isNotEmpty()) out.put(pkg, cached)
                continue
            }
            val info = snapshot.apps[pkg] ?: continue
            val dataUrl = try {
                WebUiIcons.iconDataUrl(info)
            } catch (_: Throwable) {
                ""
            }
            synchronized(iconCacheLock) { iconCache[pkg] = dataUrl }
            if (dataUrl.isNotEmpty()) out.put(pkg, dataUrl)
        }
        return out.toString()
    }

    // ───────── 保活体检 ─────────

    @JavascriptInterface
    fun keepAliveItems(): String {
        val family = KeepAliveTargets.currentFamily()
        val sb = StringBuilder(256)
        sb.append("{\"family\":").append(WebUiState.jsonStr(family))
            .append(",\"familyLabel\":").append(WebUiState.jsonStr(KeepAliveTargets.familyLabel(family)))
            .append(",\"items\":[")
        var first = true
        for (it in KeepAliveTargets.itemsFor(family)) {
            if (!first) sb.append(",")
            first = false
            sb.append("{\"id\":").append(WebUiState.jsonStr(it.id))
                .append(",\"label\":").append(WebUiState.jsonStr(it.label))
                .append(",\"desc\":").append(WebUiState.jsonStr(it.desc))
                .append("}")
        }
        sb.append("]}")
        return sb.toString()
    }

    @JavascriptInterface
    fun openKeepAliveTarget(id: String?): String {
        val a = activityRef.get() ?: return "{\"ok\":false}"
        val ok = KeepAliveTargets.openTarget(a, id ?: "")
        return if (ok) "{\"ok\":true}" else "{\"ok\":false}"
    }

    // ───────── 电池白名单 / 通知（TTL 缓存化——声明已前移 init 之前，见类头）─────────

    @JavascriptInterface
    fun isBatteryWhitelisted(): Boolean = batteryCache.get()

    @JavascriptInterface
    fun requestBatteryWhitelist(): String {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:" + app.packageName),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = tryStartActivitySafe(intent)
        return if (ok) "\"ok\"" else "\"fail\""
    }

    private fun tryStartActivitySafe(intent: Intent): Boolean {
        try {
            app.tryStartActivity(intent)
            return true
        } catch (_: Throwable) {
            return false
        }
    }

    @JavascriptInterface
    fun notifPermGranted(): Boolean = notifPermCache.get()

    @JavascriptInterface
    fun openNotifSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        tryStartActivitySafe(intent)
    }

    /** 简单系统通知（上传失败等罕见场景兜底；成功只有唯一确认弹窗） */
    @JavascriptInterface
    fun postNotify(title: String?, text: String?, success: Boolean): String {
        return try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_WEBUI, "卫士提醒", NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val n = NotificationCompat.Builder(app, CHANNEL_WEBUI)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title ?: META.appName)
                .setContentText(text ?: "")
                .setAutoCancel(true)
                .build()
            nm.notify(200, n)
            "\"ok\""
        } catch (_: Throwable) {
            "\"fail\""
        }
    }

    // ───────── 设备信息 / 崩溃 / 能耗 ─────────

    @JavascriptInterface
    fun deviceInfo(): String = WebUiState.deviceInfo()

    @JavascriptInterface
    fun crashDump(): String = WebUiState.crashDump()

    @JavascriptInterface
    fun energyStats(): String = runBridge("{}") { WebUiState.energyStats() }

    // ───────── 引擎日志（详细通道，v8.0.6）─────────

    /** 详细引擎日志 JSON：[{t,level,kind,msg,app?,aid?,d?}]（时间倒序，默认 200 条上限）。
     *  v8.2.3：DB 查询经 runBridge 限时——详细日志表在引擎高频写入争用下偶发
     *  秒级阻塞，绝不因此拖死桥线程（超时返回 []，页面显示空列表）。 */
    @JavascriptInterface
    fun engineLogDetailJson(limit: Int): String {
        val n = if (limit in 1..400) limit else 200
        val rows =
            runBridge(emptyList()) {
                withContext(Dispatchers.IO) {
                    runCatching { Db.engineEventLogDao.queryLatest(n) }.getOrDefault(emptyList())
                }
            }
        val sb = StringBuilder(4096)
        sb.append("[")
        var first = true
        for (r in rows) {
            if (!first) sb.append(",")
            first = false
            sb.append("{\"t\":").append(r.ctime)
                .append(",\"level\":").append(r.level)
                .append(",\"kind\":").append(WebUiState.jsonStr(r.kind))
                .append(",\"msg\":").append(WebUiState.jsonStr(r.message))
            if (r.appId != null) sb.append(",\"app\":").append(WebUiState.jsonStr(r.appId))
            if (r.actionLogId != null) sb.append(",\"aid\":").append(r.actionLogId)
            if (!r.detail.isNullOrBlank()) sb.append(",\"d\":").append(WebUiState.jsonStr(r.detail))
            sb.append("}")
        }
        sb.append("]")
        return sb.toString()
    }

    // ───────── 日志上传（GitHub Issues，GitHubUploader 双重脱敏）─────────

    /**
     * v8.0.8：统一完整报告构建（与自动上传/Compose 手动上传同一构建器同一口径）。
     * WebView 手动上传经此获取 body，消除三条上传路径内容不一致的问题。
     * v8.2.3：runBridge 限时（drain 屏障 2s + 聚合查询，3.5s 上界）——超时
     * 返回空串，JS 回退旧拼装路径（仍能上传基础信息），桥线程绝不挂死。
     * v8.2.7 记录规范化：正文前置机器区记录头（type=engine-log，手动通道
     * 每次新建 Issue 故无批次历史节——schema 见 [FeedbackRecord]）。
     */
    @JavascriptInterface
    fun buildLogReport(channel: String?): String =
        runBridge("", timeoutMs = 3500L) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val ch = channel ?: "手动上传"
                    FeedbackRecord.header(FeedbackRecord.TYPE_ENGINE_LOG, ch) + "\n\n" +
                        FeedbackReport.build(ch)
                }.getOrElse { "报告构建失败：${it.message ?: it.javaClass.simpleName}" }
            }
        }

    @JavascriptInterface
    fun netPostIssueAsync(title: String?, body: String?, cb: String?) {
        val cbName = cb ?: return
        val t = (title ?: "").take(128)
        val b = (body ?: "").take(24000)
        appScope.launch {
            val json = try {
                when (val r = FeedbackUploader.createIssue(t, b)) {
                    is FeedbackUploader.Result.Success ->
                        "{\"ok\":true,\"number\":${r.number},\"url\":${WebUiState.jsonStr(r.url)}}"

                    is FeedbackUploader.Result.Failure ->
                        "{\"ok\":false,\"error\":${WebUiState.jsonStr(r.message)}}"
                }
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "上传异常")}}"
            }
            netCb(cbName, json)
        }
    }

    // ───────── v8.1.1 用户意见反馈（底栏入口 + 开屏提示入口共用统一仓库）─────────

    /** 反馈页环境上下文：最近跳过结果 + 可选预填相关应用。
     *  v8.2.1：新增 lastSkipApp——最近跳过应用包名（JS 侧预填「相关应用」，用户可改），
     *  「广告没跳过/跳过太慢」类反馈不再要求用户手打包名。 */
    @JavascriptInterface
    fun feedbackContextAsync(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                runCatching {
                    val snapshot = UserFeedback.lastSkipSnapshot()
                    val lastSkipApp = snapshot?.substringBefore(" ·")
                    buildString {
                        append("{\"ok\":true")
                        append(",\"lastSkip\":").append(
                            if (snapshot == null) "null" else WebUiState.jsonStr(snapshot),
                        )
                        append(",\"lastSkipApp\":").append(
                            if (lastSkipApp.isNullOrEmpty()) "null" else WebUiState.jsonStr(lastSkipApp),
                        )
                        append(",\"types\":[")
                        UserFeedback.TYPES.forEachIndexed { i, t ->
                            if (i > 0) append(",")
                            append(WebUiState.jsonStr(t))
                        }
                        append("]")
                        append("}")
                    }
                }.getOrElse { "{\"ok\":false,\"error\":${WebUiState.jsonStr(it.message ?: "上下文异常")}}" }
            netCb(cbName, json)
        }
    }

    /**
     * 提交意见反馈（payload：{type,title,description,appPackage,includeLogs}）。
     * 隐私闸：includeLogs 仅在用户勾选时才附带完整诊断报告（未勾选绝不上传）。
     */
    @JavascriptInterface
    fun submitFeedbackAsync(payload: String?, cb: String?) {
        val cbName = cb ?: return
        val input =
            payload?.let { UserFeedback.parsePayload(it) }
                ?: run {
                    netCb(cbName, "{\"ok\":false,\"error\":\"反馈内容解析失败\"}")
                    return
                }
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) { UserFeedback.submit(input) }.let { r ->
                        when (r) {
                            is FeedbackUploader.Result.Success ->
                                "{\"ok\":true,\"number\":${r.number},\"url\":${WebUiState.jsonStr(r.url)}}"

                            is FeedbackUploader.Result.Failure ->
                                "{\"ok\":false,\"error\":${WebUiState.jsonStr(r.message)},\"fallbackUrl\":" +
                                    (r.fallbackUrl?.let { WebUiState.jsonStr(it) } ?: "null") + "}"
                        }
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "提交异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.20 反馈回复拉取（payload：{force:false}——反馈回复页数据源）。
     * 按上传设备号归并本设备 Issue，返回维护者官方回复；进程内 5 分钟
     * memo（force=true 强制重拉）。网络/解析失败给可读 error（H5 显示
     * 原因 + 重试），绝不静默。
     */
    @JavascriptInterface
    fun feedbackRepliesAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val force =
            try {
                org.json.JSONObject(payloadJson.orEmpty()).optBoolean("force", false)
            } catch (_: Throwable) {
                false
            }
        appScope.launch {
            val json =
                try {
                    li.gkd.app.network.FeedbackReplies.fetchJson(force)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "拉取异常")}}"
                }
            netCb(cbName, json)
        }
    }

    // ───────── v2.1.21 字体管理（显示模块 · 用户指令「字体管理：内置免费
    // 字体 + 导入字体」）─────────
    // 读同步短查（fonts/ 目录 listing + 目录合并，微秒级）；下载/导入一律
    // 异步 netCb（网络与文件 IO 绝不占桥线程——v7.15.0 纪律）；进度走
    // fontProgressJson 轮询（与更新下载进度同口径）。

    /** 字体清单（目录 + 本机就绪态 + 下载进度合并）。 */
    @JavascriptInterface
    fun fontListJson(): String =
        runBridge("{\"ok\":false,\"error\":\"字体目录读取失败\"}") {
            li.gkd.app.font.FontStore.listJson()
        }

    /** 字体下载进度（H5 0.7s 轮询；无活动下载 = active:false）。 */
    @JavascriptInterface
    fun fontProgressJson(): String = li.gkd.app.font.FontStore.progressJson()

    /** 启动字体下载（payload：{id}——Gitee 首道 GitHub 兜底，Range 续传 +
     *  SHA-256 闸；同一时刻单任务串行）。 */
    @JavascriptInterface
    fun fontDownloadAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val id =
            try {
                org.json.JSONObject(payloadJson.orEmpty()).optString("id")
            } catch (_: Throwable) {
                ""
            }
        appScope.launch {
            val json =
                try {
                    li.gkd.app.font.FontStore.downloadAsync(id)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "下载异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /* ───────── v2.1.30 日出日落按用户实际位置（用户指令「实现识别到每个
     * 用户日出日落模式具体时间，现在这个时间还是定死的」）─────────
     * 旧实现：时区 → 锚点城市坐标（Asia/Shanghai 统一=北京 116.4°E）——
     * 同时区用户日出日落差可达 2h+（喀什 vs 哈尔滨）。新三层：
     * ① lastLocationJson：已授权定位时读系统最近已知位置（LocationManager
     *    各 provider 取最新一条——零定位请求零耗电；未授权返回 no_permission）；
     * ② requestLocationPermission：H5「使用我的位置精算」按钮主动触发系统
     *    授权弹窗（Activity.requestPermissions 直连——不接 Compose 权限流；
     *    拒绝后 H5 不再骚扰，回时区锚点）；
     * ③ 未授权/无定位记录 → 时区锚点照旧（每日动态不变，兜底完整）。 */

    @JavascriptInterface
    fun lastLocationJson(): String =
        runBridge("{\"ok\":false,\"reason\":\"timeout\"}") {
            try {
                if (!hasLocationPermission()) {
                    return@runBridge "{\"ok\":false,\"reason\":\"no_permission\"}"
                }
                val lm =
                    app.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
                        ?: return@runBridge "{\"ok\":false,\"reason\":\"no_service\"}"
                var best: android.location.Location? = null
                for (p in listOf(
                        android.location.LocationManager.NETWORK_PROVIDER,
                        android.location.LocationManager.PASSIVE_PROVIDER,
                        android.location.LocationManager.GPS_PROVIDER,
                    )) {
                    val l =
                        try {
                            lm.getLastKnownLocation(p)
                        } catch (_: Exception) {
                            null
                        } ?: continue
                    if (best == null || l.time > best!!.time) best = l
                }
                val b = best ?: return@runBridge "{\"ok\":false,\"reason\":\"no_fix\"}"
                val ageMin = (System.currentTimeMillis() - b.time) / 60000L
                "{\"ok\":true,\"lat\":" + b.latitude + ",\"lon\":" + b.longitude +
                    ",\"ageMin\":" + ageMin + "}"
            } catch (_: Exception) {
                "{\"ok\":false,\"reason\":\"error\"}"
            }
        }

    @JavascriptInterface
    fun requestLocationPermission(): String {
        val a = activityRef.get() ?: return "{\"ok\":false}"
        return try {
            if (hasLocationPermission()) return "{\"ok\":true,\"already\":true}"
            a.requestPermissions(
                arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION),
                47301,
            )
            "{\"ok\":true,\"requested\":true}"
        } catch (_: Exception) {
            "{\"ok\":false}"
        }
    }

    private fun hasLocationPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            app,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                app,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** 导入字体（系统文件选择器——MainActivity activityResults.openDocument；
     *  魔数闸 + 导入名脱敏；仅存本机）。 */
    @JavascriptInterface
    fun fontImportAsync(cb: String?) {
        val cbName = cb ?: return
        val activity = activityRef.get()
        if (activity == null) {
            netCb(cbName, "{\"ok\":false,\"error\":\"界面未就绪，稍后重试\"}")
            return
        }
        appScope.launch {
            val json =
                try {
                    val uri = activity.mainVm.androidState.activityResults.openDocument(
                        "font/*",
                        "application/x-font-ttf",
                        "application/x-font-otf",
                        "application/octet-stream",
                        "font/ttf",
                        "font/otf",
                        "font/woff",
                        "font/woff2",
                    )
                    if (uri == null) {
                        "{\"ok\":false,\"error\":\"未选择文件\"}"
                    } else {
                        li.gkd.app.font.FontStore.importAsync(uri, app.contentResolver)
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "导入异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /** 删除本机字体（payload：{file}——正在使用的字体 H5 先改回默认字族再删）。 */
    @JavascriptInterface
    fun fontDeleteAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val file =
            try {
                org.json.JSONObject(payloadJson.orEmpty()).optString("file")
            } catch (_: Throwable) {
                ""
            }
        appScope.launch(Dispatchers.IO) {
            netCb(cbName, li.gkd.app.font.FontStore.delete(file))
        }
    }

    // ───────── v2.1.3/v2.1.4 自定义规则（反馈 #2148「希望增加自定义规则入口」）─────────
    // 载体 = 本地订阅 #−2（GKD 用户所有权规则面）。v2.1.4 路线定案（用户指令
    // 「按GKD源码来，不要自己独创」）：H5 提交 GKD 组 JSON5，原生侧只走
    // SubscriptionInputParser（GKD 解析器）+ SubscriptionEditor DSL（增/改/删），
    // 不再手工组装规则。读走同步短查（同 subState 口径），写一律异步
    // netCb（订阅文件落盘 + DB 事务绝不占桥线程——v7.15.0 桥线程纪律）。

    /** 自定义规则列表（含单条启停状态与本地订阅启用态；GKD 组原生形态）。 */
    @JavascriptInterface
    fun customRulesJson(): String =
        runBridge("{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}") {
            CustomRules.listJson()
        }

    /**
     * 新增/更新自定义规则（payload：{scope:"app"|"global", appId, groupKey?, json5}）。
     * json5 = GKD 组 JSON5（H5 表单实时预览的同一份；源码模式为用户手写）。
     */
    @JavascriptInterface
    fun customRuleUpsertAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val input =
            parseUpsertInput(payloadJson)
                ?: run {
                    netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
                    return
                }
        appScope.launch {
            val json =
                try {
                    when (val r = CustomRules.upsert(input)) {
                        is CustomRules.OpResult.Ok ->
                            "{\"ok\":true,\"name\":${WebUiState.jsonStr(r.name)}}"

                        is CustomRules.OpResult.Err ->
                            "{\"ok\":false,\"error\":${WebUiState.jsonStr(r.reason)}}"
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "保存异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /** upsert payload → UpsertInput（org.json，androidMain 专用）。 */
    private fun parseUpsertInput(payloadJson: String?): CustomRules.UpsertInput? =
        try {
            val obj = org.json.JSONObject(payloadJson ?: return null)
            val scope = if (obj.optString("scope") == "global") "global" else "app"
            val appId = obj.optString("appId")
            val groupKey = obj.optInt("groupKey", -1).takeIf { it >= 0 }
            val json5 = obj.optString("json5")
            if (json5.isBlank()) null
            else CustomRules.UpsertInput(scope, appId, groupKey, json5)
        } catch (e: Throwable) {
            null
        }

    /** 删除自定义规则（target：{scope:"app"|"global",appId,groupKey}）。 */
    @JavascriptInterface
    fun customRuleRemoveAsync(targetJson: String?, cb: String?) {
        val cbName = cb ?: return
        val t =
            parseRuleTarget(targetJson)
                ?: run {
                    netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
                    return
                }
        appScope.launch {
            val json =
                try {
                    when (val r = CustomRules.remove(t.first, t.second, t.third)) {
                        is CustomRules.OpResult.Ok -> "{\"ok\":true}"
                        is CustomRules.OpResult.Err ->
                            "{\"ok\":false,\"error\":${WebUiState.jsonStr(r.reason)}}"
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "删除异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /** 单条启停（target：{scope,appId,groupKey,enable}——写组级配置覆盖）。 */
    @JavascriptInterface
    fun customRuleToggleAsync(targetJson: String?, cb: String?) {
        val cbName = cb ?: return
        val parsed =
            parseRuleTargetWithEnable(targetJson)
                ?: run {
                    netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
                    return
                }
        val (t, enable) = parsed
        appScope.launch {
            val json =
                try {
                    when (val r = CustomRules.setEnabled(t.first, t.second, t.third, enable)) {
                        is CustomRules.OpResult.Ok -> "{\"ok\":true}"
                        is CustomRules.OpResult.Err ->
                            "{\"ok\":false,\"error\":${WebUiState.jsonStr(r.reason)}}"
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.11 自定义规则「试一试」（#2156 实锤驱动）：对最近一张快照（或指定
     * snapshotId——快照选点入口带入）逐规则求值，返回命中报告 + 病灶指认。
     * payload：{scope:"app"|"global", appId, json5, snapshotId?}。
     */
    @JavascriptInterface
    fun customRuleTestAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) { runCustomRuleTest(payloadJson) }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "测试异常")}}"
                }
            netCb(cbName, json)
        }
    }

    private suspend fun runCustomRuleTest(payloadJson: String?): String {
        val obj =
            try {
                org.json.JSONObject(payloadJson ?: return "{\"ok\":false,\"error\":\"参数解析失败\"}")
            } catch (e: Throwable) {
                return "{\"ok\":false,\"error\":\"参数解析失败\"}"
            }
        val json5 = obj.optString("json5")
        if (json5.isBlank()) return "{\"ok\":false,\"error\":\"规则内容为空——先在表单里填好再试\"}"
        val scope = if (obj.optString("scope") == "global") "global" else "app"
        val appId = obj.optString("appId")
        val requested = obj.optLong("snapshotId", 0L)
        val snapId =
            if (requested > 0) {
                requested
            } else {
                Db.snapshotDao.queryAll().firstOrNull()?.id
                    ?: return "{\"ok\":false,\"error\":\"还没有快照——去广告页按【音量下键】拍一张（音量不会减小），回来再试\"}"
            }
        val snap =
            li.gkd.app.snapshot.SnapshotStore.getComplexSnapshot(snapId)
                ?: return "{\"ok\":false,\"error\":\"快照不存在或已清理——去广告页重新拍一张\"}"
        return CustomRuleTester.testGroupJson5(scope, appId, json5, snap)
    }

    private fun parseRuleTarget(targetJson: String?): Triple<String, String, Int>? =
        parseRuleTargetWithEnable(targetJson)?.first

    private fun parseRuleTargetWithEnable(targetJson: String?): Pair<Triple<String, String, Int>, Boolean>? =
        try {
            val obj = org.json.JSONObject(targetJson ?: return null)
            val scope = obj.optString("scope")
            val groupKey = obj.optInt("groupKey", Int.MIN_VALUE)
            if ((scope == "app" || scope == "global") && groupKey != Int.MIN_VALUE) {
                Triple(scope, obj.optString("appId", ""), groupKey) to obj.optBoolean("enable", true)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }

    // ───────── v2.1.12 订阅分类开关（#2165/#2166 实锤驱动——社区订阅作者
    // 默认只启用「开屏广告」分类，其余分类（分段广告-朋友圈广告/局部广告/
    // 全屏广告/功能类等）用户此前无处可开；本组桥方法把 GKD 原生分类开关
    // 能力接进 H5 规则页。读短查同步，写异步 netCb（v7.15.0 桥线程纪律）。─────────

    /** 订阅分类列表（每个启用中的远程订阅 + 全部分类的作者默认/覆写/生效态）。 */
    @JavascriptInterface
    fun subsCategoriesJson(): String =
        runBridge("{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}") {
            li.gkd.app.subscription.SubsCategoryControls.listJson()
        }

    /**
     * 设置分类开关（payload：{subsId, categoryKey, action:"on"|"off"|"follow"}——
     * follow=恢复作者默认，删除用户覆写行）。
     */
    @JavascriptInterface
    fun subsCategorySetAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val parsed =
            try {
                val obj = org.json.JSONObject(payloadJson.orEmpty())
                Triple(obj.optLong("subsId", -1L), obj.optInt("categoryKey", Int.MIN_VALUE), obj.optString("action"))
            } catch (_: Throwable) {
                null
            }
        if (parsed == null || parsed.first < 0 || parsed.second == Int.MIN_VALUE) {
            netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
            return
        }
        val (subsId, categoryKey, action) = parsed
        appScope.launch {
            val json =
                try {
                    li.gkd.app.subscription.SubsCategoryControls.setCategoryJson(subsId, categoryKey, action)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.47（#2913 后续轮）：删除订阅（payload：{subsId}）。
     *
     * 病灶：全桥 87 方法此前无任何订阅行删除入口——removedSeeds 漏网的孤儿
     * 订阅（#2913 设备的 86/233：URL 不在 knownUpdateUrls，自动移除不命中）
     * 永久卡死（每日更新失败 + 规则照常评估耗电），用户无自救路径。
     *
     * 保护规则在 [li.gkd.app.subscription.EmbeddedSubscriptions
     * .isUserRemovableSubscription]（现行种子 667 / 本地 #−2 / #−1 不可删）；
     * H5 侧按 subsCategoriesJson 的 removable 字段渲染入口（同一裁决）。
     */
    @JavascriptInterface
    fun subsRemoveAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val subsId =
            try {
                org.json.JSONObject(payloadJson.orEmpty()).optLong("subsId", Long.MIN_VALUE)
            } catch (_: Throwable) {
                Long.MIN_VALUE
            }
        if (subsId == Long.MIN_VALUE) {
            netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
            return
        }
        appScope.launch {
            val json =
                try {
                    li.gkd.app.subscription.SubsCategoryControls.removeSubscriptionJson(subsId)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /** 按应用搜索规则组（query 匹配应用名/包名；返回应用 + 全部组及三态开关状态）。 */
    @JavascriptInterface
    fun subsAppGroupsJson(query: String?): String =
        runBridge("{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}") {
            li.gkd.app.subscription.SubsCategoryControls.appGroupsJson(query.orEmpty())
        }

    /**
     * 设置单个规则组开关（payload：{subsId, appId, groupKey, action:"on"|"off"|"follow",
     * groupType?:2|3}——组级覆写优先级最高：分类默认关 + 组覆写开 = 生效开）。
     * v2.1.20（#2309）：groupType 可选分流（3=Global 组 → GlobalGroup 目标，
     * appId 不参与）；subsId 放开负值（本地自定义订阅 LOCAL=-2 与日志「禁用」
     * 同链路）——非法目标由配置服务给出可读错误，桥侧只拦 0/空 appId。
     */
    @JavascriptInterface
    fun subsGroupSetAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        data class GroupTarget(
            val subsId: Long,
            val appId: String,
            val groupKey: Int,
            val action: String,
            val groupType: Int,
        )

        val parsed =
            try {
                val obj = org.json.JSONObject(payloadJson.orEmpty())
                GroupTarget(
                    obj.optLong("subsId", 0L),
                    obj.optString("appId"),
                    obj.optInt("groupKey", Int.MIN_VALUE),
                    obj.optString("action"),
                    obj.optInt("groupType", 2),
                )
            } catch (_: Throwable) {
                null
            }
        if (parsed == null || parsed.subsId == 0L || parsed.appId.isBlank() ||
            parsed.groupKey == Int.MIN_VALUE
        ) {
            netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
            return
        }
        val t = parsed
        appScope.launch {
            val json =
                try {
                    li.gkd.app.subscription.SubsCategoryControls.setGroupJson(
                        t.subsId,
                        t.appId,
                        t.groupKey,
                        t.action,
                        t.groupType,
                    )
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.43 应用广告规则一键开（#2902/#2901/#2882/#2897——微信全家桶
     * 「所有都用不了」根因即广告类分类默认关）。payload：{subsId, appId}；
     * 只覆写广告四分类（开屏/局部/全屏/分段）的组为强制开，功能类等
     * 主动操作面不碰（详见 SubsCategoryControls.enableAppAdGroupsJson）。
     */
    @JavascriptInterface
    fun subsAppAdGroupsEnableAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        val parsed =
            try {
                val obj = org.json.JSONObject(payloadJson.orEmpty())
                Pair(obj.optLong("subsId", 0L), obj.optString("appId"))
            } catch (_: Throwable) {
                null
            }
        if (parsed == null || parsed.first == 0L || parsed.second.isBlank()) {
            netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
            return
        }
        val (subsId, appId) = parsed
        appScope.launch {
            val json =
                try {
                    li.gkd.app.subscription.SubsCategoryControls.enableAppAdGroupsJson(subsId, appId)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.29（#2431 按应用列表浏览）：分页拉取启用中订阅的应用清单
     * （payload：{offset?:number, limit?:number}——默认 0/30；返回
     * total/hasMore/apps[]，每应用含组统计 total/effective 与应用级
     * 覆写态 appOverride）。
     */
    /**
     * v2.1.31（#2466）：installedOnly=true 时只返回本机已安装应用（另保留
     * 强制启用行）。已安装包名快照 30s 缓存（2000+ 应用查询毫秒级，避免
     * 连点加载更多重复扫包）。旧版本 payload 不带 installedOnly——默认
     * false 全量，向后兼容。
     */
    /**
     * v2.1.35（用户实锤「只看本机应用打开显示是 0」根治）：
     * 旧实现 = JavaBridge 线程上裸调 PackageManager.getInstalledPackages(0)——
     * 三重脆弱点：① binder 大事务（几百应用的 PackageInfo 列表逼近 1MB
     * 事务上限）偶发 TransactionTooLargeException → catch 吞掉返回 emptySet
     * → **空集被 30s TTL 当有效结果缓存**（缓存投毒）→ H5 显示「共 0 款
     * 应用有规则（本机已装）」；② 该 binder 调用叠加 appListJson 的 DB
     * 查询超 runBridge 3s 限时 → 整体返回超时 fallback；③ 与引擎/白名单
     * 用的应用目录各自为政，冷启动首查必然吃一次全量 IPC。
     * 新实现三段式（对齐 GKD canonical 数据源）：
     * ① 主路 = AppInfoRepository.snapshot（引擎与白名单同一目录，常驻内存
     *   零 IPC，含可见性兜底/失败重试/多用户合并——PackageAppCatalog 全套
     *   防御白拿）；② 快照未就绪（冷启动早期）回落 PackageManager 直查
     *   ——但**空结果不缓存**（失败/异常不投毒 TTL 缓存，下次调用自然重试）；
     * ③ 缓存仅缓存非空结果且 TTL 内复用。
     */
    @Volatile private var installedPkgsCache: Pair<Long, Set<String>>? = null
    private fun installedPackageIds(): Set<String> {
        /* ① GKD canonical：AppInfoRepository 快照（AppCatalogSnapshot.apps =
         * 本用户 + 其他用户全量应用映射，引擎常驻维护，读路径零 binder IPC） */
        li.gkd.app.app.AppInfoRepository.snapshot?.apps?.keys
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        /* ② 快照未就绪回落直查（冷启动早期窗口）；③ 空结果不进缓存 */
        val cached = installedPkgsCache
        val now = System.currentTimeMillis()
        if (cached != null && now - cached.first < 30_000L) return cached.second
        val ids =
            try {
                app.packageManager.getInstalledPackages(0).mapNotNull { it?.packageName }.toSet()
            } catch (_: Throwable) {
                emptySet()
            }
        if (ids.isNotEmpty()) {
            installedPkgsCache = now to ids
        } else {
            /* v2.1.35：查询失败/异常 → 不缓存空集（旧版 30s 投毒正是
             * 「显示 0」的直接根因）；顺手请求目录刷新，下次进来即走快照 */
            installedPkgsCache = null
            try {
                li.gkd.app.app.AppInfoRepository.requestRefresh(source = "subsAppListInstalledFallback")
            } catch (_: Throwable) {
            }
        }
        return ids
    }

    @JavascriptInterface
    fun subsAppListJson(payloadJson: String?): String =
        runBridge("{\"ok\":false,\"error\":\"查询超时，请重试\"}") {
            val offset: Int
            val limit: Int
            val installedOnly: Boolean
            try {
                val obj = org.json.JSONObject(payloadJson.orEmpty())
                offset = obj.optInt("offset", 0).coerceAtLeast(0)
                limit = obj.optInt("limit", li.gkd.app.subscription.SubsCategoryControls.APP_LIST_PAGE_SIZE)
                installedOnly = obj.optBoolean("installedOnly", false)
            } catch (_: Throwable) {
                return@runBridge "{\"ok\":false,\"error\":\"参数解析失败\"}"
            }
            li.gkd.app.subscription.SubsCategoryControls.appListJson(
                offset,
                limit,
                installedOnly,
                if (installedOnly) installedPackageIds() else emptySet(),
            )
        }

    /**
     * v2.1.29（#2431 应用级总开关）：整应用一键停用/启用/恢复默认
     * （payload：{subsId, appId, action:"on"|"off"|"follow"}——底层
     * RuleSwitchTarget.App，停用后该应用全部规则组即刻退出引擎评估）。
     */
    @JavascriptInterface
    fun subsAppSetAsync(payloadJson: String?, cb: String?) {
        val cbName = cb ?: return
        data class AppTarget(
            val subsId: Long,
            val appId: String,
            val action: String,
        )

        val parsed =
            try {
                val obj = org.json.JSONObject(payloadJson.orEmpty())
                AppTarget(
                    obj.optLong("subsId", 0L),
                    obj.optString("appId"),
                    obj.optString("action"),
                )
            } catch (_: Throwable) {
                null
            }
        if (parsed == null || parsed.subsId == 0L || parsed.appId.isBlank()) {
            netCb(cbName, "{\"ok\":false,\"error\":\"参数解析失败\"}")
            return
        }
        val t = parsed
        appScope.launch {
            val json =
                try {
                    li.gkd.app.subscription.SubsCategoryControls.setAppJson(t.subsId, t.appId, t.action)
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "操作异常")}}"
                }
            netCb(cbName, json)
        }
    }

    // ───────── v2.1.5 从屏幕快照新增规则（GKD 快照路线——用户指令「参考GKD
    // 新增规则的功能怎么把它引入我们项目的模块」）─────────
    // GKD 的建规则主路线 = 快照选点：广告页按音量键拍屏（captureVolumeChange，
    // App 启动即注册）→ 快照入库（SnapshotStore）→ 本组桥方法把「快照列表 +
    // 可点选文字清单」交给 H5 → 用户点一下目标按钮文字 → 预填规则表单
    // （[text="…"] 与 GKD 生成形态一致）→ 既有 upsert 链路入本地订阅。
    // 读文件/DB 一律异步 netCb（v7.15.0 桥线程纪律），开关读写走 TTL 缓存语义。

    /** 音量键拍屏开关状态（快照选点入口的前置闸——GKD 同名设置）。 */
    @JavascriptInterface
    fun snapshotCaptureEnabled(): Boolean = settings.value.captureVolumeChange

    /** 音量键拍屏开关（规则页快照流程一键开/关——写设置，服务监听自动生效）。 */
    @JavascriptInterface
    fun setSnapshotCaptureEnabled(on: Boolean) {
        appScope.launch(Dispatchers.IO) {
            SettingsRepository.updateSettings { it.copy(captureVolumeChange = on) }
        }
    }

    /** v2.1.43 快照常开模式（#2904「最好把原来的常开加回来，默认30s关」）：
     * true = 不自动关（长期拍屏场景），false（默认）= 30s 自动关。 */
    @JavascriptInterface
    fun snapshotCaptureKeepOn(): Boolean = settings.value.captureVolumeKeepOn

    /** v2.1.43 常开开关（H5 快照面板切换——写设置，触发器侧自动清窗/起窗）。 */
    @JavascriptInterface
    fun setSnapshotCaptureKeepOn(on: Boolean) {
        appScope.launch(Dispatchers.IO) {
            SettingsRepository.updateSettings { it.copy(captureVolumeKeepOn = on) }
        }
    }

    /**
     * v2.1.44 拍后回流开关（#2927「截图之后马上跳转到 App 里，想连拍另一张
     * 都不行」）：true = 拍后自动回卫士直达规则页（v2.1.30 原语义）；
     * false（默认）= 拍后留在当前应用（连拍不被打断）。
     */
    @JavascriptInterface
    fun snapshotCaptureAutoReturn(): Boolean = settings.value.captureAutoReturn

    /** v2.1.44 拍后回流开关（H5 快照面板三态钮切换——写设置即刻生效）。 */
    @JavascriptInterface
    fun setSnapshotCaptureAutoReturn(on: Boolean) {
        appScope.launch(Dispatchers.IO) {
            SettingsRepository.updateSettings { it.copy(captureAutoReturn = on) }
        }
    }

    /**
     * v2.1.43 拍屏自动关截止时刻（epoch ms；0 = 无计时窗——未开启/常开）。
     * H5 快照面板实时倒计时数据源（每秒一次轻量同步读，无 DB 无 IO）。
     */
    @JavascriptInterface
    fun snapshotCaptureAutoOffAt(): Long =
        if (settings.value.captureVolumeKeepOn) 0L
        else li.gkd.app.snapshot.VolumeCaptureFlow.autoOffDeadline()

    /** 快照列表（最近 20 条：id/appId/appLabel/at——id 为捕获时刻毫秒）。 */
    @JavascriptInterface
    fun snapshotListAsync(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) { buildSnapshotListJson() }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "读取快照失败")}}"
                }
            netCb(cbName, json)
        }
    }

    private suspend fun buildSnapshotListJson(): String {
        val snaps = Db.snapshotDao.queryAll().take(20)
        val apps = li.gkd.app.app.AppInfoRepository.snapshot?.apps ?: emptyMap()
        val sb = StringBuilder("{\"ok\":true,\"items\":[")
        snaps.forEachIndexed { i, s ->
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(s.id)
            sb.append(",\"appId\":").append(WebUiState.jsonStr(s.appId))
            sb.append(",\"appLabel\":").append(WebUiState.jsonStr(apps[s.appId]?.name ?: s.appId))
            sb.append(",\"activity\":").append(WebUiState.jsonStr(s.activityId ?: ""))
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    /** 单条快照的可点选文字清单（去重、面积升序——点一下即预填规则表单）。 */
    @JavascriptInterface
    fun snapshotNodesAsync(id: Long, cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    val snap = li.gkd.app.snapshot.SnapshotStore.getComplexSnapshot(id)
                    if (snap == null) {
                        "{\"ok\":false,\"error\":\"快照不存在或已清理——去广告页按音量下键重新拍一张\"}"
                    } else {
                        val apps = li.gkd.app.app.AppInfoRepository.snapshot?.apps ?: emptyMap()
                        val picks = SnapshotRulePicks.picksOf(snap.nodes)
                        val sb = StringBuilder("{\"ok\":true")
                        sb.append(",\"appId\":").append(WebUiState.jsonStr(snap.appId))
                        sb.append(",\"appLabel\":").append(WebUiState.jsonStr(apps[snap.appId]?.name ?: snap.appId))
                        sb.append(",\"captureAt\":").append(if (snap.id > 1_000_000_000_000L) snap.id else 0L)
                        sb.append(",\"nodes\":[")
                        picks.forEachIndexed { i, p ->
                            if (i > 0) sb.append(',')
                            sb.append("{\"text\":").append(WebUiState.jsonStr(p.text))
                            sb.append(",\"desc\":").append(p.fromDesc)
                            sb.append(",\"clickable\":").append(p.clickable)
                            sb.append(",\"w\":").append(p.width)
                            sb.append(",\"h\":").append(p.height)
                            /* v2.1.40 图标候选三字段：iconOnly（无文字/描述的
                             * 可点小图标钮——快照选点列表「图标」区数据源）、
                             * vid（有控件 id 时 H5 生成 [vid=…] 图标控件钮规则）、
                             * name（类名末段——H5 展示 + 无 vid 源码模式兜底）。 */
                            if (p.iconOnly) sb.append(",\"iconOnly\":true")
                            if (p.vid != null) sb.append(",\"vid\":").append(WebUiState.jsonStr(p.vid))
                            if (p.name != null) sb.append(",\"name\":").append(WebUiState.jsonStr(p.name))
                            sb.append('}')
                        }
                        sb.append("]}")
                        sb.toString()
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "读取节点失败")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.40 快照节点树浏览（GKD 快照模块引入 + 原生 UI 美化——用户指令
     * 「可以根据 GKD 源码进行新增功能模块，但是要对其原生 UI 进行美化」）。
     * GKD 上游快照页的核心能力是整棵节点树检查器；本项目 H5 化为「快照选点
     * → 浏览整棵树」折叠区。输出按 NodeInfo.id/pid 重建的树（形态闸：深度
     * ≤4 / 每层子节点≤12 / 总量≤200——防 H5 渲染超大树掉帧），每节点带
     * vid/text/desc/name/尺寸/clickable——文字档、描述档、图标控件档三路
     * 预填与 picks 清单同源。netCb 异步回调（与 snapshotNodesAsync 同签名
     * 纪律：数据参数在前、回调名殿后）。
     */
    @JavascriptInterface
    fun snapshotTreeAsync(id: Long, cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    val snap = li.gkd.app.snapshot.SnapshotStore.getComplexSnapshot(id)
                    if (snap == null) {
                        "{\"ok\":false,\"error\":\"快照不存在或已清理\"}"
                    } else {
                        val apps = li.gkd.app.app.AppInfoRepository.snapshot?.apps ?: emptyMap()
                        val sb = StringBuilder("{\"ok\":true")
                        sb.append(",\"appId\":").append(WebUiState.jsonStr(snap.appId))
                        sb.append(",\"appLabel\":").append(WebUiState.jsonStr(apps[snap.appId]?.name ?: snap.appId))
                        sb.append(",\"tree\":[")
                        li.gkd.app.snapshot.SnapshotTreeRender.appendNodes(sb, snap.nodes)
                        sb.append("]}")
                        sb.toString()
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "读取节点树失败")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.41 快照点选·截图本体（用户实锤「拍屏识别不到按钮」根治——
     * v2.1.40 快照选择器只有文字清单，图标/无字钮不进 SnapshotRulePicks
     * 形态闸就永不可见）。返回快照截图的 base64 JPEG（长边 ≤720px 降采样，
     * q80——单张约 40~90KB，WebView data URL 直显零临时文件），w/h 为
     * 截图原始像素尺寸（H5 相对坐标换算基准，与节点 bounds 同一坐标系）。
     * netCb 异步回调（数据参数在前、回调名殿后——与 snapshotNodesAsync
     * 同签名纪律）。
     */
    @JavascriptInterface
    fun snapshotImageAsync(id: Long, cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) {
                        val file = li.gkd.app.snapshot.SnapshotStore.screenshotFile(id)
                        if (!file.isFile) {
                            "{\"ok\":false,\"error\":\"这张快照没有截图文件——重新拍一张试试\"}"
                        } else {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.absolutePath, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                "{\"ok\":false,\"error\":\"截图文件损坏——重新拍一张\"}"
                            } else {
                                val longSide = maxOf(bounds.outWidth, bounds.outHeight)
                                var sample = 1
                                while (longSide / (sample * 2) >= 720) sample *= 2
                                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                                val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                                if (bmp == null) {
                                    "{\"ok\":false,\"error\":\"截图解码失败\"}"
                                } else {
                                    val bos = java.io.ByteArrayOutputStream()
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos)
                                    bmp.recycle()
                                    val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                                    val sbImg = StringBuilder("{\"ok\":true,\"img\":\"data:image/jpeg;base64,")
                                    sbImg.append(b64).append("\",\"w\":").append(bounds.outWidth)
                                    sbImg.append(",\"h\":").append(bounds.outHeight).append("}")
                                    sbImg.toString()
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "读取截图失败") + "}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.41 快照点选·点位查节点（GKD 快照检查器核心交互 H5 化）。H5 在
     * 截图上点一下 → 相对坐标（0..1，除以显示尺寸——与缩放/分辨率解耦）
     * → SnapshotPickSupport.hitPicks（SnapshotNodeTree.hit 同源命中算法：
     * 含该点节点集合 → 剔除祖先容器 → 面积升序；落空时近邻兜底）→
     * 候选链 JSON（每项带 mode 建规则属性面：text/desc/vid/shape——shape
     * 为三面全无的结构选择器（类名+尺寸±24px+可锚定带 vid 祖先），
     * 任何截图上看得见、无障碍树里摸得着的按钮都能选）。
     */
    @JavascriptInterface
    fun snapshotHitAsync(
        id: Long,
        relX: Double,
        relY: Double,
        cb: String?,
    ) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    val snap = li.gkd.app.snapshot.SnapshotStore.getComplexSnapshot(id)
                    if (snap == null) {
                        "{\"ok\":false,\"error\":\"快照不存在或已清理——去广告页按音量下键重新拍一张\"}"
                    } else {
                        val result = li.gkd.app.snapshot.SnapshotPickSupport.hitPicks(snap, relX, relY)
                        val apps = li.gkd.app.app.AppInfoRepository.snapshot?.apps ?: emptyMap()
                        val sb = StringBuilder("{\"ok\":true")
                        sb.append(",\"kind\":").append(WebUiState.jsonStr(result.kind))
                        sb.append(",\"appId\":").append(WebUiState.jsonStr(snap.appId))
                        sb.append(",\"appLabel\":").append(WebUiState.jsonStr(apps[snap.appId]?.name ?: snap.appId))
                        sb.append(",\"screenW\":").append(result.screenW)
                        sb.append(",\"screenH\":").append(result.screenH)
                        sb.append(",\"picks\":[")
                        result.picks.forEachIndexed { i, p ->
                            if (i > 0) sb.append(',')
                            sb.append("{\"mode\":").append(WebUiState.jsonStr(p.mode))
                            if (p.text != null) sb.append(",\"text\":").append(WebUiState.jsonStr(p.text))
                            if (p.desc != null) sb.append(",\"desc\":").append(WebUiState.jsonStr(p.desc))
                            if (p.vid != null) sb.append(",\"vid\":").append(WebUiState.jsonStr(p.vid))
                            if (p.name != null) sb.append(",\"name\":").append(WebUiState.jsonStr(p.name))
                            if (p.shapeSelector != null) sb.append(",\"shapeSelector\":").append(WebUiState.jsonStr(p.shapeSelector))
                            if (p.anchorVid != null) sb.append(",\"anchorVid\":").append(WebUiState.jsonStr(p.anchorVid))
                            sb.append(",\"clickable\":").append(p.clickable)
                            sb.append(",\"visible\":").append(p.visibleToUser)
                            sb.append(",\"left\":").append(p.left)
                            sb.append(",\"top\":").append(p.top)
                            sb.append(",\"right\":").append(p.right)
                            sb.append(",\"bottom\":").append(p.bottom)
                            sb.append(",\"w\":").append(p.width)
                            sb.append(",\"h\":").append(p.height)
                            sb.append(",\"childCount\":").append(p.childCount)
                            sb.append(",\"depth\":").append(p.depth)
                            sb.append('}')
                        }
                        sb.append("]}")
                        sb.toString()
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "点选查询失败") + "}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.15 删除单条快照（快照列表的删除按钮——netCb 异步回调，签名与
     * [snapshotNodesAsync] 完全镜像：数据参数在前、回调名殿后，H5 netCall
     * `AndroidApp.snapshotDeleteAsync(id, cbName)`）。列表数据从
     * Db.snapshotDao 取 Snapshot 行（[SnapshotStore.delete] 需要 Snapshot
     * 对象而非裸 id——按 id 查列表命中即删，文件+DB 行同事务清理）。
     * 正被自定义规则引用（snapshotId）不阻断删除：快照仅是建规则的原材料，
     * 规则入库时已拷贝选择器文本，删除快照不影响既有规则。
     * 成功 `{"ok":true}`；失败 `{"ok":false,"error":"…"}`。
     */
    @JavascriptInterface
    fun snapshotDeleteAsync(id: Long, cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) {
                        val snapshot = Db.snapshotDao.queryAll().find { it.id == id }
                        if (snapshot == null) {
                            "{\"ok\":false,\"error\":\"快照不存在或已被删除\"}"
                        } else {
                            li.gkd.app.snapshot.SnapshotStore.delete(snapshot)
                            "{\"ok\":true}"
                        }
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "删除快照失败")}}"
                }
            netCb(cbName, json)
        }
    }

    /**
     * v2.1.15 删除快照的契约字面重载（cb 前 id 后）。H5 既有 netCall 约定
     * 数据参数在前、回调名殿后（上方主签名），本重载兜底「回调名在前」的
     * 直调形态——JavaBridge 按参数类型精确解析（回调名恒为非数字字符串，
     * 两形态互不歧义）。
     */
    @JavascriptInterface
    fun snapshotDeleteAsync(cb: String?, id: Long) {
        snapshotDeleteAsync(id, cb)
    }

    /**
     * v2.1.19 清空全部快照（反馈 #2254「希望能增加快照一键删除功能」——
     * 逐张左滑删除对快照攒多的用户太累，一键清空收尾）。与
     * [snapshotDeleteAsync] 同语义：文件 + DB 行同事务清理；正被自定义
     * 规则引用不阻断（快照仅是建规则的原材料，规则入库时已拷贝选择器
     * 文本）。返回 `{"ok":true,"count":N}`；失败 `{"ok":false,"error":"…"}`。
     */
    @JavascriptInterface
    fun snapshotClearAsync(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json =
                try {
                    withContext(Dispatchers.IO) {
                        val snapshots = Db.snapshotDao.queryAll()
                        var count = 0
                        for (snapshot in snapshots) {
                            li.gkd.app.snapshot.SnapshotStore.delete(snapshot)
                            count++
                        }
                        "{\"ok\":true,\"count\":$count}"
                    }
                } catch (e: Throwable) {
                    "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "清空快照失败")}}"
                }
            netCb(cbName, json)
        }
    }

    // ───────── v2.1.23 订阅手动同步（反馈 #2363「订阅更新说会自动更新，
    // 但是不知道什么时候更新，希望增加手动更新按钮」）─────────
    /** 立即拉起一次社区订阅刷新（不等每日自动节拍）。
     *
     * 复用 [li.gkd.app.subscription.SubscriptionRepository.refresh]（与自动
     * 同步同一链路：多源清单拉取 + 校验 + 落库 + 引擎热生效）；Busy（自动
     * 同步恰好在途）如实返回「稍候」而非排队——订阅刷新非紧急操作，绝不
     * 叠任务。返回 updated=本次刷新实际变动的规则数（0=已是最新）。
     * 与 refreshSubscriptionsOnLauncher 的 nextUpdateSubsTime 节拍互不
     * 影响（手动同步不重置自动节拍——两通道各走各的）。 */
    @JavascriptInterface
    fun subscriptionRefreshAsync(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json = try {
                when (val result = li.gkd.app.subscription.SubscriptionRepository.refresh()) {
                    is li.gkd.app.subscription.SubscriptionResult.Busy ->
                        "{\"ok\":false,\"error\":\"订阅同步正在进行中，请稍候\"}"
                    is li.gkd.app.subscription.SubscriptionResult.Success ->
                        "{\"ok\":true,\"updated\":${result.count}}"
                    is li.gkd.app.subscription.SubscriptionResult.Failure ->
                        "{\"ok\":false,\"error\":${WebUiState.jsonStr(result.message())}"
                }
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":${WebUiState.jsonStr(e.message ?: "同步异常，请稍后重试")}}"
            }
            netCb(cbName, json)
        }
    }

    // ───────── 应用内更新（三源清单 + SHA-256 校验 + 页内进度）─────────

    /** 检查更新：UpdateClient 多源清单 → 7.15.14 页面格式（含镜像通道）
     *
     * v8.1.1：镜像链改为【清单声明优先】（apkMirrors——服务端可控，改镜像
     * 不必发新版客户端）；清单无镜像时回退 v8.0.9 客户端本地拼装（ghfast/
     * gh-proxy 代理）。全部镜像同字节同源（仓库 dist 归档 / GitHub 代理），
     * 下载侧 SHA-256 + 签名双闸验收。
     *
     * v8.2.1 镜像前置（用户实锤「点下载后一段时间没在下载」主根因）：
     * 此前 apkUrl（github.com Release——大陆 DNS 黑洞 20.6.7.17 风险、连接
     * 超时前零字节零反馈）居首位，健康 jsDelivr 镜像殿后——Compose 路径
     * v8.2.0 已改（UpdateClient.downloadResumable），WebView 路径（用户
     * 实际路径）漏改。本版对齐：镜像在前、官方殿后兜底。 */
    @JavascriptInterface
    fun netGetUpdateAsync(cb: String?) {
        val cbName = cb ?: return
        appScope.launch {
            val json = try {
                /* v2.1.1：在途共享——MainActivity 预热线冷启动已发起的检查直接
                 * 加入（零重发）；已完成/无预热则全新发起（手动检查永远新鲜）。 */
                val v = UpdateClient.fetchUpdateShared(appScope)
                /* v8.2.10：发现新版本事件进引擎总日志（用户指令「把[新版本通知]
                 * 放到每个用户的总日志去」）——不再独立建 Issue，改为一条引擎
                 * 事件日志，随该设备的归并总日志 Issue（72h 自动/手动上传）
                 * 送达；每版本每安装只记一次（kv updLogVer 钉，防日志膨胀）。 */
                runCatching { logUpdateFoundOnce(v) }
                /* v2.1.54：记住清单对安装包的声明（版本号/大小/哈希）——
                 * 下载完成后的四重校验与安装闸据此核对包身份；跨进程死亡
                 * 持久化（已下载未安装的包重启后仍可被校验）。 */
                runCatching { UpdateDownload.rememberVersion(v) }
                val mirrors =
                    if (v.apkMirrors.isNotEmpty()) {
                        buildList {
                            addAll(v.apkMirrors)
                            if (v.apkUrl.isNotEmpty()) add(v.apkUrl)
                        }
                    } else {
                        buildList {
                            // v2.1.44 死道剪除：ghfast.top（整域 000）/gh.ddlc.top
                            // （恒 429）已从回退拼装链移除——镜像链与清单侧
                            // update_manifest.py 同序（Gitee Release 直链首道
                            // + gh-proxy 备线），官方 apkUrl 恒殿后兜底。
                            val tag = v.releaseTag ?: ""
                            val fileName = "adshield-v${v.versionName}.apk"
                            if (tag.matches(Regex("^v\\d+\\.\\d+\\.\\d+$"))) {
                                add("https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/$tag/$fileName")
                                add("https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/$fileName")
                            }
                            if (v.apkUrl.isNotEmpty()) {
                                add("https://gh-proxy.com/${v.apkUrl}")
                                add(v.apkUrl)
                            }
                        }
                    }
                buildString {
                    append("{\"ok\":true,\"hasRelease\":true")
                    append(",\"tag\":").append(WebUiState.jsonStr(v.releaseTag ?: ""))
                    append(",\"notes\":").append(WebUiState.jsonStr(v.releaseNotes ?: ""))
                    append(",\"publishedAt\":").append(WebUiState.jsonStr(v.publishedAt))
                    append(",\"url\":").append(WebUiState.jsonStr("https://github.com/xiaobaiba999/Skip-Ad/releases/tag/${v.releaseTag ?: ""}"))
                    append(",\"versionName\":").append(WebUiState.jsonStr(v.versionName))
                    append(",\"versionCode\":").append(v.versionCode)
                    append(",\"apkUrl\":").append(WebUiState.jsonStr(v.apkUrl))
                    append(",\"apkMirrors\":[")
                    var first = true
                    for (m in mirrors) {
                        if (!first) append(",")
                        first = false
                        append(WebUiState.jsonStr(m))
                    }
                    append("]")
                    append(",\"apkFileName\":").append(WebUiState.jsonStr("adshield-v${v.versionName}.apk"))
                    append(",\"apkMB\":").append(v.apkSize / 1048576.0.let { Math.round(it * 100.0) / 100.0 })
                    append(",\"apkSize\":").append(v.apkSize)
                    append(",\"apkDigest\":").append(
                        if (v.apkSha256.isNullOrEmpty()) "\"\"" else WebUiState.jsonStr("sha256:${v.apkSha256}"),
                    )
                    append("}")
                }
            } catch (e: Throwable) {
                // v8.1.2：清单检查失败分类（v8.0.7 Connection reset 事故复盘——
                // 不再把英文技术文本透给 UI）。内部日志保留准确原因（每通道失败
                // 已由 logNetworkFailure 记录；最终失败在此分类后随 errorKind 上报）。
                val classified = UpdateCheckFailures.classify(e)
                if (e is Exception) {
                    runCatching { logNetworkFailure("Update check failed (${classified.kind})", e) }
                }
                "{\"ok\":false,\"errorKind\":${WebUiState.jsonStr(classified.kind.name)}" +
                    ",\"error\":${WebUiState.jsonStr(classified.label)}}"
            }
            netCb(cbName, json)
        }
    }

    /** v8.2.10：发现新版本 → 引擎日志一条（每版本每安装一次；进总日志非独立 Issue）。 */
    private fun logUpdateFoundOnce(v: li.gkd.app.network.NewVersion) {
        val ver = v.versionName
        if (ver.isBlank() || v.versionCode <= META.versionCode) return
        val prefs = kvPrefs()
        if (prefs.getString("updLogVer", null) == ver) return
        prefs.edit().putString("updLogVer", ver).apply()
        EngineEventLogWriter.log(
            kind = "update_found",
            message = "🔔 发现新版本 v$ver（顶部横幅已提示，下载见「版本」页）",
        )
    }

    /** 页内下载（v8.1.1：多源断点续传引擎；urls 为 JSON 数组）。 */
    @JavascriptInterface
    fun startUpdateDownload(urlsJson: String?, digest: String?, sizeBytes: Long): String {
        if (urlsJson.isNullOrBlank()) return "{\"ok\":false,\"error\":\"下载链接为空\"}"
        return UpdateDownload.start(urlsJson, digest, sizeBytes)
    }

    /** v2.1.2：取消在途下载（断点保留）——「卡在下载中/正在连接下载源」的
     * 一键逃生通道（用户实锤 2.1.0 下载永滞连接期且无任何退出手段）。 */
    @JavascriptInterface
    fun cancelUpdateDownload(): String =
        if (UpdateDownload.cancel()) {
            "{\"ok\":true}"
        } else {
            "{\"ok\":false,\"error\":\"当前没有进行中的下载\"}"
        }

    @JavascriptInterface
    fun updateProgress(): String = UpdateDownload.progressJson()

    @JavascriptInterface
    fun installUpdate(): String {
        val file = UpdateDownload.targetFile()
        if (!file.exists()) return "{\"ok\":false,\"error\":\"安装包不存在，请重新下载\"}"
        /* v2.1.54 安装闸：只安装「四重校验通过且文件戳一致」的包（大小/SHA-256/
         * 包名版本/签名信任链）。桥线程只核对文件戳——无戳（如进程重启后遗留的
         * 已下载包）则转异步校验，H5 轮询到 done 后再点安装。 */
        if (!UpdateDownload.isVerified(file)) {
            UpdateDownload.verifyAsync()
            return "{\"ok\":false,\"reason\":\"verifying\",\"error\":\"正在校验安装包，请稍候再点安装\"}"
        }
        // v8.2.4：安装授权预检（12h 反馈 #1227「无法弹出安装」——HONOR Android 10
        // 实锤。此前仅靠 tryStartActivity 的异常回退：权限未授予时多数 ROM
        // 静默不弹安装器或抛 ActivityNotFoundException，用户只看到「拉起失败」
        // 却不知如何自救。现在预检 canRequestPackageInstalls()，未授权时返回
        // needPerm 让 JS 引导用户直达「安装未知应用」授权页（一步回来即可装）。
        if (android.os.Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            return "{\"ok\":false,\"reason\":\"needPerm\",\"error\":\"缺少「安装未知应用」授权：点下方按钮去授权（一步返回即可安装）\"}"
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val ok = tryStartActivitySafe(intent)
        return if (ok) "{\"ok\":true}" else "{\"ok\":false,\"error\":\"无法拉起安装（请允许安装未知应用）\"}"
    }

    /** v8.2.4：直达本应用的「安装未知应用」授权页（#1227 引导闭环）。 */
    @JavascriptInterface
    fun openInstallPerm(): String {
        if (android.os.Build.VERSION.SDK_INT < 26) return "{\"ok\":true}"
        val direct = try {
            val uri = Uri.parse("package:${app.packageName}")
            startActivitySafe(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            false
        }
        if (direct) return "{\"ok\":true}"
        // 个别 ROM 无该 Settings action：回落通用安全设置页
        val fallback = try {
            startActivitySafe(
                Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            false
        }
        return if (fallback) "{\"ok\":true,\"fallback\":true}" else "{\"ok\":false}"
    }

    /**
     * v2.1.54 原生 Toast 桥：H5 操作反馈直通系统 Toast（android.widget.Toast）。
     * 系统 Toast 由 system_server 进程渲染，不占 WebView 的 JS 线程与渲染
     * 管线——页内 H5 toast 在列表重渲染、大段 HTML 拼接、样式重算阻塞时会
     * 迟到甚至丢失，这正是「提示不如别人快」的直接原因。桥线程只做参数
     * 整理，展示切主线程；无桥环境（浏览器预览）由 H5 回退页内实现。
     */
    @JavascriptInterface
    fun showToast(text: String?) {
        val msg = text?.trim().orEmpty()
        if (msg.isEmpty()) return
        appScope.launch {
            android.widget.Toast.makeText(app, msg.take(120), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    @JavascriptInterface
    fun openUrl(url: String?) {
        if (url.isNullOrBlank()) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.tryStartActivity(intent)
        } catch (_: Throwable) {
        }
    }

    /**
     * v2.1.41 特权服务状态（用户指令「把GKD的特权服务模块拿来放在功能
     * 模块里，对其UI进行优化」——引擎特权优先链（privilege.tap → a11y
     * 手势回退）v2.1.29 起就在，本桥把连接面暴露给 H5 功能模块页）。
     * 三态：connected（已连接，坐标类动作走特权通道）/ desired（已断开
     * ·期望连接——恢复中）/ off（未连接）。
     */
    @JavascriptInterface
    fun privilegeStatusAsync(cb: String?) {
        val cbName = cb ?: return
        val json =
            try {
                val status = li.gkd.app.priv.privilegeServiceStatusFlow.value
                val s =
                    when (status) {
                        li.gkd.app.priv.PrivilegeServiceStatus.Connected -> "connected"
                        li.gkd.app.priv.PrivilegeServiceStatus.DisconnectedDesired -> "desired"
                        else -> "off"
                    }
                "{\"ok\":true,\"status\":\"" + s + "\"}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "读取特权服务状态失败") + "}"
            }
        appScope.launch { netCb(cbName, json) }
    }

    /** v2.1.42 打开特权服务连接页（原生 PrivilegeScaffold——GKD 特权服务
     * 页同一组件：ROOT/ADB（无线配对）/手动/外部 四通道分类，品牌绿主题）。
     *
     * v2.1.41 召回根因修复（#2858 实锤「点击报跳转失败」）：旧实现从
     * Application 上下文 startActivity 却缺 FLAG_ACTIVITY_NEW_TASK——
     * 非Activity上下文启动必抛 AndroidRuntimeException，tryStartActivity
     * 捕获后 toast「跳转失败\nCalling startActivity() from outside…」，
     * 特权服务入口在全设备从未可用。修复：①Intent 显式加
     * FLAG_ACTIVITY_NEW_TASK（非 Activity 上下文硬性要求，与 openUrl/
     * openNotifSettings 同规约）；②返回启动结果 JSON（H5 侧失败时给
     * 用户可行动提示，不再只靠原生 toast）。 */
    @JavascriptInterface
    fun privilegeOpen(): String {
        return try {
            val intent =
                Intent(app, li.gkd.app.ui.PrivilegeServiceActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = tryStartActivitySafe(intent)
            if (ok) "{\"ok\":true}" else "{\"ok\":false,\"error\":\"拉起连接页失败\"}"
        } catch (e: Throwable) {
            LogUtils.e("open PrivilegeServiceActivity failed", e)
            "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "拉起失败") + "}"
        }
    }

    /** v2.1.55 规则 / 应用两个原生页的入口（H5 功能页「规则」「应用」两行）。 */
    @JavascriptInterface
    fun openRules(): String = openModuleActivity("规则") { Intent(app, li.gkd.app.ui.module.RulesActivity::class.java) }

    @JavascriptInterface
    fun openApps(): String = openModuleActivity("应用") { Intent(app, li.gkd.app.ui.module.AppsActivity::class.java) }

    private fun openModuleActivity(label: String, build: () -> Intent): String {
        return try {
            val ok = tryStartActivitySafe(build().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (ok) "{\"ok\":true}" else "{\"ok\":false,\"error\":\"拉起${label}页失败\"}"
        } catch (e: Throwable) {
            LogUtils.e("open $label page failed", e)
            "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "拉起失败") + "}"
        }
    }

    /**
     * v2.1.55 系统当前是否为夜间模式——H5「跟随系统」的数据源（与原生页
     * 同一口径：Configuration.uiMode）。WebView 不支持 prefers-color-scheme
     * 或其取值与系统不一致时，以这里为准。只读一次配置，不在桥线程做 IO。
     */
    @JavascriptInterface
    fun systemNightMode(): Boolean =
        (app.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** v2.1.41 停止特权服务（priv.kit Privilege.shutdownServer——serverState
     * 转 null 后 privilegeServiceStatusFlow 即回落未连接态；恢复链随
     * desiredEnabled（UI 层管理）不再重连）。 */
    @JavascriptInterface
    fun privilegeStopAsync(cb: String?) {
        val cbName = cb ?: return
        val json =
            try {
                priv.kit.core.Privilege.shutdownServer()
                "{\"ok\":true}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "停止失败") + "}"
            }
        appScope.launch { netCb(cbName, json) }
    }

    /**
     * v2.1.41 常驻通知模块信息（H5 功能模块页数据源）：开关态 + 通知权限
     * + 自定义标题/文案（GKD 同款设置面 useCustomNotifText/customNotifTitle/
     * customNotifText——StatusService 前台通知实时反映）。
     */
    @JavascriptInterface
    fun notifInfoAsync(cb: String?) {
        val cbName = cb ?: return
        val json =
            try {
                val st = SettingsRepository.settings.value
                "{\"ok\":true" +
                    ",\"enabled\":" + st.enableStatusService +
                    ",\"perm\":" + notifPermGranted() +
                    ",\"title\":" + WebUiState.jsonStr(st.customNotifTitle) +
                    ",\"text\":" + WebUiState.jsonStr(st.customNotifText) +
                    ",\"useCustom\":" + st.useCustomNotifText + "}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "读取通知设置失败") + "}"
            }
        appScope.launch { netCb(cbName, json) }
    }

    /** v2.1.41 常驻通知自定义文案（空 text = 回默认文案）。 */
    @JavascriptInterface
    fun setNotifCustomAsync(
        title: String?,
        text: String?,
        cb: String?,
    ) {
        val cbName = cb ?: return
        val json =
            try {
                val t = (title ?: "").trim().take(24)
                val x = (text ?: "").trim().take(40)
                SettingsRepository.updateSettings {
                    it.copy(
                        customNotifTitle = t.ifEmpty { "开屏卫士" },
                        customNotifText = x,
                        useCustomNotifText = x.isNotEmpty(),
                        useCustomNotifSubtitle = x.isNotEmpty(),
                    )
                }
                "{\"ok\":true}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + WebUiState.jsonStr(e.message ?: "保存失败") + "}"
            }
        appScope.launch { netCb(cbName, json) }
    }

    private companion object {
        const val CHANNEL_WEBUI = "webui"

        /** v2.1.16 开关回弹根治：影响 state JSON 的 setStateBool 键——写后
         * 强制刷新 memo 并推送新鲜 state（见 setStateBool 尾部注释）。 */
        val H5_STATE_KEYS =
            setOf(
                "popupShield",
                "learning",
                "hideRecents",
                "actionToast",
                "actionToastCompact",
                "actionToastClassic",
                "matchAllowMode",
                "statusService",
            )
    }
}

/**
 * 页内更新下载状态机（v8.1.1 重构：断点续传多源引擎驱动）。
 * 下载走 UpdateDownloader——Range 续传 + ETag 一致性 + 停滞闸 + 失败自动切换；
 * 全部源同字节同源（Release / 仓库 dist 归档 / GitHub 代理），SHA-256 + 大小
 * 完整性闸全过后原子落位；取消/中断保留 .part 断点，重试从断点继续。
 *
 * ── v2.1.2 三大根治（用户实锤「2.1.0 下载一直卡在下载中，正在连接下载源」
 *    + 「弹窗导致首页卡顿」——v8.2.0~v2.1.1 六轮修补未触及的三条结构根因）──
 * 1. **下载引擎整体离开主线程**：旧实现 `appScope.launch {}`（MainScope）把
 *    每 64KB 块的 RandomAccessFile 写盘、part.length() 文件状态查询、SHA-256
 *    全文件校验、rename/copy 全部跑在 Android 主线程——下载/校验期间整个
 *    App UI（Compose 宿主 + WebView 渲染）被磁盘 IO 反复卡死，这正是
 *    「版本更新导致首页卡顿」的真身（Google 官方守则：长任务必须离开 UI 线程）。
 *    现在 `launch(Dispatchers.IO)`——主线程零磁盘 IO。
 * 2. **连接看门狗**：OkHttp 的 DNS 解析不受 connectTimeout 约束且下载客户端
 *    callTimeout=∞（大文件不能用整体超时），代理域名 DNS 黑洞时「connecting」
 *    阶段可无限挂起，且旧实现无任何逃生通道（按钮永滞「下载中」禁用，唯一
 *    出路是强行停止 App）。现在看门狗每秒检查：state 仍为 connecting 且距
 *    上次进度事件（connecting 事件 / 换源事件 / 首块）超过 30s → 主动取消
 *    （断点保留）→ state=failed 带明确原因。连接阶段从「无限黑盒」变为
 *    「有位置、有秒数、有上限、可取消」。
 * 3. **用户取消通道**：`cancelUpdateDownload` 桥方法（断点保留、UI 恢复
 *    「重新下载」）——任何卡顿场景用户都有一键退出，绝不再需要杀 App。
 */
private object UpdateDownload {
    @Volatile var state: String = "idle" // idle/connecting/running/verifying/done/failed
    @Volatile var bytes: Long = 0
    @Volatile var total: Long = 0
    @Volatile var speed: Long = 0
    @Volatile var sourceLabel: String = ""
    @Volatile var sourceIndex: Int = 0
    @Volatile var sourceCount: Int = 0
    @Volatile var resuming: Boolean = false
    @Volatile var switching: String = ""
    @Volatile var err: String = ""

    /** v2.1.54：致命失败（完整性/身份/签名校验未通过——安装包已删除，
     * 「断点已保留」类文案不适用）。 */
    @Volatile var fatal: Boolean = false

    /** v2.1.54：四重校验通过时的文件戳（长度:修改时间）——安装闸只认戳一致的文件。 */
    @Volatile private var verifiedStamp: String? = null

    /** v2.1.54：在途异步校验句柄（无戳文件转校验时防重入）。 */
    @Volatile private var verifyJob: Job? = null

    /** v2.1.54：清单对安装包的声明（版本号；大小/哈希随下载任务传入）。 */
    @Volatile private var expectedVersionCode: Int = 0

    fun stampOf(file: File): String = file.length().toString() + ":" + file.lastModified()

    private fun kvPrefs(): android.content.SharedPreferences =
        app.getSharedPreferences("webui_kv", Context.MODE_PRIVATE)

    /** 安装闸：文件存在、戳一致即视为已通过四重校验（目录为应用私有，仅本应用可写）。 */
    fun isVerified(file: File): Boolean = verifiedStamp?.let { it == stampOf(file) } == true

    /** v2.1.54：清单声明记忆（跨进程持久化，供下载完成校验与重启后补校验）。 */
    fun rememberVersion(v: li.gkd.app.network.NewVersion) {
        expectedVersionCode = v.versionCode
        appScope.launch(Dispatchers.IO) {
            runCatching { kvPrefs().edit().putInt("updExpCode", v.versionCode).apply() }
        }
    }

    /** 下载任务声明（哈希/大小）持久化——进程重启后补校验仍有清单口径可比。 */
    private fun rememberDownload(sha: String?, sizeBytes: Long) {
        runCatching {
            kvPrefs().edit().putString("updExpSha", sha ?: "").putLong("updExpSize", sizeBytes).apply()
        }
    }

    /** 进程重启后恢复清单声明（kv 持久化的期望版本号）。 */
    private fun expectedCode(): Int {
        if (expectedVersionCode == 0) {
            expectedVersionCode = runCatching { kvPrefs().getInt("updExpCode", 0) }.getOrDefault(0)
        }
        return expectedVersionCode
    }

    /**
     * v2.1.54 安装前四重校验（IO 线程；见 [UpdateApkVerifier]）。
     * 通过 → 记文件戳；不通过 → 安装包已删除、state=failed（fatal）。
     */
    private fun verifyDownloaded(file: File, sha: String?, sizeBytes: Long): Boolean {
        state = "verifying"
        UpdateDownloadNotifier.verifying()
        val decision =
            UpdateApkVerifier.verifyBlocking(
                file,
                UpdateApkVerifier.Expectation(sha256 = sha, size = sizeBytes, versionCode = expectedCode()),
            )
        return when (decision) {
            UpdateApkVerifier.Decision.Accepted -> {
                verifiedStamp = stampOf(file)
                true
            }
            is UpdateApkVerifier.Decision.Rejected -> {
                verifiedStamp = null
                state = "failed"
                fatal = true
                err = decision.reason
                UpdateDownloadNotifier.clear()
                false
            }
        }
    }

    /** 无戳文件（进程重启后遗留的已下载包）→ 后台补校验；结果经 updateProgress 可见。 */
    fun verifyAsync() {
        synchronized(this) {
            if (verifyJob?.isActive == true) return
            val file = targetFile()
            state = "verifying"
            err = ""
            fatal = false
            UpdateDownloadNotifier.verifying()
            verifyJob =
                appScope.launch(Dispatchers.IO) {
                    try {
                        val prefs = runCatching { kvPrefs() }.getOrNull()
                        val expSha = prefs?.getString("updExpSha", null)?.takeIf { it.isNotBlank() }
                        val expSize = prefs?.getLong("updExpSize", 0L) ?: 0L
                        val ok = verifyDownloaded(file, expSha, expSize.takeIf { it > 0 } ?: file.length())
                        if (ok) {
                            state = "done"
                            bytes = file.length()
                            total = file.length()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        verifiedStamp = null
                        state = "failed"
                        fatal = true
                        err = "安装包校验失败，请重新下载"
                        file.delete()
                        UpdateDownloadNotifier.clear()
                    }
                }
        }
    }

    /** v2.1.54 装后清理（启动时调用——清掉已安装版本及更早版本的安装包）。 */
    fun housekeeping() {
        val dir = targetFile().parentFile ?: return
        UpdateApkVerifier.cleanupInstalledApks(dir)
    }

    /** v2.1.2：下载协程句柄（看门狗/用户取消的取消目标）。 */
    @Volatile private var job: Job? = null

    /** v2.1.2：上次进度事件时刻（连接看门狗的「活动」基准——任何 connecting/
     * running/verifying 事件都会刷新；仅「connecting 且长期无事件」才触发看门狗）。 */
    @Volatile private var lastAdvanceAt: Long = 0L

    /** v2.1.2：取消原因（""=无；"user"=用户取消；"watchdog"=连接超时看门狗）。 */
    @Volatile private var cancelReason: String = ""

    /**
     * 连接看门狗预算：单次 connecting 阶段无任何进度事件的最长容忍时长。
     * 合法最坏路径 = DNS（秒级）+ connect 6s + 响应头 12s ≈ 20s 内——30s 预算
     * 只打击「DNS/链路黑洞级挂起」，不误伤慢而合法的连接。
     */
    private const val CONNECT_ADVANCE_BUDGET_MS = 30_000L

    /** v8.2.1：线路记分卡（与 Compose 路径 UpdateStatus 同一存储同文件——
    host 键跨版本累积；WebView 路径此前完全没接，v8.2.0 记分卡只在 Compose
    路径生效，用户实际用的 H5 路径零记忆零排序）。 */
    private val scoreStore: RouteScoreStore by lazy {
        SettingsRouteScoreStore(FileSettingsStorage(appStorage().store))
    }

    fun targetFile(): File = File(appStorage().sharedCache, "adshield-update.apk")

    @Synchronized
    fun start(urlsJson: String, digest: String?, sizeBytes: Long): String {
        if (state == "running" || state == "verifying" || state == "connecting") {
            return "{\"ok\":false,\"error\":\"已有下载任务进行中\"}"
        }
        val urls =
            runCatching {
                kotlinx.serialization.json.Json.decodeFromString<List<String>>(urlsJson)
            }.getOrNull().orEmpty().filter { it.startsWith("https://") }
        if (urls.isEmpty()) return "{\"ok\":false,\"error\":\"下载链接为空\"}"
        state = "connecting"
        bytes = 0
        total = sizeBytes
        speed = 0
        sourceLabel = ""
        sourceIndex = 0
        sourceCount = urls.size
        resuming = false
        switching = ""
        err = ""
        fatal = false
        verifiedStamp = null
        cancelReason = ""
        lastAdvanceAt = System.currentTimeMillis()
        /* v2.1.22：通知栏进度通知（AutoUpdateProject 式）——新任务开始前
         * 清掉上一轮的进度/完成通知（防陈旧安装入口） */
        UpdateDownloadNotifier.start()
        val sha = digest?.removePrefix("sha256:")?.takeIf { it.isNotBlank() }
        val file = targetFile()
        val scope = appScope
        /* v2.1.2：排序（含记分卡文件读）+ 下载全程都在 IO 线程——桥线程只做
         * 参数校验与状态复位（瞬时返回；JavaBridge 线程零文件 IO）。 */
        job = scope.launch(Dispatchers.IO) {
            rememberDownload(sha, sizeBytes)
            /* v2.1.23 全链自动重试轮（用户实锤「最新版本首次下载必失败、第二次
             * 才成功」根因二）：一轮全链（探测竞速→多源会话×3→顺序单流兜底）
             * 失败不再直接报「下载失败」——非完整性失败（网络抖动/镜像瞬断，
             * 断点与段位图已保留）自动再走一轮完整链，6s 退避给瞬断线路恢复
             * 窗口 + 边缘缓存状态变化窗口；重试期间 UI 显示「自动重试」换道
             * 文案（state=connecting + switching）而非报错——用户点一次按钮
             * 即得到「第二次点击」的成功路径。完整性失败（SHA/大小不符）不
             * 重试（字节不可信，重试只会再毒一次——part 已删，直接报错）；
             * 用户取消原样传播（CancellationException 不吞）。 */
            try {
            var retryError: Throwable? = null
            var downloaded = false
            for (round in 0 until 2) {
                try {
                    // v8.2.1：接 MirrorRoutePlanner（与 Compose downloadResumable 同构）——
                    // 零网络零探测即时排序（EMA 降序 + 冷却殿后 + 无数据静态先验），
                    // 成功/失败由下载器钩子回写记分卡（host 键跨版本持续累积线路认知）。
                    val ordered = MirrorRoutePlanner.order(urls, scoreStore) { LogUtils.i(it) }
                    sourceCount = ordered.size
                    UpdateDownloader.download(
                        source = KtorDownloadSource(NetworkClients.downloadClient),
                        urls = ordered,
                        target = file,
                        fingerprint = "webui:$sha:$sizeBytes",
                        expectedSha256 = sha,
                        expectedSize = sizeBytes,
                        progress = { p ->
                            lastAdvanceAt = System.currentTimeMillis()
                            if (p.connecting) {
                                // v2.1.2：连接期事件——源位置/标识可见（「正在连接第 i/N 源」）
                                state = "connecting"
                                sourceLabel = p.sourceLabel
                                sourceIndex = p.sourceIndex
                                sourceCount = p.sourceCount
                                switching = ""
                                // v2.1.22：通知栏进度（连接期不确定态）
                                UpdateDownloadNotifier.connecting(p.sourceIndex, p.sourceCount)
                            } else if (p.verifying) {
                                state = "verifying"
                                // v2.1.22：通知栏进度（校验期）
                                UpdateDownloadNotifier.verifying()
                            } else {
                                state = "running"
                                bytes = p.received
                                total = p.total.takeIf { it > 0 } ?: total
                                speed = p.bytesPerSecond
                                sourceLabel = p.sourceLabel
                                sourceIndex = p.sourceIndex
                                resuming = p.resuming
                                switching =
                                    if (p.switchingTo != null) {
                                        "${p.switchingFrom.orEmpty()} → ${p.switchingTo}：${p.switchingReason.orEmpty()}"
                                    } else {
                                        ""
                                    }
                                // v2.1.22：通知栏进度（百分比 + 速度；内部节流 ≥900ms/整 5% 台阶）
                                val pct = if (total > 0) (bytes * 100 / total).toInt().coerceIn(0, 100) else 0
                                UpdateDownloadNotifier.running(pct, p.bytesPerSecond / 1024, p.sourceLabel)
                            }
                        },
                        logFailure = { op, e -> logNetworkFailure(op, e) },
                        // v8.2.1：真实下载结果回写记分卡（与 Compose 路径同一卡同一文件）
                        onRouteCompleted = { url, kbps ->
                            MirrorRoutePlanner.onCompleted(scoreStore, url, kbps)
                            LogUtils.i("download_route_remembered: ${UpdateDownloader.label(url)} ($kbps KB/s)")
                        },
                        onRouteFailed = { url ->
                            MirrorRoutePlanner.onFailed(scoreStore, url)
                            LogUtils.i("download_route_demoted: ${UpdateDownloader.label(url)}")
                        },
                        // v2.1.4：并行分段（用户指令「下载不开vpn慢的要死或者几乎
                        // 下载不了」——H5 路径与 Compose 路径同代升级）。
                        parallel = true,
                    )
                    downloaded = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    retryError = e
                    if (e is DownloadIntegrityException) throw e
                    if (round == 0) {
                        logNetworkFailure(
                            "Update download round 1 failed (auto retry in 6s)",
                            (e as? Exception) ?: IllegalStateException(e.message ?: "download round 1 failed", e),
                        )
                        // UI 如实可见（connecting + 换道文案通道复用——H5 优先显示 switching）
                        state = "connecting"
                        switching = "下载中断，6 秒后自动重试（断点已保留，无需手动点）…"
                        delay(6_000L)
                        switching = ""
                        err = ""
                    }
                }
            }
            if (!downloaded) {
                throw retryError ?: IllegalStateException("download failed")
            }
            /* v2.1.54 安装前四重校验：大小/SHA-256/包名版本/签名信任链——
             * 不通过即删档并报错（fatal：断点已作废，必须重新下载）；
             * 通过才落 done、发完成通知（通知栏安装入口只指向校验过的包）。 */
            if (!verifyDownloaded(file, sha, sizeBytes)) return@launch
            state = "done"
            bytes = total.takeIf { it > 0 } ?: file.length()
            // v2.1.22：下载完成——通知栏进度收场 + 完成通知（点击直接安装）
            UpdateDownloadNotifier.done(file)
            } catch (e: CancellationException) {
                // v2.1.2：取消（用户取消 / 连接看门狗超时）——断点已由下载器
                // preserveFrontier 保留；状态落 failed + 明确原因（UI 恢复
                // 「重新下载」，绝不再永滞「下载中」）。
                // v2.1.22：通知栏进度通知同步收场。
                UpdateDownloadNotifier.clear()
                state = "failed"
                err = if (cancelReason == "user") {
                    "已取消下载（断点已保留，再点「重新下载」从断点继续）"
                } else {
                    "连接下载源超时（所有通道均无响应，已保留断点）——请检查网络后重试；反复出现可到 GitHub Releases 页手动下载"
                }
                if (cancelReason == "watchdog") {
                    logNetworkFailure(
                        "Update download watchdog: connecting stalled >${CONNECT_ADVANCE_BUDGET_MS / 1000}s, cancelled",
                        IllegalStateException("connecting watchdog trip"),
                    )
                }
            } catch (e: Throwable) {
                // v2.1.22：失败——通知栏进度通知收场。
                UpdateDownloadNotifier.clear()
                state = "failed"
                // v2.1.54：完整性失败（SHA/大小不符）安装包已删——断点作废，
                // 「已保留断点」文案不适用（fatal 标记供 H5 区分文案）
                fatal = e is DownloadIntegrityException
                verifiedStamp = null
                err = DownloadFailures.classify(e)
                logNetworkFailure(
                    "Update download failed",
                    (e as? Exception) ?: IllegalStateException(e.message ?: "download failed", e),
                )
            }
        }
        /* v2.1.2 连接看门狗：每秒巡检——connecting 态且超预算无任何进度事件
         * → 取消下载（断点保留）→ failed 带明确原因。下载器内任何源尝试都会
         * 先发 connecting 事件（活动心跳），故预算语义 = 「单源连接阶段无响应
         * 的容忍上限」；运行期停滞/慢速由下载器停滞闸/慢速道治理，本狗只咬
         * 连接黑洞（DNS 挂起不受 OkHttp connectTimeout 约束的空洞）。 */
        scope.launch {
            val myJob = job
            while (myJob != null && myJob.isActive) {
                delay(1_000L)
                if (!myJob.isActive) break
                if (state == "connecting" &&
                    System.currentTimeMillis() - lastAdvanceAt > CONNECT_ADVANCE_BUDGET_MS
                ) {
                    cancelReason = "watchdog"
                    myJob.cancel()
                    break
                }
            }
        }
        // 下载结束后看门狗自然退场（isActive=false → while 退出）
        return "{\"ok\":true}"
    }

    /** v2.1.2：用户取消（断点保留）——「卡在下载中」的一键逃生通道。
     * 返回 true=已发出取消；false=当前没有进行中的下载。 */
    @Synchronized
    fun cancel(): Boolean {
        val j = job ?: return false
        if (state != "connecting" && state != "running" && state != "verifying") return false
        if (!j.isActive) return false
        cancelReason = "user"
        j.cancel()
        return true
    }

    fun progressJson(): String {
        val percent = if (total > 0) (bytes * 100 / total).coerceIn(0, 100).toInt() else 0
        return buildString {
            append("{\"state\":\"").append(state).append("\"")
            append(",\"bytes\":").append(bytes)
            append(",\"total\":").append(total)
            append(",\"percent\":").append(percent)
            append(",\"speed\":").append(speed)
            append(",\"source\":").append(WebUiState.jsonStr(sourceLabel))
            append(",\"sourceIndex\":").append(sourceIndex)
            append(",\"sourceCount\":").append(sourceCount)
            append(",\"resuming\":").append(resuming)
            append(",\"switching\":").append(WebUiState.jsonStr(switching))
            append(",\"err\":").append(WebUiState.jsonStr(UpdateErrorTexts.sanitize(err)))
            append(",\"fatal\":").append(fatal)
            append(",\"verified\":").append(isVerified(targetFile()))
            append("}")
        }
    }
}

/**
 * v8.2.8 桥线程系统查询 TTL 缓存（CLAUDE.md §十五铁律的通用落地件）。
 * ─────────────────────────────────────────────
 * 背景：`@JavascriptInterface` 方法运行在 WebView 唯一的 JavaBridge 线程，
 * 任何 binder/系统服务同步调用（SettingsProvider/PowerManager/
 * NotificationManager）在服务重绑、系统重载或低端机高负载时可无界阻塞
 * ——JS 线程同步等待 = 整页冻死（「点暂停防护后动也不能动」根因之二）。
 *
 * 语义：命中 TTL 直返；过期/缺失返回陈旧值（从未计算则回 [cold] 兜底值）
 * 并后台重读（在途去重，读失败保留旧值下轮再试）。调用方轮询天然形成
 * 「stale-while-revalidate」节奏；需要即时性的场景配合原生推送
 * （__srvStateCb）使用。
 */
private class BridgeBoolCache(
    private val ttlMs: Long,
    private val cold: () -> Boolean,
    private val read: () -> Boolean,
) {
    @Volatile private var memo: Pair<Long, Boolean>? = null
    @Volatile private var refreshing = false

    fun get(): Boolean {
        val m = memo
        if (m != null && System.currentTimeMillis() - m.first < ttlMs) return m.second
        kick()
        return m?.second ?: cold()
    }

    fun warm() {
        kick()
    }

    private fun kick() {
        synchronized(this) {
            if (refreshing) return
            refreshing = true
        }
        appScope.launch(Dispatchers.IO) {
            try {
                val v = read()
                memo = System.currentTimeMillis() to v
            } catch (_: Throwable) {
                // 读取失败保留旧 memo（下轮再试）；从未有过值则继续用 cold 兜底
            } finally {
                synchronized(this) { refreshing = false }
            }
        }
    }
}
