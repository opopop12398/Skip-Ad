package li.gkd.app.subscription

import li.gkd.app.model.NodeInfo

/**
 * v2.1.5 从屏幕快照挑按钮文字（GKD 快照建规则路线的纯函数核心）。
 *
 * 用户指令（2026-12-04）：「自定义规则……参考GKD新增规则的功能怎么把它引入
 * 我们项目的模块」。GKD 的新增规则主路线 = 快照选点：用户在广告页按音量键
 * 拍下无障碍快照 → 打开快照 → 点选目标节点（如「跳过」按钮）→ 生成选择器
 * 入本地订阅。本对象把「快照节点树 → 可点选的文字清单」这一步做成纯函数
 * （无 IO，jvmTest 可测）；桥层用它产出 H5 节点选择表，用户点一下文字即
 * 预填规则表单（selector = [text="…"]，与 GKD 生成的形态一致）。
 *
 * 挑选规则（与 GKD 节点检查器的可点面同口径，做减法）：
 * · 可见（visibleToUser）且有面积（hasArea）的节点；
 * · 有文字（text，text 空则 desc）且 1~24 字——按钮/标签形态；
 * · 同文字去重（保留面积最小的实例——按钮本体优先于其大容器）；
 * · 按面积升序输出（小而准的排前面——「跳过」按钮通常是小节点）。
 */
object SnapshotRulePicks {
    /** 单条可点选文字。 */
    data class Pick(
        /** 按钮文字（text 优先，desc 兜底——与 GKD 选择器 text=/desc= 对应）。 */
        val text: String,
        /** 文字来源 desc（true=该节点 text 为空、用的是 contentDescription）。 */
        val fromDesc: Boolean,
        /** 节点是否可点击（GKD 检查器同款属性——辅助用户判断）。 */
        val clickable: Boolean,
        /** 节点宽（px——辅助判断「这是按钮还是整页容器」）。 */
        val width: Int,
        /** 节点高（px）。 */
        val height: Int,
    )

    /** 文字长度上限（超过的是正文/标题，不是按钮）。 */
    private const val MAX_TEXT_LEN = 24

    /** 输出条数上限（H5 一次可扫读的量）。 */
    private const val DEFAULT_LIMIT = 60

    /** 快照节点树 → 去重后的可点选文字清单（面积升序）。 */
    fun picksOf(nodes: List<NodeInfo>, limit: Int = DEFAULT_LIMIT): List<Pick> {
        val byText = LinkedHashMap<String, Pick>()
        for (n in nodes) {
            val a = n.attr
            if (!a.visibleToUser || !a.hasArea) continue
            val text = (a.text ?: "").trim()
            val desc = (a.desc ?: "").trim()
            val t: String
            val fromDesc: Boolean
            if (text.isNotEmpty()) {
                t = text
                fromDesc = false
            } else if (desc.isNotEmpty()) {
                t = desc
                fromDesc = true
            } else {
                continue
            }
            if (t.length > MAX_TEXT_LEN) continue
            val area = a.width.toLong() * a.height
            val pick = Pick(t, fromDesc, a.clickable, a.width, a.height)
            val prev = byText[t]
            if (prev == null) {
                byText[t] = pick
            } else {
                // 同文字保留面积更小的实例（按钮本体优先于容器）
                if (area < prev.width.toLong() * prev.height) byText[t] = pick
            }
        }
        return byText.values
            .sortedBy { it.width.toLong() * it.height }
            .take(limit)
    }
}
