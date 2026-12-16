package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.model.ScreenSize
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * v5→v6 豆瓣规则定向匹配测试（#2283/#2921 修复的「针对性测试」——用户指令
 * 「进行搜索学习完成后进行针对性测试没问题后再推送」）。
 *
 * 用合成节点树 + 真实选择器编译链（Selector.compile → match）逐变体验证：
 * · 图标式跳过钮变体（#2283/#2921：ad_view 容器无文本无控件 id）——
 *   v6 坐标级联双梯（宽屏 keys20-24 / 窄屏 keys30-33）容器档命中；
 * · 结构化跳过钮（v6 key1 · 667 v665 rule1 同源）：可见「跳过」文本的
 *   两层 @clickable 祖先命中，尺寸闸防误吃正文；
 * · 梯间互斥（v6 语义）：宽梯档只认 width>=1200、窄梯档只认
 *   [720,1200)——同宽度不跨梯命中（互斥从 v5 的五档宽度类迁移为
 *   梯间宽度闸 + 梯内 preKeys 链式自愈）；
 * · 坐标计算（width*0.875/width*0.125 表达式 → 屏幕像素点）；
 * · 文本「跳过」变体（v4 安全面回归）；
 * · sdk_view 小控件变体（v4 结构面回归）；
 * · 互动广告标记变体（v6 key2 · 667 rule0 同款选择器的结构链）；
 * · 空容器闸（childCount!=0）与不可见容器闸。
 *
 * 验证边界（§三十二.3）：合成树证明选择器匹配与坐标数学，证明不了真机
 * 豆瓣 SDK 的实际节点形态——#2921 设备的实机验证依赖批次 v11 推送后的
 * 用户回访（代理指标：douban_v6_upgraded 日志 + 规则命中记录）。
 */
class VendorSplashRulesDoubanMatchTest {
    /** 合成节点（属性表驱动——覆盖选择器属性系统的全部取用面）。 */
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

    /** 子树搜索语义（引擎同款）：querySelector 遍历后代逐个作为锚点尝试完整选择器。
     *  注意 selector.match(node) 是「node 自身作为锚点」的判定，不是子树搜索。 */
    private fun match(selector: String, root: N): N? = Adapter(root).querySelector(root, compile(selector))

    /** 从 APPS_JSON5 取豆瓣组的规则（经标准校验链——与设备同构）。 */
    private val doubanGroup: RawSubscription.RawAppGroup =
        VendorSplashRules.parseApp(VendorSplashRules.APPS_JSON5.single { it.contains("com.douban.frodo") })!!
            .groups
            .single()

    private fun ruleSelector(key: Int): String =
        doubanGroup.rules.single { it.key == key }.matches!!.single()

    private fun rulePosition(key: Int) = doubanGroup.rules.single { it.key == key }.position

    /** #2283/#2921 实锤形态：SplashActivity 树只有广告容器（vid=ad_view，无文本、
     * 无 skip/close 控件 id、无 sdk_view）——升级前 63~97 轮 not_matched 的窗口。 */
    private fun iconOnlySplash(containerVid: String, width: Int, height: Int): N =
        N(
            name = "FrameLayout",
            attrs = mapOf("visibleToUser" to true, "width" to width, "height" to height),
            children =
                listOf(
                    N(
                        name = "FrameLayout",
                        attrs =
                            mapOf(
                                "vid" to containerVid,
                                "visibleToUser" to true,
                                "width" to width,
                                "height" to height,
                                "text" to null,
                                "desc" to null,
                            ),
                        children =
                            listOf(
                                // 广告内容 ImageView（图标式跳过钮 = 纯图形，无任何可命中属性）
                                N(
                                    name = "ImageView",
                                    attrs =
                                        mapOf(
                                            "visibleToUser" to true,
                                            "width" to width,
                                            "height" to height,
                                            "text" to null,
                                            "desc" to null,
                                            "clickable" to true,
                                        ),
                                ),
                            ),
                    ),
                ),
        )

    /** ① #2921 设备形态（图标式跳过钮 + 宽屏容器）：
     * 宽梯容器档全可命中（preKeys 链由引擎逐档放行——选择器面同梯等宽），
     * 窄梯档不跨梯命中，八档安全面全不命中，结构化跳过钮无文本不命中。 */
    @Test
    fun width1200IconOnlySplashHitsWideLadderAndNoSafeSelector() {
        val root = iconOnlySplash("ad_view", width = 1200, height = 2670)

        // 宽梯五档（20-24）容器选择器全部命中（梯内先后由 preKeys 链放行）
        for (key in listOf(20, 21, 22, 23, 24)) {
            val hit = match(ruleSelector(key), root)
            assertNotNull(hit, "宽梯档位 $key 必须命中 width=1200 容器（#2921 级联修复本体）")
            assertEquals("ad_view", hit.attr("vid"), "命中目标 = 广告容器")
        }
        // 窄梯四档（30-33）不跨梯命中 width=1200（梯间互斥——宽度闸 [720,1200)）
        for (key in listOf(30, 31, 32, 33)) {
            assertNull(match(ruleSelector(key), root), "窄梯档位 $key 不得命中 width=1200（梯间互斥）")
        }

        // 安全面八档（v4/v5 回归）：此形态全不命中（复现 not_matched×63 窗口）
        for (selector in doubanGroup.rules.single { it.key == 0 }.matches!!) {
            assertNull(
                match(selector, root),
                "安全面选择器在图标式变体上必须不命中: $selector",
            )
        }

        // 结构化跳过钮（v6 key1）：无可点祖先承载「跳过」文本，不命中
        assertNull(match(ruleSelector(1), root), "无可见跳过文本时结构化档不命中")
        // 互动广告标记（v6 key2）：无标记文本，不命中
        assertNull(match(ruleSelector(2), root), "无互动标记时不命中")

        // 坐标计算：首档 key20（width*0.875 / width*0.125，容器 bounds 0,0,1200,2670）
        val point =
            rulePosition(20)!!.calc(
                li.gkd.app.subscription.RuleBounds(0, 0, 1200, 2670),
                ScreenSize(1200, 2670),
            )
        assertEquals(1050.0f, point.first, "left = 0.875×1200 = 1050")
        assertEquals(150.0f, point.second, "top = 0.125×1200 = 150（宽梯首档——1440 快照校准口径）")
    }

    /** ② 梯间互斥全矩阵：宽度落梯唯一（宽梯 [1200,∞) / 窄梯 [720,1200)），
     *  梯内档位全命中（级联语义——先后由 preKeys 链放行，选择器面等宽）。 */
    @Test
    fun ladderWidthGatesAreMutuallyExclusiveAcrossRepresentativeWidths() {
        // 宽度 → 期望命中的梯（宽=keys20-24 / 窄=keys30-33）
        val matrix =
            mapOf(
                720 to "narrow", // 窄梯下界（667 宽度闸对齐）
                1080 to "narrow", // 主流 FHD
                1199 to "narrow", // 窄梯上界（开区间）
                1200 to "wide", // #2921/#2237 设备（宽梯下界——闭区间）
                1216 to "wide", // AIsouler 校准档（v6 归宽梯）
                1440 to "wide", // QHD
                1600 to "wide", // 高分屏
            )
        for ((width, expectedLadder) in matrix) {
            val root = iconOnlySplash("ad_parent", width = width, height = width * 2)
            val wideKeys = listOf(20, 21, 22, 23, 24)
            val narrowKeys = listOf(30, 31, 32, 33)
            val wideHits = wideKeys.count { match(ruleSelector(it), root) != null }
            val narrowHits = narrowKeys.count { match(ruleSelector(it), root) != null }
            if (expectedLadder == "wide") {
                assertEquals(wideKeys.size, wideHits, "width=$width 宽梯全档命中（级联梯内等宽）")
                assertEquals(0, narrowHits, "width=$width 窄梯零命中（梯间互斥）")
            } else {
                assertEquals(narrowKeys.size, narrowHits, "width=$width 窄梯全档命中（级联梯内等宽）")
                assertEquals(0, wideHits, "width=$width 宽梯零命中（梯间互斥）")
            }
        }
        // 容器 vid 三联各验证一档：ad_view 与 sdk_view 同样命中（上游容器宇宙并集）
        for (vid in listOf("ad_parent", "ad_view", "sdk_view")) {
            val root = iconOnlySplash(vid, width = 1080, height = 2340)
            assertNotNull(
                match(ruleSelector(30), root),
                "容器 vid=$vid 必须可命中（上游两订阅容器宇宙）",
            )
        }
    }

    /** ③ 文本「跳过」变体（v4 安全面回归）：倒计时文案仍走文本档。 */
    @Test
    fun textSkipVariantStillMatchesSafeLayer() {
        val root =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340),
                children =
                    listOf(
                        N(
                            name = "TextView",
                            attrs =
                                mapOf(
                                    "text" to "跳过 3",
                                    "visibleToUser" to true,
                                    "clickable" to true,
                                    "width" to 120,
                                    "height" to 64,
                                ),
                        ),
                    ),
            )
        val textSelector = doubanGroup.rules.single { it.key == 0 }.matches!![0]
        val hit = match(textSelector, root)
        assertNotNull(hit, "「跳过 3」（text.length=4<10）必须命中文本档")
        assertEquals("跳过 3", hit.attr("text"))
        // 文本变体上坐标档不误触（容器不在场）
        for (key in listOf(20, 21, 22, 23, 24, 30, 31, 32, 33)) {
            assertNull(match(ruleSelector(key), root), "无广告容器时档位 $key 不命中")
        }
    }

    /** ④ sdk_view 小控件变体（v4 结构面回归）——按引擎真实语义构造：
     * `<3` = 父的第 3 个子节点（索引 2）、`<2` = 索引 1、`<` = 索引 0
     *（与真实 GKD 引擎逐字节同源——上游快照树 29440951/34211578 同形状）：
     * sdk_view > [FL_B@0] > [FL_A@2] > [关闭钮@2]（小于 170px）。 */
    @Test
    fun sdkViewSmallWidgetVariantStillMatchesStructuralLayer() {
        val closeWidget =
            N(
                name = "View",
                attrs =
                    mapOf(
                        "visibleToUser" to true,
                        "clickable" to true,
                        "width" to 96,
                        "height" to 96,
                        "text" to null,
                        "desc" to null,
                    ),
            )
        val flA =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(N(attrs = mapOf("visibleToUser" to true)), N(attrs = mapOf("visibleToUser" to true)), closeWidget),
            )
        // FL_B 的子节点序：[占位(0), FL_A(1), 占位(2)]——`<2` = 索引 1
        val flB =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(N(attrs = mapOf("visibleToUser" to true)), flA, N(attrs = mapOf("visibleToUser" to true))),
            )
        val sdkView =
            N(
                name = "FrameLayout",
                attrs = mapOf("vid" to "sdk_view", "visibleToUser" to true, "width" to 1080, "height" to 2340),
                children = listOf(flB),
            )
        val root =
            N(name = "FrameLayout", attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340), children = listOf(sdkView))

        val structural = doubanGroup.rules.single { it.key == 0 }.matches!!.first { it.contains("vid=\"sdk_view\"") && !it.contains("childCount=3") }
        val hit = match(structural, root)
        assertNotNull(hit, "sdk_view 小控件关闭钮必须命中结构档（<3/<2/< 索引链）")
        assertEquals(96, hit.attr("width"))
        // 变体二：FrameLayout[childCount=3] 直接钉在 sdk_view 下（< = 索引 0）
        val variant2 =
            N(
                name = "FrameLayout",
                attrs = mapOf("vid" to "sdk_view", "visibleToUser" to true, "width" to 1080, "height" to 2340),
                children =
                    listOf(
                        N(
                            name = "FrameLayout",
                            attrs = mapOf("visibleToUser" to true),
                            children = listOf(N(attrs = mapOf("visibleToUser" to true)), N(attrs = mapOf("visibleToUser" to true)), closeWidget),
                        ),
                    ),
            )
        val root2 = N(name = "FrameLayout", attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340), children = listOf(variant2))
        val structural2 = doubanGroup.rules.single { it.key == 0 }.matches!!.first { it.contains("vid=\"sdk_view\"") && it.contains("childCount=3") }
        assertNotNull(match(structural2, root2), "childCount=3 变体同样命中（上游 key4 同款）")
    }

    /** ④b 结构化跳过钮变体（v6 key1 · 667 v665 rule1 同源）——上游快照
     * 26608409 同形：可点容器两层之下的可见「跳过」文本（图标式跳过钮的
     * 结构面：钮本体无文本，文本挂在钮内的次级 TextView 上）。 */
    @Test
    fun structuredSkipButtonVariantMatchesKey1Rule() {
        val skipText =
            N(
                name = "TextView",
                attrs =
                    mapOf(
                        "text" to "跳过",
                        "visibleToUser" to true,
                        "width" to 96,
                        "height" to 48,
                    ),
            )
        val intermediate =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true),
                children = listOf(skipText),
            )
        val clickableAncestor =
            N(
                name = "FrameLayout",
                attrs = mapOf("clickable" to true, "visibleToUser" to true),
                children = listOf(intermediate),
            )
        val root =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340),
                children = listOf(clickableAncestor),
            )
        val hit = match(ruleSelector(1), root)
        assertNotNull(hit, "两层 @clickable 祖先必须命中（667 结构化跳过钮——#2921 修复本体）")
        assertEquals(true, hit.attr("clickable"), "命中目标 = 可点祖先（钮容器），非文本本身")
    }

    /** ⑤ 互动广告标记变体（v6 key2 · 667 rule0 / AIsouler key0 同款）——引擎真实语义：
     * `+(1,2)` = 目标在标记 TextView 前 1~2 位（同父）、`<n` = 直接子节点任意位、
     * `>(n+6)` = 标记文本在 FrameLayout 下 ≥7 层。构树（上游快照 15981630 同形）：
     * c(FrameLayout,3子) > [深链7层>扭动手机标记, 小型可点击控件, 末位TextView]。 */
    @Test
    fun interactiveAdMarkerVariantMatchesMarkerRule() {
        val markerText =
            N(
                name = "TextView",
                attrs = mapOf("text" to "扭动手机 赢好礼", "visibleToUser" to true, "width" to 400, "height" to 48),
            )

        fun deepChain(depth: Int, leaf: N): N {
            var node = leaf
            repeat(depth) {
                node = N(attrs = mapOf("visibleToUser" to true), children = listOf(node))
            }
            return node
        }

        val smallClickable =
            N(
                name = "View",
                attrs =
                    mapOf(
                        "text" to null,
                        "clickable" to true,
                        "visibleToUser" to true,
                        "width" to 88,
                        "height" to 88,
                    ),
            )
        val lastLabel =
            N(name = "TextView", attrs = mapOf("visibleToUser" to true), children = emptyList())
        // c 的子节点序：[深链(0), 小控件(1), 末位标签(2)]——末位标签是最后子节点
        //（index=parent.childCount.minus(1)）且在小控件后 1 位（+(1,2)）
        val c =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "text" to null, "desc" to null),
                children = listOf(deepChain(6, markerText), smallClickable, lastLabel),
            )
        val root =
            N(
                name = "FrameLayout",
                attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340),
                children = listOf(c),
            )

        val hit = match(ruleSelector(2), root)
        assertNotNull(hit, "互动广告标记（扭动手机）附近的小型可点击控件必须命中")
        assertEquals(true, hit.attr("clickable"))
        assertEquals(88, hit.attr("width"), "命中的是小型控件（非广告本体）")
    }

    /** ⑥ 空容器闸与不可见闸：childCount=0 / visibleToUser=false 的容器
     * 永不触发坐标档（防空容器/后台窗口误配）。 */
    @Test
    fun emptyOrInvisibleContainerNeverTriggersCoordinateRules() {
        fun container(childCount: Int, visible: Boolean): N {
            val children =
                (0 until childCount).map {
                    N(name = "ImageView", attrs = mapOf("visibleToUser" to true, "width" to 100, "height" to 100))
                }
            return N(
                name = "FrameLayout",
                attrs =
                    mapOf(
                        "vid" to "ad_view",
                        "visibleToUser" to visible,
                        "width" to 1080,
                        "height" to 2340,
                    ),
                children = children,
            )
        }

        for ((label, node) in listOf("空容器" to container(0, true), "不可见容器" to container(1, false))) {
            val root =
                N(
                    name = "FrameLayout",
                    attrs = mapOf("visibleToUser" to true, "width" to 1080, "height" to 2340),
                    children = listOf(node),
                )
            for (key in listOf(20, 21, 22, 23, 24, 30, 31, 32, 33)) {
                assertNull(
                    match(ruleSelector(key), root),
                    "$label 不得触发档位 $key",
                )
            }
        }
    }
}
