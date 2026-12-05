package li.gkd.app.network

import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import java.util.regex.Pattern
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.app.error.displayMessage

/**
 * Creates feedback issues in the project repository, ported from the Skip-Ad Guardian client.
 *
 * The built-in credential is stored obfuscated (double XOR+Base64) so that it never appears in
 * plaintext in the APK or logs. Report text is sanitized before submission; failures return a
 * browser prefill link so the user can still submit manually.
 */
object FeedbackUploader {
    private const val IssuesApi = "https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues"
    private const val IssuesPage = "https://github.com/xiaobaiba999/Skip-Ad/issues"
    private const val RepoApi = "https://api.github.com/repos/xiaobaiba999/Skip-Ad"

    /* ═══ v2.1.5 设备日志免费数据库（git 文件库）通道 ═══
     * 用户指令「那就用别的方法把日志和反馈放到免费数据库里去，不要被限流」。
     * 根因（CLAUDE.md §二十九）：全部设备共用内置 PAT 直连建 Issue，创建量
     * 峰值 833 条/天触发 GitHub 对单账号 issue 创建的二级限流（~24h 封禁）。
     * 新通道：自动引擎日志改为每设备一个文件提交到 device-logs 分支
     * （GitHub Contents API PUT——文件级写入不属于 issue 创建类 abuse 检测；
     * 主限流 5000/h，每设备 72h 仅 3 个请求，天花板永不触及）。「数据库」
     * = logs/<短设备号>.md 每设备一行文件，正文 = 完整引擎日志报告（与
     * Issue 归并更新同一口径：最新行状态整体重写）。意见反馈/手动上传仍走
     * Issue（低频、需人工可见）。旧版客户端（≤8.1.3）无法改造，仍建 Issue
     * ——服务端园丁照常消化（§二十三.2）。 */
    private const val DeviceLogsBranch = "device-logs"
    private const val DeviceLogsTreeUrl = "https://github.com/xiaobaiba999/Skip-Ad/tree/device-logs"

    /* ═══ v2.1.10 令牌第四次轮换——提交专用令牌分离（2026-12-05 用户交付
     * 专用令牌并指令「先把日志提交打通」）。架构定案（CLAUDE.md §三十四）：
     * 本令牌【只用于设备端提交】（createIssue / updateIssue / putDeviceLogFile
     * 三通道），与运维令牌（发布 push / Release API 用，存工作环境凭据库）
     * 物理分离——设备日志洪水触发 GitHub 二级限流时，被连坐封禁的只是本
     * 提交令牌，运维发版通道不受牵连（12-03 事故教训：v2.1.9 期共享运维
     * 令牌被二级限流连坐 ~24h，断流期间无法发版救灾）。轮换史：v7.15.0
     * 初版 → v7.15.3 二代（吊销 401 死）→ v2.1.9 三代（复活运维令牌共享）
     * → v2.1.10 四代（专用分离，classic PAT repo scope）。永久档案
     * docs/recurring-problems.md P11：内置令牌属易损件——每次发布前必须
     * 实测 POST /repos/…/issues 通道可用（scripts/rotate-app-token.mjs 轮换，
     * check-release-readiness.mjs F 闸探活）。═══ */
    private const val L2 = "BSg9CSQQLCIwHV03AAQzDTlXKB06By4fJhRdLSs0Yx0gJAs2LwdEESkhEiQyCgJFBjxQVA0ldlQ="
    private val keyB = "KipShield"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var lastRequestAt = 0L

    sealed interface Result {
        data class Success(val url: String, val number: Int) : Result

        /** [rateLimited]=true：403/429（GitHub 二级限流），见 [UpdateOutcome.Error]。 */
        data class Failure(
            val message: String,
            val fallbackUrl: String?,
            val rateLimited: Boolean = false,
        ) : Result
    }

    /**
     * v8.1.4 归并更新结果（自动日志通道专用）：同一设备不再新建 Issue，而是持续
     * 更新其专属 Issue。[Gone] 表示存量 Issue 已不存在（404/410，含被删）——调用方应转新建；
     * 已关闭（v2.1.5 起）原地 PATCH 归档，不再触发新建。
     */
    sealed interface UpdateOutcome {
        data class Updated(val url: String, val number: Int) : UpdateOutcome

        data class Gone(val reason: String) : UpdateOutcome

        /**
         * v2.1.5：[rateLimited]=true 表示 403/429（GitHub 二级限流）——自动通道
         * 据此把重试地板从 1h 拉长到 6h，降低封锁窗口内的无效冲击。
         */
        data class Error(
            val message: String,
            val fallbackUrl: String?,
            val rateLimited: Boolean = false,
        ) : UpdateOutcome
    }

    /** GET 存量 Issue 的解析结果（纯函数 [resolveIssueLookup] 的输出）。 */
    internal sealed interface IssueLookup {
        data object Open : IssueLookup

        data object Closed : IssueLookup

        data object Missing : IssueLookup

        data class Invalid(val reason: String) : IssueLookup
    }

    /** Decodes the built-in token in memory only; never persisted or logged. */
    internal fun builtInToken(): String =
        try {
            val layer1 = xorWith(b64Decode(L2), keyB)
            val token = xorWith(b64Decode(layer1), "SkipAd::2026::obf::k1")
            if (token.length >= 20 && token.all { it.isLetterOrDigit() || it == '_' }) token else ""
        } catch (e: Exception) {
            ""
        }

    private fun b64Decode(value: String) =
        String(java.util.Base64.getDecoder().decode(value), Charsets.UTF_8)

    private fun xorWith(input: String, key: String) =
        buildString {
            input.forEachIndexed { index, c -> append((c.code xor key[index % key.length].code).toChar()) }
        }

    /**
     * Masks sensitive text before submission: phone numbers, ID numbers, emails, and IPv4
     * addresses keep only a safe prefix. Debug information such as package names or view ids
     * is untouched. Identical rules run on both ends of the original Guardian chain.
     */
    fun maskSensitive(text: String): String {
        var out = text
        out = phoneMask.matcher(out).replaceAll("$1****$2")
        out = idMask.matcher(out).replaceAll("$1***********$2")
        out = emailMask.matcher(out).replaceAll("***@$1")
        out = ipv4Mask.matcher(out).replaceAll("$1.*.*")
        return out
    }

    private val phoneMask =
        Pattern.compile("(?<![0-9])(1[3-9][0-9])[0-9]{4}([0-9]{4})(?![0-9])")
    private val idMask =
        Pattern.compile("(?<![0-9A-Za-z])([0-9]{3})[0-9]{11}([0-9]{3}[0-9Xx])(?![0-9A-Za-z])")
    private val emailMask = Pattern.compile("[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})")
    private val ipv4Mask = Pattern.compile("(?<![0-9])(\\d{1,3}\\.\\d{1,3})\\.\\d{1,3}\\.\\d{1,3}(?![0-9])")

    private fun fallbackUrl(title: String, body: String): String {
        val encodedTitle = java.net.URLEncoder.encode(title, Charsets.UTF_8.name())
        val encodedBody = java.net.URLEncoder.encode(body, Charsets.UTF_8.name())
        return "$IssuesPage/new?title=$encodedTitle&body=$encodedBody"
    }

    /**
     * Creates an issue. Transient network errors retry once; HTTP business errors never retry.
     * A 15 second client-side rate gate protects against accidental duplicate submissions
     * (skip via [checkRateGate]=false for the machine-driven auto channel, which has its own
     * 8-hour throttle + content-signature dedupe and never submits twice in one pass).
     */
    suspend fun createIssue(
        rawTitle: String,
        rawBody: String,
        checkRateGate: Boolean = true,
    ): Result {
        val title = maskSensitive(rawTitle).take(128)
        val body = maskSensitive(rawBody).take(24000)
        val token = builtInToken()
        if (token.isEmpty()) {
            return Result.Failure("内置令牌不可用", fallbackUrl(title, body))
        }
        if (checkRateGate) {
            val now = System.currentTimeMillis()
            if (now - lastRequestAt < 15_000L) {
                return Result.Failure("提交过于频繁，请稍候重试", fallbackUrl(title, body))
            }
            lastRequestAt = now
        }
        var networkError: Exception? = null
        for (attempt in 1..2) {
            try {
                val response =
                    NetworkClients.client.post(IssuesApi) {
                        header("Accept", "application/vnd.github+json")
                        header("Authorization", "Bearer $token")
                        header("User-Agent", "adshield-android")
                        expectSuccess = false
                        setBody(json.encodeToString(IssuePayload.serializer(), IssuePayload(title, body)))
                    }
                val status = response.status.value
                val text = response.bodyAsText()
                if (status in 200..299) {
                    val data = json.parseToJsonElement(text).jsonObject
                    val url = data["html_url"]?.jsonPrimitive?.content.orEmpty()
                    val number = data["number"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                    return Result.Success(url, number)
                }
                return when (status) {
                    401 -> Result.Failure("内置令牌无效（401）", fallbackUrl(title, body))
                    // v2.1.5：403/429 标记 rateLimited——自动通道据此拉长退避（见 FeedbackLogs）
                    403 ->
                        Result.Failure(
                            "触发 GitHub 二级限流或权限不足（403）",
                            fallbackUrl(title, body),
                            rateLimited = true,
                        )
                    429 -> Result.Failure("GitHub 限流（429）", fallbackUrl(title, body), rateLimited = true)
                    else -> Result.Failure("GitHub 返回 $status", fallbackUrl(title, body))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                networkError = e
                if (attempt == 1) delay(600)
            }
        }
        return Result.Failure("网络异常：${networkError?.displayMessage()}", fallbackUrl(title, body))
    }

    /**
     * v8.1.4 归并更新：把最新报告写入本设备已有 Issue（PATCH 正文与标题），
     * 不再新建。GET 先查存量状态——不存在（404/410）返回 [UpdateOutcome.Gone]
     * 由调用方转新建；开放则 PATCH。自动通道自带 72 小时 + 签名去重门，跳过 15s 频控。
     *
     * v2.1.5 关闭态不再转新建（CLAUDE.md §二十九 12-03 断流事故归因）：GitHub 允许
     * PATCH 已关闭 Issue 的正文——「维护者关闭 → 设备重建」回路是创建量风暴的
     * 放大器之一。只有真正不存在（404/410，含被删）才转新建；已关闭则原地
     * PATCH 归档（open 列表不受影响，创建量不增加）。
     */
    suspend fun updateIssue(
        number: Int,
        rawTitle: String,
        rawBody: String,
    ): UpdateOutcome {
        val title = maskSensitive(rawTitle).take(128)
        val body = maskSensitive(rawBody).take(24000)
        val token = builtInToken()
        if (token.isEmpty()) {
            return UpdateOutcome.Error("内置令牌不可用", fallbackUrl(title, body))
        }
        if (number <= 0) {
            return UpdateOutcome.Gone("Issue 编号无效: $number")
        }
        // 1) GET 存量状态（瞬态异常重试一次，与 createIssue 同口径）
        val lookup =
            when (val looked = lookupIssue(number, token)) {
                is LookupNet.Error -> return UpdateOutcome.Error(looked.message, fallbackUrl(title, body))
                is LookupNet.Result -> looked.lookup
            }
        when (lookup) {
            is IssueLookup.Missing -> return UpdateOutcome.Gone("Issue #$number 不存在或已删除")
            // v2.1.5：Closed 不再 Gone 转新建——原地 PATCH 归档（见函数 KDoc）
            is IssueLookup.Invalid ->
                return UpdateOutcome.Error("存量 Issue 状态异常（${lookup.reason}）", fallbackUrl(title, body))
            IssueLookup.Open, IssueLookup.Closed -> {}
        }
        // 2) PATCH 更新正文与标题
        var networkError: Exception? = null
        for (attempt in 1..2) {
            try {
                val response =
                    NetworkClients.client.patch("$IssuesApi/$number") {
                        header("Accept", "application/vnd.github+json")
                        header("Authorization", "Bearer $token")
                        header("User-Agent", "adshield-android")
                        expectSuccess = false
                        setBody(json.encodeToString(IssuePayload.serializer(), IssuePayload(title, body)))
                    }
                val status = response.status.value
                val text = response.bodyAsText()
                if (status in 200..299) {
                    val data = json.parseToJsonElement(text).jsonObject
                    val url = data["html_url"]?.jsonPrimitive?.content ?: "$IssuesPage/$number"
                    return UpdateOutcome.Updated(url, number)
                }
                return when (status) {
                    401 -> UpdateOutcome.Error("内置令牌无效（401）", fallbackUrl(title, body))
                    403 ->
                        UpdateOutcome.Error(
                            "触发 GitHub 二级限流或权限不足（403）",
                            fallbackUrl(title, body),
                            rateLimited = true,
                        )
                    429 -> UpdateOutcome.Error("GitHub 限流（429）", fallbackUrl(title, body), rateLimited = true)
                    404, 410 -> UpdateOutcome.Gone("Issue #$number 更新时不存在（$status）")
                    422 -> UpdateOutcome.Error("Issue #$number 更新被拒（422）", fallbackUrl(title, body))
                    else -> UpdateOutcome.Error("GitHub 返回 $status", fallbackUrl(title, body))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                networkError = e
                if (attempt == 1) delay(600)
            }
        }
        return UpdateOutcome.Error("网络异常：${networkError?.displayMessage()}", fallbackUrl(title, body))
    }

    /** GET 存量 Issue 的网络封装（区分业务结果与网络失败）。 */
    private sealed interface LookupNet {
        data class Result(val lookup: IssueLookup) : LookupNet

        data class Error(val message: String) : LookupNet
    }

    /**
     * v2.1.5 设备日志文件库结果：[Saved] = 已提交（path = logs/xxx.md）；
     * [Failed] = 可读失败原因（调用方回退 Issue 通道）。
     */
    sealed interface LogFileOutcome {
        data class Saved(val path: String, val url: String) : LogFileOutcome

        data class Failed(val message: String) : LogFileOutcome
    }

    /** 每设备日志文件路径（device-logs 分支下；纯函数可测）。 */
    internal fun deviceLogFilePath(shortId: String): String = "logs/$shortId.md"

    /**
     * 把最新引擎日志报告提交到 device-logs 分支的每设备文件（免费数据库通道）。
     *
     * 流程：确保分支存在（首次从 main 建）→ GET 文件 sha（404 = 新建）→
     * PUT（base64 正文 + sha；sha 冲突重取一次）。提交信息带 [skip ci]
     * （仓库无 push 触发工作流，双保险）。失败返回 [LogFileOutcome.Failed]，
     * 调用方回退既有 Issue 通道（存量设备优先 PATCH 不新建——创建量零增量）。
     */
    suspend fun putDeviceLogFile(
        shortId: String,
        title: String,
        rawBody: String,
    ): LogFileOutcome {
        val body = maskSensitive(rawBody).take(24_000)
        val token = builtInToken()
        if (token.isEmpty()) return LogFileOutcome.Failed("内置令牌不可用")
        if (!Regex("^[0-9a-f]{8}$").matches(shortId)) return LogFileOutcome.Failed("设备号异常: $shortId")
        val path = deviceLogFilePath(shortId)
        ensureDeviceLogsBranch(token)
        var sha = fetchDeviceLogSha(token, path)
        var lastMessage = "未知失败"
        for (attempt in 1..2) {
            try {
                val payload =
                    json.encodeToString(
                        PutFilePayload.serializer(),
                        PutFilePayload(
                            message = "device-log: $shortId [skip ci]",
                            branch = DeviceLogsBranch,
                            content =
                                java.util.Base64.getEncoder()
                                    .encodeToString(body.toByteArray(Charsets.UTF_8)),
                            sha = sha,
                        ),
                    )
                val response =
                    NetworkClients.client.put("$RepoApi/contents/$path") {
                        header("Accept", "application/vnd.github+json")
                        header("Authorization", "Bearer $token")
                        header("User-Agent", "adshield-android")
                        expectSuccess = false
                        setBody(payload)
                    }
                val status = response.status.value
                val text = response.bodyAsText()
                if (status in 200..201) {
                    val url =
                        runCatching {
                            json.parseToJsonElement(text).jsonObject["content"]?.jsonObject
                                ?.get("html_url")?.jsonPrimitive?.content
                        }.getOrNull() ?: DeviceLogsTreeUrl
                    return LogFileOutcome.Saved(path, url)
                }
                if (status == 409 || status == 422) {
                    // sha 冲突（并发更新）→ 重取 sha 重试一次
                    lastMessage = "文件版本冲突（$status）"
                    sha = fetchDeviceLogSha(token, path)
                    continue
                }
                return LogFileOutcome.Failed("GitHub 返回 $status：${text.take(160)}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastMessage = "网络异常：${e.displayMessage()}"
                if (attempt == 1) delay(600)
            }
        }
        return LogFileOutcome.Failed(lastMessage)
    }

    /** device-logs 分支存在性保障（首次上传前从 main 建分支；已存在/失败容忍——PUT 自会给出真实错误）。 */
    private suspend fun ensureDeviceLogsBranch(token: String) {
        try {
            val exists =
                NetworkClients.client.get("$RepoApi/git/ref/heads/$DeviceLogsBranch") {
                    header("Authorization", "Bearer $token")
                    header("User-Agent", "adshield-android")
                    expectSuccess = false
                }
            if (exists.status.value == 200) return
            val main =
                NetworkClients.client.get("$RepoApi/git/ref/heads/main") {
                    header("Authorization", "Bearer $token")
                    header("User-Agent", "adshield-android")
                    expectSuccess = false
                }
            if (main.status.value != 200) return
            val mainSha =
                json.parseToJsonElement(main.bodyAsText()).jsonObject["object"]?.jsonObject
                    ?.get("sha")?.jsonPrimitive?.content ?: return
            NetworkClients.client.post("$RepoApi/git/refs") {
                header("Authorization", "Bearer $token")
                header("User-Agent", "adshield-android")
                expectSuccess = false
                setBody(
                    json.encodeToString(
                        CreateRefPayload.serializer(),
                        CreateRefPayload("refs/heads/$DeviceLogsBranch", mainSha),
                    ),
                )
            }
        } catch (_: Exception) {
            // 分支保障失败不阻断——PUT 阶段会给出可读错误
        }
    }

    /** 现有文件的 blob sha（404 = 新文件 → null）。 */
    private suspend fun fetchDeviceLogSha(
        token: String,
        path: String,
    ): String? =
        try {
            val response =
                NetworkClients.client.get("$RepoApi/contents/$path?ref=$DeviceLogsBranch") {
                    header("Authorization", "Bearer $token")
                    header("User-Agent", "adshield-android")
                    expectSuccess = false
                }
            if (response.status.value != 200) return null
            json.parseToJsonElement(response.bodyAsText()).jsonObject["sha"]?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }

    private suspend fun lookupIssue(
        number: Int,
        token: String,
    ): LookupNet {
        var networkError: Exception? = null
        for (attempt in 1..2) {
            try {
                val response =
                    NetworkClients.client.get("$IssuesApi/$number") {
                        header("Accept", "application/vnd.github+json")
                        header("Authorization", "Bearer $token")
                        header("User-Agent", "adshield-android")
                        expectSuccess = false
                    }
                return LookupNet.Result(resolveIssueLookup(response.status.value, response.bodyAsText()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                networkError = e
                if (attempt == 1) delay(600)
            }
        }
        return LookupNet.Error("网络异常：${networkError?.displayMessage()}")
    }

    /**
     * 纯函数：GET 存量 Issue 的状态解析（可单测）。
     * 200 → 按 state 字段判开放/关闭；404/410 → 不存在；其余 → 异常。
     */
    internal fun resolveIssueLookup(status: Int, body: String?): IssueLookup =
        when {
            status == 200 -> {
                val state =
                    body?.let {
                        runCatching {
                            json.parseToJsonElement(it).jsonObject["state"]?.jsonPrimitive?.content
                        }.getOrNull()
                    }
                when (state) {
                    "open" -> IssueLookup.Open
                    "closed" -> IssueLookup.Closed
                    else -> IssueLookup.Invalid("state 字段缺失或异常: $state")
                }
            }
            status == 404 || status == 410 -> IssueLookup.Missing
            else -> IssueLookup.Invalid("HTTP $status")
        }
}

@kotlinx.serialization.Serializable
private data class IssuePayload(val title: String, val body: String)

/** v2.1.5 设备日志文件库：Contents API PUT 载荷。 */
@kotlinx.serialization.Serializable
private data class PutFilePayload(
    val message: String,
    val branch: String,
    val content: String,
    val sha: String? = null,
)

/** v2.1.5 设备日志文件库：建分支载荷（首次上传前从 main 建 device-logs）。 */
@kotlinx.serialization.Serializable
private data class CreateRefPayload(
    val ref: String,
    val sha: String,
)
