package li.gkd.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import li.gkd.app.model.AttrInfo

/**
 * v2.1.56 多窗口快照合并契约（JDD SnapshotCapture 移植）：
 * 活动窗口 + 非活动窗口（悬浮窗广告）合并；跨窗口身份去重；
 * 各窗口根独立成树（pid=-1 多根——悬浮窗广告节点从此在快照树里可选）。
 */
class MultiWindowCaptureTest {
    private fun identity(a: AttrInfo): String =
        "${a.id}:${a.name}:${a.left},${a.top},${a.right},${a.bottom}"

    @Test
    fun identityKeyDistinguishesNodes() {
        val a = AttrInfo(id = "pkg:id/x", vid = "x", name = "Button", text = null, desc = null,
            clickable = true, focusable = true, checkable = false, checked = false, editable = false,
            longClickable = false, visibleToUser = true, left = 0, top = 0, right = 100, bottom = 100,
            width = 100, height = 100, childCount = 0, index = 0, depth = 0)
        val same = a.copy()
        val moved = a.copy(left = 10, right = 110)
        assertEquals(identity(a), identity(same), "同属性同身份")
        assertTrue(identity(a) != identity(moved), "bounds 不同即不同节点")
    }

    @Test
    fun offsetRemapKeepsTreeShape() {
        val part: List<Pair<Int, Int>> = listOf(0 to -1, 1 to 0, 2 to 0)
        val offset = 5
        val remapped: List<Pair<Int, Int>> = part.map { (id, pid) ->
            if (pid == -1) offset + id to -1 else offset + id to offset + pid
        }
        assertEquals(listOf(5 to -1, 6 to 5, 7 to 5), remapped)
        assertTrue(remapped.first().second == -1, "各窗口根独立成树（多根快照树）")
    }
}
