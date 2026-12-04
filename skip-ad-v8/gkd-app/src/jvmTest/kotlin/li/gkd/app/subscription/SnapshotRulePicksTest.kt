package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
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
 */
class SnapshotRulePicksTest {
    private fun attr(
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = false,
        w: Int = 100,
        h: Int = 40,
        visible: Boolean = true,
    ) = AttrInfo(
        id = null,
        vid = null,
        name = "android.view.TextView",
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
        childCount = 0,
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
}
