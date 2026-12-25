package li.gkd.app.learning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import li.gkd.app.subscription.RawSubscriptionParser
import li.songe.json5.Json5

/**
 * GKD 原生规则文档层（本机学习/自定义规则）。
 *
 * 匹配与落点全部由 GKD 原生字段承载；规则对象上的 `_learned` 仅承载本模块的学习元数据
 * （来源、UI 身份、分类、备注、应用名、区域标记）。文档始终是合法的原生 GKD 订阅结构。
 */
internal object GkdRuleDocument {
    const val LOCAL_ID = -2L
    /**
     * 本地学习/自定义规则的评估排序：低于厂商订阅的常规 order（开屏组典型 -10..0）。
     * 规则按 order 升序评估，慢规则多时默认 0 的学习规则排在队尾——单轮评估超过
     * 根节点 1s 有效期后永远轮不到 matchRoot/坐标落点规则，表现为「开了没反应」。
     */
    const val LEARNED_RULE_ORDER = -1_000_000
    private const val META = "_learned"
    data class Loaded(val document: JsonObject, val models: List<LearnedRule>)

    fun empty(id: Long = LOCAL_ID, name: String = "用户本地规则") = buildJsonObject {
        put("id", id); put("name", name); put("version", 1); put("apps", JsonArray(emptyList()))
    }

    fun parse(text: String): JsonObject = Json5.parseToJsonElement(text).jsonObject
    fun isNative(root: JsonObject): Boolean = root["apps"] !is JsonObject && root["id"] != null && root["version"] != null
    private fun list(value: JsonElement?): List<JsonElement> = when (value) {
        null, JsonNull -> emptyList()
        is JsonArray -> value.toList()
        else -> listOf(value)
    }
    private fun ruleObject(entry: JsonElement): JsonObject =
        entry as? JsonObject ?: buildJsonObject { put("matches", entry) }

    private fun strings(raw: JsonObject, key: String): List<String> =
        list(raw[key]).map { it.jsonPrimitive.content }

    /** 原生规则 JSON → 本模块模型（无损保留规则与组定义载荷）。 */
    private fun toModel(pkg: String, group: JsonObject, native: JsonObject, groupIndex: Int, ruleIndex: Int,
        defaultSource: RuleSource): LearnedRule {
        val meta = native[META] as? JsonObject
        val source = meta?.get("source")?.jsonPrimitive?.contentOrNull?.let { runCatching { RuleSource.valueOf(it) }.getOrNull() }
        val identity = meta?.get("id")?.jsonPrimitive?.contentOrNull
            ?: "local:$pkg:${group.getValue("key").jsonPrimitive.content}:${native["key"]?.jsonPrimitive?.contentOrNull ?: "index$ruleIndex"}"
        val action = native["action"]?.jsonPrimitive?.contentOrNull
        val position = (native["position"] as? JsonObject)?.let { p ->
            RulePosition(p["left"]?.jsonPrimitive?.contentOrNull, p["top"]?.jsonPrimitive?.contentOrNull,
                p["right"]?.jsonPrimitive?.contentOrNull, p["bottom"]?.jsonPrimitive?.contentOrNull)
        }
        val swipe = native["swipeArg"] as? JsonObject
        val swipeStart = swipe?.get("start") as? JsonObject
        val swipeEnd = swipe?.get("end") as? JsonObject
        val matches = strings(native, "matches")
        return LearnedRule(
            id = identity,
            source = source ?: defaultSource,
            category = meta?.get("category")?.jsonPrimitive?.contentOrNull?.let { runCatching { RuleCategory.valueOf(it) }.getOrNull() }
                ?: RuleCategory.SPLASH,
            pkg = pkg,
            matchSelector = matches.lastOrNull().orEmpty(),
            appName = meta?.get("appName")?.jsonPrimitive?.contentOrNull.orEmpty(),
            groupName = group["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            groupKey = group.getValue("key").jsonPrimitive.int,
            key = native["key"]?.jsonPrimitive?.intOrNull,
            preKeys = list(native["preKeys"]).mapNotNull { it.jsonPrimitive.intOrNull },
            activityIds = strings(native, "activityIds").ifEmpty { null },
            skipType = meta?.get("type")?.jsonPrimitive?.contentOrNull.orEmpty(),
            matchTimeMs = native["matchTime"]?.jsonPrimitive?.longOrNull ?: 0,
            matchDelayMs = native["matchDelay"]?.jsonPrimitive?.longOrNull ?: 0,
            actionDelayMs = native["actionDelay"]?.jsonPrimitive?.longOrNull ?: 0,
            actionKind = when (action) {
                "clickNode" -> ActionKind.CLICK_NODE
                "clickCenter" -> ActionKind.CLICK_CENTER
                "longClick" -> ActionKind.LONG_CLICK
                "longClickNode" -> ActionKind.LONG_CLICK_NODE
                "longClickCenter" -> ActionKind.LONG_CLICK_CENTER
                "back" -> ActionKind.BACK
                "swipe" -> ActionKind.SWIPE_ARG
                "none" -> ActionKind.NONE
                else -> ActionKind.CLICK
            },
            resetMatch = native["resetMatch"]?.jsonPrimitive?.contentOrNull ?: "activity",
            fastQuery = native["fastQuery"]?.jsonPrimitive?.booleanOrNull ?: false,
            swipeStartX = swipeStart?.get("x")?.jsonPrimitive?.contentOrNull.orEmpty(),
            swipeStartY = swipeStart?.get("y")?.jsonPrimitive?.contentOrNull.orEmpty(),
            swipeEndX = swipeEnd?.get("x")?.jsonPrimitive?.contentOrNull.orEmpty(),
            swipeEndY = swipeEnd?.get("y")?.jsonPrimitive?.contentOrNull.orEmpty(),
            swipeDurationMs = swipe?.get("duration")?.jsonPrimitive?.longOrNull ?: 300,
            note = meta?.get("note")?.jsonPrimitive?.contentOrNull.orEmpty(),
            excludeAllMatches = strings(native, "excludeAllMatches"),
            position = position,
            contextSelectors = matches.dropLast(1),
            anyContextSelectors = strings(native, "anyMatches"),
            nativeActionCdMs = native["actionCd"]?.jsonPrimitive?.longOrNull,
            nativeActionMaximum = native["actionMaximum"]?.jsonPrimitive?.intOrNull,
            matchRoot = native["matchRoot"]?.jsonPrimitive?.booleanOrNull,
            nativeMatchTimeMs = native["matchTime"]?.jsonPrimitive?.longOrNull,
            learnedTap = if (source == RuleSource.LEARNED)
                (meta?.get("learnedTap") as? JsonObject)?.let { runCatching {
                    Json.decodeFromJsonElement(LearnedTap.serializer(), it).checked() }.getOrNull() } ?: LearnedTap()
                else null,
            learnedRegion = source == RuleSource.LEARNED && meta?.get("learnedRegion")?.jsonPrimitive?.booleanOrNull == true,
            createdAt = meta?.get("createdAt")?.jsonPrimitive?.longOrNull?.takeIf { it > 0 },
            nativeRuleJson = native.toString(),
            nativeGroupJson = JsonObject(group - "rules").toString(),
            nativeGroupIndex = groupIndex,
            nativeRuleIndex = ruleIndex,
        ).also { it.compile() }
    }

    fun load(root: JsonObject, defaultSource: RuleSource = RuleSource.USER): Loaded {
        require(isNative(root)) { "不是原生 GKD 订阅格式" }
        val apps = list(root["apps"]).map { it.jsonObject }
        require(apps.map { it.getValue("id").jsonPrimitive.content }.distinct().size == apps.size) { "应用 id 重复" }
        val models = mutableListOf<LearnedRule>()
        for (app in apps) {
            val pkg = app.getValue("id").jsonPrimitive.content
            val groups = list(app["groups"]).map { it.jsonObject }
            require(groups.map { it.getValue("key").jsonPrimitive.content }.distinct().size == groups.size) { "分组 key 重复：$pkg" }
            val parsed = RawSubscriptionParser.parseApp(app)
            for ((groupIndex, group) in groups.withIndex()) {
                val keys = list(group["rules"]).mapNotNull { ruleObject(it)["key"]?.jsonPrimitive?.intOrNull }
                require(keys.distinct().size == keys.size) { "规则 key 重复：$pkg/${group["key"]}" }
                for ((ruleIndex, entry) in list(group["rules"]).withIndex()) {
                    val native = ruleObject(entry)
                    // 带 `_learned` 元数据的才是本模块规则；其余原生规则不映射为可编辑模型
                    if (native[META] !is JsonObject) continue
                    models += toModel(pkg, group, native, groupIndex, ruleIndex, defaultSource)
                }
                require(parsed.groups.getOrNull(groupIndex)?.valid == true) { "规则组 ${group["name"]} 无效" }
            }
        }
        require(models.map { it.pkg to it.id }.distinct().size == models.size) { "本地规则身份重复" }
        return Loaded(root, models)
    }

    private fun withMetadata(raw: JsonObject, model: LearnedRule) = JsonObject(raw + (META to JsonObject(
        (raw[META] as? JsonObject).orEmpty() + buildJsonObject {
            put("id", model.id); put("source", model.source.name); put("category", model.category.name)
            put("type", model.skipType); put("note", model.note); put("appName", model.appName)
            model.createdAt?.let { put("createdAt", it) }
            if (model.learnedRegion) put("learnedRegion", true)
            model.learnedTap?.let { put("learnedTap", Json.encodeToJsonElement(LearnedTap.serializer(), it.checked())) }
        })))

    /** Editable GKD fields; unexposed rule and group fields remain untouched. */
    data class CustomEdit(
        val targets: String,
        val note: String,
        val delay: String,
        val skipType: String? = null,
        val excludeMatches: String? = null,
        val excludeAllMatches: String? = null,
        val activityIds: String? = null,
        val matchTime: String? = null,
        val matchDelay: String? = null,
        val actionMaximum: String? = null,
        val actionCd: String? = null,
        val action: String? = null,
        val swipeDirection: String? = null,
        val swipeDuration: String? = null,
        val resetMatch: String? = null,
        val learnedTap: LearnedTap? = null,
        val contextMatches: String? = null,
        /** 手动「强制坐标点击」：屏幕宽高百分比 0-100（留空 = 普通节点点击）。 */
        val positionX: String? = null,
        val positionY: String? = null
    )

    fun changeType(edit: CustomEdit, originalType: String, type: SkipType): CustomEdit {
        val previous = SkipType.of(edit.skipType ?: originalType)
        val automatic = previous != null && (edit.note == "${previous.label} · 已确认" ||
            edit.note == "演示学习 · ${previous.label} · 用户确认") || edit.note.isBlank()
        val note = if (automatic) "${type.label} · 已确认" else edit.note
        return edit.copy(skipType = type.key, note = note)
    }

    fun customEdit(rule: LearnedRule): CustomEdit {
        val raw = parse(requireNotNull(rule.nativeRuleJson))
        val targets = list(raw["matches"]).takeLast(1).ifEmpty { list(raw["anyMatches"]) }
        return CustomEdit(
            targets = targets.joinToString("\n") { it.jsonPrimitive.content },
            note = rule.note,
            delay = raw["actionDelay"]?.jsonPrimitive?.contentOrNull ?: rule.actionDelayMs.takeIf { it > 0 }?.toString().orEmpty(),
            skipType = (raw[META] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull
                ?: rule.skipType.ifBlank { SkipType.byGkdName(rule.groupName)?.key ?: SkipType.OTHER.key },

            excludeMatches = strings(raw, "excludeMatches").joinToString("\n"),
            excludeAllMatches = strings(raw, "excludeAllMatches").joinToString("\n"),
            activityIds = raw["activityIds"]?.let { strings(raw, "activityIds").joinToString("\n") }
                ?: rule.activityIds.orEmpty().joinToString("\n"),
            matchTime = raw["matchTime"]?.jsonPrimitive?.contentOrNull
                ?: rule.nativeMatchTimeMs?.toString() ?: rule.matchTimeMs.takeIf { it > 0 }?.toString().orEmpty(),
            matchDelay = raw["matchDelay"]?.jsonPrimitive?.contentOrNull
                ?: rule.matchDelayMs.takeIf { it > 0 }?.toString().orEmpty(),
            actionMaximum = raw["actionMaximum"]?.jsonPrimitive?.contentOrNull
                ?: rule.nativeActionMaximum?.toString() ?: "",
            actionCd = raw["actionCd"]?.jsonPrimitive?.contentOrNull
                ?: rule.nativeActionCdMs?.toString().orEmpty(),

            action = when (rule.actionKind) {
                ActionKind.CLICK -> if (rule.position == null) "click" else "clickCenter"
                ActionKind.CLICK_NODE -> "clickNode"
                ActionKind.CLICK_CENTER -> "clickCenter"
                ActionKind.LONG_CLICK -> "longClick"
                ActionKind.LONG_CLICK_NODE -> "longClickNode"
                ActionKind.LONG_CLICK_CENTER -> "longClickCenter"
                ActionKind.BACK -> "back"
                ActionKind.SWIPE_LEFT, ActionKind.SWIPE_ARG -> "swipe"
                else -> "click"
            },
            swipeDirection = swipeDirection(rule.swipeStartX, rule.swipeStartY, rule.swipeEndX, rule.swipeEndY),
            swipeDuration = rule.swipeDurationMs.toString(),
            learnedTap = rule.learnedTap,
            resetMatch = raw["resetMatch"]?.jsonPrimitive?.contentOrNull ?: rule.resetMatch,
            contextMatches = list(raw["matches"]).dropLast(1).joinToString("\n") { it.jsonPrimitive.content },
            positionX = positionPercent((raw["position"] as? JsonObject)?.get("left")?.jsonPrimitive?.contentOrNull
                ?: rule.position?.left),
            positionY = positionPercent((raw["position"] as? JsonObject)?.get("top")?.jsonPrimitive?.contentOrNull
                ?: rule.position?.top),
        )
    }

    private fun positionPercent(expr: String?): String {
        val compact = expr?.replace(" ", "") ?: return ""
        val match = Regex("^(?:width|height)\\*([0-9]*\\.?[0-9]+)$").find(compact) ?: return ""
        val ratio = match.groupValues[1].toDoubleOrNull() ?: return ""
        val percent = kotlin.math.round(ratio * 10000.0) / 100.0
        return if (percent == percent.toLong().toDouble()) percent.toLong().toString() else percent.toString()
    }

    private fun positionRatio(percent: Double): String {
        val ratio = kotlin.math.round(percent * 100.0) / 10000.0
        return if (ratio == ratio.toLong().toDouble()) "${ratio.toLong()}.0" else ratio.toString()
    }

    private fun swipeDirection(sx: String, sy: String, ex: String, ey: String): String = when {
        sx != ex && ((sx.contains("0.85") || sx.contains("0.8")) && (ex.contains("0.15") || ex.contains("0.2"))) -> "left"
        sx != ex && ((ex.contains("0.85") || ex.contains("0.8")) && (sx.contains("0.15") || sx.contains("0.2"))) -> "right"
        sy != ey && ((sy.contains("0.85") || sy.contains("0.8")) && (ey.contains("0.15") || ey.contains("0.2"))) -> "up"
        sy != ey && ((ey.contains("0.85") || ey.contains("0.8")) && (sy.contains("0.15") || sy.contains("0.2"))) -> "down"
        else -> "left"
    }

    private fun swipeJson(direction: String, duration: Long) = buildJsonObject {
        val start = when (direction) {
            "right" -> "screenWidth * 0.15" to "screenHeight / 2"
            "up" -> "screenWidth / 2" to "screenHeight * 0.85"
            "down" -> "screenWidth / 2" to "screenHeight * 0.15"
            else -> "screenWidth * 0.85" to "screenHeight / 2"
        }
        val end = when (direction) {
            "right" -> "screenWidth * 0.85" to "screenHeight / 2"
            "up" -> "screenWidth / 2" to "screenHeight * 0.15"
            "down" -> "screenWidth / 2" to "screenHeight * 0.85"
            else -> "screenWidth * 0.15" to "screenHeight / 2"
        }
        put("start", buildJsonObject { put("x", start.first); put("y", start.second) })
        put("end", buildJsonObject { put("x", end.first); put("y", end.second) })
        put("duration", duration)
    }

    /** 学习规则 → 原生 GKD 规则对象（与原生订阅字段一一对应）。 */
    private fun rawRule(rule: LearnedRule): JsonObject = buildJsonObject {
        put("key", rule.key ?: rule.id.hashCode())
        put("order", LEARNED_RULE_ORDER)
        put("name", rule.id)
        put("matches", JsonArray((rule.contextSelectors + rule.matchSelector).map(::JsonPrimitive)))
        if (rule.anyContextSelectors.isNotEmpty()) put("anyMatches", JsonArray(rule.anyContextSelectors.map(::JsonPrimitive)))
        if (rule.excludeAllMatches.isNotEmpty()) put("excludeAllMatches", JsonArray(rule.excludeAllMatches.map(::JsonPrimitive)))
        rule.activityIds?.let { put("activityIds", JsonArray(it.map(::JsonPrimitive))) }
        if (rule.preKeys.isNotEmpty()) put("preKeys", JsonArray(rule.preKeys.map(::JsonPrimitive)))
        put("action", when (rule.actionKind) {
            ActionKind.CLICK -> if (rule.position == null) "click" else "clickCenter"
            ActionKind.CLICK_NODE -> "clickNode"
            ActionKind.CLICK_CENTER -> "clickCenter"
            ActionKind.LONG_CLICK -> "longClick"
            ActionKind.LONG_CLICK_NODE -> "longClickNode"
            ActionKind.LONG_CLICK_CENTER -> "longClickCenter"
            ActionKind.BACK -> "back"
            ActionKind.SWIPE_LEFT, ActionKind.SWIPE_ARG -> "swipe"
            ActionKind.NONE -> "none"
            else -> error("Unsupported action ${rule.actionKind}")
        })
        rule.position?.let { p -> put("position", buildJsonObject {
            p.left?.let { put("left", it) }; p.right?.let { put("right", it) }
            p.top?.let { put("top", it) }; p.bottom?.let { put("bottom", it) }
        }) }
        if (rule.actionKind == ActionKind.SWIPE_LEFT || rule.actionKind == ActionKind.SWIPE_ARG) {
            val left = rule.actionKind == ActionKind.SWIPE_LEFT
            put("swipeArg", buildJsonObject {
                put("start", position(if (left) "screenWidth * 0.85" else rule.swipeStartX,
                    if (left) "screenHeight / 2" else rule.swipeStartY))
                put("end", position(if (left) "screenWidth * 0.15" else rule.swipeEndX,
                    if (left) "screenHeight / 2" else rule.swipeEndY))
                put("duration", rule.swipeDurationMs)
            })
        }
        put("fastQuery", rule.fastQuery)
        rule.matchRoot?.let { put("matchRoot", it) }
        put("resetMatch", rule.resetMatch)
        if (rule.matchTimeMs > 0) put("matchTime", rule.matchTimeMs)
        if (rule.matchDelayMs > 0) put("matchDelay", rule.matchDelayMs)
        if (rule.actionDelayMs > 0) put("actionDelay", rule.actionDelayMs)
        rule.nativeActionMaximum?.let { put("actionMaximum", it) }
        (rule.nativeActionCdMs)?.let { put("actionCd", it) }
    }

    private fun position(x: String, y: String) = buildJsonObject { put("x", x); put("y", y) }

    /** Legacy Rule conversion belongs only at the creation/import/migration boundary. */
    fun fromModels(models: List<LearnedRule>, id: Long = LOCAL_ID, name: String = "用户本地规则"): JsonObject {
        for (entries in models.groupBy { it.pkg to it.id }.values) {
            require(entries.size == 1 || entries.all {
                it.nativeRuleJson != null && it.nativeRuleJson == entries.first().nativeRuleJson &&
                    it.nativeGroupJson == entries.first().nativeGroupJson
            }) { "本地规则 ID 冲突：${entries.first().id}" }
        }
        val unique = models.distinctBy { it.pkg to it.id }
        require(unique.all { (it.nativeRuleJson == null) == (it.nativeGroupJson == null) }) { "原生规则载荷不完整" }
        fun groups(rules: List<LearnedRule>): JsonArray {
            val definitions = rules.map { rule ->
                val pair = if (rule.nativeRuleJson != null && rule.nativeGroupJson != null)
                    parse(rule.nativeGroupJson) to parse(rule.nativeRuleJson)
                else buildJsonObject {
                    put("key", rule.groupKey.takeIf { it >= 0 } ?: (rule.id.hashCode() and Int.MAX_VALUE))
                    put("name", rule.groupName.ifEmpty { "本地补充" })
                    put("enable", true)
                } to rawRule(rule)
                Triple(rule, pair.first, withMetadata(pair.second, rule))
            }
            return JsonArray(definitions.groupBy { it.second.getValue("key") }.values.map { entries ->
                val first = entries.first().second
                require(entries.all { it.second == first }) { "同 key 分组定义冲突：${entries.first().first.pkg}" }
                JsonObject(first + ("rules" to JsonArray(entries.map { it.third })))
            })
        }
        val apps = unique.filter { it.pkg.isNotEmpty() }.groupBy { it.pkg }.map { (pkg, rules) ->
            buildJsonObject { put("id", pkg); put("groups", groups(rules)) }
        }
        return JsonObject(empty(id, name) + mapOf("apps" to JsonArray(apps),
            "globalGroups" to groups(unique.filter { it.pkg.isEmpty() }))).also { load(it) }
    }

    fun changeCustom(root: JsonObject, original: LearnedRule, edit: CustomEdit?): JsonObject {
        require(original.source == RuleSource.USER || original.source == RuleSource.LEARNED)
        fun same(r: LearnedRule) = r.pkg == original.pkg && r.id == original.id && r.source == original.source
        val current = load(root).models.firstOrNull(::same)
        require(current != null && current.nativeRuleJson == original.nativeRuleJson &&
            current.nativeGroupJson == original.nativeGroupJson) { "规则已发生变化，请重新打开后操作" }
        if (edit == null) return replace(root, emptyList(), ::same)
        val before = customEdit(current)
        val positionX = edit.positionX ?: before.positionX.orEmpty()
        val positionY = edit.positionY ?: before.positionY.orEmpty()
        if (current.learnedRegion) {
            // v2.1.76：开屏区域规则（屏幕根节点 + 百分比坐标）可以没有素材标识文案，
            // 纯改次数/延迟等参数不应被拦截。
            val rootAnchoredSplash = current.matchSelector == SnapshotLearning.SCREEN_ROOT_SELECTOR &&
                SkipType.of(current.skipType) == SkipType.SPLASH
            require(edit.targets == before.targets && (edit.activityIds ?: before.activityIds) == before.activityIds &&
                positionX == before.positionX.orEmpty() && positionY == before.positionY.orEmpty() &&
                !before.activityIds.isNullOrBlank() &&
                (current.contextSelectors.isNotEmpty() || rootAnchoredSplash)) {
                "快照的页面、标识和目标不能分开修改，请重新选点"
            }
        }
        val raw = parse(requireNotNull(current.nativeRuleJson)).toMutableMap()
        // 历史规则原生载荷可能没有 order：编辑保存时补齐，避免重新落库后又排回队尾。
        if (raw["order"] == null) raw["order"] = JsonPrimitive(LEARNED_RULE_ORDER)
        if (edit.contextMatches != null && edit.contextMatches != before.contextMatches) {
            require(current.groupName.startsWith("多步录制-") && !current.learnedRegion) { "页面标识请在快照中重新选点" }
            val matches = list(raw["matches"])
            require(matches.isNotEmpty()) { "多目标规则的共同条件请保留原生格式" }
            val contexts = edit.contextMatches.lines().map { it.trim() }.filter { it.isNotEmpty() }
            raw["matches"] = JsonArray(contexts.map(::JsonPrimitive) + matches.takeLast(1))
        }
        if (edit.targets != before.targets) {
            val targets = edit.targets.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) }
            require(targets.isNotEmpty()) { "匹配目标不能为空" }
            val matches = list(raw["matches"])
            if (matches.isNotEmpty()) {
                require(targets.size == 1) { "当前规则只能有一个最终目标" }
                raw["matches"] = JsonArray(matches.dropLast(1) + targets)
            } else raw["anyMatches"] = JsonArray(targets)
        }
        fun strings(key: String, value: String?, old: String) {
            if (value == null || value == old) return
            val values = value.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (values.isEmpty()) raw.remove(key) else raw[key] = JsonArray(values.map(::JsonPrimitive))
        }
        strings("excludeMatches", edit.excludeMatches, before.excludeMatches.orEmpty())
        strings("excludeAllMatches", edit.excludeAllMatches, before.excludeAllMatches.orEmpty())
        strings("activityIds", edit.activityIds, before.activityIds.orEmpty())
        fun number(key: String, value: String?, old: String, maximum: Long) {
            if (value == null || value == old) return
            if (value.isBlank()) raw.remove(key) else {
                val parsed = value.trim().toLongOrNull()
                require(parsed != null && parsed in 0..maximum) { "$key 应为非负整数" }
                raw[key] = JsonPrimitive(parsed)
            }
        }
        number("actionDelay", edit.delay, before.delay.orEmpty(), Int.MAX_VALUE.toLong())
        number("matchTime", edit.matchTime, before.matchTime.orEmpty(), Int.MAX_VALUE.toLong())
        number("matchDelay", edit.matchDelay, before.matchDelay.orEmpty(), Int.MAX_VALUE.toLong())
        number("actionMaximum", edit.actionMaximum, before.actionMaximum.orEmpty(), Int.MAX_VALUE.toLong())
        number("actionCd", edit.actionCd, before.actionCd.orEmpty(), Int.MAX_VALUE.toLong())
        val action = edit.action ?: before.action.orEmpty()
        require(action in setOf("click", "clickNode", "clickCenter", "longClick", "longClickNode",
            "longClickCenter", "back", "swipe")) { "不支持的动作类型" }
        if (edit.action != null && action != before.action) raw["action"] = JsonPrimitive(action)
        if (positionX != before.positionX.orEmpty() || positionY != before.positionY.orEmpty()) {
            if (positionX.isBlank() && positionY.isBlank()) {
                raw.remove("position")
            } else {
                require(!current.learnedRegion) { "快照的坐标不能单独移除，请重新选点" }
                val x = positionX.trim().toDoubleOrNull()
                val y = positionY.trim().toDoubleOrNull()
                require(x != null && y != null && x in 0.0..100.0 && y in 0.0..100.0) {
                    "强制坐标百分比应为 0 到 100 的数字"
                }
                require(action == "clickCenter") { "强制坐标点击需选择「中心点击」动作" }
                // GKD position 相对「命中节点」的宽高：强制坐标必须命中屏幕根节点
                // （[parent=null] + matchRoot=true），此时 width/height 即整屏尺寸。
                raw["matches"] = JsonArray(listOf(JsonPrimitive("[parent=null]")))
                raw["matchRoot"] = JsonPrimitive(true)
                raw["position"] = buildJsonObject {
                    put("left", "width * ${positionRatio(x)}")
                    put("top", "height * ${positionRatio(y)}")
                }
            }
        }
        if (action == "swipe") {
            val direction = edit.swipeDirection ?: before.swipeDirection ?: "left"
            val durationText = edit.swipeDuration ?: before.swipeDuration ?: "300"
            if (action != before.action || direction != before.swipeDirection || durationText != before.swipeDuration) {
                val duration = durationText.trim().toLongOrNull()
                require(duration != null && duration in 50..2000) { "滑动时长应为 50 至 2000 毫秒" }
                raw["swipeArg"] = swipeJson(direction, duration)
            }
        } else if (before.action == "swipe") raw.remove("swipeArg")
        edit.resetMatch?.let { reset ->
            if (reset != before.resetMatch.orEmpty()) {
                require(reset in setOf("activity", "app", "match")) { "重置时机无效" }
                raw["resetMatch"] = JsonPrimitive(reset)
            }
        }
        val type = edit.skipType ?: current.skipType
        val category = when (SkipType.normalize(type)) {
            SkipType.SPLASH.key -> RuleCategory.SPLASH
            SkipType.LOCAL_AD.key, SkipType.SEGMENT_AD.key,
            SkipType.FEATURE.key, SkipType.OTHER.key -> RuleCategory.INAPP
            else -> RuleCategory.POPUP
        }
        val tap = if (current.source == RuleSource.LEARNED) (edit.learnedTap ?: current.learnedTap)?.checked() else null
        require(!(current.learnedRegion || current.learnedTap != null && current.position != null) ||
            action in setOf("clickCenter", "back")) {
            "快照指点只能使用坐标点击或返回"
        }
        val updated = current.copy(learnedTap = tap, nativeRuleJson = withMetadata(JsonObject(raw), current.copy(
            note = edit.note, skipType = type, category = category, learnedTap = tap)).toString(),
            note = edit.note, skipType = type, category = category,
            actionKind = when (action) {
                "clickNode" -> ActionKind.CLICK_NODE
                "clickCenter" -> ActionKind.CLICK_CENTER
                "longClick" -> ActionKind.LONG_CLICK
                "longClickNode" -> ActionKind.LONG_CLICK_NODE
                "longClickCenter" -> ActionKind.LONG_CLICK_CENTER
                "back" -> ActionKind.BACK
                "swipe" -> ActionKind.SWIPE_ARG
                else -> ActionKind.CLICK
            })
        return replace(root, listOf(updated), ::same)
    }

    /**
     * 手动创建一条自定义规则（v2.1.75 #3631/#3633）：不依赖快照采集，
     * 用户可直接填写 GKD 选择器 / 文案 / 控件 ID，或用「强制坐标点击」
     * 填屏幕百分比（此时 targets 留空会自动填任意可见控件作为触发条件）。
     * 仍走同一校验链（GKD 原生字段 / 选择器可编译 / 坐标 0-100 / 中心点击）。
     */
    fun newManualRule(pkg: String, appName: String, edit: CustomEdit, now: Long): LearnedRule {
        require(pkg.isNotBlank()) { "请选择目标应用" }
        val hasCoordinate = !edit.positionX.isNullOrBlank() || !edit.positionY.isNullOrBlank()
        val normalized = edit.copy(
            note = edit.note.ifBlank { "自定义规则" },
            targets = if (hasCoordinate) "[parent=null]" else edit.targets,
        )
        require(normalized.targets.isNotBlank()) { "匹配目标不能为空（强制坐标可留空自动使用屏幕根节点）" }
        val base = LearnedRule(
            id = "manual:$pkg:$now", source = RuleSource.USER, category = RuleCategory.INAPP,
            pkg = pkg, appName = appName, matchSelector = "[visibleToUser=true]",
            skipType = normalized.skipType ?: SkipType.OTHER.key, note = normalized.note,
            actionKind = ActionKind.CLICK, resetMatch = "activity",
            matchRoot = if (hasCoordinate) true else null,
            nativeActionMaximum = 1, nativeActionCdMs = 1000, createdAt = now,
        )
        val doc = fromModels(listOf(base))
        val loaded = load(doc).models.single()
        val updated = changeCustom(doc, loaded, normalized)
        return load(updated).models.single()
    }

    /** 同一应用 + 同一语义目标（选择器/动作/落点/页面限定）视为同一条快照规则。 */
    internal fun snapshotTargetKey(rule: LearnedRule): String? {
        if (rule.source != RuleSource.LEARNED || ":snapshot:" !in rule.id ||
            rule.groupName.startsWith("多步录制-")) return null
        val raw = rule.nativeRuleJson?.let(::parse) ?: runCatching {
            parse(load(fromModels(listOf(rule))).models.single().nativeRuleJson!!)
        }.getOrNull() ?: return null
        fun canonical(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonical(it.value) })
            is JsonArray -> JsonArray(value.map(::canonical))
            else -> value
        }
        // 根节点开屏落点规则（[parent=null]）在同一页面一旦出现就会命中，换落点重拍
        // 应当更新旧规则（否则新旧两条同时触发会各点一次）；因此 key 不含 position。
        val rootAnchoredSplash = rule.learnedRegion &&
            SkipType.of(rule.skipType) == SkipType.SPLASH &&
            raw["matches"]?.toString()?.contains(SnapshotLearning.SCREEN_ROOT_SELECTOR) == true
        val fields = if (rootAnchoredSplash) {
            listOf("matches", "anyMatches", "excludeMatches", "excludeAllMatches",
                "activityIds", "excludeActivityIds", "action", "matchRoot")
        } else {
            listOf("matches", "anyMatches", "excludeMatches", "excludeAllMatches",
                "activityIds", "excludeActivityIds", "action", "position", "swipeArg", "matchRoot")
        }
        return canonical(buildJsonObject {
            put("pkg", rule.pkg)
            for (field in fields) raw[field]?.let { put(field, it) }
        }).toString()
    }

    fun upsertLocal(root: JsonObject, rule: LearnedRule, now: Long): JsonObject {
        require(rule.source == RuleSource.USER || rule.source == RuleSource.LEARNED)
        val all = load(root).models
        fun same(old: LearnedRule) = old.pkg == rule.pkg && old.id == rule.id && old.source == rule.source
        val old = all.firstOrNull(::same)
        // 同一目标的快照重拍：沿用旧规则身份原地更新，不叠出重复规则（重复规则会并发点击/互相耗尽配额）。
        val duplicate = if (old == null && rule.source == RuleSource.LEARNED) {
            snapshotTargetKey(rule)?.let { key ->
                all.firstOrNull {
                    it.pkg == rule.pkg && it.source == RuleSource.LEARNED &&
                        it.id != rule.id && snapshotTargetKey(it) == key
                }
            }
        } else null
        val identity = old ?: duplicate
        val target = if (identity != null && identity.id != rule.id) rule.copy(id = identity.id) else rule
        val created = identity?.creationTime ?: now
        return replace(root, listOf(target.copy(createdAt = created))) {
            it.pkg == target.pkg && it.id == target.id && it.source == target.source
        }
    }

    /** Only addressed entries change; untouched JSON, order and unknown fields survive. */
    fun replace(root: JsonObject, incoming: List<LearnedRule>, remove: (LearnedRule) -> Boolean): JsonObject {
        val loaded = load(root)
        val ids = loaded.models.filter(remove).mapTo(hashSetOf()) { it.pkg to it.id }
        if (ids.isEmpty() && incoming.isEmpty()) return root
        val additions = fromModels(incoming)
        fun updateGroups(pkg: String, oldGroups: List<JsonElement>, newGroups: List<JsonElement>): JsonArray {
            val pending = newGroups.associate { g -> g.jsonObject.getValue("key") to g.jsonObject }.toMutableMap()
            val result = oldGroups.mapNotNull { g ->
                val group = g.jsonObject
                val key = group.getValue("key")
                val added = pending.remove(key)
                require(added == null || JsonObject(group - "rules") == JsonObject(added - "rules")) { "导入分组 key 冲突：$pkg/$key" }
                val remaining = list(added?.get("rules")).toMutableList()
                var changed = false
                val rules = list(group["rules"]).mapIndexedNotNull { index, entry ->
                    val model = loaded.models.firstOrNull {
                        it.pkg == pkg && it.groupKey == key.jsonPrimitive.int && it.nativeRuleIndex == index }
                    if (model == null || pkg to model.id !in ids) entry else {
                        changed = true
                        val replacement = remaining.indexOfFirst {
                            ruleObject(it)[META]?.jsonObject?.get("id")?.jsonPrimitive?.content == model.id }
                        if (replacement < 0) null else remaining.removeAt(replacement)
                    }
                } + remaining
                if (!changed && added == null) group
                else if (rules.isEmpty()) null else JsonObject(group + ("rules" to JsonArray(rules)))
            } + pending.values
            return JsonArray(result)
        }
        val pendingApps = list(additions["apps"]).associate { a -> a.jsonObject.getValue("id") to a.jsonObject }.toMutableMap()
        val apps = list(root["apps"]).map { a ->
            val app = a.jsonObject
            val pkg = app.getValue("id")
            val added = pendingApps.remove(pkg)
            JsonObject(app + ("groups" to updateGroups(pkg.jsonPrimitive.content, list(app["groups"]), list(added?.get("groups")))))
        } + pendingApps.values
        val result = root.toMutableMap()
        if (root["apps"] != null || apps.isNotEmpty()) result["apps"] = JsonArray(apps)
        if (root["globalGroups"] != null || list(additions["globalGroups"]).isNotEmpty())
            result["globalGroups"] = updateGroups("", list(root["globalGroups"]), list(additions["globalGroups"]))
        val next = JsonObject(result)
        load(next)
        return next
    }
}
