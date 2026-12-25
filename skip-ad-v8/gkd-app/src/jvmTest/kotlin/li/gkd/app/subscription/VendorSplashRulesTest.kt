package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
            "com.douban.frodo", // 豆瓣（#2237：上游 667 坐标点击①-④ 误触，官方安全规则接管；v11 #2921 级联官方化；v12 #3018/#2986 盲坐标级联全量剪除——零坐标三层）
            // v6 批次（v2.1.20 · RULES_VERSION=6，朋友圈误触治理——准确优先）
            "com.tencent.mm", // 微信（#2302：上游 667 朋友圈组头像启发式坐标 + 任意页返回链误触，官方精准版接管）
            // v8 批次（v2.1.40 · RULES_VERSION=8，图标关闭钮覆盖 + back 误触治理）
            "cn.com.yunma.school.app", // 云马校园（用户实锤截图：开屏左下角圆形 ✕ 无文字无倒计时——六档全铺 + 快照图标候选兜底）
            "com.xunmeng.pinduoduo", // 拼多多（#2804：上游 667 弹窗组 action:'back' 挂首页主框架误触，安全版接管）
            // v9 批次（v2.1.41 · RULES_VERSION=9，24h 反馈三连修）
            "com.eg.android.AlipayGphone", // 支付宝（#2823：上游 667 应用级 enable:false 全组禁用零触发——官方补盲）
            // v10 批次（v2.1.43 · RULES_VERSION=10，24h 反馈修复）
            "com.ximalaya.ting.android", // 喜马拉雅（#2915：全订阅生态扫描 667 v664/AIsouler 均无开屏组——六档全铺官方补盲）
        )

    /** v7 批次（v2.1.39 · RULES_VERSION=7）：微信拆双条目（朋友圈组条目 + 小程序
     *  广告组条目）——mergeApp 对已存在应用 appendAppGroups 组名重复即整应用
     *  拒绝，拆条目后老设备（v6 已合入朋友圈）与新设备双路径都能合入新组。 */
    private val wechatMiniProgramEntryMarker = "全屏广告-小程序插屏广告"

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
        // v7 批次起微信拆双条目（朋友圈 + 小程序广告）；v8 云马/拼多多、v10 喜马拉雅各单条目
        // ——条目数 = 唯一应用数 + 1（微信双条目贡献 +1）
        assertEquals(expectedApps.size + 1, VendorSplashRules.APPS_JSON5.size, "批次规模固定（v7 微信双条目 + v8 云马/拼多多 + v10 喜马拉雅）")
        val parsed = VendorSplashRules.APPS_JSON5.map { source ->
            val app = assertNotNull(VendorSplashRules.parseApp(source), "必须可解析: ${source.take(80)}")
            app
        }
        val ids = parsed.mapTo(mutableSetOf()) { it.id }
        assertEquals(expectedApps.size, ids.size, "应用 id 唯一覆盖")
        assertEquals(expectedApps, ids, "应用清单 = v1 四款 + v2 两款 + v3 智联招聘（移植）+ v4 豆瓣 + v6 微信 + v8 云马/拼多多 + v10 喜马拉雅")
        assertEquals(
            2,
            parsed.count { it.id == "com.tencent.mm" },
            "微信双条目（v6 朋友圈 + v7 小程序广告——拆条目保双路径合入）",
        )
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
                group.rules.all { !it.matches.isNullOrEmpty() || !it.anyMatches.isNullOrEmpty() },
                "每条规则都有 matches 或 anyMatches 选择器",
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
            val rule = app.groups.single().rules.single()
            assertTrue(rule.matches.isNullOrEmpty(), "六档 OR 变体必须全部在 anyMatches（matches AND 会静默失配）")
            val matches = rule.anyMatches!!
            assertEquals(6, matches.size, "v2 批次六档选择器")
            assertTrue(matches.any { it.contains("vid*=\"close\"") }, "vid close 档在场（#2154 左下角图标钮）")
            assertTrue(matches.any { it.contains("desc*=\"关闭\"") }, "desc 关闭档在场（图标关闭钮描述）")
            assertTrue(matches.any { it.contains("text=\"关闭\"") }, "text 关闭全等档在场（文字关闭钮）")
        }
    }

    /** v12 批次（豆瓣 · #3018/#2986 盲坐标误触根治）：
     * v6 的 preKeys 坐标级联双梯在 2026-12 豆瓣新版上被 #3018/#2986 实锤
     * 全梯命中广告热区（同一 #2921 设备：clickCenter × 级联规则 3-7 逐档烧完
     * 25+ 次，拉起淘宝/京东/网页游戏）——盲坐标唯一安全形态是结构标记
     * 门控（微信 v6 式），纯容器坐标档永久出局。v12 契约：三层安全选择器
     * 面原样，坐标档/preKeys 全部剪除，宁可不跳绝不点进广告。 */
    @Test
    fun v12DoubanBatchRemovesBlindCoordinateLadder() {
        assertEquals(14, VendorSplashRules.RULES_VERSION, "批次版本 = v14（App.kt 守卫键联动；v14 六档/八档模板 matches→anyMatches 存量迁移）")
        val doubanSource =
            VendorSplashRules.APPS_JSON5.single { it.contains("com.douban.frodo") }
        val app = assertNotNull(VendorSplashRules.parseApp(doubanSource))
        assertEquals("豆瓣", app.name)
        val group = app.groups.single()
        assertEquals("开屏广告", group.name)
        assertEquals(10000L, group.matchTime, "matchTime 10s")
        assertEquals(3, group.actionMaximum, "单窗三次（级联专项 5 已随剪梯退役，留菜单链余量）")
        assertEquals("app", group.resetMatch)
        val rules = group.rules
        assertEquals(
            listOf(0, 1, 2),
            rules.map { it.key },
            "三规则三层：安全面 + 结构化跳过钮 + 互动广告标记（坐标级联 keys20-24/30-33 已剪除）",
        )
        // 误触红线主断言：组内永不携带 position（盲坐标 = 点进广告的事故源）
        assertTrue(rules.none { it.position != null }, "零坐标规则（#3018 点进广告根治——盲坐标永不回流）")
        assertTrue(rules.none { it.preKeys != null }, "零 preKeys 级联（级联自愈语义随坐标档退役）")
        // ① 安全面（v4/v5/v6 8 档迁移 anyMatches——OR 变体不得再放 matches）
        val safeRule = rules.single { it.key == 0 }
        assertTrue(safeRule.matches.isNullOrEmpty(), "豆瓣安全面 8 档必须迁入 anyMatches")
        val safe = safeRule.anyMatches!!
        assertEquals(8, safe.size, "安全面 8 档原样保留")
        assertTrue(safe.any { it.contains("vid*=\"skip\"") }, "vid skip 档在场")
        assertTrue(safe.any { it.contains("vid*=\"close\"") }, "vid close 档在场")
        assertTrue(
            safe.any { it.contains("vid=\"sdk_view\"") && it.startsWith("@View[width<170") },
            "sdk_view 小控件关闭钮档在场",
        )
        // ② 结构化跳过钮（667 v665 rule1 同源——#2921 修复本体之一，原样保留）
        val structured = rules.single { it.key == 1 }.matches!!.single()
        assertTrue(structured.startsWith("@[clickable=true] >2 [text*=\"跳过\"]"), "目标=可见跳过文本的两层可点祖先（结构化，非盲点）")
        assertTrue(structured.contains("width<500 && height<300"), "尺寸闸防误吃正文")
        // ③ 互动广告标记（667 rule0 同款，原样保留）
        val marker = rules.single { it.key == 2 }.matches!!.single()
        assertTrue(marker.contains("扭动手机") && marker.contains("点击或上滑"), "互动广告标记词在场")
        assertTrue(marker.contains("width<200 && height<200"), "小型可点控件尺寸闸在场（非广告本体）")
    }

    /** v4→v5 升级链（upgradeDoubanGroupIn 纯函数核心）：
     *  v4 原文组 → 替换为 v5；用户编辑/删除/自建 → 一概尊重不覆盖。 */
    @Test
    fun v5DoubanUpgradeReplacesUntouchedV4GroupAndRespectsUserChanges() {
        // v2.1.19 设备的本地订阅：v4 批次已合入豆瓣（+ 另一款证明组外不动）。
        // 注：经 RawSubscriptionParser 解析的 v4 组与设备上 mergeApp 落库的组
        // 同构（v4 为该应用首合并，normalizeAppGroupKeys 保留 key=0 原值）。
        val v4Douban =
            RawSubscriptionParser.parse(
                """
                {
                  id: -2,
                  name: '本地订阅',
                  version: 0,
                  apps: [
                    {
                      id: 'com.douban.frodo',
                      name: '豆瓣',
                      groups: [{
                        key: 0,
                        name: '开屏广告',
                        desc: '官方补充规则(v2.1.18 #2237)：安全点击跳过/关闭（坐标点击误触治理——上游坐标组已默认停用）',
                        matchTime: 10000,
                        actionMaximum: 2,
                        resetMatch: 'app',
                        rules: [{
                          fastQuery: true,
                          matches: [
                            '[text*="跳过"][text.length<10][visibleToUser=true]',
                            '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                            '[text="关闭"][visibleToUser=true]',
                            '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                            '[vid*="skip"][clickable=true][visibleToUser=true]',
                            '[vid*="close"][clickable=true][visibleToUser=true]',
                            '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                            '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
                          ],
                        }],
                      }],
                    },
                    {
                      id: 'com.hihonor.cloudmusic',
                      name: '荣耀音乐',
                      groups: [{ key: 0, name: '开屏广告', rules: [{ matches: ['[text*="跳过"]'] }] }],
                    },
                  ],
                }
                """.trimIndent(),
            )
        val local = v4Douban

        // ① v4 原文组在场 → 升级成功，组键/组名不变，规则换 v5 三层
        val (outcome, upgraded) = VendorSplashRules.upgradeDoubanGroupIn(local)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.Upgraded, outcome)
        val next = assertNotNull(upgraded)
        val douban = next.apps.single { it.id == "com.douban.frodo" }
        assertEquals(1, douban.groups.size, "仍是一组（替换不追加——无残留双组）")
        assertEquals(0, douban.groups.single().key, "组键 0 不变（用户组开关覆写跨升级保留）")
        assertEquals("开屏广告", douban.groups.single().name)
        assertEquals(7, douban.groups.single().rules.size, "v5 七规则（安全8档+互动+五档坐标）")
        assertTrue(
            douban.groups.single().rules.any { it.position != null },
            "坐标规则已就位（#2283 修复本体）",
        )
        // 组外应用不动
        val honor = next.apps.single { it.id == "com.hihonor.cloudmusic" }
        assertEquals(1, honor.groups.size, "其他应用零触碰")

        // ② 用户编辑过 v4 组（改了 matches）→ 不覆盖
        val edited = v4Douban.edit {
            // 模拟用户改动：直接替换豆瓣组的第一条选择器
            updateApp("com.douban.frodo") {
                copy(
                    groups =
                        groups.map { group ->
                            if (group.key == 0) {
                                group.copy(
                                    rules =
                                        group.rules.map { rule ->
                                            rule.copy(
                                                matches = listOf("[text*=\"用户自定义\"]") + rule.matches.orEmpty().drop(1),
                                            )
                                        },
                                )
                            } else {
                                group
                            }
                        },
                )
            }
        }
        val (outcome2, _) = VendorSplashRules.upgradeDoubanGroupIn(edited)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupModified, outcome2, "用户改动绝不覆盖")

        // ③ 用户删除豆瓣应用 → 不回加
        val noDouban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = v4Douban.apps.filterNot { it.id == "com.douban.frodo" },
            )
        val (outcome3, _) = VendorSplashRules.upgradeDoubanGroupIn(noDouban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.AppAbsent, outcome3, "用户删除不回加")

        // ④ 用户删除 key=0 组（应用留场）→ 不重建
        val noGroup =
            v4Douban.edit {
                updateApp("com.douban.frodo") { copy(groups = emptyList()) }
            }
        val (outcome4, _) = VendorSplashRules.upgradeDoubanGroupIn(noGroup)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupAbsent, outcome4, "用户删组不重建")

        // ⑤ 全新安装路径：空本地订阅 mergeIntoLocalSubscription 直入 v5 内容
        //   （upgradeDoubanGroupIn 对空订阅 = AppAbsent，由 merge 路径覆盖——
        //    mergeIntoEmptyLocalSubscriptionAddsAllApps 已断言）
    }

    /** v5→v6 升级链（upgradeDoubanGroupV6In 纯函数核心，#2921）：
     *  v5 原文组 → 替换为 v6（级联官方化）；用户编辑/删除/自建 → 一概尊重
     *  不覆盖。v4 组在场（跳版未跑 v5 升级）→ GroupModified（由 v5 升级
     *  先行接力，App.kt 同批次顺序两跳）。 */
    @Test
    fun v6DoubanUpgradeReplacesUntouchedV5GroupAndRespectsUserChanges() {
        // v2.1.20-v2.1.43 设备的本地订阅：v5 批次已合入/升级豆瓣（+ 另一款
        // 证明组外不动）。v5 原文 = V5_DOUBAN_JSON5 解析形态（upgrade 与
        // merge 两路径同构）。
        // 设备在场的 v5 组直接由内部常量文本解析构造（与线上落库同构）。
        // 荣耀音乐对照组经解析器构造（RawAppGroup 无默认参，字面量最短）。
        val v5GroupText = runCatching {
            val field = VendorSplashRules::class.java.getDeclaredField("V5_DOUBAN_JSON5")
            field.isAccessible = true
            field.get(VendorSplashRules) as String
        }.getOrNull()
        val v5AppParsed = assertNotNull(
            v5GroupText?.let { VendorSplashRules.parseApp(it) },
            "V5_DOUBAN_JSON5 可解析（反射取批次原文构造存量态）",
        )
        val honorSub =
            RawSubscriptionParser.parse(
                """
                {
                  id: -2,
                  name: '本地订阅',
                  version: 0,
                  apps: [
                    {
                      id: 'com.hihonor.cloudmusic',
                      name: '荣耀音乐',
                      groups: [{ key: 0, name: '开屏广告', rules: [{ matches: ['[text*="跳过"]'] }] }],
                    },
                  ],
                }
                """.trimIndent(),
            )
        val v5Douban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = listOf(v5AppParsed) + honorSub.apps,
            )

        // ① v5 原文组在场 → 升级成功，组键/组名不变，规则换 v6 四层
        val (outcome, upgraded) = VendorSplashRules.upgradeDoubanGroupV6In(v5Douban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.Upgraded, outcome)
        val next = assertNotNull(upgraded)
        val douban = next.apps.single { it.id == "com.douban.frodo" }
        assertEquals(1, douban.groups.size, "仍是一组（替换不追加——无残留双组）")
        assertEquals(0, douban.groups.single().key, "组键 0 不变（用户组开关覆写跨升级保留）")
        assertEquals("开屏广告", douban.groups.single().name)
        assertEquals(12, douban.groups.single().rules.size, "v6 十二规则（安全+结构化+互动+双梯级联）")
        assertEquals(5, douban.groups.single().actionMaximum, "actionMaximum 5（全梯+余量）")
        assertTrue(
            douban.groups.single().rules.any { it.preKeys != null },
            "preKeys 级联已就位（#2921 修复本体——自愈链）",
        )
        assertTrue(
            douban.groups.single().rules.any { it.key == 1 && it.matches!!.single().startsWith("@[clickable=true] >2") },
            "667 结构化跳过钮已合入",
        )
        // 组外应用不动
        val honor = next.apps.single { it.id == "com.hihonor.cloudmusic" }
        assertEquals(1, honor.groups.size, "其他应用零触碰")

        // ② 用户编辑过 v5 组（改了首条选择器）→ 不覆盖
        val edited = v5Douban.edit {
            updateApp("com.douban.frodo") {
                copy(
                    groups =
                        groups.map { group ->
                            if (group.key == 0) {
                                group.copy(
                                    rules =
                                        group.rules.map { rule ->
                                            rule.copy(
                                                matches = listOf("[text*=\"用户自定义\"]") + rule.matches.orEmpty().drop(1),
                                            )
                                        },
                                )
                            } else {
                                group
                            }
                        },
                )
            }
        }
        val (outcome2, _) = VendorSplashRules.upgradeDoubanGroupV6In(edited)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupModified, outcome2, "用户改动绝不覆盖")

        // ③ 用户删除豆瓣应用 → 不回加
        val noDouban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = v5Douban.apps.filterNot { it.id == "com.douban.frodo" },
            )
        val (outcome3, _) = VendorSplashRules.upgradeDoubanGroupV6In(noDouban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.AppAbsent, outcome3, "用户删除不回加")

        // ④ 用户删除 key=0 组（应用留场）→ 不重建
        val noGroup =
            v5Douban.edit {
                updateApp("com.douban.frodo") { copy(groups = emptyList()) }
            }
        val (outcome4, _) = VendorSplashRules.upgradeDoubanGroupV6In(noGroup)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupAbsent, outcome4, "用户删组不重建")

        // ⑤ 跳版设备（v4 组在场、未跑 v5 升级）→ v6 升级不越级（GroupModified，
        //    由 upgradeDoubanGroupIn 先行 v4→v5 接力——App.kt 同批次两跳落位）
        val v4Douban =
            RawSubscriptionParser.parse(
                """
                {
                  id: -2,
                  name: '本地订阅',
                  version: 0,
                  apps: [
                    {
                      id: 'com.douban.frodo',
                      name: '豆瓣',
                      groups: [{
                        key: 0,
                        name: '开屏广告',
                        desc: '官方补充规则(v2.1.18 #2237)：安全点击跳过/关闭（坐标点击误触治理——上游坐标组已默认停用）',
                        matchTime: 10000,
                        actionMaximum: 2,
                        resetMatch: 'app',
                        rules: [{
                          fastQuery: true,
                          matches: ['[text*="跳过"][text.length<10][visibleToUser=true]'],
                        }],
                      }],
                    },
                  ],
                }
                """.trimIndent(),
            )
        val (outcome5, _) = VendorSplashRules.upgradeDoubanGroupV6In(v4Douban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupModified, outcome5, "v4 组不越级直跳 v6（v5 升级先行接力）")
    }

    /** v6→v7 升级链（upgradeDoubanGroupV7In 纯函数核心，#3018/#2986）：
     *  v6 原文组 → 替换为 v7（盲坐标级联剪除）；用户编辑/删除/自建 → 一概
     *  尊重不覆盖。v5 组在场（未跑 v6 升级的跳版设备）→ GroupModified
     *  （由 v6 升级先行接力，App.kt 同批次三跳落位）。 */
    @Test
    fun v7DoubanUpgradeReplacesUntouchedV6GroupAndRespectsUserChanges() {
        // v2.1.44/v2.1.45 设备的本地订阅：v11 批次已合入/升级豆瓣 v6 级联版
        // （+ 荣耀音乐对照组证明组外不动）。v6 原文 = V6_DOUBAN_JSON5 解析形态
        // （与线上 mergeApp/upgrade 两路径落库同构）。
        val v6GroupText = runCatching {
            val field = VendorSplashRules::class.java.getDeclaredField("V6_DOUBAN_JSON5")
            field.isAccessible = true
            field.get(VendorSplashRules) as String
        }.getOrNull()
        val v6AppParsed = assertNotNull(
            v6GroupText?.let { VendorSplashRules.parseApp(it) },
            "V6_DOUBAN_JSON5 可解析（反射取批次原文构造存量态）",
        )
        val honorSub =
            RawSubscriptionParser.parse(
                """
                {
                  id: -2,
                  name: '本地订阅',
                  version: 0,
                  apps: [
                    {
                      id: 'com.hihonor.cloudmusic',
                      name: '荣耀音乐',
                      groups: [{ key: 0, name: '开屏广告', rules: [{ matches: ['[text*="跳过"]'] }] }],
                    },
                  ],
                }
                """.trimIndent(),
            )
        val v6Douban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = listOf(v6AppParsed) + honorSub.apps,
            )

        // ① v6 原文组在场 → 升级成功，组键/组名不变，规则换 v7 三层（零坐标）
        val (outcome, upgraded) = VendorSplashRules.upgradeDoubanGroupV7In(v6Douban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.Upgraded, outcome)
        val next = assertNotNull(upgraded)
        val douban = next.apps.single { it.id == "com.douban.frodo" }
        assertEquals(1, douban.groups.size, "仍是一组（替换不追加——无残留双组）")
        assertEquals(0, douban.groups.single().key, "组键 0 不变（用户组开关覆写跨升级保留）")
        assertEquals("开屏广告", douban.groups.single().name)
        assertEquals(3, douban.groups.single().rules.size, "v7 三规则（安全+结构化+互动——坐标级联已剪除）")
        assertEquals(3, douban.groups.single().actionMaximum, "actionMaximum 5→3（级联专项退役）")
        assertTrue(
            douban.groups.single().rules.none { it.position != null },
            "#3018 点进广告根治：升级后组内零坐标规则",
        )
        assertTrue(
            douban.groups.single().rules.none { it.preKeys != null },
            "级联自愈语义随坐标档退役",
        )
        // 组外应用不动
        val honor = next.apps.single { it.id == "com.hihonor.cloudmusic" }
        assertEquals(1, honor.groups.size, "其他应用零触碰")

        // ② 用户编辑过 v6 组（改了首条选择器）→ 不覆盖
        val edited = v6Douban.edit {
            updateApp("com.douban.frodo") {
                copy(
                    groups =
                        groups.map { group ->
                            if (group.key == 0) {
                                group.copy(
                                    rules =
                                        group.rules.map { rule ->
                                            rule.copy(
                                                matches = listOf("[text*=\"用户自定义\"]") + rule.matches.orEmpty().drop(1),
                                            )
                                        },
                                )
                            } else {
                                group
                            }
                        },
                )
            }
        }
        val (outcome2, _) = VendorSplashRules.upgradeDoubanGroupV7In(edited)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupModified, outcome2, "用户改动绝不覆盖")

        // ③ 用户删除豆瓣应用 → 不回加
        val noDouban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = v6Douban.apps.filterNot { it.id == "com.douban.frodo" },
            )
        val (outcome3, _) = VendorSplashRules.upgradeDoubanGroupV7In(noDouban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.AppAbsent, outcome3, "用户删除不回加")

        // ④ 用户删除 key=0 组（应用留场）→ 不重建
        val noGroup =
            v6Douban.edit {
                updateApp("com.douban.frodo") { copy(groups = emptyList()) }
            }
        val (outcome4, _) = VendorSplashRules.upgradeDoubanGroupV7In(noGroup)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupAbsent, outcome4, "用户删组不重建")

        // ⑤ v5 组在场（≤v2.1.43 跳版设备未跑 v6 升级）→ v7 升级不越级
        //    （GroupModified，由 upgradeDoubanGroupV6In 先行 v5→v6 接力——
        //    App.kt 同批次三跳落位 v7）
        val v5GroupText = runCatching {
            val field = VendorSplashRules::class.java.getDeclaredField("V5_DOUBAN_JSON5")
            field.isAccessible = true
            field.get(VendorSplashRules) as String
        }.getOrNull()
        val v5AppParsed = assertNotNull(
            v5GroupText?.let { VendorSplashRules.parseApp(it) },
            "V5_DOUBAN_JSON5 可解析",
        )
        val v5Douban =
            RawSubscription(
                id = SubscriptionIds.LOCAL,
                name = "本地订阅",
                version = 0,
                apps = listOf(v5AppParsed) + honorSub.apps,
            )
        val (outcome5, _) = VendorSplashRules.upgradeDoubanGroupV7In(v5Douban)
        assertEquals(VendorSplashRules.DoubanUpgradeOutcome.GroupModified, outcome5, "v5 组不越级直跳 v7（v6 升级先行接力）")
    }

    /** v6 批次（微信 · #2302 朋友圈误触治理——准确优先）：
     *  上游三重缺陷（头像启发式坐标对普通动态同样命中 / ⑤返回键任意页劫持 /
     *  无 actionMaximum 循环无界）的官方收敛契约；v13（v2.1.46）翻转默认
     *  开启（#3030/#2969/#2967 不跳实锤——opt-in 语义对普通用户不可发现，
     *  组停用即引擎不评估），规则内容/误触三收紧契约原样钉死。 */
    @Test
    fun v6BatchWechatMomentsAccuracyFirstContract() {
        val wechatSource =
            VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") }
        val app = assertNotNull(VendorSplashRules.parseApp(wechatSource))
        assertEquals("微信", app.name)
        assertEquals(1, app.groups.size, "一组（分段广告-朋友圈广告）")
        val group = app.groups.single()
        assertEquals(0, group.key, "组键 0（与上游同名同键——订阅页可对照）")
        assertEquals("分段广告-朋友圈广告", group.name)
        assertEquals(true, group.enable, "默认开（v13 批次 · #3030/#2969/#2967——v6 opt-in 语义对普通用户不可见，#2302 治理后零误触反馈 vs 4 条不跳实锤，天平翻转；用户覆写链仍最高优先）")
        assertEquals(
            listOf(".plugin.sns.ui.SnsTimeLineUI", ".plugin.sns.ui.improve.ImproveSnsTimelineUI", ".plugin.profile.ui.ContactInfoUI"),
            group.activityIds,
            "组级 activityIds 上游原样（朋友圈三页）",
        )
        val rules = group.rules.associateBy { it.key!! }
        assertEquals(
            setOf(0, 1, 2, 25, 50, 75, 100, 101),
            rules.keys,
            "八规则：文字面 + 收紧坐标 + 结构面 + ②③④菜单链 + ⑤返回 + ⑤取消",
        )
        // 收紧一：坐标规则只认「隐藏广告标记」变体——头像启发式（变体 b）彻底出局
        val coordinate = rules.getValue(1)
        assertEquals(3, coordinate.actionMaximum, "坐标规则限 3 次/页面会话（①→⑤ 循环有界——上游无上限实测 5 分钟 11 发）")
        assertEquals(300L, coordinate.actionDelay, "actionDelay 300 上游原样")
        val coordinateSelector = coordinate.matches!!.single()
        assertTrue(
            coordinateSelector.contains("[text=\"广告\"][visibleToUser=false]"),
            "坐标触发器 = 隐藏广告标记（不可见 广告 文本是广告卡特征）",
        )
        assertTrue(
            !coordinateSelector.contains("的头像"),
            "头像启发式（上游变体 b）必须出局——[getChild(0).desc$=\"的头像\"] 是每张卡片的共性，非广告特征（#2302 误触主源）",
        )
        val position = assertNotNull(coordinate.position, "坐标规则必须携带 position")
        assertEquals("width * 0.9223", position.left, "left 上游原样")
        assertEquals("height * 0.5", position.top, "top 上游原样")
        // 收紧二：⑤返回键白名单（广告落地页两类）——上游 activityIds:[] 任意页劫持出局
        val backRule = rules.getValue(100)
        assertEquals("back", backRule.action)
        assertEquals(setOf(1), backRule.preKeys!!.toSet(), "仅坐标规则武装返回键（上游原样）")
        assertEquals(true, backRule.matchRoot, "matchRoot 上游原样（匹配根节点）")
        assertEquals(
            listOf(".plugin.appbrand.ui.AppBrandUI", ".plugin.webview.ui.tools.WebViewUI"),
            backRule.activityIds,
            "返回键只在小程序/内嵌网页两类广告落地页生效（前缀匹配覆盖 AppBrandUI00/01/…）",
        )
        // 保留面：文字面（0）结构面（2）菜单链（25/50/75）取消（101）上游原样在场
        assertEquals(
            "@LinearLayout[clickable=true] > [text=\"广告\" || text=\"廣告\" || text=\"Sponsored\"][visibleToUser=true]",
            rules.getValue(0).matches!!.single(),
            "文字面选择器上游字节级原样",
        )
        assertTrue(
            rules.getValue(2).matches!!.single().contains("getChild(0).desc\$=\"的头像\""),
            "结构面（①单击图标式）上游原样保留",
        )
        assertEquals(setOf(0, 1, 2), rules.getValue(25).preKeys!!.toSet(), "②关闭菜单链三入口（上游原样）")
        assertEquals(setOf(25), rules.getValue(50).preKeys!!.toSet())
        assertEquals(setOf(50), rules.getValue(75).preKeys!!.toSet())
        assertEquals(setOf(1), rules.getValue(101).preKeys!!.toSet(), "⑤取消仅坐标规则武装（上游原样）")
    }

    /** v7 批次（微信小程序广告三连 · 2026-12-14 用户实锤「用户打开微信小程序
     *  有广告不能去掉」）：社区订阅能力空白（667 仅组10 跳过文案默认开 + 组37
     *  GDT 结构默认关；AIsouler 微信段只有朋友圈组）的官方补充契约。
     *  误触红线（v5.0.0 时代「点胶囊关闭被踢出小程序」事故教训）：绝不匹配
     *  裸「关闭」——胶囊钮 desc="关闭" 点它 = 退出小程序。 */
    @Test
    fun v7BatchWechatMiniProgramAdsContract() {
        val miniSource =
            VendorSplashRules.APPS_JSON5.single { it.contains(wechatMiniProgramEntryMarker) }
        val app = assertNotNull(VendorSplashRules.parseApp(miniSource))
        assertEquals("com.tencent.mm", app.id)
        assertEquals(2, app.groups.size, "两组（插屏 + 激励视频）")

        // ── 组①插屏：打开小程序时的插屏/弹层广告 ──
        val interstitial = app.groups.first { it.name == "全屏广告-小程序插屏广告" }
        assertEquals(null, interstitial.enable, "默认开（本地订阅无分类门控，组级不显式关）")
        assertEquals(30000L, interstitial.matchTime, "matchTime 30s")
        assertEquals(30000L, interstitial.forcedTime, "forcedTime 30s（晚到键救回）")
        assertEquals(2, interstitial.actionMaximum, "单窗最多两次")
        assertEquals(null, interstitial.resetMatch, "resetMatch 默认 activity——AppBrandUI 窗口进入即重新武装（微信常驻前台时 'app' 锚早已超时）")
        assertEquals(
            listOf(
                ".plugin.appbrand.ui.AppBrandUI",
                ".plugin.appbrand.launching.AppBrandLaunchProxyUI",
                ".plugin.appbrand.ui.AppBrandPluginUI",
                ".plugin.webview.ui.tools.WebViewUI",
            ),
            interstitial.activityIds,
            "三类 AppBrand 容器（前缀匹配覆盖 AppBrandUI00/01 序号窗——与 667 组10 同源）+ WebViewUI（v9 #2817 网页小程序）",
        )
        val iRules = interstitial.rules.associateBy { it.key!! }
        assertEquals(setOf(0, 1, 2, 3), iRules.keys, "四规则（v10）：跳过文案 + 关闭广告文案 + GDT 结构 X 钮 + vid close 变体")
        // ①跳过文案：长度闸防误吃正文；OR 变体必须在 anyMatches（matches 是 AND）
        val skip = iRules.getValue(0)
        assertTrue(skip.matches.isNullOrEmpty(), "跳过档不得再用 matches 数组承载 OR 变体（AND 语义会静默失配）")
        val skipAny = skip.anyMatches.orEmpty()
        assertTrue(
            skipAny.any { it.contains("text*=\"跳过\"") && it.contains("text.length<10") },
            "跳过文案档必须带长度闸（<10）",
        )
        assertTrue(skipAny.any { it.contains("desc*=\"跳过\"") && it.contains("desc.length<10") }, "跳过描述档（desc-only 跳过钮）")
        assertTrue(skipAny.any { it.contains("vid*=\"skip\"") && it.contains("clickable=true") }, "vid skip 控件面变体")
        // ②关闭广告：OR 变体同样必须在 anyMatches
        val close = iRules.getValue(1)
        assertTrue(close.matches.isNullOrEmpty(), "关闭广告档不得用 matches 数组承载 OR 变体")
        assertTrue(
            close.anyMatches.orEmpty().any { it.contains("text=\"关闭广告\"") && it.contains("text=\"跳过广告\"") },
            "关闭广告文字面（含跳过广告/关闭此广告）",
        )
        assertTrue(
            close.anyMatches.orEmpty().any { it.contains("desc=\"关闭广告\"") && it.contains("desc=\"跳过广告\"") },
            "关闭广告描述面",
        )
        // ③GDT 结构 X 钮：与 667 组37 逐字节同源（广告标记锚定）
        val gdt = iRules.getValue(2)
        assertEquals(
            "@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text=\"广告\"]",
            gdt.matches!!.single(),
            "GDT 容器结构选择器与 667 组37 逐字节同源（快照实证 i/13459614 等）",
        )
        assertNotNull(gdt.excludeMatches, "GDT 档保留 667 组37 的跳过文案豁免（跳过在场时让路给跳过点击）")

        // ── 组②激励视频：倒计时结束出现的关闭钮 ──
        val rewarded = app.groups.first { it.name == "全屏广告-小程序激励视频" }
        assertEquals(60000L, rewarded.matchTime, "matchTime 60s（激励视频可放 30s+）")
        assertEquals(1, rewarded.actionMaximum, "单窗一次")
        assertEquals(
            listOf(".plugin.appbrand.ui.AppBrandUI", ".plugin.webview.ui.tools.WebViewUI"),
            rewarded.activityIds,
            "v9 #2817：网页小程序内的激励视频也在射程",
        )
        val rewardedClose = rewarded.rules.first { it.key == 0 }
        assertTrue(rewardedClose.matches.isNullOrEmpty(), "激励视频关闭档不得用 matches 数组承载 OR 变体")
        assertEquals(2, rewardedClose.anyMatches.orEmpty().size, "关闭广告文字+描述两分支 anyMatches")
        assertTrue(
            rewardedClose.anyMatches.orEmpty().any { it.contains("text=\"关闭广告\"") },
            "激励视频关闭文案面",
        )

        // ── 误触红线（全组全规则）：matches/anyMatches 里任何含「关闭」的选择器
        //    必须广告上下文锚定；excludeMatches 里的「关闭」是胶囊排除闸（保护性
        //    ——vid close 档用它防误点胶囊），不属于点击目标，豁免本红线。 ──
        val matchSelectors = app.groups.flatMap { g -> g.rules.flatMap { it.matches.orEmpty() + it.anyMatches.orEmpty() } }
        for (sel in matchSelectors) {
            if (sel.contains("关闭")) {
                assertTrue(
                    sel.contains("广告"),
                    "含「关闭」的 matches 必须广告上下文锚定（胶囊钮 desc=\"关闭\" 裸匹配 = 误触退出小程序）：$sel",
                )
            }
        }
        assertTrue(
            matchSelectors.none { it == "[desc=\"关闭\"]" || it == "[text=\"关闭\"]" },
            "绝不裸匹配「关闭」文本/描述（胶囊安全红线）",
        )
        // v9 vid close 档：胶囊排除闸必须在场（desc/text 关闭排除 = 胶囊不可点中）
        val vidCloseRules = app.groups.flatMap { it.rules }.filter { r -> r.matches.orEmpty().any { it.contains("vid*=\"close\"") } }
        assertTrue(vidCloseRules.isNotEmpty(), "v9 两组都必须有 vid close 变体档")
        for (r in vidCloseRules) {
            val ex = r.excludeMatches.orEmpty().joinToString()
            assertTrue(ex.contains("关闭"), "vid close 档必须带胶囊排除闸（excludeMatches 关闭）：$ex")
            assertTrue(r.matches.orEmpty().all { it.contains("width<=130") && it.contains("height<=130") }, "vid close 档必须带小钮尺寸闸（≤130px）")
        }
    }

    /** v8 批次契约（v2.1.40）：云马校园六档（图标钮三面全铺）+ 拼多多安全版
     * （上游 back 组停用后本地接管——无 back 动作红线）。 */
    @Test
    fun v8BatchYunmaIconTiersAndPddSafeVersionContract() {
        val apps = VendorSplashRules.APPS_JSON5.map { VendorSplashRules.parseApp(it)!! }

        // ── 云马校园：六档（与 v2 今日油价同款——左下角圆形 ✕ 无文字形态）──
        val yunma = apps.single { it.id == "cn.com.yunma.school.app" }
        assertEquals("云马校园", yunma.name)
        val yunmaGroup = yunma.groups.single()
        assertEquals("开屏广告", yunmaGroup.name)
        assertTrue(yunmaGroup.rules.single().matches.isNullOrEmpty(), "云马六档 OR 变体必须在 anyMatches")
        val ym = yunmaGroup.rules.single().anyMatches!!
        assertEquals(6, ym.size, "六档选择器")
        assertTrue(ym.any { it.contains("vid*=\"skip\"") }, "vid skip 档（图标钮控件面）")
        assertTrue(ym.any { it.contains("vid*=\"close\"") && it.contains("vid.length<24") }, "vid close 档带长度闸")
        assertTrue(ym.any { it.contains("text*=\"跳过\"") && it.contains("text.length<10") }, "text 跳过档带长度闸")
        assertTrue(ym.any { it.contains("关闭广告") }, "关闭广告显式文案档（绝裸「关闭」——胶囊红线同源）")

        // ── 拼多多安全版：全组全规则绝无 back 动作（#2804 根治红线）──
        val pdd = apps.single { it.id == "com.xunmeng.pinduoduo" }
        assertEquals("拼多多", pdd.name)
        val pddGroup = pdd.groups.single()
        assertEquals("全屏广告-弹窗广告（安全版）", pddGroup.name)
        assertEquals(3, pddGroup.rules.size, "三条结构点击式规则（上游 key:4/5/7 移植）")
        assertTrue(
            pddGroup.rules.all { it.action != "back" },
            "安全版绝无 back 动作（宁可不跳绝不误触）",
        )
        assertTrue(pddGroup.rules.any { it.activityIds?.contains(".ui.activity.HomeActivity") == true }, "Home 菜单结构档")
        assertTrue(pddGroup.rules.any { it.activityIds?.contains(".activity.NewPageMaskActivity") == true }, "Mask 继续拼单档")
        assertTrue(pddGroup.rules.any { it.matches.orEmpty().any { m -> m.contains("ImageView[childCount=0]") } }, "首页图标钮结构档")
    }

    /** v9 批次契约（v2.1.41 · 24h 反馈三连修）：
     *  ① #2816 提速——插屏①跳过文案 actionDelay 归零（命中即点，恢复
     *     「开屏就跳」；v7 的 800ms 是「5秒开屏2秒后才跳过」回归根因）；
     *  ② #2817 变体——两组 vid close 小钮档（≤130px + 胶囊排除闸）+
     *     WebViewUI activity 补入；
     *  ③ #2823 支付宝——上游 667 应用级禁用零触发的官方补盲（六档模板 +
     *     图标 X 结构；resetMatch app 冷启动窗口外语义）。 */
    @Test
    fun v9BatchWechatSpeedupAndAlipayContract() {
        val apps = VendorSplashRules.APPS_JSON5.map { VendorSplashRules.parseApp(it)!! }

        // ── 微信小程序提速（#2816）：插屏①命中即点 ──
        val wechatMini = apps.single { it.id == "com.tencent.mm" && it.groups.any { g -> g.name == "全屏广告-小程序插屏广告" } }
        val interstitial = wechatMini.groups.first { it.name == "全屏广告-小程序插屏广告" }
        val skipRule = interstitial.rules.single { it.key == 0 }
        assertEquals(
            null,
            skipRule.actionDelay,
            "v9 提速红线：跳过文案命中即点（v7 actionDelay=800 是 #2816 回归根因——5秒开屏2秒后才跳过）",
        )
        val gdtRule = interstitial.rules.single { it.key == 2 }
        assertEquals(100L, gdtRule.actionDelay, "GDT X 钮 300→100ms（结构确认后快速点）")

        // ── 支付宝补盲（#2823）：上游应用级禁用的官方替代 ──
        val alipay = apps.single { it.id == "com.eg.android.AlipayGphone" }
        assertEquals("支付宝", alipay.name)
        val group = alipay.groups.single()
        assertEquals("开屏广告", group.name)
        assertEquals(10000L, group.matchTime, "冷启动 10s 窗口")
        assertEquals(1, group.actionMaximum, "单窗一次")
        assertEquals("app", group.resetMatch, "app 锚——窗口外语义（首页/支付页零风险）")
        assertTrue(group.rules.single().matches.isNullOrEmpty(), "支付宝六档 OR 变体必须在 anyMatches")
        val matches = group.rules.single().anyMatches!!
        assertTrue(matches.any { it.contains("text*=\"跳过\"") && it.contains("text.length<10") }, "text 跳过档带长度闸")
        assertTrue(matches.any { it.contains("desc*=\"跳过\"") && it.contains("desc.length<10") }, "desc 跳过档带长度闸")
        assertTrue(matches.any { it.contains("vid*=\"skip\"") && it.contains("clickable=true") }, "vid skip 档")
        assertTrue(matches.any { it.contains("vid*=\"close\"") && it.contains("clickable=true") }, "vid close 档")
        assertTrue(matches.any { it.contains("ImageView") && it.contains("width<130") }, "图标 X 结构档（无字关闭钮）")
    }

    /** v10 批次契约（v2.1.43 · #2915 喜马拉雅开屏补盲）：
     *  全订阅生态扫描实证 667 v664 与 AIsouler 均无喜马拉雅「开屏广告」组
     *  （仅局部/全屏/分段组全挂默认关分类），开屏全靠全局组兜底、未命中
     *  变体零补充。本批次六档全铺 + close 小钮尺寸闸（与荣耀音乐等既有
     *  条目同款纪律——text/desc 长度闸 + matchTime 10s + actionMaximum 1
     *  + resetMatch app）。 */
    @Test
    fun v10BatchXimalayaSplashContract() {
        val apps = VendorSplashRules.APPS_JSON5.map { VendorSplashRules.parseApp(it)!! }
        val ximalaya = apps.single { it.id == "com.ximalaya.ting.android" }
        assertEquals("喜马拉雅", ximalaya.name)
        val group = ximalaya.groups.single()
        assertEquals("开屏广告", group.name, "组名=开屏广告（广告四分类前缀——一键开可见）")
        assertEquals(10000L, group.matchTime, "matchTime 10s 误触红线")
        assertEquals(1, group.actionMaximum, "actionMaximum 1 误触红线")
        assertEquals("app", group.resetMatch, "resetMatch app")
        assertTrue(group.rules.single().matches.isNullOrEmpty(), "喜马拉雅六档 OR 变体必须在 anyMatches")
        val matches = group.rules.single().anyMatches!!
        assertEquals(6, matches.size, "六档全铺（text/desc 跳过 + 精确文案×2 + vid skip/close）")
        assertTrue(matches.any { it.contains("text*=\"跳过\"") && it.contains("text.length<10") }, "text 跳过档带长度闸")
        assertTrue(matches.any { it.contains("desc*=\"跳过\"") && it.contains("desc.length<10") }, "desc 跳过档带长度闸")
        assertTrue(matches.any { it.contains("vid*=\"skip\"") && it.contains("clickable=true") }, "vid skip 档带可点闸")
        assertTrue(matches.any { it.contains("关闭广告") }, "关闭广告文案面")
        val closeTier = matches.single { it.contains("vid*=\"close\"") }
        assertTrue(closeTier.contains("width<=130") && closeTier.contains("height<=130"), "close 小钮尺寸闸 ≤130px（不碰正文长句）")
        assertTrue(closeTier.contains("vid.length<24"), "close vid 长度闸")
    }

    /** v9 微信小程序升级函数契约（upgradeWechatMiniProgramGroupsToV9 纯函数核心）：
     *  组键在 v7 合入时被 normalizeAppGroupKeys 重映射——按组名定位 + 键保号
     *  替换；用户删除/编辑一概尊重。 */
    @Test
    fun v9UpgradeWechatMiniProgramOutcomes() {
        fun legacyWithV7(): RawSubscription {
            // 模拟 v7 批次在老设备的真实落库：朋友圈组先入（占 0/1），小程序组
            // （v7 原文——V7_WECHAT_MINIPROGRAM_JSON5 基线，不是 APPS_JSON5 里
            // 的 v9 修订版）追加（键被重映射为 max+1）
            var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            val momentsEntry = VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") }
            sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(momentsEntry)!!) }.let { (it as SubscriptionEditResult.Success).value }
            sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }
            return sub
        }

        // ① 老设备（v7 已合入、未改动）→ 可升级
        val legacy = legacyWithV7()
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramIn(legacy),
            "v7 原样在场（键已重映射）→ 按组名命中，判定可升级",
        )

        // ② 用户删了两组 → GroupsAbsent（不重建）
        val deleted = legacy.editResult {
            removeAppGroups("com.tencent.mm") { it.name == "全屏广告-小程序插屏广告" || it.name == "全屏广告-小程序激励视频" }
            SubscriptionEditResult.Success(Unit)
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsAbsent, VendorSplashRules.upgradeWechatMiniProgramIn(deleted))

        // ③ 用户只改过一组 → 另一组仍可升级（Upgraded——改动组尊重不覆盖）
        val oneModified = legacy.editResult {
            val app = legacy.apps.single { it.id == "com.tencent.mm" }
            val g = app.groups.first { it.name == "全屏广告-小程序插屏广告" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramIn(oneModified),
            "单组改动：未改的激励组仍应升级（改动组尊重不覆盖——部分升级语义）",
        )
        // ③' 两组全被用户改过 → GroupsModified（一组都不覆盖）
        val bothModified = oneModified.editResult {
            val app = oneModified.apps.single { it.id == "com.tencent.mm" }
            val g = app.groups.first { it.name == "全屏广告-小程序激励视频" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsModified, VendorSplashRules.upgradeWechatMiniProgramIn(bothModified))

        // ④ 无微信应用 → AppAbsent
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.AppAbsent,
            VendorSplashRules.upgradeWechatMiniProgramIn(RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)),
        )
    }

    /** v9 升级落库路径仿真：升级判定 Upgraded 后，单事务键保号替换两组，
     *  升级后 actionDelay 归零 + vid close 档在场。 */
    @Test
    fun v9UpgradeReplacementAppliesSpeedupAtomically() {
        var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        val momentsEntry = VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") }
        val miniEntry = VendorSplashRules.APPS_JSON5.single { it.contains(wechatMiniProgramEntryMarker) }
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(momentsEntry)!!) }.let { (it as SubscriptionEditResult.Success).value }
        // 老设备：v7 原文基线（APPS_JSON5 里已是 v9 修订版）
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }

        // 复刻 upgradeWechatMiniProgramGroupsToV9 的事务体（纯函数部分）
        val v7App = VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!
        val v9App = VendorSplashRules.parseApp(miniEntry)!!
        val app = sub.apps.single { it.id == "com.tencent.mm" }
        val pairs =
            v7App.groups.mapNotNull { v7Group ->
                val stored = app.groups.find { it.name == v7Group.name } ?: return@mapNotNull null
                val v9Group = v9App.groups.find { it.name == v7Group.name } ?: return@mapNotNull null
                if (stored != v7Group.copy(key = stored.key)) return@mapNotNull null
                stored to v9Group
            }
        assertTrue(pairs.isNotEmpty(), "v7 原样在场——两组都可升级")
        val upgraded =
            sub.editResult {
                for ((stored, v9Group) in pairs) {
                    val r = replaceAppGroup(app, stored.key, stored, v9Group.copy(key = stored.key))
                    assertIs<SubscriptionEditResult.Success<*>>(r)
                }
                SubscriptionEditResult.Success(Unit)
            }.let { (it as SubscriptionEditResult.Success).value }

        val after = upgraded.apps.single { it.id == "com.tencent.mm" }
        val inter = after.groups.first { it.name == "全屏广告-小程序插屏广告" }
        assertEquals(null, inter.rules.single { it.key == 0 }.actionDelay, "升级后跳过文案命中即点")
        assertTrue(inter.rules.any { it.matches.orEmpty().any { m -> m.contains("vid*=\"close\"") } }, "升级后 vid close 档在场")
        assertEquals(3, after.groups.size, "组数不变（朋友圈 + 插屏 + 激励）")
        assertEquals(3, after.groups.map { it.key }.toSet().size, "键保号——升级不改键")
    }

    /** v13 朋友圈组默认开启升级契约（upgradeWechatMomentsGroupToV13 纯函数核心）：
     *  #3030/#2969/#2967「朋友圈广告还是跳过不了」终局——存量 v6 enable:false
     *  落库组判定可升级；用户改动/手动开过（#3024 形态）/删除一概尊重不覆盖。 */
    @Test
    fun v13UpgradeWechatMomentsOutcomes() {
        // 模拟存量设备（v2.1.20–v2.1.45）真实落库：v6 朋友圈组（V6 冻结原文，
        // enable:false——不是 APPS_JSON5 里的 v13 版）先入，v7 小程序组追加
        // （键重映射）——与 v9 测试 legacyWithV7 同构，朋友圈组用 V6 基准常量。
        var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V6_WECHAT_MOMENTS_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }

        // ① v6 原样在场（键已被小程序批次重映射）→ 按组名命中，可升级
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMomentsIn(sub),
            "v6 原样在场（enable:false 落库态）→ 按组名命中，判定可升级",
        )

        // ② 用户已在订阅页手动开过 enable（#3024 形态——已自行处置）→ GroupsModified 不覆盖
        val userEnabled =
            sub.editResult {
                val app = sub.apps.single { it.id == "com.tencent.mm" }
                val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
                replaceAppGroup(app, g.key, g, g.copy(enable = true))
            }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMomentsIn(userEnabled),
            "用户手动开过的组与 v6 原文不一致 → 不覆盖（该设备已自行处置）",
        )

        // ③ 用户编辑过组内容（改 desc）→ 同样 GroupsModified 不覆盖
        val userEdited =
            sub.editResult {
                val app = sub.apps.single { it.id == "com.tencent.mm" }
                val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
                replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
            }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsModified, VendorSplashRules.upgradeWechatMomentsIn(userEdited))

        // ④ 用户删除朋友圈组 → GroupsAbsent（不重建）
        val deleted =
            sub.editResult {
                removeAppGroups("com.tencent.mm") { it.name == "分段广告-朋友圈广告" }
                SubscriptionEditResult.Success(Unit)
            }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsAbsent, VendorSplashRules.upgradeWechatMomentsIn(deleted))

        // ⑤ 本地订阅无微信应用 → AppAbsent（不回加）
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.AppAbsent,
            VendorSplashRules.upgradeWechatMomentsIn(RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)),
        )
    }

    /** v13 升级落库路径仿真：升级判定 Upgraded 后，单事务键保号替换——
     *  enable 翻 true + desc 更新，规则内容/组名/键零变化（误触三收紧原样）。 */
    @Test
    fun v13UpgradeReplacementEnablesGroupAtomically() {
        var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V6_WECHAT_MOMENTS_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded, VendorSplashRules.upgradeWechatMomentsIn(sub))

        // 复刻 upgradeWechatMomentsGroupToV13 的事务体（纯函数部分）
        val v6Group = VendorSplashRules.parseApp(VendorSplashRules.V6_WECHAT_MOMENTS_JSON5)!!.groups.single()
        val v13Group = VendorSplashRules.parseApp(VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") })!!.groups.single()
        val app = sub.apps.single { it.id == "com.tencent.mm" }
        val stored = app.groups.single { it.name == v6Group.name }
        assertEquals(stored, v6Group.copy(key = stored.key), "v6 原样在场——比对基准成立")
        val upgraded =
            sub.editResult {
                replaceAppGroup(app, stored.key, stored, v13Group.copy(key = stored.key))
            }.let { (it as SubscriptionEditResult.Success).value }

        val after = upgraded.apps.single { it.id == "com.tencent.mm" }
        assertEquals(3, after.groups.size, "组数不变（朋友圈 + 插屏 + 激励）")
        val moments = after.groups.single { it.name == "分段广告-朋友圈广告" }
        assertEquals(stored.key, moments.key, "键保号——升级不改键")
        assertEquals(true, moments.enable, "升级后朋友圈组默认开启（v13 翻转本体）")
        assertTrue(moments.desc!!.contains("默认开启"), "desc 已更新为默认开口径（含停用指引）")
        // 规则内容零变化（误触三收紧原样）：键集合 + 每条规则与 v6 基准逐项一致
        assertEquals(
            v6Group.rules.map { it.key }.toSet(),
            moments.rules.map { it.key }.toSet(),
            "规则键集合不变（0/1/2/25/50/75/100/101）",
        )
        assertEquals(v6Group.rules, moments.rules, "规则内容字节级一致——升级只翻 enable 与 desc")
        assertEquals(v6Group.activityIds, moments.activityIds, "组级 activityIds 不变（朋友圈三页）")
        assertEquals(v6Group.name, moments.name, "组名不变（按组名定位的锚）")
        // 用户手动开过的形态（v13 判定不覆盖）语义保护断言：比对基准必须含 enable:false
        assertEquals(false, v6Group.enable, "V6 冻结基准保持 enable:false（用户手开态天然落入 GroupsModified 保护）")
    }

    /** v7 双路径合入仿真：老设备（v6 朋友圈已合入）追加新组 + 新设备全量合入。 */
    @Test
    fun v7DualEntryMergePathsBothSucceed() {
        val momentsEntry =
            VendorSplashRules.APPS_JSON5.single { it.contains("分段广告-朋友圈广告") }
        val miniEntry = VendorSplashRules.APPS_JSON5.single { it.contains(wechatMiniProgramEntryMarker) }

        // 路径①老设备：v6 批次已合入（朋友圈组在场）→ 朋友圈条目按设计拒绝 + 小程序条目追加
        var legacy =
            RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        val momentsApp = assertNotNull(VendorSplashRules.parseApp(momentsEntry))
        legacy = legacy.editResult { mergeApp(momentsApp) }.let { it as SubscriptionEditResult.Success }.value
        // 模拟 v7 批次执行：朋友圈条目（同名拒绝）+ 小程序条目（追加）
        val rejected = legacy.editResult { mergeApp(momentsApp) }
        assertIs<SubscriptionEditResult.Rejected>(rejected, "朋友圈条目在老设备上同名拒绝（设计行为）")
        val appended = legacy.editResult { mergeApp(VendorSplashRules.parseApp(miniEntry)!!) }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(appended, "小程序条目必须追加成功（v7 主诉求）")
        val legacyWechat = appended.value.apps.single { it.id == "com.tencent.mm" }
        assertEquals(
            setOf("分段广告-朋友圈广告", "全屏广告-小程序插屏广告", "全屏广告-小程序激励视频"),
            legacyWechat.groups.map { it.name }.toSet(),
            "老设备终态 = 朋友圈 + 插屏 + 激励三组",
        )

        // 路径②新设备：两条目依序全量合入
        var fresh = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        for (entry in listOf(momentsEntry, miniEntry)) {
            val result = fresh.editResult { mergeApp(VendorSplashRules.parseApp(entry)!!) }
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(result, "新设备双条目依序全部成功")
            fresh = result.value
        }
        val freshWechat = fresh.apps.single { it.id == "com.tencent.mm" }
        assertEquals(3, freshWechat.groups.size, "新设备终态三组（键归一化互不冲突）")
        assertEquals(3, freshWechat.groups.map { it.key }.toSet().size, "组键归一化后互不冲突")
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

    /* ───────── v2.1.47 上游误触组治理自愈（governedGroupWrites 纯函数契约）───────── */

    /** 复刻 667 订阅微信/拼多多应用的真实组结构（组名锚定面——键值随上游改版漂移）。 */
    private fun upstream667Fixture() =
        RawSubscriptionParser.parse(
            """
            {
              id: 667, name: 'id667的GKD订阅🚀', version: 667,
              categories: [{key: 0, name: '开屏广告', enable: true}, {key: 8, name: '分段广告', enable: false}],
              apps: [
                {
                  id: 'com.tencent.mm', name: '微信',
                  groups: [
                    {key: 0, name: '分段广告-朋友圈广告', rules: [{matches: '[text="广告"]'}]},
                    {key: 10, name: '开屏广告-微信小程序', rules: [{matches: '[text*="跳过"]'}]}
                  ]
                },
                {
                  id: 'com.xunmeng.pinduoduo', name: '拼多多',
                  groups: [
                    {key: 0, name: '开屏广告', rules: [{matches: '[text*="跳过"]'}]},
                    {key: 2, name: '全屏广告-弹窗广告', rules: [{matches: '[text="关闭"]'}]}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )

    @Test
    fun governanceWritesMissingRowsOnly() {
        // 无既有行 → 两个治理组全部待写（#3075 病灶态：行丢失 → 自愈重建）
        val writes = VendorSplashRules.governedGroupWrites(upstream667Fixture(), emptyList())
        assertEquals(2, writes.size, "微信朋友圈 + 拼多多弹窗两组均缺行 → 均待写")
        val moments = writes.find { it.appId == "com.tencent.mm" }!!
        assertEquals("分段广告-朋友圈广告", moments.groupName)
        assertEquals(0, moments.groupKey, "组键按当前订阅解析（微信朋友圈 = key 0）")
        assertEquals("#2302", moments.issueRef)
        val pdd = writes.find { it.appId == "com.xunmeng.pinduoduo" }!!
        assertEquals(2, pdd.groupKey)
        assertEquals("#2804", pdd.issueRef)
    }

    @Test
    fun governanceRespectsExistingRowsIncludingDeliberateOn() {
        val sub = upstream667Fixture()
        // 行存在（治理写入的 off）→ 不重写（幂等）
        val offRow =
            listOf(li.gkd.db.SubsAppGroupConfig(subsId = 667L, appId = "com.tencent.mm", groupKey = 0, enable = false))
        assertEquals(
            listOf("com.xunmeng.pinduoduo"),
            VendorSplashRules.governedGroupWrites(sub, offRow).map { it.appId },
            "已有 off 行的微信组跳过，仅补缺失的拼多多组",
        )
        // 行存在且 enable=true（用户显式开启）→ 绝不覆盖（用户选择优先）
        val onRow =
            listOf(
                li.gkd.db.SubsAppGroupConfig(subsId = 667L, appId = "com.tencent.mm", groupKey = 0, enable = true),
                li.gkd.db.SubsAppGroupConfig(subsId = 667L, appId = "com.xunmeng.pinduoduo", groupKey = 2, enable = false),
            )
        assertTrue(
            VendorSplashRules.governedGroupWrites(sub, onRow).isEmpty(),
            "显式开启行（enable=true）与既有 off 行都尊重——零写入",
        )
    }

    @Test
    fun governanceHealsKeyDriftAndSkipsAbsentUpstreamGroups() {
        val sub = upstream667Fixture()
        // 键漂移自愈：旧键行（key=7 假设上游改版前朋友圈组键）存在，但当前组
        // 键为 0——旧键行对当前组无效 → 按当前键重写（cleanupConfigs 清掉旧键
        // 行后同样落位）
        val staleKeyRow =
            listOf(li.gkd.db.SubsAppGroupConfig(subsId = 667L, appId = "com.tencent.mm", groupKey = 7, enable = false))
        val writes = VendorSplashRules.governedGroupWrites(sub, staleKeyRow)
        assertTrue(
            writes.any { it.appId == "com.tencent.mm" && it.groupKey == 0 },
            "旧键行不算数——按当前订阅组键解析重写（键漂移自愈）",
        )
        // 其他订阅的行不串门（subsId 隔离）
        val strangerRow =
            listOf(li.gkd.db.SubsAppGroupConfig(subsId = -2L, appId = "com.tencent.mm", groupKey = 0, enable = false))
        assertEquals(
            2,
            VendorSplashRules.governedGroupWrites(sub, strangerRow).size,
            "本地订阅(-2)的行不影响 667 治理判定（subsId 隔离）",
        )
        // 上游删组/删应用 → 按名找不到 → 跳过不报错（豆瓣坐标组先例：组已被
        // 上游作者移除，治理目标自然消解）
        val slimSub =
            RawSubscriptionParser.parse(
                """
                {
                  id: 667, name: 'x', version: 1,
                  apps: [{id: 'com.tencent.mm', name: '微信', groups: [{key: 3, name: '功能类-自动授权登录', rules: [{matches: '[text="登录"]'}]}]}]
                }
                """.trimIndent(),
            )
        assertTrue(
            VendorSplashRules.governedGroupWrites(slimSub, emptyList()).isEmpty(),
            "上游无治理组（朋友圈组被删/改名）→ 零写入零报错",
        )
        // 订阅不在场（667 被删）→ 静默返回
        assertTrue(VendorSplashRules.governedGroupWrites(null, emptyList()).isEmpty())
        // 非 667 订阅 → 不治理
        val otherSub =
            RawSubscriptionParser.parse(
                """
                {
                  id: 86, name: 'x', version: 1,
                  apps: [{id: 'com.tencent.mm', name: '微信', groups: [{key: 0, name: '分段广告-朋友圈广告', rules: [{matches: '[text="广告"]'}]}]}]
                }
                """.trimIndent(),
            )
        assertTrue(VendorSplashRules.governedGroupWrites(otherSub, emptyList()).isEmpty(), "仅治理内嵌 667 订阅")
    }
}
