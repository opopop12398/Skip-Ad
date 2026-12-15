package li.gkd.app.snapshot

import kotlin.test.Test
import kotlin.test.assertTrue
import li.gkd.app.model.AttrInfo
import li.gkd.app.model.NodeInfo

/**
 * v2.1.40 快照树渲染契约测试（GKD 快照模块 H5 化——树浏览数据源）。
 *
 * 契约（SnapshotTreeRender）：
 *   · 根 = pid==0 的节点；按 id/pid 重建父子链；
 *   · 深度 ≤4 / 每层子 ≤12（超出输出 {more:N} 截断标记）/ 总量 ≤200；
 *   · 输出合法 JSON 数组中段（"[{…},{…}]"）；不可见子节点跳过。
 */
class SnapshotTreeRenderTest {
    private fun attr(
        text: String? = null,
        vid: String? = null,
        clickable: Boolean = true,
        w: Int = 96,
        h: Int = 96,
        visible: Boolean = true,
        childCount: Int = 0,
    ) = AttrInfo(
        id = null, vid = vid, name = "android.widget.ImageView",
        text = text, desc = null, clickable = clickable, focusable = false,
        checkable = false, checked = null, editable = false, longClickable = false,
        visibleToUser = visible, left = 0, top = 0, right = w, bottom = h,
        width = w, height = h, childCount = childCount, index = 0, depth = 0,
    )

    private var seq = 0
    private fun tnode(pid: Int, a: AttrInfo): NodeInfo {
        seq++
        return NodeInfo(id = seq, pid = pid, idQf = null, textQf = null, attr = a)
    }

    @Test
    fun rendersRootAndChildrenAsJsonArraySegment() {
        seq = 0
        val root = tnode(0, attr(text = null, vid = null, w = 1080, h = 2400))
        val child = tnode(root.id, attr(vid = "iv_close", text = null))
        val grand = tnode(child.id, attr(text = "跳过", clickable = true, w = 80, h = 40))
        val sb = StringBuilder()
        SnapshotTreeRender.appendNodes(sb, listOf(root, child, grand))
        val json = sb.toString()
        assertTrue(json.startsWith("{\"nm\"") && json.endsWith("}"), "数组中段形态（appendNodes 只输出元素，外层 [] 由调用方拼装）：$json")
        assertTrue(json.contains("\"vid\":\"iv_close\""), "vid 透传")
        assertTrue(json.contains("\"text\":\"跳过\""), "text 透传")
        assertTrue(json.contains("\"kids\":["), "嵌套 kids 数组")
    }

    @Test
    fun capsChildrenWithMoreMarker() {
        seq = 0
        val root = tnode(0, attr(w = 1080, h = 2400))
        val kids = (1..15).map { tnode(root.id, attr(vid = "iv_$it", w = 60, h = 60)) }
        val sb = StringBuilder()
        SnapshotTreeRender.appendNodes(sb, listOf(root) + kids)
        val json = sb.toString()
        assertTrue(json.contains("\"more\":3"), "12 上限 + more 标记（15-12=3）")
    }

    @Test
    fun skipsInvisibleChildren() {
        seq = 0
        val root = tnode(0, attr(w = 1080, h = 2400))
        val vis = tnode(root.id, attr(vid = "iv_close"))
        val invis = tnode(root.id, attr(vid = "iv_gone", visible = false))
        val sb = StringBuilder()
        SnapshotTreeRender.appendNodes(sb, listOf(root, vis, invis))
        val json = sb.toString()
        assertTrue(!json.contains("iv_gone"), "不可见子节点不输出")
        assertTrue(json.contains("iv_close"))
    }
}
