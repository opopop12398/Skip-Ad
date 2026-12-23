package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import li.gkd.app.MainActivity

/**
 * 应用模块（原生页）。
 *
 * 列表：已安装应用 + 每个应用的参与状态与总开关，支持搜索、用户 / 系统应用筛选、
 * 排序；名单与作用范围（仅名单内生效 / 无障碍也让路）沿用引擎同一份名单。
 * 详情：应用总开关、白名单、手动添加的规则、按「跳过类型」归组的规则组开关
 * （点类型行在正下方展开该类型的分组）、每组的累计命中、悬浮「添加规则」。
 * 「白名单」= 这个应用完全不被处理，与「关掉开关」不是一回事。
 */
class AppsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = ModuleRepository(this)
        val whitelistOnly = intent.getBooleanExtra(EXTRA_WHITELIST_ONLY, false)
        setContent {
            ModuleTheme(dark = resolveModuleDark(this)) {
                ModuleBackground { AppsScreen(repo, whitelistOnly) }
            }
        }
    }

    companion object {
        private const val EXTRA_WHITELIST_ONLY = "whitelist_only"

        fun intent(context: Context, whitelistOnly: Boolean = false): Intent =
            Intent(context, AppsActivity::class.java).putExtra(EXTRA_WHITELIST_ONLY, whitelistOnly)
    }
}

private enum class AppFilter(val label: String) {
    All("全部"),
    User("用户应用"),
    System("系统应用"),
}

private enum class AppSort(val label: String) {
    Name("名称"),
    Installed("最近安装"),
    Rules("有规则优先"),
}

@Composable
private fun AppsScreen(repo: ModuleRepository, whitelistOnly: Boolean) {
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<ModuleRepository.InstalledApp>>(emptyList()) }
    var rows by remember { mutableStateOf<Map<String, List<ModuleRepository.AppRuleRow>>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var detailPkg by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val whitelist by repo.whitelist.collectAsState()
    val settings by repo.settings.collectAsState()

    LaunchedEffect(Unit) {
        installed = runCatching { repo.installedApps() }.getOrNull().orEmpty()
    }
    LaunchedEffect(installed, refreshKey) {
        loading = true
        rows = runCatching { repo.ruleRows(installed.associateBy { it.pkg }) }.getOrNull().orEmpty()
        loading = false
    }

    val entries =
        remember(installed, rows, whitelist) {
            installed.map { app ->
                ModuleRepository.AppEntry(app = app, rows = rows[app.pkg].orEmpty(), whitelisted = app.pkg in whitelist)
            }
        }

    if (detailPkg != null) {
        BackHandler { detailPkg = null }
        AppDetailPage(repo, pkg = detailPkg!!, onBack = { detailPkg = null }, onChanged = { refreshKey++ })
        return
    }
    AppListPage(
        entries = entries,
        loading = loading,
        whitelistOnly = whitelistOnly,
        allowMode = settings.matchAllowMode,
        a11yPause = settings.enableBlockA11yAppList,
        onOpen = { detailPkg = it },
        onToggle = { entry, on ->
            scope.launch {
                val pkg = entry.app.pkg
                if (settings.matchAllowMode) {
                    // 仅名单内生效：名单 = 生效名单——开 = 加入名单并解除暂停，关 = 移出名单
                    repo.setWhitelisted(pkg, on)
                    if (on) repo.setApp(pkg, entry.rows, true)
                } else {
                    if (on && entry.whitelisted) repo.setWhitelisted(pkg, false)
                    repo.setApp(pkg, entry.rows, on)
                    // 没有任何规则的应用到这一步已无事可关：直接进白名单（引擎完全不介入）
                    if (!on && entry.rows.isEmpty()) repo.setWhitelisted(pkg, true)
                }
                refreshKey++
            }
        },
        onAllowMode = { on -> scope.launch { repo.setMatchAllowMode(on) } },
        onA11yPause = { on -> scope.launch { repo.setA11yPause(on) } },
    )
}

/**
 * 「参与跳过」的判定随名单模式反转：
 * 默认模式——名单 = 白名单，名单内的应用引擎不介入；
 * 仅名单内生效——名单 = 生效名单，只有名单内的应用参与跳过。
 */
private fun participates(entry: ModuleRepository.AppEntry, allowMode: Boolean): Boolean =
    if (allowMode) entry.whitelisted else !entry.whitelisted

private fun isActive(entry: ModuleRepository.AppEntry, allowMode: Boolean): Boolean =
    entry.hasRules && participates(entry, allowMode) && !entry.forcedOff && entry.effective > 0

private fun statusText(entry: ModuleRepository.AppEntry, allowMode: Boolean): String =
    when {
        !participates(entry, allowMode) -> if (allowMode) "名单外，不参与跳过" else "白名单，引擎不介入"
        !entry.hasRules -> "未参与"
        entry.forcedOff -> "已暂停"
        isActive(entry, allowMode) -> "已开启"
        else -> "未开启"
    }

@Composable
private fun AppListPage(
    entries: List<ModuleRepository.AppEntry>,
    loading: Boolean,
    whitelistOnly: Boolean,
    allowMode: Boolean,
    a11yPause: Boolean,
    onOpen: (String) -> Unit,
    onToggle: (ModuleRepository.AppEntry, Boolean) -> Unit,
    onAllowMode: (Boolean) -> Unit,
    onA11yPause: (Boolean) -> Unit,
) {
    val c = mc
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(if (whitelistOnly) AppFilter.All else AppFilter.User) }
    var sort by remember { mutableStateOf(AppSort.Rules) }
    val nq = remember(query) { query.trim().lowercase() }

    val shown =
        remember(entries, nq, filter, sort, whitelistOnly) {
            var list = entries
            if (whitelistOnly) list = list.filter { it.whitelisted }
            if (filter == AppFilter.User) list = list.filter { !it.app.system }
            if (filter == AppFilter.System) list = list.filter { it.app.system }
            if (nq.isNotEmpty()) {
                list = list.filter { it.app.label.lowercase().contains(nq) || it.app.pkg.lowercase().contains(nq) }
            }
            when (sort) {
                AppSort.Name -> list.sortedBy { it.app.label }
                AppSort.Installed -> list.sortedByDescending { it.app.firstInstallTime }
                AppSort.Rules -> list.sortedWith(compareByDescending<ModuleRepository.AppEntry> { it.hasRules }.thenBy { it.app.label })
            }
        }
    val enabledCount = shown.count { isActive(it, allowMode) }
    val listedWhitelist = shown.count { it.whitelisted }
    val whitelistTotal = entries.count { it.whitelisted }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Spacer(Modifier.statusBarsPadding())
        Text(
            if (whitelistOnly) "白名单应用" else "应用",
            modifier = Modifier.padding(horizontal = ModuleSpace.page, vertical = 8.dp),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary,
        )
        // 搜索框吸顶：固定在列表上方，滚动时始终可见
        Row(
            Modifier.padding(horizontal = ModuleSpace.page, vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(50)).background(c.card).border(1.dp, c.cardBorder, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("⌕", fontSize = 16.sp, color = c.textTertiary)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("搜索应用名或包名", fontSize = 14.sp, color = c.textTertiary)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = c.textPrimary),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    Icons.Filled.Clear,
                    contentDescription = "清除",
                    tint = c.textTertiary,
                    modifier = Modifier.size(18.dp).clickable { query = "" },
                )
            }
        }
        Row(Modifier.padding(horizontal = ModuleSpace.page, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppFilter.entries.forEach { f -> ChoiceChip(f.label, selected = filter == f) { filter = f } }
            Spacer(Modifier.weight(1f))
            ChoiceChip("排序：${sort.label}", selected = false) { sort = AppSort.entries[(sort.ordinal + 1) % AppSort.entries.size] }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 4.dp, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item {
                Text(
                    if (allowMode) "${shown.size} 个应用 · 名单内 $listedWhitelist 个 · 已开启 $enabledCount 个 · 点击行进入详情"
                    else "${shown.size} 个应用 · 已开启 $enabledCount 个 · 白名单 $listedWhitelist 个 · 点击行进入详情",
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
            }
            item { ScopeCard(allowMode, whitelistTotal, a11yPause, onAllowMode, onA11yPause) }
            if (loading) {
                item { Text("正在读取应用列表…", modifier = Modifier.padding(14.dp), fontSize = 13.sp, color = c.textSecondary) }
            } else if (shown.isEmpty()) {
                item {
                    LSCard {
                        Text(
                            if (whitelistOnly) "还没有应用加入白名单" else "没有符合条件的应用",
                            fontSize = 13.sp,
                            color = c.textSecondary,
                        )
                    }
                }
            }
            items(shown, key = { it.app.pkg }) { entry ->
                AppRow(entry, allowMode = allowMode, onOpen = { onOpen(entry.app.pkg) }, onToggle = { on -> onToggle(entry, on) })
            }
        }
    }
}

/** 名单与作用范围：两种语义共用同一份名单。 */
@Composable
private fun ScopeCard(
    allowMode: Boolean,
    whitelistTotal: Int,
    a11yPause: Boolean,
    onAllowMode: (Boolean) -> Unit,
    onA11yPause: (Boolean) -> Unit,
) {
    val c = mc
    Column {
        SectionHeader("名单与作用范围", hint = "与白名单共用同一份应用名单")
        LSCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("仅名单内生效", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.textHeading)
                Spacer(Modifier.height(3.dp))
                Text(
                    if (allowMode) "已开启：只有白名单里的应用参与跳过广告，名单外一律忽略（有广告的软件少时更省电）"
                    else "开启后只有白名单里的应用参与跳过广告，名单外一律忽略（有广告的软件少时更省电）",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = c.textSecondary,
                )
                // 空名单护栏：仅名单内生效 + 名单为空 = 全部应用零匹配
                if (allowMode && whitelistTotal == 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "名单是空的——现在所有应用都不会被跳过！在下方把有广告的应用加入白名单即可",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = c.warn,
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    LSSwitch(checked = allowMode, onCheckedChange = onAllowMode)
                }
            }
            LSHorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("无障碍也让路", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.textHeading)
                Spacer(Modifier.height(3.dp))
                Text(
                    if (allowMode) "当前为「仅名单内生效」：名单内应用在前台时无障碍服务整体暂停，离开后自动恢复——需要时再打开"
                    else "名单内应用在前台时无障碍服务整体暂停，离开后自动恢复——改善游戏掉帧、界面异常，以及银行类应用的无障碍检测",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = c.textSecondary,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    LSSwitch(checked = a11yPause, onCheckedChange = onA11yPause)
                }
            }
        }
    }
}

@Composable
private fun AppRow(entry: ModuleRepository.AppEntry, allowMode: Boolean, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    val c = mc
    val app = entry.app
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpen).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                if (entry.hasRules) "${entry.effective}/${entry.total} 组规则生效" else "没有可用的规则",
                fontSize = 11.sp,
                color = c.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                statusText(entry, allowMode),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color =
                    when {
                        isActive(entry, allowMode) -> c.accentText
                        !participates(entry, allowMode) -> c.textTertiary
                        else -> c.textSecondary
                    },
            )
        }
        Spacer(Modifier.width(8.dp))
        val participating = participates(entry, allowMode)
        // 参与中的一侧：有规则才可关；不参与的一侧：默认模式下白名单应用可一键恢复，仅名单内模式下无规则的应用不可加入
        val canToggle = if (participating) entry.hasRules else (if (allowMode) entry.hasRules else true)
        LSSwitch(checked = participating && !entry.forcedOff, enabled = canToggle) { v -> onToggle(v) }
    }
}

@Composable
private fun AppDetailPage(repo: ModuleRepository, pkg: String, onBack: () -> Unit, onChanged: () -> Unit) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<ModuleRepository.AppDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var expandedType by remember(pkg) { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ModuleRepository.CustomRuleInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val settings by repo.settings.collectAsState()
    val allowMode = settings.matchAllowMode
    LaunchedEffect(pkg, refreshKey) {
        detail = runCatching { repo.detail(pkg) }.getOrElse { null }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            SubpageBar("应用详情", onBack = onBack)
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(ModuleSpace.card),
            ) {
                val d = detail
                item {
                    // 应用图标 + 总开关
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, size = 64.dp, radius = 16.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d?.label ?: pkg, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Text(pkg, fontSize = 12.5.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        // 不参与跳过的一侧（默认模式的白名单 / 仅名单内模式的名单外）：总开关不可操作
                        val participating = d != null && participatesEntry(d.whitelisted, allowMode)
                        LSSwitch(checked = participating && d.forcedOff.not(), enabled = participating && d.groups.isNotEmpty()) { on ->
                            scope.launch {
                                error = repo.setApp(pkg, repo.appRows(pkg), on)
                                onChanged()
                            }
                        }
                    }
                    if (d?.appOverride != null) {
                        TextButton(contentPadding = PaddingValues(0.dp), onClick = {
                            scope.launch {
                                error = repo.resetApp(pkg)
                                onChanged()
                            }
                        }) { Text("恢复应用默认状态", color = c.accentText, fontSize = 12.sp) }
                    }
                }
                if (d == null) {
                    item { Text("正在读取…", fontSize = 13.sp, color = c.textSecondary) }
                    return@LazyColumn
                }

                item {
                    LSCard {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (allowMode) "加入生效名单" else "加入白名单", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    if (allowMode) {
                                        if (d.whitelisted) "「仅名单内生效」已开启：名单内的应用才参与跳过，此应用在名单内。关闭开关即移出名单、不再跳过。"
                                        else "「仅名单内生效」已开启：只有名单内的应用参与跳过，此应用当前不在名单内。打开开关即可加入。"
                                    } else if (d.whitelisted) {
                                        "已加入白名单：不扫描界面、不执行规则。关闭此开关即可移出白名单。"
                                    } else {
                                        "加入后不扫描界面、不执行规则、不学习，可随时移出。"
                                    },
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = c.textSecondary,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            LSSwitch(checked = d.whitelisted) { on ->
                                scope.launch {
                                    repo.setWhitelisted(pkg, on)
                                    onChanged()
                                }
                            }
                        }
                    }
                }

                if (d.customRules.isNotEmpty()) {
                    item {
                        Column {
                            Text(
                                "手动添加的规则 · ${d.customRules.size} 条",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary,
                                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                            )
                            LSCard(padding = 14.dp, radius = 18.dp) {
                                d.customRules.forEachIndexed { index, rule ->
                                    if (index > 0) LSHorizontalDivider()
                                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                rule.summary.ifBlank { rule.name },
                                                fontSize = 14.sp,
                                                color = c.textPrimary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "自定义 · ${rule.name} · ${rule.rules} 条",
                                                fontSize = 11.sp,
                                                color = c.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        LSSwitch(checked = rule.enabled, enabled = participatesEntry(d.whitelisted, allowMode)) { on ->
                                            scope.launch {
                                                error = repo.setCustomEnabled(rule, on)
                                                onChanged()
                                            }
                                        }
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = "删除规则：${rule.name}",
                                            tint = c.textSecondary,
                                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(50)).clickable { deleting = rule }.padding(8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Column {
                        Text("跳过类型", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                        // 先把结论说在卡片上面，免得逐行去数「暂无」
                        val note =
                            when {
                                !participatesEntry(d.whitelisted, allowMode) ->
                                    if (allowMode) "此应用不在生效名单内，下面的类型开关暂时不参与运算。把上面的「加入生效名单」打开，就能按类型跳过。"
                                    else "已加入白名单，下面的类型开关暂时不参与运算。把上面的「加入白名单」关掉，就能恢复按类型跳过。"
                                d.forcedOff -> "已手动暂停此应用，专属规则和全局兜底均不执行。"
                                d.groups.isEmpty() && d.globalGroups.isEmpty() -> "此应用暂无可用规则，可通过右下角「+」自己添加。"
                                d.groups.isEmpty() -> "暂无专属规则，由全局开屏规则进行通用匹配。开启仅表示允许匹配，不代表已检测出广告。"
                                else -> "点类型行可在正下方展开该类型的规则组；开关只影响这个应用。"
                            }
                        Text(note, fontSize = 12.sp, lineHeight = 18.sp, color = c.textTertiary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                        LSCard(padding = 14.dp, radius = 18.dp) {
                            // 全局开屏：对所有适用应用生效
                            val participates = participatesEntry(d.whitelisted, allowMode)
                            d.globalGroups.forEachIndexed { index, g ->
                                if (index > 0) LSHorizontalDivider()
                                GroupRow(g, usable = participates, showCategory = false, repo = repo, scope = scope, pkg = pkg) { err ->
                                    error = err
                                    onChanged()
                                }
                            }
                            val byType = d.groups.groupBy { it.categoryName ?: "其他" }
                            byType.entries.forEachIndexed { index, (type, list) ->
                                LSHorizontalDivider()
                                TypeRow(
                                    type = type,
                                    groups = list,
                                    expanded = expandedType == type,
                                    usable = participates,
                                    onTap = { expandedType = if (expandedType == type) null else type },
                                    repo = repo,
                                    scope = scope,
                                    pkg = pkg,
                                ) { err ->
                                    error = err
                                    onChanged()
                                }
                            }
                        }
                    }
                }

                error?.let { msg ->
                    item { Text(msg, fontSize = 12.sp, color = c.warn) }
                }
            }
        }
        // 悬浮「添加规则」
        Box(
            Modifier.align(Alignment.BottomEnd).padding(20.dp).size(56.dp).clip(RoundedCornerShape(18.dp)).background(c.accent)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { openH5Page(context, "page-feat-crules") },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, contentDescription = "添加规则", tint = Color.White, modifier = Modifier.size(26.dp)) }
    }

    deleting?.let { rule ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除手动规则？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text(
                    "将删除这个应用的一条手动规则：\n${rule.summary.ifBlank { rule.name }}",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = c.textSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            onConfirm = {
                scope.launch {
                    error = repo.removeCustom(rule)
                    deleting = null
                    onChanged()
                }
            },
            confirmButton = { Text("删除", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.warn) },
            dismissButton = { Text("取消", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
        )
    }
}

/** 单个规则组行（类型展开后的子项，或全局开屏组）。 */
@Composable
private fun GroupRow(
    g: ModuleRepository.GroupInfo,
    usable: Boolean,
    showCategory: Boolean,
    repo: ModuleRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    pkg: String,
    onDone: (String?) -> Unit,
) {
    val c = mc
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 组名是「类型-描述」，拆开显示更像一条条人话
                val dash = g.name.indexOf('-')
                val head = if (dash > 0) g.name.substring(0, dash) else g.name
                val tail = if (dash > 0) g.name.substring(dash + 1) else ""
                if (showCategory || tail.isEmpty()) {
                    Text(if (tail.isEmpty()) g.name else head, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = if (g.effective) c.textPrimary else c.textTertiary)
                }
                if (tail.isNotEmpty()) {
                    if (showCategory) Spacer(Modifier.width(6.dp))
                    Text(tail, fontSize = if (showCategory) 13.sp else 13.5.sp, color = if (g.effective) c.textPrimary else c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(6.dp))
                Text("${g.ruleCount}", fontSize = 10.5.sp, color = c.textTertiary)
            }
            if (g.subsId != ModuleRepository.MAIN_SUBS_ID) Text("辅助源 · ${g.subsName}", fontSize = 11.sp, color = c.textSecondary)
            HitHistory(g.triggerCount, g.lastTriggerTime)
            if (!g.desc.isNullOrBlank()) Text(g.desc, fontSize = 12.sp, lineHeight = 17.sp, color = c.textSecondary, modifier = Modifier.padding(top = 3.dp))
            if (!g.valid) Text("规则无法编译，已跳过", fontSize = 11.sp, color = c.warn, modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.width(10.dp))
        if (g.override != null && usable) {
            OutlinePill("恢复默认", small = true) {
                scope.launch { onDone(repo.setGroup(g, pkg, "follow")) }
            }
            Spacer(Modifier.width(6.dp))
        }
        LSSwitch(checked = g.effective, enabled = usable && g.valid) { on ->
            scope.launch { onDone(repo.setGroup(g, pkg, if (on) "on" else "off")) }
        }
    }
}

/** 「跳过类型」行：图标 + 名称 + 规则数 + 累计命中；点左侧文字区下推展开该类型的分组。 */
@Composable
private fun TypeRow(
    type: String,
    groups: List<ModuleRepository.GroupInfo>,
    expanded: Boolean,
    usable: Boolean,
    onTap: () -> Unit,
    repo: ModuleRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    pkg: String,
    onDone: (String?) -> Unit,
) {
    val c = mc
    val count = groups.sumOf { it.ruleCount }
    val anyOn = groups.any { it.effective }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onTap).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(typeIcon(type), fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(type, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (usable) c.textPrimary else c.textTertiary)
                Text(
                    when {
                        groups.isNotEmpty() && !usable -> "白名单中，不参与跳过"
                        groups.isNotEmpty() -> "共 $count 条规则"
                        else -> "暂无"
                    },
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
                HitHistory(groups.sumOf { it.triggerCount }, groups.maxOfOrNull { it.lastTriggerTime } ?: 0L)
            }
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = c.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp).size(20.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        LSSwitch(checked = anyOn, enabled = usable && groups.isNotEmpty()) { on ->
            scope.launch { onDone(repo.setType(pkg, groups, on)) }
        }
    }
    if (expanded) {
        Column(Modifier.padding(start = 4.dp)) {
            groups.forEach { g ->
                LSHorizontalDivider()
                GroupRow(g, usable = usable, showCategory = true, repo = repo, scope = scope, pkg = pkg, onDone = onDone)
            }
        }
    }
}

@Composable
private fun HitHistory(count: Long, lastTime: Long) {
    val c = mc
    val date =
        remember(lastTime) {
            if (lastTime <= 0L) null else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(lastTime))
        }
    Text(
        if (date == null) "未命中 · 累计 0 次" else "最近命中 $date · 累计 $count 次",
        fontSize = 11.sp,
        lineHeight = 16.sp,
        color = if (date == null) c.textTertiary else c.accentText,
        modifier = Modifier.padding(top = 3.dp),
    )
}

private fun typeIcon(type: String): String =
    when {
        type.contains("开屏") -> "🚀"
        type.contains("全屏") -> "🔳"
        type.contains("局部") -> "🧩"
        type.contains("更新") -> "🔄"
        type.contains("评价") || type.contains("评分") -> "⭐"
        type.contains("通知") || type.contains("提醒") -> "🔔"
        type.contains("跳转") -> "↪️"
        type.contains("青少年") -> "🧒"
        type.contains("功能") -> "🛠️"
        type.contains("弹窗") -> "💬"
        else -> "📦"
    }

private fun participatesEntry(whitelisted: Boolean, allowMode: Boolean): Boolean = if (allowMode) whitelisted else !whitelisted

private fun openH5Page(context: Context, pageId: String) {
    runCatching {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_PAGE, pageId),
        )
    }
}
