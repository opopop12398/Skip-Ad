package li.gkd.app.dns

import java.net.InetAddress

/**
 * DNS 报文与 IPv4/UDP 封装。
 * 只处理标准查询（QDCOUNT=1、无 EDNS 特殊处理），这覆盖了手机系统解析器与绝大多数 App。
 */
object DnsPackets {

    /**
     * 启动自检用的探测域名后缀。
     *
     * `.invalid` 是 RFC 2606 保留后缀，上游必定回 NXDOMAIN，不会污染真实域名；
     * 带这个后缀的查询不进统计也不进日志（见 [Stats.onQuery]），它是链路探针，不是用户查询。
     */
    const val SELFTEST_SUFFIX = ".selftest.invalid"

    /**
     * 构造一条最小的标准查询：QDCOUNT=1、RD=1、QTYPE 默认 A、QCLASS=IN、无 EDNS。
     *
     * 只给自检和单测用。真实流量是客户端自己的报文，不存在二次构造。
     */
    fun buildQuery(name: String, id: Int, qtype: Int = 1): ByteArray {
        val labels = name.trim('.').split('.').filter { it.isNotEmpty() }
        var size = 12 + 1 + 4
        labels.forEach { size += 1 + it.length }
        val out = ByteArray(size)
        out[0] = (id ushr 8).toByte()
        out[1] = id.toByte()
        out[2] = 0x01 // RD：递归查询
        out[3] = 0
        out[5] = 1 // QDCOUNT
        var p = 12
        labels.forEach { label ->
            out[p++] = label.length.toByte()
            label.forEach { out[p++] = it.code.toByte() }
        }
        out[p++] = 0
        out[p++] = (qtype ushr 8).toByte()
        out[p++] = qtype.toByte()
        out[p++] = 0
        out[p] = 1 // QCLASS=IN
        return out
    }

    /**
     * 命中规则时怎么答复客户端。
     *
     * 三种都对广告域名「不给可用 IP」，区别只在客户端怎么理解这个空结果：
     *  - [NXDOMAIN]：域名不存在（终态）。最省事，但有些 SDK 会当成网络故障去重试/降级。
     *    回复带一条 SOA 到 authority 段（RFC 2308 §5），客户端据此做 15 秒负缓存；
     *  - [ZERO]：域名存在，A 记录是 0.0.0.0。客户端会去连 0.0.0.0，立刻被拒；
     *  - [NODATA]：NOERROR + 空 ANSWER + SOA（RFC 2308）。域名存在、只是没有这条记录，
     *    最温和，也最像「这个域名本来就没配」。SOA 里的 TTL/MINIMUM 顺便让客户端做负缓存，
     *    60 秒内不再来问同一个域名。
     *
     * 默认仍是 [NXDOMAIN]：改动最小、行为最可预期，另外两种由用户在设置里自己选。
     */
    enum class BlockMode {
        NXDOMAIN, ZERO, NODATA;

        companion object {
            /** 偏好里存的是字符串（备份格式也用这一套），解析不认识的值为默认。 */
            fun of(raw: String?): BlockMode = when (raw) {
                "zero" -> ZERO
                "nodata" -> NODATA
                else -> NXDOMAIN
            }

            fun keyOf(mode: BlockMode): String = when (mode) {
                NXDOMAIN -> "nxdomain"
                ZERO -> "zero"
                NODATA -> "nodata"
            }
        }
    }

    data class Query(
        val id: Int,
        val name: String,
        val questionEnd: Int,
        /** 查询里带 OPT（EDNS0）。带的话应答也必须带一条，否则严格解析器会认为应答不合法。 */
        val hasOpt: Boolean = false,
        /** 客户端在 OPT 里声明的 UDP 载荷上限，只在 [hasOpt] 为真时有意义。 */
        val optSize: Int = 0,
        /**
         * 客户端在 OPT 里置了 DNSSEC OK 位。
         *
         * 缓存 key 必须带上它：同一域名先被不带 DO 的查询缓存，后面带 DO 的客户端
         * 会拿到一份没有 RRSIG 的应答，自己做 DNSSEC 校验的 App 会判成 bogus；
         * 反过来则白白多塞一堆 RRSIG。
         */
        val dnssecOk: Boolean = false,
        /**
         * 查询类别（QCLASS）。缓存 key 必须带上它：同名的 CH/HS 查询（`dig CH TXT
         * version.bind` 一类）与 IN 查询是两套命名空间，混在一个 key 里会互相污染。
         * 绝大多数查询都是 IN(1)，但丢掉这一位等于把类别当成常量，属于硬编码假设。
         */
        val qclass: Int = 1
    )

    /** 解析 DNS 查询的 QNAME；失败返回 null。 */
    fun parseQuery(data: ByteArray, offset: Int, length: Int): Query? {
        if (length < 12) return null
        val qd = ((data[offset + 4].toInt() and 0xFF) shl 8) or (data[offset + 5].toInt() and 0xFF)
        if (qd != 1) return null
        val flags = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
        if ((flags and 0x8000) != 0) return null // 不是查询
        if (((flags shr 11) and 0xF) != 0) return null // 非标准查询

        val sb = StringBuilder()
        var pos = offset + 12
        val end = offset + length
        var jumps = 0
        var cur = pos
        while (true) {
            if (cur >= end) return null
            val len = data[cur].toInt() and 0xFF
            if (len == 0) {
                cur++
                break
            }
            if (len and 0xC0 == 0xC0) return null // 查询里不该有指针
            if (len > 63 || cur + 1 + len > end) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until len) sb.append((data[cur + 1 + i].toInt() and 0xFF).toChar())
            cur += 1 + len
            jumps++
            if (jumps > 128) return null
        }
        // 跳过 QTYPE + QCLASS
        val questionEnd = cur + 4
        if (questionEnd > end) return null
        val id = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        // QCLASS 紧跟在 QTYPE 后面（questionEnd 已含这 4 个字节，越界检查在上面）
        val qclass = ((data[questionEnd - 2].toInt() and 0xFF) shl 8) or
            (data[questionEnd - 1].toInt() and 0xFF)
        val opt = scanOpt(data, offset, questionEnd, end)
        return Query(
            id, sb.toString().lowercase(), questionEnd,
            opt.first, opt.second, opt.third, qclass
        )
    }

    /**
     * 扫出查询里的 OPT 信息：(有没有 OPT, UDP 载荷上限, DO 位)。
     *
     * p 指向 OPT 记录的 TYPE 字段，所以 CLASS 在 p+2（那就是 UDP 载荷），
     * TTL 在 p+4..p+7，其中 p+6 的最高位就是 DNSSEC OK。
     */
    private fun scanOpt(data: ByteArray, offset: Int, questionEnd: Int, end: Int): Triple<Boolean, Int, Boolean> {
        val p = findOpt(data, offset, questionEnd, end)
        if (p < 0) return Triple(false, 0, false)
        val doBit = p + 6 < end && (data[p + 6].toInt() and 0x80) != 0
        return Triple(true, u16(data, p + 2), doBit)
    }

    /**
     * 判断一份上游应答是否真的对应这份查询。
     *
     * 只看「来源是问过的 IP + 端口对得上」是不够的：单 socket 向多个上游竞速时，
     * 同一端口收到的一切数据包都会被当成应答。能伪造上游源地址的攻击者只要猜中
     * 16 位临时端口，就能往缓存里塞任意域名的解析结果（缓存投毒）。
     *
     * 这里比对三样东西：事务 ID、QR 位（必须是应答）、以及完整的 QNAME/QTYPE/QCLASS。
     * QNAME 按 DNS 规范忽略大小写；问题段里不允许出现压缩指针，遇到就判不匹配。
     */
    fun answersQuery(query: ByteArray, resp: ByteArray): Boolean {
        if (query.size < 12 || resp.size < 12) return false
        if (query[0] != resp[0] || query[1] != resp[1]) return false
        if (resp[2].toInt() and 0x80 == 0) return false // 不是应答

        val qd = ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF)
        val rd = ((resp[4].toInt() and 0xFF) shl 8) or (resp[5].toInt() and 0xFF)
        if (qd != rd) return false

        var p = 12
        var i = 12
        var labels = 0
        while (true) {
            if (p >= query.size || i >= resp.size) return false
            val qlen = query[p].toInt() and 0xFF
            val rlen = resp[i].toInt() and 0xFF
            if (qlen and 0xC0 == 0xC0 || rlen and 0xC0 == 0xC0) return false
            if (qlen != rlen) return false
            if (qlen == 0) {
                p++
                i++
                break
            }
            if (p + 1 + qlen > query.size || i + 1 + rlen > resp.size) return false
            for (k in 0 until qlen) {
                if (lowerAscii(query[p + 1 + k]) != lowerAscii(resp[i + 1 + k])) return false
            }
            p += 1 + qlen
            i += 1 + rlen
            if (++labels > 128) return false
        }
        // QTYPE + QCLASS，必须逐字节一致
        if (p + 4 > query.size || i + 4 > resp.size) return false
        for (k in 0 until 4) if (query[p + k] != resp[i + k]) return false
        return true
    }

    private fun lowerAscii(b: Byte): Int {
        val v = b.toInt() and 0xFF
        return if (v in 65..90) v + 32 else v
    }

    private fun u16(d: ByteArray, p: Int): Int =
        ((d[p].toInt() and 0xFF) shl 8) or (d[p + 1].toInt() and 0xFF)

    /**
     * 定位 OPT 记录，返回它的 **type 字段偏移**（没有则 -1）。
     *
     * 这个偏移后面两个字节就是 OPT 的 CLASS —— 按 RFC 6891 它装的是「客户端能收多大的
     * UDP 应答」。转发前要按 tun 的 MTU 把它压下来，所以这里必须给出位置，不能只回布尔。
     *
     * 先按 ANCOUNT + NSCOUNT 跳过 answer / authority 段：查询报文里这两个计数通常是 0
     * （循环一次都不进），但畸形报文或特殊查询会带上，不跳就会把它们的数据当成 additional
     * 解析，随便一个字节都能被读成「OPT」。
     */
    private fun findOpt(data: ByteArray, offset: Int, questionEnd: Int, end: Int): Int {
        if (end - offset < 12) return -1
        val ar = u16(data, offset + 10)
        if (ar <= 0) return -1
        var pos = questionEnd
        var skip = u16(data, offset + 6) + u16(data, offset + 8)
        while (skip-- > 0) {
            pos = readRr(data, pos, end)?.second ?: return -1
        }
        var left = ar
        while (left-- > 0) {
            val rr = readRr(data, pos, end) ?: return -1
            if (u16(data, rr.first) == 41) return rr.first
            pos = rr.second
        }
        return -1
    }

    /** 读一条 RR：返回 (type 字段偏移, 下一条记录的起始偏移)；越界或畸形返回 null。 */
    private fun readRr(data: ByteArray, pos: Int, end: Int): Pair<Int, Int>? {
        var p = pos
        var guard = 0
        // 跳过 owner name：可能是一串标签，也可能是压缩指针
        while (p < end) {
            val len = data[p].toInt() and 0xFF
            if (len == 0) {
                p++
                break
            }
            if (len and 0xC0 == 0xC0) {
                p += 2
                break
            }
            if (len > 63) return null
            p += 1 + len
            if (++guard > 128) return null
        }
        // type(2) + class(2) + ttl(4) + rdlength(2)
        if (p + 10 > end) return null
        val next = p + 10 + u16(data, p + 8)
        if (next > end) return null
        return p to next
    }

    /**
     * 把查询里 OPT 声明的 UDP 上限压到 [max]；不必改（没有 OPT 或本来就够小）时返回 null。
     *
     * 为什么要压：客户端声明 4096 时上游可能真回一个三千多字节的应答，包成 IP 包就是
     * 3KB，而 tun 的 MTU 是 1500 —— 这样的包写进去会被内核直接丢掉，客户端只能干等到
     * 超时（默认 5 秒）再重试。压到 1232 之后上游要么在 1232 内答完，要么自己回 TC=1
     * 让客户端改走 TCP，两条路都是通的。这也是 dnsmasq / Unbound 这类转发器的标准做法。
     *
     * 返回 null 而不是原数组，是为了让不需要改的那条路（绝大多数查询）零分配。
     */
    fun clampEdnsSize(query: ByteArray, questionEnd: Int, max: Int = EDNS_UDP_SIZE): ByteArray? {
        val p = findOpt(query, 0, questionEnd, query.size)
        if (p < 0) return null
        if (u16(query, p + 2) <= max) return null
        val out = query.copyOf()
        out[p + 2] = (max shr 8).toByte()
        out[p + 3] = max.toByte()
        return out
    }

    /** 单个 IP 报文能装的 DNS 负载上限：MTU 1500 − IPv4 头(20) − UDP 头(8)。 */
    const val MAX_UDP_DNS = 1472

    /**
     * 只带问题段的截断应答（TC=1），让客户端改用 TCP 重问。
     *
     * UDP 装不下的应答不能就这么丢：客户端收不到任何回应，会一直等到自己的超时，
     * 表现就是「这个网站要转好几秒才开」。标上 TC 之后它会立刻用 TCP 再来一次，
     * 而 TCP 那边没有 MTU 限制。
     */
    fun buildTruncated(query: ByteArray, queryOffset: Int, questionEnd: Int, hasOpt: Boolean): ByteArray {
        val questionLen = questionEnd - queryOffset
        val optLen = if (hasOpt) OPT_LEN else 0
        val out = ByteArray(questionLen + optLen)
        out[0] = query[queryOffset]
        out[1] = query[queryOffset + 1]
        // QR=1 + TC=1 + RD 沿用；低字节 RA=1，rcode=0（不是错误，只是「装不下」）
        out[2] = (0x82 or (query[queryOffset + 2].toInt() and 0x01)).toByte()
        out[3] = 0x80.toByte()
        out[4] = 0
        out[5] = 1 // QDCOUNT
        out[6] = 0
        out[7] = 0 // ANCOUNT
        out[8] = 0
        out[9] = 0 // NSCOUNT
        out[10] = 0
        out[11] = if (optLen > 0) 1 else 0 // ARCOUNT
        System.arraycopy(query, queryOffset + 12, out, 12, questionLen - 12)
        if (optLen > 0) putOpt(out, questionLen)
        return out
    }

    /** 写一条不带选项的空 OPT，返回写完后的偏移。 */
    private fun putOpt(out: ByteArray, at: Int): Int {
        var p = at
        out[p++] = 0 // name = 根
        out[p++] = 0
        out[p++] = 41 // OPT
        out[p++] = (EDNS_UDP_SIZE shr 8).toByte()
        out[p++] = EDNS_UDP_SIZE.toByte()
        out[p++] = 0 // extended rcode
        out[p++] = 0 // version
        out[p++] = 0
        out[p++] = 0 // flags
        out[p++] = 0
        out[p++] = 0 // 无选项
        return p
    }

    /**
     * 生成应答。questionEnd 是相对 data 起点的偏移（含 QTYPE/QCLASS 之后）。
     * rcode: 0=NOERROR 3=NXDOMAIN 2=SERVFAIL
     */
    fun buildResponse(
        query: ByteArray,
        queryOffset: Int,
        questionEnd: Int,
        rcode: Int,
        zeroAddress: Boolean
    ): ByteArray {
        val questionLen = questionEnd - queryOffset
        val answerLen = if (zeroAddress && rcode == 0) 16 else 0
        // questionLen 已经把 12 字节头算进去了
        val out = ByteArray(questionLen + answerLen)
        // ID
        out[0] = query[queryOffset]
        out[1] = query[queryOffset + 1]
        // flags: QR=1, RD 沿用, RA=1, rcode
        out[2] = (0x80 or (query[queryOffset + 2].toInt() and 0x01)).toByte()
        out[3] = (0x80 or (rcode and 0x0F)).toByte()
        // QDCOUNT=1
        out[4] = 0
        out[5] = 1
        // ANCOUNT
        out[6] = 0
        out[7] = if (answerLen > 0) 1 else 0
        // NSCOUNT / ARCOUNT = 0
        System.arraycopy(query, queryOffset + 12, out, 12, questionLen - 12)
        if (answerLen > 0) {
            var p = questionLen
            out[p++] = 0xC0.toByte()
            out[p++] = 0x0C.toByte()
            out[p++] = 0
            out[p++] = 1 // A
            out[p++] = 0
            out[p++] = 1 // IN
            out[p++] = 0
            out[p++] = 0
            out[p++] = 0
            out[p++] = 60 // TTL 60s
            out[p++] = 0
            out[p++] = 4
            // 0.0.0.0
            out[p++] = 0
            out[p++] = 0
            out[p++] = 0
            out[p] = 0
        }
        return out
    }

    /** SOA 记录总长：owner(2) + type(2) + class(2) + ttl(4) + rdlen(2) + RDATA(22)。 */
    private const val SOA_LEN = 34

    /** OPT 记录总长：name(1) + type(2) + class(2) + ttl(4) + rdlen(2)，不带选项。 */
    private const val OPT_LEN = 11

    /** NODATA 的负缓存时长（秒）。SOA 的 TTL 与 MINIMUM 都设它，客户端取两者的较小值。 */
    private const val NEG_TTL = 60

    /**
     * NXDOMAIN 的负缓存时长（秒）。
     *
     * 以前 NXDOMAIN 回复里只有问题段：没有 SOA，解析器就无从判断「这个不存在能信多久」
     * （RFC 2308 §5：负应答的缓存时长 = min(SOA.TTL, SOA.MINIMUM)），于是干脆不缓存。
     * 后果是一个被拦的域名在页面加载期间每查一次就来问一次，一路问进 VPN 再原样回一遍；
     * 有些 SDK 还有重试循环，几秒钟能刷几十次。带一条 15 秒的 SOA 之后，同一个域名
     * 在这 15 秒里由客户端自己回答，不再进管线。
     *
     * 取 15 秒而不是 NODATA 的 60：NXDOMAIN 是硬结论（域名不存在），万一规则误伤，
     * 用户要等的时间应该尽量短 —— 15 秒足够盖住一屏广告的加载窗口，又不至于让误拦
     * 久久不放。
     */
    private const val NEG_TTL_NXDOMAIN = 15

    /**
     * 按 [mode] 构造「这个域名不给地址」的应答。[buildResponse] 是它的简化版
     * （只支持 NXDOMAIN / 0.0.0.0 / SERVFAIL，转发失败等场景还在用）。
     *
     * 与旧实现的三点差别：
     *  1. [BlockMode.NODATA] 和 [BlockMode.NXDOMAIN] 都会带一条 SOA 到 authority 段，
     *     客户端据此做负缓存（时长见 [NEG_TTL] / [NEG_TTL_NXDOMAIN]）；
     *  2. 查询带 OPT（EDNS0）时回一条空 OPT —— 按 RFC 6891，带了 EDNS 的查询
     *     期望应答里也有 OPT，缺了有些严格解析器会直接丢掉这个应答；
     *  3. [BlockMode.ZERO] 的 A/AAAA 记录跟着查询的 QTYPE 走，不再固定回 A；
     *     其它 QTYPE（HTTPS/SVCB/TXT/MX…）没有「零地址」这个概念，统一回空答加 SOA
     *     （即 NODATA），不再把一条 A 记录塞进类型对不上的应答里。
     *
     * owner name 用压缩指针指回查询里的 QNAME，偏移按 [queryOffset] 算。
     */
    fun buildBlocked(
        query: ByteArray,
        queryOffset: Int,
        questionEnd: Int,
        mode: BlockMode,
        hasOpt: Boolean,
        qtype: Int = 1
    ): ByteArray {
        val questionLen = questionEnd - queryOffset
        // ZERO 模式得回与查询同类型的空地址：AAAA 查询拿到一条 A 记录，客户端会当没答。
        // 只有 A / AAAA 才有「零地址」这种写法；HTTPS(65)、SVCB(64)、TXT(16) 这类查询
        // 在 ZERO 模式下以前也套进这条分支，回了一条 type=A 的 0.0.0.0 —— 问题段问的是
        // HTTPS，答案段给的却是 A，类型对不上的应答严格解析器会当畸形包丢掉。
        // 这些类型统一按 NODATA 收尾（NOERROR + 空答案 + SOA），与用户选 NODATA 时一致。
        val aaaa = qtype == 28
        val zeroAddr = mode == BlockMode.ZERO && (qtype == 1 || qtype == 28)
        val answerLen = if (zeroAddr) (if (aaaa) 28 else 16) else 0
        // NXDOMAIN / NODATA 也要带 SOA：没有它解析器不会缓存负应答（RFC 2308 §5），
        // 同一个被拦的域名每次加载都要重问一遍。ZERO 模式的 A/AAAA 本来就不进负缓存，
        // 只有它不带 SOA；ZERO 下改成 NODATA 的那些类型照 NODATA 带上。
        val authLen = if (mode == BlockMode.ZERO && zeroAddr) 0 else SOA_LEN
        val negTtl = if (mode == BlockMode.NXDOMAIN) NEG_TTL_NXDOMAIN else NEG_TTL
        val optLen = if (hasOpt) OPT_LEN else 0
        val out = ByteArray(questionLen + answerLen + authLen + optLen)

        out[0] = query[queryOffset]
        out[1] = query[queryOffset + 1]
        // QR=1, RD 沿用, RA=1, RCODE（只有 NXDOMAIN 是 3）
        out[2] = (0x80 or (query[queryOffset + 2].toInt() and 0x01)).toByte()
        out[3] = (0x80 or (if (mode == BlockMode.NXDOMAIN) 3 else 0)).toByte()
        out[4] = 0
        out[5] = 1 // QDCOUNT
        out[6] = 0
        out[7] = if (answerLen > 0) 1 else 0 // ANCOUNT
        out[8] = 0
        out[9] = if (authLen > 0) 1 else 0 // NSCOUNT
        out[10] = 0
        out[11] = if (optLen > 0) 1 else 0 // ARCOUNT
        System.arraycopy(query, queryOffset + 12, out, 12, questionLen - 12)

        val ptr = queryOffset + 12
        val hi = (0xC0 or (ptr shr 8)).toByte()
        val lo = ptr.toByte()
        var p = questionLen

        if (answerLen > 0) {
            out[p++] = hi
            out[p++] = lo
            out[p++] = 0
            out[p++] = if (aaaa) 28 else 1 // AAAA / A
            out[p++] = 0
            out[p++] = 1 // IN
            out[p++] = 0
            out[p++] = 0
            out[p++] = 0
            out[p++] = 60 // TTL
            out[p++] = 0
            out[p++] = if (aaaa) 16 else 4
            // 0.0.0.0 / :: —— ByteArray 初值就是 0，跳过 rdlength 个字节即可
            p += if (aaaa) 16 else 4
        }

        if (authLen > 0) {
            out[p++] = hi
            out[p++] = lo
            out[p++] = 0
            out[p++] = 6 // SOA
            out[p++] = 0
            out[p++] = 1 // IN
            out[p++] = 0
            out[p++] = 0
            out[p++] = 0
            out[p++] = negTtl.toByte()
            out[p++] = 0
            out[p++] = 22 // RDLENGTH
            out[p++] = 0 // MNAME = 根，1 字节，最省
            out[p++] = 0 // RNAME = 根
            p = putInt(out, p, 1) // SERIAL
            p = putInt(out, p, negTtl) // REFRESH
            p = putInt(out, p, negTtl) // RETRY
            p = putInt(out, p, negTtl) // EXPIRE
            p = putInt(out, p, negTtl) // MINIMUM
        }

        if (optLen > 0) putOpt(out, p)
        return out
    }

    /** 应答里声明自己能收的 UDP 大小。1232 是 DNS Flag Day 2020 的推荐值，不触发分片。 */
    private const val EDNS_UDP_SIZE = 1232

    private fun putInt(d: ByteArray, p: Int, v: Int): Int {
        d[p] = (v shr 24).toByte()
        d[p + 1] = (v shr 16).toByte()
        d[p + 2] = (v shr 8).toByte()
        d[p + 3] = v.toByte()
        return p + 4
    }

    /**
     * 负应答（NXDOMAIN / NODATA）的缓存时长（秒）：读 authority 段 SOA 的
     * `min(SOA.TTL, SOA.MINIMUM)`（RFC 2308 §5）。
     *
     * 找不到 SOA、报文畸形、TC=1 时返回 -1，由调用方决定保守兜底。
     * 以前不看 SOA，NXDOMAIN 固定 60 秒、NODATA 按 300 秒兜底，等于替上游决定负缓存时长：
     * 上游说「这条现在没有，60 秒后再问」，我们却可能存五分钟。
     */
    fun soaNegativeTtl(resp: ByteArray): Int {
        if (resp.size < 12) return -1
        if (u16(resp, 2) and 0x0200 != 0) return -1 // TC：不是完整应答
        val qd = u16(resp, 4)
        val an = u16(resp, 6)
        val ns = u16(resp, 8)
        if (ns <= 0) return -1
        var pos = 12
        var left = qd
        while (left-- > 0) {
            pos = skipName(resp, pos) + 4
            if (pos > resp.size) return -1
        }
        left = an
        while (left-- > 0) {
            val rr = readRr(resp, pos, resp.size) ?: return -1
            pos = rr.second
        }
        left = ns
        while (left-- > 0) {
            val rr = readRr(resp, pos, resp.size) ?: return -1
            val t = rr.first
            if (u16(resp, t) == 6) { // SOA
                // type(2)+class(2)+ttl(4)+rdlen(2) 之后是 RDATA：mname + rname + 20 字节定长
                val ttl = ((resp[t + 4].toLong() and 0xFF) shl 24) or
                    ((resp[t + 5].toLong() and 0xFF) shl 16) or
                    ((resp[t + 6].toLong() and 0xFF) shl 8) or
                    (resp[t + 7].toLong() and 0xFF)
                val rdLen = u16(resp, t + 8)
                val rdata = t + 10
                if (rdLen < 22 || rdata + rdLen > resp.size) return -1
                val m = rdata + rdLen - 4
                val minimum = ((resp[m].toLong() and 0xFF) shl 24) or
                    ((resp[m + 1].toLong() and 0xFF) shl 16) or
                    ((resp[m + 2].toLong() and 0xFF) shl 8) or
                    (resp[m + 3].toLong() and 0xFF)
                val v = minOf(ttl, minimum)
                return if (v > 3600L) 3600 else v.toInt()
            }
            pos = rr.second
        }
        return -1
    }

    /** 从应答里取最小的 TTL（秒），拿不到给 300。 */
    fun minTtl(response: ByteArray): Int {
        // 调用链目前都保证了 >= 12，但这里是 public 入口，先挡一下再按头部解析，
        // 免得将来多一个调用点就把越界异常抛到转发线程池里（那边没人接，查询会静默超时）
        if (response.size < 12) return 300
        val an = ((response[6].toInt() and 0xFF) shl 8) or (response[7].toInt() and 0xFF)
        if (an <= 0) return 300
        var pos = 12
        val qd = ((response[4].toInt() and 0xFF) shl 8) or (response[5].toInt() and 0xFF)
        repeat(qd) {
            pos = skipName(response, pos)
            pos += 4
        }
        var ttl = Int.MAX_VALUE
        // 这里必须是真正的跳出。用 repeat + return@repeat 只会跳过当前这一轮，
        // pos 没往前走，下一轮条件还是成立 —— ANCOUNT 被踩坏或应答被截断时
        // （损坏报文、恶意构造），等于原地空转最多 65535 次。
        for (i in 0 until an) {
            if (pos + 10 > response.size) break
            pos = skipName(response, pos)
            if (pos + 10 > response.size) break
            val t = ((response[pos + 4].toInt() and 0xFF) shl 24) or
                ((response[pos + 5].toInt() and 0xFF) shl 16) or
                ((response[pos + 6].toInt() and 0xFF) shl 8) or
                (response[pos + 7].toInt() and 0xFF)
            // 0 也是合法 TTL（表示「不要缓存」），跳过它会让调用方退化到 300 秒的兜底值，
            // 正好和记录本意相反
            if (t in 0 until ttl) ttl = t
            val rdlen = ((response[pos + 8].toInt() and 0xFF) shl 8) or (response[pos + 9].toInt() and 0xFF)
            pos += 10 + rdlen
        }
        return if (ttl == Int.MAX_VALUE) 300 else ttl
    }

    /**
     * 应答 answer 段里的别名目标：CNAME / DNAME / SVCB / HTTPS 的 target，按出现顺序去重。
     *
     * 为什么需要它：规则库收录的是**广告联盟自己的域名**（`x.adnxs.com`、
     * `cdn.adnet.net`），而 App 实际查的是自己的域名（`track.someapp.com`），
     * 两者之间用一条 CNAME 接起来。只在 QNAME 上匹配的话，这条链路永远不命中 ——
     * 这就是「订阅里明明有这条规则，广告还是加载出来了」最常见的原因。
     *
     * SVCB / HTTPS 也要收：它们指向的是同一个服务的另一个名字，
     * 广告 SDK 一样可以把它当跳板。
     *
     * 只读 answer 段，不递归去解析别名的别名：一跳一跳查下去要额外发查询，
     * 这里能拿到的是上游已经告诉我们的完整链（递归上游会把整条链都放在 answer 里）。
     */
    fun chainTargets(resp: ByteArray, max: Int = MAX_CHAIN_TARGETS): List<String> {
        if (resp.size < 12) return emptyList()
        val an = u16(resp, 6)
        if (an <= 0) return emptyList()
        var pos = 12
        // 跳过问题段。QDCOUNT 正常是 1，但畸形报文可能更大，全程带边界检查
        var qd = u16(resp, 4)
        while (qd-- > 0) {
            pos = skipName(resp, pos)
            pos += 4
            if (pos > resp.size) return emptyList()
        }
        var out: ArrayList<String>? = null
        val seen = HashSet<String>(4)
        var left = an
        while (left-- > 0 && (out == null || out.size < max)) {
            pos = skipName(resp, pos)
            if (pos < 0 || pos + 10 > resp.size) break
            val type = u16(resp, pos)
            val rdlen = u16(resp, pos + 8)
            val rdata = pos + 10
            if (rdata + rdlen > resp.size) break
            val nameStart = when (type) {
                TYPE_CNAME, TYPE_DNAME -> rdata
                // SVCB / HTTPS：priority(2) 之后才是 target name
                TYPE_SVCB, TYPE_HTTPS -> if (rdlen > 3) rdata + 2 else -1
                else -> -1
            }
            if (nameStart > 0) {
                val parsed = readName(resp, nameStart, rdata + rdlen)
                if (parsed != null) {
                    val name = parsed.first
                    // 根名（"."）没有意义，丢掉
                    if (name.isNotEmpty() && seen.add(name)) {
                        if (out == null) out = ArrayList(4)
                        out.add(name)
                    }
                }
            }
            pos = rdata + rdlen
        }
        return out ?: emptyList()
    }

    /**
     * 读一个域名，返回 (小写域名, 该名字之后的位置)。遇到压缩指针会跟进去，
     * 但只跟有限次 —— 畸形报文里指针可以互相指，不设上限就是死循环。
     */
    private fun readName(data: ByteArray, start: Int, end: Int): Pair<String, Int>? {
        val sb = StringBuilder(48)
        var pos = start
        var after = -1
        // 标签数 + 指针跳数共用一个预算：正常域名到根最多 128 个标签
        var budget = 128
        while (pos in 0 until end && pos < data.size) {
            if (budget-- <= 0) return null
            val len = data[pos].toInt() and 0xFF
            if (len == 0) {
                if (after < 0) after = pos + 1
                break
            }
            if (len and 0xC0 == 0xC0) {
                if (pos + 1 >= end) return null
                val ptr = ((len and 0x3F) shl 8) or (data[pos + 1].toInt() and 0xFF)
                if (after < 0) after = pos + 2
                // 指针必须指向更前面：RFC 1035 只允许「向前压缩」，指回自己或后面
                // 要么是畸形，要么就是环。靠这一条比单纯限制跳数更早发现环
                if (ptr >= pos || ptr >= data.size) return null
                pos = ptr
                continue
            }
            if (len > 63 || pos + 1 + len > end) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until len) {
                val b = data[pos + 1 + k].toInt() and 0xFF
                if (b == 0) return null
                sb.append(if (b in 65..90) (b + 32).toChar() else b.toChar())
            }
            pos += 1 + len
        }
        if (after < 0) return null
        return sb.toString() to after
    }

    /**
     * 把 answer 段（以及 authority 段）里每条记录的 TTL 压到不超过 [maxTtl] 秒，
     * **原地改写**并返回同一个数组。
     *
     * 只用于回放缓存里的旧应答：客户端把 RR 里的 TTL 当成「这条结果还能用多久」，
     * 条目只剩 1 秒却原样发 300，等于让一条快过期的结果在客户端再活 5 分钟。
     * 兜底（stale）那条走的是同一个入口，只是上限换成 [DnsPipeline] 里的
     * STALE_TTL_S —— 给 0 等于叫客户端「别存」，于是兜底窗口里同一个域名的每一次
     * 查询都要重新进管线、再等一次上游超时，网页就是十几秒白屏。
     *
     * 为什么 authority 段也要压：负应答（NXDOMAIN / NODATA）的缓存时长**不在 answer**
     * 里 —— answer 是空的，真正决定客户端缓存多久的是 authority 段那条 SOA 的 TTL
     * 与它的 MINIMUM（RFC 2308 §5）。原来只看 `an <= 0` 就直接返回，等于对失败应答
     * 一条都没改：兜底回放的 NXDOMAIN 会带着上游原始 TTL（常见 60~900 秒）继续钉在
     * 客户端缓存里，用户「加了排除规则却要等十几分钟才生效」。
     *
     * additional 段一律不碰：里面的 OPT 伪 RR 那 4 个字节是 extended-rcode / EDNS flags，
     * 不是 TTL，改它等于伪造应答（可能把 NOERROR 改成 SERVFAIL）。
     *
     * 入参必须是本次查询专属的副本（[adoptId] 已经 copyOf 过），否则会改到缓存里的原始应答。
     */
    fun clampAnswerTtl(resp: ByteArray, maxTtl: Long): ByteArray {
        if (maxTtl >= Int.MAX_VALUE) return resp
        if (resp.size < 12) return resp
        val an = u16(resp, 6)
        val ns = u16(resp, 8)
        // an=0 但 ns>0 正是负应答的形态，不能因为「answer 是空的」就整条放过
        if (an == 0 && ns == 0) return resp
        var pos = 12
        var qd = u16(resp, 4)
        while (qd-- > 0) {
            pos = skipName(resp, pos)
            pos += 4
            if (pos > resp.size) return resp
        }
        var left = an + ns
        while (left-- > 0) {
            pos = skipName(resp, pos)
            if (pos < 0 || pos + 10 > resp.size) break
            // TTL 是无符号 32 位，用 Long 比较，避免 2^31 附近的记录被当成负数
            val ttl = ((resp[pos + 4].toLong() and 0xFF) shl 24) or
                ((resp[pos + 5].toLong() and 0xFF) shl 16) or
                ((resp[pos + 6].toLong() and 0xFF) shl 8) or
                (resp[pos + 7].toLong() and 0xFF)
            if (ttl > maxTtl) {
                val v = maxTtl.coerceAtLeast(0).toInt()
                resp[pos + 4] = (v shr 24).toByte()
                resp[pos + 5] = (v shr 16).toByte()
                resp[pos + 6] = (v shr 8).toByte()
                resp[pos + 7] = v.toByte()
            }
            val rdlen = u16(resp, pos + 8)
            pos += 10 + rdlen
        }
        return resp
    }

    /**
     * 上游明确回了「这条我问不了」——SERVFAIL(2) / NOTIMP(4) / REFUSED(5)。
     *
     * 这三种和超时一样属于「这次没拿到答案」，只是失败发生在报文层而不是网络层。
     * 兜底逻辑必须把它们一起认掉：被限流、线路抖动时，上游回 SERVFAIL 比直接丢包更常见。
     * NXDOMAIN(3) 不在此列 —— 那是一个有效答案，不能拿旧记录去覆盖。
     */
    fun isUpstreamFailure(resp: ByteArray): Boolean {
        if (resp.size < 12) return false
        if (resp[2].toInt() and 0x80 == 0) return false // 不是应答
        return when (resp[3].toInt() and 0x0F) {
            2, 4, 5 -> true
            else -> false
        }
    }

    /** 应答里最多取几条别名目标。上游给的链很少超过 3 跳。 */
    private const val MAX_CHAIN_TARGETS = 8

    private const val TYPE_CNAME = 5
    private const val TYPE_DNAME = 39
    private const val TYPE_SVCB = 64
    private const val TYPE_HTTPS = 65

    private fun skipName(data: ByteArray, start: Int): Int {
        var pos = start
        while (pos < data.size) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) return pos + 1
            if (len and 0xC0 == 0xC0) return pos + 2
            pos += 1 + len
        }
        return pos
    }

    /** 把 DNS 负载包成 IPv4 + UDP 报文（源/目的对调由调用方给）。 */
    fun wrapUdp(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val udpLen = 8 + payload.size
        val total = 20 + udpLen
        val p = ByteArray(total)
        p[0] = 0x45
        p[1] = 0
        p[2] = (total shr 8).toByte()
        p[3] = total.toByte()
        p[4] = 0
        p[5] = 0
        p[6] = 0x40 // DF
        p[7] = 0
        p[8] = 64 // TTL
        p[9] = 17 // UDP
        p[10] = 0
        p[11] = 0
        System.arraycopy(srcIp, 0, p, 12, 4)
        System.arraycopy(dstIp, 0, p, 16, 4)
        // IPv4 头校验和
        var sum = 0
        var i = 0
        while (i < 20) {
            sum += ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
            i += 2
        }
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        val ck = sum.inv() and 0xFFFF
        p[10] = (ck shr 8).toByte()
        p[11] = ck.toByte()
        // UDP 头（IPv4 下校验和 0 表示不校验，合法）
        p[20] = (srcPort shr 8).toByte()
        p[21] = srcPort.toByte()
        p[22] = (dstPort shr 8).toByte()
        p[23] = dstPort.toByte()
        p[24] = (udpLen shr 8).toByte()
        p[25] = udpLen.toByte()
        p[26] = 0
        p[27] = 0
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    fun ipToBytes(ip: InetAddress): ByteArray = ip.address

    /** 取 UDP 报文的目的端口；不是 IPv4/UDP、或后续分片里没有 UDP 头时返回 -1。 */
    /**
     * 源地址 + 源端口压成一个 Long，给 ICMP 限速器当 key。
     *
     * 同一个客户端 socket 如果 1 秒内发了几十个 UDP:443（QUIC 重试就是这样），
     * 每个包都回一条 ICMP 会把读线程的 CPU 打满，所以按 socket 限速。
     * 解析失败返回 -1。
     */
    fun udpSrcKey(pkt: ByteArray, len: Int): Long {
        if (len < 20) return -1L
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return -1L
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 4) return -1L
        if ((pkt[9].toInt() and 0xFF) != 17) return -1L
        val frag = ((pkt[6].toInt() and 0xFF) shl 8) or (pkt[7].toInt() and 0xFF)
        if (frag and 0x1FFF != 0) return -1L
        var key = 0L
        for (i in 12..15) key = (key shl 8) or (pkt[i].toLong() and 0xFF)
        key = key shl 16
        key = key or (((pkt[ihl].toLong() and 0xFF) shl 8) or (pkt[ihl + 1].toLong() and 0xFF))
        return key
    }

    fun udpDstPort(pkt: ByteArray, len: Int): Int {
        if (len < 20) return -1
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return -1
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 4) return -1
        if ((pkt[9].toInt() and 0xFF) != 17) return -1
        // 分片偏移非 0 的后续分片里没有 UDP 头，别去读那四个字节
        val frag = ((pkt[6].toInt() and 0xFF) shl 8) or (pkt[7].toInt() and 0xFF)
        if (frag and 0x1FFF != 0) return -1
        return ((pkt[ihl + 2].toInt() and 0xFF) shl 8) or (pkt[ihl + 3].toInt() and 0xFF)
    }

    /**
     * 给「收进来但不转发」的 UDP 生成一条 ICMP 端口不可达（type 3 / code 3）。
     *
     * 增强模式把目标应用的全部流量都路由进 tun，而这里只转发 DNS（53）；QUIC 用的
     * UDP:443、音视频的 RTP 都只能丢弃。**静默丢弃**的代价最高：QUIC 要等自己的
     * 超时（几百毫秒到数秒）才回退 TCP，用户看到的就是「第一下要点两次才有图」。
     * 回一条 ICMP 之后内核会立刻把对应 socket 的后续收发判为失败，客户端很快降级。
     *
     * 按 RFC 792，ICMP 里要带回原报文的 IP 头加至少前 8 字节传输头；这里直接带原 IP 头
     * （含选项）与 UDP 的 8 字节头，不复述载荷。
     */
    fun wrapIcmpPortUnreachable(pkt: ByteArray, len: Int): ByteArray? {
        if (len < 20) return null
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return null
        if ((pkt[9].toInt() and 0xFF) != 17) return null
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return null
        val quote = ihl + 8
        val total = 20 + 8 + quote
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte()
        p[3] = total.toByte()
        p[8] = 64 // TTL
        p[9] = 1 // ICMP
        // 源 = 原报文的目的地址，目的 = 原报文的源地址
        System.arraycopy(pkt, 16, p, 12, 4)
        System.arraycopy(pkt, 12, p, 16, 4)
        val ipck = checksum(p, 0, 20, 0)
        p[10] = (ipck shr 8).toByte()
        p[11] = ipck.toByte()

        p[20] = 3 // 目的不可达
        p[21] = 3 // 端口不可达
        // 22..23 校验和先留 0，27..24 为保留字段，也留 0
        System.arraycopy(pkt, 0, p, 28, quote)
        val tck = checksum(p, 20, total, 0)
        p[22] = (tck shr 8).toByte()
        p[23] = tck.toByte()
        return p
    }

    /**
     * echo request 的限速键：源地址 + ICMP identifier，占用方式同 [udpSrcKey]。
     *
     * 只接受「单片、type 8 / code 0」的 echo request，其余返回 -1（限速器会拒掉）。
     * 用 identifier 而不是「源地址」一个值：同一台机器上两个 ping 进程各自拿到
     * 不同的 id，按 id 分开限速才不会互相饿死。
     */
    fun icmpSrcKey(pkt: ByteArray, len: Int): Long {
        if (len < 20) return -1L
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return -1L
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return -1L
        if ((pkt[9].toInt() and 0xFF) != 1) return -1L
        // 分片包（MF=1 或偏移非 0）里没有完整的 ICMP 头，不参与回显也不占限速名额
        val frag = ((pkt[6].toInt() and 0xFF) shl 8) or (pkt[7].toInt() and 0xFF)
        if (frag and 0x3FFF != 0) return -1L
        if ((pkt[ihl].toInt() and 0xFF) != 8) return -1L
        if ((pkt[ihl + 1].toInt() and 0xFF) != 0) return -1L
        var key = 0L
        for (i in 12..15) key = (key shl 8) or (pkt[i].toLong() and 0xFF)
        key = key shl 16
        return key or (((pkt[ihl + 4].toLong() and 0xFF) shl 8) or (pkt[ihl + 5].toLong() and 0xFF))
    }

    /**
     * 给收进来的 ICMP echo request（type 8 / code 0）生成 echo reply（type 0 / code 0）。
     *
     * 用在被接管的公共解析器地址上：路由按目的地址生效，`ping 223.5.5.5` 的 ICMP 也会
     * 进 tun。以前这里静默丢弃，用户看到的是「开了公共解析器接管就 ping 不通」。
     * 应用没有 raw socket 权限，没法把 echo 真的转给那台服务器，只能本机代答 ——
     * 所以 **延迟是假的（立刻回，恒 0.x ms）**，只解决「通不通」，不代表链路质量。
     *
     * 只回单片的 type 8：分片包（ping -s 1473 以上）重组代价高，不回；type 3/11 这些
     * 差错报文更绝对不能回 —— 回了是协议错误，两边还可能互相触发。
     * 回包与请求等长（放大倍数 1:1），调用方仍要限速（[icmpSrcKey] + [IcmpLimiter]）。
     */
    fun wrapIcmpEchoReply(pkt: ByteArray, len: Int): ByteArray? {
        if (len < 20) return null
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return null
        if ((pkt[9].toInt() and 0xFF) != 1) return null
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20) return null
        // 只处理完整单片：MF=0 且片偏移=0（DF 不管，ping 默认会带）
        val frag = ((pkt[6].toInt() and 0xFF) shl 8) or (pkt[7].toInt() and 0xFF)
        if (frag and 0x3FFF != 0) return null
        // 以 IP 头里的总长度为准截断：tun 读到的 len 可能比它大（尾部填充），
        // 照着 len 复制会把填充当 payload 回显，长度就和请求对不上了
        val ipTotal = ((pkt[2].toInt() and 0xFF) shl 8) or (pkt[3].toInt() and 0xFF)
        val end = if (ipTotal in (ihl + 8)..len) ipTotal else len
        if (end < ihl + 8) return null
        // type 必须是 8（echo request）、code 必须是 0
        if ((pkt[ihl].toInt() and 0xFF) != 8) return null
        if ((pkt[ihl + 1].toInt() and 0xFF) != 0) return null
        val payload = end - ihl - 8
        val total = 20 + 8 + payload
        val p = ByteArray(total)
        p[0] = 0x45 // 不带选项：原包带选项时回包也只是头变短，ICMP 校验和按新长度算
        p[2] = (total shr 8).toByte()
        p[3] = total.toByte()
        p[8] = 64 // TTL
        p[9] = 1 // ICMP
        // 源 = 原报文的目的地址，目的 = 原报文的源地址
        System.arraycopy(pkt, 16, p, 12, 4)
        System.arraycopy(pkt, 12, p, 16, 4)
        val ipck = checksum(p, 0, 20, 0)
        p[10] = (ipck shr 8).toByte()
        p[11] = ipck.toByte()

        // type=0 / code=0 已经是 0；校验和字段（p[22..23]）也保持 0，等最后一起算
        // identifier、sequence、payload 原样复制：ping 靠 id+seq 认领回包、算 RTT
        System.arraycopy(pkt, ihl + 4, p, 24, 4 + payload)
        val tck = checksum(p, 20, total, 0)
        p[22] = (tck shr 8).toByte()
        p[23] = tck.toByte()
        return p
    }

    /**
     * 给「收进来但不转发」的 TCP 段回一条 RST+ACK，让客户端立刻失败而不是等到超时。
     *
     * 用在被接管的公共解析器地址上：路由是按目的地址生效的，发往 223.5.5.5:443
     * （按 IP 直连的 DoH）或 :853（DoT）的 TCP 也会被路由进 tun，而这里只服务 53 端口。
     * 静默丢弃会让对端卡好几秒；回了 RST 之后客户端马上知道这条连接不通，可以回退。
     *
     * 序号约定与 TcpDnsProxy 一致：SYN / FIN 各占一个序号，RST 的 ACK 要算进去；
     * 已经是对端的 RST 就不要再回，避免两边来回打乒乓。
     */
    fun wrapTcpReset(pkt: ByteArray, len: Int): ByteArray? {
        val seg = parseTcp(pkt, len) ?: return null
        if (seg.flags and TCP_RST != 0) return null
        // FIN 也占一个序号（RFC 793）：这些地址上连接虽然建不起来、实际收不到 FIN，
        // 但算进去成本为零，以后谁把这套 RST 用到别处时也不会踩同一个坑
        val ack = seg.seq + seg.payload.size +
            (if (seg.flags and TCP_SYN != 0) 1 else 0) +
            (if (seg.flags and TCP_FIN != 0) 1 else 0)
        return wrapTcp(
            TcpSegment(
                srcIp = seg.dstIp,
                dstIp = seg.srcIp,
                srcPort = seg.dstPort,
                dstPort = seg.srcPort,
                // 没带 ACK 的段（SYN）里 ack 字段没有意义，回 0；带了就沿用对端的 ack
                seq = if (seg.flags and TCP_ACK != 0) seg.ack else 0,
                ack = ack,
                flags = TCP_RST or TCP_ACK,
                payload = ByteArray(0),
                window = 0
            )
        )
    }

    // ---------- TCP:53 ----------

    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10

    data class TcpSegment(
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val seq: Int,
        val ack: Int,
        val flags: Int,
        val payload: ByteArray,
        /** 接收窗口（16 位，未协商窗口缩放）。回包时用它告诉对方「我还能收多少」。 */
        val window: Int = 65535
    )

    /** 解析 IPv4 + TCP；不是 TCP 或长度不够返回 null。 */
    fun parseTcp(buf: ByteArray, len: Int): TcpSegment? {
        if (len < 40) return null
        if ((buf[0].toInt() shr 4) and 0x0F != 4) return null
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 20) return null
        if ((buf[9].toInt() and 0xFF) != 6) return null
        var total = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
        if (total > len) total = len
        val thl = ((buf[ihl + 12].toInt() and 0xFF) shr 4) * 4
        if (thl < 20 || ihl + thl > total) return null

        val seq = readInt(buf, ihl + 4)
        val ack = readInt(buf, ihl + 8)
        val flags = buf[ihl + 13].toInt() and 0xFF
        val payloadOff = ihl + thl
        return TcpSegment(
            srcIp = buf.copyOfRange(12, 16),
            dstIp = buf.copyOfRange(16, 20),
            srcPort = ((buf[ihl].toInt() and 0xFF) shl 8) or (buf[ihl + 1].toInt() and 0xFF),
            dstPort = ((buf[ihl + 2].toInt() and 0xFF) shl 8) or (buf[ihl + 3].toInt() and 0xFF),
            seq = seq,
            ack = ack,
            flags = flags,
            payload = if (payloadOff < total) buf.copyOfRange(payloadOff, total) else ByteArray(0),
            window = u16(buf, ihl + 14)
        )
    }

    private fun readInt(d: ByteArray, p: Int): Int =
        ((d[p].toInt() and 0xFF) shl 24) or ((d[p + 1].toInt() and 0xFF) shl 16) or
            ((d[p + 2].toInt() and 0xFF) shl 8) or (d[p + 3].toInt() and 0xFF)

    private fun writeInt(d: ByteArray, p: Int, v: Int) {
        d[p] = (v shr 24).toByte()
        d[p + 1] = (v shr 16).toByte()
        d[p + 2] = (v shr 8).toByte()
        d[p + 3] = v.toByte()
    }

    /** 把 DNS 负载包成 IPv4 + TCP 段（VpnService 里应答客户端时用）。 */
    fun wrapTcp(seg: TcpSegment): ByteArray {
        val tcpLen = 20 + seg.payload.size
        val total = 20 + tcpLen
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte()
        p[3] = total.toByte()
        p[6] = 0x40
        p[8] = 64
        p[9] = 6
        System.arraycopy(seg.srcIp, 0, p, 12, 4)
        System.arraycopy(seg.dstIp, 0, p, 16, 4)
        val ipck = checksum(p, 0, 20, 0)
        p[10] = (ipck shr 8).toByte()
        p[11] = ipck.toByte()

        p[20] = (seg.srcPort shr 8).toByte()
        p[21] = seg.srcPort.toByte()
        p[22] = (seg.dstPort shr 8).toByte()
        p[23] = seg.dstPort.toByte()
        writeInt(p, 24, seg.seq)
        writeInt(p, 28, seg.ack)
        p[32] = 0x50 // data offset = 5 (20 字节)
        p[33] = seg.flags.toByte()
        // 接收窗口：以前这里写死 65535，等于对客户端承诺「你随便发，我都收」。
        // 实际能缓冲的只有 TcpRelay.pending 的 8 个段，超出部分会被丢掉。
        // 现在由调用方按剩余缓冲算好再传进来。
        val win = seg.window.coerceIn(0, 65535)
        p[34] = (win shr 8).toByte()
        p[35] = win.toByte()
        System.arraycopy(seg.payload, 0, p, 40, seg.payload.size)

        // TCP 校验和：伪头（源/目的 IP、协议号、TCP 长度）+ TCP 段
        var seed = 6 + tcpLen
        var i = 12
        while (i < 20) {
            seed += ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
            i += 2
        }
        while (seed shr 16 != 0) seed = (seed and 0xFFFF) + (seed shr 16)
        val tck = checksum(p, 20, total, seed)
        p[36] = (tck shr 8).toByte()
        p[37] = tck.toByte()
        return p
    }

    /** 一段数据的 16 位反码和；start 到 end 是半开区间。 */
    private fun checksum(data: ByteArray, start: Int, end: Int, seed: Int): Int {
        var sum = seed
        var i = start
        while (i + 1 < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (data[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv() and 0xFFFF
    }

    /**
     * 复用缓存应答时把旧的事务 ID 换成这次查询的 ID，否则客户端会丢弃它。
     *
     * 顺带把问题段换成这次查询的原文：DNS 0x20 这类编码会随机化 QNAME 的大小写，
     * 有些客户端会拿应答里的问题段逐字节比对，大小写对不上就当无效应答丢掉。
     * 两个问题段长度必定一致（缓存 key 就包含域名和 QTYPE），所以直接按字节拷进来，
     * 应答里的压缩指针仍然指向偏移 12，不受影响。
     */
    fun adoptId(payload: ByteArray, query: ByteArray, queryOffset: Int, questionEnd: Int = 0): ByteArray {
        val out = payload.copyOf()
        if (out.size >= 2 && query.size > queryOffset + 1) {
            out[0] = query[queryOffset]
            out[1] = query[queryOffset + 1]
        }
        // questionEnd 是相对 data 起点的偏移（含 QTYPE/QCLASS 之后）
        val qLen = questionEnd - 12
        if (questionEnd > 12 && query.size >= questionEnd && 12 + qLen <= out.size) {
            System.arraycopy(query, 12, out, 12, qLen)
        }
        return out
    }
}
