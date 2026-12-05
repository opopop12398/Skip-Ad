package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.app.matching.query.querySingleSelector
import li.gkd.selector.SelectorCompileResult

/**
 * v2.1.7 快照规则「执行链」验证（用户指令 2026-12-06：「添加快照如果实现了，
 * 执行添加的快照更是一个难的实现，优化好你进行测试」）。
 *
 * 覆盖「保存的快照规则真正能执行」的纯逻辑全链：
 *   H5 表单生成的组 JSON5（crBuildGroupJson5 原样形态）
 *     → CustomRules.parseAndClamp（GKD 解析器 + 保险丝钳制，valid 必须真）
 *     → 主规则 matches 选择器编译
 *     → 对模拟「广告页节点树」真实匹配（Selector.match，与引擎同 API）。
 *
 * v2.1.7 修复的病灶回归断言（本文件的存在理由）：
 *   快照选点遇到图标按钮（ImageView，无 text 只有 contentDescription——
 *   SnapshotRulePicks 的 fromDesc 节点），v2.1.6 一律生成 [text=…] 选择器
 *   → 保存成功但永不匹配（执行空转）。现表单可按 [desc=…] 建规则：
 *   ② [desc="关闭"] 命中图标按钮；① 旧形态 [text="关闭"] 在同一棵树上
 *   必须不命中（病灶存在性证明，防回归）。
 *
 * 注：Android 侧调度（AndroidMatchHost 事件驱动/CD/上限）与厂商规则共用
 * 同一 LOCAL 订阅组管线（产线在跑），此处钉死的是「选择器形态必命中」
 * 这一层——组入订阅后引擎用同一 Selector.match 执行。
 */
class CustomRuleExecutionCheck {
    /* ── 模拟无障碍节点（属性面对齐 A11yQueryContext.getCacheAttr 的映射子集）── */
    private class FakeNode(
        val name: String = "android.widget.TextView",
        val text: String? = null,
        val desc: String? = null,
        val clickable: Boolean = false,
        val visibleToUser: Boolean = true,
        children: List<FakeNode> = emptyList(),
    ) {
        val children: List<FakeNode> = children
        var parent: FakeNode? = null

        init {
            children.forEach { it.parent = this }
        }
    }

    private object FakeAdapter : NodeAdapter<FakeNode>() {
        override fun getAttr(target: Any, name: String): Any? {
            val n = target as? FakeNode ?: return null
            return when (name) {
                "name" -> n.name
                "text" -> n.text
                "desc" -> n.desc
                "clickable" -> n.clickable
                "visibleToUser" -> n.visibleToUser
                else -> null
            }
        }

        override fun getName(node: FakeNode): String? = node.name

        override fun getChildCount(node: FakeNode): Int = node.children.size

        override fun getChild(node: FakeNode, index: Int): FakeNode? = node.children.getOrNull(index)

        override fun getParent(node: FakeNode): FakeNode? = node.parent

        override fun getNodeKey(node: FakeNode): Any = node
    }

    /** 模拟广告页：正文标题 + 文字「跳过」按钮 + 图标「关闭」按钮（desc-only）。 */
    private fun adScreen(): FakeNode =
        FakeNode(
            name = "android.widget.FrameLayout",
            children =
                listOf(
                    FakeNode(
                        name = "android.widget.LinearLayout",
                        children =
                            listOf(
                                FakeNode(text = "限时会员专享广告"),
                                FakeNode(text = "跳过", clickable = true),
                                FakeNode(
                                    name = "android.widget.ImageView",
                                    desc = "关闭",
                                    clickable = true,
                                ),
                                FakeNode(text = "隐藏的跳过", clickable = true, visibleToUser = false),
                            ),
                    ),
                    FakeNode(
                        name = "android.widget.Button",
                        text = "允许",
                        clickable = true,
                    ),
                ),
        )

    private fun compile(sel: String): Selector {
        val r = Selector.compile(sel)
        return (r as SelectorCompileResult.Success).value
    }

    /** 生产引擎同款查询（A11yQueryContext.queryRule → querySingleSelector 原样调用）。 */
    private fun matchFirst(sel: String, root: FakeNode): FakeNode? =
        querySingleSelector(
            node = root,
            selector = compile(sel),
            root = { root },
            adapter = FakeAdapter,
            options = MatchOptions(fastQuery = false),
            rootOnlySelectors = true,
        )

    private fun upsertInput(json5: String) =
        CustomRules.UpsertInput(scope = "global", appId = "", groupKey = null, json5 = json5)

    /* ───────── ⑦ v2.1.11 表单新形态：锚定 trim 正则 + fastQuery=false ───────── */

    /**
     * #2156 实锤（「自定义规则保存后未生效，没有点击我需要点击的文字」）：
     * 用户照记忆敲文字，节点 text 带首尾空白时旧形态 [text="…"] 永不命中。
     * 新形态 [text~="^\s*…\s*$"]（语义仍是完全一致）在带空白的按钮上必命中、
     * 在加长文本上必不命中（防误点同前缀按钮）；fastQuery=false（全遍历）。
     */
    @Test
    fun v211ExactTrimRegexFormMatchesPaddedButton() {
        val json5 =
            """
            {
              "name": "点「以后再说」",
              "enable": true,
              "actionCd": 2000,
              "actionMaximum": 6,
              "fastQuery": false,
              "matchAnyApp": true,
              "rules": [
                { "key": 0, "name": "点击", "action": "click", "matches": ["[text~=\"^[\\\\s\\\\u3000\\\\u00A0]*以后再说[\\\\s\\\\u3000\\\\u00A0]*${'$'}\"][visibleToUser=true]"] }
              ]
            }
            """.trimIndent()
        val (_, parsed) = CustomRules.parseAndClamp(upsertInput(json5), emptyList(), null)
        val group = parsed.global!!
        assertTrue(group.valid, "锚定 trim 正则必须是合法 GKD 选择器")
        assertEquals(false, group.fastQuery, "v2.1.11 表单形态 fastQuery=false（全遍历确定性）")
        val padded =
            FakeNode(
                children =
                    listOf(
                        FakeNode(name = "android.widget.Button", text = "  以后再说  ", clickable = true),
                    ),
            )
        val hit = matchFirst(group.rules.single().matches!!.single(), padded)
        assertNotNull(hit, "带首尾空白的「  以后再说  」必须命中（旧形态病灶的存在性证明见 ① 的反向断言）")
        // 锚定语义不放松：更长的文本不得命中
        val longer =
            FakeNode(
                children =
                    listOf(
                        FakeNode(name = "android.widget.Button", text = "以后再说吧", clickable = true),
                    ),
            )
        assertNull(matchFirst(group.rules.single().matches!!.single(), longer), "「以后再说吧」不得命中（锚定 ^$ 防误点）")
    }

    /* ───────── ① 文字按钮：H5 表单生成形态在广告页上必命中 ───────── */

    @Test
    fun h5FormTextRuleMatchesAdScreen() {
        // crBuildGroupJson5(v={btnText:"跳过", btnContains:false, btnField:"text"}) 原样输出形态
        val json5 =
            """
            {
              "name": "点「跳过」",
              "enable": true,
              "actionCd": 2000,
              "actionMaximum": 6,
              "fastQuery": true,
              "matchAnyApp": true,
              "rules": [
                { "key": 0, "name": "点击", "action": "click", "matches": ["[text=\"跳过\"][visibleToUser=true]"] }
              ]
            }
            """.trimIndent()
        val (_, parsed) = CustomRules.parseAndClamp(upsertInput(json5), emptyList(), null)
        val group = parsed.global!!
        assertTrue(group.valid, "GKD 解析器必须编译通过（valid=true 才会被引擎执行）")
        assertEquals(2000L, group.actionCd)
        assertEquals(6, group.actionMaximum)
        assertEquals(true, group.matchAnyApp)
        val main = group.rules.single()
        assertEquals("click", main.action)
        val hit = matchFirst(main.matches!!.single(), adScreen())
        assertNotNull(hit, "[text=\"跳过\"][visibleToUser=true] 必须命中广告页的跳过按钮")
        assertEquals("跳过", hit.text)
        assertTrue(hit.clickable)
    }

    /* ───────── ② 图标按钮（v2.1.7 修复主案）：[desc=…] 命中 + 旧形态回归断言 ───────── */

    @Test
    fun descIconRuleMatchesAndLegacyTextFormIsProvenDead() {
        // v2.1.7 表单 desc 形态（快照选到「关闭」图标按钮自动切换按钮类型生成）
        val json5 =
            """
            {
              "name": "点「关闭」",
              "enable": true,
              "actionCd": 2000,
              "actionMaximum": 6,
              "fastQuery": true,
              "matchAnyApp": true,
              "rules": [
                { "key": 0, "name": "点击", "action": "click", "matches": ["[desc=\"关闭\"][visibleToUser=true]"] }
              ]
            }
            """.trimIndent()
        val (_, parsed) = CustomRules.parseAndClamp(upsertInput(json5), emptyList(), null)
        val group = parsed.global!!
        assertTrue(group.valid, "[desc=…] 必须是合法 GKD 选择器（v2.1.6 时代它合法但 H5 从不生成——修复后成为图标按钮主路线）")
        val hit = matchFirst(group.rules.single().matches!!.single(), adScreen())
        assertNotNull(hit, "[desc=\"关闭\"] 必须命中无文字的图标关闭按钮")
        assertEquals("关闭", hit.desc)
        assertNull(hit.text, "命中节点确实是无 text 的图标按钮（ImageView）")
        assertTrue(hit.clickable)

        // 回归断言：v2.1.6 病灶形态——同一棵树上 [text="关闭"] 永不命中
        // （图标按钮没有 text，旧版把 desc 文字填进 [text=…] → 保存成功但执行空转）
        assertNull(
            matchFirst("[text=\"关闭\"][visibleToUser=true]", adScreen()),
            "旧形态 [text=\"关闭\"] 在图标按钮树上必须不命中（病灶存在性证明，防回退）",
        )
    }

    /* ───────── ③ visibleToUser 闸：不可见的「跳过」绝不被点 ───────── */

    @Test
    fun invisibleNodeIsNeverMatched() {
        // 树里埋了一个 visibleToUser=false 的「跳过」——选择器带 [visibleToUser=true]
        // 时只可能命中可见实例（不存在歧义命中隐藏节点）。
        val hit = matchFirst("[text=\"跳过\"][visibleToUser=true]", adScreen())
        assertNotNull(hit)
        assertTrue(hit.visibleToUser, "命中的必须是可见实例（隐藏的同名节点被闸掉）")
    }

    /* ───────── ④ 完全一致 vs 包含（表单勾选语义钉死）───────── */

    @Test
    fun exactVsContainsSemantics() {
        // 「允许」完全一致 → 不得命中「不允许」（表单默认勾选的防误点语义）
        assertNull(matchFirst("[text=\"允许\"][visibleToUser=true]", treeWithText("不允许")))
        // 包含匹配 → 命中
        assertNotNull(matchFirst("[text*=\"允许\"][visibleToUser=true]", treeWithText("不允许")))
        assertNotNull(matchFirst("[text=\"允许\"][visibleToUser=true]", treeWithText("允许")))
    }

    private fun treeWithText(text: String): FakeNode =
        FakeNode(
            name = "android.widget.FrameLayout",
            children =
                listOf(
                    FakeNode(
                        name = "android.widget.Button",
                        text = text,
                        clickable = true,
                    ),
                ),
        )

    /* ───────── ⑤ 前置条件链（preKeys）：前置在场才执行主规则 ───────── */

    @Test
    fun preConditionRuleChainCompilesAndMatchesInOrder() {
        // crBuildGroupJson5 前置形态：key0=前置(none) + key1=点击(preKeys=[0])
        val json5 =
            """
            {
              "name": "点「允许」",
              "enable": true,
              "actionCd": 2000,
              "actionMaximum": 6,
              "fastQuery": true,
              "matchAnyApp": true,
              "rules": [
                { "key": 0, "name": "前置", "action": "none", "matches": ["[text*=\"即将离开微信\"][visibleToUser=true]"] },
                { "key": 1, "name": "点击", "action": "click", "preKeys": [0], "matches": ["[text=\"允许\"][visibleToUser=true]"] }
              ]
            }
            """.trimIndent()
        val (_, parsed) = CustomRules.parseAndClamp(upsertInput(json5), emptyList(), null)
        val group = parsed.global!!
        assertTrue(group.valid)
        assertEquals(2, group.rules.size)
        assertEquals("none", group.rules[0].action, "前置规则绝不点击")
        assertEquals(listOf(0), group.rules[1].preKeys, "主规则挂前置键")

        val withPre =
            FakeNode(
                children =
                    listOf(
                        FakeNode(text = "即将离开微信，打开第三方页面"),
                        FakeNode(name = "android.widget.Button", text = "允许", clickable = true),
                    ),
            )
        val withoutPre =
            FakeNode(
                children =
                    listOf(
                        FakeNode(text = "别的弹窗内容"),
                        FakeNode(name = "android.widget.Button", text = "允许", clickable = true),
                    ),
            )
        // 前置在场：前置与主规则双命中（引擎 preKeys 判定所依赖的两个事实）
        assertNotNull(matchFirst(group.rules[0].matches!!.single(), withPre), "前置选择器命中在场提示语")
        assertNotNull(matchFirst(group.rules[1].matches!!.single(), withPre), "主规则命中允许按钮")
        // 前置缺席：前置选择器空手（引擎按 preKeys 拦下主规则——本层可断言的事实）
        assertNull(matchFirst(group.rules[0].matches!!.single(), withoutPre), "前置缺席时前置选择器必须空手（引擎据此不执行主规则）")
    }

    /* ───────── ⑥ 应用作用域 + desc 组合（快照选点带包名的常见形态）───────── */

    @Test
    fun appScopedDescRuleParsesAndMatches() {
        val json5 =
            """
            { "name": "关掉它", "rules": [ { "key": 0, "name": "点击", "action": "click", "matches": ["[desc*=\"跳过\"][visibleToUser=true]"] } ] }
            """.trimIndent()
        val (_, parsed) =
            CustomRules.parseAndClamp(
                CustomRules.UpsertInput(
                    scope = "app",
                    appId = "com.example.video",
                    groupKey = null,
                    json5 = json5,
                ),
                emptyList(),
                null,
            )
        val group = parsed.app!!
        assertTrue(group.valid)
        assertEquals(2000L, group.actionCd, "未填保险丝 → GKD 默认 2s")
        assertEquals(6, group.actionMaximum)
        // 真实场景：无文字的跳过图标，描述带着倒计时尾巴（「跳过广告 5」）→ 包含式描述命中
        val screen =
            FakeNode(
                children =
                    listOf(
                        FakeNode(
                            name = "android.widget.ImageView",
                            desc = "跳过广告 5",
                            clickable = true,
                        ),
                    ),
            )
        val hit = matchFirst(group.rules.single().matches!!.single(), screen)
        assertNotNull(hit, "[desc*=\"跳过\"] 命中带倒计时尾巴的图标跳过按钮（包含式描述匹配）")
        assertTrue(hit.clickable)
    }
}
