package li.gkd.app.learning

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.MatchWork
import li.gkd.app.matching.input.MatchTimingPolicy
import li.gkd.app.matching.diagnostics.MatchDiagnostics
import li.gkd.app.matching.query.MatchQueryIncomplete
import li.gkd.app.matching.query.MatchQueryIncompleteReason
import li.gkd.app.matching.query.RuleQueryNodes
import li.gkd.app.matching.query.matchRuleSelectors
import li.gkd.app.matching.query.queryRules
import li.gkd.app.matching.query.querySingleSelector
import li.gkd.app.model.ActionResult
import li.gkd.app.model.AppInfo
import li.gkd.app.model.ScreenSize
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.rule.RuleDelayKind
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.rule.TopActivity
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.app.subscription.RuleBounds
import li.gkd.app.subscription.UsedSubsEntry
import li.gkd.db.SubsItem

/**
 * 自有「模拟真机」回归环境（纯 JVM，不依赖 ADB/真机）：
 *
 * 以真实的快照学习 → 原生文档 → 本地订阅文件读入补丁 → 引擎规则解析 →
 * ForegroundRuleSnapshot → queryRules 全链路，叠加模拟设备的三项现实条件：
 * · 根节点读取 1s 有效期（超时后 root() 返回 null，直到重新读根）；
 * · 厂商开屏规则带 priorityTime 且单条选择器评估耗时约 60ms（单轮 > 1s）；
 * · 开屏页生命周期：广告素材稍后渲染（跳过钮节点迟到）、Splash 自然结束。
 *
 * 用途：在没有真机/ADB 的情况下可以本地稳定复现「新增快照开启后不执行」类问题。
 */
class SnapshotDeviceSimulationTest {
    private val deviceWidth = 1440
    private val deviceHeight = 3200

    private fun node(id: Int, pid: Int, name: String, text: String? = null, vid: String? = null,
        clickable: Boolean = false, l: Int, t: Int, r: Int, b: Int,
        childCount: Int = 0, index: Int = 0, depth: Int = 1): AiSnapshotNode =
        AiSnapshotNode(id, pid, buildJsonObject {
            put("id", vid?.let { JsonPrimitive("cn.com.yunma.school.app:id/$it") } ?: JsonNull)
            put("vid", vid?.let(::JsonPrimitive) ?: JsonNull)
            put("name", JsonPrimitive(name))
            put("text", text?.let(::JsonPrimitive) ?: JsonNull)
            put("desc", JsonNull)
            put("clickable", clickable)
            put("enabled", true); put("editable", false); put("visibleToUser", true)
            put("left", l); put("top", t); put("right", r); put("bottom", b)
            put("width", r - l); put("height", b - t)
            put("childCount", childCount); put("index", index); put("depth", depth)
        })

    /** 拍摄快照时的广告页：跳过钮为无文本自绘 ImageView（与易校园真机形态一致）。 */
    private fun capturedAdPage() = AiSnapshot(
        appId = "cn.com.yunma.school.app",
        activityId = "com.yunma.app.ui.start.SplashActivity",
        nodes = listOf(
            node(0, -1, "android.widget.FrameLayout", l = 0, t = 0, r = deviceWidth, b = deviceHeight,
                childCount = 2, index = 0, depth = 0),
            node(1, 0, "android.widget.TextView", text = "摇一摇了解更多内容",
                l = 100, t = 1800, r = 980, b = 1960, index = 0, depth = 1),
            node(2, 0, "android.widget.ImageView", l = 1220, t = 160, r = 1380, b = 240,
                index = 1, depth = 1),
        ),
        complete = true,
    )

    /** 模拟设备：时钟、根节点 TTL、广告素材渲染时刻、点击落点与生命周期。 */
    private class SimulatedDevice(val width: Int, val height: Int) {
        var clock = 0L
        var rootReadAt = 0L
        var rootEverRequested = false
        var adMaterialAt = 400L
        var naturalEndAt = 1_800L
        var splashDismissedAt: Long? = null
        val matchLog = mutableListOf<String>()
        val clicks = mutableListOf<Triple<Long, String, Pair<Float, Float>>>()

        fun rootFresh(): Boolean = clock - rootReadAt <= 1_000L

        fun readRoot() {
            rootReadAt = clock
            rootEverRequested = true
        }

        fun advance(delta: Long) {
            clock += delta
        }
    }

    private fun simulate(
        activityId: String,
        localSubJson: String,
        device: SimulatedDevice,
        now: Long = 10_000L,
    ): ForegroundRuleSnapshot {
        val local = RawSubscriptionParser.parse(localSubJson)
        val vendor = RawSubscriptionParser.parse(
            """{id:667,name:'Vendor',version:1,apps:[{id:'cn.com.yunma.school.app',groups:[
              {key:0,name:'开屏广告',priorityTime:10000,rules:[$VENDOR_SLOW_RULES]}
            ]}]}""",
        )
        val runtime = RuleRuntime(now = { now + device.clock })
        val summary = RuleSummaryBuilder.build(
            runtime,
            listOf(
                UsedSubsEntry(SubsItem(667, enable = true, order = 0), vendor),
                UsedSubsEntry(SubsItem(-2, enable = true, order = 1), local),
            ),
            mapOf("cn.com.yunma.school.app" to AppInfo("cn.com.yunma.school.app", "易校园", 1, "1", false, 0, false, 0)),
            emptyList(), emptyList(), emptyList(),
        )
        val rules = summary.appIdToRules.getValue("cn.com.yunma.school.app")
        rules.forEach { it.resetState(now) }
        val snapshot = ForegroundRuleSnapshot(
            TopActivity("cn.com.yunma.school.app", activityId), false, summary,
        )
        val scheduled = mutableListOf<Pair<ResolvedRule, Long>>()
        val work = MatchWork(1, MatchTimingPolicy(), MatchDiagnostics()) { true }

        fun liveScreen(): AiSnapshot {
            val material = device.clock >= device.adMaterialAt
            val nodes = buildList {
                add(node(0, -1, "android.widget.FrameLayout", l = 0, t = 0, r = device.width, b = device.height,
                    childCount = if (material) 2 else 1, index = 0, depth = 0))
                add(node(1, 0, "android.widget.TextView", text = "摇一摇了解更多内容",
                    l = 100, t = 1800, r = 980, b = 1960, index = 0, depth = 1))
                if (material) {
                    add(node(2, 0, "android.widget.ImageView", l = 1220, t = 160, r = 1380, b = 240,
                        index = 1, depth = 1))
                }
            }
            return AiSnapshot("cn.com.yunma.school.app", activityId, nodes, complete = true)
        }

        val nodes = object : RuleQueryNodes<Int> {
            override suspend fun root(): Int? {
                if (!device.rootFresh()) {
                    device.rootEverRequested = true
                    return null
                }
                return 0
            }

            override fun appId(node: Int) = "cn.com.yunma.school.app"

            override suspend fun refresh(node: Int): Int? = node

            override suspend fun match(rule: ResolvedRule, node: Int): Int? {
                device.matchLog.add(rule.rule.name.orEmpty())
                if (rule.subsItem.id != -2L) {
                    // 厂商规则：模拟真实的树遍历/选择器评估耗时 60ms，单轮累计超过根节点 1s 有效期。
                    device.advance(60)
                    return null
                }
                val adapter = AiSnapshotAdapter(liveScreen())
                fun liveRoot(): AiSnapshotNode {
                    // 需要根的规则（matchRoot/坐标落点）在根过期时抛 RootUnavailable（真机同口径）。
                    if (!device.rootFresh()) throw MatchQueryIncomplete(MatchQueryIncompleteReason.RootUnavailable)
                    return adapter.root
                }
                return matchRuleSelectors(
                    rule, adapter.root, ::liveRoot,
                    { target, selector ->
                        querySingleSelector(target, selector, ::liveRoot, adapter, rule.matchOptions, true)
                    },
                )?.let { 0 }
            }

            override suspend fun perform(rule: ResolvedRule, node: Int): ActionResult {
                val point = rule.parameters.position!!.calc(
                    RuleBounds(0, 0, device.width, device.height),
                    ScreenSize(device.width, device.height),
                )
                device.clicks.add(Triple(device.clock, rule.rule.name.orEmpty(), point))
                if (point.first in 1220f..1380f && point.second in 160f..240f) {
                    device.splashDismissedAt = device.clock + 120L
                }
                return ActionResult("clickCenter", true, position = point)
            }
        }

        suspend fun runRound() {
            // 引擎每轮开始：根缺失/过期时立即发起根读取并等一次读根完成（模拟 requestRoot→root_ready）。
            if (!device.rootFresh()) {
                device.advance(15)
                device.readRoot()
            }
            queryRules(
                work = work,
                activity = snapshot,
                nodes = nodes,
                source = null,
                forced = false,
                isCurrent = { true },
                schedule = { rule, kind, duration ->
                    if (kind == RuleDelayKind.Action) scheduled.add(rule to device.clock + duration)
                },
                correctApp = {},
                completed = { rule, _, _ -> rule.trigger() },
            )
        }

        kotlinx.coroutines.runBlocking {
            // 第一轮：开屏页刚出现时扫描（学习规则应最先评估并挂上 actionDelay）。
            runRound()
            // 定时动作到期后执行下一轮（真实引擎：延迟队列唤醒一轮新的 queryAction）。
            val pending = scheduled.firstOrNull()
            if (pending != null) {
                val target = maxOf(device.clock, pending.second)
                device.advance(target - device.clock)
                runRound()
            }
            // 触发后若广告仍在，引擎会按事件继续补轮（模拟素材迟到的一次补扫）。
            repeat(3) {
                if (device.splashDismissedAt == null) {
                    device.advance(600)
                    runRound()
                }
            }
        }
        return snapshot
    }

    private fun newSnapshotRule(now: Long): LearnedRule = newSnapshotRule(now, 1300, 200)

    private fun newSnapshotRule(now: Long, x: Int, y: Int): LearnedRule {
        val draft = SnapshotLearning.draft(capturedAdPage(), x, y, deviceWidth, deviceHeight, false, now)
        assertEquals(LearnStrategy.REGION, draft.strategy)
        assertEquals(SnapshotLearning.SCREEN_ROOT_SELECTOR, draft.region?.selector)
        return LearnedRuleFactory.fromSnapshot(draft, now)
    }

    private fun localDocumentJson(rule: LearnedRule): String =
        GkdRuleDocument.fromModels(listOf(rule)).toString()

    @Test
    fun newSnapshotRuleClicksSplashEvenWhenVendorPriorityRulesAreSlow() {
        val now = 1_700_000_000_000L
        val device = SimulatedDevice(deviceWidth, deviceHeight)
        val activityId = "com.yunma.app.ui.start.SplashActivity"
        val snapshot = simulate(activityId, localDocumentJson(newSnapshotRule(now)), device)

        // 1) 评估顺序：本地学习规则必须第一个评估（即使厂商开屏规则都在 priorityTime 窗口内）。
        assertEquals(snapshot.priorityRules.first().rule.name, device.matchLog.first())
        assertTrue(snapshot.priorityRules.first().isLocalPriority)

        // 2) 动作执行：点击落点=拍快照时的跳过钮位置；广告素材就绪后点击并结束开屏。
        val click = device.clicks.single()
        assertEquals("learned:cn.com.yunma.school.app:snapshot:$now", click.second)
        assertTrue(click.third.first in 1295f..1305f && click.third.second in 195f..205f, "落点=${click.third}")
        val dismissed = device.splashDismissedAt
        assertTrue(dismissed != null && dismissed <= device.naturalEndAt, "应在自然结束前跳过(点击@${click.first}, 消失@$dismissed)")
    }

    @Test
    fun legacySnapshotRuleWithoutOrderStillWinsThroughPatch() {
        val now = 1_700_000_000_000L
        val saved = GkdRuleDocument.fromModels(listOf(newSnapshotRule(now)))
        // 模拟旧版落库：规则原生 JSON 不带 order（默认 0），走本地订阅文件读入补丁升级。
        val app = saved["apps"]!!.jsonArray.single().jsonObject
        val groups = app["groups"]!!.jsonArray.map { g ->
            val group = g.jsonObject
            val rules = group["rules"]!!.jsonArray.map { r ->
                JsonObject(r.jsonObject.toMutableMap().apply { remove("order") })
            }
            JsonObject(group + ("rules" to kotlinx.serialization.json.JsonArray(rules)))
        }
        val legacy = JsonObject(
            mapOf(
                "id" to JsonPrimitive(-2), "name" to JsonPrimitive("local"), "version" to JsonPrimitive(1),
                "apps" to kotlinx.serialization.json.JsonArray(listOf(JsonObject(mapOf(
                    "id" to app.getValue("id"), "groups" to kotlinx.serialization.json.JsonArray(groups),
                )))),
            ),
        ).toString()
        val device = SimulatedDevice(deviceWidth, deviceHeight)
        val snapshot = simulate("com.yunma.app.ui.start.SplashActivity", legacy, device)
        assertTrue(snapshot.priorityRules.first().isLocalPriority, "旧规则读入即提权")
        assertEquals("learned:cn.com.yunma.school.app:snapshot:$now", device.clicks.single().second)
    }

    @Test
    fun resavingSameTargetDoesNotDuplicateConcurrentClicks() {
        val now = 1_700_000_000_000L
        val first = newSnapshotRule(now)
        var doc = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), first, now + 5)
        val second = newSnapshotRule(now + 60_000)
        doc = GkdRuleDocument.upsertLocal(doc, second, now + 60_005)
        assertEquals(1, GkdRuleDocument.load(doc).models.size, "重拍同目标只保留一条规则")
        val device = SimulatedDevice(deviceWidth, deviceHeight)
        simulate("com.yunma.app.ui.start.SplashActivity", doc.toString(), device)
        assertEquals(1, device.clicks.size, "重复规则不会并发点击: ${device.clicks}")
        assertEquals(first.id, device.clicks.single().second)
    }

    /** 旧快照点偏了、重新拍一张修正落点：必须更新旧规则，而不是新旧两条各点一次。 */
    @Test
    fun rePickingSplashPointUpdatesExistingRootRule() {
        val now = 1_700_000_000_000L
        val wrong = newSnapshotRule(now, 400, 1200)
        var doc = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), wrong, now + 5)
        val fixed = newSnapshotRule(now + 90_000, 1300, 200)
        doc = GkdRuleDocument.upsertLocal(doc, fixed, now + 90_005)
        val rule = GkdRuleDocument.load(doc).models.single()
        assertEquals(wrong.id, rule.id, "沿用旧规则身份")
        assertEquals("width * 90277 / 100000", rule.position?.left, "落点已更新为修正后的位置")
        val device = SimulatedDevice(deviceWidth, deviceHeight)
        simulate("com.yunma.app.ui.start.SplashActivity", doc.toString(), device)
        assertEquals(1, device.clicks.size, "旧偏点规则被替换，不会双点: ${device.clicks}")
        val p = device.clicks.single().third
        assertTrue(p.first in 1295f..1305f && p.second in 195f..205f, "点击修正后的落点=$p")
    }

    private companion object {
        /** 20 条厂商开屏规则（带 priorityTime）：模拟社区订阅里一次开屏要评估的慢规则规模。 */
        val VENDOR_SLOW_RULES = (0 until 20).joinToString(",") {
            """{key:$it,name:'慢规则$it',priorityTime:10000,matches:'[text="不存在的节点$it"]'}"""
        }
    }
}
