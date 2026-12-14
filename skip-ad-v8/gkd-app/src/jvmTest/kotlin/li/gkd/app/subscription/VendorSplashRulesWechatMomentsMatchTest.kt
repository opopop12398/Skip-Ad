package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import li.gkd.app.model.ScreenSize
import li.gkd.app.rule.AppRule
import li.gkd.app.rule.ResolvedAppGroup
import li.gkd.app.rule.RuleRuntime
import li.gkd.db.SubsItem
import li.gkd.db.SubscriptionIds
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * v6 微信朋友圈规则定向匹配测试（#2302 误触治理的「针对性测试」——
 * 用户指令「扫描那个最新的朋友圈反馈，优化那个问题」）。
 *
 * 用合成节点树 + 真实选择器编译链（Selector.compile → querySelector）+
 * 真实活动门控链（AppRule.matchActivity）逐缺陷验证：
 * · #2302 误触主源复现：上游 anyMatches 变体(b)「头像结构」树（普通好友
 *   动态同构）——上游选择器命中（误触实锤复现）而 v6 坐标规则不命中
 *   （收紧一：只认隐藏广告标记）；
 * · 真广告卡（图标式标签 = 不可见 [text="广告"] 孙节点）v6 坐标规则仍命中
 *   （覆盖保留）+ 坐标数学（0.9223×width / 0.5×height）；
 * · 可见「广告」文本卡走文字面（上游原样回归）；
 * · ⑤返回键活动门控三态：小程序 AppBrandUI00/内嵌网页 WebViewUI 放行
 *   （真广告落地页），聊天页 LauncherUI 拒绝（上游 activityIds:[] 会劫持
 *   ——对照实验钉死），朋友圈页拒绝（上游 excludeActivityIds 语义保留）；
 * · 图标式结构钮（①单击）规则 2 上游原样回归；
 * · ②关闭菜单链 anyMatches 回归。
 *
 * 验证边界（§三十二.3）：合成树证明选择器匹配/坐标数学/活动门控语义，
 * 证明不了真机微信的实际节点形态——#2302 设备（Xiaomi 2410DPN6CC）的
 * 实机验证依赖 v6 推送后的用户回访（代理指标：wechat_moments_governed
 * 日志 + 朋友圈组命中/误触记录）。
 */
class VendorSplashRulesWechatMomentsMatchTest {
    /** 合成节点（属性表驱动——与豆瓣匹配测试同构）。 */
    private class N(
        val name: String = "View",
        val attrs: Map<String, Any?> = emptyMap(),
        children: List<N> = emptyList(),
    ) {
        var parent: N? = null
        val children: List<N> =
            children.onEach { it.parent = this }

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

        /** 上游 667 规则使用 getChild(n) 属性函数（规则 1/2 的结构链）——
         *  与引擎真实语义同构：TestNodeAdapter/MatchQueryRecordingTest 同款。 */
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

    /** 子树搜索语义（引擎同款）：querySelector 遍历后代逐个作为锚点尝试完整选择器。 */
    private fun match(selector: String, root: N): N? = Adapter(root).querySelector(root, compile(selector))

    /** 从 APPS_JSON5 取微信组（经标准校验链——与设备同构）。 */
    private val wechatApp: RawSubscription.RawApp =
        VendorSplashRules.parseApp(VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") })!! // v7 起微信双条目（朋友圈 + 小程序广告）——按组名锚定朋友圈条目

    private val momentsGroup: RawSubscription.RawAppGroup = wechatApp.groups.single()

    private fun rule(key: Int): RawSubscription.RawAppRule = momentsGroup.rules.single { it.key == key }

    private fun ruleSelector(key: Int): String = rule(key).matches!!.single()

    /** #2302 误触主源复现树：上游 anyMatches 变体(b)「头像结构」——普通好友
     *  动态同构（头像 desc + 名字文本 + 隐藏子节点），**不含**任何「广告」文本。
     *  上游坐标规则在此树上命中（= 盲坐标点击普通动态 = 误触实锤），
     *  v6 收紧后必须不命中。结构链（上游选择器逐段）：
     *  card > [header(0), T(1=末子)] ；T >5 A；A 子0 desc="张三的头像"；
     *  A >2 L；L(childCount=2)[L0 孙0 text="张三"][L1 不可见]。 */
    private fun normalPostAvatarStructureTree(): N {
        val l00 = N(name = "TextView", attrs = mapOf("text" to "张三", "visibleToUser" to true))
        val l0 =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(l00),
            )
        val l1 =
            N(
                name = "View",
                attrs = mapOf("visibleToUser" to false, "text" to null, "clickable" to false),
            )
        val l =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(l0, l1),
            )
        val b = N(attrs = mapOf("visibleToUser" to true), children = listOf(l))
        val avatar = N(name = "ImageView", attrs = mapOf("desc" to "张三的头像", "visibleToUser" to true))
        val a =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(avatar, b),
            )
        // T >5 A：T → x1 → x2 → x3 → x4 → A（恰 5 层）
        var chain = a
        repeat(4) { chain = N(attrs = mapOf("visibleToUser" to true), children = listOf(chain)) }
        val t = N(name = "LinearLayout", attrs = mapOf("visibleToUser" to true), children = listOf(chain))
        val header =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(N(name = "TextView", attrs = mapOf("text" to "今天天气不错", "visibleToUser" to true))),
            )
        val card =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 400),
                children = listOf(header, t),
            )
        return N(name = "FrameLayout", attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2400), children = listOf(card))
    }

    /** 上游 667 v655 坐标规则 anyMatches 变体(b) 原文（误触复现对照用）。 */
    private val upstreamVariantB =
        "[index=parent.childCount.minus(1)] >5 [getChild(0).desc\$=\"的头像\"] >2 " +
            "LinearLayout[childCount=2][getChild(0).getChild(0).text!=null][getChild(1).visibleToUser=false]"

    /** ① 误触主源闭环：普通好友动态树——上游变体(b) 命中（误触实锤复现）、
     *  v6 坐标规则不命中（收紧一生效）、文字面/结构面也不命中。 */
    @Test
    fun normalPostMatchesUpstreamVariantBButNeverV6CoordinateRule() {
        val root = normalPostAvatarStructureTree()

        // 对照实验：上游变体(b) 在普通动态树上命中（#2302 误触的机制实锤）
        val upstreamHit = match(upstreamVariantB, root)
        assertNotNull(upstreamHit, "上游变体(b) 必须命中普通动态树（误触机制复现——否则本树不构成回归证据）")

        // v6 收紧一：坐标规则只认隐藏广告标记——此树无任何「广告」文本，不命中
        assertNull(
            match(ruleSelector(1), root),
            "v6 坐标规则不得命中普通好友动态（#2302 修复本体——头像启发式出局）",
        )
        // 文字面（可见「广告」文本）不命中；结构面（可点图标钮）不命中
        assertNull(match(ruleSelector(0), root), "无可见广告文本，文字面不命中")
        assertNull(match(ruleSelector(2), root), "无可点图标钮，结构面不命中")
    }

    /** ② 真广告卡（图标式标签变体）：@LinearLayout 的孙节点是不可见
     *  [text="广告"]——v6 坐标规则命中（覆盖保留）+ 坐标数学上游原样。 */
    @Test
    fun hiddenAdLabelCardStillMatchesV6CoordinateRuleWithUpstreamPosition() {
        val hiddenLabel =
            N(
                name = "TextView",
                attrs = mapOf("text" to "广告", "visibleToUser" to false),
            )
        val middle =
            N(name = "RelativeLayout", attrs = mapOf("visibleToUser" to true), children = listOf(hiddenLabel))
        val headerRow =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 200),
                children = listOf(middle),
            )
        val card =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 400),
                children = listOf(headerRow),
            )
        val root =
            N(name = "FrameLayout", attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2400), children = listOf(card))

        val hit = match(ruleSelector(1), root)
        assertNotNull(hit, "隐藏广告标记卡必须命中 v6 坐标规则（真广告覆盖保留）")
        assertEquals("广告", (hit.children.single().children.single() as N).attr("text"), "命中链 = @LinearLayout >2 不可见[广告]")

        // 坐标数学上游原样：(0.9223, 0.5) 相对命中节点 bounds (0,0,1080,200)
        val point =
            rule(1).position!!.calc(
                RuleBounds(0, 0, 1080, 200),
                ScreenSize(1080, 2400),
            )
        assertEquals(996.08f, point.first, 0.01f, "left = 0.9223 × 1080 ≈ 996.08（上游校准原样）")
        assertEquals(100.0f, point.second, 0.01f, "top = 0.5 × 200 = 100（上游校准原样）")
    }

    /** ③ 可见「广告」文本卡走文字面（上游原样回归）——简体/繁体/Sponsored 三语。 */
    @Test
    fun visibleAdLabelCardMatchesTextRuleForAllThreeLanguages() {
        for (label in listOf("广告", "廣告", "Sponsored")) {
            val root =
                N(
                    name = "FrameLayout",
                    attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2400),
                    children =
                        listOf(
                            N(
                                name = "LinearLayout",
                                attrs = mapOf("clickable" to true, "visibleToUser" to true),
                                children =
                                    listOf(
                                        N(name = "TextView", attrs = mapOf("text" to label, "visibleToUser" to true)),
                                    ),
                            ),
                        ),
                )
            val hit = match(ruleSelector(0), root)
            assertNotNull(hit, "可见「$label」标签必须命中文字面（上游三语原样）")
            assertEquals(true, hit.attr("clickable"), "命中目标 = 可点的标签容器")
        }
    }

    /** ④ ⑤返回键活动门控三态（AppRule.matchActivity 真实链路）：
     *  小程序/内嵌网页（真广告落地页）放行；聊天页拒绝（上游 activityIds:[]
     *  会劫持——对照实验钉死）；朋友圈页拒绝（上游 exclude 语义保留）。 */
    @Test
    fun backRuleActivityGatingWhitelistsAdLandingPagesOnly() {
        val subscription =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = listOf(wechatApp),
            )
        val resolved =
            ResolvedAppGroup(
                momentsGroup,
                subscription,
                SubsItem(1, enable = true, order = 0),
                null,
                wechatApp,
                true,
            )
        val v6Back = AppRule(rule(100), resolved, null, RuleRuntime())

        // 放行：小程序落地页（前缀匹配覆盖 AppBrandUI00/01/… 序号克隆）与内嵌网页
        assertTrue(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.appbrand.ui.AppBrandUI00"),
            "小程序广告落地页（#2302 日志实锤形态）必须放行自动返回",
        )
        assertTrue(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.appbrand.ui.AppBrandUI"),
            "小程序基名放行",
        )
        assertTrue(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.webview.ui.tools.WebViewUI"),
            "内嵌网页广告落地页放行",
        )
        // 拒绝：聊天页（上游任意页劫持 = 误伤主诉）
        assertFalse(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"),
            "聊天页不得劫持返回键（v6 收紧三）",
        )
        // 拒绝：朋友圈页自身（上游 exclude 语义保留）
        assertFalse(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"),
            "朋友圈页自身不得触发返回键",
        )
        assertFalse(
            v6Back.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"),
            "朋友圈页（旧版）不得触发返回键",
        )
        // 拒绝：其他应用（应用组闸）
        assertFalse(
            v6Back.matchActivity("com.other.app", "com.other.app.Main"),
            "应用组只对微信生效",
        )

        // 对照实验：上游 ⑤ 规则（activityIds:[] 任意页）在聊天页放行 = 劫持实锤
        val upstream =
            RawSubscriptionParser.parse(
                """
                {
                  id: 667,
                  name: '上游667',
                  version: 655,
                  apps: [{
                    id: 'com.tencent.mm',
                    name: '微信',
                    groups: [{
                      key: 0,
                      name: '分段广告-朋友圈广告',
                      rules: [{
                        key: 100,
                        preKeys: [1],
                        name: '⑤误触后-按[返回键]',
                        action: 'back',
                        fastQuery: true,
                        matchRoot: true,
                        actionDelay: 50,
                        excludeActivityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI'],
                        activityIds: [],
                        matches: '[parent=null]',
                      }],
                    }],
                  }],
                }
                """.trimIndent(),
            )
        val upstreamApp = upstream.apps.single()
        val upstreamRule = upstreamApp.groups.single().rules.single()
        val upstreamResolved =
            ResolvedAppGroup(
                upstreamApp.groups.single(),
                upstream,
                SubsItem(667, enable = true, order = 0),
                null,
                upstreamApp,
                true,
            )
        val upstreamBack = AppRule(upstreamRule, upstreamResolved, null, RuleRuntime())
        assertTrue(
            upstreamBack.matchActivity("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"),
            "上游规则在聊天页放行（activityIds:[] 任意页）——误触机制实锤（对照实验）",
        )
        assertFalse(
            upstreamBack.matchActivity("com.tencent.mm", "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"),
            "上游 exclude 朋友圈页语义与本树一致（排除项生效）",
        )
    }

    /** ⑤ 图标式结构钮（①单击）规则 2 上游原样回归——头像行的第二个子节点
     *  是可点无文本小钮（真广告关闭入口变体）。 */
    @Test
    fun iconOnlyAdLabelStructuralRuleStillMatchesUpstreamSelector() {
        val iconButton =
            N(
                name = "LinearLayout",
                attrs =
                    mapOf(
                        "text" to null,
                        "clickable" to true,
                        "visibleToUser" to true,
                    ),
            )
        val two =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children =
                    listOf(
                        N(name = "TextView", attrs = mapOf("text" to "张三", "visibleToUser" to true)),
                        iconButton,
                    ),
            )
        val b = N(attrs = mapOf("visibleToUser" to true), children = listOf(two))
        val avatar = N(name = "ImageView", attrs = mapOf("desc" to "张三的头像", "visibleToUser" to true))
        val a =
            N(
                name = "LinearLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(avatar, b),
            )
        val root =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2400),
                children = listOf(a),
            )
        val hit = match(ruleSelector(2), root)
        assertNotNull(hit, "图标式结构钮必须命中 ①单击规则（上游原样）")
        assertEquals(true, hit.attr("clickable"))
        assertEquals(null, hit.attr("text"))
    }

    /** ⑥ ②关闭菜单链 anyMatches 回归——「关闭该广告」反馈菜单弹出后可点。 */
    @Test
    fun closeMenuChainStillMatchesUpstreamSelectors() {
        val root =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2400),
                children =
                    listOf(
                        N(
                            name = "LinearLayout",
                            attrs = mapOf("clickable" to true, "visibleToUser" to true),
                            children =
                                listOf(
                                    N(name = "TextView", attrs = mapOf("text" to "关闭该广告", "visibleToUser" to true)),
                                ),
                        ),
                    ),
            )
        val closeRule = rule(25)
        val anyMatches = closeRule.anyMatches!!
        assertTrue(anyMatches.size >= 4, "②关闭 anyMatches 四变体上游原样")
        val hit = match(anyMatches[1], root)
        assertNotNull(hit, "「关闭该广告」菜单项必须命中 ②关闭（anyMatches[1] 上游原样）")
        assertEquals(true, hit.attr("clickable"))
    }
}
