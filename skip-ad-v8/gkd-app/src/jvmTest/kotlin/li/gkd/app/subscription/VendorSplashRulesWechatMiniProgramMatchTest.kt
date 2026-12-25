package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.matching.query.matchRuleSelectorsUsing
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * v10 微信小程序开屏规则合成节点匹配测试（#3636/#3637 修复回归防线）。
 *
 * 实测病灶：v9 的「跳过/关闭广告」档把 OR 变体写进 matches 数组，而本引擎
 * matches 是 AND（全部命中、最后一个是点击目标）——真实跳过钮通常只有 text
 * 或只有 desc，导致本地 v9 规则静默失配（#3637 日志：AppBrandUI00 上 515 轮
 * 评估仅 667/777 上游规则触发，本地 v9 零动作）。v10 改为 anyMatches 后，
 * 本测试用合成节点树 + 真实选择器编译/匹配链逐档验证：
 * · text-only「跳过」/ desc-only「跳过」/「跳过 3s」→ 规则①均命中；
 * · 正文长句含「跳过」（length>=10）→ 长度闸拦截不命中；
 * · text-only / desc-only「关闭广告」「跳过广告」→ 规则②命中；
 * · 裸「关闭」文本/描述 → 红线不命中（胶囊钮保护）；
 * · 激励视频关闭档同理（text-only / desc-only）。
 */
class VendorSplashRulesWechatMiniProgramMatchTest {
    private class N(
        val name: String = "View",
        val attrs: Map<String, Any?> = emptyMap(),
        children: List<N> = emptyList(),
    ) {
        var parent: N? = null
        val children: List<N> = children.onEach { it.parent = this }

        fun attr(name: String): Any? =
            when (name) {
                "parent" -> parent
                "childCount" -> children.size
                "index" -> parent?.children?.indexOf(this) ?: 0
                else -> attrs[name]
            }
    }

    private class Adapter(private val root: N) : NodeAdapter<N>() {
        override fun getAttr(target: Any, name: String): Any? = (target as N).attr(name)

        override fun getInvoke(target: Any, name: String, args: List<Any>): Any? =
            when (name) {
                "getChild" -> (target as N).children.getOrNull(args.first() as Int)
                else -> null
            }

        override fun getName(node: N): String? = node.name

        override fun getChildCount(node: N): Int = node.children.size

        override fun getChild(node: N, index: Int): N? = node.children.getOrNull(index)

        override fun getParent(node: N): N? = node.parent

        override fun getNodeKey(node: N): Any = node

        override fun getDescendants(node: N): Sequence<N> {
            val visited = mutableSetOf<N>(node)
            val stack = node.children.toMutableList().asReversed()
            return sequence {
                while (stack.isNotEmpty()) {
                    val top = stack.removeAt(stack.lastIndex)
                    if (!visited.add(top)) continue
                    yield(top)
                    top.children.asReversed().forEach { stack.add(it) }
                }
            }
        }
    }

    private fun compile(selector: String): Selector =
        when (val result = Selector.compile(selector)) {
            is SelectorCompileResult.Success -> result.value
            is SelectorCompileResult.Failure ->
                error("选择器编译失败: $selector\n${result.error.message}")
        }

    private fun matchRule(rule: RawSubscription.RawRuleProps, root: N): N? =
        matchRuleSelectorsUsing(
            matchRoot = false,
            anyMatches = rule.anyMatches.orEmpty().map(::compile),
            matches = rule.matches.orEmpty().map(::compile),
            excludeMatches = rule.excludeMatches.orEmpty().map(::compile),
            excludeAllMatches = rule.excludeAllMatches.orEmpty().map(::compile),
            node = root,
            root = { root },
            query = { target, selector, _, _ -> Adapter(root).querySelector(target, selector) },
            explain = null,
        )

    private val miniApp: RawSubscription.RawApp =
        VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V10_JSON5)!!

    private fun interstitialRule(key: Int): RawSubscription.RawRuleProps =
        miniApp.groups.first { it.name == "全屏广告-小程序插屏广告" }
            .rules.first { it.key == key }

    private fun rewardedRule(key: Int): RawSubscription.RawRuleProps =
        miniApp.groups.first { it.name == "全屏广告-小程序激励视频" }
            .rules.first { it.key == key }

    private fun leaf(
        name: String = "TextView",
        text: String? = null,
        desc: String? = null,
        visible: Boolean = true,
        clickable: Boolean = true,
    ): N = N(
        name = name,
        attrs = mapOf(
            "text" to text,
            "desc" to desc,
            "visibleToUser" to visible,
            "clickable" to clickable,
            "width" to 120,
            "height" to 60,
        ),
    )

    private fun tree(vararg children: N): N = N(name = "FrameLayout", children = children.toList())

    @Test
    fun v10InterstitialSkipMatchesTextDescAndVidVariantsWithoutAndGate() {
        val skip = interstitialRule(0)
        assertTrue(skip.matches.isNullOrEmpty(), "跳过档 OR 变体必须全部在 anyMatches")
        assertTrue(skip.anyMatches.orEmpty().size >= 3, "至少 text/desc/vid skip 三档")

        // 真实微信跳过钮常见形态：只有 text，desc=null（v9 AND 语义在此静默失配）
        val textOnly = tree(leaf(text = "跳过", desc = null))
        assertNotNull(matchRule(skip, textOnly), "text-only「跳过」必须命中")

        // desc-only 跳过钮
        val descOnly = tree(leaf(name = "View", text = null, desc = "跳过"))
        assertNotNull(matchRule(skip, descOnly), "desc-only「跳过」必须命中")

        // 跳过 3s / 跳过广告（长度<10）
        assertNotNull(matchRule(skip, tree(leaf(text = "跳过 3s"))), "「跳过 3s」必须命中")
        assertNotNull(matchRule(skip, tree(leaf(text = "跳过广告"))), "「跳过广告」必须命中")

        // 长度闸：正文长句含跳过不命中
        assertNull(
            matchRule(skip, tree(leaf(text = "点击这里可以跳过全部内容"))),
            "长度 >=10 的正文不得被跳过档误吃",
        )

        // vid skip 控件面
        val vidSkip = N(
            name = "ImageView",
            attrs = mapOf(
                "text" to null,
                "desc" to null,
                "vid" to "tt_splash_skip_btn",
                "visibleToUser" to true,
                "clickable" to true,
            ),
        )
        assertNotNull(matchRule(skip, tree(vidSkip)), "vid*skip 控件面必须命中")
    }

    @Test
    fun v10InterstitialCloseAdMatchesTextOrDescOnlyAndKeepsCapsuleRedLine() {
        val close = interstitialRule(1)
        assertTrue(close.matches.isNullOrEmpty(), "关闭广告档 OR 变体必须全部在 anyMatches")
        assertNotNull(matchRule(close, tree(leaf(text = "关闭广告", desc = null))), "text-only 关闭广告")
        assertNotNull(matchRule(close, tree(leaf(name = "View", text = null, desc = "关闭广告"))), "desc-only 关闭广告")
        assertNotNull(matchRule(close, tree(leaf(text = "跳过广告", desc = null))), "text-only 跳过广告")
        assertNotNull(matchRule(close, tree(leaf(name = "View", text = null, desc = "关闭此广告"))), "desc-only 关闭此广告")

        // 胶囊红线：裸「关闭」绝不命中
        assertNull(matchRule(close, tree(leaf(text = "关闭", desc = null))), "裸「关闭」文本必须不命中")
        assertNull(matchRule(close, tree(leaf(name = "View", text = null, desc = "关闭"))), "裸「关闭」描述必须不命中")
    }

    @Test
    fun v10RewardedCloseMatchesTextOrDescOnly() {
        val close = rewardedRule(0)
        assertTrue(close.matches.isNullOrEmpty(), "激励视频关闭档 OR 变体必须全部在 anyMatches")
        assertNotNull(matchRule(close, tree(leaf(text = "关闭广告", desc = null))), "text-only 关闭广告")
        assertNotNull(matchRule(close, tree(leaf(name = "View", text = null, desc = "跳过广告"))), "desc-only 跳过广告")
        assertNull(matchRule(close, tree(leaf(text = "关闭", desc = null))), "裸「关闭」必须不命中")
        assertEquals(2, close.anyMatches.orEmpty().size, "text/desc 两分支")
    }
}
