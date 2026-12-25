package li.gkd.app.network

/**
 * v2.1.54 更新链错误文案脱敏。
 *
 * 背景：更新检查/下载/安装失败的原因最终会显示在页面上，用户截图求助时
 * 文案随图外发——只要文本里带着下载源或清单源的地址（URL、主机名、IP），
 * 截图就等于把服务端拓扑公开了。下载层与清单层早已按异常类型映射成
 * 既定中文文案（[DownloadFailures] / [UpdateCheckFailures]），但兜底分支与
 * 自有异常的消息仍是「自由文本」，没有任何机制保证它们永远不含地址。
 *
 * 规则：凡是要到达用户界面的更新类错误文本，一律先过 [sanitize]——
 * URL → 〔链接已隐藏〕；主机名（带字母顶级域）/ IPv4（可带端口）→
 * 〔地址已隐藏〕。版本号（如 2.1.54）、SHA-256 片段、HTTP 状态码不受影响。
 */
object UpdateErrorTexts {
    private const val HIDDEN_LINK = "〔链接已隐藏〕"
    private const val HIDDEN_HOST = "〔地址已隐藏〕"

    /** http(s) URL（到空白/引号/右括号为止）。 */
    private val urlPattern = Regex("""https?://[^\s"'<>）)】]+""", RegexOption.IGNORE_CASE)

    /** IPv4（可带端口）。 */
    private val ipv4Pattern = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")

    /**
     * 主机名（可带端口）：至少两级标签，且末级标签以字母开头、长度 ≥2
     * ——纯数字点分串（版本号）不命中。
     */
    private val hostPattern =
        Regex(
            """\b[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\.[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?)*\.[a-zA-Z]{2,}(?::\d{1,5})?\b""",
        )

    fun sanitize(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        return hostPattern
            .replace(ipv4Pattern.replace(urlPattern.replace(text, HIDDEN_LINK), HIDDEN_HOST), HIDDEN_HOST)
    }
}
