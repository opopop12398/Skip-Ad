package li.gkd.app.learning

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Bounded one-shot traversal; platform handles never escape this call. */
interface AiCaptureNode {
    val childCount: Int
    val sensitive: Boolean
    // Only a verified empty search leaf may supply bounds instead of its attributes.
    fun emptySearchBounds(): JsonObject? = null
    fun maskedBounds(): JsonObject? = null
    fun attributes(index: Int, depth: Int): JsonObject
    fun child(index: Int): AiCaptureNode?
    fun release()
}

fun captureAiNodes(appId: String, activity: String?, root: AiCaptureNode,
    current: () -> Boolean, clock: () -> Long, maskEmptySearch: Boolean = false,
    maskSensitive: Boolean = false): AiSnapshot {
    val started = clock()
    val rows = arrayListOf<AiSnapshotNode>()
    var complete = true
    fun checkCurrent() {
        check(current()) { "采集已取消或页面已变化" }
        check(clock() - started <= 2_000_000_000L) { "节点采集超时" }
    }
    fun visit(node: AiCaptureNode, parent: Int, index: Int, depth: Int) {
        checkCurrent()
        val id = rows.size
        val sensitive = node.sensitive
        val count = if (sensitive && maskSensitive) 0 else node.childCount
        require(count >= 0)
        val attributes = if (sensitive) {
            val bounds = if (maskSensitive) node.maskedBounds()
                else if (maskEmptySearch && count == 0) node.emptySearchBounds() else null
            requireNotNull(bounds) { "页面包含密码或可编辑控件，未保存节点" }
            buildJsonObject {
                for (key in listOf("left", "top", "right", "bottom", "width", "height")) {
                    put(key, bounds.getValue(key).jsonPrimitive.int)
                }
                put("editable", true); put("enabled", false); put("visibleToUser", false)
            }
        } else node.attributes(index, depth)
        rows.add(AiSnapshotNode(id, parent, JsonObject(attributes + buildJsonObject {
            put("childCount", count); put("index", index); put("depth", depth)
        })))
        if (depth >= 64 || rows.size >= 600) { if (count > 0) complete = false; return }
        for (i in 0 until count) {
            checkCurrent()
            if (rows.size >= 600) { complete = false; break }
            val child = node.child(i)
            if (child == null) { complete = false; continue }
            try { visit(child, id, i, depth + 1) } finally { child.release() }
        }
    }
    try {
        visit(root, -1, 0, 0)
        checkCurrent()
        return AiSnapshot(appId, activity, rows.toList(), complete).also {
            it.validate()
            require(Json.encodeToString(AiSnapshot.serializer(), it).encodeToByteArray().size <= 2 * 1024 * 1024) { "快照超过2MiB" }
        }
    } finally { root.release() }
}

/** Imported immutable GKD node JSON; contains no live AccessibilityNodeInfo references. */
@Serializable
data class AiSnapshot(val appId: String, val activityId: String? = null, val nodes: List<AiSnapshotNode>, val complete: Boolean = true) {
    fun validate() {
        require(appId.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) { "快照包名无效" }
        require(nodes.size in 1..600) { "快照须包含1至600个节点" }
        val byId = nodes.associateBy { it.id }
        require(byId.size == nodes.size) { "节点ID重复" }
        val roots = nodes.filter { it.pid !in byId }
        require(roots.size == 1) { "快照必须只有一个根节点" }
        val children = nodes.groupBy { it.pid }
        val seen = hashSetOf<Int>()
        val queue = ArrayDeque<AiSnapshotNode>().apply { add(roots.single()) }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            require(seen.add(node.id)) { "节点树存在环" }
            require(node.attr["childCount"]?.jsonPrimitive?.intOrNull?.let { it >= 0 } == true) { "缺少原始childCount" }
            require(node.attr["index"]?.jsonPrimitive?.intOrNull?.let { it >= 0 } == true) { "缺少原始index" }
            queue.addAll(children[node.id].orEmpty())
        }
        require(seen.size == nodes.size) { "节点树不连通" }
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): AiSnapshot {
            require(text.encodeToByteArray().size <= 2 * 1024 * 1024) { "快照超过2MiB" }
            return json.decodeFromString<AiSnapshot>(text).also { it.validate() }
        }
    }
}

@Serializable
data class AiSnapshotNode(val id: Int, val pid: Int, val attr: JsonObject)

internal fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0

fun directMarkLabel(node: AiSnapshotNode): String = listOf("text", "desc", "vid", "name")
    .firstNotNullOfOrNull { node.attr[it]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) }?.take(80) ?: "未命名控件"
