package li.gkd.app.subscription

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.db.SubscriptionIds

/**
 * v2.1.1 厂商预装应用官方补充规则（12h 反馈驱动 · 2026-12-03）。
 *
 * ## 背景（12h 反馈实证 #2105/#2107/#2108/#2020）
 *
 * 荣耀预装三件套（音乐/视频/运动健康）与飞鸟听书的开屏广告不跳过——
 * 两枚内嵌三方订阅（#86 aoguai / #667 Lin-arm 最新版 v89/v652）均不覆盖
 * 这些应用；667 的「开屏广告-全局」全局组对厂商预装系统应用默认
 * matchSystemApp=false 不生效。三方订阅仓库不可控（提规则靠 PR 排期），
 * 官方本地订阅补充规则是唯一可控兜底路径。
 *
 * ## 合入语义（本地订阅 #−2 = 用户所有权的规则面）
 *
 * - 仅**追加缺失**的应用条目（SubscriptionEditor.mergeApp：目标应用不存在
 *   → 整条新增；已存在 → 追加组，组名重复即拒绝跳过该应用——用户已有
 *   同名组时绝不覆盖）；
 * - 用户可在订阅页自由查看/停用/删除这些规则（本地订阅可见可编辑）；
 * - 一次性守卫（App.kt 持久化标记 merged_v{N}）：同版本只合入一次，
 *   用户删除后本版本不再强制回加；RULES_VERSION 抬升才合入新批次。
 * - 「卫士最多只保留两个订阅规则」（CLAUDE.md §二）指远端订阅源——本地
 *   订阅是官方补充面，不占远端名额。
 *
 * ## 规则设计
 *
 * 对齐社区订阅开屏组惯例：matchTime 10s + actionMaximum 1 + resetMatch app
 * + fastQuery；命中三档：文本「跳过」（长度<10 防误吃正文）/ desc 含跳过 /
 * vid 含 skip 且可点。应用级规则不受全局组 matchSystemApp 门控。
 */
object VendorSplashRules {
    /** 规则批次版本：抬升 = 向存量设备合入新一批应用（App.kt 守卫键联动）。
     *  v3（v2.1.14）：智联招聘（原奥怪订阅 #86 独有条目——订阅单源化移植，
     *  作者默认关语义原样保留，见 EmbeddedSubscriptions v2.1.14 注释）。 */
    const val RULES_VERSION = 3

    /**
     * v2 批次新应用选择器六档（#2154/#2155 实锤后加固）：前三档文字面（跳过
     * 包含 <10 / 关闭全等 / 关闭描述包含 <6），后三档控件面（vid skip/close
     * 且可点）——「左下角图标关闭钮」（#2154：uni-app DCloud 内嵌开屏，无文字
     * 只有图标/vid）与「无跳过字样的开屏」（#2155：正气 407 轮 not_matched）
     * 都在射程。关闭档刻意收窄（全等/长度<6）：防误吃正文里的「关闭」长句。
     */

    /** 官方补充应用清单（JSON5 应用对象——经 SubscriptionInputParser 标准校验链）。 */
    val APPS_JSON5: List<String> =
        listOf(
            // 荣耀音乐（#2108 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.cloudmusic',
              name: '荣耀音乐',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀视频（#2107 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.youku.video',
              name: '荣耀视频',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀运动健康（#2105 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.health',
              name: '荣耀运动健康',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 飞鸟听书（#2020 实锤：开屏广告无法跳过 · HONOR PTP-AN10——
            // 用户侧 aoguai v89 的兜底查询曾命中，最新订阅已无该应用条目）
            """
            {
              id: 'cn.longniu.pages',
              name: '飞鸟听书',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 今日油价（#2154 实锤：广告没跳过 · 关闭窗口在左下角就不会进行关闭 ·
            // vivo V2547DA——uni-app/DCloud 内嵌开屏（io.dcloud.PandoraEntryActivity），
            // 18 轮评估全未命中：三方订阅只覆盖了优量汇 PortraitADActivity 变体）
            """
            {
              id: 'com.chuange.youjia',
              name: '今日油价',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2154)：点击跳过/关闭（含左下角图标钮）',
                matchTime: 10000,
                actionMaximum: 1,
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
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 正气（#2155 实锤：广告没跳过 · HONOR BKQ-AN90——com.yxl.medicinemanager
            // 407 轮评估全未命中：两枚三方订阅均无该应用条目，全局组也追不上其布局）
            """
            {
              id: 'com.yxl.medicinemanager',
              name: '正气',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2155)：点击跳过/关闭',
                matchTime: 10000,
                actionMaximum: 1,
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
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 智联招聘（v2.1.14 订阅单源化移植：原奥怪订阅 #86 v89 唯一不被 667
            // 覆盖的应用——两组规则在奥怪内即作者默认关 enable:false，移植后语义
            // 原样保留（默认关，需用户在规则页手动开启），零误触面变化）
            """
            {
              id: 'com.zhaopin.social',
              name: '智联招聘',
              groups: [
                {
                  key: 2,
                  name: '局部广告-我的页面卡片广告',
                  desc: '官方补充规则(v3)：关闭我的页面卡片广告（默认关，按需开启）',
                  enable: false,
                  fastQuery: true,
                  activityIds: 'com.zhaopin.social.homepage.ZSC_MainTabActivity',
                  rules: [{
                    matches: '[id="com.zhaopin.social:id/rl_banner_close"][visibleToUser=true][clickable=true]',
                  }],
                },
                {
                  key: 3,
                  name: '全屏广告-社区页面弹窗广告',
                  desc: '官方补充规则(v3)：关闭社区页弹窗推广（默认关，按需开启）',
                  enable: false,
                  activityIds: ['com.zhaopin.social.homepage.ZSC_MainTabActivity'],
                  rules: [{
                    matches: 'ImageView[clickable=true&&focusable=true] < FrameLayout + FrameLayout > ImageView[clickable=false&&focusable=false]',
                  }],
                },
              ],
            }
            """.trimIndent(),
        )

    /** 单条应用 JSON5 → RawApp（标准校验链：选择器语法/组名/键规范化）。 */
    fun parseApp(source: String): RawSubscription.RawApp? {
        val parser =
            when (val parsed = SubscriptionInputParser.parse(source)) {
                is SubscriptionEditResult.Rejected -> return null
                is SubscriptionEditResult.Success -> parsed.value
            }
        return when (val app = parser.parseApp()) {
            is SubscriptionEditResult.Rejected -> null
            is SubscriptionEditResult.Success -> app.value
        }
    }

    data class MergeOutcome(
        val mergedApps: List<String>,
        /** 已有同名组（用户规则在场）而跳过的应用。 */
        val skippedApps: List<String>,
        val rejectedApps: List<String>,
    ) {
        val isEmpty: Boolean
            get() = mergedApps.isEmpty() && skippedApps.isEmpty() && rejectedApps.isEmpty()
    }

    /**
     * 合入本地订阅（订阅库已就绪后调用；App.kt 负责一次性守卫）。
     * 逐条 mergeApp：解析失败/组名冲突 → 跳过该应用记录在案，绝不中断批次。
     */
    suspend fun mergeIntoLocalSubscription(): MergeOutcome =
        withContext(Dispatchers.IO) {
            val merged = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            val rejected = mutableListOf<String>()
            for (source in APPS_JSON5) {
                val app = parseApp(source)
                if (app == null) {
                    rejected.add(source.lineSequence().firstOrNull { it.contains("id:") }?.trim() ?: "?")
                    continue
                }
                try {
                    when (
                        val result =
                            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { subscription ->
                                subscription.editResult { mergeApp(app) }
                            }
                    ) {
                        is SubscriptionEditResult.Rejected -> skipped.add(app.id)
                        is SubscriptionEditResult.Success -> {
                            if (result.value) merged.add(app.id)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 订阅库异常态（快照 Failure 等）：跳过该应用，绝不中断批次
                    rejected.add(app.id)
                }
            }
            MergeOutcome(merged, skipped, rejected)
        }

    /** 合入结果引擎日志（一条汇总——遵循日志简约纪律，不逐应用刷屏）。 */
    fun logOutcome(outcome: MergeOutcome) {
        if (outcome.isEmpty) return
        val parts = mutableListOf<String>()
        if (outcome.mergedApps.isNotEmpty()) {
            parts.add("新增 " + outcome.mergedApps.size + " 款：" + outcome.mergedApps.joinToString("、"))
        }
        if (outcome.skippedApps.isNotEmpty()) {
            parts.add("跳过 " + outcome.skippedApps.size + " 款（已有同名规则组，不覆盖）")
        }
        if (outcome.rejectedApps.isNotEmpty()) {
            parts.add("解析失败 " + outcome.rejectedApps.size + " 款")
        }
        EngineEventLogWriter.log(
            kind = "vendor_rules_merged",
            message =
                "📦 厂商预装应用补充规则已合入本地订阅（批次 v$RULES_VERSION）：" +
                    parts.joinToString("；") + "——可在订阅页查看或删除",
        )
    }
}
