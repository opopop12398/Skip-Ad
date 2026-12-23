package li.gkd.app.learning

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import li.gkd.app.logging.LogUtils
import li.gkd.app.service.A11yService
import li.gkd.app.ui.module.RulesActivity
import li.gkd.app.util.AndroidTarget
import kotlin.math.abs

/** Persist only at drag end; ratios keep controls on screen after rotation or density changes. */
internal object OverlayPosition {
    fun restore(context: Context, key: String, params: WindowManager.LayoutParams) {
        val prefs = context.getSharedPreferences("overlay_positions", Context.MODE_PRIVATE)
        val screen = context.resources.displayMetrics
        if (prefs.contains("${key}_x")) {
            val inset = (96 * screen.density).toInt()
            params.x = (prefs.getFloat("${key}_x", 0f) * screen.widthPixels).toInt()
                .coerceIn(0, (screen.widthPixels - inset).coerceAtLeast(0))
            params.y = (prefs.getFloat("${key}_y", 0f) * screen.heightPixels).toInt()
                .coerceIn(0, (screen.heightPixels - inset).coerceAtLeast(0))
        }
    }

    fun save(context: Context, key: String, params: WindowManager.LayoutParams) {
        val screen = context.resources.displayMetrics
        context.getSharedPreferences("overlay_positions", Context.MODE_PRIVATE).edit()
            .putFloat("${key}_x", params.x.toFloat() / screen.widthPixels)
            .putFloat("${key}_y", params.y.toFloat() / screen.heightPixels).apply()
    }
}

data class LearningState(
    val active: Boolean = false,
    val message: String = "在目标页面或弹窗上点「快照」",
)

/**
 * 快照学习悬浮球（服务持有的短生命周期无障碍层）。
 *
 * 与参考实现同构：轻点「快照」→ 冻结当前页面（节点 + 截图并行采集并落盘）→
 * **自动回到卫士的快照选点页**（`startActivity` + `open_learning_snapshot`）；
 * 长按悬浮球 = 退出快照学习。不派发任何目标动作，也不轮询节点。
 */
internal class LearningOverlay(private val service: A11yService) {
    private val handler = Handler(Looper.getMainLooper())
    private val wm: WindowManager get() = service.getSystemService(WindowManager::class.java)
    private var bar: View? = null
    @Volatile private var epoch = 0L
    private var capturing = false
    private var enginePaused = false
    private var includeImage = true
    private var ballX = 0
    private var ballY = 240

    private val session get() = service.learning

    val state = MutableStateFlow(LearningState())

    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()

    private fun hint(text: String) =
        android.widget.Toast.makeText(service, text, android.widget.Toast.LENGTH_SHORT).show()

    /**
     * 开启快照学习。校验与参考实现 startSnapshotLearning 一致：
     * 仅无障碍模式、无障碍已授权、Android 11+、无其他采集进行。
     */
    fun start(withImage: Boolean = true) {
        require(A11yService.instance === service) { "无障碍服务未开启，请先开启无障碍服务" }
        require(AndroidTarget.R) { "冻结画面需要 Android 11" }
        require(service.settingsReadyForLearning()) { "请先开启普通无障碍守护并停止其他录制" }
        stop()
        includeImage = withImage
        service.learning.begin(includeImage)
        epoch++
        state.value = LearningState(active = true, message = "在当前页面或目标应用中点快照")
        try {
            showBar()
        } catch (e: Exception) {
            stop("无法显示快照按钮，请检查无障碍连接")
            error(state.value.message)
        }
        // 引擎休眠（与参考实现 pauseForSnapshot 同语义）
        service.matchHost.onLearningStarted()
        enginePaused = true
        LearningModule.publish(true)
    }

    fun stop(message: String? = "快照学习已退出") {
        epoch++
        handler.removeCallbacksAndMessages(null)
        remove(bar); bar = null
        capturing = false
        if (service.learning.active) service.learning.end()
        state.value = state.value.copy(active = false, message = message ?: "快照学习已退出")
        // 先解除休眠标志（引擎闸门同步读取该标志），再唤醒引擎；
        // 只有真正休眠过引擎的会话才唤醒（未开启成功的收口不做多余扫描）
        LearningModule.publish(false)
        if (enginePaused) {
            enginePaused = false
            service.matchHost.onLearningEnded()
        }
    }

    /** 采集进行中（会话切换/磁贴状态显示用）。 */
    val busy: Boolean get() = capturing

    private fun capture() {
        if (!state.value.active || capturing) return
        val current = session
        val tapPage = current.snapshotPageGeneration
        capturing = true
        val token = ++epoch
        val notices = LearningSnapshotStore.notice
        notices.value = "尚未收到本次快照的保存确认，请核对下方时间。"
        remove(bar); bar = null
        state.value = state.value.copy(message = "正在冻结当前页面")
        val watchdog = Runnable {
            if (token == epoch && capturing) {
                LogUtils.i("snapshot.timeout")
                stop("快照未收到系统回执，快照学习已结束")
                hint(state.value.message)
            }
        }
        fun request() {
            if (token != epoch || !state.value.active) return
            if (current.snapshotPageGeneration != tapPage) {
                capturing = false
                notices.value = "页面已变化，未拍摄其他页面，请再点快照"
                hint(notices.value)
                runCatching { showBar() }.onFailure { stop("无法显示快照按钮") }
                return
            }
            handler.postDelayed(watchdog, 5000)
            current.captureMarkedFrame("") { result ->
                handler.removeCallbacks(watchdog)
                if (token != epoch || !state.value.active) {
                    result.getOrNull()?.bitmap?.recycle()
                    return@captureMarkedFrame
                }
                capturing = false
                result.fold(onSuccess = { frame ->
                    val notice = LearningSnapshotStore.notice.value
                    stop("快照已保存，正在打开本机副本")
                    if (notice.isNotBlank()) hint(notice)
                    runCatching {
                        // 自动回到快照选点模块：保存的画面在这里点选
                        service.startActivity(
                            Intent(service, RulesActivity::class.java)
                                .putExtra(RulesActivity.EXTRA_OPEN_LEARNING_SNAPSHOT, frame.savedAt)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        )
                    }.onFailure { hint("快照已保存，请回卫士点「打开快照」") }
                }, onFailure = {
                    state.value = state.value.copy(message = it.message ?: "无法冻结当前页面，请重试")
                    notices.value = "本次未保存 · ${state.value.message}"
                    android.widget.Toast.makeText(service, state.value.message, android.widget.Toast.LENGTH_LONG).show()
                    runCatching { showBar() }.onFailure { stop("无法显示快照按钮") }
                })
            }
        }
        // A layout copy never photographs our button and need not wait for the compositor.
        if (!includeImage) request() else handler.postDelayed({ request() }, 50L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBar() {
        remove(bar)
        val layout = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val ball = TextView(service).apply {
            text = "快照"
            contentDescription = "快照，长按退出"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setSingleLine()
            if (Build.VERSION.SDK_INT >= 26)
                setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
            background = GradientDrawable().apply {
                setColor(0xE61F2937.toInt())
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), 0x66FFFFFF.toInt())
            }
        }
        layout.addView(ball, LinearLayout.LayoutParams(dp(56), dp(56)))
        layout.contentDescription = "快照学习悬浮球，点击快照，长按停止"
        val side = dp(56) + 2 * dp(6)
        val params = WindowManager.LayoutParams(side, side, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = ballX.coerceIn(0, maxOf(0, service.resources.displayMetrics.widthPixels - side))
            y = ballY.coerceIn(0, maxOf(0, service.resources.displayMetrics.heightPixels - dp(112)))
        }
        OverlayPosition.restore(service, "snapshot", params)
        val hold = Runnable { stop() }
        ball.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y
                    moved = false; longPressed = false
                    handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) + abs(event.rawY - downY) > dp(8)) {
                        moved = true
                        handler.removeCallbacks(hold)
                    }
                    if (moved && bar === layout) {
                        params.x = (startX + event.rawX - downX).toInt()
                            .coerceIn(0, maxOf(0, service.resources.displayMetrics.widthPixels - side))
                        params.y = (startY + event.rawY - downY).toInt()
                            .coerceIn(0, maxOf(0, service.resources.displayMetrics.heightPixels - dp(112)))
                        ballX = params.x; ballY = params.y
                        runCatching { wm.updateViewLayout(layout, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(hold)
                    if (moved) OverlayPosition.save(service, "snapshot", params)
                    else if (!longPressed) capture()
                }
                MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(hold)
            }
            true
        }
        bar = layout
        wm.addView(layout, params)
    }

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var longPressed = false

    private fun remove(view: View?) { if (view != null) runCatching { wm.removeViewImmediate(view) } }
}

/**
 * 快照学习模块门面：UI / 磁贴 / 桥共用的入口。
 * 悬浮窗操作一律主线程执行；服务断开时同步复位。
 */
object LearningModule {
    private val main = Handler(Looper.getMainLooper())
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> get() = _active
    const val START_TOAST = "目标页面或弹窗出现时点「快照」，长按退出"
    const val AUTOMATION_MESSAGE = "本功能需要无障碍服务，请先切换至无障碍模式，再开启。"
    const val ACCESSIBILITY_OFF_MESSAGE = "检测到无障碍已关闭，请先开启卫士的无障碍服务。"

    internal fun publish(value: Boolean) { _active.value = value }

    /** 界面与入口共用的门禁文案；null = 可开启。 */
    fun gate(): String? {
        if (!AndroidTarget.R) return "冻结画面需要 Android 11"
        val service = A11yService.instance ?: return ACCESSIBILITY_OFF_MESSAGE
        if (!service.settingsReadyForLearning()) return "请先开启普通无障碍守护并停止其他录制"
        return null
    }

    private fun overlay(): LearningOverlay? = A11yService.instance?.learningOverlay

    /** 开启：成功返回 null，失败返回给用户的原因。任意线程可调。 */
    fun start(): String? {
        if (_active.value) return null
        val service = A11yService.instance ?: return ACCESSIBILITY_OFF_MESSAGE
        if (!AndroidTarget.R) return "冻结画面需要 Android 11，暂不能冻结画面"
        if (Looper.myLooper() == Looper.getMainLooper()) return startOnMain(service)
        main.post { startOnMain(service)?.let { android.widget.Toast.makeText(service, it, android.widget.Toast.LENGTH_LONG).show() } }
        return null
    }

    private fun startOnMain(service: A11yService): String? {
        if (A11yService.instance !== service) return ACCESSIBILITY_OFF_MESSAGE
        gate()?.let { return it }
        return runCatching {
            service.learningOverlay.start(withImage = true)
            li.gkd.app.util.ToastUtils.show(START_TOAST)
            null
        }.getOrElse { it.message ?: "暂时无法开启快照学习" }
    }

    fun stop(message: String? = "快照学习已退出") {
        val service = A11yService.instance
        _active.value = false
        if (service == null) return
        val run = Runnable {
            runCatching { service.learningOverlay.stop(message ?: "快照学习已退出") }
                .onFailure { LogUtils.w("learning_stop_failed ${it.javaClass.simpleName}") }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    /**
     * 强制清理：无论状态标志为何值，主线程摘窗并收口（服务断开 / 磁贴关闭 / 桥强制关闭）。
     */
    fun forceClear() {
        val service = A11yService.instance
        _active.value = false
        if (service == null) return
        val run = Runnable {
            runCatching { service.learningOverlay.stop(null) }
                .onFailure { LogUtils.w("learning_force_clear_failed ${it.javaClass.simpleName}") }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    /** 服务断开：窗口已被系统摘除，只清状态。 */
    fun onServiceLost() {
        _active.value = false
    }
}
