package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.db.SubscriptionIds

/**
 * 规则模块（原生页）。
 *
 * v2.1.67 结构精简（用户指令）：「开屏跳过文案」「自定义名单」「应用白名单」三块
 * 从本页移除——白名单独立成 [WhitelistActivity]，入口在功能页「应用」行下方；
 * 已保存的自定义开屏关键词仍留在本地订阅里照常生效，只是不再提供编辑入口。
 *
 * v2.1.68 版式重排（用户反馈「层次堆叠、界面割裂」）：一个分组只有一张玻璃卡，
 * 卡内只放文字、实色图标底块、实色按钮、开关和通栏细线；统计数字不再套白色磁贴，
 * 辅助订阅源合并进同一张卡逐行分隔，行尾操作由小胶囊改为文字操作。数据全部来自 [ModuleRepository]。
 */
class RulesActivity : ComponentActivity() {
    /** 快照拍后回流：悬浮球采集完成 → 拉起本页并直达「快照选点」。 */
    private val openSnapshot = mutableStateOf<Long?>(null)
    /** v2.1.75：应用详情「+」新建规则 → 直达手动创建页（不再只有快照一条路）。 */
    private val openManual = mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableModuleWindowTransition()
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        consumeSnapshot(intent)
        consumeManual(intent)
        val repo = ModuleRepository(this)
        setContent {
            ModuleTheme(dark = dark) {
                ModuleBackground {
                    RulesScreen(
                        repo, openSnapshot.value, openManual.value,
                        { openSnapshot.value = null },
                        { openManual.value = null },
                    )
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeSnapshot(intent)
        consumeManual(intent)
    }

    private fun consumeSnapshot(intent: Intent?) {
        val savedAt = intent?.getLongExtra(EXTRA_OPEN_LEARNING_SNAPSHOT, 0L) ?: 0L
        if (savedAt > 0L) {
            openSnapshot.value = savedAt
            intent?.removeExtra(EXTRA_OPEN_LEARNING_SNAPSHOT)
        }
    }

    private fun consumeManual(intent: Intent?) {
        val pkg = intent?.getStringExtra(EXTRA_OPEN_MANUAL_RULE) ?: return
        if (pkg.isNotBlank()) {
            openManual.value = pkg to (intent.getStringExtra(EXTRA_OPEN_MANUAL_APP).orEmpty())
            intent.removeExtra(EXTRA_OPEN_MANUAL_RULE)
            intent.removeExtra(EXTRA_OPEN_MANUAL_APP)
        }
    }

    companion object {
        /** 打开指定快照的选点页（快照 = 拍摄时刻毫秒）。 */
        const val EXTRA_OPEN_LEARNING_SNAPSHOT = "li.gkd.app.extra.OPEN_LEARNING_SNAPSHOT"
        const val EXTRA_OPEN_MANUAL_RULE = "li.gkd.app.extra.OPEN_MANUAL_RULE"
        const val EXTRA_OPEN_MANUAL_APP = "li.gkd.app.extra.OPEN_MANUAL_APP"

        fun intent(context: Context): Intent = Intent(context, RulesActivity::class.java)
    }
}

private sealed interface RulesPage {
    data object Main : RulesPage

    /** 自定义规则（快照学习开关 + 本机快照 + 已学习规则）。 */
    data object Learning : RulesPage

    /** 快照选点（拍后自动回到这里）。 */
    data class Snapshot(val savedAt: Long) : RulesPage

    /** 手动创建自定义规则（v2.1.75 #3631/#3633）。 */
    data class Manual(val pkg: String, val appName: String) : RulesPage

    data object Sources : RulesPage
}

/** 页面深度：决定切页方向（进更深的页向左让位，返回反向）。 */
private fun RulesPage.depth(): Int =
    when (this) {
        RulesPage.Main -> 0
        is RulesPage.Snapshot -> 2
        is RulesPage.Manual -> 2
        else -> 1
    }

@Composable
private fun RulesScreen(
    repo: ModuleRepository,
    openSavedAt: Long?,
    openManual: Pair<String, String>?,
    consumeSnapshot: () -> Unit,
    consumeManual: () -> Unit,
) {
    var page by remember { mutableStateOf<RulesPage>(RulesPage.Main) }
    // 快照拍后回流：直达该快照的选点页（参考实现 open_learning_snapshot 同语义）
    LaunchedEffect(openSavedAt) {
        if (openSavedAt != null) {
            page = RulesPage.Snapshot(openSavedAt)
            consumeSnapshot()
        }
    }
    LaunchedEffect(openManual) {
        if (openManual != null) {
            page = RulesPage.Manual(openManual.first, openManual.second)
            consumeManual()
        }
    }
    // 随包内置的辅助订阅源：首次进入时加入并同步（只执行一次）；有新增时首页刷新统计
    var seededCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        val added = runCatching { repo.seedAuxSourcesOnce() }.getOrDefault(false)
        if (added) seededCount++
    }
    BackHandler(enabled = page != RulesPage.Main) {
        page = if (page is RulesPage.Snapshot || page is RulesPage.Manual) RulesPage.Learning else RulesPage.Main
    }
    ModulePager(page = page, depth = { it.depth() }) { current ->
        when (current) {
            RulesPage.Main ->
                RulesMainPage(
                    repo,
                    reloadKey = seededCount,
                    onOpenSources = { page = RulesPage.Sources },
                    onOpenRecord = { page = RulesPage.Learning },
                )
            RulesPage.Learning ->
                LearningPage(
                    repo,
                    onBack = { page = RulesPage.Main },
                    onOpenSnapshot = { page = RulesPage.Snapshot(it) },
                    onOpenManual = { pkg, name -> page = RulesPage.Manual(pkg, name) },
                )
            is RulesPage.Snapshot ->
                SnapshotLearningPage(
                    savedAt = current.savedAt,
                    onBack = { page = RulesPage.Learning },
                    onSaved = { page = RulesPage.Learning },
                )
            is RulesPage.Manual ->
                ManualRulePage(
                    pkg = current.pkg,
                    appName = current.appName,
                    onBack = { page = RulesPage.Learning },
                    onSaved = { page = RulesPage.Learning },
                )
            RulesPage.Sources -> SourcesPage(repo, onBack = { page = RulesPage.Main })
        }
    }
}

@Composable
private fun RulesMainPage(
    repo: ModuleRepository,
    reloadKey: Int,
    onOpenSources: () -> Unit,
    onOpenRecord: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    // 首帧先用进程内缓存（再次进入即时成帧），随后后台刷新
    var stats by remember { mutableStateOf(ModuleRepository.cache.stats) }
    var globalSplash by remember { mutableStateOf(ModuleRepository.cache.globalSplash) }
    var learning by remember { mutableStateOf(LEARNING_EMPTY) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(true) }
    var done by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            runCatching { repo.stats() }.getOrNull()?.let { stats = it }
            runCatching { repo.globalSplash() }.getOrNull()?.let { globalSplash = it }
            runCatching { repo.learningSummary() }.getOrNull()?.let { learning = it }
        }
    }

    fun check() {
        if (busy) return
        scope.launch {
            busy = true
            done = false
            val result = runCatching { repo.refreshAll() }.getOrElse { "更新失败：${it.message}" }
            busy = false
            message = result
            messageOk = !result.startsWith("更新失败")
            done = messageOk
            load()
        }
    }

    // 「已更新」停留片刻后回到「检查更新」
    LaunchedEffect(done) {
        if (done) {
            delay(2400)
            done = false
        }
    }

    LaunchedEffect(reloadKey) { load() }

    val main = stats?.main
    val learned = learning.first

    /* v2.1.72 规则页重构（对齐 H5 首页结构）：
     * 玻璃顶栏（品牌标识 + 标题 + 版本胶囊）→ 22dp 液态玻璃主卡（订阅摘要 + 三格战绩 +
     * 梯度主按钮 + 浅绿次按钮）→ 「防护」分组玻璃卡（图标底块 + 通栏细线 + 行尾开关/箭头）。
     * 数据来源与操作链路不变（stats / globalSplash / learning / refreshAll / setGlobalSplash）。 */
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        ModuleTopBar("规则", subtitle = "默认走规则匹配，再全局兜底")
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 14.dp, bottom = ModuleSpace.card + 8.dp),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item(key = "hero") {
                ModuleHero {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Filled.CloudDownload, label = "订阅源", size = 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("GKD 订阅源", fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                main?.let { "主订阅 id${it.id} · v${it.version}" } ?: "订阅源尚未载入",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        TinyBadge("仅供学习测试")
                    }
                    // 战绩三格（H5 .stats-card 口径：等分 + 细竖线分隔 + 24sp 粗体品牌深绿数字）
                    Row(
                        Modifier.fillMaxWidth().padding(top = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeroStat(if (stats == null) "—" else "${stats?.apps ?: 0}", "覆盖应用", Modifier.weight(1f))
                        StatDivider()
                        HeroStat(if (stats == null) "—" else "${stats?.total ?: 0}", "规则总数", Modifier.weight(1f))
                        StatDivider()
                        HeroStat(if (stats == null) "—" else "${stats?.localRules ?: 0}", "本机规则", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "主订阅及内置 ${stats?.mainRules ?: 0} 条 · 辅助订阅源去重新增 ${stats?.auxiliaryRules ?: 0} 条",
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = c.textSecondary,
                    )
                    Spacer(Modifier.height(16.dp))
                    ModuleButton(
                        text = "检查更新",
                        primary = true,
                        enabled = !busy,
                        busy = busy,
                        done = done,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = ::check,
                    )
                    Spacer(Modifier.height(8.dp))
                    ModuleButton("修改订阅源", enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = onOpenSources)
                    message?.let {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                if (messageOk) Icons.Filled.TaskAlt else Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = if (messageOk) c.accentText else c.warn,
                                modifier = Modifier.padding(top = 1.dp).size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(it, fontSize = 12.sp, lineHeight = 18.sp, color = if (messageOk) c.textSecondary else c.warn)
                        }
                    }
                }
            }
            item(key = "sec-guard") { SectionHeader("防护", "全局开屏兜底与自定义规则 · 全部来自上面的订阅源") }
            item(key = "guard") {
                // 「防护」两条合成一张玻璃卡：全局开屏广告 + 自定义规则
                LSCard(padding = 0.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = ModuleSpace.rowH, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(Icons.Filled.Shield, label = "全局开屏广告")
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("全局开屏广告", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "按文案与控件特征识别开屏广告，也支持有结构特征的无文字按钮 · 共 ${globalSplash?.ruleCount ?: 0} 条",
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                            )
                            globalSplash?.override?.let {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "已手动修改 · 恢复默认",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.accentText,
                                    modifier = Modifier.bouncyClickable(role = androidx.compose.ui.semantics.Role.Button) {
                                        scope.launch {
                                            repo.setGlobalSplash(null)
                                            load()
                                        }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        LSSwitch(checked = globalSplash?.effective ?: true, enabled = globalSplash != null) { on ->
                            scope.launch {
                                repo.setGlobalSplash(on)
                                load()
                            }
                        }
                    }
                    LSHorizontalDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .bouncyClickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpenRecord)
                            .padding(horizontal = ModuleSpace.rowH, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(Icons.Filled.PhotoCamera, label = "自定义规则")
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("自定义规则", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (learned > 0) {
                                    val snapshots = learning.second
                                    "已学习 $learned 条规则" + (if (snapshots > 0) " · $snapshots 个快照" else "") + " · 可随时编辑或删除"
                                } else {
                                    "通过快照学习创建规则，拍后自动回到快照选点"
                                },
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (learned > 0) "管理" else "去创建", color = c.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

/** 已学习规则 / 本机快照条数的空值。 */
private val LEARNING_EMPTY: Pair<Int, Int> = 0 to 0

@Composable
private fun SourcesPage(repo: ModuleRepository, onBack: () -> Unit) {
    val c = mc
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf<List<ModuleRepository.SubscriptionInfo>>(ModuleRepository.cache.subscriptions.orEmpty()) }
    var loaded by remember { mutableStateOf(ModuleRepository.cache.subscriptions != null) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(true) }
    var showEditMain by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var confirming by remember { mutableStateOf<ModuleRepository.SubscriptionInfo?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        val fresh = runCatching { repo.subscriptions() }.getOrNull()
        if (fresh != null) subs = fresh
        loaded = true
    }

    val main = subs.firstOrNull { it.id == ModuleRepository.MAIN_SUBS_ID }
    val aux = subs.filter { it.id != ModuleRepository.MAIN_SUBS_ID && it.id != SubscriptionIds.LOCAL }
    val idle = busyId == null

    /** 返回 false 表示需要用户确认功耗提示。 */
    fun toggle(
        source: ModuleRepository.SubscriptionInfo,
        on: Boolean,
    ) {
        scope.launch {
            busyId = source.id
            val result = repo.setSourceEnabled(source.id, on)
            when (result) {
                false -> confirming = source
                null -> status = status + (source.id to "操作失败，请稍后重试")
                else -> status = status - source.id
            }
            busyId = null
            refreshKey++
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("修改订阅源", onBack = onBack, trailing = {
            RoundIconButton(Icons.Filled.Add, "添加订阅源") { adding = true }
        })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 4.dp, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item(key = "intro") {
                SubpageIntro("主订阅提供开屏广告等基础规则，辅助订阅补充更多应用。回到规则页点「检查更新」会同步全部已启用的订阅。")
            }
            item(key = "sec-main") { SectionHeader("主订阅源", hint = "不可删除") }
            item(key = "main") {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Filled.CloudDownload, label = "主订阅源")
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(main?.name ?: "GKD 订阅源", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                main?.let { "id ${it.id} · v${it.version} · ${it.apps} 个应用 · ${it.rules} 条规则" } ?: "订阅源尚未载入",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        TinyBadge("内置")
                    }
                    Spacer(Modifier.height(10.dp))
                    UrlText(main?.url)
                    Spacer(Modifier.height(14.dp))
                    ModuleButton("修改地址", enabled = idle && main != null, modifier = Modifier.fillMaxWidth()) { showEditMain = true }
                    message?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, fontSize = 12.sp, lineHeight = 17.sp, color = if (messageOk) c.textSecondary else c.warn)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "备用链接由卫士内置（${repo.mainSourceMirrors().size} 条），主链接失败时自动轮换，无需填写。",
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = c.textTertiary,
                    )
                }
            }
            item(key = "sec-aux") {
                SectionHeader(
                    "辅助订阅源",
                    hint = if (loaded) "${aux.size} 个 · 可修改或删除" else "正在读取…",
                )
            }
            if (loaded && aux.isEmpty()) {
                item(key = "aux-empty") {
                    LSCard { Text("暂无辅助订阅源。点右上角「+」可添加。", fontSize = 13.sp, color = c.textSecondary) }
                }
            } else {
                // 所有辅助订阅源合并进一张卡，逐行用通栏细线分隔
                item(key = "aux-list") {
                    LSCard(padding = 0.dp) {
                        Column {
                            aux.forEachIndexed { index, source ->
                                if (index > 0) LSHorizontalDivider()
                                SourceRow(
                                    source = source,
                                    syncing = busyId == source.id,
                                    idle = idle,
                                    note = status[source.id],
                                    resetKey = refreshKey,
                                    onToggle = { on -> toggle(source, on) },
                                    onSync = {
                                        scope.launch {
                                            busyId = source.id
                                            val r = runCatching { repo.sync(source.id) }.getOrElse { "更新失败：${it.message}" }
                                            status = status + (source.id to r)
                                            busyId = null
                                            refreshKey++
                                        }
                                    },
                                    onEdit = { editing = source },
                                    onDelete = { deleting = source },
                                )
                            }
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
            note = "保存后回到规则页检查更新。备用链接由卫士内置（${repo.mainSourceMirrors().size} 条），无需填写。",
            onDismiss = { showEditMain = false },
        ) { url ->
            scope.launch {
                busyId = main.id
                val r = runCatching { repo.editSource(main.id, url) }.getOrElse { "保存失败：${it.message}" }
                message = r
                messageOk = !r.startsWith("保存失败")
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
                val r = runCatching { repo.editSource(source.id, url) }.getOrElse { "保存失败：${it.message}" }
                status = status + (source.id to r)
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
                val r = runCatching { repo.addSource(url) }.getOrElse { "添加失败：${it.message}" }
                message = r
                messageOk = !r.startsWith("添加失败")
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
                    val r = runCatching { repo.deleteSource(source.id) }.getOrElse { "删除失败：${it.message}" }
                    message = r
                    messageOk = !r.startsWith("删除失败")
                    deleting = null
                    refreshKey++
                }
            },
            confirmButton = { Text("删除", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) },
            dismissButton = { Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
            destructive = true,
        )
    }
    confirming?.let { source ->
        LsAlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("启用更多订阅源？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text(
                    "已有其他订阅源在运行，同时启用多个订阅源会增加功耗。确定启用「${source.name}」吗？",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = c.textSecondary,
                )
            },
            onConfirm = {
                scope.launch {
                    busyId = source.id
                    if (repo.setSourceEnabled(source.id, true, confirmed = true) == null) {
                        status = status + (source.id to "操作失败，请稍后重试")
                    } else {
                        status = status - source.id
                    }
                    busyId = null
                    confirming = null
                    refreshKey++
                }
            },
            confirmButton = { Text("确定启用", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) },
            dismissButton = { Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
            onDismissClick = {
                // 取消后把开关拨回「已停用」
                confirming = null
                refreshKey++
            },
        )
    }
}

/**
 * 单个辅助订阅源（合并卡里的一行）：首字底块 + 名称 / 版本 → 开关，
 * 下面是地址与来源说明，最后一行三个文字操作（同步 / 修改 / 删除）。
 */
@Composable
private fun SourceRow(
    source: ModuleRepository.SubscriptionInfo,
    syncing: Boolean,
    idle: Boolean,
    note: String?,
    resetKey: Any,
    onToggle: (Boolean) -> Unit,
    onSync: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = mc
    val credit = listOf(source.attribution, source.license.ifBlank { if (source.builtin) "许可待核实" else "" })
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    // 文字列从图标底块右侧起（底块 38 + 间距 12）
    val textStart = 50.dp
    Column(Modifier.fillMaxWidth().padding(horizontal = ModuleSpace.rowH, vertical = ModuleSpace.rowV)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LetterTile(source.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        source.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (source.enabled) c.textHeading else c.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    // 停用状态直接标在名称旁，不再另起一行「已停用：……」
                    when {
                        !source.enabled -> TinyBadge("已停用", color = c.choicePillBg, textColor = c.textSecondary)
                        source.builtin -> TinyBadge("内置")
                        else -> TinyBadge("自定义")
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    if (source.loaded) "v${source.version} · ${source.apps} 个应用 · ${source.rules} 条规则" else "尚未载入",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = c.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            // 开关先动本地状态再落库；取消 / 失败后按仓库里的真实值重建，避免停在错误一侧
            key(resetKey, source.enabled) { LSSwitch(checked = source.enabled, enabled = idle) { on -> onToggle(on) } }
        }
        Spacer(Modifier.height(8.dp))
        UrlText(source.url, Modifier.padding(start = textStart))
        if (credit.isNotEmpty()) {
            Spacer(Modifier.height(1.dp))
            Text(credit, fontSize = 11.sp, lineHeight = 16.sp, color = c.textTertiary, modifier = Modifier.padding(start = textStart))
        }
        note?.let {
            Spacer(Modifier.height(1.dp))
            Text(
                it,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = c.accentText,
                modifier = Modifier.padding(start = textStart),
            )
        }
        Spacer(Modifier.height(2.dp))
        // 文字操作自带 8dp 左右内边距，起点与上方文字列对齐
        Row(Modifier.padding(start = textStart - 8.dp)) {
            TextAction(if (syncing) "同步中…" else "同步", icon = Icons.Filled.Sync, accent = true, enabled = idle && source.enabled && !syncing) { onSync() }
            TextAction("修改", icon = Icons.Filled.Edit, enabled = idle) { onEdit() }
            TextAction("删除", icon = Icons.Filled.Delete, enabled = idle && source.removable, danger = true) { onDelete() }
        }
    }
}

/** 订阅地址：单行、域名在前，过长时末尾省略（不再用等宽字体整段铺开）。 */
@Composable
private fun UrlText(url: String?, modifier: Modifier = Modifier) {
    Text(
        url?.takeIf { it.isNotBlank() } ?: "订阅源尚未载入",
        modifier = modifier,
        fontSize = 11.5.sp,
        lineHeight = 17.sp,
        color = mc.textTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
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
                    textStyle = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(14.dp),
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = c.accent,
                            unfocusedBorderColor = c.accent.copy(alpha = 0.35f),
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            cursorColor = c.accent,
                        ),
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
        confirmButton = { Text("保存", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) },
        dismissButton = { Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
    )
}
