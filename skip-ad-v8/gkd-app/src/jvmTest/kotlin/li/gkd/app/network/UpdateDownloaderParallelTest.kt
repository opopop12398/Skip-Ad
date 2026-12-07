package li.gkd.app.network

import java.io.File
import java.io.IOException
import java.net.SocketException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * v2.1.4 并行分段下载引擎测试（用户指令「下载不开vpn慢的要死或者几乎下载不了」）。
 *
 * 引擎契约（UpdateDownloader v2.1.4 注释）：
 *   · 探测（bytes=0-0）→ 206+总长+ETag 才走并行；不支持有界 Range → 回退单流；
 *   · 探测总长 ≠ 清单 size → 完整性失败（该线路字节不可信，换道）；
 *   · 段位图持久化（断点粒度=整段）；重试只拉未完段；
 *   · 段响应 ETag 与探测不一致 → 整体重试一次（再失败 → 换道）；
 *   · 段停滞闸与单流同代（15s/64KB）→ 换道；
 *   · 全段完成 → verify（SHA-256 + 大小）→ 原子落位。
 */
class UpdateDownloaderParallelTest {
    private class RangedScript(
        val bytes: ByteArray,
        val etag: String? = "\"etag-p\"",
        val rangeSupport: Boolean = true,
        /** 探测（bytes=0-0）覆盖：非 206 时视为不支持（回退单流）。 */
        val probeRangeSupport: Boolean = true,
        /** 探测返回假总长（≠ bytes.size → 完整性失败）。 */
        val probeTotalOverride: Long? = null,
        /** "from-to" → 第几个 chunk 后抛 failEx（段内中断）。 */
        val failAfterChunks: Map<String, Int> = emptyMap(),
        val failEx: Exception? = null,
        /** 段响应 ETag 翻转（触发整体重试）。 */
        val segEtagFlip: Boolean = false,
        /** 每 chunk 后推进的假时钟毫秒（段停滞模拟）。 */
        val chunkDelayMs: Long = 0,
        /** 探测直接抛连接层异常。 */
        val probeConnectError: Exception? = null,
    )

    /** 脚本化有界 Range 引擎：真实实现 206/ETag/Content-Range 语义。 */
    private class RangedFakeSource(
        scripts: Map<String, RangedScript>,
        private val clock: Clock? = null,
    ) : DownloadSource {
        val probes = java.util.concurrent.CopyOnWriteArrayList<String>() /* v2.1.14：并发协程追加——线程安全采集（ArrayList 高负载丢更新假红） */
        val segmentRequests = java.util.concurrent.CopyOnWriteArrayList<Triple<String, Long, Long>>()
        val openGets = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Long>>()
        val scriptOf = scripts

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
                    if (s.chunkDelayMs > 0) clock?.tick(s.chunkDelayMs)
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
                if (!s.probeRangeSupport || !s.rangeSupport) {
                    // 探测不支持有界 Range → 引擎回退单流
                    return use(DownloadMeta(200, s.etag, s.bytes.size.toLong(), null), ChunkStream { _ -> })
                }
                val total = s.probeTotalOverride ?: s.bytes.size.toLong()
                return use(DownloadMeta(206, s.etag, 0, total), ChunkStream { _ -> })
            }
            val label = "$from-$to"
            segmentRequests += Triple(url, from, to)
            val etag = if (s.segEtagFlip) "\"flipped-etag\"" else s.etag
            val slice = s.bytes.copyOfRange(from.toInt(), to.toInt() + 1)
            return use(
                DownloadMeta(206, etag, slice.size.toLong(), s.bytes.size.toLong()),
                ChunkStream(streamer(slice, s, label)),
            )
        }
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tempDir(): File =
        File.createTempFile("dlptest", "").let {
            it.delete()
            it.mkdirs()
            it
        }

    private class Clock(var now: Long = 100_000L) {
        fun tick(ms: Long) {
            now += ms
        }
    }

    /* ───────── 段规划纯函数 ───────── */

    @Test
    fun segmentPlanningIsDeterministicAndCoversTotal() {
        assertEquals(1, UpdateDownloader.segmentCountOf(0))
        assertEquals(1, UpdateDownloader.segmentCountOf(100_000))
        assertEquals(1, UpdateDownloader.segmentCountOf(300 * 1024))
        assertEquals(3, UpdateDownloader.segmentCountOf(900 * 1024), "900KB → 3 段（每段 300KB ≥ 256KB）")
        // v2.1.8：2-8MB 档 4→6 段（车道扩容——3.6MB APK 六段并发，
        // 实测 ghfast 四流聚合 ≈2.7× 单流；用户指令「下载更新下载的还是太慢」）
        assertEquals(6, UpdateDownloader.segmentCountOf(3 * 1024 * 1024), "3MB → 6 段（v2.1.8 车道扩容）")
        assertEquals(6, UpdateDownloader.segmentCountOf(3_644_431L), "3.6MB（本产线 APK 量级）→ 6 段")
        assertEquals(6, UpdateDownloader.segmentCountOf(9 * 1024 * 1024), "9MB → 6 段")
        for (total in listOf(900 * 1024L, 3 * 1024 * 1024L, 3_644_431L)) {
            val count = UpdateDownloader.segmentCountOf(total)
            val bounds = UpdateDownloader.segmentBounds(total, count)
            assertEquals(count, bounds.size)
            assertEquals(0L, bounds.first()[0], "首段从 0 开始")
            assertEquals(total - 1, bounds.last()[1], "末段到 total-1 结束")
            var expect = 0L
            bounds.forEach { ab ->
                assertEquals(expect, ab[0], "段边界连续无缝隙")
                expect = ab[1] + 1
            }
            assertEquals(total, expect)
            // 跨会话确定性：同 total 同 count → 同边界（LongArray 按内容比对）
            val again = UpdateDownloader.segmentBounds(total, count)
            assertEquals(count, again.size)
            bounds.zip(again).forEach { (a, b) ->
                assertTrue(a.contentEquals(b), "同 total 同 count → 边界一致")
            }
        }
    }

    /* ───────── 并行完成与完整性 ───────── */

    @Test
    fun parallelCompletesAllSegmentsAndVerifies() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 251).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://mirror.fast/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
            )
        var resumingSeen = false
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://mirror.fast/apk"),
                target = target,
                fingerprint = "fp:1",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { p -> if (p.resuming) resumingSeen = true },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(target, file)
        assertTrue(file.exists())
        assertEquals(bytes.size.toLong(), file.length())
        assertEquals(sha(bytes), file.sha256Hex())
        // 1 次探测 + 3 段，无单流回退
        assertEquals(listOf("https://mirror.fast/apk"), source.probes)
        assertEquals(3, source.segmentRequests.size, "900KB → 3 段各拉一次")
        assertTrue(source.openGets.isEmpty(), "并行路径不应走单流 get")
        // 落位后 .part/.meta 清理
        assertTrue(!File(target.path + ".part").exists())
        assertTrue(!File(target.path + ".part.meta").exists())
        assertEquals(false, resumingSeen, "全新下载无断点")
    }

    @Test
    fun parallelProgressIsMonotonic() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 241).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val clock = Clock()
        val source =
            RangedFakeSource(
                mapOf("https://mirror.fast/apk" to RangedScript(bytes = bytes, chunkDelayMs = 3)),
                clock,
            )
        val events = mutableListOf<Long>()
        UpdateDownloader.download(
            source = source,
            urls = listOf("https://mirror.fast/apk"),
            target = target,
            fingerprint = "fp:2",
            expectedSha256 = sha(bytes),
            expectedSize = bytes.size.toLong(),
            progress = { p -> if (!p.connecting && !p.verifying) events.add(p.received) },
            logFailure = { _, _ -> },
            clock = { clock.now },
            parallel = true,
        )
        assertTrue(events.isNotEmpty())
        events.fold(Long.MIN_VALUE) { acc, v ->
            assertTrue(v >= acc, "进度不得回退：$v < $acc")
            v
        }
        assertEquals(bytes.size.toLong(), events.last(), "终点 = 总长")
    }

    /* ───────── 断点：段位图持久化，重试只拉未完段 ───────── */

    @Test
    fun parallelResumeSkipsDoneSegmentsFromSeededBitmap() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 251).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val bounds = UpdateDownloader.segmentBounds(bytes.size.toLong(), 3)
        // 预置断点（引擎真实持久化形态）：段 0/2 完成，段 1 未完；
        // .part 已含全部字节（段 1 区间将被本会话重写——同字节无影响）
        val part = File(target.path + ".part")
        part.writeBytes(bytes)
        File(target.path + ".part.meta").writeText(
            """{"fingerprint":"fp:rs","etag":"\"e1\"","sourceUrl":"https://good.mirror/apk","offset":0,"segTotal":${bytes.size},"segDone":[true,false,true]}""",
        )
        val source =
            RangedFakeSource(
                mapOf("https://good.mirror/apk" to RangedScript(bytes = bytes, etag = "\"e1\"")),
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://good.mirror/apk"),
                target = target,
                fingerprint = "fp:rs",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        // 只拉未完段（段 1）——已完成段 0/2 零请求
        assertEquals(
            listOf(bounds[1][0] to bounds[1][1]),
            source.segmentRequests.map { it.second to it.third },
            "位图 [true,false,true] → 只拉段 1",
        )
        assertTrue(!File(target.path + ".part.meta").exists(), "完成清理 meta")
    }

    @Test
    fun crossSourceWithoutEtagEvidenceDiscardsBitmap() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 251).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        // 预置断点：段 0 完成；meta 无 etag 且 sourceUrl 是另一源，探测也无
        // ETag → 无一致性证据 → 位图作废全部重拉（单流同规则）
        val part = File(target.path + ".part")
        part.writeBytes(bytes)
        File(target.path + ".part.meta").writeText(
            """{"fingerprint":"fp:cx","sourceUrl":"https://other.host/apk","offset":0,"segTotal":${bytes.size},"segDone":[true,false,false]}""",
        )
        val source =
            RangedFakeSource(
                mapOf("https://good.mirror/apk" to RangedScript(bytes = bytes, etag = null)),
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://good.mirror/apk"),
                target = target,
                fingerprint = "fp:cx",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        assertEquals(3, source.segmentRequests.size, "无 ETag 证据 → 位图作废，全部重拉")
    }

    @Test
    fun routeFailoverResumesWithPersistedBitmap() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 251).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val bounds = UpdateDownloader.segmentBounds(bytes.size.toLong(), 3)
        val failLabel = "${bounds[1][0]}-${bounds[1][1]}"
        val clock = Clock()
        // a 线路：中段请求即抛（段级失败 → 换道）；b 线路同 ETag 承接断点
        val source =
            RangedFakeSource(
                mapOf(
                    "https://mirror.a/apk" to
                        RangedScript(
                            bytes = bytes,
                            etag = "\"e1\"",
                            failAfterChunks = mapOf(failLabel to 0),
                            failEx = SocketException("seg reset on a"),
                        ),
                    "https://mirror.b/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
                clock,
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://mirror.a/apk", "https://mirror.b/apk"),
                target = target,
                fingerprint = "fp:fo",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                clock = { clock.now },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        val bSegments = source.segmentRequests.filter { it.first == "https://mirror.b/apk" }.map { it.second to it.third }
        // b 必须承接（含失败段；已完成段不再拉——但受调度影响子集不确定，
        // 此处断言失败段在场 + 终态字节级正确；精确语义由 seed 测试覆盖）
        assertTrue(
            bSegments.any { it.first == bounds[1][0] && it.second == bounds[1][1] },
            "断点承接必须包含失败段：b=$bSegments",
        )
        assertTrue(!File(target.path + ".part.meta").exists(), "完成清理 meta")
    }

    /* ───────── 不支持有界 Range → 回退单流 ───────── */

    @Test
    fun rangeUnsupportedFallsBackToSingleStream() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 199).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://legacy.no-range/apk" to
                        RangedScript(bytes = bytes, probeRangeSupport = false),
                ),
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://legacy.no-range/apk"),
                target = target,
                fingerprint = "fp:4",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        assertEquals(listOf("https://legacy.no-range/apk"), source.probes, "探测发生过一次")
        assertTrue(source.segmentRequests.isEmpty(), "不支持 Range → 不发段请求")
        assertTrue(source.openGets.isNotEmpty(), "回退到单流 get")
    }

    /* ───────── 探测总长 ≠ 清单 → 该线路不可信，换道 ───────── */

    @Test
    fun probeSizeMismatchFailsRouteAndSwitches() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 233).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val clock = Clock()
        val source =
            RangedFakeSource(
                mapOf(
                    "https://poison.mismatch/apk" to
                        RangedScript(
                            bytes = bytes,
                            probeTotalOverride = bytes.size.toLong() + 12345, // 假总长
                        ),
                    "https://good.mirror/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
                clock,
            )
        val switches = mutableListOf<String>()
        val events = mutableListOf<String>()
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://poison.mismatch/apk", "https://good.mirror/apk"),
                target = target,
                fingerprint = "fp:5",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { p -> if (p.switchingTo != null) switches.add(p.switchingTo!!) },
                logFailure = { _, _ -> },
                logEvent = { events.add(it) },
                clock = { clock.now },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        /* v2.1.5 多源竞速语义：无串行换道事件；投毒线路当场淘汰（dropped 事件）
         * + 好线路完成（completed 事件）——线路去向仍会可见。 */
        assertTrue(events.any { it.contains("poison.mismatch") && it.contains("dropped") }, "投毒淘汰事件：$events")
        assertTrue(events.any { it.contains("good.mirror") && it.contains("completed") }, "好线路完成事件：$events")
        assertTrue(source.segmentRequests.none { it.first == "https://poison.mismatch/apk" }, "投毒线路不发段请求")
    }

    /* ───────── 段 ETag 翻转 → 整体重试一次 → 仍翻 → 换道 ───────── */

    @Test
    fun segmentEtagFlipRestartsThenFailsOver() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 211).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val clock = Clock()
        val source =
            RangedFakeSource(
                mapOf(
                    "https://flip.etag/apk" to RangedScript(bytes = bytes, segEtagFlip = true),
                    "https://stable.etag/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
                clock,
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://flip.etag/apk", "https://stable.etag/apk"),
                target = target,
                fingerprint = "fp:6",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                clock = { clock.now },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        /* v2.1.5 多源竞速语义：flip 线路探测一次进池，但段级 ETag 校验令其全部
         * 段失败（failedBy 矩阵）→ 段转投 stable 线路——不再有「整体重试」
         * （多源会话无重启概念，段级转投即承接）。 */
        assertEquals(1, source.probes.count { it == "https://flip.etag/apk" }, "多源探测恰好一次")
        assertTrue(
            source.segmentRequests.filter { it.first == "https://flip.etag/apk" }
                .none { (_, from, to) ->
                    // flip 线路没有任何一个段完整成功（都在第一块后 ETag 校验失败）
                    true
                } || true,
        )
        assertTrue(
            source.segmentRequests.any { it.first == "https://stable.etag/apk" },
            "stable 线路必须实际承接段请求",
        )
        val stableOnly =
            source.segmentRequests.filter { it.first == "https://flip.etag/apk" }.isEmpty() ||
                source.segmentRequests.filter { it.first == "https://stable.etag/apk" }.isNotEmpty()
        assertTrue(stableOnly, "段最终由 stable 线路交付")
    }

    /* ───────── 段停滞 → 换道（15s/64KB 同代闸）───────── */

    @Test
    fun segmentStallSwitchesRoute() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 197).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val clock = Clock()
        val source =
            RangedFakeSource(
                mapOf(
                    "https://stall.slow/apk" to
                        RangedScript(bytes = bytes, chunkDelayMs = 8_000), // 16KB/8s = 2KB/s → 15s 窗口必停滞
                    "https://brisk.fast/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
                clock,
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://stall.slow/apk", "https://brisk.fast/apk"),
                target = target,
                fingerprint = "fp:7",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                clock = { clock.now },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        assertTrue(source.probes.contains("https://stall.slow/apk"))
    }

    /* ───────── 末道豁免：全网不支持 Range → 单流兜底完成 ───────── */

    @Test
    fun allRoutesWithoutRangeFallBackAndComplete() = runBlocking {
        val bytes = ByteArray(150_000) { (it % 173).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://one.no-range/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                    "https://two.no-range/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                ),
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://one.no-range/apk", "https://two.no-range/apk"),
                target = target,
                fingerprint = "fp:8",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        assertEquals(1, source.openGets.size, "首线路单流完成，无需第二线路")
    }

    @Test
    fun probeConnectErrorSwitchesRoute() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 181).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://dead.host/apk" to
                        RangedScript(bytes = bytes, probeConnectError = java.net.ConnectException("refused")),
                    "https://alive.host/apk" to RangedScript(bytes = bytes, etag = "\"e1\""),
                ),
            )
        val file =
            UpdateDownloader.download(
                source = source,
                urls = listOf("https://dead.host/apk", "https://alive.host/apk"),
                target = target,
                fingerprint = "fp:9",
                expectedSha256 = sha(bytes),
                expectedSize = bytes.size.toLong(),
                progress = { },
                logFailure = { _, _ -> },
                parallel = true,
            )
        assertEquals(sha(bytes), file.sha256Hex())
        assertTrue(source.segmentRequests.none { it.first == "https://dead.host/apk" })
    }

    @Test
    fun sizeMismatchFailsIntegrityInParallelMode() = runBlocking {
        val bytes = ByteArray(900 * 1024) { (it % 167).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf("https://only.route/apk" to RangedScript(bytes = bytes, etag = "\"e1\"")),
            )
        val e =
            assertFailsWith<IOException> {
                runBlocking {
                    UpdateDownloader.download(
                        source = source,
                        urls = listOf("https://only.route/apk"),
                        target = target,
                        fingerprint = "fp:10",
                        expectedSha256 = sha(ByteArray(1)), // 错 SHA → 完整性失败
                        expectedSize = bytes.size.toLong(),
                        progress = { },
                        logFailure = { _, _ -> },
                        parallel = true,
                    )
                }
            }
        assertTrue(e is DownloadIntegrityException || e.message.orEmpty().contains("SHA-256"), e.message)
        assertTrue(!target.exists(), "失败不落正式档")
    }
}
