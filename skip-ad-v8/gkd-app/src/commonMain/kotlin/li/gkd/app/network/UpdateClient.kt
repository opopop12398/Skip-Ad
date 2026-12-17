package li.gkd.app.network

import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.onDownload
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.util.cio.writeChannel
import io.ktor.utils.io.copyAndClose
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import li.gkd.app.META
import li.gkd.app.logging.LogUtils

/**
 * One update channel. Manifest channels serve update/latest.json; ReleaseApi serves GitHub JSON.
 */
internal sealed interface UpdateChannel {
    val id: String

    data class Manifest(override val id: String, val url: String) : UpdateChannel

    data class ReleaseApi(override val id: String, val url: String) : UpdateChannel
}

/**
 * v8.0.9 多源更新解析策略（结构性回归修复）。
 *
 * 事故（2026-11-27，v8.0.7 用户检测不到 v8.0.8）：v8.0.x 客户端 `fetchUpdate()` 按序取【首个成功源】即返回——v8.0.8 发布后 jsDelivr
 * cdn+gcore 两域对 @main 清单 持续返回陈旧缓存（17h+ 仍 87100），首个成功源的 87100 掩盖了 raw/fastly/testingcf/ kilo 域上的新鲜
 * 88000，全体用户被判「已是最新」。7.15.x 时代的 `UpdateManifest.java` 多源合流架构（取 versionCode 最大者 + @tag 不可变键探测 +
 * GitHub API 兜底）在 v8.0.x 重写时丢失——本轮恢复并传承：
 *
 * - @tag 探测链（v8.1.9 前置，不可变键优先）：tag 指向固定 commit、无源站分支缓存，发布即新鲜（发布流程保证 清单先于打 tag 提交，tag 树自含本版清单）。任何「发现更新」的结论优先出自本链——@main 缓存再脏也无法伪造或掩盖更新。
 * - @main 链（v8.1.9 降为兜底）：任何单源返回 versionCode <= 当前都【绝不】单独构成「已是最新」结论。
 * - GitHub Releases API 兜底：匿名 /releases/latest（versionCode 自 Release 正文 「versionCode: N」行提取——显式抬码后
 *   tag 公式不可用）。
 * - 全部通道失败 → 抛出最后一次失败（UI 显示检查失败，绝不伪装「已是最新」）。
 * - 至少一个通道给出有效清单且 versionCode <= 当前 → 诚实的「暂无更新」。
 *
 * v8.2.4 相内并行（用户实锤「进 app 版本通知得好大一会才弹」）：旧版 16 个
 * 通道全串行（8 @tag + 7 @main + 1 API），弱网下单源 6s 超时 × 8 = 48s+
 * 才能给结论。@tag→@main→API 的相序保持。
 *
 * v2.1.13 相间合流 + 相内全等（用户实锤「无论什么版本，检查更新直接可以
 * 下载最新版本」）：废除两处「快路径」——①相内任一通道 versionCode >
 * 当前即取消兄弟并 break（@main 相内陈旧源先返回中间版本清单会锁死爬升链，
 * 例：v2.1.8 用户从陈旧源先拿到 v2.1.9 清单 (90400>90300) 立即锁定，而
 * 新鲜源稍后才有 v2.1.12 (90700)）；②相间发现更新即短路后续相（@tag 相
 * 探到步长内中间 tag (v2.1.9) 即返回，@main 相拿到的最新版 (v2.1.12)
 * 永不被咨询——用户被迫 v2.1.8→2.1.9→2.1.10→2.1.11→2.1.12 逐级五连升，
 * 即 #2122「更新五六次才好」的残留根因）。新语义：三相全部探测、相内等
 * 全部通道完成，全程取 versionCode 最大者——任何版本检查更新一步直达
 * 最新版。代价：最坏耗时 = 3 相 × 最慢单源（≤6s）；正常网络下健康源
 * <1s 并行返回，总耗时几乎不变。
 */
/* v2.1.1 在途共享器：同一段昂贵的拉取（更新清单检查）冷启动预热与后续
 * 调用之间【仅共享在途】——已完成（成功/失败）绝不复用旧结果，后续调用
 * 全新发起（手动检查/失败重试永远新鲜）；失败 deferred 即刻出清不残留。 */
internal class InFlightShare<T> {
    @Volatile
    private var inFlight: Deferred<T>? = null

    fun start(scope: CoroutineScope, block: suspend () -> T): Deferred<T> =
        synchronized(this) {
            inFlight?.let { d -> if (!d.isCompleted) return d }
            scope
                .async { block() }
                .also { d ->
                    inFlight = d
                    d.invokeOnCompletion {
                        synchronized(this) {
                            if (inFlight === d) inFlight = null
                        }
                    }
                }
        }
}

internal object UpdateResolution {
    /**
     * 候选 tag 集（下一补丁 + 下两个 minor——7.15.x 同款步长覆盖；更大跳版由 @main/API 链覆盖）。
     *
     * v8.3.0 重启阶梯（永久）：versionName 自 8.x 重启为 v2.1.0（versionCode 持续
     * 89xxx 递增——8.2.10 → 2.1.0 是升级不是降级）。旧步长阶梯从 8.x 推不出 v2.x，
     * 不补位则 @tag 前置链（§5.5.3「发现更新结论出自不可变键」）永远探不到重启
     * 版本、只能靠 @main/API 兜底——违反 §5.5.4 发布步长连续铁律。v1.0.0-v1.3.0 /
     * v2.0.0 为项目首批历史 tag（Release 已删但 tag 名不可复用——§5.5 同名替换
     * 禁令，CDN 陈旧字节回放风险），故自 v2.1.0 起步。
     */
    fun candidateTags(versionName: String): List<String> {
        val parts = versionName.trim().removePrefix("v").split(".")
        if (parts.size < 2) return RESTART_LADDER
        val major = parts[0].toIntOrNull() ?: return RESTART_LADDER
        val minor = parts[1].toIntOrNull() ?: return RESTART_LADDER
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val normal = listOf(
            "v$major.$minor.${patch + 1}",
            "v$major.${minor + 1}.0",
            "v$major.${minor + 1}.1",
            "v$major.${minor + 2}.0",
        )
        // 已在新系列（v2.1+）：正常步长天然覆盖后续版本，无需补位；
        // 旧系列（8.x/7.x/1.x/2.0.x）必须补重启档。
        // 注意：不能写 major >= 2（8.x 同样 ≥2 会漏补——v8.3.0 首版即踩此坑，
        // 测试 candidateTagsCoverVersionRestartLadder 拦住）。
        val onNewSeries = major == 2 && minor >= 1
        return if (onNewSeries) normal else normal + RESTART_LADDER
    }

    /** 版本号重启档（v8.3.0 起永久保留——任何未来会话不得移除）。
     *  v2.1.4：补 v2.1.4 档；v2.1.5：补 v2.1.5 档（召回版 2.1.3/2.1.4 后的落点）——新系列最新版作为旧系列客户端的落点（减少
     *  跳版次数，#2122「更新五六次才好」的收敛项之一）。
     *  v2.1.8：补 v2.1.8 档，跳过 v2.1.6/v2.1.7（两版均被召回——召回版不作
     *  落点，旧客户端落在召回版上会再吃一次坏版本）。 */
    private val RESTART_LADDER = listOf("v2.1.0", "v2.1.1", "v2.1.2", "v2.1.3", "v2.1.4", "v2.1.5", "v2.1.8", "v2.1.12", "v2.2.0")

    /** 单通道探测结果（async 边界内传值——异常不跨协程边界抛）。 */
    private class Probe(
        val manifest: NewVersion? = null,
        val error: Exception? = null,
    )

    /**
     * 一相并行探测：全部通道同时发出，等【全部】完成后返回本相 versionCode
     * 最高的有效清单（v2.1.13 全等语义——先完成的陈旧源可能只携带中间版本
     * 清单，提前 break 会锁死多步跳版的爬升链；慢源/超时源降级为失败记录，
     * 不阻塞裁决）。返回 (best, lastError)。
     */
    private suspend fun probePhase(
        channels: List<UpdateChannel>,
        fetch: suspend (UpdateChannel) -> NewVersion,
        logFailure: (UpdateChannel, Exception) -> Unit,
    ): Pair<NewVersion?, Exception?> = coroutineScope {
        var best: NewVersion? = null
        var lastError: Exception? = null
        val pending =
            channels
                .map { ch ->
                    async {
                        try {
                            Probe(manifest = fetch(ch))
                        } catch (e: CancellationException) {
                            // 两类取消必须区分（v8.2.5 加固——弱网单域名挂死不再炸整相）：
                            // ① 作用域级（调用方放弃）——协程已不在岗，如实重抛
                            //    （正常取消语义；v2.1.13 全等语义下不再有「兄弟
                            //    发现更新取消本通道」的相内取消源）；
                            // ② 通道级（Ktor HttpTimeout 的 requestTimeout 内部即
                            //    withTimeout，抛 TimeoutCancellationException 家族——
                            //    jsDelivr 被污染域名「连得上但 6s 不出块」的真实形态）
                            //    ——本协程仍活着，降级为本通道失败记录，绝不扩散。
                            if (!currentCoroutineContext().isActive) throw e
                            logFailure(ch, e)
                            Probe(error = e)
                        } catch (e: Exception) {
                            logFailure(ch, e)
                            Probe(error = e)
                        }
                    }
                }.toMutableList()
        while (pending.isNotEmpty()) {
            // 等任一完成；每份结果都参与合流（v2.1.13：谁 versionCode 高听谁的，
            // 完成顺序不再影响裁决——防止先到的陈旧清单锁死中间版本）
            val (done, probe) =
                select {
                    pending.map { d -> d.onAwait { d to it } }
                }
            pending.remove(done)
            val manifest = probe.manifest
            if (manifest != null) {
                if (best == null || manifest.versionCode > best!!.versionCode) best = manifest
            } else {
                lastError = probe.error
            }
        }
        best to lastError
    }

    /** @return 版本最高的有效清单：versionCode > current 即被发现的新版本； 全通道均失败时抛出最后一次异常（绝不返回伪造结果）。 */
    suspend fun resolveLatest(
        currentVersionCode: Int,
        mainChannels: List<UpdateChannel>,
        tagChannels: List<UpdateChannel>,
        apiChannels: List<UpdateChannel>,
        fetch: suspend (UpdateChannel) -> NewVersion,
        logFailure: (UpdateChannel, Exception) -> Unit = { _, _ -> },
    ): NewVersion {
        var best: NewVersion? = null
        var lastError: Exception? = null
        // v8.1.9 @tag 不可变链前置（2026-11-30 错签分发事故结构性修复）：
        // @tag URL 指向固定 commit（发布流程保证 tag 树自含本版清单），
        // jsDelivr 对 @tag 无分支解析缓存、恒新鲜——@main 缓存再脏也无法
        // 伪造/掩盖更新（不可变键优先的裁决顺序；「快路径锁定毒清单」
        // 事故的完整叙述见 git 历史 v8.1.9 注释）。
        // v2.1.13 相间合流（用户实锤「无论什么版本检查更新直接下载最新版」）：
        // @tag 相探到步长内中间版本（如 v2.1.9）不再短路——@main 相的最新
        // 清单（v2.1.12+）随后合流取最大，一步直达；三相全跑完才裁决。
        // 语义保障：①「已是最新」结论仍建立在全通道探测之上；②多步跳版
        // 时 @main/API 的新鲜高版本永远有机会覆盖 @tag 的中间版本。
        for (phase in listOf(tagChannels, mainChannels, apiChannels)) {
            if (phase.isEmpty()) continue
            val (phaseBest, phaseError) =
                probePhase(
                    channels = phase,
                    fetch = fetch,
                    logFailure = logFailure,
                )
            phaseBest?.let { if (best == null || it.versionCode > best!!.versionCode) best = it }
            phaseError?.let { lastError = it }
            /* v2.1.13：相间不再短路——@tag 相探到中间版本后 @main/API 相的
             * 最新清单仍要合流取最大（用户实锤「一步直达最新版」；历史快
             * 路径「发现即返回」是多步跳版时锁死中间版本的病灶）。 */
        }
        return best ?: throw lastError ?: IllegalStateException("no update source configured")
    }
}

object UpdateClient {
    // 更新清单拉源（v8.0.9）：国内可达的 jsDelivr 四域 + kilo 历史域优先（墙内快路径），
    // raw 双仓殿后（墙外快路径/墙内被阻断时由前面的域兜底）。
    // v2.1.13 全等语义：相内全部并行探测、取 versionCode 最大者（顺序仅
    // 影响同分时的 best 归属）。
    // v8.2.4：+gh-proxy 代理 raw（大陆恒可达恒新鲜——实测见 AppLinks 注释）。
    // v2.1.44 死道剪除：ghfast.top 移除（2026-12-16 通道实测整域 000——
    // 连接层全灭，非限流非慢，记分卡无自愈面）。
    private val manifestSources =
        listOf(
            AppLinks.StableUpdate,
            AppLinks.StableUpdateGcore,
            AppLinks.StableUpdateFastly,
            AppLinks.StableUpdateTestingcf,
            AppLinks.StableUpdateGhProxy,
            // v2.1.21：Gitee 官方镜像仓清单源（大陆直连类——jsDelivr 全域
            // 污染 + 双代理劣化的极端窗口第三类源；相内并行全等语义不变）。
            AppLinks.StableUpdateGitee,
            AppLinks.StableUpdateLegacy,
            AppLinks.StableUpdateRaw,
            AppLinks.StableUpdateLegacyRaw,
        )

    // @tag 探测链域（≤2 域快失败——7.15.x 同款预算收敛）。
    private val tagProbeHosts =
        listOf(AppLinks.UpdateTagProbeHostGcore, AppLinks.UpdateTagProbeHostCdn)

    // v2.1.1 @tag 相加速通道：gh-proxy 代理 raw @tag（tag ref 指向固定
    // commit，不可变键语义不变）。此前首相只有 jsDelivr 双域——大陆被污染/挂死
    // 时首见横幅要等整相超时才轮到 @main 相的代理源（「进 app 过好大一会才弹」
    // 残余根因）；本通道加入后首相即有恒可达快源（实测 200 · 0.7-0.93s ·
    // 缺 tag 404 快失败）。每 tag 3 通道 × ≤7 tag ≤ 21 并发，域均摊 ≤7/域
    // ≤ OkHttp 16/域 上限，相内并行语义不变。
    // v2.1.44：ghfast.top 死道剪除（整域 000——探测预算不再被死道白耗）。
    private val tagProbeProxies =
        listOf(AppLinks.UpdateTagProbeHostGhProxy)

    /* v2.1.1 启动预热 + 在途共享（用户指令「优化提速版本更新后的版本弹窗」
     * 结构性根治——连续四轮只砍 JS 定时器毫秒后仍被提「慢」的真正根因）═══
     * 此前：检查链要等 WebView 装载（冷启动 0.5~1.5s）+ JS init + 120ms 触发
     * 才发起，网络检查与装载窗口纯串行。现在 MainActivity 预热线冷启动即发起
     * （prewarm），JS 首问（netGetUpdateAsync → fetchUpdateShared）直接加入在途
     * 请求（零重发零等待）——首见横幅到场时间 = max(装载, 网络) 而非二者之和。 */
    private val fetchShare = InFlightShare<NewVersion>()

    /** 预热：冷启动即发起清单检查（在途共享给 JS 首问）。幂等——已有在途则不重发。 */
    fun prewarm(scope: CoroutineScope) {
        fetchShare.start(scope) { fetchUpdate() }
    }

    /** JS 首问/手动检查入口：加入在途预热请求（在途才共享；完成后全新发起）。 */
    suspend fun fetchUpdateShared(scope: CoroutineScope): NewVersion =
        fetchShare.start(scope) { fetchUpdate() }.await()

    /**
     * 多源合流解析（v8.0.9 结构性修复）：任一新鲜源即可发现新版本； 单一 CDN 陈旧缓存不再能让用户被判「已是最新」。 Throws the last failure when
     * every source is unreachable.
     */
    suspend fun fetchUpdate(): NewVersion {
        val mainChannels = manifestSources.map { UpdateChannel.Manifest(it, it) }
        val tagChannels =
            UpdateResolution.candidateTags(META.versionName).flatMap { tag ->
                buildList {
                    tagProbeHosts.forEach { host ->
                        add(UpdateChannel.Manifest("tag:$tag@$host", AppLinks.stableUpdateTagUrl(host, tag)))
                    }
                    tagProbeProxies.forEach { host ->
                        add(UpdateChannel.Manifest("tag:$tag@$host", AppLinks.stableUpdateTagUrlProxied(host, tag)))
                    }
                }
            }
        val apiChannels =
            listOf(UpdateChannel.ReleaseApi(AppLinks.GithubReleaseApi, AppLinks.GithubReleaseApi))
        return UpdateResolution.resolveLatest(
            currentVersionCode = META.versionCode,
            mainChannels = mainChannels,
            tagChannels = tagChannels,
            apiChannels = apiChannels,
            fetch = ::fetchChannel,
            logFailure = { channel, e ->
                logNetworkFailure("Update channel failed: ${channel.id}", e)
            },
        )
    }

    /** Real production fetch path for one channel (internal for direct test fidelity). */
    internal suspend fun fetchChannel(channel: UpdateChannel): NewVersion =
        when (channel) {
            is UpdateChannel.Manifest ->
                NetworkClients.updateClient
                    .get(channel.url) {
                        expectSuccess = true
                        // 防御 ISP 透明代理缓存：显式要求不走缓存（OkHttp 本身无响应缓存）。
                        header(HttpHeaders.CacheControl, "no-cache")
                    }
                    .body<NewVersion>()
                    .validated(META.appId)
            is UpdateChannel.ReleaseApi -> {
                val text =
                    NetworkClients.updateClient
                        .get(channel.url) {
                            expectSuccess = true
                            header(HttpHeaders.Accept, "application/vnd.github+json")
                            header(HttpHeaders.CacheControl, "no-cache")
                        }
                        .bodyAsText()
                parseGithubRelease(text)?.validated(META.appId)
                    ?: throw IllegalStateException(
                        "release body lacks the explicit versionCode line",
                    )
            }
        }

    /**
     * GitHub Releases API 兜底解析。versionCode 必须来自正文行首「versionCode: N」 （显式抬码后 8.0.9 ≠ 公式 80900，tag
     * 公式不可用；无该行的正文按 7.15.x 同款契约视为不可用通道）。
     */
    internal fun parseGithubRelease(text: String): NewVersion? {
        val root = Json.parseToJsonElement(text).jsonObject
        val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
        val body = root["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val versionCode =
            Regex("(?m)^\\s*versionCode:\\s*(\\d+)\\s*$")
                .find(body)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull() ?: return null
        val asset =
            root["assets"]
                ?.jsonArray
                ?.firstOrNull {
                    it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true
                }
                ?.jsonObject ?: return null
        val apkUrl = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return null
        val size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0L
        val digest =
            asset["digest"]?.jsonPrimitive?.contentOrNull?.removePrefix("sha256:")?.takeIf {
                it.isNotBlank()
            }
        return NewVersion(
            versionName = tag.removePrefix("v"),
            versionCode = versionCode,
            releaseTag = tag,
            releaseNotes = body.takeIf { it.isNotBlank() },
            // v8.1.5：发布时间透传（版本页记录自愈——与清单渠道同语义）。
            publishedAt = root["published_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            apkUrl = apkUrl,
            apkSha256 = digest,
            apkSize = size,
        )
    }

    suspend fun download(
        url: String,
        file: File,
        size: Long,
        expectedSha256: String?,
        progress: (Float) -> Unit,
    ) {
        // v8.1.1：单一地址下载改走断点续传引擎（无整体超时；停滞/中断可断点重试）。
        // 语义与 v8.0.x 保持兼容：成功后 SHA-256 校验，失败删档；进度终点归一。
        UpdateDownloader.download(
            source = KtorDownloadSource(NetworkClients.downloadClient),
            urls = listOf(url),
            target = file,
            fingerprint = "single:$url:${expectedSha256.orEmpty()}:$size",
            expectedSha256 = expectedSha256,
            expectedSize = size,
            progress = { p -> if (size > 0) progress((p.received.toFloat() / size).coerceIn(0f, 1f)) },
            logFailure = { operation, e -> logNetworkFailure(operation, e) },
        )
        // v8.1.1：成功后进度归一（传输中的进度发射按 250ms 节流，终点显式归一）
        if (size > 0) progress(1f)
    }

    /**
     * v8.0.9：下载镜像链——首源失败按序回退（github.com Release 资产墙内可达性 不稳定；gcore CDN 仓库 dist 归档与 Release
     * 资产同字节同源），每次尝试 都走同一 SHA-256 校验；全部失败抛最后一次异常（已删档）。
     *
     * v8.1.1：内核升级为断点续传多源引擎（Range + ETag + 停滞闸 + 失败自动切换 + 完整性闸），
     * 对外语义不变；中断后保留 .part 断点，重试从断点继续。
     */
    suspend fun downloadFirstAvailable(
        urls: List<String>,
        file: File,
        size: Long,
        expectedSha256: String?,
        progress: (Float) -> Unit,
    ) =
        downloadFirstAvailableWith(urls, file, size, expectedSha256, progress) { operation, e ->
            logNetworkFailure(operation, e)
        }

    /** 独立可测实现：日志通道注入（不耦合存储生命周期）。 */
    internal suspend fun downloadFirstAvailableWith(
        urls: List<String>,
        file: File,
        size: Long,
        expectedSha256: String?,
        progress: (Float) -> Unit,
        logFailure: (String, Exception) -> Unit,
    ) {
        require(urls.isNotEmpty()) { "no download url provided" }
        UpdateDownloader.download(
            source = KtorDownloadSource(NetworkClients.downloadClient),
            urls = urls,
            target = file,
            fingerprint = "mirror:${expectedSha256.orEmpty()}:$size",
            expectedSha256 = expectedSha256,
            expectedSize = size,
            progress = { p ->
                if (size > 0) progress((p.received.toFloat() / size).coerceIn(0f, 1f))
            },
            logFailure = logFailure,
        )
        // v8.1.1：成功后进度归一（兼容旧断言口径）
        if (size > 0) progress(1f)
    }

    /**
     * v8.1.1：更新下载富状态入口（UpdateStatus 专用）。
     *
     * v8.2.0 静态优先 + 记分卡（用户指令「静态优先、零预探测」）：开始下载前经
     * [MirrorRoutePlanner.order] 按记分卡排序——**零网络零探测即时返回**；无记分卡
     * 数据时即静态序（镜像在前、GitHub 官方 apkUrl 殿后兜底——官方最不会死、仅部分
     * 地区慢；v8.1.x 及以前 apkUrl 居首位对国内用户常是最慢首发线路）。线路质量认知
     * 只来自真实下载结果：完成后 onRouteCompleted 回写 EMA，失败时 onRouteFailed
     * 降权/冷却（换道治理——停滞闸/慢速道/断点续传/末道豁免——全部保留在下载器）。
     *
     * 返回校验通过（大小 + SHA-256）并已原子落位的文件；富进度含
     * 速度/已下载/当前源/切换中/校验中状态；取消保留断点，重试从断点继续。
     *
     * @param scoreStore 线路记分卡（null = 只按静态序下载不记分——独立 JVM 测试用）
     */
    suspend fun downloadResumable(
        version: NewVersion,
        target: File,
        progress: (DownloadProgress) -> Unit,
        scoreStore: RouteScoreStore? = null,
    ): File {
        val urls =
            buildList {
                // v8.2.0 静态序：镜像在前、GitHub 官方 apkUrl 殿后兜底（§一 四层结构第 1/4 层）。
                for (mirror in version.apkMirrors) {
                    if (mirror.startsWith("https://")) add(mirror)
                }
                if (version.apkUrl.startsWith("https://")) add(version.apkUrl)
            }
        val ordered =
            MirrorRoutePlanner.order(
                urls = urls,
                store = scoreStore,
                log = { LogUtils.i(it) },
            )
        return UpdateDownloader.download(
            source = KtorDownloadSource(NetworkClients.downloadClient),
            urls = ordered,
            target = target,
            fingerprint = "v${version.versionCode}:${version.apkSha256.orEmpty()}:${version.apkSize}",
            expectedSha256 = version.apkSha256,
            expectedSize = version.apkSize,
            progress = progress,
            logFailure = { operation, e -> logNetworkFailure(operation, e) },
            logEvent = { LogUtils.i(it) },
            // v8.2.0：真实下载结果回写记分卡（host 键，跨版本持续累积线路认知）——
            // 成功 → EMA 更新；失败（换道前/末道）→ 降权 + 连续 2 败 24h 冷却。
            // 回写失败不影响下载结果（缓存写失败绝不冒充下载失败）。
            onRouteCompleted = { url, kbps ->
                MirrorRoutePlanner.onCompleted(scoreStore, url, kbps)
                LogUtils.i("download_route_remembered: ${UpdateDownloader.label(url)} ($kbps KB/s)")
            },
            onRouteFailed = { url ->
                MirrorRoutePlanner.onFailed(scoreStore, url)
                LogUtils.i("download_route_demoted: ${UpdateDownloader.label(url)}")
            },
            // v2.1.4：并行分段（「不开 VPN 慢得要死/几乎下载不了」根治——用户指令
            // 2026-12-04；跨境代理单流天花板 ~200-400KB/s，四段并发 ≈ 3-4 倍）。
            parallel = true,
        )
    }
}
