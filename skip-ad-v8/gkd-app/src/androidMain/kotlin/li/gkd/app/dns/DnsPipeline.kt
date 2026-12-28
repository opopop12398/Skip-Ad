package li.gkd.app.dns

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 纯逻辑的 DNS 处理管线（不碰 Android API，方便单测）：
 * 核心是消息级的 onDnsMessage，UDP 与 TCP 共用同一套规则、缓存和统计。
 * UDP 入口负责解 IPv4/UDP 包并把应答封回去；TCP 由 TcpDnsProxy 负责封装。
 */
class DnsPipeline(
    private val engine: RuleEngine,
    private val forward: (ByteArray, Boolean) -> ByteArray?,
    private val blockMode: () -> String,
    private val cacheEnabled: () -> Boolean,
    /**
     * host, 是否拦截, TCP, 命中缓存, 命中的规则来源（null = 不是规则拦的）,
     * 是否失败（上游超时 / SERVFAIL / REFUSED / 熔断 / 队列满，回给客户端的是 SERVFAIL）,
     * 是否过期兜底（stale：缓存已过 TTL、被拿来顶替失败的上游）。
     * 失败与拦截互斥：它既不是规则拦的，也不能当成「放行」记进日志。
     * stale 与「命中缓存」互斥：兜底不算常规缓存命中，两个计数不能相加重叠。
     */
    private val onQuery: (String, Boolean, Boolean, Boolean, String?, Boolean, Boolean) -> Unit,
    private val onCached: () -> Unit,
    /**
     * 诊断计数：搭车命中在途合并、本次没有再去上游的次数。
     *
     * 只做回调、不直接写 Stats：管线保持纯逻辑（单测里多个实例并发互不干扰）。
     */
    private val onMerged: () -> Unit = {},
    /**
     * 熔断状态变化：打开或延长冷却时给新的冷却截止时间（epoch ms），复位时给 0。
     * 只在状态切换的那一下回调，不在每条查询上写。
     */
    private val onBreaker: (Long) -> Unit = {},
    /** 熔断期间被直接快速失败（没进转发线程、没打上游）的查询数。 */
    private val onBreakerBlocked: () -> Unit = {},
    /** 真的问上游失败（超时 / SERVFAIL / REFUSED / 熔断兜底）：喂服务层的自愈计数。 */
    private val onForwardFailed: () -> Unit,
    /**
     * 本地过载挡下的查询（转发队列满）：不是上游答不上来，不能算进上游失败，
     * 否则打开一个并发域名多的页面就能把「连续 8 次失败 → 重采上游 + 清缓存」触发一遍。
     */
    private val onQueueDrop: () -> Unit = {},
    private val deliver: (ByteArray) -> Unit,
    /**
     * SNI 层广告规则是否也用在 DNS 层。返回非 null（命中的规则来源）时直接本地回 NXDOMAIN，
     * 客户端拿不到 IP 就不会建连，省掉「拦了 TCP 又被疯狂重连」的开销。
     */
    private val sniBlocks: (String) -> String? = { null },
    /**
     * 应答里的别名链（CNAME / DNAME / SVCB / HTTPS 的 target）是否命中规则。返回命中的规则来源。
     *
     * 与 [engine] 判的是两个不同的东西：engine 判「用户查的这个域名」，
     * 这里判「上游告诉我们这个域名最终指向谁」。只判前者的话，
     * `track.app.com CNAME cdn.adnet.net` 这种挂法永远命中不了收录 `cdn.adnet.net`
     * 的规则 —— 而这正是广告平台最常用的接法。
     *
     * 不把 QNAME 传出去：白名单短路在 [chainLayer] 里就做完了，外面拿不到也用不上。
     */
    private val chainBlocks: (List<String>) -> String? = { null },
    /**
     * 缓存 TTL 的下限（秒）。0 = 完全尊重上游。
     *
     * 只在「上行 TTL 比它小」时起作用；比它大的照原样存。做成 lambda 是因为
     * [cacheTtlSeconds] 必须保持静态（单测直接调它），而偏好是实例级的。
     */
    private val minTtl: () -> Int = { 30 },
    /** 上游失败时是否允许拿过期不久的缓存顶上。见 [Entry.staleUntil]。 */
    private val staleFallback: () -> Boolean = { true },
    /** 兜底被用上时回调一次，[Stats.staleServed] 靠它计数。 */
    private val onStale: () -> Unit = {},
    /**
     * 过期之后还能当兜底值用的窗口，默认 [STALE_MS]。
     *
     * 做成参数只为让单测能把它压到几百毫秒去验边界；运行期不该改它。
     */
    private val staleMs: Long = STALE_MS,
    /**
     * 单调时钟（毫秒）。熔断截止时间与缓存过期都用它 —— 墙钟校时/手动改时间会让
     * 「now < breakerUntil」在时钟回拨后长期成立，熔断被钉死、缓存也乱套。
     * 运行期由服务注入 `SystemClock.elapsedRealtime()`；单测注入假时钟来快进。
     */
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    /** 转发队列容量。默认 [FORWARD_QUEUE]，单测会压小它来触发「队列满」。 */
    private val forwardQueue: Int = FORWARD_QUEUE
) {

    companion object {
        /** 缓存条目上限。一条约 150 字节，8000 条约 1.2MB。 */
        private const val MAX_CACHE = 8000

        /**
         * 缓存正文的字节预算。
         *
         * 只按条数限是不够的：走 TCP 问来的 DNSSEC / 大 TXT 应答一条能到 4KB，
         * 8000 条按最坏情况就是 32MB，低内存机型上够呛。按字节再兜一道，
         * 正常（150 字节左右）的条目一条都不会因此被提前淘汰。
         */
        private const val MAX_CACHE_BYTES = 4 * 1024 * 1024

        /**
         * 转发线程数。
         *
         * 一条查询在转发期间是纯阻塞的（等上游回包，单次上限 4 秒），所以这个数字就是
         * 「同时能有几条查询在等上游」。原来是 4：打开一个网页并发查十来个域名时要分
         * 三四轮，只要其中一个域名上游不回包，它一个人就能占掉 1/4 的通道四秒，
         * 后面排队的查询（包括上游明明很快的那些）全部跟着等 —— 用户看到的就是
         * 「网页要转好几秒才出来」。DNS 转发是轻量 IO，12 个线程的代价远小于这个。
         */
        private const val FORWARD_THREADS = 12

        /**
         * 转发队列上限。
         *
         * 原来是 `Executors.newFixedThreadPool` —— 它内部是一个**无界** LinkedBlockingQueue。
         * 12 条线程全被慢上游（单次最多 4 秒）占满之后，新查询只会在队列里无限堆积：
         * 客户端 5 秒超时后重传又添一条，队列越排越长，延迟从「等一次超时」变成
         * 「排几秒甚至几十秒」，内存也跟着涨。
         * 给队列封顶后，满了就走「立刻回 SERVFAIL / 有旧值回旧值」的快速失败路径，
         * 不再把延迟和线程一起拖死。
         */
        private const val FORWARD_QUEUE = 256

        /**
         * 熔断：连续失败多少次后不再把查询送进转发线程。
         *
         * 取 4 比自愈阈值（服务层 8 次）小，是为了在「上游整体挂了」的头几秒就止血：
         * 每次失败要占一条线程 4 秒，不熔断的话队列很快被打满。熔断期间仍然每条查询
         * 都调 [onForwardFailed]，服务层的失败计数照常上涨，攒够 8 次照样触发重采上游。
         */
        private const val BREAKER_FAILS = 4

        /** 熔断冷却时间；半开探针再失败时翻倍，直到 [BREAKER_MAX_COOLDOWN_MS]。 */
        private const val BREAKER_COOLDOWN_MS = 2_000L

        private const val BREAKER_MAX_COOLDOWN_MS = 10_000L

        /** 一个探针最多占用多久（要盖过 UDP 4 秒 / TCP 6 秒的转发超时）。 */
        private const val PROBE_WINDOW_MS = 7_000L

        /** 熔断状态机的三个取值，见 [DnsPipeline.breakerState]。 */
        private const val BREAKER_PASS = 0
        private const val BREAKER_PROBE = 1
        private const val BREAKER_BLOCK = 2

        /** NXDOMAIN 的负缓存时长。域名可能是刚注册的，不能像正常结果那样存一小时。 */
        private const val NEG_TTL_S = 60

        /**
         * 过期之后还能当兜底值用的窗口。
         *
         * 15 秒是刻意选的短值，不是「越大越好」：上游把域名切到新 IP 之后，还继续发旧
         * 地址的表现是「连上了但一直转圈」，比直接 SERVFAIL 更难被用户归因。
         * 这个窗口只覆盖「上游抖一下 / 刚断几秒」这种瞬时故障，不负责长时间断网 ——
         * 那种情况下旧 IP 大概率真的已经失效了。
         */
        private const val STALE_MS = 15_000L

        /**
         * 兜底回放时给客户端报的 TTL（秒）。
         *
         * 不能给 0。TTL=0 是「这条别存」的意思，后果不是「更安全」，而是同一个域名在
         * 兜底窗口里的**每一次**查询都要重新进管线、再等一次 4 秒的上游超时
         * （[FORWARD_THREADS] 只有 12 条，一个网页几十个域名几秒就把它排满），
         * 用户看到的是十几秒白屏 —— 本来是想「别发旧地址」，结果变成「干脆打不开」。
         *
         * 30 秒是 RFC 8767 §4 给的过期应答建议值：客户端自己顶住这半分钟，
         * 我们说「这条已经过期，最多再信 30 秒」，两边都不越界；同时 30 秒也足够短，
         * 上游把域名切到新 IP 之后最多半分钟就会重新问一次。
         */
        internal const val STALE_TTL_S = 30L


        /**
         * 这条应答该缓存多少秒，0 表示不缓存。
         *
         * 以前这里只有 `minTtl(resp).coerceIn(30, 3600)`，完全不看应答是成功还是失败：
         *  - 上游偶发 SERVFAIL / REFUSED，会被当成有效结果钉住 300 秒。那五分钟里同一个
         *    域名谁来问都直接吃缓存，网页就是打不开，还会「过一阵自己好」；
         *  - 上游回的 TC=1 只是「请改用 TCP 重问」，存下来之后所有客户端都只拿到这句话。
         * 两种都是「存一次坏一片」，所以失败一律不进缓存。
         */
        internal fun cacheTtlSeconds(resp: ByteArray, minTtl: Int = 30): Int {
            if (resp.size < 12) return 0
            val flags = ((resp[2].toInt() and 0xFF) shl 8) or (resp[3].toInt() and 0xFF)
            if (flags and 0x0200 != 0) return 0 // TC=1：不是完整结果
            val rcode = flags and 0x0F
            return when (rcode) {
                0 -> {
                    val an = ((resp[6].toInt() and 0xFF) shl 8) or (resp[7].toInt() and 0xFF)
                    if (an > 0) {
                        DnsPackets.minTtl(resp).coerceIn(minTtl.coerceIn(0, 3600), 3600)
                    } else {
                        // NODATA：上游确实说「这条没有」，该存多久看 SOA（RFC 2308），
                        // 以前走 minTtl 的空答案兜底 300 秒，等于替上游存五分钟
                        val neg = DnsPackets.soaNegativeTtl(resp)
                        // neg=0 是上游明确说「别缓存」，只有拿不到 SOA（-1）才用保守兜底
                        if (neg >= 0) neg else NEG_TTL_S
                    }
                }
                3 -> {
                    // NXDOMAIN：优先按 SOA 的 min(TTL, MINIMUM)；0 表示上游明确说别缓存
                    val neg = DnsPackets.soaNegativeTtl(resp)
                    if (neg >= 0) neg else NEG_TTL_S
                }
                else -> 0 // SERVFAIL / REFUSED / NOTIMP …
            }
        }
    }

    /** born 只用于缓存超限时按写入时间淘汰，别像原来那样一把清空。 */
    private data class Entry(val payload: ByteArray, val expires: Long, val born: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    /** 缓存正文的总字节数，和 [cache] 同步增减（[putCache] / [drop] 是仅有的两个入口）。 */
    private val cacheBytes = AtomicLong(0L)

    private val pool: ThreadPoolExecutor = ThreadPoolExecutor(
        FORWARD_THREADS,
        FORWARD_THREADS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(forwardQueue),
        ThreadFactory { r -> Thread(r, "dns-forward").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    ).apply { allowCoreThreadTimeOut(true) }

    /** 一条在路上的查询：自己的原始查询报文与回包出口。 */
    private class Pending(
        val cacheKey: String,
        val query: ByteArray,
        val q: DnsPackets.Query,
        val qtype: Int,
        val viaTcp: Boolean,
        val stale: Entry?,
        val respond: (ByteArray) -> Unit
    )

    /** 一组等待同一上游应答的查询（同 name+qtype+qclass+DO+EDNS+协议）。 */
    private class Flight {
        val waiters = ArrayList<Pending>(2)
        var done = false
    }

    private val flights = HashMap<String, Flight>()
    private val flightLock = Any()

    // ---- 熔断状态 ----
    private val consecutiveFails = AtomicInteger(0)

    @Volatile
    private var breakerUntil = 0L

    @Volatile
    private var breakerCooldownMs = BREAKER_COOLDOWN_MS

    /** 半开状态下的探针闸门：到点之前其余查询继续走快速失败。 */
    private val probeGate = AtomicLong(0L)

    /**
     * 只清缓存，**不动熔断状态**。
     *
     * 以前这里顺带 resetBreaker()，结果自愈链路（连续 8 次失败 → refreshUpstreams(force)）
     * 每次清缓存都把熔断一起复位：断网时「4 次失败开熔断 → 4 条快失败 → 自愈清缓存并
     * 复位熔断 → 再 4 次真失败」来回抖，过期缓存（stale 兜底）反而被自己清掉，用户
     * 直接吃 SERVFAIL。换网/换上游确实要复位熔断，由调用方显式调 [resetBreakerState]。
     */
    fun clearCache() {
        cache.clear()
        cacheBytes.set(0L)
    }

    /**
     * 复位熔断状态（换网、换上游、关闭隧道时调用）。
     * 上一张网对上游健康状况的判断不该带到新网络里。
     */
    fun resetBreakerState() {
        resetBreaker()
    }

    /** 单测用：当前缓存占了多大内存。 */
    internal fun cacheByteSize(): Long = cacheBytes.get()

    /**
     * 当前的拦截应答形态。
     *
     * `blockMode` 是个 lambda，每次读一遍偏好；这里只多一次字符串比较。
     * SharedPreferences 返回的是它内部缓存的那个 String 实例，引用相等时 `equals` 直接
     * 返回，热路径上没有额外分配。
     */
    private fun mode(): DnsPackets.BlockMode = DnsPackets.BlockMode.of(blockMode())

    /**
     * 把缓存里的整包应答加工成可以直接发给这次查询的样子。
     *
     * 三处必须让位给「这一次的查询」：UDP 装不下时改回 TC=1（让它像上游真回了截断
     * 一样立刻改走 TCP），ID 必须换成这次的，以及 RR 的 TTL 必须收到 [ttlCapSeconds]
     * —— 客户端按 TTL 决定自己缓存多久，原样发原值等于让一条快过期甚至已经过期的
     * 结果在客户端再活一整轮。两个调用方给的上限不同：缓存命中给「实际还剩多少秒」，
     * 兜底给 [STALE_TTL_S]（见那里的注释，不是 0）。
     */
    private fun replay(
        query: ByteArray,
        q: DnsPackets.Query,
        e: Entry,
        viaTcp: Boolean,
        ttlCapSeconds: Long
    ): ByteArray =
        if (!viaTcp && e.payload.size > DnsPackets.MAX_UDP_DNS) {
            DnsPackets.buildTruncated(query, 0, q.questionEnd, q.hasOpt)
        } else {
            DnsPackets.clampAnswerTtl(
                DnsPackets.adoptId(e.payload, query, 0, q.questionEnd),
                ttlCapSeconds
            )
        }

    /**
     * 上游不通时，用一条刚过期的缓存应答顶上。
     *
     * 回放之前仍然过一遍别名链：规则可能在 TTL 走完之后才被订阅更新进来，
     * 不判的话「刚加了规则、上游正好抖一下」这个组合会让广告从兜底路径溜过去。
     * 这一步成本是一条应答的 answer 段扫描（微秒级），换来的是两条路径行为一致。
     */
    private fun serveStale(
        query: ByteArray,
        q: DnsPackets.Query,
        qtype: Int,
        e: Entry,
        viaTcp: Boolean,
        respond: (ByteArray) -> Unit
    ) {
        val chain = chainLayer(q.name, e.payload)
        if (chain != null) {
            onCached()
            onQuery(q.name, true, viaTcp, true, chain, false, false)
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            return
        }
        // 上限是 [STALE_TTL_S] 而不是 0：见那个常量的注释，给 0 会把「兜底」变成
        // 「每条查询都重等一次上游超时」。clampAnswerTtl 只降不升，所以上游原本
        // 就更短的 TTL（比如 5 秒）会原样留着 —— 它本来就比 30 小，不需要往上抬。
        //
        // 顺序很重要：统计必须在 respond 之前落定。respond 可能同步唤醒等待方
        // （单测里就是 countDown），先发应答再计数的话，对方醒来读到的 stale/cached
        // 还是旧值 —— PipelineObservabilityTest 的 stale 用例曾因此偶发失败。
        // 口径：stale 只计 stale，不再加 onCached —— 同一次兜底在两个计数器里各加一次，
        // 概览页「缓存命中」和「兜底」相加就重复了。日志用独立的 stale 标记区分「过期兜底」。
        onStale()
        onQuery(q.name, false, viaTcp, false, null, false, true)
        respond(replay(query, q, e, viaTcp, STALE_TTL_S))
    }

    /**
     * 应答的别名链里有没有命中规则的。
     *
     * 每一条走完上游的应答都会到这里，成本必须算清楚：`chainTargets` 只扫 answer 段，
     * 一条普通应答（1 个 CNAME + 2 个 A）解析不到 1µs；没有别名的应答在读到第一条
     * A 记录时就返回空表，一次多余的字符串分配都不会有。
     * 代价比「多问一次上游」低两个数量级，所以不加开关也不做采样。
     */
    private fun chainLayer(qname: String, resp: ByteArray): String? {
        val targets = DnsPackets.chainTargets(resp)
        if (targets.isEmpty()) return null
        // 用户显式放行过这个域名 —— 它指向哪里都不该被别名链规则带走。
        //
        // 缺这一句，白名单在别名链场景下是**完全失效**的：用户遇到误伤时加
        // `@@||img.shop.com^`，可 QNAME 本来就没命中任何拦截规则（白名单不参与），
        // 而链上判的是 `img.alicdn.com`，白名单里没有它 → 照样拦。
        // 用户唯一能自救的办法是把 CDN 域名也加进白名单，那等于整片放开。
        //
        // 用 isAllowed 而不是 `engine.check(qname) == null`：后者对「干净域名」也
        // 返回 null，拿它当放行依据等于把链复检整个关掉。
        //
        // 放在这里而不是服务层，是为了让它落在纯逻辑代码里 —— 服务层那些类依赖
        // android.jar，单测跑不起来，这种「一句话决定拦不拦」的分支必须能被钉住。
        if (engine.isAllowed(qname)) return null
        return chainBlocks(targets)
    }

    /**
     * 缓存里的应答能不能直接重放给这次查询。
     *
     * 应答是整包存的，里面带着「第一次问它的那个客户端」声明的 EDNS(OPT) 记录。
     * 按 RFC 6891，只有查询带了 OPT 才该在应答里回 OPT；这次查询没带、缓存里却有时，
     * 严格的解析器会把整条应答判为不合法。与其猜客户端宽不宽容，不如当未命中重问一次 ——
     * 代价只是一次上游查询，而不是「某几个域名在特定 App 里解析失败」。
     */
    private fun cacheReplayable(payload: ByteArray, queryHasOpt: Boolean): Boolean {
        if (payload.size < 12) return false
        val ar = ((payload[10].toInt() and 0xFF) shl 8) or (payload[11].toInt() and 0xFF)
        if (ar == 0) return true
        return queryHasOpt
    }

    /**
     * 缓存超限时腾地方。
     *
     * 原来的做法是 `if (size > 6000) clear()` —— 攒满就全丢，下一次同样一批域名
     * 全部要重新问上游，等于把命中率周期性地打回 0，那一波查询还会连着唤醒射频。
     * 现在先清已过期的，还不够就淘汰最早写入的那部分，命中的留着。
     *
     * 两个上限同时生效：条数（[MAX_CACHE]）和字节（[MAX_CACHE_BYTES]）。后者是后加的，
     * 因为单条大小差很多（普通 A 记录一百多字节，走 TCP 的 DNSSEC 能到 3~4KB）。
     */
    private fun trimCache(now: Long) {
        if (cache.size <= MAX_CACHE && cacheBytes.get() <= MAX_CACHE_BYTES) return
        // 用「过期 + 兜底窗口」而不是 expires：过期但还能兜底的条目要先留着，
        // 否则「上游刚抖一下就正好撞上缓存满了」这个组合下，兜底永远拿不到东西。
        cache.entries.forEach { if (it.value.expires + staleMs <= now) drop(it.key, it.value) }
        if (cache.size <= MAX_CACHE && cacheBytes.get() <= MAX_CACHE_BYTES) return
        val targetCount = MAX_CACHE * 3 / 4
        val targetBytes = MAX_CACHE_BYTES.toLong() * 3 / 4
        for (e in cache.entries.sortedBy { it.value.born }) {
            if (cache.size <= targetCount && cacheBytes.get() <= targetBytes) break
            drop(e.key, e.value)
        }
    }

    /** 写入并同步字节计数。同 key 覆盖时只补差值。 */
    private fun putCache(key: String, e: Entry) {
        val old = cache.put(key, e)
        if (old != null) {
            cacheBytes.addAndGet((e.payload.size - old.payload.size).toLong())
        } else {
            cacheBytes.addAndGet(e.payload.size.toLong())
        }
    }

    /**
     * 条件删除并扣字节。
     *
     * 必须带值做条件删除：淘汰和写入可能来自不同转发线程，值已经被换掉时这次删除
     * 会失败，扣减也就不能做 —— 新值的大小在 [putCache] 里已经记过账了。
     */
    private fun drop(key: String, e: Entry) {
        if (cache.remove(key, e)) cacheBytes.addAndGet(-e.payload.size.toLong())
    }

    fun shutdown() = pool.shutdownNow()

    /** 处理一个进入 tun 的 UDP 报文；不是 UDP:53 的话直接忽略。 */
    fun onPacket(buf: ByteArray, len: Int) {
        if (len < 28) return
        if ((buf[0].toInt() shr 4) and 0x0F != 4) return
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return
        if ((buf[9].toInt() and 0xFF) != 17) return

        val ipTotal = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
        if (ipTotal < ihl + 8 || ipTotal > len) return

        val srcIp = buf.copyOfRange(12, 16)
        val dstIp = buf.copyOfRange(16, 20)
        val srcPort = ((buf[ihl].toInt() and 0xFF) shl 8) or (buf[ihl + 1].toInt() and 0xFF)
        val dstPort = ((buf[ihl + 2].toInt() and 0xFF) shl 8) or (buf[ihl + 3].toInt() and 0xFF)
        if (dstPort != 53) return

        val off = ihl + 8
        val payloadLen = ipTotal - off
        if (payloadLen < 12) return

        val query = buf.copyOfRange(off, off + payloadLen)
        onDnsMessage(query) { resp ->
            deliver(DnsPackets.wrapUdp(dstIp, srcIp, 53, srcPort, resp))
        }
    }

    /**
     * 消息级处理：一条完整的 DNS 查询消息进，应答通过 respond 交出去。
     * @param viaTcp 查询是从 TCP:53 进来的，上游也必须用 TCP 转发。
     * respond 可能在后台线程被调用，调用方要保证自己的写出是线程安全的。
     */
    fun onDnsMessage(query: ByteArray, viaTcp: Boolean = false, respond: (ByteArray) -> Unit) {
        val q = DnsPackets.parseQuery(query, 0, query.size) ?: return
        val qtype = ((query[q.questionEnd - 4].toInt() and 0xFF) shl 8) or
            (query[q.questionEnd - 3].toInt() and 0xFF)
        // key 带 DO 位与 QCLASS：带与不带 DNSSEC 的查询拿到的应答内容不同（RRSIG 有无），
        // 不同类别（IN / CH / HS）更是两套命名空间，混在一个 key 里会互相污染。
        val key = "${q.name}|$qtype|${q.qclass}|${if (q.dnssecOk) 1 else 0}"

        // 协议守卫（DoH canary / DDR 探测）：固定回 NXDOMAIN，见 [DnsGuard]。
        // 放在规则判定之前：白名单（@@）也放不过去，它防的是浏览器绕过整套过滤，
        // 不是某个广告域名能不能开的问题。回包形态不跟随用户的拦截模式。
        // 同 [serveStale]：统计先落定再发应答，避免同步唤醒等待方读到旧计数。
        if (DnsGuard.matches(q.name)) {
            onQuery(q.name, true, viaTcp, false, DnsGuard.TAG, false, false)
            respond(
                DnsPackets.buildBlocked(
                    query, 0, q.questionEnd, DnsPackets.BlockMode.NXDOMAIN, q.hasOpt, qtype
                )
            )
            return
        }

        val layer = engine.check(q.name)
        if (layer != null) {
            onQuery(q.name, true, viaTcp, false, layer, false, false)
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            return
        }

        // 增强模式下把广告规则下沉到 DNS：命中就地拦掉（应答形态跟随用户选的模式）。
        // 否则客户端拿到 IP 后会不停重连，每次都要建 TCP 读 ClientHello 再 RST，
        // 实测一个广告素材域名 10 分钟能被重试 20 万次。
        val sniLayer = sniBlocks(q.name)
        if (sniLayer != null) {
            onQuery(q.name, true, viaTcp, false, sniLayer, false, false)
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            return
        }

        val now = nowMs()
        val hit = if (cacheEnabled()) cache[key] else null
        // EDNS 对不上的条目不参与重放，也就不能拿来兜底 —— 回放了也是不合法的应答。
        val replayable = hit != null && cacheReplayable(hit.payload, q.hasOpt)

        if (hit != null && replayable && hit.expires > now) {
            // 缓存里存的是上游的原始应答，别名链还在里面，所以这里同样要判一次：
            // 第一次问的时候这条规则可能还没收录（订阅刚更新），不重判的话
            // 这条域名会一路穿到 TTL 过期，表现为「加了规则还是能打开」。
            val chain = chainLayer(q.name, hit.payload)
            if (chain != null) {
                onCached()
                onQuery(q.name, true, viaTcp, true, chain, false, false)
                respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
                return
            }
            // 缓存里是整包应答，三处必须让位给「这次的查询」：
            //  1) UDP 装不下的（走 TCP 问来的 DNSSEC / 大 TXT，最多 4KB）原样塞回去，
            //     包成 IP 包超过 tun 的 MTU 会被内核丢掉，客户端只能干等 5 秒超时。
            //     这种情况改回 TC=1，让它像上游真回了截断一样立刻改走 TCP。
            //  2) EDNS(OPT) 记录对不上时不重放，见 [cacheReplayable]。
            //  3) RR 的 TTL 必须按剩余寿命收紧，见 [replay]。
            // 剩余寿命向上取整到秒：刚写入就命中时 cap 等于原 TTL，字节不用改；
            // 只剩半秒时 cap=1（给 0 会让某些客户端直接丢弃这条应答）。
            val remaining = ((hit.expires - now + 999) / 1000).coerceAtLeast(0)
            onCached()
            onQuery(q.name, false, viaTcp, true, null, false, false)
            respond(replay(query, q, hit, viaTcp, remaining))
            return
        }

        // 过期了，但还在兜底窗口内 —— 先记着，上游不通的时候它就是最后的答案。
        val stale = if (staleFallback() && replayable && hit != null &&
            hit.expires + staleMs > now
        ) hit else null

        // 记录时机推迟到「结论确定之后」：别名链要等上游回包才知道命不命中规则，
        // 先记一条「未拦截」再补一条「拦截」的话，同一次查询会在日志里出现两遍，
        // 拦截率也会被算成一半。
        val pending = Pending(key, query, q, qtype, viaTcp, stale, respond)

        // 熔断：上游连续失败后不再往转发线程里塞，直接给「旧值 / SERVFAIL」的快速路径。
        // 这不是短路掉上游请求就完事 —— 失败计数 [onForwardFailed] 照常回调，服务层
        // 「连续失败 8 次重采上游」的自愈链路不受影响；冷却结束后还会放一个探针出去，
        // 探针成功一次就立刻复位。这样既不再让用户每条查询干等 4 秒，也不牺牲自愈。
        val bstate = breakerState(now)
        if (bstate == BREAKER_BLOCK) {
            onForwardFailed()
            onBreakerBlocked()
            finishFail(pending)
            return
        }
        val probe = bstate == BREAKER_PROBE

        // 同一个查询已经在路上（例如 A/AAAA/HTTPS 各查一遍、客户端超时重传）：
        // 搭车等那一次的结果，而不是再占一条转发线程和一份上游流量。
        // mergeKey 比 cacheKey 多带 EDNS 有无与协议：两者对「应答能不能直接用」有影响。
        val mergeKey = key + "|" + (if (q.hasOpt) "opt" else "noopt") + "|" + (if (viaTcp) "tcp" else "udp")
        var lead: Flight? = null
        synchronized(flightLock) {
            val cur = flights[mergeKey]
            if (cur != null && !cur.done) {
                cur.waiters.add(pending)
            } else {
                val nf = Flight()
                nf.waiters.add(pending)
                flights[mergeKey] = nf
                lead = nf
            }
        }
        // lead 为 null = 已经有同查询在途，本次搭车等结果：既没占转发线程也没发上游
        val flight = lead ?: run { onMerged(); return }

        // 问上游之前先按 tun 的 MTU 把 EDNS 的 buffer 声明压下来，否则上游可能回一个
        // 3KB 的应答，包成 IP 包写进 MTU=1500 的 tun 会被内核直接丢掉 —— 客户端收不到
        // 任何回应，只能干等到自己的 5 秒超时。TCP 没有这个限制，不用压。
        // 只有组长需要准备这份报文，搭车的等待者用不到，不做多余的拷贝。
        val outgoing = if (viaTcp) query else (DnsPackets.clampEdnsSize(query, q.questionEnd) ?: query)
        try {
            pool.execute { runFlight(mergeKey, flight, outgoing, viaTcp, probe) }
        } catch (_: RejectedExecutionException) {
            // 队列已满（本地来不及处理）：整组立刻收尾，不把等待者晾着，
            // 也不阻塞调用方（tun 读线程）。这属于本地过载而不是上游失败，
            // 走 onQueueDrop 单独计数，不喂自愈链路的失败 streak。
            drainFlight(mergeKey, flight, byQueue = true)
        }
    }

    /**
     * 不走上游直接收尾一组等待者（队列满、排队期间熔断、关闭时）。
     * [byBreaker] 为 true 时这些查询要计入「熔断挡下」的计数；
     * [byQueue] 为 true 时记「本地过载丢弃」，不计入上游失败、不喂自愈 streak。
     */
    private fun drainFlight(
        mergeKey: String,
        flight: Flight,
        byBreaker: Boolean = false,
        byQueue: Boolean = false
    ) {
        val waiters = synchronized(flightLock) {
            flight.done = true
            if (flights[mergeKey] === flight) flights.remove(mergeKey)
            flight.waiters.toList()
        }
        for (w in waiters) {
            if (byQueue) onQueueDrop() else onForwardFailed()
            if (byBreaker) onBreakerBlocked()
            finishFail(w)
        }
    }

    // ---------- 转发与熔断 ----------

    /**
     * 熔断状态：[now] 落在冷却期内，或冷却刚结束但探针已经有人拿了 → 拦截；
     * 冷却结束后第一条查询 CAS 成功拿到探针资格 → 放行（并标记为本轮探针）。
     *
     * 其余查询在探针有结果之前仍走快速失败，避免刚半开就被一批查询压垮。
     */
    private fun breakerState(now: Long): Int {
        val until = breakerUntil
        if (until == 0L) return BREAKER_PASS
        if (now < until) return BREAKER_BLOCK
        val gate = probeGate.get()
        if (now < gate) return BREAKER_BLOCK
        return if (probeGate.compareAndSet(gate, now + PROBE_WINDOW_MS)) {
            BREAKER_PROBE
        } else {
            BREAKER_BLOCK
        }
    }

    private fun resetBreaker() {
        consecutiveFails.set(0)
        val wasOpen = breakerUntil != 0L
        breakerUntil = 0L
        breakerCooldownMs = BREAKER_COOLDOWN_MS
        probeGate.set(0L)
        // 只有真的从打开复位到闭合才回调，避免每次清缓存都白写一遍状态
        if (wasOpen) onBreaker(0L)
    }

    private fun onUpstreamOk() {
        if (consecutiveFails.get() != 0 || breakerUntil != 0L) resetBreaker()
    }

    private fun onUpstreamFail(now: Long) {
        val n = consecutiveFails.incrementAndGet()
        if (n < BREAKER_FAILS) return
        // 已经是熔断后的探针又失败：冷却翻倍，最多到上限
        if (breakerUntil != 0L) {
            breakerCooldownMs = minOf(breakerCooldownMs * 2, BREAKER_MAX_COOLDOWN_MS)
        }
        // 诊断用：记录新的冷却截止时间（探针再失败时这里会继续延长，算又一次进入熔断）
        breakerUntil = now + breakerCooldownMs
        onBreaker(breakerUntil)
    }

    /** 失败收尾：有过期不久的缓存就顶上，没有就回 SERVFAIL（与原逻辑一致）。 */
    private fun finishFail(w: Pending) {
        if (w.stale != null) {
            serveStale(w.query, w.q, w.qtype, w.stale, w.viaTcp, w.respond)
            return
        }
        // 失败不是「放行」：单独置位，日志页显示「失败」、诊断 CSV 写 servfail
        onQuery(w.q.name, false, w.viaTcp, false, null, true, false)
        w.respond(DnsPackets.buildResponse(w.query, 0, w.q.questionEnd, 2, false))
    }

    /**
     * 一次真实的上游转发，结果分发给这一组的所有等待者。
     *
     * 缓存只写一次（按 [Pending.cacheKey]），别名链也只判一次；每个等待者各自做
     * ID / 问题段改写与 UDP 装不下时的 TC 降级 —— 它们的原始查询报文各不相同。
     */
    private fun runFlight(
        mergeKey: String,
        flight: Flight,
        outgoing: ByteArray,
        viaTcp: Boolean,
        probe: Boolean
    ) {
        // 排队期间熔断器可能已经打开：这时别再真的去问上游（否则队列里那几百条
        // 排队的查询会把刚恢复的线程又占满四秒一轮），直接按失败收尾。
        // 拿探针资格的那一条照常出门，它就是用来探测上游是否恢复的。
        if (!probe && breakerState(nowMs()) == BREAKER_BLOCK) {
            drainFlight(mergeKey, flight, byBreaker = true)
            return
        }
        val resp = try {
            forward(outgoing, viaTcp)
        } catch (_: Throwable) {
            null
        }
        val now = nowMs()
        val waiters = synchronized(flightLock) {
            flight.done = true
            if (flights[mergeKey] === flight) flights.remove(mergeKey)
            flight.waiters.toList()
        }
        if (waiters.isEmpty()) return
        val leader = waiters[0]

        if (resp == null) {
            onUpstreamFail(now)
            for (w in waiters) {
                onForwardFailed()
                finishFail(w)
            }
            return
        }

        // 上游回了 SERVFAIL / NOTIMP / REFUSED：和超时一并按失败计。
        // 没有旧值可顶时照样往下走，把这条 SERVFAIL 原样交给客户端：
        // cacheTtlSeconds 对它返回 0（rcode 2/4/5 不进缓存），不会毒化后一轮查询。
        val failedResp = DnsPackets.isUpstreamFailure(resp)
        if (failedResp) onUpstreamFail(now) else onUpstreamOk()

        // 缓存写入：降级成 TC 的不存、上游失败的不存（ttl=0）、同一 key 只写一次
        val leaderTruncated = !leader.viaTcp && resp.size > DnsPackets.MAX_UDP_DNS
        val ttl = cacheTtlSeconds(resp, minTtl())
        if (!leaderTruncated && ttl > 0 && cacheEnabled()) {
            val writeAt = now
            putCache(leader.cacheKey, Entry(resp, writeAt + ttl * 1000L, writeAt))
            trimCache(writeAt)
        }

        // 别名链只判一次：同组查询的 QNAME 相同，应答也是同一份
        val chain = chainLayer(leader.q.name, resp)

        for (w in waiters) {
            if (failedResp) {
                onForwardFailed()
                if (w.stale != null) {
                    serveStale(w.query, w.q, w.qtype, w.stale, w.viaTcp, w.respond)
                    continue
                }
            }
            if (chain != null) {
                onQuery(w.q.name, true, w.viaTcp, false, chain, false, false)
                w.respond(
                    DnsPackets.buildBlocked(w.query, 0, w.q.questionEnd, mode(), w.q.hasOpt, w.qtype)
                )
                continue
            }
            // 万一上游无视声明还是回了大包，至少别让客户端干等：标上 TC 让它改走 TCP。
            val out = if (!w.viaTcp && resp.size > DnsPackets.MAX_UDP_DNS) {
                DnsPackets.buildTruncated(w.query, 0, w.q.questionEnd, w.q.hasOpt)
            } else {
                DnsPackets.adoptId(resp, w.query, 0, w.q.questionEnd)
            }
            // failedResp 且没有旧值可顶（有旧值已在上面的 serveStale 分支 continue 掉）：
            // 回给客户端的就是上游那条 SERVFAIL / REFUSED，记成「失败」而不是「放行」
            onQuery(w.q.name, false, w.viaTcp, false, null, failedResp, false)
            w.respond(out)
        }
    }
}
