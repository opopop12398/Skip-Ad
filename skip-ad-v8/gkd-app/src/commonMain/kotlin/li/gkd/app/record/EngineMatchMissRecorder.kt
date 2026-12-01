package li.gkd.app.record

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.db.SubscriptionIds

/**
 * v8.0.8：匹配未命中聚合记录器（补齐「广告为什么没跳过」的诊断缺口）。
 *
 * 数据来源：RuleQuery.observed 回调（引擎每轮规则评估的结果分布）。
 *
 * 节流策略（对齐 7.15.14 logScanMiss 的降噪思想，速率有界）：
 * · 按 appId 聚合为 8 秒窗口，每个应用每个窗口最多落库 1 条汇总；
 * · 窗口内只统计结果分布（not_matched / node_unavailable / 前台冲突 / 状态跳过…）
 *   与涉及的规则组，绝不逐规则逐事件落库；
 * · 任一规则命中（matched=true）→ 该应用窗口直接丢弃（成功路径由
 *   action_performed / action_log 记录，不产生 miss 噪音）；
 * · 追踪的应用数有界（24），超出淘汰最旧；
 * · flushAll() 在报告构建前调用，保证最近一个未到期窗口也能进上传。
 *
 * v8.1.1 两项升级：
 * · 【误判根治】跳过成功后抑制窗内该应用的未命中轮次一律不记——v8.1.0 及以前，
 *   跳过成功后应用内容页的 not_matched 评估会开启新窗口，上传报告出现与事实
 *   相反的 match_miss（「已跳过却记为未命中」事故）。
 * · 【热路径瘦身】同窗口内同一规则的重复轮次不再重复构建组名字符串与样本
 *   （identity 去重）——广告动画期的高频评估轮次不再产生每轮字符串分配。
 *
 * v8.2.0：窗口记 firstActivityId（v8.1.9 后 12h 日志分析实锤——未命中归因
 * 缺页面维度，无法区分「开屏未命中」与「页内评估」；detail 字段序即 JSON 序，
 * activityId 前置防报告渲染截断）。
 *
 * 写入经 EngineEventLogWriter（非阻塞有界队列），绝不影响匹配主链路。
 */
object EngineMatchMissRecorder {
    private const val WINDOW_MS = 8_000L
    private const val MAX_TRACKED_APPS = 24

    private val json = Json { encodeDefaults = false }

    /** v8.1.1 测试注入点（生产恒为 null → EngineEventLogWriter.log）。 */
    @Volatile
    internal var sinkForTest: ((kind: String, message: String, level: Int, appId: String?, detail: String?) -> Unit)? = null

    private fun emit(kind: String, message: String, level: Int, appId: String, detail: String?) {
        sinkForTest?.invoke(kind, message, level, appId, detail)
            ?: EngineEventLogWriter.log(kind, message, level, appId, null, detail)
    }

    private class Window {
        var startMs = 0L
        var scans = 0
        var lastAppId: String? = null

        // v8.2.0：窗口首个 activityId（页面归因：开屏 vs 页内）；窗口跨页面时
        // 保留首个（广告未命中场景页面通常未切换）。
        var firstActivityId: String? = null

        val statuses = LinkedHashMap<String, Int>()
        val groups = LinkedHashSet<String>()

        // v8.1.1：同窗口已计入的规则 identity（去重——重复轮次零字符串分配）
        val seenRules = HashSet<Int>()

        // v8.1.0：首个 not_matched 样本（规则名 + 选择器原文截断）
        var sampleRule: String? = null
        var sampleSelector: String? = null

        fun reset(now: Long, appId: String?, activityId: String? = null) {
            startMs = now
            scans = 0
            lastAppId = appId
            firstActivityId = activityId
            statuses.clear()
            groups.clear()
            seenRules.clear()
            sampleRule = null
            sampleSelector = null
        }
    }

    private val windows = LinkedHashMap<String, Window>()
    private var lastSubsName: Long = -1
    private var lastSubsNameValue: String = ""

    /** 引擎每轮规则评估结果回传（同步、纯内存、O(1)）。matched=true 表示有规则命中。 */
    fun record(
        ruleSubsId: Long,
        groupName: String?,
        appId: String?,
        status: String,
        matched: Boolean,
        sampleRuleName: String? = null,
        sampleSelector: String? = null,
        ruleIdentity: Int? = null,
        nowMs: Long = System.currentTimeMillis(),
        activityId: String? = null,
    ) {
        val key = appId ?: return
        val now = nowMs
        synchronized(this) {
            if (matched) {
                // 命中：丢弃该应用窗口，成功由 action 通道记录
                windows.remove(key)
                return
            }
            // v8.1.1 误判根治：跳过成功后的抑制窗内，该应用的未命中轮次一律不记。
            // 「已经匹配并执行动作的事件不能被后续未命中事件覆盖为 match_miss」。
            if (EngineSkipOutcomeTracker.suppressMiss(key, now)) return
            if (windows.size > MAX_TRACKED_APPS) {
                val oldest = windows.keys.firstOrNull() ?: return
                flushLocked(oldest, windows.remove(oldest)!!)
            }
            val window =
                windows.getOrPut(key) {
                    Window().also { it.reset(now, key, activityId) }
                }
            if (now - window.startMs >= WINDOW_MS) {
                flushLocked(key, window)
                window.reset(now, key, activityId)
            }
            window.scans++
            window.statuses.merge(status, 1, Int::plus)
            // v8.1.1：同窗口同一规则去重（首个轮次计入组名与样本，重复轮次只计扫描数）
            val firstSeen = ruleIdentity == null || window.seenRules.add(ruleIdentity)
            if (firstSeen) {
                window.groups.add("${subsName(ruleSubsId)}·${groupName ?: "?"}")
                // v8.1.0：首个 not_matched 轮次保留关键样本（规则名+选择器原文）——
                // 「聚合但保留关键样本」：服务端可据此直接写新规则，不必猜选择器。
                if (status == "not_matched" && window.sampleRule == null && sampleRuleName != null) {
                    window.sampleRule = sampleRuleName
                    window.sampleSelector = sampleSelector
                }
            }
        }
    }

    /** 报告构建/上传前调用：把未到期窗口也落库（最近一次未命中最重要）。 */
    fun flushAll() {
        synchronized(this) {
            val iterator = windows.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                iterator.remove()
                flushLocked(entry.key, entry.value)
            }
        }
    }

    private fun flushLocked(appId: String, w: Window) {
        if (w.scans <= 0) return
        val distribution =
            w.statuses.entries.joinToString(" · ") { (status, count) -> "$status×$count" }
        val groups = w.groups.joinToString(" / ").take(200)
        emit(
            kind = "match_miss",
            message = "❓ 规则未命中（$appId）：${w.scans} 轮评估未命中 · 组[$groups] · $distribution" +
                (w.sampleRule?.let { " · 样本[$it]" } ?: "") + " ——上传日志可帮我们补规则",
            level = 0,
            appId = appId,
            detail = json.encodeToString(
                MatchMissDetail.serializer(),
                MatchMissDetail(
                    // v8.2.0：activityId 前置——报告渲染截断时优先保活（页面归因）
                    activityId = w.firstActivityId,
                    windowStartMs = w.startMs,
                    scans = w.scans,
                    statuses = w.statuses,
                    groups = w.groups.toList(),
                    sampleRule = w.sampleRule,
                    sampleSelector = w.sampleSelector?.take(160),
                ),
            ),
        )
    }

    /** 测试复位。 */
    fun resetForTest() {
        synchronized(this) { windows.clear() }
    }

    private fun subsName(subsId: Long): String {
        if (subsId == lastSubsName) return lastSubsNameValue
        val name =
            if (SubscriptionIds.isLocal(subsId)) "本地" else "订阅$subsId"
        lastSubsName = subsId
        lastSubsNameValue = name
        return name
    }
}

@Serializable
private data class MatchMissDetail(
    // v8.2.0：字段序即 JSON 序——activityId 前置保证截断保活
    val activityId: String? = null,
    val windowStartMs: Long,
    val scans: Int,
    val statuses: Map<String, Int>,
    val groups: List<String>,
    val sampleRule: String? = null,
    val sampleSelector: String? = null,
)
