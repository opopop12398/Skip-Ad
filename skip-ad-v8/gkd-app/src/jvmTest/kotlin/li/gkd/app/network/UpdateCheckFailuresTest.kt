package li.gkd.app.network

import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * v8.1.2 更新检查失败分类测试（v8.0.7「Connection reset 只显示查询失败」事故复盘）。
 *
 * 矩阵覆盖（任务 16：Connection reset / DNS failure / timeout / JSON parse failure）：
 * - DNS_FAILURE：UnknownHostException（含 Ktor 包装层）
 * - CONNECT_TIMEOUT vs READ_TIMEOUT：连接超时与响应超时分开
 * - CONNECTION_RESET：SocketException（Connection reset by peer）
 * - TLS_FAILURE / HTTP_ERROR / PARSE_ERROR
 * - 包装层透传：Ktor HttpRequestTimeoutException / ResponseException / 序列化失败
 * - UNKNOWN：未识别异常保留类名（不吞细节）
 */
class UpdateCheckFailuresTest {
    @Test
    fun dnsFailure() {
        val c = UpdateCheckFailures.classify(UnknownHostException("cdn.jsdelivr.net"))
        assertEquals(UpdateCheckFailureKind.DNS_FAILURE, c.kind)
        assertTrue(c.label.contains("DNS 解析失败"))
    }

    @Test
    fun connectTimeout() {
        val c = UpdateCheckFailures.classify(SocketTimeoutException("connect timed out"))
        assertEquals(UpdateCheckFailureKind.CONNECT_TIMEOUT, c.kind)
        assertTrue(c.label.contains("连接超时"))
    }

    @Test
    fun readTimeout() {
        val c = UpdateCheckFailures.classify(SocketTimeoutException("Read timed out"))
        assertEquals(UpdateCheckFailureKind.READ_TIMEOUT, c.kind)
        assertTrue(c.label.contains("响应超时"))
    }

    @Test
    fun ktorRequestTimeoutIsReadTimeout() {
        // Ktor 请求级超时（响应读取窗口）——归 READ_TIMEOUT，不与建连超时混淆
        val c = UpdateCheckFailures.classify(
            HttpRequestTimeoutException("https://example.com/latest.json", 15_000L, null),
        )
        assertEquals(UpdateCheckFailureKind.READ_TIMEOUT, c.kind)
    }

    @Test
    fun connectionReset() {
        // v8.0.7 事故同型：链路被 RST（SNI 阻断/中间设备重置）
        val c = UpdateCheckFailures.classify(SocketException("Connection reset by peer"))
        assertEquals(UpdateCheckFailureKind.CONNECTION_RESET, c.kind)
        assertTrue(c.label.contains("连接被重置"))
    }

    @Test
    fun connectionUnavailable() {
        assertEquals(
            UpdateCheckFailureKind.CONNECT_TIMEOUT,
            UpdateCheckFailures.classify(ConnectException("Connection refused")).kind,
        )
        assertEquals(
            UpdateCheckFailureKind.CONNECT_TIMEOUT,
            UpdateCheckFailures.classify(NoRouteToHostException("No route to host")).kind,
        )
    }

    @Test
    fun tlsFailure() {
        val c = UpdateCheckFailures.classify(SSLException("certificate handshake failed"))
        assertEquals(UpdateCheckFailureKind.TLS_FAILURE, c.kind)
    }

    @Test
    fun httpError() {
        // 清单请求层 expectSuccess=true 的 HTTP 4xx/5xx 走 ResponseException（需活跃
        // 响应对象，集成路径覆盖）；本测试验证同型状态码分类：DownloadHttpStatusException
        val c = UpdateCheckFailures.classify(DownloadHttpStatusException(503))
        assertEquals(UpdateCheckFailureKind.HTTP_ERROR, c.kind)
        assertTrue(c.label.contains("HTTP 503"))
        assertEquals(
            UpdateCheckFailureKind.HTTP_ERROR,
            UpdateCheckFailures.classify(DownloadHttpStatusException(404)).kind,
        )
    }

    @Test
    fun parseError() {
        // JSON 结构损坏 / 字段校验失败（validated 的 require/IllegalArgumentException）
        assertEquals(
            UpdateCheckFailureKind.PARSE_ERROR,
            UpdateCheckFailures.classify(
                kotlinx.serialization.SerializationException("Unexpected JSON token"),
            ).kind,
        )
        assertEquals(
            UpdateCheckFailureKind.PARSE_ERROR,
            UpdateCheckFailures.classify(IllegalArgumentException("invalid versionCode: 0")).kind,
        )
    }

    @Test
    fun wrappedCauseIsUnwrapped() {
        // Ktor/引擎包装层：真实原因藏在 cause 链中——沿链定位，不误报 UNKNOWN
        val wrapped = IOException("request failed", UnknownHostException("cdn.jsdelivr.net"))
        assertEquals(
            UpdateCheckFailureKind.DNS_FAILURE,
            UpdateCheckFailures.classify(wrapped).kind,
        )
    }

    @Test
    fun unknownKeepsClassName() {
        val c = UpdateCheckFailures.classify(IOException("weird disk state"))
        assertEquals(UpdateCheckFailureKind.UNKNOWN, c.kind)
        assertTrue(c.label.contains("IOException"))
    }
}
