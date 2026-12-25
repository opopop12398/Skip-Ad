package li.gkd.app.dns

import java.util.concurrent.ConcurrentHashMap

/**
 * 最小 TCP:53 代理，只服务 VpnService tun 里的 DNS over TCP。
 *
 * 真实客户端的 DNS over TCP 基本是「握手 → 一发一收（2 字节长度前缀）→ 关闭」，
 * 所以这里只实现按序、单连接的最小状态机：不做重传、滑动窗口、乱序重组。
 * 目标不是做一个通用 TCP 栈，而是让回退到 TCP 的解析请求不超时、并且同样受规则约束。
 */
class TcpDnsProxy(
    private val deliver: (ByteArray) -> Unit,
    private val log: (String) -> Unit = {}
) {

    companion object {
        private const val STALE_MS = 30_000L
        /**
         * 单条 DNS 消息上限。
         *
         * RFC 1035 允许 65535，但真跑满不会出现在 DNS 应答里；取 16KB 既够 DNSSEC/大 TXT，
         * 又不至于让一个畸形长度前缀就让我们分配 64KB。原来是 4096 —— 再大就判「长度前缀异常」
         * 直接断连，客户端只会看到一次莫名其妙的失败。
         */
        private const val MAX_MSG = 16 * 1024

        /** 单段最大负载：MTU 1500 − IPv4 头 20 − TCP 头 20，留一点余量。 */
        private const val MSS = 1400

        /** 清理过期连接的最小间隔：以前每个包都对全表 removeIf 一遍。 */
        private const val CLEANUP_GAP_MS = 1_000L

        /** 连接数超过这个数就不等间隔、立刻清一遍，避免表膨胀。 */
        private const val CLEANUP_SIZE_LIMIT = 64
    }

    private class Conn(
        var clientNext: Int,
        var serverSeq: Int,
        var buf: MsgBuf = MsgBuf(),
        var lastActive: Long = System.currentTimeMillis()
    )

    /**
     * 追加式消息缓冲：以前是 `conn.buf = conn.buf + payload`，每来一个 1400 字节的段
     * 就把整块缓冲复制一遍，一条 16KB 的消息要复制十几次、总量是消息大小的平方。
     * 这里只保证「追加不复制」——容量翻倍、读消息时再按需裁掉前缀。
     */
    private class MsgBuf {
        private var a = ByteArray(512)
        var size = 0
            private set

        fun append(p: ByteArray) {
            if (size + p.size > a.size) {
                var cap = a.size
                while (cap < size + p.size) cap *= 2
                a = a.copyOf(cap)
            }
            System.arraycopy(p, 0, a, size, p.size)
            size += p.size
        }

        fun u16at(i: Int): Int = ((a[i].toInt() and 0xFF) shl 8) or (a[i + 1].toInt() and 0xFF)

        fun copyRange(from: Int, to: Int): ByteArray = a.copyOfRange(from, to)

        /** 裁掉前 n 字节（内部整体左移，剩下的通常是 0~1 条消息，可忽略）。 */
        fun drop(n: Int) {
            if (n >= size) {
                size = 0
                return
            }
            System.arraycopy(a, n, a, 0, size - n)
            size -= n
        }

        fun clear() {
            size = 0
        }
    }

    private val conns = ConcurrentHashMap<Long, Conn>()

    /** 消息级处理器：由 DnsPipeline.onDnsMessage 注入，UDP/TCP 共用规则与缓存。 */
    var onMessage: ((ByteArray, (ByteArray) -> Unit) -> Unit)? = null

    fun onPacket(buf: ByteArray, len: Int) {
        val seg = DnsPackets.parseTcp(buf, len) ?: return
        if (seg.dstPort != 53) return
        cleanupStale()

        val key = keyOf(seg.srcIp, seg.srcPort)
        val isSyn = seg.flags and DnsPackets.TCP_SYN != 0
        val isAck = seg.flags and DnsPackets.TCP_ACK != 0
        val isFin = seg.flags and DnsPackets.TCP_FIN != 0
        val isRst = seg.flags and DnsPackets.TCP_RST != 0

        if (isSyn && !isAck) {
            // SYN 重传 / 客户端复用端口：旧状态先作废，否则两份 clientNext 会互相打架，
            // 后面每一段都被当成乱序丢掉，这条连接就废了
            conns.remove(key)
            val isn = (System.nanoTime() and 0xFFFFFFFFL).toInt()
            // SYN 占一个序号，所以数据从 isn + 1 开始
            val conn = Conn(clientNext = seg.seq + 1, serverSeq = isn + 1)
            conns[key] = conn
            send(seg, DnsPackets.TCP_SYN or DnsPackets.TCP_ACK, isn, conn.clientNext, ByteArray(0))
            return
        }

        val conn = conns[key]
        if (conn == null) {
            // 纯 ACK 基本是刚才那条连接关闭握手的最后一手（我们回 FIN-ACK、删连接之后）。
            // 回 RST 会清空客户端 socket 的接收缓冲，正在读的应答可能就丢了，
            // 表现是偶发「DNS over TCP 查询失败」——所以这类段静默丢弃。
            if (isRst || (isAck && !isFin && seg.payload.isEmpty())) return
            // 其它情况（带数据 / 光杆 FIN）：直接 RST，让客户端立刻失败而不是干等超时
            // SYN 也占一个序号：RST 的 ACK 要把它算进去，否则少 1，与 TcpRelay 一致。
            send(
                seg,
                DnsPackets.TCP_RST or DnsPackets.TCP_ACK,
                seg.ack,
                seg.seq + seg.payload.size + if (isSyn) 1 else 0,
                ByteArray(0)
            )
            return
        }
        conn.lastActive = System.currentTimeMillis()

        if (isFin) {
            // FIN 本身也占一个序号，所以 ACK 要 +1；漏了这 1 个字节客户端会以为还有数据没收到
            send(
                seg,
                DnsPackets.TCP_FIN or DnsPackets.TCP_ACK,
                conn.serverSeq,
                conn.clientNext + 1,
                ByteArray(0)
            )
            conns.remove(key)
            return
        }

        if (seg.payload.isNotEmpty()) {
            // 只接受按序到达；乱序或重传直接丢掉（本地 tun 里几乎不会出现），
            // 但要回一个 ACK 把「我收到哪儿了」告诉客户端，否则它只能干等超时
            if (seg.seq != conn.clientNext) {
                log("tcp: 丢弃乱序段 seq=${seg.seq} expect=${conn.clientNext}")
                synchronized(conn) {
                    send(seg, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientNext, ByteArray(0))
                }
                return
            }
            conn.clientNext = seg.seq + seg.payload.size
            conn.buf.append(seg.payload)

            // 立刻确认，避免转发耗时让客户端以为丢包而重传
            synchronized(conn) {
                send(seg, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientNext, ByteArray(0))
            }
            drain(seg, conn, key)
        }
    }

    /** 把缓冲区里攒够的「长度前缀 + 消息」逐条交给处理器。 */
    private fun drain(seg: DnsPackets.TcpSegment, conn: Conn, key: Long) {
        while (conn.buf.size >= 2) {
            val msgLen = conn.buf.u16at(0)
            if (msgLen <= 0 || msgLen > MAX_MSG) {
                // 以前只清空缓冲、连接继续挂着，客户端要等自己的 5 秒超时；
                // 现在回一条 RST 并摘掉状态，让它立刻失败重试
                log("tcp: 长度前缀异常 $msgLen，断开该连接")
                conn.buf.clear()
                conns.remove(key, conn)
                send(
                    seg,
                    DnsPackets.TCP_RST or DnsPackets.TCP_ACK,
                    conn.serverSeq,
                    conn.clientNext,
                    ByteArray(0)
                )
                return
            }
            if (conn.buf.size < 2 + msgLen) return
            val msg = conn.buf.copyRange(2, 2 + msgLen)
            conn.buf.drop(2 + msgLen)
            dispatch(seg, conn, msg)
        }
    }

    private fun dispatch(seg: DnsPackets.TcpSegment, conn: Conn, msg: ByteArray) {
        val handler = onMessage ?: return
        handler(msg) { resp ->
            if (resp.isEmpty()) return@handler
            val framed = ByteArray(2 + resp.size)
            framed[0] = (resp.size shr 8).toByte()
            framed[1] = resp.size.toByte()
            System.arraycopy(resp, 0, framed, 2, resp.size)
            // 应答可能来自转发线程，锁住连接保证 seq 单调、段序不乱
            synchronized(conn) {
                // 按 MSS 切段：整条一次性 wrap 的话，3000 字节的应答就是一个 3042 字节的
                // IP 包，而 tun 的 MTU 是 1500 —— 写进去会被内核丢掉，客户端只等到超时。
                // 而走 TCP 的正是「UDP 装不下」的那些应答（DNSSEC、大 TXT），
                // 于是「UDP 回 TC → 改走 TCP → TCP 也发不出去」会变成死路。
                var off = 0
                while (off < framed.size) {
                    val n = minOf(MSS, framed.size - off)
                    val part = if (off == 0 && n == framed.size) framed
                    else framed.copyOfRange(off, off + n)
                    send(
                        seg, DnsPackets.TCP_PSH or DnsPackets.TCP_ACK,
                        conn.serverSeq, conn.clientNext, part
                    )
                    conn.serverSeq += n
                    off += n
                }
            }
        }
    }

    private fun send(
        seg: DnsPackets.TcpSegment,
        flags: Int,
        seq: Int,
        ack: Int,
        payload: ByteArray
    ) {
        val out = DnsPackets.TcpSegment(
            // 源地址用查询原来的目的地址：普通查询就是 10.111.0.1；接管国内公共解析器后
            // 也可能是 223.5.5.5 这类 —— 别按「本地 DNS 地址」写死，客户端校验源地址
            srcIp = seg.dstIp,
            dstIp = seg.srcIp,
            srcPort = 53,
            dstPort = seg.srcPort,
            seq = seq,
            ack = ack,
            flags = flags,
            payload = payload
        )
        deliver(DnsPackets.wrapTcp(out))
    }

    @Volatile
    private var lastCleanupAt = 0L

    private fun cleanupStale() {
        val now = System.currentTimeMillis()
        // 每个经过的包都全表 removeIf 一遍，连接一多就是 O(包数 × 连接数) 的纯浪费；
        // 连接表通常只有个位数条目，清理也没必要比每秒一次更勤。超过阈值时例外，立刻清。
        if (conns.size <= CLEANUP_SIZE_LIMIT && now - lastCleanupAt < CLEANUP_GAP_MS) return
        lastCleanupAt = now
        conns.entries.removeIf { now - it.value.lastActive > STALE_MS }
    }

    /**
     * 连接键：4 字节源地址 + 2 字节源端口压进一个 Long。
     *
     * 原来是 `ip.contentToString() + ":" + port`，每个经过的包都要做一次数组转文本再拼接，
     * 是这条路径上唯一稳定产生的垃圾。编码成整数只剩移位和或。
     */
    private fun keyOf(ip: ByteArray, port: Int): Long =
        ((ip[0].toLong() and 0xFF) shl 40) or
            ((ip[1].toLong() and 0xFF) shl 32) or
            ((ip[2].toLong() and 0xFF) shl 24) or
            ((ip[3].toLong() and 0xFF) shl 16) or
            (port.toLong() and 0xFFFF)

    fun clear() = conns.clear()
}
