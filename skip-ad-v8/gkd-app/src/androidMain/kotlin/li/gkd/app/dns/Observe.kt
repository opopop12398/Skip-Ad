package li.gkd.app.dns

/**
 * 短时域名观察：开一个窗口把窗口内**没被规则拦住**的查询按域名聚合，
 * 给一份「这个 App 刚刚还在查什么」的候选清单。
 *
 * 和长按日志逐条写规则互补：打开一个短剧 App，日志一秒能刷几十条、满屏都是
 * 已经拦掉的广告域名，想找「漏网的」得自己翻；这里只留未拦截的，去重后按次数排序，
 * 一次就能看全。
 *
 * **窗口不是硬性的 10 秒**：收窗由页面每秒刷新驱动（`LogPage.tickObserve`），
 * 而刷新循环只在界面处于前台、且停在查询日志这一页时才跑。用户开窗后切去别的
 * Tab、或切到目标 App 复现广告，循环就停了；回来那一帧才收窗，实际跨度 = 点击到回来。
 * 这正是这个功能预期的用法（人不会等到第 10 秒再切回去看），所以这里不硬截窗口，
 * 而是由 [spanSeconds] / [spanLabel] 把**真实跨度**报给用户。
 *
 * 纯逻辑，不碰 Prefs、不碰服务，方便单测；窗口的起止时间由页面管理。
 */
object Observe {

    /** 留在本页不动时的倒计时长度（毫秒）；只是「至少等这么久」，不是窗口上界。 */
    const val WINDOW_MS = 10_000L

    /** 候选域名：窗口内未被拦截、未失败的出现次数。 */
    data class Candidate(val host: String, val count: Int)

    /**
     * 实际观察了多久（秒，向上取整、至少 1）。
     *
     * 切走再回来时跨度会远超 [WINDOW_MS]：这里照实算，不 clamp 成 10 ——
     * 文案说「10 秒」而实际统计了 47 秒，是骗用户。
     */
    fun spanSeconds(elapsedMs: Long): Int =
        (((elapsedMs.coerceAtLeast(0L) + 999L) / 1000L).coerceAtLeast(1L)).toInt()

    /** 跨度的中文说法：「12 秒」「1 分 7 秒」，供弹窗与提示直接拼句子。 */
    fun spanLabel(elapsedMs: Long): String {
        val sec = spanSeconds(elapsedMs)
        if (sec < 60) return "$sec 秒"
        val m = sec / 60
        val s = sec % 60
        return if (s == 0) "$m 分" else "$m 分 $s 秒"
    }

    /**
     * 从日志里筛窗口内的候选：
     * - 起点按 [since] 截（与 [LogEntry.time] 同源的墙钟毫秒）；
     * - 拦截（[LogEntry.blocked]）与失败（[LogEntry.failed]）不要 —— 前者已经生效，
     *   后者没拿到应答（上游超时/SERVFAIL），都不是「漏网的域名」；
     * - 缓存命中照算：它也是这个窗口里真实发生的查询，只是没再问上游；
     * - 域名按 [RuleActions.normalize] 归一与校验，反查域（`*.arpa`）和 IP 字面量跳过；
     * - 按次数降序、同次数按域名升序，最多取 [limit] 条。
     */
    fun candidates(entries: List<LogEntry>, since: Long, limit: Int = 30): List<Candidate> {
        if (limit <= 0) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (e in entries) {
            if (e.time < since) continue
            if (e.blocked || e.failed) continue
            val host = RuleActions.normalize(e.host) ?: continue
            if (isNoise(host)) continue
            counts[host] = (counts[host] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { Candidate(it.key, it.value) }
    }

    /** 反查域（`in-addr.arpa` / `ip6.arpa`）与纯 IP 不是「某个 App 查了什么」的候选。 */
    fun isNoise(host: String): Boolean {
        if (host.endsWith(".arpa")) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }
    }
}
