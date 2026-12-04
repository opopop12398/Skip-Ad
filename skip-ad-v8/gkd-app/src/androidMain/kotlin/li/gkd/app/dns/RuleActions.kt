package li.gkd.app.dns

import android.content.Context

/**
 * 从查询日志一键生成自定义规则。
 *
 * 纯逻辑（[ruleFor] / [normalize] / [append]）不依赖 Android，可在纯 JVM 单测里跑；
 * [applyRule] 只负责把结果写进 [Prefs] 并让服务重建引擎，提示文案交回调用方展示。
 */
object RuleActions {

    sealed class Result {
        /** 规则已追加进文本。 */
        data class Added(val rule: String) : Result()

        /** 文本里已有完全相同的规则行，不重复追加。 */
        data class Duplicate(val rule: String) : Result()
    }

    /** 拦截写 `||host^`，放行写 `@@||host^`；host 不可用时返回 null。 */
    fun ruleFor(host: String, block: Boolean): String? {
        val h = normalize(host) ?: return null
        return if (block) "||$h^" else "@@||$h^"
    }

    /**
     * 归一化并校验日志里的域名。
     * 日志里的 QNAME 通常已经合法，但这里仍按规则引擎的字符集卡一遍：
     * 带空格、斜杠、冒号、通配符或没有点的字符串都写不成有效规则，宁可拒绝也不要写脏规则。
     */
    fun normalize(host: String): String? {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.length !in 3..253) return null
        if (!h.contains('.')) return null
        if (h.startsWith("-") || h.startsWith(".")) return null
        if (!h.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) return null
        if (h.contains("..")) return null
        return h
    }

    /**
     * 追加一行规则：保留原有内容与顺序，末尾补换行，已存在同一行（忽略大小写）就不动。
     * 返回「新文本 + 结果」，文本没变时调用方不必回写。
     */
    fun append(current: String, rule: String): Pair<String, Result> {
        val exists = current.lineSequence().any { it.trim().equals(rule, ignoreCase = true) }
        if (exists) return current to Result.Duplicate(rule)
        val body = current.trimEnd()
        val next = if (body.isEmpty()) "$rule\n" else "$body\n$rule\n"
        return next to Result.Added(rule)
    }

    /**
     * 写规则 → 立刻重建引擎，让下一次查询就走新规则。
     *
     * @return 给用户看的提示文案；域名不可用时返回拒绝原因，此时不落盘。
     */
    fun applyRule(ctx: Context, host: String, block: Boolean): String {
        val rule =
            ruleFor(host, block)
                ?: return "「$host」不是可生成规则的域名"
        val (next, result) = append(Prefs.customRules, rule)
        return when (result) {
            is Result.Duplicate -> "自定义规则里已有 $rule"
            is Result.Added -> {
                Prefs.customRules = next
                DnsVpnService.reload(ctx)
                "已${if (block) "拦截" else "放行"} $host · 已写入自定义规则"
            }
        }
    }
}
