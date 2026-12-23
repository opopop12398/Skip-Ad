package li.gkd.app.learning

import li.gkd.app.model.AttrInfo
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.NodeInfo
import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * 快照学习规则工厂（v2.1.57 自定义规则新链路核心）。
 *
 * 职责：把「快照画面上的一次点选」翻译成可直接执行的 GKD 自定义规则：
 * · pick —— 命中点选坐标的候选节点（小而稳定的控件优先，纯容器殿后）；
 * · draft —— 生成规则草稿：目标选择器（多层唯一性收敛）+ 页面标识（上下文
 *   选择器）+ 分类猜测 + 动作建议 + 延迟/次数默认值；
 * · anchor —— 为草稿补选页面标识（弹窗/页面内独有、独立于操作目标的控件）；
 * · verify —— 把生成的选择器对着静态快照树求值，要求唯一命中目标节点。
 *
 * 所有求值都走 gkd-selector 引擎本尊（与线上执行同一套匹配语义，含几何
 * 属性 left/top/width/height——实时适配器 A11yQueryContext 同面），
 * 「所见即所测」：快照里唯一命中，线上才会唯一命中。
 */
object SnapshotLearningFactory {
    /* ───────── 常量（与 H5 编辑器共用的语义档位） ───────── */

    /** 分类档位（编辑器 chips 顺序；同时决定 matchTime 默认值）。 */
    val SKIP_TYPES = listOf("开屏广告", "弹窗广告", "应用内广告")

    /** 小控件判据（屏幕宽 42% / 高 18% 以内——广告关闭钮/跳过钮的常见尺寸带）。 */
    private const val SMALL_W_RATIO = 0.42
    private const val SMALL_H_RATIO = 0.18

    /** 文本/描述可用长度带。 */
    private const val TEXT_MIN = 1
    private const val TEXT_MAX = 200

    /* ───────── 分类猜测（弹窗文案正则 + 广告标识线索） ───────── */

    private val promptRules =
        listOf(
            "应用内广告" to Regex("发现新版本|有新版本|版本更新|更新提示|立即更新|立即升级|检查到更新"),
            "应用内广告" to Regex("去评价|去评分|给个好评|满意度调查|邀请您评价"),
            "应用内广告" to Regex("完善身份|补充身份|完善个人信息|完善资料|立即认证"),
            "弹窗广告" to Regex("公告|重要通知|开启通知|消息提醒|通知权限"),
            "应用内广告" to Regex("促销|限时优惠|限时折扣|限时活动|新人专享|新人礼包|领取优惠券|福利来袭"),
            "弹窗广告" to Regex("青少年模式|未成年人模式"),
            "弹窗广告" to Regex("权限申请|申请权限|权限说明"),
            "弹窗广告" to Regex("开启定位|获取位置"),
        )
    private val adIdRegex =
        Regex("(?i)(?:^|_)(?:ad|ads|advert|splash|interstitial|promotion)(?:_|$)|splashad|adcontainer|adlayout")
    private val adClues =
        listOf("扭一扭", "摇一摇", "点击或上滑", "第三方应用", "跳过广告", "滑动查看详情", "广告剩余", "Shake")
    private val skipLabelRegex = Regex("跳过|skip|关闭广告|我知道了|以后再说|暂不|不感兴趣")

    /* ═══════════════ 公开结果类型 ═══════════════ */

    /** 点选/生成失败（H5 直接把 message 展示给用户）。 */
    data class Failure(val message: String)

    /** 生成成功的规则草稿。 */
    data class Draft(
        /** 目标节点 id（verify 用）。 */
        val targetId: Int,
        /** 状态行展示（如「已选：跳过」）。 */
        val label: String,
        /** 目标选择器（GKD 语法，含限定后缀）。 */
        val targetSelector: String,
        /** 页面标识（上下文选择器；区域规则必填，其余可为 null）。
         * var：定格层补选/清除标识就地改写（v2.1.61）。 */
        var evidence: String?,
        /** 生成策略：vid / auto / region。 */
        val strategy: String,
        /** 区域规则：选点偏移（相对坐标万分比 1..99999；null = 点节点中心）。 */
        val point: Pair<Int, Int>?,
        /** 区域规则标记（生成组时挂 position + 每次只执行一次）。 */
        val isRegion: Boolean,
        /** 分类猜测（编辑器可改）。 */
        val skipType: String,
        /** 动作建议：click / clickCenter（click 要求目标本身可点）。 */
        val action: String,
        /** 目标节点文字（预填备注用）。 */
        val targetText: String?,
        /** 目标节点矩形（l,t,r,b——H5 高亮框数据源）。 */
        val rect: IntArray,
    )

    sealed interface DraftResult {
        data class Ok(val draft: Draft) : DraftResult

        data class Err(val failure: Failure) : DraftResult
    }

    /** anchor 结果：页面标识选择器。 */
    sealed interface AnchorResult {
        data class Ok(val selector: String, val label: String) : AnchorResult

        data class Err(val failure: Failure) : AnchorResult
    }

    /* ═══════════════ 节点判定（点选优先级） ═══════════════ */

    private fun NodeInfo.textValue(): String? =
        attr.text?.trim()?.takeIf { it.isNotBlank() && it.length in TEXT_MIN..TEXT_MAX }
    private fun NodeInfo.descValue(): String? =
        attr.desc?.trim()?.takeIf { it.isNotBlank() && it.length in TEXT_MIN..TEXT_MAX }
    private fun NodeInfo.vidValue(): String? =
        attr.vid?.trim()?.takeIf { it.length in 3..200 && !it.all(Char::isDigit) && !it.contains("0_resource_name") }

    private fun NodeInfo.usable(): Boolean = attr.visibleToUser && !attr.editable && attr.hasArea

    private fun NodeInfo.isSmall(w: Int, h: Int): Boolean =
        attr.width <= w * SMALL_W_RATIO && attr.height <= h * SMALL_H_RATIO

    private fun NodeInfo.isStable(): Boolean = vidValue() != null || textValue() != null || descValue() != null

    fun nodeLabel(n: NodeInfo): String = n.textValue() ?: n.descValue() ?: n.vidValue() ?: n.attr.name ?: "控件"

    /** 选择器字面量转义（文字含引号/反斜杠时不破坏语法）。 */
    private fun literal(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * 命中点选坐标的节点：包含该点的可用节点里，
     * 小而稳定 > 小 > 其余；同级取面积小 / 层级深。
     */
    fun pick(snapshot: ComplexSnapshot, x: Int, y: Int): NodeInfo? {
        val w = snapshot.screenWidth
        val h = snapshot.screenHeight
        if (w <= 0 || h <= 0 || x !in 0 until w || y !in 0 until h) return null
        fun contains(n: NodeInfo) = x >= n.attr.left && x < n.attr.right && y >= n.attr.top && y < n.attr.bottom
        // 编辑框不参与（点到输入框一律视为误点）。
        if (snapshot.nodes.any { it.attr.editable && contains(it) }) return null
        val hits = snapshot.nodes.filter { it.usable() && contains(it) }
        return hits.minWithOrNull(
            compareBy<NodeInfo> {
                when {
                    it.isSmall(w, h) && it.isStable() -> 0
                    it.isSmall(w, h) -> 1
                    else -> 2
                }
            }.thenBy { it.attr.width.toLong() * it.attr.height }.thenByDescending { it.attr.depth },
        )
    }

    /* ═══════════════ 页面标识（弹窗/广告证据） ═══════════════ */

    /** 最近 dialog/popup/bottom_sheet 面板（内联弹窗共享宿主窗口时收窄核对范围）。 */
    private fun panelNodes(snapshot: ComplexSnapshot, target: NodeInfo): List<NodeInfo> {
        val byId = snapshot.nodes.associateBy { it.id }
        fun ancestors(n: NodeInfo) = generateSequence(n) { byId[it.pid] }.take(32)
        val panel = ancestors(target).drop(1).firstOrNull { n ->
            val name = (n.attr.vid ?: "") + " " + (n.attr.name ?: "")
            name.contains("dialog", true) || name.contains("popup", true) || name.contains("bottom_sheet", true)
        } ?: return snapshot.nodes
        return snapshot.nodes.filter { n -> ancestors(n).any { it.id == panel.id } }
    }

    private fun attrValue(n: NodeInfo, key: String): String? =
        when (key) {
            "text" -> n.attr.text?.trim()
            "desc" -> n.attr.desc?.trim()
            "vid" -> n.attr.vid?.trim()
            else -> null
        }

    private fun countUsableWithValue(snapshot: ComplexSnapshot, key: String, value: String): Int =
        snapshot.nodes.count { it.usable() && attrValue(it, key) == value }

    /** 广告标识线索：独立「广告」文字 / 广告位 vid / 摇一摇文案。second = 是否开屏场景。 */
    private fun adEvidence(snapshot: ComplexSnapshot, panel: List<NodeInfo>, excludingId: Int): Pair<String, Boolean>? {
        val visible = panel.filter { it.id != excludingId && it.usable() }
        for (n in visible) {
            for (key in listOf("text", "desc")) {
                val value = (if (key == "text") n.textValue() else n.descValue()) ?: continue
                if (value == "广告" && countUsableWithValue(snapshot, key, value) == 1) {
                    return "[$key=\"广告\"][visibleToUser=true]" to (snapshot.activityId?.contains("splash", true) == true)
                }
            }
        }
        for (n in visible) {
            val vid = n.vidValue() ?: continue
            if (adIdRegex.containsMatchIn(vid) && countUsableWithValue(snapshot, "vid", vid) == 1) {
                return "[vid=\"${literal(vid)}\"][visibleToUser=true]" to
                    (vid.contains("splash", true) || snapshot.activityId?.contains("splash", true) == true)
            }
        }
        for (n in visible) {
            for (key in listOf("text", "desc")) {
                val value = (if (key == "text") n.textValue() else n.descValue()) ?: continue
                val clue = adClues.firstOrNull { it in value } ?: continue
                if (snapshot.nodes.count { it.usable() && (it.textValue()?.contains(clue) == true || it.descValue()?.contains(clue) == true) } == 1) {
                    return "[$key*=\"$clue\"][visibleToUser=true]" to true
                }
            }
        }
        return null
    }

    /** 分类猜测：弹窗文案正则 → 场景兜底（开屏页/广告证据 → 开屏；广告证据 → 应用内；默认弹窗）。 */
    private fun guessSkipType(snapshot: ComplexSnapshot, target: NodeInfo, panel: List<NodeInfo>, adIsSplash: Boolean?, hasAd: Boolean): String {
        val texts = (panel.filter { it.usable() } + listOf(target))
            .flatMap { n -> listOfNotNull(n.textValue(), n.descValue()) }
        for ((type, regex) in promptRules) {
            if (texts.any { regex.containsMatchIn(it) }) return type
        }
        val selfText = listOfNotNull(target.textValue(), target.descValue()).joinToString(" ")
        return when {
            skipLabelRegex.containsMatchIn(selfText) -> "开屏广告"
            snapshot.activityId?.contains("splash", true) == true || adIsSplash == true -> "开屏广告"
            hasAd -> "应用内广告"
            else -> "弹窗广告"
        }
    }

    /* ═══════════════ 唯一性求值（gkd-selector 本尊） ═══════════════ */

    /**
     * 静态快照树适配器（引擎 NodeAdapter 契约）。
     * 属性面与实时适配器 A11yQueryContext 对齐（含几何/结构属性），
     * 虚拟根（id=-1）聚合多根。
     */
    class SnapshotNodeMatcher(nodes: List<NodeInfo>) : NodeAdapter<NodeInfo>() {
        private companion object {
            const val ROOT_ID = -1
        }

        private val byId = HashMap<Int, NodeInfo>(nodes.size * 2)
        private val childrenOf = HashMap<Int, MutableList<NodeInfo>>()
        private val roots = mutableListOf<NodeInfo>()

        val virtualRoot: NodeInfo =
            NodeInfo(
                id = ROOT_ID,
                pid = ROOT_ID,
                idQf = null,
                textQf = null,
                attr = AttrInfo(
                    id = null, vid = null, name = "virtual-root", text = null, desc = null,
                    clickable = false, focusable = false, checkable = false, checked = null,
                    editable = false, longClickable = false, visibleToUser = true,
                    left = 0, top = 0, right = 0, bottom = 0, width = 0, height = 0,
                    childCount = 0, index = 0, depth = 0,
                ),
            )

        init {
            for (n in nodes) byId[n.id] = n
            for (n in nodes) {
                val parent = byId[n.pid]
                if (parent == null) roots.add(n) else childrenOf.getOrPut(parent.id) { mutableListOf() }.add(n)
            }
            childrenOf[ROOT_ID] = roots
        }

        override fun getAttr(target: Any, name: String): Any? {
            val n = target as? NodeInfo ?: return null
            val a = n.attr
            return when (name) {
                "name" -> a.name
                "id" -> a.id
                "vid" -> a.vid
                "text" -> a.text
                "desc" -> a.desc
                "clickable" -> a.clickable
                "focusable" -> a.focusable
                "checkable" -> a.checkable
                "checked" -> a.checked
                "editable" -> a.editable
                "longClickable" -> a.longClickable
                "visibleToUser" -> a.visibleToUser
                "left" -> a.left
                "top" -> a.top
                "right" -> a.right
                "bottom" -> a.bottom
                "width" -> a.width
                "height" -> a.height
                "index" -> a.index
                "depth" -> a.depth
                "childCount" -> a.childCount
                else -> null
            }
        }

        override fun getName(node: NodeInfo): String? = node.attr.name

        override fun getChildCount(node: NodeInfo): Int =
            if (node.id == ROOT_ID) roots.size else childrenOf[node.id]?.size ?: 0

        override fun getChild(node: NodeInfo, index: Int): NodeInfo? =
            if (node.id == ROOT_ID) roots.getOrNull(index) else childrenOf[node.id]?.getOrNull(index)

        override fun getParent(node: NodeInfo): NodeInfo? =
            if (node.id == ROOT_ID) null else byId[node.pid]?.takeIf { it.id != ROOT_ID }

        override fun getNodeKey(node: NodeInfo): Any = node.id

        fun forEach(visit: (NodeInfo) -> Unit) {
            val stack = ArrayDeque<NodeInfo>()
            stack.addLast(virtualRoot)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (node.id != ROOT_ID) visit(node)
                for (i in 0 until getChildCount(node)) getChild(node, i)?.let(stack::addLast)
            }
        }

        fun hitCount(selector: Selector): Pair<Int, NodeInfo?> {
            val options = MatchOptions(fastQuery = false)
            var count = 0
            var first: NodeInfo? = null
            forEach { node ->
                if (selector.match(node, this, options) != null) {
                    count++
                    if (first == null) first = node
                }
            }
            return count to first
        }
    }

    private fun compile(selector: String): Selector? =
        (Selector.compile(selector) as? SelectorCompileResult.Success)?.value

    /** 选择器是否唯一命中指定节点（对静态树求值）。 */
    fun isUniqueHit(matcher: SnapshotNodeMatcher, selector: String, nodeId: Int): Boolean {
        val compiled = compile(selector) ?: return false
        val (count, first) = matcher.hitCount(compiled)
        return count == 1 && first?.id == nodeId
    }

    /* ═══════════════ 草稿生成（核心入口） ═══════════════ */

    /**
     * 快照画面上一次点选 → 规则草稿。
     * 策略收敛（对静态树逐一求值，直到唯一）：
     * ① 稳定 vid 独占 → [vid="…"]；
     * ② 自动面（vid/文字/描述）→ 组合选择器；
     * ③ 限定后缀（[clickable][depth] · 祖先锚 << [vid] · [index]）逐项追加；
     * ④ 仍不唯一 → 区域规则（精确几何 + 选点偏移）。
     */
    fun draft(snapshot: ComplexSnapshot, x: Int, y: Int): DraftResult {
        val target = pick(snapshot, x, y)
            ?: return DraftResult.Err(Failure("这里没有可选的控件，请点按钮或图标所在的位置"))
        val w = snapshot.screenWidth
        val h = snapshot.screenHeight
        val small = target.isSmall(w, h)
        val panel = panelNodes(snapshot, target)
        val ad = adEvidence(snapshot, panel, target.id)
        val skipType = guessSkipType(snapshot, target, panel, ad?.second, ad != null)
        val label = nodeLabel(target)
        val action = if (target.attr.clickable) "click" else "clickCenter"
        val text = if (small) target.textValue() else null
        val desc = if (small) target.descValue() else null
        val vid = target.vidValue()

        fun ok(selector: String, strategy: String, point: Pair<Int, Int>?, regionAction: String? = null): DraftResult.Ok =
            DraftResult.Ok(
                Draft(
                    targetId = target.id, label = label, targetSelector = selector,
                    evidence = ad?.first, strategy = strategy, point = point, isRegion = strategy == "region",
                    skipType = skipType, action = regionAction ?: action,
                    targetText = text ?: desc ?: vid ?: label,
                    rect = intArrayOf(target.attr.left, target.attr.top, target.attr.right, target.attr.bottom),
                ),
            )

        // ① 稳定 vid 独占（文字不是通用跳过词——vid 语义比文字稳）。
        if (small && vid != null && countUsableWithValue(snapshot, "vid", vid) == 1 &&
            listOfNotNull(text, desc).none { skipLabelRegex.containsMatchIn(it) }
        ) {
            val selector = "[vid=\"${literal(vid)}\"][visibleToUser=true]"
            if (compile(selector) != null) return ok(selector, "vid", null)
        }

        // ② 自动面组合（vid > 文字 > 描述，仅小控件带文字/描述）。
        val autoBase = buildList {
            vid?.let { add("[vid=\"${literal(it)}\"]") }
            text?.let { add("[text=\"${literal(it)}\"]") }
            desc?.let { add("[desc=\"${literal(it)}\"]") }
        }.joinToString("")
        if (autoBase.isNotEmpty()) {
            val selector = autoBase + "[visibleToUser=true]"
            if (compile(selector) != null) {
                val matcher = SnapshotNodeMatcher(snapshot.nodes)
                if (isUniqueHit(matcher, selector, target.id)) return ok(selector, "auto", null)
                // ③ 限定后缀逐项追加（编译失败/仍不唯一则试下一项）。
                val parent = snapshot.nodes.find { it.id == target.pid }
                val parentVid = parent?.vidValue()?.let { literal(it) }
                val qualifiers = buildList {
                    add("[clickable=${target.attr.clickable}]")
                    add("[depth=${target.attr.depth}]")
                    if (parentVid != null) add(" << [vid=\"$parentVid\"]")
                    add("[index=${target.attr.index}]")
                }
                var suffix = ""
                for (q in qualifiers) {
                    suffix += q
                    val qualified = selector + suffix
                    if (compile(qualified) != null && isUniqueHit(matcher, qualified, target.id)) {
                        return ok(qualified, "auto", null)
                    }
                }
            }
        }

        // ④ 区域规则：精确几何锚定 + 选点偏移（点击框内指定位置而非中心）。
        val a = target.attr
        if (!a.hasArea) {
            return DraftResult.Err(Failure("选中的控件没有可见区域，请另选目标或重拍"))
        }
        val name = a.name ?: "View"
        val regionSelector = buildString {
            append("[name=\"${literal(name)}\"][visibleToUser=true]")
            vid?.let { append("[vid=\"${literal(it)}\"]") }
            append("[left=${a.left}][top=${a.top}]")
            append("[width=${a.width}][height=${a.height}]")
            append("[childCount=${a.childCount}][index=${a.index}]")
        }
        fun fraction(v: Int, start: Int, size: Int) = ((v - start) * 100000L / size).toInt().coerceIn(1, 99999)
        val point = if (small) null else fraction(x, a.left, a.width) to fraction(y, a.top, a.height)
        return ok(regionSelector, "region", point, regionAction = "clickCenter")
    }

    /**
     * 补选页面标识：点一个弹窗/页面内独有、且独立于操作目标的控件，
     * 作为规则的上下文条件（防止同一按钮出现在别的页面被误点）。
     */
    fun anchor(snapshot: ComplexSnapshot, x: Int, y: Int, targetId: Int): AnchorResult {
        val node = pick(snapshot, x, y)
            ?: return AnchorResult.Err(Failure("请选择弹窗或页面内可辨认的标题或标识"))
        if (node.id == targetId) {
            return AnchorResult.Err(Failure("标识须独立于操作目标，请另选标题或控件"))
        }
        val key = listOf("text", "desc", "vid").firstOrNull { key ->
            val value = attrValue(node, key)
            value != null && value.length in 2..60 &&
                value !in setOf("关闭", "确定", "取消", "返回", "首页", "搜索") &&
                !value.all(Char::isDigit) &&
                countUsableWithValue(snapshot, key, value) == 1
        } ?: return AnchorResult.Err(Failure("标识为空、太常见或有重复，请另选独有标题或控件"))
        val value = literal(attrValue(node, key)!!)
        return AnchorResult.Ok("[$key=\"$value\"][visibleToUser=true]", nodeLabel(node))
    }

    /**
     * 保存前的最终校验：目标唯一命中 + 页面标识在场。
     * 返回 null = 通过；否则为用户可读的失败原因。
     */
    fun verify(snapshot: ComplexSnapshot, draft: Draft): String? {
        val matcher = SnapshotNodeMatcher(snapshot.nodes)
        val target = compile(draft.targetSelector) ?: return "目标选择器无法编译，请重选"
        val (count, first) = matcher.hitCount(target)
        if (count != 1 || first?.id != draft.targetId) {
            return "规则没有唯一命中选定目标（命中 $count 个），请重选或补选页面标识"
        }
        if (draft.evidence != null) {
            val ev = compile(draft.evidence!!) ?: return "页面标识无法编译，请重新补选"
            val (evCount, _) = matcher.hitCount(ev)
            if (evCount < 1) return "页面标识在快照中不存在，请重新补选"
        }
        return null
    }
}
