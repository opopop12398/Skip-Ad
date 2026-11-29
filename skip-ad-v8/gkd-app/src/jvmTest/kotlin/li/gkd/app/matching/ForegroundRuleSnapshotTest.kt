package li.gkd.app.matching

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleSummary
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.rule.TopActivity
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.app.subscription.UsedSubsEntry
import li.gkd.db.SubsItem

class ForegroundRuleSnapshotTest {
    private fun summary(runtime: RuleRuntime): RuleSummary {
        val sub =
            RawSubscriptionParser.parse(
                """{id:1,name:'Runtime',version:1,
            apps:[{id:'app.test',groups:[{key:1,name:'Group',rules:[
                {key:1,matches:'*',order:1,activityIds:['.Allowed']},
                {key:2,matches:'*',order:2,priorityTime:100,actionCd:0}
            ]}]}],globalGroups:[{key:2,name:'Global',rules:[{matches:'*',order:3}]}]}""",
            )
        return RuleSummaryBuilder.build(
            runtime,
            listOf(UsedSubsEntry(SubsItem(1, enable = true, order = 0), sub)),
            mapOf("app.test" to AppInfo("app.test", "Test", 1, "1", false, 0, false, 0)),
            emptyList(),
            emptyList(),
            emptyList(),
        )
    }

    @Test
    fun activityFilteringAndBlockingApplyToAppAndGlobalRules() {
        val summary = summary(RuleRuntime(now = { 10_000 }))
        val allowed =
            ForegroundRuleSnapshot(TopActivity("app.test", "app.test.Allowed"), false, summary)
        assertEquals(listOf(1, 2, 3), allowed.currentRules.map { it.order })
        val other =
            ForegroundRuleSnapshot(TopActivity("app.test", "app.test.Other"), false, summary)
        assertEquals(listOf(2, 3), other.currentRules.map { it.order })
        val blocked =
            ForegroundRuleSnapshot(TopActivity("app.test", "app.test.Allowed"), true, summary)
        assertTrue(blocked.currentRules.isEmpty())
        assertTrue(blocked.skipMatch)
        assertTrue(blocked.skipConsumeEvent)
    }

    /**
     * v8.1.3 全死闸语义：matchTime 过期 → 全组 MatchTimeout → skipMatch 与
     * skipConsumeEvent 同真（引擎据此跳过查询与节点读取）；连续评估不改变结论；
     * resetState（页面/应用切换发布新快照后重置）立即恢复可匹配。
     */
    @Test
    fun expiredMatchTimeClosesGateUntilReset() {
        var now = 10_000L
        val runtime = RuleRuntime(now = { now })
        val sub =
            RawSubscriptionParser.parse(
                """{id:1,name:'Runtime',version:1,
            apps:[{id:'app.test',groups:[{key:1,name:'Splash',matchTime:5000,rules:[
                {key:1,matches:'*',order:1}
            ]}]}],globalGroups:[]}""",
            )
        val summary =
            RuleSummaryBuilder.build(
                runtime,
                listOf(UsedSubsEntry(SubsItem(1, enable = true, order = 0), sub)),
                mapOf("app.test" to AppInfo("app.test", "Test", 1, "1", false, 0, false, 0)),
                emptyList(),
                emptyList(),
                emptyList(),
            )
        val rules = summary.appIdToRules.getValue("app.test")
        rules.forEach { it.resetState(now) }
        val state = ForegroundRuleSnapshot(TopActivity("app.test", "app.test.Allowed"), false, summary)
        // 窗口内：规则可匹配，闸门开放
        assertFalse(state.skipMatch)
        assertFalse(state.skipConsumeEvent)
        // 窗口过期：全部规则 MatchTimeout —— 闸门关闭（同一快照实时求值）
        now += 6_000
        assertTrue(state.skipMatch)
        assertTrue(state.skipConsumeEvent)
        // 连续 MatchTimeout：多次评估结论不变
        assertTrue(state.skipMatch)
        assertTrue(state.skipConsumeEvent)
        // 页面/应用切换（resetState）后闸门立即恢复
        rules.forEach { it.resetState(now) }
        assertFalse(state.skipMatch)
        assertFalse(state.skipConsumeEvent)
    }

    @Test
    fun priorityExpiresWithoutRecreatingActivitySnapshot() {
        var now = 10_000L
        val summary = summary(RuleRuntime(now = { now }))
        summary.appIdToRules.getValue("app.test").forEach { it.resetState(now) }
        val state =
            ForegroundRuleSnapshot(TopActivity("app.test", "app.test.Allowed"), false, summary)
        assertTrue(state.activePriority)
        assertEquals(2, state.priorityRules.first().order)
        now += 100
        assertFalse(state.activePriority)
        assertEquals(listOf(1, 2, 3), state.priorityRules.map { it.order })
        assertEquals("app.tests.Main", TopActivity("app.test", "app.tests.Main").shortActivityId)
    }
}
