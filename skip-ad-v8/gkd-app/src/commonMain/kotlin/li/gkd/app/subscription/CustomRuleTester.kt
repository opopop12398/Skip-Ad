package li.gkd.app.subscription

import li.gkd.app.model.AttrInfo
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.NodeInfo
import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * v2.1.11 自定义规则「试一试」（#2156 实锤驱动：用户反馈「自定义规则保存后
 * 未生效，没有点击我需要点击的文字」——Redmi 设备 12-05 连改 4 次「以后再说」
 * 规则全部 not_matched/PrerequisitePending，全程无任何「为什么没命中」反馈）。
 *
 * ## 定位（GKD 快照页选择器测试的等价物）
 *
 * GKD 的建规则路线是「快照 → 对快照测选择器」——所见即所测。v2.1.6~v2.1.10
 * 的自定义规则只有「保存」，没有「测」：用户对着记忆敲文字，敲错一个全角
 * 空格/前置条件写了个屏幕上不存在的字，规则就静默空转，只能靠猜。本对象把
 * **最近一张快照**（音量下键拍屏，v2.1.6+ 既有通道）变成试金石：
 *
 * ```
 * H5 表单/源码的组 JSON5
 *   → CustomRules.parseAndClamp（同一 GKD 解析校验链）
 *   → 对快照节点树逐规则求值（Selector 编译 + NodeAdapter，引擎同 API）
 *   → 逐规则命中报告 + 病灶指认（前置锁死 / 文字找不到 / 命中）
 * ```
 *
 * ## 与引擎的语义对齐
 *
 * · 求值用 `querySingleSelector(rootOnlySelectors = true)`——与
 *   CustomRuleExecutionCheck（v2.1.7 执行链钉死）同一调用形态；
 * · fastQuery 恒 false（全树遍历）——快照是静态树，快路径无意义；
 *   生产侧 v2.1.11 起表单生成的组也改 fastQuery=false（见 crBuildGroupJson5），
 *   两边一致，杜绝「测试命中 / 运行漏配」的快路径分歧；
 * · 节点属性面 = AttrInfo 快照捕获子集（name/text/desc/vid/id/clickable/
 *   focusable/checkable/checked/editable/longClickable/visibleToUser）——
 *   覆盖表单与社区惯例选择器的全部属性来源。
 *
 * 规约（§三十二.2 延伸）：**「保存成功」≠「会命中」——规则类功能必须自带
 * 「对着真实画面验证」的闭环**；用户面永远先给「点一下就能验证」的路径。
 */
object CustomRuleTester {
    /** 快照虚拟根（多根树的合成父节点；id=-1 不与真实节点冲突）。 */
    private const val ROOT_ID = -1

    /* ───────── 快照节点树适配器（引擎 NodeAdapter 契约）───────── */

    internal class SnapshotNodeAdapter(
        nodes: List<NodeInfo>,
    ) : NodeAdapter<NodeInfo>() {
        private val byId = HashMap<Int, NodeInfo>(nodes.size * 2)
        private val childrenOf = HashMap<Int, MutableList<NodeInfo>>()
        private val roots = mutableListOf<NodeInfo>()

        /** 合成虚拟根：children = 快照树根集合。 */
        val virtualRoot: NodeInfo =
            NodeInfo(
                id = ROOT_ID,
                pid = ROOT_ID,
                idQf = null,
                textQf = null,
                attr =
                    AttrInfo(
                        id = null,
                        vid = null,
                        name = "virtual-root",
                        text = null,
                        desc = null,
                        clickable = false,
                        focusable = false,
                        checkable = false,
                        checked = null,
                        editable = false,
                        longClickable = false,
                        visibleToUser = true,
                        left = 0,
                        top = 0,
                        right = 0,
                        bottom = 0,
                        width = 0,
                        height = 0,
                        childCount = 0,
                        index = 0,
                        depth = 0,
                    ),
            )

        init {
            for (n in nodes) byId[n.id] = n
            for (n in nodes) {
                val parent = byId[n.pid]
                if (parent == null) {
                    roots.add(n)
                } else {
                    childrenOf.getOrPut(parent.id) { mutableListOf() }.add(n)
                }
            }
            childrenOf[ROOT_ID] = roots
        }

        override fun getAttr(
            target: Any,
            name: String,
        ): Any? {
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
                else -> null
            }
        }

        override fun getName(node: NodeInfo): String? = node.attr.name

        override fun getChildCount(node: NodeInfo): Int =
            if (node.id == ROOT_ID) roots.size else childrenOf[node.id]?.size ?: 0

        override fun getChild(
            node: NodeInfo,
            index: Int,
        ): NodeInfo? =
            if (node.id == ROOT_ID) {
                roots.getOrNull(index)
            } else {
                childrenOf[node.id]?.getOrNull(index)
            }

        override fun getParent(node: NodeInfo): NodeInfo? =
            if (node.id == ROOT_ID) null else byId[node.pid]?.takeIf { it.id != ROOT_ID }

        override fun getNodeKey(node: NodeInfo): Any = node.id
    }

    /* ───────── 求值（引擎同 API；首命中 + 全量计数）───────── */

    /** 单选择器求值结果（first = 首命中节点；count = 全树命中数）。 */
    data class SelectorHit(
        val first: NodeInfo?,
        val count: Int,
    )

    internal fun evaluateSelector(
        adapter: SnapshotNodeAdapter,
        selector: Selector,
    ): SelectorHit {
        val root = adapter.virtualRoot
        val options = MatchOptions(fastQuery = false)
        val first =
            li.gkd.app.matching.query.querySingleSelector(
                node = root,
                selector = selector,
                root = { root },
                adapter = adapter,
                options = options,
                rootOnlySelectors = true,
            )
        var count = 0
        forEachNode(root, adapter) { node ->
            if (selector.match(node, adapter, options) != null) count++
        }
        return SelectorHit(first, count)
    }

    private inline fun forEachNode(
        start: NodeInfo,
        adapter: SnapshotNodeAdapter,
        visit: (NodeInfo) -> Unit,
    ) {
        val stack = ArrayDeque<NodeInfo>()
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            visit(node)
            for (i in 0 until adapter.getChildCount(node)) {
                adapter.getChild(node, i)?.let(stack::addLast)
            }
        }
    }

    /* ───────── 入口：组 JSON5 → 对快照的逐规则报告 JSON ───────── */

    /** 单规则求值结果（内部中间结构）。 */
    private data class RuleResult(
        val key: Int,
        val name: String?,
        val action: String?,
        val preKeys: List<Int>?,
        val hit: Boolean,
        val count: Int,
        val first: NodeInfo?,
    )

    /**
     * 测试一个自定义规则组（H5 表单/源码 JSON5 原样），对快照逐规则求值。
     * 返回 H5 直读 JSON：{ok, snapshot:{appId,time}, rules:[...], advice}。
     */
    fun testGroupJson5(
        scope: String,
        appId: String,
        json5: String,
        snapshot: ComplexSnapshot,
    ): String {
        if (json5.isBlank()) {
            return """{"ok":false,"error":"规则内容为空——先在表单里填好再试"}"""
        }
        // 与保存同一校验链（选择器编译/JSON5 语法/组形态）——「试一试」拦住的错，
        // 保存时同样会被拦；语义零分歧。
        val parsed =
            try {
                CustomRules.parseAndClamp(
                    CustomRules.UpsertInput(scope = scope, appId = appId, groupKey = null, json5 = json5),
                    emptyList(),
                    null,
                )
            } catch (e: Exception) {
                return """{"ok":false,"error":${jsonStr("规则无效：" + (e.message ?: "解析失败"))}}"""
            }
        val group = parsed.second.global ?: parsed.second.app
        if (group == null) {
            return """{"ok":false,"error":"规则组解析失败（既非全局组也非应用组）"}"""
        }
        val rules = group.rules
        if (rules.isEmpty()) {
            return """{"ok":false,"error":"规则组里没有任何规则"}"""
        }

        val adapter = SnapshotNodeAdapter(snapshot.nodes)
        val results = mutableListOf<RuleResult>()
        for (r in rules) {
            var hit: NodeInfo? = null
            var count = 0
            for (sel in r.matches.orEmpty()) {
                val compiled =
                    when (val c = Selector.compile(sel)) {
                        is SelectorCompileResult.Success -> c.value
                        else -> null
                    } ?: continue
                val res = evaluateSelector(adapter, compiled)
                if (res.first != null && hit == null) hit = res.first
                count += res.count
            }
            results.add(
                RuleResult(
                    key = r.key ?: 0,
                    name = r.name,
                    action = r.action,
                    preKeys = r.preKeys,
                    hit = hit != null,
                    count = count,
                    first = hit,
                ),
            )
        }

        // 前置锁判定：主规则 preKeys 指向的前置规则全部命中才算解锁。
        fun preKeysSatisfied(r: RuleResult): Boolean =
            r.preKeys.orEmpty().all { pk -> results.any { it.key == pk && it.hit } }

        val sb = StringBuilder(320)
        sb.append("{\"ok\":true")
        sb.append(",\"snapshot\":{\"appId\":").append(jsonStr(snapshot.appId))
        sb.append(",\"time\":").append(if (snapshot.id > 1_000_000_000_000L) snapshot.id else 0L)
        sb.append("}")
        sb.append(",\"rules\":[")
        results.forEachIndexed { i, r ->
            if (i > 0) sb.append(',')
            sb.append("{\"key\":").append(r.key)
            sb.append(",\"name\":").append(jsonStr(r.name ?: ""))
            sb.append(",\"action\":").append(jsonStr(r.action ?: "click"))
            sb.append(",\"hit\":").append(r.hit)
            sb.append(",\"count\":").append(r.count)
            if (!r.preKeys.isNullOrEmpty()) {
                sb.append(",\"preKeys\":[").append(r.preKeys.joinToString(",")).append(']')
                if (r.hit && !preKeysSatisfied(r)) sb.append(",\"locked\":true")
            }
            val f = r.first
            if (f != null) {
                sb.append(",\"first\":{\"text\":").append(jsonStr(f.attr.text))
                sb.append(",\"desc\":").append(jsonStr(f.attr.desc))
                sb.append(",\"clickable\":").append(f.attr.clickable)
                sb.append(",\"visible\":").append(f.attr.visibleToUser)
                sb.append(",\"w\":").append(f.attr.width)
                sb.append(",\"h\":").append(f.attr.height)
                sb.append('}')
            }
            sb.append('}')
        }
        sb.append(']')

        // 病灶指认（按优先级：前置锁死 > 主规则未命中 > 命中）。
        val advice: String =
            when {
                results.any { it.hit && !it.preKeys.isNullOrEmpty() && !preKeysSatisfied(it) } -> {
                    "前置条件在这张快照里没出现——主规则被锁住，屏幕出现目标也不会点。" +
                        "把「前置文字」清空试试，或确认广告页上真的有这几个字。"
                }
                results.all { it.hit } -> {
                    "规则在这张快照画面上能命中——保存后，真实屏幕出现同样画面时引擎就会执行。"
                }
                else -> {
                    "目标文字在这张快照里找不到——检查错别字、全角/半角、多打的空格；" +
                        "或改勾选「包含匹配」；最稳的办法：去广告页按音量下键拍一张，从屏幕清单里直接选。"
                }
            }
        sb.append(",\"advice\":").append(jsonStr(advice))
        sb.append('}')
        return sb.toString()
    }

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
}
