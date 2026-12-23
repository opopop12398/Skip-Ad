package li.gkd.app.learning

import li.gkd.app.model.AttrInfo
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.DeviceInfo
import li.gkd.app.model.NodeInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v2.1.57 快照学习工厂 JVM 回归（gkd-app jvmTest）。
 *
 * 覆盖：pick 点选优先级 · draft 唯一性收敛（vid 独占 → auto → 限定后缀 →
 * 区域兜底）· anchor 补选标识（独有性/独立性闸）· verify 唯一命中校验。
 * 求值全部走 gkd-selector 引擎对静态快照树的真实匹配（非 mock）。
 */
class SnapshotLearningFactoryTest {
    private fun attr(
        text: String? = null,
        desc: String? = null,
        vid: String? = null,
        name: String = "android.widget.Button",
        clickable: Boolean = true,
        l: Int, t: Int, r: Int, b: Int,
        childCount: Int = 0, index: Int = 0, depth: Int = 1,
        editable: Boolean = false, visible: Boolean = true,
    ) = AttrInfo(
        id = vid?.let { "com.demo.adapp:id/$it" }, vid = vid, name = name,
        text = text, desc = desc, clickable = clickable, focusable = clickable,
        checkable = false, checked = null, editable = editable, longClickable = false,
        visibleToUser = visible, left = l, top = t, right = r, bottom = b,
        width = r - l, height = b - t, childCount = childCount, index = index, depth = depth,
    )

    private fun node(
        id: Int, pid: Int, a: AttrInfo,
    ) = NodeInfo(id = id, pid = pid, idQf = null, textQf = null, attr = a)

    /** 开屏场景：根容器 + 广告容器（vid 含 splash） + 跳过按钮 + 标题「广告」。 */
    private fun splashSnapshot(
        skipVidDup: Boolean = false,
        extraDecoy: NodeInfo? = null,
    ): ComplexSnapshot {
        val nodes = buildList {
            add(node(1, 0, attr(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, clickable = false, index = 0, depth = 0)))
            add(node(2, 1, attr(vid = "splash_ad_container", name = "android.widget.FrameLayout", clickable = false, l = 0, t = 0, r = 1080, b = 2400, index = 0, depth = 1)))
            add(node(3, 2, attr(text = "广告", name = "android.widget.TextView", clickable = false, l = 40, t = 120, r = 300, b = 200, index = 0, depth = 2)))
            add(node(4, 2, attr(text = "跳过", vid = if (skipVidDup) null else "btn_skip", clickable = true, l = 880, t = 120, r = 1040, b = 180, index = 1, depth = 2)))
            if (skipVidDup) {
                // 同名跳过按钮（vid 相同文本相同）：迫使 vid/auto 面失独占 → 限定后缀/区域。
                add(node(5, 2, attr(text = "跳过", vid = "btn_skip", clickable = true, l = 40, t = 2200, r = 200, b = 2260, index = 2, depth = 2)))
            }
            extraDecoy?.let { add(it) }
        }
        return ComplexSnapshot(
            id = 1_700_000_000_000L, appId = "com.demo.adapp", activityId = "com.demo.adapp.SplashActivity",
            screenHeight = 2400, screenWidth = 1080, isLandscape = false,
            appInfo = null, gkdAppInfo = null,
            device = DeviceInfo("device", "model", "mfr", "brand", 34, "14"),
            nodes = nodes,
        )
    }

    @Test
    fun pickPrefersSmallStableAtPoint() {
        val snap = splashSnapshot()
        // 跳过按钮中心。
        val picked = SnapshotLearningFactory.pick(snap, 960, 150)
        assertNotNull(picked)
        assertEquals(4, picked.id)
        // 点到编辑框上 → 一律视为误点。
        val withEditor = splashSnapshot(
            extraDecoy = node(9, 2, attr(name = "android.widget.EditText", editable = true, l = 500, t = 1000, r = 900, b = 1100, index = 3, depth = 2)),
        )
        assertNull(SnapshotLearningFactory.pick(withEditor, 700, 1050))
    }

    @Test
    fun draftAutoStrategyWithUniqueVidAndText() {
        val snap = splashSnapshot()
        val result = SnapshotLearningFactory.draft(snap, 960, 150)
        assertTrue(result is SnapshotLearningFactory.DraftResult.Ok, "生成失败：$result")
        val draft = (result as SnapshotLearningFactory.DraftResult.Ok).draft
        // 「跳过」是通用跳过词 → 不会只凭 vid 独占出规则（vid 可能复用），
        // 走 auto 组合面（vid+文字），与策略收敛设计一致。
        assertEquals("auto", draft.strategy)
        assertEquals("跳过", draft.label)
        assertEquals("click", draft.action)
        assertEquals("开屏广告", draft.skipType)
        assertTrue(draft.targetSelector.contains("[vid=\"btn_skip\"]"))
        assertTrue(draft.targetSelector.contains("[text=\"跳过\"]"))
        // 广告标识线索（同屏唯一「广告」文字）自动带上。
        assertNotNull(draft.evidence)
        assertTrue(draft.evidence!!.contains("广告"))
        assertNull(SnapshotLearningFactory.verify(snap, draft))
    }

    @Test
    fun draftFallsThroughWhenVidDuplicated() {
        val snap = splashSnapshot(skipVidDup = true)
        val result = SnapshotLearningFactory.draft(snap, 960, 150)
        assertTrue(result is SnapshotLearningFactory.DraftResult.Ok, "生成失败：$result")
        val draft = (result as SnapshotLearningFactory.DraftResult.Ok).draft
        // vid 文本均失独占 → auto + 限定后缀命中唯一，或区域兜底；两种都合法。
        assertTrue(draft.strategy == "auto" || draft.strategy == "region")
        if (draft.strategy == "auto") {
            assertTrue(draft.targetSelector.contains("[clickable=") || draft.targetSelector.contains("[index=") || draft.targetSelector.contains("[depth=") || draft.targetSelector.contains("<<"))
        }
        assertNull(SnapshotLearningFactory.verify(snap, draft))
    }

    @Test
    fun anchorRejectsTargetAndCommonWords() {
        val snap = splashSnapshot()
        // 点跳过按钮本身 → 标识必须独立于操作目标。
        val self = SnapshotLearningFactory.anchor(snap, 960, 150, 4)
        assertTrue(self is SnapshotLearningFactory.AnchorResult.Err)
        // 「广告」标题同屏唯一 → 可作标识。
        val title = SnapshotLearningFactory.anchor(snap, 150, 160, 4)
        assertTrue(title is SnapshotLearningFactory.AnchorResult.Ok, "标题不可作标识：$title")
        assertTrue((title as SnapshotLearningFactory.AnchorResult.Ok).selector.contains("广告"))
    }

    @Test
    fun verifyFailsWhenNotUnique() {
        val snap = splashSnapshot(skipVidDup = true)
        // 人造非唯一草稿：裸 [vid=btn_skip] 命中两个节点 → verify 必须拒绝。
        val bad = SnapshotLearningFactory.Draft(
            targetId = 4, label = "跳过",
            targetSelector = "[vid=\"btn_skip\"][visibleToUser=true]",
            evidence = null, strategy = "vid", point = null, isRegion = false,
            skipType = "开屏广告", action = "click", targetText = "跳过",
            rect = intArrayOf(880, 120, 1040, 180),
        )
        val problem = SnapshotLearningFactory.verify(snap, bad)
        assertNotNull(problem)
        assertTrue(problem.contains("唯一"))
    }

    @Test
    fun regionDraftCarriesPointAndRequiresEvidence() {
        // 无 vid 无文字的纯图形大区域：命中区域策略 + 选点偏移。
        val snap = ComplexSnapshot(
            id = 1_700_000_000_001L, appId = "com.demo.adapp", activityId = "com.demo.adapp.MainActivity",
            screenHeight = 2400, screenWidth = 1080, isLandscape = false,
            appInfo = null, gkdAppInfo = null,
            device = DeviceInfo("device", "model", "mfr", "brand", 34, "14"),
            nodes = listOf(
                node(1, 0, attr(name = "android.widget.FrameLayout", l = 0, t = 0, r = 1080, b = 2400, clickable = false, index = 0, depth = 0)),
                node(2, 1, attr(name = "android.view.View", clickable = false, l = 200, t = 1900, r = 880, b = 2300, index = 0, depth = 1)),
            ),
        )
        val result = SnapshotLearningFactory.draft(snap, 300, 2000)
        assertTrue(result is SnapshotLearningFactory.DraftResult.Ok, "生成失败：$result")
        val draft = (result as SnapshotLearningFactory.DraftResult.Ok).draft
        assertEquals("region", draft.strategy)
        assertTrue(draft.isRegion)
        assertEquals("clickCenter", draft.action)
        assertNotNull(draft.point)
        assertTrue(draft.point!!.first in 1..99999 && draft.point!!.second in 1..99999)
        // 区域规则缺页面标识时给出补选指引。
        assertEquals("弹窗广告", draft.skipType)
    }
}
