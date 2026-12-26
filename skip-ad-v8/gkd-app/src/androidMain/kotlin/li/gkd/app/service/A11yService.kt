package li.gkd.app.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.google.android.accessibility.selecttospeak.SelectToSpeakService
import com.google.android.accessibility.selecttospeak.SelectToSpeakServiceCompanion
import com.google.android.accessibility.selecttospeak.SelectToSpeakServicePrivileged
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.logging.LogUtils
import li.gkd.app.permission.PermissionStates
import li.gkd.app.matching.AndroidAutomationSession
import li.gkd.app.matching.AndroidAutomationSessions
import li.gkd.app.matching.AndroidMatchHost
import li.gkd.app.matching.MatchingRuntime
import li.gkd.app.matching.diagnostics.MatchServiceEvent
import li.gkd.app.matching.input.AndroidForegroundState
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.matching.input.updateTopActivity
import li.gkd.app.platform.lifecycle.LifecycleHooks
import li.gkd.app.platform.overlay.KeepAliveOverlayCoordinator
import li.gkd.app.priv.hasInputInjectionPermission
import li.gkd.app.priv.privilegeContextFlow
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.record.RuntimeRecordRepository
import li.gkd.app.resources.*
import li.gkd.app.settings.AutomatorMode
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.store.AppStore.updateEnableAutomator
import li.gkd.app.util.AndroidTarget
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.componentName

@SuppressLint("AccessibilityPolicy")
abstract class A11yService : AccessibilityService(), AndroidAutomationSession {
    private val lifecycleHooks = LifecycleHooks()
    override val scope = MainScope()
    override val mode
        get() = AutomatorMode.A11y

    override val windowNodeInfo: AccessibilityNodeInfo?
        get() = rootInActiveWindow

    /**
     * 窗口列表优先走 @hide 的 `getWindowInfos()`（App 已注入 HiddenApiBypass）。
     *
     * 对照参考实现/GKD 定位：公开 `getWindows()` 会过滤掉应用主动屏蔽的窗口，
     * 微信朋友圈（ImproveSnsTimelineUI）与小程序广告层正是被屏蔽的那一层——
     * 公开通道只拿到空壳根节点，任何文本选择器都无从命中；隐藏通道能看到真实窗口层。
     * 反射不可用或被 ROM 拒绝时退回公开 `windows`，行为与旧版一致。
     */
    override val windowInfos: List<AccessibilityWindowInfo>
        get() {
            val hidden = runCatching {
                @Suppress("UNCHECKED_CAST")
                hiddenWindowInfosMethod?.invoke(this) as? List<AccessibilityWindowInfo>
            }.getOrNull()
            if (!hidden.isNullOrEmpty()) return hidden
            return runCatching { windows }.getOrDefault(emptyList())
        }

    override suspend fun screenshot(): Bitmap? = suspendCancellableCoroutine { cont ->
        if (!AndroidTarget.R) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        /* v2.1.60 无障碍截图失败重试（快照学习真机无图主根因）：
         * 部分 ROM 首次 takeScreenshot 回 INTERNAL_ERROR（瞬态资源未就绪），
         * 第二次即成功（已知 Android a11y 行为模式）。失败 → 160ms 后重试
         * 一次 → 再失败才判null（走下游占位图→读取端布局回退）。错误码
         * 入日志（EngineEventLog 自动上传可回收）。 */
        var attempts = 0
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        fun attempt() {
            if (!cont.isActive) return
            attempts++
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                application.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onFailure(errorCode: Int) {
                        LogUtils.w("a11y_screenshot_failed code=$errorCode attempt=$attempts")
                        if (cont.isActive && attempts == 1) {
                            handler.postDelayed({ attempt() }, 160L)
                        } else if (cont.isActive) {
                            cont.resume(null)
                        }
                    }

                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            if (cont.isActive) {
                                cont.resume(
                                    Bitmap.wrapHardwareBuffer(
                                        screenshot.hardwareBuffer,
                                        screenshot.colorSpace,
                                    ),
                                )
                            }
                        } finally {
                            screenshot.hardwareBuffer.close()
                        }
                    }
                },
            )
        }
        attempt()
    }

    override val matchHost by lazy { AndroidMatchHost(this) }

    /** 快照学习会话与悬浮球（服务持有的短生命周期对象，与 matchHost 同生命周期）。 */
    internal val learning by lazy { li.gkd.app.learning.LearningSession(this) }
    internal val learningOverlay by lazy { li.gkd.app.learning.LearningOverlay(this) }

    /** 微信朋友圈「广告 ⌄」截图识别跳过（空节点树兜底；见 WechatMomentsVisionSkipper）。 */
    private var momentsVision: li.gkd.app.matching.moments.WechatMomentsVisionSkipper? = null

    /** 快照学习只读取事件元数据；快照采集要求服务已连接。 */
    val isConnectedForLearning: Boolean
        get() = connected

    /** 快照学习开启前置：无障碍模式在场、当前无进行中的学习会话。 */
    fun settingsReadyForLearning(): Boolean =
        connected && SettingsRepository.settings.value.useA11y && !learningOverlay.state.value.active

    override val subscribedEventTypes: Int?
        get() = serviceInfo?.eventTypes

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!connected) return
        if (event != null) {
            // 快照学习会话只消费事件元数据（窗口/页面代际），绝不在此读控件；
            // 学习期间只把窗口切换交给引擎（保持前台归属），内容事件不再触发扫描。
            learning.onEvent(event)
            if (learning.active && event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        }
        matchHost.onA11yEvent(event)
    }

    private var tempShutdownFlag = false
    @Volatile private var replacementRequested = false

    fun shutdownForReplacement() {
        if (replacementRequested) return
        replacementRequested = true
        shutdown(true)
    }

    fun writeReplacement(write: () -> Boolean): Boolean {
        val previous = replacementRequested
        replacementRequested = true
        var written = false
        try {
            written = write()
            return written
        } finally {
            if (!written) replacementRequested = previous
        }
    }

    override fun shutdown(temp: Boolean) {
        keepAliveOverlayJob?.cancel()
        if (temp) {
            tempShutdownFlag = true
        }
        disableSelf()
    }

    private var destroyed = false
    private var connected = false

    val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    init {
        lifecycleHooks.useLogLifecycle(this)
        lifecycleHooks.onCreated {
            scope.launch {
                delay(3000)
                if (!(destroyed || connected)) {
                    ToastUtils.show(Res.string.a11y_start_timeout.getSync(), forced = true)
                }
            }
        }
        lifecycleHooks.onDestroyed {
            destroyed = true
            scope.cancel()
            if (!connected) return@onDestroyed
            val controlledRestart = A11yRecovery.controlledRestart
            val stillRegistered = A11yRecovery.ourComponentsListed()
            val disconnectReason =
                when {
                    replacementRequested -> "切换自动化模式"
                    controlledRestart -> "受控重启重绑"
                    stillRegistered -> "系统回收（系统登记仍在，等待复核）"
                    else -> "系统回收/手动关闭"
                }
            EngineEventLogWriter.log(
                kind = "service_disconnected",
                level = 1,
                message = "⚠️ 无障碍服务已断开（$disconnectReason）",
                detail = "controlledRestart=$controlledRestart,stillRegistered=$stillRegistered,tempShutdown=$tempShutdownFlag",
            )
            MatchingRuntime.coordinator.detach(this)
            val ownsState = instance === this
            if (ownsState) {
                instanceFlow.value = null
                isRunning.value = false
            }
            CompanionServiceController.update()
            // 服务断开：悬浮窗已被系统摘除，这里同步复位快照学习状态与采集通道
            momentsVision?.stop()
            momentsVision = null
            li.gkd.app.learning.LearningModule.onServiceLost()
            learning.shutdown()
            KeepAliveOverlayCoordinator.releaseAccessibilityAfterHandoff(
                KeepAliveOverlayCoordinator.Source.Accessibility,
                this,
            )
            if (!replacementRequested) {
                when {
                    // v2.1.77：受控重启期间断开是预期内的一步——不得关总闸/记用户关闭
                    controlledRestart -> Unit
                    tempShutdownFlag -> ToastUtils.show(Res.string.a11y_partially_disabled.getSync())
                    stillRegistered -> scheduleDisconnectFollowUp(ownsState)
                    else -> {
                        // 系统登记已无本组件：用户主动关闭 / 系统吊销
                        ToastUtils.show(Res.string.a11y_stopped.getSync())
                        if (ownsState) updateEnableAutomator(false)
                        A11yRecovery.markUserDisabled()
                    }
                }
            }
            val context = privilegeContextFlow.value
            val page = AndroidForegroundState.currentPage
            val cpn = context?.topCpn()
            AndroidForegroundState.withTopActivityLock {
                if (
                    cpn != null &&
                        context === privilegeContextFlow.value &&
                        page === AndroidForegroundState.currentPage &&
                        !currentTopActivity.sameAs(cpn.packageName, cpn.className)
                ) {
                    updateTopActivity(cpn.packageName, cpn.className)
                }
            }
            appScope.launch {
                try {
                    scope.coroutineContext[Job]?.join()
                    RuntimeRecordRepository.flush()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtils.e("Runtime record flush failed", e)
                }
            }
        }
    }

    /**
     * v2.1.77 断开延迟复核（仍登记场景）：
     * 系统解除登记与断开回调存在先后不定——1200ms 后仍登记 = 系统回收，保持总闸并
     * 限频尝试自动重绑；登记已消失 = 用户关闭，按旧语义关总闸并记显式关闭。
     */
    private fun scheduleDisconnectFollowUp(ownsState: Boolean) {
        appScope.launch {
            delay(DISCONNECT_FOLLOW_UP_DELAY_MS)
            if (isRunning.value) return@launch // 系统已自动重绑
            if (!A11yRecovery.ourComponentsListed()) {
                if (ownsState) updateEnableAutomator(false)
                A11yRecovery.markUserDisabled()
                ToastUtils.show(Res.string.a11y_stopped.getSync())
                return@launch
            }
            val s = SettingsRepository.settings.value
            val now = SystemClock.elapsedRealtime()
            val last = A11yRecovery.lastAutoRebindAt
            val should =
                A11yEnablePolicy.shouldAutoRebind(
                    running = isRunning.value,
                    stillRegistered = true,
                    useA11y = s.useA11y,
                    enableAutomator = s.enableAutomator,
                    writeSecure = PermissionStates.writeSecureSettings.value,
                    sinceLastAttemptMs = if (last == 0L) Long.MAX_VALUE else now - last,
                )
            if (!should) return@launch
            A11yRecovery.lastAutoRebindAt = now
            EngineEventLogWriter.log(
                kind = "a11y_auto_rebind",
                level = 1,
                message = "🔁 检测到无障碍被系统回收（系统登记仍在）——尝试自动重绑",
                detail = "component=${app.getSecureA11yServices().joinToString(":") { it.flattenToShortString() }}",
            )
            fixRestartAutomatorService()
        }
    }

    private var keepAliveOverlayJob: Job? = null

    private fun attachKeepAliveOverlay() {
        keepAliveOverlayJob?.cancel()
        keepAliveOverlayJob = scope.launch {
            KeepAliveOverlayCoordinator.acquireAccessibility(
                KeepAliveOverlayCoordinator.Source.Accessibility,
                this@A11yService,
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        lifecycleHooks.dispatchCreated()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        LogUtils.i("onA11yConnected -> ${this::class.simpleName}")
        val selfComponent = this::class.componentName
        val preferred = preferredComponent
        if (!SettingsRepository.settings.value.useA11y) {
            // v2.1.76（小米 18 Pro 反馈「设置里启用开屏卫士点开就立马自动弹关闭」）：
            // 旧实现在自动化（特权）模式下直接 disableSelf——用户手动启用无障碍后开关
            // 立即弹回，体感「怎么都打不开」，且 MIUI 上提示 Toast 也常看不到。
            // 用户手动开无障碍 = 明确想用无障碍模式：自动切回无障碍模式并继续运行，
            // 同时关掉特权点击通道避免双通道并存。
            runCatching { SettingsRepository.updateAutomatorMode(AutomatorMode.A11y.value) }
            runCatching { li.gkd.app.priv.uiAutomationFlow.value?.shutdown() }
            EngineEventLogWriter.log(
                kind = "service_mode_adapted",
                level = 1,
                message = "🔧 检测到系统设置手动启用无障碍服务（当前为自动化模式）——已自动切回无障碍模式并继续运行",
            )
        }
        if (selfComponent != preferred) {
            // 系统实际绑定/用户启用的组件与首选组件不同（如特权连接后首选变成特权版，
            // 但用户在系统设置开的是「开屏卫士」标准版）：旧实现直接 disableSelf →
            // 点开就关。两个服务类是同一实现，按实际启用的组件继续运行即可，
            // 迁移交给切换逻辑（enableA11yService 等）。
            EngineEventLogWriter.log(
                kind = "service_component_adopted",
                level = 1,
                message = "🔧 系统启用的无障碍组件与首选组件不一致——已按实际启用组件继续运行",
                detail = "enabled=$selfComponent,preferred=$preferred",
            )
        }
        instance?.takeIf { it !== this }?.shutdownForReplacement()
        connected = true
        instanceFlow.value = this
        isRunning.value = true
        // v2.1.77：服务连上 = 用户要守护处于开启态。旧实现只写 enableAutomator，
        // enableMatch 仍为 false（最长 5 秒 matching_disabled，重启重绑期间还会与
        // RuleStateSelfHeal 拉锯）——现在按策略表把总闸与匹配一起恢复为开。
        A11yRecovery.markUserEnabled()
        val (masterOn, matchOn) = A11yEnablePolicy.restoredMasterState()
        runCatching {
            SettingsRepository.updateSettings {
                if (it.enableAutomator != masterOn || it.enableMatch != matchOn) {
                    it.copy(enableAutomator = masterOn, enableMatch = matchOn)
                } else {
                    it
                }
            }
        }
        StatusService.autoStart()
        // v2.1.36：全局规则组健康审计（#2709 排障——全局组缺席即「广告全不拦截」型故障显性化）
        li.gkd.app.matching.GlobalRuleAudit.start()
        attachKeepAliveOverlay()
        ToastUtils.show(Res.string.a11y_started.getSync())
        AndroidAutomationSessions.onA11yConnected(this)
        momentsVision = li.gkd.app.matching.moments.WechatMomentsVisionSkipper(this).also { it.start() }
        CompanionServiceController.update()
        EngineEventLogWriter.log(
            kind = "service_connected",
            message = "🔌 无障碍服务已连接（${this::class.simpleName}）· 引擎开始监听",
            detail = "component=$selfComponent,preferred=$preferred," +
                "enableMatch=${SettingsRepository.settings.value.enableMatch},automator=${SettingsRepository.settings.value.enableAutomator}",
        )
    }

    override fun onDestroy() {
        lifecycleHooks.dispatchDestroyed()
        super.onDestroy()
        if (connected) {
            AndroidAutomationSessions.recordServiceEvent(this, MatchServiceEvent.Disconnected)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        keepAliveOverlayJob?.cancel()
        return super.onUnbind(intent)
    }

    companion object {
        /** AccessibilityService.getWindowInfos()（@hide）——不过滤被应用屏蔽的窗口（微信朋友圈/小程序层）。 */
        private val hiddenWindowInfosMethod: java.lang.reflect.Method? by lazy {
            try {
                AccessibilityService::class.java.getMethod("getWindowInfos")
            } catch (_: Throwable) {
                null
            }
        }

        val standardComponent by lazy { SelectToSpeakService::class.componentName }
        val privilegedComponent by lazy { SelectToSpeakServicePrivileged::class.componentName }
        val companionComponent by lazy { SelectToSpeakServiceCompanion::class.componentName }

        /** 断开延迟复核窗口（系统解除登记滞后于断开回调的兜底）。 */
        private const val DISCONNECT_FOLLOW_UP_DELAY_MS = 1200L
        val preferredComponent
            get() =
                if (privilegeContextFlow.value != null && hasInputInjectionPermission())
                    privilegedComponent
                else standardComponent

        val isRunning: StateFlow<Boolean>
            field = MutableStateFlow(false)

        val instanceFlow: StateFlow<A11yService?>
            field = MutableStateFlow(null)

        val instance: A11yService?
            get() = instanceFlow.value
    }
}
