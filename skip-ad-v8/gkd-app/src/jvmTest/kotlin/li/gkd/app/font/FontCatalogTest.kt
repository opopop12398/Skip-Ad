package li.gkd.app.font

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v2.1.21 字体目录纯函数直测（用户指令「字体管理：内置的所有免费字体
 * 其次就是可以导入字体」——参考 dengcao/free-fonts 收录选型）。
 *
 * 覆盖四层：
 * · 目录不变量——十七款字体 id 唯一 / SHA-256 形状 / 大小>0 / 双源 URL
 *   （Gitee 国内直连首选 + GitHub raw 兜底）与文件名一致；
 * · [FontCatalog.safeFontName]——WebView 服务的文件名安全闸（路径穿越
 *   禁绝：../ 与分隔符一律拒绝）；
 * · [FontCatalog.importFileName]——导入名脱敏（合法扩展名白名单 +
 *   时间戳前缀防覆盖 + 特殊字符清洗）；
 * · 展示辅助（sizeText/fontMime）与 H5 口径对齐。
 */
class FontCatalogTest {

    @Test
    fun `目录不变量 - 十七款免费可商用字体`() {
        assertEquals(17, FontCatalog.FONTS.size, "十七款（v2.1.26 目录扩容：黑体2/圆体1/宋体4/楷体2/手写3/标题3/特色2）")
        val ids = FontCatalog.FONTS.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "id 唯一（H5 选择态持久化键）")
        val cats = FontCatalog.FONTS.map { it.category }
        assertTrue(cats.all { it in setOf("黑体", "圆体", "宋体", "楷体", "手写", "标题", "特色") }, "分类必须为七类之一（H5 折叠分组口径）")
        for (e in FontCatalog.FONTS) {
            assertTrue(e.size > 1_000_000L, "${e.name} 大小异常：${e.size}")
            assertTrue(Regex("^[0-9a-f]{64}$").matches(e.sha256), "${e.name} SHA-256 形状")
            assertTrue(e.giteeUrl.startsWith(FontCatalog.GiteeBase + "/"), "${e.name} Gitee 直连 URL")
            assertTrue(e.githubUrl.startsWith(FontCatalog.GithubBase + "/"), "${e.name} GitHub 兜底 URL")
            assertTrue(e.giteeUrl.endsWith(e.file), "URL 与文件名一致")
            assertTrue(e.giteeUrl.startsWith("https://"), "全 https")
            assertTrue(e.license in setOf("OFL 1.1", "CC0 1.0"), "${e.name} 授权必须允许再分发（OFL/CC0）")
        }
        assertNotNull(FontCatalog.byId("shs"))
        assertNull(FontCatalog.byId("nope"))
    }

    @Test
    fun `safeFontName - 路径穿越与非法名一律拒绝`() {
        assertTrue(FontCatalog.safeFontName("SourceHanSans-CN.ttf"))
        assertTrue(FontCatalog.safeFontName("imported-1733640000000-my-font.woff2"))
        assertFalse(FontCatalog.safeFontName("../secrets.ttf"), "路径穿越")
        assertFalse(FontCatalog.safeFontName("..\\secrets.ttf"), "反斜杠穿越")
        assertFalse(FontCatalog.safeFontName("a/b.ttf"), "路径分隔符")
        assertFalse(FontCatalog.safeFontName(""), "空")
        assertFalse(FontCatalog.safeFontName(null))
        assertFalse(FontCatalog.safeFontName("名字带空格 font.ttf"), "空格（URL 编码歧义面）")
        assertFalse(FontCatalog.safeFontName("a".repeat(81) + ".ttf"), "超长")
        assertFalse(FontCatalog.safeFontName(".ttf"), "隐藏文件形态")
    }

    @Test
    fun `importFileName - 扩展名白名单与脱敏`() {
        val now = 1733640000000L
        assertEquals("imported-${now}-MyFont.ttf", FontCatalog.importFileName("MyFont.ttf", now))
        assertEquals("imported-${now}-font.otf", FontCatalog.importFileName("思源宋体.otf", now), "非 ASCII 基名清洗为 font（规避文件名编码面）")
        assertEquals("imported-${now}-a.b.woff", FontCatalog.importFileName("a.b.woff", now))
        assertNull(FontCatalog.importFileName("font.exe", now), "可执行文件拒绝")
        assertNull(FontCatalog.importFileName("font.zip", now), "压缩包拒绝")
        assertNull(FontCatalog.importFileName("noext", now), "无扩展名拒绝")
        val long = "x".repeat(100)
        val name = FontCatalog.importFileName("$long.ttf", now)
        assertTrue(name != null && name.length <= "imported-${now}-".length + 24 + 4, "基名截 24")
    }

    /* v2.1.28 通道序（ghfast.top 200+截断体毒源移除 + Gitee release 附件
     * 首道根治大字体）：≤10MB = Gitee raw 首道 → Gitee release 附件 →
     * GitHub raw 兜底；>10MB = Gitee release 附件首道（匿名 200 全量，
     * 不支持 Range——FontStore 200-重来分支天然兼容）→ gh-proxy 代理 →
     * GitHub raw 直连。Gitee raw 对 >10MB 匿名恒 403（含 Range）——大字体
     * 序中移除；ghfast.top 对 >12MB 文件 200+截断体（12.09/12.30MB 断流
     * 实测）永远过不了 SHA 闸——整体移除。 */
    @Test
    fun `channels - 按体积分道（Gitee release 首道 + 毒源移除）`() {
        for (e in FontCatalog.FONTS) {
            val ch = e.channels
            assertTrue(ch.size >= 3, "${e.id} 至少三通道")
            assertTrue(ch.all { it.startsWith("https://") }, "${e.id} 全 https")
            assertTrue(ch.contains(e.githubUrl), "${e.id} GitHub raw 直连恒在列")
            assertTrue(ch.contains(e.giteeReleaseUrl), "${e.id} Gitee release 附件通道恒在列")
            assertTrue(
                e.giteeReleaseUrl.startsWith(FontCatalog.GiteeReleaseBase + "/") && e.giteeReleaseUrl.endsWith(e.file),
                "${e.id} release URL 形状（fonts-store tag + 文件名）",
            )
            assertTrue(ch.none { it.contains("ghfast") }, "${e.id} ghfast.top 毒源（200+截断体）必须移除")
            if (e.size <= FontCatalog.GITEE_RAW_ANON_MAX_BYTES) {
                assertEquals(e.giteeUrl, ch.first(), "${e.id}（${e.size}B ≤ 10MB）Gitee raw 首道不变")
                assertEquals(e.giteeReleaseUrl, ch[1], "${e.id} release 附件二道")
                assertEquals(3, ch.size, "${e.id} 小字体三通道（Gitee raw → release → GitHub）")
            } else {
                assertEquals(
                    e.giteeReleaseUrl, ch.first(),
                    "${e.id}（${e.size}B > 10MB）Gitee release 附件首道（匿名全量 + 国内直连）",
                )
                assertTrue(
                    ch[1].startsWith(FontCatalog.GH_PROXY_1) && ch[1].endsWith(e.file),
                    "${e.id} gh-proxy 代理二道（gh-proxy + GitHub raw 源）",
                )
                assertEquals(e.githubUrl, ch.last(), "${e.id} GitHub raw 殿后（海外直连）")
                assertEquals(3, ch.size, "${e.id} 大字体三通道（release → gh-proxy → GitHub）")
                assertFalse(ch.contains(e.giteeUrl), "${e.id} > 10MB 不走 Gitee raw（匿名 403 login wall）")
            }
        }
        // 目录内恰有四款 >10MB（LXGWWenKaiLite 13.9MB / HuiwenMingchao 24.9MB / SourceHanSerifCN-Bold 14.6MB / LXGW975YuanSC 14.5MB）
        assertEquals(4, FontCatalog.FONTS.count { it.size > FontCatalog.GITEE_RAW_ANON_MAX_BYTES })
    }

    @Test
    fun `fontMime 与 sizeText 展示口径`() {
        assertEquals("font/ttf", FontCatalog.fontMime("a.ttf"))
        assertEquals("font/otf", FontCatalog.fontMime("a.OTF"))
        assertEquals("font/woff", FontCatalog.fontMime("a.woff"))
        assertEquals("font/woff2", FontCatalog.fontMime("a.woff2"))
        assertEquals("font/ttf", FontCatalog.fontMime("a.xxx"), "未知扩展名回落 ttf")
        assertEquals("7.7 MB", FontCatalog.sizeText(8_097_964L), "与 H5 dfSizeText 同口径（1048576 二进制 MB）")
        assertEquals("1.9 MB", FontCatalog.sizeText(2_041_164L))
        assertEquals("2 KB", FontCatalog.sizeText(2048L))
    }
}
