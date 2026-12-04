package li.gkd.app.subscription

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.state.Loadable
import li.gkd.db.Db
import li.gkd.db.SubscriptionIds
import li.gkd.db.SubscriptionConfigStore

/**
 * v2.1.3 用户自定义规则（反馈 #2148「希望增加自定义规则入口」——用户晒出
 * 自用 App 的「新增自定义规则」表单：备注/包名/前置文字/按钮文字/完全一致
 * 开关，请求开屏卫士提供同等入口；实现方式对照 GKD 本地订阅源码）。
 *
 * ## 设计（GKD 本地订阅 #−2 = 用户所有权规则面）
 * - H5 表单四字段 + 完全一致开关 → 组装成标准 GKD 规则组合入本地订阅；
 * - 组名前缀 [GROUP_PREFIX] 识别自定义组（厂商官方补充规则无此前缀，互不干扰）；
 * - 表单原始字段以紧凑 JSON 存于组 desc（H5 列表回读展示，不反解析选择器）；
 * - 包名留空 = 全局组（matchAnyApp，所有应用生效，卫士自身界面除外——
 *   GlobalRule.matchActivity 对 META.appId 恒 false 为既有内核约束）；
 * - 前置文字 = preKeys 前置规则（action none：只确认在场绝不点击），
 *   按钮规则 preKeys 关联——前置文字可见时才允许点击，防误触保险丝。
 *
 * ## 保险丝（防用户规则失控——任意文字按钮自动点击属高危能力）
 * - 组级 actionCd 2000ms：同一规则两次触发至少间隔 2 秒；
 * - 组级 actionMaximum 6：单页面最多出手 6 次，切页自动复位
 *   （resetMatch 默认 activity）；选择器恒挂 [visibleToUser=true]；
 * - 完全一致（默认开）：text 精确等值——「允许」不会点到「不允许」
 *   （包含匹配 text* 时 H5 表单明示风险，由用户主动取消勾选）。
 */
object CustomRules {
    /** 自定义组名前缀（组名即用户可读标识：`自定义·<备注>`）。 */
    const val GROUP_PREFIX = "自定义·"

    /** 保险丝参数（组级，规则级继承——见类注释）。 */
    const val GROUP_ACTION_CD = 2000L
    const val GROUP_ACTION_MAXIMUM = 6

    /** H5 表单规格（payload 与组 desc 双向同一形态）。 */
    @Serializable
    data class Spec(
        /** 备注（可空，≤20 字）——作为组名后缀展示。 */
        val remark: String = "",
        /** 应用包名（空 = 所有应用 → 全局组）。 */
        val appId: String = "",
        /** 屏幕上要先出现的文字（可空，≤30 字）——preKeys 前置。 */
        val preText: String = "",
        /** 要点击的按钮文字（必填，≤30 字）。 */
        val buttonText: String = "",
        /** 按钮文字完全一致（默认 true：text 精确等值）。 */
        val exactMatch: Boolean = true,
    )

    sealed interface OpResult {
        data class Ok(val name: String) : OpResult

        data class Err(val reason: String) : OpResult
    }

    private val payloadJson = Json { ignoreUnknownKeys = true }

    fun parseSpec(payload: String): Spec? =
        runCatching { payloadJson.decodeFromString(Spec.serializer(), payload) }.getOrNull()

    /** 校验（返回 null = 通过；错误信息直接面向 H5 展示）。 */
    fun validate(spec: Spec): String? {
        val btn = spec.buttonText.trim()
        if (btn.isEmpty()) return "按钮文字不能为空"
        if (btn.length > 30) return "按钮文字过长（最多 30 字）"
        if (spec.preText.length > 30) return "前置文字过长（最多 30 字）"
        if (spec.remark.length > 20) return "备注过长（最多 20 字）"
        val pkg = spec.appId.trim()
        if (pkg.isNotEmpty() && !APP_ID_REGEX.matches(pkg)) {
            return "应用包名格式不正确（形如 com.tencent.mm，或留空对所有应用生效）"
        }
        if (btn.any { it.code < 0x20 } || spec.preText.any { it.code < 0x20 }) {
            return "文字不能包含换行或控制字符"
        }
        return null
    }

    private val APP_ID_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    /* ───────── 选择器构造（gkd-selector 字符串字面量：\" \\\\ 与 \\u 转义）───────── */

    internal fun selectorLiteral(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        sb.append('"')
        for (c in raw) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '"' -> sb.append("\\\"")
                c.code < 0x20 -> sb.append(String.format("\\u%04x", c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** 前置文字匹配（包含匹配：前缀文字常为长文案的一部分）。 */
    internal fun preSelector(preText: String): String =
        "[text*=${selectorLiteral(preText)}][visibleToUser=true]"

    /** 按钮文字匹配（完全一致 = text 精确等值；包含 = text* 子串）。 */
    internal fun buttonSelector(buttonText: String, exact: Boolean): String =
        if (exact) "[text=${selectorLiteral(buttonText)}][visibleToUser=true]"
        else "[text*=${selectorLiteral(buttonText)}][visibleToUser=true]"

    /* ───────── 规则组构造（纯函数——jvmTest 直接覆盖）───────── */

    /** 展示名：备注优先，留空用按钮文字生成。 */
    internal fun displayName(spec: Spec): String {
        val remark = spec.remark.trim()
        if (remark.isNotEmpty()) return remark.take(20)
        return "点击「${spec.buttonText.trim().take(6)}」"
    }

    /** 同名避让：`自定义·x`、`自定义·x 2`、`自定义·x 3`…（组名在作用域内唯一）。 */
    internal fun uniqueGroupName(existingNames: Collection<String>, base: String): String {
        val prefix = GROUP_PREFIX + base
        if (prefix !in existingNames) return prefix
        var n = 2
        while ("$prefix $n" in existingNames) n++
        return "$prefix $n"
    }

    /** 组 desc：表单原始字段紧凑 JSON（H5 列表回读，不反解析选择器）。 */
    internal fun specDesc(spec: Spec): String =
        buildJsonObject {
            put("v", 1)
            put("remark", spec.remark.trim())
            put("pre", spec.preText.trim())
            put("btn", spec.buttonText.trim())
            put("exact", spec.exactMatch)
        }.toString()

    private fun buildRules(spec: Spec): List<RawSubscription.RawAppRule> {
        val rules = mutableListOf<RawSubscription.RawAppRule>()
        if (spec.preText.isNotBlank()) {
            rules += fullRule(
                key = 0,
                name = "前置",
                action = "none",
                preKeys = null,
                matches = listOf(preSelector(spec.preText.trim())),
            )
        }
        rules += fullRule(
            key = if (spec.preText.isNotBlank()) 1 else 0,
            name = "点击",
            action = null,
            preKeys = if (spec.preText.isNotBlank()) listOf(0) else null,
            matches = listOf(buttonSelector(spec.buttonText.trim(), spec.exactMatch)),
        )
        return rules
    }

    /** RawAppRule 无字段默认值（解析器手工补 null）——此处集中补全。 */
    private fun fullRule(
        key: Int,
        name: String,
        action: String?,
        preKeys: List<Int>?,
        matches: List<String>,
    ): RawSubscription.RawAppRule =
        RawSubscription.RawAppRule(
            key = key,
            name = name,
            preKeys = preKeys,
            action = action,
            position = null,
            swipeArg = null,
            matches = matches,
            excludeMatches = null,
            excludeAllMatches = null,
            anyMatches = null,
            actionCdKey = null,
            actionMaximumKey = null,
            actionCd = null,
            actionDelay = null,
            fastQuery = null,
            matchRoot = null,
            actionMaximum = null,
            priorityTime = null,
            priorityActionMaximum = null,
            order = null,
            forcedTime = null,
            matchDelay = null,
            matchTime = null,
            resetMatch = null,
            snapshotUrls = null,
            excludeSnapshotUrls = null,
            exampleUrls = null,
            activityIds = null,
            excludeActivityIds = null,
            versionCode = null,
            versionName = null,
        )

    /** 应用级规则组（包名指定时）。 */
    internal fun buildApp(spec: Spec, groupName: String): RawSubscription.RawApp =
        RawSubscription.RawApp(
            id = spec.appId.trim(),
            name = null,
            groups =
                listOf(
                    RawSubscription.RawAppGroup(
                        key = 0,
                        name = groupName,
                        desc = specDesc(spec),
                        enable = true,
                        scopeKeys = null,
                        actionCdKey = null,
                        actionMaximumKey = null,
                        actionCd = GROUP_ACTION_CD,
                        actionDelay = null,
                        fastQuery = true,
                        matchRoot = null,
                        actionMaximum = GROUP_ACTION_MAXIMUM,
                        priorityTime = null,
                        priorityActionMaximum = null,
                        order = null,
                        forcedTime = null,
                        matchDelay = null,
                        matchTime = null,
                        resetMatch = null,
                        snapshotUrls = null,
                        excludeSnapshotUrls = null,
                        exampleUrls = null,
                        activityIds = null,
                        excludeActivityIds = null,
                        rules = buildRules(spec),
                        versionCode = null,
                        versionName = null,
                        ignoreGlobalGroupMatch = null,
                    ),
                ),
        )

    /** 全局规则组（包名留空 = 所有应用）。 */
    internal fun buildGlobalGroup(spec: Spec, groupName: String): RawSubscription.RawGlobalGroup =
        RawSubscription.RawGlobalGroup(
            key = 0,
            name = groupName,
            desc = specDesc(spec),
            enable = true,
            scopeKeys = null,
            actionCdKey = null,
            actionMaximumKey = null,
            actionCd = GROUP_ACTION_CD,
            actionDelay = null,
            fastQuery = true,
            matchRoot = null,
            actionMaximum = GROUP_ACTION_MAXIMUM,
            priorityTime = null,
            priorityActionMaximum = null,
            order = null,
            forcedTime = null,
            matchDelay = null,
            matchTime = null,
            resetMatch = null,
            snapshotUrls = null,
            excludeSnapshotUrls = null,
            exampleUrls = null,
            matchAnyApp = true,
            matchSystemApp = null,
            matchLauncher = null,
            disableIfAppGroupMatch = null,
            rules =
                buildRules(spec).map { r ->
                    RawSubscription.RawGlobalRule(
                        key = r.key,
                        name = r.name,
                        actionCd = r.actionCd,
                        actionDelay = r.actionDelay,
                        fastQuery = r.fastQuery,
                        matchRoot = r.matchRoot,
                        matchDelay = r.matchDelay,
                        matchTime = r.matchTime,
                        actionMaximum = r.actionMaximum,
                        resetMatch = r.resetMatch,
                        actionCdKey = r.actionCdKey,
                        actionMaximumKey = r.actionMaximumKey,
                        priorityTime = r.priorityTime,
                        priorityActionMaximum = r.priorityActionMaximum,
                        order = r.order,
                        forcedTime = r.forcedTime,
                        snapshotUrls = r.snapshotUrls,
                        excludeSnapshotUrls = r.excludeSnapshotUrls,
                        exampleUrls = r.exampleUrls,
                        preKeys = r.preKeys,
                        action = r.action,
                        position = r.position,
                        swipeArg = r.swipeArg,
                        matches = r.matches,
                        excludeMatches = r.excludeMatches,
                        excludeAllMatches = r.excludeAllMatches,
                        anyMatches = r.anyMatches,
                        apps = null,
                    )
                },
            apps = null,
        )

    /* ───────── 读写操作（订阅库就绪后可用）───────── */

    private fun localSnapshot(): RawSubscription? =
        when (val state = SubscriptionRepository.snapshotFlow.value) {
            is Loadable.Ready -> state.value.subscriptions[SubscriptionIds.LOCAL]
            else -> null
        }

    /** 新增：同名避让 → 标准校验链（选择器语法/组名）→ 合入本地订阅 → 确保本地订阅已启用。 */
    suspend fun add(spec: Spec): OpResult =
        withContext(Dispatchers.IO) {
            validate(spec)?.let { return@withContext OpResult.Err(it) }
            val current =
                localSnapshot()
                    ?: return@withContext OpResult.Err("订阅库未就绪，请过几秒再试")
            val appId = spec.appId.trim()
            val (groupName, merged) =
                if (appId.isNotEmpty()) {
                    val existing = current.getApp(appId).groups.map { it.name }
                    val name = uniqueGroupName(existing, displayName(spec))
                    val app = buildApp(spec, name)
                    app.groups.single().let { group ->
                        group.validationError?.let { err ->
                            return@withContext OpResult.Err("规则语法校验失败：${err.readableDetail()}")
                        }
                    }
                    name to SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { sub ->
                        sub.editResult { mergeApp(app) }
                    }
                } else {
                    val existing = current.globalGroups.map { it.name }
                    val name = uniqueGroupName(existing, displayName(spec))
                    val group = buildGlobalGroup(spec, name)
                    group.validationError?.let { err ->
                        return@withContext OpResult.Err("规则语法校验失败：${err.readableDetail()}")
                    }
                    name to SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { sub ->
                        sub.editResult { appendGlobalGroup(group) }
                    }
                }
            when (merged) {
                is SubscriptionEditResult.Rejected ->
                    OpResult.Err("保存失败：${merged.reason.name}")
                is SubscriptionEditResult.Success -> {
                    if (!ensureLocalEnabled()) {
                        return@withContext OpResult.Err("本地订阅未初始化，请稍后重试")
                    }
                    EngineEventLogWriter.log(
                        kind = "custom_rule_added",
                        message = "✍️ 自定义规则已保存：$groupName" +
                            "（${if (appId.isEmpty()) "所有应用" else appId} · " +
                            "按钮「${spec.buttonText.trim().take(12)}」" +
                            (if (spec.preText.isNotBlank()) " · 前置「${spec.preText.trim().take(12)}」" else "") +
                            "）——屏幕出现即自动点击",
                    )
                    OpResult.Ok(groupName)
                }
            }
        }

    /** 删除（scope：app=应用组 / global=全局组）。 */
    suspend fun remove(scope: String, appId: String, groupKey: Int): OpResult =
        withContext(Dispatchers.IO) {
            val result =
                SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { sub ->
                    sub.editResult {
                        val removed =
                            if (scope == "global") {
                                removeGlobalGroups { it.key == groupKey && it.name.startsWith(GROUP_PREFIX) }
                            } else {
                                removeAppGroups(appId, removeAppIfEmpty = true) {
                                    it.key == groupKey && it.name.startsWith(GROUP_PREFIX)
                                }
                            }
                        if (removed.isEmpty()) {
                            SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleMissing)
                        } else {
                            SubscriptionEditResult.Success(true)
                        }
                    }
                }
            when (result) {
                is SubscriptionEditResult.Rejected ->
                    if (result.reason == SubscriptionFailureReason.RuleMissing) {
                        OpResult.Err("规则不存在或已删除")
                    } else {
                        OpResult.Err("删除失败：${result.reason.name}")
                    }
                is SubscriptionEditResult.Success ->
                    if (result.value) OpResult.Ok("") else OpResult.Err("规则不存在或已删除")
            }
        }

    /** 单条启停（写组级配置覆盖，不动规则本体——可随时恢复）。 */
    suspend fun setEnabled(
        scope: String,
        appId: String,
        groupKey: Int,
        enable: Boolean,
    ): OpResult =
        withContext(Dispatchers.IO) {
            try {
                if (scope == "global") {
                    SubscriptionConfigStore.updateGlobalGroupConfig(SubscriptionIds.LOCAL, groupKey) {
                        it.copy(enable = enable)
                    }
                } else {
                    SubscriptionConfigStore.updateAppGroupConfig(SubscriptionIds.LOCAL, appId, groupKey) {
                        it.copy(enable = enable)
                    }
                }
                OpResult.Ok("")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                OpResult.Err("操作失败：${e.message ?: "未知错误"}")
            }
        }

    /** 本地订阅行存在且已启用；enable=false 时拉起（H5 无订阅管理入口——自愈式修复）。 */
    private suspend fun ensureLocalEnabled(): Boolean =
        try {
            val item = Db.subsItemDao.queryAll().firstOrNull { it.id == SubscriptionIds.LOCAL }
                ?: return false
            if (!item.enable) SubscriptionRepository.requestEnabled(SubscriptionIds.LOCAL, true)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    /* ───────── 列表（H5 回读）───────── */

    private data class Entry(
        val scope: String,
        val appId: String,
        val groupKey: Int,
        val groupName: String,
        val remark: String,
        val preText: String,
        val buttonText: String,
        val exactMatch: Boolean,
        val enabled: Boolean,
        val invalid: Boolean,
    )

    private fun entryOf(
        scope: String,
        appId: String,
        groupKey: Int,
        groupName: String,
        desc: String?,
        groupEnable: Boolean?,
        configEnable: Boolean?,
        valid: Boolean,
    ): Entry {
        val spec = desc?.let { parseSpecDesc(it) }
        return Entry(
            scope = scope,
            appId = appId,
            groupKey = groupKey,
            groupName = groupName,
            remark = spec?.first ?: groupName.removePrefix(GROUP_PREFIX),
            preText = spec?.second ?: "",
            buttonText = spec?.third ?: "",
            exactMatch = spec?.fourth ?: true,
            enabled = configEnable ?: groupEnable ?: true,
            invalid = !valid,
        )
    }

    /** desc 紧凑 JSON → (remark, pre, btn, exact)；坏值容错回退。 */
    private fun parseSpecDesc(desc: String): Tuple4? =
        runCatching {
            val obj = payloadJson.parseToJsonElement(desc) as? JsonObject ?: return null
            val remark = (obj["remark"] as? JsonPrimitive)?.content ?: ""
            val pre = (obj["pre"] as? JsonPrimitive)?.content ?: ""
            val btn = (obj["btn"] as? JsonPrimitive)?.content ?: ""
            val exact = (obj["exact"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (btn.isEmpty()) null else Tuple4(remark, pre, btn, exact)
        }.getOrNull()

    private data class Tuple4(
        val first: String,
        val second: String,
        val third: String,
        val fourth: Boolean,
    )

    /** H5 列表 JSON：{ok, localEnabled, rules:[{scope,appId,appLabel,groupKey,groupName,remark,preText,buttonText,exactMatch,enabled,invalid}]} */
    suspend fun listJson(): String =
        withContext(Dispatchers.IO) {
            val current = localSnapshot()
            if (current == null) {
                return@withContext "{\"ok\":false,\"error\":\"订阅库未就绪\"}"
            }
            val config = runCatching { SubscriptionConfigStore.capture() }.getOrNull()
            val appConfigKeys =
                config?.appGroupConfigs.orEmpty().associateBy { Triple(it.subsId, it.appId, it.groupKey) }
            val globalConfigKeys =
                config?.globalGroupConfigs.orEmpty().associateBy { it.subsId to it.groupKey }
            val apps = AppInfoRepository.snapshot?.apps ?: emptyMap()

            val entries = mutableListOf<Entry>()
            current.apps.forEach { app ->
                app.groups
                    .filter { it.name.startsWith(GROUP_PREFIX) }
                    .forEach { group ->
                        entries += entryOf(
                            scope = "app",
                            appId = app.id,
                            groupKey = group.key,
                            groupName = group.name,
                            desc = group.desc,
                            groupEnable = group.enable,
                            configEnable = appConfigKeys[Triple(SubscriptionIds.LOCAL, app.id, group.key)]?.enable,
                            valid = group.valid,
                        )
                    }
            }
            current.globalGroups
                .filter { it.name.startsWith(GROUP_PREFIX) }
                .forEach { group ->
                    entries += entryOf(
                        scope = "global",
                        appId = "",
                        groupKey = group.key,
                        groupName = group.name,
                        desc = group.desc,
                        groupEnable = group.enable,
                        configEnable = globalConfigKeys[SubscriptionIds.LOCAL to group.key]?.enable,
                        valid = group.valid,
                    )
                }

            val localEnabled =
                runCatching {
                    Db.subsItemDao.queryAll().firstOrNull { it.id == SubscriptionIds.LOCAL }?.enable
                }.getOrNull() ?: false

            buildString {
                append("{\"ok\":true,\"localEnabled\":").append(localEnabled)
                append(",\"rules\":[")
                entries.forEachIndexed { i, e ->
                    if (i > 0) append(",")
                    append("{\"scope\":").append(jsonStr(e.scope))
                    append(",\"appId\":").append(jsonStr(e.appId))
                    append(",\"appLabel\":").append(jsonStr(apps[e.appId]?.name ?: ""))
                    append(",\"groupKey\":").append(e.groupKey)
                    append(",\"groupName\":").append(jsonStr(e.groupName))
                    append(",\"remark\":").append(jsonStr(e.remark))
                    append(",\"preText\":").append(jsonStr(e.preText))
                    append(",\"buttonText\":").append(jsonStr(e.buttonText))
                    append(",\"exactMatch\":").append(e.exactMatch)
                    append(",\"enabled\":").append(e.enabled)
                    append(",\"invalid\":").append(e.invalid)
                    append("}")
                }
                append("]}")
            }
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

/** 校验错误 → 面向 H5 的可读信息（选择器错误带原始片段；其余给稳定分类名）。 */
private fun RuleValidationError.readableDetail(): String =
    when (this) {
        is RuleValidationError.SelectorError -> "选择器无效（$source）：$detail"
        is RuleValidationError.InvalidPosition -> "坐标配置无效"
        is RuleValidationError.InvalidVersionPattern -> "版本条件无效（$field）"
    }
