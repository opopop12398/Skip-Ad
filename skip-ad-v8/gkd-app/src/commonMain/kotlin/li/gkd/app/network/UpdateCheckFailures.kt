package li.gkd.app.network

import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.serialization.SerializationException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * v8.1.2 更新检查失败分类（清单请求层——与下载层 [DownloadFailures] 相互独立）。
 *
 * 背景（v8.0.7「Connection reset」事故复盘）：清单检查失败此前直接把
 * `e.message`（英文技术文本）透给 UI，用户只看到一句「查询失败」却无法判断
 * 是 DNS / 超时 / 链路重置 / 服务端异常。本轮规则：
 * - 内部 errorKind 保留机器可读分类（日志/诊断用，[NO_UPDATE] 与
 *   [UPDATE_AVAILABLE] 属于检查结果状态，由调用方另行表达，不属于失败分类）；
 * - label 为用户可读中文原因（UI 直接展示，无需再翻译）；
 * - UI 可以简化显示，但内部日志必须保留准确原因（每通道失败已由
 *   [logNetworkFailure] 记录；最终失败在此分类后随 errorKind 上报）。
 */
enum class UpdateCheckFailureKind {
    DNS_FAILURE,
    CONNECT_TIMEOUT,
    READ_TIMEOUT,
    CONNECTION_RESET,
    TLS_FAILURE,
    HTTP_ERROR,
    PARSE_ERROR,
    UNKNOWN,
}

data class UpdateCheckFailure(
    val kind: UpdateCheckFailureKind,
    /** 用户可读中文原因（不带「查询失败」前缀——由 UI 拼装）。 */
    val label: String,
)

object UpdateCheckFailures {
    /**
     * 沿异常链（含 Ktor/序列化包装层）逐层定位清单请求失败的真实层：
     * DNS / 连接超时 / 读取超时 / 链路重置 / TLS / HTTP 状态 / 清单解析。
     */
    fun classify(e: Throwable): UpdateCheckFailure {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 6) {
            kindFor(t)?.let { return UpdateCheckFailure(it, UpdateErrorTexts.sanitize(labelFor(t, it))) }
            t = t.cause
            depth++
        }
        return UpdateCheckFailure(
            UpdateCheckFailureKind.UNKNOWN,
            // v2.1.54：出口统一脱敏（兜底分支同样不得携带地址）
            UpdateErrorTexts.sanitize("网络异常（${e.javaClass.simpleName}）"),
        )
    }

    private fun kindFor(t: Throwable): UpdateCheckFailureKind? =
        when {
            t is UnknownHostException -> UpdateCheckFailureKind.DNS_FAILURE
            t is SSLException -> UpdateCheckFailureKind.TLS_FAILURE
            // Ktor 请求级超时（含响应读取超时）——与下载层不同，清单检查有整体超时
            t is HttpRequestTimeoutException -> UpdateCheckFailureKind.READ_TIMEOUT
            t is SocketTimeoutException ->
                when {
                    t.message.orEmpty().contains("connect", ignoreCase = true) ->
                        UpdateCheckFailureKind.CONNECT_TIMEOUT
                    else -> UpdateCheckFailureKind.READ_TIMEOUT
                }
            t is ConnectException || t is NoRouteToHostException ->
                UpdateCheckFailureKind.CONNECT_TIMEOUT
            t is SocketException -> UpdateCheckFailureKind.CONNECTION_RESET
            t is ResponseException -> UpdateCheckFailureKind.HTTP_ERROR
            t is DownloadHttpStatusException -> UpdateCheckFailureKind.HTTP_ERROR
            t is SerializationException || t is IllegalArgumentException ->
                UpdateCheckFailureKind.PARSE_ERROR
            else -> null
        }

    private fun labelFor(t: Throwable, kind: UpdateCheckFailureKind): String =
        when (kind) {
            UpdateCheckFailureKind.DNS_FAILURE -> "DNS 解析失败（当前网络无法解析更新源域名）"
            UpdateCheckFailureKind.CONNECT_TIMEOUT -> "连接超时（更新源连接建立过慢）"
            UpdateCheckFailureKind.READ_TIMEOUT -> "响应超时（更新源响应过慢）"
            UpdateCheckFailureKind.CONNECTION_RESET -> "连接被重置（网络链路中断）"
            UpdateCheckFailureKind.TLS_FAILURE -> "TLS 安全连接失败"
            UpdateCheckFailureKind.HTTP_ERROR ->
                when (t) {
                    is ResponseException -> "HTTP ${t.response.status.value}（更新源返回异常状态）"
                    is DownloadHttpStatusException -> "HTTP ${t.code}（更新源返回异常状态）"
                    else -> "HTTP 异常（更新源返回异常状态）"
                }
            UpdateCheckFailureKind.PARSE_ERROR -> "清单解析失败（更新源返回了无法识别的内容）"
            UpdateCheckFailureKind.UNKNOWN -> "网络异常（${t.javaClass.simpleName}）"
        }
}
