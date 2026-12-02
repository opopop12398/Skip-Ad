package li.gkd.app.upload

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.META
import li.gkd.app.data.currentDeviceInfo
import li.gkd.app.network.FeedbackUploader
import li.gkd.app.record.EngineSkipOutcomeTracker
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.db.Db
import li.gkd.db.SubscriptionIds

/**
 * v8.1.1 用户意见反馈（统一仓库——App 底栏入口与开屏卫士提示入口共用）。
 *
 * 与「引擎日志上传」的关系：
 * · 两条入口都走本仓库 → FeedbackUploader（GitHub Issue，同双重脱敏 + 频控）；
 * · 反馈类型 + 用户描述 + 环境上下文（版本/订阅/最近跳过结果/设备）必带；
 * · 诊断日志【默认不带】：仅当用户明确勾选「附带诊断日志」才附加
 *   FeedbackReport 完整报告（隐私闸：未授权绝不上传完整诊断信息）；
 * · 上传失败保留草稿（H5 层 localStorage），普通意见反馈不依赖日志上传。
 */
object UserFeedback {
    /** 反馈类型（与 H5 反馈页选项一一对应）。 */
    val TYPES =
        listOf(
            "功能建议",
            "广告没跳过",
            "跳过太慢",
            "误触误跳",
            "更新下载问题",
            "界面问题",
            "其他",
        )

    @Serializable
    data class Input(
        val type: String,
        val title: String,
        val description: String,
        val appPackage: String? = null,
        // v8.2.10：默认 true（用户指令「固定附带诊断日志，不需用户选择」）
        // ——字段保留仅向后兼容，JS 侧恒传 true，旧版漏传时也默认附带。
        val includeDiagnosticLogs: Boolean = true,
    )

    /** 最近一次跳过快照（开屏提示入口直达反馈页时预填 + 上下文）。 */
    fun lastSkipSnapshot(now: Long = System.currentTimeMillis()): String? =
        EngineSkipOutcomeTracker.lastSkipSnapshot(now)

    /**
     * v8.1.6：进程内无记录时回落 DB 历史（#384/#397/#420 实锤——「广告没跳过」
     * 类反馈全部附「本进程暂无跳过记录」，因用户重启 App 后发反馈，进程内计数
     * 清零，维护者无法区分「引擎从未跳过」与「进程刚重启」）。
     * DB 也查不到 → 引擎从未执行过点击（比「本进程无」更强的诊断信号）。
     */
    private suspend fun dbSkipHistory(now: Long = System.currentTimeMillis()): String {
        val latest =
            runCatching { Db.actionLogDao.queryLatest(1L).firstOrNull() }.getOrNull()
                ?: return "历史无跳过记录（引擎装好后从未执行过点击）"
        val minutes = (now - latest.ctime) / 60000
        val ago =
            when {
                minutes < 1 -> "刚刚"
                minutes < 60 -> "${minutes}分钟前"
                minutes < 60 * 24 -> "${minutes / 60}小时前"
                else -> "${minutes / (60 * 24)}天前"
            }
        return "最近跳过（历史）：${latest.appId} · $ago · 订阅#${latest.subsId}"
    }

    /** Issue 标题：`[意见反馈][v8.1.1] 广告没跳过 · 标题（设备）`。
     *  v8.2.1：标题留空 → 自动生成（类型·相关应用摘要）——反馈提交
     *  最短两步（选类型→提交，应用已预填、描述可选）。 */
    fun issueTitle(input: Input): String {
        val device =
            runCatching { currentDeviceInfo() }.getOrNull()
                ?.let { "${it.brand} ${it.model}".trim() } ?: "未知设备"
        return "[意见反馈][v${META.versionName}] ${input.type.take(12)} · ${effectiveTitle(input).take(40)}（$device）"
    }

    /** v8.2.1 生效标题：用户写了用用户的；留空自动拼「类型·应用短名」
     *  （无应用时「类型反馈”）——Issue 列表仍可读可分拣，正文保留原文口径。 */
    internal fun effectiveTitle(input: Input): String {
        if (input.title.isNotBlank()) return input.title.trim()
        val app = input.appPackage?.trim()?.takeIf { it.isNotBlank() } ?: return "${input.type}反馈"
        val short = app.removePrefix("com.").substringAfterLast('.').take(20)
        return "${input.type}·$short"
    }

    /** Issue 正文：机器区记录头（schema v2，type=feedback——ETL 零 Markdown 解析）
     *  + 结构化反馈 + 环境上下文 +（可选）完整诊断报告。 */
    suspend fun buildBody(input: Input): String = buildString {
        // v8.2.7 记录规范化：反馈类记录头（隔离白名单成员之一；通知类永不建 Issue）
        appendLine(
            FeedbackRecord.header(
                type = FeedbackRecord.TYPE_FEEDBACK,
                channel = "意见反馈",
                extra = buildList {
                    add("fbType" to input.type)
                    input.appPackage?.takeIf { it.isNotBlank() }?.let { add("app" to it) }
                },
            ),
        )
        appendLine()
        appendLine("## 用户反馈")
        appendLine("- 类型：${input.type}")
        appendLine("- 标题：${effectiveTitle(input)}${if (input.title.isBlank()) "（自动生成）" else ""}")
        appendLine()
        appendLine("## 问题描述")
        appendLine(input.description.ifBlank { "（未填写）" })
        appendLine()
        appendLine("## 环境上下文（自动附加）")
        input.appPackage?.takeIf { it.isNotBlank() }?.let { appendLine("- 相关应用：$it") }
        appendLine("- 开屏卫士版本：v${META.versionName} (${META.versionCode})")
        // v8.1.4：上传设备号——与该设备的引擎日志 Issue（归并更新通道）交叉关联
        runCatching { FeedbackLogs.shortUploadDeviceId() }.getOrNull()?.let {
            appendLine("- 上传设备号：$it（安装内稳定随机标识，用于日志归并关联，非硬件标识）")
        }
        appendLine("- 订阅来源与版本：${subscriptionSummary()}")
        appendLine("- 最近跳过结果：${lastSkipSnapshot() ?: dbSkipHistory()}")
        val device = runCatching { currentDeviceInfo() }.getOrNull()
        device?.let {
            appendLine("- 设备：${it.brand} ${it.model}，Android ${it.release} (SDK ${it.sdkInt})")
        }
        if (input.includeDiagnosticLogs) {
            appendLine()
            appendLine("## 诊断日志（已自动附带）")
            appendLine(FeedbackReport.build("意见反馈"))
        }
    }

    /** 订阅来源摘要：本地 + 各内嵌订阅（v8.1.8 起 667/86 两家）版本行，动态取快照。 */
    private fun subscriptionSummary(): String {
        val snapshot = SubscriptionRepository.snapshotFlow.value.value ?: return "未知（未加载）"
        return snapshot.subscriptions.values
            .sortedBy { it.id }
            .joinToString(" · ") { sub ->
                val tag = if (SubscriptionIds.isLocal(sub.id)) "本地#${sub.id}" else "订阅#${sub.id}"
                "$tag ${sub.name} v${sub.version}"
            }
            .ifEmpty { "无订阅" }
    }

    /** 提交（双重脱敏 + 15s 频控由 FeedbackUploader 负责；失败不抛异常）。 */
    suspend fun submit(input: Input): FeedbackUploader.Result {
        // v8.2.1：标题可留空（effectiveTitle 自动生成）——不再拦截「标题不能为空」
        return try {
            FeedbackUploader.createIssue(issueTitle(input), buildBody(input))
        } catch (e: Exception) {
            FeedbackUploader.Result.Failure(e.message ?: "提交异常", null)
        }
    }

    private val payloadJson = Json { ignoreUnknownKeys = true }

    /** H5 桥载荷解析（{"type":..,"title":..,"description":..,"appPackage":..,"includeLogs":bool}）。 */
    fun parsePayload(json: String): Input? =
        runCatching { payloadJson.decodeFromString(Input.serializer(), json) }.getOrNull()
}
