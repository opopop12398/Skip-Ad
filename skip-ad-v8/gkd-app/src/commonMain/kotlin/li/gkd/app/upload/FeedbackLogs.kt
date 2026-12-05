package li.gkd.app.upload

import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.META
import li.gkd.app.data.currentDeviceInfo
import li.gkd.app.logging.LogUtils
import li.gkd.app.network.FeedbackUploader
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.settings.FileSettingsStorage
import li.gkd.app.storage.appStorage
import li.gkd.db.Db

/**
 * Shared feedback report building and auto-upload bookkeeping.
 *
 * v8.1.4 归并更新（Issue 数量激增治理）：自动日志通道不再每次新建 Issue——
 * 同一设备（安装内稳定随机设备号）首次上传创建专属 Issue，后续有新内容时
 * PATCH 更新该 Issue 正文与标题；Issue 被维护者关闭/删除后下一次有新内容才
 * 重建。手动上传 / 意见反馈通道保持每次新建（每次都是独立的用户诉求）。
 *
 * v8.1.6 频率降噪（用户指令「24小时3次自动提交取消，72小时自动提交一次」）：
 * 自动间隔 8 小时 → 72 小时（旧形态 12h 窗口实测 149 份 Issue 中绝大多数为
 * 8 小时自动引擎日志）。配合 v8.1.4 归并更新，自动通道 Issue 增量双闸压制。
 *
 * v2.1.5 断流自愈（CLAUDE.md §二十九 12-03 断流事故）：①关闭态 Issue 原地
 * PATCH 归档不再重建（反馈到 FeedbackUploader.updateIssue）；②403/429 二级
 * 限流感知退避——重试地板 1h → 6h，封锁窗口内不再每小时空转。
 * v2.1.5 免费数据库通道（用户指令「用别的方法把日志和反馈放到免费数据库里
 * 去，不要被限流」）：自动引擎日志优先写 device-logs 分支的每设备文件
 * （FeedbackUploader.putDeviceLogFile——文件级写入零 issue 创建）；文件库
 * 失败才回退 Issue 通道（存量设备优先 PATCH，创建量零增量）。
 */
object FeedbackLogs {
    const val AUTO_UPLOAD_INTERVAL_MS = 72 * 60 * 60 * 1000L

    /** v8.2.3 上传尝试预占窗（1 小时）：上传中途进程被杀（激进省电/后台清理）时，
     *  旧版因「成功才写时间戳」在下一进程立刻重传——Issue 激增窗口实测单设备
     *  每 1-2 小时一条连发（ETL #737-#756 实锤：同设备 5 分钟内连建两条）。
     *  尝试前先落 at = now-72h+1h：成功/跳过覆盖为完整 72h；失败 1 小时后才
     *  重试（不再每 30 分钟风暴，也不必等完整 72h）。 */
    private const val AUTO_RETRY_FLOOR_MS = 60 * 60 * 1000L

    /**
     * v2.1.5 二级限流退避地板（6 小时，CLAUDE.md §二十九 12-03 断流事故）：
     * GitHub 对单账号 issue 创建有独立于 5000/h 主限流的二级限流（abuse 检测），
     * 触发后时长达小时级~天级且与关闭/PATCH 权限无关。403/429 时自动通道把
     * 重试地板从 1h 拉长到 6h——封锁窗口内不再每小时空转冲击，加速解封后
     * 自然恢复（下次窗口重试成功即回正常 72h 节奏）。
     */
    private const val RATE_LIMIT_RETRY_FLOOR_MS = 6 * 60 * 60 * 1000L
    private const val STATE_FILE = "auto_log_upload.json"

    /** 自动上传单次结果（「无新内容」跳过可识别：不 POST、不建空 Issue）。 */
    sealed interface AutoUploadOutcome {
        /**
         * @param updated true = 归并更新了本设备既有 Issue；false = 新建了专属 Issue。
         */
        data class Uploaded(
            val url: String,
            val number: Int,
            val updated: Boolean = false,
        ) : AutoUploadOutcome

        data class Skipped(val signature: String) : AutoUploadOutcome

        data class Failed(val message: String) : AutoUploadOutcome
    }

    /** 归并决策（纯函数 [planAutoUploadAction] 的输出，可单测）。 */
    internal sealed interface AutoUploadAction {
        data class UpdateExisting(val number: Int) : AutoUploadAction

        data object CreateNew : AutoUploadAction

        data class GiveUp(val message: String) : AutoUploadAction
    }

    /**
     * v8.0.8：统一 Issue 标题（修复 v8.0.7 自动通道丢失设备信息的问题，对齐 7.15.14）。
     * v8.1.4：追加短设备号——维护者可直接在 Issue 列表识别「同一设备的专属 Issue」，
     * 并与该设备的手动日志 / 意见反馈交叉关联。
     * 例：`[引擎日志][v8.1.4] Xiaomi 15 Pro（72小时自动 · 设备 a1b2c3d4）`。
     */
    fun issueTitle(channel: String): String {
        val device = runCatching { currentDeviceInfo() }.getOrNull()
        val deviceText =
            if (device != null) "${device.brand} ${device.model}".trim() else "未知设备"
        return "[引擎日志][v${META.versionName}] $deviceText（$channel · 设备 ${shortUploadDeviceId()}）"
    }

    private val storage by lazy { FileSettingsStorage(appStorage().store) }
    private val stateJson = Json { ignoreUnknownKeys = true }

    private fun readAutoUploadState(): AutoUploadState {
        val text = storage.read(STATE_FILE) ?: return AutoUploadState()
        // 兼容旧版纯时间戳内容（升级安装后首次读取即迁移为结构化格式）
        text.toLongOrNull()?.let { return AutoUploadState(at = it) }
        return runCatching { stateJson.decodeFromString(AutoUploadState.serializer(), text) }
            .getOrDefault(AutoUploadState())
    }

    private fun writeAutoUploadState(state: AutoUploadState) {
        storage.writeAtomically(STATE_FILE, stateJson.encodeToString(AutoUploadState.serializer(), state))
    }

    @Volatile private var cachedUploadId: String? = null

    /**
     * 上传设备号：安装内稳定的随机 UUID（首次需要时生成并持久化）。
     * 仅用于同一设备的日志 Issue 归并与反馈关联——不是硬件标识，不含个人信息，
     * 清除应用数据 / 重装后重新生成（随后续上传另起一条专属 Issue）。
     * 存储不可用时回退进程内缓存，绝不阻断上传/标题构建。
     */
    fun uploadDeviceId(): String {
        cachedUploadId?.let { return it }
        val state = runCatching { readAutoUploadState() }.getOrNull() ?: AutoUploadState()
        state.uploadId?.let {
            cachedUploadId = it
            return it
        }
        val fresh = UUID.randomUUID().toString()
        // 持久化失败不阻断上传：回退进程内缓存（本次进程内仍稳定）
        runCatching { writeAutoUploadState(state.copy(uploadId = fresh)) }
        cachedUploadId = fresh
        return fresh
    }

    /** 标题 / 报告展示用短设备号（UUID 去连字符取前 8 位）。 */
    fun shortUploadDeviceId(): String = uploadDeviceId().replace("-", "").take(8)

    val canAutoUploadNow: Boolean
        get() =
            SettingsRepository.settings.value.enableAutoLogUpload &&
                System.currentTimeMillis() - readAutoUploadState().at >= AUTO_UPLOAD_INTERVAL_MS

    /**
     * v8.0.8：统一完整报告（与手动上传同一构建器同一口径）。
     * v8.2.7 记录规范化（schema v2）：Issue 正文 = 机器区记录头 + §0 批次历史
     * （本设备上传事务日志，容量上限 [FeedbackRecord.HISTORY_CAP]）+ §1-6 正文。
     * 归并更新（PATCH）语义不变——每设备一 Issue，正文每次整体重写为最新行状态。
     * （internal：参数类型 AutoUploadState 为 internal——自动通道生产入口是
     *  autoUploadOnce，本函数供测试/诊断组装预览。）
     */
    internal suspend fun build(state: AutoUploadState = readAutoUploadState()): String {
        val result = FeedbackReport.buildWithStats("72小时自动")
        return assembleAutoBody(result, state)
    }

    /** v8.2.7：正文组装（记录头 + 批次历史 + 报告）；[buildWithStats] 供
     *  autoUploadOnce 拿到同一次构建的计数写事务日志（不重复构建）。 */
    internal fun assembleAutoBody(
        result: FeedbackReport.ReportResult,
        state: AutoUploadState,
        at: Long = System.currentTimeMillis(),
    ): String {
        val entry = currentHistoryEntry(result, at)
        return FeedbackRecord.header(FeedbackRecord.TYPE_ENGINE_LOG, "72小时自动", at) +
            "\n\n" +
            FeedbackRecord.historySection(entry, state.history) +
            result.body
    }

    /** 本次批次的事务日志条目。 */
    internal fun currentHistoryEntry(
        result: FeedbackReport.ReportResult,
        at: Long = System.currentTimeMillis(),
    ): FeedbackRecord.HistoryEntry =
        FeedbackRecord.HistoryEntry(
            at = at,
            ver = META.versionName,
            code = META.versionCode,
            line = FeedbackRecord.historyLine(result.stats),
        )

    /**
     * 报告内容签名（稳定哈希）：触发总数:最新动作时间:详细日志条数:最新详细时间。
     * 任一变化即视为有新内容；与上次成功上传一致则跳过（不建空 Issue）。
     * v8.0.8：加入详细通道最新时间戳（匹配未命中/服务状态等非动作事件也能触发新内容判定）。
     */
    private suspend fun reportSignature(): String {
        val latestActionTime =
            runCatching { Db.actionLogDao.queryLatest(1L).firstOrNull()?.ctime ?: 0L }
                .getOrDefault(0L)
        val detail = runCatching { Db.engineEventLogDao.queryLatest(1).firstOrNull() }.getOrNull()
        val raw =
            "${SettingsRepository.actionCount.value}:$latestActionTime:${detail?.id ?: 0}:${detail?.ctime ?: 0L}"
        return runCatching {
            MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }.getOrDefault(raw.hashCode().toString())
    }

    /**
     * 纯函数：自动上传归并决策（无 IO，可单测）。
     * 有存量 Issue → 更新它；没有 → 新建；更新阶段网络/业务失败 → 放弃本轮
     * （下个 72 小时窗口自动重试，不误写成功时间戳）。
     */
    internal fun planAutoUploadAction(
        state: AutoUploadState,
        updateOutcome: FeedbackUploader.UpdateOutcome? = null,
    ): AutoUploadAction =
        when (updateOutcome) {
            is FeedbackUploader.UpdateOutcome.Error -> AutoUploadAction.GiveUp(updateOutcome.message)
            is FeedbackUploader.UpdateOutcome.Gone -> AutoUploadAction.CreateNew
            is FeedbackUploader.UpdateOutcome.Updated -> AutoUploadAction.UpdateExisting(updateOutcome.number)
            null -> {
                val number = state.issueNumber ?: 0
                if (number > 0) AutoUploadAction.UpdateExisting(number) else AutoUploadAction.CreateNew
            }
        }

    /** Best-effort background submission; failures are logged and never rethrown.
     *  v8.2.3：进入即预占尝试窗（见 [AUTO_RETRY_FLOOR_MS]）——成功/跳过覆盖为
     *  完整 72h 计时；失败留在 1h 重试地板。跳过也计时（无新内容时不再每
     *  30 分钟空转重建报告）。
     *  v8.2.7：成功路径把本次批次写入事务日志（state.history，容量上限
     *  [FeedbackRecord.HISTORY_CAP]）；失败不写——事务日志只记成功批次。 */
    suspend fun autoUploadOnce(): AutoUploadOutcome {
        val state = readAutoUploadState()
        claimAutoUploadAttempt(state)
        val built = FeedbackReport.buildWithStats("72小时自动")
        val signature = reportSignature()
        if (state.lastSignature == signature) {
            // 无新内容：本窗口结清（at 前移，跳过路径不再重复触发重构建）
            writeAutoUploadState(state.copy(at = System.currentTimeMillis()))
            LogUtils.i("无新内容,跳过自动上传")
            return AutoUploadOutcome.Skipped(signature)
        }
        val batchAt = System.currentTimeMillis()
        val body = assembleAutoBody(built, state, batchAt)
        val title = issueTitle("72小时自动")
        /* v2.1.5 免费数据库通道优先：每设备一文件写 device-logs 分支——
         * 文件级写入不受 issue 创建类二级限流约束（§二十九根因的根治）。
         * 成功即结清窗口（issueNumber 保留——文件库临时故障时回退 PATCH
         * 存量 Issue，创建量零增量）。 */
        when (val file = FeedbackUploader.putDeviceLogFile(shortUploadDeviceId(), title, body)) {
            is FeedbackUploader.LogFileOutcome.Saved -> {
                writeAutoUploadState(
                    state.copy(
                        at = batchAt,
                        lastSignature = signature,
                        history = appendHistory(state, built, batchAt),
                    ),
                )
                LogUtils.i("auto feedback saved to device-log: ${file.path}")
                return AutoUploadOutcome.Uploaded(file.url, 0, updated = true)
            }
            is FeedbackUploader.LogFileOutcome.Failed -> {
                LogUtils.w("device-log channel failed: ${file.message}，回退 Issue 通道")
            }
        }
        when (val action = planAutoUploadAction(state)) {
            is AutoUploadAction.UpdateExisting -> {
                when (val outcome = FeedbackUploader.updateIssue(action.number, title, body)) {
                    is FeedbackUploader.UpdateOutcome.Updated -> {
                        // 成功才计时：时间戳/签名/Issue 编号 + 事务日志一起持久化
                        writeAutoUploadState(
                            state.copy(
                                at = batchAt,
                                lastSignature = signature,
                                issueNumber = outcome.number,
                                history = appendHistory(state, built, batchAt),
                            )
                        )
                        LogUtils.i("auto feedback updated: #${outcome.number}")
                        return AutoUploadOutcome.Uploaded(outcome.url, outcome.number, updated = true)
                    }
                    else -> {
                        when (val next = planAutoUploadAction(state, outcome)) {
                            is AutoUploadAction.GiveUp -> {
                                // v2.1.5：403/429 二级限流 → 6h 退避地板
                                if (outcome is FeedbackUploader.UpdateOutcome.Error && outcome.rateLimited) {
                                    claimRateLimitBackoff(state)
                                }
                                LogUtils.w("auto feedback update failed: ${next.message}")
                                return AutoUploadOutcome.Failed(next.message)
                            }
                            // Gone → 新建专属 Issue（存量已被删除；v2.1.5 起关闭态原地 PATCH 不在此列）
                            AutoUploadAction.CreateNew -> {
                                LogUtils.i("归并 Issue 不可用，转新建")
                            }
                            is AutoUploadAction.UpdateExisting -> {}
                        }
                    }
                }
            }
            AutoUploadAction.CreateNew -> {}
            is AutoUploadAction.GiveUp -> return AutoUploadOutcome.Failed(action.message)
        }
        // 首次上传（或存量 Issue 已不可用）：创建本设备专属 Issue
        val result =
            try {
                // 自动通道跳过 15s 频控：机器驱动 + 72h 节流 + 签名去重已防重复
                FeedbackUploader.createIssue(title, body, checkRateGate = false)
            } catch (e: Exception) {
                LogUtils.e("auto feedback upload failed", e)
                return AutoUploadOutcome.Failed(e.message ?: e.toString())
            }
        return when (result) {
            is FeedbackUploader.Result.Success -> {
                // 成功才计时：时间戳与 lastSignature + 专属 Issue 编号 + 事务日志一起持久化
                writeAutoUploadState(
                    state.copy(
                        at = batchAt,
                        lastSignature = signature,
                        issueNumber = result.number,
                        history = appendHistory(state, built, batchAt),
                    )
                )
                LogUtils.i("auto feedback uploaded: #${result.number}")
                AutoUploadOutcome.Uploaded(result.url, result.number, updated = false)
            }
            is FeedbackUploader.Result.Failure -> {
                // v2.1.5：403/429 二级限流 → 6h 退避地板（新建路径同样适用）
                if (result.rateLimited) {
                    claimRateLimitBackoff(state)
                }
                LogUtils.w("auto feedback upload failed: ${result.message}")
                AutoUploadOutcome.Failed(result.message)
            }
        }
    }

    /**
     * v8.2.3 尝试预占（纯函数式落盘）：at = now - 72h + 1h——比当前 at 新才写
     * （不回拨已结清的窗口）。网络在途被杀不再触发立即重传风暴；失败路径
     * 1 小时后自然重试。v2.1.5：403/429 二级限流时改用 [claimRateLimitBackoff]
     * （6h 地板）。
     */
    private fun claimAutoUploadAttempt(state: AutoUploadState) {
        val claimedAt = System.currentTimeMillis() - AUTO_UPLOAD_INTERVAL_MS + AUTO_RETRY_FLOOR_MS
        if (claimedAt > state.at) {
            runCatching { writeAutoUploadState(state.copy(at = claimedAt)) }
        }
    }

    /**
     * v2.1.5 限流退避预占（纯函数式）：at = now - 72h + 6h。仅在 403/429 失败后
     * 调用——覆盖预占的 1h 地板，封锁窗口内不再每小时重试。
     */
    private fun claimRateLimitBackoff(state: AutoUploadState) {
        val claimedAt = System.currentTimeMillis() - AUTO_UPLOAD_INTERVAL_MS + RATE_LIMIT_RETRY_FLOOR_MS
        if (claimedAt > state.at) {
            runCatching { writeAutoUploadState(state.copy(at = claimedAt)) }
        }
    }

    /** v8.2.7 事务日志追加（成功批次才写；容量上限，最新在前）。 */
    internal fun appendHistory(
        state: AutoUploadState,
        built: FeedbackReport.ReportResult,
        at: Long,
    ): List<FeedbackRecord.HistoryEntry> =
        (listOf(currentHistoryEntry(built, at)) + state.history)
            .sortedByDescending { it.at }
            .take(FeedbackRecord.HISTORY_CAP)
}

/** auto_log_upload.json 持久化结构：上次成功上传的时间戳 + 报告签名 + 设备号 +
 *  专属 Issue 编号 + 批次事务日志（v8.2.7，容量上限见 [FeedbackRecord.HISTORY_CAP]）。 */
@Serializable
internal data class AutoUploadState(
    val at: Long = 0L,
    val lastSignature: String? = null,
    val uploadId: String? = null,
    val issueNumber: Int? = null,
    val history: List<FeedbackRecord.HistoryEntry> = emptyList(),
)
