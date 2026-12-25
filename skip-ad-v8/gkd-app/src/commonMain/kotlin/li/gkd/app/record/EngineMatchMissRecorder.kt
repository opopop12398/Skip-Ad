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
 * v2.1.1 【同款跨窗口节流】（12h 日志实锤：match_miss 占可见日志行 ~60%，
 * 单应用浏览会话每小时 450 条——快手极速版单窗口最高 1126 轮；INFO 级刷屏
 * 把 EngineEventLogWriter 256 槽队列与 DB 800 条表中的其他信号挤出）：
 * · 同款（同组集 + 同样本规则）窗口连续超过 LOUD_WINDOWS（3）个后进入静默期：
 *   逐窗落库停止，改为每 QUIET_PERIOD_MS（10 分钟）落 1 条【节流汇总】
 *   ——汇总正文保留解析器兼容前缀「规则未命中（pkg）：N 轮评估未命中」，
 *   N 为节流期累计轮次（数据不丢，粒度折叠）；statuses/groups 取节流期并集；
 * · 组集或样本规则变化（新信息）→ 立即恢复逐窗落库（streak 归零）；
 * · 命中成功（matched）→ 该应用节流状态整体清零（成功后重新观察）；
 * · flushAll() 强制落库节流期在途汇总（「最近一次未命中最重要」语义保留——
 *   上传前绝不丢数据）；
 * · 节流状态数有界（同 MAX_TRACKED_APPS），超出淘汰最旧。
 * 效果：重度浏览会话 match_miss 行数 ~98% 递减，队列/DB/上传正文让位给
 * 真实信号（action/outcome/崩溃链）。
 *
 * 写入经 EngineEventLogWriter（非阻塞有界队列），绝不影响匹配主链路。
 */
object EngineMatchMissRecorder {
    private const val WINDOW_MS = 8_000L
    private const val MAX_TRACKED_APPS = 24

    // v2.1.1 同款跨窗口节流参数
    private const val LOUD_WINDOWS = 3 // 前 3 个同款窗口照常逐窗落库
    private const val QUIET_PERIOD_MS = 600_000L // 之后同款每 10 分钟 1 条汇总
    private const val MAX_PENDING_WINDOWS = 150 // 汇总窗口数安全阀（内存有界）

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
        /** v2.1.1：窗口内最后一次评估时刻（节流时钟——测试可注入确定性）。 */
        var lastNowMs = 0L

        // v8.2.0：窗口首个 activityId（页面归因：开屏 vs 页内）；窗口按应用+页面
        // 分开聚合后固定为当前页面，不再把开屏与首页的评估混进同一窗口。
        var firstActivityId: String? = null

        val statuses = LinkedHashMap<String, Int>()
        val groups = LinkedHashSet<String>()

        // v8.1.1：同窗口已计入的规则 identity（去重——重复轮次零字符串分配）
        val seenRules = HashSet<Int>()

        // v8.1.0：首个 not_matched 样本（规则名 + 选择器原文截断）
        var sampleRule: String? = null
        var sampleSelector: String? = null
        var sampleIsLocal = false

        fun reset(now: Long, appId: String?, activityId: String? = null) {
            startMs = now
            scans = 0
            lastNowMs = now
            lastAppId = appId
            firstActivityId = activityId
            statuses.clear()
            groups.clear()
            seenRules.clear()
            sampleRule = null
            sampleSelector = null
            sampleIsLocal = false
        }
    }

    /** v2.1.1：同款跨窗口节流状态（跨窗口存续；matched 时整体清零）。 */
    private class QuietState {
        var shapeKey: String? = null // 上次观察到的组集+样本指纹
        var streak = 0 // 连续同款窗口数
        var lastEmitAt = 0L // 上次落库（逐窗或汇总）时刻
        var pendWindows = 0
        var pendScans = 0
        var pendStartMs = 0L // 节流期首窗 startMs
        var pendActivityId: String? = null
        val pendStatuses = LinkedHashMap<String, Int>()
        val pendGroups = LinkedHashSet<String>()
        var pendSampleRule: String? = null
        var pendSampleSelector: String? = null

        fun resetPending() {
            pendWindows = 0
            pendScans = 0
            pendStartMs = 0L
            pendActivityId = null
            pendStatuses.clear()
            pendGroups.clear()
            pendSampleRule = null
            pendSampleSelector = null
        }
    }

    private val windows = LinkedHashMap<String, Window>()
    private val quiet = LinkedHashMap<String, QuietState>()
    private var lastSubsName: Long = -1
    private var lastSubsNameValue: String = ""

    /**
     * 非「未命中」状态：规则未参与/已过期/处于冷却或延迟，不是评估后找不到目标。
     * 这些状态若计入「规则未命中」，开屏规则过期后的首页扫描会被误报成上百轮未命中
     * （反馈日志里 176 轮里 160 轮其实是 MatchTimeout，掩盖真正信号）。
     */
    private val nonMissStatuses = setOf(
        "MatchTimeout",
        "ActionLimitReached",
        "PrerequisitePending",
        "MatchDelay",
        "ActionDelay",
        "Cooldown",
        "app_scope_excluded",
        "foreground_conflict",
        "matched_without_execution",
        "action_delay",
        "action_precondition_changed",
    )

    private fun windowKey(appId: String, activityId: String?) =
        if (activityId.isNullOrBlank()) appId else "$appId|$activityId"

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
                // 命中：丢弃该应用（含其各页面窗口）的未命中记录，成功由 action 通道记录；
                // v2.1.1：节流状态一并清零——成功后重新开始逐窗观察
                val prefix = "$key|"
                windows.keys.filter { it == key || it.startsWith(prefix) }.forEach { windows.remove(it) }
                quiet.keys.filter { it == key || it.startsWith(prefix) }.forEach { quiet.remove(it) }
                return
            }
            if (status in nonMissStatuses) return
            // v8.1.1 误判根治：跳过成功后的抑制窗内，该应用的未命中轮次一律不记。
            // 「已经匹配并执行动作的事件不能被后续未命中事件覆盖为 match_miss」。
            if (EngineSkipOutcomeTracker.suppressMiss(key, now)) return
            val windowKey = windowKey(key, activityId)
            if (windows.size > MAX_TRACKED_APPS * 2) {
                val oldest = windows.keys.firstOrNull() ?: return
                flushLocked(oldest, windows.remove(oldest)!!, force = false)
            }
            val window =
                windows.getOrPut(windowKey) {
                    Window().also { it.reset(now, key, activityId) }
                }
            if (now - window.startMs >= WINDOW_MS) {
                flushLocked(windowKey, window, force = false)
                window.reset(now, key, activityId)
            }
            window.lastNowMs = now
            window.scans++
            window.statuses.merge(status, 1, Int::plus)
            // v8.1.1：同窗口同一规则去重（首个轮次计入组名与样本，重复轮次只计扫描数）
            val firstSeen = ruleIdentity == null || window.seenRules.add(ruleIdentity)
            if (firstSeen) {
                window.groups.add("${subsName(ruleSubsId)}·${groupName ?: "?"}")
                // v8.1.0：not_matched 保留关键样本（规则名+选择器原文）；本地学习/自定义规则
                // 的样本优先于厂商规则——反馈日志要能直接看出新加规则为何没命中。
                val local = SubscriptionIds.isLocal(ruleSubsId)
                if (status == "not_matched" && sampleRuleName != null &&
                    (window.sampleRule == null || (local && !window.sampleIsLocal))
                ) {
                    window.sampleRule = sampleRuleName
                    window.sampleSelector = sampleSelector
                    window.sampleIsLocal = local
                }
            }
        }
    }

    /** 报告构建/上传前调用：把未到期窗口也落库（最近一次未命中最重要）。
     * v2.1.1：force=true——节流静默期在途汇总一并强制落库（上传前绝不丢数据）。 */
    fun flushAll() {
        synchronized(this) {
            val iterator = windows.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                iterator.remove()
                flushLocked(entry.key, entry.value, force = true)
            }
        }
    }

    private fun shapeKeyOf(w: Window): String =
        "${w.groups.hashCode()}|${w.sampleRule ?: ""}"

    private fun flushLocked(windowKey: String, w: Window, force: Boolean) {
        if (w.scans <= 0) return
        val appId = w.lastAppId ?: windowKey.substringBefore('|')
        if (quiet.size > MAX_TRACKED_APPS) {
            val oldest = quiet.keys.firstOrNull()
            if (oldest != null) quiet.remove(oldest) // 诊断性状态，淘汰无损
        }
        val st = quiet.getOrPut(windowKey) { QuietState() }
        val shape = shapeKeyOf(w)
        val now = w.lastNowMs
        if (shape != st.shapeKey) {
            // 新形态（组集/样本变化 = 新信息）→ 恢复逐窗落库
            st.shapeKey = shape
            st.streak = 0
            st.resetPending()
        }
        if (st.streak < LOUD_WINDOWS) {
            st.streak++
            st.lastEmitAt = now
            emitWindow(appId, w, null)
            return
        }
        // 静默期：并入节流累积
        st.pendWindows++
        st.pendScans += w.scans
        if (st.pendWindows == 1) {
            st.pendStartMs = w.startMs
            st.pendActivityId = w.firstActivityId
        }
        w.statuses.forEach { (k, v) -> st.pendStatuses.merge(k, v, Int::plus) }
        st.pendGroups.addAll(w.groups)
        if (st.pendSampleRule == null && w.sampleRule != null) {
            st.pendSampleRule = w.sampleRule
            st.pendSampleSelector = w.sampleSelector
        }
        if (force || now - st.lastEmitAt >= QUIET_PERIOD_MS || st.pendWindows >= MAX_PENDING_WINDOWS) {
            st.lastEmitAt = now
            emitWindow(appId, w, st)
            st.resetPending()
        }
    }

    /** 落库一条：st == null 逐窗正文（v8.0.8 起模板不变）；st != null 节流汇总正文。 */
    private fun emitWindow(appId: String, w: Window, st: QuietState?) {
        if (st == null) {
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
            return
        }
        // v2.1.1 节流汇总：解析器兼容前缀保留（parse-feedback-reports.mjs 正则
        // /^规则未命中（([\w.]+)）：(\d+)\s*轮评估未命中/ 照常命中）——N 为
        // 节流期累计轮次，窗口数/起始时间入括注，statuses/groups 取并集。
        val totalScans = st.pendScans
        val distribution =
            st.pendStatuses.entries.joinToString(" · ") { (status, count) -> "$status×$count" }
        val groups = st.pendGroups.joinToString(" / ").take(200)
        emit(
            kind = "match_miss",
            message = "❓ 规则未命中（$appId）：$totalScans 轮评估未命中" +
                "（节流汇总：${st.pendWindows} 窗口同款 · 自 ${st.pendStartMs}） · 组[$groups] · $distribution" +
                (st.pendSampleRule?.let { " · 样本[$it]" } ?: "") + " ——上传日志可帮我们补规则",
            level = 0,
            appId = appId,
            detail = json.encodeToString(
                MatchMissDetail.serializer(),
                MatchMissDetail(
                    activityId = st.pendActivityId,
                    windowStartMs = st.pendStartMs,
                    scans = totalScans,
                    statuses = st.pendStatuses,
                    groups = st.pendGroups.toList(),
                    sampleRule = st.pendSampleRule,
                    sampleSelector = st.pendSampleSelector?.take(160),
                    suppressedWindows = st.pendWindows,
                ),
            ),
        )
    }

    /** 测试复位。 */
    fun resetForTest() {
        synchronized(this) {
            windows.clear()
            quiet.clear()
        }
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
    // v2.1.1：节流汇总窗口数（>1 即汇总条；null = 逐窗条——encodeDefaults=false
    // 省略，历史解析零影响；追加字段只追加不改序）
    val suppressedWindows: Int? = null,
)
