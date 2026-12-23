package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import li.gkd.app.MainActivity

/**
 * 规则模块（原生页）。
 *
 * 页面结构与参考实现一致：订阅源卡片（统计 / 检查更新 / 修改订阅源）、
 * 全局开屏广告卡片、自定义规则与自定义名单入口、应用白名单入口；
 * 不包含备份与恢复（导出 / 导入）。
 * 数据全部来自 [ModuleRepository]（卫士自己的规则引擎）。
 */
class RulesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = ModuleRepository(this)
        setContent {
            ModuleTheme(dark = resolveModuleDark(this)) {
                ModuleBackground { RulesScreen(repo, onOpenApps = { startActivity(AppsActivity.intent(this, whitelistOnly = true)) }) }
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, RulesActivity::class.java)
    }
}

private sealed interface RulesPage {
    data object Main : RulesPage

    data object Sources : RulesPage

    data object Custom : RulesPage
}

@Composable
private fun RulesScreen(repo: ModuleRepository, onOpenApps: () -> Unit) {
    var page by remember { mutableStateOf<RulesPage>(RulesPage.Main) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BackHandler(enabled = page != RulesPage.Main) { page = RulesPage.Main }
    when (page) {
        RulesPage.Main ->
            RulesMainPage(
                repo,
                onOpenSources = { page = RulesPage.Sources },
                onOpenRecord = { openH5Page(context, "page-feat-crules") },
                onOpenList = { page = RulesPage.Custom },
                onOpenApps = onOpenApps,
            )
        RulesPage.Sources -> SourcesPage(repo, onBack = { page = RulesPage.Main })
        RulesPage.Custom -> CustomRulesPage(repo, onBack = { page = RulesPage.Main })
    }
}

@Composable
private fun RulesMainPage(
    repo: ModuleRepository,
    onOpenSources: () -> Unit,
    onOpenRecord: () -> Unit,
    onOpenList: () -> Unit,
    onOpenApps: () -> Unit,
) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<ModuleRepository.RuleStats?>(null) }
    var globalSplash by remember { mutableStateOf<ModuleRepository.GlobalSplashInfo?>(null) }
    var categories by remember { mutableStateOf<List<ModuleRepository.CategoryInfo>>(emptyList()) }
    var custom by remember { mutableStateOf<List<ModuleRepository.CustomRuleInfo>>(emptyList()) }
    var whitelistCount by remember { mutableIntStateOf(0) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        stats = runCatching { repo.stats() }.getOrNull()
        globalSplash = runCatching { repo.globalSplash() }.getOrNull()
        categories = runCatching { repo.categories() }.getOrNull().orEmpty()
        custom = runCatching { repo.customRules() }.getOrNull().orEmpty()
        whitelistCount = repo.whitelist.value.count()
    }
    val whitelist by repo.whitelist.collectAsState()
    LaunchedEffect(whitelist) { whitelistCount = whitelist.count() }

    fun reload() {
        refreshKey++
    }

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
                    TinyBadge("内置")
                    Spacer(Modifier.weight(1f))
                    GreenPill(if (busy) "检查中…" else "检查更新", enabled = !busy, small = true) {
                        scope.launch {
                            busy = true
                            checkResult = runCatching { repo.refreshAll() }.getOrElse { "更新失败：${it.message}" }
                            busy = false
                            reload()
                        }
                    }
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
                    "打开应用瞬间的全屏广告与品牌启动页由开屏规则处理，对所有应用通用匹配（共 ${globalSplash?.ruleCount ?: 0} 条规则）；关闭后只保留各应用自己的专属规则。",
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                LSHorizontalDivider()
                // 开屏跳过文案：跳过成功后的提示内容（卫士自己的提示自定义页）
                SettingRow(
                    title = "开屏跳过文案",
                    subtitle = "自定义跳过成功后的底部提示内容",
                    onClick = { openH5Page(context, "page-feat-toast") },
                    trailing = { Text("修改  ›", fontSize = 12.sp, color = c.accentText) },
                )
                LSHorizontalDivider()
                SettingRow(
                    title = "规则分类",
                    subtitle = "${categories.size} 个分类 · 点开按类别批量启停",
                    onClick = { showCategories = !showCategories },
                    trailing = { Text(if (showCategories) "收起" else "展开", fontSize = 13.sp, color = c.accentText) },
                )
                if (showCategories) {
                    categories.forEachIndexed { index, cat ->
                        LSHorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.textHeading)
                                Text(
                                    "${cat.groups} 组 · ${cat.apps} 个应用 · " +
                                        when {
                                            cat.override == true -> "已手动开启"
                                            cat.override == false -> "已手动关闭"
                                            cat.authorDefault == false -> "作者默认关闭"
                                            else -> "作者默认开启"
                                        },
                                    fontSize = 12.sp,
                                    color = c.textSecondary,
                                )
                            }
                            if (cat.override != null) {
                                OutlinePill("恢复默认", small = true) {
                                    scope.launch {
                                        repo.setCategory(cat.subsId, cat.key, "follow")
                                        reload()
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            LSSwitch(checked = cat.effective) { on ->
                                scope.launch {
                                    repo.setCategory(cat.subsId, cat.key, if (on) "on" else "off")
                                    reload()
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            LSCard {
                SettingRow(
                    title = "自定义规则",
                    subtitle = "通过快照选点创建规则，管理已有草稿",
                    onClick = onOpenRecord,
                    trailing = { Text("去创建  ›", color = c.accentText, fontSize = 12.sp) },
                )
            }
        }
        item {
            LSCard {
                val customApps = custom.filter { it.scope == "app" }.map { it.appId }.toSet().size
                SettingRow(
                    title = "自定义名单",
                    subtitle = "${custom.size} 条 · ${customApps} 个应用",
                    trailing = { Text("›", fontSize = 22.sp, color = c.textTertiary) },
                    onClick = onOpenList,
                )
            }
        }
        item {
            LSCard {
                SettingRow(
                    title = "订阅规则分类使用说明",
                    subtitle = "每个分类是干什么的、该不该开",
                    onClick = { openH5Page(context, "page-feat-subsguide") },
                    trailing = { Text("›", fontSize = 22.sp, color = c.textTertiary) },
                )
                LSHorizontalDivider()
                SettingRow(
                    title = "自定义规则使用说明",
                    subtitle = "适合谁用、怎么用、保险丝",
                    onClick = { openH5Page(context, "page-feat-crguide") },
                    trailing = { Text("›", fontSize = 22.sp, color = c.textTertiary) },
                )
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            SectionHeader("应用", hint = "逐个应用启停 · 白名单")
        }
        item {
            LSCard {
                SettingRow(
                    title = "应用列表",
                    subtitle = "逐个应用控制启停，可加入白名单（引擎完全不介入）",
                    onClick = onOpenApps,
                    trailing = {
                        Text(
                            if (whitelistCount > 0) "$whitelistCount 个 ›" else "›",
                            fontSize = 13.sp,
                            color = c.textTertiary,
                        )
                    },
                )
            }
        }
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

@Composable
private fun SourcesPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf<List<ModuleRepository.SubscriptionInfo>>(emptyList()) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showEditMain by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) { subs = runCatching { repo.subscriptions() }.getOrNull().orEmpty() }
    val aux = subs.filter { it.id != ModuleRepository.MAIN_SUBS_ID && it.id != li.gkd.db.SubscriptionIds.LOCAL }
    val main = subs.firstOrNull { it.id == ModuleRepository.MAIN_SUBS_ID }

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
                        GreenPill("修改", small = true, enabled = busyId == null) { showEditMain = true }
                    }
                    Text(main?.url ?: "订阅源尚未载入", fontSize = 12.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "主链接失败时自动轮换 ${repo.mainSourceMirrors().size} 条内置镜像。返回规则页点「检查更新」同步全部已启用的订阅。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = c.textSecondary,
                    )
                    message?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
                    }
                }
            }
            item {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("辅助订阅源", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Spacer(Modifier.weight(1f))
                        GreenPill("添加", small = true, enabled = busyId == null) { adding = true }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("可按需添加社区订阅；保存后立即同步，规则与开关并入规则库。", fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    Text("删除订阅源会移除它的规则与开关设置；主订阅与本地规则不可删除。", fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
                    if (aux.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("暂无辅助订阅源", fontSize = 12.sp, color = c.textSecondary)
                    }
                    aux.forEachIndexed { index, source ->
                        if (index > 0) LSHorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(source.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (source.loaded) "已载入 · v${source.version} · ${source.apps} 个应用 · ${source.rules} 条规则" else "尚未载入 · 点同步获取规则",
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = c.textSecondary,
                                )
                                Text(source.url ?: "", fontSize = 11.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(6.dp))
                            CircleIconButton(Icons.Filled.Sync, "同步「${source.name}」", enabled = busyId == null, tint = c.accentText) {
                                scope.launch {
                                    busyId = source.id
                                    message = runCatching { repo.sync(source.id) }.getOrElse { "同步失败：${it.message}" }
                                    busyId = null
                                    refreshKey++
                                }
                            }
                            CircleIconButton(Icons.Filled.Edit, "修改「${source.name}」地址", enabled = busyId == null) { editing = source }
                            CircleIconButton(Icons.Filled.Delete, "删除「${source.name}」", enabled = busyId == null && source.removable) { deleting = source }
                        }
                    }
                }
            }
        }
    }

    if (showEditMain && main != null) {
        SourceEditDialog(title = "修改订阅源", initialUrl = main.url.orEmpty(), onDismiss = { showEditMain = false }) { url ->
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
                message = runCatching { repo.editSource(source.id, url) }.getOrElse { "保存失败：${it.message}" }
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
            suggestions = repo.suggestedSources(subs.mapNotNull { it.url }.toSet()),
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
    onDismiss: () -> Unit,
    suggestions: List<SeedSource> = emptyList(),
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
            Column {
                Text("订阅源 URL", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textSecondary)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    placeholder = { Text("https://…", fontSize = 12.sp) },
                    singleLine = true,
                    isError = error != null,
                    textStyle = TextStyle(fontSize = 12.sp),
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("推荐订阅源（点一下填入，保存后才会添加）", fontSize = 11.sp, color = c.textTertiary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.take(3).forEach { src ->
                            OutlinePill(src.name, small = true) {
                                url = src.url
                                error = null
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(error ?: "保存后立即同步该来源的规则；添加的订阅可在列表里随时停用或删除。", fontSize = 11.sp, color = if (error != null) c.warn else c.textTertiary)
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

@Composable
private fun CustomRulesPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<ModuleRepository.CustomRuleInfo>>(emptyList()) }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var deleting by remember { mutableStateOf<ModuleRepository.CustomRuleInfo?>(null) }
    var showTutorial by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        rules = runCatching { repo.customRules() }.getOrNull().orEmpty()
        val installed = runCatching { repo.installedApps() }.getOrNull().orEmpty()
        labels = installed.associate { it.pkg to it.label }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("自定义规则", onBack = onBack, trailing = {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(50)).background(c.card)
                    .clickable { showTutorial = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Info, "自定义规则教程", tint = c.textPrimary, modifier = Modifier.size(20.dp)) }
        })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.card),
        ) {
            item {
                SubpageIntro("通过快照选择控件创建规则；已有规则可随时启停、修改或删除。")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GreenPill("拍屏选点创建") { openH5Page(context, "page-feat-crules") }
                    OutlinePill("手动编写") { openH5Page(context, "page-feat-crules") }
                }
            }
            if (rules.isEmpty()) {
                item {
                    LSCard {
                        Text("暂无自定义规则。可通过快照选点创建。", fontSize = 13.sp, color = c.textSecondary)
                    }
                }
            }
            rules.groupBy { if (it.scope == "global") "" else it.appId }.forEach { (pkg, list) ->
                item(key = "hdr:$pkg") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        if (pkg.isBlank()) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.neutralPillBg), contentAlignment = Alignment.Center) {
                                Icon(androidx.compose.material.icons.Icons.Filled.Edit, null, tint = c.textTertiary, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            AppIcon(pkg, size = 36.dp, radius = 10.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(if (pkg.isBlank()) "全局规则" else (labels[pkg] ?: pkg), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                            if (pkg.isNotBlank()) Text(pkg, fontSize = 11.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                list.forEach { rule ->
                    item(key = "rule:${rule.scope}:${rule.appId}:${rule.groupKey}") {
                        LSCard(padding = 12.dp, radius = 16.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (rule.summary.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(rule.summary, fontSize = 12.sp, lineHeight = 17.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (!rule.valid) Text("规则无效，请在编辑器中检查", fontSize = 11.sp, color = c.warn)
                                }
                                TextButton(onClick = { openH5Page(context, "page-feat-crules") }) { Text("编辑", fontSize = 13.sp, color = c.accentText) }
                                LSSwitch(checked = rule.enabled) { on ->
                                    scope.launch {
                                        repo.setCustomEnabled(rule, on)
                                        refreshKey++
                                    }
                                }
                                CircleIconButton(Icons.Filled.Delete, "删除这条规则") { deleting = rule }
                            }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { rule ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除规则？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = { Text("仅删除「${rule.name}」，不影响订阅规则与其他自定义规则。", fontSize = 13.sp, lineHeight = 20.sp, color = c.textSecondary) },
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
    if (showTutorial) {
        LsAlertDialog(
            onDismissRequest = { showTutorial = false },
            title = { Text("自定义规则教程", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "打开目标应用的页面，使用快照选点，即可创建自定义规则。说明如下：\n\n" +
                        "点「拍屏选点创建」后切到目标页面，用音量键拍下当前界面，再回到卫士点一下要自动点击的按钮；" +
                        "先选操作目标，再核对同一层的页面标识，确认无误后保存规则。\n\n" +
                        "保存前卫士会在原界面上回放验证，确认规则确实能命中你标记的位置；识别不到时会给出具体原因。",
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary,
                )
            },
            onConfirm = { showTutorial = false },
            confirmButton = { Text("我知道了", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.accentText) },
        )
    }
}

/** 原生页 → H5 页面直达（拍屏选点流程仍在 H5 里完成）。 */
private fun openH5Page(context: Context, pageId: String) {
    runCatching {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_PAGE, pageId),
        )
    }
}
