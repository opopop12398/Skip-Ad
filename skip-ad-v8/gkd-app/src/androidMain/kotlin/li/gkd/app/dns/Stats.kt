package li.gkd.app.dns

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class LogEntry(
    val time: Long,
    val host: String,
    val blocked: Boolean,
    val tcp: Boolean = false,
    val cached: Boolean = false,
    /**
     * 这次查询没拿到可用应答（上游超时 / SERVFAIL / REFUSED / 熔断 / 队列满），
     * 回给客户端的是 SERVFAIL。与 [blocked] 互斥：失败既不是规则拦的，也不是放行。
     */
    val failed: Boolean = false,
    /**
     * 这次应答复用了一条已过 TTL 的缓存（上游失败时的过期兜底）。
     * 与 [cached] 互斥：兜底不算常规缓存命中，否则同一查询在两个计数里各算一次。
     */
    val stale: Boolean = false,
)

/** 增强模式下从 TLS 握手取到的域名。 */
data class SniEntry(
    val time: Long,
    val host: String,
    val ech: Boolean = false,
)

/** 运行期状态：进程内共享，UI 每秒拉一次即可。 */
object Stats {

    /** 日志在内存里最多留这么多条；页面按需分页展示，不再一刀切只看 100 条。 */
    const val MAX_LOG = 2000

    val total = AtomicLong(0)
    val blocked = AtomicLong(0)

    /**
     * 其中由「应答别名链」拦下的次数。
     *
     * 单列一个数是因为它和普通拦截的成因不同：普通拦截是用户查的域名本身在名单里，
     * 这一类是域名本身干净、只是 CNAME 挂到了广告联盟上。数字不动就说明这条链路
     * 没起作用（规则库没收录联盟域名，或者上游没把链放在 answer 段里）。
     */
    val cnameBlocked = AtomicLong(0)

    /**
     * 上游不通、改用过期缓存顶上的次数。
     *
     * 这个数字不是「故障数」而是「兜底次数」：它每涨一次，就意味着一次本来会变成
     * 「网页打不开」的查询被救回来了。持续快速增长说明上游确实不稳，该换上游了。
     */
    val staleServed = AtomicLong(0)
    /** 常规缓存命中（TTL 内）。过期兜底算在 [staleServed]，两边不重叠。 */
    val cached = AtomicLong(0)
    val failed = AtomicLong(0)

    /** tun 写出队列满时丢掉的包数（正常应为 0；持续涨说明写不出去/系统卡）。 */
    val txDrop = AtomicLong(0)

    /**
     * 搭车命中在途合并、因此没有再发一次上游的次数。
     * 诊断包用它把「同秒 55 条重复查询」拆成「真的问了上游几次」与「合并了几条」。
     */
    val merged = AtomicLong(0)

    /** 熔断器进入打开状态的次数（含探针失败后延长冷却、重新打开）。 */
    val breakerTrips = AtomicLong(0)

    /** 熔断期间被直接快速失败（没占转发线程、没打上游）的查询数。 */
    val breakerBlocked = AtomicLong(0)

    /**
     * 转发队列满、本地来不及处理而直接失败（回 SERVFAIL）的查询数。
     * 与 [failed] 不同：它属于本地过载，不是上游答不上来，诊断时要分开看。
     */
    val queueDrop = AtomicLong(0)

    /**
     * 上游转发失败的**尝试次数**（超时 / SERVFAIL / REFUSED / 熔断兜底），
     * 按合并组里的等待者逐个累加，服务层「连续 8 次失败重采上游」就是靠它。
     * 它不等于用户看到的失败次数（[failed]）—— 靠过期缓存兜底救回来的查询也会 +1。
     */
    val upstreamFails = AtomicLong(0)

    /**
     * 熔断冷却截止时间（单调时钟毫秒，与管线 nowMs 同源；0 = 没在熔断）。
     * 诊断包导出时按当时的单调时钟换算成 closed / open / half 三态。
     */
    @Volatile
    var breakerUntil: Long = 0L

    /**
     * 按应用排除：用户配置了几个、真正加进隧道几个（增强模式下不套用，恒为 0）。
     * 诊断包里两个数写在同一行，不一致就说明有包名失效/被模式覆盖了。
     */
    @Volatile
    var bypassConfigured: Int = 0

    @Volatile
    var bypassApplied: Int = 0

    /**
     * 这次建隧道成功接管了几个公共解析器（[DnsTakeover.V4] 的 /32 路由条数）。
     * 增强模式下为 0：0.0.0.0/0 本来就全量覆盖，不需要再逐条加。
     * 诊断包里这个数和 [DnsTakeover.V4] 的条数对不上，说明有路由没加进去。
     */
    @Volatile
    var takeoverRoutes: Int = 0

    /**
     * 接管策略（[DnsTakeover.mode] 的返回值：off / normal / enhance）。
     * 诊断包里和路由条数写在同一行 —— 只有路由数没有模式时，「关了开关」「增强模式」
     * 「路由全失败」三种情况都显示 0/9，看不出是哪一种。
     */
    @Volatile
    var takeoverMode: String = "off"

    /**
     * 被接管地址上非 53 端口的回绝计数：TCP 回了几条 RST、UDP 回了几条 ICMP 不可达。
     *
     * 排查「某个 App 升级后上不了网 / 一直转圈」时先看这两个数：大于 0
     * 就说明它的连接确实落在了公共解析器地址的非 53 端口上、被我们回绝了 ——
     * 这时去设置页关掉「接管国内公共解析器」即可验证。
     */
    val takeoverRst = AtomicLong(0)
    val takeoverIcmp = AtomicLong(0)

    /**
     * 接管地址上回出去的 ICMP echo reply 条数（`ping 223.5.5.5` 由本机代答）。
     *
     * 和 [takeoverIcmp] 分开：那个是「端口不可达」的差错报文，这个是「回显应答」。
     * 排查「ping 这些地址通不通」时看这个数：0 说明 echo 根本没进 tun 或被限速/丢掉了，
     * 大于 0 才说明回包发出去了。
     */
    val takeoverEcho = AtomicLong(0)

    /** 增强模式下的 TCP 建连结果，用来区分「连不上」和「连上但数据不对」。 */
    val tcpOk = AtomicLong(0)
    val tcpFail = AtomicLong(0)

    /** 转发失败的细分原因，诊断包里逐条输出。 */
    val relayErrors = ArrayDeque<String>()

    /** SNI 层命中的拦截记录：域名 → 次数。同一域名被反复重试只累加计数，不会刷爆队列。 */
    val sniBlocked = LinkedHashMap<String, Int>()

    /** 拦截总次数（含重复重试），域名去重后的条数看 sniBlocked.size。 */
    @Volatile
    var sniBlockedTotal: Int = 0
        private set

    /**
     * 是否记录查询明细（域名级日志）。
     * 关闭后计数照走（总查询 / 拦截 / 拦截率 / 缓存命中都还在），只是不再往内存里存域名，
     * 诊断导出的明细段也会是空的。由 Prefs.logEnabled 在进程启动时同步过来。
     */
    @Volatile
    var logEnabled: Boolean = true

    @Volatile
    var running: Boolean = false

    /** tun 是否真的建立成功。UI 用它区分「开关开着但 VPN 没起来」。 */
    @Volatile
    var vpnUp: Boolean = false

    /**
     * tun 累计收到的 IP 报文数，含非 DNS。
     *
     * 和 [total]（DNS 查询数）分开看才有诊断价值：系统还没把 DNS 切过来时，tun 是一条报文
     * 都收不到的；切过来了但对方不是 53 端口的，[tunRx] 会涨而 [total] 不动。
     * 这两个数字的组合能区分「没接管」和「接管了但没人问」。
     */
    val tunRx = AtomicLong(0)

    /**
     * 启动自检的结论，空串表示还没跑完。
     *
     * 判定只看两件事：探针包有没有从 tun 原路回来、这段时间 tun 有没有收到报文。
     * 它证明的是「本机这一侧的链路通不通」；系统有没有把 DNS 指过来是另一回事，
     * 那个由界面实时比对默认网络的 DNS 地址（见 systemDnsPointsToUs）。
     */
    @Volatile
    var selftest: String = ""

    /** 自检是否判定 tun 这一侧可用。UI 用它决定要不要把话说重一点。 */
    @Volatile
    var selftestOk: Boolean = false

    @Volatile
    var selftestAt: Long = 0L

    /**
     * 本次连接是不是「增强模式」：只把目标应用放进 tun，不走全局 DNS。
     *
     * 界面要用它区分提示语：增强模式下查询为 0 只说明那个应用还没发起新解析，
     * 不能按「系统没把 DNS 指过来」去提醒，那条判断在增强模式下本来就不成立。
     */
    @Volatile
    var enhanceMode: Boolean = false

    @Volatile
    var startedAt: Long = 0L

    @Volatile
    var listenText: String = "10.111.0.1:53"

    @Volatile
    var upstreamText: String = "未获取"

    /** 当前默认网络类型：WLAN / 蜂窝 / WLAN+蜂窝 */
    @Volatile
    var networkText: String = "—"

    @Volatile
    var lastError: String = ""

    /**
     * 最近一次 VPN 被系统撤销时的「现场」：AppOp 授权状态、always-on 包名、是否有别的 VPN，
     * 以及自动重连走到哪一步 / 被哪道门挡住。
     *
     * 光看通知只够知道「没连回去」，看不出是授权被撤、还是系统里把始终开启的 VPN 设成了别家。
     * 这条会原样进诊断导出的 `# vpn_revoke=`，复现一次就能定因。
     */
    @Volatile
    var revokeDiag: String = ""

    /**
     * 非致命的提示（例如增强模式找不到目标应用、已按普通模式启动）。
     *
     * 和 [lastError] 分开：那个只在「没跑起来」时才该显示，被这里覆盖掉的话
     * 用户会看到「防护运行中」旁边挂着一句本该提示的警告却永远看不到。
     */
    @Volatile
    var notice: String = ""

    /** 当前生效规则条数，由服务重建引擎后写入 */
    @Volatile
    var rules: Int = 0

    /** SNI 层生效规则条数（内置 sni 段比 DNS 层多一批 SDK 整域） */
    @Volatile
    var sniRules: Int = 0

    /**
     * 每条规则来源的拦截命中次数：key 是订阅 id、[RuleEngine.TAG_CUSTOM] 或 [RuleEngine.TAG_BUILTIN]。
     *
     * 结构上只是一个 Hash 表 + 每个来源一个计数器，命中时做一次查表加一次自增，
     * 跟已有的 total/blocked 自增在同一个代码路径里，不新增线程、定时器或磁盘写入。
     */
    private val ruleHits = ConcurrentHashMap<String, AtomicInteger>()

    val recent = ConcurrentLinkedDeque<LogEntry>()

    /** 增强模式采集到的 SNI，最多 1500 条，诊断导出时单独成段。 */
    val sniHits = ConcurrentLinkedDeque<SniEntry>()

    /**
     * 两个队列的长度计数器。
     *
     * [ConcurrentLinkedDeque.size] 是一次完整遍历（JDK 明确说不是常数时间），队列攒到
     * 2000 条以后每来一个查询都要走 2000 个节点——比规则判定的 1.4µs 还贵好几倍。
     * 这里自己数，只在超上限时进一次锁批量砍。
     */
    private val recentCount = AtomicInteger(0)
    private val sniCount = AtomicInteger(0)
    private val trimLock = Any()

    private const val MAX_SNI = 1500
    private const val MAX_BLOCK_HOSTS = 60

    /**
     * 时间格式器。`SimpleDateFormat` 不是线程安全的：以前是共享单例，虽然只有 UI 在调，
     * 但任何一处将来从后台线程调一次就会串数据。改成每线程一份。
     */
    private val timeFmt =
        ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    /**
     * 清空查询明细。
     *
     * 必须和计数器一起清：外部（设置页关日志、日志页清空）如果只 clear 队列，
     * [recentCount] 还停在两千上，下一次 add 立刻触发一次 `trim`，
     * 对着一个空队列一路 poll 到底再把自己置零。不致命，但白白做一次两万次循环。
     */
    fun clearLog() {
        synchronized(trimLock) {
            recent.clear()
            recentCount.set(0)
        }
    }

    fun reset() {
        total.set(0)
        blocked.set(0)
        cached.set(0)
        failed.set(0)
        tcpOk.set(0)
        tcpFail.set(0)
        tunRx.set(0)
        selftest = ""
        selftestOk = false
        selftestAt = 0L
        enhanceMode = false
        synchronized(relayErrors) { relayErrors.clear() }
        synchronized(sniBlocked) { sniBlocked.clear() }
        sniBlockedTotal = 0
        startedAt = 0L
        ruleHits.clear()
        clearLog()
        sniHits.clear()
        sniCount.set(0)
        // 这两个也归零。它们不参与「拦截率」之类的比值，但都是「本次运行有没有起作用」
        // 的判据：不归零的话，清完统计还挂着一串旧数字，看起来像统计没生效。
        cnameBlocked.set(0)
        staleServed.set(0)
        txDrop.set(0)
        merged.set(0)
        breakerTrips.set(0)
        breakerBlocked.set(0)
        queueDrop.set(0)
        upstreamFails.set(0)
        breakerUntil = 0L
        bypassConfigured = 0
        bypassApplied = 0
        takeoverRoutes = 0
        takeoverMode = "off"
        takeoverRst.set(0)
        takeoverIcmp.set(0)
        takeoverEcho.set(0)
        lastError = ""
        notice = ""
    }

    fun onTcpConnect(ok: Boolean) {
        if (ok) tcpOk.incrementAndGet() else tcpFail.incrementAndGet()
    }

    fun onRelayError(target: String, reason: String) {
        synchronized(relayErrors) {
            if (relayErrors.size >= 40) relayErrors.removeFirst()
            relayErrors.addLast("$target $reason")
        }
    }

    fun onSniBlock(host: String) {
        synchronized(sniBlocked) {
            sniBlockedTotal++
            if (!sniBlocked.containsKey(host) && sniBlocked.size >= MAX_BLOCK_HOSTS) {
                val itr = sniBlocked.keys.iterator()
                if (itr.hasNext()) {
                    itr.next()
                    itr.remove()
                }
            }
            sniBlocked[host] = (sniBlocked[host] ?: 0) + 1
        }
    }

    fun sniBlockedSnapshot(): List<Pair<String, Int>> =
        synchronized(sniBlocked) { sniBlocked.entries.map { it.key to it.value } }

    /** SNI 命中域名按次数聚合，避免单个域名刷满队列后看不到别的。 */
    fun sniTop(limit: Int = 40): List<Pair<String, Int>> {
        val m = HashMap<String, Int>()
        for (e in sniHits) m[e.host] = (m[e.host] ?: 0) + 1
        return m.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    fun onSni(host: String, ech: Boolean = false) {
        sniHits.addFirst(SniEntry(System.currentTimeMillis(), host, ech))
        if (sniCount.incrementAndGet() > MAX_SNI) trim(sniHits, sniCount, MAX_SNI)
    }

    /**
     * 一次性砍到上限的 7/8。
     *
     * 加锁是为了防止几个线程各砍一轮把队列砍穿；进锁后按计数器砍到 target 就退出，
     * 所以真正的遍历只在每 1/8 个容量填满时发生一次，而不是每次插入。
     */
    private fun <T> trim(q: ConcurrentLinkedDeque<T>, counter: AtomicInteger, max: Int) {
        synchronized(trimLock) {
            val target = max * 7 / 8
            while (counter.get() > target) {
                if (q.pollLast() == null) {
                    counter.set(0)
                    return
                }
                counter.decrementAndGet()
            }
        }
    }

    fun sniSnapshot(): List<SniEntry> = sniHits.toList()

    /** SNI 明细条数。用计数器读，别对 [sniHits] 取 size——那是 O(n) 遍历。 */
    val sniLogSize: Int get() = sniCount.get()

    /** 某条规则命中一次拦截。 */
    fun onRuleHit(tag: String) {
        ruleHits.computeIfAbsent(tag) { AtomicInteger() }.incrementAndGet()
    }

    /** 各规则来源的命中次数快照，key 与 [onRuleHit] 的参数一致。 */
    fun ruleHitCounts(): Map<String, Int> = ruleHits.mapValues { it.value.get() }

    /**
     * 单条规则的命中次数。
     *
     * 概览页只需要自己那几行的数字，用 [ruleHitCounts] 会每秒复制一整张表；
     * 这里直接查一次 Hash 表，不分配。
     */
    fun hitCount(tag: String): Int = ruleHits[tag]?.get() ?: 0

    /**
     * 记一次查询。[failed] 表示没拿到可用应答（回的是 SERVFAIL），与 [isBlocked] 互斥；
     * 明细里它标成「失败」、CSV 写 servfail，不再混进「放行」。
     */
    fun onQuery(
        host: String,
        isBlocked: Boolean,
        tcp: Boolean = false,
        fromCache: Boolean = false,
        rule: String? = null,
        failed: Boolean = false,
        stale: Boolean = false
    ) {
        // 启动自检的探针包走的是同一条真实链路，但它不是用户的查询：
        // 计入总数会让「查询 N 条」在刚开机时凭空多一条，日志里也会冒出一个陌生域名。
        if (host.endsWith(DnsPackets.SELFTEST_SUFFIX)) return
        total.incrementAndGet()
        // failed 只在这里按「用户真的拿到 SERVFAIL 的查询」计一次：
        // 以前它挂在 onForwardFailed 上（按合并组的等待者逐个 +1，靠 stale 兜底救回来的
        // 也照样 +1），概览页和诊断包的 failed 因此比用户实际遇到的失败偏大。
        // 上游尝试失败的次数改由 upstreamFails 单独记。
        if (failed) this.failed.incrementAndGet()
        if (isBlocked) {
            blocked.incrementAndGet()
            // rule 为 null 表示这次拦截不来自规则（例如缓存/上游错误），不归属到任何一层
            if (rule != null) onRuleHit(rule)
        }
        // 按日历史的累计不受 Stats.reset 影响，也不吃 logEnabled：关掉明细日志的用户
        // 同样能看到「昨天拦了多少」的趋势
        DailyStats.onQuery(isBlocked, failed)
        // 计数与明细解耦：关掉日志只砍掉明细，统计数字照样准
        if (!logEnabled) return
        recent.addFirst(
            LogEntry(System.currentTimeMillis(), host, isBlocked, tcp, fromCache, failed, stale)
        )
        if (recentCount.incrementAndGet() > MAX_LOG) trim(recent, recentCount, MAX_LOG)
    }

    fun snapshot(): List<LogEntry> = recent.toList()

    /**
     * 日志页专用：只取「最近的 [limit] 条」，同时数出筛选后的总条数。
     *
     * [snapshot] 会把整个队列（最多 2000 条）复制成 List 再交给界面 filter/take，
     * 界面按秒刷新，等于每秒复制 2000 个引用、再各扫一遍。这里一趟遍历：只装前 limit 条，
     * 命中与否顺便计数，分配量从 O(队列) 降到 O(limit)。
     *
     * @param blockedOnly null=不过滤，true=只看拦截，false=只看放行
     */
    fun slice(limit: Int, blockedOnly: Boolean? = null): LogSlice {
        if (limit <= 0) return LogSlice(emptyList(), 0)
        var total = 0
        val out = ArrayList<LogEntry>(limit.coerceAtMost(256))
        for (e in recent) {
            // blockedOnly=false 是「只看放行」：失败（SERVFAIL）既不是拦截也不是放行，必须排除，
            // 否则「放行」筛选里混着上游超时的记录，正是这次要拆开的两种结果
            if (blockedOnly != null) {
                if (blockedOnly) {
                    if (!e.blocked) continue
                } else if (e.blocked || e.failed) {
                    continue
                }
            }
            total++
            if (out.size < limit) out.add(e)
        }
        return LogSlice(out, total)
    }

    /** 日志明细条数。用计数器读，别对 [recent] 取 size——那是 O(n) 遍历。 */
    val logSize: Int get() = recentCount.get()

    /** [slice] 的结果：前 N 条 + 筛选后的总数。 */
    class LogSlice(val items: List<LogEntry>, val total: Int)

    fun formatTime(t: Long): String = timeFmt.get()!!.format(Date(t))

    /**
     * 概览页指标格用的紧凑写法（"1时23分"）。
     *
     * 那一格三列并排，宽度只有一百来 dp，[uptimeText] 的 "1 小时 23 分" 会换行，
     * 同一行三个格子高度就对不齐了。诊断导出仍用 [uptimeText]，保持可读。
     */
    fun uptimeShort(): String {
        if (!running || startedAt == 0L) return "—"
        val sec = (System.currentTimeMillis() - startedAt) / 1000
        return when {
            sec < 60 -> "${sec}秒"
            sec < 3600 -> "${sec / 60}分"
            else -> "${sec / 3600}时${sec % 3600 / 60}分"
        }
    }

    fun uptimeText(): String {
        if (!running || startedAt == 0L) return "—"
        val sec = (System.currentTimeMillis() - startedAt) / 1000
        return when {
            sec < 60 -> "${sec} 秒"
            sec < 3600 -> "${sec / 60} 分钟"
            else -> "${sec / 3600} 小时 ${sec % 3600 / 60} 分"
        }
    }

    fun blockRateText(): String {
        val t = total.get()
        if (t <= 0) return "—"
        return String.format(Locale.US, "%.1f%%", blocked.get() * 100.0 / t)
    }
}
