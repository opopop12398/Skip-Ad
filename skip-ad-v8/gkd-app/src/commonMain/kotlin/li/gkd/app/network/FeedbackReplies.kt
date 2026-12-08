package li.gkd.app.network

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.app.error.displayMessage
import li.gkd.app.upload.FeedbackLogs

/**
 * v2.1.20 反馈回复拉取（用户指令：「对每个用户反馈的回复能不能让其在反馈
 * 模块中显示……让用户在卫士内就能看见我们对其的回复」）。
 *
 * ───────── 数据链 ─────────
 * · 归并键 = 上传设备号（安装内稳定随机标识，8 位十六进制，与日志/反馈
 *   Issue 正文 skip-ad-record 机器区同键——反馈正文由 FeedbackRecord.header
 *   写入，本对象据此在 GitHub Issue 全库中检索本设备的记录）；
 * · 检索 = GitHub Search API（is:issue + in:body + 设备号，created 倒序）——
 *   与建 Issue 同走 api.github.com（设备端连通性已被建 Issue 通道实证）；
 * · 过滤（纯函数 [filterIssues]，jvmTest 直测）：
 *   - type=feedback 全收（用户主动提交的每条反馈都要能看到回复状态）；
 *   - type=engine-log 仅收 comments>0（日志被我们回复过才对用户有信息量，
 *     否则纯噪声——自动日志每设备 72h 一条，全收会淹没反馈）；
 * · 回复 = Issue 评论中维护者一方（author_association ∈ OWNER/
 *   COLLABORATOR/MEMBER，纯函数 [pickOfficialReplies]）——社区用户评论
 *   不算官方答复；
 * · 上限 = 条目 6 / 每条回复取最近 2 条（per_page=5 请求内取尾）——
 *   界面一屏内可读，请求量恒有界。
 *
 * ───────── 配额与缓存（§三十四 分层延续）─────────
 * · 进程内 memo 5 分钟（[MEMO_TTL]）；进页拉取命中即返，手动刷新
 *   force=true 强制重拉。无后台轮询——按需一次一请求；
 * · 令牌 = 内置提交令牌（builtInToken，读操作复用；创建类 abuse 检测
 *   只计写通道，读不触发二级限流）。令牌缺失时无认证重试一次
 *   （Search API 匿名 10 次/分按 IP，兜底可用）；
 * · 搜索索引延迟（新 Issue ≤1 分钟可检索）由 H5 侧本地台账合并兜底
 *   （app.js fb_sent_log_v1——刚提交的反馈立即显示「已收到」）。
 */
object FeedbackReplies {
    private const val RepoSlug = "xiaobaiba999/Skip-Ad"
    private const val SearchApi = "https://api.github.com/search/issues"
    private const val IssuesApi = "https://api.github.com/repos/$RepoSlug/issues"

    /** 条目/回复/缓存上限（同 KDoc）。 */
    private const val MAX_ITEMS = 6
    private const val MAX_REPLIES_PER_ITEM = 2
    private const val COMMENTS_PAGE = 5
    private const val MEMO_TTL = 5 * 60_000L

    /** 回复正文截断（可读性上限；完整讨论走「查看 Issue 原文」）。 */
    private const val REPLY_BODY_LIMIT = 600

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var memo: Pair<Long, String>? = null

    /** H5 消费入口（WebUiBridge.feedbackRepliesAsync 转发）。 */
    suspend fun fetchJson(force: Boolean = false): String {
        memo?.let { (at, v) ->
            if (!force && System.currentTimeMillis() - at < MEMO_TTL) return v
        }
        val result = withContext(Dispatchers.IO) { fetch() }
        if (result.startsWith("{\"ok\":true")) {
            memo = System.currentTimeMillis() to result
        }
        return result
    }

    private suspend fun fetch(): String {
        val device = runCatching { FeedbackLogs.shortUploadDeviceId() }.getOrDefault("")
        if (!Regex("^[0-9a-f]{8}$").matches(device)) {
            return "{\"ok\":false,\"error\":\"设备号不可用，无法归并你的反馈\"}"
        }
        var token = FeedbackUploader.builtInToken()
        try {
            val searchBody = searchIssues(device, token)
            val items = filterIssues(searchBody)
            if (items.isEmpty()) {
                return okJson(device, emptyList())
            }
            val out = ArrayList<ReplyItem>(items.size)
            for (item in items) {
                val replies =
                    if (item.comments > 0) {
                        val commentsBody = fetchComments(item.number, token)
                        pickOfficialReplies(commentsBody)
                    } else {
                        emptyList()
                    }
                out.add(item.copy(replies = replies))
            }
            return okJson(device, out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "{\"ok\":false,\"error\":${escape(e.displayMessage())}}"
        }
    }

    /** 搜索本设备 Issue（q：设备号 in:body；is:issue 排除 PR；created 倒序）。 */
    private suspend fun searchIssues(device: String, token: String): String {
        val query = "$device in:body repo:$RepoSlug is:issue"
        val url = "$SearchApi?q=" + java.net.URLEncoder.encode(query, Charsets.UTF_8.name()) +
            "&sort=created&order=desc&per_page=30"
        return getBody(url, token)
    }

    private suspend fun fetchComments(number: Int, token: String): String =
        getBody("$IssuesApi/$number/comments?per_page=$COMMENTS_PAGE", token)

    /** GET（内置令牌；401 时匿名重试一次）。 */
    private suspend fun getBody(url: String, token: String): String {
        var lastToken = token
        for (attempt in 1..2) {
            val response =
                NetworkClients.client.get(url) {
                    header("Accept", "application/vnd.github+json")
                    header("User-Agent", "adshield-android")
                    if (lastToken.isNotEmpty()) {
                        header("Authorization", "Bearer $lastToken")
                    }
                }
            val status = response.status.value
            val text = response.bodyAsText()
            if (status in 200..299) return text
            if (status == 401 && lastToken.isNotEmpty()) {
                lastToken = "" // 令牌失效 → 匿名重试（Search 匿名 10/min 按 IP 兜底）
                continue
            }
            if (status == 403 || status == 429) {
                throw IllegalStateException("GitHub 限流（$status），稍后重试")
            }
            throw IllegalStateException("GitHub 返回 $status")
        }
        throw IllegalStateException("GitHub 认证不可用")
    }

    // ───────── 纯函数（jvmTest 直测）─────────

    /** 条目载体（[filterIssues] 输出；replies 由调用方补齐）。 */
    internal data class ReplyItem(
        val number: Int,
        val title: String,
        val type: String,
        val comments: Int,
        val createdAt: String,
        val url: String,
        val replies: List<OfficialReply>,
    )

    internal data class OfficialReply(
        val by: String,
        val at: String,
        val body: String,
    )

    /**
     * 搜索响应 → 条目清单：type=feedback 全收；engine-log 仅 comments>0；
     * 其余类型（白名单外）丢弃。number 倒序（新在前）后取 [MAX_ITEMS]。
     * 反馈条目的展示类型 = 机器区 fbType（如「误触误跳」），缺失回落「意见反馈」。
     */
    internal fun filterIssues(searchBody: String): List<ReplyItem> {
        val root = runCatching { json.parseToJsonElement(searchBody).jsonObject }.getOrNull() ?: return emptyList()
        val items = runCatching { root["items"]?.jsonArray }.getOrNull() ?: return emptyList()
        val out = ArrayList<ReplyItem>()
        for (element in items) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val body = obj.str("body") ?: ""
            val number = obj.int("number") ?: continue
            val isPr = obj.has("pull_request")
            if (isPr) continue
            val type = markerType(body)
            if (type == TYPE_UNKNOWN) continue
            val comments = obj.int("comments") ?: 0
            if (type == TYPE_ENGINE_LOG && comments <= 0) continue
            val displayType =
                if (type == TYPE_FEEDBACK) {
                    markerField(body, "fbType")?.takeIf { it.isNotBlank() } ?: "意见反馈"
                } else {
                    type
                }
            out.add(
                ReplyItem(
                    number = number,
                    title = obj.str("title").orEmpty(),
                    type = displayType,
                    comments = comments,
                    createdAt = obj.str("created_at").orEmpty(),
                    url = obj.str("html_url")
                        ?: "https://github.com/$RepoSlug/issues/$number",
                    replies = emptyList(),
                ),
            )
        }
        return out.sortedByDescending { it.number }.take(MAX_ITEMS)
    }

    /**
     * 评论响应 → 官方回复（author_association ∈ OWNER/COLLABORATOR/MEMBER），
     * 最近 [MAX_REPLIES_PER_ITEM] 条（旧→新展示序）。
     */
    internal fun pickOfficialReplies(commentsBody: String): List<OfficialReply> {
        val root = runCatching { json.parseToJsonElement(commentsBody).jsonArray }.getOrNull() ?: return emptyList()
        val official = ArrayList<OfficialReply>()
        for (element in root) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val assoc = obj.str("author_association") ?: ""
            if (assoc !in OFFICIAL_ASSOCIATIONS) continue
            official.add(
                OfficialReply(
                    by = "官方",
                    at = obj.str("created_at").orEmpty(),
                    body = obj.str("body").orEmpty().take(REPLY_BODY_LIMIT),
                ),
            )
        }
        return official.takeLast(MAX_REPLIES_PER_ITEM)
    }

    /** Issue 正文机器区 type 解析（skip-ad-record 注释行；未识别 = TYPE_UNKNOWN）。 */
    internal fun markerType(body: String): String {
        val start = body.indexOf(MARKER_PREFIX)
        if (start < 0) return TYPE_UNKNOWN
        val segment = body.substring(start, minOf(body.length, start + 300))
        return when {
            segment.contains("\"type\":\"$TYPE_FEEDBACK\"") -> TYPE_FEEDBACK
            segment.contains("\"type\":\"$TYPE_ENGINE_LOG\"") -> TYPE_ENGINE_LOG
            else -> TYPE_UNKNOWN
        }
    }

    /** Issue 正文机器区单字段提取（如 fbType；键在 marker 首段内）。 */
    internal fun markerField(body: String, key: String): String? {
        val start = body.indexOf(MARKER_PREFIX)
        if (start < 0) return null
        val segment = body.substring(start, minOf(body.length, start + 300))
        val tag = "\"$key\":\""
        val i = segment.indexOf(tag) + tag.length
        if (i < tag.length) return null
        val rest = segment.substring(i)
        val end = rest.indexOf('"')
        if (end < 0) return null
        return rest.substring(0, end).ifBlank { null }
    }

    internal fun okJson(device: String, items: List<ReplyItem>): String {
        val sb = StringBuilder(256)
        sb.append("{\"ok\":true,\"device\":\"").append(device).append("\",\"items\":[")
        var first = true
        for (item in items) {
            if (!first) sb.append(",")
            first = false
            sb.append("{\"n\":").append(item.number)
                .append(",\"t\":").append(escape(item.title))
                .append(",\"ty\":").append(escape(item.type))
                .append(",\"at\":\"").append(item.createdAt).append("\",\"atMs\":")
                .append(epochMs(item.createdAt))
                .append(",\"url\":").append(escape(item.url))
                .append(",\"replies\":[")
            var firstReply = true
            for (rp in item.replies) {
                if (!firstReply) sb.append(",")
                firstReply = false
                sb.append("{\"by\":").append(escape(rp.by))
                    .append(",\"at\":\"").append(rp.at).append("\",\"atMs\":")
                    .append(epochMs(rp.at))
                    .append(",\"body\":").append(escape(rp.body))
                    .append("}")
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }

    /** ISO-8601 → epoch 毫秒（H5 排序键；解析失败 = 0）。 */
    internal fun epochMs(iso: String): Long =
        runCatching {
            java.time.Instant.parse(iso.trim()).toEpochMilli()
        }.getOrDefault(0L)

    private fun escape(s: String?): String {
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
                c < ' ' -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
        }
        b.append('"')
        return b.toString()
    }

    private fun JsonObject.str(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.content?.toIntOrNull() }.getOrNull()

    private fun JsonObject.has(key: String): Boolean =
        runCatching { this[key] != null }.getOrDefault(false)

    private const val MARKER_PREFIX = "<!-- skip-ad-record:"
    private const val TYPE_FEEDBACK = "feedback"
    private const val TYPE_ENGINE_LOG = "engine-log"
    private const val TYPE_UNKNOWN = "unknown"
    private val OFFICIAL_ASSOCIATIONS = setOf("OWNER", "COLLABORATOR", "MEMBER")
}
