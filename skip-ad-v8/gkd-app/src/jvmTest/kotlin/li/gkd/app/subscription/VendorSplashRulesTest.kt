package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import li.gkd.db.SubscriptionIds

/**
 * v2.1.1 厂商预装应用官方补充规则测试（12h 反馈 #2105/#2107/#2108/#2020）。
 *
 * 契约（VendorSplashRules 头注释）：
 *   · 全部 JSON5 条目经标准校验链可解析（选择器语法/组键规范化）
 *   · 应用 id 唯一且与反馈实锤应用一一对应（荣耀三件套 + 飞鸟听书）
 *   · 合入空本地订阅：4 款全部新增，每组开屏参数与社区惯例对齐
 *   · 二次合入（同款同名组在场）→ 拒绝不覆盖（用户规则永不让位）
 *   · 用户自有同名组（非官方来源）→ 同样拒绝（组名冲突 = 用户已有规则）
 */
class VendorSplashRulesTest {
    private val expectedApps =
        setOf(
            "com.hihonor.cloudmusic", // #2108 荣耀音乐
            "com.hihonor.youku.video", // #2107 荣耀视频
            "com.hihonor.health", // #2105 荣耀运动健康
            "cn.longniu.pages", // #2020 飞鸟听书
            // v2 批次（v2.1.11 · RULES_VERSION=2）
            "com.chuange.youjia", // #2154 今日油价（uni-app/DCloud 内嵌开屏，左下角图标关闭钮）
            "com.yxl.medicinemanager", // #2155 正气（407 轮 not_matched 规则缺口）
            // v3 批次（v2.1.14 · RULES_VERSION=3，订阅单源化移植——非开屏形态）
            "com.zhaopin.social", // 智联招聘（原奥怪 #86 唯一不被 667 覆盖的应用，作者默认关语义原样保留）
            // v4 批次（v2.1.18 · RULES_VERSION=4，误触治理——安全规则替换坐标点击）
            "com.douban.frodo", // 豆瓣（#2237：上游 667 坐标点击①-④ 误触，官方安全规则接管）
        )

    /** 开屏惯例六款（v1 四款 + v2 两款）——v3 智联招聘为移植批次，形态独立断言。 */
    private val splashApps =
        setOf(
            "com.hihonor.cloudmusic",
            "com.hihonor.youku.video",
            "com.hihonor.health",
            "cn.longniu.pages",
            "com.chuange.youjia",
            "com.yxl.medicinemanager",
        )

    @Test
    fun everyAppJson5ParsesThroughStandardValidation() {
        assertEquals(expectedApps.size, VendorSplashRules.APPS_JSON5.size, "批次规模固定")
        val parsed = VendorSplashRules.APPS_JSON5.map { source ->
            val app = assertNotNull(VendorSplashRules.parseApp(source), "必须可解析: ${source.take(80)}")
            app
        }
        val ids = parsed.mapTo(mutableSetOf()) { it.id }
        assertEquals(expectedApps.size, ids.size, "应用 id 不得重复")
        assertEquals(expectedApps, ids, "应用清单 = v1 四款 + v2 两款 + v3 智联招聘（移植）")
    }

    @Test
    fun splashGroupPropsAlignWithCommunityConvention() {
        for (source in VendorSplashRules.APPS_JSON5) {
            val app = assertNotNull(VendorSplashRules.parseApp(source))
            if (app.id !in splashApps) continue // v3 移植批次形态独立（见下）
            assertEquals(1, app.groups.size, "每款一组")
            val group = app.groups.single()
            assertEquals("开屏广告", group.name, "组名对齐社区订阅惯例")
            assertEquals(10000L, group.matchTime, "matchTime 10s")
            assertEquals(1, group.actionMaximum, "单窗一次")
            assertEquals("app", group.resetMatch, "切应用重置")
            assertTrue(group.rules.isNotEmpty(), "规则非空")
            assertTrue(
                group.rules.all { !it.matches.isNullOrEmpty() },
                "每条规则都有 matches 选择器",
            )
        }
    }

    /** v3 批次（智联招聘）：原奥怪订阅 #86 两组规则原样移植——组名/键/选择器/
     * 作者默认关（enable:false）语义零变化（订阅单源化零覆盖损失的铁证）。 */
    @Test
    fun v3BatchZhaopinPortKeepsAoguaiSemantics() {
        val app =
            VendorSplashRules.APPS_JSON5
                .map { VendorSplashRules.parseApp(it)!! }
                .single { it.id == "com.zhaopin.social" }
        assertEquals("智联招聘", app.name)
        assertEquals(2, app.groups.size, "原样两组（我的页卡片 + 社区页弹窗）")
        val g2 = app.groups.first { it.key == 2 }
        assertEquals("局部广告-我的页面卡片广告", g2.name)
        assertEquals(false, g2.enable, "作者默认关语义保留（从未默认生效）")
        assertEquals(
            "[id=\"com.zhaopin.social:id/rl_banner_close\"][visibleToUser=true][clickable=true]",
            g2.rules.single().matches?.single(),
            "选择器与奥怪源字节级一致",
        )
        val g3 = app.groups.first { it.key == 3 }
        assertEquals("全屏广告-社区页面弹窗广告", g3.name)
        assertEquals(false, g3.enable)
        assertEquals(
            "ImageView[clickable=true&&focusable=true] < FrameLayout + FrameLayout > ImageView[clickable=false&&focusable=false]",
            g3.rules.single().matches?.single(),
        )
    }

    /** v2 批次（今日油价/正气）六档选择器对「左下角图标关闭钮」形态必命中。 */
    @Test
    fun v2BatchIconCloseTiersMatchBottomLeftCloseButton() {
        val v2Apps =
            VendorSplashRules.APPS_JSON5
                .map { VendorSplashRules.parseApp(it)!! }
                .filter { it.id in setOf("com.chuange.youjia", "com.yxl.medicinemanager") }
        assertEquals(2, v2Apps.size, "v2 批次两款")
        for (app in v2Apps) {
            val group = app.groups.single()
            val matches = group.rules.single().matches!!
            assertEquals(6, matches.size, "v2 批次六档选择器")
            assertTrue(matches.any { it.contains("vid*=\"close\"") }, "vid close 档在场（#2154 左下角图标钮）")
            assertTrue(matches.any { it.contains("desc*=\"关闭\"") }, "desc 关闭档在场（图标关闭钮描述）")
            assertTrue(matches.any { it.contains("text=\"关闭\"") }, "text 关闭全等档在场（文字关闭钮）")
        }
    }

    /** v4 批次（豆瓣 · #2237 误触治理）：官方安全规则只含文本/控件面选择器，
     * 坐标点击（position 字段）零容忍——上游坐标组的误触面（left=width*0.875
     * 布局偏移即点中广告本体拉起广告页）不得随官方规则回流本地订阅。 */
    @Test
    fun v4BatchDoubanSafeRulesContainNoCoordinateClicks() {
        assertEquals(4, VendorSplashRules.RULES_VERSION, "批次版本 = v4（App.kt 守卫键联动）")
        val doubanSource =
            VendorSplashRules.APPS_JSON5.single { it.contains("com.douban.frodo") }
        assertTrue(!doubanSource.contains("position"), "豆瓣官方规则零坐标点击（position 字段禁入）")
        val app = assertNotNull(VendorSplashRules.parseApp(doubanSource))
        assertEquals("豆瓣", app.name)
        val group = app.groups.single()
        assertEquals("开屏广告", group.name)
        assertEquals(10000L, group.matchTime, "matchTime 10s")
        assertEquals(2, group.actionMaximum, "单窗两次（对齐上游组语义：首点未中允许补一次）")
        assertEquals("app", group.resetMatch)
        val matches = group.rules.single().matches!!
        assertEquals(8, matches.size, "六档文字/控件面 + 两条 sdk_view 控件面")
        assertTrue(matches.any { it.contains("vid*=\"skip\"") }, "vid skip 档在场")
        assertTrue(matches.any { it.contains("vid*=\"close\"") }, "vid close 档在场")
        assertTrue(
            matches.any { it.contains("vid=\"sdk_view\"") && it.startsWith("@View[width<170") },
            "sdk_view 小控件关闭钮档在场（上游 keys 3/4 同款——无文字开屏的控件面兜底）",
        )
        assertTrue(
            matches.all { !it.contains("position") },
            "任一选择器不得携带坐标点击",
        )
    }

    @Test
    fun mergeIntoEmptyLocalSubscriptionAddsAllApps() {
        var current = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        for (source in VendorSplashRules.APPS_JSON5) {
            val app = assertNotNull(VendorSplashRules.parseApp(source))
            val result = current.editResult { mergeApp(app) }
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(result, "空订阅合入必须成功")
            // 编辑器语义：结果在新订阅对象上（仓库流程即取 result.value 落库）
            current = result.value
        }
        assertEquals(expectedApps, current.apps.mapTo(mutableSetOf()) { it.id })
        // 本地订阅 id 不变（编辑器不可变 id 契约）
        assertEquals(SubscriptionIds.LOCAL, current.id)
    }

    @Test
    fun reMergeOntoMergedSubscriptionIsRejectedNotOverwritten() {
        var current: RawSubscription =
            RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        for (source in VendorSplashRules.APPS_JSON5) {
            val result = current.editResult { mergeApp(VendorSplashRules.parseApp(source)!!) }
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(result)
            current = result.value
        }
        val before = current.apps.map { it.id to it.groups.size }.toMap()
        for (source in VendorSplashRules.APPS_JSON5) {
            val app = assertNotNull(VendorSplashRules.parseApp(source))
            val result = current.editResult { mergeApp(app) }
            assertIs<SubscriptionEditResult.Rejected>(
                result,
                "同名组在场必须拒绝（用户可能已改编这批规则——绝不覆盖）",
            )
        }
        val after = current.apps.map { it.id to it.groups.size }.toMap()
        assertEquals(before, after, "拒绝后内容零变化")
    }

    @Test
    fun userOwnedGroupWithSameNameIsNeverOverwritten() {
        // 用户在本地订阅已为荣耀音乐自建「开屏广告」组（自己的规则）
        val userLocal =
            RawSubscriptionParser.parse(
                """
                {
                  id: -2,
                  name: '本地订阅',
                  version: 0,
                  apps: [{
                    id: 'com.hihonor.cloudmusic',
                    name: '荣耀音乐（用户自建）',
                    groups: [{
                      key: 0,
                      name: '开屏广告',
                      rules: [{ matches: ['[text="用户自己的跳过键"]'] }],
                    }],
                  }],
                }
                """.trimIndent(),
            )
        val official =
            assertNotNull(VendorSplashRules.parseApp(VendorSplashRules.APPS_JSON5.first()))
        val result = userLocal.editResult { mergeApp(official) }
        // 组名冲突 → 拒绝：用户规则在场，官方批次让位
        assertIs<SubscriptionEditResult.Rejected>(result)
        val app = userLocal.edit { }.apps.single()
        assertEquals(1, app.groups.size, "用户组保持唯一")
        assertEquals(
            "[text=\"用户自己的跳过键\"]",
            app.groups.single().rules.single().matches?.single(),
            "用户规则内容原样保留",
        )
    }
}
