package li.gkd.app.ui.module

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import li.gkd.db.Db
import li.gkd.db.SubscriptionConfigSnapshot
import li.gkd.db.SubscriptionIds
import li.gkd.db.SubscriptionConfigStore
import li.gkd.app.rule.RuleGroupPolicy
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.subscription.CustomRules
import li.gkd.app.subscription.EmbeddedSubscriptions
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionResult
import li.gkd.app.subscription.SubsCategoryControls
import li.gkd.app.state.Loadable

/**
 * 规则 / 应用模块的数据适配层。
 *
 * 页面只依赖这里的数据模型；所有读写都落到卫士自己的规则引擎（订阅仓库、
 * 分组配置服务、本地自定义规则、不匹配应用名单），不新造任何存储。
 * 订阅与分组的开关语义沿用引擎既有口径：on=强制开 · off=强制关 ·
 * follow=恢复订阅作者默认。
 */
class ModuleRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val refreshMutex = Mutex()

    // ───────── 数据模型 ─────────

    class SubscriptionInfo(
        val id: Long,
        val name: String,
        val version: Int,
        val url: String?,
        val enabled: Boolean,
        val removable: Boolean,
        val apps: Int,
        val rules: Int,
        val loaded: Boolean,
    )

    class RuleStats(
        val apps: Int,
        val total: Int,
        val main: SubscriptionInfo?,
        val mainRules: Int,
        val auxiliaryRules: Int,
        val localRules: Int,
    )

    class CategoryInfo(
        val subsId: Long,
        val subsName: String,
        val key: Int,
        val name: String,
        val authorDefault: Boolean?,
        val override: Boolean?,
        val effective: Boolean,
        val groups: Int,
        val apps: Int,
    ) {
        /** 用户可见的三态：强制开 / 强制关 / 跟随作者默认。 */
        val action: String
            get() = override?.let { if (it) "on" else "off" } ?: "follow"
    }

    class CustomRuleInfo(
        val scope: String,
        val appId: String,
        val groupKey: Int,
        val name: String,
        val desc: String,
        val enabled: Boolean,
        val valid: Boolean,
        val rules: Int,
        val summary: String,
    )

    class InstalledApp(
        val pkg: String,
        val label: String,
        val system: Boolean,
        val enabled: Boolean,
        val firstInstallTime: Long,
    )

    class AppRuleRow(
        val subsId: Long,
        val subsName: String,
        val appId: String,
        val appName: String,
        val total: Int,
        val effective: Int,
        val appOverride: Boolean?,
    )

    /** 应用在列表里的聚合状态。 */
    class AppEntry(
        val app: InstalledApp,
        val rows: List<AppRuleRow>,
        val whitelisted: Boolean,
    ) {
        val hasRules: Boolean get() = rows.isNotEmpty()
        val total: Int get() = rows.sumOf { it.total }
        val effective: Int get() = rows.sumOf { it.effective }

        /** 应用级总开关：任一订阅被整应用停用即视为「已关闭」。 */
        val forcedOff: Boolean get() = rows.any { it.appOverride == false }

        /** 参与跳过：有规则、不在白名单、未被整应用停用，且至少一组生效。 */
        val active: Boolean get() = hasRules && !whitelisted && !forcedOff && effective > 0
    }

    class GroupInfo(
        val subsId: Long,
        val subsName: String,
        val groupKey: Int,
        val name: String,
        val desc: String?,
        val categoryName: String?,
        val authorDefault: Boolean?,
        val override: Boolean?,
        val effective: Boolean,
        val valid: Boolean,
        val rulePreviews: List<String>,
        /** 2=应用组（只影响这个应用）/ 3=全局组（对所有适用应用生效）。 */
        val groupType: Int = li.gkd.db.RuleGroupType.App,
        val ruleCount: Int = rulePreviews.size,
        val triggerCount: Long = 0L,
        val lastTriggerTime: Long = 0L,
    ) {
        val action: String
            get() = override?.let { if (it) "on" else "off" } ?: "follow"

        /** 累计触发过才显示命中记录（与触发统计表口径一致）。 */
        val hasHits: Boolean get() = triggerCount > 0L
    }

    class AppDetail(
        val pkg: String,
        val label: String,
        val whitelisted: Boolean,
        val forcedOff: Boolean,
        /** 应用级覆写三态：null=跟随默认 / true=强制启用 / false=整应用停用。 */
        val appOverride: Boolean?,
        val system: Boolean,
        /** 主订阅的全局开屏组（对所有适用应用生效）。 */
        val globalGroups: List<GroupInfo>,
        /** 这个应用在各订阅里的专属组（按分类名、组名排序；不含自定义规则组）。 */
        val groups: List<GroupInfo>,
        val customRules: List<CustomRuleInfo>,
        val inGeneralScope: Boolean,
    )

    // ───────── 订阅 ─────────

    private fun snapshot(): Map<Long, RawSubscription>? =
        (SubscriptionRepository.snapshotFlow.value as? Loadable.Ready)?.value?.subscriptions

    private suspend fun enabledItems(): List<li.gkd.db.SubsItem> =
        runCatching { Db.subsItemDao.queryAll() }.getOrDefault(emptyList())

    private fun countRules(sub: RawSubscription): Int =
        sub.apps.sumOf { a -> a.groups.sumOf { it.rules.size } } + sub.globalGroups.sumOf { it.rules.size }

    suspend fun subscriptions(): List<SubscriptionInfo> =
        withContext(Dispatchers.IO) {
            val snap = snapshot().orEmpty()
            enabledItems()
                .filter { SubscriptionIds.isRemote(it.id) || it.id == SubscriptionIds.LOCAL }
                .sortedWith(compareByDescending<li.gkd.db.SubsItem> { it.id == MAIN_SUBS_ID }.thenByDescending { it.id == SubscriptionIds.LOCAL }.thenBy { it.id })
                .map { item ->
                    val raw = snap[item.id]
                    SubscriptionInfo(
                        id = item.id,
                        name = raw?.name ?: "订阅 ${item.id}",
                        version = raw?.version ?: 0,
                        url = item.updateUrl,
                        enabled = item.enable,
                        removable = EmbeddedSubscriptions.isUserRemovableSubscription(item.id),
                        apps = raw?.apps?.size ?: 0,
                        rules = raw?.let(::countRules) ?: 0,
                        loaded = raw != null,
                    )
                }
        }

    suspend fun stats(): RuleStats =
        withContext(Dispatchers.IO) {
            val snap = snapshot().orEmpty()
            val items = enabledItems().filter { it.enable }
            val remote = items.filter { SubscriptionIds.isRemote(it.id) && snap.containsKey(it.id) }
            val main = remote.firstOrNull { it.id == MAIN_SUBS_ID }?.let { snap[it.id] }
            val mainApps = main?.apps?.map { it.id }?.toSet().orEmpty()
            var total = 0
            var aux = 0
            var local = 0
            val appIds = mutableSetOf<String>()
            remote.forEach { item ->
                val raw = snap.getValue(item.id)
                val n = countRules(raw)
                total += n
                appIds += raw.apps.map { it.id }
                if (item.id == MAIN_SUBS_ID) {
                    // 主订阅
                } else {
                    // 辅助订阅里，主订阅已覆盖的应用按「去重后新增」口径扣除
                    val dupApps = raw.apps.count { it.id in mainApps }
                    val dupShare = if (raw.apps.isNotEmpty()) dupApps.toDouble() / raw.apps.size else 0.0
                    aux += (n * (1 - dupShare)).toInt()
                }
            }
            items.filter { it.id == SubscriptionIds.LOCAL }.forEach { item ->
                snap[item.id]?.let { raw ->
                    val n = countRules(raw)
                    local += n
                    total += n
                }
            }
            val mainItem = remote.firstOrNull { it.id == MAIN_SUBS_ID }
            val mainInfo =
                mainItem?.let {
                    SubscriptionInfo(
                        id = it.id,
                        name = snap.getValue(it.id).name,
                        version = snap.getValue(it.id).version,
                        url = it.updateUrl,
                        enabled = it.enable,
                        removable = false,
                        apps = snap.getValue(it.id).apps.size,
                        rules = countRules(snap.getValue(it.id)),
                        loaded = true,
                    )
                }
            RuleStats(apps = appIds.size, total = total, main = mainInfo, mainRules = main?.let(::countRules) ?: 0, auxiliaryRules = aux, localRules = local)
        }

    /** 主订阅的镜像回退链（引擎内置，主链接失败时自动轮换）。 */
    fun mainSourceMirrors(): List<String> =
        EmbeddedSubscriptions.seeds.filter { it.id == MAIN_SUBS_ID }.flatMap { EmbeddedSubscriptions.updateFallbackUrls(it.updateUrl) }.distinct()

    private suspend fun describe(result: SubscriptionResult): String =
        when (result) {
            is SubscriptionResult.Busy -> "正在同步中，请稍候"
            is SubscriptionResult.Success -> result.message() ?: "已是最新"
            is SubscriptionResult.Failure -> result.message() ?: "更新失败"
        }

    suspend fun refreshAll(): String =
        refreshMutex.withLock { describe(SubscriptionRepository.refresh()) }

    suspend fun sync(id: Long): String =
        refreshMutex.withLock { describe(SubscriptionRepository.refresh(id)) }

    suspend fun addSource(url: String): String =
        refreshMutex.withLock {
            describe(SubscriptionRepository.addOrModifyRemote(url.trim()))
        }

    suspend fun editSource(id: Long, url: String): String =
        refreshMutex.withLock {
            describe(SubscriptionRepository.addOrModifyRemote(url.trim(), id))
        }

    suspend fun deleteSource(id: Long): String =
        withContext(Dispatchers.IO) {
            json.parseToJsonElement(SubsCategoryControls.removeSubscriptionJson(id)).jsonObject.let { obj ->
                if (obj["ok"]?.jsonPrimitive?.boolean == true) "已删除订阅源" else obj["error"]?.jsonPrimitive?.content ?: "删除失败"
            }
        }

    /**
     * 推荐订阅源：只在「添加订阅源」弹窗里作为一键填入的候选，由用户决定是否添加。
     * 不自动加入——多一份订阅就多一批规则（误触与耗电面随之变大），必须由用户主动选择。
     */
    fun suggestedSources(addedUrls: Set<String>): List<SeedSource> =
        AUX_SEED_SOURCES.filter { it.url !in addedUrls }

    // ───────── 全局开屏广告 ─────────

    /** 主订阅里「开屏广告」类的全局规则组（对所有适用应用生效；全局组不随分类开关变化，需单独管理）。 */
    class GlobalSplashInfo(
        val effective: Boolean,
        val override: Boolean?,
        val ruleCount: Int,
        val groupCount: Int,
    )

    private fun globalSplashGroups(raw: RawSubscription): List<RawSubscription.RawGlobalGroup> =
        raw.globalGroups.filter { (raw.getCategory(it.name)?.name ?: it.name).startsWith("开屏广告") }

    suspend fun globalSplash(): GlobalSplashInfo? =
        withContext(Dispatchers.IO) {
            val raw = snapshot()?.get(MAIN_SUBS_ID) ?: return@withContext null
            val groups = globalSplashGroups(raw)
            if (groups.isEmpty()) return@withContext null
            val configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
            var effective = false
            var override: Boolean? = null
            groups.forEach { g ->
                val cfg = configs?.globalGroupConfigs?.firstOrNull { it.subsId == MAIN_SUBS_ID && it.groupKey == g.key }?.enable
                effective = effective || (cfg ?: g.enable ?: true)
                if (cfg != null) override = override != false && cfg
            }
            GlobalSplashInfo(effective, override, groups.sumOf { it.rules.size }, groups.size)
        }

    /** on=true 强制开启 / false 强制关闭 / null 恢复订阅作者默认。 */
    suspend fun setGlobalSplash(on: Boolean?): String? =
        withContext(Dispatchers.IO) {
            val raw = snapshot()?.get(MAIN_SUBS_ID) ?: return@withContext "订阅库未就绪，请稍后重试"
            var error: String? = null
            globalSplashGroups(raw).forEach { g ->
                val action = when (on) {
                    true -> "on"
                    false -> "off"
                    else -> "follow"
                }
                val obj =
                    json.parseToJsonElement(
                        SubsCategoryControls.setGroupJson(MAIN_SUBS_ID, "", g.key, action, li.gkd.db.RuleGroupType.Global),
                    ).jsonObject
                if (obj["ok"]?.jsonPrimitive?.boolean != true && error == null) error = obj["error"]?.jsonPrimitive?.content
            }
            error
        }

    // ───────── 分类开关 ─────────

    suspend fun categories(): List<CategoryInfo> =
        withContext(Dispatchers.IO) {
            val root = json.parseToJsonElement(SubsCategoryControls.listJson()).jsonObject
            root["subscriptions"]?.jsonArray.orEmpty().flatMap { subEl ->
                val sub = subEl.jsonObject
                val subsId = sub["id"]!!.jsonPrimitive.long
                val subsName = sub["name"]?.jsonPrimitive?.content ?: ""
                sub["categories"]?.jsonArray.orEmpty().map { catEl ->
                    val cat = catEl.jsonObject
                    CategoryInfo(
                        subsId = subsId,
                        subsName = subsName,
                        key = cat["key"]!!.jsonPrimitive.int,
                        name = cat["name"]?.jsonPrimitive?.content ?: "",
                        authorDefault = cat["authorDefault"]?.jsonPrimitive?.booleanOrNull,
                        override = cat["override"]?.jsonPrimitive?.booleanOrNull,
                        effective = cat["effective"]?.jsonPrimitive?.boolean ?: false,
                        groups = cat["groups"]?.jsonPrimitive?.intOrNull ?: 0,
                        apps = cat["apps"]?.jsonPrimitive?.intOrNull ?: 0,
                    )
                }
            }
        }

    suspend fun setCategory(subsId: Long, key: Int, action: String): String? =
        withContext(Dispatchers.IO) {
            val obj = json.parseToJsonElement(SubsCategoryControls.setCategoryJson(subsId, key, action)).jsonObject
            if (obj["ok"]?.jsonPrimitive?.boolean == true) null else obj["error"]?.jsonPrimitive?.content
        }

    // ───────── 自定义规则 ─────────

    suspend fun customRules(): List<CustomRuleInfo> =
        withContext(Dispatchers.IO) {
            val root = json.parseToJsonElement(CustomRules.listJson()).jsonObject
            root["rules"]?.jsonArray.orEmpty().map { el ->
                val r = el.jsonObject
                val override = r["configEnable"]?.jsonPrimitive?.booleanOrNull
                CustomRuleInfo(
                    scope = r["scope"]?.jsonPrimitive?.content ?: "app",
                    appId = r["appId"]?.jsonPrimitive?.content ?: "",
                    groupKey = r["groupKey"]!!.jsonPrimitive.int,
                    name = r["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "自定义规则",
                    desc = r["remark"]?.jsonPrimitive?.content ?: "",
                    enabled = r["enabled"]?.jsonPrimitive?.boolean ?: (override ?: true),
                    valid = !(r["invalid"]?.jsonPrimitive?.boolean ?: false),
                    rules = r["rules"]?.jsonArray?.size ?: 0,
                    summary = ruleSummary(r["rules"]?.jsonArray),
                )
            }
        }

    private fun ruleSummary(rules: JsonArray?): String {
        if (rules == null || rules.isEmpty()) return ""
        val first = rules.first().jsonObject
        val action = first["action"]?.jsonPrimitive?.content ?: "点击"
        val match = first["matches"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content ?: ""
        return if (match.isBlank()) action else "$action：$match"
    }

    suspend fun setCustomEnabled(rule: CustomRuleInfo, enable: Boolean): String? =
        withContext(Dispatchers.IO) {
            when (val r = CustomRules.setEnabled(rule.scope, rule.appId, rule.groupKey, enable)) {
                is CustomRules.OpResult.Ok -> null
                is CustomRules.OpResult.Err -> r.reason
            }
        }

    suspend fun removeCustom(rule: CustomRuleInfo): String? =
        withContext(Dispatchers.IO) {
            when (val r = CustomRules.remove(rule.scope, rule.appId, rule.groupKey)) {
                is CustomRules.OpResult.Ok -> null
                is CustomRules.OpResult.Err -> r.reason
            }
        }

    // ───────── 应用 ─────────

    val whitelist: StateFlow<Set<String>>
        get() = SettingsRepository.blockMatchAppList

    suspend fun setWhitelisted(pkg: String, on: Boolean) {
        SettingsRepository.updateBlockMatchAppList { if (on) it + pkg else it - pkg }
    }

    /** 引擎设置本体（仅名单内生效 / 无障碍也让路 两个开关的回读）。 */
    val settings: StateFlow<li.gkd.app.settings.SettingsStore>
        get() = SettingsRepository.settings

    suspend fun setMatchAllowMode(enabled: Boolean) {
        SettingsRepository.updateSettings { it.copy(matchAllowMode = enabled) }
    }

    /** 无障碍也让路：名单内应用在前台时无障碍服务整体暂停，离开后自动恢复。 */
    suspend fun setA11yPause(enabled: Boolean) {
        SettingsRepository.setBlockA11yAppListEnabled(enabled)
    }


    suspend fun installedApps(): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            runCatching {
                pm.getInstalledApplications(0)
                    .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                    .map { ai ->
                        InstalledApp(
                            pkg = ai.packageName,
                            label = labelOf(pm, ai),
                            system = isSystem(ai),
                            enabled = ai.enabled,
                            firstInstallTime = runCatching { pm.getPackageInfo(ai.packageName, 0).firstInstallTime }.getOrDefault(0L),
                        )
                    }.sortedBy { it.label }
            }.getOrDefault(emptyList())
        }

    private fun labelOf(pm: PackageManager, ai: ApplicationInfo): String =
        runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)

    private fun isSystem(ai: ApplicationInfo): Boolean =
        ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    /** 有规则的已安装应用（按订阅分行）。 */
    suspend fun ruleRows(installed: Map<String, InstalledApp>): Map<String, MutableList<AppRuleRow>> =
        withContext(Dispatchers.IO) {
            val out = mutableMapOf<String, MutableList<AppRuleRow>>()
            var offset = 0
            while (true) {
                val root = json.parseToJsonElement(SubsCategoryControls.appListJson(offset, 60, true, installed.keys)).jsonObject
                if (root["ok"]?.jsonPrimitive?.boolean != true) break
                root["apps"]?.jsonArray.orEmpty().forEach { el ->
                    val a = el.jsonObject
                    val row =
                        AppRuleRow(
                            subsId = a["subsId"]!!.jsonPrimitive.long,
                            subsName = a["subsName"]?.jsonPrimitive?.content ?: "",
                            appId = a["appId"]?.jsonPrimitive?.content ?: return@forEach,
                            appName = a["appName"]?.jsonPrimitive?.content ?: "",
                            total = a["total"]?.jsonPrimitive?.intOrNull ?: 0,
                            effective = a["effective"]?.jsonPrimitive?.intOrNull ?: 0,
                            appOverride = a["appOverride"]?.jsonPrimitive?.booleanOrNull,
                        )
                    out.getOrPut(row.appId) { mutableListOf() } += row
                }
                val hasMore = root["hasMore"]?.jsonPrimitive?.boolean ?: false
                if (!hasMore) break
                offset += 60
            }
            out
        }

    suspend fun setApp(pkg: String, rows: List<AppRuleRow>, on: Boolean): String? {
        var error: String? = null
        rows.forEach { row ->
            val obj = json.parseToJsonElement(SubsCategoryControls.setAppJson(row.subsId, pkg, if (on) "follow" else "off")).jsonObject
            if (obj["ok"]?.jsonPrimitive?.boolean != true && error == null) error = obj["error"]?.jsonPrimitive?.content
        }
        return error
    }

    /** 单个应用在各订阅里的分组行（含应用级覆写态），直接由订阅快照 + 配置快照计算。 */
    private suspend fun appRowsOf(
        pkg: String,
        snap: Map<Long, RawSubscription>,
        configs: SubscriptionConfigSnapshot?,
    ): List<AppRuleRow> {
        val out = mutableListOf<AppRuleRow>()
        enabledItems().filter { it.enable }.forEach { item ->
            val raw = snap[item.id] ?: return@forEach
            val groups = raw.apps.firstOrNull { it.id == pkg }?.groups.orEmpty().filter { it.rules.isNotEmpty() }
            if (groups.isEmpty()) return@forEach
            val appOverride = configs?.appConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg }?.enable
            val effective =
                if (appOverride == false) {
                    0
                } else {
                    groups.count { g ->
                        val category = raw.getCategory(g.name)
                        val categoryConfig = configs?.categoryConfigs?.firstOrNull { it.subsId == item.id && it.categoryKey == category?.key }
                        val groupConfig = configs?.appGroupConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg && it.groupKey == g.key }
                        RuleGroupPolicy.getGroupEnabled(g, groupConfig, category, categoryConfig)
                    }
                }
            out += AppRuleRow(subsId = item.id, subsName = raw.name, appId = pkg, appName = "", total = groups.size, effective = effective, appOverride = appOverride)
        }
        return out
    }

    /** 某个应用的分组行（列表页之外的入口，如详情页「恢复默认」）。 */
    suspend fun appRows(pkg: String): List<AppRuleRow> =
        withContext(Dispatchers.IO) {
            val configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
            appRowsOf(pkg, snapshot().orEmpty(), configs)
        }

    /** 整应用恢复订阅默认（清掉所有订阅里对该应用的整应用覆写）。 */
    suspend fun resetApp(pkg: String): String? = setApp(pkg, appRows(pkg), true)

    suspend fun detail(pkg: String): AppDetail =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val installed =
                runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()?.let { ai ->
                    InstalledApp(
                        pkg = pkg,
                        label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg),
                        system = isSystem(ai),
                        enabled = ai.enabled,
                        firstInstallTime = runCatching { pm.getPackageInfo(pkg, 0).firstInstallTime }.getOrDefault(0L),
                    )
                }
            val snap = snapshot().orEmpty()
            val configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
            val rows = appRowsOf(pkg, snap, configs)
            val whitelisted = pkg in SettingsRepository.blockMatchAppList.value
            val stats =
                runCatching { Db.ruleTriggerStatsDao.queryAll() }.getOrNull().orEmpty()
                    .filter { it.appId == pkg }

            fun groupInfo(
                item: li.gkd.db.SubsItem,
                raw: RawSubscription,
                g: RawSubscription.RawGroupProps,
                appOff: Boolean,
            ): GroupInfo {
                val category = raw.getCategory(g.name)
                val categoryConfig = configs?.categoryConfigs?.firstOrNull { it.subsId == item.id && it.categoryKey == category?.key }
                val isGlobal = g is RawSubscription.RawGlobalGroup
                val override =
                    if (isGlobal) {
                        configs?.globalGroupConfigs?.firstOrNull { it.subsId == item.id && it.groupKey == g.key }?.enable
                    } else {
                        configs?.appGroupConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg && it.groupKey == g.key }?.enable
                    }
                val subsConfig: li.gkd.db.SubsGroupConfig? =
                    if (isGlobal) {
                        configs?.globalGroupConfigs?.firstOrNull { it.subsId == item.id && it.groupKey == g.key }
                    } else {
                        configs?.appGroupConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg && it.groupKey == g.key }
                    }
                val effective = !appOff && RuleGroupPolicy.getGroupEnabled(g, subsConfig, category, categoryConfig)
                val type = if (isGlobal) li.gkd.db.RuleGroupType.Global else li.gkd.db.RuleGroupType.App
                val hit = stats.firstOrNull { it.subsId == item.id && it.groupType == type && it.groupKey == g.key }
                return GroupInfo(
                    subsId = item.id,
                    subsName = raw.name,
                    groupKey = g.key,
                    name = g.name,
                    desc = g.desc,
                    categoryName = category?.name,
                    authorDefault = g.enable,
                    override = override,
                    effective = effective,
                    valid = g.valid,
                    rulePreviews =
                        g.rules.take(8).map { r ->
                            val m = r.matches?.firstOrNull()
                            val act = r.action?.lowercase() ?: "点击"
                            if (m.isNullOrBlank()) act else "$act：$m"
                        },
                    groupType = type,
                    ruleCount = g.rules.size,
                    triggerCount = hit?.triggerCount ?: 0L,
                    lastTriggerTime = hit?.lastTriggerTime ?: 0L,
                )
            }

            val groups = mutableListOf<GroupInfo>()
            val globalGroups = mutableListOf<GroupInfo>()
            enabledItems().filter { it.enable }.forEach { item ->
                val raw = snap[item.id] ?: return@forEach
                if (item.id != MAIN_SUBS_ID) return@forEach
                val appOff = configs?.appConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg }?.enable == false
                raw.apps.filter { it.id == pkg }.forEach { app ->
                    app.groups.forEach { g ->
                        // 自定义规则组在「手动添加的规则」里单独管理，这里不重复列出
                        if (g.name.startsWith(CUSTOM_GROUP_PREFIX)) return@forEach
                        groups += groupInfo(item, raw, g, appOff)
                    }
                }
                raw.globalGroups.forEach { g -> globalGroups += groupInfo(item, raw, g, false) }
            }
            AppDetail(
                pkg = pkg,
                label = installed?.label ?: pkg,
                whitelisted = whitelisted,
                forcedOff = rows.any { it.appOverride == false },
                appOverride = rows.mapNotNull { it.appOverride }.distinct().singleOrNull(),
                system = installed?.system ?: false,
                globalGroups = globalGroups.sortedWith(compareBy({ it.categoryName ?: "" }, { it.name })),
                groups = groups.sortedWith(compareBy({ it.categoryName ?: "" }, { it.name })),
                customRules = customRules().filter { it.scope == "app" && it.appId == pkg },
                inGeneralScope = globalGroups.isNotEmpty(),
            )
        }

    /** 「跳过类型」整类启停（只影响这个应用）：开 = 分类下作者默认开启的组恢复跟随；关 = 分类下全部组停用。 */
    suspend fun setType(pkg: String, groups: List<GroupInfo>, on: Boolean): String? {
        var error: String? = null
        groups.forEach { g ->
            if (on && g.authorDefault == false) return@forEach // 批量开启不替用户打开作者标注「慎用 / 默认关」的组
            val r = setGroup(g, pkg, if (on) "follow" else "off")
            if (r != null && error == null) error = r
        }
        return error
    }

    suspend fun setGroup(group: GroupInfo, pkg: String, action: String): String? =
        withContext(Dispatchers.IO) {
            val obj =
                json.parseToJsonElement(
                    SubsCategoryControls.setGroupJson(group.subsId, pkg, group.groupKey, action, group.groupType),
                ).jsonObject
            if (obj["ok"]?.jsonPrimitive?.boolean == true) null else obj["error"]?.jsonPrimitive?.content
        }

    companion object {
        const val MAIN_SUBS_ID = 667L
        private const val CUSTOM_GROUP_PREFIX = "自定义·"

        /** 社区常用的辅助订阅源（添加弹窗里的一键候选）。 */
        val AUX_SEED_SOURCES =
            listOf(
                SeedSource("火山虾", "https://raw.githubusercontent.com/VolcanoSAhrimp/gkd-rule/main/dist/gkd.json5"),
                SeedSource("少年阿鲲", "https://gkd-rules-777.pages.dev/gkd.json5"),
                SeedSource("梦念逍遥", "https://raw.githubusercontent.com/MengNianxiaoyao/gkd-subscription/main/dist/gkd.json5"),
            )

    }
}

/** 推荐订阅源条目（名称 + 地址）。 */
class SeedSource(val name: String, val url: String)
