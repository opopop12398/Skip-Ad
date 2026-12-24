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
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        val repo = ModuleRepository(this)
        setContent {
            ModuleTheme(dark = dark) {
                ModuleBackground { WhitelistScreen(repo) }
            }
        }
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

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Spacer(Modifier.statusBarsPadding())
        PageHeader(
            title = "白名单应用",
            subtitle = if (mode) "仅名单内的应用参与跳过，其余全部忽略" else "名单内的应用不扫描、不执行规则",
            trailing = { RoundIconButton(Icons.Filled.Add, "添加应用到白名单") { onAdd() } },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item(key = "mode") {
                LSCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("仅名单内生效", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading)
                            Text(
                                "开启后只有名单里的应用参与跳过，名单外一律忽略；有广告的应用较少时更省电",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = c.textSecondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        key(mode) { LSSwitch(checked = mode) { on -> scope.launch { repo.setMatchAllowMode(on) } } }
                    }
                    if (mode && whitelist.isEmpty()) {
                        NoticeCard("名单是空的——现在所有应用都不会被跳过。点右上角「+」把有广告的应用加进来。")
                    }
                }
            }
            item(key = "section") {
                SectionHeader(if (mode) "生效名单" else "已加入白名单", hint = "${whitelist.size} 个应用")
            }
            if (sorted.isEmpty()) {
                item(key = "empty") {
                    LSCard {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(56.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = c.accentText, modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(if (mode) "名单是空的" else "还没有应用加入白名单", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (mode) "点右上角「+」把有广告的应用加进来，它们才会被跳过。" else "点右上角「+」添加，或在「应用」里打开某个应用的「加入白名单」。",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = c.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                            // 空状态给出唯一的下一步，而不是只让用户自己去找右上角的「+」
                            Spacer(Modifier.height(14.dp))
                            ModuleButton("添加应用", primary = true, modifier = Modifier.width(180.dp)) { onAdd() }
                        }
                    }
                }
            } else {
                item(key = "list") {
                    LSCard(padding = 0.dp) {
                        Column {
                            sorted.forEachIndexed { index, pkg ->
                                if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                                val name = names[pkg] ?: pkg
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 60.dp)
                                        .bouncyClickable(pressedScale = 0.985f) {
                                            runCatching {
                                                context.startActivity(
                                                    AppsActivity.intent(context)
                                                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                                        .putExtra(AppsActivity.EXTRA_APP, pkg),
                                                )
                                            }
                                        }
                                        .padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH - 8.dp, top = 9.dp, bottom = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AppIcon(pkg, size = 40.dp, radius = 11.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (name != pkg) {
                                            Text(pkg, fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    TextAction("移出") { remove(pkg) }
                                }
                            }
                        }
                    }
                }
            }
        }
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
        Column(Modifier.padding(horizontal = ModuleSpace.page)) {
            SearchField(query, { query = it })
            Spacer(Modifier.height(8.dp))
            Text(
                "点一下加入，已在名单的再点一下移出 · 名单内 ${whitelist.size} 个",
                modifier = Modifier.padding(start = 4.dp),
                fontSize = 12.sp,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(10.dp))
        }
        LSCard(Modifier.padding(horizontal = ModuleSpace.page).weight(1f, fill = false), padding = 0.dp) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(bottom = 4.dp)) {
                if (rows.isEmpty()) {
                    item(key = "empty") {
                        if (installed.isEmpty()) {
                            // v2.1.70 首次读取用与真实行同构的骨架占位
                            SkeletonRows(count = 6)
                        } else {
                            Text(
                                "没有找到「$query」",
                                modifier = Modifier.padding(horizontal = ModuleSpace.rowH, vertical = 28.dp),
                                fontSize = 13.sp,
                                color = c.textSecondary,
                            )
                        }
                    }
                }
                itemsIndexed(rows, key = { _, app -> app.pkg }) { index, app ->
                    if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                    val on = app.pkg in whitelist
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .bouncyClickable(role = Role.Checkbox) {
                                scope.launch { repo.setWhitelisted(app.pkg, !on) }
                            }
                            .padding(horizontal = ModuleSpace.rowH, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(app.pkg, size = 40.dp, radius = 11.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (on) "已在名单内" else app.pkg,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = if (on) c.accentText else c.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            if (on) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                            contentDescription = if (on) "已加入，点一下移出" else "点一下加入",
                            tint = if (on) c.accent else c.textTertiary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 名单按应用名排序（与「应用」模块同一套中文排序规则）。 */
private val whitelistCollator: Comparator<String> =
    java.text.Collator.getInstance(java.util.Locale.CHINA).let { collator -> Comparator { a: String, b: String -> collator.compare(a, b) } }
