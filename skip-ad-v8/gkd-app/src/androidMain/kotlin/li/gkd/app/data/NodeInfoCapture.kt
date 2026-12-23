package li.gkd.app.data

import android.view.accessibility.AccessibilityNodeInfo
import kotlin.system.measureTimeMillis
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.matching.query.MAX_CHILD_SIZE
import li.gkd.app.model.NodeInfo
import li.gkd.app.resources.*
import li.gkd.app.util.ToastUtils

private data class TempNodeData(
    val node: AccessibilityNodeInfo,
    val parent: TempNodeData?,
    val index: Int,
    val depth: Int,
) {
    var id = 0
    val attr = node.toAttrInfo(index, depth)
    var children: List<TempNodeData> = emptyList()

    var idQfInit = false
    var idQf: Boolean? = null
        set(value) {
            field = value
            idQfInit = true
        }

    var textQfInit = false
    var textQf: Boolean? = null
        set(value) {
            field = value
            textQfInit = true
        }
}

private fun getChildren(node: AccessibilityNodeInfo) = sequence {
    repeat(node.childCount.coerceAtMost(MAX_CHILD_SIZE)) { i ->
        val child = node.getChild(i) ?: return@sequence
        yield(child)
    }
}

private const val MAX_KEEP_SIZE = 5000

// 先获取所有节点构建树结构, 然后再判断 idQf/textQf 如果存在一个能同时 idQf 和 textQf 的节点, 则认为 idQf 和 textQf 等价
fun captureNodeInfoList(root: AccessibilityNodeInfo?): List<NodeInfo> {
    if (root == null) {
        return emptyList()
    }
    val nodes = mutableListOf<TempNodeData>()
    val collectTime = measureTimeMillis {
        val stack = mutableListOf<TempNodeData>()
        var times = 0
        stack.add(TempNodeData(root, null, 0, 0))
        while (stack.isNotEmpty()) {
            times++
            val node = stack.removeAt(stack.lastIndex)
            node.id = times - 1
            val children =
                getChildren(node.node)
                    .mapIndexed { i, child ->
                        TempNodeData(
                            child,
                            node,
                            i,
                            node.depth + 1,
                        )
                    }
                    .toList()
            node.children = children
            nodes.add(node)
            repeat(children.size) { i ->
                stack.add(children[children.size - i - 1])
            }
            if (times > MAX_KEEP_SIZE) {
                // https://github.com/gkd-kit/gkd/issues/28
                ToastUtils.show(Res.string.snapshot_nodes_truncated.getSync(MAX_KEEP_SIZE))
                LogUtils.w(
                    Res.string.snapshot_too_many_nodes.getSync(),
                    root.packageName,
                    currentTopActivity.activityId,
                )
                break
            }
        }
    }
    val qfTime = measureTimeMillis {
        val idQfCache = mutableMapOf<String, List<AccessibilityNodeInfo>>()
        val textQfCache = mutableMapOf<String, List<AccessibilityNodeInfo>>()
        var idTextQf = false
        fun updateQf(n: TempNodeData) {
            val id = n.attr.id
            val text = n.attr.text
            if (!n.idQfInit && !id.isNullOrEmpty()) {
                n.idQf =
                    (idQfCache[id] ?: root.findAccessibilityNodeInfosByViewId(id))
                        .apply {
                            idQfCache[id] = this
                        }
                        .any { t -> t == n.node }
            }

            if (!n.textQfInit && !text.isNullOrEmpty()) {
                n.textQf =
                    (textQfCache[text] ?: root.findAccessibilityNodeInfosByText(text))
                        .apply {
                            textQfCache[text] = this
                        }
                        .any { t -> t == n.node }
            }

            if (n.idQf == true && n.textQf == true) {
                idTextQf = true
            }

            if (!n.idQfInit && n.idQf != null) {
                n.parent?.children?.forEach { c ->
                    c.idQf = n.idQf
                    if (idTextQf) {
                        c.textQf = n.textQf
                    }
                }
                if (n.idQf == true) {
                    var p = n.parent
                    while (p != null && !p.idQfInit) {
                        p.idQf = n.idQf
                        if (idTextQf) {
                            p.textQf = n.textQf
                        }
                        p = p.parent
                        p?.children?.forEach { bro ->
                            bro.idQf = n.idQf
                            if (idTextQf) {
                                bro.textQf = n.textQf
                            }
                        }
                    }
                } else {
                    val tempStack = mutableListOf(n)
                    while (tempStack.isNotEmpty()) {
                        val top = tempStack.removeAt(tempStack.lastIndex)
                        top.idQf = n.idQf
                        if (idTextQf) {
                            top.textQf = n.textQf
                        }
                        repeat(top.children.size) { i ->
                            tempStack.add(top.children[top.children.size - i - 1])
                        }
                    }
                }
            }

            if (!n.textQfInit && n.textQf != null) {
                n.parent?.children?.forEach { c ->
                    c.textQf = n.textQf
                    if (idTextQf) {
                        c.idQf = n.idQf
                    }
                }
                if (n.textQf == true) {
                    var p = n.parent
                    while (p != null && !p.textQfInit) {
                        p.textQf = n.textQf
                        if (idTextQf) {
                            p.idQf = n.idQf
                        }
                        p = p.parent
                        p?.children?.forEach { bro ->
                            bro.textQf = n.textQf
                            if (idTextQf) {
                                bro.idQf = bro.idQf
                            }
                        }
                    }
                } else {
                    val tempStack = mutableListOf(n)
                    while (tempStack.isNotEmpty()) {
                        val top = tempStack.removeAt(tempStack.lastIndex)
                        top.textQf = n.textQf
                        if (idTextQf) {
                            top.idQf = n.idQf
                        }
                        repeat(top.children.size) { i ->
                            tempStack.add(top.children[top.children.size - i - 1])
                        }
                    }
                }
            }

            n.idQfInit = true
            n.textQfInit = true
        }
        for (i in (nodes.size - 1) downTo 0) {
            val n = nodes[i]
            if (n.children.isEmpty()) {
                updateQf(n)
            }
        }
        for (i in (nodes.size - 1) downTo 0) {
            val n = nodes[i]
            if (n.children.isNotEmpty()) {
                updateQf(n)
            }
        }
    }

    LogUtils.i(
        currentTopActivity,
        "快照节点数量:${nodes.size}, 总耗时:${collectTime + qfTime}ms",
        "收集节点耗时:${collectTime}ms, 收集 fastQuery 耗时:${qfTime}ms",
    )

    return nodes.map { n ->
        NodeInfo(
            id = n.id,
            pid = n.parent?.id ?: -1,
            idQf = n.idQf,
            textQf = n.textQf,
            attr = n.attr,
        )
    }
}

/* ═══ v2.1.56 JDD（GkdBrain）快照优化移植：多窗口节点合并 ═══
 * 病灶：旧采集只取 rootInActiveWindow 单窗口——独立悬浮窗广告
 * （AccessibilityWindowInfo 独立窗口，非活动窗口子树）完全不在快照里
 * （拍屏看得到、节点树里没有——「识别不到」的一类根因，JDD 增强版
 * 快照的存在理由）；WebView 巨树吃光全局 5000 配额挤掉其它位置节点
 * 的问题由每窗口独立预算缓解。
 * 实现（复用 captureNodeInfoList 完整管线——qf 双通道计算原样保留）：
 * · service.windows 枚举非活动窗口根，逐窗口独立采集（各 5000 预算）；
 * · 跨窗口身份去重（packageName+bounds 身份键——JDD seen 同义）；
 * · id/pid 偏移拼接（第二棵树的根 pid=-1 独立成树——快照树支持多根，
 *   pid=-1 即根，SnapshotNodeTree 已兼容多根列表）。 */
fun captureMultiWindowNodeInfoList(
    activeRoot: AccessibilityNodeInfo,
    allWindows: List<android.view.accessibility.AccessibilityWindowInfo>?,
): List<NodeInfo>? {
    if (allWindows.isNullOrEmpty()) return null
    val extraRoots =
        allWindows.mapNotNull { w ->
            if (w.isActive) return@mapNotNull null
            try {
                w.root
            } catch (_: Throwable) {
                null
            }
        }
    if (extraRoots.isEmpty()) return null
    val active = captureNodeInfoList(activeRoot)
    val seen = HashSet<String>(active.size)
    fun identity(a: li.gkd.app.model.AttrInfo): String =
        "${a.id}:${a.name}:${a.left},${a.top},${a.right},${a.bottom}"
    active.forEach { seen.add(identity(it.attr)) }
    val merged = mutableListOf<NodeInfo>()
    merged += active
    var offset = active.size
    for (root in extraRoots) {
        val part = captureNodeInfoList(root)
        val deduped = mutableListOf<NodeInfo>()
        // 原下标 → 新 id 映射：去重会跳节点，pid 必须按映射换算，
        // 不能直接用去重前下标加偏移（否则父子链错位/孤儿）。
        val idMap = HashMap<Int, Int>(part.size)
        var localOffset = 0
        for ((index, n) in part.withIndex()) {
            if (!seen.add(identity(n.attr))) continue
            val newId = offset + localOffset
            idMap[index] = newId
            // 各窗口根独立成树（多根快照树）；父节点被去重时子节点独立成根。
            val newPid = if (n.pid == -1) -1 else (idMap[n.pid] ?: -1)
            deduped += n.copy(id = newId, pid = newPid)
            localOffset++
        }
        merged += deduped
        offset += localOffset
    }
    return merged
}
