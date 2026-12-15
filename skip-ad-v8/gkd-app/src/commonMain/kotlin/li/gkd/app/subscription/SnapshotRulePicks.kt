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
 *
 * ═══ v2.1.40 图标候选（第三类 · 用户实锤「图标/无字按钮中没有我广告里
 * 对应的图标」）═══
 * 病灶：只挑「有 text 或 desc」的节点——广告关闭钮的自绘形态（云马校园
 * 开屏左下角圆形 ✕：无文字、无 contentDescription、无 vid 的情况都有）在
 * 文字面挑选里被直接丢弃，用户在快照选点列表里**根本看不到那个图标**，
 * 「图标/无字按钮」分类成了空转。本轮新增第三类候选 iconOnly：
 * · 无 text 无 desc（两条文字面全空——这才是「图标」的判定）；
 * · clickable=true（图标本体可点；不可点的小节点是装饰/指示器，推给用户
 *   只会建出永不命中或点了没反应的规则）；
 * · 尺寸闸 [ICON_MIN_PX, ICON_MAX_PX]：≤256px 排除大容器（点容器=打开
 *   广告），≥32px 排除小装饰点（1080p 设备上图标钮通常 80~180px）；
 * · childCount ≤ 4（图标 View 无子或极少子；带一堆子节点的是列表项）；
 * · 同 (vid) 去重；无 vid 按 (name,宽,高) 去重（类名+尺寸相同的图标
 *   视为同一形态，避免刷屏）；
 * · 文字/描述候选排前（主形态），图标候选殿后（面积升序）——limit 不变。
 * H5 侧 iconOnly 节点带 vid 时走「图标控件钮」表单档（[vid=…]），无 vid
 * 提示转源码模式（[name=类名][clickable=true] 按钮形态兜底）。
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
        /** v2.1.40：图标候选（无 text/desc、clickable、小尺寸——第三类）。 */
        val iconOnly: Boolean = false,
        /** v2.1.40：控件简名（viewIdResourceName 去包名前缀——iconOnly 时
         * 供 H5 生成 [vid=…]；文字候选也顺带输出，快照树浏览复用）。 */
        val vid: String? = null,
        /** v2.1.40：类名末段（android.widget.ImageView → ImageView）。 */
        val name: String? = null,
    )

    /** 文字长度上限（超过的是正文/标题，不是按钮）。 */
    private const val MAX_TEXT_LEN = 24

    /** 输出条数上限（H5 一次可扫读的量）。 */
    private const val DEFAULT_LIMIT = 60

    /* ── v2.1.40 图标候选形态闸（px）── */
    /** 图标钮最小边：小于此的是装饰点/指示器。 */
    const val ICON_MIN_PX = 32

    /** 图标钮最大边：大于此的是容器/卡片（点它=打开广告，绝不能推）。 */
    const val ICON_MAX_PX = 256

    /** 图标钮子节点上限：超过的是列表项/复合卡片。 */
    const val ICON_MAX_CHILDREN = 4

    /** 快照节点树 → 去重后的可点选文字清单（文字/描述候选在前，图标候选殿后）。 */
    fun picksOf(nodes: List<NodeInfo>, limit: Int = DEFAULT_LIMIT): List<Pick> {
        val byText = LinkedHashMap<String, Pick>()
        /* v2.1.40 图标候选独立桶：去重键与文字桶不同维度（vid 或 name+尺寸），
         * 输出时殿后拼接——文字按钮是主形态（跳过/关闭文案钮占绝对多数），
         * 图标钮是兜底形态，混排会让「跳过」淹没在图标堆里。 */
        val byIcon = LinkedHashMap<String, Pick>()
        for (n in nodes) {
            val a = n.attr
            if (!a.visibleToUser || !a.hasArea) continue
            val text = (a.text ?: "").trim()
            val desc = (a.desc ?: "").trim()
            val vid = a.vid?.takeIf { it.isNotBlank() }
            val name = a.name?.substringAfterLast('.')?.takeIf { it.isNotBlank() }
            val t: String
            val fromDesc: Boolean
            if (text.isNotEmpty()) {
                t = text
                fromDesc = false
            } else if (desc.isNotEmpty()) {
                t = desc
                fromDesc = true
            } else {
                /* v2.1.40 第三类：无 text 无 desc 的图标候选。
                 * 形态闸五连（clickable / 边长 / 子数 / 标识面）全部内联——不满足即
                 * 静默跳过（绝大多数节点是布局容器，iconOnly 候选必须小而准，
                 * 宁缺毋滥——推一个误钮用户就不再信任这个清单）。
                 * 标识面闸：vid 与 name 至少一个非空——无 vid 无类名的极端自绘
                 * 节点无任何稳定标识（建不出任何属性规则），不推（测试契约：
                 * iconCandidateShapeGatesReject…）。 */
                if (!a.clickable) continue
                val w = a.width
                val h = a.height
                if (w < ICON_MIN_PX || h < ICON_MIN_PX) continue
                if (w > ICON_MAX_PX || h > ICON_MAX_PX) continue
                if (a.childCount > ICON_MAX_CHILDREN) continue
                if (vid == null && (name == null || name.isBlank())) continue
                val dedupKey = vid ?: "$name@${w}x$h"
                val iconPick = Pick(
                    text = "",
                    fromDesc = false,
                    clickable = true,
                    width = w,
                    height = h,
                    iconOnly = true,
                    vid = vid,
                    name = name,
                )
                val prevIcon = byIcon[dedupKey]
                if (prevIcon == null || w.toLong() * h < prevIcon.width.toLong() * prevIcon.height) {
                    byIcon[dedupKey] = iconPick
                }
                continue
            }
            if (t.length > MAX_TEXT_LEN) continue
            val area = a.width.toLong() * a.height
            val pick = Pick(t, fromDesc, a.clickable, a.width, a.height, false, vid, name)
            val prev = byText[t]
            if (prev == null) {
                byText[t] = pick
            } else {
                // 同文字保留面积更小的实例（按钮本体优先于容器）
                if (area < prev.width.toLong() * prev.height) byText[t] = pick
            }
        }
        return (byText.values + byIcon.values)
            .sortedBy { it.width.toLong() * it.height }
            .take(limit)
    }
}
