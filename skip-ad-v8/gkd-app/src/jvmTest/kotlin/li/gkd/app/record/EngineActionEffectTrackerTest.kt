package li.gkd.app.record

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.app.subscription.UsedSubsEntry
import li.gkd.db.SubsItem

/**
 * v8.1.0 动作后效果追踪测试（类 11「点击成功但广告没有关闭」代理信号）。
 *
 * 语义：
 * · 成功动作后 8s 窗口内同一 (规则, Activity) 持续被观察到 ≥3 轮 → 落库一次 action_no_effect；
 * · 60s 节流内不重复落库；
 * · Activity 切换或窗口过期 → 追踪失效。
 */
class EngineActionEffectTrackerTest {
    private val logged = mutableListOf<String>()

    @AfterTest
    fun reset() {
        EngineActionEffectTracker.resetForTest()
        EngineActionEffectTracker.sink =
            { kind, message, level, appId, detail ->
                EngineEventLogWriter.log(kind, message, level, appId, null, detail)
            }
    }

    private fun installSink() {
        EngineActionEffectTracker.sink = { kind, _, _, _, _ -> logged.add(kind) }
    }

    private fun rule(action: String? = null): li.gkd.app.rule.AppRule {
        val actionJson = action?.let { ",action:'$it'" } ?: ""
        val raw =
            RawSubscriptionParser.parse(
                """{id:1,name:'Test',version:1,
                apps:[{id:'app.test',groups:[{key:1,name:'开屏',rules:[{name:'跳过',matches:'*'$actionJson}]}]}]}""",
            )
        return RuleSummaryBuilder.build(
                RuleRuntime(now = { 0L }),
                listOf(UsedSubsEntry(SubsItem(1, enable = true, order = 0), raw)),
                mapOf("app.test" to AppInfo("app.test", "Test", 1, "1", false, 0, false, 0)),
                emptyList(),
                emptyList(),
                emptyList(),
            )
            .appIdToRules
            .getValue("app.test")
            .single()
    }

    @Test
    fun repeatedObservationsAfterSuccessLogNoEffect() {
        installSink()
        var now = 1_000L
        val r = rule()
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(3) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, logged.size)
        assertEquals("action_no_effect", logged.first())
    }

    /** v2.1.11（#2153）：滑动等功能类规则执行后目标留在屏上属正常——独立 kind，不套「广告疑似仍在」。 */
    @Test
    fun swipeActionUsesFunctionalKindNotAdWording() {
        installSink()
        var now = 1_000L
        val r = rule(action = "swipe")
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".LiveActivity", now = now)
        repeat(3) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".LiveActivity", now) }
        assertEquals(1, logged.size)
        assertEquals("action_no_effect_fn", logged.first(), "非点击动作走功能类 kind（话术不再误导）")
    }

    @Test
    fun twoObservationsDoNotLog() {
        installSink()
        var now = 1_000L
        val r = rule()
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(2) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertTrue(logged.isEmpty(), "两轮观察不足以判定")
    }

    @Test
    fun activityChangeInvalidatesTracking() {
        installSink()
        var now = 1_000L
        val r = rule()
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".Main", now) }
        assertTrue(logged.isEmpty(), "Activity 已切换（广告可能已随页面关闭）")
    }

    @Test
    fun windowExpiryInvalidatesTracking() {
        installSink()
        var now = 1_000L
        val r = rule()
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        now += 9_000 // 超过 8s 效果窗口
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertTrue(logged.isEmpty(), "窗口外观察不计（页面可能已自然变化）")
    }

    @Test
    fun logGateSuppressesRepeatWithin60s() {
        installSink()
        var now = 1_000L
        val r = rule()
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, logged.size)
        // 新一轮成功+观察（60s 节流内）不再落库
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, logged.size)
    }

    /* ───────── v2.1.48（规则不生效专项）：无效点击重试钩子 ───────── */

    @Test
    fun retryHookFiresOncePerWindowForClickActions() {
        installSink()
        val retried = mutableListOf<String>()
        EngineActionEffectTracker.onRetryNeeded = { _, appId, _ -> retried.add(appId) }
        var now = 1_000L
        val r = rule() // 默认 click
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(6) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, retried.size, "每 (规则,Activity) 窗口至多触发一次重试")
        assertEquals("app.test", retried.first())
        // 日志照常落库（重试钩子不吞日志）
        assertEquals(1, logged.size)
    }

    @Test
    fun retryHookSkipsFunctionalActions() {
        installSink()
        val retried = mutableListOf<String>()
        EngineActionEffectTracker.onRetryNeeded = { _, appId, _ -> retried.add(appId) }
        var now = 1_000L
        val r = rule(action = "swipe") // 功能类：目标本来就会留在屏上
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".LiveActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".LiveActivity", now) }
        assertTrue(retried.isEmpty(), "滑动等功能类动作不触发重试（重试无意义）")
    }

    @Test
    fun retryHookFiresEvenWhenLogGated() {
        installSink()
        val retried = mutableListOf<String>()
        EngineActionEffectTracker.onRetryNeeded = { _, appId, _ -> retried.add(appId) }
        var now = 1_000L
        val r = rule()
        // 第一窗口：触发日志 + 重试
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, logged.size)
        assertEquals(1, retried.size)
        // 第二窗口（60s 节流内日志被吞）——重试仍应触发（与日志节流解耦）
        now += 2_000
        EngineActionEffectTracker.onActionSuccess(r, "app.test", ".AdActivity", now = now)
        repeat(5) { now += 100; EngineActionEffectTracker.onObserved(r, "app.test", ".AdActivity", now) }
        assertEquals(1, logged.size, "60s 节流内日志被吞")
        assertEquals(2, retried.size, "新窗口重试机会不受日志节流影响（每窗口一次）")
    }
}
