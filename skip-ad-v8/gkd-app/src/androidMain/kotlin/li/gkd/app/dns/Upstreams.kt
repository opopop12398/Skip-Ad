package li.gkd.app.dns

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * 上游 DNS 的快捷预设与展示用的纯函数。
 *
 * 顺序即优先级：列表第一个是主上游，[li.gkd.app.dns.Resolver] 只在它不回包时
 * 才按 stagger 依次放出后备，因此「优先阿里」只需要把阿里的地址排在前面。
 */
object Upstreams {

    /** 阿里公共 DNS：223.5.5.5 为主，223.6.6.6 是同家备用（不同机房）。 */
    val ALI = listOf("223.5.5.5", "223.6.6.6")

    /** 腾讯公共 DNS：119.29.29.29 为主，182.254.116.116 为备。 */
    val TENCENT = listOf("119.29.29.29", "182.254.116.116")

    /**
     * 跨厂商组合只取两家的主地址。
     *
     * 不把同家的备用地址也塞进来：备用地址和主地址在同一个机房网段，主地址不通时它
     * 多半也不通，占着位置只会把切换时间按 stagger 往后推。竞速是按间隔一个个放出的，
     * 弱网下 4 秒预算只够发到第 5 个，列表越长，后面那些越可能根本轮不到。
     */
    val ALI_TENCENT = listOf(ALI.first(), TENCENT.first())

    /** 0.4.9 的组合预设写进输入框的完整地址串，[migrateLegacyCombo] 用它对暗号。 */
    private val LEGACY_COMBO = ALI + TENCENT

    data class Preset(val label: String, val servers: List<String>)

    /**
     * 界面上的三个按钮。第一个是常用组合，阿里在前、腾讯在后，
     * 正常时只有阿里的主地址收到查询，阿里整体不可达时才会用到腾讯。
     */
    val PRESETS = listOf(
        Preset("阿里+腾讯", ALI_TENCENT),
        Preset("阿里", ALI),
        Preset("腾讯", TENCENT)
    )

    /** 写进输入框的文本：逗号分隔，与 [Prefs.customUpstream] 的解析规则一致。 */
    fun format(servers: List<String>): String = servers.joinToString(", ")

    /**
     * 把输入框文本切成地址候选：逗号 / 空格 / 分号分隔，去空、去重（保留首次出现的顺序）。
     *
     * 去重不能省：每个上游都要单独占一个 stagger 名额，重复地址会白等一轮、白发一份查询，
     * 在弱网下还会把真正有用的后备挤出 4 秒预算。
     */
    fun parseCustom(text: String): List<String> =
        text.split(',', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * 这串字是不是「写完了的地址」。
     *
     * 输入框是边打边生效的，而打到一半的 `223.5.5` 在 [java.net.InetAddress.getByName] 眼里
     * 不是 IP，是个**主机名**，会真发一次 DNS 查询：在 VPN 已经起来的情况下，这次查询绕回
     * 自己、再转发出去，慢的时候要卡好几秒，期间上游采集那把锁一直被占着。
     * 所以宁可这一拍先不生效，等它像个完整地址再说。
     *
     * 空串算「没写」，由调用方决定要不要回退系统；这里只回答格式。
     */
    fun isCompleteList(text: String): Boolean {
        val items = parseCustom(text)
        return items.isNotEmpty() && items.all { isIpLiteral(it) }
    }

    /**
     * 这个地址能不能当上游：IPv4 / IPv6 单播都行，排除回环、本机任意地址、组播、
     * IPv6 链路本地（fe80:: 要带 scope 才能用，系统 DNS 列表里偶尔混进来）以及
     * 本应用自己的 tun 地址（10.111.0.1/2，拿它当上游会绕回自己）。
     *
     * 以前只收 IPv4：纯 IPv6 网络（DHCPv6 / RA 只下发 v6 DNS）会一个都收不到，
     * 掉到写死的 223.5.5.5 / 8.8.8.8，在没开 CLAT 的网络里根本不可达。
     */
    fun usableServer(d: InetAddress): Boolean {
        if (d !is Inet4Address && d !is Inet6Address) return false
        if (d.isLoopbackAddress || d.isAnyLocalAddress || d.isMulticastAddress) return false
        if (d is Inet6Address && d.isLinkLocalAddress) return false
        val b = d.address
        if (b.size == 4 && b[0] == 10.toByte() && b[1] == 111.toByte() &&
            b[2] == 0.toByte() && (b[3] == 1.toByte() || b[3] == 2.toByte())
        ) return false
        return true
    }

    /** IPv4 四段十进制（每段 0..255），或含 `:` 的 IPv6 形状。 */
    fun isIpLiteral(s: String): Boolean {
        if (s.count { it == '.' } == 3) {
            return s.split('.').let { parts ->
                parts.size == 4 && parts.all { p ->
                    // 长度先卡住，`toInt` 才不会在超长数字上抛异常
                    p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() <= 255
                }
            }
        }
        return s.contains(':')
    }

    /**
     * 把 0.4.9 组合预设留下的配置搬到新写法。
     *
     * 只搬「值和旧预设完全一致」的那一种，用户自己改过的地址一个都不碰；搬完的值不再
     * 匹配旧串，下次启动是空操作，所以不需要另外存版本标记。
     */
    fun migrateLegacyCombo(text: String): String {
        // 这里刻意用不去重的切分，而不是 parseCustom：parseCustom 会把重复项吃掉，
        // 于是「223.5.5.5, 223.5.5.5, 223.6.6.6, 119.29.29.29, 182.254.116.116」
        // 去重后恰好等于旧预设，用户自己写的 5 条就会被改掉。只认字面完全一致的那种。
        val literal = text.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
        return if (literal == LEGACY_COMBO) format(ALI_TENCENT) else text
    }

    /**
     * 把接入方式列表拼成展示文本。
     *
     * `allNetworks` 是「每个 APN 一个网络」，双卡加 IMS/MMS 专用 APN 会同时出现多个
     * TRANSPORT_CELLULAR，直接拼接就成了「蜂窝+蜂窝+蜂窝」。同种接入方式只保留一个，
     * 顺序按调用方给的优先级（有线 → WLAN → 蜂窝）。
     */
    fun joinKinds(kinds: List<String>): String {
        val k = kinds.distinct()
        return when {
            k.isEmpty() -> "无网络"
            k.size == 1 -> k.first()
            else -> k.joinToString("+")
        }
    }
}
