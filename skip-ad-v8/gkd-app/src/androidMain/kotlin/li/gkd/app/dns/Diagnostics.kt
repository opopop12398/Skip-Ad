package li.gkd.app.dns

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断导出：把内存里的查询日志按时间窗导成 CSV，并直接拉起分享面板。
 *
 * 文件头用 # 注释写运行环境（版本、网络、上游、规则数），下面是纯数据行，
 * 用 awk / pandas 都能跳过注释直接统计。
 *
 * 生成过程（分组统计 + 拼 2000 行字符串 + 写盘）是纯 CPU/IO，不能放主线程：
 * [writeFile] 给调用方在后台线程跑，[share] 必须在主线程调。
 */
object Diagnostics {

    /** 生成文件，纯 IO + CPU，不碰界面，可以也应该在后台线程调用。 */
    fun writeFile(ctx: Context, windowMillis: Long?): File {
        val now = System.currentTimeMillis()
        val all = Stats.snapshot()
        val entries = all.filter { windowMillis == null || now - it.time <= windowMillis }
            .sortedBy { it.time }

        val dir = File(ctx.cacheDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        // 文件名带上时间窗：四个按钮各起一条线程，同一秒里点两个不同窗口
        // 原来会算出同一个名字，两条线程写同一个文件，CSV 就被截断/搅在一起了
        val tag = when {
            windowMillis == null -> "all"
            windowMillis < 60_000 -> "${windowMillis / 1000}s"
            else -> "${windowMillis / 60_000}min"
        }
        val file = File(dir, "dns-diag-$stamp-$tag.csv")
        val enhanceText = if (Prefs.enhanceEnabled) "on (${Prefs.enhancePackage})" else "off"
        file.writeText(
            build(
                now, entries, windowMillis, all.size, enhanceText,
                // 熔断截止时间用的是单调时钟（管线的 nowMs 就是 elapsedRealtime），
                // 这里必须用同一来源换算三态，不能拿墙钟 now 去比
                SystemClock.elapsedRealtime(),
                // 导出这一刻的开关值：和 mode（建隧道时的快照）对照看
                Prefs.dnsTakeover
            )
        )
        return file
    }

    /** 拉起系统分享面板，必须在主线程。 */
    fun share(ctx: Context, file: File) {
        val uri = DnsFileProvider.uriFor(ctx, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "DNS 过滤诊断 ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(
            Intent.createChooser(send, "分享诊断文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    internal fun build(
        now: Long,
        entries: List<LogEntry>,
        windowMillis: Long?,
        totalInMemory: Int,
        enhanceText: String = "off",
        /** 导出时刻的单调时钟毫秒（与管线同源）；不传时按 0 处理（单测显式传入）。 */
        monoNow: Long = 0L,
        /** 导出时刻配置里的「公共解析器接管」开关值（与隧道快照 [Stats.takeoverMode] 对照）。 */
        takeoverPref: Boolean = false,
    ): String {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.append("# DNS 过滤诊断包（内核移植自 GitHub 上的 ShieldDNS-for-Android）\n")
        sb.append("# exported_at=").append(df.format(Date(now))).append('\n')
        sb.append("# version=${DnsInfo.VERSION_NAME} " +
            "(${DnsInfo.VERSION_CODE})\n")
        sb.append("# network=").append(Stats.networkText).append('\n')
        sb.append("# upstream=").append(Stats.upstreamText).append('\n')
        sb.append("# listen=").append(Stats.listenText).append('\n')
        sb.append("# rules=").append(Stats.rules).append('\n')
        sb.append("# sni_rules=").append(Stats.sniRules).append('\n')
        sb.append("# enhance=").append(enhanceText).append('\n')
        sb.append("# tcp: ok=").append(Stats.tcpOk.get())
            .append(" fail=").append(Stats.tcpFail.get())
            .append(" sni=").append(Stats.sniLogSize).append('\n')
        sb.append("# totals: query=${Stats.total.get()} blocked=${Stats.blocked.get()} " +
            "cached=${Stats.cached.get()} failed=${Stats.failed.get()} " +
            "tx_drop=${Stats.txDrop.get()}\n")
        // 这两个数分开列，是因为它们对应两条「默认静默」的链路：
        //  - cname 恒为 0 → 别名链没起作用（规则库没收录联盟域名，或上游没把链放进 answer 段）
        //  - stale 恒为 0 → 兜底没被触发过，要么上游一直健康，要么这条路径根本没跑
        sb.append("# cname_blocked=").append(Stats.cnameBlocked.get())
            .append(" stale_served=").append(Stats.staleServed.get()).append('\n')
        // 按应用排除：configured 是用户勾了几个，applied 是建隧道时真正加进去几个。
        // 两个数不一致只有两种可能：增强模式覆盖了本项（applied=0）、或某个包已卸载/不可见。
        sb.append("# bypass: configured=").append(Stats.bypassConfigured)
            .append(" applied=").append(Stats.bypassApplied).append('\n')
        // 公共解析器接管：dns_routes 是建隧道时真正加进去的 /32 条数；mode 说明为什么是 0
        // （off = 开关关了、enhance = 0.0.0.0/0 全量覆盖、normal 却 0/9 才是路由加失败）。
        // pref 是**导出这一刻**配置里的开关值：和 mode 对不上说明改了开关但隧道还没重建
        // （重启失败 / 那 1.5 秒里正好导出），光看 mode 会以为「我明明开了怎么还是 off」。
        // rst / icmp / echo 都是被接管地址上的回绝/回包计数：
        //  - rst：TCP 非 53 端口回的 RST 条数；
        //  - icmp：UDP 非 53 端口回的端口不可达（type 3/3）条数，**不是 ping**；
        //  - echo：ICMP echo reply 条数（本机替这 9 个地址代答 ping）。
        // 排查「某个 App 上不了网」先看 rst / icmp，大于 0 就去设置页关掉接管验证；
        // 排查「ping 这些地址通不通」看 echo。
        sb.append("# takeover: dns_routes=").append(Stats.takeoverRoutes)
            .append('/').append(DnsTakeover.V4.size)
            .append(" mode=").append(Stats.takeoverMode)
            .append(" pref=").append(if (takeoverPref) 1 else 0)
            .append(" rst=").append(Stats.takeoverRst.get())
            .append(" icmp=").append(Stats.takeoverIcmp.get())
            .append(" echo=").append(Stats.takeoverEcho.get()).append('\n')
        // 管线内部的两个黑盒，单列一行：
        //  - merged：同秒重复查询里有几条搭了在途合并的车（merged 越大说明重复被合并掉的越多）；
        //  - breaker：closed / open / half 三态（按导出时刻换算），trips 是打开次数，
        //    breaker_blocked 是熔断期间被直接快速失败、没去上游的条数。
        //    没有这一行时「55 条同秒重复到底问了几次上游、有没有熔断」只能靠推断。
        val brk = when {
            Stats.breakerUntil == 0L -> "closed"
            monoNow < Stats.breakerUntil -> "open"
            else -> "half"
        }
        sb.append("# flow: merged=").append(Stats.merged.get())
            .append(" breaker=").append(brk)
            .append(" trips=").append(Stats.breakerTrips.get())
            .append(" breaker_blocked=").append(Stats.breakerBlocked.get())
            // 队列满（本地过载）与上游尝试失败分开列：queue_drop 不该被当成上游挂了
            .append(" queue_drop=").append(Stats.queueDrop.get())
            .append(" upstream_fail=").append(Stats.upstreamFails.get()).append('\n')
        sb.append("# uptime=").append(Stats.uptimeText()).append('\n')
        // 掉线现场：最后一次 VPN 被撤销时自动重连走到哪一步（授权/always-on/是否有别的 VPN）
        // 只有发生过撤销才有内容；没有就不写，免得老诊断包出现一行空字段
        if (Stats.revokeDiag.isNotBlank()) {
            sb.append("# vpn_revoke=").append(Stats.revokeDiag).append('\n')
        }
        sb.append("# window=").append(
            when {
                windowMillis == null -> "all"
                windowMillis < 60_000 -> "last ${windowMillis / 1000}s"
                else -> "last ${windowMillis / 60_000} min"
            }
        ).append('\n')
        sb.append("# entries=").append(entries.size)
            .append(" (in memory=").append(totalInMemory).append(")\n")

        // 高频域名 Top 20，方便直接看出广告 SDK 与播放接口
        val top = entries.groupingBy { it.host }.eachCount()
            .entries.sortedByDescending { it.value }.take(20)
        if (top.isNotEmpty()) {
            sb.append("# top_domains:\n")
            top.forEach { (host, n) -> sb.append("#   ").append(n).append(' ').append(host).append('\n') }
        }

        // 增强模式采集到的 SNI：这是 DNS 层看不到的那部分，直接决定规则还能不能收紧
        val sni = Stats.sniSnapshot()
        val blockedList = Stats.sniBlockedSnapshot()
        if (blockedList.isNotEmpty()) {
            sb.append("# sni_blocked=").append(Stats.sniBlockedTotal)
                .append(" 次 / ").append(blockedList.size).append(" 个域名\n")
            blockedList.forEach { (h, n) ->
                sb.append("#   ").append(h).append(" ×").append(n).append('\n')
            }
        }
        // 这份快照现在是在后台线程做的，和 DNS 线程写 relayErrors 并发：
        // 大小和遍历必须在同一把锁里取，否则可能边 append 边被改。
        // 注意：这一段必须在任何 if 之外 —— 建连全部失败、SNI 一条都没采到时，
        // 正是最需要它的时候，以前嵌在 sni.isNotEmpty() 里，那些场景恰好一条都不输出。
        val errs = synchronized(Stats.relayErrors) { Stats.relayErrors.toList() }
        sb.append("# relay_errors=").append(errs.size).append('\n')
        errs.forEach { e -> sb.append("#   ").append(e).append('\n') }
        sb.append("# sni_hits=").append(sni.size).append('\n')
        sni.take(200).forEach {
            sb.append("#   ").append(df.format(Date(it.time))).append(' ')
                .append(it.host)
                .append(if (it.ech) " [ech]" else "")
                .append('\n')
        }

        sb.append("time,host,result,protocol,cached\n")
        entries.forEach { e ->
            sb.append(df.format(Date(e.time))).append(',')
                .append(escape(e.host)).append(',')
                // 失败（SERVFAIL）不能写成 allowed：它和正常放行是两种结果
                .append(if (e.blocked) "blocked" else if (e.failed) "servfail" else "allowed").append(',')
                .append(if (e.tcp) "tcp" else "udp").append(',')
                .append(if (e.cached) "yes" else "no").append('\n')
        }
        return sb.toString()
    }

    private fun escape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
