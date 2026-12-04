package li.gkd.app.dns

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 增强模式下的 TCP 转发（简化版 tun2socks）。
 *
 * 做四件事：
 *  1. 客户端 SYN → 立刻回 SYN-ACK，异步用 protect() 的 socket 连目标，连不上再补 RST；
 *  2. 客户端数据按序收进缓冲（目标还没连上时先攒着），再由一个小子线程池写进 socket，
 *     绝不阻塞 tun 的读线程；
 *  3. 目标数据按客户端声明的接收窗口发回，窗口为 0 就先停下等它 ACK；
 *  4. 目的端口 443 的连接，在首个含 TLS 记录的包里取 SNI，交给 [onSni]。
 *
 * 仍然不做重传/乱序重组/分片：tun 是我们自己写的，链路不丢包，唯一会让数据丢失的
 * 情况是「发得比客户端接收窗口多」，所以这一版把窗口真正算清楚，而不是像以前那样
 * 一边宣告 65535 一边把超出的段丢掉。
 *
 * 线程模型：
 *  - tun 读线程只做解析 + 入队 + 回 ACK（不碰网络）；
 *  - 每条连接一个阻塞 read 线程（pump），负责目标→客户端；
 *  - 一个 4 线程的写池按连接串行消费上行队列，目标 socket 慢只会堵住这一条连接。
 */
class TcpRelay(
    private val protect: (Socket) -> Boolean,
    private val deliver: (ByteArray) -> Unit,
) {

    companion object {
        /**
         * 空闲连接回收时间。原来是 120 秒 —— 浏览器和 OkHttp 的 keep-alive 空闲
         * 经常超过 2 分钟，复用的瞬间连接已经被收掉，表现是「偶发连接被重置」。
         */
        private const val STALE_MS = 300_000L
        private const val MAX_CONN = 300
        private const val MAX_PENDING = 8
        private const val READ_CHUNK = 1400

        /** 客户端窗口为 0 时最多等这么久，之后判这条连接没救，RST 收掉。 */
        private const val WINDOW_WAIT_MS = 5_000L
    }

    private class Conn(
        val clientIp: ByteArray,
        val clientPort: Int,
        val targetIp: ByteArray,
        val targetPort: Int,
        var clientNext: Int,
        var serverSeq: Int,
    ) {
        var socket: Socket? = null

        /** 目标还没连上时先攒着的上行数据。 */
        val pending = ArrayDeque<ByteArray>()

        /** 连上之后待写进 socket 的上行数据，由 [writePool] 按连接串行消费。 */
        val outQ = ArrayDeque<ByteArray>()
        var draining = false

        var sniDone = false

        /**
         * ClientHello 可能跨多个段到达。只有 443 的连接需要，所以懒分配：
         * 每条都先开一份 16KB 缓冲的话，300 条连接的峰值就是 4.8MB 白占。
         */
        var sniCollector: SniParser.Collector? = null

        /** connect 成功且待发数据已经按序冲出去之后才置位，避免新旧数据插队。 */
        var ready = false

        /** 我们已经向客户端 ACK 到的序号；没被 ACK 的字节客户端会重传，不会丢。 */
        var clientAcked: Int = clientNext

        /** 客户端已经 ACK 到我们发的哪个序号。 */
        var serverAcked: Int = serverSeq

        /** 客户端最近一次声明的接收窗口（未协商缩放，所以就是原始 16 位）。 */
        var clientWindow: Int = 65535

        /** 是否已经给客户端发过 window=0，队列腾空时要补一个窗口更新。 */
        var zeroWinSent = false

        /** 所有可变状态都在这把锁下改；pump 等窗口时在它上面 wait。 */
        val lock = java.lang.Object()

        @Volatile
        var closed = false

        @Volatile
        var lastActive = System.currentTimeMillis()
    }

    private val conns = ConcurrentHashMap<Long, Conn>()
    private var lastCleanup = 0L

    /**
     * 上行写线程池。以前是在 tun 读线程里直接 `socket.write`，上行一拥塞
     * 整个 tun 就停止读包，DNS 和其它连接跟着一起卡。这里改成 4 个线程按连接串行消费，
     * 单条连接慢不会影响别的连接，更不会堵住读线程。
     */
    private val writePool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "relay-write").apply { isDaemon = true }
    }

    /** 取到 SNI 时回调：host 为明文域名，ech 表示客户端声明了加密握手。 */
    var onSni: ((host: String, ech: Boolean) -> Unit)? = null

    /** 每次向目标建连的结果：true 成功、false 失败，用于诊断统计。 */
    var onConnect: ((Boolean) -> Unit)? = null

    /** 建连失败的具体原因（目标 + 异常信息），用于诊断。 */
    var onRelayError: ((target: String, reason: String) -> Unit)? = null

    /** 取到 SNI 后判定是否拦截；返回 true 则立刻断开这条连接。 */
    var blockPolicy: ((host: String) -> Boolean)? = null

    /** 命中拦截名单时回调，用于统计。 */
    var onBlock: ((String) -> Unit)? = null

    var log: (String) -> Unit = {}

    fun onPacket(buf: ByteArray, len: Int) {
        val seg = DnsPackets.parseTcp(buf, len) ?: return
        // 原来是每 64 个包清一次：高速传输时等于每 64 个包遍历一遍 300 条连接再分配一个
        // List。改成按时间，代价与流量脱钩。
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastCleanup > 10_000L) {
            lastCleanup = nowMs
            cleanup()
        }

        val key = keyOf(seg.srcIp, seg.srcPort)
        val isSyn = seg.flags and DnsPackets.TCP_SYN != 0
        val isAck = seg.flags and DnsPackets.TCP_ACK != 0
        val isFin = seg.flags and DnsPackets.TCP_FIN != 0
        val isRst = seg.flags and DnsPackets.TCP_RST != 0

        if (isSyn && !isAck) {
            if (conns.size >= MAX_CONN) {
                cleanup()
                // cleanup 只收「超时没动静」的。如果 300 条全都是活跃连接，原来会直接
                // 插进去继续超，而每条连接背后是一个 socket 加一个线程（默认栈 1MB），
                // 很快就能把线程数顶到系统上限。这里淘汰最久没动静的一条，给上限兜底。
                if (conns.size >= MAX_CONN) {
                    conns.entries.minByOrNull { it.value.lastActive }?.let {
                        reap(it.value, it.key, "conn-limit")
                    }
                }
            }
            // SYN 重传 / 端口复用：旧连接必须连同它的 socket 一起收掉。直接覆盖的话
            // 旧 socket 没人关、pump 线程还阻塞在 read 上，攒几次就顶到线程上限。
            conns.remove(key)?.let { old ->
                old.closed = true
                synchronized(old.lock) { old.lock.notifyAll() }
                runCatching { old.socket?.close() }
            }
            val isn = (System.nanoTime() and 0x7FFFFFFF).toInt()
            val conn = Conn(seg.srcIp, seg.srcPort, seg.dstIp, seg.dstPort, seg.seq + 1, isn + 1)
            conns[key] = conn
            // 先乐观回 SYN-ACK，连接目标放到线程里做，避免握手卡住客户端。
            // 窗口按真实缓冲容量宣告：以前写死 65535，客户端能发 64KB，而这里只留 8 段。
            reply(
                conn, DnsPackets.TCP_SYN or DnsPackets.TCP_ACK, isn, conn.clientNext,
                ByteArray(0), MAX_PENDING * READ_CHUNK
            )
            openSocket(conn, key)
            return
        }

        val conn = conns[key]
        if (conn == null) {
            // 纯 ACK 基本是刚才那条连接关闭握手的最后一手。回 RST 会清空客户端接收缓冲，
            // 这一手的意义只是确认 FIN，没必要为了它把连接状态搞脏。
            if (isRst || (isAck && !isFin && seg.payload.isEmpty())) return
            // 不认识的连接直接 RST，客户端立刻失败而不是干等超时
            val rst = DnsPackets.TcpSegment(
                srcIp = seg.dstIp, dstIp = seg.srcIp,
                srcPort = seg.dstPort, dstPort = seg.srcPort,
                seq = seg.ack, ack = seg.seq + seg.payload.size + if (isSyn) 1 else 0,
                flags = DnsPackets.TCP_RST or DnsPackets.TCP_ACK,
                payload = ByteArray(0)
            )
            deliver(DnsPackets.wrapTcp(rst))
            return
        }
        conn.lastActive = nowMs
        noteAck(conn, seg, isAck)

        if (isRst) {
            close(conn, key)
            return
        }
        if (isFin) {
            // FIN 占一个序号，ACK 要 +1
            reply(
                conn, DnsPackets.TCP_FIN or DnsPackets.TCP_ACK, conn.serverSeq,
                conn.clientAcked + 1, ByteArray(0), ackWindow(conn)
            )
            conn.serverSeq += 1
            close(conn, key)
            return
        }
        // 纯 ACK（窗口更新）在上面 noteAck 里已经处理完，没有数据就到此为止
        if (seg.payload.isEmpty()) return

        // 只吃按序段。乱序/重传不推进状态，但要回一个 ACK 告诉客户端「我收到哪儿了」，
        // 否则客户端只能干等自己的重传定时器
        if (seg.seq != conn.clientNext) {
            reply(conn, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked, ByteArray(0), ackWindow(conn))
            return
        }

        if (conn.targetPort == 443 && !conn.sniDone) {
            // ClientHello 可能被拆成好几段，逐段拼起来再解析；拼满上限还解析不出来才认输。
            val c = conn.sniCollector ?: SniParser.Collector().also { conn.sniCollector = it }
            val r = c.feed(seg.payload)
            if (r != null) {
                conn.sniDone = true
                onSni?.invoke(r.sni, r.ech)
                // 判定放在写入 socket 之前：命中就直接丢 ClientHello，目标侧看不到这次握手
                if (blockPolicy?.invoke(r.sni) == true) {
                    onBlock?.invoke(r.sni)
                    conn.closed = true
                    conns.remove(key, conn)
                    reply(conn, DnsPackets.TCP_RST or DnsPackets.TCP_ACK,
                        conn.serverSeq, conn.clientNext)
                    runCatching { conn.socket?.close() }
                    return
                }
            } else if (c.size >= 6 && !c.looksLikeTls()) {
                conn.sniDone = true // 不是 TLS，别反复试
            } else if (c.overflowed) {
                conn.sniDone = true // 拼到 16KB 还解析不出来，这条连接放弃
            }
        }

        // 收下这一段。收不下（缓冲满）就回 window=0 并且不推进序号：
        // 以前是丢掉却照样 ACK，等于把客户端已经交出去的数据确认成"已送达"，
        // 上传请求体后半段就这样静默消失了。
        var accepted = false
        var schedule = false
        var winNow = 0
        synchronized(conn.lock) {
            val s = conn.socket
            if (conn.ready && s != null) {
                if (conn.outQ.size < MAX_PENDING) {
                    conn.outQ.addLast(seg.payload)
                    accepted = true
                    if (!conn.draining) {
                        conn.draining = true
                        schedule = true
                    }
                }
            } else if (conn.pending.size < MAX_PENDING) {
                // 目标还没连上：先攒着，别把首包丢了（TLS 的 ClientHello 往往就在这）
                conn.pending.addLast(seg.payload)
                accepted = true
            }
            if (accepted) {
                // 序号在锁内推进：pump/写线程读 clientAcked 时才有可见性保证
                conn.clientNext = seg.seq + seg.payload.size
                conn.clientAcked = conn.clientNext
            }
            winNow = ackWindowLocked(conn)
        }

        if (!accepted) {
            if (winNow == 0) conn.zeroWinSent = true
            reply(conn, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked, ByteArray(0), winNow)
            return
        }

        if (winNow == 0) conn.zeroWinSent = true
        reply(conn, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked, ByteArray(0), winNow)
        if (schedule) writePool.execute { drainLoop(conn, key) }
    }

    /** 记下客户端的 ACK 与窗口，唤醒正在等窗口的 pump。 */
    private fun noteAck(conn: Conn, seg: DnsPackets.TcpSegment, isAck: Boolean) {
        if (!isAck) return
        synchronized(conn.lock) {
            val d = seg.ack - conn.serverAcked
            // 只接受「在我们已发出的序号之内」的 ACK，防伪造/回绕的离谱值把状态带跑
            if (d > 0 && seg.ack - conn.serverSeq <= 0) conn.serverAcked = seg.ack
            conn.clientWindow = seg.window
            conn.lock.notifyAll()
        }
    }

    private fun openSocket(conn: Conn, key: Long) {
        Thread({
            val s = Socket()
            val target = "${ip4(conn.targetIp)}:${conn.targetPort}"
            // protect 只是让 socket 绕开 VPN 走底层网络。本进程不在白名单时流量本就不进 tun，
            // 所以返回值 false 不该当成致命错误，否则会出现「一条都连不上」。
            val protected = try {
                protect(s)
            } catch (e: Exception) {
                false
            }
            if (!protected) onRelayError?.invoke(target, "protect=false")
            try {
                s.tcpNoDelay = true
                s.connect(
                    InetSocketAddress(InetAddress.getByAddress(conn.targetIp), conn.targetPort),
                    5000
                )
                onConnect?.invoke(true)
                conn.socket = s
                val out = s.getOutputStream()
                // 分批把攒下的数据冲出去，而且不在锁里做阻塞写：
                // 之前一边持锁一边写，tun 读线程想回 ACK 会被这把锁卡住，
                // 等于把「不阻塞读线程」的改造又抵消了。
                while (true) {
                    val batch = synchronized(conn.lock) {
                        if (conn.pending.isEmpty()) {
                            conn.ready = true
                            null
                        } else {
                            val b = ArrayList<ByteArray>(conn.pending.size)
                            while (conn.pending.isNotEmpty()) b.add(conn.pending.removeFirst())
                            b
                        }
                    } ?: break
                    for (chunk in batch) out.write(chunk)
                    out.flush()
                }
                synchronized(conn.lock) {
                    // 之前因为缓冲满把窗口压成 0 的话，这里重新打开
                    if (conn.zeroWinSent) {
                        conn.zeroWinSent = false
                        reply(
                            conn, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked,
                            ByteArray(0), ackWindowLocked(conn)
                        )
                    }
                }
                pump(conn, s, key)
            } catch (e: Exception) {
                onConnect?.invoke(false)
                onRelayError?.invoke(target, "${e.javaClass.simpleName}: ${e.message}"
                    .take(72))
                log("relay $target 失败: ${e.message}")
                // 这条连接可能已经被 SYN 重传换成了新的：这时 RST 会落到客户端眼里
                // 同一条四元组的连接上，把刚握手成功的新连接一起重置。
                // 序号是 nanoTime 派的，新旧 isn 相差很小，站在窗口内的概率并不低。
                // 已经被作废的连接只管关自己的 socket，一个字节都别再往客户端发。
                if (conn.closed) {
                    runCatching { s.close() }
                } else {
                    conn.closed = true
                    conns.remove(key, conn)
                    reply(conn, DnsPackets.TCP_RST or DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked)
                    runCatching { s.close() }
                }
            }
        }, "relay-${conn.targetPort}").apply {
            isDaemon = true
            start()
        }
    }

    private fun ip4(b: ByteArray): String =
        (b[0].toInt() and 0xFF).toString() + "." + (b[1].toInt() and 0xFF) +
            "." + (b[2].toInt() and 0xFF) + "." + (b[3].toInt() and 0xFF)

    /** 目标 → 客户端，直到目标关闭或连接被收掉。 */
    private fun pump(conn: Conn, s: Socket, key: Long) {
        val input = s.getInputStream()
        val buf = ByteArray(READ_CHUNK)
        while (!conn.closed) {
            val n = try {
                input.read(buf)
            } catch (_: Exception) {
                break
            }
            if (n < 0) break
            if (n == 0) continue
            conn.lastActive = System.currentTimeMillis()
            var off = 0
            while (off < n && !conn.closed) {
                // 等客户端腾出窗口。窗口按它自己声明的算，这样发出去的段一定落在
                // 它的接收缓冲里，不会出现「发了但被丢」。
                val room = waitForWindow(conn, n - off)
                if (room <= 0) {
                    abort(conn, key, "window-stuck")
                    return
                }
                synchronized(conn.lock) {
                    if (conn.closed) return
                    reply(
                        conn,
                        DnsPackets.TCP_PSH or DnsPackets.TCP_ACK,
                        conn.serverSeq,
                        conn.clientAcked,
                        buf.copyOfRange(off, off + room),
                        ackWindowLocked(conn)
                    )
                    conn.serverSeq += room
                }
                off += room
            }
        }
        synchronized(conn.lock) {
            if (!conn.closed) {
                reply(
                    conn, DnsPackets.TCP_FIN or DnsPackets.TCP_ACK, conn.serverSeq,
                    conn.clientAcked, ByteArray(0), ackWindowLocked(conn)
                )
                conn.serverSeq += 1
            }
        }
        close(conn, key)
    }

    /**
     * 等客户端窗口里腾出 [want] 字节的空间，返回实际能发多少（0 = 等超时了，-1 = 连接已关）。
     * 调用时不能持有 conn.lock，内部自己加锁。
     */
    private fun waitForWindow(conn: Conn, want: Int): Int {
        var waited = 0L
        synchronized(conn.lock) {
            while (!conn.closed) {
                val outstanding = conn.serverSeq - conn.serverAcked
                val win = conn.clientWindow.coerceIn(0, 65535)
                val room = win - outstanding
                if (room > 0) return minOf(room, want)
                if (waited >= WINDOW_WAIT_MS) return 0
                conn.lock.wait(200L)
                waited += 200L
            }
            return -1
        }
    }

    /**
     * 上行写线程：按连接串行消费 [Conn.outQ]，队列空了就退出。
     * 只有这里有阻塞的网络写，tun 读线程永远只入队。
     */
    private fun drainLoop(conn: Conn, key: Long) {
        while (true) {
            val chunk = synchronized(conn.lock) {
                if (conn.closed || conn.outQ.isEmpty()) {
                    conn.draining = false
                    null
                } else {
                    conn.outQ.removeFirst()
                }
            } ?: break

            val s = conn.socket
            if (s == null) {
                abort(conn, key, "socket-null")
                return
            }
            try {
                val out = s.getOutputStream()
                out.write(chunk)
                out.flush()
            } catch (e: Exception) {
                abort(conn, key, "write:${e.javaClass.simpleName}")
                return
            }
        }
        // 队列空了：如果之前因为满而压过 window=0，补一个窗口更新把客户端放回来
        synchronized(conn.lock) {
            if (!conn.closed && conn.zeroWinSent) {
                conn.zeroWinSent = false
                reply(
                    conn, DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked,
                    ByteArray(0), ackWindowLocked(conn)
                )
            }
        }
    }

    /** 我方还能收多少：按剩余缓冲算，别像以前那样一律 65535。 */
    private fun ackWindowLocked(conn: Conn): Int {
        val q = if (conn.ready) conn.outQ.size else conn.pending.size
        return ((MAX_PENDING - q).coerceAtLeast(0)) * READ_CHUNK
    }

    private fun ackWindow(conn: Conn): Int = synchronized(conn.lock) { ackWindowLocked(conn) }

    private fun reply(
        conn: Conn,
        flags: Int,
        seq: Int,
        ack: Int,
        payload: ByteArray = ByteArray(0),
        window: Int = 65535
    ) {
        val seg = DnsPackets.TcpSegment(
            srcIp = conn.targetIp, dstIp = conn.clientIp,
            srcPort = conn.targetPort, dstPort = conn.clientPort,
            seq = seq, ack = ack, flags = flags, payload = payload, window = window
        )
        deliver(DnsPackets.wrapTcp(seg))
    }

    /** 写到目标 socket 失败 / 窗口长时间为 0：回 RST 收尾，让客户端立刻重试。 */
    private fun abort(conn: Conn, key: Long, reason: String) {
        if (conn.closed) return
        conn.closed = true
        synchronized(conn.lock) { conn.lock.notifyAll() }
        conns.remove(key, conn)
        reply(conn, DnsPackets.TCP_RST or DnsPackets.TCP_ACK, conn.serverSeq, conn.clientAcked)
        runCatching { conn.socket?.close() }
        onRelayError?.invoke("${ip4(conn.targetIp)}:${conn.targetPort}", reason)
        log("relay abort $reason")
    }

    /** 回收一条连接（超时/超上限），并给客户端一个 RST，别让它一直挂在半开状态。 */
    private fun reap(conn: Conn, key: Long, reason: String) {
        abort(conn, key, reason)
    }

    private fun close(conn: Conn, key: Long) {
        conn.closed = true
        synchronized(conn.lock) { conn.lock.notifyAll() }
        // 必须带 conn 做条件删除：这个函数会被 pump 线程和读线程同时调用，
        // 而同一个 key 可能已经被 SYN 重传换成了新的连接。无条件的 remove(key)
        // 会把那条新连接从表里抹掉——它的 socket 还活着，但后续每个包都找不到状态，
        // 客户端只会看到「连接已建立却什么都不通」。
        conns.remove(key, conn)
        runCatching { conn.socket?.close() }
    }

    private fun cleanup() {
        val now = System.currentTimeMillis()
        val dead = conns.entries.filter { now - it.value.lastActive > STALE_MS }
        dead.forEach { reap(it.value, it.key, "stale") }
    }

    fun clear() {
        conns.values.forEach {
            it.closed = true
            synchronized(it.lock) { it.lock.notifyAll() }
            runCatching { it.socket?.close() }
        }
        conns.clear()
    }

    fun activeCount(): Int = conns.size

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
}
