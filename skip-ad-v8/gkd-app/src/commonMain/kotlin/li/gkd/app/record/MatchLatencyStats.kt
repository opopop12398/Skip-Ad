package li.gkd.app.record

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * v8.1.1 匹配链路延迟画像（跳过速度回归的量化依据）。
 *
 * 采集点（全部纯内存原子操作，采样在动作完成时——天然低频，绝不阻塞主链）：
 * · 事件到达 → 动作完成（端到端，用户感知口径）；
 * · 扫描开始 → 规则命中（规则评估耗时）；
 * · 动作开始 → API 返回（动作执行耗时，v8.0.x 已有 durationMs，此处为分布视角）。
 *
 * 每类指标保留最近 64 个样本（环形），报告导出 p50/p95/均值——
 * 「优化前后对比表」从此有真实数字，不再只有主观感受。
 *
 * v2.1.45 日志详情优化（为后续迭代准备——本轮 12 条新反馈复盘实锤三缺口）：
 * ① 检出通道归因：本次命中由哪条调度通道触发（event/forced/verify/compensation/
 *    rules/screen/root/foreground/app_fix/rule_delay/recheck）。v2.1.45 修复
 *    「同版本有人完美有人无反应」靠的是三层时序差异分析（#2864=52ms vs
 *    #2889=2028ms，40 倍差全在检出调度侧）——上一版日志没有通道字段，只能
 *    靠理论推演；下一轮反馈上传即自带归因。
 * ② 页态归因：命中时页面是否已稳态（pageAge>pageSettleMillis）+ 页龄 ms。
 *    「微信已开>5s 再进小程序」主场景正是稳态分支——v2.1.44 期投诉设备的
 *    触发行将直接显示「稳态」标签，无需再从事件密度反推。
 * ③ 事件→首扫延迟：地板/节流效果的第一手测量（v2.1.44 设备此值应呈 800/
 *    1600ms 台阶，v2.1.45 应回落 ≤500ms）。
 * 附带：地板补偿派发计数（v2.1.45 补偿扫描生产遥测——补偿通道命中占比
 * 即「永不检出」场景的挽回量）。
 */
object MatchLatencyStats {
    private const val SAMPLES = 64

    private class Ring {
        val data = LongArray(SAMPLES)
        var head = 0
        var size = 0

        fun add(value: Long) {
            if (value < 0 || value > 60_000) return // 脏样本防线（时钟跳变/跨进程）
            data[head] = value
            head = (head + 1) % SAMPLES
            if (size < SAMPLES) size++
        }

        fun percentile(p: Double): Long {
            if (size == 0) return -1
            val copy = data.copyOf(size).apply { sort() }
            val idx = min(copy.size - 1, (p * (copy.size - 1)).toInt())
            return copy[idx]
        }

        fun mean(): Long =
            if (size == 0) -1 else data.copyOf(size).sum() / size
    }

    private val eventToAction = Ring()
    private val scanToMatch = Ring()
    private val actionDuration = Ring()
    // v2.1.45：事件→首扫（地板/节流第一手测量；扫描启动时采样）。
    // var 仅为 resetForTest 可整体置换，采样路径全部经引用读取。  
    private var eventToScan = Ring()

    /** 最近一次事件到达时间锚（AndroidMatchHost 在事件过基础过滤后刷新）。 */
    @Volatile
    private var lastEventArrivalMs: Long = -1

    @Volatile
    private var scanStartMs: Long = -1

    @Volatile
    private var matchAtMs: Long = -1

    // ── v2.1.45 检出通道/页态归因（纯计数，动作完成时采样）──
    private val channelCounts = LinkedHashMap<String, AtomicLong>()
    private val settledMatches = AtomicLong(0)
    private val freshMatches = AtomicLong(0)
    private val floorCompensationDispatches = AtomicLong(0)

    fun onEventArrived(nowMs: Long) {
        lastEventArrivalMs = nowMs
    }

    fun onScanStarted(nowMs: Long) {
        scanStartMs = nowMs
        matchAtMs = -1
        if (lastEventArrivalMs in 0..nowMs) eventToScan.add(nowMs - lastEventArrivalMs)
    }

    fun onMatched(nowMs: Long) {
        if (matchAtMs >= 0) return // 每轮扫描只记首个命中
        matchAtMs = nowMs
        if (scanStartMs in 0..nowMs) scanToMatch.add(nowMs - scanStartMs)
    }

    fun onActionCompleted(nowMs: Long, actionDurationMs: Long) {
        if (actionDurationMs >= 0) actionDuration.add(actionDurationMs)
        if (lastEventArrivalMs in 0..nowMs) eventToAction.add(nowMs - lastEventArrivalMs)
    }

    /** v2.1.45：动作完成瞬间的端到端值（事件→动作），随触发行上传；无有效锚时 null。 */
    fun currentEventToActionMs(nowMs: Long): Long? =
        lastEventArrivalMs.takeIf { it in 0..nowMs }?.let { nowMs - it }

    /** v2.1.45：检出通道 + 页态计数（completed 回调采样——与动作行同源）。 */
    fun onTriggerAttribution(channel: String, settledPage: Boolean) {
        channelCounts.getOrPut(channel) { AtomicLong(0) }.incrementAndGet()
        if (settledPage) settledMatches.incrementAndGet() else freshMatches.incrementAndGet()
    }

    /** v2.1.45：地板补偿派发计数（AndroidMatchHost.scheduleFloorCompensation 到期派发时）。 */
    fun onFloorCompensationDispatched() {
        floorCompensationDispatches.incrementAndGet()
    }

    /** 报告文本（FeedbackReport 第 5 节）；无样本时返回 null（不打印噪音行）。 */
    fun summaryText(): String? {
        if (eventToAction.size == 0 && scanToMatch.size == 0) return null
        val parts = mutableListOf<String>()
        ringLine("事件→动作", eventToAction)?.let { parts.add(it) }
        ringLine("事件→首扫", eventToScan)?.let { parts.add(it) }
        ringLine("扫描→命中", scanToMatch)?.let { parts.add(it) }
        ringLine("动作API耗时", actionDuration)?.let { parts.add(it) }
        if (parts.isEmpty()) return null
        return "匹配性能窗口(最近样本): ${parts.joinToString(" · ")}（p50/p95, ms）"
    }

    /**
     * v2.1.45：检出通道/页态窗口行（FeedbackReport 第 5 节）。
     * 例：检出通道窗口: event 12 · forced 5 · compensation 2（命中 n=19）｜
     *     稳态命中 7（37%）· 地板补偿派发 3 次
     * 服务端口径：compensation 占比 = v2.1.45 补偿扫描挽回的「永不检出」量；
     * 稳态占比 = 与 #2889（vivo p95=2028ms）同类场景的直接对照。
     */
    fun channelSummaryText(): String? {
        val total = settledMatches.get() + freshMatches.get()
        if (total == 0L && floorCompensationDispatches.get() == 0L) return null
        val parts = mutableListOf<String>()
        if (total > 0) {
            val channelPart =
                channelCounts.entries
                    .sortedByDescending { it.value.get() }
                    .joinToString(" · ") { "${it.key} ${it.value.get()}" }
            parts.add("命中 n=$total〔$channelPart〕")
            if (settledMatches.get() > 0) {
                val pct = settledMatches.get() * 100 / total
                parts.add("稳态命中 ${settledMatches.get()}（${pct}%）")
            }
        }
        if (floorCompensationDispatches.get() > 0) {
            parts.add("地板补偿派发 ${floorCompensationDispatches.get()} 次")
        }
        if (parts.isEmpty()) return null
        return "检出通道窗口: ${parts.joinToString("｜")}"
    }

    private fun ringLine(label: String, ring: Ring): String? =
        if (ring.size == 0) null else "$label ${ring.percentile(0.5)}/${ring.percentile(0.95)}(n=${ring.size})"

    /** 测试复位。 */
    fun resetForTest() {
        lastEventArrivalMs = -1
        scanStartMs = -1
        matchAtMs = -1
        eventToScan = Ring()
        synchronized(channelCounts) { channelCounts.clear() }
        settledMatches.set(0)
        freshMatches.set(0)
        floorCompensationDispatches.set(0)
    }
}
