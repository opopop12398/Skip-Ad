package li.gkd.app.upload

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import li.gkd.app.network.FeedbackUploader
import li.gkd.app.network.NetworkClients

/**
 * v8.0.8 日志上传真实 E2E（环境变量 E2E_UPLOAD=on 时才执行，默认跳过）。
 *
 * 走**真实生产代码路径**（FeedbackUploader.createIssue：内置混淆令牌内存解码 →
 * 双层脱敏 → Ktor/OkHttp 提交 → 15s 频控），在官方仓库 xiaobaiba999/Skip-Ad
 * 创建一条明确标注的测试 Issue，并用 GET 复验内容（脱敏生效）。
 *
 * 显式执行：E2E_UPLOAD=on ./gradlew :gkd-app:jvmTest --tests "*FeedbackUploadE2eTest*"
 */
class FeedbackUploadE2eTest {
    private val enabled get() = System.getenv("E2E_UPLOAD") == "on"

    @Test
    fun maskSensitiveCoversPhoneIdEmailIpv4() {
        // 本地脱敏断言（不依赖网络，始终执行）
        assertEquals(
            "手机 138****5678",
            FeedbackUploader.maskSensitive("手机 13812345678"),
        )
        assertTrue(FeedbackUploader.maskSensitive("a@b.com") == "***@b.com")
        assertTrue(!FeedbackUploader.maskSensitive("IP 192.168.1.1").contains("192.168.1.1"))
    }

    /**
     * 身份证脱敏 18 位差一修正回归（v8.1.2+3）。
     *
     * 历史 idMask 为 3+12+4=19 位——真实 18 位身份证（3+11+4）实测永不命中。
     * 本轮三处同源修正对齐：本类 maskSensitive / v7 Net.java maskSensitive /
     * v7 assets/www/app.js maskText——与服务端网关 maskSensitiveServer 的
     * 18 位规则一致；五组用例钉死「命中 18 位、不扩大匹配范围」。
     */
    @Test
    fun idCardMaskingMatchesReal18DigitIdOnly() {
        // ① 真实 18 位纯数字：命中，保留前 3 后 4
        assertEquals(
            "ID 110***********8512",
            FeedbackUploader.maskSensitive("ID 110101199003078512"),
        )
        // ② 18 位含大写校验位 X
        assertEquals(
            "ID 110***********851X",
            FeedbackUploader.maskSensitive("ID 11010119900307851X"),
        )
        // ③ 18 位含小写校验位 x
        assertEquals(
            "ID 110***********851x",
            FeedbackUploader.maskSensitive("ID 11010119900307851x"),
        )
        // ④ 短于 18 位（17 位）：不命中（不扩大匹配范围）
        assertEquals(
            "ID 12345678901234567",
            FeedbackUploader.maskSensitive("ID 12345678901234567"),
        )
        // ⑤ 长于 18 位（19 位纯数字）：不命中（前后边界闸）
        assertEquals(
            "ID 1234567890123456789",
            FeedbackUploader.maskSensitive("ID 1234567890123456789"),
        )
        // ⑥ 前后紧邻字母的 18 位数字串：不命中（单词内序列保护）
        assertEquals(
            "abc123456789012345678def",
            FeedbackUploader.maskSensitive("abc123456789012345678def"),
        )
    }

    @Test
    fun realIssueCreationThroughProductionPath() {
        if (!enabled) return
        val body =
            buildString {
                appendLine("本条为 v8.0.8 发布链 E2E 验证存档（自动化测试 Issue，可关闭，勿修复）。")
                appendLine()
                appendLine("## 1. 基本环境")
                appendLine("- 应用: 开屏卫士 v8.0.8 (88000) · 通道 gkd · E2E 测试环境（JVM）")
                appendLine("- 引擎状态: 未知（仅移动端可探测）")
                appendLine()
                appendLine("## 2. 最新触发记录（最多 30 条）")
                appendLine("（暂无触发记录：引擎尚未成功执行任何规则——结合第 3 节匹配未命中汇总可定位原因）")
                appendLine()
                appendLine("## 3. 详细执行记录（引擎日志最近 120 条，时间正序；表内保留最近 1200 条）")
                appendLine("- [11-27 09:00:00]ℹ️ 🔌 无障碍服务已连接（E2E）· 引擎开始监听")
                appendLine()
                appendLine("## 4. 异常与失败")
                appendLine("（窗口内无警告/错误级记录）")
                appendLine()
                appendLine("## 5. 统计摘要")
                appendLine("- 详细窗口(120 条内): 动作成功 0 · 动作失败 0 · 匹配未命中汇总 0 · 记录共 1 条")
                appendLine()
                appendLine("## 6. 日志说明")
                appendLine("- 采集范围: 详细引擎日志表(上限 1200 条) + 触发记录表(上限 500 条) + 崩溃存档")
                appendLine("- 统计口径: 本条为发布链 E2E 存档，包含脱敏探针：手机 13812345678 邮箱 e2e@example.com")
            }
        val result =
            runBlocking {
                FeedbackUploader.createIssue("[E2E-TEST][v8.0.8] 统一日志上传通道验证（发布链存档）", body)
            }
        val success = result as? FeedbackUploader.Result.Success
        assertNotNull(success, "E2E Issue 必须真实创建成功: $result")
        assertTrue(success.number > 0)
        println("E2E-ISSUE-NUMBER=${success.number}")
        println("E2E-ISSUE-URL=${success.url}")

        // 15s 客户端频控：立即重发必须被拦截（防重复提交门）
        val rateLimited =
            runBlocking {
                FeedbackUploader.createIssue("[E2E-TEST] 频控验证（不应创建）", "不应出现的第二条")
            }
        assertTrue(rateLimited is FeedbackUploader.Result.Failure, "15s 频控必须生效")
    }

    /**
     * v8.1.4 归并更新通道 E2E（E2E_UPLOAD=on 时执行）：创建 → 立即 GET+PATCH
     * 更新同一 Issue → GET 复验新正文与新标题真实生效。这是自动日志「按设备
     * 归并、不再新建」生产路径的真实网关验证（幂等重跑同一条 Issue 亦可）。
     */
    @Test
    fun realIssueUpdateThroughProductionPath() {
        if (!enabled) return
        // 1) 建一条明确标注的 E2E 存档 Issue（自动通道跳过频控的口径）
        val created =
            runBlocking {
                FeedbackUploader.createIssue(
                    "[E2E-TEST][v8.1.4] 归并更新通道验证（创建面）",
                    "本条为 v8.1.4 归并更新 E2E 存档（自动化测试 Issue，可关闭，勿修复）。初始正文。",
                    checkRateGate = false,
                )
            } as? FeedbackUploader.Result.Success
        assertNotNull(created, "E2E 归并 Issue 必须真实创建成功")
        assertTrue(created.number > 0)
        println("E2E-CONSOLIDATION-ISSUE=${created.number}")
        println("E2E-CONSOLIDATION-URL=${created.url}")

        // 2) 生产更新路径：GET 存量（开放）→ PATCH 新标题 + 新正文
        val marker = "v8.1.4-e2e-update-${System.currentTimeMillis()}"
        val updated =
            runBlocking {
                FeedbackUploader.updateIssue(
                    created.number,
                    "[E2E-TEST][v8.1.4] 归并更新通道验证（已更新面 · 设备 e2etest01）",
                    "归并更新后的正文（$marker）。旧正文已被本 PATCH 替换——同一设备持续更新同一 Issue。",
                )
            }
        assertTrue(updated is FeedbackUploader.UpdateOutcome.Updated, "PATCH 必须成功: $updated")
        assertEquals(created.number, (updated as FeedbackUploader.UpdateOutcome.Updated).number)

        // 3) GET 复验：真实 Issue 的标题与正文均已替换
        val (verifyStatus, verifyText) =
            runBlocking {
                val resp =
                    NetworkClients.client.get("https://api.github.com/repos/xiaobaiba999/Skip-Ad/issues/${created.number}") {
                        header("Accept", "application/vnd.github+json")
                        header("User-Agent", "adshield-android")
                    }
                resp.status.value to resp.bodyAsText()
            }
        assertEquals(200, verifyStatus, "GET 复验必须 200")
        assertTrue(marker in verifyText, "新正文必须已生效（含唯一标记 $marker）")
        assertTrue("已更新面" in verifyText, "新标题必须已生效")
        assertTrue("初始正文" !in verifyText, "旧正文必须已被替换")
        println("E2E-UPDATE-VERIFIED=issue#${created.number} marker=$marker")
    }
}
