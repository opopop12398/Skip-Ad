package li.gkd.app.network

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * v2.1.54 更新链错误文案脱敏契约（用户可见的更新类错误文本不得携带地址）。
 */
class UpdateErrorTextsTest {
    @Test
    fun urlsAreHidden() {
        assertEquals(
            "连接失败（〔链接已隐藏〕）",
            UpdateErrorTexts.sanitize("连接失败（https://gh-proxy.com/https://github.com/x/apk?a=1）"),
        )
    }

    @Test
    fun hostnamesWithOrWithoutPortAreHidden() {
        assertEquals("无法连接 〔地址已隐藏〕", UpdateErrorTexts.sanitize("无法连接 gitee.com"))
        assertEquals("无法连接 〔地址已隐藏〕", UpdateErrorTexts.sanitize("无法连接 www.example.com:2053"))
        // 路径里的文件名（x.apk）形似主机名，一并隐藏——宁可多隐藏
        assertEquals("无法连接 〔地址已隐藏〕/path/〔地址已隐藏〕", UpdateErrorTexts.sanitize("无法连接 cdn.jsdelivr.net/path/x.apk"))
    }

    @Test
    fun ipv4AddressesAreHidden() {
        assertEquals("拒绝 〔地址已隐藏〕", UpdateErrorTexts.sanitize("拒绝 20.6.7.17"))
        assertEquals("拒绝 〔地址已隐藏〕", UpdateErrorTexts.sanitize("拒绝 1.2.3.4:443"))
    }

    @Test
    fun versionsHashesAndPlainCopyAreUntouched() {
        assertEquals("已是最新版本 2.1.54", UpdateErrorTexts.sanitize("已是最新版本 2.1.54"))
        assertEquals("SHA-256 校验失败（期望 ba1fdaf1ba06…）", UpdateErrorTexts.sanitize("SHA-256 校验失败（期望 ba1fdaf1ba06…）"))
        assertEquals("下载源返回异常（HTTP 503）", UpdateErrorTexts.sanitize("下载源返回异常（HTTP 503）"))
        assertEquals("网络异常（SocketException）", UpdateErrorTexts.sanitize("网络异常（SocketException）"))
        assertEquals("下载速度不理想（10s 仅 20KB，已自动切换更优线路）", UpdateErrorTexts.sanitize("下载速度不理想（10s 仅 20KB，已自动切换更优线路）"))
    }

    @Test
    fun classifierOutputNeverCarriesAddresses() {
        val raw = java.io.IOException("Failed to connect to https://mirror.example.net/apk")
        // 未识别的 IOException 走兜底分支：只给类名，绝不回显消息
        val label = DownloadFailures.classify(java.io.IOException("wrapped", raw))
        assertEquals("网络异常（IOException）", label)
        // 自有异常的消息原样透出时同样脱敏
        val passthrough = DownloadFailures.classify(DownloadSlowException(10_000L, 1L, "切换 https://slow.example.org/apk 失败"))
        assertEquals("切换 〔链接已隐藏〕 失败", passthrough)
        assertEquals("", UpdateErrorTexts.sanitize(null))
        assertEquals("", UpdateErrorTexts.sanitize(""))
    }
}

/**
 * v2.1.54 多源并行池慢线让段契约。
 *
 *   · 连得上但长期低速（10s 窗口均值 < 16KB/s，且高于停滞闸不触发停滞）
 *     的线路，在池内还有其他线路时整源退场：在途段回队、由健康线路接手，
 *     下载完成且字节正确；
 *   · 退场事件可见（download_route_slow_evicted + 换道进度事件）；
 *   · 末路豁免：池内只剩一条线路（单源池 / 两慢源先到者退场后）永不因慢退场，
 *     慢而完成。
 */
class UpdateDownloaderSlowLaneTest {
    private class Clock(var now: Long = 100_000L) {
        fun tick(ms: Long) {
            now += ms
        }
    }

    private class Script(
        val bytes: ByteArray,
        /** 每个 16KB 块推进的假时钟毫秒——1500ms/块 ≈ 10.7KB/s（高于停滞闸 ≈4.3KB/s，低于慢线下限 16KB/s）。 */
        val chunkDelayMs: Long = 0,
    )

    private inner class FakeSource(scripts: Map<String, Script>) : DownloadSource {
        private val scriptOf = scripts
        val segmentRequests = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Long>>()

        private fun streamer(data: ByteArray, s: Script): suspend ((ByteArray, Int) -> Unit) -> Unit =
            { onChunk ->
                var i = 0
                while (i < data.size) {
                    val chunk = minOf(16 * 1024, data.size - i)
                    onChunk(data.copyOfRange(i, i + chunk), chunk)
                    i += chunk
                    if (s.chunkDelayMs > 0) clock.tick(s.chunkDelayMs)
                }
            }

        override suspend fun <R> get(
            url: String,
            rangeFrom: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            val s = scriptOf[url] ?: throw java.net.UnknownHostException(url)
            val total = s.bytes.size.toLong()
            return use(
                DownloadMeta(200, "\"e-$url\"", total, null),
                ChunkStream(streamer(s.bytes, s)),
            )
        }

        override suspend fun <R> getRange(
            url: String,
            from: Long,
            to: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            val s = scriptOf[url] ?: throw java.net.UnknownHostException(url)
            val total = s.bytes.size.toLong()
            if (from == 0L && to == 0L) return use(DownloadMeta(206, "\"e-$url\"", 0, total), ChunkStream { _ -> })
            segmentRequests += url to from
            val slice = s.bytes.copyOfRange(from.toInt(), to.toInt() + 1)
            return use(DownloadMeta(206, "\"e-$url\"", slice.size.toLong(), total), ChunkStream(streamer(slice, s)))
        }
    }

    private val clock = Clock()
    private val savedWorkerBackoff = UpdateDownloader.workerFailureBackoffMs
    private val savedSessionBackoff = UpdateDownloader.sessionRetryBackoffMs

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tempDir(): File =
        File.createTempFile("dlslowtest", "").let {
            it.delete()
            it.mkdirs()
            it
        }

    private data class Run(val file: File, val events: List<String>, val switching: List<String>)

    private fun run(source: FakeSource, urls: List<String>, bytes: ByteArray): Run {
        UpdateDownloader.workerFailureBackoffMs = 0L
        UpdateDownloader.sessionRetryBackoffMs = 5L
        try {
            val events = java.util.concurrent.CopyOnWriteArrayList<String>()
            val switching = java.util.concurrent.CopyOnWriteArrayList<String>()
            val target = File(tempDir(), "app.apk")
            val file =
                runBlocking {
                    UpdateDownloader.download(
                        source = source,
                        urls = urls,
                        target = target,
                        fingerprint = "test:${sha(bytes)}",
                        expectedSha256 = sha(bytes),
                        expectedSize = bytes.size.toLong(),
                        progress = { p -> if (p.switchingTo != null) switching += "${p.switchingFrom}->${p.switchingTo}" },
                        logFailure = { _, _ -> },
                        clock = { clock.now },
                        logEvent = { events += it },
                        parallel = true,
                    )
                }
            return Run(file, events.toList(), switching.toList())
        } finally {
            UpdateDownloader.workerFailureBackoffMs = savedWorkerBackoff
            UpdateDownloader.sessionRetryBackoffMs = savedSessionBackoff
        }
    }

    @Test
    fun slowLaneThresholdsMatchSpec() {
        assertEquals(10_000L, UpdateDownloader.MULTI_SLOW_WINDOW_MS)
        assertEquals(16L, UpdateDownloader.MULTI_SLOW_FLOOR_KBPS)
        assertEquals(163_840L, UpdateDownloader.MULTI_SLOW_MIN_BYTES)
    }

    @Test
    fun slowSourceIsEvictedAndFastSourceFinishes() {
        val bytes = ByteArray(3 * 1024 * 1024) { (it % 233).toByte() }
        val fast = "https://fast.test/apk"
        val slow = "https://slow.test/apk"
        val source =
            FakeSource(
                mapOf(
                    fast to Script(bytes),
                    slow to Script(bytes, chunkDelayMs = 1_500L),
                ),
            )
        val run = run(source, listOf(slow, fast), bytes)
        assertEquals(bytes.size.toLong(), run.file.length())
        assertEquals(sha(bytes), sha(run.file.readBytes()))
        assertTrue(run.events.any { it.startsWith("download_route_slow_evicted: slow.test") }, run.events.toString())
        assertEquals(1, run.switching.count { it == "slow.test->更快线路" }, run.switching.toString())
        // 快线没有被误伤：慢线退场事件只有一条，且不存在快线退场
        assertTrue(run.events.none { it.contains("fast.test") && it.contains("evicted") }, run.events.toString())
        // 多源会话路径完成（而非落到单流兜底）
        assertTrue(run.events.any { it.startsWith("download_route_completed") && it.contains("源并行") }, run.events.toString())
        assertTrue(run.events.none { it.startsWith("download_parallel_fallback") }, run.events.toString())
    }

    @Test
    fun singleSlowSourceIsNeverEvicted() {
        val bytes = ByteArray(600 * 1024) { (it % 97).toByte() }
        val slow = "https://only.slow/apk"
        val source = FakeSource(mapOf(slow to Script(bytes, chunkDelayMs = 1_500L)))
        val run = run(source, listOf(slow), bytes)
        assertEquals(sha(bytes), sha(run.file.readBytes()))
        assertTrue(run.events.none { it.contains("slow_evicted") }, run.events.toString())
    }

    @Test
    fun twoSlowSourcesKeepTheSurvivor() {
        // 两条都慢：先判定者退场，后者成为最后一条线路豁免——仍能完成
        val bytes = ByteArray(900 * 1024) { (it % 131).toByte() }
        val a = "https://a.slow/apk"
        val b = "https://b.slow/apk"
        val source =
            FakeSource(
                mapOf(
                    a to Script(bytes, chunkDelayMs = 1_500L),
                    b to Script(bytes, chunkDelayMs = 1_500L),
                ),
            )
        val run = run(source, listOf(a, b), bytes)
        assertEquals(sha(bytes), sha(run.file.readBytes()))
        // 至少一条线路活着把活干完——绝不允许双双退场导致会话失败；
        // 换道文案只发一次（兄弟工人静默让段）
        assertEquals(1, run.switching.count { it.endsWith("->更快线路") }, run.switching.toString())
    }

    @Test
    fun healthySourcesAreNotEvicted() {
        val bytes = ByteArray(2 * 1024 * 1024) { (it % 61).toByte() }
        val a = "https://a.fast/apk"
        val b = "https://b.fast/apk"
        val source = FakeSource(mapOf(a to Script(bytes), b to Script(bytes)))
        val run = run(source, listOf(a, b), bytes)
        assertEquals(sha(bytes), sha(run.file.readBytes()))
        assertTrue(run.events.none { it.contains("slow_evicted") }, run.events.toString())
        assertTrue(run.switching.isEmpty(), run.switching.toString())
    }
}
