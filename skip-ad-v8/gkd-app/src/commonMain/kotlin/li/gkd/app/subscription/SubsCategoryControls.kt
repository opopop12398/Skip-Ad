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
     * 应用规则搜索（H5「按应用找规则」）：按应用名/包名模糊匹配启用中的远程
     * 订阅，返回命中应用及其全部规则组（含作者默认/覆写/生效态）。
     *
     * 语义（引擎链实测）：分类覆写**遮蔽**组级默认（分类开=整类生效，含
     * 作者组级建议关的组）——分类是批量强制面；组级开关是精确面（组配置
     * 最高优先级：组覆写开可越过分类默认关单开一组；组覆写关可在整类开
     * 后精确停用易误触组）。作者组级 enable:false 作为「作者建议」回显。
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
                    Db.subsItemDao.queryAll().filter { it.enable && SubscriptionIds.isRemote(it.id) }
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
     * 组装单订阅条目：分类清单（作者默认/用户覆写/生效态）+ 每类组数与应用数。
     * 组→分类映射用 [RawSubscription.getCategory] 同款规则（组名 startsWith
     * 分类名）——与引擎侧 [li.gkd.app.rule.RuleGroupPolicy] 的判定完全同源。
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
