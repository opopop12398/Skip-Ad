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
import kotlinx.serialization.json.JsonPrimitive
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
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds
import li.gkd.app.rule.RuleGroupPolicy
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.SettingsStore
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.CustomRules
import li.gkd.app.subscription.EmbeddedSubscriptions
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionResult
import li.gkd.app.subscription.SubsCategoryControls
import li.gkd.app.learning.LearningRuleStore
import li.gkd.app.learning.LearningSnapshotStore

/**
 * 规则 / 应用模块的数据适配层。
 *
 * 页面只依赖这里的数据模型；所有读写都落到卫士自己的规则引擎（订阅仓库、
 * 分组配置服务、本地自定义规则、两份应用名单），不新造任何规则存储。
 * 订阅与分组的开关语义沿用引擎既有口径：on=强制开 · off=强制关 ·
 * follow=恢复订阅作者默认。
 */
class ModuleRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val refreshMutex = Mutex()

    private fun prefs() = context.getSharedPreferences("module_rules", Context.MODE_PRIVATE)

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
        /** 是否为随包内置的订阅源（主订阅与内置辅助源）。 */
        val builtin: Boolean,
        val attribution: String,
        val license: String,
    )

    class RuleStats(
        val apps: Int,
        val total: Int,
        val main: SubscriptionInfo?,
        val mainRules: Int,
        val auxiliaryRules: Int,
        val localRules: Int,
    )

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
        /** 第一条规则的匹配表达式（列表里给用户看的「点什么」）。 */
        val matches: List<String>,
    )

    class InstalledApp(
        val pkg: String,
        val label: String,
        val system: Boolean,
        val enabled: Boolean,
        val firstInstallTime: Long,
        /* v2.1.58 应用信息卡（详情扩展）：版本与最近命中。 */
        val versionName: String = "",
        val versionCode: Long = 0L,
        val lastSkipAt: Long = 0L,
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
        val a11yPaused: Boolean,
        /** 这个应用有规则的「跳过类型」图标，列表行第二行用。 */
        val typeIcons: List<String>,
    ) {
        val hasRules: Boolean get() = rows.isNotEmpty()
        val total: Int get() = rows.sumOf { it.total }
        val effective: Int get() = rows.sumOf { it.effective }

        /** 应用级总开关：任一订阅被整应用停用即视为「已关闭」。 */
        val forcedOff: Boolean get() = rows.any { it.appOverride == false }

        /** 有规则才可操作（没有规则的应用既没有可关的东西，也没有可开的东西）。 */
        val interactive: Boolean get() = hasRules

        /** 行尾开关 / 状态文字的「已开启」。 */
        val checked: Boolean get() = interactive && !whitelisted && !forcedOff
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
    }

    class AppDetail(
        val pkg: String,
        val label: String,
        val whitelisted: Boolean,
        val a11yPaused: Boolean,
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
        /* v2.1.58 应用信息卡数据源（版本/安装时间/最近命中/系统标记）。 */
        val installed: InstalledApp? = null,
    )

    class GlobalSplashInfo(
        val effective: Boolean,
        val override: Boolean?,
        val ruleCount: Int,
        val groupCount: Int,
    )

    // ───────── 订阅 ─────────

    private fun snapshot(): Map<Long, RawSubscription>? =
        (SubscriptionRepository.snapshotFlow.value as? Loadable.Ready)?.value?.subscriptions

    private suspend fun enabledItems(): List<li.gkd.db.SubsItem> =
        runCatching { Db.subsItemDao.queryAll() }.getOrDefault(emptyList())

    private fun countRules(sub: RawSubscription): Int =
        sub.apps.sumOf { a -> a.groups.sumOf { it.rules.size } } + sub.globalGroups.sumOf { it.rules.size }

    private fun seedOf(url: String?): SeedSource? = url?.let { u -> AUX_SEED_SOURCES.firstOrNull { it.urls.any { m -> m == u } } }

    suspend fun subscriptions(): List<SubscriptionInfo> =
        withContext(Dispatchers.IO) {
            val snap = snapshot().orEmpty()
            enabledItems()
                .filter { SubscriptionIds.isRemote(it.id) || it.id == SubscriptionIds.LOCAL }
                .filter { it.id != SubscriptionIds.LOCAL || snap.containsKey(it.id) }
                .sortedWith(compareByDescending<li.gkd.db.SubsItem> { it.id == MAIN_SUBS_ID }.thenByDescending { it.id })
                .map { item ->
                    val raw = snap[item.id]
                    val seed = seedOf(item.updateUrl)
                    SubscriptionInfo(
                        id = item.id,
                        name = raw?.name ?: seed?.name ?: "订阅 ${item.id}",
                        version = raw?.version ?: 0,
                        url = item.updateUrl,
                        enabled = item.enable,
                        removable = EmbeddedSubscriptions.isUserRemovableSubscription(item.id),
                        apps = raw?.apps?.size ?: 0,
                        rules = raw?.let(::countRules) ?: 0,
                        loaded = raw != null,
                        builtin = item.id == MAIN_SUBS_ID || seed != null,
                        attribution = seed?.attribution ?: "",
                        license = seed?.license ?: "",
                    )
                }
                .also { cache.subscriptions = it }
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
                if (item.id != MAIN_SUBS_ID) {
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
                    val raw = snap.getValue(it.id)
                    SubscriptionInfo(
                        id = it.id,
                        name = raw.name,
                        version = raw.version,
                        url = it.updateUrl,
                        enabled = it.enable,
                        removable = false,
                        apps = raw.apps.size,
                        rules = countRules(raw),
                        loaded = true,
                        builtin = true,
                        attribution = "",
                        license = "",
                    )
                }
            RuleStats(
                apps = appIds.size,
                total = total,
                main = mainInfo,
                mainRules = main?.let(::countRules) ?: 0,
                auxiliaryRules = aux,
                localRules = local,
            ).also { cache.stats = it }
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
     * 随包内置的辅助订阅源：首次进入规则页时逐个加入并同步（与参考实现一致，
     * 默认启用）。只执行一次；已在库里的地址不会重复添加；某一条下载失败
     * 不影响其余，失败的可以在「添加订阅源」里重新添加。
     *
     * @return 本次是否有新增（调用方据此刷新列表）。
     */
    suspend fun seedAuxSourcesOnce(): Boolean =
        withContext(Dispatchers.IO) {
            if (prefs().getBoolean(KEY_AUX_SEEDED, false)) return@withContext false
            var added = false
            AUX_SEED_SOURCES.forEach { seed ->
                runCatching {
                    val items = enabledItems()
                    val exists = items.any { item -> seed.urls.any { u -> u == item.updateUrl } }
                    if (!exists) {
                        val r = SubscriptionRepository.addOrModifyRemote(seed.urls.first())
                        if (r is SubscriptionResult.Success) added = true
                    }
                }
            }
            prefs().edit().putBoolean(KEY_AUX_SEEDED, true).apply()
            added
        }

    // ───────── 全局开屏广告 / 开屏跳过文案 ─────────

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
            GlobalSplashInfo(effective, override, groups.sumOf { it.rules.size }, groups.size).also { cache.globalSplash = it }
        }

        /**
         * v2.1.67 辅助订阅源的启用 / 停用（「修改订阅源」页的开关；此前状态只能看不能改）。
         *
         * @return true = 已完成；false = 需要用户确认功耗提示后把 [confirmed] 置 true 再调用一次；
         *         null = 操作失败。
         */
        suspend fun setSourceEnabled(
            id: Long,
            enabled: Boolean,
            confirmed: Boolean = false,
        ): Boolean? =
            withContext(Dispatchers.IO) {
                runCatching { SubscriptionRepository.requestEnabled(id, enabled, confirmed) }.getOrNull()
            }

        /** 「自定义规则」行副注的数据：(已学习规则条数, 本机快照条数)。 */
        suspend fun learningSummary(): Pair<Int, Int> =
            withContext(Dispatchers.IO) {
                val learned = runCatching { LearningRuleStore.loadRules().size }.getOrDefault(0)
                val snapshots = runCatching { LearningSnapshotStore(context.noBackupFilesDir).list().size }.getOrDefault(0)
                learned to snapshots
            }

    /**
     * on=true 强制开启 / false 强制关闭 / null 恢复订阅作者默认。
     * 自定义关键词规则组随全局开屏广告一起启停——关键词只是全局开屏的补充文案。
     */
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
            if (on != null) {
                splashLabelGroupKey()?.let { key ->
                    CustomRules.setEnabled("global", "", key, on)
                }
            }
            error
        }

    /** 自定义关键词规则组在本地订阅里的 key；还没创建时返回 null。 */
    private suspend fun splashLabelGroupKey(): Int? =
        withContext(Dispatchers.IO) {
            val root = runCatching { json.parseToJsonElement(CustomRules.listJson()).jsonObject }.getOrNull() ?: return@withContext null
            root?.get("rules")?.jsonArray.orEmpty()
                .firstOrNull { el ->
                    val r = el.jsonObject
                    r["scope"]?.jsonPrimitive?.content == "global" && r["groupName"]?.jsonPrimitive?.content == SPLASH_LABEL_GROUP
                }
                ?.jsonObject?.get("groupKey")?.jsonPrimitive?.int
        }

    /** 已保存的自定义开屏关键词（存在保留规则组里，每条规则一个关键词）。 */
    suspend fun splashLabels(): List<String> =
        withContext(Dispatchers.IO) {
            val root = runCatching { json.parseToJsonElement(CustomRules.listJson()).jsonObject }.getOrNull()
            root?.get("rules")?.jsonArray.orEmpty()
                .firstOrNull { el ->
                    val r = el.jsonObject
                    r["scope"]?.jsonPrimitive?.content == "global" && r["groupName"]?.jsonPrimitive?.content == SPLASH_LABEL_GROUP
                }
                ?.jsonObject?.get("rules")?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject?.get("name")?.jsonPrimitive?.content }
                .sorted()
        }

    private fun selectorText(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * 把关键词写进保留的全局规则组：
     * 每个关键词一条规则，只在进入应用后的 10 秒内（matchTime）、按钮可见且尺寸
     * 像一个按钮时才匹配，每次进入应用最多点一次（actionMaximum + resetMatch），
     * 应用自己的开屏规则已经命中时让位（disableIfAppGroupMatch）。
     */
    private fun splashLabelGroupJson(labels: List<String>): String {
        val rules =
            JsonArray(
                labels.mapIndexed { index, label ->
                    JsonObject(
                        linkedMapOf(
                            "key" to JsonPrimitive(index),
                            "name" to JsonPrimitive(label),
                            "action" to JsonPrimitive("click"),
                            "matches" to JsonArray(
                                listOf(
                                    JsonPrimitive("[text*=\"${selectorText(label)}\"][text.length<=$MAX_LABEL_LENGTH][width<600 && height<300][visibleToUser=true]"),
                                ),
                            ),
                        ),
                    )
                },
            )
        val group =
            JsonObject(
                linkedMapOf(
                    "name" to JsonPrimitive(SPLASH_LABEL_GROUP),
                    "desc" to JsonPrimitive("开屏跳过文案：自定义关键词"),
                    "matchTime" to JsonPrimitive(10000),
                    "actionMaximum" to JsonPrimitive(1),
                    "resetMatch" to JsonPrimitive("app"),
                    "fastQuery" to JsonPrimitive(true),
                    "disableIfAppGroupMatch" to JsonPrimitive("开屏广告"),
                    "rules" to rules,
                ),
            )
        return json.encodeToString(JsonObject.serializer(), group)
    }

    suspend fun addSplashLabel(label: String): String? {
        val clean = label.trim()
        if (clean.isEmpty()) return "请输入按钮关键词。"
        if (clean.length > MAX_LABEL_LENGTH) return "文案不能超过 $MAX_LABEL_LENGTH 个字符。"
        if (clean.any { it.isISOControl() }) return "请使用单行文案，不含换行或控制字符。"
        val current = splashLabels()
        if (clean in current) return "这个关键词已添加。"
        if (current.size >= MAX_LABELS) return "最多添加 $MAX_LABELS 条自定义关键词。"
        return saveSplashLabels(current + clean)
    }

    suspend fun removeSplashLabel(label: String): String? {
        val current = splashLabels()
        return saveSplashLabels(current - label)
    }

    private suspend fun saveSplashLabels(labels: List<String>): String? =
        withContext(Dispatchers.IO) {
            val result =
                when (val r = CustomRules.upsert(CustomRules.UpsertInput("global", "", splashLabelGroupKey(), splashLabelGroupJson(labels.sorted())))) {
                    is CustomRules.OpResult.Ok -> null
                    is CustomRules.OpResult.Err -> r.reason
                }
            // 全局开屏广告关着时，新写入的关键词规则组同样保持不生效
            if (result == null && globalSplash()?.effective == false) {
                splashLabelGroupKey()?.let { key -> CustomRules.setEnabled("global", "", key, false) }
            }
            result
        }

    // ───────── 自定义规则 ─────────

    suspend fun customRules(): List<CustomRuleInfo> =
        withContext(Dispatchers.IO) {
            val root = json.parseToJsonElement(CustomRules.listJson()).jsonObject
            root["rules"]?.jsonArray.orEmpty().mapNotNull { el ->
                val r = el.jsonObject
                // 开屏跳过文案的保留规则组由「开屏跳过文案」页管理，不进自定义名单
                if (r["scope"]?.jsonPrimitive?.content == "global" && r["groupName"]?.jsonPrimitive?.content == SPLASH_LABEL_GROUP) {
                    return@mapNotNull null
                }
                val override = r["configEnable"]?.jsonPrimitive?.booleanOrNull
                val ruleArr = r["rules"]?.jsonArray
                CustomRuleInfo(
                    scope = r["scope"]?.jsonPrimitive?.content ?: "app",
                    appId = r["appId"]?.jsonPrimitive?.content ?: "",
                    groupKey = r["groupKey"]!!.jsonPrimitive.int,
                    name = r["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "自定义规则",
                    desc = r["remark"]?.jsonPrimitive?.content ?: "",
                    enabled = r["enabled"]?.jsonPrimitive?.boolean ?: (override ?: true),
                    valid = !(r["invalid"]?.jsonPrimitive?.boolean ?: false),
                    rules = ruleArr?.size ?: 0,
                    summary = ruleSummary(ruleArr),
                    matches = ruleArr?.firstOrNull()?.jsonObject?.get("matches")?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.content },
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

    suspend fun setCustomEnabled(
        rule: CustomRuleInfo,
        enable: Boolean,
    ): String? =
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

    // ───────── 应用名单 ─────────

    /** 白名单：名单内的应用引擎完全不介入（「仅名单内生效」开启时语义反转，见 [matchAllowMode]）。 */
    val whitelist: StateFlow<Set<String>>
        get() = SettingsRepository.blockMatchAppList

    suspend fun setWhitelisted(pkg: String, on: Boolean) {
        SettingsRepository.updateBlockMatchAppList { if (on) it + pkg else it - pkg }
    }

    val settings: StateFlow<SettingsStore>
        get() = SettingsRepository.settings

    /** 仅名单内生效：开启后只有名单内应用参与跳过，名单外一律忽略（同一份名单，语义反转）。 */
    suspend fun setMatchAllowMode(enabled: Boolean) {
        SettingsRepository.updateSettings { it.copy(matchAllowMode = enabled) }
    }

    /** 局部关闭名单：名单内的应用在前台时，无障碍服务整体暂停，离开后自动恢复。 */
    val a11yPauseList: StateFlow<Set<String>>
        get() = SettingsRepository.blockA11yAppList

    /** 局部关闭总开关。 */
    suspend fun setA11yPauseEnabled(enabled: Boolean) {
        SettingsRepository.setBlockA11yAppListEnabled(enabled)
        migrateA11yPauseList()
    }

    suspend fun setA11yPaused(
        pkg: String,
        on: Boolean,
    ) {
        SettingsRepository.updateBlockA11yAppList { if (on) it + pkg else it - pkg }
        migrateA11yPauseList()
    }

    /** 进入应用模块时调用一次：把局部关闭名单切到独立名单（旧版本跟随白名单）。 */
    suspend fun ensureA11yPauseListMigrated() = migrateA11yPauseList()

    /**
     * 局部关闭名单从「跟随白名单」切到独立名单（只切一次）：
     * 旧版本里名单跟随白名单，这里把当时的白名单复制进来，保证升级后行为不变。
     */
    private suspend fun migrateA11yPauseList() {
        val s = SettingsRepository.settings.value
        if (!s.blockA11yAppListFollowMatch) return
        if (s.enableBlockA11yAppList) {
            val matchList = SettingsRepository.blockMatchAppList.value
            if (matchList.isNotEmpty()) SettingsRepository.updateBlockA11yAppList { it + matchList }
        }
        SettingsRepository.updateSettings { it.copy(blockA11yAppListFollowMatch = false) }
    }

    // ───────── 已安装应用 ─────────

    /**
     * v2.1.58 全量应用并集（启动器声明 ∪ 全量安装包）：
     * queryIntentActivities(LAUNCHER) ∪ getInstalledApplications —— 无启动器
     * 的系统工具包（设置类/引擎类/厂商组件）也显示（v2.1.57 前按
     * launchIntent 过滤会漏掉一大部分设备内容——用户实锤「没有完整显示
     * 设备上的内容」）。dedup by 包名；最近命中时间供详情信息卡。
     */
    suspend fun installedApps(): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            runCatching {
                val byPkg = LinkedHashMap<String, ApplicationInfo>()
                for (ai in pm.getInstalledApplications(0)) byPkg[ai.packageName] = ai
                runCatching {
                    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    for (ri in pm.queryIntentActivities(intent, 0)) {
                        byPkg.putIfAbsent(ri.activityInfo.packageName, ri.activityInfo.applicationInfo)
                    }
                }
                val skipTimes = runCatching { Db.ruleTriggerStatsDao.queryAll().orEmpty() }
                    .getOrDefault(emptyList())
                    .filter { it.lastTriggerTime > 0 }
                    .groupBy({ it.appId }, { it.lastTriggerTime })
                    .mapValues { (_, ts) -> ts.max() }
                byPkg.values
                    .filter { it.packageName != context.packageName }
                    .map { ai ->
                        val pi = runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
                        InstalledApp(
                            pkg = ai.packageName,
                            label = labelOf(pm, ai),
                            system = isSystem(ai),
                            enabled = ai.enabled,
                            firstInstallTime = pi?.firstInstallTime ?: 0L,
                            versionName = pi?.versionName ?: "",
                            versionCode = pi?.let { it.versionCode.toLong() } ?: 0L,
                            lastSkipAt = skipTimes[ai.packageName] ?: 0L,
                        )
                    }.sortedBy { it.label }
            }.getOrDefault(emptyList())
                .also { list ->
                    cache.installed = list
                    cache.installedAt = System.currentTimeMillis()
                }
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

    /** 每个已安装应用有规则的「跳过类型」图标（按分类名去重，顺序固定）。 */
    suspend fun appTypeIcons(installed: Set<String>): Map<String, List<String>> =
        withContext(Dispatchers.IO) {
            val snap = snapshot().orEmpty()
            val out = mutableMapOf<String, MutableList<String>>()
            enabledItems().filter { it.enable }.forEach { item ->
                val raw = snap[item.id] ?: return@forEach
                raw.apps.forEach { app ->
                    if (app.id !in installed) return@forEach
                    app.groups.forEach { g ->
                        val cat = raw.getCategory(g.name)?.name ?: return@forEach
                        val icon = categoryIcon(cat)
                        val list = out.getOrPut(app.id) { mutableListOf() }
                        if (icon !in list) list += icon
                    }
                }
            }
            out
        }

    /** 每个应用最近一次规则命中的时间（「最近跳过」排序用）。 */
    suspend fun lastSkipTimes(): Map<String, Long> =
        withContext(Dispatchers.IO) {
            runCatching { Db.ruleTriggerStatsDao.queryAll() }.getOrNull().orEmpty()
                .groupBy { it.appId }
                .mapValues { (_, list) -> list.maxOf { it.lastTriggerTime } }
        }

    suspend fun setApp(
        pkg: String,
        rows: List<AppRuleRow>,
        on: Boolean,
    ): String? {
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
                    val pi = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
                    val lastSkipAt = runCatching {
                        Db.ruleTriggerStatsDao.queryAll().orEmpty()
                            .filter { it.appId == pkg && it.lastTriggerTime > 0 }
                            .maxOfOrNull { it.lastTriggerTime } ?: 0L
                    }.getOrDefault(0L)
                    InstalledApp(
                        pkg = pkg,
                        label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg),
                        system = isSystem(ai),
                        enabled = ai.enabled,
                        firstInstallTime = pi?.firstInstallTime ?: 0L,
                        versionName = pi?.versionName ?: "",
                        versionCode = pi?.let { it.versionCode.toLong() } ?: 0L,
                        lastSkipAt = lastSkipAt,
                    )
                }
            val snap = snapshot().orEmpty()
            val configs = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
            val rows = appRowsOf(pkg, snap, configs)
            val whitelisted = pkg in SettingsRepository.blockMatchAppList.value
            val a11yPaused = pkg in SettingsRepository.blockA11yAppList.value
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
                val type = if (isGlobal) li.gkd.db.RuleGroupType.Global else li.gkd.db.RuleGroupType.App
                val subsConfig: li.gkd.db.SubsGroupConfig? =
                    if (isGlobal) {
                        configs?.globalGroupConfigs?.firstOrNull { it.subsId == item.id && it.groupKey == g.key }
                    } else {
                        configs?.appGroupConfigs?.firstOrNull { it.subsId == item.id && it.appId == pkg && it.groupKey == g.key }
                    }
                val override = subsConfig?.enable
                val effective = !appOff && RuleGroupPolicy.getGroupEnabled(g, subsConfig, category, categoryConfig)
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
                a11yPaused = a11yPaused,
                forcedOff = rows.any { it.appOverride == false },
                appOverride = rows.mapNotNull { it.appOverride }.distinct().singleOrNull(),
                system = installed?.system ?: false,
                globalGroups = globalGroups.sortedWith(compareBy({ it.categoryName ?: "" }, { it.name })),
                groups = groups.sortedWith(compareBy({ it.categoryName ?: "" }, { it.name })),
                customRules = customRules().filter { it.scope == "app" && it.appId == pkg },
                inGeneralScope = globalGroups.isNotEmpty(),
                installed = installed,
            )
        }

    /** 「跳过类型」整类启停（只影响这个应用）：开 = 分类下作者默认开启的组恢复跟随；关 = 分类下全部组停用。 */
    suspend fun setType(
        pkg: String,
        groups: List<GroupInfo>,
        on: Boolean,
    ): String? {
        var error: String? = null
        groups.forEach { g ->
            if (on && g.authorDefault == false) return@forEach // 批量开启不替用户打开作者标注「慎用 / 默认关」的组
            val r = setGroup(g, pkg, if (on) "follow" else "off")
            if (r != null && error == null) error = r
        }
        return error
    }

    suspend fun setGroup(
        group: GroupInfo,
        pkg: String,
        action: String,
    ): String? =
        withContext(Dispatchers.IO) {
            val obj =
                json.parseToJsonElement(
                    SubsCategoryControls.setGroupJson(group.subsId, pkg, group.groupKey, action, group.groupType),
                ).jsonObject
            if (obj["ok"]?.jsonPrimitive?.boolean == true) null else obj["error"]?.jsonPrimitive?.content
        }

    companion object {
        const val MAIN_SUBS_ID = 667L

        /**
         * v2.1.67 进程内快照缓存。
         *
         * 规则 / 应用 / 白名单页每次进入都是一个新 Activity，此前首帧只有占位
         * （0 覆盖应用 / 加载圈），数据回来后再整屏跳变——这是「进入有顿挫感」的主因。
         * 现在进入时先用上一次的结果即时成帧，再在后台刷新；缓存只是几个内存字段，
         * 退出页面不会留下任何定时器或监听器。
         */
        val cache = ModuleCache()

        /** 已安装应用列表的新鲜期：期内重复进入应用 / 白名单页不再全量扫描包管理器。 */
        const val INSTALLED_FRESH_MILLIS = 30_000L
        private const val CUSTOM_GROUP_PREFIX = "自定义·"
        private const val KEY_AUX_SEEDED = "aux_seeded_v2"

        /** 开屏跳过文案的保留规则组名。 */
        const val SPLASH_LABEL_GROUP = "自定义·开屏跳过文案"
        const val MAX_LABELS = 30
        const val MAX_LABEL_LENGTH = 24

        /**
         * 随包内置的辅助订阅源：与参考实现同一批来源。地址优先选国内可达的镜像
         * （本引擎没有逐源镜像回退，只有主订阅内置了回退链）。
         */
        val AUX_SEED_SOURCES =
            listOf(
                SeedSource("火山虾", 557L, "", "", listOf("https://fastly.jsdelivr.net/gh/VolcanoSAhrimp/gkd-rule@main/dist/gkd.json5")),
                SeedSource("少年阿鲲", 777L, "", "", listOf("https://gkd-rules-777.pages.dev/gkd.json5")),
                SeedSource("梦念逍遥", 1L, "", "MIT", listOf("https://registry.npmmirror.com/gkd-subscription/latest/files/dist/gkd.json5")),
                SeedSource("甘霖", 233L, "", "MIT", listOf("https://cdn.jsdelivr.net/gh/ganlinte/GKD-subscription@main/dist/ganlin_gkd.json5")),
                SeedSource("Adpro", 825L, "", "SATA-2.0", listOf("https://cdn.jsdelivr.net/gh/Adpro-Team/GKD_subscription@main/dist/Adpro_gkd.json5")),
                SeedSource("AIsouler", 666L, "", "", listOf("https://cdn.jsdelivr.net/gh/AIsouler/GKD_subscription@main/dist/AIsouler_gkd.json5")),
            )
    }
}

/** 内置订阅源条目（名称 + 地址 + 许可）。 */
class SeedSource(
    val name: String,
    val id: Long,
    val attribution: String,
    val license: String,
    val urls: List<String>,
)

/** 「跳过类型」→ 图标（规则模块与应用模块共用同一张表）。 */
internal fun categoryIcon(type: String): String =
    when {
        type.contains("开屏") -> "🚀"
        type.contains("全屏") -> "🔳"
        type.contains("局部") -> "🧩"
        type.contains("更新") -> "🔄"
        type.contains("评价") || type.contains("评分") -> "⭐"
        type.contains("通知") || type.contains("提醒") -> "🔔"
        type.contains("跳转") -> "↪️"
        type.contains("青少年") -> "🧒"
        type.contains("功能") -> "🛠️"
        type.contains("弹窗") -> "💬"
        else -> "📦"
    }

/** [ModuleRepository] 的进程内快照（仓库在 IO 线程写入，页面在主线程读取）。 */
class ModuleCache {
    @Volatile var stats: ModuleRepository.RuleStats? = null
    @Volatile var globalSplash: ModuleRepository.GlobalSplashInfo? = null
    @Volatile var subscriptions: List<ModuleRepository.SubscriptionInfo>? = null

    @Volatile var installed: List<ModuleRepository.InstalledApp>? = null
    @Volatile var installedAt: Long = 0L
    @Volatile var ruleRows: Map<String, List<ModuleRepository.AppRuleRow>>? = null
    @Volatile var typeIcons: Map<String, List<String>>? = null
    @Volatile var lastSkip: Map<String, Long>? = null

    fun installedExpired(now: Long = System.currentTimeMillis()): Boolean = installed == null || now - installedAt > ModuleRepository.INSTALLED_FRESH_MILLIS

    /** 两份列表的包名集合是否一致（一致则不必重算规则行）。 */
    fun samePackages(fresh: List<ModuleRepository.InstalledApp>): Boolean {
        val old = installed ?: return false
        if (old.size != fresh.size) return false
        return old.map { it.pkg }.toSet() == fresh.map { it.pkg }.toSet()
    }
}
