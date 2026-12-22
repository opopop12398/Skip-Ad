package li.gkd.app.record

import li.gkd.app.rule.ResolvedRule

/**
 * v8.1.0：动作后效果追踪（类11「点击成功但广告没有关闭」的代理信号）。
 *
 * 判定语义（如实标注，非精确检测）：
 * · 某规则成功执行动作后，广告若被关闭，页面通常切换/内容窗口消失——
 *   该规则在同一 Activity 内的后续评估轮次会很快归零（not_matched 或页面切换）。
 * · 若成功动作后短时间内同一 (规则, Activity) 仍持续被评估（观察到
 *   ActionLimitReached/Cooldown/Ready 等状态），说明广告窗口大概率仍在前台——
 *   即「点了但没关掉」。
 *
 * 节流：每 (规则, Activity) 60 秒最多一条；追踪表有界（64 条，淘汰最旧）。
 * 纯内存操作 + 非阻塞写入，绝不影响匹配主链路。
 *
 * v8.1.1：
 * · 键改为 executionIdentity（引用相等）——不再每轮构建 matchIdentity() 字符串
 *   （广告在屏期间的高频命中轮次零字符串分配）；
 * · action_no_effect 行携带 eventId，与 action_performed 行精确关联
 *   （retentionExecution 跨订阅快照保留 state，8 秒窗口内键稳定）。
 */
object EngineActionEffectTracker {
    private const val EFFECT_WINDOW_MS = 8_000L
    private const val LOG_GATE_MS = 60_000L
    private const val MAX_TRACKED = 64

    /** 测试注入点（生产恒为 EngineEventLogWriter.log）。 */
    @Volatile
    internal var sink: (kind: String, message: String, level: Int, appId: String?, detail: String?) -> Unit =
        { kind, message, level, appId, detail ->
            EngineEventLogWriter.log(kind, message, level, appId, null, detail)
        }

    /**
     * v2.1.48（规则不生效专项）：无效点击重试钩子。
     *
     * 病灶（#3084 大麦 / #3119 微信小程序 实锤族）：clickCenter/clickNode 动作
     * 「成功返回」（手势派发完成）但广告 SDK 未响应——同规则在 8s 观察窗内
     * 持续命中 ≥3 轮（action_no_effect 判定形态）。大麦开屏组 resetMatch:'app'
     * + actionMaximum:1：一次无效点击烧完配额，同次开屏内不再补点——用户看到
     * 「规则开了、点了、广告还在」。
     *
     * 语义（保守）：每个 (规则,Activity) 窗口最多触发一次回调（retryScheduled
     * 标记）；由宿主（AndroidMatchHost）校验规则当前状态（Ready、点击系、
     * 配额未超）后调度一次补点评估——不是绕过 actionMaximum 的强制点击，
     * 是让仍处于可执行态的规则获得第二次正常执行机会。默认 no-op
     * （jvmTest 无需宿主）。
     */
    @Volatile
    internal var onRetryNeeded: (rule: ResolvedRule, appId: String, activityId: String?) -> Unit = { _, _, _ -> }

    private class Entry {
        var appId = ""
        var activityId: String? = null
        var groupName = ""
        var ruleName = ""
        var actionType = "click"
        var eventId = ""
        var successAt = 0L
        var observeCount = 0
        /** 初始化为远过去：首个判定不受节流闸影响（时钟纪元前永不命中）。 */
        var lastLoggedAt = -LOG_GATE_MS
        /** v2.1.48：本窗口是否已请求过重试（每窗口至多一次）。 */
        var retryScheduled = false
    }

    private val entries = LinkedHashMap<Any, Entry>()

    /** completed 回调接线：动作成功后记录时间锚点。纯内存 O(1)。 */
    fun onActionSuccess(
        rule: ResolvedRule,
        appId: String,
        activityId: String?,
        eventId: String = "",
        now: Long = System.currentTimeMillis(),
    ) {
        // v8.1.1：executionIdentity 引用键（retainExecution 跨快照保留）——
        // 不再每轮 matchIdentity() 字符串构建。
        val key = rule.executionIdentity
        synchronized(this) {
            val e = entries.getOrPut(key) {
                if (entries.size >= MAX_TRACKED) entries.remove(entries.keys.first())
                Entry()
            }
            e.appId = appId
            e.activityId = activityId
            e.groupName = rule.g.group.name
            e.ruleName = rule.rule.name ?: ""
            e.actionType = rule.rule.action ?: "click"
            e.eventId = eventId
            e.successAt = now
            e.observeCount = 0
            // v2.1.48：新成功锚点开新窗口——重试机会随窗口重置（每窗口至多一次）
            e.retryScheduled = false
        }
    }

    /**
     * observed 回调接线：同一 (规则, Activity) 在成功动作后 EFFECT_WINDOW_MS 窗口内
     * 再次被评估 → 计数；累计 3 轮仍未消失 → 落库一条 action_no_effect。
     * 规则/页面切换（Activity 变化）自动失效。
     */
    fun onObserved(
        rule: ResolvedRule,
        appId: String,
        activityId: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        val key = rule.executionIdentity
        synchronized(this) {
            val e = entries[key] ?: return
            if (e.appId != appId || e.activityId != activityId) return
            val since = now - e.successAt
            if (since < 0 || since > EFFECT_WINDOW_MS) {
                entries.remove(key)
                return
            }
            e.observeCount++
            if (e.observeCount < 3) return
            // v2.1.48（规则不生效专项）：无效点击重试钩子——先于 60s 日志节流闸
            //（重试机会每窗口一次，与日志节流解耦：被节流吞掉的窗口依然应获得
            // 补点机会）。仅点击系动作（功能类滑动/长按目标本来就会留在屏上，
            // 重试无意义）。宿主校验规则当前状态（Ready/配额/冷却）后调度一次
            // 正常补点评估——非绕过 actionMaximum 的强制点击。
            if (!e.retryScheduled && e.actionType in setOf("click", "clickNode", "clickCenter")) {
                e.retryScheduled = true
                runCatching { onRetryNeeded(rule, appId, activityId) }
            }
            if (now - e.lastLoggedAt < LOG_GATE_MS) return
            e.lastLoggedAt = now
            // v2.1.11（#2153 实锤）：非点击动作（滑动/长按等功能类规则）不套
            // 「点击后广告疑似仍在」话术——功能性规则执行后目标本来就该还在
            // （例：抖音直播间上滑，滑完仍在直播间），旧话术误导用户以为规则坏了。
            val functional = e.actionType !in setOf("click", "clickNode", "clickCenter")
            val kind = if (functional) "action_no_effect_fn" else "action_no_effect"
            val verdict =
                if (functional) {
                    "🔁 执行后目标仍在（${e.appId} · ${e.groupName} · ${e.ruleName.ifEmpty { "规则" }}）：${e.actionType} 成功后 ${since / 1000}s 内规则仍持续命中评估 ${e.observeCount} 轮"
                } else {
                    "🔁 点击后广告疑似仍在（${e.appId} · ${e.groupName} · ${e.ruleName.ifEmpty { "规则" }}）：成功点击后 ${since / 1000}s 内规则仍持续命中评估 ${e.observeCount} 轮"
                }
            sink(
                kind,
                verdict +
                    (if (e.eventId.isNotEmpty()) " · ${e.eventId}" else "") +
                    (if (functional) " ——功能类规则常属正常（目标本来就会留在屏上）" else " ——可能点击未生效或广告未关闭，上传日志可帮我们修正规则"),
                1,
                appId,
                null,
            )
        }
    }

    /** 测试复位。 */
    fun resetForTest() {
        synchronized(this) { entries.clear() }
        onRetryNeeded = { _, _, _ -> }
    }
}
