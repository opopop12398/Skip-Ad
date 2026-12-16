package li.gkd.app.network

object AppLinks {
    const val Home = "https://github.com/xiaobaiba999"
    const val Repository = "https://github.com/xiaobaiba999/kilo"
    const val Issues = "https://github.com/xiaobaiba999/kilo/issues"
    const val Releases = "https://github.com/xiaobaiba999/kilo/releases"
    const val Github = "https://github.com"
    const val GithubUploadReferer = Repository
    const val GithubGraphql = "$Github/_graphql"
    const val GithubUploadPolicies = "$Github/upload/policies/assets"
    const val PrivilegeRepository = "$Github/priv-kit/priv-kit"
    const val WebView2Download = "https://developer.microsoft.com/microsoft-edge/webview2/"
    const val ErudaScript = "https://registry.npmmirror.com/eruda/latest/files"

    // 开屏卫士更新清单：官方 Skip-Ad 仓库为主源（jsDelivr 四域国内可达，gcore 与 raw 为备用源），
    // kilo 历史仓 raw/jsDelivr 为回退源（8.0.x 旧客户端兼容；发布时两仓同步推送清单），
    // 由 UpdateClient 按序尝试；清单文件由仓库 update-manifest 工作流维护。
    //
    // v8.0.9（2026-11-27 事故补源）：v8.0.8 发布后 cdn+gcore 两域对 @main 清单
    // 持续返回陈旧缓存（17h+ 仍 87100），而 fastly/testingcf 两域当时已新鲜（88000）
    // ——jsDelivr 各接入点边缘缓存独立过期，四域全列后「四域同时陈旧」概率极低。
    private const val UpdateManifestPath = "xiaobaiba999/Skip-Ad@main/update/latest.json"
    private const val UpdateManifestRepo = "xiaobaiba999/Skip-Ad"
    const val StableUpdate = "https://cdn.jsdelivr.net/gh/$UpdateManifestPath"
    const val StableUpdateGcore = "https://gcore.jsdelivr.net/gh/$UpdateManifestPath"
    const val StableUpdateFastly = "https://fastly.jsdelivr.net/gh/$UpdateManifestPath"
    const val StableUpdateTestingcf = "https://testingcf.jsdelivr.net/gh/$UpdateManifestPath"
    const val StableUpdateRaw =
        "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/main/update/latest.json"
    const val StableUpdateLegacyRaw =
        "https://raw.githubusercontent.com/xiaobaiba999/kilo/main/update/latest.json"
    const val StableUpdateLegacy =
        "https://cdn.jsdelivr.net/gh/xiaobaiba999/kilo@main/update/latest.json"

    // v8.2.4：GitHub 加速代理直取 raw 清单（代理 raw 与代理 Release 同理
    // 恒新鲜；raw 直连在大陆常规被阻断）。加入 @main 链后大陆用户「暂无
    // 更新」结论有了 jsDelivr 全域污染时的可靠来源（v8.0.9 事故同款场景
    // 的补充通道）。
    // v2.1.44 死道剪除：ghfast.top 双常量（StableUpdateGhfast /
    // UpdateTagProbeHostGhfast）整体移除——2026-12-16 通道实测整域 000
    // （连接层全灭，非限流非慢，记分卡无自愈面），与 gh.ddlc.top（恒 429）
    // 同为死道；清单/探测链只留 gh-proxy.com（实测健康）+ Gitee 直连类源。
    const val StableUpdateGhProxy =
        "https://gh-proxy.com/https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/main/update/latest.json"

    // v2.1.21：Gitee 官方镜像仓清单源（用户指令 2026-12-08「下载一直很慢然后
    // 失败，不断循环失败重试，能不能把下载放到我的gitee上」——镜像仓
    // gitee.com/zhao-zhao-lu123/skid-ad 与 GitHub 主仓逐提交同步，main 分支
    // update/latest.json 同文件）。Gitee raw 大陆直连（302 → raw.giteeusercontent
    // .com 签名链，Ktor/OkHttp 自动跟随；2026-12-08 实测 200 · 0.41s · 新鲜），
    // 与 jsDelivr/代理通道互为冗余——@main 相内 jsDelivr 全域污染 + 双代理
    // 劣化的极端窗口有了第三类源（境内直连类）。相内并行全等语义不变
    // （v2.1.13：谁 versionCode 高听谁的，完成顺序不影响裁决）。
    const val StableUpdateGitee =
        "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/main/update/latest.json"

    // @tag 不可变键清单（7.15.x 传承的「发布即新鲜」通道）：tag 指向固定 commit，
    // jsDelivr 对 @tag 无源站分支缓存——发布流程保证清单先于打 tag 提交（tag 树自含
    // 本版清单），探测链即发布后第一时间可用。
    const val UpdateTagProbeHostGcore = "gcore.jsdelivr.net"
    const val UpdateTagProbeHostCdn = "cdn.jsdelivr.net"

    fun stableUpdateTagUrl(host: String, tag: String) =
        "https://$host/gh/$UpdateManifestRepo@$tag/update/latest.json"

    // v2.1.1 @tag 相加速通道（用户指令「优化提速版本更新后的版本弹窗」结构性根治）：
    // gh-proxy 代理 raw @tag——tag ref 指向固定 commit（raw 按 tag 解析不可变，
    // 与 §5.5.2「@tag 锁定」同语义，无 @main 分支解析缓存风险），代理恒新鲜。
    // 背景：@tag 相此前只有 jsDelivr 双域——大陆 jsDelivr 被污染/挂死时（v8.0.9 事故、
    // v8.2.5「连得上但不出块」实测形态），首见横幅要等 jsDelivr 整相超时后才轮到
    // @main 相的代理通道，「进 app 过好大一会才弹」的残余根因。本通道加入后
    // 首相即有大陆恒可达快源（2026-12-03 实测 200 OK · 0.7-0.93s · 404 快失败）。
    // v2.1.44：ghfast.top 死道剪除（整域 000，见 StableUpdateGhProxy 头注释）。
    const val UpdateTagProbeHostGhProxy = "gh-proxy.com"

    fun stableUpdateTagUrlProxied(host: String, tag: String) =
        "https://$host/https://raw.githubusercontent.com/$UpdateManifestRepo/$tag/update/latest.json"

    // GitHub Releases API 兜底通道（匿名；versionCode 自 Release 正文的
    // 「versionCode: N」行提取——显式抬码后 tag 公式不可用）。
    const val GithubReleaseApi = "https://api.github.com/repos/$UpdateManifestRepo/releases/latest"

    fun githubAssetUpload(path: String) = Github + path

    fun revision(commitId: String, tagName: String?) =
        "$Repository/" + if (tagName != null) "tree/$tagName" else "commit/$commitId"

    fun localServer(host: String, port: Int) = "http://$host:$port"
}
