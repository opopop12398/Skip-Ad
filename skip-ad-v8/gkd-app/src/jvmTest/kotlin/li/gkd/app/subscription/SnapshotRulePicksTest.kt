package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.model.AttrInfo
import li.gkd.app.model.NodeInfo

/**
 * v2.1.5 快照选点纯函数测试（用户指令「参考GKD新增规则的功能怎么把它引入
 * 我们项目的模块」——GKD 快照建规则路线的 H5 落地核心）。
 *
 * 契约（SnapshotRulePicks）：
 *   · 只收可见且有面积、有文字（text 优先 desc 兜底）且 1~24 字的节点；
 *   · 同文字去重保留面积最小实例（按钮本体优先于大容器）；
 *   · 按面积升序（小而准的排前面）；
 *   · 条数上限 60。
 *
 * v2.1.40 图标候选契约（用户实锤「图标/无字按钮中没有我广告里对应的图标」）：
 *   · 无 text 无 desc + clickable + 边长 32~256px + 子节点 ≤4 → iconOnly 候选；
 *   · 带 vid 输出（H5 生成 [vid=…]）；无 vid 按 name+尺寸去重；
 *   · 文字/描述候选排前，图标候选殿后；不可点/超尺寸/多子/无标识一律不推。
 */
class SnapshotRulePicksTest {
    private fun attr(
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = false,
        w: Int = 100,
        h: Int = 40,
        visible: Boolean = true,
        vid: String? = null,
        name: String = "android.view.TextView",
        childCount: Int = 0,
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
        left = 0,
        top = 0,
        right = w,
        bottom = h,
        width = w,
        height = h,
        childCount = childCount,
        index = 0,
        depth = 3,
    )

    private fun node(a: AttrInfo) = NodeInfo(id = 1, pid = 0, idQf = null, textQf = null, attr = a)

    @Test
    fun picksVisibleTextNodesAscendingByArea() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(text = "大容器", w = 1000, h = 800)),
                    node(attr(text = "跳过", clickable = true, w = 80, h = 40)),
                    node(attr(text = "允许", clickable = true, w = 120, h = 60)),
                ),
            )
        assertEquals(listOf("跳过", "允许", "大容器"), picks.map { it.text }, "面积升序")
        assertTrue(picks.first().clickable)
    }

    @Test
    fun dedupesSameTextKeepingSmallestInstance() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(text = "跳过", w = 500, h = 400)),
                    node(attr(text = "跳过", clickable = true, w = 90, h = 45)),
                ),
            )
        assertEquals(1, picks.size)
        assertTrue(picks[0].clickable, "保留面积最小实例（按钮本体）")
    }

    @Test
    fun filtersInvisibleBlankAndOverlongText() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(text = "不可见", visible = false)),
                    node(attr(text = "  ")),
                    node(attr(desc = "")),
                    node(attr(text = "这是一段超长的正文标题文字超过二十四个字符限制会被过滤掉")),
                    node(attr(desc = "内容描述兜底")),
                ),
            )
        assertEquals(listOf("内容描述兜底"), picks.map { it.text })
        assertTrue(picks[0].fromDesc, "text 空时用 desc（fromDesc=true）")
    }

    @Test
    fun capsOutputAtLimit() {
        val nodes = (1..200).map { node(attr(text = "按钮$it", w = 50 + it, h = 40)) }
        assertEquals(60, SnapshotRulePicks.picksOf(nodes).size, "输出上限 60")
    }

    /* ═══ v2.1.40 图标候选（第三类）契约测试 ═══ */

    @Test
    fun iconCandidateEmittedWithVidAndSortedAfterText() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(text = "跳过", clickable = true, w = 80, h = 40)),
                    /* 云马校园左下角圆形 ✕ 形态：无文字无描述、可点、96×96、
                     * vid=iv_close、ImageView 类。 */
                    node(attr(clickable = true, w = 96, h = 96, vid = "iv_close", name = "android.widget.ImageView")),
                ),
            )
        assertEquals(2, picks.size)
        assertTrue(picks[0].text == "跳过" && !picks[0].iconOnly, "文字候选排前")
        val icon = picks[1]
        assertTrue(icon.iconOnly, "无文字无描述 → iconOnly")
        assertEquals("iv_close", icon.vid, "vid 透传（H5 生成 [vid=…]）")
        assertEquals("ImageView", icon.name, "类名末段透传")
        assertTrue(icon.clickable)
        assertEquals("", icon.text, "iconOnly 的 text 为空")
    }

    @Test
    fun iconCandidateWithoutVidDedupesByNameAndSize() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(clickable = true, w = 120, h = 120, vid = null, name = "android.widget.ImageView")),
                    /* 同类名同尺寸（另一实例，无 vid）→ 去重为一条 */
                    node(attr(clickable = true, w = 120, h = 120, vid = null, name = "android.widget.ImageView")),
                    /* 同类名不同尺寸 → 两条（不同形态） */
                    node(attr(clickable = true, w = 64, h = 64, vid = null, name = "android.widget.ImageView")),
                ),
            )
        assertEquals(2, picks.size, "同 name+尺寸去重，不同尺寸保留")
        assertNull(picks[0].vid)
        assertTrue(picks.all { it.iconOnly })
    }

    @Test
    fun iconCandidateShapeGatesRejectNonClickableTooSmallTooBigManyChildren() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    /* 不可点（装饰指示器） */
                    node(attr(clickable = false, w = 96, h = 96, vid = "iv_close")),
                    /* 太小（<32px 装饰点） */
                    node(attr(clickable = true, w = 24, h = 24, vid = "dot")),
                    /* 太大（容器级——点它=打开广告，绝不能推） */
                    node(attr(clickable = true, w = 400, h = 700, vid = "card")),
                    /* 子节点过多（列表项） */
                    node(attr(clickable = true, w = 96, h = 96, vid = "row", childCount = 9)),
                    /* 无 vid 无 name 的极端自绘：无任何稳定标识 */
                    node(attr(clickable = true, w = 96, h = 96, vid = null, name = "")),
                    /* 不可见 */
                    node(attr(clickable = true, w = 96, h = 96, vid = "gone", visible = false)),
                ),
            )
        assertEquals(0, picks.size, "形态闸四连全部拦截：宁缺毋滥")
    }

    @Test
    fun sameVidDedupesAcrossSizesKeepingSmallest() {
        val picks =
            SnapshotRulePicks.picksOf(
                listOf(
                    node(attr(clickable = true, w = 160, h = 160, vid = "iv_close")),
                    node(attr(clickable = true, w = 88, h = 88, vid = "iv_close")),
                ),
            )
        assertEquals(1, picks.size, "同 vid 去重（无论尺寸）")
        assertEquals(88, picks[0].width, "保留面积最小实例")
    }
}
