package li.gkd.app.matching.query

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import li.gkd.app.development.matching.evaluateDebugRule
import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.MatchExecutionState
import li.gkd.app.matching.MatchWork
import li.gkd.app.matching.diagnostics.MatchDebugRunRequest
import li.gkd.app.matching.diagnostics.MatchDiagnosticCapture
import li.gkd.app.matching.diagnostics.MatchDiagnostics
import li.gkd.app.matching.diagnostics.recordRuleQuery
import li.gkd.app.matching.input.MatchTimingPolicy
import li.gkd.app.model.ActionResult
import li.gkd.app.model.AppInfo
import li.gkd.app.model.ScreenSize
import li.gkd.app.rule.AppRule
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleStatus
import li.gkd.app.rule.RuleSummary
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.rule.TopActivity
import li.gkd.app.subscription.PositionCalculationException
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.app.subscription.RuleBounds
import li.gkd.app.subscription.UsedSubsEntry
import li.gkd.db.SubsItem
import li.gkd.selector.NodeAdapter

class RuleQueryTest {
    /** Losing an execution prerequisite during matching must prevent both click and commit. */
    @Test
    fun executionConditionChangeDuringMatchingPreventsClickAndCommit() = runTest {
        val page = Any()
        val ready = MatchExecutionState(page, true, true, false, true, true)
        val conditions =
            listOf(
                Triple("unchanged", ready, 1),
                Triple("page changed", ready.copy(page = Any()), 0),
                Triple("foreground pending", ready.copy(foregroundPending = true), 0),
                Triple("matching disabled", ready.copy(matchingEnabled = false), 0),
                Triple("screen off", ready.copy(interactive = false), 0),
                Triple("service ineffective", ready.copy(serviceEffective = false), 0),
                Triple("unknown window", ready.copy(windowKnown = false), 0),
            )
        for ((label, afterMatch, expectedActions) in conditions) {
            val rule = rule({ 10_000 })
            var state = ready
            var actions = 0
            var commits = 0
            val nodes =
                object : RuleQueryNodes<Int> {
                    override suspend fun root() = 1

                    override fun appId(node: Int) = "app.test"

                    override suspend fun refresh(node: Int) = node

                    override suspend fun match(rule: ResolvedRule, node: Int): Int {
                        state = afterMatch
                        return node
                    }

                    override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                        actions++
                        return ActionResult("click", true)
                    }
                }
            queryRules(
                MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true },
                ForegroundRuleSnapshot(
                    TopActivity("app.test", null),
                    false,
                    RuleSummary(appIdToRules = mapOf("app.test" to listOf(rule))),
                ),
                nodes,
                null,
                false,
                { state.permits(page) },
                { _, _, _ -> },
                {},
                { _, _, _ -> commits++ },
            )
            assertEquals(expectedActions, actions, label)
            assertEquals(expectedActions, commits, label)
        }
    }

    /** An unvisited excluded node must not become a false negative or allow an action. */
    @Test
    fun incompleteExclusionAbortsAutomaticAndDebugActionsAndCanBeRetried() = runTest {
        for (part in listOf("excludeMatches", "excludeAllMatches")) for (record in
            listOf(false, true)) {
            val rule = rule({ 10_000 }, "$part:'[text=\"blocked\"]'")
            val diagnostics = MatchDiagnostics()
            val session =
                if (record)
                    diagnostics.start(
                        MatchTimingPolicy(),
                        ruleFilter = rule.matchIdentity(),
                        recordQueries = true,
                    )
                else null
            val work = MatchWork(1, MatchTimingPolicy(), diagnostics) { true }
            var children = listOf(1, 2, 3)
            var excluded = false
            val adapter =
                object : NodeAdapter<Int>() {
                    override fun getAttr(target: Any, name: String): Any? =
                        if (name == "text") {
                            if (excluded && target == 1) "blocked" else "safe"
                        } else null

                    override fun getName(node: Int) = "Node"

                    override fun getChildCount(node: Int) = if (node == 0) children.size else 0

                    override fun getChild(node: Int, index: Int) =
                        if (node == 0) children.getOrNull(index) else null

                    override fun getParent(node: Int): Int? = null

                    override fun getNodeKey(node: Int): Any = node

                    override fun getDescendants(node: Int) =
                        children
                            .asSequence()
                            .withQueryLimit(2, MatchQueryIncompleteReason.DescendantLimit)
                }
            var actions = 0
            var commits = 0
            val nodes =
                object : RuleQueryNodes<Int> {
                    override suspend fun root() = 0

                    override fun appId(node: Int) = "app.test"

                    override suspend fun refresh(node: Int) = node

                    override suspend fun match(rule: ResolvedRule, node: Int): Int? =
                        if (session != null) {
                            recordRuleQuery(
                                rule,
                                node,
                                { 0 },
                                adapter,
                                diagnostics,
                                session,
                                work.id,
                                rootOnlySelectors = false,
                            )
                        } else
                            matchRuleSelectors(
                                rule,
                                node,
                                { 0 },
                                { target, selector ->
                                    selector.match(target, adapter)
                                        ?: adapter.querySelector(target, selector)
                                },
                            )

                    override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                        actions++
                        return ActionResult("click", true)
                    }
                }
            val request = MatchDebugRunRequest("test", "", "", true)
            assertEquals(
                "query_descendant_limit",
                evaluateDebugRule(work, request, rule, "app.test", null, nodes).reason,
            )
            suspend fun automaticQuery() =
                queryRules(
                    work,
                    ForegroundRuleSnapshot(
                        TopActivity("app.test", null),
                        false,
                        RuleSummary(appIdToRules = mapOf("app.test" to listOf(rule))),
                    ),
                    nodes,
                    null,
                    false,
                    { true },
                    { _, _, _ -> },
                    {},
                    { _, _, _ -> commits++ },
                )
            automaticQuery()
            assertEquals(0, actions)
            assertEquals(0, commits)
            assertEquals(RuleStatus.Ready, rule.status)
            if (session != null) {
                val capture = diagnostics.export(session.id)
                kotlin.test.assertTrue(capture.events.any { it.reason == "query_descendant_limit" })
                capture.queryRecordings.forEach {
                    assertEquals(MatchQueryIncomplete::class.java.name, it.failure)
                }
            }
            children = listOf(1, 2) // Exactly at the limit is complete; a later query can act.
            automaticQuery()
            assertEquals(1, actions)
            assertEquals(1, commits)
            excluded = true
            automaticQuery()
            assertEquals(1, actions, "A matching exclusion must prevent another action")
            assertEquals(1, commits)
        }
    }

    @Test
    fun queryBudgetAllowsShortCircuitAndExactExhaustionButRejectsTruncation() {
        assertEquals(
            1,
            sequenceOf(1, 2, 3)
                .withQueryLimit(2, MatchQueryIncompleteReason.DescendantLimit)
                .first(),
        )
        assertEquals(
            listOf(1, 2),
            sequenceOf(1, 2).withQueryLimit(2, MatchQueryIncompleteReason.DescendantLimit).toList(),
        )
        assertEquals(
            MatchQueryIncompleteReason.DescendantLimit,
            kotlin.test
                .assertFailsWith<MatchQueryIncomplete> {
                    sequenceOf(1, 2, 3)
                        .withQueryLimit(2, MatchQueryIncompleteReason.DescendantLimit)
                        .toList()
                }
                .reason,
        )
    }

    /**
     * Coordinate failure reaches existing traces/export, and does not trigger successful rule
     * state.
     */
    @Test
    fun coordinateFailureIsDiagnosedAndTheNextValidEvaluationCanRun() = runTest {
        val rule = rule({ 10_000 }, "position:{x:'100/width',y:0}")
        val diagnostics = MatchDiagnostics()
        val session = diagnostics.start(MatchTimingPolicy())
        val work = MatchWork(1, MatchTimingPolicy(), diagnostics) { true }
        var width = 0
        var injected = 0
        val nodes =
            object : RuleQueryNodes<Int> {
                override suspend fun root() = 1

                override fun appId(node: Int) = "app.test"

                override suspend fun refresh(node: Int) = node

                override suspend fun match(rule: ResolvedRule, node: Int) = node

                override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult =
                    try {
                        val point =
                            rule.parameters.position!!.calc(
                                RuleBounds(0, 0, width, 10),
                                ScreenSize(100, 200),
                                captureInputs = diagnostics.enabled,
                            )
                        injected++
                        ActionResult("click", true, position = point)
                    } catch (error: PositionCalculationException) {
                        ActionResult("click", false, coordinateError = error.error)
                    }
            }
        val request = MatchDebugRunRequest("test", "", "", true)
        val failed = evaluateDebugRule(work, request, rule, "app.test", null, nodes)
        assertEquals("coordinate_calculation_failed", failed.reason)
        assertEquals(0, injected)
        assertEquals(RuleStatus.Ready, rule.status)
        val event =
            diagnostics.read(session.id).events.single {
                it.reason == "coordinate_calculation_failed"
            }
        assertEquals(failed.action, event.action)
        assertEquals("position.x", event.action!!.coordinateError!!.field)
        assertEquals(mapOf("width" to 0.0), event.action.coordinateError.inputs)
        val capture = diagnostics.export(session.id)
        val encoded = Json.encodeToString(MatchDiagnosticCapture.serializer(), capture)
        val restored = Json.decodeFromString(MatchDiagnosticCapture.serializer(), encoded)
        assertEquals(event, restored.events.single { it.reason == "coordinate_calculation_failed" })

        // The automatic query path must not commit a failed action, but can commit the next valid
        // one.
        var commits = 0
        suspend fun automaticQuery() =
            queryRules(
                work,
                ForegroundRuleSnapshot(
                    TopActivity("app.test", null),
                    false,
                    RuleSummary(appIdToRules = mapOf("app.test" to listOf(rule))),
                ),
                nodes,
                null,
                false,
                { true },
                { _, _, _ -> },
                {},
                completed = { _, _, _ -> commits++ },
            )
        automaticQuery()
        assertEquals(0, commits)
        assertEquals(0, injected)
        width = 20
        automaticQuery()
        assertEquals(1, commits)
        assertEquals(1, injected)
    }

    /**
     * v2.1.36（v2.1.35 召回复盘）：source 节点 refresh 次数回归。
     * v2.1.35 曾改为「仅上一条规则执行过动作才 refresh」（脏标记），
     * 在 #2709（更新后 270 事件 0 扫描）风险面下整体回退——树新鲜度是
     * 开屏命中率直接变量（广告节点常在首批事件后才渲染）。恢复 v34
     * 语义并钉住：
     * · 三条规则从第二条起每规则 refresh（= N-1，与动作无关）；
     * · refresh 的 binder 成本由 childCache 吸收（同批同页子树命中）。
     */
    @Test
    fun sourceNodeRefreshedFromSecondRuleOnwards() = runTest {
        fun buildRules(): List<AppRule> {
            val raw =
                RawSubscriptionParser.parse(
                    """{id:1,name:'Test',version:1,
            apps:[{id:'app.test',groups:[
              {key:1,name:'G1',rules:[{matches:'*'}]},
              {key:2,name:'G2',rules:[{matches:'*'}]},
              {key:3,name:'G3',rules:[{matches:'*'}]}
            ]}]}""",
                )
            return RuleSummaryBuilder.build(
                    RuleRuntime(now = { 10_000 }),
                    listOf(UsedSubsEntry(SubsItem(1, enable = true, order = 0), raw)),
                    mapOf("app.test" to AppInfo("app.test", "Test", 1, "1", false, 0, false, 0)),
                    emptyList(),
                    emptyList(),
                    emptyList(),
                )
                .appIdToRules
                .getValue("app.test")
                .also { rules -> rules.forEach { it.resetState(10_000) } }
        }

        suspend fun countRefreshes(matchFirst: Boolean): Int {
            val rules = buildRules()
            var refreshes = 0
            var matchedRule = -1
            val nodes =
                object : RuleQueryNodes<Int> {
                    override suspend fun root() = 1

                    override fun appId(node: Int) = "app.test"

                    override suspend fun refresh(node: Int): Int {
                        refreshes++
                        return node
                    }

                    override suspend fun match(rule: ResolvedRule, node: Int): Int? =
                        if (!matchFirst || rule.g.group.key != 1) null else node

                    override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                        matchedRule = rule.g.group.key
                        return ActionResult("click", true)
                    }
                }
            queryRules(
                MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true },
                ForegroundRuleSnapshot(
                    TopActivity("app.test", null),
                    false,
                    RuleSummary(appIdToRules = mapOf("app.test" to rules)),
                ),
                nodes,
                /* source = */ 1,
                false,
                { true },
                { _, _, _ -> },
                {},
                { _, _, _ -> },
            )
            if (matchFirst) assertEquals(1, matchedRule, "首规则应执行动作")
            return refreshes
        }

        // 三条规则、source 传入：
        // · 纯浏览态（无规则动作）→ 第 2/3 条各 refresh 一次 = N-1 = 2；
        // · 首规则动作成功后本轮立即结束（对照参考实现/GKD：动作后界面可能已变，
        //   不再拿旧树评估后续规则——微信朋友圈/小程序重叠规则同轮双点根因）→ 0 次。
        assertEquals(2, countRefreshes(matchFirst = false), "纯浏览态每规则刷新（N-1）")
        assertEquals(0, countRefreshes(matchFirst = true), "动作成功后本轮停止，不再评估后续规则")
    }

    /**
     * 根节点过期/缺失（RootUnavailable）时必须主动触发一次根读取：事件通道 source 非空
     * 时循环不会走 nodes.root()，matchRoot/坐标落点规则会整轮静默跳过（真机开屏
     * 慢规则把根节点 1s 有效期耗尽后「开了没反应」的根因之一）。
     */
    @Test
    fun rootUnavailableTriggersRootReadForRootAnchoredRules() = runTest {
        val rule = rule({ 10_000 }, "matchRoot:true")
        var rootReads = 0
        val observed = mutableListOf<String>()
        val nodes =
            object : RuleQueryNodes<Int> {
                override suspend fun root(): Int {
                    rootReads++
                    return 1
                }

                override fun appId(node: Int) = "app.test"

                override suspend fun refresh(node: Int) = node

                override suspend fun match(rule: ResolvedRule, node: Int): Int? =
                    throw MatchQueryIncomplete(MatchQueryIncompleteReason.RootUnavailable)

                override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                    error("root unavailable must never perform")
                }
            }
        queryRules(
            MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true },
            ForegroundRuleSnapshot(
                TopActivity("app.test", null),
                false,
                RuleSummary(appIdToRules = mapOf("app.test" to listOf(rule))),
            ),
            nodes,
            /* source = */ 1,
            false,
            { true },
            { _, _, _ -> },
            {},
            { _, _, _ -> },
            observed = { _, status, _, _ -> observed.add(status) },
        )
        assertEquals(listOf("query_root_unavailable"), observed)
        assertEquals(1, rootReads, "根不可用应补发一次根读取，而不是静默跳过")
    }

    private fun rule(now: () -> Long, extra: String = ""): AppRule {
        val raw =
            RawSubscriptionParser.parse(
                """{id:1,name:'Test',version:1,
            apps:[{id:'app.test',groups:[{key:1,name:'Test',rules:[{matches:'*',$extra}]}]}]}""",
            )
        return RuleSummaryBuilder.build(
                RuleRuntime(now = now),
                listOf(UsedSubsEntry(SubsItem(1, enable = true, order = 0), raw)),
                mapOf("app.test" to AppInfo("app.test", "Test", 1, "1", false, 0, false, 0)),
                emptyList(),
                emptyList(),
                emptyList(),
            )
            .appIdToRules
            .getValue("app.test")
            .single()
            .also { it.resetState(now()) }
    }

    /**
     * v8.1.3 全死闸配套：全部规则 MatchTimeout 时 queryRules 走 skipMatch 分支——
     * 逐规则回传状态、零节点读取（引擎据此在全死应用上跳过查询与 Binder 读）；
     * 连续 MatchTimeout 结论不变；resetState（页面变化）后同一规则立即恢复
     * 真实匹配（root 读取 + not_matched 回传）。
     */
    @Test
    fun allDeadRulesRecordStatusesWithoutNodeReadsAndRecoverAfterReset() = runTest {
        var now = 10_000L
        val rule = rule({ now }, "matchTime:5000")
        var reads = 0
        val observed = mutableListOf<String>()
        val nodes =
            object : RuleQueryNodes<Int> {
                override suspend fun root(): Int {
                    reads++
                    return 1
                }

                override fun appId(node: Int) = "app.test"

                override suspend fun refresh(node: Int) = node

                override suspend fun match(rule: ResolvedRule, node: Int): Int? = null

                override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                    error("A revived-but-unmatched rule must never perform")
                }
            }

        fun activity() =
            ForegroundRuleSnapshot(
                TopActivity("app.test", null),
                false,
                RuleSummary(appIdToRules = mapOf("app.test" to listOf(rule))),
            )

        suspend fun query() =
            queryRules(
                MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true },
                activity(),
                nodes,
                null,
                false,
                { true },
                { _, _, _ -> },
                {},
                { _, _, _ -> },
                observed = { _, status, matched, _ -> observed.add("$status:$matched") },
            )

        // 第一次：窗口已过 → MatchTimeout——skipMatch 分支，零节点读取
        now += 6_000
        query()
        assertEquals(listOf("MatchTimeout:false"), observed)
        assertEquals(0, reads)
        // 第二次：连续 MatchTimeout——结论不变，仍零节点读取
        observed.clear()
        query()
        assertEquals(listOf("MatchTimeout:false"), observed)
        assertEquals(0, reads)
        // 第三次：页面变化（resetState）——立即恢复真实匹配
        observed.clear()
        rule.resetState(now)
        query()
        assertEquals(listOf("not_matched:false"), observed)
        assertEquals(1, reads)
    }

    /** A match may disappear during actionDelay; the old target must never be clicked. */
    @Test
    fun singleRunReadsAndMatchesAgainAfterActionDelay() = runTest {
        val rule = rule({ 10_000 + testScheduler.currentTime }, "actionDelay:200")
        val work = MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true }
        var reads = 0
        var actions = 0
        val nodes =
            object : RuleQueryNodes<Int> {
                override suspend fun root(): Int = ++reads

                override fun appId(node: Int) = "app.test"

                override suspend fun refresh(node: Int) = node

                override suspend fun match(rule: ResolvedRule, node: Int): Int? = node.takeIf {
                    it == 1
                }

                override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                    actions++
                    return ActionResult("click", true)
                }
            }
        val result = async {
            evaluateDebugRule(
                work,
                MatchDebugRunRequest("test", "", "", true),
                rule,
                "app.test",
                null,
                nodes,
            )
        }
        runCurrent()
        assertEquals(1, reads)
        advanceTimeBy(200)
        runCurrent()
        assertEquals("not_matched", result.await().reason)
        assertEquals(2, reads)
        assertEquals(0, actions)
    }

    /** Observing a rule uses identical matching decisions and does not advance its counters. */
    @Test
    fun tracingDoesNotChangeMatchOnlyResultOrTriggerRule() = runTest {
        val rule = rule({ 10_000 }, "actionMaximum:1")
        var actions = 0
        val nodes =
            object : RuleQueryNodes<Int> {
                override suspend fun root() = 1

                override fun appId(node: Int) = "app.test"

                override suspend fun refresh(node: Int) = node

                override suspend fun match(rule: ResolvedRule, node: Int) = node

                override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                    actions++
                    return ActionResult("click", true)
                }
            }
        val diagnostics = MatchDiagnostics()
        val work = MatchWork(1, MatchTimingPolicy(), diagnostics) { true }
        val request = MatchDebugRunRequest("test", "", "")
        val before = evaluateDebugRule(work, request, rule, "app.test", null, nodes)
        diagnostics.start(MatchTimingPolicy())
        val after = evaluateDebugRule(work, request, rule, "app.test", null, nodes)
        assertEquals(before, after)
        assertEquals(RuleStatus.Ready, rule.status)
        assertEquals(0, actions)
    }
}
