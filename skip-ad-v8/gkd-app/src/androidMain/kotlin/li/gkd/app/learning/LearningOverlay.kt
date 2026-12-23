package li.gkd.app.learning

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import li.gkd.app.MainActivity
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.error.displayMessage
import li.gkd.app.logging.LogUtils
import li.gkd.app.service.A11yService
import li.gkd.app.snapshot.SnapshotCaptureHost
import li.gkd.app.snapshot.SnapshotCaptureOutcome
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.launchLogged
import kotlin.math.abs

/**
 * 快照学习悬浮球（v2.1.57 自定义规则新链路入口）。
 *
 * 形态：无障碍层（TYPE_ACCESSIBILITY_OVERLAY）悬浮「快照」球，默认停在屏幕
 * 左上角，可拖动（位置记忆）；轻点 = 冻结当前页面并存档快照，自动跳回应用
 * 打开快照点选；长按 = 退出快照学习。球随无障碍服务存亡（服务断开时系统
 * 直接摘窗，这里同步复位状态，避免 H5 显示与实际不符）。
 *
 * 采集复用 SnapshotCaptureHost（多窗口节点合并 + 截屏，与快照页/磁贴同一
 * 通道）——快照既是「本机快照」列表的一员，也是规则生成的静态底稿。
 */
object LearningOverlay {
    /** 球是否在屏（H5 开关与磁贴的数据源）。 */
    private val _active = MutableStateFlow(false)

    val active: StateFlow<Boolean> get() = _active

    /** 位置记忆（屏幕坐标 dp；null = 默认左上角）。 */
    private var savedX: Int? = null
    private var savedY: Int? = null

    private val main = Handler(Looper.getMainLooper())
    private var ball: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var watcher: Job? = null
    private var capturing = false

    private fun dp(context: Context, value: Int): Int =
        (context.resources.displayMetrics.density * value).toInt()

    private fun prefs() = app.getSharedPreferences("learning_overlay", Context.MODE_PRIVATE)

    /** 球文案与提示（集中在此，H5 教程页共用同一语义）。 */
    const val BALL_LABEL = "快照"
    const val START_TOAST = "目标页面或弹窗出现时点「快照」，长按退出"

    /** 摘球到实际采集的窗口列表稳定等待（ms）。v2.1.60 80→160：窗口列表
     * 与显示合成双周期（vsync×2）+ 保守余量——截图/节点都更稳。 */
    private const val CAPTURE_SETTLE_MS = 160L

    /**
     * 开启：校验通过返回 null；否则返回给用户的失败原因。
     * 悬浮球窗口操作一律主线程执行（H5 桥线程/磁贴 binder 线程直接调
     * WindowManager 会抛 CalledFromWrongThreadException——v2.1.57 真机
     * 实锤「关闭后球还在」根因：removeView 跨线程异常被吞、视图残留）。
     */
    fun start(): String? {
        if (_active.value) return null
        val service = A11yService.instance
            ?: return "无障碍服务未开启，请先开启无障碍服务"
        val wm = service.getSystemService(WindowManager::class.java) ?: return "无障碍服务未就绪，请稍后重试"
        // 桥线程先同步试显；失败再回主线程重试一次（双通道，谁成功算谁）。
        val sync = runCatching { show(service, wm) }.isSuccess
        if (sync) {
            LogUtils.i("learning_overlay::started(sync)")
            watchService()
            ToastUtils.show(START_TOAST)
            return null
        }
        main.post {
            if (_active.value) return@post
            runCatching { show(service, wm) }.fold(
                onSuccess = {
                    LogUtils.i("learning_overlay::started(main)")
                    watchService()
                    ToastUtils.show(START_TOAST)
                },
                onFailure = { ToastUtils.show("无法显示快照按钮，请检查无障碍服务") },
            )
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun show(service: A11yService, wm: WindowManager) {
        val context: Context = service
        fun dp(value: Int) = dp(context, value)
        savedX = prefs().getInt("x", -1).takeIf { it >= 0 }
        savedY = prefs().getInt("y", -1).takeIf { it >= 0 }
        val ballView = TextView(context).apply {
            text = BALL_LABEL
            contentDescription = "快照，长按退出快照学习"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(0xE61F2937.toInt())
                cornerRadius = dp(24).toFloat()
            }
            val pad = dp(14)
            setPadding(pad, pad, pad, pad)
            minHeight = dp(52)
            minWidth = dp(52)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX ?: dp(16)
            y = savedY ?: dp(200)
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
        }
        attachTouch(wm, ballView, lp, service)
        wm.addView(ballView, lp)
        ball = ballView
        params = lp
        _active.value = true
    }

    /** 拖动 + 长按退出 + 轻点采集。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(
        wm: WindowManager,
        view: TextView,
        lp: WindowManager.LayoutParams,
        service: A11yService,
    ) {
        var downX = 0
        var downY = 0
        var startX = 0f
        var startY = 0f
        var moved = false
        var longPressed = false
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        val quitRunnable = Runnable {
            longPressed = true
            stop("已退出快照学习")
        }
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = lp.x
                    downY = lp.y
                    startX = event.rawX
                    startY = event.rawY
                    moved = false
                    longPressed = false
                    main.postDelayed(quitRunnable, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        main.removeCallbacks(quitRunnable)
                        val screen = service.resources.displayMetrics
                        lp.x = (downX + dx.toInt()).coerceIn(0, (screen.widthPixels - view.width).coerceAtLeast(0))
                        lp.y = (downY + dy.toInt()).coerceIn(0, (screen.heightPixels - view.height).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(quitRunnable)
                    if (moved) {
                        prefs().edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                    } else if (!longPressed && event.actionMasked == MotionEvent.ACTION_UP && view.isEnabled) {
                        view.performClick()
                        capture()
                    }
                    true
                }
                else -> true
            }
        }
    }

    /**
     * 轻点采集：冻结当前页面 → 存档 → 自动跳回应用打开快照点选。
     *
     * v2.1.59 修复「快照没有图片/不能点选」链路：
     * · 采集前先把球摘窗（80ms 后再拍）——悬浮窗既是 TYPE_ACCESSIBILITY_OVERLAY
     *   窗口，不摘会被 takeScreenshot 拍进画面、也会混进 service.windows 的
     *   多窗口节点合并（球本体节点污染快照树）；
     * · 拍完恢复球（学习会话继续）；
     * · 截图失败（应用禁止截屏/系统不回执）不再致命——节点树独立采集成功
     *   即入档，H5 端走控件布局回退（无图也能点选）。
     */
    private fun capture() {
        if (capturing || SnapshotCaptureHost.isCapturing) return
        val view = ball ?: return
        capturing = true
        ToastUtils.show("正在冻结当前页面")
        // ① 摘球（主线程）——出画面 + 出窗口列表
        hideBallTemporarily(view)
        // ② 延迟 80ms 等窗口列表刷新（参考实现同款节奏）
        main.postDelayed(
            {
                appScope.launchLogged {
                    val outcome = runCatching { SnapshotCaptureHost.capture() }
                    main.post {
                        capturing = false
                        restoreBall()
                        outcome.fold(
                            onSuccess = { result ->
                                when (result) {
                                    is SnapshotCaptureOutcome.Captured -> {
                                        /* v2.1.61 架构对齐参考实现：采集成功后不再跳
                                         * Activity/走 H5 读图——定格层直接接管当前页面
                                         * （内存位图 Canvas 直绘）。位图从刚落盘的
                                         * webp 解码一次，再经 isRealImage 分类（单色
                                         * 黑占位/白底蓝字占位 → 假图走控件布局，
                                         * 杜绝「假图」当真图显示）。 */
                                        val snap = result.value
                                        LogUtils.i(
                                            "learning_overlay::captured id=${snap.id} nodes=${snap.nodes.size}",
                                        )
                                        stopInternal(null)
                                        appScope.launchLogged(Dispatchers.IO) {
                                            val decoded =
                                                runCatching {
                                                    android.graphics.BitmapFactory.decodeFile(
                                                        li.gkd.app.snapshot.SnapshotStore.screenshotFile(snap.id).absolutePath,
                                                    )
                                                }.getOrNull()
                                            val bmp =
                                                if (decoded != null && LearningMarkOverlay.isRealImage(decoded)) decoded
                                                else {
                                                    decoded?.recycle()
                                                    null
                                                }
                                            main.post {
                                                LearningMarkOverlay.show(
                                                    LearningMarkOverlay.MarkFrame(snap, bmp),
                                                )
                                                if (bmp == null) {
                                                    ToastUtils.show("无有效截图（应用限制或系统未回执）——已显示控件布局，点选照常")
                                                }
                                            }
                                        }
                                    }
                                    is SnapshotCaptureOutcome.Busy -> ToastUtils.show("上一次快照还在保存，稍候再点")
                                }
                            },
                            onFailure = { e ->
                                LogUtils.w("learning_overlay::capture_failed ${e.displayMessage()}")
                                ToastUtils.show("快照失败：${e.displayMessage().ifBlank { "无法采集当前页面" }}")
                            },
                        )
                    }
                }
            },
            CAPTURE_SETTLE_MS,
        )
    }

    /** 摘球但保留会话状态（采集期间球不可见；stop 会另行收口）。 */
    private fun hideBallTemporarily(view: TextView) {
        val service = A11yService.instance ?: return
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        runCatching { wm.removeViewImmediate(view) }
            .onFailure { runCatching { wm.removeView(view) } }
    }

    /** 采集结束恢复球（仍在本会话且窗口可用时）。 */
    private fun restoreBall() {
        val v = ball ?: return
        val lp = params ?: return
        if (!_active.value) return
        val service = A11yService.instance ?: return
        val wm = service.getSystemService(WindowManager::class.java) ?: return
        if (v.isAttachedToWindow) return
        runCatching { wm.addView(v, lp) }
            .onFailure { LogUtils.w("learning_overlay::restore_failed") }
    }

    /**
     * 拍后回流：直达卫士快照点选页（拍完即点）。
     * v2.1.58 加 REORDER_TO_FRONT：卫士几乎总在任务栈（悬浮球从规则页开启），
     * 直接把现有实例提到前台比重建快，也绕开部分 ROM 的后台启动限制。
     */
    private fun bringToFront(snapshotId: Long) {
        runCatching {
            app.startActivity(
                Intent(app, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_LEARNING_SNAPSHOT, snapshotId)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    ),
            )
        }.onFailure {
            LogUtils.w("learning_overlay::bring_front_failed")
            ToastUtils.show("快照已保存，请回卫士打开「本机快照」")
        }
    }

    /** 服务断开时同步复位（窗口已被系统摘除，这里只清状态与回调）。 */
    private fun watchService() {
        watcher?.cancel()
        watcher = appScope.launchLogged {
            A11yService.instanceFlow.collect { service ->
                if (service == null && _active.value) {
                    main.post { stopInternal("无障碍服务已断开，快照学习已退出") }
                }
            }
        }
    }

    /** 关闭球（用户主动退出/采集完成/服务断开共用收口）。 */
    fun stop(reason: String) {
        if (!_active.value) return
        stopInternal(reason)
        if (reason != null) ToastUtils.show(reason)
    }

    /**
     * 强制清理（v2.1.58）：状态标志与视图脱节的兜底——无论 _active 为何值，
     * 把窗口引用全部收走并主线程摘除。幂等：无视图时静默返回。
     */
    fun forceClear() {
        val view = ball
        ball = null
        params = null
        _active.value = false
        watcher?.cancel()
        watcher = null
        if (view != null) {
            val wm = A11yService.instance?.getSystemService(WindowManager::class.java)
            main.post {
                runCatching { wm?.removeViewImmediate(view) }
                    .onFailure { runCatching { wm?.removeView(view) } }
            }
        }
    }

    /** 主线程摘窗（跨线程 removeView 会抛异常——v2.1.57「关不掉」根因）。 */
    private fun stopInternal(reason: String?) {
        watcher?.cancel()
        watcher = null
        val view = ball
        ball = null
        params = null
        _active.value = false
        if (view != null) {
            val service = A11yService.instance
            val wm = service?.getSystemService(WindowManager::class.java)
            fun remove() {
                runCatching { wm?.removeViewImmediate(view) }
                    .onFailure {
                        LogUtils.w("learning_overlay::remove_failed ${it.javaClass.simpleName}")
                        // 兜底：removeViewImmediate 失败再试 removeView
                        runCatching { wm?.removeView(view) }
                    }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) remove() else main.post { remove() }
        }
        LogUtils.i("learning_overlay::stopped reason=$reason")
    }
}
