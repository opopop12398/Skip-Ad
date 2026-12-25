package li.gkd.app.ui.dns

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import li.gkd.app.dns.Backup
import li.gkd.app.dns.BypassApps
import li.gkd.app.dns.DnsInfo
import li.gkd.app.dns.DnsTakeover
import li.gkd.app.dns.Diagnostics
import li.gkd.app.dns.DnsVpnService
import li.gkd.app.dns.Prefs
import li.gkd.app.dns.Stats
import li.gkd.app.dns.Upstreams
import li.gkd.app.ui.component.GkPageBottomSpace
import li.gkd.app.ui.component.GkSettingItem
import li.gkd.app.ui.component.GkTextSwitch

/** 设置页里所有弹窗的目标，避免为每个对话框单开一个状态位。 */
private enum class SettingsDialog {
    BlockMode,
    UpstreamMode,
    CustomUpstream,
    EnhancePackage,
    MinTtl,
}

@Composable
internal fun DnsSettingsTab() {
    val ctx = LocalContext.current
    var logEnabled by remember { mutableStateOf(Prefs.logEnabled) }
    var cacheEnabled by remember { mutableStateOf(Prefs.cacheEnabled) }
    var cnameBlock by remember { mutableStateOf(Prefs.cnameBlock) }
    var staleFallback by remember { mutableStateOf(Prefs.staleFallback) }
    var minTtl by remember { mutableStateOf(Prefs.dnsMinTtl) }
    var autoUpdate by remember { mutableStateOf(Prefs.autoUpdate) }
    var enhanceEnabled by remember { mutableStateOf(Prefs.enhanceEnabled) }
    var sniBlockEnabled by remember { mutableStateOf(Prefs.sniBlockEnabled) }
    var blockLiveCdn by remember { mutableStateOf(Prefs.blockLiveCdn) }
    var hideRecents by remember { mutableStateOf(Prefs.hideRecents) }
    var autoReconnect by remember { mutableStateOf(Prefs.autoReconnect) }
    var bypass by remember { mutableStateOf(Prefs.bypassPackages) }
    var takeover by remember { mutableStateOf(Prefs.dnsTakeover) }
    var showBypass by remember { mutableStateOf(false) }
    var upstreamMode by remember { mutableStateOf(Prefs.upstreamMode) }
    var customUpstream by remember { mutableStateOf(Prefs.customUpstream) }
    var enhancePackage by remember { mutableStateOf(Prefs.enhancePackage) }
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }

    // 从系统 VPN 设置页返回后要重算：用户可能刚把「始终开启」关掉或开上
    var alwaysOnMine by remember { mutableStateOf(DnsVpnService.alwaysOnIsMine(ctx)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                alwaysOnMine = DnsVpnService.alwaysOnIsMine(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    ) {
        SectionTitle("过滤行为")
        GkTextSwitch(
            title = "记录查询明细",
            subtitle = "关闭后只保留计数，不再记录域名",
            checked = logEnabled,
            onCheckedChange = {
                logEnabled = it
                Prefs.logEnabled = it
            },
        )
        GkTextSwitch(
            title = "启用 DNS 缓存",
            subtitle = "命中缓存的查询不再上行，降低延迟",
            checked = cacheEnabled,
            onCheckedChange = {
                cacheEnabled = it
                Prefs.cacheEnabled = it
            },
        )
        GkTextSwitch(
            title = "按别名链判定（CNAME 复检）",
            subtitle = "除了查询的域名，也看应答最终指向谁。广告常把正常域名 CNAME 挂到联盟域名上，只看前者永远拦不到",
            checked = cnameBlock,
            onCheckedChange = {
                cnameBlock = it
                Prefs.cnameBlock = it
            },
        )
        GkTextSwitch(
            title = "上游不通时用旧结果兜底",
            subtitle = "刚过期十几秒、IP 未变的缓存仍然可用，避免上游一抖就打不开网页",
            checked = staleFallback,
            onCheckedChange = {
                staleFallback = it
                Prefs.staleFallback = it
            },
        )
        GkSettingItem(
            title = "缓存 TTL 下限",
            subtitle = minTtlLabel(minTtl),
            onClick = { dialog = SettingsDialog.MinTtl },
        )
        GkSettingItem(
            title = "拦截响应方式",
            subtitle = blockModeLabel(Prefs.blockMode),
            onClick = { dialog = SettingsDialog.BlockMode },
        )
        GkSettingItem(
            title = "按应用排除",
            subtitle =
                if (bypass.isEmpty()) "这些应用不走本地过滤，DNS 直接由系统解析"
                else "已排除 ${bypass.size} 个应用（其流量不进 VPN）",
            onClick = { showBypass = true },
        )
        GkTextSwitch(
            title = "接管国内公共解析器",
            subtitle = "把阿里/腾讯/114/百度/360 这 ${DnsTakeover.V4.size} 个公共 DNS 地址也纳入隧道，" +
                "App 自己写死 DNS 的查询（如 223.5.5.5、114.114.114.114）也能走过滤、缓存和日志。" +
                "代价：发往这些地址的非 53 端口连接（按 IP 直连的 DoH、DoT、连通性探测）会被直接拒绝；" +
                "ICMP ping 仍通，但回显由本机代答、延迟不可信 —— 个别 App 网络异常时把这里关掉再试。" +
                "关闭后只接管系统 DNS 地址。保存后会重启一次防护（约 1.5 秒）；" +
                "增强模式下本项不生效，改了也不会重启。",
            checked = takeover,
            onCheckedChange = { on ->
                if (on != Prefs.dnsTakeover) {
                    takeover = on
                    Prefs.dnsTakeover = on
                    if (Stats.running) {
                        if (Prefs.enhanceEnabled) {
                            // 增强模式走 0.0.0.0/0 全量路由，这 9 条 /32 根本没往 Builder 里加，
                            // 重启纯属白断一次网；值照写，等用户切回普通模式建隧道时自然生效
                            toast(ctx, "已保存（增强模式下本项不生效）")
                        } else {
                            // 路由是建隧道时加进去的，改了只能重建
                            DnsVpnService.restartIfRunning(ctx)
                            toast(ctx, "已保存，正在重启防护使其生效")
                        }
                    } else {
                        toast(ctx, "已保存，下次开启防护时生效")
                    }
                }
            },
        )

        SectionTitle("上游 DNS")
        GkSettingItem(
            title = "上游来源",
            subtitle = if (upstreamMode == "custom") "自定义" else "跟随系统",
            onClick = { dialog = SettingsDialog.UpstreamMode },
        )
        GkSettingItem(
            title = "自定义上游地址",
            subtitle = customUpstream.ifBlank { "未设置，将使用系统 DNS" },
            onClick = { dialog = SettingsDialog.CustomUpstream },
        )
        Upstreams.PRESETS.forEach { preset ->
            GkSettingItem(
                title = "快速填入 ${preset.label}",
                subtitle = Upstreams.format(preset.servers),
                imageVector = null,
                onClick = {
                    customUpstream = Upstreams.format(preset.servers)
                    Prefs.customUpstream = customUpstream
                    Prefs.upstreamMode = "custom"
                    upstreamMode = "custom"
                    DnsVpnService.restartIfRunning(ctx)
                },
            )
        }

        SectionTitle("增强模式")
        GkTextSwitch(
            title = "按 SNI 拦截 TCP 流量",
            subtitle = "只对下面指定的应用生效，需要重连 VPN",
            checked = enhanceEnabled,
            onCheckedChange = {
                enhanceEnabled = it
                Prefs.enhanceEnabled = it
                DnsVpnService.restartIfRunning(ctx)
            },
        )
        GkSettingItem(
            title = "生效应用包名",
            subtitle = enhancePackage,
            onClick = { dialog = SettingsDialog.EnhancePackage },
        )
        GkTextSwitch(
            title = "命中广告域名时断开连接",
            checked = sniBlockEnabled,
            enabled = enhanceEnabled,
            onCheckedChange = {
                sniBlockEnabled = it
                Prefs.sniBlockEnabled = it
            },
        )
        GkTextSwitch(
            title = "连带拦截直播 CDN",
            subtitle = "会同时影响直播功能，默认关闭",
            checked = blockLiveCdn,
            enabled = enhanceEnabled,
            onCheckedChange = {
                blockLiveCdn = it
                Prefs.blockLiveCdn = it
            },
        )

        SectionTitle("订阅与后台")
        GkTextSwitch(
            title = "自动更新过滤订阅",
            checked = autoUpdate,
            onCheckedChange = {
                autoUpdate = it
                Prefs.autoUpdate = it
            },
        )
        GkTextSwitch(
            title = "从最近任务中隐藏",
            subtitle = "防止连 VPN 服务一起被划掉",
            checked = hideRecents,
            onCheckedChange = {
                hideRecents = it
                Prefs.hideRecents = it
            },
        )
        GkTextSwitch(
            title = "被系统断开后自动重连",
            subtitle = "别的 VPN 连上时自动让位，不抢它的通道；它断开后自动恢复",
            checked = autoReconnect,
            onCheckedChange = {
                autoReconnect = it
                Prefs.autoReconnect = it
            },
        )
        // 以前这里引导「设为始终开启的 VPN」，方向是错的：这项只要指向本应用，别的 VPN
        // 应用调 prepare() 就会被系统要求重新授权，用户体感就是「一开开屏卫士，别的 VPN
        // 连不上」。反过来如果用户自己设过，这里只提示去关掉。
        if (alwaysOnMine) {
            GkSettingItem(
                title = "关闭「始终开启的 VPN」",
                subtitle = "本应用被设为始终开启：其他 VPN 应用会连不上（系统用本应用顶掉对方）。点此去系统设置关掉，掉线自动恢复交给上面的开关",
                imageVector = null,
                onClick = { openVpnSettings(ctx) },
            )
        } else {
            GkSettingItem(
                title = "与其他 VPN 共存",
                subtitle = "占用时自动让位，对方退出后自动恢复；不要在系统里把本应用设为「始终开启的 VPN」，那会让别的 VPN 应用连不上",
                imageVector = null,
            )
        }

        SectionTitle("备份与诊断")
        GkSettingItem(
            title = "导出诊断文件",
            subtitle = "CSV：运行环境、查询明细与掉线现场，可分享保存",
            imageVector = null,
            onClick = {
                toast(ctx, "正在生成诊断文件…")
                Thread {
                    val r = runCatching { Diagnostics.writeFile(ctx, null) }
                    Handler(Looper.getMainLooper()).post {
                        r.onSuccess { f ->
                            runCatching { Diagnostics.share(ctx, f) }
                                .onFailure { toast(ctx, "分享失败：${it.message}") }
                        }.onFailure { toast(ctx, "生成失败：${it.message}") }
                    }
                }.start()
            },
        )
        GkSettingItem(
            title = "导出配置备份",
            subtitle = "复制到剪贴板，可粘贴保存",
            imageVector = null,
            onClick = {
                copyToClipboard(ctx, Backup.buildJson())
                toast(ctx, "备份已复制到剪贴板")
            },
        )
        GkSettingItem(
            title = "从剪贴板恢复",
            subtitle = "读取剪贴板里的备份内容",
            imageVector = null,
            onClick = {
                val text = readClipboard(ctx)
                if (text.isBlank()) {
                    toast(ctx, "剪贴板为空")
                } else {
                    val result = runCatching { Backup.applyJson(ctx, text) }
                    toast(
                        ctx,
                        result.fold(
                            onSuccess = { it.message },
                            onFailure = { "恢复失败：${it.message}" },
                        ),
                    )
                }
            },
        )

        SectionTitle("关于")
        GkSettingItem(
            title = "DNS 过滤模块版本",
            subtitle = DnsInfo.VERSION_NAME,
            imageVector = null,
            onClick = null,
        )
        GkSettingItem(
            title = "当前生效规则",
            subtitle = "${Stats.rules} 条",
            imageVector = null,
            onClick = null,
        )
        GkPageBottomSpace()
    }

    if (showBypass) {
        BypassAppsDialog(
            initial = bypass,
            onDismiss = { showBypass = false },
            onConfirm = { picked ->
                bypass = picked
                Prefs.bypassPackages = picked
                showBypass = false
                DnsVpnService.restartIfRunning(ctx)
            },
        )
    }

    when (dialog) {
        SettingsDialog.BlockMode ->
            ChoiceDialog(
                title = "拦截响应方式",
                options =
                    listOf(
                        "nxdomain" to "NXDOMAIN · 返回域名不存在（推荐）",
                        "zero" to "0.0.0.0 · 返回零地址",
                        "nodata" to "NOERROR + SOA · 返回空应答（最隐蔽）",
                    ),
                selected = Prefs.blockMode,
                onSelect = {
                    // 拦截响应方式由 DnsPipeline 每次实时读取，落盘即生效，不必重载。
                    Prefs.blockMode = it
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        SettingsDialog.UpstreamMode ->
            ChoiceDialog(
                title = "上游来源",
                options =
                    listOf(
                        "system" to "跟随系统网络",
                        "custom" to "使用自定义地址",
                    ),
                selected = Prefs.upstreamMode,
                onSelect = {
                    // 上游地址影响 tun 的路由集合，必须停起重连才能生效。
                    Prefs.upstreamMode = it
                    upstreamMode = it
                    dialog = null
                    DnsVpnService.restartIfRunning(ctx)
                },
                onDismiss = { dialog = null },
            )
        SettingsDialog.CustomUpstream ->
            TextInputDialog(
                title = "自定义上游地址",
                initial = customUpstream,
                placeholder = "多个地址用逗号分隔，如 223.5.5.5, 119.29.29.29",
                onConfirm = {
                    customUpstream = it
                    Prefs.customUpstream = it
                    Prefs.upstreamMode = "custom"
                    upstreamMode = "custom"
                    DnsVpnService.restartIfRunning(ctx)
                },
                onDismiss = { dialog = null },
            )
        SettingsDialog.EnhancePackage ->
            TextInputDialog(
                title = "生效应用包名",
                initial = enhancePackage,
                placeholder = "如 com.phoenix.read",
                onConfirm = {
                    enhancePackage = it
                    Prefs.enhancePackage = it
                    DnsVpnService.restartIfRunning(ctx)
                },
                onDismiss = { dialog = null },
            )
        SettingsDialog.MinTtl ->
            ChoiceDialog(
                title = "缓存 TTL 下限",
                options =
                    MIN_TTL_OPTIONS.map { (value, label) -> value.toString() to label },
                selected = minTtl.toString(),
                onSelect = {
                    val v = it.toIntOrNull() ?: 10
                    Prefs.dnsMinTtl = v
                    minTtl = v
                    // 改了上下限就清掉旧缓存，否则新下限只对之后写入的条目生效，
                    // 已入缓存的仍按旧下限活到过期
                    DnsVpnService.clearCacheIfRunning()
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        null -> Unit
    }
}

private fun blockModeLabel(key: String): String =
    when (key) {
        "zero" -> "0.0.0.0 · 返回零地址"
        "nodata" -> "NOERROR + SOA · 返回空应答"
        else -> "NXDOMAIN · 返回域名不存在"
    }

/** 缓存 TTL 下限可选项：值 → 展示文案。0 表示完全跟随上游。 */
private val MIN_TTL_OPTIONS =
    listOf(
        0 to "0 秒 · 完全跟随上游",
        5 to "5 秒",
        10 to "10 秒 · 推荐",
        30 to "30 秒 · 旧版默认",
        60 to "60 秒",
    )

private fun minTtlLabel(value: Int): String =
    MIN_TTL_OPTIONS.firstOrNull { it.first == value }?.second ?: "$value 秒"

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (key, label) ->
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable { onSelect(key) }
                                .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = key == selected, onClick = { onSelect(key) })
                        Text(label, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun TextInputDialog(
    title: String,
    initial: String,
    placeholder: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(title) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(placeholder) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(text.trim())
                    onDismiss()
                },
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun copyToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("dns-backup", text))
}

private fun readClipboard(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    return clip.getItemAt(0).coerceToText(ctx).toString()
}

private fun toast(ctx: Context, msg: String) {
    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

/** 打开系统「VPN」设置页；个别 ROM 没有独立入口时退回无线设置。 */
private fun openVpnSettings(ctx: Context) {
    val opened = runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
    if (!opened) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        toast(ctx, "请到 系统设置 → VPN 中关闭「始终开启」")
    }
}

/** 应用选择器里的一行：显示名 + 包名；[missing] 表示已保存但不在桌面应用列表里。 */
private data class AppOption(val pkg: String, val label: String, val missing: Boolean = false)

/**
 * 列出可启动（桌面能点开）的应用。
 *
 * 清单里声明了 QUERY_ALL_PACKAGES（宿主 GKD 底座自带），Android 11+ 才能列全；
 * 只挑有启动图标的，系统组件/无界面服务不在候选里。
 */
private fun loadLaunchableApps(ctx: Context): List<AppOption> {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val found =
        runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val seen = HashSet<String>()
    val out = ArrayList<AppOption>(found.size)
    for (ri in found) {
        val pkg = ri.activityInfo?.packageName ?: continue
        if (pkg == ctx.packageName) continue
        if (!seen.add(pkg)) continue
        val label =
            runCatching { pm.getApplicationLabel(ri.activityInfo.applicationInfo).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: pkg
        out.add(AppOption(pkg, label))
    }
    out.sortBy { it.label.lowercase() }
    return out
}

/**
 * 按应用排除的多选弹窗：勾上的应用其全部流量（含 DNS）不进 tun。
 *
 * 保存后由调用方重启防护（addDisallowedApplication 只在建隧道时生效）。
 */
@Composable
private fun BypassAppsDialog(
    initial: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val ctx = LocalContext.current
    val apps =
        remember {
            val launcher = loadLaunchableApps(ctx).map { it.pkg to it.label }
            val labels = launcher.toMap()
            // 已保存但不在桌面列表里的包（无 launcher 入口、被停用、备份导入）也要列出来，
            // 否则用户看不到也取消不了，只能靠清备份
            BypassApps.entriesFor(launcher, initial, ctx.packageName).map { (pkg, text) ->
                if (labels.containsKey(pkg)) AppOption(pkg, labels.getValue(pkg))
                else AppOption(pkg, text, missing = true)
            }
        }
    var picked by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    val shown =
        remember(query, apps) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) apps
            else apps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("按应用排除（${picked.size}）") },
        text = {
            Column {
                Text(
                    text = "勾上的应用不走本地过滤（DNS 由系统原样解析），常用于银行/支付、公司内网这类开了 VPN 就打不开的应用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    singleLine = true,
                    placeholder = { Text("搜索应用名或包名") },
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(shown, key = { it.pkg }) { app ->
                        val checked = app.pkg in picked
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        picked =
                                            if (checked) picked - app.pkg else picked + app.pkg
                                    }
                                    .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                            )
                            Column(Modifier.padding(start = 8.dp)) {
                                if (app.missing) {
                                    Text(
                                        app.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        app.pkg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(picked.toSet()) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (picked.isNotEmpty()) {
                    TextButton(onClick = { picked = emptySet() }) { Text("全不选") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
