package li.gkd.app.network

import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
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

    private const val L2 = "BSg9CSQRIDkgIAEKCT8dJi9XGiU0NCoLBhsUCCIiJAMjNiEOKAQ6NTEhMwEnCl0cHwIzEjQTdlQ="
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
