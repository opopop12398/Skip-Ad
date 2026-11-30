package li.gkd.app.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.settings.SettingsStorage

/**
 * v8.2.0 下载线路记分卡（静态优先 + 零探测）。
 *
 * 用户指令（2026-12-01）：「静态优先、零预探测——下载直接开始，不要每次测速判断。」
 * v8.1.3~v8.1.9 的「下载前并行轻量探测（每源 64KB / 4.5s）」已**永久移除**
 * （CLAUDE.md §一 探测永久移除声明，不得以任何理由加回）：探测窗口是用户感知
 * 「下载变慢」的直接来源。线路质量认知只来自真实下载结果——每次下载结束后
 * 回写记分卡，下次按分排序直连，下载过程零网络、零预判、即时返回。
 *
 * · key = host（[UpdateDownloader.label] 同源提取）——**非完整 URL**：镜像 URL
 *   @tag 锁定含版本号、每版必变，按 URL 记分等于每版清零（v8.1.x 6h 缓存的实际缺陷，
 *   用户感知「每次新版本又要慢一次」）；host 键跨版本持续累积线路认知；
 * · 记分 = EMA 吞吐（α=0.3，约 3 次采样半衰）；失败 ×0.2 降权 + 连续 2 败 24h
 *   冷却（排序殿后、不清零、不永久拉黑——线路可能恢复）；
 * · 无数据线路用静态先验分（按位置递减：256→8 KB/s 当量）参与统一降序稳定排序
 *   （实测分与先验分同一数轴：实测好的镜像浮上来，实测差的沉下去）；
 * · 记分卡损坏 / 读失败 / 为空 → 静态序原样返回（记分卡异常绝不导致无法更新）。
 *
 * 下载中的「不随便切换」仍由既有下载器治理（停滞闸 / 慢速道 / 断点续传 / 末道
 * 豁免全部保留不动）——线路健康时零开销直连满速，这正是「敢用静态序」的前提。
 *
 * 日志（download_route_order / download_route_remembered）只记域名标识，绝不落
 * 完整 URL（path/query/token 脱敏，与 v8.1.x 同口径）。
 */
object MirrorRoutePlanner {
    /** EMA 平滑系数 α = 3/10（约 3 次采样半衰：新值占 30%）。 */
    const val EMA_ALPHA_NUM = 3L
    const val EMA_ALPHA_DEN = 10L

    /** 失败降权系数（EMA × 2/10——一次失败即深度降权，但不清零）。 */
    internal const val FAIL_DECAY_NUM = 2L
    internal const val FAIL_DECAY_DEN = 10L

    /** 连续失败进入冷却的阈值。 */
    const val COOLDOWN_AFTER_FAILS = 2

    /** 冷却时长 24h：线路可能恢复——殿后不清零，绝不永久拉黑。 */
    const val COOLDOWN_MS: Long = 24L * 3600_000

    /** 静态先验分（KB/s 当量）：第 i 名 = 256 >> i（最低 8）。弱先验——实测主导。 */
    const val PRIOR_KBPS: Long = 256
    internal const val PRIOR_FLOOR_KBPS = 8L

    /** 冷却中线路的综合分（负值 → 一切非冷却线路之后）。 */
    internal const val COOLDOWN_SCORE = -1L

    /** 保序去重（apkUrl 与 mirrors 重复在历史清单中真实出现过）。 */
    fun dedupe(urls: List<String>): List<String> = urls.distinct()

    /**
     * 输出下载线路顺序——**零网络、零探测、即时返回**：
     * 1. 综合分（实测 EMA 或静态先验）降序稳定排序（无数据线路之间保持静态相对序）；
     * 2. 冷却线路殿后（不清零不丢弃，原始 URL 永不丢弃）；
     * 3. store 为 null / 读失败 / 空 → 静态序原样（绝不阻断下载）。
     */
    fun order(
        urls: List<String>,
        store: RouteScoreStore?,
        clock: () -> Long = System::currentTimeMillis,
        log: (String) -> Unit = {},
    ): List<String> {
        val candidates = dedupe(urls)
        if (candidates.size <= 1) return candidates
        val scores = runCatching { store?.readAll() }.getOrNull().orEmpty()
        val now = clock()
        val ranked =
            candidates
                .mapIndexed { index, url -> url to effectiveScore(scores[UpdateDownloader.label(url)], index, now) }
                .sortedByDescending { it.second }
                .map { it.first }
        log("download_route_order: " + ranked.joinToString(" > ") { UpdateDownloader.label(it) })
        return ranked
    }

    /** 综合分：冷却 → [COOLDOWN_SCORE]；有实测 → EMA；无实测 → 静态先验。 */
    internal fun effectiveScore(
        score: RouteScore?,
        staticIndex: Int,
        now: Long,
    ): Long =
        when {
            score == null -> priorScore(staticIndex)
            score.cooldownUntil > now -> COOLDOWN_SCORE
            else -> score.emaKbps
        }

    private fun priorScore(index: Int): Long = (PRIOR_KBPS shr index.coerceAtMost(5)).coerceAtLeast(PRIOR_FLOOR_KBPS)

    /**
     * 真实下载成功后的回写（[UpdateDownloader.onRouteCompleted] 钩子）：
     * EMA 更新 + 清失败计数与冷却。写失败不影响下载结果。
     */
    fun onCompleted(
        store: RouteScoreStore?,
        url: String,
        kbps: Long,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        updateScore(store, url, clock) { prev ->
            val base = prev?.emaKbps ?: 0L
            val ema = if (base <= 0L) kbps else base + (kbps - base) * EMA_ALPHA_NUM / EMA_ALPHA_DEN
            RouteScore(emaKbps = ema.coerceAtLeast(0L), fails = 0, cooldownUntil = 0, updatedAt = clock())
        }
    }

    /**
     * 真实下载失败后的回写（[UpdateDownloader.onRouteFailed] 钩子）：
     * EMA ×0.2 降权 + 失败计数 +1；连续 ≥2 败 → 24h 冷却（不清零）。
     */
    fun onFailed(
        store: RouteScoreStore?,
        url: String,
        clock: () -> Long = System::currentTimeMillis,
    ) {
        updateScore(store, url, clock) { prev ->
            val fails = (prev?.fails ?: 0) + 1
            val ema = ((prev?.emaKbps ?: PRIOR_KBPS) * FAIL_DECAY_NUM / FAIL_DECAY_DEN).coerceAtLeast(0L)
            val cooldown =
                if (fails >= COOLDOWN_AFTER_FAILS) {
                    clock() + COOLDOWN_MS
                } else {
                    prev?.cooldownUntil ?: 0L
                }
            RouteScore(emaKbps = ema, fails = fails, cooldownUntil = cooldown, updatedAt = clock())
        }
    }

    private inline fun updateScore(
        store: RouteScoreStore?,
        url: String,
        clock: () -> Long,
        crossinline transform: (RouteScore?) -> RouteScore,
    ) {
        if (store == null) return
        runCatching {
            val host = UpdateDownloader.label(url)
            val all = store.readAll().toMutableMap()
            all[host] = transform(all[host])
            store.writeAll(all)
        }
    }
}

/** 单条线路记分卡（按 host 键持久化）。 */
@Serializable
data class RouteScore(
    /** EMA 吞吐（KB/s）——真实下载会话实测（成功回写；失败 ×0.2）。 */
    val emaKbps: Long = 0,
    /** 连续失败计数（成功清零）。 */
    val fails: Int = 0,
    /** 冷却截止时间戳（连续 2 败后 24h；期间排序殿后）。 */
    val cooldownUntil: Long = 0,
    val updatedAt: Long,
)

/** 记分卡存储接口（生产为设置目录 JSON 文件；测试为内存实现）。 */
interface RouteScoreStore {
    fun readAll(): Map<String, RouteScore>

    fun writeAll(scores: Map<String, RouteScore>)

    /** 整卡失效（用户手动重置/诊断用）。 */
    fun invalidate()
}

/** 生产存储：与设置存储同生命周期（download_route_scores.json，原子写）。 */
class SettingsRouteScoreStore(
    private val storage: SettingsStorage,
) : RouteScoreStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Serializable
    private data class ScoresFile(val scores: Map<String, RouteScore> = emptyMap())

    override fun readAll(): Map<String, RouteScore> {
        val text = runCatching { storage.read(FILE) }.getOrNull() ?: return emptyMap()
        if (text.isBlank()) return emptyMap()
        return runCatching { json.decodeFromString<ScoresFile>(text).scores }.getOrDefault(emptyMap())
    }

    override fun writeAll(scores: Map<String, RouteScore>) {
        runCatching {
            storage.writeAtomically(FILE, json.encodeToString(ScoresFile.serializer(), ScoresFile(scores)))
        }
    }

    override fun invalidate() {
        runCatching { storage.writeAtomically(FILE, "") }
    }

    private companion object {
        const val FILE = "download_route_scores.json"
    }
}
