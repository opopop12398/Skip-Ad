package li.gkd.app.snapshot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.model.AttrInfo
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.DeviceInfo
import li.gkd.app.model.NodeInfo

/**
 * v2.1.41 快照点选纯函数测试（用户实锤「拍屏识别不到按钮」根治——
 * GKD 快照检查器核心交互 H5 化）。
 *
 * 契约（SnapshotPickSupport）：
 *   · 相对坐标（0..1）→ 快照坐标系（节点 bounds 满幅）换算命中；
 *   · hit 命中链面积升序（最内层/最小节点最先）；
 *   · 属性面优先级：text > desc > vid > shape（结构选择器）；
 *   · shape 面（三无钮——美团 ✕ 终态）= 类名 + 尺寸 ±24px 容差 +
 *     可见闸，有带 vid 祖先时追加 << [vid="…"] 锚；
 *   · 落空（空白处）近邻兜底（kind=near，可点小钮加权优先）；
 *   · 候选上限 6；空快照/无面积节点安全返回。
 */
class SnapshotPickSupportTest {
    private fun attr(
        text: String? = null,
        desc: String? = null,
        vid: String? = null,
        name: String = "android.view.TextView",
        clickable: Boolean = false,
        left: Int = 0,
        top: Int = 0,
        right: Int = 1080,
        bottom: Int = 2400,
        visible: Boolean = true,
    ) = AttrInfo(
        id = null,
        vid = vid,
        name = name,
        text = text,
        desc = desc,
        clickable = clickable,
        focusable = false,
        checkable = false,
        checked = null,
        editable = false,
        longClickable = false,
        visibleToUser = visible,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        width = right - left,
        height = bottom - top,
        childCount = 0,
        index = 0,
        depth = 3,
    )

    private fun node(id: Int, pid: Int, a: AttrInfo) = NodeInfo(id, pid, null, null, a)

    private fun snap(nodes: List<NodeInfo>) =
        ComplexSnapshot(
            1L,
            "com.test.app",
            null,
            2400,
            1080,
            false,
            null,
            null,
            DeviceInfo("test", "test", "test", "test", 35, "15"),
            nodes,
        )

    /** 全屏根容器 + 跳过文字钮 + 美团式无属性 ✕ 图标钮（左下角 44px）。 */
    private fun meituanLikeNodes(): List<NodeInfo> {
        val root = node(1, -1, attr(name = "android.widget.FrameLayout"))
        val skip =
            node(
                2, 1,
                attr(
                    text = "跳过 3", clickable = true,
                    left = 900, top = 100, right = 1050, bottom = 160,
                ),
            )
        // 三无 ✕：无 text 无 desc 无 vid，44×44，左下角
        val closeX =
            node(
                3, 1,
                attr(
                    name = "android.widget.ImageView", clickable = true,
                    left = 40, top = 2280, right = 84, bottom = 2324,
                ),
            )
        // 带 vid 的广告容器祖先（shape 锚点）
        val adContainer =
            node(
                4, 1,
                attr(
                    vid = "splash_ad_container",
                    left = 0, top = 2000, right = 1080, bottom = 2400,
                ),
            )
        val closeX2 = node(5, 4, closeX.attr)
        return listOf(root, skip, closeX, adContainer, closeX2)
    }

    @Test
    fun pointHitOnTextNodeReturnsTextModeSmallestFirst() {
        val result = SnapshotPickSupport.hitPicks(snap(meituanLikeNodes()), 0.90, 0.05)
        assertEquals("point", result.kind)
        // 命中链包含跳过钮（最小面积优先——根容器被 hit() 剔除为祖先容器）
        val first = result.picks.first()
        assertEquals("text", first.mode)
        assertEquals("跳过 3", first.text)
        assertEquals(1080, result.screenW)
        assertEquals(2400, result.screenH)
    }

    @Test
    fun pointHitOnAttributelessIconGeneratesShapeSelectorWithAnchor() {
        // 点左下角 ✕ 中心（relX≈0.057, relY≈0.955）
        val result = SnapshotPickSupport.hitPicks(snap(meituanLikeNodes()), 0.057, 0.955)
        val shape = result.picks.firstOrNull { it.mode == "shape" }
        assertNotNull(shape, "三无 ✕ 必须给出 shape 候选——用户实锤的「识别不到」终态")
        assertEquals("android.widget.ImageView", shape.name)
        assertEquals(44, shape.width)
        // 结构选择器：类名 + 尺寸容差 + 可见闸
        val sel = shape.shapeSelector
        assertNotNull(sel)
        assertTrue(sel.contains("[name=\"android.widget.ImageView\"]"), sel)
        assertTrue(sel.contains("width>=20 && width<=68"), sel)
        assertTrue(sel.contains("height>=20 && height<=68"), sel)
        assertTrue(sel.contains("[visibleToUser=true]"), sel)
        // 有带 vid 祖先 → 锚定（splash_ad_container）
        assertEquals("splash_ad_container", shape.anchorVid)
        assertTrue(sel.endsWith("<< [vid=\"splash_ad_container\"]"), sel)
    }

    @Test
    fun pointHitOnDescIconPrefersDescMode() {
        val nodes =
            listOf(
                node(1, -1, attr()),
                node(
                    2, 1,
                    attr(
                        desc = "关闭广告", clickable = true,
                        left = 950, top = 120, right = 1010, bottom = 180,
                    ),
                ),
            )
        val result = SnapshotPickSupport.hitPicks(snap(nodes), 0.89, 0.0625)
        assertEquals("desc", result.picks.first().mode)
        assertEquals("关闭广告", result.picks.first().desc)
    }

    @Test
    fun pointHitOnVidIconPrefersVidMode() {
        val nodes =
            listOf(
                node(1, -1, attr()),
                node(
                    2, 1,
                    attr(
                        vid = "iv_close", clickable = true,
                        left = 500, top = 1200, right = 544, bottom = 1244,
                    ),
                ),
            )
        val result = SnapshotPickSupport.hitPicks(snap(nodes), 0.48, 0.51)
        assertEquals("vid", result.picks.first().mode)
        assertEquals("iv_close", result.picks.first().vid)
    }

    @Test
    fun blankPointFallsBackToNearestClickable() {
        // 全空白快照中只有一个远离的可见钮；点到空白处 → near 兜底
        val nodes =
            listOf(
                node(1, -1, attr(left = 0, top = 0, right = 1080, bottom = 2400, visible = true)),
                node(
                    2, 1,
                    attr(
                        text = "跳过", clickable = true,
                        left = 500, top = 1100, right = 560, bottom = 1160,
                    ),
                ),
            )
        val result = SnapshotPickSupport.hitPicks(snap(nodes), 0.502, 0.505)
        assertEquals("near", result.kind)
        assertTrue(result.picks.isNotEmpty(), "落空必须给近邻候选（点偏了的常见场景）")
        assertEquals("跳过", result.picks.first().text)
    }

    @Test
    fun emptySnapshotReturnsSafeEmptyResult() {
        val result = SnapshotPickSupport.hitPicks(snap(emptyList()), 0.5, 0.5)
        assertTrue(result.picks.isEmpty())
        assertEquals(0, result.screenW)
    }

    @Test
    fun outOfRangeCoordinatesAreCoerced() {
        val nodes =
            listOf(
                node(1, -1, attr()),
                node(
                    2, 1,
                    attr(text = "跳过", left = 0, top = 0, right = 200, bottom = 100),
                ),
            )
        // relX/relY 越界（<0 收敛到 0）——左上角 (0,0) 命中跳过钮本体
        val result = SnapshotPickSupport.hitPicks(snap(nodes), -3.0, -5.0)
        assertEquals("point", result.kind)
        assertTrue(result.picks.isNotEmpty())
        assertEquals("跳过", result.picks.first().text)
    }

    @Test
    fun picksAreCappedAtSix() {
        // 六层嵌套同位置节点——候选链被 MAX_PICKS 截断
        var nodes = listOf(node(1, -1, attr()))
        for (i in 2..10) {
            nodes += node(i, i - 1, attr(text = "层$i", left = 400, top = 1000, right = 600, bottom = 1200))
        }
        val result = SnapshotPickSupport.hitPicks(snap(nodes), 0.45, 0.48)
        assertTrue(result.picks.size <= SnapshotPickSupport.MAX_PICKS)
    }

    @Test
    fun shapeWithoutVidAncestorHasNoAnchor() {
        val nodes =
            listOf(
                node(1, -1, attr(name = "android.widget.FrameLayout")),
                node(
                    2, 1,
                    attr(
                        name = "android.widget.ImageView", clickable = true,
                        left = 100, top = 100, right = 140, bottom = 140,
                    ),
                ),
            )
        val result = SnapshotPickSupport.hitPicks(snap(nodes), 0.11, 0.05)
        val shape = result.picks.first { it.mode == "shape" }
        assertNull(shape.anchorVid)
        assertTrue(shape.shapeSelector!!.endsWith("[visibleToUser=true]"), shape.shapeSelector)
    }
}
