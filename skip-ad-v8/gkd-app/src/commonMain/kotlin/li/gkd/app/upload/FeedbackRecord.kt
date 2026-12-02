package li.gkd.app.upload

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import li.gkd.app.META
import li.gkd.app.data.currentDeviceInfo

/**
 * v8.2.7 Issue 记录规范化（用户指令：日志与反馈「规范化、条例化、隔离化，
 * 像数据库那样存取数据」——参照成熟项目实践找最优解）。
 *
 * ─────────── Skip-Ad Issue Record Schema v2 ───────────
 *
 * 设计参照（GitHub 生态成熟实践）：
 *  · Sentry / Bugsnab 的 GitHub 集成：每条 Issue 顶部固定「机器可读元数据块」
 *    （HTML 注释内单行 JSON——页面渲染不可见、ETL 零 Markdown 启发式解析）；
 *  · GitHub Issue 模板 front-matter：稳定字段名 + 固定段落序 + 显式 schema 版本；
 *  · 数据库行语义：记录头 = 行身份（主键 device + 类型 + 时间戳），正文固定
 *    六节 = 固定列，批次历史 = 事务日志（append-only + 容量上限防膨胀）。
 *
 * 机器区（Issue 正文第一行，单行 JSON，键序恒定）：
 * `<!-- skip-ad-record:{"schema":2,"type":"engine-log","device":"9fffccf2",
 *   "model":"Redmi 24069RA21C","android":"14","sdk":34,"ver":"8.2.7","code":89270,
 *   "ch":"72小时自动","at":"2026-12-02T06:00:00Z"} -->`
 *
 * 人类区（条例化分节，节序恒定）：
 *  · engine-log：批次历史（§0，事务日志）+ 基本环境/触发/详细/异常/统计/说明（§1-6）
 *  · feedback：用户反馈/问题描述/环境上下文/（可选）诊断日志
 *
 * 隔离规约（type 白名单——Issue 流只承载记录，不承载通知）：
 *  · type ∈ { engine-log, feedback }；
 *  · 通知类信息（新版本提醒等）永不建 Issue——v8.2.0~8.2.6 [新版本通知]
 *    「每设备×每版本一条」12h 实测 100 条垃圾 Issue 的教训（CLAUDE.md §十二）。
 *
 * 兼容性：schema 键序与字段名一经发布不可变更（ETL 按键读取，不依赖位置）；
 * 新增字段只能追加；升 schema 版本号必须同步更新 docs/ISSUE-SCHEMA.md。
 */
object FeedbackRecord {
    const val SCHEMA = 2

    /** 记录类型（隔离白名单）。 */
    const val TYPE_ENGINE_LOG = "engine-log"
    const val TYPE_FEEDBACK = "feedback"

    /** 批次历史容量上限（事务日志防膨胀；含本次在内最多保留条数）。 */
    const val HISTORY_CAP = 12

    private val isoFormat =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneId.of("UTC"))

    private val tableFormat =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    /** 记录头（机器区）。[extra] 的键值对按给定顺序追加在固定键之后。 */
    fun header(
        type: String,
        channel: String,
        at: Long = System.currentTimeMillis(),
        extra: List<Pair<String, String>> = emptyList(),
    ): String {
        val device = runCatching { currentDeviceInfo() }.getOrNull()
        val sb = StringBuilder(256)
        sb.append("<!-- skip-ad-record:{\"schema\":").append(SCHEMA)
        sb.append(",\"type\":\"").append(jsonEscape(type)).append("\"")
        sb.append(",\"device\":\"").append(FeedbackLogs.shortUploadDeviceId()).append("\"")
        device?.let {
            sb.append(",\"model\":\"").append(jsonEscape("${it.brand} ${it.model}".trim())).append("\"")
            sb.append(",\"android\":\"").append(it.release).append("\",\"sdk\":").append(it.sdkInt)
        }
        sb.append(",\"ver\":\"").append(META.versionName).append("\"")
        sb.append(",\"code\":").append(META.versionCode)
        sb.append(",\"ch\":\"").append(jsonEscape(channel)).append("\"")
        for ((k, v) in extra) {
            sb.append(",\"").append(jsonEscape(k)).append("\":\"").append(jsonEscape(v)).append("\"")
        }
        sb.append(",\"at\":\"").append(isoFormat.format(Instant.ofEpochMilli(at))).append("\"")
        sb.append("} -->")
        return sb.toString()
    }

    /** 事务日志条目（自动通道归并 Issue 的批次历史）。 */
    @Serializable
    data class HistoryEntry(
        val at: Long,
        val ver: String,
        val code: Int,
        /** 一行摘要（动作/确认消失/未命中/失败四元计数）。 */
        val line: String,
    )

    /**
     * 批次历史表（人类区 §0——本次批次在最上，历史批次按时间倒序）。
     * 数据库事务日志语义：每行 = 一次成功上传的批次（append-only，容量上限
     * [HISTORY_CAP]——最老的行自然淘汰，Issue 正文长度恒有界）。
     */
    fun historySection(
        current: HistoryEntry,
        previous: List<HistoryEntry>,
    ): String {
        val rows = buildList {
            add(current)
            addAll(previous.sortedByDescending { it.at }.take(HISTORY_CAP - 1))
        }
        val sb = StringBuilder(256)
        sb.append("## 0. 批次历史（本设备上传事务日志，最近 ").append(rows.size).append(" 次）\n")
        sb.append("| 时间 | 版本 | 动作 | 确认消失 | 未命中 | 失败 |\n")
        sb.append("|---|---|---|---|---|---|\n")
        for (r in rows) {
            sb.append("| ").append(tableFormat.format(Instant.ofEpochMilli(r.at)))
                .append(" | v").append(r.ver)
                .append(" | ").append(r.line)
                .append(" |\n")
        }
        sb.append("\n")
        return sb.toString()
    }

    /** 历史条目摘要行（四元计数——§5 统计口径的机器可读压缩形态）。 */
    fun historyLine(stats: FeedbackReport.ReportStats): String =
        "${stats.actionOk} | ${stats.dismissed} | ${stats.matchMiss} | ${stats.actionFailed}"

    private fun jsonEscape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")
}
