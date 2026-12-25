package li.gkd.app.dns

import java.util.concurrent.ConcurrentHashMap

/**
 * ICMP 回包的限速（端口不可达、echo 回显都用它）。
 *
 * 增强模式下 UDP:443 会回 ICMP 让客户端的 QUIC 立刻降级到 TCP，这个方向是对的；
 * 但 QUIC 客户端重试很凶，同一个 socket 一秒能发几十个包，每个包都生成一条 ICMP
 * 写进 tun，读线程的 CPU 就被这件事吃掉了，还会挤占 DNS 的处理时间。
 * 接管地址上的 echo request 同理：`ping -f` 也能刷到每秒几千个包。
 *
 * 按 key 限速（key 由调用方给：[DnsPackets.udpSrcKey] 是「源地址 + 源端口」、
 * [DnsPackets.icmpSrcKey] 是「源地址 + ICMP identifier」，两种不共用同一个实例）：
 * 同一个 key 在一个间隔内最多回一条。客户端本来也不需要每条都回 ——
 * 第一条 ECONNREFUSED 已经足够让内核把 socket 判失败。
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

    /** key 来自 [DnsPackets.udpSrcKey] / [DnsPackets.icmpSrcKey]；返回 true 表示这一条可以回。 */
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
