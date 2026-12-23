package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import li.gkd.app.MainActivity
import li.gkd.db.SubscriptionIds

/**
 * 规则模块（原生页）。
 *
 * 页面结构与交互对齐参考实现：订阅源卡片（统计 / 检查更新 / 修改订阅源）、
 * 全局开屏广告与开屏跳过文案、自定义规则与自定义名单、应用白名单。
 * 不包含备份与恢复（导出 / 导入）。数据全部来自 [ModuleRepository]。
 */
class RulesActivity : ComponentActivity() {
    /** 快照拍后回流：悬浮球采集完成 → 拉起本页并直达「快照选点」。 */
    private val openSnapshot = mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeSnapshot(intent)
        val repo = ModuleRepository(this)
        setContent {
            ModuleTheme(dark = resolveModuleDark(this)) {
                ModuleBackground { RulesScreen(repo, openSnapshot.value) { openSnapshot.value = null } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeSnapshot(intent)
    }

    private fun consumeSnapshot(intent: Intent?) {
        val savedAt = intent?.getLongExtra(EXTRA_OPEN_LEARNING_SNAPSHOT, 0L) ?: 0L
        if (savedAt > 0L) {
            openSnapshot.value = savedAt
            intent?.removeExtra(EXTRA_OPEN_LEARNING_SNAPSHOT)
        }
    }

    companion object {
        /** 打开指定快照的选点页（快照 = 拍摄时刻毫秒）。 */
        const val EXTRA_OPEN_LEARNING_SNAPSHOT = "li.gkd.app.extra.OPEN_LEARNING_SNAPSHOT"

        fun intent(context: Context): Intent = Intent(context, RulesActivity::class.java)
    }
}

private sealed interface RulesPage {
    data object Main : RulesPage

    /** 自定义规则（快照学习开关 + 本机快照 + 已学习规则）。 */
    data object Learning : RulesPage

    /** 快照选点（拍后自动回到这里）。 */
    data class Snapshot(val savedAt: Long) : RulesPage

    data object Sources : RulesPage

    data object Custom : RulesPage

    data object Labels : RulesPage
}

@Composable
private fun RulesScreen(repo: ModuleRepository, openSavedAt: Long?, consumeSnapshot: () -> Unit) {
    var page by remember { mutableStateOf<RulesPage>(RulesPage.Main) }
    val context = LocalContext.current
    // 快照拍后回流：直达该快照的选点页（参考实现 open_learning_snapshot 同语义）
    LaunchedEffect(openSavedAt) {
        if (openSavedAt != null) {
            page = RulesPage.Snapshot(openSavedAt)
            consumeSnapshot()
        }
    }
    // 从子页返回时刷新首页数据（开关 / 名单 / 文案可能已在子页改动）
    var resumeCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(page) {
        if (page == RulesPage.Main && resumeCount > 0) resumeCount++
    }
    // 随包内置的辅助订阅源：首次进入时加入并同步（只执行一次）
    var seededCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        val added = runCatching { repo.seedAuxSourcesOnce() }.getOrDefault(false)
        if (added) seededCount++
    }
    LaunchedEffect(Unit) { resumeCount = 1 }
    BackHandler(enabled = page != RulesPage.Main) {
        page = if (page is RulesPage.Snapshot) RulesPage.Learning else RulesPage.Main
    }
    when (val current = page) {
        RulesPage.Main ->
            RulesMainPage(
                repo,
                reloadKey = resumeCount * 1000 + seededCount,
                onOpenSources = { page = RulesPage.Sources },
                onOpenRecord = { page = RulesPage.Learning },
                onOpenList = { page = RulesPage.Custom },
                onOpenLabels = { page = RulesPage.Labels },
            )
        RulesPage.Learning ->
            LearningPage(
                repo,
                onBack = { page = RulesPage.Main },
                onOpenSnapshot = { page = RulesPage.Snapshot(it) },
            )
        is RulesPage.Snapshot ->
            SnapshotLearningPage(
                savedAt = current.savedAt,
                onBack = { page = RulesPage.Learning },
                onSaved = { page = RulesPage.Learning },
            )
        RulesPage.Sources -> SourcesPage(repo, onBack = { page = RulesPage.Main })
        RulesPage.Custom -> CustomListPage(repo, onBack = { page = RulesPage.Main })
        RulesPage.Labels -> SplashLabelsPage(repo, onBack = { page = RulesPage.Main })
    }
}

@Composable
private fun RulesMainPage(
    repo: ModuleRepository,
    reloadKey: Int,
    onOpenSources: () -> Unit,
    onOpenRecord: () -> Unit,
    onOpenList: () -> Unit,
    onOpenLabels: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<ModuleRepository.RuleStats?>(null) }
    var globalSplash by remember { mutableStateOf<ModuleRepository.GlobalSplashInfo?>(null) }
    var labelCount by remember { mutableIntStateOf(0) }
    var custom by remember { mutableStateOf<List<ModuleRepository.CustomRuleInfo>>(emptyList()) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showWhitelist by remember { mutableStateOf(false) }
    val whitelist by repo.whitelist.collectAsState()
    val settings by repo.settings.collectAsState()

    LaunchedEffect(reloadKey) {
        stats = runCatching { repo.stats() }.getOrNull()
        globalSplash = runCatching { repo.globalSplash() }.getOrNull()
        labelCount = runCatching { repo.splashLabels().size }.getOrDefault(0)
        custom = runCatching { repo.customRules() }.getOrNull().orEmpty()
    }
    fun reload() {
        scope.launch {
            stats = runCatching { repo.stats() }.getOrNull()
            globalSplash = runCatching { repo.globalSplash() }.getOrNull()
            labelCount = runCatching { repo.splashLabels().size }.getOrDefault(0)
            custom = runCatching { repo.customRules() }.getOrNull().orEmpty()
        }
    }

    val customApps = custom.filter { it.scope == "app" }.map { it.appId }.toSet().size

    LazyColumn(
        Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
        contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 0.dp, bottom = ModuleSpace.card),
        verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
    ) {
        item { Spacer(Modifier.statusBarsPadding()) }
        item { PageHeader("默认走规则匹配，再全局兜底") }
        item { SectionHeader("规则设置", hint = "支持自定义订阅源与规则") }
        item {
            LSCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("GKD订阅源", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    TinyBadge("仅供学习测试")
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (busy) "检查中…" else "检查更新",
                        modifier =
                            Modifier.clip(RoundedCornerShape(50)).background(c.accent.copy(alpha = 0.12f))
                                .clickable(enabled = !busy) {
                                    scope.launch {
                                        busy = true
                                        checkResult = runCatching { repo.refreshAll() }.getOrElse { "更新失败：${it.message}" }
                                        busy = false
                                        reload()
                                    }
                                }.padding(horizontal = 12.dp, vertical = 6.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.accentText,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Stat("${stats?.apps ?: 0}", "覆盖应用")
                            Stat("${stats?.total ?: 0}", "规则总数")
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stats?.main?.let { "主订阅源 · id${it.id} · v${it.version}" } ?: "订阅信息暂不可用",
                            fontSize = 12.sp,
                            color = c.textSecondary,
                        )
                    }
                    GreenPill("修改订阅源", small = true, onClick = onOpenSources)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "主订阅及内置 ${stats?.mainRules ?: 0} 条 · 辅助去重新增 ${stats?.auxiliaryRules ?: 0} 条 · 本机 ${stats?.localRules ?: 0} 条",
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
                checkResult?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, fontSize = 12.sp, color = c.textSecondary)
                }
            }
        }
        item {
            LSCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("全局开屏广告", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    TinyBadge("默认启用")
                    Spacer(Modifier.weight(1f))
                    globalSplash?.override?.let {
                        OutlinePill("恢复默认", small = true) {
                            scope.launch {
                                repo.setGlobalSplash(null)
                                reload()
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    LSSwitch(checked = globalSplash?.effective ?: true, enabled = globalSplash != null) { on ->
                        scope.launch {
                            repo.setGlobalSplash(on)
                            reload()
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    "按文案与控件结构特征识别开屏广告，也支持有结构特征的无文字按钮；对所有应用通用匹配（共 ${globalSplash?.ruleCount ?: 0} 条规则）。",
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                LSHorizontalDivider()
                SettingRow(
                    title = "开屏跳过文案",
                    subtitle = "跳过、skip、广告 · 已自定义 $labelCount 条",
                    onClick = onOpenLabels,
                    trailing = { Text("›", fontSize = 16.sp, color = c.textTertiary) },
                )
            }
        }
        item {
            LSCard {
                SettingRow(
                    title = "自定义规则",
                    subtitle = "通过快照学习创建规则，拍后自动回到快照选点",
                    onClick = onOpenRecord,
                    trailing = { Text("去创建  ›", color = c.accentText, fontSize = 12.sp) },
                )
            }
        }
        item {
            LSCard {
                SettingRow(
                    title = "自定义名单",
                    subtitle = "${custom.size} 条 · $customApps 个应用",
                    trailing = { Text("›", fontSize = 22.sp, color = c.textTertiary) },
                    onClick = onOpenList,
                )
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            SectionHeader("应用白名单", hint = "引擎完全不介入")
        }
        item {
            LSCard {
                SettingRow(
                    title = "白名单应用",
                    subtitle = "在应用中加入白名单后，会显示在此",
                    onClick = { showWhitelist = true },
                    trailing = {
                        Text(
                            if (whitelist.isNotEmpty()) "${whitelist.size} 个 ›" else "›",
                            fontSize = 13.sp,
                            color = c.textTertiary,
                        )
                    },
                )
            }
        }
    }

    if (showWhitelist) {
        WhitelistDialog(repo, onDismiss = { showWhitelist = false })
    }
}

@Composable
private fun Stat(value: String, label: String) {
    val c = mc
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
        Spacer(Modifier.width(3.dp))
        Text(label, fontSize = 10.sp, color = c.textTertiary, modifier = Modifier.padding(bottom = 2.dp))
    }
}

/** 白名单弹窗：说明 + 名单（逐个移出）。名单模式的开关也在这里——它决定这份名单的含义。 */
@Composable
private fun WhitelistDialog(
    repo: ModuleRepository,
    onDismiss: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    val whitelist by repo.whitelist.collectAsState()
    val settings by repo.settings.collectAsState()
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        names = runCatching { repo.installedApps() }.getOrNull().orEmpty().associate { it.pkg to it.label }
    }
    val mode = settings.matchAllowMode

    LsAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("应用白名单", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textPrimary) },
        text = {
            Column {
                Text(
                    if (mode) "「仅名单内生效」已开启：只有名单里的应用参与跳过，名单外一律忽略。"
                    else "白名单中的应用不扫描、不跑规则；手动加入或移出只影响该应用。",
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(10.dp))
                if (whitelist.isEmpty()) {
                    Text(
                        if (mode) "名单是空的——现在所有应用都不会被跳过！在「应用」里把有广告的应用加入名单即可。"
                        else "还没有应用加入白名单。\n在任意应用的详情页打开「加入白名单」即可。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = if (mode) c.warn else c.textSecondary,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(whitelist.sortedBy { names[it] ?: it }, key = { it }) { pkg ->
                            val name = names[pkg] ?: pkg
                            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontSize = 13.5.sp, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (name != pkg) Text(pkg, fontSize = 10.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinePill("移出", small = true) {
                                    scope.launch {
                                        repo.setWhitelisted(pkg, false)
                                        if (!mode) repo.setApp(pkg, repo.appRows(pkg), true)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                LSHorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("仅名单内生效", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.textHeading)
                        Text("开启后只有名单里的应用参与跳过，名单外一律忽略（有广告的软件少时更省电）", fontSize = 11.sp, lineHeight = 16.sp, color = c.textSecondary)
                    }
                    Spacer(Modifier.width(10.dp))
                    LSSwitch(checked = mode) { on ->
                        scope.launch { repo.setMatchAllowMode(on) }
                    }
                }
            }
        },
        onConfirm = onDismiss,
        confirmButton = { Text("完成", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.accentText) },
    )
}

@Composable
private fun SourcesPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf<List<ModuleRepository.SubscriptionInfo>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var message by remember { mutableStateOf<String?>(null) }
    var showEditMain by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        subs = runCatching { repo.subscriptions() }.getOrNull().orEmpty()
        loaded = true
    }

    val main = subs.firstOrNull { it.id == ModuleRepository.MAIN_SUBS_ID }
    val aux = subs.filter { it.id != ModuleRepository.MAIN_SUBS_ID && it.id != SubscriptionIds.LOCAL }
    val idle = busyId == null

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("修改订阅源", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.card),
        ) {
            item {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("主订阅源", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary, modifier = Modifier.weight(1f))
                        GreenPill("修改", small = true, enabled = idle) { showEditMain = true }
                    }
                    Text(main?.url ?: "订阅源尚未载入", fontSize = 12.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        message ?: "返回规则页点「检查更新」同步全部已启用的订阅；备用链接仅在主链接失败时自动使用。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = c.textSecondary,
                    )
                }
            }
            item {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("辅助订阅源", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Spacer(Modifier.weight(1f))
                        GreenPill("添加", small = true, enabled = idle) { adding = true }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "随包内置 7 个辅助订阅源（内容离线随包，开箱即用）；联网时自动检查更新，也可以修改或删除。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = c.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("删除订阅源会移除它的规则与对应的开关设置；主订阅与本地规则不可删除。", fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
                    if (loaded && aux.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("暂无辅助订阅源", fontSize = 12.sp, color = c.textSecondary)
                    }
                    aux.forEachIndexed { index, source ->
                        if (index > 0) LSHorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(source.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(
                                        if (source.builtin) "内置" else "自定义",
                                        if (source.enabled) "已启用" else "已停用",
                                        if (source.loaded) "v${source.version} · ${source.apps} 个应用 · ${source.rules} 条规则" else "尚未载入",
                                    ).joinToString(" · "),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = c.textSecondary,
                                )
                                val credit = listOf(source.attribution, source.license.ifBlank { if (source.builtin) "许可待核实" else "" })
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (credit.isNotEmpty()) Text(credit, fontSize = 11.sp, lineHeight = 16.sp, color = c.textSecondary)
                                status[source.id]?.let {
                                    Text(it, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = c.accentText)
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(source.url ?: "", fontSize = 11.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(6.dp))
                            val syncing = busyId == source.id
                            IconAction(Icons.Filled.Sync, if (syncing) "同步中" else "同步「${source.name}」", enabled = idle && source.enabled, tint = if (idle) c.accentText else c.textTertiary) {
                                scope.launch {
                                    busyId = source.id
                                    val r = runCatching { repo.sync(source.id) }.getOrElse { "更新失败：${it.message}" }
                                    status = status + (source.id to r)
                                    busyId = null
                                    refreshKey++
                                }
                            }
                            IconAction(Icons.Filled.Edit, "修改「${source.name}」地址", enabled = idle) { editing = source }
                            IconAction(Icons.Filled.Delete, "删除「${source.name}」", enabled = idle && source.removable) { deleting = source }
                        }
                    }
                }
            }
        }
    }

    if (showEditMain && main != null) {
        SourceEditDialog(
            title = "订阅源",
            initialUrl = main.url.orEmpty(),
            note = "备用链接由卫士内置（${repo.mainSourceMirrors().size} 条，主链接失败时自动轮换），无需填写。保存后回到规则页检查更新。",
            onDismiss = { showEditMain = false },
        ) { url ->
            scope.launch {
                busyId = main.id
                message = runCatching { repo.editSource(main.id, url) }.getOrElse { "保存失败：${it.message}" }
                busyId = null
                showEditMain = false
                refreshKey++
            }
        }
    }
    editing?.let { source ->
        SourceEditDialog(title = "修改订阅源", initialUrl = source.url.orEmpty(), onDismiss = { editing = null }) { url ->
            scope.launch {
                busyId = source.id
                status = status + (source.id to (runCatching { repo.editSource(source.id, url) }.getOrElse { "保存失败：${it.message}" }))
                busyId = null
                editing = null
                refreshKey++
            }
        }
    }
    if (adding) {
        SourceEditDialog(
            title = "添加订阅源",
            initialUrl = "",
            suggestions = ModuleRepository.AUX_SEED_SOURCES.filter { seed -> subs.none { s -> s.url != null && seed.urls.contains(s.url) } },
            onDismiss = { adding = false },
        ) { url ->
            scope.launch {
                busyId = -1L
                message = runCatching { repo.addSource(url) }.getOrElse { "添加失败：${it.message}" }
                busyId = null
                adding = false
                refreshKey++
            }
        }
    }
    deleting?.let { source ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除订阅源", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text("删除「${source.name}」后将停止同步，并移除它带来的规则与对应开关设置。", fontSize = 13.sp, lineHeight = 20.sp, color = c.textSecondary)
            },
            onConfirm = {
                scope.launch {
                    message = runCatching { repo.deleteSource(source.id) }.getOrElse { "删除失败：${it.message}" }
                    deleting = null
                    refreshKey++
                }
            },
            confirmButton = { Text("删除", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.accentText) },
            dismissButton = { Text("取消", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
        )
    }
}

@Composable
private fun SourceEditDialog(
    title: String,
    initialUrl: String,
    note: String = "保存后立即同步该来源的规则；添加的订阅可在列表里随时删除。",
    suggestions: List<SeedSource> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val c = mc
    var url by remember(title, initialUrl) { mutableStateOf(initialUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    fun valid(u: String) = runCatching { java.net.URI(u).scheme in setOf("https", "http") && !java.net.URI(u).host.isNullOrBlank() }.getOrDefault(false)
    LsAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("订阅源 URL", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textSecondary)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                    },
                    placeholder = { Text("https://…", fontSize = 12.sp) },
                    singleLine = false,
                    maxLines = 3,
                    isError = error != null,
                    textStyle = TextStyle(fontSize = 12.sp),
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("内置订阅源（点一下填入，保存后才会添加）", fontSize = 11.sp, color = c.textTertiary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.take(3).forEach { src ->
                            OutlinePill(src.name, small = true) {
                                url = src.urls.first()
                                error = null
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(error ?: note, fontSize = 11.sp, lineHeight = 16.sp, color = if (error != null) c.warn else c.textTertiary)
            }
        },
        onConfirm = {
            val u = url.trim()
            if (!valid(u)) error = "请输入有效的 http(s) 地址" else onSave(u)
        },
        confirmButton = { Text("保存", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.accentText) },
        dismissButton = { Text("取消", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
    )
}

/** 开屏跳过文案：内置文案（只读）+ 自定义关键词（每条生成一条受约束的全局规则）。 */
@Composable
private fun SplashLabelsPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var labels by remember { mutableStateOf<List<String>?>(null) }
    var globalOn by remember { mutableStateOf(true) }
    var input by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }
    var inputError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            labels = runCatching { repo.splashLabels() }.getOrNull()
            globalOn = runCatching { repo.globalSplash()?.effective ?: true }.getOrDefault(true)
        }
    }
    LaunchedEffect(Unit) { reload() }

    fun add() {
        val text = input.trim()
        inputError =
            when {
                text.isEmpty() -> "请输入按钮关键词。"
                text.length > ModuleRepository.MAX_LABEL_LENGTH -> "文案不能超过 ${ModuleRepository.MAX_LABEL_LENGTH} 个字符。"
                text.any { it.isISOControl() } -> "请使用单行文案，不含换行或控制字符。"
                (labels ?: emptyList()).contains(text) -> "这个关键词已添加。"
                (labels ?: emptyList()).size >= ModuleRepository.MAX_LABELS -> "最多添加 ${ModuleRepository.MAX_LABELS} 条自定义关键词。"
                else -> null
            }
        if (inputError != null) return
        scope.launch {
            saving = true
            val err = repo.addSplashLabel(text)
            saving = false
            if (err == null) {
                input = ""
                feedback = "已添加并保存到本机。"
                reload()
            } else {
                inputError = err
            }
        }
    }

    fun remove(label: String) {
        scope.launch {
            saving = true
            val err = repo.removeSplashLabel(label)
            saving = false
            val msg = if (err == null) "已删除。" else err
            feedback = msg
            reload()
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("开屏跳过文案", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item { SubpageIntro("自动识别常见开屏广告，也可添加广告按钮的实际文案。") }
            if (!globalOn) {
                item { NoticeCard("全局开屏广告当前已关闭，开启后这些文案才会生效。") }
            }
            item { SectionHeader("内置文案", hint = "只读") }
            item {
                LSCard {
                    Text("跳过、skip、广告", fontSize = 14.sp, lineHeight = 22.sp, color = c.textPrimary)
                    Text("由全局开屏规则内置识别，结合页面特征判断，并非出现关键词就点击。", fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
                }
            }
            item {
                SectionHeader(
                    "自定义关键词",
                    trailing = { Text("${labels?.size ?: 0} / ${ModuleRepository.MAX_LABELS} 条", fontSize = 12.sp, color = c.textSecondary) },
                )
            }
            item {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = {
                                input = it
                                inputError = null
                            },
                            placeholder = { Text("按钮关键词", fontSize = 13.sp) },
                            singleLine = true,
                            enabled = !saving,
                            textStyle = TextStyle(fontSize = 13.sp),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        GreenPill(if (saving) "处理中…" else "添加", enabled = !saving, onClick = { add() })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        inputError ?: feedback ?: "例如「关闭」「立即进入」等关键词，按钮文字包含关键词即可匹配。添加后自动保存到本机：只在进入应用后的开头 10 秒内生效，每次进入最多点一次。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = if (inputError != null) c.warn else c.textTertiary,
                    )
                }
            }
            when {
                labels == null -> item { LoadingBox() }
                labels.orEmpty().isEmpty() -> item {
                    LSCard { Text("暂无自定义关键词", fontSize = 13.sp, color = c.textSecondary) }
                }
                else -> item {
                    LSCard {
                        labels.orEmpty().forEachIndexed { index, label ->
                            if (index > 0) LSHorizontalDivider()
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, fontSize = 14.sp, lineHeight = 22.sp, color = c.textPrimary, modifier = Modifier.weight(1f))
                                IconAction(Icons.Filled.Delete, "删除「$label」", enabled = !saving) { remove(label) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 自定义名单：先按应用分组，点进去逐条编辑 / 删除。 */
@Composable
private fun CustomListPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<ModuleRepository.CustomRuleInfo>?>(null) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ModuleRepository.CustomRuleInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        rules = runCatching { repo.customRules() }.getOrNull()
        names = runCatching { repo.installedApps() }.getOrNull().orEmpty().associate { it.pkg to it.label }
    }
    BackHandler(enabled = selected != null) { selected = null }

    fun label(id: String): String = if (id.isEmpty()) "全局规则" else (names[id] ?: id)
    val byApp: Map<String, List<ModuleRepository.CustomRuleInfo>> =
        rules.orEmpty().groupBy { if (it.scope == "app") it.appId else "" }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar(selected?.let(::label) ?: "自定义名单", onBack = { if (selected == null) onBack() else selected = null })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            if (selected == null) {
                if (rules == null) {
                    item { LoadingBox() }
                } else if (byApp.isEmpty()) {
                    item { LSCard { Text("暂无自定义规则。可通过快照选点创建。", fontSize = 13.sp, color = c.textSecondary) } }
                }
                byApp.keys.sortedBy { label(it) }.forEach { id ->
                    item(key = "app:$id") {
                        LSCard {
                            SettingRow(
                                title = label(id),
                                subtitle = id.takeIf { it.isNotEmpty() && it != label(id) },
                                leading = { if (id.isNotEmpty()) AppIcon(id, size = 36.dp, radius = 10.dp) },
                                trailing = { Text("${byApp.getValue(id).size} 条  ›", color = c.accentText, fontSize = 14.sp) },
                                onClick = { selected = id },
                            )
                        }
                    }
                }
            } else {
                val rows = byApp[selected].orEmpty()
                if (rows.isEmpty()) item { LSCard { Text("该应用已没有自定义规则", fontSize = 13.sp, color = c.textSecondary) } }
                items(rows, key = { "${it.scope}:${it.appId}:${it.groupKey}" }) { rule ->
                    LSCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.desc.ifBlank { rule.name }, color = c.textHeading, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${rule.rules} 条规则 · ${rule.summary.ifBlank { "点击" }}" + if (!rule.valid) " · 规则无效，请在编辑器中检查" else "",
                                    color = c.textTertiary,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconAction(Icons.Filled.Edit, "编辑规则", tint = c.accentText) {
                                openRuleEditor(context, rule.scope, rule.appId, rule.groupKey)
                            }
                            IconAction(Icons.Filled.Delete, "删除规则") { deleting = rule }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { rule ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除规则", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text(
                    "确定删除「${rule.desc.ifBlank { rule.name }}」？该规则的所有备选目标将一并删除。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = c.textSecondary,
                )
            },
            onConfirm = {
                scope.launch {
                    repo.removeCustom(rule)
                    deleting = null
                    refreshKey++
                }
            },
            confirmButton = { Text("删除", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.accentText) },
            dismissButton = { Text("取消", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
        )
    }
}

/** 原生页 → H5 页面直达（拍屏选点流程仍在 H5 里完成）。 */
private fun openH5Page(
    context: Context,
    pageId: String,
) {
    runCatching {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_PAGE, pageId),
        )
    }
}

/** 原生页 → H5 自定义规则编辑器（直达某一条规则的编辑弹窗）。 */
private fun openRuleEditor(
    context: Context,
    scope: String,
    appId: String,
    groupKey: Int,
) {
    runCatching {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_PAGE, "page-feat-crules")
                .putExtra(MainActivity.EXTRA_OPEN_RULE, "$scope\u0001$appId\u0001$groupKey"),
        )
    }
}
