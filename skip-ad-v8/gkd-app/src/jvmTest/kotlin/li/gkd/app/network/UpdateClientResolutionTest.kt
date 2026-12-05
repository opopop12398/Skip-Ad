package li.gkd.app.network

import com.sun.net.httpserver.HttpServer
import io.ktor.client.call.body
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import li.gkd.app.META

/**
 * v8.0.9 更新解析策略专项测试（2026-11-27 事故：v8.0.7 用户检测不到 v8.0.8）。
 *
 * 独立于应用生命周期——解析策略是纯函数，通道用本地 HTTP 服务器仿真。 矩阵覆盖：
 * - 旧客户端(87100) × 服务端新版(88000)：陈旧 CDN 在前、新鲜源在后 → 必须发现更新
 * - 新客户端(88000) × 服务端同版(88000)：全源一致 → 诚实返回「暂无更新」（versionCode == 当前）
 * - 主源全部不可达 → @tag 不可变键链接管
 * - @main/@tag 全部陈旧/不可达 → GitHub API 兜底接管
 * - 所有源全部不可达 → 抛出失败（绝不伪装「已是最新」）
 */
class UpdateClientResolutionTest {
    private fun manifestJson(versionName: String, versionCode: Int, apkUrl: String) =
        """{"schemaVersion":1,"versionName":"$versionName","versionCode":$versionCode,""" +
            """"releaseTag":"v$versionName","releaseNotes":"notes of $versionName",""" +
            """"publishedAt":"2026-11-27T00:00:00Z","apkUrl":"$apkUrl",""" +
            """"apkFileName":"adshield-v$versionName.apk","apkSha256":"${"0".repeat(64)}",""" +
            """"apkSize":1}"""

    private fun releaseApiJson(versionCode: Int) =
        """{"tag_name":"v9.9.9","name":"release","published_at":"2026-11-30T04:18:28Z",""" +
            """"body":"## 版本信息\n- versionName：9.9.9\nversionCode: $versionCode\n",""" +
            """"assets":[{"name":"adshield-v9.9.9.apk","size":42,""" +
            """"browser_download_url":"https://example.com/adshield-v9.9.9.apk",""" +
            """"digest":"sha256:${"1".repeat(64)}"}]}"""

    /** 各路径请求计数（早退出/全探测断言用）。 */
    private class Counter {
        val hits = ConcurrentHashMap<String, AtomicInteger>()

        fun hit(path: String) = hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()

        fun count(path: String) = hits[path]?.get() ?: 0
    }

    private class LocalServer {
        val counter = Counter()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val handlers = mutableMapOf<String, (com.sun.net.httpserver.HttpExchange) -> Unit>()
        val base = "http://127.0.0.1:${server.address.port}"

        init {
            // v8.2.4：多线程 executor——更新链已改相内并行探测（probePhase），
            // 单线程 HttpServer 会把并行请求在服务端串行化（慢 handler 阻塞
            // 全部兄弟），并行/早退语义无法测真。
            server.executor =
                java.util.concurrent.Executors.newFixedThreadPool(8) { r ->
                    Thread(r, "test-http").apply { isDaemon = true }
                }
        }

        fun json(path: String, body: String, status: Int = 200, delayMs: Long = 0) {
            handlers[path] = { exchange ->
                counter.hit(path)
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, if (status == 200) bytes.size.toLong() else -1)
                if (status == 200) exchange.responseBody.use { it.write(bytes) }
                exchange.close()
            }
        }

        fun start() {
            server.createContext("/") { exchange ->
                val handler =
                    handlers[exchange.requestURI.path]
                        ?: run {
                            counter.hit(exchange.requestURI.path)
                            exchange.sendResponseHeaders(404, -1)
                            exchange.close()
                            return@createContext
                        }
                handler(exchange)
            }
            server.start()
        }

        fun stop() = server.stop(0)
    }

    private fun LocalServer.channel(path: String) =
        UpdateChannel.Manifest("$base$path", "$base$path")

    /**
     * v2.1.13 相间合流（替代 v8.2.4「发现即返回」快路径——用户实锤
     * 「无论什么版本，检查更新直接可以下载最新版本」）：@tag 相探到更新后，
     * @main/API 相【仍然全部探测】，全程取 versionCode 最大者。快路径在
     * 多步跳版时会把用户锁死在步长内的中间版本（@tag 命中 v2.1.9 即返回，
     * @main 拿着的 v2.1.12 永不被咨询——#2122「更新五六次才好」根因）。
     */
    @Test
    fun phaseMergeProbesEveryPhaseAndPicksHighest() = runBlocking {
        val s = LocalServer()
        s.json("/tag-mid", manifestJson("8.0.9", 88100, "https://example.com/tag-mid.apk"))
        s.json("/main-latest", manifestJson("8.0.10", 88200, "https://example.com/main-latest.apk"))
        s.json("/api", releaseApiJson(88300))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/main-latest")),
                    tagChannels = listOf(s.channel("/tag-mid")),
                    apiChannels = listOf(UpdateChannel.ReleaseApi("api", "${s.base}/api")),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            // 三相全部探测、取最大——一步直达最新（不是 @tag 的中间版本 88100）
            assertEquals(88300, result.versionCode)
            assertEquals("v9.9.9", result.releaseTag)
            assertEquals(1, s.counter.count("/tag-mid"), "@tag 相探测一次")
            assertEquals(1, s.counter.count("/main-latest"), "@tag 命中后 @main 相仍要探测（合流）")
            assertEquals(1, s.counter.count("/api"), "@main 之后 API 相仍要探测（合流）")
        } finally {
            s.stop()
        }
    }

    /**
     * v2.1.13 相内全等实效验证（废除「发现即取消兄弟」快路径）：慢源（2.5s）
     * 携带【更高】版本清单时，必须等到它完成并采纳——先完成的快源（中间版本）
     * 不得锁死裁决。并行收益保留：总耗时 ≈ 最慢单源，远小于串行总和。
     */
    @Test
    fun slowSiblingWithHigherVersionMustBeAwaited() = runBlocking {
        val s = LocalServer()
        s.json("/fast-mid", manifestJson("8.0.9", 88100, "https://example.com/f.apk"))
        s.json("/slow-latest", manifestJson("8.0.10", 88200, "https://example.com/s.apk"), delayMs = 2500)
        s.start()
        try {
            val start = System.currentTimeMillis()
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/fast-mid"), s.channel("/slow-latest")),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            val elapsed = System.currentTimeMillis() - start
            assertEquals(88200, result.versionCode, "慢源携带更高版本时必须等到并采纳（不得被快源的中间版本锁死）")
            assertTrue(
                elapsed < 4000,
                "全等耗时 ≈ 最慢单源（实测 ${elapsed}ms；串行语义下两源耗时将叠加）",
            )
            assertEquals(1, s.counter.count("/fast-mid"))
            assertEquals(1, s.counter.count("/slow-latest"), "快源先完成也不得取消慢源（全等语义）")
        } finally {
            s.stop()
        }
    }

    /**
     * v2.1.13 核心场景（用户实锤「无论什么版本，检查更新直接可以下载最新版本」
     * ——#2122「更新五六次才好」终结）：v2.1.8 (90300) 存量用户检查更新，
     * @tag 相探到步长内中间版本 v2.1.9 (90400)，@main 相的最新清单是
     * v2.1.12 (90700)——必须一步直达 v2.1.12，而不是让用户逐级爬升
     * v2.1.9→2.1.10→2.1.11→2.1.12 四连更。
     */
    @Test
    fun multiStepJumpResolvesToLatestVersion() = runBlocking {
        val s = LocalServer()
        s.json("/tag-v2.1.9", manifestJson("2.1.9", 90400, "https://example.com/v219.apk"))
        s.json("/main-latest", manifestJson("2.1.12", 90700, "https://example.com/v2112.apk"))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 90300,
                    mainChannels = listOf(s.channel("/main-latest")),
                    tagChannels = listOf(s.channel("/tag-v2.1.9")),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(90700, result.versionCode, "多步跳版必须一步直达最新版 v2.1.12（不是 @tag 的 v2.1.9）")
            assertEquals("2.1.12", result.versionName)
        } finally {
            s.stop()
        }
    }

    /**
     * v2.1.13 相内陈旧快源免疫：@main 相内陈旧 CDN（无延迟、先返回 v2.1.9
     * 中间清单）与新鲜源（延迟 400ms、v2.1.12 最新清单）并存——旧快路径
     * 「首个 versionCode > 当前即返回」会锁定 v2.1.9；全等语义等新鲜源
     * 到场后取最大。
     */
    @Test
    fun staleFastSourceDoesNotLockIntermediateVersion() = runBlocking {
        val s = LocalServer()
        s.json("/main-stale-fast", manifestJson("2.1.9", 90400, "https://example.com/stale.apk"))
        s.json("/main-fresh-slow", manifestJson("2.1.12", 90700, "https://example.com/fresh.apk"), delayMs = 400)
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 90300,
                    mainChannels = listOf(s.channel("/main-stale-fast"), s.channel("/main-fresh-slow")),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(90700, result.versionCode, "相内必须等全部完成取最大（先到的陈旧中间版本不得锁死）")
            assertEquals("https://example.com/fresh.apk", result.apkUrl)
        } finally {
            s.stop()
        }
    }

    /**
     * v8.2.5 通道级超时不炸相（弱网真实形态：域名连得上但 6s 不出块）。
     * Ktor HttpTimeout 的 requestTimeout 内部即 withTimeout——抛出的
     * TimeoutCancellationException 是 CancellationException 家族；若不区分
     * 「作用域取消」与「通道超时」，单个挂死域名会炸掉整个 probePhase
     * （coroutineScope 子失败即整体失败），用户侧表现为「检查更新失败」
     * 而非拿到健康源的结论。本测试以 withTimeout 复刻 Ktor 超时语义
     * （协程仍活着 + CancellationException 家族异常），断言：挂死通道降级
     * 为失败记录，健康源的「暂无更新」结论照常得出。
     */
    @Test
    fun channelLevelTimeoutDoesNotKillPhase() = runBlocking {
        val s = LocalServer()
        s.json("/fresh-no-update", manifestJson("8.0.8", 88000, "https://example.com/n.apk"))
        s.start()
        val failures = mutableListOf<Pair<String, Exception>>()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels =
                        listOf(
                            UpdateChannel.Manifest("hang", "https://hang.invalid/latest.json"),
                            s.channel("/fresh-no-update"),
                        ),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { ch ->
                        if (ch.id == "hang") {
                            // 复刻 Ktor requestTimeout：withTimeout 到点抛
                            // TimeoutCancellationException（本协程未被取消）
                            kotlinx.coroutines.withTimeout(300) {
                                kotlinx.coroutines.delay(10_000)
                                error("unreachable")
                            }
                            @Suppress("UNREACHABLE_CODE")
                            error("never")
                        }
                        UpdateClient.fetchChannel(ch)
                    },
                    logFailure = { ch, e -> failures.add(ch.id to e) },
                )
            assertEquals(88000, result.versionCode, "挂死通道不得阻止健康源给出「暂无更新」结论")
            assertTrue(failures.any { it.first == "hang" }, "挂死通道必须落失败记录（可诊断）")
        } finally {
            s.stop()
        }
    }

    /**
     * v8.1.9 事故复现（2026-11-30 错签分发事故——「重新下载更新还是这个问题」）：
     *
     * jsDelivr @main 解析层缓存超长且 purge 无效：首发错签期（09:45-10:20）
     * 的毒清单（versionCode 89000、SHA=错签 APK）被 cdn 域回放给全体用户，
     * 快路径 89000 > 88900 立即胜出锁定，用户反复下载错签字节反复安装
     * 失败 -7，@tag/API 链永不探测——用户侧无法自救。
     *
     * @tag 前置后：v8.1.8 tag 清单（发布时冻结、不可变、官方签名 SHA）
     * 先行胜出，毒 @main 清单根本不会被采纳。
     */
    @Test
    fun tagFirstChainImmuneToPoisonedMainCache() = runBlocking {
        val s = LocalServer()
        // 毒清单：同 versionCode 但指向错签 APK（apkUrl 区分毒/正确）。
        s.json("/main-poisoned", manifestJson("8.1.8", 89000, "https://example.com/poisoned.apk"))
        // @tag 清单：同版本号，指向官方重建 APK。
        s.json("/tag-v8.1.8", manifestJson("8.1.8", 89000, "https://example.com/correct.apk"))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88900,
                    mainChannels = listOf(s.channel("/main-poisoned")),
                    tagChannels = listOf(s.channel("/tag-v8.1.8")),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(89000, result.versionCode)
            assertEquals("https://example.com/correct.apk", result.apkUrl, "同分时 @tag 不可变键清单优先——毒 @main 清单不得覆盖")
            // v2.1.13 相间合流：@main 相照常探测（防多步跳版锁死中间版本），
            // 免疫保障从「零请求」改为「同分不覆盖」——@tag 相先行裁决，后续
            // 相仅在 versionCode 严格更高时才胜出。
            assertEquals(1, s.counter.count("/main-poisoned"), "@main 毒缓存被探测但结果不被其锁定")
        } finally {
            s.stop()
        }
    }

    @Test
    fun candidateTagsCoverNextReleaseSteps() {
        // v2.1.4：重启阶梯补 v2.1.4 档（新系列最新版作为旧系列客户端落点）
        assertEquals(
            listOf("v8.0.10", "v8.1.0", "v8.1.1", "v8.2.0") + listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0"),
            UpdateResolution.candidateTags("8.0.9"),
        )
        assertEquals(
            listOf("v7.15.15", "v7.16.0", "v7.16.1", "v7.17.0") + listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0"),
            UpdateResolution.candidateTags("7.15.14"),
        )
        // v8.3.0：垃圾输入回落重启档（而非空——8.x 旧客户端 malformed 版本名
        // 仍能探到 v2.1.0 重启线）
        assertEquals(
            listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0"),
            UpdateResolution.candidateTags("garbage"),
        )
        assertEquals(
            listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0"),
            UpdateResolution.candidateTags("8"),
        )
    }

    @Test
    fun candidateTagsCoverVersionRestartLadder() {
        // v8.3.0 版本号重启阶梯：8.x 及以下必须补 v2.1.0 档（@tag 前置链
        // 探不到重启版本 = §5.5.4 步长断裂——旧客户端永远只能靠 @main 兜底）
        assertTrue(UpdateResolution.candidateTags("8.2.10").containsAll(listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0")))
        assertTrue(UpdateResolution.candidateTags("8.1.3").contains("v2.1.0"))
        assertTrue(UpdateResolution.candidateTags("7.15.4").contains("v2.1.0"))
        // 已在 2.x：正常步长天然覆盖，不补位（无自身档浪费探测）
        assertEquals(
            listOf("v2.1.1", "v2.2.0", "v2.2.1", "v2.3.0"),
            UpdateResolution.candidateTags("2.1.0"),
        )
        assertEquals(
            listOf("v2.1.3", "v2.2.0", "v2.2.1", "v2.3.0"),
            UpdateResolution.candidateTags("2.1.2"),
        )
    }

    @Test
    fun parseGithubReleaseRequiresExplicitVersionCodeLine() {
        val parsed = UpdateClient.parseGithubRelease(releaseApiJson(88100))
        assertEquals(88100, parsed?.versionCode)
        assertEquals("9.9.9", parsed?.versionName)
        assertEquals("1".repeat(64), parsed?.apkSha256)
        assertEquals(42L, parsed?.apkSize)
        // v8.1.5：发布时间透传（版本页记录自愈）——releases 的 published_at
        // 必须解析到 NewVersion.publishedAt。
        assertEquals("2026-11-30T04:18:28Z", parsed?.publishedAt)
        // 正文无「versionCode: N」行（7.x 历史正文）→ 通道不可用。
        assertNull(
            UpdateClient.parseGithubRelease(
                """{"tag_name":"v7.15.14","body":"旧版正文","assets":[]}""",
            ),
        )
        // 无 apk 资产 → 通道不可用。
        assertNull(
            UpdateClient.parseGithubRelease(
                """{"tag_name":"v8.0.9","body":"versionCode: 88100\\n","assets":[]}""",
            ),
        )
    }

    @Test
    fun downloadFirstAvailableFallsBackToMirror() = runBlocking {
        val bytes = ByteArray(131_072) { (it % 251).toByte() }
        val sha =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                "%02x".format(it)
            }
        val s = LocalServer()
        s.json("/gone", "unavailable", 503)
        s.handlers["/mirror.apk"] = { exchange ->
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        s.start()
        val dir =
            File.createTempFile("upd", "").let {
                it.delete()
                it.mkdirs()
                it
            }
        try {
            val file = dir.resolve("download.apk")
            var progress = 0f
            val logged = mutableListOf<String>()
            UpdateClient.downloadFirstAvailableWith(
                listOf("${s.base}/gone", "${s.base}/mirror.apk"),
                file,
                bytes.size.toLong(),
                sha,
                progress = { progress = it },
                logFailure = { op, _ -> logged.add(op) },
            )
            assertContentEquals(bytes, file.readBytes())
            assertEquals(1f, progress)
            // v8.1.7 起下载器日志脱敏：只记域名标识（label），绝不落完整 URL
            // （path/query 可能携带令牌）。断言与脱敏语义对齐。
            assertEquals(
                listOf("Update download source failed: ${s.base.substringAfter("//")}"),
                logged,
            )
        } finally {
            s.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadFirstAvailableAllFailThrowsAndDeletesFile() = runBlocking {
        val s = LocalServer()
        s.json("/gone-1", "unavailable", 503)
        s.json("/gone-2", "unavailable", 503)
        s.start()
        val dir =
            File.createTempFile("upd", "").let {
                it.delete()
                it.mkdirs()
                it
            }
        try {
            val file = dir.resolve("download.apk")
            val logged = mutableListOf<String>()
            assertFailsWith<Exception> {
                UpdateClient.downloadFirstAvailableWith(
                    listOf("${s.base}/gone-1", "${s.base}/gone-2"),
                    file,
                    0,
                    null,
                    progress = {},
                    logFailure = { op, _ -> logged.add(op) },
                )
            }
            assertTrue(!file.exists(), "失败后不得残留坏档")
            assertEquals(2, logged.size, "全部失败源都要有失败记录（可诊断）")
        } finally {
            s.stop()
            dir.deleteRecursively()
        }
    }

    /**
     * v8.1.2 历史客户端兼容矩阵（任务 Case 1–7）：任何旧版本客户端都必须
     * 从【最新正式清单】发现自己与最新版的关系——不按当前版本选择历史清单。
     *
     * 服务端只提供一份 latest manifest（@main），全部客户端世代直取该清单：
     * - Case 1–5（v7.15.14 / v8.0.7 / v8.0.9 / v8.1.0 / v8.1.1，服务器 v8.1.2/88400）
     *   → 发现新版本 88400
     * - Case 6（v8.1.2 = 服务器 v8.1.2）→ 诚实「已是最新」（88400 ≤ 88400）
     * - Case 7（服务器出现 v8.1.3/88500，客户端仍是 v7.x）→ 发现 88500（不得只看到 88400）
     */
    @Test
    fun historicalClientMatrixResolvesAgainstSingleLatestManifest() = runBlocking {
        suspend fun resolveAgainst(
            server: LocalServer,
            currentVersionCode: Int,
            latestPath: String,
        ): NewVersion =
            UpdateResolution.resolveLatest(
                currentVersionCode = currentVersionCode,
                mainChannels = listOf(server.channel(latestPath)),
                tagChannels = emptyList(),
                apiChannels = emptyList(),
                fetch = { UpdateClient.fetchChannel(it) },
            )

        // 单一 latest manifest = v8.1.2/88400（任何客户端都读同一份）
        val s = LocalServer()
        s.json("/latest", manifestJson("8.1.2", 88400, "https://example.com/v812.apk"))
        s.start()
        try {
            // Case 1–5：历史客户端发现 v8.1.2（无论相隔多少代）
            for (current in listOf(71514, 87100, 88100, 88200, 88300)) {
                val result = resolveAgainst(s, current, "/latest")
                assertTrue(
                    result.versionCode > current,
                    "v$current 客户端必须从最新清单发现 v8.1.2（实得 ${result.versionCode}）",
                )
                assertEquals(88400, result.versionCode)
            }
            // Case 6：同版客户端诚实「已是最新」（返回 best 但不大于当前——判定为无更新）
            val same = resolveAgainst(s, 88400, "/latest")
            assertEquals(88400, same.versionCode)
            assertTrue(same.versionCode <= 88400, "同版不得误报有更新")
        } finally {
            s.stop()
        }

        // Case 7：服务器升级到 v8.1.3/88500——v7.x 老客户端同样直取最新清单
        val s2 = LocalServer()
        s2.json("/latest", manifestJson("8.1.3", 88500, "https://example.com/v813.apk"))
        s2.start()
        try {
            val result = resolveAgainst(s2, 71514, "/latest")
            assertEquals(88500, result.versionCode, "v7.x 客户端必须看到 v8.1.3（不得被钉死在 v8.1.2）")
        } finally {
            s2.stop()
        }
    }
}
