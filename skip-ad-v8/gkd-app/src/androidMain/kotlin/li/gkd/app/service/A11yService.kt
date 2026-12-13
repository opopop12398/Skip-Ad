package li.gkd.app.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.google.android.accessibility.selecttospeak.SelectToSpeakService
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
import li.gkd.app.appScope
import li.gkd.app.logging.LogUtils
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
import li.gkd.app.snapshot.VolumeKeySnapshotTrigger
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

    override val windowInfos: List<AccessibilityWindowInfo>
        get() = windows

    override suspend fun screenshot(): Bitmap? = suspendCancellableCoroutine { cont ->
        if (AndroidTarget.R) {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                application.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) {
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
        } else {
            cont.resume(null)
        }
    }

    override val matchHost by lazy { AndroidMatchHost(this) }
    override val subscribedEventTypes: Int?
        get() = serviceInfo?.eventTypes

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (connected) matchHost.onA11yEvent(event)
    }

    /* v2.1.7：音量下键拍快照真拦截（用户实锤 v2.1.6「音量下键触发不了，
     * 还是直接减音量了，没有实现拍快照」）。canRequestFilterKeyEvents 已在
     * a11y_info_*.xml 静态声明（本服务无 setServiceInfo 调用，标志不会被
     * 覆写）→ 所有硬件按键先过本闸；裁决逻辑与放行清单见
     * VolumeKeySnapshotTrigger（非音量下键/开关关/锁屏/通话中/本应用前台
     * 一律 false 放行——音量行为完全正常）。 */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        val e = event ?: return false
        return VolumeKeySnapshotTrigger.handleKeyEvent(e)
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
            EngineEventLogWriter.log(
                kind = "service_disconnected",
                level = 1,
                message = "⚠️ 无障碍服务已断开（${if (replacementRequested) "切换自动化模式" else "系统回收/手动关闭"}）",
            )
            MatchingRuntime.coordinator.detach(this)
            val ownsState = instance === this
            if (ownsState) {
                instanceFlow.value = null
                isRunning.value = false
            }
            CompanionServiceController.update()
            KeepAliveOverlayCoordinator.releaseAccessibilityAfterHandoff(
                KeepAliveOverlayCoordinator.Source.Accessibility,
                this,
            )
            if (!replacementRequested) {
                if (tempShutdownFlag) {
                    ToastUtils.show(Res.string.a11y_partially_disabled.getSync())
                } else {
                    ToastUtils.show(Res.string.a11y_stopped.getSync())
                    if (ownsState) updateEnableAutomator(false)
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
        val useA11y = SettingsRepository.settings.value.useA11y
        if (!useA11y || this::class.componentName != preferredComponent) {
            if (!useA11y) {
                ToastUtils.show(Res.string.a11y_automation_mode_notice.getSync(), forced = true)
            }
            shutdownForReplacement()
            scope.cancel()
            return
        }
        instance?.takeIf { it !== this }?.shutdownForReplacement()
        connected = true
        instanceFlow.value = this
        isRunning.value = true
        updateEnableAutomator(true)
        StatusService.autoStart()
        // v2.1.36：全局规则组健康审计（#2709 排障——全局组缺席即「广告全不拦截」型故障显性化）
        li.gkd.app.matching.GlobalRuleAudit.start()
        attachKeepAliveOverlay()
        ToastUtils.show(Res.string.a11y_started.getSync())
        AndroidAutomationSessions.onA11yConnected(this)
        CompanionServiceController.update()
        EngineEventLogWriter.log(
            kind = "service_connected",
            message = "🔌 无障碍服务已连接（${this::class.simpleName}）· 引擎开始监听",
            detail = "enableMatch=${SettingsRepository.settings.value.enableMatch},automator=${SettingsRepository.settings.value.enableAutomator}",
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
        val standardComponent by lazy { SelectToSpeakService::class.componentName }
        val privilegedComponent by lazy { SelectToSpeakServicePrivileged::class.componentName }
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
