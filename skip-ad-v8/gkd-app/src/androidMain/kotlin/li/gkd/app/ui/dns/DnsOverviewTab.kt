package li.gkd.app.ui.dns

import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import li.gkd.app.dns.DailyStats
import li.gkd.app.dns.DnsColors
import li.gkd.app.dns.DnsVpnService
import li.gkd.app.dns.Prefs
import li.gkd.app.dns.Stats
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkSettingItem

@Composable
internal fun DnsOverviewTab() {
    val ctx = LocalContext.current
    val tick = DnsTicker()
    // 启动阶段的错误必须看得见：以前 startForegroundService 抛异常被 runCatching 静默吞掉，
    // 用户看到的就是「点了没反应」。
    var startError by remember { mutableStateOf<String?>(null) }
    var launching by remember { mutableStateOf(false) }
    var launchAt by remember { mutableStateOf(0L) }

    fun launchService() {
        launching = true
        launchAt = System.currentTimeMillis()
        val err = runCatching { startDnsService(ctx) }.exceptionOrNull()
        if (err != null) launching = false
        startError =
            err?.let {
                val detail = it.message?.takeIf { m -> m.isNotBlank() }
                buildString {
                    append("启动失败：")
                    append(it.javaClass.simpleName)
                    if (detail != null) append(" · ").append(detail)
                }
            }
    }

    // 走正规的授权回调，而不是靠心跳轮询：Activity 被系统回收重建时 pendingStart 会丢，
    // 表现为「授权完还是没起来」。
    val vpnAuth =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // 不看 resultCode：部分厂商 ROM 授权后仍回 CANCELED，以 prepare() 的真实状态为准。
            if (runCatching { VpnService.prepare(ctx) }.getOrNull() == null) {
                launchService()
            } else {
                startError = "未获得 VPN 授权，DNS 过滤无法启动"
            }
        }

    val running = DnsVpnService.isRunning()

    val startFilter = {
        startError = null
        val prepare = runCatching { VpnService.prepare(ctx) }.getOrNull()
        if (prepare != null) {
            val opened = runCatching { vpnAuth.launch(prepare) }.exceptionOrNull()
            if (opened != null) {
                startError = "无法打开 VPN 授权页：${opened.javaClass.simpleName}"
            }
        } else {
            launchService()
        }
    }

    // 订阅心跳，保证 running / Stats 这些普通字段的变化每秒反映到界面；
    // 同时收敛「启动中」：起来了就撤掉，超过 8 秒还没起来就给明确结论。
    LaunchedEffect(tick) {
        if (launching) {
            if (DnsVpnService.isRunning()) {
                launching = false
            } else if (System.currentTimeMillis() - launchAt > 8_000L) {
                launching = false
                if (startError == null && Stats.lastError.isBlank()) {
                    startError = "启动超时：系统未建立 VPN。请确认已授权，并检查是否有其它 VPN / 代理正在运行"
                }
            }
        }
    }

    Column(
        modifier =
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatusCard(
            running = running,
            launching = launching,
            onToggle = {
                if (running) {
                    DnsVpnService.stop(ctx)
                } else {
                    startFilter()
                }
            },
        )

        StatsCard()

        TrendCard(tick)

        Column {
            // 注意：GkSettingItem 的 suffix 只在传了 subtitle 时才会渲染
            // （suffix 是拼在副标题行里的），只传 suffix 会整行空白——
            // 这就是「条目有标题没数值」的原因。这里统一改用 subtitle 放值，
            // 与设置页的用法一致。
            GkSettingItem(
                title = "上游 DNS",
                subtitle = Stats.upstreamText,
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "当前网络",
                subtitle = Stats.networkText,
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "监听地址",
                subtitle = Stats.listenText,
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "链路自检",
                // 空串＝服务刚起来、探针还没跑完；停了就直接显示 —
                subtitle = Stats.selftest.ifBlank { if (running) "检测中…" else "—" },
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "已生效规则",
                subtitle = "${Stats.rules} 条",
                imageVector = null,
                onClick = null,
            )
            // 这两项只在开关打开时才有意义，关掉时直接说明「已关闭」，
            // 免得用户对着恒为 0 的数字怀疑功能坏了。
            GkSettingItem(
                title = "别名链拦截",
                subtitle =
                    if (Prefs.cnameBlock) {
                        "${Stats.cnameBlocked.get()} 次"
                    } else {
                        "已关闭"
                    },
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "过期缓存兜底",
                subtitle =
                    if (Prefs.staleFallback) {
                        "${Stats.staleServed.get()} 次"
                    } else {
                        "已关闭"
                    },
                imageVector = null,
                onClick = null,
            )
            GkSettingItem(
                title = "运行时长",
                subtitle =
                    if (running && Stats.startedAt > 0) {
                        formatDuration(System.currentTimeMillis() - Stats.startedAt)
                    } else {
                        "—"
                    },
                imageVector = null,
                onClick = null,
            )
        }

        val shownError = startError ?: Stats.lastError.takeIf { it.isNotBlank() }
        if (shownError != null) {
            Text(
                text = shownError,
                style = MaterialTheme.typography.bodySmall,
                color = DnsColors.DANGER.let { Color(it) },
            )
        }

        // VPN 建立成功但一条查询都没进来，几乎都是 DNS 被别的通道接管了；
        // 不提示的话用户只会看到「日志为空」，无从判断是坏了还是被绕过。
        if (Stats.running && Stats.vpnUp && !launching && Stats.total.get() == 0L && shownError == null) {
            val pdns = remember(tick) { privateDnsState(ctx) }
            val routed = remember(tick) { systemDnsPointsToUs(ctx) }
            Text(
                text =
                    when {
                        pdns != null ->
                            "系统「私人 DNS」已开启（$pdns）：查询走 853 端口加密直达外部服务器，" +
                                "不经过本机过滤器，所以既看不到日志也拦不住。请先关闭私人 DNS。"
                        // 增强模式不接管全局 DNS，上面那条「系统没指过来」的判断在这里不成立
                        Stats.enhanceMode ->
                            "增强模式只接管目标应用的流量（含它的 DNS），查询为 0 说明那个应用" +
                                "还没发起新的解析。打开它试一下；要拦全局 DNS 请到设置里关掉增强模式。"
                        // 自检已经问过 tun 那一侧了：链路不通就直说，别让用户去猜系统设置
                        Stats.selftest.isNotBlank() && !Stats.selftestOk ->
                            "自检未通过：tun 一条报文都没收到，过滤器这一侧没建立成功。" +
                                "请先关掉其它 VPN / 代理再开一次；仍然不行就重启手机。"
                        // 最常见的一种：tun 是通的，但系统还没把 DNS 指过来，所以没有查询
                        !routed ->
                            "系统还没把 DNS 指向本机过滤器，所以暂时没有查询。" +
                                "锁屏再解锁、或切换一次网络，可强制系统重新下发 DNS；" +
                                "之后打开任意网页或应用就会出现记录。"
                        Stats.selftestOk ->
                            "链路正常、系统也已接管，只是暂时没有应用发起新的解析——" +
                                "系统和应用都会缓存已解析过的域名。换个应用或打开新网页就会有记录。"
                        else ->
                            "过滤已开启，但还没有查询经过过滤器。" +
                                "如果网页可以正常打开，检查是否有其它 VPN / 代理接管了 DNS，或应用使用了自带的加密 DNS"
                    },
                style = MaterialTheme.typography.bodySmall,
                color = DnsColors.DANGER.let { Color(it) },
            )
            if (pdns != null) {
                OutlinedButton(
                    onClick = { openPrivateDnsSettings(ctx) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("打开私人 DNS 设置")
                }
            }
        }

        OutlinedButton(
            onClick = { Stats.clearLog() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("清空查询日志")
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun StatusCard(
    running: Boolean,
    launching: Boolean,
    onToggle: () -> Unit,
) {
    // 用主题容器色而不是固定色值：深色模式下固定浅绿底会让说明文字看不清。
    val container =
        if (running) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant
    val titleColor =
        if (running) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface
    val bodyColor =
        if (running) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
        else MaterialTheme.colorScheme.onSurfaceVariant
    val iconTint =
        if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (running) GkIcons.VerifiedUser else GkIcons.WarningAmber,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(36.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text =
                            when {
                                running -> "DNS 防护中"
                                launching -> "正在启动…"
                                else -> "已暂停"
                            },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                    )
                    Text(
                        text =
                            when {
                                running ->
                                    "${Stats.networkText} · 拦截 ${Stats.blocked.get()} / 查询 ${Stats.total.get()}"
                                launching -> "正在申请系统 VPN 授权并建立本地连接"
                                else -> "开启后按规则拦截广告域名，仅影响本机 DNS 查询"
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = bodyColor,
                    )
                }
            }
            Button(
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth(),
                enabled = !launching,
            ) {
                Text(
                    when {
                        running -> "停止过滤"
                        launching -> "启动中…"
                        else -> "开始过滤"
                    }
                )
            }
        }
    }
}

@Composable
private fun StatsCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "本次统计",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCell("查询", Stats.total.get(), Modifier.weight(1f))
                StatCell("拦截", Stats.blocked.get(), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCell("缓存命中", Stats.cached.get(), Modifier.weight(1f))
                StatCell("失败", Stats.failed.get(), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatCell(
    label: String,
    value: Long,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 近 7 天拦截趋势（数据来自 [DailyStats]，跨服务重启累计）。
 *
 * 柱高 = 当天拦截数，今天用品牌绿，其余用浅一档的主题色；缺天由 DailyStats 补零，
 * 固定 7 根柱子便于对照。整张卡只读内存快照，不落盘。
 */
@Composable
private fun TrendCard(tick: Int) {
    val days = remember(tick) { DailyStats.snapshot(7) }
    val totalQ = days.sumOf { it.total }
    val totalB = days.sumOf { it.blocked }
    val maxB = days.maxOfOrNull { it.blocked } ?: 0L
    val rate = if (totalQ > 0L) totalB * 100.0 / totalQ else 0.0
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "近 7 天拦截",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier.fillMaxWidth().height(72.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                days.forEachIndexed { i, d ->
                    val h =
                        if (maxB <= 0L) 2.dp
                        else ((d.blocked.toFloat() / maxB) * 68f).dp.coerceAtLeast(2.dp)
                    Box(
                        modifier =
                            Modifier.weight(1f).height(h)
                                .background(
                                    color =
                                        if (i == days.lastIndex) Color(DnsColors.ACCENT)
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(3.dp),
                                )
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                days.forEachIndexed { i, d ->
                    Text(
                        text =
                            if (i == days.lastIndex) "今天"
                            else "${d.date.monthValue}/${d.date.dayOfMonth}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                text =
                    if (totalQ > 0L)
                        "近 7 天拦截 $totalB 次 / 查询 $totalQ 次 · 拦截率 ${"%.1f".format(rate)}%"
                    else
                        "近 7 天还没有查询记录，开启过滤后这里会按天累计",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
