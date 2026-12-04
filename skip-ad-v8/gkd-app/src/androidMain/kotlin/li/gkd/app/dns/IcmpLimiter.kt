package li.gkd.app.dns

import java.util.concurrent.ConcurrentHashMap

/**
 * ICMP「端口不可达」的限速。
 *
 * 增强模式下 UDP:443 会回 ICMP 让客户端的 QUIC 立刻降级到 TCP，这个方向是对的；
 * 但 QUIC 客户端重试很凶，同一个 socket 一秒能发几十个包，每个包都生成一条 ICMP
 * 写进 tun，读线程的 CPU 就被这件事吃掉了，还会挤占 DNS 的处理时间。
 *
 * 这里按「源地址 + 源端口」限速：同一个 socket 每秒最多回一条。客户端本来也不需要
 * 每条都回 —— 第一条 ECONNREFUSED 已经足够让内核把 socket 判失败。
 *
 * 纯内存、无锁表（ConcurrentHashMap），不新增线程和定时器。
 */
internal class IcmpLimiter(
    private val minIntervalMs: Long = 1000L,
    /** 流数量上限。超过就整表清空重来：真实并发 socket 远小于这个数，
     *  清空只会让极少数流多发一条 ICMP，不会出错。 */
    private val maxFlows: Int = 512
) {
    private val last = ConcurrentHashMap<Long, Long>()

    /** key 来自 [DnsPackets.udpSrcKey]；返回 true 表示这一条可以回。 */
    fun allow(key: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (key < 0L) return false
        if (last.size > maxFlows) last.clear()
        val prev = last.putIfAbsent(key, now)
        if (prev == null) return true
        // 时钟回拨时 now - prev 可能为负，按「该发」处理，宁可多发一条也不卡住
        val delta = now - prev
        if (delta < 0L || delta >= minIntervalMs) {
            last[key] = now
            return true
        }
        return false
    }
}
