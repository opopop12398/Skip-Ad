package li.gkd.app.learning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 快照学习核心回归（gkd-app jvmTest）：点选优先级 · 草稿生成（标识/分类/唯一性收敛）·
 * 补选标识 · 原生文档回放校验 · 原生文档层（生成/读回/编辑/删除）· 跳过文案正则。
 * 求值全部走 gkd-selector 引擎对脱离节点副本的真实匹配（非 mock）。
 */
class SnapshotLearningTest {
    private fun attrs(
        text: String? = null,
        desc: String? = null,
        vid: String? = null,
        name: String = "android.widget.Button",
        clickable: Boolean = false,
        l: Int, t: Int, r: Int, b: Int,
        childCount: Int = 0, index: Int = 0, depth: Int = 1,
        editable: Boolean = false, visible: Boolean = true, enabled: Boolean = true,
    ): JsonObject = buildJsonObject {
        put("id", vid?.let { JsonPrimitive("com.demo.adapp:id/$it") } ?: JsonNull)
        put("vid", vid?.let(::JsonPrimitive) ?: JsonNull)
        put("name", JsonPrimitive(name))
        put("text", text?.let(::JsonPrimitive) ?: JsonNull)
        put("desc", desc?.let(::JsonPrimitive) ?: JsonNull)
        put("clickable", clickable)
        put("enabled", enabled)
        put("editable", editable)
        put("visibleToUser", visible)
        put("left", l); put("top", t); put("right", r); put("bottom", b)
        put("width", r - l); put("height", b - t)
        put("childCount", childCount); put("index", index); put("depth", depth)
    }

    private fun snapshot(
        skipVidDup: Boolean = false,
        extra: List<AiSnapshotNode> = emptyList(),
        activity: String? = "com.demo.adapp.SplashActivity",
    ): AiSnapshot {
        val nodes = buildList {
            add(AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)))
            add(AiSnapshotNode(1, 0, attrs(vid = "splash_ad_container", name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400,
                childCount = 2 + (if (skipVidDup) 1 else 0) + extra.size, index = 0, depth = 1)))
            add(AiSnapshotNode(2, 1, attrs(text = "广告", name = "android.widget.TextView", l = 40, t = 120, r = 300, b = 200, index = 0, depth = 2)))
            add(AiSnapshotNode(3, 1, attrs(text = "跳过", vid = if (skipVidDup) null else "btn_skip", clickable = true, l = 880, t = 120, r = 1040, b = 180, index = 1, depth = 2)))
            if (skipVidDup) {
                // 同名跳过按钮（vid 相同文本相同）：迫使 vid/auto 面失独占 → 限定后缀/区域。
                add(AiSnapshotNode(4, 1, attrs(text = "跳过", vid = "btn_skip", clickable = true, l = 40, t = 2200, r = 200, b = 2260, index = 2, depth = 2)))
            }
            addAll(extra)
        }
        return AiSnapshot(appId = "com.demo.adapp", activityId = activity, nodes = nodes, complete = true)
    }

    private val now = 1_700_000_000_000L

    @Test
    fun pickPrefersSmallStableAtPoint() {
        val snap = snapshot()
        // 跳过按钮中心。
        assertEquals(3, SnapshotLearning.pick(snap, 960, 150, 1080, 2400, false)?.id)
        // 点到编辑框上 → 一律视为误点。
        val withEditor = snapshot(
            extra = listOf(
                AiSnapshotNode(9, 1, attrs(name = "android.widget.EditText", editable = true, l = 500, t = 1000, r = 900, b = 1100, index = 3, depth = 2)),
            ),
        )
        assertNull(SnapshotLearning.pick(withEditor, 700, 1050, 1080, 2400, false))
    }

    @Test
    fun pickPrefersIdentifiedButtonAndToleratesDisabledOrLegacyNodes() {
        // 同边界重叠：深层空包装子节点 vs 带文案/ID 的 clickable 按钮 → 选有特征的按钮。
        val overlap = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.MainActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "关闭", vid = "btn_close", clickable = true, l = 100, t = 100, r = 300, b = 200, index = 0, depth = 1)),
                AiSnapshotNode(2, 1, attrs(name = "android.view.View", l = 100, t = 100, r = 300, b = 200, index = 0, depth = 2)),
            ),
            complete = true,
        )
        assertEquals(1, SnapshotLearning.pick(overlap, 200, 150, 1080, 2400, false)?.id)

        // 瞬时 enabled=false 的自绘跳过钮（旧逻辑直接「没有可定位的区域」）仍可点选并生成开屏落点规则。
        val disabled = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(name = "android.widget.ImageView", enabled = false, l = 880, t = 120, r = 1040, b = 180, index = 0, depth = 1)),
            ),
            complete = true,
        )
        assertEquals(1, SnapshotLearning.pick(disabled, 960, 150, 1080, 2400, false)?.id)
        val draft = SnapshotLearning.draft(disabled, 960, 150, 1080, 2400, false, now)
        assertEquals(LearnStrategy.REGION, draft.strategy)
        assertEquals("[parent=null]", draft.region?.selector)
        SnapshotLearning.verify(disabled, 1, draft)

        // 旧快照缺 visibleToUser/enabled 字段：按可见可用兜底，不再整块拒选。
        val legacy = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, JsonObject(attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)
                    - "visibleToUser")),
                AiSnapshotNode(1, 0, JsonObject(attrs(name = "android.widget.ImageView", l = 880, t = 120, r = 1040, b = 180, index = 0, depth = 1)
                    - "enabled" - "visibleToUser")),
            ),
            complete = true,
        )
        assertEquals(1, SnapshotLearning.pick(legacy, 960, 150, 1080, 2400, false)?.id)
    }

    @Test
    fun anchorIgnoresInvisibleDuplicates() {
        // 页面标识文案在不可见节点里重复出现时，仍可作为 `[text=…][visibleToUser=true]` 唯一标识。
        val snap = AiSnapshot(
            appId = "com.demo.app", activityId = "com.demo.app.MainActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 3, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "青少年模式", name = "android.widget.TextView", l = 100, t = 300, r = 400, b = 360, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(text = "关闭", vid = "btn_close", clickable = true, l = 900, t = 2000, r = 1000, b = 2060, index = 1, depth = 1)),
                AiSnapshotNode(3, 0, attrs(text = "青少年模式", name = "android.widget.TextView", visible = false, l = 0, t = 0, r = 100, b = 50, index = 2, depth = 1)),
            ),
            complete = true,
        )
        val guard = SnapshotLearning.anchor(snap, 200, 330, 1080, 2400, targetId = 2)
        assertEquals("[text=\"青少年模式\"][visibleToUser=true]", guard)
    }

    @Test
    fun draftCarriesAdEvidenceAndSplashType() {
        val snap = snapshot()
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        assertEquals(3, SnapshotLearning.pick(snap, 960, 150, 1080, 2400, false)?.id)
        // 「跳过」是通用跳过词 → 不会只凭 vid 独占出规则（vid 可能复用），走 auto 组合面。
        assertEquals(LearnStrategy.AUTO, draft.strategy)
        assertEquals("跳过", draft.text)
        assertEquals(ActionKind.CLICK, draft.actionKind)
        assertEquals(SkipType.SPLASH.key, draft.skipType)
        assertEquals("com.demo.adapp.SplashActivity", draft.activity)
        // 广告标识线索（同屏唯一「广告」文字）自动带上。
        assertEquals(listOf("[text=\"广告\"][visibleToUser=true]"), draft.conditions)
        // 回放校验：规则唯一且完整命中选定目标。
        SnapshotLearning.verify(snap, 3, draft)
    }

    @Test
    fun generatedRuleIsNativeGkdShape() {
        val snap = snapshot()
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        val rule = GkdRuleDocument.load(GkdRuleDocument.fromModels(listOf(LearnedRuleFactory.fromSnapshot(draft, now)))).models.single()
        assertEquals("learned:com.demo.adapp:snapshot:$now", rule.id)
        assertEquals(RuleSource.LEARNED, rule.source)
        assertEquals(RuleCategory.SPLASH, rule.category)
        assertEquals(listOf("com.demo.adapp.SplashActivity"), rule.activityIds)
        assertEquals(listOf("[text=\"广告\"][visibleToUser=true]"), rule.contextSelectors)
        assertTrue(rule.matchSelector.contains("[vid=\"btn_skip\"]") && rule.matchSelector.contains("[text=\"跳过\"]"))
        assertTrue(rule.matchSelector.endsWith("[visibleToUser=true]"))
        assertEquals("click", nativeField(rule, "action"))
        assertEquals("10000", nativeField(rule, "matchTime"))
        assertEquals("1000", nativeField(rule, "actionCd"))
        assertEquals("1", nativeField(rule, "actionMaximum"))
        assertEquals("activity", nativeField(rule, "resetMatch"))
        assertEquals("开屏广告 · 已确认", rule.note)
        // 回放：原生文档唯一且完整命中选定目标。
        SnapshotLearning.verify(snap, 3, rule)
    }

    private fun nativeField(rule: LearnedRule, key: String): String? =
        Json.parseToJsonElement(checkNotNull(rule.nativeRuleJson)).let { it as JsonObject }[key]?.jsonPrimitive?.content

    @Test
    fun draftFallsThroughWhenVidDuplicated() {
        val snap = snapshot(skipVidDup = true)
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        // vid 文本均失独占 → auto + 限定后缀命中唯一，或区域兜底；两种都合法。
        assertTrue(draft.strategy == LearnStrategy.AUTO || draft.strategy == LearnStrategy.REGION)
        if (draft.strategy == LearnStrategy.AUTO) {
            assertTrue(draft.targetQualifier.contains("[clickable=") || draft.targetQualifier.contains("[index=") ||
                draft.targetQualifier.contains("[depth=") || draft.targetQualifier.contains("[parent.vid="))
        }
        SnapshotLearning.verify(snap, 3, draft)
    }

    @Test
    fun anchorRejectsTargetAndCommonWords() {
        val snap = snapshot()
        // 点跳过按钮本身 → 标识必须独立于操作目标。
        assertFailsWith<IllegalArgumentException> { SnapshotLearning.anchor(snap, 960, 150, 1080, 2400, 3) }
        // 「广告」标题同屏唯一 → 可作标识。
        val guard = SnapshotLearning.anchor(snap, 150, 160, 1080, 2400, 3)
        assertTrue(guard.contains("广告"))
    }

    @Test
    fun verifyRejectsNonUniqueTarget() {
        val snap = snapshot(skipVidDup = true)
        // 人造非唯一规则：裸 [vid=btn_skip] 命中两个节点 → verify 必须拒绝。
        val rule = LearnedRuleFactory.create(snapshot().let {
            SnapshotLearning.draft(it, 960, 150, 1080, 2400, false, now)
        }).copy(contextSelectors = emptyList())
        val broad = rule.copy(matchSelector = "[vid=\"btn_skip\"][visibleToUser=true]", contextSelectors = emptyList())
        assertFailsWith<IllegalArgumentException> { SnapshotLearning.verify(snap, 3, broad) }
    }

    @Test
    fun regionRuleNeedsIndependentEvidence() {
        // 无 vid 无文字的大区域（纯图形关闭钮）且无任何广告线索：区域规则必须补选页面标识。
        val plain = AiSnapshot(
            appId = "com.demo.app", activityId = "com.demo.app.MainActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 2, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "恭喜获得新人礼包", name = "android.widget.TextView", l = 100, t = 300, r = 980, b = 420, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(name = "android.view.View", l = 900, t = 2000, r = 1000, b = 2100, index = 1, depth = 1)),
            ),
            complete = true,
        )
        val draft = SnapshotLearning.draft(plain, 950, 2050, 1080, 2400, false, now)
        assertEquals(LearnStrategy.REGION, draft.strategy)
        assertNotNull(draft.region)
        // 文案命中「新人礼包」促销线索 → 自动作为标识。
        assertTrue(draft.region!!.evidence.contains("新人礼包"))
        assertEquals(ActionKind.CLICK_CENTER, draft.actionKind)
        SnapshotLearning.verify(plain, 2, draft)
    }

    @Test
    fun splashCreativeClueIsNotBoundAndRegionUsesScreenPercent() {
        // 仿易校园开屏快照：素材带「摇一摇」创意文案 + 无文字的 ImageView 跳过钮。
        val snap = AiSnapshot(
            appId = "cn.com.yunma.school.app",
            activityId = "cn.com.yunma.school.app.ui.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 2, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "摇一摇了解更多内容", name = "android.widget.TextView", l = 100, t = 1800, r = 980, b = 1960, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(name = "android.widget.ImageView", l = 880, t = 120, r = 1040, b = 180, index = 1, depth = 1)),
            ),
            complete = true,
        )
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        assertEquals(LearnStrategy.REGION, draft.strategy)
        assertEquals(SkipType.SPLASH.key, draft.skipType)
        assertTrue(draft.conditions.isEmpty(), "创意文案不能写进规则当硬条件")
        val region = assertNotNull(draft.region)
        assertEquals("[parent=null]", region.selector, "开屏区域规则以屏幕根节点定位，不写死素材几何")
        assertEquals("", region.evidence)
        // 落点按屏幕百分比：960/1080、150/2400
        assertEquals(88888, region.x)
        assertEquals(6250, region.y)
        // 开屏落点规则默认 300ms 延迟 + 最多 3 次重试（兼容广告素材异步渲染）。
        assertEquals(300L, draft.delayMs)
        assertEquals(3, draft.maximum)
        SnapshotLearning.verify(snap, 2, draft)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)
        assertEquals(RuleCategory.SPLASH, rule.category)
        assertEquals("[parent=null]", rule.matchSelector)
        assertTrue(rule.contextSelectors.isEmpty(), "不再依赖「摇一摇」文案——换素材也能触发")
        assertEquals("width * 88888 / 100000", rule.position?.left)
        assertEquals("height * 6250 / 100000", rule.position?.top)
        assertTrue(rule.learnedRegion)
        assertEquals("app", rule.resetMatch)
        assertEquals(300L, rule.actionDelayMs)
        assertEquals(3, rule.nativeActionMaximum)
        val document = GkdRuleDocument.fromModels(listOf(rule))
        assertFalse(document.toString().contains("摇一摇"), "生成的原生规则不得绑定创意文案")
        assertTrue(reviewAiCandidate(snap, setOf(0), document.toString(), requireUniqueLearningTarget = true).single().selected)
        // 空标识的开屏区域规则仍可编辑参数（次数/延迟）。
        val root = GkdRuleDocument.fromModels(listOf(rule))
        val loaded = GkdRuleDocument.load(root).models.single()
        val edited = GkdRuleDocument.changeCustom(root, loaded, GkdRuleDocument.customEdit(loaded).copy(delay = "300"))
        assertEquals(300L, GkdRuleDocument.load(edited).models.single().actionDelayMs)
    }

    @Test
    fun splashRegionKeepsGenericAdTextMarkerAsCondition() {
        val snap = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 3, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "广告", name = "android.widget.TextView", l = 40, t = 120, r = 160, b = 190, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(text = "摇一摇", name = "android.widget.TextView", l = 300, t = 1500, r = 700, b = 1620, index = 1, depth = 1)),
                AiSnapshotNode(3, 0, attrs(name = "android.widget.ImageView", l = 880, t = 120, r = 1040, b = 180, index = 2, depth = 1)),
            ),
            complete = true,
        )
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        assertEquals(LearnStrategy.REGION, draft.strategy)
        val region = assertNotNull(draft.region)
        assertEquals("[parent=null]", region.selector)
        assertEquals("[text=\"广告\"][visibleToUser=true]", region.evidence, "通用「广告」角标仍是页面标识")
        assertFalse(region.evidence.contains("摇一摇"))
        SnapshotLearning.verify(snap, 3, draft)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)
        assertEquals(listOf("[text=\"广告\"][visibleToUser=true]"), rule.contextSelectors)
    }

    @Test
    fun documentRoundTripAndEdit() {
        val snap = snapshot()
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now).copy(appName = "演示", groupKey = 7, groupName = "开屏广告 · 已确认")
        var root = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), rule, now + 5)
        val loaded = GkdRuleDocument.load(root).models
        assertEquals(1, loaded.size)
        val first = loaded.single()
        assertEquals(rule.id, first.id)
        assertEquals(rule.source, first.source)
        assertEquals(rule.matchSelector, first.matchSelector)
        assertEquals(rule.contextSelectors, first.contextSelectors)
        assertEquals(rule.skipType, first.skipType)
        assertEquals("演示", first.appName)
        assertEquals("开屏广告 · 已确认", first.groupName)
        assertEquals(7, first.groupKey)
        assertEquals(now + 5, first.creationTime)
        assertEquals(ActionKind.CLICK, first.actionKind)
        assertEquals(10_000L, first.matchTimeMs)
        assertEquals(1_000L, first.nativeActionCdMs)
        assertEquals(1, first.nativeActionMaximum)
        assertEquals(listOf("com.demo.adapp.SplashActivity"), first.activityIds)

        // 编辑：动作延迟 + 备注；未改字段原样保留；创建时间不变。
        val edit = GkdRuleDocument.customEdit(first).copy(delay = "300", note = "首页跳过")
        root = GkdRuleDocument.changeCustom(root, first, edit)
        val changed = GkdRuleDocument.load(root).models.single()
        assertEquals(300L, changed.actionDelayMs)
        assertEquals("首页跳过", changed.note)
        assertEquals(now + 5, changed.creationTime)
        assertEquals(rule.matchSelector, changed.matchSelector)
        // 过期载荷不得覆盖（并发冲突保护）。
        assertFailsWith<IllegalArgumentException> { GkdRuleDocument.changeCustom(root, first, edit.copy(note = "旧")) }

        // 重新 upsert 同 id = 替换而非新增。
        root = GkdRuleDocument.upsertLocal(root, changed, now + 99)
        assertEquals(1, GkdRuleDocument.load(root).models.size)

        // 删除。
        root = GkdRuleDocument.changeCustom(root, changed, null)
        assertTrue(GkdRuleDocument.load(root).models.isEmpty())
        assertTrue(root["apps"]!!.jsonArray.single().jsonObject["groups"]!!.jsonArray.isEmpty())
    }

    @Test
    fun resavingSameSnapshotTargetUpdatesExistingRule() {
        val snap = snapshot()
        val first = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        val rule1 = LearnedRuleFactory.fromSnapshot(first, now)
        var root = GkdRuleDocument.upsertLocal(GkdRuleDocument.empty(), rule1, now + 5)
        val original = GkdRuleDocument.load(root).models.single()

        // 换一次快照时间重拍同一目标（同页、同按钮、同选择器/动作/落点）→ 原地更新而不是新增一条。
        val second = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now + 60_000)
        val rule2 = LearnedRuleFactory.fromSnapshot(second, now + 60_000)
        kotlin.test.assertNotEquals(rule1.id, rule2.id)
        root = GkdRuleDocument.upsertLocal(root, rule2, now + 60_005)
        val after = GkdRuleDocument.load(root).models.single()
        assertEquals(original.id, after.id, "同一语义目标沿用旧规则身份，不叠出重复规则")
        assertEquals(original.creationTime, after.creationTime, "首次创建时间保留")
        assertEquals(original.groupKey, after.groupKey, "复用旧规则分组，不产生空壳旧组")
    }

    @Test
    fun defaultLabelRegexAndCountdownLabel() {
        assertTrue(LearnedRuleFactory.isDefaultLabel("跳过"))
        assertTrue(LearnedRuleFactory.isDefaultLabel("跳过广告"))
        assertTrue(LearnedRuleFactory.isDefaultLabel("跳过 5s"))
        assertTrue(LearnedRuleFactory.isDefaultLabel("5 跳过"))
        assertTrue(LearnedRuleFactory.isDefaultLabel("Skip"))
        assertTrue(!LearnedRuleFactory.isDefaultLabel("不感兴趣"))
        assertTrue(!LearnedRuleFactory.isDefaultLabel("跳转到详情"))
        // 倒计时文案：开屏类生成可变数字正则选择器。
        val snap = AiSnapshot(
            appId = "com.demo.app", activityId = "com.demo.app.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "跳过 5s", vid = "tv_skip", clickable = true, l = 880, t = 120, r = 1040, b = 180, index = 0, depth = 1)),
            ),
            complete = true,
        )
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        assertEquals(SkipType.SPLASH.key, draft.skipType)
        SnapshotLearning.verify(snap, 1, draft)
    }

    @Test
    fun reviewRequiresUniqueLearningTarget() {
        val snap = snapshot()
        val draft = SnapshotLearning.draft(snap, 960, 150, 1080, 2400, false, now)
        val rule = LearnedRuleFactory.fromSnapshot(draft, now)
        val document = GkdRuleDocument.fromModels(listOf(rule))
        val hits = reviewAiCandidate(snap, setOf(3), document.toString(), requireUniqueLearningTarget = true)
        assertTrue(hits.single().selected && !hits.single().incomplete)
        // 选错目标：规则命中的不是所选控件。
        assertFailsWith<IllegalArgumentException> { reviewAiCandidate(snap, setOf(2), document.toString(), requireUniqueLearningTarget = true) }
    }

    @Test
    fun draftPrefersSimplestUniqueIdentityAndToleratesLargeSemanticButtons() {
        val dialog = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.MainActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 2, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "关闭", vid = "dialog_close", name = "android.widget.Button", clickable = true,
                    l = 900, t = 2000, r = 1000, b = 2060, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(text = "活动说明", name = "android.widget.TextView", l = 100, t = 300, r = 700, b = 360, index = 1, depth = 1)),
            ),
            complete = true,
        )
        val byId = SnapshotLearning.draft(dialog, 950, 2030, 1080, 2400, false, now)
        // 唯一控件 ID 优先于「所有特征 AND 在一起」的 auto 组合，版本变化仍稳。
        assertEquals(LearnStrategy.VIEW_ID, byId.strategy)
        assertEquals("""[vid="dialog_close"][name="android.widget.Button"][visibleToUser=true]""", byId.region?.selector ?: byId.matchSelectorOf())
        SnapshotLearning.verify(dialog, 1, byId)

        // 无截图布局模式（controlsOnly）：全宽「跳过广告」文字按钮很大但不是小控件，
        // 语义稳定仍应可选（旧逻辑只认小尺寸 → 直接报「没有独立小控件」）。
        val wide = AiSnapshot(
            appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashAdActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "跳过广告", name = "android.widget.TextView", clickable = true,
                    l = 40, t = 1200, r = 1040, b = 1320, index = 0, depth = 1)),
            ),
            complete = true,
        )
        val wideDraft = SnapshotLearning.draft(wide, 540, 1260, 1080, 2400, false, now, controlsOnly = true)
        assertEquals(SkipType.SPLASH.key, wideDraft.skipType)
        SnapshotLearning.verify(wide, 1, wideDraft)
    }

    private fun LearnCandidate.matchSelectorOf(): String = LearnedRuleFactory.create(this).matchSelector

    @Test
    fun anchorDegradesUpdateHeadingVersionSuffix() {
        val snap = AiSnapshot(
            appId = "com.demo.app", activityId = "com.demo.app.MainActivity",
            nodes = listOf(
                AiSnapshotNode(0, -1, attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 2, index = 0, depth = 0)),
                AiSnapshotNode(1, 0, attrs(text = "发现新版本 3.2.1", name = "android.widget.TextView", l = 100, t = 300, r = 700, b = 360, index = 0, depth = 1)),
                AiSnapshotNode(2, 0, attrs(text = "立即更新", name = "android.widget.Button", clickable = true, l = 100, t = 1800, r = 980, b = 1900, index = 1, depth = 1)),
            ),
            complete = true,
        )
        val guard = SnapshotLearning.anchor(snap, 400, 330, 1080, 2400, targetId = 2)
        assertEquals("""[text^="发现新版本"][visibleToUser=true]""", guard, "版本号不进标识选择器")
        val draft = SnapshotLearning.draft(snap, 500, 1850, 1080, 2400, false, now)
        SnapshotLearning.verify(snap, 2, draft)
    }

    @Test
    fun foreignRefreshKeepsPairingDuringRead() {
        // 读取期间：目标窗口与同应用窗口沿用原语义；其他应用 / 系统窗口（状态栏等）的内容刷新不作废配对。
        val session = SnapshotWindow(includeImage = true, now = { 0L })
        assertFalse(session.foreignRefresh(9, "com.android.systemui"))
        assertFalse(session.allowsTextRefresh(7, "com.demo.adapp"))
        session.reading(7, "com.demo.adapp")
        assertTrue(session.allowsTextRefresh(7, "com.demo.adapp"))
        assertFalse(session.foreignRefresh(7, "com.demo.adapp"))
        assertFalse(session.foreignRefresh(8, "com.demo.adapp"))
        assertTrue(session.foreignRefresh(9, "com.android.systemui"))
        assertTrue(session.foreignRefresh(9, null))
        assertTrue(session.foreignRefresh(-1, "com.android.inputmethod.latin"))
        session.endRead()
        assertFalse(session.foreignRefresh(9, "com.android.systemui"))
    }

    @Test
    fun captureMasksSensitiveNodes() {
        // 敏感（密码/可编辑）节点：属性被屏蔽为仅边界 + editable=true。
        val captured = captureAiNodes(
            "com.demo.app", "com.demo.app.MainActivity",
            object : AiCaptureNode {
                override val childCount = 1
                override val sensitive = false
                override fun attributes(index: Int, depth: Int) = attrs(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, childCount = 1, index = index, depth = depth)
                override fun child(index: Int): AiCaptureNode =
                    object : AiCaptureNode {
                        override val childCount = 0
                        override val sensitive = true
                        override fun maskedBounds() = buildJsonObject {
                            put("left", 10); put("top", 20); put("right", 110); put("bottom", 60)
                            put("width", 100); put("height", 40)
                        }
                        override fun attributes(index: Int, depth: Int): JsonObject = error("must be masked")
                        override fun child(index: Int): AiCaptureNode? = null
                        override fun release() = Unit
                    }
                override fun release() = Unit
            },
            { true }, { 0L }, maskSensitive = true,
        )
        assertTrue(captured.complete)
        assertEquals(2, captured.nodes.size)
        val masked = captured.nodes[1]
        assertEquals("true", masked.attr["editable"]!!.jsonPrimitive.content)
        assertEquals("false", masked.attr["visibleToUser"]!!.jsonPrimitive.content)
        assertNull(masked.attr["text"])
        assertEquals(10, masked.attr.int("left"))
        assertEquals(0, masked.attr.int("childCount"))
    }
}
