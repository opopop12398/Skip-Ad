package li.gkd.app.subscription

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.rule.CategorySetting
import li.gkd.app.rule.RuleGroupConfigService
import li.gkd.app.state.Loadable
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds

/**
 * v2.1.12 订阅分类开关（H5 桥接核心）——#2165/#2166 实锤驱动。
 *
 * ## 病灶（今日全量反馈扫描定位，CLAUDE.md §三十六）
 * 社区订阅（#86 奥怪 / #667 id667）作者在 categories 里**默认只启用「开屏广告」**
 * （局部广告/全屏广告/分段广告/更新提示/权限提示/功能类等全部 enable:false）——
 * 这是 GKD 生态的作者侧默认，GKD App 用户靠「订阅详情 → 分类开关」自行启用。
 * 本产品 v2.x 的 H5 界面只有订阅状态展示、**没有任何分类开关入口**：用户
 * 看到的是「朋友圈广告没有跳过（#2165）」「除了开屏弹窗其它规则不触发（#2166）」
 * ——规则在库、引擎在跑、组被作者默认关停，且用户无处可开。设备日志实证：
 * 多台设备「已停用组」59/36/30/20/10 组不等，全部命中该模式。
 *
 * ## 语义（GKD 对齐，不自创）
 * · 分类三态：跟随订阅默认（删除覆写行）/ 强制开 / 强制关——与 GKD 原生
 *   SubsCategoryPage 的 CategorySetting 完全同一套底层（RuleGroupConfigService
 *   .setCategorySetting → SubsCategoryConfig 表）；
 * · 生效优先级：用户覆写 > 作者默认 > 组自身 enable > true（RuleGroupPolicy
 *   .getGroupConfiguredEnabled 原样）；
 * · 写入后引擎自动刷新（SubscriptionConfigStore.observe → ruleGroupState
 *   全响应式链，无需手动触发）。
 *
 * ## 线程纪律（v7.15.0 桥线程纪律）
 * listJson 只做短查（订阅快照 + 配置快照，均在内存/轻 DB 读）；写操作由
 * 桥层 async 转发（本对象只提供 suspend 函数，不阻塞 JavaBridge 线程）。
 */
object SubsCategoryControls {
    /** H5 动作语义：on=强制开 · off=强制关 · follow=恢复作者默认（删覆写）。 */
    private const val ACTION_ON = "on"
    private const val ACTION_OFF = "off"
    private const val ACTION_FOLLOW = "follow"

    /** 单订阅分类条目上限保险丝（防御异常订阅撑爆 H5 列表——正常 ≤11 类）。 */
    private const val MAX_CATEGORIES = 32

    /** 应用搜索结果上限（667 级订阅 2000+ 应用——搜索命中也需封顶防撑爆）。 */
    private const val MAX_SEARCH_APPS = 8

    /* v2.1.29（#2431 按应用列表浏览 + 应用级总开关）：分页浏览页大小——
     * 667 级订阅 2000+ 应用整表下发会撑爆 H5 列表与 JSON 体，走
     * offset/limit 分页（每页 30 应用 + hasMore 续拉），与搜索的
     * MAX_SEARCH_APPS 封顶同一防御口径。 */
    internal const val APP_LIST_PAGE_SIZE = 30

    /**
     * v2.1.43 应用广告规则一键开（#2902/#2901/#2882/#2897 微信全家桶实锤
     * 驱动——「微信所有都用不了」的根因即广告类分类默认关 + 逐组翻开关
     * 对普通用户不可发现）。
     *
     * 语义（GKD 订阅详情逐组开关的批量形态，不自创）：
     * · 只覆写**广告类**四分类（开屏广告/局部广告/全屏广告/分段广告）的
     *   组为强制开（组级覆写最高优先级——分类默认关压不住）；
     * · 功能类/青少年模式/更新提示/权限提示/通知提示/评价提示**一概不碰**
     *   （自动支付、自动发原图等主动操作型规则与误触风险面留给用户逐组
     *   自主开启——GKD 作者默认语义原样尊重）；
     * · 组不 valid（编译失败）跳过；已覆写开的组幂等跳过（不重写）；
     * · 底层与 [setGroupJson] 同一 [RuleGroupConfigService.setSetting] 链
     *   （事务 + 引擎响应式刷新）。
     */
    private val AD_CATEGORY_PREFIXES = listOf("开屏广告", "局部广告", "全屏广告", "分段广告")

    /**
     * v2.1.47：广告类分组判定（[enableAppAdGroupsJson] 的组筛选核心，纯函数直测）。
     *
     * · 有分类体系的订阅（667 等）：组按分类归属判定（[RawSubscription.getCategory]
     *   组名前缀匹配 → 分类名前缀 ∈ [AD_CATEGORY_PREFIXES]）——既有语义原样；
     * · 无分类体系的订阅（本地 #−2）：**组名前缀 ∈ [AD_CATEGORY_PREFIXES] 兜底**。
     *   病灶（v2.1.46 批次 v13 复盘已归档的盲区，「一键开也够不着它」）：本地订阅
     *   无 categories → getCategory 恒 null → 旧判定对本地组恒 false → 一键开对
     *   全部本地广告组（朋友圈 v13 / 豆瓣 v7 / 微信小程序 v9 / 荣耀三件…）恒 skip。
     *   v13 只翻了朋友圈的默认值，用户经日志页「禁用」或组级覆写停掉其它本地组后，
     *   一键开无法回开（且分类覆开压不过组级覆关——覆写优先级链决定）。本兜底
     *   只在订阅无分类体系时生效（`categories.isEmpty()` 门），对 667 等有分类
     *   订阅零行为变化。
     */
    internal fun isAdCategoryGroup(
        subscription: RawSubscription,
        group: RawSubscription.RawAppGroup,
    ): Boolean {
        val category = subscription.getCategory(group.name)
        return if (category != null) {
            AD_CATEGORY_PREFIXES.any { category.name.startsWith(it) }
        } else {
            subscription.categories.isEmpty() && AD_CATEGORY_PREFIXES.any { group.name.startsWith(it) }
        }
    }

    suspend fun enableAppAdGroupsJson(
        subsId: Long,
        appId: String,
    ): String =
        withContext(Dispatchers.IO) {
            if (appId.isBlank()) {
                return@withContext "{\"ok\":false,\"error\":\"应用包名为空\"}"
            }
            val snapshot = (SubscriptionRepository.snapshotFlow.value as? Loadable.Ready)?.value
            val raw = snapshot?.subscriptions?.get(subsId)
            if (raw == null) {
                return@withContext "{\"ok\":false,\"error\":\"订阅不存在或尚未加载完成，稍后重试\"}"
            }
            val app = raw.apps.find { it.id == appId }
            if (app == null) {
                return@withContext "{\"ok\":false,\"error\":\"该订阅中没有此应用的规则\"}"
            }
            val existingConfigs =
                try {
                    SubscriptionConfigStore.capture().appGroupConfigs
                } catch (_: Throwable) {
                    emptyList()
                }
            var enabled = 0
            var skipped = 0
            var failed = 0
            app.groups.forEach { group ->
                if (!isAdCategoryGroup(raw, group) || !group.valid) {
                    skipped++
                    return@forEach
                }
                val alreadyOn =
                    existingConfigs.any {
                        it.subsId == subsId && it.appId == appId && it.groupKey == group.key && it.enable == true
                    }
                if (alreadyOn) {
                    skipped++
                    return@forEach
                }
                try {
                    RuleGroupConfigService.setSetting(
                        li.gkd.app.rule.RuleSwitchTarget.AppGroup(subsId, appId, group.key),
                        li.gkd.app.rule.RuleSetting.Enabled,
                    )
                    enabled++
                } catch (_: Throwable) {
                    failed++
                }
            }
            "{\"ok\":true,\"enabled\":$enabled,\"skipped\":$skipped,\"failed\":$failed}"
        }

    /** 全部启用中的远程订阅 + 分类开关状态（H5「订阅规则分类」卡片数据源）。 */
    suspend fun listJson(): String =
        withContext(Dispatchers.IO) {
            val loaded = SubscriptionRepository.snapshotFlow.value
            val snapshot = (loaded as? Loadable.Ready)?.value
            if (snapshot == null) {
                return@withContext "{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}"
            }
            val items =
                try {
                    Db.subsItemDao.queryAll().filter { it.enable && SubscriptionIds.isRemote(it.id) }
                } catch (_: Throwable) {
                    emptyList()
                }
            val categoryConfigs =
                try {
                    SubscriptionConfigStore.capture().categoryConfigs
                } catch (_: Throwable) {
                    emptyList()
                }
            val entries =
                items.mapNotNull { item ->
                    snapshot.subscriptions[item.id]?.let { sub ->
                        buildSubscriptionEntry(sub.id, sub.name, sub.version, sub, categoryConfigs)
                    }
                }
            if (entries.isEmpty()) {
                "{\"ok\":true,\"subscriptions\":[]}"
            } else {
                "{\"ok\":true,\"subscriptions\":[${entries.joinToString(",")}]}"
            }
        }

    /**
     * 设置单个分类开关状态。返回 H5 消费的标准 JSON（ok/error + 回显状态）。
     * 底层走 GKD 原生 [RuleGroupConfigService.setCategorySetting]（事务 + 冲突
     * 校验 + 引擎响应式刷新全复用，不自创写入路径）。
     */
    suspend fun setCategoryJson(
        subsId: Long,
        categoryKey: Int,
        action: String,
    ): String =
        withContext(Dispatchers.IO) {
            if (action !in setOf(ACTION_ON, ACTION_OFF, ACTION_FOLLOW)) {
                return@withContext "{\"ok\":false,\"error\":\"未知操作：$action\"}"
            }
            val setting =
                when (action) {
                    ACTION_ON -> CategorySetting.Enabled
                    ACTION_OFF -> CategorySetting.Disabled
                    else -> CategorySetting.FollowSubscription
                }
            try {
                RuleGroupConfigService.setCategorySetting(subsId, categoryKey, setting)
                // 回读新状态（覆写行删除后落到作者默认——H5 开关即时对齐真实态）
                val config =
                    SubscriptionConfigStore.capture().categoryConfigs
                        .find { it.subsId == subsId && it.categoryKey == categoryKey }
                val override = config?.enable
                "{\"ok\":true,\"override\":" +
                    (override?.toString() ?: "null") +
                    ",\"action\":" + jsonStr(action) + "}"
            } catch (e: SubscriptionException) {
                "{\"ok\":false,\"error\":" + jsonStr(e.reason.h5Message()) + "}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + jsonStr(e.message ?: "操作异常") + "}"
            }
        }

    /**
     * v2.1.47：可管理订阅行筛选（[appGroupsJson] / [appListJson] 共用）。
     *
     * 病灶：旧 `isRemote` 过滤把本地订阅 #−2（VendorSplashRules 与用户自定义
     * 规则载体）整档排除在「按应用搜索 / 按应用浏览」之外——但日志页「禁用」
     * 按钮（subsGroupSetAsync，v2.1.20 起明确支持 subsId=-2）可以把本地组停用，
     * 停用后 toast 指引的恢复入口「功能 → 规则 → 按应用搜索」里却看不到它：
     * 组级覆写 false 压过任何分类开启（覆写优先级链），本地组就此成为 H5 的
     * 单向门（停得了开不回）；v13 朋友圈组 desc 承诺的「可在订阅页停用本组」
     * 同样没有落点。本筛选把 LOCAL 并入可管理面（enable=true 恒成立，
     * ensureLocalSubscription 保证）。
     */
    internal fun manageableSubsItems(items: List<li.gkd.db.SubsItem>): List<li.gkd.db.SubsItem> =
        items.filter { it.enable && (SubscriptionIds.isRemote(it.id) || it.id == SubscriptionIds.LOCAL) }

    /**
     * 应用规则搜索（H5「按应用找规则」）：按应用名/包名模糊匹配启用中的远程
     * 订阅，返回命中应用及其全部规则组（含作者默认/覆写/生效态）。
     *
     * 语义（引擎链实测）：分类覆写**遮蔽**组级默认（分类开=整类生效，含
     * 作者组级建议关的组）——分类是批量强制面；组级开关是精确面（组配置
     * 最高优先级：组覆写开可越过分类默认关单开一组；组覆写关可在整类开
     * 后精确停用易误触组）。作者组级 enable:false 作为「作者建议」回显。
     *
     * v2.1.47：本地订阅 #−2 并入（[manageableSubsItems]——日志页「禁用」的
     * 恢复入口补全，本地广告组可搜索/可开关/可恢复默认）。
     */
    suspend fun appGroupsJson(query: String): String =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext "{\"ok\":true,\"apps\":[]}"
            if (q.length > 40) return@withContext "{\"ok\":false,\"error\":\"搜索词过长\"}"
            val loaded = SubscriptionRepository.snapshotFlow.value
            val snapshot = (loaded as? Loadable.Ready)?.value
            if (snapshot == null) {
                return@withContext "{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}"
            }
            val items =
                try {
                    manageableSubsItems(Db.subsItemDao.queryAll())
                } catch (_: Throwable) {
                    emptyList()
                }
            val configs =
                try {
                    SubscriptionConfigStore.capture()
                } catch (_: Throwable) {
                    null
                }
            val appGroupConfigs = configs?.appGroupConfigs.orEmpty()
            val categoryConfigs = configs?.categoryConfigs.orEmpty()
            val configIndex = appGroupConfigs.associateBy { Triple(it.subsId, it.appId, it.groupKey) }
            val categoryConfigByKey = categoryConfigs.associateBy { it.subsId to it.categoryKey }
            val results = mutableListOf<String>()
            outer@ for (item in items) {
                val sub = snapshot.subscriptions[item.id] ?: continue
                for (app in sub.apps) {
                    val hit =
                        app.id.contains(q, ignoreCase = true) ||
                            app.name?.contains(q, ignoreCase = true) == true
                    if (!hit) continue
                    val groups =
                        app.groups.joinToString(",") { g ->
                            val config = configIndex[Triple(sub.id, app.id, g.key)]
                            val category = sub.getCategory(g.name)
                            val categoryConfig =
                                category?.let { categoryConfigByKey[sub.id to it.key] }
                            buildAppGroupEntry(sub.id, app.id, g, config?.enable, category, categoryConfig)
                        }
                    results +=
                        "{\"subsId\":${sub.id}" +
                            ",\"subsName\":" + jsonStr(sub.name) +
                            ",\"appId\":" + jsonStr(app.id) +
                            ",\"appName\":" + jsonStr(app.name ?: app.id) +
                            ",\"groups\":[$groups]}"
                    if (results.size >= MAX_SEARCH_APPS) break@outer
                }
            }
            "{\"ok\":true,\"apps\":[${results.joinToString(",")}]}"
        }

    /**
     * v2.1.29（#2431 按应用列表浏览）：全部启用中远程订阅的应用分页清单。
     *
     * 用户诉求（HONOR AAP-AN00 原话）：「按照类别打开，全部软件都会打开，
     * 又要一个一个软件去搜索关闭自己不想要的，能不能分出来一个按应用列表」
     * ——搜索要知道名字才能搜，浏览列表让用户看到哪些应用有规则、哪些已
     * 停用，配合应用级总开关一键关停。
     *
     * 条目：应用名/包名/所属订阅 + 组统计（total/effective）+ 应用级覆写态
     * （null=跟随默认 / true=强制启用 / false=整应用停用）。effective 计数
     * 与 [buildAppGroupEntry] 同一生效判定。纯函数核心在
     * [buildAppListJson]（jvmTest 直测）。
     *
     * v2.1.47：本地订阅 #−2 并入（[manageableSubsItems]——与搜索视图同口径，
     * 本地组浏览可见可管；同一应用双订阅各自成行，行内 subsName 区分）。
     */
    suspend fun appListJson(
        offset: Int,
        limit: Int,
        installedOnly: Boolean = false,
        installedIds: Set<String> = emptySet(),
    ): String =
        withContext(Dispatchers.IO) {
            val loaded = SubscriptionRepository.snapshotFlow.value
            val snapshot = (loaded as? Loadable.Ready)?.value
            if (snapshot == null) {
                return@withContext "{\"ok\":false,\"error\":\"订阅库未就绪，请稍后重试\"}"
            }
            val items =
                try {
                    manageableSubsItems(Db.subsItemDao.queryAll())
                } catch (_: Throwable) {
                    emptyList()
                }
            val configs =
                try {
                    SubscriptionConfigStore.capture()
                } catch (_: Throwable) {
                    null
                }
            buildAppListJson(
                subscriptions = items.mapNotNull { item ->
                    snapshot.subscriptions[item.id]?.let { item.id to it }
                },
                appConfigs = configs?.appConfigs.orEmpty(),
                groupConfigs = configs?.appGroupConfigs.orEmpty(),
                categoryConfigs = configs?.categoryConfigs.orEmpty(),
                offset = offset,
                limit = limit,
                installedFilter = if (installedOnly) installedIds else null,
            )
        }

    /**
     * v2.1.29（#2431 应用级总开关）：整应用一键停用/启用/恢复默认。
     *
     * 底层走 GKD 原生 [RuleSwitchTarget.App]（SubsAppConfig 表——引擎侧
     * RuleGroupSummaryBuilder 直接以 appConfig.enable 过滤应用组快照，
     * 停用后该应用全部规则组即刻退出评估，与 GKD「订阅详情 → 应用开关」
     * 同一链路；覆写 off 压过任何分类/组级开启，覆写 on = 未安装也保留，
     * follow = 清覆写回到「装了才生效」默认）。
     */
    suspend fun setAppJson(subsId: Long, appId: String, action: String): String =
        withContext(Dispatchers.IO) {
            if (action !in setOf(ACTION_ON, ACTION_OFF, ACTION_FOLLOW)) {
                return@withContext "{\"ok\":false,\"error\":\"未知操作：$action\"}"
            }
            if (appId.isBlank()) {
                return@withContext "{\"ok\":false,\"error\":\"应用包名为空\"}"
            }
            val setting =
                when (action) {
                    ACTION_ON -> li.gkd.app.rule.RuleSetting.Enabled
                    ACTION_OFF -> li.gkd.app.rule.RuleSetting.Disabled
                    else -> li.gkd.app.rule.RuleSetting.FollowDefault
                }
            try {
                li.gkd.app.rule.RuleGroupConfigService.setSetting(
                    li.gkd.app.rule.RuleSwitchTarget.App(subsId, appId),
                    setting,
                )
                val override =
                    SubscriptionConfigStore.capture().appConfigs
                        .find { it.subsId == subsId && it.appId == appId }?.enable
                "{\"ok\":true,\"override\":" +
                    (override?.toString() ?: "null") +
                    ",\"action\":" + jsonStr(action) + "}"
            } catch (e: SubscriptionException) {
                "{\"ok\":false,\"error\":" + jsonStr(e.reason.h5Message()) + "}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + jsonStr(e.message ?: "操作异常") + "}"
            }
        }

    /**
     * 设置单个规则组开关（on=强制开 / off=强制关 / follow=恢复默认）。
     * 底层走 GKD 原生 [RuleGroupConfigService.setSetting]（AppGroup 目标，
     * 事务 + 快照校验 + 引擎响应式刷新全复用）。组级覆写优先级最高——
     * 分类默认关 + 组覆写开 = 生效开（RuleGroupPolicy.getGroupConfiguredEnabled）。
     *
     * v2.1.20（#2309）：新增 [groupType] 分流（2=App 组默认 / 3=Global 组）——
     * 日志「禁用」误报条目时，全局组（如开屏广告-全局）在无 appId 维度的
     * GlobalGroup 目标上覆写；App 组链路原样不变（既有调用方不传 = 2）。
     */
    suspend fun setGroupJson(
        subsId: Long,
        appId: String,
        groupKey: Int,
        action: String,
        groupType: Int = li.gkd.db.RuleGroupType.App,
    ): String =
        withContext(Dispatchers.IO) {
            if (action !in setOf(ACTION_ON, ACTION_OFF, ACTION_FOLLOW)) {
                return@withContext "{\"ok\":false,\"error\":\"未知操作：$action\"}"
            }
            val setting =
                when (action) {
                    ACTION_ON -> li.gkd.app.rule.RuleSetting.Enabled
                    ACTION_OFF -> li.gkd.app.rule.RuleSetting.Disabled
                    else -> li.gkd.app.rule.RuleSetting.FollowDefault
                }
            val isGlobal = groupType == li.gkd.db.RuleGroupType.Global
            try {
                RuleGroupConfigService.setSetting(
                    if (isGlobal) {
                        li.gkd.app.rule.RuleSwitchTarget.GlobalGroup(subsId, groupKey)
                    } else {
                        li.gkd.app.rule.RuleSwitchTarget.AppGroup(subsId, appId, groupKey)
                    },
                    setting,
                )
                val configs = SubscriptionConfigStore.capture()
                val override =
                    if (isGlobal) {
                        configs.globalGroupConfigs
                            .find { it.subsId == subsId && it.groupKey == groupKey }?.enable
                    } else {
                        configs.appGroupConfigs
                            .find { it.subsId == subsId && it.appId == appId && it.groupKey == groupKey }?.enable
                    }
                "{\"ok\":true,\"override\":" +
                    (override?.toString() ?: "null") +
                    ",\"action\":" + jsonStr(action) + "}"
            } catch (e: SubscriptionException) {
                "{\"ok\":false,\"error\":" + jsonStr(e.reason.h5Message()) + "}"
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":" + jsonStr(e.message ?: "操作异常") + "}"
            }
        }

    /* ───────── 纯函数核心（jvmTest 直测——不触 Db/仓库）───────── */

    /**
     * v2.1.29（#2431）：[appListJson] 的纯函数核心——分页组装应用清单 JSON。
     *
     * 契约：
     * · 行序 = 应用名字典序（同名字包名兜底）跨页稳定——「加载更多」翻页
     *   不得出现重复/跳变；
     * · effective 计数 = [li.gkd.app.rule.RuleGroupPolicy.getGroupEnabled]
     *   同一判定（覆写 > 分类 > 组 enable > true 且组 valid），与
     *   [buildAppGroupEntry] 的 effective 字段完全同源；
     * · appOverride 三态：null=无覆写 / true=强制启用 / false=整应用停用
     *   （引擎侧 RuleGroupSummaryBuilder 以 appConfig.enable 过滤——false
     *   即该应用全部组退出评估）；
     * · 分页闸：offset∈[0,total] 钳制、limit∈[1, APP_LIST_PAGE_SIZE*2] 钳制、
     *   hasMore = 下一页存在。空组应用不计入（无规则组无开关意义）。
     */
    internal fun buildAppListJson(
        subscriptions: List<Pair<Long, RawSubscription>>,
        appConfigs: List<li.gkd.db.SubsAppConfig>,
        groupConfigs: List<li.gkd.db.SubsAppGroupConfig>,
        categoryConfigs: List<li.gkd.db.SubsCategoryConfig>,
        offset: Int,
        limit: Int,
        installedFilter: Set<String>? = null,
    ): String {
        data class AppRow(
            val subsId: Long,
            val subsName: String,
            val appId: String,
            val appName: String,
            val total: Int,
            val effective: Int,
            val appOverride: Boolean?,
        )

        val appConfigIndex = appConfigs.associateBy { it.subsId to it.appId }
        val groupConfigIndex = groupConfigs.associateBy { Triple(it.subsId, it.appId, it.groupKey) }
        val categoryConfigByKey = categoryConfigs.associateBy { it.subsId to it.categoryKey }

        val rows = mutableListOf<AppRow>()
        for ((subsId, sub) in subscriptions) {
            for (app in sub.apps) {
                if (app.groups.isEmpty()) continue
                /* v2.1.31（#2466）本机过滤在行组装前——未安装且非强制启用
                 * 的应用整行不进清单（分组统计同样不参与）。 */
                if (installedFilter != null &&
                    app.id !in installedFilter &&
                    appConfigIndex[subsId to app.id]?.enable != true
                ) {
                    continue
                }
                var effective = 0
                app.groups.forEach { g ->
                    val config = groupConfigIndex[Triple(subsId, app.id, g.key)]
                    val category = sub.getCategory(g.name)
                    val categoryConfig = category?.let { categoryConfigByKey[subsId to it.key] }
                    if (li.gkd.app.rule.RuleGroupPolicy.getGroupEnabled(g, config, category, categoryConfig)) {
                        effective++
                    }
                }
                rows +=
                    AppRow(
                        subsId = subsId,
                        subsName = sub.name,
                        appId = app.id,
                        appName = app.name ?: app.id,
                        total = app.groups.size,
                        effective = effective,
                        appOverride = appConfigIndex[subsId to app.id]?.enable,
                    )
            }
        }
        // 应用名稳定序（同名字典序兜底包名）——分页浏览要求顺序跨页稳定
        rows.sortWith(compareBy({ it.appName }, { it.appId }))
        val total = rows.size
        val from = offset.coerceIn(0, total)
        val pageSize = limit.coerceIn(1, APP_LIST_PAGE_SIZE * 2)
        val page = rows.subList(from, (from + pageSize).coerceAtMost(total))
        val entries =
            page.joinToString(",") { r ->
                "{\"subsId\":${r.subsId}" +
                    ",\"subsName\":" + jsonStr(r.subsName) +
                    ",\"appId\":" + jsonStr(r.appId) +
                    ",\"appName\":" + jsonStr(r.appName) +
                    ",\"total\":${r.total}" +
                    ",\"effective\":${r.effective}" +
                    ",\"appOverride\":" + (r.appOverride?.toString() ?: "null") +
                    "}"
            }
        return "{\"ok\":true,\"total\":$total,\"offset\":$from" +
            ",\"hasMore\":" + ((from + page.size) < total) +
            ",\"apps\":[$entries]}"
    }

    /**
     * v2.1.47（#2913 后续轮）：用户删除订阅（H5「订阅规则分类」卡片入口）。
     *
     * 保护规则（[EmbeddedSubscriptions.isUserRemovableSubscription]，纯函数）：
     * 现行种子 667 / 本地订阅 #−2 / #−1 不可删；其余远端订阅（removedSeeds
     * 漏网的孤儿行——如 #2913 设备的 86/233，URL 不在 knownUpdateUrls 自动
     * 移除不命中——每日更新失败且规则照常评估耗电）可删。
     *
     * 删除走 [SubscriptionPersistence.delete]（文件 + 行 + 级联配置），与
     * removedSeeds 自动移除同链路；成功后同步快照流（引擎响应式退出评估）
     * 并落 subscription_user_removed 事件（反馈可解释）。
     */
    suspend fun removeSubscriptionJson(subsId: Long): String =
        withContext(Dispatchers.IO) {
            if (!EmbeddedSubscriptions.isUserRemovableSubscription(subsId)) {
                return@withContext "{\"ok\":false,\"error\":\"该订阅不可删除（内嵌订阅与本地订阅受保护）\"}"
            }
            val rowExists =
                try {
                    Db.subsItemDao.queryAll().any { it.id == subsId }
                } catch (_: Throwable) {
                    false
                }
            if (!rowExists) {
                return@withContext "{\"ok\":false,\"error\":\"订阅不存在或尚未加载完成\"}"
            }
            try {
                SubscriptionPersistence.delete(longArrayOf(subsId))
                SubscriptionRepository.removeFromSnapshot(subsId)
                runCatching {
                    li.gkd.app.record.EngineEventLogWriter.log(
                        kind = "subscription_user_removed",
                        message =
                            "🗑️ 已删除订阅 #$subsId（用户手动移除）——该订阅全部规则组即刻退出评估；" +
                                "如仍需要可在获取新版订阅源后重新引入",
                    )
                }
                "{\"ok\":true}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":\"删除失败：${(e.message ?: e.javaClass.simpleName).take(60)}\"}"
            }
        }

    /**
     * 组装单订阅条目：分类清单（作者默认/用户覆写/生效态）+ 每类组数与应用数。
     * 组→分类映射用 [RawSubscription.getCategory] 同款规则（组名 startsWith
     * 分类名）——与引擎侧 [li.gkd.app.rule.RuleGroupPolicy] 的判定完全同源。
     * v2.1.47：新增 removable 字段（[EmbeddedSubscriptions.isUserRemovableSubscription]
     * 同源裁决——H5 据此渲染删除入口，保护规则单一事实源）。
     */
    internal fun buildSubscriptionEntry(
        subsId: Long,
        name: String,
        version: Int,
        subscription: RawSubscription,
        categoryConfigs: List<li.gkd.db.SubsCategoryConfig>,
    ): String {
        val configByKey = categoryConfigs.filter { it.subsId == subsId }.associateBy { it.categoryKey }
        // 组→分类归属计数（应用组 + 全局组同口径；getCategory 为组名前缀匹配）
        data class Counts(
            var groups: Int = 0,
            var apps: MutableSet<String> = mutableSetOf(),
        )

        val counts = mutableMapOf<Int, Counts>()
        fun countInto(groupName: String, appId: String?) {
            val category = subscription.getCategory(groupName) ?: return
            val c = counts.getOrPut(category.key) { Counts() }
            c.groups++
            if (appId != null) c.apps.add(appId)
        }
        subscription.apps.forEach { app ->
            app.groups.forEach { group -> countInto(group.name, app.id) }
        }
        subscription.globalGroups.forEach { group -> countInto(group.name, null) }

        val categories =
            subscription.categories
                .sortedBy { it.key }
                .take(MAX_CATEGORIES)
                .joinToString(",") { c ->
                    val override = configByKey[c.key]?.enable
                    val authorDefault = c.enable
                    val effective = override ?: authorDefault ?: true
                    val countsFor = counts[c.key]
                    "{\"key\":${c.key}" +
                        ",\"name\":" + jsonStr(c.name) +
                        ",\"authorDefault\":" + authorDefault.toJsonOrNull() +
                        ",\"override\":" + override.toJsonOrNull() +
                        ",\"effective\":" + effective +
                        ",\"groups\":" + (countsFor?.groups ?: 0) +
                        ",\"apps\":" + (countsFor?.apps?.size ?: 0) +
                        "}"
                }
        return "{\"id\":$subsId" +
            ",\"name\":" + jsonStr(name) +
            ",\"version\":$version" +
            ",\"removable\":" + EmbeddedSubscriptions.isUserRemovableSubscription(subsId) +
            ",\"categories\":[$categories]" +
            "}"
    }

    /**
     * 组装单应用组条目（H5 按应用搜索结果行）：组名/作者默认/覆写/生效态/
     * 有效性/所属分类。生效态 = [li.gkd.app.rule.RuleGroupPolicy.getGroupEnabled]
     * 同源判定（**覆写 > 分类 > 组 enable > true**——覆写以配置行形态参与，
     * 组必须 valid）。
     */
    internal fun buildAppGroupEntry(
        subsId: Long,
        appId: String,
        group: RawSubscription.RawAppGroup,
        overrideEnable: Boolean?,
        category: RawSubscription.RawCategory?,
        categoryConfig: li.gkd.db.SubsCategoryConfig?,
    ): String {
        // 覆写行以真实配置形态参与生效判定（与 RuleGroupSummaryBuilder 同构）
        val configForCheck =
            if (overrideEnable == true || overrideEnable == false) {
                li.gkd.db.SubsAppGroupConfig(
                    subsId = subsId,
                    appId = appId,
                    groupKey = group.key,
                    enable = overrideEnable,
                )
            } else {
                null
            }
        val effective =
            li.gkd.app.rule.RuleGroupPolicy.getGroupEnabled(group, configForCheck, category, categoryConfig) &&
                group.valid
        val overridden = overrideEnable == true || overrideEnable == false
        return "{\"subsId\":$subsId" +
            ",\"appId\":" + jsonStr(appId) +
            ",\"groupKey\":${group.key}" +
            ",\"name\":" + jsonStr(group.name) +
            ",\"desc\":" + jsonStr(group.desc) +
            ",\"authorDefault\":" + (group.enable?.toString() ?: "null") +
            ",\"categoryName\":" + jsonStr(category?.name) +
            ",\"override\":" + (if (overridden) overrideEnable.toString() else "null") +
            ",\"effective\":" + effective +
            ",\"valid\":" + group.valid +
            (if (overridden) ",\"wasOverridden\":true" else "") +
            "}"
    }

    private fun Boolean?.toJsonOrNull(): String = this?.toString() ?: "null"

    /** H5 可读失败文案（compose 资源需 UI 环境——桥层用固定中文映射替代）。 */
    private fun SubscriptionFailureReason.h5Message(): String =
        when (this) {
            SubscriptionFailureReason.CategoryMissing -> "该分类不存在（订阅可能刚更新，刷新列表后重试）"
            SubscriptionFailureReason.CategoryConfigConflict -> "分类设置冲突——列表已刷新，按最新状态重试"
            SubscriptionFailureReason.SubscriptionMissing -> "订阅不存在或尚未加载完成，稍后重试"
            SubscriptionFailureReason.SubscriptionNotLoaded -> "订阅不存在或尚未加载完成，稍后重试"
            SubscriptionFailureReason.SubscriptionNotLoadedId -> "订阅不存在或尚未加载完成，稍后重试"
            SubscriptionFailureReason.SubscriptionUnloadedOrMissing -> "订阅不存在或尚未加载完成，稍后重试"
            else -> "操作未完成（${name}），请刷新后重试"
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
