package li.gkd.app.learning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.app.matching.query.matchRuleSelectorsUsing
import li.gkd.app.matching.query.querySingleSelector
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter

data class AiRuleEvidence(val group: Int, val rule: Int, val target: Int?, val selected: Boolean, val incomplete: Boolean)

/** Candidate parsing is intentionally isolated from the active rule repository. */
fun admitAiCandidate(text: String, appId: String): RawSubscription.RawApp {
    require(text.length <= 1_048_576) { "候选超过上限" }
    val content = text.trim()
    val source = if (content.startsWith("```")) {
        require(content.indexOf('\n') >= 0 && content.endsWith("```")) { "候选代码块不完整" }
        content.substring(content.indexOf('\n') + 1, content.length - 3).trim()
    } else content
    val root = Json.parseToJsonElement(source).jsonObject
    require(root["globalGroups"] == null || (root["globalGroups"] as? JsonArray)?.isEmpty() == true) { "候选不允许全局规则" }
    val appJson = if (root.containsKey("apps")) {
        val apps = root["apps"] as? JsonArray
        require(apps?.size == 1) { "候选必须只包含当前应用" }
        apps!!.single().jsonObject
    } else root
    require(appJson["id"]?.jsonPrimitive?.content == appId) { "候选包名与快照不一致" }
    val groups = appJson["groups"] as? JsonArray ?: error("候选缺少规则组")
    require(groups.isNotEmpty()) { "候选缺少规则组" }
    require(groups.map { it.jsonObject["key"] }.distinct().size == groups.size) { "分组key重复" }
    for (g in groups) {
        val rules = g.jsonObject["rules"] as? JsonArray ?: error("规则必须为数组")
        val keys = rules.map { it.jsonObject["key"] }.filter { it != null && it != JsonNull }
        require(keys.distinct().size == keys.size) { "规则key重复" }
    }
    val app = RawSubscriptionParser.parseApp(appJson)
    require(app.groups.size == groups.size && app.groups.map { it.name }.distinct().size == groups.size) { "规则组重复" }
    val groupKeys = app.groups.map { it.key }.toSet()
    app.groups.forEach { group ->
        require(group.valid && group.rules.isNotEmpty()) { "选择器无效或规则为空" }
        require(group.scopeKeys.orEmpty().all { it in groupKeys }) { "scopeKeys引用越界" }
        val keys = app.groups.filter { it.key == group.key || it.key in group.scopeKeys.orEmpty() }
            .flatMap { it.rules }.mapNotNull { it.key }
        require(keys.distinct().size == keys.size) { "跨组规则key不明确" }
        group.rules.forEach { rule ->
            require(!rule.matches.isNullOrEmpty() || !rule.anyMatches.isNullOrEmpty()) { "规则缺少正向选择器" }
            require(rule.action == null || rule.action in setOf("click", "clickNode", "clickCenter", "longClick", "longClickNode", "longClickCenter", "back", "none", "swipe")) { "未知动作" }
            require(rule.preKeys.orEmpty().all { it in keys }) { "preKeys引用越界" }
            require(listOf(rule.actionCdKey ?: group.actionCdKey, rule.actionMaximumKey ?: group.actionMaximumKey)
                .filterNotNull().all { it in keys }) { "共享计数引用越界" }
        }
    }
    return app.copy(groups = app.groups.map { it.copy(enable = false) })
}

/** 上游选择器评估：把候选文档在脱离的节点副本上回放。 */
fun reviewAiCandidate(snapshot: AiSnapshot, selected: Set<Int>, candidate: String,
    requireUniqueLearningTarget: Boolean = false): List<AiRuleEvidence> {
    snapshot.validate()
    require(selected.isNotEmpty() && selected.all { id -> snapshot.nodes.any { it.id == id } }) { "请先选择目标节点" }
    val app = admitAiCandidate(candidate, snapshot.appId)
    val adapter = AiSnapshotAdapter(snapshot)
    return app.groups.flatMap { group -> group.rules.mapIndexed { index, rule ->
        val options = MatchOptions(rule.fastQuery ?: group.fastQuery ?: false)
        val matches = rule.matches.orEmpty().map(group.compilation::selector)
        if (requireUniqueLearningTarget) {
            // An edited selector can reach the same action target from several start nodes.
            // Count distinct returned nodes after native matching, including countdown expansion.
            val actionTarget = matches.last()
            val targets = snapshot.nodes.mapNotNullTo(mutableSetOf()) { actionTarget.match(it, adapter, options)?.id }
            require(targets.size <= 1) { "匹配目标同时命中 ${targets.size} 个控件，请收紧目标条件或在快照上重新选点" }
            require(targets.singleOrNull() in selected) { "规则未命中所选控件，请检查匹配目标或重新选点" }
        }
        val target = matchRuleSelectorsUsing(
            rule.matchRoot ?: group.matchRoot ?: false,
            rule.anyMatches.orEmpty().map(group.compilation::selector),
            matches,
            rule.excludeMatches.orEmpty().map(group.compilation::selector),
            rule.excludeAllMatches.orEmpty().map(group.compilation::selector),
            adapter.root, { adapter.root },
            { node, selector, _, _ -> querySingleSelector(node, selector, { adapter.root }, adapter, options, true) }, null,
        )
        AiRuleEvidence(group.key, index, target?.id, target?.id in selected, adapter.incomplete)
    } }
}

internal class AiSnapshotAdapter(snapshot: AiSnapshot) : NodeAdapter<AiSnapshotNode>() {
    private val nodes = snapshot.nodes.associateBy { it.id }
    private val children = snapshot.nodes.groupBy { it.pid }
    val root = snapshot.nodes.single { it.pid !in nodes }
    val incomplete = !snapshot.complete || snapshot.nodes.any { node ->
        val captured = children[node.id].orEmpty()
        val count = node.attr.getValue("childCount").jsonPrimitive.int
        captured.size != count || captured.map { it.attr.getValue("index").jsonPrimitive.int }.let { indexes ->
            indexes.distinct().size != captured.size || indexes.any { it !in 0 until count }
        }
    }
    private var operations = 0
    private fun step() { check(++operations <= 1_000_000) { "原树验证超过计算预算" } }
    override fun getAttr(target: Any, name: String): Any? {
        step()
        val node = target as? AiSnapshotNode ?: return null
        if (name == "parent") return getParent(node)
        val value = node.attr[name] as? JsonPrimitive ?: return null
        return if (value.isString) value.content else value.booleanOrNull ?: value.intOrNull
    }
    override fun getInvoke(target: Any, name: String, args: List<Any>): Any? =
        if (target is AiSnapshotNode && name == "getChild") getChild(target, args[0] as Int) else null
    override fun getName(node: AiSnapshotNode) = node.attr["name"]?.jsonPrimitive?.contentOrNull.also { step() }
    override fun getChildCount(node: AiSnapshotNode) = node.attr.getValue("childCount").jsonPrimitive.int.also { step() }
    override fun getChildren(node: AiSnapshotNode) = children[node.id].orEmpty().sortedBy { it.attr.getValue("index").jsonPrimitive.int }.asSequence().onEach { step() }
    override fun getChild(node: AiSnapshotNode, index: Int): AiSnapshotNode? {
        step()
        return children[node.id].orEmpty().find { it.attr.getValue("index").jsonPrimitive.int == index }
    }
    override fun getParent(node: AiSnapshotNode) = nodes[node.pid].also { step() }
    override fun getNodeKey(node: AiSnapshotNode): Any = node.id
}
