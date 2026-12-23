package li.gkd.app.dns

import android.content.Context
import java.io.File
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.concurrent.thread

/** 一次订阅下载的结果：条数、更新前的条数、内容是否真的变了。 */
data class SubDownload(val count: Int, val before: Int, val changed: Boolean)

/** 单条订阅的刷新结果，给 UI 用来区分「有变更 / 无变化 / 失败」。 */
data class SubUpdate(
    val sub: SubEntry,
    val ok: Boolean,
    val before: Int,
    val after: Int,
    val changed: Boolean,
    val error: String? = null
)

/**
 * 上游解析（UDP / TCP 都走受保护的 socket，不经过自己的 VPN）。
 *
 * UDP 走「延迟竞速」：先只问第一个上游，[staggerMs] 内没回才把后备也发出去，
 * 谁先回用谁。正常情况下仍然只有一个请求出门，流量、耗电、以及「永远是同一家
 * 递归在解析」带来的 CDN 节点稳定性都和串行一致；而第一个上游挂掉时，代价从
 * 「干等 4 秒再换下一个」降到 200ms 量级。
 *
 * 实现上用**一个 socket 问多个上游**（发送目标不同、本地端口相同），这样不必
 * 为每个上游开线程，`receive` 天然就是「谁先回拿谁」。代价是要自己过滤来源：
 * 只认我们问过的那几个地址和端口。
 *
 * TCP:53 没法在单线程里同时握三个手，仍是顺序回退，但把总预算按剩余上游均分，
 * 避免第一个把 6 秒吃光、后面的没有机会。
 */
class Resolver(
    private val protectUdp: (DatagramSocket) -> Unit,
    private val protectTcp: (Socket) -> Unit = {}
) {

    companion object {
        /** 后备上游的启动间隔下限。再小就会让正常网络也多发一份，白花流量。 */
        private const val STAGGER_MIN_MS = 200L

        /** 慢网络下间隔的上限：再慢也不该让故障切换等超过 1 秒。 */
        private const val STAGGER_MAX_MS = 1000L

        /**
         * 已经收到上游的 SERVFAIL、且所有上游都发出去之后，继续等正常答案的宽限。
         *
         * 取 600ms：比 [STAGGER_MAX_MS] 小一点，正常情况下后备上游刚发出去、应答还在
         * 路上，这个窗口够它回来；再长就等于拿「已知的失败」换「可能不存在的答案」，
         * 用户多等的每一百毫秒都体现在白屏上。
         */
        private const val FAILURE_GRACE_MS = 600L

        /**
         * 最近一次「第一个上游就答上来」的往返时间（EMA，毫秒）。
         *
         * 用它把间隔撑到慢网络也够用：3G / 弱信号下 RTT 常常 300ms 以上，固定 200ms
         * 会导致每次未命中都白发一份查询，正好抵消掉竞速省下的流量。
         */
        @Volatile
        private var primaryRttMs = 0L

        private fun staggerMs(): Long =
            if (primaryRttMs <= 0L) STAGGER_MIN_MS
            else (primaryRttMs * 2).coerceIn(STAGGER_MIN_MS, STAGGER_MAX_MS)

        /** 一个可复用的 UDP socket 的最长寿命，以及最多复用多少次。 */
        private const val SOCKET_TTL_MS = 30_000L
        private const val SOCKET_MAX_USES = 64
    }

    /**
     * 每个调用线程复用一个 UDP socket。
     *
     * 原来是「每个查询 `new DatagramSocket()` + `protect()` + `close()`」：分配 fd、绑定
     * 随机端口、一次 ioctl、再释放，四个系统调用全在每一条转发查询的热路径上。
     * 12 条转发线程各留一个 socket，用完放回线程本地（[ThreadLocal]）下次接着用。
     *
     * 端口随机性保留：每个 socket 只活 [SOCKET_TTL_MS]（30 秒）或最多用 [SOCKET_MAX_USES]
     * 次（64 次）就关掉重开，换一个新的随机源端口，不是永久固定一个端口。
     *
     * 迟到应答的安全边界：复用 socket 时，上一轮没被读走的应答还躺在内核缓冲里。
     * 这里不额外做「排空」（会白等一个 1ms 超时），靠的是 receive 循环里的
     * [DnsPackets.answersQuery] —— 事务 ID、问题和 QNAME/QTYPE/QCLASS 全对上才认，
     * 上一轮的残留包一律 `continue` 跳过。最坏情况是同一个客户端用同一个 ID 重传同一
     * 个问题，那本来就是同一条问题的答案，不算错配。
     */
    private class Pooled(val socket: DatagramSocket, val bornAt: Long, var uses: Int)

    private val sockPool = ThreadLocal<Pooled>()

    private fun borrowSocket(): Pooled {
        val now = System.currentTimeMillis()
        val cur = sockPool.get()
        if (cur != null) {
            if (now - cur.bornAt < SOCKET_TTL_MS && cur.uses < SOCKET_MAX_USES) {
                cur.uses++
                return cur
            }
            // 到期/用够次数：关掉换新的源端口（保住源端口随机性）
            runCatching { cur.socket.close() }
            sockPool.remove()
        }
        val s = DatagramSocket()
        try {
            protectUdp(s)
        } catch (t: Throwable) {
            runCatching { s.close() }
            throw t
        }
        val fresh = Pooled(s, now, 1)
        sockPool.set(fresh)
        return fresh
    }

    /** 查询过程里出现意外异常时把 socket 丢掉重开，别把状态不明的半死 socket 留在池里。 */
    private fun discardSocket(p: Pooled) {
        runCatching { p.socket.close() }
        sockPool.remove()
    }

    fun query(
        payload: ByteArray,
        servers: List<InetAddress>,
        timeoutMs: Int = 4000,
        port: Int = 53
    ): ByteArray? {
        if (servers.isEmpty()) return null
        val pooled = borrowSocket()
        val socket = pooled.socket
        try {
            // 4096 而不是 1500：客户端在 EDNS 里声明的 buffer 通常已经被压到 1232，
            // 但上游不一定守规矩。缓冲太小的话超长应答会被就地截断，我们拿到的是一段
            // 残缺报文，既不能回给客户端、又会被当成正常应答缓存起来。
            val buf = ByteArray(4096)
            val startedAt = System.currentTimeMillis()
            val deadline = startedAt + timeoutMs
            var next = 0            // 下一个要发的上游
            var sent = 0            // 真正发出去的份数
            var lastSendAt = 0L     // 上一份发出的时刻
            // 上游回的「问不了」（SERVFAIL / REFUSED / NOTIMP）。手里先存着：
            // 后备上游还有没问的就继续问，实在没人给正常答案才拿它交差。
            var lastFailure: ByteArray? = null
            // 失败已经到手、所有上游也都发过了之后，还愿意为「别人可能正在路上」等多久。
            // 直接 return 会白白丢掉「主上游秒回 SERVFAIL、后备 300ms 后才答上来」这个
            // 最常见的组合；一直等到 deadline 又变成「明明有失败还要干等 4 秒」。
            var stopAt = deadline
            while (true) {
                val now = System.currentTimeMillis()
                if (now >= stopAt) return lastFailure

                val stagger = staggerMs()
                // 第一份立刻发；之后每过 stagger 才追加一份，直到发完
                if (next < servers.size && (next == 0 || now - lastSendAt >= stagger)) {
                    val dst = InetSocketAddress(servers[next], port)
                    next++
                    if (runCatching { socket.send(DatagramPacket(payload, payload.size, dst)) }.isSuccess) {
                        sent++
                    } else if (next >= servers.size && sent == 0) {
                        // 一个都没发出去（没有网络 / 地址不可达），没必要干等
                        return null
                    }
                    lastSendAt = System.currentTimeMillis()
                    continue
                }

                val wait = if (next < servers.size) {
                    stagger - (now - lastSendAt)
                } else {
                    stopAt - now
                }
                socket.soTimeout = wait.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                try {
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    // 同一个 socket 问了多个上游：只认问过的地址、对得上的端口、够长的包，
                    // 而且应答的事务 ID 与问题段必须和发出的查询一致（防缓存投毒）。
                    if (resp.length >= 12 && resp.port == port &&
                        servers.any { it == resp.address }
                    ) {
                        val answer = buf.copyOf(resp.length)
                        if (!DnsPackets.answersQuery(payload, answer)) {
                            // 对不上就当没收到：既不能回给客户端，更不能进缓存
                            continue
                        }
                        // 回的是 SERVFAIL / REFUSED / NOTIMP：这**不是**这个域名的答案，
                        // 只是这一家此刻答不了（被限流、线路抖动、上游自己在抽风）。
                        //
                        // 原样 return 有两个连锁后果，而且都不报错：
                        //  1) 后备上游**永远不会被问** —— 延迟竞速恰好在这时候失效，
                        //     用户看着 SERVFAIL，明明配了三个上游；
                        //  2) 这份失败会被当成「主上游的正常 RTT」记进 EMA，把拦截间隔
                        //     从 200ms 拖到 1s，之后每一次未命中都白白多等一截。
                        // 所以失败只记账不交差：还有上游没发出去就继续等它。
                        if (DnsPackets.isUpstreamFailure(answer)) {
                            lastFailure = answer
                            // 还有没发出去的上游：继续，到点自然会把它发出去
                            if (next < servers.size) continue
                            // 只配了一个上游：没有别人可等，立刻交差，别白等这 600ms
                            if (servers.size <= 1) return answer
                            // 全问完了：给其余上游一个很短的宽限再交差
                            stopAt = minOf(deadline, System.currentTimeMillis() + FAILURE_GRACE_MS)
                            continue
                        }
                        // 只有「第一份就答上来」才算主上游的 RTT；切换得来的延迟不算
                        if (next == 1) {
                            val rtt = System.currentTimeMillis() - startedAt
                            primaryRttMs = if (primaryRttMs <= 0L) rtt
                            else (primaryRttMs * 3 + rtt) / 4
                        }
                        return answer
                    }
                } catch (_: SocketTimeoutException) {
                    // 到点没回：下一轮把后备发出去，或者预算已经用完
                } catch (_: Exception) {
                    return lastFailure
                }
            }
        } catch (t: Throwable) {
            // 意外异常（不是超时/不可达，那些在循环里已经吞掉了）：扔掉这个 socket 重开
            discardSocket(pooled)
            throw t
        }
    }

    /** DNS over TCP（RFC 1035 的 2 字节长度前缀）。客户端回退到 TCP 时用。 */
    fun queryTcp(
        payload: ByteArray,
        servers: List<InetAddress>,
        timeoutMs: Int = 6000,
        port: Int = 53
    ): ByteArray? {
        if (servers.isEmpty()) return null
        val deadline = System.currentTimeMillis() + timeoutMs
        // 与 UDP 那条路一致：SERVFAIL / REFUSED 不是答案，先记下来接着问下一家。
        var lastFailure: ByteArray? = null
        for (i in servers.indices) {
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left <= 0) return lastFailure
            // 剩余预算均分：第一个上游不能把整条预算吃光
            val budget = (left / (servers.size - i)).coerceAtLeast(300)
            val socket = Socket()
            try {
                protectTcp(socket)
                socket.connect(InetSocketAddress(servers[i], port), budget)
                socket.soTimeout = budget
                val out = socket.getOutputStream()
                val framed = ByteArray(2 + payload.size)
                framed[0] = (payload.size shr 8).toByte()
                framed[1] = payload.size.toByte()
                System.arraycopy(payload, 0, framed, 2, payload.size)
                out.write(framed)
                out.flush()

                val input = socket.getInputStream()
                val hdr = ByteArray(2)
                if (!readFully(input, hdr)) continue
                val len = ((hdr[0].toInt() and 0xFF) shl 8) or (hdr[1].toInt() and 0xFF)
                if (len < 12) continue
                val resp = ByteArray(len)
                if (!readFully(input, resp)) continue
                // TCP 有连接握手，投毒风险低，但同样校验一遍：
                // 万一中途被代理替换应答，也不能把错域名塞进缓存。
                if (!DnsPackets.answersQuery(payload, resp)) continue
                // 这家答不了就换下一家，别把 SERVFAIL 当成「所有上游都问不到」
                if (DnsPackets.isUpstreamFailure(resp)) {
                    lastFailure = resp
                    continue
                }
                return resp
            } catch (_: Exception) {
            } finally {
                runCatching { socket.close() }
            }
        }
        return lastFailure
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var off = 0
        while (off < target.size) {
            val n = input.read(target, off, target.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }
}

/** 订阅：下载、落盘、统计条数。文件放在 filesDir/filters/<id>.txt。 */
object SubStore {

    /** 签名文件与规则文件同目录、同名加后缀。 */
    const val SIG_SUFFIX = ".sig"

    fun fileFor(ctx: Context, sub: SubEntry): File =
        File(File(ctx.filesDir, "filters"), "${sub.id}.txt")

    fun sigFileFor(ruleFile: File): File = File(ruleFile.parentFile, ruleFile.name + SIG_SUFFIX)

    /** 读某个 URL 的原始字节（签名文件是二进制，不能按文本读）。 */
    fun fetchBytes(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AdShield-DNS/" + DnsInfo.VERSION_NAME)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 读本地缓存并验签。文件缺失、没有签名、签名对不上都返回 null，
     * 调用方应退回随包副本，绝不用未经校验的内容。
     */
    fun loadVerified(ctx: Context, sub: SubEntry): String? {
        val f = runCatching { fileFor(ctx, sub) }.getOrNull() ?: return null
        if (!f.exists()) return null
        val raw = runCatching { f.readBytes() }.getOrNull() ?: return null
        val sig = runCatching { sigFileFor(f).readBytes() }.getOrNull() ?: return null
        if (!RuleVerify.verify(raw, sig)) {
            // 自愈：正文和签名是两次独立的原子写，中间被杀/断电就会留下「新正文+旧签名」。
            // 以前这一对错位会永久卡住 —— 下次下载 contentChanged=false、sig 文件又存在，
            // 于是什么都不写，每次启动都验不过、永远退回 assets。删掉签名后，
            // 下次下载 needSig 为真，正文与签名会一起重写。
            runCatching { sigFileFor(f).delete() }
            return null
        }
        return raw.toString(Charsets.UTF_8)
    }

    fun loadAll(ctx: Context, subs: List<SubEntry>): List<String> = loadTagged(ctx, subs).map { it.second }

    /**
     * 带来源的批量加载：返回 (订阅, 规则正文)。
     *
     * 文件缺失的订阅会被跳过 —— 所以引擎不能按 `subs` 的下标去认人，
     * 必须用这里返回的订阅 id 建标签，否则删过缓存的订阅会让后面的命中全记到邻居头上。
     */
    fun loadTagged(ctx: Context, subs: List<SubEntry>): List<Pair<SubEntry, String>> =
        subs.mapNotNull { s ->
            val f = fileFor(ctx, s)
            if (!f.exists()) return@mapNotNull null
            runCatching { s to f.readText() }.getOrNull()
        }

    /** 同步下载单条订阅；返回条数、更新前条数、内容是否变化，失败抛异常。 */
    fun download(ctx: Context, sub: SubEntry): SubDownload {
        val conn = (URL(sub.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AdShield-DNS/" + DnsInfo.VERSION_NAME)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val text = conn.inputStream.bufferedReader().use { it.readText() }

            // 内置策略是全网共享的一条规则源，只接受发布者私钥签过的正文。
            // 验不过直接失败，正文不进缓存，旧副本继续用。用户自建订阅不做强制验签。
            val signed = sub.id == BuiltinRules.ID
            var sigBytes: ByteArray? = null
            if (signed) {
                val got = runCatching { fetchBytes(sub.url + SIG_SUFFIX) }.getOrNull()
                if (got == null || !RuleVerify.verify(text.toByteArray(), got)) {
                    error("签名校验失败，未采用这次下载")
                }
                sigBytes = got
            }

            val f = fileFor(ctx, sub)
            val old = if (f.exists()) runCatching { f.readText() }.getOrDefault("") else ""
            val before = if (old.isEmpty()) 0 else countRules(old)
            val newCount = countRules(text)
            // 内容是否要落盘：看规则条目指纹（注释、空行、顺序差异不算）
            val contentChanged = ruleSignature(old) != ruleSignature(text)
            val needSig = signed && !sigFileFor(f).exists()
            if (contentChanged || needSig) {
                // 先写临时文件再整体换名。直接覆盖的话，写到一半进程被杀就会留下半份规则，
                // 而用户订阅不做验签，下次启动照样加载，界面上还看不出来。
                writeAtomic(f, text)
                if (sigBytes != null) writeAtomic(sigFileFor(f), sigBytes)
            }
            // 给用户看的「有没有变化」：只看规则条数增减。
            // 云盘/CDN 直链每次返回的字节可能带随机 token，按字节判会次次误报。
            return SubDownload(newCount, before, newCount != before)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 原子落盘：先写同目录的 `.tmp`，再整体 rename 覆盖目标。
     *
     * 同文件系统内的 rename 是原子的（POSIX），所以外部要么看到旧文件、要么看到新文件，
     * 不会出现「写了一半」的中间态。rename 失败（少数机型 / 目标被占用）时退回直接写。
     */
    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        // 临时文件名带线程号：内置策略的「更新」和「更新全部」可能并发跑同一个目标，
        // 共用一个 .tmp 会让两边的字节交错，rename 之后留下一个内容被拼坏的文件。
        // rename 本身是原子的，各写各的临时文件、最后一个胜出就没有中间态。
        val tmp = File(target.parentFile, target.name + ".tmp." + Thread.currentThread().id)
        val ok = runCatching {
            tmp.writeBytes(bytes)
            tmp.renameTo(target)
        }.getOrDefault(false)
        if (!ok) {
            runCatching { tmp.delete() }
            target.writeBytes(bytes)
        }
    }

    private fun writeAtomic(target: File, text: String) = writeAtomic(target, text.toByteArray())

    /**
     * 把「下载时用过的列表」里的结果合并回「现在的最新列表」。
     *
     * 一轮更新可能要几十秒，这期间用户完全可能去订阅页加一条或删一条。直接拿开始时的
     * 快照回写就会把这段改动全抹掉。这里只按 id 覆盖两个下载结果字段，其余一律以
     * [latest] 为准：期间新加的订阅没有下载结果，原样保留；期间删掉的 subscribe 在
     * [latest] 里已经不存在，也就不会被合并回来。
     */
    fun mergeInto(latest: List<SubEntry>, downloaded: List<SubEntry>): List<SubEntry> {
        if (downloaded.isEmpty()) return latest
        val byId = downloaded.associateBy { it.id }
        return latest.map { s ->
            val d = byId[s.id] ?: return@map s
            s.copy(count = d.count, updatedAt = d.updatedAt)
        }
    }

    /** 规则指纹：去掉注释、空行，按行去空白后排序拼起来。 */
    fun ruleSignature(text: String): String =
        text.lineSequence()
            .map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotEmpty() && !it.startsWith("!") && !it.startsWith("#") }
            .sorted()
            .joinToString("\n")

    fun countRules(text: String): Int {
        var n = 0
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("#")) return@forEach
            if (line.contains("##")) return@forEach
            n++
        }
        return n
    }

    /**
     * 后台刷新所有订阅，回调在子线程。
     * onDone(有变更的条数, 无变化的条数, 失败的条数)。
     */
    fun refreshAll(
        ctx: Context,
        subs: List<SubEntry>,
        onEach: (SubUpdate) -> Unit,
        onDone: (Int, Int, Int) -> Unit
    ) {
        thread(name = "sub-refresh") {
            var changed = 0
            var unchanged = 0
            var fail = 0
            try {
                subs.forEach { s ->
                    val r = runCatching { download(ctx, s) }
                    if (r.isSuccess) {
                        val d = r.getOrThrow()
                        s.count = d.count
                        if (d.changed) {
                            s.updatedAt = System.currentTimeMillis()
                            changed++
                        } else {
                            unchanged++
                        }
                        onEach(SubUpdate(s, true, d.before, d.count, d.changed, null))
                    } else {
                        fail++
                        onEach(
                            SubUpdate(
                                s, false, s.count, s.count, false,
                                r.exceptionOrNull()?.message ?: "失败"
                            )
                        )
                    }
                }
                // 只要成功拉到过就算「检查过一次」，否则自动更新会一直重复拉
                if (changed + unchanged > 0) Prefs.lastUpdateAll = System.currentTimeMillis()
            } catch (_: Throwable) {
                // 单个订阅的失败上面已经兜住了，这里防的是回调本身抛异常。
                // onDone 必须调用：调用方靠它把「正在自动更新」的标志放回去，
                // 漏一次就再也不会自动更新了。
            } finally {
                onDone(changed, unchanged, fail)
            }
        }
    }
}
