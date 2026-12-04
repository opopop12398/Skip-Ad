package li.gkd.app.network

import java.io.File
import java.net.SocketException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * v2.1.5 多源并行竞速引擎测试（用户指令「点击下载就开始下载，不要在那切通道
 * 判断速度……5-10秒下载完成」）。
 *
 * 引擎契约（UpdateDownloader v2.1.5 注释）：
 *   · 探测竞速：全部线路并发 bytes=0-0，5s 预算内应答 206+总长的进池；
 *   · 探测失败/超时/总长不符的线路淘汰（黑洞线路零等待出局）；
 *   · 段级工作队列：段数只由总长决定（位图跨会话稳定）；每源 4 工人抢段；
 *   · 段失败回队尾转投其他源；死源工人连续 2 败退场；
 *   · 全部线路不支持 Range/全超时 → 回退顺序单流（v8.1.x 语义）；
 *   · 完整性闸（SHA-256 + 大小）全过后原子落位。
 */
class UpdateDownloaderMultiSourceTest {
    private class RangedScript(
        val bytes: ByteArray,
        val etag: String? = "\"etag-m\"",
        val probeRangeSupport: Boolean = true,
        val probeTotalOverride: Long? = null,
        val failAfterChunks: Map<String, Int> = emptyMap(),
        val failEx: Exception? = null,
        val probeConnectError: Exception? = null,
    )

    private class RangedFakeSource(scripts: Map<String, RangedScript>) : DownloadSource {
        val probes = mutableListOf<String>()
        val segmentRequests = mutableListOf<Triple<String, Long, Long>>()
        val openGets = mutableListOf<Pair<String, Long>>()
        private val scriptOf = scripts

        private fun streamer(
            data: ByteArray,
            s: RangedScript,
            label: String,
        ): suspend ((ByteArray, Int) -> Unit) -> Unit =
            { onChunk ->
                var idx = 0
                var i = 0
                while (i < data.size) {
                    s.failAfterChunks[label]?.let { n -> if (idx == n) throw s.failEx ?: SocketException("seg reset") }
                    val chunk = minOf(16 * 1024, data.size - i)
                    onChunk(data.copyOfRange(i, i + chunk), chunk)
                    i += chunk
                    idx++
                }
            }

        override suspend fun <R> get(
            url: String,
            rangeFrom: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            openGets += url to rangeFrom
            val s = scriptOf[url] ?: throw java.net.UnknownHostException(url)
            val resume = rangeFrom > 0
            val from = if (resume) rangeFrom else 0L
            val total = s.bytes.size.toLong()
            val meta =
                DownloadMeta(
                    code = if (resume) 206 else 200,
                    etag = s.etag,
                    contentLength = total - from,
                    rangeTotal = if (resume) total else null,
                )
            return use(meta, ChunkStream(streamer(s.bytes.copyOfRange(from.toInt(), s.bytes.size), s, "get:$url:$from")))
        }

        override suspend fun <R> getRange(
            url: String,
            from: Long,
            to: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            val s = scriptOf[url] ?: throw java.net.UnknownHostException(url)
            if (from == 0L && to == 0L) {
                probes += url
                s.probeConnectError?.let { throw it }
                if (!s.probeRangeSupport) {
                    return use(DownloadMeta(200, s.etag, s.bytes.size.toLong(), null), ChunkStream { _ -> })
                }
                val total = s.probeTotalOverride ?: s.bytes.size.toLong()
                return use(DownloadMeta(206, s.etag, 0, total), ChunkStream { _ -> })
            }
            val label = "$from-$to"
            segmentRequests += Triple(url, from, to)
            val slice = s.bytes.copyOfRange(from.toInt(), to.toInt() + 1)
            return use(
                DownloadMeta(206, s.etag, slice.size.toLong(), s.bytes.size.toLong()),
                ChunkStream(streamer(slice, s, label)),
            )
        }
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tempDir(): File =
        File.createTempFile("dlmstest", "").let {
            it.delete()
            it.mkdirs()
            it
        }

    private fun download(
        source: RangedFakeSource,
        urls: List<String>,
        bytes: ByteArray,
        target: File,
    ): File =
        runBlocking {
            UpdateDownloader.download(
                source = source,
                urls = urls,
                target = target,
                fingerprint = "test:${sha(bytes)}",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        }

    /* ───────── 段规划纯函数（确定性 = 位图跨会话稳定的根）───────── */

    @Test
    fun multiSourceSegmentCountIsDeterministicByTotalOnly() {
        // 段数只由总长决定（与会话池大小无关）——位图跨会话稳定
        assertEquals(1, UpdateDownloader.multiSourceSegmentCountOf(0))
        assertEquals(1, UpdateDownloader.multiSourceSegmentCountOf(100_000))
        val apkSize = 3_657_147L // v2.1.4 实测 APK 大小量级
        assertEquals(
            UpdateDownloader.multiSourceSegmentCountOf(apkSize),
            UpdateDownloader.multiSourceSegmentCountOf(apkSize),
        )
        assertTrue(UpdateDownloader.multiSourceSegmentCountOf(apkSize) in 2..12, "APK 级文件 2-12 段")
        assertEquals(12, UpdateDownloader.multiSourceSegmentCountOf(8L * 1024 * 1024), "8MB → 12 段（上限）")
        // 边界完备性
        for (total in listOf(300 * 1024L, apkSize, 8L * 1024 * 1024)) {
            val n = UpdateDownloader.multiSourceSegmentCountOf(total)
            val bounds = UpdateDownloader.segmentBounds(total, n)
            assertEquals(n, bounds.size)
            var expect = 0L
            bounds.forEach { ab ->
                assertEquals(expect, ab[0])
                expect = ab[1] + 1
            }
            assertEquals(total, expect)
        }
    }

    /* ───────── 多源竞速完成 ───────── */

    @Test
    fun multiSourceRacesProbesAndDistributesSegments() {
        val bytes = ByteArray(900 * 1024) { (it % 251).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://a.fast/apk" to RangedScript(bytes = bytes),
                    "https://b.fast/apk" to RangedScript(bytes = bytes),
                ),
            )
        val result = download(source, listOf("https://a.fast/apk", "https://b.fast/apk"), bytes, target)
        assertEquals(2, source.probes.size, "全部线路都应被探测")
        assertEquals(2, source.probes.toSet().size)
        val hosts = source.segmentRequests.map { it.first }.toSet()
        assertTrue(hosts.size >= 1, "至少一条线路实际干活")
        assertEquals(bytes.size.toLong(), result.length())
        assertEquals(sha(bytes), sha(result.readBytes()))
    }

    @Test
    fun deadFirstSourceIsDroppedWithoutBlocking() {
        // 首位线路探测即挂（黑洞）→ 竞速淘汰，二号线路完成全部段——零等待换道
        val bytes = ByteArray(600 * 1024) { (it % 199).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://dead.first/apk" to RangedScript(bytes = bytes, probeConnectError = SocketException("blackhole")),
                    "https://alive.second/apk" to RangedScript(bytes = bytes),
                ),
            )
        val result = download(source, listOf("https://dead.first/apk", "https://alive.second/apk"), bytes, target)
        assertTrue(source.segmentRequests.all { it.first == "https://alive.second/apk" }, "死线零段")
        assertEquals(sha(bytes), sha(result.readBytes()))
    }

    @Test
    fun failedSegmentsFallOverToOtherSource() {
        // 一号线路段内必断（failAfterChunks 0 = 第一块后抛）→ 段回队转投二号线路
        val bytes = ByteArray(600 * 1024) { (it % 173).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val flaky =
            RangedScript(
                bytes = bytes,
                failAfterChunks = buildMap {
                    // 全部段标签第一块后断——一号线路系统性不可用
                    val n = UpdateDownloader.multiSourceSegmentCountOf(bytes.size.toLong())
                    val bounds = UpdateDownloader.segmentBounds(bytes.size.toLong(), n)
                    bounds.forEach { put("${it[0]}-${it[1]}", 0) }
                },
                failEx = SocketException("flaky reset"),
            )
        val source =
            RangedFakeSource(
                mapOf(
                    "https://flaky.one/apk" to flaky,
                    "https://steady.two/apk" to RangedScript(bytes = bytes),
                ),
            )
        val result = download(source, listOf("https://flaky.one/apk", "https://steady.two/apk"), bytes, target)
        assertEquals(sha(bytes), sha(result.readBytes()), "段最终全部经二号线路完成")
        assertTrue(source.segmentRequests.any { it.first == "https://steady.two/apk" })
    }

    @Test
    fun allSourcesRejectRangeFallsBackToSingleStream() {
        // 全部线路不支持有界 Range → 顺序单流兜底（v8.1.x 语义零变化）
        val bytes = ByteArray(400 * 1024) { (it % 127).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://plain.one/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                    "https://plain.two/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                ),
            )
        val result = download(source, listOf("https://plain.one/apk", "https://plain.two/apk"), bytes, target)
        assertTrue(source.segmentRequests.isEmpty(), "无 Range → 不走分段")
        assertTrue(source.openGets.isNotEmpty(), "回退单流路径实际下载")
        assertEquals(sha(bytes), sha(result.readBytes()))
    }

    @Test
    fun singleUrlParallelStillWorks() {
        // 单 URL（池=1）多源会话照常：队列 + 工人退化形态
        val bytes = ByteArray(700 * 1024) { (it % 211).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(mapOf("https://solo.only/apk" to RangedScript(bytes = bytes)))
        val result = download(source, listOf("https://solo.only/apk"), bytes, target)
        assertEquals(sha(bytes), sha(result.readBytes()))
        assertTrue(source.segmentRequests.isNotEmpty())
    }
}
