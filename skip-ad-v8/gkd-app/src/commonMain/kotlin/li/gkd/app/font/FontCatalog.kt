package li.gkd.app.font

/**
 * v2.1.21 内置免费字体目录（纯数据 + 纯函数，jvmTest 直测）。
 *
 * 用户指令（2026-12-08）：「学习 https://github.com/dengcao/free-fonts …
 * 最下方放置字体管理：里面是内置的所有免费字体其次就是可以导入字体」。
 *
 * 选型铁律：仅收录**允许再分发**的开源授权字体（OFL 1.1 / CC0），
 * 厂商「免费商用但未授予再分发权」的字体（MiSans / HarmonyOS Sans /
 * OPPO Sans / 阿里巴巴普惠体 / 站酷系列）一律不内置（厂商保留收回权）。
 * 五款均为 dengcao/free-fonts 收录或同源上游仓库的原版文件，SHA-256
 * 钉死（下载完整性闸与 APK 资产同款纪律）。
 *
 * 托管：Gitee 镜像仓 `extras` 分支（gitee.com/zhao-zhao-lu123/skid-ad，
 * 国内直连首选——与 APK 下载 Gitee 首道同一通道族）+ GitHub raw 兜底；
 * 分支内容由 scripts/push-extras-branch.sh 从 fonts-dist/ 发布（孤儿分支，
 * 与 cdn 分支互不干扰——cdn 分支 pack 保持 ~4MB 不越 jsDelivr 50MB 上限）。
 */
object FontCatalog {

    data class Entry(
        /** 稳定 id（H5 选择态/kv 持久化键——永不复用、永不改义） */
        val id: String,
        /** 展示名 */
        val name: String,
        /** 一句话描述（H5 行内次要文案） */
        val desc: String,
        /** 字体文件名（fonts/ 目录内；同时是本机落盘名与 WebView 服务名） */
        val file: String,
        /** 字节数（展示 + 下载大小闸） */
        val size: Long,
        /** SHA-256（下载完整性闸——与 APK 更新链同纪律） */
        val sha256: String,
        /** 授权标注（展示用） */
        val license: String,
    ) {
        val giteeUrl: String get() = "$GiteeBase/$file"
        val githubUrl: String get() = "$GithubBase/$file"

        /** v2.1.24 下载通道序（按体积分道）：≤10MB = Gitee 首道（国内直连）
         *  → GitHub raw 兜底；>10MB = 代理链前置 → GitHub raw → Gitee 殿后
         *  （Gitee raw 匿名 10MB login wall 规避——见常量区注释）。 */
        val channels: List<String>
            get() =
                if (size <= GITEE_RAW_ANON_MAX_BYTES) {
                    listOf(giteeUrl, githubUrl)
                } else {
                    listOf(GH_PROXY_1 + githubUrl, GH_PROXY_2 + githubUrl, githubUrl, giteeUrl)
                }
    }

    const val GiteeBase = "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/extras/fonts"
    const val GithubBase = "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/extras/fonts"

    /* v2.1.24 大字体通道序（实测根因：Gitee raw 匿名访问对 >10MB 文件返回
     * 403 "large file require login"——LXGWWenKaiLite 13.9MB / HuiwenMingchao
     * 24.9MB 两个大字体首道即死，仅 GitHub raw 兜底在大陆基本不可达 = 大字体
     * 事实性失败）。修正：>10MB 字体走「GitHub raw 代理链前置（gh-proxy/
     * ghfast 实测 206 Range 全量可达）→ GitHub raw 直连 → Gitee 殿后（登录
     * 态用户仍可用）」；≤10MB 维持 Gitee 首道（国内直连最快）不变。 */
    const val GITEE_RAW_ANON_MAX_BYTES = 10L * 1024 * 1024
    const val GH_PROXY_1 = "https://gh-proxy.com/"
    const val GH_PROXY_2 = "https://ghfast.top/"

    val FONTS = listOf(
        Entry(
            id = "shs",
            name = "思源黑体",
            desc = "正文清晰 · Adobe/Google 开源",
            file = "SourceHanSans-CN.ttf",
            size = 8_097_964L,
            sha256 = "da7e76cf399b191a46663ec27ff3280b85185e70b67a7e40600110079cf0f7e7",
            license = "OFL 1.1",
        ),
        Entry(
            id = "lxwk",
            name = "霞鹜文楷 Lite",
            desc = "阅读温润 · 屏幕阅读优化版",
            file = "LXGWWenKaiLite-Regular.ttf",
            size = 13_949_472L,
            sha256 = "f799a538a3355877e597a0ae04050e897932c9ae7689eb9227c2953c5dd549ea",
            license = "OFL 1.1",
        ),
        Entry(
            id = "dyh",
            name = "得意黑",
            desc = "标题有力 · 自带前倾斜体气质",
            file = "SmileySans-Oblique.ttf",
            size = 2_629_764L,
            sha256 = "b447d7e781f08bc95c4c9f23ba71ed2b8ebb639aa7184485c71c4ca5afcd25c4",
            license = "OFL 1.1",
        ),
        Entry(
            id = "lxxh",
            name = "霞鹜新晰黑",
            desc = "现代简洁 · 小而快",
            file = "LXGWNeoXiHei.ttf",
            size = 2_041_164L,
            sha256 = "9f849f12ae4cf4d887aea3e933672147adf89fcf07e85f903e0fa700b2f0cd90",
            license = "OFL 1.1",
        ),
        Entry(
            id = "hwmc",
            name = "汇文明朝体·修正版",
            desc = "宋体古韵 · 21 万字全字符",
            file = "HuiwenMingchao-Improved.ttf",
            size = 24_866_404L,
            sha256 = "90bb5b835fd5841a46fa8fca4fe1c82aeb4b9c02be15eadc3effc60dad4fef58",
            license = "CC0 1.0",
        ),
    )

    fun byId(id: String?): Entry? = FONTS.firstOrNull { it.id == id }

    /**
     * 字体文件名安全闸（WebView 服务/删除/导入共用）：
     * 形状白名单（字母数字点横下划线，≤80 字符）+ 路径穿越禁绝（不含
     * 「..」与路径分隔符）——WebView shouldInterceptRequest 的输入来自
     * H5 URL，绝不可直接拼文件路径。
     */
    fun safeFontName(name: String?): Boolean {
        if (name.isNullOrBlank() || name.length > 80) return false
        if (name.contains("..") || name.contains('/') || name.contains('\\')) return false
        if (name.startsWith(".")) return false // 隐藏文件形态（与导入名白名单互齐）
        return Regex("^[A-Za-z0-9._-]+$").matches(name)
    }

    /** 导入字体的合法扩展名（WebView @font-face 四种均可渲染）。 */
    val IMPORT_EXTS = setOf("ttf", "otf", "woff", "woff2")

    /** 文件名 → MIME（WebView WebResourceResponse 用）。 */
    fun fontMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "otf" -> "font/otf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        else -> "font/ttf"
    }

    /** 字节数 → 人类可读（H5 展示同款口径，jvmTest 对齐断言用）。 */
    fun sizeText(bytes: Long): String {
        val mb = bytes / 1048576.0
        return if (mb >= 1.0) (Math.round(mb * 10) / 10.0).toString() + " MB"
        else Math.max(1, Math.round(bytes / 1024.0)).toString() + " KB"
    }

    /** 导入文件名脱敏（原名保留扩展名 + 时间戳前缀防冲突防覆盖）。
     *  基名仅保留 ASCII 安全字符——与 [safeFontName] 白名单互齐（中文基名
     *  若保留，后续 serve/delete 的文件名闸会拒绝——导入即死链，本规则
     *  把非 ASCII 一律清洗，空白回落 font）。 */
    fun importFileName(displayName: String, nowMs: Long): String? {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext !in IMPORT_EXTS) return null
        val base = displayName.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "")
            .replace("..", "")
            .trim('.', '-', '_')
            .take(24)
            .ifBlank { "font" }
        return "imported-${nowMs}-$base.$ext"
    }
}
