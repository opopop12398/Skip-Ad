package li.gkd.app.dns

/**
 * 自定义规则语法体检：告诉用户哪几行能生效、哪几行会被丢弃。
 *
 * 只做诊断，不改变 [RuleEngine] 的解析行为 —— 引擎怎么吃，这里就怎么判，
 * 避免出现「检查说没问题、实际不生效」的错位。
 */
object RuleLint {

    data class Issue(
        /** 1 起的行号，跟编辑器里看到的行号一致 */
        val line: Int,
        val source: String,
        val reason: String,
        /** true = 整行不会生效；false = 能生效但有内容被忽略 */
        val fatal: Boolean
    )

    data class Result(val valid: Int, val ignored: Int, val issues: List<Issue>) {
        val fatalCount: Int get() = issues.count { it.fatal }
        val warnCount: Int get() = issues.count { !it.fatal }
        val total: Int get() = valid
    }

    fun check(text: String): Result {
        if (text.isBlank()) return Result(0, 0, emptyList())
        var valid = 0
        var ignored = 0
        val issues = ArrayList<Issue>()
        text.lineSequence().forEachIndexed { idx, raw ->
            val line = raw.trim()
            val no = idx + 1
            when {
                line.isEmpty() -> Unit
                // 外观过滤规则（example.com##.ad），拦截层不处理
                line.contains("##") || line.contains("#@#") || line.contains("#?#") ->
                    issues.add(Issue(no, line, "外观样式规则，DNS/SNI 层不支持", true))
                line.startsWith("!") || line.startsWith("#") -> ignored++
                // 分段标记（[dns] / [sni]）只有内置规则文件支持
                line.startsWith("[") ->
                    issues.add(Issue(no, line, "分段标记 [dns]/[sni] 只用于内置规则，自定义里无效", true))
                line.startsWith("/") ->
                    issues.add(Issue(no, line, "正则规则不支持，请改写成域名或通配", true))
                else -> {
                    val body = if (line.startsWith("@@")) line.substring(2).trim() else line
                    val dollar = body.indexOf('$')
                    val unsupported = if (dollar >= 0) RuleOptions.firstUnsupported(body, dollar) else null
                    val bad = unrepresentable(line)
                    val domain = extractDomain(line)
                    when {
                        // 路径/端口：引擎会整条丢，得说清原因，不能笼统报「解析不出域名」
                        bad != null -> issues.add(Issue(no, line, bad, true))
                        domain == null -> issues.add(Issue(no, line, reasonFor(line), true))
                        // 带条件限定的规则会被引擎整条丢掉，不能报成「能用但忽略选项」
                        unsupported != null -> issues.add(
                            Issue(
                                no, line,
                                if (unsupported == "denyallow") {
                                    // $denyallow 是支持的选项，走到这里说明值本身有问题（空值、
                                    // 含路径/通配/非法字符，或写成 ~denyallow）
                                    "denyallow 的值为空或含非法域名，整条不生效"
                                } else {
                                    "\$ 后的 $unsupported 是条件限定，DNS 层判断不了，整条不生效"
                                },
                                true
                            )
                        )
                        else -> valid++
                    }
                }
            }
        }
        return Result(valid, ignored, issues)
    }

    /** 与 RuleEngine.parseInto 的剥离顺序保持一致。 */
    private fun extractDomain(raw: String): String? {
        var line = raw
        if (line.startsWith("@@")) line = line.substring(2).trim()
        if (line.isEmpty()) return null
        val dollar = line.indexOf('$')
        if (dollar > 0) line = line.substring(0, dollar)
        if (line.startsWith("||")) line = line.substring(2)
        if (line.startsWith("|")) line = line.substring(1)
        if (line.endsWith("^")) line = line.dropLast(1)
        if (line.endsWith("|")) line = line.dropLast(1)
        if (line.isEmpty()) return null

        // hosts 行（`0.0.0.0 a.com`、`::1 a.com`、tab 分隔、一行多个域名）：
        // 与引擎的 hostLineDomains 同一套判定，只取第一个域名体检
        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size >= 2 && looksLikeIp(parts[0])) return canonical(parts[1])

        // 带路径/端口的规则引擎会整条丢弃，原因由 [unrepresentable] 负责
        if (line.indexOf('/') >= 0 || line.indexOf(':') >= 0) return null

        if (line.contains("*")) {
            // * 可以在开头（||*-reading-ad.example.com^），只要求整体是域名骨架
            val ok = line.length in 3..200 && line.contains('.') &&
                line.count { it.isLetterOrDigit() } >= 2 &&
                line.all { it.isLetterOrDigit() || it == '.' || it == '*' || it == '-' || it == '_' }
            return if (ok) line.lowercase() else null
        }

        return canonical(line)
    }

    /**
     * 引擎因为「DNS 层表达不了」而整条丢弃的原因；能表达就返回 null。
     *
     * 以前这类规则会被截成域名后照用，于是「只拦某个路径」变成「拦整个站」。
     * 体检必须跟着引擎说，否则又回到「检查说能用、实际不生效」。
     */
    private fun unrepresentable(raw: String): String? {
        var line = raw.removePrefix("@@").trim()
        if (line.isEmpty()) return null
        val dollar = line.indexOf('$')
        if (dollar > 0) line = line.substring(0, dollar)
        if (line.startsWith("||")) line = line.substring(2)
        if (line.startsWith("|")) line = line.substring(1)
        if (line.endsWith("^")) line = line.dropLast(1)
        if (line.endsWith("|")) line = line.dropLast(1)
        if (line.isEmpty()) return null
        if (line.indexOf('/') >= 0) return "带路径：DNS 查询里没有路径，整条不生效（去掉 / 之后的部分即可）"
        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size >= 2 && looksLikeIp(parts[0])) return null
        if (line.indexOf(':') >= 0) return "带端口：DNS 查询里没有端口，整条不生效（去掉 : 之后的部分即可）"
        return null
    }

    /** 与引擎的 looksLikeIp 同一套形状判断，只用来把 hosts 行摘出来。 */
    private fun looksLikeIp(s: String): Boolean {
        if (s == "::") return true
        if (s.indexOf(':') >= 0) {
            return s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        }
        if (s.count { it == '.' } == 3) return s.all { it.isDigit() || it == '.' }
        return false
    }

    private fun canonical(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.indexOf('/') >= 0 || s.indexOf(':') >= 0) return null
        if (s.startsWith("www.")) s = s.removePrefix("www.")
        return if (isDomainLike(s)) s else null
    }

    private fun isDomainLike(s: String): Boolean {
        if (s.length < 3 || s.length > 255) return false
        if (!s[0].isLetterOrDigit()) return false
        var dots = 0
        for (c in s) {
            when {
                c == '.' -> dots++
                c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' -> Unit
                else -> return false
            }
        }
        return dots > 0
    }

    private fun reasonFor(line: String): String {
        val body = line.removePrefix("@@").trim()
        return when {
            body.isEmpty() -> "只有 @@，后面没跟域名"
            body.length > 255 -> "规则太长（超过 255 字符）"
            !body.contains('.') -> "缺少域名，至少要有 a.b 形式"
            body.all { it == '*' || it == '.' } -> "只有通配符，没有域名"
            body.any { it.isWhitespace() } -> "一行里出现空格，只能写一条规则"
            else -> "无法解析出域名"
        }
    }
}
