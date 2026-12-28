package li.gkd.app.ui.dns

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import li.gkd.app.dns.LogEntry
import li.gkd.app.dns.Observe
import li.gkd.app.dns.RuleActions
import li.gkd.app.dns.Stats

private const val LOG_RENDER_LIMIT = 500

/** 日志筛选：0 全部、1 仅拦截、2 仅放行。 */
private const val FILTER_ALL = 0
private const val FILTER_BLOCKED = 1
private const val FILTER_PASSED = 2

/** 帧间隔超过它就算「中途断过」：正常刷新 1 秒一帧，切走再回来至少几秒。 */
private const val OBSERVE_STALL_MS = 4_000L

private const val OBSERVE_LONG_PRESS_HINT = "长按任意一条：拦截 / 放行该域名，规则直接写进自定义规则"
private const val OBSERVE_HINT = "已开始观察：切到目标 App 复现，回来自动弹结果（留在此页则倒计时结束即弹）"

/** 观察结果：候选域名、真实跨度（毫秒）、中途是否切走过。 */
private data class ObserveResult(
    val list: List<Observe.Candidate>,
    val spanMs: Long,
    val stalled: Boolean,
)

@Composable
internal fun DnsLogTab(onOpenRules: () -> Unit = {}) {
    val ctx = LocalContext.current
    val tick = DnsTicker()
    var filter by remember { mutableStateOf(FILTER_ALL) }
    var selected by remember { mutableStateOf<LogEntry?>(null) }
    var actionTarget by remember { mutableStateOf<LogEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    // 短时域名观察：窗口起点/终点（墙钟毫秒）。observeUntil <= 0 表示不在观察中。
    var observeStart by remember { mutableStateOf(0L) }
    var observeUntil by remember { mutableStateOf(0L) }
    var observeLastTick by remember { mutableStateOf(0L) }
    // 观察期间是否曾经断过帧：只看收窗那一帧会漏掉「中段切走、回来还没到期」的断口
    var observeStalled by remember { mutableStateOf(false) }
    var observeResult by remember { mutableStateOf<ObserveResult?>(null) }

    // 每秒刷新一帧时检查观察窗口：到点收窗并弹候选（切走时界面不刷新，回来那一帧才收）
    LaunchedEffect(tick) {
        if (observeUntil <= 0L) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val gap = if (observeLastTick > 0L) now - observeLastTick else 0L
        if (now < observeUntil) {
            if (gap > OBSERVE_STALL_MS) observeStalled = true
            observeLastTick = now
            return@LaunchedEffect
        }
        val since = observeStart
        val stalled = observeStalled || gap > OBSERVE_STALL_MS
        observeStart = 0L
        observeUntil = 0L
        observeLastTick = 0L
        observeStalled = false
        val spanMs = now - since
        val list = Observe.candidates(Stats.snapshot(), since)
        if (list.isEmpty()) {
            val away = if (stalled) "（中途切走的时间也算在内，可能混入别的 App 的后台请求）" else ""
            toastMessage(ctx, "这 ${Observe.spanLabel(spanMs)}内没有出现未被拦截的域名$away")
        } else {
            observeResult = ObserveResult(list, spanMs, stalled)
        }
    }

    // 复制域名两个弹窗都要用，抽一处：以前只有长按菜单有，单击看详情时反而没法复制。
    val copyHost: (String) -> Unit = { host ->
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("dns-host", host))
        toastMessage(ctx, "已复制 $host")
    }

    // snapshot() 返回的是快照副本，倒序后取最近 N 条，避免长列表全量渲染。
    val entries =
        remember(tick, filter) {
            val all = Stats.snapshot().asReversed()
            val picked =
                when (filter) {
                    FILTER_BLOCKED -> all.filter { it.blocked }
                    // 失败（SERVFAIL）既不是拦截也不是放行，「仅放行」里不该出现
                    FILTER_PASSED -> all.filter { !it.blocked && !it.failed }
                    else -> all
                }
            picked.take(LOG_RENDER_LIMIT)
        }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = filter == FILTER_ALL,
                onClick = { filter = FILTER_ALL },
                label = { Text("全部") },
            )
            FilterChip(
                selected = filter == FILTER_BLOCKED,
                onClick = { filter = FILTER_BLOCKED },
                label = { Text("仅拦截") },
            )
            FilterChip(
                selected = filter == FILTER_PASSED,
                onClick = { filter = FILTER_PASSED },
                label = { Text("仅放行") },
            )
            Box(Modifier.weight(1f))
            Text(
                text = "${entries.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 清空入口放在这里：概览页那个按钮在另一屏，看日志时想清空还得先退回去
            Text(
                text = "清空",
                modifier =
                    Modifier.clickable { confirmClear = true }
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }

        // 观察入口 + 提示：观察窗口实际是「点击到回来」（切走界面就不刷新，回来才收窗）
        val observing = observeUntil > 0L
        val observeLeft =
            if (observing) ((observeUntil - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(1)
            else 0L
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (observing) OBSERVE_HINT else OBSERVE_LONG_PRESS_HINT,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (observing) "观察中 ${observeLeft}s · 取消" else "观察 10 秒",
                modifier =
                    Modifier.clickable {
                        val now = System.currentTimeMillis()
                        if (observeUntil > 0L) {
                            observeStart = 0L
                            observeUntil = 0L
                            observeLastTick = 0L
                            observeStalled = false
                        } else if (!Stats.logEnabled) {
                            toastMessage(ctx, "查询日志已关闭，先去设置里打开才能观察")
                        } else {
                            observeStart = now
                            observeUntil = now + Observe.WINDOW_MS
                            observeLastTick = now
                            observeStalled = false
                        }
                    }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (observing) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }

        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // 空态要区分原因：开关关了、查询没进来、还是日志刚清空，不然用户无从下手。
                val hint =
                    remember(tick, filter) {
                        when {
                            !Stats.logEnabled -> "查询明细记录已关闭\n（设置 → 记录查询明细）"
                            Stats.total.get() == 0L ->
                                if (Stats.running && Stats.vpnUp) {
                                    val pdns = privateDnsState(ctx)
                                    if (pdns != null) {
                                        "过滤已开启，但没有任何查询经过过滤器\n" +
                                            "系统「私人 DNS」已开启（$pdns）：查询走 853 端口加密直达，" +
                                            "不经过本机过滤器。请到系统设置里关闭私人 DNS"
                                    } else if (Stats.enhanceMode) {
                                        "过滤已开启，但没有任何查询经过过滤器\n" +
                                            "增强模式只接管目标应用：打开那个应用才会有记录"
                                    } else if (!systemDnsPointsToUs(ctx)) {
                                        // tun 建好了但系统还没把 DNS 指过来，这一段时间里确实没有查询
                                        "过滤已开启，但没有任何查询经过过滤器\n" +
                                            "系统还没把 DNS 指向本机过滤器：锁屏再解锁、或切换一次网络，" +
                                            "可强制系统重新下发，之后就会出现记录"
                                    } else {
                                        "过滤已开启，但没有任何查询经过过滤器\n" +
                                            "常见原因：应用还没发起新的解析（域名有缓存），" +
                                            "或其它 VPN / 代理接管了 DNS"
                                    }
                                } else {
                                    "开启过滤后，这里会显示每个域名的查询与拦截情况"
                                }
                            else ->
                                "暂无" +
                                    when (filter) {
                                        FILTER_BLOCKED -> "拦截"
                                        FILTER_PASSED -> "放行"
                                        else -> "查询"
                                    } + "记录"
                        }
                    }
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                // 不用 host 做 key：同一毫秒内同域名可能重复，key 不唯一会直接抛异常。
                items(entries) { entry ->
                    LogRow(
                        entry = entry,
                        onClick = { selected = entry },
                        onLongClick = { actionTarget = entry },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    // 清空不可撤销，加一道确认；统计数字不受影响，只清明细
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空查询记录？") },
            text = { Text("只清空下面这份明细列表，查询数、拦截数等统计保持不变。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        Stats.clearLog()
                        confirmClear = false
                        toastMessage(ctx, "已清空查询记录")
                    },
                ) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }

    val current = selected
    if (current != null) {
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(current.host) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text =
                            buildString {
                                append(
                                    when {
                                        current.blocked -> "已拦截"
                                        current.failed -> "查询失败（无可用应答，已回 SERVFAIL）"
                                        else -> "已放行"
                                    }
                                )
                                append(" · ")
                                append(if (current.tcp) "TCP" else "UDP")
                                if (current.cached) append(" · 缓存命中")
                                if (current.stale) append(" · 过期兜底")
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "可把该域名写进自定义规则，下次查询立即生效。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                Text(
                    text = "拦截",
                    modifier =
                        Modifier.clickable {
                            toastMessage(ctx, RuleActions.applyRule(ctx, current.host, true))
                            selected = null
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            toastMessage(ctx, RuleActions.applyRule(ctx, current.host, false))
                            selected = null
                        },
                    ) {
                        Text("放行")
                    }
                    TextButton(onClick = { copyHost(current.host) }) { Text("复制域名") }
                    TextButton(onClick = { selected = null }) { Text("关闭") }
                }
            },
        )
    }

    // 长按直达动作：跳过详情，直接选拦截 / 放行。
    val target = actionTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(target.host) },
            text = {
                Text(
                    text =
                        buildString {
                            append("写入自定义规则并立即生效。")
                            append(
                                when {
                                    target.blocked -> "当前：已拦截"
                                    target.failed -> "当前：查询失败"
                                    else -> "当前：已放行"
                                }
                            )
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        toastMessage(ctx, RuleActions.applyRule(ctx, target.host, true))
                        actionTarget = null
                    },
                ) {
                    Text("拦截")
                }
            },
            dismissButton = {
                // 与原版长按菜单一致：拦截、放行（例外）、复制域名。
                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    TextButton(
                        onClick = {
                            toastMessage(ctx, RuleActions.applyRule(ctx, target.host, false))
                            actionTarget = null
                        },
                    ) {
                        Text("放行")
                    }
                    TextButton(onClick = { copyHost(target.host) }) { Text("复制域名") }
                    TextButton(onClick = { actionTarget = null }) { Text("关闭") }
                }
            },
        )
    }
    val result = observeResult
    if (result != null) {
        val span = Observe.spanLabel(result.spanMs)
        val away = if (result.stalled) "（中途切走的时间也算在内，可能混入别的 App 的后台请求）" else ""
        AlertDialog(
            onDismissRequest = { observeResult = null },
            title = { Text("观察结果（${result.list.size} 个未拦截域名）") },
            text = {
                Column {
                    Text(
                        text = "这 ${span}里被查询过、但没有被现有规则拦截的域名（按次数排序）。" +
                            "点「拦截」直接写进自定义规则并立即生效；点「放行」加例外。$away",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(result.list) { c ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = c.host,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                Text(
                                    text = "×${c.count}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "拦截",
                                    modifier =
                                        Modifier.clickable {
                                            toastMessage(ctx, RuleActions.applyRule(ctx, c.host, true))
                                            observeResult =
                                                result.copy(list = result.list.filter { it.host != c.host })
                                        }.padding(horizontal = 4.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "放行",
                                    modifier =
                                        Modifier.clickable {
                                            toastMessage(ctx, RuleActions.applyRule(ctx, c.host, false))
                                            observeResult =
                                                result.copy(list = result.list.filter { it.host != c.host })
                                        }.padding(horizontal = 4.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { observeResult = null }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        observeResult = null
                        onOpenRules()
                    },
                ) {
                    Text("去自定义规则")
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogRow(
    entry: LogEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // 走主题容器色，深色模式下也能保证前景/背景对比度。
    val badgeBg =
        when {
            entry.blocked -> MaterialTheme.colorScheme.errorContainer
            entry.failed -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.primaryContainer
        }
    val badgeFg =
        when {
            entry.blocked -> MaterialTheme.colorScheme.onErrorContainer
            entry.failed -> MaterialTheme.colorScheme.onTertiaryContainer
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        }
    Row(
        modifier =
            Modifier.fillMaxWidth()
                // 单击看详情（含拦截/放行），长按直达拦截/放行。
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier.background(color = badgeBg, shape = RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text =
                    when {
                        entry.blocked -> "拦截"
                        entry.failed -> "失败"
                        else -> "放行"
                    },
                style = MaterialTheme.typography.labelSmall,
                color = badgeFg,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.host,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text =
                    buildString {
                        append(formatTimestamp(entry.time))
                        if (entry.tcp) append(" · TCP")
                        if (entry.cached) append(" · 缓存")
                        if (entry.stale) append(" · 过期兜底")
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
