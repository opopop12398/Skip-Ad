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
    private val sniBlocks: (String) -> String? = { null }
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
         * 这条应答该缓存多少秒，0 表示不缓存。
         *
         * 以前这里只有 `minTtl(resp).coerceIn(30, 3600)`，完全不看应答是成功还是失败：
         *  - 上游偶发 SERVFAIL / REFUSED，会被当成有效结果钉住 300 秒。那五分钟里同一个
         *    域名谁来问都直接吃缓存，网页就是打不开，还会「过一阵自己好」；
         *  - 上游回的 TC=1 只是「请改用 TCP 重问」，存下来之后所有客户端都只拿到这句话。
         * 两种都是「存一次坏一片」，所以失败一律不进缓存。
         */
        internal fun cacheTtlSeconds(resp: ByteArray): Int {
            if (resp.size < 12) return 0
            val flags = ((resp[2].toInt() and 0xFF) shl 8) or (resp[3].toInt() and 0xFF)
            if (flags and 0x0200 != 0) return 0 // TC=1：不是完整结果
            return when (flags and 0x0F) {
                0 -> DnsPackets.minTtl(resp).coerceIn(30, 3600)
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
        cache.entries.forEach { if (it.value.expires <= now) drop(it.key, it.value) }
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

        if (cacheEnabled()) {
            val hit = cache[key]
            if (hit != null && hit.expires > System.currentTimeMillis() && cacheReplayable(hit.payload, q.hasOpt)) {
                // 缓存里是整包应答，两处必须让位给「这次的查询」：
                //  1) UDP 装不下的（走 TCP 问来的 DNSSEC / 大 TXT，最多 4KB）原样塞回去，
                //     包成 IP 包超过 tun 的 MTU 会被内核丢掉，客户端只能干等 5 秒超时。
                //     这种情况改回 TC=1，让它像上游真回了截断一样立刻改走 TCP。
                //  2) EDNS(OPT) 记录对不上时不重放，见 [cacheReplayable]。
                val out = if (!viaTcp && hit.payload.size > DnsPackets.MAX_UDP_DNS) {
                    DnsPackets.buildTruncated(query, 0, q.questionEnd, q.hasOpt)
                } else {
                    // ID 必须换成这次的，否则客户端丢弃
                    DnsPackets.adoptId(hit.payload, query, 0, q.questionEnd)
                }
                respond(out)
                onCached()
                onQuery(q.name, false, viaTcp, true, null)
                return
            }
        }

        onQuery(q.name, false, viaTcp, false, null)
        // 问上游之前先按 tun 的 MTU 把 EDNS 的 buffer 声明压下来，否则上游可能回一个
        // 3KB 的应答，包成 IP 包写进 MTU=1500 的 tun 会被内核直接丢掉 —— 客户端收不到
        // 任何回应，只能干等到自己的 5 秒超时。TCP 没有这个限制，不用压。
        val outgoing = if (viaTcp) query else (DnsPackets.clampEdnsSize(query, q.questionEnd) ?: query)
        pool.execute {
            val resp = forward(outgoing, viaTcp)
            if (resp == null) {
                onForwardFailed()
                respond(DnsPackets.buildResponse(query, 0, q.questionEnd, 2, false))
                return@execute
            }
            // 万一上游无视声明还是回了大包，至少别让客户端干等：标上 TC 让它改走 TCP。
            val out = if (!viaTcp && resp.size > DnsPackets.MAX_UDP_DNS) {
                DnsPackets.buildTruncated(query, 0, q.questionEnd, q.hasOpt)
            } else {
                resp
            }
            val ttl = cacheTtlSeconds(resp)
            // 降级成 TC 的那条不缓存：它本来就装不进 UDP，存下来只会让后面每一个走 UDP 的
            // 客户端都拿到「请改用 TCP」，反而更慢。
            if (out === resp && ttl > 0 && cacheEnabled()) {
                val now = System.currentTimeMillis()
                putCache(key, Entry(resp, now + ttl * 1000L, now))
                // 先写再裁：反过来的话这一条会让总量短暂超出预算（最多一个条目的量），
                // 而预算本身就是给低内存机型兜底的，不该留这种例外
                trimCache(now)
            }
            respond(out)
        }
    }
}
