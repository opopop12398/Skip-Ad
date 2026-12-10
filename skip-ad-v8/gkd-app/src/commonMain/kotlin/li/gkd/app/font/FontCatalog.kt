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
        /** v2.1.26 分类（H5 折叠分组用：黑体/宋体/楷体/标题——用户指令
         * 「列表可以折叠可以收起，每个字体有描述和展示」）；旧目录项缺省
         * 由 H5 侧回退「黑体」，此处显式钉死防漂移。 */
        val category: String,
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

        /** v2.1.28 Gitee release 附件通道（全部字体匿名全量直连——国内
         * * 可达且无 raw 分支 >10MB 的匿名 403 登录墙；不支持 Range（返
         * * 200 全量），FontStore 的 200-重来分支天然兼容）。 */
        val giteeReleaseUrl: String get() = "$GiteeReleaseBase/$file"

        /** v2.1.28 下载通道序（按体积分道）：
         *  · ≤10MB = Gitee raw 首道（国内直连最快）→ Gitee release 附件 →
         *    GitHub raw 兜底；
         *  · >10MB = Gitee release 附件首道（匿名 200 全量 + SHA 实测吻合，
         *    国内直连——根治 v2.1.25~27 大字体事实性失败）→ gh-proxy 代理
         *    → GitHub raw 直连（海外用户）。
         *  ghfast.top 已移除：实测对 >12MB 文件 200 + 截断体（12.1~12.3MB
         *  断流，永远过不了 SHA 闸）＝静默毒通道——「好多字体下载时错误」
         *  的主成因；Gitee raw 对 >10MB 匿名恒 403（含 Range），大字体序
         *  一并移除。 */
        val channels: List<String>
            get() =
                if (size <= GITEE_RAW_ANON_MAX_BYTES) {
                    listOf(giteeUrl, giteeReleaseUrl, githubUrl)
                } else {
                    listOf(giteeReleaseUrl, GH_PROXY_1 + githubUrl, githubUrl)
                }
    }

    const val GiteeBase = "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/extras/fonts"
    const val GithubBase = "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/extras/fonts"

    /* v2.1.24→2.1.28 大字体通道排查史：v2.1.24 定案 Gitee raw 匿名对
 * >10MB 文件 403 "large file require login"（大字体首道即死）；v2.1.28
 * 根治＝Gitee release 附件首道（见 GiteeReleaseBase 注释）。 */
    const val GiteeReleaseBase =
        "https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/fonts-store"

    /* v2.1.28 通道排查实锤存档（防回退）：Gitee raw 匿名对 >10MB 恒 403
     * （含 Range）；ghfast.top 对 >12MB 文件 200 + 截断体（13.9MB→12.09MB、
     * 24.9MB→12.30MB 均断流，永远过不了 SHA 闸）＝静默毒通道，已从通道序
     * 移除（截断前缀与原文件一致，跨通道续传无脏字节）；gh-proxy.com
     * 200 全量 + 206 Range 正常，保留；jsDelivr 全域对 extras 分支 200 +
     * ~600KB 截断体（24.9MB 直接 403）——从未入序，存档防误加。 */
    const val GITEE_RAW_ANON_MAX_BYTES = 10L * 1024 * 1024
    const val GH_PROXY_1 = "https://gh-proxy.com/"

    /* v2.1.26 目录扩容 7 → 17 款（用户指令 2026-12-09「字体根据 wordshub/
     * free-font 项目进行引入，可以多展示几个字体」+ 12-10「字体可以增加
     * 10-20 个，样式不要类似或相同」）：在思源宋体 Bold / 思源黑体 Heavy
     * 之上再增 8 款风格迥异字体（google/fonts 完整版 7 款 + 朱雀仿宋 +
     * 缝合像素），全部 OFL 1.1 可再分发（与铁律口径一致）；七分类供 H5
     * 折叠分组：黑体/圆体/宋体/楷体/手写/标题/特色——无一同质风格。 */
    val FONTS = listOf(
        Entry(
            id = "shs",
            name = "思源黑体",
            desc = "正文清晰 · Adobe/Google 开源",
            category = "黑体",
            file = "SourceHanSans-CN.ttf",
            size = 8_097_964L,
            sha256 = "da7e76cf399b191a46663ec27ff3280b85185e70b67a7e40600110079cf0f7e7",
            license = "OFL 1.1",
        ),
        Entry(
            id = "lxxh",
            name = "霞鹜新晰黑",
            desc = "现代简洁 · 小而快",
            category = "黑体",
            file = "LXGWNeoXiHei.ttf",
            size = 2_041_164L,
            sha256 = "9f849f12ae4cf4d887aea3e933672147adf89fcf07e85f903e0fa700b2f0cd90",
            license = "OFL 1.1",
        ),
        Entry(
            id = "shsong",
            name = "思源宋体",
            desc = "衬线宋体 · 排版阅读经典",
            category = "宋体",
            file = "SourceHanSerifCN-Bold.ttf",
            size = 14_647_332L,
            sha256 = "991ae9d4e514393cb0b3587ad4746267fa28162cfa9ec56679eb0f07a7a5e56b",
            license = "OFL 1.1",
        ),
        Entry(
            id = "hwmc",
            name = "汇文明朝体·修正版",
            desc = "宋体古韵 · 21 万字全字符",
            category = "宋体",
            file = "HuiwenMingchao-Improved.ttf",
            size = 24_866_404L,
            sha256 = "90bb5b835fd5841a46fa8fca4fe1c82aeb4b9c02be15eadc3effc60dad4fef58",
            license = "CC0 1.0",
        ),
        Entry(
            id = "lxwk",
            name = "霞鹜文楷 Lite",
            desc = "楷书笔意 · 阅读温润",
            category = "楷体",
            file = "LXGWWenKaiLite-Regular.ttf",
            size = 13_949_472L,
            sha256 = "f799a538a3355877e597a0ae04050e897932c9ae7689eb9227c2953c5dd549ea",
            license = "OFL 1.1",
        ),
        Entry(
            id = "dyh",
            name = "得意黑",
            desc = "标题有力 · 自带前倾斜体气质",
            category = "标题",
            file = "SmileySans-Oblique.ttf",
            size = 2_629_764L,
            sha256 = "b447d7e781f08bc95c4c9f23ba71ed2b8ebb639aa7184485c71c4ca5afcd25c4",
            license = "OFL 1.1",
        ),
        Entry(
            id = "shshy",
            name = "思源黑体·特重",
            desc = "海报特粗 · 大字号气势",
            category = "标题",
            file = "SourceHanSansCN-Heavy.otf",
            size = 8_785_564L,
            sha256 = "f178cae1188a31e7f5bdb268da9253b32c893aec56e0977118371aaf4cfc90f6",
            license = "OFL 1.1",
        ),
        /* ── v2.1.26 批次二：google/fonts 完整版（非切片）7 款 + 朱雀仿宋 +
         * 缝合像素——手写/卡通/仿宋/圆体/像素等无一同质风格 ── */
        Entry(
            id = "zqfs",
            name = "朱雀仿宋",
            desc = "现代仿宋 · 纤雅端丽",
            category = "宋体",
            file = "ZhuqueFangsong-Regular.ttf",
            size = 8_824_084L,
            sha256 = "558c62730844fe54ba220146ed62f859d4e2880188d92d985f8921c6e3743bc4",
            license = "OFL 1.1",
        ),
        Entry(
            id = "zkxw",
            name = "站酷小薇体",
            desc = "细腻文艺 · 端庄秀气",
            category = "宋体",
            file = "ZCOOLXiaoWei-Regular.ttf",
            size = 6_313_808L,
            sha256 = "a42b620140f493db42f741351dfbf343c0936d58588ee8004b8b2a218d997ff1",
            license = "OFL 1.1",
        ),
        Entry(
            id = "jyyt",
            name = "975 圆体",
            desc = "圆头顺滑 · 亲和现代",
            category = "圆体",
            file = "LXGW975YuanSC-400W.ttf",
            size = 14_525_950L,
            sha256 = "d14f5a453a221525f0db4887412712cbc03a84d0dc44ce2d22d51d1c136ed9a1",
            license = "OFL 1.1",
        ),
        Entry(
            id = "msz",
            name = "马善政楷书",
            desc = "毛笔楷书 · 笔锋浓烈",
            category = "楷体",
            file = "MaShanZheng-Regular.ttf",
            size = 5_857_936L,
            sha256 = "6d2546bb189c732a8ca29af9e22457b152387d158aa459e4ac2ce1e51788b7fb",
            license = "OFL 1.1",
        ),
        Entry(
            id = "lct",
            name = "龙藏体",
            desc = "钢笔手写 · 清秀随性",
            category = "手写",
            file = "LongCang-Regular.ttf",
            size = 5_162_508L,
            sha256 = "e5bf2c3f24ef2327c6f136d8f73e2f9dfdf44896fdbeb35a9515f44777bb91bc",
            license = "OFL 1.1",
        ),
        Entry(
            id = "zmx",
            name = "志莽行书",
            desc = "行云流水 · 书写感强",
            category = "手写",
            file = "ZhiMangXing-Regular.ttf",
            size = 4_063_532L,
            sha256 = "644e0cae9b40f0b10ab729a01bd32032e3973bac22be3dccae01bf6ae7fde969",
            license = "OFL 1.1",
        ),
        Entry(
            id = "ljmc",
            name = "柳建毛草",
            desc = "草书飞白 · 恣意洒脱",
            category = "手写",
            file = "LiuJianMaoCao-Regular.ttf",
            size = 4_951_804L,
            sha256 = "cab396b91a5b7c0b4005a35891180d06e6751f5ac261fe680aec65c1ae209033",
            license = "OFL 1.1",
        ),
        Entry(
            id = "zkqk",
            name = "站酷庆科黄油体",
            desc = "黄油质感 · 圆润厚实",
            category = "标题",
            file = "ZCOOLQingKeHuangYou-Regular.ttf",
            size = 8_328_684L,
            sha256 = "54f0c0df4308cd74cd0f2fd3494ae054dbc4a1fd6fa7d71f4807eb4cdd8b4136",
            license = "OFL 1.1",
        ),
        Entry(
            id = "zkl",
            name = "站酷快乐体",
            desc = "圆润卡通 · 轻松活泼",
            category = "特色",
            file = "ZCOOLKuaiLe-Regular.ttf",
            size = 1_514_968L,
            sha256 = "812a6fc1fe54b6d73a419245c32dfeba8aa33104d5be90d1cf6af082007cb71d",
            license = "OFL 1.1",
        ),
        Entry(
            id = "fhxz",
            name = "缝合像素",
            desc = "像素复古 · 游戏气质",
            category = "特色",
            file = "FusionPixel-12px.ttf",
            size = 7_316_996L,
            sha256 = "7e93fedda2c55bb37badb2262aaf43b08e3cb5976a0e3de2d90986ce59fe902e",
            license = "OFL 1.1",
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
