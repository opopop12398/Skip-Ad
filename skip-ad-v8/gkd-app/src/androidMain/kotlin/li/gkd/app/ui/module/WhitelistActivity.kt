package li.gkd.app.ui.module

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 白名单应用（原生页，v2.1.67）。
 *
 * 入口在功能页「应用」行下方（用户指令：白名单从规则模块移到功能模块）。
 * 同一份名单两种含义，由「仅名单内生效」决定：
 * 关闭时名单内的应用不扫描、不执行规则；开启时只有名单内的应用参与跳过。
 * 行内显示应用图标，点一行进入该应用的详情，「移出」把它移出名单；
 * 右上角「+」在已安装应用里搜索添加。
 *
 * v2.1.68 版式重排：名单合并成一张通栏细线分隔的卡，行尾的「移出」由小胶囊改为文字操作。
 */
class WhitelistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableModuleWindowTransition()
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        val repo = ModuleRepository(this)
        setContent {
            ModuleTheme(dark = dark) {
                ModuleBackground { WhitelistScreen(repo) }
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, WhitelistActivity::class.java)
    }
}

@Composable
private fun WhitelistScreen(repo: ModuleRepository) {
    var adding by remember { mutableStateOf(false) }
    BackHandler(enabled = adding) { adding = false }
    ModulePager(page = adding, depth = { if (it) 1 else 0 }) { isAdding ->
        if (isAdding) {
            WhitelistAddPage(repo, onBack = { adding = false })
        } else {
            WhitelistMainPage(repo, onAdd = { adding = true })
        }
    }
}

@Composable
private fun WhitelistMainPage(
    repo: ModuleRepository,
    onAdd: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val whitelist by repo.whitelist.collectAsState()
    val settings by repo.settings.collectAsState()
    val mode = settings.matchAllowMode
    var installed by remember { mutableStateOf(ModuleRepository.cache.installed.orEmpty()) }
    // 名单里的包名 → 应用名（卸载后的包名原样显示）
    val names = remember(installed) { installed.associate { it.pkg to it.label } }
    val sorted = remember(whitelist, names) { whitelist.sortedWith(compareBy(whitelistCollator) { names[it] ?: it }) }
    var removing by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (ModuleRepository.cache.installedExpired()) {
            installed = runCatching { repo.installedApps() }.getOrNull() ?: installed
        }
    }

    fun remove(pkg: String) {
        scope.launch {
            repo.setWhitelisted(pkg, false)
            // 普通模式下移出即恢复该应用的规则（与旧白名单弹窗同一行为）
            if (!mode) repo.setApp(pkg, repo.appRows(pkg), true)
        }
    }

    /* v2.1.72 白名单页重构（与规则 / 应用页同一套液态玻璃语言）：
     * 玻璃顶栏 → 模式玻璃卡 + 开关 → 分组标题 → 连续玻璃面板行（应用图标 + 名称 + 包名 +
     * 移出文字操作）→ 空态玻璃卡（图标块 + 说明 + 唯一下一步按钮）。
     * 移出前加确认弹窗（破坏性操作二次确认），确认后仍走 repo.setWhitelisted/setApp 原链路。 */
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        ModuleTopBar(
            title = "白名单应用",
            subtitle = if (mode) "仅名单内的应用参与跳过，其余全部忽略" else "名单内的应用不扫描、不执行规则",
            trailing = { RoundIconButton(Icons.Filled.Add, "添加应用到白名单") { onAdd() } },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = 14.dp, bottom = ModuleSpace.card + 8.dp),
        ) {
            item(key = "mode") {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("仅名单内生效", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "开启后只有名单里的应用参与跳过，名单外一律忽略；有广告的应用较少时更省电",
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = c.textSecondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        key(mode) { LSSwitch(checked = mode) { on -> scope.launch { repo.setMatchAllowMode(on) } } }
                    }
                    if (mode && whitelist.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        NoticeCard("名单是空的——现在所有应用都不会被跳过。点右上角「+」把有广告的应用加进来。")
                    }
                }
            }
            item(key = "section") {
                Box(Modifier.padding(top = 16.dp)) {
                    SectionHeader(if (mode) "生效名单" else "已加入白名单", "${whitelist.size} 个应用 · 点一行查看应用详情")
                }
            }
            if (sorted.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.padding(top = 8.dp)) {
                        LSCard {
                            EmptyState(
                                icon = Icons.Outlined.CheckCircle,
                                title = if (mode) "名单是空的" else "还没有应用加入白名单",
                                text = if (mode) "点下方按钮把有广告的应用加进来，它们才会被跳过。" else "添加后卫士不再扫描这些应用的界面；也可以在「应用」里逐个打开白名单。",
                                actionText = "添加应用",
                                onAction = onAdd,
                            )
                        }
                    }
                }
            } else {
                item(key = "list-top") { Spacer(Modifier.height(8.dp)) }
                itemsIndexed(sorted, key = { _, pkg -> pkg }) { index, pkg ->
                    val name = names[pkg] ?: pkg
                    Column(Modifier.fillMaxWidth()) {
                        GlassRowFrame(
                            first = index == 0,
                            last = index == sorted.lastIndex,
                            role = Role.Button,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        AppsActivity.intent(context)
                                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                            .putExtra(AppsActivity.EXTRA_APP, pkg),
                                    )
                                }
                            },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                    .padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH - 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(pkg, size = 42.dp, radius = 12.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (name != pkg) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(pkg, fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                TextAction("移出", danger = true) { removing = pkg }
                            }
                        }
                        if (index < sorted.lastIndex) GlassRowDivider()
                    }
                }
            }
        }
    }

    removing?.let { pkg ->
        val name = names[pkg] ?: pkg
        LsAlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("移出白名单？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading) },
            text = {
                Text(
                    if (mode) "「$name」移出后将不再参与跳过；可随时重新加入。"
                    else "「$name」移出后，卫士会重新扫描并处理它的开屏广告；可随时重新加入。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = c.textSecondary,
                )
            },
            onConfirm = {
                remove(pkg)
                removing = null
            },
            confirmButton = { Text("移出", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) },
            dismissButton = { Text("取消", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.choicePillText) },
            destructive = true,
        )
    }
}

/** 在已安装应用里搜索并加入白名单；已在名单里的行尾打勾，再点一下即移出。 */
@Composable
private fun WhitelistAddPage(
    repo: ModuleRepository,
    onBack: () -> Unit,
) {
    val c = mc
    val scope = rememberCoroutineScope()
    val whitelist by repo.whitelist.collectAsState()
    var installed by remember { mutableStateOf(ModuleRepository.cache.installed.orEmpty()) }
    var query by remember { mutableStateOf("") }
    val nq = remember(query) { query.trim().lowercase() }

    LaunchedEffect(Unit) {
        if (ModuleRepository.cache.installedExpired()) {
            installed = runCatching { repo.installedApps() }.getOrNull() ?: installed
        }
    }
    val rows =
        remember(installed, nq) {
            installed
                .filter { nq.isEmpty() || it.label.lowercase().contains(nq) || it.pkg.lowercase().contains(nq) }
                .sortedWith(compareBy(whitelistCollator) { it.label })
        }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("添加应用", onBack = onBack)
        Column(Modifier.padding(horizontal = ModuleSpace.page).padding(top = 14.dp)) {
            SearchField(query, { query = it })
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "点一下加入，已在名单的再点一下移出",
                    modifier = Modifier.weight(1f).padding(start = 2.dp),
                    fontSize = 12.sp,
                    color = c.textSecondary,
                )
                TinyBadge("已加入 ${whitelist.size} 个")
            }
            Spacer(Modifier.height(12.dp))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, bottom = ModuleSpace.card + 8.dp),
        ) {
            if (rows.isEmpty()) {
                item(key = "empty") {
                    GlassRowFrame(first = true, last = true) {
                        if (installed.isEmpty()) {
                            // 首次读取用与真实行同构的骨架占位
                            SkeletonRows(count = 6)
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
                    val on = app.pkg in whitelist
                    Column(Modifier.fillMaxWidth()) {
                        GlassRowFrame(
                            first = index == 0,
                            last = index == rows.lastIndex,
                            role = Role.Checkbox,
                            onClick = { scope.launch { repo.setWhitelisted(app.pkg, !on) } },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = ModuleSpace.rowH, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(app.pkg, size = 42.dp, radius = 12.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        if (on) "已在名单内 · 点一下移出" else app.pkg,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = if (on) c.accentText else c.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (on) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = "已加入，点一下移出", tint = c.accent, modifier = Modifier.size(24.dp))
                                } else {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = "点一下加入", tint = c.textTertiary, modifier = Modifier.size(24.dp))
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

/** 名单按应用名排序（与「应用」模块同一套中文排序规则）。 */
private val whitelistCollator: Comparator<String> =
    java.text.Collator.getInstance(java.util.Locale.CHINA).let { collator -> Comparator { a: String, b: String -> collator.compare(a, b) } }
