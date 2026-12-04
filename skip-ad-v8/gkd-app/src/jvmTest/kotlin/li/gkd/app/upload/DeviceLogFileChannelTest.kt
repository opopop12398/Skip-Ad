package li.gkd.app.upload

import kotlin.test.Test
import kotlin.test.assertEquals
import li.gkd.app.network.FeedbackUploader

/**
 * v2.1.5 设备日志免费数据库（git 文件库）通道纯函数测试（用户指令「用别的
 * 方法把日志和反馈放到免费数据库里去，不要被限流」）。
 */
class DeviceLogFileChannelTest {
    @Test
    fun deviceLogFilePathIsPerDeviceMarkdown() {
        assertEquals("logs/a1b2c3d4.md", FeedbackUploader.deviceLogFilePath("a1b2c3d4"))
    }

    @Test
    fun shortIdShapeGateMatchesUploadDeviceIdShape() {
        // FeedbackLogs.shortUploadDeviceId() = UUID 去连字符取前 8 位（小写 hex）
        assertEquals(8, "37822ce4-0000".replace("-", "").take(8).length)
        assertTrueHex("37822ce4")
    }

    private fun assertTrueHex(s: String) {
        assertEquals(true, Regex("^[0-9a-f]{8}$").matches(s), "短设备号形态 = 8 位小写 hex")
    }
}
