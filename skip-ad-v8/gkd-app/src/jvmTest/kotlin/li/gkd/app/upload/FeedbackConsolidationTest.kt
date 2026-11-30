package li.gkd.app.upload

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import li.gkd.app.network.FeedbackUploader

/**
 * v8.1.4 Issue 数量激增治理回归（12 小时窗口 50 份 Issue——49 份为 8 小时自动
 * 引擎日志，用户增长后每次自动上传都新建 Issue 导致数量激增）。
 *
 * 契约（与 12h 日志反馈专项同轮）：
 *   · 自动日志通道按设备归并：首次上传创建专属 Issue 并持久化编号，后续
 *     PATCH 更新同一 Issue；Issue 被关闭/删除（Gone）才转新建
 *   · 手动上传 / 意见反馈通道保持每次新建（独立用户诉求），不受影响
 *   · 设备号 = 安装内稳定随机 UUID（非硬件标识），持久化于 auto_log_upload.json，
 *     清除数据即重置；存储不可用回退进程内缓存
 *   · 旧版状态文件（v8.1.3 及以前：纯时间戳 / 仅 at+lastSignature）升级后
 *     首次读取即兼容，新字段为 null → 走新建路径，不误判已有归并 Issue
 */
class FeedbackConsolidationTest {
    private val json = Json { ignoreUnknownKeys = true }

    // ───────── 状态持久化契约 ─────────

    @Test
    fun autoUploadStateRoundtripKeepsConsolidationFields() {
        val state = AutoUploadState(at = 123L, lastSignature = "sig", uploadId = "uuid-1", issueNumber = 42)
        val text = json.encodeToString(AutoUploadState.serializer(), state)
        val back = json.decodeFromString(AutoUploadState.serializer(), text)
        assertEquals(state, back)
        assertTrue("\"issueNumber\":42" in text, "序列化必须保留专属 Issue 编号")
        assertTrue("\"uploadId\":\"uuid-1\"" in text, "序列化必须保留设备号")
    }

    @Test
    fun legacyStateJsonDecodesWithNullConsolidationFields() {
        // v8.0.8 – v8.1.3 的状态文件只有 at + lastSignature
        val legacy = """{"at":1700000000000,"lastSignature":"abc"}"""
        val state = json.decodeFromString(AutoUploadState.serializer(), legacy)
        assertEquals(1700000000000L, state.at)
        assertEquals("abc", state.lastSignature)
        assertNull(state.uploadId, "旧文件无设备号——首次需要时生成")
        assertNull(state.issueNumber, "旧文件无归并编号——升级后首次自动上传走新建")
    }

    // ───────── 归并决策表（纯函数） ─────────

    @Test
    fun planActionUpdatesExistingWhenIssueRecorded() {
        val state = AutoUploadState(issueNumber = 33)
        assertEquals(FeedbackLogs.AutoUploadAction.UpdateExisting(33), FeedbackLogs.planAutoUploadAction(state))
    }

    @Test
    fun planActionCreatesWhenNoUsableIssueRecorded() {
        assertEquals(FeedbackLogs.AutoUploadAction.CreateNew, FeedbackLogs.planAutoUploadAction(AutoUploadState()))
        assertEquals(FeedbackLogs.AutoUploadAction.CreateNew, FeedbackLogs.planAutoUploadAction(AutoUploadState(issueNumber = 0)))
        assertEquals(FeedbackLogs.AutoUploadAction.CreateNew, FeedbackLogs.planAutoUploadAction(AutoUploadState(issueNumber = -1)))
    }

    @Test
    fun planActionAfterGoneFallsBackToCreate() {
        // 维护者关闭/删除了设备的专属 Issue → 下一次有新内容时新建
        val state = AutoUploadState(issueNumber = 33)
        assertEquals(
            FeedbackLogs.AutoUploadAction.CreateNew,
            FeedbackLogs.planAutoUploadAction(state, FeedbackUploader.UpdateOutcome.Gone("Issue #33 已关闭")),
        )
    }

    @Test
    fun planActionAfterErrorGivesUpWithoutTouchingState() {
        // 网络/业务失败 → 放弃本轮（不误写成功时间戳，下个 8h 窗口自动重试）
        val state = AutoUploadState(at = 100L, lastSignature = "old", issueNumber = 33)
        val action =
            FeedbackLogs.planAutoUploadAction(
                state,
                FeedbackUploader.UpdateOutcome.Error("网络异常", null),
            )
        assertTrue(action is FeedbackLogs.AutoUploadAction.GiveUp, "失败必须放弃而非误建: $action")
        assertEquals("网络异常", (action as FeedbackLogs.AutoUploadAction.GiveUp).message)
    }

    // ───────── 存量 Issue 状态解析（纯函数，GET 结果映射） ─────────

    @Test
    fun issueLookupResolvesOpenClosedMissingAndInvalid() {
        assertEquals(
            FeedbackUploader.IssueLookup.Open,
            FeedbackUploader.resolveIssueLookup(200, """{"state":"open","number":5}"""),
        )
        assertEquals(
            FeedbackUploader.IssueLookup.Closed,
            FeedbackUploader.resolveIssueLookup(200, """{"state":"closed"}"""),
        )
        assertEquals(
            FeedbackUploader.IssueLookup.Missing,
            FeedbackUploader.resolveIssueLookup(404, """{"message":"Not Found"}"""),
        )
        assertEquals(FeedbackUploader.IssueLookup.Missing, FeedbackUploader.resolveIssueLookup(410, null))
        // 200 但正文不可解析 / state 缺失 → Invalid（不得当作开放而误 PATCH）
        assertTrue(FeedbackUploader.resolveIssueLookup(200, "not-json") is FeedbackUploader.IssueLookup.Invalid)
        assertTrue(FeedbackUploader.resolveIssueLookup(200, null) is FeedbackUploader.IssueLookup.Invalid)
        assertTrue(FeedbackUploader.resolveIssueLookup(200, """{"number":5}""") is FeedbackUploader.IssueLookup.Invalid)
        assertTrue(
            FeedbackUploader.resolveIssueLookup(403, """{"message":"rate limited"}""") is
                FeedbackUploader.IssueLookup.Invalid,
        )
    }

    // ───────── 设备号（安装内稳定 · 非硬件标识） ─────────

    @Test
    fun uploadDeviceIdStableAndShortFormValid() {
        val first = FeedbackLogs.uploadDeviceId()
        assertEquals(first, FeedbackLogs.uploadDeviceId(), "同进程内重复读取必须返回同一设备号")
        assertTrue(
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(first),
            "设备号必须是标准 UUID: $first",
        )
        val short = FeedbackLogs.shortUploadDeviceId()
        assertEquals(8, short.length)
        assertTrue(short.all { it.isDigit() || it in 'a'..'f' }, "短设备号必须是十六进制: $short")
        assertTrue(first.replace("-", "").startsWith(short), "短设备号必须是完整设备号的前缀")
    }

    // ───────── 标题格式（维护者解析脚本兼容） ─────────

    @Test
    fun issueTitleCarriesDeviceMarkerAndChannel() {
        val title = FeedbackLogs.issueTitle("72小时自动")
        assertTrue(title.startsWith("[引擎日志][v"), "标题前缀不变: $title")
        assertTrue(
            title.endsWith("（72小时自动 · 设备 ${FeedbackLogs.shortUploadDeviceId()}）"),
            "标题必须携带通道与设备短号: $title",
        )
        val manual = FeedbackLogs.issueTitle("手动上传")
        assertTrue("（手动上传 · 设备 " in manual, "手动上传标题同样携带设备短号便于关联: $manual")
        // parse-feedback-reports.mjs 的版本提取正则（宽松括号形态）仍可命中
        assertTrue(Regex("\\[v\\d+\\.\\d+\\.\\d+[^\\]]*\\]").containsMatchIn(title))
    }
}
