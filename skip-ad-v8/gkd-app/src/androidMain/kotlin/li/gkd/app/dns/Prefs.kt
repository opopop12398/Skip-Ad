package li.gkd.app.dns

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class SubEntry(
    val id: String,
    val name: String,
    val url: String,
    var count: Int = 0,
    var updatedAt: Long = 0L,
    var enabled: Boolean = true
)

/**
 * 所有配置都落在 SharedPreferences 里。启动永远「待命」：
 * 保护开关不持久化，进程起来就是暂停态，跟桌面版语义一致。
 */
object Prefs {

    private const val NAME = "shielddns"
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        // 0.4.9 的「阿里+腾讯」预设写的是 4 个地址，0.4.10 收缩成两家的主地址。
        // 只搬值与旧预设完全一致的那种，用户自己改过的不动。
        val migrated = Upstreams.migrateLegacyCombo(customUpstream)
        if (migrated != customUpstream) customUpstream = migrated
        // 按日统计的持久化通道：读写都落在同一个 SharedPreferences 里（一个字符串，几百字节）
        DailyStats.attach(
            read = { sp.getString("dailyStats", "") ?: "" },
            write = { sp.edit().putString("dailyStats", it).apply() }
        )
        syncRuntime()
    }

    /** 把只影响运行期行为的开关推给 Stats，服务/界面在别的线程读的是这两个 volatile。 */
    fun syncRuntime() {
        Stats.logEnabled = sp.getBoolean("logEnabled", true)
    }

    /**
     * 查询明细日志开关。关闭时计数继续，但不留域名；
     * 顺手清掉已经攒下的明细，避免「关了还看得见旧记录」。
     */
    var logEnabled: Boolean
        get() = sp.getBoolean("logEnabled", true)
        set(v) {
            sp.edit().putBoolean("logEnabled", v).apply()
            Stats.logEnabled = v
            if (!v) Stats.clearLog()
        }

    /**
     * 把应用从「最近任务」里摘掉，防止在后台被顺手划掉时连 VPN 前台服务一起带走。
     * 隐藏后回到应用要从桌面图标进，这是刻意的取舍。
     */
    var hideRecents: Boolean
        get() = sp.getBoolean("hideRecents", true)
        set(v) = sp.edit().putBoolean("hideRecents", v).apply()

    /**
     * 按应用排除：这些包名的全部流量不进本地 VPN，DNS 直接走系统解析。
     *
     * 走的是建隧道时的 `addDisallowedApplication`，所以改动要重建隧道才生效
     * （设置页保存后会自动重启防护）。增强模式只用 `addAllowedApplication` 放一个应用
     * 进来，那时本项不生效（见 [BypassApps]）。
     */
    var bypassPackages: Set<String>
        get() = sp.getStringSet("bypassPackages", emptySet())
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        set(v) = sp.edit().putStringSet(
            "bypassPackages",
            v.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        ).apply()

    var upstreamMode: String
        get() = sp.getString("upstreamMode", "system") ?: "system"
        set(v) = sp.edit().putString("upstreamMode", v).apply()

    var customUpstream: String
        get() = sp.getString("customUpstream", "") ?: ""
        set(v) = sp.edit().putString("customUpstream", v).apply()

    /** nxdomain | zero | nodata，含义见 [DnsPackets.BlockMode]。 */
    var blockMode: String
        get() = sp.getString("blockMode", "nxdomain") ?: "nxdomain"
        set(v) = sp.edit().putString("blockMode", v).apply()

    /**
     * 接管国内公共解析器（[DnsTakeover.V4] 那 9 个地址）。
     *
     * 默认开：不少 App / SDK 不走系统解析器，自己把服务器写死成 `223.5.5.5`、
     * `114.114.114.114`，不开这个开关它们的查询根本不进隧道，规则一条也套不上。
     *
     * 代价是路由按目的 IP 生效，发往这 9 个地址的非 53 端口（按 IP 直连的 DoH 443、
     * DoT 853、当连通性探针的连接）也会进 tun 被回 RST / ICMP 不可达；ICMP echo（ping）
     * 由本机直接代答（延迟是假的，且分片的大包 ping 不回）。
     * 个别 App 因此「网络异常」时，把这里关掉即可回到上一版的行为（只接管系统 DNS 地址）。
     *
     * 建隧道时才读这个值，所以改动要重启防护才生效。增强模式有 0.0.0.0/0 全量路由，
     * 与它无关。
     */
    var dnsTakeover: Boolean
        get() = sp.getBoolean("dnsTakeover", true)
        set(v) = sp.edit().putBoolean("dnsTakeover", v).apply()

    var cacheEnabled: Boolean
        get() = sp.getBoolean("cacheEnabled", true)
        set(v) = sp.edit().putBoolean("cacheEnabled", v).apply()

    /**
     * 别名链复检：应答里的 CNAME / SVCB / HTTPS 目标也过一遍规则。
     *
     * 默认开。它拦的是「用户查的域名干净、但 CNAME 挂到了广告联盟」这一类，
     * 而这类是广告平台最常用的接法 —— 关掉它等于把规则库的覆盖面砍掉一半。
     *
     * 只有一种情况值得关：把内网域名指到了公网 CDN（或者反过来），
     * 别名目标正好撞在名单上，表现为「自己家的服务打不开」。
     */
    var cnameBlock: Boolean
        get() = sp.getBoolean("cnameBlock", true)
        set(v) = sp.edit().putBoolean("cnameBlock", v).apply()

    /**
     * 过期缓存兜底（stale）。
     *
     * 上游不通时，缓存里刚过期十几秒的应答仍然是可以用的：IP 没变、只是 TTL 走完了。
     * 关掉的话上游一抖就是 SERVFAIL，用户看到「网页打不开」，还会怪到本应用头上。
     *
     * 默认开。只有一个窗口（[DnsPipeline] 的 STALE_MS，15 秒），不做无限期兜底 ——
     * 上游把域名切到新 IP 之后还一直发旧地址，用户看到的是「连上了但一直转圈」，
     * 比直接报错更难排查。
     */
    var staleFallback: Boolean
        get() = sp.getBoolean("staleFallback", true)
        set(v) = sp.edit().putBoolean("staleFallback", v).apply()

    /**
     * 缓存 TTL 的下限（秒）。0 表示完全尊重上游给的 TTL。
     *
     * 原来的实现把这个值硬编码成 30：上游给 TTL=5 的记录会被钉住 30 秒，用户改完
     * 自己域名的解析、刷新半天不生效，第一反应是「这破软件把我的网搞坏了」。
     *
     * 默认 10 而不是 0，是个折中：0 会让 TTL=5 的记录 5 秒就过期，热门域名反复回源，
     * 上游查询量明显上升，弱网下更容易超时。10 秒既能让改解析尽快生效，
     * 又不至于把上游当软柿子捏。
     */
    var dnsMinTtl: Int
        get() = sp.getInt("dnsMinTtl", 10).coerceIn(0, 3600)
        set(v) = sp.edit().putInt("dnsMinTtl", v.coerceIn(0, 3600)).apply()

    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(v) = sp.edit().putBoolean("autoUpdate", v).apply()

    /**
     * VPN 被系统撤销后是否自动重连。
     *
     * 系统只会调用 [DnsVpnService.onRevoke]，不告诉原因。判定顺序：没有别的 VPN（且没有正在建立
     * 的别的 VPN）才连回去；检测到别的 VPN 占用就让位并挂监听，等它退出再自动恢复 —— 绝不抢，
     * 抢回去会把对方那条直接顶掉；VPN 授权被收回（prepare 返回非空）时只留通知。
     *
     * 默认开：国产 ROM 的省电策略、安全中心清理都会断开 VPN，每次都要手动重开太折腾。
     */
    var autoReconnect: Boolean
        get() = sp.getBoolean("autoReconnect", true)
        set(v) = sp.edit().putBoolean("autoReconnect", v).apply()

    var customRules: String
        get() = sp.getString("customRules", "") ?: ""
        set(v) = sp.edit().putString("customRules", v).apply()

    /** 内置策略的显示名，可以改。 */
    var builtinName: String
        get() = sp.getString("builtinName", "内置策略") ?: "内置策略"
        set(v) = sp.edit().putString("builtinName", v).apply()

    /** 内置策略最近一次成功更新后的规则条数（0 表示还没更新过，用打包副本）。 */
    var builtinCount: Int
        get() = sp.getInt("builtinCount", 0)
        set(v) = sp.edit().putInt("builtinCount", v).apply()

    /** 内置策略最近一次成功更新的时间。 */
    var builtinUpdatedAt: Long
        get() = sp.getLong("builtinUpdatedAt", 0L)
        set(v) = sp.edit().putLong("builtinUpdatedAt", v).apply()

    /** 内置策略整条是否启用（对应订阅列表里置顶的那一行）。 */
    var builtinEnabled: Boolean
        get() = sp.getBoolean("builtinEnabled", true)
        set(v) = sp.edit().putBoolean("builtinEnabled", v).apply()

    /** 被停用的内置规则（按整行文本记录），空集表示全部启用。 */
    var builtinDisabled: Set<String>
        get() = sp.getStringSet("builtinDisabled", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("builtinDisabled", v).apply()

    var lastUpdateAll: Long
        get() = sp.getLong("lastUpdateAll", 0L)
        set(v) = sp.edit().putLong("lastUpdateAll", v).apply()

    /**
     * 上次「自动更新尝试」的时间，不论成败。0 = 从没试过。
     *
     * 和 [lastUpdateAll]（上次成功）分开：只看成功时间的话，拉取失败后下一次亮屏
     * 会立刻再拉，地址填错或服务器挂着就变成每天几十次无用请求。这条只用来给自动
     * 更新自己退避，概览页显示的仍然是成功时间。不进备份，理由同跳过规则那一份。
     */
    var lastAutoTry: Long
        get() = sp.getLong("lastAutoTry", 0L)
        set(v) = sp.edit().putLong("lastAutoTry", v).apply()

    /** 增强模式：接管指定应用的 TCP 流量，按 SNI 拦截。默认关闭。 */
    var enhanceEnabled: Boolean
        get() = sp.getBoolean("enhanceEnabled", false)
        set(v) = sp.edit().putBoolean("enhanceEnabled", v).apply()

    /** 增强模式作用的应用包名，只挂这一个，其它应用完全不进 tun。 */
    /** 命中 SNI 广告规则时是否直接阻断连接。 */
    var sniBlockEnabled: Boolean
        get() = sp.getBoolean("sniBlockEnabled", true)
        set(v) = sp.edit().putBoolean("sniBlockEnabled", v).apply()

    /** 连带拦抖音直播 CDN（会断红果直播功能），默认关 */
    var blockLiveCdn: Boolean
        get() = sp.getBoolean("blockLiveCdn", false)
        set(v) = sp.edit().putBoolean("blockLiveCdn", v).apply()

    var enhancePackage: String
        get() = sp.getString("enhancePackage", "com.phoenix.read") ?: "com.phoenix.read"
        set(v) = sp.edit().putString("enhancePackage", v.trim()).apply()

    /**
     * 最近一次解析结果。
     *
     * 概览页每秒要读一次订阅列表（算「N 条订阅」和规则榜），每次都 new 一遍 JSONArray +
     * 每个订阅一个 JSONObject，纯属白烧 CPU。这里按原始 JSON 字符串做键缓存：
     * 内容没变就直接返回，[saveSubs] 写入后 raw 必然变化，缓存自动失效，不需要手动清。
     */
    private var subsCacheRaw: String? = null
    private var subsCacheList: List<SubEntry> = emptyList()

    @Synchronized
    fun loadSubs(): MutableList<SubEntry> {
        val raw = sp.getString("subs", "") ?: ""
        if (raw == subsCacheRaw) return subsCacheList.toMutableList()
        val out = mutableListOf<SubEntry>()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(
                        SubEntry(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            url = o.optString("url"),
                            count = o.optInt("count", 0),
                            updatedAt = o.optLong("updatedAt", 0L),
                            enabled = o.optBoolean("enabled", true)
                        )
                    )
                }
            }
        }
        subsCacheRaw = raw
        subsCacheList = out
        return out.toMutableList()
    }

    fun saveSubs(list: List<SubEntry>) {
        val arr = JSONArray()
        list.forEach {
            val o = JSONObject()
            o.put("id", it.id)
            o.put("name", it.name)
            o.put("url", it.url)
            o.put("count", it.count)
            o.put("updatedAt", it.updatedAt)
            o.put("enabled", it.enabled)
            arr.put(o)
        }
        sp.edit().putString("subs", arr.toString()).apply()
    }
}
