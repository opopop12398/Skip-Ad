package li.gkd.app.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.logging.LogUtils

/** 下载源返回异常 HTTP 状态（4xx/5xx）——独立类型便于日志摘要（HTTP N）与 UI 分类。 */
class DownloadHttpStatusException(val code: Int) : IOException("HTTP $code（下载源返回异常状态）")

/** 下载速度长期低于阈值的主动中止（「长时间没有进度」的治理）。 */
class DownloadStallException(
    val windowMs: Long,
    val receivedInWindow: Long,
) : IOException("下载速度过慢（${windowMs / 1000}s 内仅 ${receivedInWindow / 1024}KB），已切换下载源") {
    override val message: String
        get() = super.message ?: ""
}

/**
 * v8.1.7 慢而未停滞的主动换道（用户指令「测试通道速度，自动切换最优的通道」）。
 *
 * 停滞闸（15s < 64KB ≈ 4.3KB/s）只能治理「几乎不动」的连接；20–60KB/s 的
 * 「慢而未停滞」线路会拖完全程（3.7MB 要 1–3 分钟）而不触发任何治理——
 * 这正是用户感知「测速优化没生效」的主场景。慢速道：30s 窗口均值低于
 * 64KB/s 且仍有更优候选时主动换道（断点不丢，下一线路 Range 续传）。
 * v2.1.54：新增可选 [detail]——多源会话「兄弟工人已被判定慢线」时让段用，
 * 文案不带窗口数字（让段的工人没有自己的观测值）。
 */
class DownloadSlowException(
    val windowMs: Long,
    val receivedInWindow: Long,
    private val detail: String? = null,
    /** v2.1.54：true = 本线路被判慢的第一位工人（负责发事件与换道文案）；false = 兄弟工人随之让段（静默）。 */
    val evictor: Boolean = true,
) : IOException(
        detail ?: "下载速度不理想（${windowMs / 1000}s 仅 ${receivedInWindow / 1024}KB，已自动切换更优线路）",
    ) {
    override val message: String
        get() = super.message ?: ""
}

/**
 * v8.1.1 下载失败分类（7.7：不再把所有异常统一显示成「下载失败」）。
 *
 * 沿异常链（含 Ktor/OkHttp 包装层）逐层匹配典型网络故障，给出用户可行动的中文原因；
 * 无匹配时如实给出异常类名。取消（CancellationException）不属于失败，由调用方传播。
 */
object DownloadFailures {
    fun classify(e: Throwable): String {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 6) {
            labelFor(t)?.let { return UpdateErrorTexts.sanitize(it) }
            t = t.cause
            depth++
        }
        // v2.1.54：出口统一脱敏——任何分支（含自有异常的自由文本）都不携带地址
        return UpdateErrorTexts.sanitize("网络异常（${e.javaClass.simpleName}）")
    }

    private fun labelFor(t: Throwable): String? {
        val msg = t.message.orEmpty()
        return when {
            // v8.1.7：本下载器自有异常优先按类型给出既定中文文案——
            // 此前这些异常一律落入兜底「网络异常（DownloadStallException）」，
            // UI 换线原因/失败弹窗无法向用户解释发生了什么。
            t is DownloadSlowException -> msg
            t is DownloadStallException -> msg
            t is DownloadIntegrityException -> msg
            t is DownloadHttpStatusException -> "下载源返回异常（HTTP ${t.code}）"
            t is java.net.UnknownHostException -> "DNS 解析失败（当前网络无法解析下载源域名）"
            t is java.net.ConnectException -> "连接失败（下载源拒绝连接）"
            t is java.net.SocketTimeoutException -> "连接/读取超时（网络链路不通或响应过慢）"
            t is javax.net.ssl.SSLException -> "TLS 安全连接失败"
            t is java.net.SocketException -> "连接被重置（网络链路中断）"
            t is java.io.IOException && msg.contains("unexpected end of stream", ignoreCase = true) ->
                "传输中断（服务器提前断开连接）"
            t is java.io.IOException && msg.contains("crc", ignoreCase = true) -> "传输校验失败（链路数据损坏）"
            else -> null
        }
    }
}

/** 下载源 HEAD 元数据（code/ETag/长度/Range 总长）。 */
class DownloadMeta(
    val code: Int,
    val etag: String?,
    val contentLength: Long,
    val rangeTotal: Long?,
)

/** 一次 HTTP 响应的流式读取器（在 [DownloadSource.get] 作用域内有效）。 */
class ChunkStream internal constructor(
    private val streamer: suspend ((ByteArray, Int) -> Unit) -> Unit,
) {
    /** 逐块读取响应体；网络中断以异常抛出（含服务器提前断开）。 */
    suspend fun forEach(onChunk: (ByteArray, Int) -> Unit) = streamer(onChunk)

    companion object {
        internal fun fromChannel(channel: ByteReadChannel): ChunkStream =
            ChunkStream { onChunk ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = channel.readAvailable(buffer, 0, buffer.size)
                    if (n <= 0) break
                    onChunk(buffer, n)
                }
            }
    }
}

/** 有界 Range 请求不被源支持（并行分段引擎回退单流的信号——非错误）。 */
class RangeUnsupportedException : IOException("bounded range unsupported")

/**
 * 可注入下载引擎（生产为 Ktor；测试为脚本化假源——不依赖 MockWebServer，纯 common 可测）。
 */
interface DownloadSource {
    /** GET（可选 Range 起点），把响应元数据 + 流交给 [use]；作用域结束自动关闭连接。 */
    suspend fun <R> get(
        url: String,
        rangeFrom: Long,
        use: suspend (DownloadMeta, ChunkStream) -> R,
    ): R

    /**
     * 有界 Range 请求（bytes=from-to；v2.1.4 并行分段引擎用）。
     * 默认实现不支持——调用方（并行引擎）探测失败即回退既有单流路径，
     * 生产 Ktor 引擎与测试假源按需覆写。
     */
    suspend fun <R> getRange(
        url: String,
        from: Long,
        to: Long,
        use: suspend (DownloadMeta, ChunkStream) -> R,
    ): R = throw RangeUnsupportedException()
}

/** 生产引擎：专用下载客户端（无整体超时——大文件传输不由 requestTimeout 掐断）。 */
class KtorDownloadSource(private val client: HttpClient) : DownloadSource {
    override suspend fun <R> get(
        url: String,
        rangeFrom: Long,
        use: suspend (DownloadMeta, ChunkStream) -> R,
    ): R =
        client.prepareGet(url) {
            // 状态码自行解释（4xx/5xx 走失败分类，不抛 Ktor 异常）
            expectSuccess = false
            if (rangeFrom > 0) header(HttpHeaders.Range, "bytes=$rangeFrom-")
            // 防 ISP 透明代理缓存
            header(HttpHeaders.CacheControl, "no-cache")
        }.execute { response ->
            val meta =
                DownloadMeta(
                    code = response.status.value,
                    etag = response.headers[HttpHeaders.ETag],
                    contentLength =
                        response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L,
                    rangeTotal = response.headers[HttpHeaders.ContentRange]?.let(::parseRangeTotal),
                )
            use(meta, ChunkStream.fromChannel(response.bodyAsChannel()))
        }

    /** v2.1.4：有界 Range（bytes=from-to）——并行分段的每段一个连接。 */
    override suspend fun <R> getRange(
        url: String,
        from: Long,
        to: Long,
        use: suspend (DownloadMeta, ChunkStream) -> R,
    ): R =
        client.prepareGet(url) {
            expectSuccess = false
            header(HttpHeaders.Range, "bytes=$from-$to")
            header(HttpHeaders.CacheControl, "no-cache")
        }.execute { response ->
            val meta =
                DownloadMeta(
                    code = response.status.value,
                    etag = response.headers[HttpHeaders.ETag],
                    contentLength =
                        response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L,
                    rangeTotal = response.headers[HttpHeaders.ContentRange]?.let(::parseRangeTotal),
                )
            use(meta, ChunkStream.fromChannel(response.bodyAsChannel()))
        }
}

internal fun parseRangeTotal(header: String): Long? =
    header.trim().substringAfterLast('/').toLongOrNull()?.takeIf { it > 0 }

/** 完整性校验失败（大小或 SHA-256 不匹配——该源提供的字节不可信）。 */
class DownloadIntegrityException(reason: String) : IOException(reason)

/** 下载过程对 UI 的富状态快照。 */
class DownloadProgress(
    val received: Long,
    val total: Long,
    val bytesPerSecond: Long,
    val sourceIndex: Int,
    val sourceCount: Int,
    val sourceLabel: String,
    val resuming: Boolean,
    val switchingFrom: String? = null,
    val switchingTo: String? = null,
    val switchingReason: String? = null,
    val verifying: Boolean = false,
    /** v2.1.2 连接期事件（每源尝试前发——首块到达前 UI 可见「正在连接第 i/N 源」；
     * 配合桥侧连接看门狗，连接阶段从「黑盒等待」变为「有位置、有秒数、有上限」）。 */
    val connecting: Boolean = false,
)

/**
 * v8.1.1 断点续传 + 多源自动切换下载器（第 7 阶段核心）。
 *
 * v8.1.0 及以前的缺口（中国大陆弱网事故链）：
 * · 无 Range 续传——下载到一半失败后只能从 0 重来；
 * · requestTimeout 15s 整体上限——弱网下大 APK 中途必死；
 * · 无失败分类——Connection reset / DNS / 超时统一显示「下载失败」；
 * · 无速度停滞检测——挂着的慢连接只能等 socket 超时。
 *
 * 本下载器规则（v8.1.1）：
 * 1. 每源下载写入 target.part + .meta（ETag/来源/偏移/指纹）；
 * 2. 续传安全（跨源不拼接）：仅当 206 + ETag 与 .meta 一致才续传；
 *    无 ETag 时仅同源续传；ETag 不一致/指纹不一致/服务端忽略 Range（200）→ 重新完整下载；
 * 3. 失败自动切换下一源（连接失败/超时/停滞/HTTP 异常/完整性失败）；
 * 4. 完整性闸：大小 + SHA-256 全过才原子落位（rename），校验失败删除不可信字节；
 * 5. 取消（CancellationException）：保留 .part 供下次续传（重试从断点继续）；
 * 6. 停滞闸：15s 窗口不足 64KB 主动中止换源（时钟可注入，测试确定性）。
 *
 * v8.1.7 新增（用户指令「测试通道速度，自动切换最优的通道」）：
 * 7. 慢速道：30s 窗口均值 < 64KB/s 且仍有未试候选 → 主动换道（末道豁免——
 *    全网都慢时最后一条线路慢而完成，绝不因慢速道断下载）；每次下载至多
 *    2 次慢速换道（预算耗尽后豁免，全网慢网络额外开销有界）；
 * 8. onRouteCompleted：实际完成下载的线路 + 实测吞吐回报调用方——
 *    供「最快线路缓存」在换道后改指向真正能跑通的线路（不再记住已停滞的旧线路）。
 */
object UpdateDownloader {
    private const val STALL_WINDOW_MS = 15_000L
    private const val STALL_MIN_BYTES = 64L * 1024
    private const val PROGRESS_EMIT_MS = 250L

    /** v8.1.7 慢速道观测窗口（ms）——比停滞闸长一倍，摊平 TCP 慢启动。 */
    private const val SLOW_WINDOW_MS = 30_000L

    /** v8.1.7 慢速道下限（KB/s）：窗口均值低于此值且仍有候选 → 换道。 */
    private const val SLOW_FLOOR_KBPS = 64L

    /** 慢速道窗口最低字节数 = 64KB/s × 30s（1,966,080B）。 */
    private const val SLOW_MIN_BYTES = SLOW_FLOOR_KBPS * 1024 * SLOW_WINDOW_MS / 1000

    /** 每次下载的慢速换道预算——全网都慢时有界开销，末道必不因慢速道失败。 */
    private const val MAX_SLOW_SWITCHES = 2

    /* ───────── v2.1.4 并行分段（「不开 VPN 慢得要死/几乎下载不了」根治）─────────
     * 跨境代理（ghfast/gh-proxy）单条 TCP 受限在 ~200-400KB/s：v8.1.7 的
     * 慢速道只能换道不能加速——同一条线路上 N 段并发才能把吞吐抬起来。
     * 分段位图持久化 = 断点粒度从「前沿字节」升级为「整段」，重试只拉未完段。 */

    /** 并行分段数上限（跨境代理并发收益饱和点 4-6；APK ~3.6MB 实取 4）。 */
    private const val PARALLEL_SEGMENTS_MAX = 6

    /** 单段最小尺寸（小于此值不值得多开一条连接）。 */
    private const val PARALLEL_MIN_SEGMENT_BYTES = 256L * 1024

    /** 段数选择（确定性——总长决定，与断点位图无关，跨会话一致）。
     *  v2.1.8：2-8MB 档 4→6 段（用户指令「下载更新下载的还是太慢」——实测
     *  ghfast.top 四流聚合 ≈2.7× 单流吞吐，段数=并行车道数，6 段对 3.6MB
     *  APK 再 +50% 车道；PARALLEL_MIN_SEGMENT_BYTES 守住小文件不虚开）。 */
    internal fun segmentCountOf(total: Long): Int {
        if (total <= 0) return 1
        if (total < 2 * PARALLEL_MIN_SEGMENT_BYTES) return 1
        val bySize = when {
            total >= 8L * 1024 * 1024 -> 6
            total >= 2L * 1024 * 1024 -> 6
            else -> 3
        }
        var n = minOf(bySize, PARALLEL_SEGMENTS_MAX)
        while (n > 1 && total / n < PARALLEL_MIN_SEGMENT_BYTES) n--
        return n
    }

    /** 段边界 [start, end]（闭区间；确定性切分）。 */
    internal fun segmentBounds(total: Long, count: Int): List<LongArray> {
        if (count <= 1 || total <= 0) return listOf(longArrayOf(0L, total - 1))
        val base = total / count
        val rem = total % count
        return (0 until count).map { i ->
            val a = i * base + minOf(i.toLong(), rem)
            val b = (i + 1) * base + minOf((i + 1).toLong(), rem) - 1
            longArrayOf(a, b)
        }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Serializable
    private data class PartMeta(
        val fingerprint: String,
        val etag: String? = null,
        val sourceUrl: String? = null,
        val offset: Long = 0,
        /** v2.1.4 并行分段位图：总字节数（null = 旧单流 meta——并行引擎视为无断点）。 */
        val segTotal: Long? = null,
        /** v2.1.4：每段完成位图（下标=段号；false 段重下，true 段跳过）。 */
        val segDone: List<Boolean>? = null,
    )

    /**
     * @param fingerprint 版本指纹（versionCode:sha:size）——.part 跨版本复用的防线
     * @param parallel v2.1.4：并行分段模式（用户指令「下载不开vpn慢的要死或者几乎
     * 下载不了」根治）——探测源支持有界 Range 后，按 [PARALLEL_SEGMENTS_MAX]
     * 段并发拉取（跨境代理单流 TCP 吞吐天花板 ~200-400KB/s，四段并发 ≈ 3-4
     * 倍提速）；源不支持 Range（探测 206 失败）自动回退既有单流路径（语义
     * 与 v8.1.x 完全一致）；既有停滞闸/慢速道/完整性闸/断点续传全部保留
     * （分段粒度：每段独立停滞闸，断点 = 段位图持久化，重试只拉未完段）。
     * @param logEvent 可选脱敏事件日志（download_route_switched / download_route_completed）。
     * 默认空——既有调用方与测试零感知。
     * @param onRouteCompleted v8.1.7：完整性全过并原子落位后回报「实际完成线路 + 实测吞吐
     * （KB/s）」——供最快线路缓存改指向真正跑通的线路（中途换道后旧缓存线路已不可信）。
     * 默认空操作；回调异常不影响下载结果（缓存写失败绝不冒充下载失败）。
     * @param onRouteFailed v8.2.0：本线路下载失败（将换道或已到末道）回报失败线路——
     * 供记分卡降权/冷却（静态优先架构下线路质量认知的唯一来源）。末道失败同样回报
     * （下次排序时该线路已降权）。默认空操作，既有调用方与测试零感知。
     * @return 校验通过并已原子落位的最终文件
     * @throws CancellationException 用户取消（.part 保留供续传）
     * @throws Exception 最后一个源的失败（已分类，[DownloadFailures.classify]）
     */
    suspend fun download(
        source: DownloadSource,
        urls: List<String>,
        target: File,
        fingerprint: String,
        expectedSha256: String?,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        logFailure: (String, Exception) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
        logEvent: (String) -> Unit = {},
        onRouteCompleted: (url: String, throughputKbps: Long) -> Unit = { _, _ -> },
        onRouteFailed: (url: String) -> Unit = {},
        parallel: Boolean = false,
    ): File {
        require(urls.isNotEmpty()) { "no download url provided" }
        val part = File(target.path + ".part")
        val metaFile = File(target.path + ".part.meta")
        /* v2.1.5 多源并行竞速（用户指令「点击下载就开始下载，不要在那切通道
         * 判断速度……5-10秒下载完成」）：并行模式下先对全部线路同时发 1 字节
         * 探测（bytes=0-0），应答 206 的线路进池——段级工作队列 + 每源 4 工人，
         * 段在源间自动流转（快源多干、死源工人退场、段失败自动转投其他源）。
         * 首位镜像黑洞（连上但不应答）在 5s 探测预算内被淘汰，不再吃 30s
         * 连接看门狗；慢速道 30s 观测窗整体退役（多源并发本身就是「不判断、
         * 直接全部用」）。池空（全线路不支持 Range/全超时）→ 顺序单流循环
         * 兜底（v8.1.x 语义零变化）。 */
        if (parallel && urls.size > 1) {
            /* v2.1.14 会话级自动重试 + 单流兜底：详见 MULTI_SESSION_RETRY_MAX 块注释。
             * 池空/探测全败/会话重试耗尽/完整性失败 → 全部落入顺序单流循环
             * （v8.1.x 语义兜底），绝不再「一次会话失败即报下载失败」。 */
            var parallelDone = false
            var completedLabel = ""
            val probeFailedReported = mutableSetOf<String>()
            try {
                var attempt = 0
                while (true) {
                    val (pool, probeFailed) =
                        probeRace(source, urls, expectedSize, progress, logFailure, logEvent)
                    // 探测失败线路回报记分卡（降权——下次排序不再首位；
                    // 会话重开时重复探测的去重，防双重降权叠冷却）
                    probeFailed.forEach { url ->
                        if (probeFailedReported.add(url)) runCatching { onRouteFailed(url) }
                    }
                    if (pool.isEmpty()) break // 全线路不支持 Range/全超时 → 单流兜底
                    try {
                        runMultiSourceSession(
                            source, pool, part, metaFile,
                            fingerprint, expectedSha256, expectedSize, progress, clock,
                            onRouteCompleted, onRouteFailed, logEvent,
                        )
                        verify(
                            part, expectedSha256, expectedSize, 0, pool.size,
                            "${pool.size}源并行", progress,
                        )
                        parallelDone = true
                        completedLabel =
                            "${pool.size}源并行(" + pool.joinToString("·") { label(it.url) } + ")"
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: DownloadIntegrityException) {
                        // 字节不可信（SHA/大小不符）→ 断点整体作废再走单流全新下载
                        //（防毒段被后续会话位图复用；镜像换包/投毒在此拦截后换源重下）
                        part.delete()
                        metaFile.delete()
                        throw e
                    } catch (e: Exception) {
                        attempt++
                        if (attempt > MULTI_SESSION_RETRY_MAX) throw e
                        logEvent(
                            "download_session_retry: 第${attempt}次自动重试" +
                                "（${DownloadFailures.classify(e)}，已完成段保留断点续传）",
                        )
                        // UI 可见重试（换道事件通道复用——不新增状态位）
                        progress(
                            DownloadProgress(
                                received = part.length(),
                                total = expectedSize,
                                bytesPerSecond = 0,
                                sourceIndex = 0,
                                sourceCount = pool.size,
                                sourceLabel = "${pool.size}源并行",
                                resuming = true,
                                switchingFrom = "下载中断",
                                switchingTo = "自动重试（第${attempt}次，已完成部分保留）",
                                switchingReason = DownloadFailures.classify(e),
                            ),
                        )
                        delay(sessionRetryBackoffMs * attempt)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 并行路径耗尽 → 顺序单流兜底（v8.1.x 语义：每源尝试 + 失败换源）
                logEvent(
                    "download_parallel_fallback: 顺序单流兜底（${DownloadFailures.classify(e)}）",
                )
                if (e is DownloadIntegrityException) {
                    part.delete()
                    metaFile.delete()
                }
            }
            if (parallelDone) {
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                metaFile.delete()
                logEvent("download_route_completed: $completedLabel")
                return target
            }
            // 落到顺序单流循环（v8.1.x 语义）
        }
        var lastError: Exception? = null
        var slowSwitchesUsed = 0
        for (index in urls.indices) {
            val url = urls[index]
            // v8.1.7 慢速道准入：仍有未试候选 且 预算未耗尽（末道永远豁免）
            val allowSlowSwitch = index + 1 < urls.size && slowSwitchesUsed < MAX_SLOW_SWITCHES
            /* v2.1.2 连接期可见（「卡在正在连接下载源」根治之一）：每源尝试前
             * 发 connecting 事件——UI 在首块到达前就能显示「第 i/N 源」与源标识，
             * 不再是黑盒等待；该事件同时作为桥侧连接看门狗的「活动心跳」。 */
            progress(
                DownloadProgress(
                    received = 0,
                    total = expectedSize,
                    bytesPerSecond = 0,
                    sourceIndex = index,
                    sourceCount = urls.size,
                    sourceLabel = label(url),
                    resuming = part.length() > 0,
                    connecting = true,
                ),
            )
            try {
                val routeKbps =
                    if (parallel) {
                        downloadOneParallel(
                            source, url, index, urls.size, part, metaFile,
                            fingerprint, expectedSha256, expectedSize, progress, clock,
                            allowSlowSwitch,
                        )
                    } else {
                        downloadOne(
                            source, url, index, urls.size, part, metaFile,
                            fingerprint, expectedSha256, expectedSize, progress, clock,
                            allowSlowSwitch,
                        )
                    }
                verify(part, expectedSha256, expectedSize, index, urls.size, url, progress)
                // 完整性全过 → 原子落位（同目录 rename；旧档先移除，绝无半档冒充正式文件）
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                metaFile.delete()
                logEvent("download_route_completed: ${label(url)}")
                // v8.1.7：实际完成线路回报（缓存回写失败不冒充下载失败）
                runCatching { onRouteCompleted(url, routeKbps) }
                return target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (e is DownloadSlowException) slowSwitchesUsed++
                // v8.2.0：失败线路回报记分卡（换道前；末道失败同样回报）——
                // 静态优先架构下线路质量认知的唯一来源（回调异常不影响下载流程）。
                runCatching { onRouteFailed(url) }
                // 脱敏：日志只记域名标识，绝不落完整 URL（path/query/token）
                logFailure("Update download source failed: ${label(url)}", e)
                if (index + 1 < urls.size) {
                    // 通知 UI 正在切换源（含分类原因）
                    val next = urls[index + 1]
                    logEvent(
                        "download_route_switched: ${label(url)} -> ${label(next)}" +
                            " (${DownloadFailures.classify(e)})",
                    )
                    progress(
                        DownloadProgress(
                            received = part.length(),
                            total = expectedSize,
                            bytesPerSecond = 0,
                            sourceIndex = index,
                            sourceCount = urls.size,
                            sourceLabel = label(url),
                            resuming = false,
                            switchingFrom = label(url),
                            switchingTo = label(next),
                            switchingReason = DownloadFailures.classify(e),
                        ),
                    )
                }
            }
        }
        throw lastError ?: IllegalStateException("no download source available")
    }

    /** @return 本线路会话实测吞吐（KB/s）——供 onRouteCompleted 回写最快线路缓存。 */
    private suspend fun downloadOne(
        source: DownloadSource,
        url: String,
        sourceIndex: Int,
        sourceCount: Int,
        part: File,
        metaFile: File,
        fingerprint: String,
        expectedSha256: String?,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        clock: () -> Long,
        slowSwitchAllowed: Boolean,
    ): Long {
        var meta: PartMeta =
            readMeta(metaFile, fingerprint)
                ?: run {
                    part.delete()
                    metaFile.delete()
                    PartMeta(fingerprint = fingerprint)
                }
        // 每源至多一次「续传失效 → 重新完整下载」重试（防循环）
        var restarted = false
        // 本次成功会话的实测吞吐（RestartRequired 重下时被覆盖为新会话值）
        var routeKbps = 0L
        while (true) {
            // 信任前沿 = .meta 记录的字节数；文件超出前沿部分不可证（进程死亡残留）→ 截断
            val offset =
                if (part.exists()) minOf(part.length(), meta.offset) else 0L
            if (part.exists() && part.length() != offset) {
                RandomAccessFile(part, "rw").use { it.setLength(offset) }
            }
            if (meta.offset != offset) {
                meta = meta.copy(offset = offset)
                writeMeta(metaFile, meta)
            }
            var responseEtag: String? = null
            try {
                source.get(url, offset) { m, stream ->
                    responseEtag = m.etag
                    when {
                        offset > 0 && m.code == 206 -> {
                            // 续传有效性三闸：指纹（已验）+ ETag（跨源一致性证据）+ 总长
                            val etagOk = meta.etag == null || m.etag == null || meta.etag == m.etag
                            val sourceOk = m.etag != null || meta.sourceUrl == url
                            val sizeOk =
                                m.rangeTotal == null || expectedSize <= 0 || m.rangeTotal == expectedSize
                            if (!etagOk || !sourceOk || !sizeOk) {
                                throw RestartRequiredException(!etagOk, !sourceOk, !sizeOk)
                            }
                        }
                        offset > 0 && m.code == 200 ->
                            // 服务端忽略 Range → 只能重新完整下载（本响应即全量）
                            throw RestartRequiredException(etagChanged = false, crossSource = false, size = false)
                        m.code / 100 == 2 -> Unit // 全新下载（offset == 0）
                        else -> throw DownloadHttpStatusException(m.code)
                    }
                    routeKbps =
                        streamToPart(
                            part, offset, m, stream,
                            sourceIndex, sourceCount, url, expectedSize, progress, clock,
                            slowSwitchAllowed,
                        )
                    // 流结束：记录续传锚点（ETag 证据在位）
                    writeMeta(metaFile, PartMeta(fingerprint, m.etag, url, part.length()))
                }
                return routeKbps
            } catch (e: RestartRequiredException) {
                if (restarted) throw IOException("续传重试后仍不可用（${e.reason()}）")
                restarted = true
                part.delete()
                metaFile.delete()
                meta = PartMeta(fingerprint = fingerprint)
            } catch (e: CancellationException) {
                // 用户取消：保留断点（下次重试从断点继续）
                preserveFrontier(metaFile, fingerprint, meta, responseEtag, url, part)
                throw e
            } catch (e: Exception) {
                // 网络中断/停滞：本次响应已过三闸校验 → 前沿可信，保留断点换源
                preserveFrontier(metaFile, fingerprint, meta, responseEtag, url, part)
                throw e
            }
        }
    }

    /* ───────── v2.1.4 并行分段会话（单条线路内）─────────
     * 流程：探测（bytes=0-0 → 206 + 总长 + ETag）→ 段位图断点恢复 →
     * N 段并发（每段独立停滞闸；每段完成即持久化位图）→ 汇总进度（250ms
     * 节流）+ 汇总慢速道（30s 窗口，换道预算与单流共享）。任何段异常 →
     * 取消兄弟段 → 外层换道（断点=已完成段位图，未完段下次重拉）。
     * 探测不支持有界 Range / 总长与清单不符以外的一致性问题 → 整体重试一次
     * （ParallelRestart——与单流 RestartRequired 同构）。 */

    /** 并行段会话内的一致性重试（ETag/段响应异常——整体重下，至多一次）。 */
    private class ParallelRestartException(val reason: String) : IOException("parallel-restart")

    private suspend fun downloadOneParallel(
        source: DownloadSource,
        url: String,
        sourceIndex: Int,
        sourceCount: Int,
        part: File,
        metaFile: File,
        fingerprint: String,
        expectedSha256: String?,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        clock: () -> Long,
        slowSwitchAllowed: Boolean,
    ): Long {
        var restarted = false
        while (true) {
            // 1) 探测：一次有界请求拿 206 + 总长 + ETag
            val probe =
                try {
                    source.getRange(url, 0, 0) { m, _ -> m }
                } catch (e: RangeUnsupportedException) {
                    return downloadOne(
                        source, url, sourceIndex, sourceCount, part, metaFile,
                        fingerprint, expectedSha256, expectedSize, progress, clock, slowSwitchAllowed,
                    )
                }
            if (probe.code != 206 || probe.rangeTotal == null || probe.rangeTotal!! <= 0) {
                // 源不支持有界 Range（200/416/无总长）→ 本线路回退单流（v8.1.x 语义）
                return downloadOne(
                    source, url, sourceIndex, sourceCount, part, metaFile,
                    fingerprint, expectedSha256, expectedSize, progress, clock, slowSwitchAllowed,
                )
            }
            val total = probe.rangeTotal!!
            if (expectedSize > 0 && total != expectedSize) {
                part.delete()
                metaFile.delete()
                throw DownloadIntegrityException(
                    "源文件大小与更新清单不符（源 ${total / 1024}KB · 清单 ${expectedSize / 1024}KB）——该线路字节不可信",
                )
            }
            val probeEtag = probe.etag

            // 2) 段位图断点（v2 meta + 指纹 + 总长一致才可续；旧单流 meta 作废重下；
            //    跨源续用与单流同规则：ETag 一致证据 或 同源（无 ETag 时）——
            //    无证据绝不跨源拼接（防镜像间字节不一致被拼进同一档）。
            val segCount = segmentCountOf(total)
            var meta = readMeta(metaFile, fingerprint)
            val metaUsable =
                meta != null && meta.segTotal == total && meta.segDone != null &&
                    meta.segDone!!.size == segCount &&
                    run {
                        val etagOk = meta.etag == null || probe.etag == null || probe.etag == meta.etag
                        val sourceOk = probe.etag != null || meta.sourceUrl == url
                        etagOk && sourceOk
                    }
            if (!metaUsable) {
                part.delete()
                metaFile.delete()
                meta = PartMeta(fingerprint = fingerprint, segTotal = total, segDone = List(segCount) { false })
            }
            val segDone = (meta.segDone ?: List(segCount) { false }).toMutableList()
            val bounds = segmentBounds(total, segCount)

            // 3) 预分配（位图 true 段的历史字节保留；false 段将被本会话重写）
            part.parentFile?.mkdirs()
            RandomAccessFile(part, "rw").use { it.setLength(total) }

            val doneBytesAtStart = bounds.indices.filter { segDone[it] }.sumOf { bounds[it][1] - bounds[it][0] + 1 }
            val resuming = doneBytesAtStart > 0
            val sessionStart = clock()
            val lock = Any()
            var sessionBytes = 0L
            var lastEmitAt = sessionStart
            var slowWindowStartAt = sessionStart
            var slowWindowBytes = 0L
            val srcLabel = label(url)
            try {
                coroutineScope {
                    bounds.forEachIndexed { i, ab ->
                        if (segDone[i]) return@forEachIndexed
                        launch(Dispatchers.IO) {
                            val a = ab[0]
                            val b = ab[1]
                            var segWindowStart = clock()
                            var segWindowBytes = 0L
                            source.getRange(url, a, b) { m, stream ->
                                if (m.code != 206 || m.rangeTotal != total) {
                                    throw ParallelRestartException("段响应异常（HTTP ${m.code}·总长 ${m.rangeTotal}）")
                                }
                                if (probeEtag != null && m.etag != null && m.etag != probeEtag) {
                                    throw ParallelRestartException("段 ETag 与探测不一致")
                                }
                                RandomAccessFile(part, "rw").use { raf ->
                                    raf.seek(a)
                                    stream.forEach { buf, n ->
                                        raf.write(buf, 0, n)
                                        segWindowBytes += n
                                        val now = clock()
                                        if (now - segWindowStart >= STALL_WINDOW_MS) {
                                            if (segWindowBytes < STALL_MIN_BYTES) {
                                                throw DownloadStallException(now - segWindowStart, segWindowBytes)
                                            }
                                            segWindowStart = now
                                            segWindowBytes = 0
                                        }
                                        // 汇总状态（进度节流 + 慢速道窗口）
                                        synchronized(lock) {
                                            sessionBytes += n
                                            slowWindowBytes += n
                                            if (now - lastEmitAt >= PROGRESS_EMIT_MS) {
                                                lastEmitAt = now
                                                val elapsed = (now - sessionStart).coerceAtLeast(1)
                                                progress(
                                                    DownloadProgress(
                                                        received = doneBytesAtStart + sessionBytes,
                                                        total = total,
                                                        bytesPerSecond = sessionBytes * 1000 / elapsed,
                                                        sourceIndex = sourceIndex,
                                                        sourceCount = sourceCount,
                                                        sourceLabel = srcLabel,
                                                        resuming = resuming,
                                                    ),
                                                )
                                            }
                                            if (now - slowWindowStartAt >= SLOW_WINDOW_MS) {
                                                if (slowSwitchAllowed && slowWindowBytes < SLOW_MIN_BYTES) {
                                                    throw DownloadSlowException(now - slowWindowStartAt, slowWindowBytes)
                                                }
                                                slowWindowStartAt = now
                                                slowWindowBytes = 0
                                            }
                                        }
                                    }
                                }
                            }
                            // 本段完成 → 位图置位 + 立即持久化（断点粒度=整段）
                            synchronized(lock) {
                                segDone[i] = true
                                writeMeta(
                                    metaFile,
                                    meta.copy(
                                        etag = probeEtag ?: meta.etag,
                                        sourceUrl = url,
                                        offset = 0,
                                        segTotal = total,
                                        segDone = segDone.toList(),
                                    ),
                                )
                            }
                        }
                    }
                }
                // 全段完成：终点进度显式归一（末块可能未过 250ms 节流门——
                // UI 终值精确可见）+ 会话吞吐（onRouteCompleted 回写记分卡用）
                val elapsedAll = (clock() - sessionStart).coerceAtLeast(1)
                progress(
                    DownloadProgress(
                        received = total,
                        total = total,
                        bytesPerSecond = sessionBytes * 1000 / elapsedAll,
                        sourceIndex = sourceIndex,
                        sourceCount = sourceCount,
                        sourceLabel = srcLabel,
                        resuming = resuming,
                    ),
                )
                writeMeta(
                    metaFile,
                    meta.copy(
                        etag = probeEtag ?: meta.etag,
                        sourceUrl = url,
                        offset = 0,
                        segTotal = total,
                        segDone = segDone.toList(),
                    ),
                )
                val elapsed = (clock() - sessionStart).coerceAtLeast(1)
                return sessionBytes * 1000 / elapsed / 1024
            } catch (e: ParallelRestartException) {
                if (restarted) throw IOException("并行分段重试后仍不可用（${e.reason}）")
                restarted = true
                part.delete()
                metaFile.delete()
                // while(true) 整体重来（fresh 位图）
            } catch (e: CancellationException) {
                // 用户取消：已完成段位图已持久化；未完段下次重拉
                throw e
            }
        }
    }

    /* ───────── v2.1.5 多源并行竞速（「点击即下、5-10 秒完成」根治）─────────
     *
     * v2.1.4 的并行分段在单条线路上提速 3-4 倍，但三件事仍在拖后腿：
     * ① 首位镜像黑洞（TCP 连上但响应头永不到达——DNS 不受 connectTimeout
     *   约束 + 代理挂死）要吃满 30s 连接看门狗才换道；
     * ② 慢速道 30s 观测窗：线路慢而未停时用户盯着爬行进度等系统「判断速度」；
     * ③ 单源天花板：同镜像 per-IP 限速时 6 段并发也抬不动总吞吐。
     *
     * v2.1.5 对策 = 不判断、全部用：
     * · 探测竞速：全部线路同时发 bytes=0-0（1 字节探测），5s 预算内应答
     *   206 + 总长的进池（黑洞线路当场淘汰，零等待）；
     * · 段级工作队列：文件按总长确定性切 N 段（N 只由总长决定——位图跨会话
     *   稳定），每源 4 个工人从公共队列抢段；快源多干、慢源少干（工作窃取
     *   语义），死源工人连续 2 次失败即退场；
     * · 段失败自动转投：段异常（停滞/网络/响应异常）回队尾，其他源的工人
     *   接手；每段至多 池数+1 次尝试，超限判 hopeless → 会话失败（位图
     *   保留，重新下载从未完段续）；
     * · 一致性：所有池源探测总长必须一致且与清单相符；段响应 206 +
     *   rangeTotal==总长；最终 SHA-256 + 大小闸兜底（多源混拼字节的唯一
     *   权威裁决——镜像投毒在落位前被拦）。
     * 断点：segDone 位图与单源并行会话同格式；meta.sourceUrl="multi"
     * （多源会话本就混源——续传只认 指纹+总长+段数，字节一致性交给 SHA-256）。 */

    /** 多源探测预算（ms）：1 字节探测的健康线路 <2s 应答；黑洞线路 5s 淘汰。 */
    private const val MULTI_PROBE_BUDGET_MS = 5_000L

    /** 并行池上限（记分卡排序后的前三条健康线路）。 */
    private const val MULTI_SOURCE_MAX = 3

    /** 每源工人数（OkHttp 同域并发上限 16 内；3 源 × 4 = 12 连接）。 */
    private const val MULTI_WORKERS_PER_SOURCE = 4

    /** 多源会话段数上限。 */
    private const val MULTI_SEGMENTS_CAP = 12

    /* ───────── v2.1.54 多源会话慢线让段（「连得上但太慢」的治理）─────────
     * 探测竞速只淘汰「连不上/不应答」的线路；连得上但长期低速的线路
     * （高于停滞闸 ≈4.3KB/s、远低于可用速度）会一直占着段：健康线路的
     * 工人把队列干空后只能退场闲等，下载尾程被最慢的线路拖住——这正是
     * 「盯着一条慢线干等」的场景。规则：工人跨段累计观测窗 10s 内均值
     * 低于 16KB/s，且池内仍有未退场线路 → 本线路整源退场（在途段回队尾，
     * 由其他线路工人接手；已完成段位图不丢）。末路豁免：池内只剩一条
     * 线路时永不触发——全网都慢时慢而完成，绝不断下载。线路质量认知
     * 只来自真实下载结果（零预探测铁律不破）。 */
    internal const val MULTI_SLOW_WINDOW_MS = 10_000L

    /** 慢线下限（KB/s）：观测窗均值低于此值且仍有其他线路 → 让段退场。 */
    internal const val MULTI_SLOW_FLOOR_KBPS = 16L

    /** 慢线窗口最低字节数 = 16KB/s × 10s（163,840B）。 */
    internal val MULTI_SLOW_MIN_BYTES = MULTI_SLOW_FLOOR_KBPS * 1024 * MULTI_SLOW_WINDOW_MS / 1000

    /** 工人抢到空队列但仍有段在途时的等待步长（ms）。 */
    private const val MULTI_IDLE_POLL_MS = 20L

    /** 上述等待的真实时间上限（ms）——用真实时间而非可注入时钟，防假时钟下永不超时。 */
    private const val MULTI_IDLE_WAIT_MAX_MS = 30_000L

    /* ───────── v2.1.14 会话级自动重试（用户实锤「每次下载中途都会失败一次，
     * 还要点击重新下载才可以完成，几乎每次都需要两次」根治）─────────
     *
     * 事故形态（v2.1.5-2.1.13 结构性缺陷）：多源会话单次失败（工人 2 连败
     * 退场 + failedBy 段×源矩阵会话内永久中毒——瞬时抖动一波即可把全部
     * 段×源组合烧穿）→ 直接抛异常报「下载失败」——而位图断点完好，用户
     * 手动点「重新下载」必成（断点只拉缺失段）。修法：会话失败不再上抛，
     * 退避后自动重开会话（全新 failedBy 矩阵 + 全新工人，中毒自动解毒；
     * 位图复用，重开只拉缺失段）至多重试 2 次；仍失败 → 回退顺序单流
     * 循环（v8.1.x 语义，Range 续传/停滞闸/慢速道全保留）。完整性失败
     * （SHA/大小不符）特殊处理：删除断点字节防毒段被后续会话复用，再走
     * 单流全新下载。取消（CancellationException）永远如实上抛不重试。 */

    /**
     * 多源会话重试上限。
     *
     * v2.1.49（用户实锤「国内不开vpn就无法正常下载，一直中断，彻底解决」）：
     * 2 → 3。大陆境外中转（gh-proxy/jsDelivr）高峰断流多为秒级抖动——
     * 位图断点复用使重开代价极低（只拉缺失段），第 3 次重开的边际收益
     * 显著高于直接落入 30s 看门狗的单流循环。
     */
    private const val MULTI_SESSION_RETRY_MAX = 3

    /** 会话重试退避基数（线性递增：1×/2×/3×——v2.1.49 基数 1.2s→0.8s：
     * 大陆断流是秒级抖动，更快的重开窗口命中率更高）。 */
    @Volatile
    internal var sessionRetryBackoffMs: Long = 800L

    /** 工人段失败微退避（防瞬时抖动快速烧穿连败预算；测试可置 0 提速）。 */
    @Volatile
    internal var workerFailureBackoffMs: Long = 500L

    /** 探测成功的池源（url + 总长 + ETag）。 */
    private class ProbedSource(
        val url: String,
        val total: Long,
        val etag: String?,
    )

    /** 多源段数（只由总长决定——与会话池大小无关，位图跨会话稳定）。 */
    internal fun multiSourceSegmentCountOf(total: Long): Int {
        if (total <= 0) return 1
        val byMinSeg = (total / PARALLEL_MIN_SEGMENT_BYTES).toInt().coerceAtLeast(1)
        return minOf(byMinSeg, MULTI_SEGMENTS_CAP).coerceAtLeast(1)
    }

    /**
     * 探测竞速：全部线路并发 bytes=0-0；返回 (池源列表, 探测失败线路)。
     * 「应答」= 206 + 总长（非 206 = 不支持有界 Range，归入探测失败——不是投毒）；
     * 应答但总长与清单不符 = 不可信（投毒镜像）丢弃；若全部应答线路均不符则抛
     * 完整性异常（与单源探测同语义）。丢弃线路记 logEvent + 回报记分卡降权。
     */
    private suspend fun probeRace(
        source: DownloadSource,
        urls: List<String>,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        logFailure: (String, Exception) -> Unit,
        logEvent: (String) -> Unit,
    ): Pair<List<ProbedSource>, List<String>> {
        progress(
            DownloadProgress(
                received = 0,
                total = expectedSize,
                bytesPerSecond = 0,
                sourceIndex = 0,
                sourceCount = urls.size,
                sourceLabel = "${urls.size}源竞速",
                resuming = false,
                connecting = true,
            ),
        )
        data class ProbeOutcome(val url: String, val meta: DownloadMeta?)

        val outcomes =
            coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        try {
                            val m =
                                withTimeoutOrNull(MULTI_PROBE_BUDGET_MS) {
                                    source.getRange(url, 0, 0) { m, _ -> m }
                                }
                            ProbeOutcome(url, m)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logFailure("Multi-source probe failed: ${label(url)}", e)
                            ProbeOutcome(url, null)
                        }
                    }
                }.awaitAll()
            }
        val answered =
            outcomes.mapNotNull { o ->
                o.meta
                    ?.takeIf { it.code == 206 && it.rangeTotal != null && it.rangeTotal > 0 }
                    ?.let { o.url to it }
            }
        /* v2.1.23 健康源误判修正（用户实锤「最新版本首次下载必失败、第二次
         * 才成功」根因一）：200 + Content-Length 与清单全长一致的源 = 健康
         * 但忽略有界 Range（Gitee raw 边缘缓存实测形态——Range 探测被边缘
         * 节点以 200 全量应答，间歇出现）。它仅不能参与分段并行（需 206），
         * 绝非线路故障——旧逻辑把它归入 probeFailed：每次探测必 ×0.2 降权、
         * 两连败 24h 冷却殿后，国内首选通道（Gitee）被误判致死，并行池与
         * 顺序兜底全让位给境外代理 → 首轮全链失败、第二轮（边缘缓存状态
         * 已变 + 断点已存）才成功。修正：不降权不冷却，保留记分卡原序——
         * 顺序单流路径 offset=0 全新下载不受 Range 语义影响，照常可用。 */
        val rangelessHealthy =
            outcomes.mapNotNull { o ->
                o.meta
                    ?.takeIf { m -> m.code == 200 && m.contentLength > 0 && (expectedSize <= 0L || m.contentLength == expectedSize) }
                    ?.let { o.url }
            }
        rangelessHealthy.forEach { url ->
            logEvent("download_probe_rangeless: ${label(url)} (200 全量应答——健康但忽略有界 Range，仅并行分段不可用)")
        }
        /* v2.1.23：200 但全长与清单不符 = 字节不可信（与 206 线路的 sizeBad
         * 同语义——降权丢弃）。 */
        val rangelessBad =
            outcomes.mapNotNull { o ->
                o.meta
                    ?.takeIf { m -> m.code == 200 && m.contentLength > 0 && expectedSize > 0 && m.contentLength != expectedSize }
                    ?.let { o.url }
            }
        rangelessBad.forEach { url ->
            logEvent("download_route_dropped: ${label(url)} (200 全长与清单不符——字节不可信)")
        }
        val probeFailed =
            outcomes
                .filter { it.meta == null || it.meta!!.code != 206 || it.meta!!.rangeTotal == null || it.meta!!.rangeTotal <= 0 }
                .map { it.url }
                .filterNot { it in rangelessHealthy } // 健康的 Range-less 源不算探测失败
        val sizeOk =
            answered.filter { (_, m) -> expectedSize <= 0L || m.rangeTotal == expectedSize }
        val sizeBad = answered.map { it.first } - sizeOk.map { it.first }.toSet()
        sizeBad.forEach { url ->
            logEvent("download_route_dropped: ${label(url)} (探测总长与清单不符——字节不可信)")
        }
        if (answered.isNotEmpty() && sizeOk.isEmpty() && rangelessHealthy.isEmpty() && expectedSize > 0) {
            throw DownloadIntegrityException(
                "全部应答线路的文件大小均与更新清单不符（${answered.size} 条线路，期望 ${expectedSize / 1024}KB）——镜像字节不可信",
            )
        }
        val pool =
            sizeOk
                .sortedBy { urls.indexOf(it.first) } // 保记分卡优先序
                .take(MULTI_SOURCE_MAX)
                .map { (url, m) -> ProbedSource(url, m.rangeTotal!!, m.etag) }
        // 大小不符但应答了的线路同样降权（不可信；v2.1.23 连 200-全长不符一并计入）
        return pool to (probeFailed + sizeBad + rangelessBad)
    }

    /**
     * 多源会话主体：段级工作队列 + 每源工人。任何段 hopeless / 全源退场且
     * 仍有段未完 → 抛最后异常（位图保留供续传）。成功返回并回报每源实测吞吐。
     */
    private suspend fun runMultiSourceSession(
        source: DownloadSource,
        pool: List<ProbedSource>,
        part: File,
        metaFile: File,
        fingerprint: String,
        expectedSha256: String?,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        clock: () -> Long,
        onRouteCompleted: (String, Long) -> Unit,
        onRouteFailed: (String) -> Unit,
        logEvent: (String) -> Unit,
    ) {
        val total = pool.first().total
        val segCount = multiSourceSegmentCountOf(total)
        val bounds = segmentBounds(total, segCount)

        // 位图断点：指纹 + 总长 + 段数一致才可续（多源会话不校验 ETag/同源——
        // 混源是设计内行为，字节一致性由最终 SHA-256 闸裁决）
        var meta = readMeta(metaFile, fingerprint)
        val metaUsable =
            meta != null && meta.segTotal == total && meta.segDone != null &&
                meta.segDone!!.size == segCount
        if (!metaUsable) {
            part.delete()
            metaFile.delete()
            meta = PartMeta(fingerprint = fingerprint, segTotal = total, segDone = List(segCount) { false })
        }
        val segDone = (meta.segDone ?: List(segCount) { false }).toMutableList()

        part.parentFile?.mkdirs()
        RandomAccessFile(part, "rw").use { it.setLength(total) }

        val doneBytesAtStart = bounds.indices.filter { segDone[it] }.sumOf { bounds[it][1] - bounds[it][0] + 1 }
        val resuming = doneBytesAtStart > 0
        val sessionStart = clock()
        val lock = Any()
        var sessionBytes = 0L
        var lastEmitAt = sessionStart
        val queue = java.util.concurrent.ConcurrentLinkedDeque<Int>()
        /* 段×源失败矩阵：某源在某段上败过 → 本源工人不再接手该段（防同源工人
         * 烧穿尝试预算；全源都败过的段留在队中，终检判失败——位图保留供续传）。 */
        val failedBy = java.util.concurrent.ConcurrentHashMap<Int, MutableSet<String>>()
        val sourceBytes = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val lastErrorRef = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        /* v2.1.54 慢线让段状态：evicted = 本会话已因过慢整源退场的线路；
         * inFlight = 正被工人传输的段数（队列空但在途段可能回队——健康
         * 工人有界等待而不是提前退场，否则让回的段无人接手）。 */
        val evicted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
        bounds.indices.filterNot { segDone[it] }.forEach { queue.addLast(it) }
        val srcLabel = "${pool.size}源×${segCount}段"

        try {
            kotlinx.coroutines.coroutineScope {
                pool.forEach { ps ->
                    val workerCount = minOf(MULTI_WORKERS_PER_SOURCE, segCount)
                    repeat(workerCount) {
                        launch(Dispatchers.IO) {
                            var consecutiveFailures = 0
                            var cycled = mutableSetOf<Int>()
                            // v2.1.54：慢线观测窗（工人级——跨段累计，不因段边界清零）
                            var slowWindowStart = clock()
                            var slowWindowBytes = 0L
                            var idleSince = -1L
                            while (true) {
                                val seg = queue.pollFirst()
                                if (seg == null) {
                                    if (ps.url in evicted) break
                                    if (inFlight.get() > 0) {
                                        // 队列空但有段在途：慢线让段/停滞/失败都可能把它送回
                                        // 队列——有界等待后再抢，不让健康工人在段回队前退场
                                        if (idleSince < 0) idleSince = System.nanoTime()
                                        if (System.nanoTime() - idleSince < MULTI_IDLE_WAIT_MAX_MS * 1_000_000L) {
                                            delay(MULTI_IDLE_POLL_MS)
                                            continue
                                        }
                                    }
                                    break
                                }
                                idleSince = -1L
                                if (segDone[seg]) continue
                                val failedSources = failedBy[seg]
                                if (failedSources != null && ps.url in failedSources) {
                                    // 本源已在该段败过 → 回队尾，其他源的工人接手；
                                    // 整队都轮过且无一段可接 → 本工人退场（防自旋）
                                    queue.addLast(seg)
                                    cycled += seg
                                    if (cycled.size >= queue.size) break
                                    continue
                                }
                                cycled = mutableSetOf()
                                val a = bounds[seg][0]
                                val b = bounds[seg][1]
                                inFlight.incrementAndGet()
                                try {
                                    var segWindowStart = clock()
                                    var segWindowBytes = 0L
                                    source.getRange(ps.url, a, b) { m, stream ->
                                        if (m.code != 206 || m.rangeTotal != total) {
                                            throw ParallelRestartException(
                                                "段响应异常（HTTP ${m.code}·总长 ${m.rangeTotal}）",
                                            )
                                        }
                                        // 段级 ETag 一致性：与本源探测 ETag 比对（多源各认各的
                                        // 探测证据；不一致 = 该源字节不可信 → 段转投他源）
                                        if (ps.etag != null && m.etag != null && m.etag != ps.etag) {
                                            throw ParallelRestartException("段 ETag 与本源探测不一致")
                                        }
                                        RandomAccessFile(part, "rw").use { raf ->
                                            raf.seek(a)
                                            stream.forEach { buf, n ->
                                                raf.write(buf, 0, n)
                                                segWindowBytes += n
                                                sourceBytes.merge(ps.url, n.toLong(), Long::plus)
                                                val now = clock()
                                                // v2.1.54：兄弟工人已判定本线路过慢 → 让出当前段
                                                if (ps.url in evicted) {
                                                    throw DownloadSlowException(
                                                        0L,
                                                        0L,
                                                        "该线路速度过慢，已自动切换更优线路",
                                                        evictor = false,
                                                    )
                                                }
                                                if (now - segWindowStart >= STALL_WINDOW_MS) {
                                                    if (segWindowBytes < STALL_MIN_BYTES) {
                                                        throw DownloadStallException(
                                                            now - segWindowStart,
                                                            segWindowBytes,
                                                        )
                                                    }
                                                    segWindowStart = now
                                                    segWindowBytes = 0
                                                }
                                                // v2.1.54 慢线让段：跨段累计 10s 窗口均值 < 16KB/s 且
                                                // 池内仍有其他未退场线路 → 本线路整源退场（末路豁免）
                                                slowWindowBytes += n
                                                if (now - slowWindowStart >= MULTI_SLOW_WINDOW_MS) {
                                                    if (slowWindowBytes < MULTI_SLOW_MIN_BYTES &&
                                                        tryEvictSlow(ps.url, evicted, pool.size, lock)
                                                    ) {
                                                        throw DownloadSlowException(
                                                            now - slowWindowStart,
                                                            slowWindowBytes,
                                                        )
                                                    }
                                                    slowWindowStart = now
                                                    slowWindowBytes = 0
                                                }
                                                synchronized(lock) {
                                                    sessionBytes += n
                                                    if (now - lastEmitAt >= PROGRESS_EMIT_MS) {
                                                        lastEmitAt = now
                                                        val elapsed = (now - sessionStart).coerceAtLeast(1)
                                                        progress(
                                                            DownloadProgress(
                                                                received = doneBytesAtStart + sessionBytes,
                                                                total = total,
                                                                bytesPerSecond = sessionBytes * 1000 / elapsed,
                                                                sourceIndex = 0,
                                                                sourceCount = pool.size,
                                                                sourceLabel = srcLabel,
                                                                resuming = resuming,
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    // 段完成 → 位图置位 + 持久化
                                    synchronized(lock) {
                                        segDone[seg] = true
                                        writeMeta(
                                            metaFile,
                                            meta.copy(
                                                etag = null,
                                                sourceUrl = "multi",
                                                offset = 0,
                                                segTotal = total,
                                                segDone = segDone.toList(),
                                            ),
                                        )
                                    }
                                    consecutiveFailures = 0
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    lastErrorRef.set(e)
                                    // 本源记败（本源工人不再接手该段）→ 段回队尾；
                                    // 本源连续 2 败 → 本工人退场（死源退场，其他源工人接管）
                                    failedBy.computeIfAbsent(seg) { java.util.concurrent.ConcurrentHashMap.newKeySet() }.add(ps.url)
                                    queue.addLast(seg)
                                    if (e is DownloadSlowException) {
                                        // v2.1.54 慢线让段：不计连败（线路没死，只是慢）——
                                        // 本源整源退场；段由其他线路工人接手。事件与 UI 换道
                                        // 文案只由判慢的第一位工人发一次（兄弟工人静默让段，
                                        // 不重复刷「已切换」）
                                        if (e.evictor) {
                                            logEvent(
                                                "download_route_slow_evicted: ${label(ps.url)} " +
                                                    "(${DownloadFailures.classify(e)})",
                                            )
                                            synchronized(lock) {
                                                progress(
                                                    DownloadProgress(
                                                        received = doneBytesAtStart + sessionBytes,
                                                        total = total,
                                                        bytesPerSecond = 0,
                                                        sourceIndex = 0,
                                                        sourceCount = pool.size,
                                                        sourceLabel = srcLabel,
                                                        resuming = resuming,
                                                        switchingFrom = label(ps.url),
                                                        switchingTo = "更快线路",
                                                        switchingReason = "线路速度过慢，已自动切换",
                                                    ),
                                                )
                                            }
                                        }
                                        return@launch
                                    }
                                    consecutiveFailures++
                                    if (consecutiveFailures >= 2) return@launch
                                    // v2.1.14 段失败微退避：瞬时抖动（代理并发
                                    // 限流/网络切换）不瞬间烧穿连败预算——小憩
                                    // 再抢下一段，给线路恢复窗口。
                                    if (workerFailureBackoffMs > 0) delay(workerFailureBackoffMs)
                                } finally {
                                    inFlight.decrementAndGet()
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        }
        // 全工人退场后仍有段在队（或 hopeless）→ 会话失败（位图已保留）
        if (segDone.any { !it }) {
            throw lastErrorRef.get() ?: IOException("多源下载未完成（${segDone.count { !it }} 段缺失）")
        }
        // 终点进度显式归一 + 每源实测吞吐回报（记分卡：干活源升权，零字节源降权）
        val elapsedAll = (clock() - sessionStart).coerceAtLeast(1)
        progress(
            DownloadProgress(
                received = total,
                total = total,
                bytesPerSecond = sessionBytes * 1000 / elapsedAll,
                sourceIndex = 0,
                sourceCount = pool.size,
                sourceLabel = srcLabel,
                resuming = resuming,
            ),
        )
        pool.forEach { ps ->
            val b = sourceBytes[ps.url] ?: 0L
            if (b > 0) {
                runCatching { onRouteCompleted(ps.url, b * 1000 / elapsedAll / 1024) }
            } else {
                runCatching { onRouteFailed(ps.url) }
            }
        }
        writeMeta(
            metaFile,
            meta.copy(
                etag = null,
                sourceUrl = "multi",
                offset = 0,
                segTotal = total,
                segDone = segDone.toList(),
            ),
        )
    }

    /**
     * v2.1.54 慢线整源退场的原子裁决：仅当退场后池内仍至少剩一条线路时才允许
     * （末路豁免）。两条线路同时判定自己过慢时，只有先到者退场——后到者
     * 成为最后一条线路，豁免继续（否则会双双退场、全员无段可接）。
     */
    private fun tryEvictSlow(url: String, evicted: MutableSet<String>, poolSize: Int, lock: Any): Boolean =
        synchronized(lock) {
            if (poolSize - evicted.size <= 1) return false
            evicted.add(url)
            true
        }

    /** 中止后把断点前沿写入 .meta（responseEtag 为本次已验证响应的证据）。 */
    private fun preserveFrontier(
        metaFile: File,
        fingerprint: String,
        meta: PartMeta,
        responseEtag: String?,
        url: String,
        part: File,
    ) {
        runCatching {
            // 零前沿无断点可保留——不产生空 .meta（HTTP 错误/连接即拒的路径零残留）
            if (part.length() <= 0L) return
            writeMeta(
                metaFile,
                PartMeta(fingerprint, responseEtag ?: meta.etag, url, part.length()),
            )
        }
    }

    private class RestartRequiredException(
        val etagChanged: Boolean,
        val crossSource: Boolean,
        val size: Boolean,
    ) : IOException("resume-invalid") {
        fun reason() =
            listOfNotNull(
                "ETag 变化".takeIf { etagChanged },
                "跨源无一致性证据".takeIf { crossSource },
                "Range 总长不符".takeIf { size },
            ).joinToString("·").ifEmpty { "服务端不支持 Range 续传" }
    }

    /** @return 本次会话实测吞吐（KB/s）；@param slowSwitchAllowed 慢速道准入（末道/预算耗尽为 false）。 */
    private suspend fun streamToPart(
        part: File,
        offset: Long,
        meta: DownloadMeta,
        stream: ChunkStream,
        sourceIndex: Int,
        sourceCount: Int,
        url: String,
        expectedSize: Long,
        progress: (DownloadProgress) -> Unit,
        clock: () -> Long,
        slowSwitchAllowed: Boolean,
    ): Long {
        var received = offset
        var windowStart = clock()
        var windowBytes = 0L
        // v8.1.7 慢速道窗口（与停滞闸独立计——观测期与阈值都不同）
        var slowWindowStart = windowStart
        var slowWindowBytes = 0L
        val streamStart = windowStart
        var lastEmit = 0L
        val totalBytes = meta.rangeTotal ?: expectedSize.takeIf { it > 0 } ?: 0L
        part.parentFile?.mkdirs()
        RandomAccessFile(part, "rw").use { raf ->
            raf.seek(offset)
            stream.forEach { buf, n ->
                raf.write(buf, 0, n)
                received += n
                windowBytes += n
                slowWindowBytes += n
                val now = clock()
                if (now - windowStart >= STALL_WINDOW_MS) {
                    if (windowBytes < STALL_MIN_BYTES) {
                        throw DownloadStallException(now - windowStart, windowBytes)
                    }
                    windowStart = now
                    windowBytes = 0
                }
                // v8.1.7 慢速道：30s 窗口均值 < 64KB/s（慢而未停滞）且仍有更优候选
                // → 主动换道。断点不丢（异常路径与停滞闸同一 preserveFrontier 机制，
                // 下一线路 Range 续传）。末道（allowSlowSwitch=false）永不触发——
                // 全网都慢时最后一条线路慢而完成，绝不因慢速道断下载。
                if (now - slowWindowStart >= SLOW_WINDOW_MS) {
                    if (slowSwitchAllowed && slowWindowBytes < SLOW_MIN_BYTES) {
                        throw DownloadSlowException(now - slowWindowStart, slowWindowBytes)
                    }
                    slowWindowStart = now
                    slowWindowBytes = 0
                }
                if (now - lastEmit >= PROGRESS_EMIT_MS) {
                    lastEmit = now
                    val elapsed = (now - streamStart).coerceAtLeast(1)
                    progress(
                        DownloadProgress(
                            received = received,
                            total = totalBytes,
                            bytesPerSecond = (received - offset) * 1000 / elapsed,
                            sourceIndex = sourceIndex,
                            sourceCount = sourceCount,
                            sourceLabel = label(url),
                            resuming = offset > 0,
                        ),
                    )
                }
            }
        }
        // v8.1.7：会话吞吐（onRouteCompleted 回写最快线路缓存用）
        val elapsed = (clock() - streamStart).coerceAtLeast(1)
        return (received - offset) * 1000 / elapsed / 1024
    }

    /** 完整性闸：大小 + SHA-256（流式；不整文件读入内存）。 */
    private fun verify(
        part: File,
        expectedSha256: String?,
        expectedSize: Long,
        sourceIndex: Int,
        sourceCount: Int,
        url: String,
        progress: (DownloadProgress) -> Unit,
    ) {
        if (expectedSize > 0 && part.length() != expectedSize) {
            part.delete()
            throw DownloadIntegrityException(
                "文件大小不符（期望 ${expectedSize / 1024}KB，实收 ${part.length() / 1024}KB）",
            )
        }
        val expected =
            expectedSha256?.takeIf { it.isNotBlank() } ?: run {
                // v2.1.54：清单无 SHA-256（如 GitHub API 兜底渠道的资产无 digest）
                // ——本闸只剩大小校验，如实记日志不再静默放行；安装前的签名
                // 信任闸（UpdateApkVerifier）是不依赖远端哈希的最终防线。
                LogUtils.w("UpdateDownloader: manifest has no sha256, size gate only")
                return
            }
        progress(
            DownloadProgress(
                received = part.length(),
                total = expectedSize,
                bytesPerSecond = 0,
                sourceIndex = sourceIndex,
                sourceCount = sourceCount,
                sourceLabel = label(url),
                resuming = false,
                verifying = true,
            ),
        )
        val actual = part.sha256Hex()
        if (!actual.equals(expected, ignoreCase = true)) {
            part.delete()
            throw DownloadIntegrityException("SHA-256 校验失败（期望 ${expected.take(12)}…，实收 ${actual.take(12)}…）")
        }
    }

    private fun readMeta(metaFile: File, fingerprint: String): PartMeta? =
        runCatching {
            if (!metaFile.exists()) return null
            val m = json.decodeFromString<PartMeta>(metaFile.readText())
            if (m.fingerprint != fingerprint) null else m
        }.getOrNull()

    private fun writeMeta(metaFile: File, meta: PartMeta) {
        runCatching { metaFile.writeText(json.encodeToString(PartMeta.serializer(), meta)) }
    }

    fun label(url: String): String =
        url.substringAfter("//").substringBefore('/').takeIf { it.isNotEmpty() } ?: url
}

internal fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
