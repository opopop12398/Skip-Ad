package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import li.gkd.app.learning.AiSnapshot
import li.gkd.app.learning.AiSnapshotAdapter
import li.gkd.app.learning.AiSnapshotNode
import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.MatchWork
import li.gkd.app.matching.diagnostics.MatchDiagnostics
import li.gkd.app.matching.input.MatchTimingPolicy
import li.gkd.app.matching.query.RuleQueryNodes
import li.gkd.app.matching.query.matchRuleSelectors
import li.gkd.app.matching.query.queryRules
import li.gkd.app.matching.query.querySingleSelector
import li.gkd.app.model.ActionResult
import li.gkd.app.model.AppInfo
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.rule.RuleDelayKind
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.rule.TopActivity
import li.gkd.db.SubsItem

/**
 * 微信规则模拟真机回归（纯 JVM，不依赖 ADB）：
 * · 朋友圈 v16：广告标记 → 关闭该广告 / 直接关闭 / 原因弹窗四规则按 activity 门控执行，
 *   且本地优先 order 让它们先于厂商 priorityTime 慢规则评估；
 * · 小程序 v11：跳过/关闭广告规则命中即点，提速（先评估、首击失败 300ms 重试）。
 */
class WechatAdSimulationTest {
    private val wechat = "com.tencent.mm"

    private fun node(id: Int, pid: Int, name: String, text: String? = null, desc: String? = null,
        vid: String? = null, clickable: Boolean = false, l: Int = 0, t: Int = 0, r: Int = 1080, b: Int = 300,
        childCount: Int = 0, index: Int = 0, depth: Int = 1): AiSnapshotNode =
        AiSnapshotNode(id, pid, buildJsonObject {
            put("id", vid?.let { JsonPrimitive("$wechat:id/$it") } ?: JsonNull)
            put("vid", vid?.let(::JsonPrimitive) ?: JsonNull)
            put("name", JsonPrimitive(name))
            put("text", text?.let(::JsonPrimitive) ?: JsonNull)
            put("desc", desc?.let(::JsonPrimitive) ?: JsonNull)
            put("clickable", clickable)
            put("enabled", true); put("editable", false); put("visibleToUser", true)
            put("left", l); put("top", t); put("right", r); put("bottom", b)
            put("width", r - l); put("height", b - t)
            put("childCount", childCount); put("index", index); put("depth", depth)
        })

    private fun tree(activity: String, nodes: List<AiSnapshotNode>): AiSnapshot =
        AiSnapshot(wechat, activity, nodes, complete = true)

    private class Outcome(
        val snapshot: ForegroundRuleSnapshot,
        val matched: MutableList<String>,
        val actions: MutableList<Pair<String, Long>>,
    )

    private fun run(
        activity: String,
        screen: AiSnapshot,
        localJson5: String,
        vendorSlowRules: Boolean = true,
        sourceHasRoot: Boolean = true,
    ): Outcome {
        val localSub = run {
            val momentsApp = VendorSplashRules.parseApp(localJson5)!!
            RawSubscription(id = -2L, name = "本地订阅", version = 0)
                .editResult { mergeApp(momentsApp) }
                .let { (it as SubscriptionEditResult.Success).value }
        }
        val vendor =
            if (!vendorSlowRules) null
            else RawSubscriptionParser.parse(
                """{id:667,name:'Vendor',version:1,apps:[{id:'$wechat',groups:[
                  {key:0,name:'开屏广告',priorityTime:10000,rules:[
                    ${(0 until 20).joinToString(",") { i ->
                        """{key:$i,name:'慢规则$i',priorityTime:10000,order:-10,matches:'[text="不存在$i"]'}"""
                    }}
                  ]}
                ]}]}""",
            )
        val clock = longArrayOf(0L)
        val runtime = RuleRuntime(now = { 10_000L + clock[0] })
        val entries = buildList {
            if (vendor != null) add(UsedSubsEntry(SubsItem(667, enable = true, order = 0), vendor))
            add(UsedSubsEntry(SubsItem(-2, enable = true, order = 1), localSub))
        }
        val summary = RuleSummaryBuilder.build(
            runtime, entries,
            mapOf(wechat to AppInfo(wechat, "微信", 1, "1", false, 0, false, 0)),
            emptyList(), emptyList(), emptyList(),
        )
        summary.appIdToRules.getValue(wechat).forEach { it.resetState(10_000) }
        val snapshot = ForegroundRuleSnapshot(TopActivity(wechat, activity), false, summary)
        val matched = mutableListOf<String>()
        val actions = mutableListOf<Pair<String, Long>>()
        val adapter = AiSnapshotAdapter(screen)
        val nodes = object : RuleQueryNodes<Int> {
            override suspend fun root(): Int? = if (sourceHasRoot) 0 else null

            override fun appId(node: Int) = wechat

            override suspend fun refresh(node: Int): Int = node

            override suspend fun match(rule: ResolvedRule, node: Int): Int? {
                matched.add(rule.rule.name.orEmpty())
                if (rule.subsItem.id != -2L) {
                    // 厂商慢规则：模拟单条 60ms 遍历耗时（20 条 = 1.2s）。
                    clock[0] += 60
                    return null
                }
                return matchRuleSelectors(
                    rule, adapter.root, { adapter.root },
                    { target, selector ->
                        querySingleSelector(target, selector, { adapter.root }, adapter, rule.matchOptions, true)
                    },
                )?.let { 0 }
            }

            override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                actions.add(rule.rule.name.orEmpty() to clock[0])
                return ActionResult(rule.parameters.action ?: "clickCenter", true)
            }
        }
        runBlocking {
            queryRules(
                work = MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true },
                activity = snapshot,
                nodes = nodes,
                source = if (sourceHasRoot) 0 else null,
                forced = false,
                isCurrent = { true },
                schedule = { _, _, _ -> },
                correctApp = {},
                completed = { _, _, _ -> },
            )
        }
        return Outcome(snapshot, matched, actions)
    }

    private fun root(childCount: Int, children: List<AiSnapshotNode>): List<AiSnapshotNode> {
        val first = node(0, -1, "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400,
            childCount = childCount, index = 0, depth = 0)
        return listOf(first) + children
    }

    @Test
    fun v16MomentsFourRulesAndLocalPriority() {
        // ① 朋友圈广告卡：「广告」标记 → 广告入口规则先于厂商慢规则、立即执行
        val adActivity = "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
        val adPage = tree(adActivity, root(1, listOf(node(1, 0, "android.widget.TextView", text = "广告",
            l = 900, t = 100, r = 1000, b = 150, clickable = true))))
        val adOutcome = run(adActivity, adPage, VendorSplashRules.V16_WECHAT_MOMENTS_JSON5)
        assertTrue(adOutcome.snapshot.priorityRules.first().isLocalPriority)
        assertEquals("①点击[广告]", adOutcome.matched.first(), "本地朋友圈规则最先评估")
        assertEquals(listOf("①点击[广告]" to 0L), adOutcome.actions, "命中即点，未被厂商慢规则拖慢")

        // ② 菜单第一层：「关闭该广告」
        val closePage = tree(adActivity, root(1, listOf(node(1, 0, "android.widget.TextView", text = "关闭该广告",
            l = 600, t = 900, r = 780, b = 980, clickable = true))))
        val closeOutcome = run(adActivity, closePage, VendorSplashRules.V16_WECHAT_MOMENTS_JSON5)
        assertEquals(listOf("①点击[关闭该广告]" to 0L), closeOutcome.actions)

        // ③ 两步路径：「直接关闭」在朋友圈两页独立规则命中
        val directPage = tree(adActivity, root(1, listOf(node(1, 0, "android.widget.TextView", text = "直接关闭",
            l = 820, t = 900, r = 980, b = 980, clickable = true))))
        val directOutcome = run(adActivity, directPage, VendorSplashRules.V16_WECHAT_MOMENTS_JSON5)
        assertEquals(listOf("①点击[直接关闭]" to 0L), directOutcome.actions)

        // ④ 关闭原因弹窗：只在 dialog.f4 且双条件同时在场时执行
        val dialogActivity = "com.tencent.mm.ui.widget.dialog.f4"
        val dialogPage = tree(dialogActivity, root(2, listOf(
            node(1, 0, "android.widget.TextView", text = "关闭该广告的原因", l = 100, t = 700, r = 600, b = 760),
            node(2, 0, "android.widget.TextView", text = "直接关闭", l = 700, t = 1100, r = 980, b = 1180, clickable = true),
        )))
        val dialogOutcome = run(dialogActivity, dialogPage, VendorSplashRules.V16_WECHAT_MOMENTS_JSON5)
        assertEquals(listOf("②关闭原因弹窗[直接关闭]" to 0L), dialogOutcome.actions)
        // 非原因弹窗页面（无原因标题）即使出现「直接关闭」也不能被原因弹窗规则点
        val fakeDialog = tree(dialogActivity, root(1, listOf(
            node(1, 0, "android.widget.TextView", text = "直接关闭", l = 700, t = 1100, r = 980, b = 1180, clickable = true),
        )))
        val fakeOutcome = run(dialogActivity, fakeDialog, VendorSplashRules.V16_WECHAT_MOMENTS_JSON5)
        assertTrue(fakeOutcome.actions.isEmpty(), "缺少原因标题时弹窗规则不动作（activities 也不匹配朋友圈两页）")
    }

    @Test
    fun v11MiniProgramSkipIsImmediateWithLocalPriority() {
        val mpActivity = "com.tencent.mm.plugin.appbrand.ui.AppBrandUI00"
        val skipPage = tree(mpActivity, root(1, listOf(node(1, 0, "android.widget.TextView", text = "跳过 3s",
            l = 900, t = 100, r = 1040, b = 160, clickable = true))))
        val outcome = run(mpActivity, skipPage, VendorSplashRules.WECHAT_MINIPROGRAM_V11_JSON5)
        assertTrue(outcome.snapshot.priorityRules.first().isLocalPriority)
        assertEquals("①点击[跳过]", outcome.matched.first(), "小程序跳过规则最先评估")
        assertEquals(listOf("①点击[跳过]" to 0L), outcome.actions, "命中即点：0ms 执行，不等厂商慢规则")

        val closePage = tree(mpActivity, root(1, listOf(node(1, 0, "android.widget.TextView", text = "关闭广告",
            l = 500, t = 900, r = 700, b = 980, clickable = true))))
        val closeOutcome = run(mpActivity, closePage, VendorSplashRules.WECHAT_MINIPROGRAM_V11_JSON5)
        assertEquals(listOf("②点击[关闭广告]" to 0L), closeOutcome.actions)
    }
}
