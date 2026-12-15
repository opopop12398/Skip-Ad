package li.gkd.app.snapshot

import li.gkd.app.model.NodeInfo

/**
 * v2.1.40 快照节点树 → H5 JSON 渲染（快照树浏览 · GKD 快照模块 H5 化）。
 *
 * GKD 上游快照页有整棵节点树检查器（快照详情页按深度缩进列出全部节点、
 * 逐节点显示属性）；本项目把它引入为「快照选点 → 浏览整棵树」折叠区的
 * 数据源——用户在 picks 清单（文字/描述/图标三区）里找不到目标按钮时，
 * 展开树逐层翻找（GKD 模块能力），点选任意节点建规则（三档预填与 picks
 * 同源：有 text → 文字档 / 有 desc → 描述档 / 有 vid → 图标控件档）。
 *
 * 树重建：NodeInfo.id/pid 父子链（快照捕获时已编号，根节点 pid 恒 0）。
 * 形态闸（防 H5 渲染超大树掉帧——快照普遍 200~800 节点）：
 * · 深度 ≤4 / 每层子节点 ≤12（超出显示「…还有 N 个」截断标记）；
 * · 总量 ≤200；
 * · 只输出可见节点（visibleToUser——不可见节点对建规则无用）。
 * 纯函数无 IO：jvmTest 可测（与 SnapshotRulePicks 同纪律）。
 */
object SnapshotTreeRender {
    private const val MAX_DEPTH = 4
    private const val MAX_CHILDREN = 12
    private const val MAX_TOTAL = 200

    /** nodes（快照全量）→ 树形 JSON 附加进 sb（"tree":[...] 的中段）。 */
    fun appendNodes(sb: StringBuilder, nodes: List<NodeInfo>) {
        val byPid = nodes.groupBy { it.pid }
        val roots = nodes.filter { it.pid == 0 }
        val effective = if (roots.isNotEmpty()) roots else nodes.filter { n -> byPid.keys.none { it == n.id } && nodes.none { it.id == n.pid } }
        val emitted = Counter()
        var first = true
        for (r in effective) {
            if (!emitNode(sb, r, byPid, 0, first, emitted)) break
            first = false
        }
    }

    /** 单节点递归输出；返回 false = 总量闸触发（停止追加）。 */
    private fun emitNode(
        sb: StringBuilder,
        n: NodeInfo,
        byPid: Map<Int, List<NodeInfo>>,
        depth: Int,
        first: Boolean,
        emitted: Counter,
    ): Boolean {
        if (emitted.n >= MAX_TOTAL) return false
        emitted.n++
        if (!first) sb.append(',')
        val a = n.attr
        sb.append("{\"nm\":").append(jsonStr(a.name?.substringAfterLast('.')))
        sb.append(",\"vid\":").append(jsonStr(a.vid))
        sb.append(",\"text\":").append(jsonStr(a.text))
        sb.append(",\"desc\":").append(jsonStr(a.desc))
        sb.append(",\"clk\":").append(a.clickable)
        sb.append(",\"w\":").append(a.width)
        sb.append(",\"h\":").append(a.height)
        sb.append(",\"kids\":[")
        if (depth < MAX_DEPTH) {
            val kids = (byPid[n.id] ?: emptyList()).filter { it.attr.visibleToUser }
            val shown = kids.take(MAX_CHILDREN)
            var kFirst = true
            for (k in shown) {
                if (!emitNode(sb, k, byPid, depth + 1, kFirst, emitted)) {
                    kFirst = false
                    break
                }
                kFirst = false
            }
            if (kids.size > MAX_CHILDREN) {
                if (!kFirst) sb.append(',')
                sb.append("{\"more\":").append(kids.size - MAX_CHILDREN).append('}')
            }
        }
        sb.append("]}")
        return emitted.n < MAX_TOTAL
    }
    /** JSON 字符串转义（自含——commonMain 不依赖 androidMain 的 WebUiState，
     * 保持纯函数可测性；语义与 WebUiState.jsonStr 逐字节一致）。 */
    private fun jsonStr(s: String?): String {
        if (s == null) return "\"\""
        val b = StringBuilder(s.length + 8)
        b.append('"')
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c == '\r' -> b.append("\\r")
                c == '\t' -> b.append("\\t")
                c.code < ' '.code -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
        }
        b.append('"')
        return b.toString()
    }

    /** 深度遍历计数器（KMP commonMain 无 intArrayOf——用轻量类跨平台）。 */
    private class Counter(var n: Int = 0)

}
