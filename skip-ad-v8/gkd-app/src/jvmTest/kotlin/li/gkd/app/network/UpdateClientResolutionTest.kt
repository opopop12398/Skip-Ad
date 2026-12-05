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

    /** ── 事故复现：v8.0.7 生产逻辑（git tag v8.0.7 UpdateClient.fetchUpdate，逐字复刻）── */
    private suspend fun fetchUpdateV807FirstSuccess(sources: List<String>): NewVersion {
        var lastError: Exception? = null
        for (source in sources) {
            try {
                val manifest =
                    NetworkClients.updateClient
                        .get(source) { expectSuccess = true }
                        .body<NewVersion>()
                return manifest.validated(META.appId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("no update source configured")
    }

    @Test
    fun v807RegressionReproduced() = runBlocking {
        // 场景 = 2026-11-27 线上实录：cdn.jsdelivr(87100 陈旧) → gcore(87100 陈旧)
        // → raw(88000 新鲜)。v8.0.7（87100）用户检查更新。
        val s = LocalServer()
        s.json("/stale-a", manifestJson("8.0.7", 87100, "https://example.com/a.apk"))
        s.json("/stale-b", manifestJson("8.0.7", 87100, "https://example.com/b.apk"))
        s.json("/fresh", manifestJson("8.0.8", 88000, "https://example.com/c.apk"))
        s.start()
        try {
            // v8.0.7 真实逻辑：首个成功源即返回 → 拿到陈旧 87100。
            val v807Result =
                fetchUpdateV807FirstSuccess(
                    listOf("${s.base}/stale-a", "${s.base}/stale-b", "${s.base}/fresh"),
                )
            assertEquals(87100, v807Result.versionCode)
            // 判定处（UpdateStatus.checkUpdate）：87100 <= 87100 → 误判「已是最新」。
            assertTrue(v807Result.versionCode <= 87100, "v8.0.7 客户端必须在此场景下误判为已是最新（缺陷复现）")
        } finally {
            s.stop()
        }
    }

    @Test
    fun staleMainChainDiscoversFromFreshLaterSource() = runBlocking {
        // 同场景，新策略：陈旧源绝不单独构成「已是最新」结论，后续新鲜源接管。
        // v8.2.4 相内并行：三源同时发出——陈旧源的存在不再占用「轮到新鲜源」
        // 的时间（串行时代的排队等待结构性消灭）。/fresh 延 400ms 让兄弟
        // 请求先行完成，计数断言确定性成立。
        val s = LocalServer()
        s.json("/stale-a", manifestJson("8.0.7", 87100, "https://example.com/a.apk"))
        s.json("/stale-b", manifestJson("8.0.7", 87100, "https://example.com/b.apk"))
        s.json("/fresh", manifestJson("8.0.8", 88000, "https://example.com/c.apk"), delayMs = 400)
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 87100,
                    mainChannels =
                        listOf(s.channel("/stale-a"), s.channel("/stale-b"), s.channel("/fresh")),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88000, result.versionCode)
            assertEquals("8.0.8", result.versionName)
            // v8.1.5：清单渠道 publishedAt 透传（版本页记录自愈——桥把
            // publishedAt 交给页面，记录日期来自本版清单时间戳）。
            assertEquals("2026-11-27T00:00:00Z", result.publishedAt)
            // 全部主源都已发出（并行下同刻发出；陈旧源不阻断新鲜源）。
            assertEquals(
                3,
                s.counter.count("/stale-a") +
                    s.counter.count("/stale-b") +
                    s.counter.count("/fresh"),
            )
        } finally {
            s.stop()
        }
    }

    @Test
    fun unreachablePrimaryFallsBackToBackup() = runBlocking {
        val s = LocalServer()
        s.json("/primary", "unavailable", 503)
        s.json("/backup", manifestJson("8.0.8", 88000, "https://example.com/c.apk"))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 87100,
                    mainChannels = listOf(s.channel("/primary"), s.channel("/backup")),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88000, result.versionCode)
        } finally {
            s.stop()
        }
    }

    @Test
    fun tagChainRescuesWhenMainStale() = runBlocking {
        // @main 全部陈旧（88000 ≤ 当前 88000）→ @tag 不可变键链发现 88100。
        val s = LocalServer()
        s.json("/main-stale", manifestJson("8.0.8", 88000, "https://example.com/m.apk"))
        s.json("/tag-v8.0.10", manifestJson("8.0.10", 88100, "https://example.com/t.apk"))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/main-stale")),
                    tagChannels = listOf(s.channel("/tag-v8.0.10")),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88100, result.versionCode)
        } finally {
            s.stop()
        }
    }

    @Test
    fun apiFallbackRescuesWhenStaleOrMissing() = runBlocking {
        val s = LocalServer()
        s.json("/main-stale", manifestJson("8.0.8", 88000, "https://example.com/m.apk"))
        s.json("/api", releaseApiJson(88100))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/main-stale")),
                    tagChannels = emptyList(),
                    apiChannels = listOf(UpdateChannel.ReleaseApi("api", "${s.base}/api")),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88100, result.versionCode)
            assertEquals("v9.9.9", result.releaseTag)
            assertEquals("https://example.com/adshield-v9.9.9.apk", result.apkUrl)
            assertEquals("1".repeat(64), result.apkSha256)
        } finally {
            s.stop()
        }
    }

    @Test
    fun allChannelsFailThrowsInsteadOfFakingLatest() = runBlocking {
        val s = LocalServer()
        s.json("/down-1", "unavailable", 503)
        s.json("/down-2", "unavailable", 503)
        s.start()
        try {
            val error =
                assertFailsWith<ResponseException> {
                    UpdateResolution.resolveLatest(
                        currentVersionCode = 87100,
                        mainChannels = listOf(s.channel("/down-1"), s.channel("/down-2")),
                        tagChannels = listOf(s.channel("/down-2")),
                        apiChannels = listOf(s.channel("/down-2")),
                        fetch = { UpdateClient.fetchChannel(it) },
                    )
                }
            assertTrue(error.response.status.value == 503)
        } finally {
            s.stop()
        }
    }

    @Test
    fun alreadyLatestRequiresProbingEveryChannel() = runBlocking {
        // v8.0.8 客户端 × 8.0.8 服务端：全部通道一致返回当前版本 → 诚实「暂无更新」。
        // 且结论必须建立在全通道探测之上（计数断言），而非首个成功源。
        val s = LocalServer()
        for (path in listOf("/m1", "/m2", "/tag", "/api")) {
            s.json(path, manifestJson("8.0.8", 88000, "https://example.com/x.apk"))
        }
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/m1"), s.channel("/m2")),
                    tagChannels = listOf(s.channel("/tag")),
                    apiChannels = listOf(s.channel("/api")),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88000, result.versionCode)
            assertTrue(result.versionCode <= 88000, "必须得出「暂无更新」而非伪装失败")
            for (path in listOf("/m1", "/m2", "/tag", "/api")) {
                assertEquals(1, s.counter.count(path), "$path must be probed exactly once")
            }
        } finally {
            s.stop()
        }
    }

    @Test
    fun earlyExitKeepsFastPathOnDiscovery() = runBlocking {
        // 发现更新立即返回（快路径语义与 8.0.x 一致）。
        // v8.1.9 @tag 链前置：tag 链先行探测（/tag-never 计 1 次），命中
        // 「无更新」后才轮到 @main 链。
        // v8.2.4 相内并行：@main 相内兄弟（/never）与发现源（/update）同刻
        // 发出——兄弟可能已在途中（计数 ≤1，不再断言 0）；但发现后的
        // 【后续相】（API 链）确定性零请求。
        val s = LocalServer()
        s.json("/update", manifestJson("8.0.9", 88100, "https://example.com/u.apk"))
        s.json("/never", manifestJson("8.0.8", 88000, "https://example.com/n.apk"))
        s.json("/tag-never", manifestJson("8.0.8", 88000, "https://example.com/tn.apk"))
        s.start()
        try {
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/update"), s.channel("/never")),
                    tagChannels = listOf(s.channel("/tag-never")),
                    apiChannels = listOf(s.channel("/never")),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            assertEquals(88100, result.versionCode)
            assertTrue(
                s.counter.count("/never") <= 1,
                "并行兄弟至多被探测一次（发现后立即取消）",
            )
            assertEquals(1, s.counter.count("/tag-never"), "@tag 链前置先行探测恰一次")
        } finally {
            s.stop()
        }
    }

    /**
     * v8.2.4 相内并行实效验证（用户实锤「进 app 版本通知得好大一会才弹」）：
     * 串行链下排在首位的是个慢源（2.5s 才回陈旧清单）时，发现更新要等
     * 它超时/完成才轮到快源——总耗时 ≥ 2.5s。并行下快源毫秒级胜出、慢源
     * 被取消：总耗时 < 2s（断言留足余量防 CI 抖动，但必须显著小于慢源
     * 串行耗时）。
     */
    @Test
    fun parallelPhaseDiscoveryNotBlockedBySlowSibling() = runBlocking {
        val s = LocalServer()
        s.json("/slow-stale", manifestJson("8.0.8", 88000, "https://example.com/s.apk"), delayMs = 2500)
        s.json("/fast-update", manifestJson("8.0.9", 88100, "https://example.com/f.apk"))
        s.start()
        try {
            val start = System.currentTimeMillis()
            val result =
                UpdateResolution.resolveLatest(
                    currentVersionCode = 88000,
                    mainChannels = listOf(s.channel("/slow-stale"), s.channel("/fast-update")),
                    tagChannels = emptyList(),
                    apiChannels = emptyList(),
                    fetch = { UpdateClient.fetchChannel(it) },
                )
            val elapsed = System.currentTimeMillis() - start
            assertEquals(88100, result.versionCode)
            assertTrue(
                elapsed < 2000,
                "并行发现不得被慢兄弟阻塞（实测 ${elapsed}ms；串行语义下 ≥2500ms）",
            )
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
            assertEquals("https://example.com/correct.apk", result.apkUrl, "必须采纳 @tag 不可变键清单，绝不被毒 @main 清单锁定")
            assertEquals(0, s.counter.count("/main-poisoned"), "@tag 先行命中后不得再探测 @main 毒缓存")
        } finally {
            s.stop()
        }
    }

    @Test
    fun candidateTagsCoverNextReleaseSteps() {
        // v2.1.4：重启阶梯补 v2.1.4 档（新系列最新版作为旧系列客户端落点）
        assertEquals(
            listOf("v8.0.10", "v8.1.0", "v8.1.1", "v8.2.0") + listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.2.0"),
            UpdateResolution.candidateTags("8.0.9"),
        )
        assertEquals(
            listOf("v7.15.15", "v7.16.0", "v7.16.1", "v7.17.0") + listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.2.0"),
            UpdateResolution.candidateTags("7.15.14"),
        )
        // v8.3.0：垃圾输入回落重启档（而非空——8.x 旧客户端 malformed 版本名
        // 仍能探到 v2.1.0 重启线）
        assertEquals(
            listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.2.0"),
            UpdateResolution.candidateTags("garbage"),
        )
        assertEquals(
            listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.2.0"),
            UpdateResolution.candidateTags("8"),
        )
    }

    @Test
    fun candidateTagsCoverVersionRestartLadder() {
        // v8.3.0 版本号重启阶梯：8.x 及以下必须补 v2.1.0 档（@tag 前置链
        // 探不到重启版本 = §5.5.4 步长断裂——旧客户端永远只能靠 @main 兜底）
        assertTrue(UpdateResolution.candidateTags("8.2.10").containsAll(listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.2.0")))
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
