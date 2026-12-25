package li.gkd.app.matching.moments

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 朋友圈截图识别检测器回归（v2.1.76）。
 *
 * 几何取自真机样本（小米 2410DPN6CC · 1440x3200 · 微信 8.0.81）：
 * 广告胶囊 187x86 @(1210,967)；弹层卡片 1152 宽 @(245,1360)；「还不错」367x145、
 * 「关闭该广告」497x145（同一行）、「直接关闭」346x145（第一行唯一一块，右上）。
 */
class MomentsVisionDetectorTest {
    private val width = 1440
    private val height = 3200

    private val white = 0xFFFFFFFF.toInt()
    private val dimmed = 0xFF7F7F7F.toInt()
    private val pillBg = 0xFFF7F7F7.toInt()
    private val ink = 0xFF6F6F6F.toInt()
    private val darkBg = 0xFF191919.toInt()

    private fun frame(color: Int = white): IntArray = IntArray(width * height) { color }

    private fun IntArray.rect(l: Int, t: Int, r: Int, b: Int, color: Int) {
        for (y in t..b) {
            val base = y * width
            for (x in l..r) this[base + x] = color
        }
    }

    /** 真机「广告 ⌄」胶囊：浅灰圆角底 + 「广」「告」两个字形块 + 右侧窄箭头。 */
    private fun IntArray.drawAdPill(l: Int = 1210, t: Int = 967) {
        rect(l, t, l + 186, t + 85, pillBg)
        rect(l + 31, t + 33, l + 73, t + 63, ink)
        rect(l + 78, t + 33, l + 120, t + 63, ink)
        rect(l + 140, t + 48, l + 163, t + 58, ink)
    }

    @Test
    fun adLabelFoundOnLightMomentsFrame() {
        val pixels = frame()
        pixels.drawAdPill()
        val pill = assertNotNull(MomentsVisionDetector.findAdLabel(width, height, pixels))
        assertEquals(VisionBox(1210, 967, 1397, 1053), pill)
        assertEquals(1303, pill.centerX)
        assertEquals(1010, pill.centerY)
    }

    @Test
    fun adLabelRejectsDimmedPageEvenIfPillVisible() {
        val pixels = frame(dimmed)
        pixels.drawAdPill()
        assertNull(MomentsVisionDetector.findAdLabel(width, height, pixels), "弹层遮罩下绝不把按钮块当广告胶囊")
    }

    @Test
    fun adLabelRejectsDarkThemeFrame() {
        val pixels = frame(darkBg)
        pixels.drawAdPill(t = 967)
        assertNull(MomentsVisionDetector.findAdLabel(width, height, pixels), "深色主题暂不支持：宁可不点不误点")
    }

    @Test
    fun adLabelRejectsCollapsePillWithWrongAspectRatio() {
        val pixels = frame()
        // 朋友圈「··」/展开圆角块：实测 115x72，宽高比 1.6（广告胶囊 2.17）
        pixels.rect(1275, 439, 1389, 510, pillBg)
        pixels.rect(1300, 465, 1318, 483, ink)
        pixels.rect(1346, 465, 1364, 483, ink)
        assertNull(MomentsVisionDetector.findAdLabel(width, height, pixels))
    }

    @Test
    fun adLabelRejectsPillWithoutGlyphStructure() {
        val pixels = frame()
        // 几何完全一致的浅灰胶囊，但只有一块实心墨迹（非「两字 + 箭头」结构）
        pixels.rect(1210, 967, 1396, 1052, pillBg)
        pixels.rect(1241, 1000, 1330, 1030, ink)
        assertNull(MomentsVisionDetector.findAdLabel(width, height, pixels))

        val empty = frame()
        empty.rect(1210, 967, 1396, 1052, pillBg)
        assertNull(MomentsVisionDetector.findAdLabel(width, height, empty), "无字形墨迹的浅灰块不得命中")
    }

    @Test
    fun adLabelRejectsBoundaryClippedSlab() {
        val pixels = frame()
        // 贴扫描区上边界（0.12H=384）的大浅灰块：被裁切后比例恰好接近胶囊，必须排除
        pixels.rect(1007, 200, 1350, 483, pillBg)
        pixels.rect(1030, 430, 1070, 460, ink)
        pixels.rect(1080, 430, 1120, 460, ink)
        pixels.rect(1150, 440, 1172, 452, ink)
        assertNull(MomentsVisionDetector.findAdLabel(width, height, pixels))
    }

    @Test
    fun popupFirstLayerTargetsCloseAdNotLikeIt() {
        val pixels = frame(dimmed)
        pixels.rect(245, 1360, 1396, 2106, white)
        pixels.rect(303, 1700, 669, 1844, pillBg) // 还不错（左，绝不点）
        pixels.rect(713, 1700, 1209, 1844, pillBg) // 关闭该广告（右）
        val pill = VisionBox(1210, 967, 1397, 1053)
        val target = assertNotNull(MomentsVisionDetector.findPopupTarget(width, height, pixels, pill))
        assertEquals(VisionBox(713, 1700, 1210, 1845), target.target)
        assertEquals(961, target.target.centerX)
        assertEquals(1772, target.target.centerY)
        assertEquals(2, target.chipCount)
    }

    @Test
    fun popupReasonLayerTargetsDirectClose() {
        val pixels = frame(dimmed)
        pixels.rect(245, 1360, 1396, 2466, white)
        pixels.rect(993, 1446, 1338, 1590, pillBg) // 直接关闭（右上）
        pixels.rect(303, 1700, 1028, 1844, pillBg)
        pixels.rect(303, 1888, 772, 2032, pillBg)
        pixels.rect(303, 2076, 900, 2220, pillBg)
        pixels.rect(944, 2076, 1285, 2220, pillBg)
        pixels.rect(303, 2264, 836, 2408, pillBg)
        val pill = VisionBox(1210, 1296, 1397, 1381)
        val target = assertNotNull(MomentsVisionDetector.findPopupTarget(width, height, pixels, pill))
        assertEquals(VisionBox(993, 1446, 1339, 1591), target.target)
        assertEquals(1166, target.target.centerX)
        assertEquals(1518, target.target.centerY)
        assertEquals(6, target.chipCount)
    }

    @Test
    fun popupRejectsUnanchoredCardsAndUndimmedPages() {
        val pill = VisionBox(1210, 967, 1397, 1053)
        // 1) 页面没被压暗（正常信息流）：即便有白卡也不得点
        val bright = frame(white)
        bright.rect(300, 1500, 1100, 1700, white)
        assertNull(MomentsVisionDetector.findPopupTarget(width, height, bright, pill))
        // 2) 有压暗与白卡，但卡片右缘与胶囊对不上（不是本次点开的弹层）
        val misaligned = frame(dimmed)
        misaligned.rect(245, 1360, 1100, 2106, white)
        misaligned.rect(303, 1700, 669, 1844, pillBg)
        assertNull(MomentsVisionDetector.findPopupTarget(width, height, misaligned, pill))
        // 3) 卡片在胶囊上方（锚定关系不成立）
        val above = frame(dimmed)
        above.rect(245, 300, 1396, 900, white)
        above.rect(303, 500, 669, 640, pillBg)
        assertNull(MomentsVisionDetector.findPopupTarget(width, height, above, pill))
    }

    @Test
    fun pageLuminanceClassifiesLightDimmedAndDark() {
        assertEquals(
            true,
            MomentsVisionDetector.pageBackgroundLuminance(width, height, frame()) >=
                MomentsVisionDetector.LIGHT_PAGE_MIN_LUMINANCE,
        )
        val dimLum = MomentsVisionDetector.pageBackgroundLuminance(width, height, frame(dimmed))
        assertTrue(dimLum in MomentsVisionDetector.DIMMED_PAGE_LUMINANCE, "弹层遮罩亮度=$dimLum")
        val darkLum = MomentsVisionDetector.pageBackgroundLuminance(width, height, frame(darkBg))
        assertTrue(darkLum < MomentsVisionDetector.LIGHT_PAGE_MIN_LUMINANCE)
    }

    @Test
    fun coverImageAtTopDoesNotBreakPageLuminance() {
        // 朋友圈顶部全幅封面图占掉左缘上段（真机实测 y≈960–1300 左缘为图片色），中位数判据不得误判
        val pixels = frame()
        pixels.rect(0, 900, 60, 1350, 0xFF5D6B92.toInt())
        val lum = MomentsVisionDetector.pageBackgroundLuminance(width, height, pixels)
        assertTrue(lum >= MomentsVisionDetector.LIGHT_PAGE_MIN_LUMINANCE, "封面色块不应拉低页面亮度判定：$lum")
        pixels.drawAdPill()
        assertNotNull(MomentsVisionDetector.findAdLabel(width, height, pixels))
    }
}
