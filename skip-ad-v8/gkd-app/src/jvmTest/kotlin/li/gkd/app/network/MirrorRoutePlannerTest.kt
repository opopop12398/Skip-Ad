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
 * v8.2.0 线路记分卡测试（静态优先 + 零探测，用户指令「静态优先、零预探测」）。
 *
 * 覆盖矩阵：
 * 无卡静态序 / 读故障静态序 / 实测高分置顶 / 实测低分沉底 / 冷却殿后 /
 * 冷却到期回归 / host 键跨版本稳定 / 失败降权×0.2 / 连续 2 败 24h 冷却 /
 * 成功清冷却 + EMA 混合 / JSON 往返与损坏容错 / 日志脱敏 / 单 URL 直通 / 去重 /
 * 真实下载闭环（失败换道 → onRouteFailed 回写 → 二次排序反映认知）。
 *
 * 组合测试把 [MirrorRoutePlanner] 的排序结果直接喂给 [UpdateDownloader]——
 * 排序层与下载内核的契约（断点保留 + Range 续传 + 停滞闸防抖 + 失败回写）一并验证。
 */
class MirrorRoutePlannerTest {
    private class FakeScoreStore(
        var scores: Map<String, RouteScore> = emptyMap(),
    ) : RouteScoreStore {
        var writes = 0

        var broken = false

        override fun readAll(): Map<String, RouteScore> {
            if (broken) throw IllegalStateException("storage broken")
            return scores
        }

        override fun writeAll(scores: Map<String, RouteScore>) {
            writes++
            this.scores = scores
        }

        override fun invalidate() {
            scores = emptyMap()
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

    // ── Test 1：无记分卡 → 静态序原样（首次下载/清卡后零预判直连）──
    @Test
    fun noScoresKeepStaticOrder() {
        val logs = mutableListOf<String>()
        val ordered = MirrorRoutePlanner.order(urls, FakeScoreStore(), { now }) { logs.add(it) }
        assertEquals(urls, ordered, "无卡 = 静态序原样（镜像序 + 官方殿后由调用方构造）")
        assertTrue(logs.any { it.startsWith("download_route_order: a.host > b.host > c.host") })
    }

    // ── Test 2：记分卡存储读故障 → 静态序原样（异常绝不阻断下载）──
    @Test
    fun storeFailureFallsBackToStaticOrder() {
        val store = FakeScoreStore(scores = mapOf("b.host" to RouteScore(emaKbps = 8_192, updatedAt = now)))
        store.broken = true
        val ordered = MirrorRoutePlanner.order(urls, store, { now }) {}
        assertEquals(urls, ordered, "存储读抛异常 → 静态序兜底")
    }

    // ── Test 3：实测高分线路置顶（实测 > 先验：8192 > 256）──
    @Test
    fun highScoreRouteFloatsToTop() {
        val store = FakeScoreStore(mapOf("b.host" to RouteScore(emaKbps = 8_192, updatedAt = now)))
        val ordered = MirrorRoutePlanner.order(urls, store, { now }) {}
        assertEquals(listOf(urls[1], urls[0], urls[2]), ordered, "B 实测 8MB/s 浮到第一")
    }

    // ── Test 4：实测低分线路沉底（实测 10 < A 先验 256 < C 先验 64 → [A, C, B]）──
    @Test
    fun lowScoreRouteSinksBelowPriors() {
        val store = FakeScoreStore(mapOf("b.host" to RouteScore(emaKbps = 10, updatedAt = now)))
        val ordered = MirrorRoutePlanner.order(urls, store, { now }) {}
        assertEquals(listOf(urls[0], urls[2], urls[1]), ordered, "B 实测差沉到无数据线路之后")
    }

    // ── Test 5：冷却中线路殿后（不清零、不丢弃 URL）──
    @Test
    fun cooldownRouteDemotedToTail() {
        val store =
            FakeScoreStore(
                mapOf(
                    "b.host" to RouteScore(emaKbps = 8_192, fails = 2, cooldownUntil = now + 3_600_000, updatedAt = now),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, store, { now }) {}
        assertEquals(listOf(urls[0], urls[2], urls[1]), ordered, "冷却线路殿后——EMA 再高也压不住冷却")
        assertEquals(3, ordered.size, "冷却线路仍在候选（不丢弃）")
    }

    // ── Test 6：冷却到期 → 线路回归 EMA 参与排序（不永久拉黑）──
    @Test
    fun cooldownExpiryRestoresRoute() {
        val store =
            FakeScoreStore(
                mapOf(
                    "b.host" to RouteScore(emaKbps = 8_192, fails = 2, cooldownUntil = now - 1, updatedAt = now),
                ),
            )
        val ordered = MirrorRoutePlanner.order(urls, store, { now }) {}
        assertEquals(listOf(urls[1], urls[0], urls[2]), ordered, "冷却已过期 → EMA 8192 重新置顶")
    }

    // ── Test 7：host 键跨版本稳定（URL 变了、host 没变 → 线路认知延续）──
    @Test
    fun hostKeySurvivesUrlChanges() {
        val store = FakeScoreStore()
        // v8.2.0 的 URL（@tag 锁定含版本号，每版必变）
        MirrorRoutePlanner.onCompleted(store, "https://b.host/adshield-v8.2.0.apk", 8_192) { now }
        // v8.3.0 发布后 URL 全新——同 host 记分卡必须延续（v8.1.x 6h 缓存按 URL 匹配的实际缺陷）
        val nextVersionUrls = listOf("https://a.host/x.apk", "https://b.host/adshield-v8.3.0.apk")
        val ordered = MirrorRoutePlanner.order(nextVersionUrls, store, { now }) {}
        assertEquals(nextVersionUrls[1], ordered.first(), "新版本 URL 同 host → 既有认知生效，B 仍第一")
        assertEquals(8_192, store.scores["b.host"]?.emaKbps)
    }

    // ── Test 8：失败回写：EMA ×0.2 + 失败计数；连续 2 败 → 24h 冷却 ──
    @Test
    fun onFailedDecaysEmaAndSetsCooldown() {
        val store = FakeScoreStore()
        val url = urls[1]
        // 首次成功建立 EMA
        MirrorRoutePlanner.onCompleted(store, url, 1_000) { now }
        assertEquals(1_000, store.scores["b.host"]?.emaKbps)
        // 第一次失败：EMA 1000 → 200，fails=1，无冷却
        MirrorRoutePlanner.onFailed(store, url) { now }
        val afterOne = store.scores["b.host"]!!
        assertEquals(200L, afterOne.emaKbps, "失败一次 EMA ×0.2")
        assertEquals(1, afterOne.fails)
        assertEquals(0L, afterOne.cooldownUntil, "单次失败不冷却")
        // 第二次失败：EMA 200 → 40，fails=2，进入 24h 冷却
        MirrorRoutePlanner.onFailed(store, url) { now }
        val afterTwo = store.scores["b.host"]!!
        assertEquals(40L, afterTwo.emaKbps)
        assertEquals(2, afterTwo.fails)
        assertEquals(now + MirrorRoutePlanner.COOLDOWN_MS, afterTwo.cooldownUntil, "连续 2 败 → 24h 冷却")
    }

    // ── Test 9：成功回写：清失败计数与冷却 + EMA 混合（α=0.3）──
    @Test
    fun onCompletedClearsCooldownAndMixesEma() {
        val store = FakeScoreStore()
        val url = urls[1]
        MirrorRoutePlanner.onCompleted(store, url, 1_000) { now }
        MirrorRoutePlanner.onFailed(store, url) { now }
        MirrorRoutePlanner.onFailed(store, url) { now }
        assertTrue(store.scores["b.host"]!!.cooldownUntil > now, "两败后处于冷却")
        // 冷却期间成功（末道豁免场景：换到该线路并完成）→ 清冷却 + EMA 混合
        MirrorRoutePlanner.onCompleted(store, url, 4_000) { now }
        val recovered = store.scores["b.host"]!!
        assertEquals(0, recovered.fails, "成功清零失败计数")
        assertEquals(0L, recovered.cooldownUntil, "成功解除冷却")
        // EMA = 40 + (4000-40)×0.3 = 40 + 1188 = 1228
        assertEquals(1_228L, recovered.emaKbps, "EMA 混合（α=3/10）")
    }

    // ── Test 10：SettingsRouteScoreStore：JSON 往返 / 损坏容错 / invalidate ──
    @Test
    fun settingsStoreRoundTripAndCorruption() {
        val settings = FakeSettings()
        val store = SettingsRouteScoreStore(settings)
        assertTrue(store.readAll().isEmpty(), "空存储读出空卡")
        val scores =
            mapOf(
                "gcore.jsdelivr.net" to RouteScore(emaKbps = 8_192, fails = 0, cooldownUntil = 0, updatedAt = 123L),
                "ghfast.top" to RouteScore(emaKbps = 40, fails = 2, cooldownUntil = 456L, updatedAt = 789L),
            )
        store.writeAll(scores)
        assertEquals(scores, store.readAll(), "JSON 往返一致（多线路整卡）")
        store.invalidate()
        assertTrue(store.readAll().isEmpty(), "失效后读出空卡")
        // 损坏 JSON（前向兼容/半写残留）：读出空卡而非抛异常——绝不因存储故障阻断更新
        settings.files["download_route_scores.json"] = "{broken json"
        assertTrue(SettingsRouteScoreStore(settings).readAll().isEmpty(), "损坏 JSON 容错为空卡")
    }

    // ── Test 11：真实下载闭环：A 失败换道 B 成功 → 钩子回写 → 二次排序反映认知 ──
    @Test
    fun realDownloadCycleFeedsBackIntoNextOrdering() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            val target = dir.resolve("app.apk")
            val store = FakeScoreStore()
            // 首次下载：静态序 [A, B, C]——A 传 2 chunk 后 Connection reset → 换道 B 成功
            val src =
                FakeSource(
                    mapOf(
                        urls[0] to Script(bytes, throwAtChunk = 2, ex = SocketException("Connection reset")),
                        urls[1] to Script(bytes, etag = "\"sha-etag\""),
                        urls[2] to Script(bytes),
                    ),
                )
            val events = mutableListOf<String>()
            val completed = mutableListOf<Pair<String, Long>>()
            val failed = mutableListOf<String>()
            val file =
                UpdateDownloader.download(
                    src, urls, target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                    logEvent = { events.add(it) },
                    onRouteCompleted = { u, k -> completed.add(u to k) },
                    onRouteFailed = { u -> failed.add(u) },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            // 断点续传契约：B 从 A 的 32KB 断点 Range 续传
            assertContains(src.requests, urls[1] to 32_768L, "B 从 A 的 32KB 断点续传")
            assertTrue(events.any { it.startsWith("download_route_switched: a.host -> b.host") })
            // 钩子契约：失败线路 A 回报、成功线路 B + 实测吞吐回报
            assertEquals(listOf(urls[0]), failed, "onRouteFailed 精确回报失败线路 A")
            assertEquals(1, completed.size, "onRouteCompleted 回报唯一成功线路 B")
            assertEquals(urls[1], completed[0].first)
            // 记分卡回写（静态优先架构：此处由调用方/UpdateClient 把钩子接到记分卡）
            MirrorRoutePlanner.onFailed(store, failed[0]) { now }
            completed[0].let { (u, k) -> MirrorRoutePlanner.onCompleted(store, u, k) { now } }
            // 二次排序：B 有实测吞吐 > 先验 → B 置顶；A 已降权（fails=1、EMA=51）
            val ordered2 = MirrorRoutePlanner.order(urls, store, { now }) {}
            assertEquals(urls[1], ordered2.first(), "二次下载 B 直连（真实结果学到的认知）")
            assertEquals(1, store.scores["a.host"]!!.fails, "A 失败计数在卡")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 12：末道失败同样回报（onRouteFailed 在最后一线路失败时也触发）──
    @Test
    fun lastRouteFailureAlsoReports() = runBlocking {
        val bytes = ByteArray(80_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            val target = dir.resolve("app.apk")
            val failed = mutableListOf<String>()
            val src = FakeSource(mapOf(urls[0] to Script(bytes, httpCode = 500)))
            val err =
                kotlin.test.assertFailsWith<Exception> {
                    UpdateDownloader.download(
                        src, listOf(urls[0]), target,
                        "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                        onRouteFailed = { u -> failed.add(u) },
                    )
                }
            assertTrue(err is DownloadHttpStatusException, "末道 HTTP 500 如实上抛")
            assertEquals(listOf(urls[0]), failed, "末道失败同样回报——下次排序该线路已降权")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 13：速度短暂抖动（15s 窗口内 ≥ 64KB）→ 不切换（停滞闸防抖保留）──
    @Test
    fun briefSlowdownDoesNotSwitch() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val dir = tempDir()
        val clock = Clock()
        try {
            val target = dir.resolve("app.apk")
            val failed = mutableListOf<String>()
            val src = FakeSource(mapOf(urls[0] to Script(bytes, chunkDelayMs = 3_000)), clock)
            val file =
                UpdateDownloader.download(
                    src, listOf(urls[0]), target,
                    "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> },
                    clock = { clock.now },
                    onRouteFailed = { u -> failed.add(u) },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            assertEquals(1, src.requests.size, "抖动期间不切换——单源完成")
            assertEquals(0, failed.size, "成功下载零失败回报")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 14：持续停滞 → 切换 + 失败线路回报 + 断点保留 ──
    @Test
    fun persistentStallSwitchesAndReportsFailure() = runBlocking {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val dir = tempDir()
        val clock = Clock()
        try {
            val target = dir.resolve("app.apk")
            val failed = mutableListOf<String>()
            val src =
                FakeSource(
                    mapOf(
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
                    onRouteFailed = { u -> failed.add(u) },
                )
            assertTrue(file.readBytes().contentEquals(bytes))
            assertTrue(src.requests.any { it.first == urls[1] && it.second > 0 }, "停滞后换道 + 断点续传")
            assertEquals(listOf(urls[0]), failed, "停滞线路 A 被回报降权")
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── Test 15：单 URL → 直通零排序开销 ──
    @Test
    fun singleUrlPassesThrough() {
        val store = FakeScoreStore(mapOf("a.host" to RouteScore(emaKbps = 5, updatedAt = now)))
        val ordered = MirrorRoutePlanner.order(listOf(urls[0]), store, { now }) {}
        assertEquals(listOf(urls[0]), ordered)
    }

    // ── Test 16：重复 URL → 保序去重 ──
    @Test
    fun duplicateUrlsAreDeduped() {
        val withDup = listOf(urls[0], urls[1], urls[0], urls[0], urls[2])
        assertEquals(listOf(urls[0], urls[1], urls[2]), MirrorRoutePlanner.dedupe(withDup))
        val ordered = MirrorRoutePlanner.order(withDup, FakeScoreStore(), { now }) {}
        assertEquals(listOf(urls[0], urls[1], urls[2]), ordered)
    }

    // ── Test 17：排序日志脱敏——绝不落完整 URL ──
    @Test
    fun orderLogsNeverContainFullUrl() {
        val logs = mutableListOf<String>()
        val store = FakeScoreStore(mapOf("b.host" to RouteScore(emaKbps = 8_192, updatedAt = now)))
        MirrorRoutePlanner.order(urls, store, { now }) { logs.add(it) }
        assertTrue(logs.isNotEmpty())
        logs.forEach { msg ->
            urls.forEach { url -> assertFalse(msg.contains(url), "日志泄露完整 URL：$msg") }
        }
        assertTrue(logs.any { it.contains("b.host") }, "域名标识在场（可读且脱敏）")
    }

    // ── Test 18：Range 不支持 → 200 回退完整下载不破坏流程（续传契约保留）──
    @Test
    fun rangeUnsupportedRouteStillCompletes() = runBlocking {
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        val dir = tempDir()
        try {
            val target = dir.resolve("app.apk")
            val broken =
                FakeSource(mapOf(urls[0] to Script(bytes, throwAtChunk = 1, ex = SocketException("reset"))))
            kotlin.test.assertFailsWith<Exception> {
                UpdateDownloader.download(broken, listOf(urls[0]), target, "f:1", sha(bytes), bytes.size.toLong(), {}, { _, _ -> })
            }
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
}
