package li.gkd.app.dns

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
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
    /** host, 是否拦截, TCP, 命中缓存, 命中的规则来源（null = 不是规则拦的） */
    private val onQuery: (String, Boolean, Boolean, Boolean, String?) -> Unit,
    private val onCached: () -> Unit,
    private val onForwardFailed: () -> Unit,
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
    private val staleMs: Long = STALE_MS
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
            return when (flags and 0x0F) {
                0 -> DnsPackets.minTtl(resp).coerceIn(minTtl.coerceIn(0, 3600), 3600)
                3 -> NEG_TTL_S // NXDOMAIN
                else -> 0 // SERVFAIL / REFUSED / NOTIMP …
            }
        }
    }

    /** born 只用于缓存超限时按写入时间淘汰，别像原来那样一把清空。 */
    private data class Entry(val payload: ByteArray, val expires: Long, val born: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    /** 缓存正文的总字节数，和 [cache] 同步增减（[putCache] / [drop] 是仅有的两个入口）。 */
    private val cacheBytes = AtomicLong(0L)

    private val pool: ExecutorService = Executors.newFixedThreadPool(FORWARD_THREADS)


    fun clearCache() {
        cache.clear()
        cacheBytes.set(0L)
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
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            onQuery(q.name, true, viaTcp, true, chain)
            return
        }
        // 上限是 [STALE_TTL_S] 而不是 0：见那个常量的注释，给 0 会把「兜底」变成
        // 「每条查询都重等一次上游超时」。clampAnswerTtl 只降不升，所以上游原本
        // 就更短的 TTL（比如 5 秒）会原样留着 —— 它本来就比 30 小，不需要往上抬。
        respond(replay(query, q, e, viaTcp, STALE_TTL_S))
        onStale()
        // cached=true：这次没有走上游拿到新答案，日志里标成「来自缓存」符合事实。
        onQuery(q.name, false, viaTcp, true, null)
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
        // key 必须带 DO 位：带与不带 DNSSEC 的查询拿到的应答内容不同（RRSIG 有无），
        // 混在一个 key 里会让后一种客户端拿到不合法的结果（见 Query.dnssecOk）
        val key = "${q.name}|$qtype|${if (q.dnssecOk) 1 else 0}"

        val layer = engine.check(q.name)
        if (layer != null) {
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            onQuery(q.name, true, viaTcp, false, layer)
            return
        }

        // 增强模式下把广告规则下沉到 DNS：命中就地拦掉（应答形态跟随用户选的模式）。
        // 否则客户端拿到 IP 后会不停重连，每次都要建 TCP 读 ClientHello 再 RST，
        // 实测一个广告素材域名 10 分钟能被重试 20 万次。
        val sniLayer = sniBlocks(q.name)
        if (sniLayer != null) {
            respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
            onQuery(q.name, true, viaTcp, false, sniLayer)
            return
        }

        val now = System.currentTimeMillis()
        val hit = if (cacheEnabled()) cache[key] else null
        // EDNS 对不上的条目不参与重放，也就不能拿来兜底 —— 回放了也是不合法的应答。
        val replayable = hit != null && cacheReplayable(hit.payload, q.hasOpt)

        if (hit != null && replayable && hit.expires > now) {
            // 缓存里存的是上游的原始应答，别名链还在里面，所以这里同样要判一次：
            // 第一次问的时候这条规则可能还没收录（订阅刚更新），不重判的话
            // 这条域名会一路穿到 TTL 过期，表现为「加了规则还是能打开」。
            val chain = chainLayer(q.name, hit.payload)
            if (chain != null) {
                respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
                onCached()
                onQuery(q.name, true, viaTcp, true, chain)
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
            respond(replay(query, q, hit, viaTcp, remaining))
            onCached()
            onQuery(q.name, false, viaTcp, true, null)
            return
        }

        // 过期了，但还在兜底窗口内 —— 先记着，上游不通的时候它就是最后的答案。
        //
        // 刻意**不**做「上游刚失败过就直接回旧值」的短路：那个优化能让上游全挂时省下
        // 每个查询 4 秒的等待，但它同时会跳过 forward()，也就跳过了服务层「连续失败
        // 8 次就重采一次上游」的自愈逻辑 —— 上游换了网络却没人通知的 ROM 上，
        // 自愈被拖慢十几秒，用户面对的是所有网页全打不开。省 4 秒换这个，不划算。
        val stale = if (staleFallback() && replayable && hit != null &&
            hit.expires + staleMs > now
        ) hit else null

        // 记录时机推迟到「结论确定之后」：别名链要等上游回包才知道命不命中规则，
        // 先记一条「未拦截」再补一条「拦截」的话，同一次查询会在日志里出现两遍，
        // 拦截率也会被算成一半。
        // 问上游之前先按 tun 的 MTU 把 EDNS 的 buffer 声明压下来，否则上游可能回一个
        // 3KB 的应答，包成 IP 包写进 MTU=1500 的 tun 会被内核直接丢掉 —— 客户端收不到
        // 任何回应，只能干等到自己的 5 秒超时。TCP 没有这个限制，不用压。
        val outgoing = if (viaTcp) query else (DnsPackets.clampEdnsSize(query, q.questionEnd) ?: query)
        pool.execute {
            val resp = forward(outgoing, viaTcp)
            if (resp == null) {
                onForwardFailed()
                // 手里有过期不久的应答，就回它。SERVFAIL 会让浏览器直接显示
                // 「无法访问此网站」，而这份应答里的 IP 十几秒前还是对的。
                if (stale != null) {
                    serveStale(query, q, qtype, stale, viaTcp, respond)
                    return@execute
                }
                onQuery(q.name, false, viaTcp, false, null)
                respond(DnsPackets.buildResponse(query, 0, q.questionEnd, 2, false))
                return@execute
            }
            // 上游回了 SERVFAIL / NOTIMP / REFUSED：报文层的「问不到」，和超时同等对待。
            // 之前只认 forward() 返回 null，恰好在被限流、线路抖动这类最常见的失败形态下
            // 漏掉了兜底 —— 客户端照样看到 SERVFAIL，手里明明有一份十几秒前的有效应答。
            if (DnsPackets.isUpstreamFailure(resp)) {
                // 计数必须无条件记：原来写成 `stale != null && isUpstreamFailure(resp)`，
                // 「上游全挂 + 缓存里没东西 / 用户关了兜底」这种最常见的形态下压根不进这个
                // 分支，概况页的「上游失败」会一直是 0，用户以为线路好得很。
                onForwardFailed()
                if (stale != null) {
                    serveStale(query, q, qtype, stale, viaTcp, respond)
                    return@execute
                }
                // 没有旧值可顶：照样往下走，把这条 SERVFAIL 原样交给客户端。
                // 下面的 cacheTtlSeconds 对它返回 0（rcode 2/4/5 不进缓存），
                // 别名链也是空的，所以不会留下来毒化后一轮查询。
            }
            // 万一上游无视声明还是回了大包，至少别让客户端干等：标上 TC 让它改走 TCP。
            val out = if (!viaTcp && resp.size > DnsPackets.MAX_UDP_DNS) {
                DnsPackets.buildTruncated(query, 0, q.questionEnd, q.hasOpt)
            } else {
                resp
            }
            val ttl = cacheTtlSeconds(resp, minTtl())
            // 降级成 TC 的那条不缓存：它本来就装不进 UDP，存下来只会让后面每一个走 UDP 的
            // 客户端都拿到「请改用 TCP」，反而更慢。
            if (out === resp && ttl > 0 && cacheEnabled()) {
                val writeAt = System.currentTimeMillis()
                putCache(key, Entry(resp, writeAt + ttl * 1000L, writeAt))
                // 先写再裁：反过来的话这一条会让总量短暂超出预算（最多一个条目的量），
                // 而预算本身就是给低内存机型兜底的，不该留这种例外
                trimCache(writeAt)
            }
            // 别名链命中就地拦掉。放在写缓存之后是有意的：这条应答本身是有效的，
            // 下次再问可以直接命中缓存，然后在上面的缓存分支里被同样拦掉 ——
            // 比每次重问上游再判一次省一个来回。
            val chain = chainLayer(q.name, resp)
            if (chain != null) {
                respond(DnsPackets.buildBlocked(query, 0, q.questionEnd, mode(), q.hasOpt, qtype))
                onQuery(q.name, true, viaTcp, false, chain)
                return@execute
            }
            onQuery(q.name, false, viaTcp, false, null)
            respond(out)
        }
    }
}
