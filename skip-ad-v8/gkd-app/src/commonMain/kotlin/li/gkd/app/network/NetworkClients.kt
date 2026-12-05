package li.gkd.app.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.serialization.kotlinx.json.json
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.Json

object NetworkClients {
    // v8.1.1：lazy 槽位可重置——close() 后（DesktopRuntime 关闭/测试顺序/同进程重启）
    // 必须重建，复用已关闭客户端会在新请求上抛 JobCancellationException
    // （Parent job is Completed——全量套件顺序故障根因，非仅测试问题）。
    private var sharedClient = lazy { create() }
    val client: HttpClient
        get() = sharedClient.value

    // v8.0.9：更新清单专用短超时客户端——多源解析最多要串行探测 7 个 @main 源
    // + @tag 探测链 + API 兜底，沿用 15s 整体超时会让弱网下的「已是最新」判定
    // 最坏等待 30s+。清单体量 ≤ 16KB 量级，6s 请求 / 5s 连接 / 5s 读写的
    // 快失败口径与 7.15.14 清单通道（连 6 读 6 / tag 连 3 读 3）同代。
    private var sharedUpdateClient = lazy { createUpdate() }
    val updateClient: HttpClient
        get() = sharedUpdateClient.value

    // v8.1.1：APK 下载专用客户端——【无整体 requestTimeout】。
    // v8.1.0 及以前下载复用 client（requestTimeout 15s 整体上限）：弱网下
    // 3.7MB@250KB/s ≈ 15s 即中途必死且无法续传——「下载到一半失败」的直接
    // 根因之一。大体量传输只保留连接 10s / 读写 20s 的逐段超时，整体时长
    // 不设限（由 UpdateDownloader 停滞闸治理慢死链，而非整体掐断）。
    private var sharedDownloadClient = lazy { createDownload() }
    val downloadClient: HttpClient
        get() = sharedDownloadClient.value

    @Synchronized
    fun close() {
        if (sharedClient.isInitialized()) sharedClient.value.close()
        if (sharedUpdateClient.isInitialized()) sharedUpdateClient.value.close()
        if (sharedDownloadClient.isInitialized()) sharedDownloadClient.value.close()
        // v8.1.1：重建 lazy 槽位——关闭后的实例绝不复用（见上）
        sharedClient = lazy { create() }
        sharedUpdateClient = lazy { createUpdate() }
        sharedDownloadClient = lazy { createDownload() }
    }

    private fun create() =
        HttpClient(OkHttp) {
            // v8.0.8：显式超时兜底——此前未装 HttpTimeout，OkHttp 默认读写超时 10s、
            // 连接超时 10s 且无整体上限；更新检查最多 5 源串行时，弱网下最坏
            // ~50s 才能报「多源均不可达」。15s 上限保证弱网可感知快失败，
            // 单源 10s / 整体 15s 与 7.15.14 网络超时口径一致。
            install(HttpTimeout) {
                requestTimeoutMillis = 15.seconds.inWholeMilliseconds
                connectTimeoutMillis = 10.seconds.inWholeMilliseconds
                socketTimeoutMillis = 10.seconds.inWholeMilliseconds
            }
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        explicitNulls = false
                        encodeDefaults = true
                    },
                    ContentType.Any,
                )
            }
            engine { clientCacheSize = 0 }
        }

    private fun createDownload() =
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                // 大文件下载：整体时长不设限（停滞由 UpdateDownloader 停滞闸治理）
                // v8.2.1：连接 10s→6s、读写 20s→12s——用户实锤「点击下载后一段
                // 时间没有下载」的死线等待主来源：死/慢镜像连接建立 + 响应头
                // 等待各占一个完整超时窗（最坏 10s+20s 才开始换源）。收紧后
                // 死线在最坏 ~18s 内被切走（配合镜像前置与记分卡排序，健康
                // CDN 首源毫秒级出首块，正常路径零影响——读超时只约束
                // 「读阻塞」，慢而流动的流不受影响）。
                requestTimeoutMillis = Long.MAX_VALUE
                connectTimeoutMillis = 6.seconds.inWholeMilliseconds
                socketTimeoutMillis = 12.seconds.inWholeMilliseconds
            }
            engine {
                clientCacheSize = 0
                // v2.1.8：多源并行竞速的调度器配额（「下载还是太慢」修复之一）——
                // OkHttp Dispatcher 默认 maxRequestsPerHost=5：6 段引擎每源
                // 6 工人 + 探测连接同主机并发即 7+，超配额的工人静默排队
                // （并行车道被砍成伪串行——v8.2.4 清单客户端同款坑）。显式
                // 放宽到 16（与 createUpdate 同口径），确保段级工人真正并行。
                config {
                    val okDispatcher = okhttp3.Dispatcher()
                    okDispatcher.maxRequests = 32
                    okDispatcher.maxRequestsPerHost = 16
                    dispatcher(okDispatcher)
                }
            }
        }

    private fun createUpdate() =
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 6.seconds.inWholeMilliseconds
                connectTimeoutMillis = 5.seconds.inWholeMilliseconds
                socketTimeoutMillis = 5.seconds.inWholeMilliseconds
            }
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        explicitNulls = false
                        encodeDefaults = true
                    },
                    ContentType.Any,
                )
            }
            engine {
                clientCacheSize = 0
                // v8.2.4 相内并行探测（UpdateResolution.probePhase）：@tag 相
                // 8 并发（4 tag × 2 域）、@main 相 9 并发——同域最多 4-5 路
                // （gcore/cdn 各 4 tag + cdn 双仓 @main）。OkHttp Dispatcher
                // 默认 maxRequestsPerHost=5 恰好卡线：超限请求排队反而退化成
                // 伪串行（并行白做）。显式放宽到 16，确保并行真正并行。
                // （Builder 无 dispatcher getter——须新建 Dispatcher 实例经
                // setter 注入，直改 engine.dispatcher 会撞 Ktor 协程调度器。）
                config {
                    val okDispatcher = okhttp3.Dispatcher()
                    okDispatcher.maxRequests = 32
                    okDispatcher.maxRequestsPerHost = 16
                    dispatcher(okDispatcher)
                }
            }
        }
}
