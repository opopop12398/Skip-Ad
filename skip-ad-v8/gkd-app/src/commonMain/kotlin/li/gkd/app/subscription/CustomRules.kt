package li.gkd.app.subscription

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import li.gkd.app.app.AppInfoRepository
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.state.Loadable
import li.gkd.db.Db
import li.gkd.db.SubscriptionIds
import li.gkd.db.SubscriptionConfigStore

/**
 * v2.1.4 用户自定义规则——GKD 源码路线重写（用户指令 2026-12-04：「自定义规则
 * 模块的实现按GKD源码来，不要自己独创，根据现有版本的设计结合GKD源码进行
 * 结合实现」）。
 *
 * ## v2.1.3 → v2.1.4 路线定案（CLAUDE.md §二十八）
 * v2.1.3 的四字段表单糖（remark/preText/buttonText/exactMatch → 原生侧手工
 * 组装选择器）被判定为「自己独创」——本轮起整条链路只走 GKD 自己的构件：
 *
 * | 环节 | v2.1.3（独创糖） | v2.1.4（GKD 源码） |
 * | --- | --- | --- |
 * | 规则解析 | Spec 数据类 + 手工构造 RawAppGroup | [SubscriptionInputParser]（GKD 订阅 JSON5 解析器，含选择器编译校验/键填充） |
 * | 合入/替换 | mergeApp / appendGlobalGroup | 同左（GKD 编辑器 DSL）+ [SubscriptionEditor.replaceAppGroup]/[replaceGlobalGroup]（GKD 编辑操作） |
 * | 规则形态 | 隐藏式：表单字段→选择器（用户不可见） | 选择器表达式即用户面（H5 表单实时预览生成的 `[text="…"]`，所见即所存）；源码模式直接编辑 GKD 组 JSON5 |
 * | 保险丝 | 硬编码不可调 | GKD 组级字段 actionCd/actionMaximum（默认 2000ms/6，钳制区间可调） |
 *
 * · 增与改统一 [upsert]：scope=app|global，groupKey=null 为新增、非空为替换
 *   （GKD replace 语义：expectedGroup 快照冲突 → RuleEditConflict）；
 * · 组名前缀 [GROUP_PREFIX] 识别自定义组（厂商官方补充规则无此前缀）；
 * · v2.1.3 存量组零迁移成本：同为本地订阅 #−2 的 GKD 组，listJson 直读
 *   rules/matches；旧 desc 紧凑 JSON 仅作备注回显兼容。
 *
 * ## 保险丝（防用户规则失控——任意选择器自动点击属高危能力）
 * GKD 组级字段（用户可调，发布钳制区间）：
 * · actionCd 默认 2000ms，钳制 [MIN_ACTION_CD, MAX_ACTION_CD]（500ms~60s）；
 * · actionMaximum 默认 6，钳制 [MIN_ACTION_MAXIMUM, MAX_ACTION_MAXIMUM]（1~50）；
 * · fastQuery 默认 true（text= 选择器自动派生 FastQuery.Text 快路径）；
 * · 选择器本体不再由原生侧改写（v2.1.3 曾恒挂 visibleToUser——现在所见
 *   即所存：H5 表单生成的选择器带 visibleToUser=true 并实时预览；源码模式
 *   用户写什么就是什么，GKD 语义原样生效）。
 */
object CustomRules {
    /** 自定义组名前缀（组名即用户可读标识：`自定义·<组名>`）。 */
    const val GROUP_PREFIX = "自定义·"

    /* ── 保险丝钳制（GKD 组级字段默认值与安全区间）── */
    const val DEFAULT_ACTION_CD = 2000L
    const val MIN_ACTION_CD = 500L
    const val MAX_ACTION_CD = 60_000L
    const val DEFAULT_ACTION_MAXIMUM = 6
    const val MIN_ACTION_MAXIMUM = 1
    const val MAX_ACTION_MAXIMUM = 50

    /** upsert 输入（桥 payload：{scope, appId, groupKey?, json5}）。 */
    data class UpsertInput(
        /** "app"（应用组）| "global"（全局组）。 */
        val scope: String,
        /** 应用组必填包名；全局组忽略。 */
        val appId: String,
        /** null/负数 = 新增；否则替换该 key 的组。 */
        val groupKey: Int?,
        /** GKD 组 JSON5（单组对象或含 groups 的应用对象——由 GKD 解析器裁决）。 */
        val json5: String,
    )

    sealed interface OpResult {
        data class Ok(val name: String) : OpResult

        data class Err(val reason: String) : OpResult
    }

    private val payloadJson = Json { ignoreUnknownKeys = true }

    internal class ParsedGroup(
        val app: RawSubscription.RawAppGroup?,
        val global: RawSubscription.RawGlobalGroup?,
    )

    /* ───────── GKD 解析入口（SubscriptionInputParser——选择器编译/JSON5 语法全链校验）───────── */

    /** GKD 解析 + 保险丝钳制 + 组名前缀/避让。返回 (最终组名, 钳制后的组)。 */
    internal fun parseAndClamp(
        input: UpsertInput,
        existingNames: Collection<String>,
        selfName: String?,
    ): Pair<String, ParsedGroup> {
        val isAdd = input.groupKey == null || input.groupKey < 0
        val parser =
            when (val p = SubscriptionInputParser.parse(input.json5)) {
                is SubscriptionEditResult.Rejected -> throw UpsertRejectedException(p.readableReason())
                is SubscriptionEditResult.Success -> p.value
            }
        if (input.scope == "global") {
            val group =
                when (val r = parser.parseGlobalGroup()) {
                    is SubscriptionEditResult.Rejected -> throw UpsertRejectedException(r.readableReason())
                    is SubscriptionEditResult.Success -> r.value
                }
            val rawName = group.name.trim()
            if (rawName.isEmpty()) throw UpsertRejectedException("组名不能为空")
            val finalName = uniqueGroupName(existingNames, rawName, selfName, isAdd)
            return finalName to ParsedGroup(global = clampGlobalGroup(group, finalName), app = null)
        }
        val appId = input.appId.trim()
        if (appId.isEmpty()) throw UpsertRejectedException("应用组必须提供包名（或改用「所有应用」）")
        val group =
            when (val r = parser.parseAppGroup(appId)) {
                is SubscriptionEditResult.Rejected -> throw UpsertRejectedException(r.readableReason())
                is SubscriptionEditResult.Success -> r.value
            }
        val rawName = group.name.trim()
        if (rawName.isEmpty()) throw UpsertRejectedException("组名不能为空")
        val finalName = uniqueGroupName(existingNames, rawName, selfName, isAdd)
        return finalName to ParsedGroup(app = clampAppGroup(group, finalName), global = null)
    }

    /** GKD 组级保险丝钳制（默认值填充 + 安全区间）。 */
    private fun clampAppGroup(
        g: RawSubscription.RawAppGroup,
        name: String,
    ): RawSubscription.RawAppGroup =
        g.copy(
            name = name,
            enable = g.enable ?: true,
            actionCd = clampActionCd(g.actionCd),
            actionMaximum = clampActionMaximum(g.actionMaximum),
            fastQuery = g.fastQuery ?: true,
            // 用户自建规则与学习规则同等优先评估（不被厂商 priorityTime 慢规则挤出）。
            rules = g.rules.map { it.copy(order = it.order ?: li.gkd.app.learning.GkdRuleDocument.LEARNED_RULE_ORDER) },
        )

    private fun clampGlobalGroup(
        g: RawSubscription.RawGlobalGroup,
        name: String,
    ): RawSubscription.RawGlobalGroup =
        g.copy(
            name = name,
            enable = g.enable ?: true,
            actionCd = clampActionCd(g.actionCd),
            actionMaximum = clampActionMaximum(g.actionMaximum),
            fastQuery = g.fastQuery ?: true,
            rules = g.rules.map { it.copy(order = it.order ?: li.gkd.app.learning.GkdRuleDocument.LEARNED_RULE_ORDER) },
        )

    internal fun clampActionCd(raw: Long?): Long =
        (raw ?: DEFAULT_ACTION_CD).coerceIn(MIN_ACTION_CD, MAX_ACTION_CD)

    internal fun clampActionMaximum(raw: Int?): Int =
        (raw ?: DEFAULT_ACTION_MAXIMUM).coerceIn(MIN_ACTION_MAXIMUM, MAX_ACTION_MAXIMUM)

    /**
     * 组名避让：`自定义·x`、`自定义·x 2`、`自定义·x 3`…（组名在作用域内唯一）。
     * 更新时用户未改名 → 沿用自身现名（保留原序号，不误判冲突）。
     */
    internal fun uniqueGroupName(
        existingNames: Collection<String>,
        base: String,
        selfName: String? = null,
        isAdd: Boolean = true,
    ): String {
        val taken = existingNames.toMutableSet()
        if (!isAdd && selfName != null) {
            // 未改名（基础名与自身现名同源）且现名无冲突 → 沿用现名
            if (selfName.removePrefix(GROUP_PREFIX) == base && selfName !in (taken - selfName)) {
                return selfName
            }
            taken.remove(selfName)
        }
        val prefix = GROUP_PREFIX + base
        if (prefix !in taken) return prefix
        var n = 2
        while ("$prefix $n" in taken) n++
        return "$prefix $n"
    }

    /* ───────── 读写操作（订阅库就绪后可用）───────── */

    private fun localSnapshot(): RawSubscription? =
        when (val state = SubscriptionRepository.snapshotFlow.value) {
            is Loadable.Ready -> state.value.subscriptions[SubscriptionIds.LOCAL]
            else -> null
        }

    /**
     * 新增或替换一条自定义规则（统一入口）。
     * 全链 GKD 构件：SubscriptionInputParser 解析 → 保险丝钳制 → 组名避让 →
     * SubscriptionEditor DSL（mergeApp/appendGlobalGroup 或 replaceAppGroup/
     * replaceGlobalGroup，expectedGroup 快照冲突裁决）→ 确保本地订阅已启用。
     */
    suspend fun upsert(input: UpsertInput): OpResult =
        withContext(Dispatchers.IO) {
            if (input.json5.isBlank()) return@withContext OpResult.Err("规则内容不能为空")
            val current =
                localSnapshot()
                    ?: return@withContext OpResult.Err("订阅库未就绪，请过几秒再试")
            val isAdd = input.groupKey == null || input.groupKey < 0
            val appId = input.appId.trim()
            try {
                // 自身快照（更新路径的 expectedGroup + 名称避让排除项）
                val scopeGroups: List<RawSubscription.RawGroupProps> =
                    if (input.scope == "global") current.globalGroups else current.getApp(appId).groups
                val self: RawSubscription.RawGroupProps? =
                    if (isAdd) null else scopeGroups.find { it.key == input.groupKey }
                if (!isAdd && (self == null || !self.name.startsWith(GROUP_PREFIX))) {
                    return@withContext OpResult.Err("规则不存在或已删除")
                }
                val existingNames: List<String> =
                    scopeGroups
                        .filter { it.name.startsWith(GROUP_PREFIX) }
                        .map { it.name }
                        .let { names -> if (self != null) names - self.name else names }

                val (finalName, parsed) = parseAndClamp(input, existingNames, self?.name)

                val result =
                    SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { sub ->
                        sub.editResult {
                            if (isAdd) {
                                if (input.scope == "global") {
                                    appendGlobalGroup(parsed.global!!)
                                } else {
                                    mergeApp(
                                        RawSubscription.RawApp(
                                            id = appId,
                                            name = null,
                                            groups = listOf(parsed.app!!),
                                        ),
                                    )
                                }
                            } else {
                                val key = input.groupKey!!
                                if (input.scope == "global") {
                                    replaceGlobalGroup(
                                        key,
                                        self as RawSubscription.RawGlobalGroup,
                                        parsed.global!!.copy(key = key),
                                    )
                                } else {
                                    replaceAppGroup(
                                        RawSubscription.RawApp(id = appId, name = null, groups = emptyList()),
                                        key,
                                        self as RawSubscription.RawAppGroup,
                                        parsed.app!!.copy(key = key),
                                    )
                                }
                            }
                        }
                    }
                when (result) {
                    is SubscriptionEditResult.Rejected ->
                        OpResult.Err(result.readableReason())
                    is SubscriptionEditResult.Success<*> -> {
                        if (!ensureLocalEnabled()) {
                            return@withContext OpResult.Err("本地订阅未初始化，请稍后重试")
                        }
                        val ruleCount = (parsed.app?.rules ?: parsed.global?.rules)?.size ?: 0
                        val cd = parsed.app?.actionCd ?: parsed.global?.actionCd ?: DEFAULT_ACTION_CD
                        val am = parsed.app?.actionMaximum ?: parsed.global?.actionMaximum ?: DEFAULT_ACTION_MAXIMUM
                        EngineEventLogWriter.log(
                            kind = if (isAdd) "custom_rule_added" else "custom_rule_updated",
                            message = (if (isAdd) "✍️ 自定义规则已保存：" else "♻️ 自定义规则已更新：") +
                                finalName +
                                "（${if (input.scope != "global") appId else "所有应用"}" +
                                " · 规则 $ruleCount 条" +
                                " · 保险丝 ${cd / 1000}s/$am 次" +
                                "）——GKD 组直接入本地订阅，引擎统一调度",
                        )
                        OpResult.Ok(finalName)
                    }
                }
            } catch (e: UpsertRejectedException) {
                OpResult.Err(e.message ?: "规则校验失败")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                OpResult.Err("保存失败：${e.message ?: e.javaClass.simpleName}")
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
                is SubscriptionEditResult.Success<*> ->
                    if (result.value == true) OpResult.Ok("") else OpResult.Err("规则不存在或已删除")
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

    /* ───────── 列表（H5 回读——GKD 组原生形态）───────── */

    /**
     * H5 列表 JSON：{ok, localEnabled, rules:[{scope,appId,appLabel,groupKey,
     * groupName,name,remark,enabled,invalid,actionCd,actionMaximum,resetMatch,
     * fastQuery,matchAnyApp,rules:[{key,name,action,preKeys,matches,swipeArg?}]}]}
     * remark 兼容 v2.1.3 旧 desc 紧凑 JSON（{v:1,remark,pre,btn,exact}）。
     * v2.1.19：规则对象携带 swipeArg（滑动规则参数——H5 表单回填判定标准上滑
     * 与否、源码模式回显原样参数；此前缺失导致滑动规则进源码编辑即丢参数）。
     */
    private data class RuleJson(
        val key: Int?,
        val name: String?,
        val action: String?,
        val preKeys: List<Int>?,
        val matches: List<String>?,
        val swipeArgJson: String?,
        /* v2.1.57 快照学习编辑器全保真回填：执行参数原样往返（编辑不丢值）。 */
        val actionDelay: Long?,
        val matchDelay: Long?,
        val matchTime: Long?,
        val resetMatch: String?,
        val positionJson: String?,
    )

    private fun swipeArgJson(arg: RawSubscription.SwipeArg?): String? =
        arg?.let { a ->
            buildString {
                append("{\"start\":").append(positionJson(a.start))
                append(",\"end\":")
                    .append(a.end?.let { positionJson(it) } ?: "null")
                append(",\"duration\":").append(a.duration)
                append("}")
            }
        }

    private fun positionJson(p: RawSubscription.Position): String =
        buildString {
            append("{")
            var first = true
            for ((k, v) in listOf("left" to p.left, "top" to p.top, "right" to p.right, "bottom" to p.bottom, "x" to p.x, "y" to p.y)) {
                if (v == null) continue
                if (!first) append(",")
                first = false
                append(jsonStr(k)).append(":").append(jsonStr(v))
            }
            append("}")
        }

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

            val entries = mutableListOf<String>()
            current.apps.forEach { app ->
                app.groups
                    .filter { it.name.startsWith(GROUP_PREFIX) }
                    .forEach { group ->
                        entries += entryJson(
                            scope = "app",
                            appId = app.id,
                            groupKey = group.key,
                            groupName = group.name,
                            groupDesc = group.desc,
                            groupEnable = group.enable,
                            configEnable = appConfigKeys[Triple(SubscriptionIds.LOCAL, app.id, group.key)]?.enable,
                            valid = group.valid,
                            actionCd = group.actionCd,
                            actionMaximum = group.actionMaximum,
                            resetMatch = group.resetMatch,
                            fastQuery = group.fastQuery,
                            matchAnyApp = null,
                            rules = group.rules.map { r ->
                                ruleJson(r)
                            },
                        )
                    }
            }
            current.globalGroups
                .filter { it.name.startsWith(GROUP_PREFIX) }
                .forEach { group ->
                    entries += entryJson(
                        scope = "global",
                        appId = "",
                        groupKey = group.key,
                        groupName = group.name,
                        groupDesc = group.desc,
                        groupEnable = group.enable,
                        configEnable = globalConfigKeys[SubscriptionIds.LOCAL to group.key]?.enable,
                        valid = group.valid,
                        actionCd = group.actionCd,
                        actionMaximum = group.actionMaximum,
                        resetMatch = group.resetMatch,
                        fastQuery = group.fastQuery,
                        matchAnyApp = group.matchAnyApp,
                        rules = group.rules.map { r ->
                            ruleJson(r)
                        },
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
                    append(e)
                }
                append("]}")
            }
        }

    /** v2.1.57 单规则 JSON（执行参数全量——编辑器回填/保存零漂移）。 */
    private fun ruleJson(r: RawSubscription.RawRuleProps): RuleJson =
        RuleJson(
            key = r.key, name = r.name, action = r.action, preKeys = r.preKeys,
            matches = r.matches, swipeArgJson = swipeArgJson(r.swipeArg),
            actionDelay = r.actionDelay, matchDelay = r.matchDelay, matchTime = r.matchTime,
            resetMatch = r.resetMatch, positionJson = r.position?.let { positionJson(it) },
        )

    private fun entryJson(
        scope: String,
        appId: String,
        groupKey: Int,
        groupName: String,
        groupDesc: String?,
        groupEnable: Boolean?,
        configEnable: Boolean?,
        valid: Boolean,
        actionCd: Long?,
        actionMaximum: Int?,
        resetMatch: String?,
        fastQuery: Boolean?,
        matchAnyApp: Boolean?,
        rules: List<RuleJson>,
    ): String {
        val apps = AppInfoRepository.snapshot?.apps ?: emptyMap()
        val remark = remarkOf(groupDesc, groupName)
        val enabled = configEnable ?: groupEnable ?: true
        return buildString {
            append("{\"scope\":").append(jsonStr(scope))
            append(",\"appId\":").append(jsonStr(appId))
            append(",\"appLabel\":").append(jsonStr(apps[appId]?.name ?: ""))
            append(",\"groupKey\":").append(groupKey)
            append(",\"groupName\":").append(jsonStr(groupName))
            append(",\"name\":").append(jsonStr(groupName.removePrefix(GROUP_PREFIX)))
            append(",\"remark\":").append(jsonStr(remark))
            append(",\"enabled\":").append(enabled)
            append(",\"invalid\":").append(!valid)
            append(",\"actionCd\":").append(actionCd ?: DEFAULT_ACTION_CD)
            append(",\"actionMaximum\":").append(actionMaximum ?: DEFAULT_ACTION_MAXIMUM)
            append(",\"resetMatch\":").append(jsonStr(resetMatch))
            append(",\"fastQuery\":").append(fastQuery ?: true)
            if (matchAnyApp != null) append(",\"matchAnyApp\":").append(matchAnyApp)
            append(",\"rules\":[")
            rules.forEachIndexed { i, r ->
                if (i > 0) append(",")
                append("{\"key\":").append(r.key ?: 0)
                append(",\"name\":").append(jsonStr(r.name))
                append(",\"action\":").append(jsonStr(r.action))
                append(",\"preKeys\":")
                append(r.preKeys?.joinToString(",", "[", "]") ?: "null")
                if (r.swipeArgJson != null) append(",\"swipeArg\":").append(r.swipeArgJson)
                if (r.actionDelay != null) append(",\"actionDelay\":").append(r.actionDelay)
                if (r.matchDelay != null) append(",\"matchDelay\":").append(r.matchDelay)
                if (r.matchTime != null) append(",\"matchTime\":").append(r.matchTime)
                if (r.resetMatch != null) append(",\"resetMatch\":").append(jsonStr(r.resetMatch))
                if (r.positionJson != null) append(",\"position\":").append(r.positionJson)
                append(",\"matches\":[")
                r.matches.orEmpty().forEachIndexed { j, m ->
                    if (j > 0) append(",")
                    append(jsonStr(m))
                }
                append("]}")
            }
            append("]}")
        }
    }

    /** 备注回显：v2.1.3 旧 desc 紧凑 JSON 取 remark；否则 desc 原文；都空回落组名去前缀。 */
    internal fun remarkOf(desc: String?, groupName: String): String {
        if (desc.isNullOrBlank()) return groupName.removePrefix(GROUP_PREFIX)
        legacyRemark(desc)?.let { return it }
        return desc
    }

    /** 旧 desc 紧凑 JSON {v:1,remark,pre,btn,exact} → remark；坏值容错回 null。 */
    private fun legacyRemark(desc: String): String? =
        runCatching {
            val obj = payloadJson.parseToJsonElement(desc)
            if (obj !is JsonObject || obj["v"] == null) return@runCatching null
            val remark = (obj["remark"] as? JsonPrimitive)?.content ?: ""
            val btn = (obj["btn"] as? JsonPrimitive)?.content ?: ""
            if (btn.isEmpty()) return@runCatching null
            remark.ifBlank { "点击「${btn.take(12)}」" }
        }.getOrNull()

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

/** upsert 校验失败（面向 H5 的可读信息）——非异常控制流，仅作类型标记。 */
private class UpsertRejectedException(message: String) : IllegalArgumentException(message)

/** GKD 编辑结果失败原因 → 面向 H5 的可读信息。 */
internal fun SubscriptionEditResult.Rejected.readableReason(): String {
    val args = if (arguments.isEmpty()) "" else "（${arguments.joinToString(" · ")}）"
    return when (reason) {
        SubscriptionFailureReason.RuleNameDuplicate -> "组名重复（同作用域下已有同名规则）"
        SubscriptionFailureReason.SelectorInvalidDetail -> "选择器语法无效$args"
        SubscriptionFailureReason.RuleInvalidDetail -> "规则 JSON 解析失败$args"
        SubscriptionFailureReason.FormatInvalidDetail -> "JSON5 语法错误$args"
        SubscriptionFailureReason.RuleObjectRequired -> "规则必须是对象（{…}）"
        SubscriptionFailureReason.RuleInputRequired -> "缺少规则输入（groups/rules）"
        SubscriptionFailureReason.RuleIdRequired -> "应用组缺少 id（包名）"
        SubscriptionFailureReason.RuleAppIdMismatch -> "JSON5 里的应用 id 与表单包名不一致"
        SubscriptionFailureReason.RuleMissing -> "规则不存在或已删除"
        SubscriptionFailureReason.RuleEditConflict -> "规则已被其他操作修改，请刷新后重试"
        else -> "保存被拒绝：${reason.name}$args"
    }
}
