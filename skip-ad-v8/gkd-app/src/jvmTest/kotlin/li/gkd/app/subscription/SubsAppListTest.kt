package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import li.gkd.db.SubsAppConfig
import li.gkd.db.SubsAppGroupConfig
import li.gkd.db.SubsCategoryConfig

/**
 * v2.1.29（#2431）按应用列表浏览 + 应用级总开关——纯函数核心
 * [SubsCategoryControls.buildAppListJson] 契约测试。
 *
 * 契约（实现头注释）：
 * · 行序 = 应用名字典序跨页稳定（「加载更多」翻页不重不漏）；
 * · effective 计数与 buildAppGroupEntry 同一生效判定
 *   （覆写 > 分类 > 组 enable > true 且组 valid）；
 * · appOverride 三态：null=无覆写 / true=强制启用 / false=整应用停用
 *   （引擎 RuleGroupSummaryBuilder 以 appConfig.enable 过滤应用组快照）；
 * · 分页闸：offset/limit 钳制 + hasMore = 下一页存在 + 空组应用不计入。
 *
 * 夹具复刻 #667 真实形态（作者默认仅开屏广告 enable:true——与
 * SubsCategoryControlsTest 同源结构，保证两套视图口径一致可对照）。
 */
class SubsAppListTest {
    private val fixture =
        RawSubscriptionParser.parse(
            """
            {
              id: 667, name: 'id667的GKD订阅🚀', version: 657,
              categories: [
                {key: 0, name: '开屏广告', enable: true},
                {key: 6, name: '局部广告', enable: false},
                {key: 8, name: '分段广告', enable: false}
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
                    {key: 0, name: '局部广告', rules: [{matches: '[text="广告"]'}]}
                  ]
                },
                {
                  id: 'tv.danmaku.bili', name: '哔哩哔哩',
                  groups: [
                    {key: 0, name: '开屏广告-B站开屏', rules: [{matches: '[text*="跳过"]'}]},
                    {key: 1, name: '分段广告-卡片', rules: [{matches: '[vid="close"]'}]}
                  ]
                },
                {
                  id: 'com.empty.app', name: '空应用',
                  groups: []
                }
              ]
            }
            """.trimIndent(),
        )

    private fun listJson(
        appConfigs: List<SubsAppConfig> = emptyList(),
        groupConfigs: List<SubsAppGroupConfig> = emptyList(),
        categoryConfigs: List<SubsCategoryConfig> = emptyList(),
        offset: Int = 0,
        limit: Int = SubsCategoryControls.APP_LIST_PAGE_SIZE,
    ): String =
        SubsCategoryControls.buildAppListJson(
            subscriptions = listOf(667L to fixture),
            appConfigs = appConfigs,
            groupConfigs = groupConfigs,
            categoryConfigs = categoryConfigs,
            offset = offset,
            limit = limit,
        )

    /** 行抽取：appId → 该行 JSON 片段（断言用）。 */
    private fun rowOf(json: String, appId: String): String =
        json.split("\"appId\":\"").firstOrNull { it.startsWith("$appId\"") }
            ?.let { "\"appId\":\"" + it.substringBefore("},") }
            ?: error("app $appId not in list: $json")

    @Test
    fun sortsByAppNameStablyAndSkipsEmptyApps() {
        val json = listJson()
        // 空组应用不计入（com.empty.app 无规则组）
        assertFalse(json.contains("com.empty.app"), "空组应用不得计入应用清单")
        assertTrue(json.contains("\"total\":3"), "应计 3 款应用（微信/抖音/哔哩哔哩）")
        // Kotlin compareBy(String) = UTF-16 码元序：哔(U+55DC) < 微(U+5FAE) < 抖(U+6296)
        // ——顺序本身不作语义承诺，只作「确定性」契约（同名/翻页稳定）；此处
        // 钉死实际码元序防回归漂移。
        val bili = json.indexOf("哔哩哔哩")
        val wechat = json.indexOf("微信")
        val douyin = json.indexOf("抖音")
        assertTrue(bili in 0 until wechat, "哔哩哔哩(U+55DC) 应排在微信(U+5FAE) 前（码元序）")
        assertTrue(wechat in 0 until douyin, "微信(U+5FAE) 应排在抖音(U+6296) 前（码元序）")
    }

    @Test
    fun effectiveCountsFollowEnginePolicy() {
        // 无任何覆写：微信 = 朋友圈(分类关) + 小程序开屏(分类开) = 1/2 生效
        val wechat = rowOf(listJson(), "com.tencent.mm")
        assertTrue(wechat.contains("\"total\":2"), "微信应计 2 组")
        assertTrue(wechat.contains("\"effective\":1"), "作者默认态微信 1/2 组生效（分类开屏开、分段关）")
        // 抖音：局部广告分类关 = 0/1 生效
        val douyin = rowOf(listJson(), "com.ss.android.ugc.aweme")
        assertTrue(douyin.contains("\"effective\":0"), "分类关应用 0 组生效")
    }

    @Test
    fun categoryOverrideLiftsEffectiveCount() {
        // 用户开「分段广告」分类（#2431 用户场景前置：按类别打开全部软件）
        val json =
            listJson(
                categoryConfigs = listOf(SubsCategoryConfig(enable = true, subsId = 667L, categoryKey = 8)),
            )
        val wechat = rowOf(json, "com.tencent.mm")
        assertTrue(wechat.contains("\"effective\":2"), "分类覆写开后微信 2/2 组生效")
        val bili = rowOf(json, "tv.danmaku.bili")
        assertTrue(bili.contains("\"effective\":2"), "分类覆写开后 B 站 2/2 组生效")
    }

    @Test
    fun groupOverrideBeatsCategoryOff() {
        // 整类关 + 单组覆写开 = 该组仍生效（组级覆写最高优先级）
        val json =
            listJson(
                categoryConfigs = listOf(SubsCategoryConfig(enable = false, subsId = 667L, categoryKey = 0)),
                groupConfigs =
                    listOf(
                        SubsAppGroupConfig(
                            subsId = 667L,
                            appId = "tv.danmaku.bili",
                            groupKey = 0,
                            enable = true,
                        ),
                    ),
            )
        val bili = rowOf(json, "tv.danmaku.bili")
        assertTrue(bili.contains("\"effective\":1"), "开屏分类关 + B站开屏组覆写开 = 1/2 生效（组覆写压过分类）")
    }

    @Test
    fun appOverrideThreeStatesRoundTrip() {
        // 无覆写 = null（常规态）
        assertTrue(rowOf(listJson(), "com.tencent.mm").contains("\"appOverride\":null"))
        // 整应用停用 = false（总开关关——引擎级退出评估）
        val off =
            listJson(
                appConfigs = listOf(SubsAppConfig(subsId = 667L, appId = "com.tencent.mm", enable = false)),
            )
        assertTrue(rowOf(off, "com.tencent.mm").contains("\"appOverride\":false"))
        // 强制启用 = true（未安装也生效——GKD 原生语义）
        val on =
            listJson(
                appConfigs = listOf(SubsAppConfig(subsId = 667L, appId = "com.tencent.mm", enable = true)),
            )
        assertTrue(rowOf(on, "com.tencent.mm").contains("\"appOverride\":true"))
        // 其他应用的覆写行不得串门（subsId+appId 双键隔离）
        assertTrue(rowOf(off, "tv.danmaku.bili").contains("\"appOverride\":null"), "覆写行按 subsId+appId 隔离")
    }

    @Test
    fun paginationClampsAndHasMoreFollows() {
        // limit=2 → 第一页 2 行 + hasMore=true（码元序：哔哩哔哩、微信）
        val page1 = listJson(limit = 2)
        assertTrue(page1.contains("\"total\":3"))
        assertTrue(page1.contains("\"hasMore\":true"))
        val page1Names = listOf("哔哩哔哩", "微信")
        page1Names.forEach { assertTrue(page1.contains(it)) }
        assertFalse(page1.contains("抖音"), "第一页不应含第三行（码元序第三）")
        // offset=2 → 第二页 1 行 + hasMore=false
        val page2 = listJson(offset = 2, limit = 2)
        assertTrue(page2.contains("\"hasMore\":false"))
        assertTrue(page2.contains("抖音"))
        assertFalse(page2.contains("哔哩哔哩"), "第二页不应回吐第一页内容（跨页稳定）")
        // offset 越界钳制到 total → 空页 + hasMore=false（不炸不回绕）
        val beyond = listJson(offset = 99, limit = 5)
        assertTrue(beyond.contains("\"offset\":3"), "offset 应钳制到 total")
        assertTrue(beyond.contains("\"apps\":[]"))
        assertTrue(beyond.contains("\"hasMore\":false"))
        // limit 钳制：0 → 1（防零页/死循环）
        val zeroLimit = listJson(limit = 0)
        assertTrue(zeroLimit.contains("\"hasMore\":true"), "limit=0 钳制为 1——至少一行可读")
    }

    @Test
    fun sameNameAppsFallBackToPackageOrder() {
        // 同名应用（不同订阅来源常见）以包名字典序兜底——顺序确定性契约
        val twin =
            RawSubscriptionParser.parse(
                """
                {
                  id: 667, name: 's', version: 1,
                  apps: [
                    {id: 'com.zzz.app', name: '同款', groups: [{key: 0, name: '开屏广告', rules: [{matches: '[text*="跳过"]'}]}]},
                    {id: 'com.aaa.app', name: '同款', groups: [{key: 0, name: '开屏广告', rules: [{matches: '[text*="跳过"]'}]}]}
                  ]
                }
                """.trimIndent(),
            )
        val json =
            SubsCategoryControls.buildAppListJson(
                subscriptions = listOf(667L to twin),
                appConfigs = emptyList(),
                groupConfigs = emptyList(),
                categoryConfigs = emptyList(),
                offset = 0,
                limit = 30,
            )
        val aaa = json.indexOf("com.aaa.app")
        val zzz = json.indexOf("com.zzz.app")
        assertTrue(aaa in 0 until zzz, "同名应用按包名字典序稳定排序")
        assertEquals(2, Regex("\"appId\":\"").findAll(json).count(), "同名双包各占一行")
    }
}
