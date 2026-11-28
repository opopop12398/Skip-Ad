package li.gkd.app.network

import java.io.File
import java.net.SocketException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import li.gkd.app.settings.SettingsStorage

/**
 * v8.1.x 最快下载线路选择测试（feat: prefer fastest download mirror）。
 *
 * 覆盖任务矩阵 Test 1–12：
 * 吞吐主导评分 / 失败线路淘汰殿后 / 全败回退 Manifest 原序 / 缓存优先 /
 * 缓存过期重探 / 下载中失败断点续传切换 / 短暂抖动不切换（停滞闸防抖）/
 * 持续停滞允许切换 / 单 URL 直下 / 去重 / HTTP 错误淘汰 / Range 不支持不破坏流程。
 *
 * 组合测试把 [MirrorRoutePlanner] 的排序结果直接喂给 [UpdateDownloader]——
 * 选序层与下载内核的契约（断点保留 + Range 续传 + 停滞闸防抖）一并验证。
 */
class MirrorRoutePlannerTest {
    // ── 脚本化探测引擎（延迟/吞吐/HTTP 状态/异常全可控）──
    private class ScriptProbe(
        val ok: Boolean = true,
        val latencyMs: Long = 300,
        val throughputKbps: Long = 4_000,
        val httpStatus: Int = 206,
        val rangeSupported: Boolean = true,
        val failKind: String = "PROBE_FAIL",
    ) {
        suspend fun result(url: String): RouteProbeResult =
            RouteProbeResult(
                url = url,
                ok = ok,
                latencyMs = latencyMs,
                bytes = 65_536,
                elapsedMs = 8_000,
                throughputKbps = throughputKbps,
                rangeSupported = rangeSupported,
                httpStatus = httpStatus,
                failKind = if (ok) null else failKind,
            )
    }

    private class MapProbe(scripts: Map<String, ScriptProbe>) : RouteProbe {
        val scripts = scripts
        val calls = mutableMapOf<String, Int>()

        override suspend fun probe(url: String): RouteProbeResult {
            calls[url] = (calls[url] ?: 0) + 1
            return scripts[url]?.result(url)
                ?: RouteProbeResult(url = url, ok = false, failKind = "NO_SCRIPT")
        }

        fun callCount(url: String) = calls[url] ?: 0
    }

    private class FakeCache(var entry: RouteCacheEntry? = null) : RouteCacheStore {
        var writes = 0
        var invalidated = 0

        override fun read(): RouteCacheEntry? = entry

        override fun write(entry: RouteCacheEntry) {
            writes++
            this.entry = entry
        }

        override fun invalidate() {
            invalidated++
            entry = null
        }
    }

    private class FakeSettings : SettingsStorage {
        val files = mutableMapOf<String, String>()

        override fun read(filename: String): String? = files[filename]

        override fun writeAtomically(filename: String, text: String) {
            files[filename] = text
        }
    }

    // ── 与 UpdateDownloaderTest 同款脚本化下载引擎（本类自持，不跨测试类共享）──
    private class Script(
        val bytes: ByteArray,
        val etag: String? = "\"sha-etag\"",
        val rangeSupport: Boolean = true,
        val throwAtChunk: Int = -1,
        val ex: Exception? = null,
        val httpCode: Int? = null,
        val chunkDelayMs: Long = 0,
    )

    private class FakeSource(
        private val scripts: Map<String, Script>,
        private val clock: Clock? = null,
    ) : DownloadSource {
        val requests = mutableListOf<Pair<String, Long>>()

        private fun streamer(
            data: ByteArray,
            s: Script,
        ): suspend ((ByteArray, Int) -> Unit) -> Unit = { onChunk ->
            var idx = 0
            val chunkSize = 16 * 1024
            var i = 0
            while (i < data.size) {
                if (s.throwAtChunk == idx) throw s.ex ?: SocketException("Connection reset")
                val n = minOf(chunkSize, data.size - i)
                onChunk(data.copyOfRange(i, i + n), n)
                i += n
                idx++
                if (s.chunkDelayMs > 0) clock?.tick(s.chunkDelayMs)
            }
        }

        override suspend fun <R> get(
            url: String,
            rangeFrom: Long,
            use: suspend (DownloadMeta, ChunkStream) -> R,
        ): R {
            requests += url to rangeFrom
            val s = scripts[url] ?: throw java.net.UnknownHostException(url)
            if (s.httpCode != null) return use(DownloadMeta(s.httpCode, s.etag, 0, null), ChunkStream { _ -> })
            val resume = rangeFrom > 0
            if (resume && !s.rangeSupport) {
                return use(DownloadMeta(200, s.etag, s.bytes.size.toLong(), null), ChunkStream(streamer(s.bytes, s)))
            }
            val from = if (resume) rangeFrom else 0L
            val total = s.bytes.size.toLong()
            val meta =
                DownloadMeta(
                    code = if (resume) 206 else 200,
                    etag = s.etag,
                    contentLength = total - from,
                    rangeTotal = if (resume) total else null,
                )
            return use(meta, ChunkStream(streamer(s.bytes.copyOfRange(from.toInt(), s.bytes.size), s)))
        }
    }

    private class Clock(var now: Long = 100_000L) {
        fun tick(ms: Long) {
            now += ms
        }
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tempDir(): File =
        File.createTempFile("routetest", "").let {
            it.delete()
            it.mkdirs()
            it
        }

    private val urls =
        listOf(
            "https://a.host/x.apk",
            "https://b.host/x.apk",
            "https://c.host/x.apk",
        )

    private val now = 1_000_000L

    // ── Test 1：吞吐主导（A 2MB/s 首字节最快 / B 8MB/s / C 4MB/s → B 第一）──
    @Test
    fun throughputDominatesOverLatency() = runBlocking {
        val logs = mutableListOf<String>()
        val probe =
            MapProbe(
                mapOf(
                    urls[0] to ScriptProbe(latencyMs = 180, throughputKbps = 2_048),
                    urls[1] to ScriptProbe(latencyMs = 520, throughputKbps = 8_192),
                    urls[2] to ScriptProbe(latencyMs = 260, throughputKbps = 4_096),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, null, probe, { now }, { logs.add(it) })
        assertEquals(listOf(urls[1], urls[2], urls[0]), ordered, "B 第一（吞吐主导，不被 A 的首字节 180ms 误导）")
        assertTrue(logs.any { it.startsWith("download_route_selected: b.host") }, "选线日志（脱敏域名）")
    }

    // ── Test 2：最快线路连接失败 → 淘汰，次快胜出（失败线路殿后保留）──
    @Test
    fun failingRouteEliminatedToTail() = runBlocking {
        val logs = mutableListOf<String>()
        val probe =
            MapProbe(
                mapOf(
                    urls[0] to ScriptProbe(ok = false, failKind = "DNS resolution failed"),
                    urls[1] to ScriptProbe(throughputKbps = 8_192),
                    urls[2] to ScriptProbe(throughputKbps = 4_096),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, null, probe, { now }, { logs.add(it) })
        assertEquals(listOf(urls[1], urls[2], urls[0]), ordered, "B 第一；失败线路 A 殿后保留（不丢 URL）")
        assertTrue(logs.any { it.contains("a.host FAILED kind=DNS resolution failed") })
    }

    // ── Test 3：探测全部失败 → 回退 Manifest 原始顺序（绝不「无法更新」）──
    @Test
    fun allProbesFailKeepManifestOrder() = runBlocking {
        val logs = mutableListOf<String>()
        val probe = MapProbe(urls.associateWith { ScriptProbe(ok = false, failKind = "PROBE_TIMEOUT") })
        val ordered = MirrorRoutePlanner.order(urls, null, probe, { now }, { logs.add(it) })
        assertEquals(urls, ordered, "全败回退原始顺序")
        assertTrue(logs.any { it.contains("fallback manifest order") }, "回退路径有日志")
    }

    // ── Test 4：存在未过期缓存线路 → 置顶直启，零探测零等待 ──
    @Test
    fun freshCacheIsPreferredWithoutProbing() = runBlocking {
        val logs = mutableListOf<String>()
        val cache = FakeCache(RouteCacheEntry(url = urls[1], throughputKbps = 8_192, latencyMs = 520, measuredAt = now - 3_600_000))
        val probe = MapProbe(emptyMap())
        val ordered = MirrorRoutePlanner.order(urls, cache, probe, { now }, { logs.add(it) })
        assertEquals(listOf(urls[1], urls[0], urls[2]), ordered, "缓存线路 B 第一")
        assertEquals(0, probe.calls.values.sum(), "缓存命中时零探测")
        assertTrue(logs.any { it.contains("cached 8192KB/s") })
    }

    // ── Test 5：缓存过期（> 6h）→ 重新探测排序 ──
    @Test
    fun staleCacheTriggersReprobe() = runBlocking {
        val logs = mutableListOf<String>()
        val cache = FakeCache(RouteCacheEntry(url = urls[1], throughputKbps = 8_192, measuredAt = now - MirrorRoutePlanner.CACHE_TTL_MS - 1))
        val probe =
            MapProbe(
                mapOf(
                    urls[0] to ScriptProbe(latencyMs = 180, throughputKbps = 2_048),
                    urls[1] to ScriptProbe(latencyMs = 520, throughputKbps = 3_000),
                    urls[2] to ScriptProbe(latencyMs = 260, throughputKbps = 6_000),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, cache, probe, { now }, { logs.add(it) })
        assertEquals(3, probe.calls.values.sum(), "过期缓存触发重新探测")
        assertEquals(listOf(urls[2], urls[1], urls[0]), ordered, "按本次探测重新排序")
        assertEquals(urls[2], cache.entry?.url, "新最快线路写回缓存")
        assertEquals(1, cache.writes)
    }

    // ── Test 6：下载中当前线路失败 → 自动切换 + Range 断点续传（planner 排序语境）──
    @Test
    fun midDownloadFailureSwitchesWithResume() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            val target = dir.resolve("app.apk")
            // 探测：A 最快（8MB/s）→ planner 排序 [A, B, C]
            val probe =
                MapProbe(
                    mapOf(
                        urls[0] to ScriptProbe(throughputKbps = 8_192),
                        urls[1] to ScriptProbe(throughputKbps = 4_096),
                        urls[2] to ScriptProbe(throughputKbps = 2_048),
                    ),
                )
            val events = mutableListOf<String>()
            val ordered = MirrorRoutePlanner.order(urls, null, probe, { now }) {}
            assertEquals(listOf(urls[0], urls[1], urls[2]), ordered)
            // A 传输 2 chunk（32KB）后 Connection reset → 切换到 B；B 同 ETag → 从断点续传
            val src =
                FakeSource(
                    mapOf(
                        urls[0] to Script(bytes, throwAtChunk = 2, ex = SocketException("Connection reset")),
                        urls[1] to Script(bytes, etag = "\"sha-etag\""),
                        urls[2] to Script(bytes),
                    ),
                )
            val file =
                UpdateDownloader.download(
                    src, ordered, target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                    logEvent = { events.add(it) },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            assertContains(src.requests, urls[1] to 32_768L, "B 从 A 的 32KB 断点 Range 续传——进度保留")
            assertTrue(events.any { it.startsWith("download_route_switched: a.host -> b.host") }, "切换事件日志（脱敏域名）")
            assertTrue(events.any { it.startsWith("download_route_completed: b.host") })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 7：速度短暂抖动（15s 窗口内 ≥ 64KB）→ 不切换（停滞闸防抖）──
    @Test
    fun briefSlowdownDoesNotSwitch() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val dir = tempDir()
        val clock = Clock()
        try {
            val target = dir.resolve("app.apk")
            // 3s/chunk × 16KB：15s 窗口 80KB ≥ 64KB——低速但不触闸，绝不切换
            val src = FakeSource(mapOf(urls[0] to Script(bytes, chunkDelayMs = 3_000)), clock)
            val file =
                UpdateDownloader.download(
                    src, listOf(urls[0]), target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                    clock = { clock.now },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            assertEquals(1, src.requests.size, "抖动期间不切换——单源完成")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 8：持续严重低速（15s 窗口 < 64KB）→ 允许切换 + 断点保留 ──
    @Test
    fun persistentStallSwitchesWithResume() = runBlocking {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val dir = tempDir()
        val clock = Clock()
        try {
            val target = dir.resolve("app.apk")
            val src =
                FakeSource(
                    mapOf(
                        // 7s/chunk × 16KB：15s 窗口 32KB < 64KB → 停滞闸中止换源
                        urls[0] to Script(bytes, chunkDelayMs = 7_000),
                        urls[1] to Script(bytes, etag = "\"sha-etag\""),
                    ),
                    clock,
                )
            val file =
                UpdateDownloader.download(
                    src, listOf(urls[0], urls[1]), target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                    clock = { clock.now },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            assertTrue(src.requests.any { it.first == urls[1] }, "持续停滞后切换到备用线路")
            assertTrue(
                src.requests.any { it.first == urls[1] && it.second > 0 },
                "切换后 Range 断点续传（进度保留）",
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 9：只有一个 APK URL → 直接下载，测速模块零影响 ──
    @Test
    fun singleUrlBypassesProbingAndDownloads() = runBlocking {
        val bytes = ByteArray(80_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            val probe = MapProbe(emptyMap())
            val ordered = MirrorRoutePlanner.order(listOf(urls[0]), null, probe, { now }) {}
            assertEquals(listOf(urls[0]), ordered)
            assertEquals(0, probe.calls.values.sum(), "单 URL 绝不探测")
            val target = dir.resolve("app.apk")
            val src = FakeSource(mapOf(urls[0] to Script(bytes)))
            val file =
                UpdateDownloader.download(
                    src, ordered, target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                )
            assertTrue(file.readBytes().contentEquals(bytes), "单 URL 直下成功")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 10：Manifest 重复 URL → 保序去重 ──
    @Test
    fun duplicateUrlsAreDeduped() = runBlocking {
        val withDup = listOf(urls[0], urls[1], urls[0], urls[0], urls[2])
        assertEquals(listOf(urls[0], urls[1], urls[2]), MirrorRoutePlanner.dedupe(withDup))
        // 缓存路径同样吃去重后的候选集（缓存 URL 命中判断不含重复噪声）
        val cache = FakeCache(RouteCacheEntry(url = urls[2], throughputKbps = 5_000, measuredAt = now))
        val probe = MapProbe(emptyMap())
        val ordered = MirrorRoutePlanner.order(withDup, cache, probe, { now }) {}
        assertEquals(listOf(urls[2], urls[0], urls[1]), ordered)
        assertEquals(0, probe.calls.values.sum())
    }

    // ── Test 11：HTTP 404/500 → 淘汰该线路（殿后保留，不丢 URL）──
    @Test
    fun httpErrorRouteEliminated() = runBlocking {
        val logs = mutableListOf<String>()
        val probe =
            MapProbe(
                mapOf(
                    urls[0] to ScriptProbe(ok = false, httpStatus = 404, failKind = "HTTP 404"),
                    urls[1] to ScriptProbe(ok = false, httpStatus = 500, failKind = "HTTP 500"),
                    urls[2] to ScriptProbe(throughputKbps = 4_096),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, null, probe, { now }, { logs.add(it) })
        assertEquals(urls[2], ordered.first(), "唯一 2xx 线路胜出")
        assertEquals(urls.size, ordered.size, "错误线路殿后保留——原始 URL 绝不丢弃")
        assertTrue(logs.any { it.contains("a.host FAILED kind=HTTP 404") })
        assertTrue(logs.any { it.contains("b.host FAILED kind=HTTP 500") })
    }

    // ── Test 12：Range 不支持 → 线路仍可用，下载走 200 回退不破坏更新流程 ──
    @Test
    fun rangeUnsupportedRouteStillCompletes() = runBlocking {
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            // 探测：A 可用但 httpStatus=200（忽略 Range）——不淘汰（完整下载能力仍在）
            val probe = MapProbe(mapOf(urls[0] to ScriptProbe(httpStatus = 200, rangeSupported = false)))
            val ordered = MirrorRoutePlanner.order(listOf(urls[0]), FakeCache(), probe, { now }) {}
            assertEquals(listOf(urls[0]), ordered, "Range 不支持 ≠ 线路不可用——保留")
            // 制造断点：A 首次传输中断 → .part 残留（16KB）
            val target = dir.resolve("app.apk")
            val broken =
                FakeSource(mapOf(urls[0] to Script(bytes, throwAtChunk = 1, ex = SocketException("reset"))))
            kotlin.test.assertFailsWith<Exception> {
                UpdateDownloader.download(broken, listOf(urls[0]), target, "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> })
            }
            // A 不支持 Range（200 全量回退）→ 续传被拒后重新完整下载，流程不破坏
            val src = FakeSource(mapOf(urls[0] to Script(bytes, rangeSupport = false)))
            val file =
                UpdateDownloader.download(
                    src, listOf(urls[0]), target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                )
            assertTrue(file.readBytes().contentEquals(bytes), "200 回退后完整下载成功")
            assertTrue(src.requests.any { it.second == 16_384L }, "续传尝试先行（被 200 拒绝）")
            assertTrue(src.requests.any { it.second == 0L }, "拒绝后从头完整下载")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── 评分公式：吞吐主导，延迟只在接近时定胜负 ──
    @Test
    fun scoreFormulaWeightsThroughputOverLatency() {
        fun r(latencyMs: Long, kbps: Long) =
            RouteProbeResult(url = "https://x.host/a", ok = true, latencyMs = latencyMs, throughputKbps = kbps, httpStatus = 206)
        val a = MirrorRoutePlanner.score(r(180, 2_048))
        val b = MirrorRoutePlanner.score(r(520, 8_192))
        val c = MirrorRoutePlanner.score(r(260, 4_096))
        assertTrue(b > c && c > a, "B > C > A（吞吐主导）")
        // 吞吐接近（差 3%）时首字节延迟决定胜负
        val lowLatency = MirrorRoutePlanner.score(r(150, 8_000))
        val highLatency = MirrorRoutePlanner.score(r(1_900, 8_192))
        assertTrue(lowLatency > highLatency, "吞吐接近时低延迟胜出")
        assertEquals(-1L, MirrorRoutePlanner.score(RouteProbeResult(url = "u", ok = false)))
    }

    // ── 缓存条目：SettingsRouteCacheStore 读写/失效/损坏回退 ──
    @Test
    fun routeCacheStoreRoundTrip() {
        val settings = FakeSettings()
        val store = SettingsRouteCacheStore(settings)
        assertEquals(null, store.read(), "空存储读出 null")
        val entry = RouteCacheEntry(url = "https://gcore.host/x.apk", throughputKbps = 8_192, latencyMs = 520, measuredAt = 123L)
        store.write(entry)
        assertEquals(entry, store.read(), "JSON 往返一致")
        store.invalidate()
        assertEquals(null, store.read(), "失效后读出 null")
        // 损坏 JSON（前向兼容/半写残留）：读出 null 而非抛异常——绝不因缓存故障阻断更新
        settings.files["download_route_cache.json"] = "{broken json"
        assertEquals(null, SettingsRouteCacheStore(settings).read())
    }

    // ── 日志脱敏：任何 download_route_* 事件绝不落完整 URL ──
    @Test
    fun routeLogsNeverContainFullUrl() = runBlocking {
        val logs = mutableListOf<String>()
        val probe =
            MapProbe(
                mapOf(
                    urls[0] to ScriptProbe(latencyMs = 180, throughputKbps = 2_048),
                    urls[1] to ScriptProbe(latencyMs = 520, throughputKbps = 8_192),
                    urls[2] to ScriptProbe(latencyMs = 260, throughputKbps = 4_096),
                ),
            )
        MirrorRoutePlanner.order(urls, null, probe, { now }) { logs.add(it) }
        assertTrue(logs.isNotEmpty())
        logs.forEach { msg ->
            urls.forEach { url -> assertFalse(msg.contains(url), "日志泄露完整 URL：$msg") }
        }
        assertTrue(logs.any { it.contains("b.host") }, "域名标识在场（可读且脱敏）")
    }
}
