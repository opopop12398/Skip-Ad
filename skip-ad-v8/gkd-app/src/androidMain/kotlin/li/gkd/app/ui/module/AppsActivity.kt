package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import li.gkd.app.MainActivity

/**
 * 应用模块（原生页）。
 *
 * 列表：已安装应用 + 每个应用的参与状态与总开关（筛选排序、搜索）。
 * 详情：应用总开关、白名单、手动添加的规则、按「跳过类型」归组的规则组开关
 * （点类型行在正下方展开该类型的分组）、每组的累计命中、「添加规则」。
 * 局部关闭：独立的一份应用名单——名单内应用在前台时无障碍服务整体暂停，
 * 离开后自动恢复。「白名单」= 这个应用完全不被处理，与「关掉开关」不是一回事。
 *
 * v2.1.68 版式重排（用户反馈「层次堆叠、界面割裂」）：应用列表与局部关闭名单各合并成
 * 一张通栏细线分隔的卡（在卡内滚动），不再一条一张小卡；详情页的悬浮「+」改到顶栏，
 * 不再遮挡行尾开关；规则组的「恢复默认」由小胶囊改为文字操作。
 */
class AppsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableModuleWindowTransition()
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        val repo = ModuleRepository(this)
        val openApp = intent?.getStringExtra(EXTRA_APP)?.takeIf { it.isNotBlank() }
        setContent {
            ModuleTheme(dark = dark) {
                ModuleBackground { AppsScreen(repo, openApp) }
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    companion object {
        /** v2.1.67 直达某个应用的详情（白名单页点一行进入）。 */
        const val EXTRA_APP = "li.gkd.app.extra.APP"

        fun intent(context: Context): Intent = Intent(context, AppsActivity::class.java)
    }
}

/** 应用模块的页栈。详情页自带包名——返回动画期间旧页仍要能渲染，不能依赖已清空的外部状态。 */
private sealed interface AppsPage {
    data object List : AppsPage

    data object LocalDisable : AppsPage

    data class Detail(val pkg: String) : AppsPage
}

private enum class AppSort(val key: String, val label: String) {
    NAME("name", "名称升序"),
    RECENT_INSTALL("install", "最近安装"),
    RECENT_SKIP("skip", "最近跳过"),
    ENABLED_FIRST("enabled", "已开启优先"),
}

private val nameCollator by lazy { java.text.Collator.getInstance(java.util.Locale.CHINA) }
private val nameComparator = Comparator<ModuleRepository.AppEntry> { a, b -> nameCollator.compare(a.app.label, b.app.label) }

@Composable
private fun AppsScreen(repo: ModuleRepository, openApp: String?) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // v2.1.67：首帧直接用进程内缓存（再次进入不再先出加载圈再整屏跳变），随后按需刷新
    var installed by remember { mutableStateOf(ModuleRepository.cache.installed.orEmpty()) }
    var rows by remember { mutableStateOf(ModuleRepository.cache.ruleRows.orEmpty()) }
    var typeLabels by remember { mutableStateOf(ModuleRepository.cache.typeLabels.orEmpty()) }
    var lastSkip by remember { mutableStateOf(ModuleRepository.cache.lastSkip.orEmpty()) }
    var loading by remember { mutableStateOf(ModuleRepository.cache.ruleRows == null) }
    var loadedOnce by remember { mutableStateOf(ModuleRepository.cache.ruleRows != null) }
    var page by remember { mutableStateOf<AppsPage>(if (openApp != null) AppsPage.Detail(openApp) else AppsPage.List) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val whitelist by repo.whitelist.collectAsState()
    val a11yPause by repo.a11yPauseList.collectAsState()
    val settings by repo.settings.collectAsState()
    val allowMode = settings.matchAllowMode
    // 搜索词与滚动位置放在页栈之外：从详情返回列表时不丢
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    val prefs = remember { context.getSharedPreferences("module_apps", Context.MODE_PRIVATE) }
    var sortKey by remember { mutableStateOf(prefs.getString("sort", AppSort.ENABLED_FIRST.key) ?: AppSort.ENABLED_FIRST.key) }
    var showSystem by remember { mutableStateOf(prefs.getBoolean("showSystem", true)) }
    var showUser by remember { mutableStateOf(prefs.getBoolean("showUser", true)) }
    val sort = AppSort.entries.firstOrNull { it.key == sortKey } ?: AppSort.ENABLED_FIRST

    LaunchedEffect(Unit) {
        // 旧版本的局部关闭名单跟随白名单：切到独立名单（只切一次，保留当时的行为）
        runCatching { repo.ensureA11yPauseListMigrated() }
        val cache = ModuleRepository.cache
        if (cache.installedExpired()) {
            // v2.1.70 首次进入列表不显示的根因：installedApps() 内部先把结果写进
            // cache.installed，回来后再 samePackages(fresh) 等于拿新缓存和自己比，
            // 恒为 true → installed 状态永远不更新 → 骨架屏卡死，退出重进才显示
            // （用户实锤）。这里改为调用前留存旧值，拿 fresh 和旧值比。
            val before = cache.installed
            val fresh = runCatching { repo.installedApps() }.getOrNull()
            if (fresh != null) {
                installed = fresh
                // 包名集合变了：规则行要按新的已安装列表重算
                val changed =
                    before == null || before.map { it.pkg }.toSet() != fresh.map { it.pkg }.toSet()
                if (changed) cache.ruleRows = null
            }
        }
    }
    LaunchedEffect(installed, refreshKey) {
        // 已安装列表还没读到（首次进入）：等上一个 effect 取回后再算，避免先算出一份「全都没有规则」的结果
        if (installed.isEmpty()) return@LaunchedEffect
        val cache = ModuleRepository.cache
        if (refreshKey == 0 && cache.ruleRows != null) {
            rows = cache.ruleRows.orEmpty()
            typeLabels = cache.typeLabels.orEmpty()
            lastSkip = cache.lastSkip.orEmpty()
        } else {
            loading = true
            val pkgs = installed.associateBy { it.pkg }
            val freshRows = runCatching { repo.ruleRows(pkgs) }.getOrNull().orEmpty()
            val freshIcons = runCatching { repo.appTypeLabels(pkgs.keys) }.getOrNull().orEmpty()
            val freshSkip = runCatching { repo.lastSkipTimes() }.getOrNull().orEmpty()
            cache.ruleRows = freshRows
            cache.typeLabels = freshIcons
            cache.lastSkip = freshSkip
            rows = freshRows
            typeLabels = freshIcons
            lastSkip = freshSkip
        }
        loading = false
        loadedOnce = true
    }

    val entries =
        remember(installed, rows, whitelist, a11yPause, typeLabels, allowMode) {
            installed.map { app ->
                // 「仅名单内生效」开启时名单语义反转：名单内的才是参与跳过的一方
                val excluded = if (allowMode) app.pkg !in whitelist else app.pkg in whitelist
                ModuleRepository.AppEntry(app = app, rows = rows[app.pkg].orEmpty(), whitelisted = excluded, a11yPaused = app.pkg in a11yPause, typeLabels = typeLabels[app.pkg].orEmpty())
            }
        }

    fun refresh() {
        refreshKey++
    }

    BackHandler(enabled = page != AppsPage.List) { page = AppsPage.List }

    ModulePager(page = page, depth = { if (it == AppsPage.List) 0 else 1 }) { current ->
        when (current) {
            AppsPage.List ->
                AppListPage(
                    entries = entries,
                    loading = loading && !loadedOnce,
                    query = query,
                    onQueryChange = { query = it },
                    listState = listState,
                    sort = sort,
                    showSystem = showSystem,
                    showUser = showUser,
                    lastSkip = lastSkip,
                    a11yPauseEnabled = settings.enableBlockA11yAppList,
                    a11yPauseCount = a11yPause.size,
                    onSort = {
                        sortKey = it.key
                        prefs.edit().putString("sort", it.key).apply()
                    },
                    onShowSystem = {
                        if (it || showUser) {
                            showSystem = it
                            prefs.edit().putBoolean("showSystem", it).apply()
                        }
                    },
                    onShowUser = {
                        if (it || showSystem) {
                            showUser = it
                            prefs.edit().putBoolean("showUser", it).apply()
                        }
                    },
                    onOpen = { page = AppsPage.Detail(it) },
                    onOpenLocalDisable = { page = AppsPage.LocalDisable },
                    onCheckedChange = { entry, on ->
                        scope.launch {
                            if (on) {
                                repo.setWhitelisted(entry.app.pkg, allowMode)
                                repo.setApp(entry.app.pkg, entry.rows, true)
                            } else {
                                repo.setApp(entry.app.pkg, entry.rows, false)
                            }
                            // v2.1.70 交互顺滑：只重算这一个应用的规则行（appRows 走订阅
                            // 快照单应用路径），不再 refreshKey++ 整表重算——此前每拨一次
                            // 开关都全列表分页重建（卡顿掉帧实锤）。白名单名单变化由
                            // whitelist Flow 自动驱动 entries 重算。
                            runCatching { repo.appRows(entry.app.pkg) }.getOrNull()?.let { fresh ->
                                rows = if (fresh.isEmpty()) rows - entry.app.pkg else rows + (entry.app.pkg to fresh)
                                ModuleRepository.cache.ruleRows = rows
                            }
                        }
                    },
                )
            AppsPage.LocalDisable -> LocalDisablePage(repo, apps = installed, onBack = { page = AppsPage.List })
            is AppsPage.Detail ->
                AppDetailPage(
                    repo,
                    pkg = current.pkg,
                    allowMode = allowMode,
                    onBack = { page = AppsPage.List },
                    onChanged = { refresh() },
                )
        }
    }
}

@Composable
private fun AppListPage(
    entries: List<ModuleRepository.AppEntry>,
    loading: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    listState: LazyListState,
    sort: AppSort,
    showSystem: Boolean,
    showUser: Boolean,
    lastSkip: Map<String, Long>,
    a11yPauseEnabled: Boolean,
    a11yPauseCount: Int,
    onSort: (AppSort) -> Unit,
    onShowSystem: (Boolean) -> Unit,
    onShowUser: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onOpenLocalDisable: () -> Unit,
    onCheckedChange: (ModuleRepository.AppEntry, Boolean) -> Unit,
) {
    val c = mc
    var menuOpen by remember { mutableStateOf(false) }
    val nq = remember(query) { query.trim().lowercase() }
    // v2.1.70 骨架屏 → 真实列表的首次淡入（220ms 强 ease-out，合成层属性）：
    // 只在本次进入真的经历过骨架时播放；缓存命中直接成帧的场合初始值即 1，不播。
    val contentAlpha by
        animateFloatAsState(
            targetValue = if (loading) 0f else 1f,
            animationSpec = tween(220, easing = ModuleMotion.fluid),
            label = "appListFade",
        )

    val shown =
        remember(entries, nq, showSystem, showUser, sort, lastSkip) {
            var list = entries.filter { if (it.app.system) showSystem else showUser }
            if (nq.isNotEmpty()) {
                list = list.filter { it.app.label.lowercase().contains(nq) || it.app.pkg.lowercase().contains(nq) }
            }
            when (sort) {
                AppSort.NAME -> list.sortedWith(Comparator { a, b -> nameCollator.compare(a.app.label, b.app.label) })
                AppSort.RECENT_INSTALL -> list.sortedByDescending { it.app.firstInstallTime }
                AppSort.RECENT_SKIP ->
                    list.sortedWith(compareByDescending<ModuleRepository.AppEntry> { lastSkip[it.app.pkg] ?: 0L }.then(nameComparator))
                AppSort.ENABLED_FIRST -> list.sortedWith(compareByDescending<ModuleRepository.AppEntry> { it.checked }.then(nameComparator))
            }
        }
    val enabledCount = shown.count { it.checked }
    val visible = remember(entries, showSystem, showUser) { entries.count { if (it.app.system) showSystem else showUser } }

    /* v2.1.72 应用页重构（对齐 H5 功能页结构）：
     * 玻璃顶栏（品牌标识 + 标题 + 计数副注 + 筛选钮 + 版本胶囊）→ 玻璃搜索框 →
     * 「局部关闭」独立玻璃卡 → 「全部应用」分组标题 → 连续玻璃面板分组行（首尾圆角、
     * 行间内缩细线）。列表不再套一整张巨型卡片内滚，每行独立布局、滚动更轻更顺。
     * 数据、排序、筛选、开关回调全部沿用原链路（onCheckedChange → repo.setApp）。 */
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        ModuleTopBar(
            title = "应用",
            subtitle = if (nq.isNotEmpty()) "找到 ${shown.size} 个 · 已开启 $enabledCount 个" else "共 $visible 个应用 · 已开启 $enabledCount 个",
            trailing = {
                Box {
                    RoundIconButton(Icons.Filled.FilterList, "筛选与排序") { menuOpen = true }
                    LsDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        LsMenuCaption("排序")
                        AppSort.entries.forEach { order ->
                            LsMenuChoice(text = order.label, selected = sort == order, onClick = { onSort(order); menuOpen = false })
                        }
                        LSHorizontalDivider()
                        LsMenuCaption("分组")
                        LsMenuCheck("系统应用", checked = showSystem) { onShowSystem(!showSystem) }
                        LsMenuCheck("用户应用", checked = showUser) { onShowUser(!showUser) }
                    }
                }
            },
        )
        // 搜索框固定在列表上方，滚动时始终可见
        SearchField(query, onQueryChange, Modifier.padding(start = ModuleSpace.page, end = ModuleSpace.page, top = 14.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = contentAlpha },
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 14.dp, bottom = ModuleSpace.card + 8.dp),
        ) {
            item(key = "local-disable") {
                LSCard(padding = 0.dp) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .bouncyClickable(role = Role.Button, onClick = onOpenLocalDisable)
                            .padding(horizontal = ModuleSpace.rowH, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(Icons.Outlined.Block, label = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("局部关闭", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (a11yPauseEnabled) "已启用 · 已选择 $a11yPauseCount 个应用" else "未启用 · 进入所选应用时暂停无障碍服务",
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                            )
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            item(key = "sec-all") {
                Box(Modifier.padding(top = 14.dp)) {
                    SectionHeader("全部应用", if (nq.isNotEmpty()) "找到 ${shown.size} 个" else "共 $visible 个 · 已开启 $enabledCount 个")
                }
            }
            if (loading) {
                item(key = "loading") {
                    Box(Modifier.padding(top = 8.dp)) {
                        GlassRowFrame(first = true, last = true) { SkeletonRows(count = 6) }
                    }
                }
            } else if (shown.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.padding(top = 8.dp)) {
                        GlassRowFrame(first = true, last = true) {
                            if (nq.isNotEmpty()) {
                                EmptyState(
                                    icon = Icons.Filled.Search,
                                    title = "没有找到「$query」",
                                    text = "试试换一个应用名或包名，或到右上角筛选里调整分组。",
                                    actionText = "清除搜索",
                                    onAction = { onQueryChange("") },
                                )
                            } else {
                                EmptyState(
                                    icon = Icons.Filled.FilterList,
                                    title = "没有符合筛选条件的应用",
                                    text = "到右上角筛选里打开「系统应用」或「用户应用」。",
                                )
                            }
                        }
                    }
                }
            }
            item(key = "rows-top") { Spacer(Modifier.height(8.dp)) }
            itemsIndexed(shown, key = { _, entry -> entry.app.pkg }) { index, entry ->
                Column(Modifier.fillMaxWidth()) {
                    GlassRowFrame(
                        first = index == 0,
                        last = index == shown.lastIndex,
                    ) {
                        AppRow(entry, onClick = { onOpen(entry.app.pkg) }, onCheckedChange = { on -> onCheckedChange(entry, on) })
                    }
                    if (index < shown.lastIndex) GlassRowDivider()
                }
            }
        }
    }
}

/** 列表行：图标 + 名称 + 一行摘要；有规则且不在白名单时行尾是开关，否则是状态徽标。 */
@Composable
private fun AppRow(
    entry: ModuleRepository.AppEntry,
    onClick: () -> Unit,
    onCheckedChange: ((Boolean) -> Unit)?,
) {
    val c = mc
    val app = entry.app
    val summary =
        when {
            entry.whitelisted -> "引擎不介入这个应用"
            entry.typeLabels.isNotEmpty() -> entry.typeLabels.joinToString(" · ")
            else -> app.pkg
        }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .bouncyClickable(pressedScale = 0.99f, onClick = onClick)
            .padding(horizontal = ModuleSpace.rowH, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg, size = 42.dp, radius = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(summary, fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (onCheckedChange != null && entry.interactive && !entry.whitelisted) {
            LSSwitch(checked = entry.checked, onCheckedChange = onCheckedChange)
        } else {
            when {
                entry.whitelisted -> TinyBadge("已白名单", color = c.choicePillBg, textColor = c.textSecondary)
                !entry.interactive -> TinyBadge("未参与", color = c.choicePillBg, textColor = c.textSecondary)
                entry.checked -> TinyBadge("已开启")
                else -> TinyBadge("未开启", color = c.choicePillBg, textColor = c.textSecondary)
            }
        }
    }
}

/** 局部关闭：独立名单 + 总开关。名单内应用在前台时无障碍服务整体暂停，离开后恢复。 */
@Composable
private fun LocalDisablePage(
    repo: ModuleRepository,
    apps: List<ModuleRepository.InstalledApp>,
    onBack: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    val settings by repo.settings.collectAsState()
    val paused by repo.a11yPauseList.collectAsState()
    val nq = remember(query) { query.trim().lowercase() }

    val rows =
        remember(apps, nq, showSystem) {
            apps.filter { showSystem || !it.system }
                .filter { nq.isEmpty() || it.label.lowercase().contains(nq) || it.pkg.lowercase().contains(nq) }
                .sortedWith { a, b -> nameCollator.compare(a.label, b.label) }
        }

    /* v2.1.72 局部关闭页版式统一：玻璃子页顶栏 + 玻璃说明卡 + 分组行面板（与白名单页同构）。 */
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("局部关闭", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 14.dp, bottom = ModuleSpace.card + 8.dp),
        ) {
            item(key = "intro") { SubpageIntro("进入所选应用后，临时关闭卫士的无障碍服务，离开后恢复服务和规则运行。名单与白名单相互独立。") }
            item(key = "switch") {
                Box(Modifier.padding(top = 12.dp)) {
                    LSCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("启用局部关闭", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    if (settings.enableBlockA11yAppList) "已启用：下方名单里的应用在前台时暂停" else "未启用：名单只是保存，不会生效",
                                    fontSize = 11.5.sp,
                                    lineHeight = 17.sp,
                                    color = c.textSecondary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text("改善游戏掉帧、界面异常，以及银行类应用的无障碍检测；不需要额外权限。", fontSize = 11.5.sp, lineHeight = 17.sp, color = c.textTertiary)
                            }
                            Spacer(Modifier.width(8.dp))
                            LSSwitch(checked = settings.enableBlockA11yAppList) { on ->
                                scope.launch { repo.setA11yPauseEnabled(on) }
                            }
                        }
                    }
                }
            }
            item(key = "search") {
                Column(Modifier.padding(top = 18.dp)) {
                    SectionHeader("应用范围", "${rows.size} 个应用 · 已选择 ${rows.count { it.pkg in paused }} 个")
                    Spacer(Modifier.height(8.dp))
                    SearchField(query, { query = it })
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (showSystem) "包含系统应用" else "仅显示用户应用",
                            fontSize = 12.sp,
                            color = c.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        ChoiceChip(if (showSystem) "含系统应用" else "仅用户应用", selected = showSystem) { showSystem = !showSystem }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
            if (rows.isEmpty()) {
                item(key = "empty") {
                    GlassRowFrame(first = true, last = true) {
                        if (nq.isEmpty() && apps.isEmpty()) {
                            SkeletonRows(count = 6)
                        } else if (nq.isEmpty()) {
                            EmptyState(icon = Icons.Outlined.Block, title = "还没有读取到应用", text = "请稍候返回重试，或检查系统应用权限。")
                        } else {
                            EmptyState(
                                icon = Icons.Filled.Search,
                                title = "没有找到「$query」",
                                text = "试试换一个应用名或包名。",
                                actionText = "清除搜索",
                                onAction = { query = "" },
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(rows, key = { _, app -> app.pkg }) { index, app ->
                    val on = app.pkg in paused
                    Column(Modifier.fillMaxWidth()) {
                        GlassRowFrame(
                            first = index == 0,
                            last = index == rows.lastIndex,
                            role = Role.Checkbox,
                            onClick = { scope.launch { repo.setA11yPaused(app.pkg, !on) } },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = ModuleSpace.rowH, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(app.pkg, size = 42.dp, radius = 12.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        if (on) "进入后暂停无障碍服务" else app.pkg,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = if (on) c.accentText else c.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                LSSwitch(checked = on) { v ->
                                    scope.launch { repo.setA11yPaused(app.pkg, v) }
                                }
                            }
                        }
                        if (index < rows.lastIndex) GlassRowDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun AppDetailPage(
    repo: ModuleRepository,
    pkg: String,
    allowMode: Boolean,
    onBack: () -> Unit,
    onChanged: () -> Unit,
) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<ModuleRepository.AppDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var expandedType by remember(pkg) { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ModuleRepository.CustomRuleInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(pkg, refreshKey) {
        detail = runCatching { repo.detail(pkg) }.getOrElse { null }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("应用详情", onBack = onBack, trailing = {
            // 「添加规则」从右下角悬浮钮移到顶栏：悬浮钮会盖住最后一行的开关
            RoundIconButton(Icons.Filled.Add, "添加规则") { openRuleEditor(context, "app", pkg, -1) }
        })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 4.dp, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            val d = detail
            item(key = "hero") {
                // 应用图标 + 名称 + 总开关：直接排在页面底色上，不套卡片
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, size = 60.dp, radius = 15.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d?.label ?: pkg, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(pkg, fontSize = 12.5.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        // 白名单优先于一切：总开关不可操作
                        val participating = d != null && participates(d.whitelisted, allowMode)
                        Spacer(Modifier.width(10.dp))
                        LSSwitch(checked = participating && d.forcedOff.not(), enabled = participating && d.groups.isNotEmpty()) { on ->
                            scope.launch {
                                error = repo.setApp(pkg, repo.appRows(pkg), on)
                                onChanged()
                            }
                        }
                    }
                    if (d?.appOverride != null) {
                        Text(
                            "已手动修改 · 恢复应用默认状态",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.accentText,
                            modifier =
                                Modifier.padding(top = 8.dp).bouncyClickable(role = Role.Button) {
                                    scope.launch {
                                        error = repo.resetApp(pkg)
                                        onChanged()
                                    }
                                },
                        )
                    }
                }
            }

            // v2.1.58 应用信息（详情信息扩展）：版本 / 安装时间 / 最近命中 / 系统标记
            item(key = "info") {
                val inst = d?.installed
                val lastSkipAt = inst?.lastSkipAt ?: 0L
                LSCard {
                    Column(Modifier.padding(vertical = 4.dp)) {
                    KeyValueRow("版本", inst?.versionName?.takeIf { it.isNotBlank() }?.let { "$it (${inst.versionCode})" } ?: "未知")
                    KeyValueRow("安装时间", fmtDate(inst?.firstInstallTime ?: 0L))
                    KeyValueRow("最近命中", if (lastSkipAt > 0L) fmtDate(lastSkipAt) else "还没有自动处理记录")
                    KeyValueRow("类型", if (inst?.system == true) "系统应用" else "用户应用")
                    KeyValueRow("应用状态", if (inst?.enabled == false) "已被系统禁用（停用）" else "正常")
                    KeyValueRow(
                        "规则",
                        "专属组 ${d?.groups?.size ?: 0} · 自定义 ${d?.customRules?.size ?: 0}" +
                            (if ((d?.globalGroups?.size ?: 0) > 0) " · 全局开屏组生效中" else ""),
                    )
                    }
                }
            }
            if (d == null) {
                item(key = "loading") { LoadingBox() }
                return@LazyColumn
            }

            item(key = "whitelist") {
                LSCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (allowMode) "加入生效名单" else "加入白名单", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (allowMode) {
                                    if (d.whitelisted) "「仅名单内生效」已开启：名单内的应用才参与跳过，此应用在名单内。关闭开关即移出名单、不再跳过。"
                                    else "「仅名单内生效」已开启：只有名单内的应用参与跳过，此应用当前不在名单内。打开开关即可加入。"
                                } else if (d.whitelisted) {
                                    "已加入白名单：不扫描界面、不执行规则。关闭此开关即可移出白名单。"
                                } else {
                                    "加入后不扫描界面、不执行规则，可随时移出。"
                                },
                                fontSize = 12.sp,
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
                item(key = "custom") {
                    GroupCard("手动添加的规则", "${d.customRules.size} 条") {
                        d.customRules.forEachIndexed { index, rule ->
                            if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                            Row(
                                Modifier.fillMaxWidth().padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH - 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.matches.firstOrNull() ?: rule.name, fontSize = 14.sp, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("自定义 · ${rule.name} · ${rule.rules} 条", fontSize = 11.5.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextAction("删除", icon = Icons.Outlined.Delete, enabled = true, danger = true) { deleting = rule }
                            }
                        }
                    }
                }
            }

            item(key = "types") {
                // 先把结论说在分组标题下面，免得逐行去数「暂无」
                val participating = participates(d.whitelisted, allowMode)
                val note =
                    when {
                        !participating ->
                            if (allowMode) "此应用不在生效名单内，下面的类型开关暂时不参与运算。把上面的「加入生效名单」打开，就能按类型跳过。"
                            else "已加入白名单，下面的类型开关暂时不参与运算。把上面的「加入白名单」关掉，就能恢复按类型跳过。"
                        d.forcedOff -> "已手动暂停此应用，专属规则和全局兜底均不执行。"
                        d.groups.isEmpty() && d.customRules.isEmpty() -> "此应用暂无可用规则，可点右上角「+」自己添加。"
                        d.groups.isEmpty() -> "暂无专属规则，由全局开屏规则进行通用匹配。开启仅表示允许匹配，不代表已检测出广告。"
                        else -> "点类型行可在正下方展开该类型的规则组；开关只影响这个应用。"
                    }
                GroupCard("跳过类型", note) {
                    d.globalGroups.forEachIndexed { index, g ->
                        if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                        GroupRow(g, usable = participating, showCategory = false, repo = repo, scope = scope, pkg = pkg) { err ->
                            error = err
                            onChanged()
                        }
                    }
                    val byType = d.groups.groupBy { it.categoryName ?: "其他" }
                    byType.entries.forEach { (type, list) ->
                        LSHorizontalDivider(ModuleSpace.rowH)
                        TypeRow(
                            type = type,
                            groups = list,
                            custom = emptyList(),
                            expanded = expandedType == type,
                            usable = participating,
                            onTap = { expandedType = if (expandedType == type) null else type },
                            repo = repo,
                            scope = scope,
                            pkg = pkg,
                        ) { err ->
                            error = err
                            onChanged()
                        }
                    }
                    if (d.customRules.isNotEmpty()) {
                        LSHorizontalDivider(ModuleSpace.rowH)
                        TypeRow(
                            type = "自定义",
                            groups = emptyList(),
                            custom = d.customRules,
                            expanded = expandedType == "自定义",
                            usable = participating,
                            onTap = { expandedType = if (expandedType == "自定义") null else "自定义" },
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

            error?.let { msg ->
                item(key = "error") { Text(msg, Modifier.padding(horizontal = 4.dp), fontSize = 12.sp, color = c.warn) }
            }
        }
    }

    deleting?.let { rule ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除手动规则？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text(
                    "将删除这个应用的一条手动规则：\n${rule.matches.firstOrNull() ?: rule.name}",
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
            confirmButton = { Text("删除", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) },
            dismissButton = { Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
            destructive = true,
        )
    }
}

private fun participates(whitelisted: Boolean, allowMode: Boolean): Boolean = if (allowMode) whitelisted else !whitelisted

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
    Row(Modifier.fillMaxWidth().padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 组名是「类型-描述」，拆开显示更像一条条人话
                val dash = g.name.indexOf('-')
                val head = if (dash > 0) g.name.substring(0, dash) else g.name
                val tail = if (dash > 0) g.name.substring(dash + 1) else ""
                if (showCategory || tail.isEmpty()) {
                    Text(if (tail.isEmpty()) g.name else head, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (g.effective) c.textPrimary else c.textTertiary)
                }
                if (tail.isNotEmpty()) {
                    if (showCategory) Spacer(Modifier.width(6.dp))
                    Text(tail, fontSize = if (showCategory) 13.sp else 14.sp, lineHeight = 20.sp, color = if (g.effective) c.textPrimary else c.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (g.subsId != ModuleRepository.MAIN_SUBS_ID) Text("辅助源 · ${g.subsName}", fontSize = 11.5.sp, color = c.textSecondary)
            HitHistory(g.triggerCount, g.lastTriggerTime)
            if (!g.desc.isNullOrBlank()) Text(g.desc, fontSize = 12.sp, lineHeight = 17.sp, color = c.textSecondary)
            if (!g.valid) Text("规则无法编译，已跳过", fontSize = 11.5.sp, color = c.warn)
            if (g.override != null && usable) {
                // 手动改过的组：文字操作代替小胶囊，和开关不再挤在一行
                Text(
                    "恢复默认",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.accentText,
                    modifier = Modifier.padding(top = 2.dp).bouncyClickable(role = Role.Button) {
                        scope.launch { onDone(repo.setGroup(g, pkg, "follow")) }
                    },
                )
            }
        }
        Spacer(Modifier.width(10.dp))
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
    custom: List<ModuleRepository.CustomRuleInfo>,
    expanded: Boolean,
    usable: Boolean,
    onTap: () -> Unit,
    repo: ModuleRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    pkg: String,
    onDone: (String?) -> Unit,
) {
    val c = mc
    val count = groups.sumOf { it.ruleCount } + custom.sumOf { it.rules }
    val anyOn = groups.any { it.effective } || custom.any { it.enabled }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // 展开点击只挂在左侧文字区，右侧开关独立
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onTap)
                .padding(start = ModuleSpace.rowH, top = ModuleSpace.rowV, bottom = ModuleSpace.rowV, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (type == "自定义") "✏️" else categoryIcon(type), fontSize = 20.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(type, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (usable || type == "自定义") c.textPrimary else c.textTertiary)
                Text(
                    when {
                        count > 0 && !usable -> "白名单中，不参与跳过"
                        count > 0 -> "共 $count 条规则"
                        else -> "暂无"
                    },
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = c.textSecondary,
                )
                HitHistory(groups.sumOf { it.triggerCount }, groups.maxOfOrNull { it.lastTriggerTime } ?: 0L)
            }
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = c.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp).size(20.dp),
            )
        }
        if (type == "自定义") {
            // 自定义规则逐条开关在展开区里；这一行不放总开关
            Spacer(Modifier.width(ModuleSpace.rowH))
        } else {
            Spacer(Modifier.width(8.dp))
            LSSwitch(checked = anyOn, enabled = usable && groups.isNotEmpty()) { on ->
                scope.launch { onDone(repo.setType(pkg, groups, on)) }
            }
            Spacer(Modifier.width(ModuleSpace.rowH))
        }
    }
    AnimatedVisibility(visible = expanded) {
        Column(Modifier.padding(start = 4.dp)) {
            custom.forEach { rule ->
                LSHorizontalDivider(ModuleSpace.rowH)
                Row(Modifier.fillMaxWidth().padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.desc.ifBlank { rule.name }, fontSize = 14.sp, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("自定义 · ${rule.rules} 条规则", fontSize = 11.5.sp, color = c.textSecondary)
                    }
                    Spacer(Modifier.width(10.dp))
                    LSSwitch(checked = rule.enabled, enabled = usable) { on ->
                        scope.launch {
                            onDone(repo.setCustomEnabled(rule, on))
                        }
                    }
                }
            }
            groups.forEach { g ->
                LSHorizontalDivider(ModuleSpace.rowH)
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
        fontSize = 11.5.sp,
        lineHeight = 17.sp,
        color = if (date == null) c.textTertiary else c.accentText,
    )
}

/** 原生页 → 自定义规则编辑器：新建走原生手动规则页（v2.1.75），编辑仍走既有链路。 */
private fun openRuleEditor(
    context: Context,
    scope: String,
    appId: String,
    groupKey: Int,
) {
    runCatching {
        if (groupKey < 0) {
            context.startActivity(
                Intent(context, RulesActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(RulesActivity.EXTRA_OPEN_MANUAL_RULE, appId),
            )
            return
        }
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_PAGE, "page-feat-crules")
                .putExtra(MainActivity.EXTRA_OPEN_RULE, "$scope\u0001$appId\u0001$groupKey"),
        )
    }
}

private fun fmtDate(millis: Long): String =
    if (millis <= 0L) "未知" else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))
