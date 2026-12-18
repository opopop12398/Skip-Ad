package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import li.gkd.db.SubsCategoryConfig

/**
 * v2.1.12 订阅分类开关测试（#2165/#2166 实锤驱动——CLAUDE.md §三十六）。
 *
 * 契约（SubsCategoryControls 头注释）：
 *   · 分类三态语义 = GKD 原生 CategorySetting（on=强制开/off=强制关/follow=恢复作者默认）；
 *   · 生效优先级：用户覆写 > 作者默认 > true（RuleGroupPolicy.getGroupConfiguredEnabled 同源）；
 *   · 组→分类归属 = RawSubscription.getCategory 同款组名前缀匹配（引擎侧同源）；
 *   · JSON 形态：authorDefault/override 可为 null，effective 恒为布尔。
 *
 * 病灶存在性证明：以今日真实订阅（#667 作者默认只开「开屏广告」）的结构
 * 复刻夹具——作者默认关闭的分类在无覆写时 effective=false（#2165 朋友圈
 * 广告「功能不存在」感知的病灶本体），覆写后立即翻转。
 */
class SubsCategoryControlsTest {
    /** 复刻 #667 订阅分类结构（今日实锤：仅开屏广告 enable:true，其余全 false）。 */
    private val fixture =
        RawSubscriptionParser.parse(
            """
            {
              id: 667, name: 'id667的GKD订阅🚀', version: 654,
              categories: [
                {key: 0, name: '开屏广告', enable: true},
                {key: 6, name: '局部广告', enable: false},
                {key: 8, name: '分段广告', enable: false},
                {key: 9, name: '功能类', enable: false},
                {key: 12, name: '未设默认'}
              ],
              globalGroups: [
                {key: 0, name: '开屏广告-全局', rules: [{matches: '[text*="跳过"]'}]}
              ],
              apps: [
                {
                  id: 'com.tencent.mm', name: '微信',
                  groups: [
                    {key: 0, name: '分段广告-朋友圈广告', rules: [{matches: '[text="广告"]'}]},
                    {key: 1, name: '开屏广告-微信小程序', rules: [{matches: '[text*="跳过"]'}]}
                  ]
                },
                {
                  id: 'com.ss.android.ugc.aweme', name: '抖音',
                  groups: [
                    {key: 0, name: '局部广告', rules: [{matches: '[text="广告"]'}]},
                    {key: 1, name: '功能类-自动滑过', rules: [{matches: '[text="下一个"]'}]}
                  ]
                },
                {
                  id: 'tv.danmaku.bili', name: '哔哩哔哩',
                  groups: [
                    {key: 0, name: '分段广告-动态推荐广告卡片', enable: false, rules: [{matches: '[text="广告"]'}]},
                    {key: 1, name: '分段广告-视频及搜索卡片广告', enable: false, rules: [{matches: '[vid="close"]'}]}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )

    private fun entry(configs: List<SubsCategoryConfig> = emptyList()) =
        SubsCategoryControls.buildSubscriptionEntry(667L, "id667的GKD订阅🚀", 654, fixture, configs)

    private fun categoriesOf(json: String): Map<String, String> {
        val body = json.substringAfter("\"categories\":[{").substringBeforeLast("}]")
        return body.split("},{").associate { item ->
            val name = item.substringAfter("\"name\":\"").substringBefore("\"")
            name to item
        }
    }

    @Test
    fun authorDisabledCategoriesAreOffWithoutOverride() {
        val cats = categoriesOf(entry())
        // 病灶存在性证明：作者默认关闭的分类 effective=false（朋友圈广告不跳过的本体）
        assertTrue("分段广告" in cats, "夹具必须含分段广告分类")
        assertTrue(cats.getValue("分段广告").contains("\"authorDefault\":false"), "作者默认应回读为 false")
        assertTrue(cats.getValue("分段广告").contains("\"override\":null"), "无覆写时 override=null")
        assertTrue(cats.getValue("分段广告").contains("\"effective\":false"), "作者默认关 = 生效关")
        assertTrue(cats.getValue("局部广告").contains("\"effective\":false"))
        assertTrue(cats.getValue("功能类").contains("\"effective\":false"))
        // 作者默认开的分类生效开
        assertTrue(cats.getValue("开屏广告").contains("\"effective\":true"))
        // 未设 enable 的分类默认开（GKD 语义：enable 缺省 = true）
        assertTrue(cats.getValue("未设默认").contains("\"authorDefault\":null"))
        assertTrue(cats.getValue("未设默认").contains("\"effective\":true"))
    }

    @Test
    fun overrideBeatsAuthorDefaultAndFollowRestoresIt() {
        // 覆写开（#2165 用户诉求：打开朋友圈广告）→ effective 翻转
        val overridden = categoriesOf(
            entry(listOf(SubsCategoryConfig(enable = true, subsId = 667L, categoryKey = 8))),
        )
        assertTrue(overridden.getValue("分段广告").contains("\"override\":true"))
        assertTrue(overridden.getValue("分段广告").contains("\"effective\":true"), "覆写开必须压过作者默认关")
        // 覆写关（用户主动停用作者默认开的分类）
        val forcedOff = categoriesOf(
            entry(listOf(SubsCategoryConfig(enable = false, subsId = 667L, categoryKey = 0))),
        )
        assertTrue(forcedOff.getValue("开屏广告").contains("\"override\":false"))
        assertTrue(forcedOff.getValue("开屏广告").contains("\"effective\":false"), "覆写关必须压过作者默认开")
        // 其它订阅的覆写行不得串门（subsId 隔离）
        val stranger = categoriesOf(
            entry(listOf(SubsCategoryConfig(enable = true, subsId = 86L, categoryKey = 8))),
        )
        assertTrue(stranger.getValue("分段广告").contains("\"override\":null"), "其他订阅的覆写行不可见（subsId 隔离）")
        assertTrue(stranger.getValue("分段广告").contains("\"effective\":false"))
    }

    @Test
    fun groupAndAppCountsFollowEngineCategoryMapping() {
        val cats = categoriesOf(entry())
        // 组→分类归属 = 组名前缀匹配（getCategory 同源）：分段广告 = 微信朋友圈 1 组 + B站卡片 2 组 = 3 组 2 应用
        assertTrue(cats.getValue("分段广告").contains("\"groups\":3"), "分段广告应计入 3 组（朋友圈 + B站卡片×2）")
        assertTrue(cats.getValue("分段广告").contains("\"apps\":2"))
        // 局部广告 = 抖音 1 组；功能类 = 抖音 1 组
        assertTrue(cats.getValue("局部广告").contains("\"groups\":1"))
        assertTrue(cats.getValue("功能类").contains("\"groups\":1"))
        // 开屏广告 = 全局组 1 + 微信小程序组 1 = 2 组，1 款应用（全局组不计应用数）
        assertTrue(cats.getValue("开屏广告").contains("\"groups\":2"), "开屏广告 = 全局组 + 微信小程序组")
        assertTrue(cats.getValue("开屏广告").contains("\"apps\":1"))
        // 无规则组的分类计数为零（H5 显示「本订阅此分类暂无规则」）
        assertTrue(cats.getValue("未设默认").contains("\"groups\":0"))
        assertTrue(cats.getValue("未设默认").contains("\"apps\":0"))
    }

    /* ───────── v2.1.12 组级开关（#2166 B站卡片实锤：作者在组级也设了 enable:false）───────── */

    private fun biliCardGroup(override: Boolean?, categoryOverride: Boolean? = null): String {
        val category = fixture.categories.first { it.name == "分段广告" }
        val categoryConfig =
            categoryOverride?.let { SubsCategoryConfig(enable = it, subsId = 667L, categoryKey = category.key) }
        val group = fixture.apps.first { it.id == "tv.danmaku.bili" }.groups[0]
        return SubsCategoryControls.buildAppGroupEntry(667L, "tv.danmaku.bili", group, override, category, categoryConfig)
    }

    @Test
    fun categoryOverrideMasksGroupLevelAuthorDefault() {
        // 引擎真实语义（getGroupConfiguredEnabled 链）：分类覆写行遮蔽组级默认——
        // 分类覆写开 + 组级作者默认关（无组覆写）= 生效开（分类开关是批量强制面）
        val g = biliCardGroup(override = null, categoryOverride = true)
        assertTrue(g.contains("\"authorDefault\":false"), "组级作者默认关应回读（作者建议提示）")
        assertTrue(g.contains("\"override\":null"), "无组覆写")
        assertTrue(g.contains("\"effective\":true"), "分类覆写开遮蔽组级默认关——引擎链真实语义")
        // 分类作者默认关（无覆写）→ 组级默认不再被咨询，直接关
        val g0 = biliCardGroup(override = null, categoryOverride = null)
        assertTrue(g0.contains("\"effective\":false"), "分类作者默认关 = 整类关（组级字段不再被咨询）")
    }

    @Test
    fun groupOverrideBeatsCategoryDefaultOff() {
        // 组覆写开压过分类默认关（组配置最高优先级——精确开单个组而不动整类）
        val g = biliCardGroup(override = true, categoryOverride = null)
        assertTrue(g.contains("\"override\":true"))
        assertTrue(g.contains("\"effective\":true"), "分类默认关 + 组覆写开 = 生效开")
        assertTrue(g.contains("\"wasOverridden\":true"), "覆写行必须亮「恢复默认」")
        // 组覆写关压过分类覆写开（批量开后关掉单个易误触组——精确止损面）
        val g2 = biliCardGroup(override = false, categoryOverride = true)
        assertTrue(g2.contains("\"effective\":false"), "分类覆写开 + 组覆写关 = 生效关（组配置最高优先级）")
        // 无覆写不得出现恢复默认按钮
        val g3 = biliCardGroup(override = null, categoryOverride = null)
        assertTrue(!g3.contains("wasOverridden"), "无覆写不得出现恢复默认按钮")
    }

    @Test
    fun groupEntryCarriesCategoryNameAndValidity() {
        val g = biliCardGroup(override = null, categoryOverride = null)
        assertTrue(g.contains("\"categoryName\":\"分段广告\""), "所属分类必须回显（H5 展示「分类：分段广告」）")
        assertTrue(g.contains("\"valid\":true"), "合法组 valid=true")
        assertTrue(g.contains("\"groupKey\":0"))
        assertTrue(g.contains("\"appId\":\"tv.danmaku.bili\""))
    }

    @Test
    fun jsonShapeIsStableAndEscaped() {
        val json = entry()
        assertTrue(json.startsWith("{\"id\":667,"), "条目以订阅 id 开头")
        assertTrue(json.contains("\"name\":\"id667的GKD订阅🚀\""), "订阅名（含 emoji）必须正常转义存活")
        assertTrue(json.contains("\"version\":654"))
        // 分类按 key 升序（开屏广告 key=0 在最前——H5 首行即作者默认开的分类）
        val firstCat = json.substringAfter("\"categories\":[{").substringBefore(",\"name")
        assertEquals("\"key\":0", firstCat, "分类按 key 升序排列")
    }

    /* ───────── v2.1.47 本地订阅盲区修复（一键开 + 可管理面）───────── */

    /** 本地订阅 #−2 形状（无 categories，VendorSplashRules + 自定义规则载体）。 */
    private val localFixture =
        RawSubscriptionParser.parse(
            """
            {
              id: -2, name: '本地订阅', version: 19,
              apps: [
                {
                  id: 'com.tencent.mm', name: '微信',
                  groups: [
                    {key: 0, name: '分段广告-朋友圈广告', enable: true, rules: [{matches: '[text="广告"]'}]},
                    {key: 1, name: '全屏广告-小程序插屏广告', rules: [{matches: '[text*="跳过"]'}]},
                    {key: 2, name: '开屏广告', rules: [{matches: '[text*="跳过"]'}]},
                    {key: 3, name: '功能类-自动授权登录', rules: [{matches: '[text="登录"]'}]}
                  ]
                },
                {
                  id: 'com.example.app', name: '示例',
                  groups: [
                    {key: 0, name: '我的规则', rules: [{matches: '[text="确定"]'}]}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )

    @Test
    fun localAdGroupsClassifiedByNamePrefixFallback() {
        // 病灶回归钉：本地订阅无 categories → getCategory 恒 null → 旧判定恒 false
        // （v2.1.46 批次 v13 复盘归档的「一键开也够不着它」盲区本体）
        val wechat = localFixture.apps.first { it.id == "com.tencent.mm" }
        val moments = wechat.groups.first { it.name == "分段广告-朋友圈广告" }
        assertTrue(
            SubsCategoryControls.isAdCategoryGroup(localFixture, moments),
            "本地广告组（分段广告-朋友圈广告 v13）必须被一键开识别（组名前缀兜底）",
        )
        assertTrue(
            SubsCategoryControls.isAdCategoryGroup(
                localFixture,
                wechat.groups.first { it.name == "全屏广告-小程序插屏广告" },
            ),
            "本地全屏广告组（小程序 v9）必须被识别",
        )
        assertTrue(
            SubsCategoryControls.isAdCategoryGroup(localFixture, wechat.groups.first { it.name == "开屏广告" }),
            "本地开屏组必须被识别",
        )
        // 非广告面一概不碰（GKD 作者默认语义原样尊重）
        assertFalse(
            SubsCategoryControls.isAdCategoryGroup(localFixture, wechat.groups.first { it.name == "功能类-自动授权登录" }),
            "功能类组不得被一键开批量开启",
        )
        assertFalse(
            SubsCategoryControls.isAdCategoryGroup(
                localFixture,
                localFixture.apps.first { it.id == "com.example.app" }.groups.first(),
            ),
            "用户自定义组（无广告前缀）不得被批量开启",
        )
    }

    @Test
    fun remoteClassificationStaysCategoryBasedAndFallbackIsGated() {
        // 远程订阅（有 categories）：分类归属判定原样——667 朋友圈组经「分段广告」分类识别
        val wechat = fixture.apps.first { it.id == "com.tencent.mm" }
        assertTrue(
            SubsCategoryControls.isAdCategoryGroup(fixture, wechat.groups.first { it.name == "分段广告-朋友圈广告" }),
            "667 朋友圈组按分类（分段广告）识别——既有语义",
        )
        val douyin = fixture.apps.first { it.id == "com.ss.android.ugc.aweme" }
        assertFalse(
            SubsCategoryControls.isAdCategoryGroup(fixture, douyin.groups.first { it.name == "功能类-自动滑过" }),
            "功能类分类组不识别",
        )
        // 兜底必须有 categories.isEmpty() 门：有分类体系的订阅里，名字不落任何
        // 分类的组（如「其他-xxx」）不得仅凭组名前缀被批量开——保守面
        val orphan =
            RawSubscriptionParser.parse(
                """
                {
                  id: 667, name: 'x', version: 1,
                  categories: [{key: 0, name: '开屏广告', enable: true}],
                  apps: [{id: 'a.b', name: 'A', groups: [{key: 0, name: '全屏广告-漏网', rules: [{matches: '[text="x"]'}]}]}]
                }
                """.trimIndent(),
            )
        assertFalse(
            SubsCategoryControls.isAdCategoryGroup(orphan, orphan.apps.first().groups.first()),
            "有分类体系的订阅中不落分类的组不走组名兜底（门控 categories.isEmpty()）",
        )
    }

    @Test
    fun manageableItemsIncludeLocalAndExcludeDisabled() {
        // v2.1.47：本地订阅 #−2 并入按应用搜索/浏览（日志页「禁用」的恢复入口补全）
        val items =
            listOf(
                li.gkd.db.SubsItem(id = 667L, enable = true, order = 1),
                li.gkd.db.SubsItem(id = -2L, enable = true, order = 0),
                li.gkd.db.SubsItem(id = 86L, enable = false, order = 2),
            )
        val manageable = SubsCategoryControls.manageableSubsItems(items)
        assertEquals(2, manageable.size, "仅启用中的远程 + 本地订阅可管理")
        assertTrue(manageable.any { it.id == -2L }, "本地订阅 #−2 必须可见（单向门修复）")
        assertTrue(manageable.any { it.id == 667L })
        assertTrue(manageable.none { it.id == 86L }, "已停用订阅不可管理")
    }

    @Test
    fun localGroupEntryEffectiveFollowsOverrideChainWithoutCategory() {
        // 本地组（无分类参与）的生效链钉死：组覆写 > 组 enable > true——
        // 用户日志页「禁用」后 override=false 生效关；「恢复默认」清覆写后
        // 回到组默认（v13 朋友圈 enable=true → 生效开）——恢复路径语义
        val moments = localFixture.apps.first { it.id == "com.tencent.mm" }.groups.first()
        val off =
            SubsCategoryControls.buildAppGroupEntry(-2L, "com.tencent.mm", moments, overrideEnable = false, category = null, categoryConfig = null)
        assertTrue(off.contains("\"effective\":false"), "组覆写关 = 生效关（压过组默认开）")
        assertTrue(off.contains("\"wasOverridden\":true"), "覆写行必须亮「恢复默认」")
        val restored =
            SubsCategoryControls.buildAppGroupEntry(-2L, "com.tencent.mm", moments, overrideEnable = null, category = null, categoryConfig = null)
        assertTrue(restored.contains("\"override\":null"), "恢复默认 = 覆写清空")
        assertTrue(restored.contains("\"effective\":true"), "v13 组默认开——恢复默认后生效开（朋友圈 v13 口径）")
    }

    /* ───────── v2.1.47（#2913 后续轮）：订阅条目 removable 字段（H5 删除入口渲染依据）───────── */

    @Test
    fun subscriptionEntryCarriesRemovableFlag() {
        // 667（现行种子）→ removable=false：H5 不渲染删除入口（保护规则单一事实源）
        val seedEntry = entry()
        assertTrue(seedEntry.contains("\"removable\":false"), "现行种子 667 不可删（removable=false）")
        // 86（历史孤儿——#2913 病灶行）→ removable=true：H5 渲染删除入口
        val orphanEntry =
            SubsCategoryControls.buildSubscriptionEntry(86L, "奥怪的GKD订阅", 89, fixture, emptyList())
        assertTrue(orphanEntry.contains("\"removable\":true"), "历史孤儿 86 可删（removable=true）")
        // 本地订阅（#−2）→ removable=false
        val localEntry =
            SubsCategoryControls.buildSubscriptionEntry(-2L, "本地订阅", 19, fixture, emptyList())
        assertTrue(localEntry.contains("\"removable\":false"), "本地订阅 #−2 不可删")
    }
}
