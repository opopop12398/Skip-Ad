package li.gkd.app.learning

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.query.matchRuleSelectors
import li.gkd.app.matching.query.querySingleSelector
import li.gkd.app.model.AppInfo
import li.gkd.app.model.ScreenSize
import li.gkd.app.rule.AppRule
import li.gkd.app.rule.ResolvedAppGroup
import li.gkd.app.rule.ResetMatchType
import li.gkd.app.rule.RuleRuntime
import li.gkd.app.rule.RuleStatus
import li.gkd.app.rule.RuleSummaryBuilder
import li.gkd.app.rule.TopActivity
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.app.subscription.RuleBounds
import li.gkd.app.subscription.SubscriptionEditResult
import li.gkd.app.subscription.SubscriptionJson
import li.gkd.app.subscription.UsedSubsEntry
import li.gkd.db.SubsItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 学习规则「保存 → 生效」端到端回归：原生组文档 → 本地订阅编辑 DSL（与持久层同款）
 * → 序列化回环（订阅文件的真实读入路径）→ 引擎解析编译（AppRule）→ 活动门控
 * → 与生产 queryRule 同一函数的选择器求值。
 */
class LearnedRuleRuntimeTest {
    private val now = 1_700_000_000_000L

    private fun node(id: Int, pid: Int, name: String, text: String?, vid: String? = null,
        clickable: Boolean = false, childCount: Int = 0, index: Int = 0, depth: Int = 0,
        l: Int = 0, t: Int = 0, r: Int = 1080, b: Int = 2400) =
        AiSnapshotNode(id, pid, buildJsonObject {
            put("id", vid?.let { JsonPrimitive("com.demo.adapp:id/$it") } ?: JsonNull)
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

    /** 开屏页：同屏唯一的广告标识 + 跳过按钮；adLabel=false 时标识换成普通文案。 */
    private fun page(adLabel: Boolean) = AiSnapshot(
        appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashActivity",
        nodes = listOf(
            node(0, -1, "android.widget.FrameLayout", null, childCount = 2),
            node(1, 0, "android.widget.TextView", "跳过", vid = "btn_skip", clickable = true,
                index = 0, depth = 1, l = 880, t = 120, r = 1040, b = 180),
            node(2, 0, "android.widget.TextView", if (adLabel) "广告" else "推荐",
                index = 1, depth = 1, l = 40, t = 120, r = 300, b = 200),
        ),
        complete = true,
    )

    @Test
    fun savedRuleRoundTripsThroughLocalSubscriptionAndMatchesInEngine() {
        val snapshot = page(adLabel = true)
        val draft = SnapshotLearning.draft(snapshot, 960, 150, 1080, 2400, false, now)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)

        // 1) 保存形态：原生组文档 → 应用 JSON
        val document = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), rule, now + 5)
        val appJson = document["apps"]!!.jsonArray.single().jsonObject

        // 2) 本地订阅入库：已有其他应用的组，编辑 DSL 只合入学习组（LearningRuleStore.applyDocument 同款）
        val local = RawSubscriptionParser.parse(
            """{id:-2,name:'local',version:1,apps:[{id:'com.other',groups:[{key:1,name:'g',rules:[{matches:['[text="x"]']}]}]}]}""",
        )
        val merged = when (val result = local.editResult { mergeApp(RawSubscriptionParser.parseApp(appJson)) }) {
            is SubscriptionEditResult.Success -> result.value
            is SubscriptionEditResult.Rejected -> error("edit rejected: ${result.reason}")
        }
        assertEquals(2, merged.apps.size)

        // 3) 序列化回环：引擎按订阅文件的真实读入路径重新解析
        val reloaded = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(merged))
        val app = reloaded.apps.first { it.id == "com.demo.adapp" }
        val group = app.groups.single()
        assertTrue(group.valid, "${group.validationError}")
        // 页面限定写在规则层（引擎取 rule.activityIds ?: group.activityIds）
        assertEquals(listOf("com.demo.adapp.SplashActivity"), group.rules.single().activityIds)
        assertFalse(group.enable == false)

        // 4) 引擎编译：解析后的组 → 可执行规则（选择器已编译）
        val appRule = AppRule(
            group.rules.single(),
            ResolvedAppGroup(group, reloaded, SubsItem(-2, enable = true, order = 0), null, app, true),
            null,
            RuleRuntime(),
        )
        assertEquals("click", appRule.parameters.action)
        assertEquals(10_000L, appRule.parameters.matchTime)
        assertEquals(1_000L, appRule.parameters.actionCd)
        assertEquals(1, appRule.parameters.actionMaximum)
        assertEquals(ResetMatchType.Activity, appRule.parameters.resetMatchType)
        assertTrue(appRule.parameters.preKeys.isEmpty())

        // 5) 活动门控：只在拍快照的那个页面生效
        assertTrue(appRule.matchActivity("com.demo.adapp", "com.demo.adapp.SplashActivity"))
        assertFalse(appRule.matchActivity("com.demo.adapp", "com.demo.adapp.MainActivity"))
        assertFalse(appRule.matchActivity("com.other", "com.demo.adapp.SplashActivity"))

        // 6) 选择器求值（与生产 queryRule 同一函数）：命中的正是所选目标；无广告标识的页面不命中
        assertEquals(1, evaluate(appRule, snapshot)?.id)
        assertNull(evaluate(appRule, page(adLabel = false)))
    }

    @Test
    fun splashRegionRuleFromSnapshotRunsThroughEngineAtPickedPoint() {
        // 真机形态（易校园开屏）：跳过钮由素材自绘、不在节点树；素材带创意专属文案。
        fun adPage(clue: String) = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashAdActivity",
            nodes = listOf(
                node(0, -1, "android.widget.FrameLayout", null, childCount = 2, index = 0, depth = 0),
                node(1, 0, "android.widget.TextView", clue, index = 0, depth = 1, l = 100, t = 1800, r = 980, b = 1960),
                node(2, 0, "android.widget.ImageView", null, index = 1, depth = 1, l = 880, t = 120, r = 1040, b = 180),
            ),
            complete = true,
        )
        val snapshot = adPage("摇一摇了解更多内容")
        val draft = SnapshotLearning.draft(snapshot, 960, 150, 1080, 2400, false, now)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)

        // 1) 保存 → 合入本地订阅 → 引擎真实读入路径
        val document = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), rule, now + 5)
        val appJson = document["apps"]!!.jsonArray.single().jsonObject
        val local = RawSubscriptionParser.parse(
            """{id:-2,name:'local',version:1,apps:[{id:'com.other',groups:[{key:1,name:'g',rules:[{matches:['[text="x"]']}]}]}]}""",
        )
        val merged = when (val result = local.editResult { mergeApp(RawSubscriptionParser.parseApp(appJson)) }) {
            is SubscriptionEditResult.Success -> result.value
            is SubscriptionEditResult.Rejected -> error("edit rejected: ${result.reason}")
        }
        val reloaded = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(merged))
        val app = reloaded.apps.first { it.id == "com.demo.adapp" }
        val group = app.groups.single()
        assertTrue(group.valid, "${group.validationError}")
        assertFalse(group.enable == false, "新快照组默认启用")

        // 2) 引擎编译：根节点 + 百分比落点 + 开屏单次
        val runtime = RuleRuntime(now = { 10_000L })
        val appRule = AppRule(
            group.rules.single(),
            ResolvedAppGroup(group, reloaded, SubsItem(-2, enable = true, order = 0), null, app, true),
            null,
            runtime,
        )
        assertTrue(appRule.enable)
        assertEquals(GkdRuleDocument.LEARNED_RULE_ORDER, appRule.parameters.order, "学习规则应先于厂商慢规则评估")
        assertTrue(appRule.parameters.matchRoot, "根节点定位需要 matchRoot")
        assertEquals("clickCenter", appRule.parameters.action)
        assertEquals("[parent=null]", appRule.parameters.matches.single())
        assertEquals(ResetMatchType.App, appRule.parameters.resetMatchType)
        // 根节点即命中：默认延迟 300ms + 最多 3 次重试（覆盖广告素材异步渲染，避免首点打空后不再补点）
        assertEquals(300L, appRule.parameters.actionDelay)
        assertEquals(3, appRule.parameters.actionMaximum)
        assertEquals(1_000L, appRule.parameters.actionCd)
        assertTrue(appRule.matches.single().isMatchRoot, "[parent=null] 走根节点直查")
        assertTrue(appRule.matchActivity("com.demo.adapp", "com.demo.adapp.SplashAdActivity"))
        assertFalse(appRule.matchActivity("com.demo.adapp", "com.demo.adapp.MainActivity"))

        // 3) 落点（引擎 ClickCenter 同一求值）：语义上等于拍快照时的选点像素
        val (x, y) = appRule.parameters.position!!.calc(RuleBounds(0, 0, 1080, 2400), ScreenSize(1080, 2400))
        assertEquals(960f, x, 1f)
        assertEquals(150f, y, 1f)

        // 4) 匹配：根节点命中；换成另一套创意文案（无「摇一摇」）同样命中
        val adapter = AiSnapshotAdapter(snapshot)
        assertEquals(adapter.root.id, evaluate(appRule, snapshot)?.id)
        assertEquals(adapter.root.id, evaluate(appRule, adPage("扭一扭打开详情"))?.id)

        // 5) 新规则进入运行态即为 Ready（reset 后不被 matchTime/次数拦下）
        appRule.resetState(10_000L)
        assertEquals(RuleStatus.Ready, appRule.status)
    }

    /**
     * 真机「开了没反应」回归：旧版落库的学习规则原生载荷没有 order（默认 0），
     * 厂商开屏规则（order -10）等慢规则单轮评估超过根节点 1s 有效期后，队尾的
     * 学习规则永远拿不到新鲜根节点。读入补丁需把历史学习规则提升到最前评估，
     * 且厂商规则自身 order 不受影响。
     */
    @Test
    fun legacyLearnedRuleWithoutOrderEvaluatesBeforeVendorRules() {
        val snapshot = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashActivity",
            nodes = listOf(
                node(0, -1, "android.widget.FrameLayout", null, childCount = 1),
                node(1, 0, "android.widget.TextView", "跳过", vid = "btn_skip", clickable = true,
                    index = 0, depth = 1, l = 880, t = 120, r = 1040, b = 180),
            ),
            complete = true,
        )
        val draft = SnapshotLearning.draft(snapshot, 960, 150, 1080, 2400, false, now)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)
        val saved = GkdRuleDocument.fromModels(listOf(rule))

        // 模拟旧版落库：把规则原生 JSON 里的 order 去掉
        val savedApp = saved["apps"]!!.jsonArray.single().jsonObject
        val legacyGroups = savedApp["groups"]!!.jsonArray.map { g ->
            val group = g.jsonObject
            val rules = group["rules"]!!.jsonArray.map { r ->
                JsonObject(r.jsonObject.toMutableMap().apply { remove("order") })
            }
            JsonObject(group + ("rules" to JsonArray(rules)))
        }
        val legacyLocal = JsonObject(
            mapOf(
                "id" to JsonPrimitive(-2), "name" to JsonPrimitive("local"), "version" to JsonPrimitive(1),
                "apps" to JsonArray(listOf(JsonObject(mapOf(
                    "id" to savedApp.getValue("id"), "groups" to JsonArray(legacyGroups),
                )))),
            ),
        ).toString()

        // 本地订阅文件读入路径（RawSubscriptionParser.parse + SubscriptionPatches）
        val localSub = RawSubscriptionParser.parse(legacyLocal)
        val localRule = localSub.apps.single().groups.single().rules.single()
        assertEquals(GkdRuleDocument.LEARNED_RULE_ORDER, localRule.order)

        // 同应用厂商开屏规则 order -10：学习规则仍需排在它之前
        val vendorSub = RawSubscriptionParser.parse(
            """{id:1,name:'Vendor',version:1,apps:[{id:'com.demo.adapp',groups:[
              {key:1,name:'开屏广告',order:-10,rules:[{key:0,name:'vendor-splash',matches:'[text="跳過"]'}]}
            ]}]}""",
        )
        val runtime = RuleRuntime(now = { 10_000L })
        val summary = RuleSummaryBuilder.build(
            runtime,
            listOf(
                UsedSubsEntry(SubsItem(1, enable = true, order = 0), vendorSub),
                UsedSubsEntry(SubsItem(-2, enable = true, order = 1), localSub),
            ),
            mapOf("com.demo.adapp" to AppInfo("com.demo.adapp", "Demo", 1, "1", false, 0, false, 0)),
            emptyList(), emptyList(), emptyList(),
        )
        summary.appIdToRules.getValue("com.demo.adapp").forEach { it.resetState(10_000) }
        val foreground = ForegroundRuleSnapshot(
            TopActivity("com.demo.adapp", "com.demo.adapp.SplashActivity"), false, summary,
        )
        val ordered = foreground.currentRules
        assertEquals(2, ordered.size)
        assertEquals(GkdRuleDocument.LEARNED_RULE_ORDER, ordered.first().parameters.order)
        assertEquals(rule.id, ordered.first().rule.name, "学习规则必须最先评估（抢在根节点有效期内）")
        assertEquals(-10, ordered.last().parameters.order, "厂商规则自身 order 保持不变")
    }

    private fun evaluate(appRule: AppRule, snapshot: AiSnapshot): AiSnapshotNode? {
        val adapter = AiSnapshotAdapter(snapshot)
        return matchRuleSelectors(
            appRule, adapter.root, { adapter.root },
            { target, selector ->
                querySingleSelector(target, selector, { adapter.root }, adapter, appRule.matchOptions, true)
            },
        )
    }
}
