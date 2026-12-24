package li.gkd.app.dns

/**
 * 协议级守卫：浏览器与系统用来探测「这个网络做不做 DNS 过滤」的两个名字。
 *
 * 这类探测被正常解析反而会让过滤失效 —— 浏览器一旦确认「这个网络允许我自己走加密 DNS」，
 * 就会自动升级到 DoH / 加密解析器；那之后 DNS 查询全藏在 TLS 里，本应用（尤其普通模式
 * 只接管 53 端口）再也看不到，规则一条都套不上。所以对这两个名字固定回 NXDOMAIN，
 * 把「别升级」的信号明确传出去。
 *
 * 为什么写在代码里而不放进内置规则文件（assets/default-rules.txt）：
 *  - 内置策略优先用本地已下载并验过签的缓存（见 [BuiltinRules.raw]），只改 assets 的话，
 *    手里已有旧缓存的设备（即所有升级上来的老用户）永远看不到新加的这两条；
 *    而线上文件要重新签名才能下发，私钥不在仓库里；
 *  - 浏览器只认 NXDOMAIN（或空答）才算「要求别用 DoH」，用户若在设置里选了
 *    `zero` / `nodata`，走规则拦截会回 0.0.0.0 / 空答，信号就不成立了 —— 这里固定回
 *    NXDOMAIN，与用户选的拦截形态无关。
 */
object DnsGuard {

    /** 拦截归属标签，写进查询日志与规则命中统计。 */
    const val TAG = "guard"

    /**
     * use-application-dns.net：Firefox / Chrome 的 DoH 自动升级探测（canary domain）。
     *   按 Mozilla 的约定，这个域名 NXDOMAIN 就表示「当前网络要求别用 DoH」。
     * _dns.resolver.arpa：RFC 9462 DDR 探测（查 SVCB）。回 NXDOMAIN 表示「没有指定加密解析器」。
     */
    private val NAMES = arrayOf(
        "use-application-dns.net",
        "_dns.resolver.arpa"
    )

    /** 精确命中或子域命中都算（子域不是协议要求的，防探测方换前缀白送）。 */
    fun matches(host: String): Boolean {
        for (n in NAMES) {
            if (host == n) return true
            if (host.length > n.length + 1 &&
                host.endsWith(n) &&
                host[host.length - n.length - 1] == '.'
            ) return true
        }
        return false
    }
}
