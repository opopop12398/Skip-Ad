package li.gkd.app.dns

/**
 * 公共解析器接管（DNS takeover）。
 *
 * 背景：VPN 的路由是按**目的地址**生效的。我们只把虚拟接口地址（10.111.0.1）注册成
 * 系统 DNS、也只给它加了一条 /32 路由，所以「走系统解析器」的查询都会进 tun；
 * 但有一部分 App / SDK 自己指定服务器（硬编码 223.5.5.5、114.114.114.114 这类），
 * 这些包的目的地址不是 10.111.0.1，根本不进隧道，规则一条也套不上。
 *
 * 做法：给这些公共解析器的地址各加一条 /32 路由，让「目标 = 它们」的包也进 tun。
 * 隧道读循环本来就只处理 UDP:53 / TCP:53、不校验目的地址，所以进了 tun 之后
 * 会和系统 DNS 的查询走同一条管线：规则、缓存、合并、日志、统计全部生效；
 * 应答的源地址按「查询原来的目的地址」回填（见 DnsPipeline.onPacket），
 * 客户端（通常是 connected UDP socket）认得出这是它问的那台服务器。
 *
 * 两个刻意的边界：
 *  - **只收国内这几个**。8.8.8.8 / 1.1.1.1 这些境外地址也常被 App 当成「网络通不通」
 *    的探针或按 IP 直连的 DoH 入口，接管它们会把探针和 DoH 一起打断；国内地址的
 *    非 53 流量在真机上几乎只有 DNS 这一种用途，副作用小得多。
 *  - **只管 IPv4**。我们的隧道目前只有 IPv4 地址（没加 v6 地址、也不解析 v6 报文），
 *    给 v6 地址加 /128 路由没有意义。
 *
 * 不会形成回环：我们自己的上游 socket 都 protect() 过，不走 VPN；即使上游地址
 * 正好在这张表里，查询也是从 protect 的 socket 直接出去。
 */
object DnsTakeover {

    /**
     * 国内主流公共 DNS 的 IPv4 地址。
     *
     * 只收录**确定是纯 DNS 服务**的地址，宁可少收也不收来路不明的（多收一个错地址，
     * 就等于把发往那个地址的所有流量吞进隧道里）。
     */
    val V4: List<String> = listOf(
        "223.5.5.5", "223.6.6.6",             // 阿里公共 DNS
        "119.29.29.29", "182.254.116.116",    // 腾讯 DNSPod
        "114.114.114.114", "114.114.115.115", // 114 DNS
        "180.76.76.76",                       // 百度公共 DNS
        "101.226.4.6", "218.30.118.6"         // 360 公共 DNS
    )

    /** 地址表压成 Int 集合，热路径上每次收包只做一次四次位运算 + 一次哈希查找。 */
    private val PACKED: Set<Int> = V4.mapNotNull { packV4(it) }.toSet()

    /**
     * 诊断包 `# takeover: ... mode=` 的取值：`off` / `normal` / `enhance`。
     *
     * 只看 `dns_routes=0/9` 分不清三种情况：用户在自定义规则页把开关关了、
     * 增强模式本来就有 0.0.0.0/0 全量路由、或者 9 条路由真的全加失败了。
     * 把判定抽成纯函数，界面/服务/诊断三处共用同一套说法。
     */
    fun mode(enabled: Boolean, enhance: Boolean): String = when {
        enhance -> "enhance"
        enabled -> "normal"
        else -> "off"
    }

    /**
     * 点分十进制 IPv4 → Int（高位在前）。格式不合法返回 null。
     *
     * 不调 InetAddress：那会触发一次主机名解析（把 `223.5.5` 当域名去查），
     * 而且这里只在类加载时跑一次，手写解析比它可控。
     */
    fun packV4(ip: String): Int? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        var v = 0
        for (p in parts) {
            if (p.isEmpty() || p.length > 3) return null
            for (ch in p) {
                if (ch !in '0'..'9') return null
            }
            val n = p.toInt()
            if (n !in 0..255) return null
            v = (v shl 8) or n
        }
        return v
    }

    /**
     * 这个报文的目的地址是不是被接管的公共解析器（只认 IPv4）。
     *
     * 调用方必须已经确认过是 IPv4（读循环只把 IPv4 放进隧道）；这里仍复核版本号，
     * 免得以后有人把 IPv6 报文塞进来时读到垃圾偏移。
     */
    fun isRoutedV4(pkt: ByteArray, len: Int = pkt.size): Boolean {
        if (len < 20) return false
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return false
        return packAt(pkt) in PACKED
    }

    private fun packAt(pkt: ByteArray): Int =
        ((pkt[16].toInt() and 0xFF) shl 24) or
            ((pkt[17].toInt() and 0xFF) shl 16) or
            ((pkt[18].toInt() and 0xFF) shl 8) or
            (pkt[19].toInt() and 0xFF)

    /**
     * ICMP echo 是否该由本机代答：目的地址是 9 个接管地址之一，**或**虚拟 DNS 地址
     * （`10.111.0.1`，由调用方传 [dnsAddr]）。
     *
     * 为什么要带上虚拟 DNS 地址：隧道的接口地址是 `10.111.0.2`，`10.111.0.1` 不是本机
     * 地址、只是靠一条 `/32` 路由进 tun 的虚拟 DNS 地址 —— 内核不会本地回它，ping 的包
     * 会真的写进 tun。DNS 由管线应答，ICMP 以前没人管就是静默丢：同一个隧道两个地址
     * 一个通一个不通，排查「隧道没工作」时特别容易被这现象带偏。
     */
    fun isEchoTarget(pkt: ByteArray, len: Int, dnsAddr: ByteArray): Boolean {
        if (isRoutedV4(pkt, len)) return true
        if (len < 20) return false
        if ((pkt[0].toInt() shr 4) and 0x0F != 4) return false
        if (dnsAddr.size != 4) return false
        for (i in 0 until 4) {
            if (pkt[16 + i] != dnsAddr[i]) return false
        }
        return true
    }
}
