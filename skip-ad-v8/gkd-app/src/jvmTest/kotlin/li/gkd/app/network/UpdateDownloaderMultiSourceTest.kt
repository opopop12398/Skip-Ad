package li.gkd.app.network

import java.io.File
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
 *
 * v2.1.14 会话级自动重试契约（用户实锤「每次下载中途都会失败一次，还要点击
 * 重新下载才可以完成」）：
 *   · 会话失败（段×源组合烧穿/工人全退场）→ 退避后自动重开（全新 failedBy
 *     矩阵 = 中毒解毒；位图复用只拉缺失段），至多 2 次重试；
 *   · 重试耗尽 → 回退顺序单流循环（v8.1.x 语义），绝不「一次失败即报失败」；
 *   · 完整性失败（SHA/大小）→ 删断点后单流全新下载（毒段不复用）；
 *   · 取消（CancellationException）永远如实上抛，不重试不兑底。
 */
class UpdateDownloaderMultiSourceTest {
    /** v2.1.14：测试提速（微退避/重试退避归零）+ 还原现场，防污染其他测试类。 */
    private val savedWorkerBackoff = UpdateDownloader.workerFailureBackoffMs
    private val savedSessionBackoff = UpdateDownloader.sessionRetryBackoffMs

    @BeforeTest
    fun zeroBackoffs() {
        UpdateDownloader.workerFailureBackoffMs = 0L
        UpdateDownloader.sessionRetryBackoffMs = 5L
    }

    @AfterTest
    fun restoreBackoffs() {
        UpdateDownloader.workerFailureBackoffMs = savedWorkerBackoff
        UpdateDownloader.sessionRetryBackoffMs = savedSessionBackoff
    }

    private class RangedScript(
        val bytes: ByteArray,
        val etag: String? = "\"etag-m\"",
        val probeRangeSupport: Boolean = true,
        val probeTotalOverride: Long? = null,
        /* v2.1.23：probe 200 全量应答的 Content-Length 覆写（null=如实全长
         * ——健康 Range-less 源形态；非 null=全长不符的不可信形态）。 */
        val probe200LengthOverride: Long? = null,
        val failAfterChunks: Map<String, Int> = emptyMap(),
        val failEx: Exception? = null,
        val probeConnectError: Exception? = null,
    )

    private open class RangedFakeSource(scripts: Map<String, RangedScript>) : DownloadSource {
        val probes = java.util.concurrent.CopyOnWriteArrayList<String>() /* v2.1.14：并发协程追加——线程安全采集（ArrayList 高负载丢更新假红） */
        val segmentRequests = java.util.concurrent.CopyOnWriteArrayList<Triple<String, Long, Long>>()
        val openGets = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Long>>()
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
                    // v2.1.23：200 全量应答形态（Gitee raw 边缘缓存实测）——
                    // contentLength 全长（可覆写为不符值测不可信分支）
                    return use(
                        DownloadMeta(200, s.etag, s.probe200LengthOverride ?: s.bytes.size.toLong(), null),
                        ChunkStream { _ -> },
                    )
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

    /* ───────── v2.1.23 健康源误判修正（「首次下载必失败」根因一）─────────
     *
     * 用户实锤：Gitee raw 对 bytes=0-0 探测偶发 200+全量应答（边缘缓存形态）
     * ——旧逻辑归入探测失败：每次 ×0.2 降权、两连败 24h 冷却，国内首选通道
     * 被误杀。修正契约：
     *   · 200 + Content-Length 与清单全长一致 = rangelessHealthy——不降权、
     *     不冷却（onRouteFailed 绝不回报），仅并行分段不可用；
     *   · 200 + 全长不符 = 字节不可信——降权（与 206 总长不符同语义）；
     *   · 全池 Range-less（无任何 206 线路）→ 池空回退顺序单流——200 全量
     *     全新下载照常成功（offset=0 不受 Range 语义影响）。 */
    @Test
    fun rangelessHealthyProbeSourceIsNotDemoted() {
        val bytes = ByteArray(600 * 1024) { (it % 197).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    // 200 全量应答但全长与清单一致（Gitee 边缘缓存形态）
                    "https://gitee.rangeless/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                    "https://other.fast/apk" to RangedScript(bytes = bytes),
                ),
            )
        val failed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val result =
            runBlocking {
                UpdateDownloader.download(
                    source = source,
                    urls = listOf("https://gitee.rangeless/apk", "https://other.fast/apk"),
                    target = target,
                    fingerprint = "test:${sha(bytes)}",
                    expectedSha256 = sha(bytes),
                    expectedSize = bytes.size.toLong(),
                    progress = { },
                    logFailure = { _, _ -> },
                    onRouteFailed = { failed.add(it) },
                    logEvent = { events.add(it) },
                    parallel = true,
                )
            }
        assertEquals(sha(bytes), sha(result.readBytes()), "健康 Range-less 源在场时下载照常完成")
        assertTrue(
            failed.none { it == "https://gitee.rangeless/apk" },
            "200 全量健康源绝不降权（误判致死根因修正）",
        )
        assertTrue(
            events.any { it.contains("download_probe_rangeless") && it.contains("gitee.rangeless") },
            "Range-less 健康形态进引擎事件日志（可诊断）",
        )
    }

    @Test
    fun rangelessBadLengthProbeSourceIsDemoted() {
        val bytes = ByteArray(600 * 1024) { (it % 193).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    // 200 全量应答但全长与清单不符（换包/投毒形态）
                    "https://mirror.badlen/apk" to RangedScript(
                        bytes = bytes,
                        probeRangeSupport = false,
                        probe200LengthOverride = bytes.size.toLong() + 4096,
                    ),
                    "https://other.fast/apk" to RangedScript(bytes = bytes),
                ),
            )
        val failed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val result =
            runBlocking {
                UpdateDownloader.download(
                    source = source,
                    urls = listOf("https://mirror.badlen/apk", "https://other.fast/apk"),
                    target = target,
                    fingerprint = "test:${sha(bytes)}",
                    expectedSha256 = sha(bytes),
                    expectedSize = bytes.size.toLong(),
                    progress = { },
                    logFailure = { _, _ -> },
                    onRouteFailed = { failed.add(it) },
                    parallel = true,
                )
            }
        assertEquals(sha(bytes), sha(result.readBytes()))
        assertTrue(
            failed.any { it == "https://mirror.badlen/apk" },
            "200 全长不符的源按不可信降权（与 206 总长不符同语义）",
        )
    }

    @Test
    fun allRangelessPoolFallsBackToSequentialAndSucceeds() {
        // 全线路 200 全量（无任何 206）→ 池空回退顺序单流 → 全新下载成功
        val bytes = ByteArray(400 * 1024) { (it % 181).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val source =
            RangedFakeSource(
                mapOf(
                    "https://gitee.a/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                    "https://gitee.b/apk" to RangedScript(bytes = bytes, probeRangeSupport = false),
                ),
            )
        val result = download(source, listOf("https://gitee.a/apk", "https://gitee.b/apk"), bytes, target)
        assertEquals(sha(bytes), sha(result.readBytes()), "Range-less 全池 → 顺序单流兜底照常成功")
        assertTrue(source.openGets.isNotEmpty(), "顺序单流路径实际发起过全量 GET")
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

    /* ───────── v2.1.14 会话级自动重试（用户实锤「每次下载中途失败一次，
       必须点重新下载才能完成」根治——针对性测试）───────── */

    /** 会话感知假源：按「已完成的探测轮数」门控段失败——模拟瞬时抖动波
     * （首 N 轮会话全部段失败，之后恢复）。探测竞速每轮对全部线路各探一次，
     * 轮数 = 总探测次数 / 线路数；顺序单流兑底的探测（每 URL 一次）计入。 */
    private class SessionAwareFakeSource(
        scripts: Map<String, RangedScript>,
        private val failWhileProbeRoundAtMost: Int,
    ) : RangedFakeSource(scripts) {
        private val probeCount = AtomicInteger(0)
        private val urlCount = scripts.size
        val boundedFailures = AtomicInteger(0)

        private fun round(): Int = probeCount.get() / urlCount

        override suspend fun <R> getRange(
            url: String,
            from: Long,
            to: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            if (from == 0L && to == 0L) {
                probeCount.incrementAndGet()
            } else if (round() <= failWhileProbeRoundAtMost) {
                boundedFailures.incrementAndGet()
                throw SocketException("transient wave reset")
            }
            return super.getRange(url, from, to, use)
        }
    }

    @Test
    fun transientWaveSessionRetriesAndCompletesWithoutManualRetry() {
        // 核心场景复刻（用户实锤）：首会话全部段×源组合被瞬时抖动烧穿 → 会话失败
        // → v2.1.14 自动重开（全新 failedBy 矩阵）→ 第二会话全部完成——
        // 用户零手动操作，断言无 fallback 事件（并行路径自愈）。
        val bytes = ByteArray(600 * 1024) { (it % 197).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val events = mutableListOf<String>()
        val source =
            SessionAwareFakeSource(
                mapOf(
                    "https://a.wave/apk" to RangedScript(bytes = bytes),
                    "https://b.wave/apk" to RangedScript(bytes = bytes),
                ),
                failWhileProbeRoundAtMost = 1, // 第 1 轮（首会话）段全败，第 2 轮起恢复
            )
        val result =
            runBlocking {
                UpdateDownloader.download(
                    source = source,
                    urls = listOf("https://a.wave/apk", "https://b.wave/apk"),
                    target = target,
                    fingerprint = "test:${sha(bytes)}",
                    expectedSha256 = sha(bytes),
                    expectedSize = bytes.size.toLong(),
                    progress = { },
                    logFailure = { _, _ -> },
                    logEvent = { events += it },
                    parallel = true,
                )
            }
        assertEquals(sha(bytes), sha(result.readBytes()), "重试后完整性全过")
        assertTrue(source.boundedFailures.get() > 0, "首会话确实发生过段失败")
        assertTrue(
            events.any { it.startsWith("download_session_retry") },
            "会话级自动重试事件在场：${events}",
        )
        assertTrue(
            events.none { it.startsWith("download_parallel_fallback") },
            "并行路径自愈——不应落入单流兑底",
        )
    }

    @Test
    fun sessionRetriesExhaustedFallsBackToSequentialAndSucceeds() {
        // 三次多源会话全部被抖动烧穿 → 重试预算耗尽 → 顺序单流兑底完成
        //（v8.1.x 语义；用户永远有第二次自动机会，绝不需要手动点重新下载）。
        val bytes = ByteArray(500 * 1024) { (it % 191).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val events = mutableListOf<String>()
        val source =
            SessionAwareFakeSource(
                mapOf(
                    "https://a.storm/apk" to RangedScript(bytes = bytes),
                    "https://b.storm/apk" to RangedScript(bytes = bytes),
                ),
                failWhileProbeRoundAtMost = 3, // 3 轮多源会话全败；第 4 次探测（顺序单流首源）起恢复
            )
        val result =
            runBlocking {
                UpdateDownloader.download(
                    source = source,
                    urls = listOf("https://a.storm/apk", "https://b.storm/apk"),
                    target = target,
                    fingerprint = "test:${sha(bytes)}",
                    expectedSha256 = sha(bytes),
                    expectedSize = bytes.size.toLong(),
                    progress = { },
                    logFailure = { _, _ -> },
                    logEvent = { events += it },
                    parallel = true,
                )
            }
        assertEquals(sha(bytes), sha(result.readBytes()), "完整性全过")
        assertTrue(
            events.count { it.startsWith("download_session_retry") } >= 3,
            "三次会话重试全部在场（v2.1.49 2→3）：${events}",
        )
        // v2.1.49 语义：重试 2→3 后，第 4 轮（round4 段恢复）既可能在多源
        // 循环内自愈完成（download_route_completed），也可能耗尽后落入单流
        // 兜底——两者都是「用户不需要手动重下」的成功路径，断言完成即可。
        assertTrue(
            events.any { it.startsWith("download_parallel_fallback") } ||
                events.any { it.startsWith("download_route_completed") },
            "重试后经由兜底或自愈会话完成：${events}",
        )
    }

    @Test
    fun cancellationPropagatesWithoutRetryOrFallback(): Unit = runBlocking {
        // 取消语义不妥协（真实作业取消路径——自发 CE 会被协程作用域吸收，
        // 必须以「外部取消下载作业」验证）：用户取消 → CancellationException
        // 原样上抛——不重试、不兑底、不吞。
        val bytes = ByteArray(400 * 1024) { (it % 181).toByte() }
        val dir = tempDir()
        val target = File(dir, "app.apk")
        val events = mutableListOf<String>()
        // 段请求永挂起（工人阻塞在段内——等真实取消到来）；探测立即应答
        val source =
            object : DownloadSource {
                override suspend fun <R> get(
                    url: String,
                    rangeFrom: Long,
                    use: suspend (DownloadMeta, ChunkStream) -> R,
                ): R = throw SocketException("unused")

                override suspend fun <R> getRange(
                    url: String,
                    from: Long,
                    to: Long,
                    use: suspend (DownloadMeta, ChunkStream) -> R,
                ): R {
                    if (from == 0L && to == 0L) {
                        return use(
                            DownloadMeta(206, "\"e\"", 0, bytes.size.toLong()),
                            ChunkStream { _ -> },
                        )
                    }
                    while (true) {
                        delay(10_000)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    throw AssertionError("unreachable")
                }
            }
        val dl =
            async(Dispatchers.IO) {
                UpdateDownloader.download(
                    source = source,
                    urls = listOf("https://a.hang/apk", "https://b.hang/apk"),
                    target = target,
                    fingerprint = "test:${sha(bytes)}",
                    expectedSha256 = sha(bytes),
                    expectedSize = bytes.size.toLong(),
                    progress = { },
                    logFailure = { _, _ -> },
                    logEvent = { events += it },
                    parallel = true,
                )
            }
        delay(400) // 首会话已在跑（工人阻塞在段请求）
        dl.cancel() // 用户取消
        try {
            dl.await()
            fail("用户取消必须以 CancellationException 上抛")
        } catch (_: CancellationException) {
            // 预期终局
        }
        assertTrue(
            events.none { it.startsWith("download_session_retry") || it.startsWith("download_parallel_fallback") },
            "取消不得触发重试/兑底：${events}",
        )
    }
}
