package li.gkd.app.ui.dns

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import li.gkd.app.dns.DnsVpnService
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 统一的秒级心跳。
 *
 * DNS 的计数与日志都在 [li.gkd.app.dns.Stats] 里用 Atomic 维护，不进入 Compose 的快照系统，
 * 因此靠这个 tick 触发重组把最新值读出来——与原 View 版「每秒 refresh 一次」的语义一致。
 */
@Composable
internal fun DnsTicker(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    return tick
}

/** 启动 DNS 前台服务。Android 8+ 必须走 startForegroundService。 */
internal fun startDnsService(ctx: Context) {
    val intent = DnsVpnService.startIntent(ctx)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ctx.startForegroundService(intent)
    } else {
        ctx.startService(intent)
    }
}

/** 运行时长：超过 1 小时只显示时分，避免长字符串挤坏布局。 */
internal fun formatDuration(ms: Long): String {
    if (ms <= 0) return "—"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours} 时 ${minutes} 分"
        minutes > 0 -> "${minutes} 分 ${seconds} 秒"
        else -> "${seconds} 秒"
    }
}

/**
 * 时间戳格式化；0 表示从未发生。
 *
 * 日志页每秒会为可见行重算一次时间文案，[SimpleDateFormat] 非线程安全且构造成本不低，
 * 这里按线程缓存一份，避免高频重组时反复 new。
 */
private val timestampFormat: ThreadLocal<SimpleDateFormat> =
    ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

internal fun formatTimestamp(ts: Long): String {
    if (ts <= 0L) return "从未"
    return timestampFormat.get()?.format(Date(ts)) ?: "—"
}

/** 统一提示出口，避免各页面各写一份 Toast。 */
internal fun toastMessage(ctx: Context, msg: String) {
    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

/**
 * 系统「私人 DNS」当前是否开启，开启时返回它的显示名。
 *
 * 私人 DNS 用的是 853 端口的加密查询（DoT），直接发给外部服务器，不走 VPN 下发的
 * DNS 地址（10.111.0.1），所以过滤器一条查询都收不到、也拦不住。
 * 返回 null 表示关闭，或系统没有这项设置。
 */
@SuppressLint("PrivateApi")
internal fun privateDnsState(ctx: Context): String? {
    val cr = ctx.contentResolver
    val mode =
        runCatching { Settings.Global.getString(cr, "private_dns_mode") }
            .getOrNull()
            ?: return null
    return when (mode) {
        "hostname" -> {
            val host =
                runCatching { Settings.Global.getString(cr, "private_dns_specifier") }
                    .getOrNull()
            if (host.isNullOrBlank()) "指定服务器" else host
        }
        // 自动模式：能连上 DoT 就走加密，连不上才回落明文，同样可能把查询带走
        "opportunistic" -> "自动"
        else -> null
    }
}

/**
 * 系统「私人 DNS」设置页的 action 值。
 *
 * 没有用 `Settings.ACTION_PRIVATE_DNS_SETTINGS`：本机 SDK 的 android.jar 是精简 stub，
 * 缺这个 API 28 才加的常量，直接引用编不过。字符串是系统公开且稳定的值；
 * 老系统没有这个页面时 startActivity 会抛 ActivityNotFoundException，下面会回退到无线设置。
 */
private const val ACTION_PRIVATE_DNS = "android.settings.PRIVATE_DNS_SETTINGS"

/** 跳到系统「私人 DNS」设置页；没有这个页面的老系统回退到无线设置。 */
internal fun openPrivateDnsSettings(ctx: Context) {
    val ok =
        runCatching {
            ctx.startActivity(
                Intent(ACTION_PRIVATE_DNS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    if (!ok) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/**
 * 系统当前下发的 DNS 是否已经指向本机过滤器。
 *
 * 这是「开关开了但查询为 0」最直接的一问：刚从 establish() 回来时，系统往往还没把
 * 默认网络重新评估完，resolver 手里仍是运营商的 DNS，要等一次断网重连（锁屏解锁、
 * 切换网络）才换过来。此时 tun 建得好好的，只是没人往这儿发查询。
 *
 * 和「自检」分开：自检证明 tun 这一侧能收能回，这里证明系统那一侧到底指没指过来。
 */
internal fun systemDnsPointsToUs(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
    val lp = runCatching { cm.getLinkProperties(cm.activeNetwork) }.getOrNull() ?: return false
    return lp.dnsServers.any { it is Inet4Address && it.hostAddress == DnsVpnService.DNS_ADDR }
}
