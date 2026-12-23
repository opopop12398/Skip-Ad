package li.gkd.app.learning

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import li.gkd.app.appScope
import li.gkd.app.logging.LogUtils
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.NodeInfo
import li.gkd.app.service.A11yService
import li.gkd.app.subscription.CustomRules
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.launchLogged
import org.json.JSONArray
import org.json.JSONObject

/**
 * v2.1.61 快照定格层（自定义规则新链路 · 核心架构对齐参考实现）。
 *
 * 与参考实现同构：轻点悬浮球采集完成后，本层以 TYPE_ACCESSIBILITY_OVERLAY
 * 全屏接管当前页面——
 * · 冻结位图直接从内存绘制（零磁盘中转、零 WebView 中转、零 base64——
 *   截图「没有图片」的整条易断链路被移除：位图在采集协程里，Canvas 直绘）；
 * · 位图缺失（应用禁止截屏/系统无回执）时绘制静态控件布局（节点矩形 +
 *   文字标签），点选照常——参考实现 controls-only 同款兜底；
 * · 所有触摸在本层消费，绝不转发给底层应用（画面已冻结，标记不会误点）；
 * · 就地点选目标 → 就地「补选标识」→ 就地「确认保存」（GKD 组入 #−2
 *   本地订阅即刻生效）；延迟/次数微调后续在卫士内编辑（本机快照列表）。
 */
object LearningMarkOverlay {
    /** 定格帧：内存快照树 + 内存位图（可能为 null → 控件布局模式）。 */
    class MarkFrame(val snapshot: ComplexSnapshot, val bitmap: Bitmap?)

    private val main = Handler(Looper.getMainLooper())
    private var frame: MarkFrame? = null
    private var marker: MarkView? = null
    private var bar: LinearLayout? = null
    private var draft: SnapshotLearningFactory.Draft? = null
    private var anchorMode = false
    private var statusText: TextView? = null

    private fun dp(context: Context, v: Int): Int = (context.resources.displayMetrics.density * v).toInt()

    private fun wm(): WindowManager? = A11yService.instance?.getSystemService(WindowManager::class.java)

    private fun status(msg: String) {
        statusText?.text = msg
        if (marker?.barVisible == false) marker?.invalidate()
        LogUtils.i("mark_overlay::status $msg")
    }

    /** 展示定格层（主线程）。 */
    fun show(input: MarkFrame) {
        clearViews()
        val service = A11yService.instance ?: return
        val context: Context = service
        frame = input
        draft = null
        anchorMode = false

        val markerView = MarkView(context)
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            )
        markerView.onTap = { x, y -> handleTap(x, y) }
        val w = wm()
        val markerAdded = w != null && runCatching { w.addView(markerView, params) }.isSuccess
        if (!markerAdded) {
            LogUtils.w("mark_overlay::marker_add_failed")
            frame = null
            ToastUtils.show("无法显示定格层，请重试")
            return
        }
        marker = markerView

        val barView = buildBar(context)
        val barParams =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.START
            }
        val barAdded = runCatching { w.addView(barView, barParams) }.isSuccess
        if (barAdded) {
            bar = barView
        } else {
            LogUtils.w("mark_overlay::bar_add_failed")
            // 栏挂不上时把操作内嵌进标记层顶部按钮（点选/标识/确认/退出全可用）
            markerView.fallbackConfirm = { confirmSave() }
            markerView.fallbackAnchor = { toggleAnchor() }
            markerView.fallbackExit = { dismiss(null) }
        }
        markerView.barVisible = barAdded
        status(
            if (input.bitmap != null) "画面已定格，轻点目标按钮；也可「补选标识」再点独有标题"
            else "控件已定格（无截图），直接在布局上点目标按钮",
        )
    }

    private fun clearViews(): Boolean {
        val m = marker
        val b = bar
        marker = null
        bar = null
        if (m != null) runCatching { wm()?.removeViewImmediate(m) }
        if (b != null) runCatching { wm()?.removeViewImmediate(b) }
        return true
    }

    private fun buildBar(context: Context): LinearLayout {
        fun dp(v: Int) = dp(context, v)
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val status = TextView(context).apply {
            text = "已定格"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), dp(10), dp(8), dp(10))
            background = GradientDrawable().apply { setColor(0xD91F2937.toInt()); cornerRadius = dp(14).toFloat() }
            layoutParams =
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(10), 0, dp(8), 0)
                    gravity = Gravity.CENTER_VERTICAL
                }
        }
        statusText = status
        row.addView(status)
        fun button(label: String, onClick: () -> Unit): TextView =
            TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(Color.WHITE)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(10), dp(16), dp(10))
                minimumHeight = dp(44)
                background =
                    GradientDrawable().apply {
                        setColor(0xE61F2937.toInt())
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), 0x66FFFFFF.toInt())
                    }
                setOnClickListener { onClick() }
                layoutParams =
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        setMargins(dp(6), 0, 0, 0)
                        gravity = Gravity.CENTER_VERTICAL
                    }
            }
        row.addView(button("标识") { toggleAnchor() })
        row.addView(button("确认") { confirmSave() })
        row.addView(button("退出") { dismiss(null) })
        return row
    }

    private fun toggleAnchor() {
        val f = frame ?: return
        val d = draft
        if (d == null) return status("先点目标按钮，再补选标识")
        if (d.evidence != null && !anchorMode) {
            // 已有标识：再点「标识」= 清除重选
            d.evidence = null
            anchorMode = true
            marker?.invalidate()
            return status("已清除标识，请点弹窗或页面内独有的标题或控件")
        }
        anchorMode = !anchorMode
        status(if (anchorMode) "请点弹窗或页面内独有的标题或标识（不要选目标本身）" else "已选：${d.label}")
    }

    /** 屏幕坐标（触摸）→ 快照坐标（点选/生成）。 */
    private fun handleTap(rawX: Float, rawY: Float) {
        val f = frame ?: return
        val markerView = marker ?: return
        val snap = f.snapshot
        if (snap.screenWidth <= 0 || snap.screenHeight <= 0) return
        val sx = markerView.width.toFloat() / snap.screenWidth
        val sy = markerView.height.toFloat() / snap.screenHeight
        if (sx <= 0f || sy <= 0f) return
        val x = (rawX / sx).toInt()
        val y = (rawY / sy).toInt()
        if (anchorMode) {
            val d = draft ?: return
            when (val r = SnapshotLearningFactory.anchor(snap, x, y, d.targetId)) {
                is SnapshotLearningFactory.AnchorResult.Ok -> {
                    d.evidence = r.selector
                    anchorMode = false
                    markerView.invalidate()
                    status("已添加页面标识：${r.label}——可「确认」保存")
                }
                is SnapshotLearningFactory.AnchorResult.Err -> status(r.failure.message)
            }
            return
        }
        when (val r = SnapshotLearningFactory.draft(snap, x, y)) {
            is SnapshotLearningFactory.DraftResult.Ok -> {
                draft = r.draft
                markerView.invalidate()
                status(
                    if (r.draft.isRegion) "已按区域定位：${r.draft.label}（区域规则须「标识」补选页面标识）"
                    else "已选：${r.draft.label}${if (r.draft.evidence != null) "（标识已带）" else ""}——可「确认」",
                )
            }
            is SnapshotLearningFactory.DraftResult.Err -> status(r.failure.message)
        }
    }

    /** 确认保存：校验 → GKD 组入 #−2 本地订阅 → 生效。 */
    private fun confirmSave() {
        val f = frame ?: return
        val d = draft ?: return status("先在画面上点目标按钮")
        if (d.isRegion && d.evidence == null) return status("区域规则须先「标识」补选页面标识")
        val problem = SnapshotLearningFactory.verify(f.snapshot, d)
        if (problem != null) return status(problem)
        val json5 = buildGroupJson5(f.snapshot, d)
        appScope.launchLogged {
            val result =
                runCatching {
                    CustomRules.upsert(
                        CustomRules.UpsertInput(scope = "app", appId = f.snapshot.appId, groupKey = null, json5 = json5),
                    )
                }.getOrElse { CustomRules.OpResult.Err(it.message ?: "保存异常") }
            main.post {
                when (result) {
                    is CustomRules.OpResult.Ok -> {
                        LogUtils.i("mark_overlay::saved name=${result.name}")
                        dismiss(null)
                        ToastUtils.show("规则已生效，现在去试试效果吧！\n延迟等参数可稍后在「自定义名单」调整")
                    }
                    is CustomRules.OpResult.Err -> status("保存失败：${result.reason}")
                }
            }
        }
    }

    /** GKD 组 JSON5（规则名/动作/参数与 H5 编辑器同一形态；延迟走默认档）。 */
    private fun buildGroupJson5(snap: ComplexSnapshot, d: SnapshotLearningFactory.Draft): String {
        val matches = JSONArray().apply {
            put(d.targetSelector)
            if (!d.evidence.isNullOrEmpty()) put(d.evidence)
        }
        val rule =
            JSONObject().apply {
                put("key", 0)
                put("name", d.label.take(20))
                put("action", gkdAction(d.action))
                put("matches", matches)
                put("actionDelay", 0L)
                put("matchDelay", 0L)
                put("matchTime", if (d.skipType == "开屏广告") 10_000L else 0L)
                put("resetMatch", if (d.isRegion) "app" else "activity")
                if (d.isRegion && d.point != null) {
                    put(
                        "position",
                        JSONObject()
                            .put("left", "width * ${d.point.first} / 100000")
                            .put("top", "height * ${d.point.second} / 100000"),
                    )
                }
            }
        val group =
            JSONObject().apply {
                put("name", "${d.label.take(24)}·快照#${snap.id}")
                put("enable", true)
                put("actionCd", if (d.isRegion) 1_000L else 2_000L)
                put("actionMaximum", if (d.isRegion) 1 else 6)
                put("fastQuery", false)
                put("rules", JSONArray().put(rule))
            }
        return group.toString(2)
    }

    /** GKD 动作映射：clickCenter → click（GKD click 即节点中心手势点击）。 */
    private fun gkdAction(a: String): String =
        when (a) {
            "click", "clickCenter" -> "click"
            "clickNode" -> "clickNode"
            "longClick", "longClickCenter" -> "longClick"
            "longClickNode" -> "longClickNode"
            "back" -> "back"
            else -> "click"
        }

    fun dismiss(message: String?) {
        frame = null
        draft = null
        anchorMode = false
        clearViews()
        if (message != null) ToastUtils.show(message)
    }

    /**
     * 定格视图：冻结位图（内存直绘，缩放到屏幕）/ 控件布局（无截图兜底）+
     * 节点矩形与标签 + 选中高亮 + 选点圆。触摸全部消费（画面冻结期间
     * 绝不透传给底层应用——误点防护与参考实现同款语义）。
     */
    private class MarkView(context: Context) : View(context) {
        var onTap: ((Float, Float) -> Unit)? = null
        var fallbackConfirm: (() -> Unit)? = null
        var fallbackAnchor: (() -> Unit)? = null
        var fallbackExit: (() -> Unit)? = null
        var barVisible: Boolean = false

        private val fallbackButtons = ArrayList<Pair<Rect, () -> Unit>>()
        private val fallbackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61F2937.toInt() }
        private val fallbackTextPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 26f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
        private val fallbackStatusPaint =
            android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f }

        private val frameRef: MarkFrame?
            get() = LearningMarkOverlay.frame

        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val rectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = 0x598FD7FF }
        private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFBCE4FF.toInt(); textSize = 20f }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f; color = 0xFF7CFFB2.toInt() }
        private val selFillPaint = Paint().apply { color = 0x147CFFB2 }
        private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = 0xFF7CFFB2.toInt() }
        private val bgPaint = Paint().apply { color = 0xF2202824.toInt() }

        private val scratch = Rect()

        private fun layoutNodes(): List<NodeInfo> =
            frameRef?.snapshot?.nodes
                ?.asSequence()
                ?.filter { it.attr.visibleToUser && it.attr.hasArea && !it.attr.editable }
                ?.sortedByDescending { it.attr.width.toLong() * it.attr.height }
                ?.take(240)
                ?.toList()
                .orEmpty()

        override fun onDraw(canvas: Canvas) {
            val f = frameRef ?: return
            val snap = f.snapshot
            if (snap.screenWidth <= 0 || snap.screenHeight <= 0) return
            val sx = width.toFloat() / snap.screenWidth
            val sy = height.toFloat() / snap.screenHeight
            // ① 底：冻结位图（内存直绘）或静态布局底色
            if (f.bitmap != null) {
                scratch.set(0, 0, width, height)
                canvas.drawBitmap(f.bitmap, null, scratch, bitmapPaint)
            } else {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            }
            // ② 节点矩形 + 标签（布局模式即主要视觉；有图模式为选点辅助）
            val nodes = layoutNodes()
            val textHeight = labelPaint.textSize
            for (n in nodes) {
                val a = n.attr
                val l = a.left * sx
                val t = a.top * sy
                val r = a.right * sx
                val b = a.bottom * sy
                if (r - l < 3f || b - t < 3f) continue
                canvas.drawRect(l, t, r, b, rectPaint)
                val label = a.text?.trim()?.take(14) ?: a.desc?.trim()?.take(14) ?: a.vid?.take(14)
                if (label != null && r - l > 70f && b - t > 26f) {
                    val tw = labelPaint.measureText(label)
                    canvas.drawRoundRect(l + 4, b - textHeight - 10, l + 12 + tw, b - 4, 8f, 8f, labelBgPaint)
                    canvas.drawText(label, l + 8, b - 12, labelPaint)
                }
            }
            // ③ 选中高亮 + 选点圆
            val d = LearningMarkOverlay.draft
            if (d != null && d.rect.size == 4) {
                val l = d.rect[0] * sx
                val t = d.rect[1] * sy
                val r = d.rect[2] * sx
                val b = d.rect[3] * sy
                canvas.drawRect(l, t, r, b, selFillPaint)
                canvas.drawRect(l, t, r, b, selPaint)
                if (d.isRegion && d.point != null) {
                    val px = (d.rect[0] + (d.rect[2] - d.rect[0]) * d.point.first / 100000f) * sx
                    val py = (d.rect[1] + (d.rect[3] - d.rect[1]) * d.point.second / 100000f) * sy
                    canvas.drawCircle(px, py, 14f, pointPaint)
                }
                if (!d.evidence.isNullOrEmpty()) {
                    // 已带页面标识：状态角标
                    val tag = "标识√"
                    val tw = labelPaint.measureText(tag)
                    canvas.drawRoundRect(width - tw - 40, 18f, width - 20f, 52f, 10f, 10f, labelBgPaint)
                    canvas.drawText(tag, width - tw - 30, 40f, selPaint.apply { style = Paint.Style.FILL })
                    selPaint.style = Paint.Style.STROKE
                }
            }
            // ④ 操作条挂窗失败时的内嵌兜底：顶部状态行 + 标识/确认/退出按钮
            fallbackButtons.clear()
            if (!barVisible) {
                val msg = LearningMarkOverlay.statusText?.text?.toString().orEmpty()
                val shown =
                    android.text.TextUtils.ellipsize(
                        msg,
                        fallbackStatusPaint,
                        (width - 48f).coerceAtLeast(0f),
                        android.text.TextUtils.TruncateAt.END,
                    )
                canvas.drawText(shown.toString(), 24f, 44f, fallbackStatusPaint)
                var bx = 24f
                val top = 64f
                val buttons = listOf("标识" to fallbackAnchor, "确认" to fallbackConfirm, "退出" to fallbackExit)
                for ((label, action) in buttons) {
                    if (action == null) continue
                    val tw = fallbackTextPaint.measureText(label)
                    val right = bx + tw + 48f
                    val bottom = top + 64f
                    canvas.drawRoundRect(bx, top, right, bottom, 16f, 16f, fallbackBgPaint)
                    canvas.drawText(label, bx + 24f, top + 42f, fallbackTextPaint)
                    fallbackButtons.add(Rect(bx.toInt(), top.toInt(), right.toInt(), bottom.toInt()) to action)
                    bx = right + 24f
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // 画面已冻结：所有触摸在本层消费，绝不转发底层应用
            // （参考实现同款语义——标记不会误点真实界面）。
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                if (!barVisible) {
                    val x = event.rawX.toInt()
                    val y = event.rawY.toInt()
                    for ((r, action) in fallbackButtons) {
                        if (r.contains(x, y)) {
                            action()
                            return true
                        }
                    }
                }
                onTap?.invoke(event.rawX, event.rawY)
            }
            return true
        }
    }
}
