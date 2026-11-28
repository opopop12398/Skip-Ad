package li.gkd.app.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.settings.SettingsStorage

/**
 * v8.1.x 最快下载线路选择（feat: prefer fastest download mirror）。
 *
 * 现状（v8.1.1 起）：`UpdateClient.downloadResumable` 把 `apkUrl + apkMirrors` 按
 * Manifest 固定声明顺序交给 [UpdateDownloader] 逐源尝试。多源/Range/ETag/停滞闸/
 * 完整性闸全部在位——唯一缺口是「第一条线路」不一定是当前网络环境下实际最快的
 * （jsDelivr 域在不同运营商表现差异极大，墙内 gcore/testingcf/ghfast 各有黄金时段）。
 *
 * 本模块只优化「选择哪条线路开始下载」，不改下载器内核：
 *
 * · 候选 = apkUrl + apkMirrors 保序去重（原始 URL 永不丢弃——测速失败线路殿后保留）；
 * · 单一候选：直接下载，不探测（测速模块对单 URL 零影响）；
 * · 有最近成功线路缓存（未过期且仍在候选集）→ 缓存线路置顶，零探测零等待；
 * · 无缓存 → 并行轻量探测（每条至多 64KB 小 Range GET，非大文件试下载），
 *   吞吐为主 + 首字节为辅评分排序；全部失败 → 原样返回 Manifest 顺序（可更新性不受影响）；
 * · 探测只发生在用户主动下载更新的流程内（suspend 链，继承 IO 调度器）——
 *   启动 / AccessibilityService / 广告匹配路径零接触；
 * · 日志（download_route_probe / download_route_selected）只记域名标识与测速数值，
 *   绝不落完整 URL（path/query/token 脱敏）。
 *
 * 下载中的「不随便切换」由既有下载器保证：停滞闸（15s 窗口 < 64KB 才中止）天然
 * 滤掉速度抖动，只有严重异常（连接断开/HTTP 错误/持续停滞）才换到下一条已排序线路，
 * 且换线后 Range + .part 断点继续。
 */
object MirrorRoutePlanner {
    /** 历史最快线路缓存的保质期（6h：线路速度随时段/网络波动，不永久锁死某一条 CDN）。 */
    const val CACHE_TTL_MS: Long = 6L * 3600_000

    /** 单条线路探测预算（ms）——并行探测的最坏等待上限；探测本身用 6s 短超时清单客户端。 */
    const val PROBE_BUDGET_MS: Long = 4_500L

    /** 探测字节数（64KB：一次小 Range GET 同时验证可用性/HTTP 状态/Range 支持/首字节/实际吞吐）。 */
    const val PROBE_BYTES: Long = 64L * 1024

    /** 首字节延迟 bonus 上限（ms）：超过此值不加分。 */
    private const val LATENCY_BONUS_MAX_MS = 2_000L

    /** 首字节延迟 bonus 的吞吐当量（KB/s）——约 5% 权重：吞吐主导，延迟只在接近时定胜负。 */
    private const val LATENCY_BONUS_MAX_KBPS = 400L

    /** 保序去重（apkUrl 与 mirrors 首项重复在历史清单中真实出现过）。 */
    fun dedupe(urls: List<String>): List<String> = urls.distinct()

    /**
     * 综合评分：吞吐为主 + 首字节延迟为辅 + 可用性淘汰。
     *
     * 评分 = throughput(KB/s) + 延迟 bonus（(2000ms − latency)/2000ms × 400KB/s 当量）。
     * 例：A 2048KB/s+364=2412，B 8192KB/s+296=8488，C 4096KB/s+348=4444 → B 第一
     * （不因 A 首字节 180ms 最快而误选 A）。不可用线路返回 -1（排序前已被过滤）。
     */
    fun score(r: RouteProbeResult): Long {
        if (!r.ok) return -1L
        val latency = r.latencyMs.coerceIn(0L, LATENCY_BONUS_MAX_MS)
        val latencyBonus = (LATENCY_BONUS_MAX_MS - latency) * LATENCY_BONUS_MAX_KBPS / LATENCY_BONUS_MAX_MS
        return r.throughputKbps + latencyBonus
    }

    /**
     * 输出下载线路顺序：
     * 1. 最近成功且未过期的缓存线路（不探测，零等待）；
     * 2. 本次轻量探测最快线路；
     * 3. 其他探测可用线路（按分数）；
     * 4. 探测失败线路按原始顺序殿后（原始 URL 永不丢弃）——全部失败即原始顺序兜底。
     *
     * 任何异常路径（探测全失败/缓存读失败）都返回非空列表——测速模块异常绝不能
     * 导致「无法更新」。
     */
    suspend fun order(
        urls: List<String>,
        cache: RouteCacheStore?,
        probe: RouteProbe,
        clock: () -> Long = System::currentTimeMillis,
        log: (String) -> Unit = {},
    ): List<String> {
        val candidates = dedupe(urls)
        if (candidates.size <= 1) return candidates

        val now = clock()
        val cached = runCatching { cache?.read() }.getOrNull()
        if (cached != null &&
            cached.success &&
            cached.url in candidates &&
            now - cached.measuredAt in 0..CACHE_TTL_MS
        ) {
            val ageMinutes = (now - cached.measuredAt) / 60_000
            log(
                "download_route_selected: ${UpdateDownloader.label(cached.url)}" +
                    " (cached ${cached.throughputKbps}KB/s, measured ${ageMinutes}min ago)",
            )
            return listOf(cached.url) + candidates.filter { it != cached.url }
        }

        // 并行轻量探测：每条至多 64KB / 4.5s——总流量 ≤ 候选数 × 64KB，绝无完整 APK 试下载。
        val results =
            coroutineScope {
                candidates
                    .map { url ->
                        async {
                            withTimeoutOrNull(PROBE_BUDGET_MS) { probe.probe(url) }
                                ?: RouteProbeResult(
                                    url = url,
                                    ok = false,
                                    failKind = "PROBE_TIMEOUT",
                                )
                        }
                    }.awaitAll()
            }
        for (r in results) {
            if (r.ok) {
                log(
                    "download_route_probe: ${UpdateDownloader.label(r.url)} status=${r.httpStatus}" +
                        " latency=${r.latencyMs}ms speed=${r.throughputKbps}KB/s" +
                        " range=${if (r.rangeSupported) "ok" else "unsupported"}",
                )
            } else {
                log(
                    "download_route_probe: ${UpdateDownloader.label(r.url)} FAILED kind=${r.failKind}",
                )
            }
        }

        val usable = results.filter { it.ok }.sortedByDescending { score(it) }
        if (usable.isEmpty()) {
            log("download_route_selected: fallback manifest order (all ${results.size} probes failed)")
            return candidates
        }
        runCatching {
            usable.first().let { best ->
                cache?.write(RouteCacheEntry(best.url, best.throughputKbps, best.latencyMs, now))
            }
        }
        val ordered = usable.map { it.url } + results.filter { !it.ok }.map { it.url }
        log(
            "download_route_selected: ${UpdateDownloader.label(ordered.first())}" +
                " (1st of ${usable.size} usable, score=${score(usable.first())})",
        )
        return ordered
    }
}

/** 一次线路探测的观测结果。 */
class RouteProbeResult(
    val url: String,
    val ok: Boolean,
    /** 响应头到达耗时（连接 + TLS + 首字节请求）。 */
    val latencyMs: Long = 0,
    /** 实测下载字节数（≤ [MirrorRoutePlanner.PROBE_BYTES]）。 */
    val bytes: Long = 0,
    /** 实测下载耗时（与 [bytes] 一起推导吞吐）。 */
    val elapsedMs: Long = 0,
    /** bytes × 1000 ÷ elapsed ÷ 1024（KB/s）。 */
    val throughputKbps: Long = 0,
    /** 206 = 支持 Range；200 = 忽略 Range（线路仍可用——完整下载与 200 回退由下载器处理）。 */
    val rangeSupported: Boolean = false,
    val httpStatus: Int = 0,
    /** 失败类型（"HTTP 404" / "DNS resolution failed" / "PROBE_TIMEOUT" …——与日志摘要同源，无 URL）。 */
    val failKind: String? = null,
)

/** 可注入探测引擎（生产 [HttpRouteProbe]；测试为脚本化假实现——延迟/吞吐/异常全可控）。 */
interface RouteProbe {
    suspend fun probe(url: String): RouteProbeResult
}

/**
 * 生产探测引擎：复用 6s 短超时清单客户端（快失败口径与清单通道一致），
 * 小 Range GET（bytes=0-65535）读至多 64KB 即停——execute 作用域结束自动关闭
 * 连接（测速完立即关闭响应体）。
 */
class HttpRouteProbe(
    private val client: HttpClient = NetworkClients.updateClient,
    private val clock: () -> Long = System::currentTimeMillis,
) : RouteProbe {
    override suspend fun probe(url: String): RouteProbeResult {
        val started = clock()
        return try {
            client.prepareGet(url) {
                expectSuccess = false
                header(HttpHeaders.Range, "bytes=0-${MirrorRoutePlanner.PROBE_BYTES - 1}")
                header(HttpHeaders.CacheControl, "no-cache")
            }.execute { response ->
                val latency = (clock() - started).coerceAtLeast(1)
                val code = response.status.value
                if (code >= 400) {
                    return@execute RouteProbeResult(
                        url = url,
                        ok = false,
                        latencyMs = latency,
                        httpStatus = code,
                        failKind = "HTTP $code",
                    )
                }
                val channel = response.bodyAsChannel()
                var received = 0L
                val buffer = ByteArray(16 * 1024)
                val bodyStart = clock()
                while (received < MirrorRoutePlanner.PROBE_BYTES) {
                    val want = (MirrorRoutePlanner.PROBE_BYTES - received).toInt().coerceAtMost(buffer.size)
                    val n = channel.readAvailable(buffer, 0, want)
                    if (n <= 0) break
                    received += n
                }
                val elapsed = (clock() - bodyStart).coerceAtLeast(1)
                if (received <= 0L) {
                    RouteProbeResult(url = url, ok = false, latencyMs = latency, httpStatus = code, failKind = "EMPTY_BODY")
                } else {
                    RouteProbeResult(
                        url = url,
                        ok = true,
                        latencyMs = latency,
                        bytes = received,
                        elapsedMs = elapsed,
                        throughputKbps = received * 1000 / elapsed / 1024,
                        rangeSupported = code == 206,
                        httpStatus = code,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RouteProbeResult(url = url, ok = false, failKind = networkFailureSummary(e) ?: e.javaClass.simpleName)
        }
    }
}

/** 历史最快线路缓存条目（轻量持久化，JSON）。 */
@Serializable
data class RouteCacheEntry(
    val url: String,
    val throughputKbps: Long = 0,
    val latencyMs: Long = 0,
    val measuredAt: Long,
    val success: Boolean = true,
)

/** 线路缓存读写接口（生产为设置目录 JSON 文件；测试为内存实现）。 */
interface RouteCacheStore {
    fun read(): RouteCacheEntry?

    fun write(entry: RouteCacheEntry)

    /** 下载失败后立即失效——缓存线路失败时绝不恋战，下次重新探测。 */
    fun invalidate()
}

/** 生产缓存：FileSettingsStorage 同款原子写（download_route_cache.json，与设置存储同生命周期）。 */
class SettingsRouteCacheStore(
    private val storage: SettingsStorage,
) : RouteCacheStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    override fun read(): RouteCacheEntry? {
        val text = runCatching { storage.read(FILE) }.getOrNull() ?: return null
        if (text.isBlank()) return null
        return runCatching { json.decodeFromString<RouteCacheEntry>(text) }.getOrNull()
    }

    override fun write(entry: RouteCacheEntry) {
        runCatching { storage.writeAtomically(FILE, json.encodeToString(RouteCacheEntry.serializer(), entry)) }
    }

    override fun invalidate() {
        runCatching { storage.writeAtomically(FILE, "") }
    }

    private companion object {
        const val FILE = "download_route_cache.json"
    }
}
