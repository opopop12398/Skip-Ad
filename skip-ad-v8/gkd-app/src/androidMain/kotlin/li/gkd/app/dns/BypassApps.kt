package li.gkd.app.dns

import android.net.VpnService

/**
 * 按应用排除（不过滤）。
 *
 * 有些应用整类都不该碰：银行/支付会检测 VPN 甚至直接拒绝启动，公司内网 App 的域名
 * 全在私有解析里，规则库偶尔也会误伤某个 App 的登录接口。对这类应用最省事的处理是
 * 把它整个排除在本地 VPN 之外 —— 它的流量（包括 DNS）根本不进 tun，走系统原样解析。
 *
 * 实现上就是建隧道时对这些包名调 `VpnService.Builder.addDisallowedApplication`：
 * 被排除的包不进 VPN，规则、统计、日志自然都看不到它们。代价是排除之后这些 App 的
 * 广告也不再过滤，这是用户自己选的取舍。
 *
 * 注意与增强模式互斥：增强模式用 `addAllowedApplication` 只放一个应用进隧道，
 * 那时其它应用本来就不在隧道里，排除名单没有意义；建隧道时由调用方按模式二选一。
 */
object BypassApps {

    /** 整理包名：去首尾空白、去空、去重、按字典序（顺序稳定，方便比对与展示）。 */
    fun normalize(raw: Collection<String>): List<String> =
        raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    /** 解析备份/文本里的一串包名，换行、逗号、分号、空格都当分隔符。 */
    fun parse(text: String): Set<String> =
        normalize(text.split('\n', '\r', ',', ';', ' ')).toSet()

    /** 序列化成换行分隔的一串包名（备份用）。 */
    fun format(pkgs: Collection<String>): String = normalize(pkgs).joinToString("\n")

    /**
     * 弹窗列表的条目：`包名 to 显示文字`。
     *
     * [launcher] 是桌面能点开的应用（包名 to 名字），[current] 是已保存的排除名单。
     * 已保存但不在桌面列表里的包也要追加进去（标「不在桌面应用列表」）：
     * 保存时只删用户真正取消勾选的，不能因为它在列表里找不到就被静默清掉。
     */
    fun entriesFor(
        launcher: List<Pair<String, String>>,
        current: Set<String>,
        selfPkg: String
    ): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(launcher.size + current.size)
        val seen = HashSet<String>()
        for ((pkg, label) in launcher.sortedBy { it.second.lowercase() }) {
            if (pkg == selfPkg || !seen.add(pkg)) continue
            out.add(pkg to "$label（$pkg）")
        }
        for (pkg in current.sorted()) {
            if (pkg == selfPkg || !seen.add(pkg)) continue
            out.add(pkg to "$pkg（不在桌面应用列表）")
        }
        return out
    }

    /**
     * 把要排除的应用加进 VPN 构建器，返回真正加进去的个数。
     *
     * 已卸载或对本进程不可见的包名会抛 `NameNotFoundException`（A11+ 包可见性）；
     * 一个名字失效不能让整条隧道建不起来，逐个 runCatching，失败的跳过。
     * 返回值写进 [Stats.bypassApplied]，诊断包里与配置数一对比就知道生效了几个。
     */
    fun applyTo(builder: VpnService.Builder, pkgs: Collection<String>): Int {
        var n = 0
        for (pkg in normalize(pkgs)) {
            if (runCatching { builder.addDisallowedApplication(pkg) }.isSuccess) n++
        }
        return n
    }
}
