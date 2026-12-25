package li.gkd.app.ui.module

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import li.gkd.app.learning.GkdRuleDocument
import li.gkd.app.learning.LearnedRule
import li.gkd.app.learning.LearnedRuleFactory
import li.gkd.app.learning.LearningModule
import li.gkd.app.learning.LearningRuleStore
import li.gkd.app.learning.LearningSnapshot
import li.gkd.app.learning.LearningSnapshotStore
import li.gkd.app.learning.SkipType
import li.gkd.app.learning.SnapshotLearning
import li.gkd.app.learning.int
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val CONFIRMED_RULE_MESSAGE = "规则已生效，现在去试试效果吧！"

internal enum class LearningStatus(val label: String) { SAVED("已保存"), ACTIVE("已生效") }

internal fun LearningSnapshotStore.Entry.status(rules: List<LearnedRule>, enabled: (LearnedRule) -> Boolean): LearningStatus {
    val base = "learned:$appId:snapshot:$savedAt"
    val active = rules.any { rule ->
        val linked = rule.id == base || rule.id == "$base:underlay" ||
            (rule.id.startsWith("$base:window:") && rule.id.substringAfter(":window:").toIntOrNull() != null)
        linked && rule.pkg == appId && enabled(rule)
    }
    return if (active) LearningStatus.ACTIVE else LearningStatus.SAVED
}

internal fun LearningSnapshotStore.Entry.detail() = "$nodeCount 个节点" + if (complete) "" else "（不完整）" +
    (imageReason?.let { " · $it" } ?: "")

@Composable
private fun SnapshotRow(
    pkg: String, name: String, status: LearningStatus, detail: String, time: Long,
    enabled: Boolean, blocked: Boolean,
    onEdit: () -> Unit, onDelete: () -> Unit, issue: String? = null,
) {
    val c = mc
    val stamp = remember(time) { SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(time)) }
    Row(
        Modifier.fillMaxWidth().padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH - 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg, size = 40.dp, radius = 11.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name.ifBlank { pkg },
                    modifier = Modifier.weight(1f, fill = false),
                    color = c.textHeading, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(6.dp))
                if (status == LearningStatus.ACTIVE) TinyBadge(status.label)
                else TinyBadge(status.label, color = c.choicePillBg, textColor = c.textSecondary)
            }
            Text("$detail · $stamp", color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            val note = if (blocked) "该应用已加入白名单，仅可删除" else issue
            if (note != null) Text(note, color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        // 文字操作代替圆形图标钮：动作含义一眼可读
        if (!blocked && enabled) TextAction("编辑", accent = true, onClick = onEdit)
        TextAction("删除", enabled = enabled, danger = true, onClick = onDelete)
    }
}

// 与滚动位置一起保留，不持有快照截图、节点树或 Activity。
internal class SnapshotListState {
    private var loaded by mutableStateOf<Pair<Long, List<LearningSnapshotStore.Entry>>?>(null)
    val labels = mutableStateMapOf<String, String>()

    fun entries(revision: Long) = loaded?.takeIf { it.first == revision }?.second

    suspend fun refresh(revision: Long, read: suspend () -> List<LearningSnapshotStore.Entry>) {
        if (entries(revision) != null) return
        val rows = read()
        if (LearningSnapshotStore.revision.value == revision) {
            loaded = revision to rows
            labels.keys.retainAll(rows.mapTo(mutableSetOf()) { it.appId })
        }
    }
}

/** 本机快照（「本机快照」分组卡里的一行行，抓取后的快照显示在这里，可分别打开和删除）。 */
private fun LazyListScope.savedLearning(
    idle: Boolean,
    rows: List<LearningSnapshotStore.Entry>?,
    ready: Boolean,
    blocked: (String) -> Boolean,
    learned: List<LearnedRule>,
    enabled: (LearnedRule) -> Boolean,
    labels: Map<String, String>,
    revision: Long,
    list: SnapshotListState,
    onOpen: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    labelOf: suspend (String) -> Unit,
) {
    val frames = rows.orEmpty()
    item(key = "snapshot:group") {
        GroupCard("本机快照", if (ready) "${frames.size} 个" else "正在读取…") {
            if (frames.isEmpty()) {
                Text(
                    if (ready) "抓取后的快照会显示在这里，可分别打开和删除。" else "正在读取本机快照…",
                    modifier = Modifier.padding(horizontal = ModuleSpace.rowH, vertical = ModuleSpace.rowV),
                    color = mc.textSecondary, fontSize = 12.sp,
                )
            }
            frames.forEachIndexed { index, saved ->
                if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                // 同一应用可以有多份快照：按拍摄时刻区分，读取应用名的副作用各归各的
                key(saved.savedAt) {
                    val label = labels[saved.appId]
                    if (label == null && ready) LaunchedEffect(saved.appId, revision) { labelOf(saved.appId) }
                    SnapshotRow(
                        pkg = saved.appId, name = label ?: saved.appId,
                        status = saved.status(learned.filter { it.pkg == saved.appId }, enabled),
                        detail = saved.detail(), time = saved.savedAt,
                        enabled = idle && ready, blocked = blocked(saved.appId),
                        onEdit = { onOpen(saved.savedAt) },
                        onDelete = { onDelete(saved.savedAt) },
                    )
                }
            }
        }
    }
}

/** 「自定义规则」页：快照学习开关 + 本机快照 + 已学习规则（与参考实现同结构）。 */
@Composable
internal fun LearningPage(
    repo: ModuleRepository,
    onBack: () -> Unit,
    onOpenSnapshot: (Long) -> Unit,
    onOpenManual: (String, String) -> Unit,
) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf(false) }
    var pickerApps by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var pickerSearch by remember { mutableStateOf("") }
    LaunchedEffect(picker) {
        if (picker && pickerApps.isEmpty()) {
            pickerApps = runCatching {
                val pm = context.packageManager
                pm.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
                ).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .distinctBy { it.first }
                    .filter { it.first != context.packageName }
                    .sortedBy { it.second }
            }.getOrDefault(emptyList())
        }
    }
    val active by LearningModule.active.collectAsState()
    val revision by LearningSnapshotStore.revision.collectAsState()
    val rulesRevision by LearningRuleStore.revision.collectAsState()
    val notice by LearningSnapshotStore.notice.collectAsState()
    val whitelist by repo.whitelist.collectAsState()
    val list = remember { SnapshotListState() }
    var rows by remember { mutableStateOf(list.entries(revision)) }
    var error by remember(revision) { mutableStateOf("") }
    var deleting by remember(revision) { mutableStateOf<Long?>(null) }
    var deletingRule by remember { mutableStateOf<LearnedRule?>(null) }
    var editingRule by remember { mutableStateOf<LearnedRule?>(null) }
    var learned by remember { mutableStateOf<List<LearnedRule>>(emptyList()) }
    var showTutorial by rememberSaveable { mutableStateOf(false) }
    var gateMessage by remember { mutableStateOf<String?>(null) }
    val blocked: (String) -> Boolean = remember(whitelist) { { it in whitelist } }
    var enabledIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(revision, rulesRevision) {
        learned = withContext(Dispatchers.IO) { LearningRuleStore.loadRules() }
        enabledIds = withContext(Dispatchers.IO) { learned.filter { LearningRuleStore.isEnabled(it) }.map { "${it.pkg}:${it.id}" }.toSet() }
    }
    val enabledRule: (LearnedRule) -> Boolean = remember(enabledIds) { { "${it.pkg}:${it.id}" in enabledIds } }
    LaunchedEffect(revision) {
        try {
            list.refresh(revision) { withContext(Dispatchers.IO) { LearningSnapshotStore(context.noBackupFilesDir).list() } }
            rows = list.entries(revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            rows = null
            error = "快照无法读取，请重新采集"
        }
    }
    val ready = list.entries(revision) != null

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("自定义规则", onBack = onBack, trailing = {
            RoundIconButton(Icons.Outlined.Info, "自定义规则教程") { showTutorial = true }
        })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item(key = "intro") { SubpageIntro("通过快照选择控件创建规则；确认后立即生效。开启后在目标页面或弹窗上点「快照」，卫士会自动回到这里让你选点。快照无法确认页面归属时，可用下方「手动创建规则」。") }
            item(key = "toggle") {
                LSCard {
                    SettingRow(title = "快照学习", subtitle = if (active) "已开启 · 关闭开关可停止" else "在目标应用复现窗口后点击快照保存",
                        trailing = {
                            key(active) {
                                LSSwitch(checked = active) { on ->
                                    if (!on) {
                                        LearningModule.stop("已退出快照学习")
                                        LearningModule.forceClear()
                                    } else {
                                        LearningModule.gate()?.let { gate ->
                                            if (gate == LearningModule.ACCESSIBILITY_OFF_MESSAGE) gateMessage = gate
                                            else android.widget.Toast.makeText(context, gate, android.widget.Toast.LENGTH_LONG).show()
                                            return@LSSwitch
                                        }
                                        LearningModule.start()?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
                                    }
                                }
                            }
                        })
                }
            }
            item(key = "manual-create") {
                LSCard {
                    SettingRow(
                        title = "手动创建规则",
                        subtitle = "快照提示无法确认页面归属时：直接写 GKD 选择器，或用强制坐标（高级）",
                        trailing = { Text("新建", color = c.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold) },
                        onClick = { picker = true },
                    )
                }
            }
            if (notice.isNotBlank()) item(key = "snapshot:notice") { Text(notice, color = c.accentText, fontSize = 12.sp) }
            if (error.isNotBlank()) item(key = "snapshot:error") { Text(error, color = c.textPrimary, fontSize = 13.sp) }
            savedLearning(
                idle = deleting == null && deletingRule == null && editingRule == null,
                rows = rows, ready = ready, blocked = blocked, learned = learned, enabled = enabledRule,
                labels = list.labels, revision = revision, list = list,
                onOpen = onOpenSnapshot,
                onDelete = { deleting = it },
                labelOf = { pkg ->
                    list.labels[pkg] = withContext(Dispatchers.IO) {
                        runCatching {
                            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
                        }.getOrDefault(pkg).ifBlank { pkg }
                    }
                },
            )
            if (learned.isNotEmpty()) item(key = "rules:group") {
                GroupCard("已学习的规则", "${learned.size} 条") {
                    learned.forEachIndexed { index, rule ->
                        if (index > 0) LSHorizontalDivider(ModuleSpace.rowH)
                        key(rule.pkg, rule.id) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = ModuleSpace.rowH, end = ModuleSpace.rowH - 8.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(rule.pkg, size = 40.dp, radius = 11.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        customRuleTitle(rule.note.ifBlank { rule.groupName.ifBlank { "自定义规则" } }),
                                        color = c.textHeading, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${rule.appName.ifBlank { rule.pkg }} · " + (rule.creationTime?.let { "创建于 ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(it))}" } ?: "创建时间未知"),
                                        color = c.textTertiary, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                TextAction("编辑", accent = true) { editingRule = rule }
                                TextAction("删除", danger = true) { deletingRule = rule }
                            }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { target ->
        LsAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除本机快照？", color = c.textPrimary) },
            text = { Text("删除后无法恢复，已确认的自定义规则不受影响。", color = c.textSecondary) },
            confirmButton = { Text("删除", color = Color.White, fontWeight = FontWeight.Bold) },
            destructive = true,
            onConfirm = {
                deleting = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { LearningSnapshotStore(context.noBackupFilesDir).delete(target) } }
                        .onFailure { error = "快照删除失败，请重试" }
                }
            },
        )
    }

    val original = editingRule ?: deletingRule
    if (original != null) {
        val deletingMode = deletingRule != null
        val initial = remember(original) { original.nativeRuleJson?.let { GkdRuleDocument.customEdit(original) }?.let { it.copy(note = customRuleTitle(it.note)) } }
        var edit by remember(original) { mutableStateOf(initial) }
        var saving by remember(original) { mutableStateOf(false) }
        var issue by remember(original) { mutableStateOf<String?>(null) }
        fun close() { if (!saving) { editingRule = null; deletingRule = null } }
        LaunchedEffect(original) { issue = null }
        LsAlertDialog(
            onDismissRequest = ::close,
            onDismissClick = ::close,
            title = { Text(if (deletingMode) "删除规则" else "编辑规则", color = c.textHeading) },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (deletingMode) Text("确定删除「${customRuleTitle(original.note.ifBlank { original.groupName })}」？该规则的所有备选目标将一并删除。", color = c.textSecondary)
                    else if (edit == null) Text("本机规则尚未载入完整，请返回后重新打开。", color = c.textSecondary)
                    else CustomRuleFields(original, checkNotNull(edit), !saving) { edit = it }
                    issue?.let { Text(it, color = Color(0xFFD9534F), fontSize = 13.sp) }
                }
            },
            confirmButton = { Text(if (saving) "处理中…" else if (deletingMode) "删除" else "保存", color = Color.White, fontWeight = FontWeight.Bold) },
            destructive = deletingMode,
            onConfirm = {
                if (saving || (initial == null && !deletingMode)) return@LsAlertDialog
                saving = true
                val requested = if (deletingMode) null else edit
                scope.launch {
                    try {
                        LearningRuleStore.changeCustom(original, requested)
                        editingRule = null
                        deletingRule = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        issue = e.message ?: "操作失败，请检查规则"
                    } finally {
                        saving = false
                    }
                }
            },
        )
    }

    if (showTutorial) {
        val close = { showTutorial = false }
        LsAlertDialog(
            onDismissRequest = close,
            title = { Text("自定义规则教程", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "打开目标应用的页面，使用快照选择控件，即可创建自定义规则。说明如下：\n\n" +
                        "开启快照学习，在目标页面或弹窗上点「快照」。若同时取得弹窗和底页，可切换查看。先选操作目标，再核对同一层的页面标识，确认无误后保存规则。\n\n" +
                        "小技巧：在下拉通知栏中可以启用快照的磁贴图标，遇到需要自定义规则的场景时可快速抓取。",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    fontSize = 13.sp, lineHeight = 19.sp, color = c.textSecondary,
                )
            },
            confirmButton = { Text("我知道了", color = Color.White, fontWeight = FontWeight.Bold) },
            onConfirm = close,
        )
    }

    if (picker) {
        LsAlertDialog(
            onDismissRequest = { picker = false },
            onDismissClick = { picker = false },
            title = { Text("选择目标应用", color = c.textHeading, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.heightIn(max = 480.dp)) {
                    OutlinedTextField(
                        pickerSearch,
                        { pickerSearch = it },
                        label = { Text("搜索应用") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = c.accent,
                            unfocusedBorderColor = c.accent.copy(alpha = .35f),
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            cursorColor = c.accent,
                        ),
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(
                            pickerApps.filter {
                                it.second.contains(pickerSearch, true) || it.first.contains(pickerSearch, true)
                            },
                            key = { it.first },
                        ) { (pkg, label) ->
                            SettingRow(
                                title = label,
                                subtitle = pkg,
                                onClick = { picker = false; onOpenManual(pkg, label) },
                            )
                        }
                    }
                }
            },
            confirmButton = { Text("关闭", color = Color.White, fontWeight = FontWeight.Bold) },
            onConfirm = { picker = false },
        )
    }

    gateMessage?.let { message ->
        LsAlertDialog(
            onDismissRequest = { gateMessage = null },
            title = { Text("无障碍服务未开启") },
            text = { Text(message) },
            confirmButton = { Text("去开启", color = Color.White, fontWeight = FontWeight.Bold) },
            onConfirm = {
                gateMessage = null
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            dismissButton = { Text("取消") },
            onDismissClick = { gateMessage = null },
        )
    }
}

private sealed interface SnapshotView {
    data object Loading : SnapshotView
    data class Picture(val saved: LearningSnapshot) : SnapshotView
}

/** 快照选点页：读取本机快照 → 在保存的画面上点选目标 → 核对生成的规则 → 确认保存。 */
@Composable
internal fun SnapshotLearningPage(savedAt: Long, onBack: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val archive = remember { LearningSnapshotStore(context.noBackupFilesDir) }
    var frame by remember(savedAt) { mutableStateOf<LearningSnapshot?>(null) }
    var error by remember(savedAt) { mutableStateOf<String?>(null) }
    val whitelist by repoWhitelist()
    LaunchedEffect(savedAt) {
        runCatching {
            withContext(Dispatchers.IO) {
                checkNotNull(archive.load(savedAt)) { "快照已删除，请重新采集" }.also {
                    check(it.savedAt == savedAt) { "快照已替换，请重新打开" }
                    check(it.tree.appId !in whitelist) { "该应用已加入白名单" }
                }
            }
        }.onSuccess { frame = it }.onFailure { error = it.message ?: "快照无法读取" }
    }
    val view: SnapshotView = frame?.let(SnapshotView::Picture) ?: SnapshotView.Loading
    AnimatedContent(
        targetState = view,
        modifier = Modifier.fillMaxSize(),
        label = "snapshotEditor",
    ) { content ->
        when (content) {
            SnapshotView.Loading -> {
                BackHandler { onBack() }
                Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                    SubpageBar("快照选点", onBack = onBack)
                    Column(Modifier.padding(horizontal = ModuleSpace.page)) {
                        SubpageIntro(error ?: "正在读取本机快照…")
                    }
                }
            }
            is SnapshotView.Picture -> {
                val saved = content.saved
                var windowIndex by remember(savedAt) { mutableStateOf(0) }
                val labels = remember(saved) { saved.windowLabels() }
                val layer = remember(saved, windowIndex) { saved.windowLayer(windowIndex) }
                key(savedAt, windowIndex) {
                    SnapshotEditor(layer, windowIndex > 0,
                        labels.mapIndexed { index, label ->
                            label to (index == 0 || saved.windows.isEmpty() ||
                                saved.windows.filter { it.windowId != saved.selectedWindow }[index - 1].tree != null)
                        },
                        windowIndex, { windowIndex = it },
                        onClose = onBack, onSave = { id, candidate, edited ->
                            val persisted = withContext(Dispatchers.IO) {
                                check(archive.load(saved.savedAt) == saved) { "快照已变化，请重新打开" }
                                require(edited.pkg !in whitelist) { "白名单应用不能学习" }
                                layer.verify(id, edited)
                                LearningRuleStore.upsert(edited)
                            }
                            val activeEnabled = withContext(Dispatchers.IO) {
                                val active = LearningRuleStore.loadRules().firstOrNull {
                                    it.pkg == persisted.pkg && it.id == persisted.id
                                }
                                active != null && LearningRuleStore.isEnabled(active)
                            }
                            android.widget.Toast.makeText(
                                context,
                                if (activeEnabled) CONFIRMED_RULE_MESSAGE
                                else "已保存；原有关闭状态保持，可在对应分类中开启",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                            onSaved()
                        })
                }
            }
        }
    }
}

@Composable
private fun repoWhitelist(): androidx.compose.runtime.State<Set<String>> =
    li.gkd.app.settings.SettingsRepository.blockMatchAppList.collectAsState()

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SnapshotEditor(frame: LearningSnapshot, background: Boolean,
    windowLabels: List<Pair<String, Boolean>>, windowIndex: Int, switchLayer: (Int) -> Unit, onClose: () -> Unit,
    onSave: suspend (Int, li.gkd.app.learning.LearnCandidate, LearnedRule) -> Unit) {
    val context = LocalContext.current
    val c = mc
    val scope = rememberCoroutineScope()
    var selection by remember(frame) { mutableStateOf<Pair<Int, li.gkd.app.learning.LearnCandidate>?>(null) }
    var selecting by remember(frame) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember(frame) {
        mutableStateOf(
            if (frame.tree.activityId == null)
                "系统未提供页面名，可查看保存的画面和控件，暂不能生成规则。请从应用内重新打开该页面再拍。"
            else "在静态副本中点选操作目标，不会点击原应用",
        )
    }
    var screenshot by remember(frame) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(frame) {
        var decoded: Bitmap? = null
        try {
            withContext(Dispatchers.IO) {
                // 解码后与控件坐标核对尺寸（WebP 的像素尺寸在这里确认）。
                decoded = runCatching {
                    frame.screenshotBytes()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                        ?.takeIf { it.width == frame.width && it.height == frame.height }
                }.getOrNull()
            }
            screenshot = decoded
            decoded = null
            if (frame.hasPicture && screenshot == null) message = "已保存图片无法显示（解码失败或与控件尺寸不一致），可继续使用静态控件布局"
        } finally {
            decoded?.recycle()
        }
    }
    DisposableEffect(screenshot) {
        val owned = screenshot
        onDispose { owned?.recycle() }
    }
    val picked = selection
    // 选中区域后把「规则实际点击落点」画成准星：缩放后再次点选即可像素级微调。
    val clickMark = remember(picked, frame) { picked?.let { frame.clickPoint(it.first, it.second) } }
    val generated = remember(picked) {
        runCatching {
            val source = LearnedRuleFactory.fromSnapshot(checkNotNull(picked).second, frame.savedAt, background, frame.selectedWindow)
            GkdRuleDocument.load(GkdRuleDocument.fromModels(listOf(source))).models.single()
        }
    }
    val original = generated.getOrNull()
    var edit by remember(original) { mutableStateOf(original?.let { GkdRuleDocument.customEdit(it) }) }
    var validation by remember(frame, picked, original, edit) { mutableStateOf<Result<Unit>?>(null) }
    LaunchedEffect(frame, picked, original, edit) {
        val target = picked
        val rule = original
        val fields = edit
        if (target != null && rule != null && fields != null) validation = withContext(Dispatchers.Default) {
            runCatching {
                val changed = GkdRuleDocument.load(GkdRuleDocument.changeCustom(
                    GkdRuleDocument.fromModels(listOf(rule)), rule, fields)).models.single()
                frame.verify(target.first, changed)
            }
        }
    }
    BackHandler { if (!saving) onClose() }
    val scroll = rememberLazyListState()
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = scroll,
            contentPadding = PaddingValues(top = 0.dp, bottom = ModuleSpace.card),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.card),
        ) {
            item {
                Column {
                    SubpageBar("快照选点", onBack = { if (!saving) onClose() })
                    LSCard(Modifier.fillMaxWidth(.92f).padding(horizontal = ModuleSpace.page), padding = 0.dp) {
                        Column(Modifier.padding(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.page)) {
                            if (windowLabels.size > 1) {
                                Text("已列出 ${windowLabels.size} 个窗口 · 当前第 ${windowIndex + 1} 个",
                                    color = c.textSecondary, fontSize = 12.sp)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(ModuleSpace.item)) {
                                    windowLabels.forEachIndexed { index, (label, readable) ->
                                        if (readable && !saving && !selecting)
                                            OutlinePill(if (index == windowIndex) "当前 · $label" else label, small = true) { switchLayer(index) }
                                        else Text(label, color = c.textTertiary, fontSize = 12.sp)
                                    }
                                }
                                Text("各窗口独立选点；画面仅为前台合成图，遮挡层以控件布局查看。",
                                    color = c.textSecondary, fontSize = 12.sp)
                                Spacer(Modifier.height(ModuleSpace.groupAfter))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (screenshot == null) "静态控件布局" else "已保存画面",
                                    modifier = Modifier.weight(1f), color = c.textSecondary, fontSize = 12.sp)
                                Text("${frame.tree.nodes.size} 个节点", color = c.textTertiary, fontSize = 11.sp)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("保存的快照可以点击对应按钮，确认下面智能生成的规则内容、自定义延时、执行动作等操作是否正确。",
                                color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                            if (!frame.hasPicture) {
                                Spacer(Modifier.height(ModuleSpace.item))
                                // 没有图片时把原因常驻显示（不再只是一闪而过的提示），并提供可回传的诊断信息。
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(ModuleSpace.item)) {
                                    Text("未保存图片：${frame.imageReason ?: "此快照未记录原因，重新拍一次即可看到"}",
                                        modifier = Modifier.weight(1f), color = c.accentText, fontSize = 12.sp, lineHeight = 17.sp)
                                    OutlinePill("复制诊断", small = true) { copyDiagnostic(context, LearningSnapshotStore.diagnostic(frame)) }
                                }
                            }
                        }
                        Spacer(Modifier.height(ModuleSpace.groupAfter))
                        // 由宽度决定高度，整张图随列表滚动；绘制和点击共享同一个画布坐标系。
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ControlsCanvas(frame, picked?.first, screenshot, clickMark) { x, y ->
                                if (frame.tree.activityId != null && !saving && !selecting) {
                                    val previous = if (anchor) selection else null
                                    if (previous == null) selection = null
                                    selecting = true
                                    message = if (previous == null) "正在核对快照中的目标…" else "正在核对标识和目标…"
                                    scope.launch {
                                        try {
                                            val next = withContext(Dispatchers.Default) {
                                                if (previous == null) frame.select(x, y, System.currentTimeMillis())
                                                else previous.first to frame.withAnchor(previous.first, previous.second, x, y)
                                            }
                                            selection = next
                                            anchor = false
                                            val item = next.second
                                            val node = frame.tree.nodes.first { it.id == next.first }
                                            val guard = item.region?.evidence ?: item.conditions.firstOrNull()
                                            // 开屏区域规则以屏幕根节点 + 百分比落点定位：不要求素材文案，
                                            // 不能再提示「须补选标识」误导用户（保存按钮此时已可用）。
                                            val rootAnchoredSplash = item.region?.selector == SnapshotLearning.SCREEN_ROOT_SELECTOR &&
                                                item.skipType == SkipType.SPLASH.key
                                            message = when {
                                                guard.isNullOrEmpty() && item.region == null -> runCatching { frame.verify(next.first, item) }
                                                    .fold({ "已限定应用、页面和唯一目标；可补选标识进一步限定" },
                                                        { it.message ?: "请补选独立标识" })
                                                guard.isNullOrEmpty() && rootAnchoredSplash ->
                                                    "已按屏幕坐标定点击落点（不绑定素材文案，换开屏创意也会触发）；如需更严格可补选独有标识"
                                                guard.isNullOrEmpty() -> "区域选点须点「补选标识」，再选独有标题"
                                                previous != null -> "已添加页面标识 · ${guard.take(42)}"
                                                rootAnchoredSplash -> "已按屏幕坐标定点击落点 · 页面标识：${guard.take(42)}"
                                                item.region != null -> "已按区域定位 · ${li.gkd.app.learning.directMarkLabel(node)}"
                                                else -> "已选 · ${li.gkd.app.learning.directMarkLabel(node)}"
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (e: Exception) {
                                            message = e.message ?: "无法选中，请重试"
                                        } finally {
                                            selecting = false
                                        }
                                    }
                                }
                            }
                        }
                        Column(Modifier.padding(start = ModuleSpace.page, end = ModuleSpace.page,
                            top = ModuleSpace.groupAfter, bottom = ModuleSpace.page)) {
                            Text(message, fontSize = 13.sp, lineHeight = 18.sp, color = c.textPrimary)
                        }
                    }
                }
            }
            item {
                LSCard(Modifier.fillMaxWidth(.92f)) {
                    Text("确认生成的规则", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(ModuleSpace.groupAfter))
                    if (original == null || edit == null) {
                        Text(if (picked == null) "请先在上方快照中选择操作目标，下方将生成规则。"
                            else generated.exceptionOrNull()?.message ?: "请补选页面标识", color = c.textSecondary, fontSize = 13.sp)
                    } else {
                        Text("页面标识与目标全部满足后，才执行所选动作。", color = c.accentText, fontSize = 12.sp)
                        if (validation?.isFailure == true) Text(validation?.exceptionOrNull()?.message ?: "请补选独立标识",
                            color = c.textSecondary, fontSize = 12.sp)
                        else if (original.contextSelectors.isEmpty()) Text("使用应用、页面及唯一按钮特征定位，可按需补选标识。", color = c.textSecondary, fontSize = 12.sp)
                        else original.contextSelectors.forEach { condition ->
                            Text("标识条件：$condition", color = c.textSecondary, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(ModuleSpace.groupAfter))
                        CustomRuleFields(original, checkNotNull(edit), !saving) { edit = it }
                    }
                }
            }
        }
        // 固定在滚动内容之外，短屏和键盘出现时仍可操作。
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ModuleSpace.page, vertical = ModuleSpace.item),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModuleButton(
                text = if (anchor) "取消标识" else "补选标识",
                enabled = picked != null && !saving && !selecting,
                modifier = Modifier.weight(1f),
            ) {
                anchor = !anchor
                message = if (anchor) "点选同一弹窗或页面的独有标题或控件，不能与目标相同" else "已返回目标选择"
                scope.launch { scroll.animateScrollToItem(0) }
            }
            ModuleButton(
                text = if (saving) "正在保存…" else "确认保存",
                primary = true,
                enabled = picked != null && original != null && edit != null && !anchor && !saving &&
                    validation?.isSuccess == true,
                modifier = Modifier.weight(1f),
            ) {
                val target = picked ?: return@ModuleButton
                val base = original ?: return@ModuleButton
                val requested = edit ?: return@ModuleButton
                saving = true
                scope.launch {
                    try {
                        val changed = withContext(Dispatchers.Default) {
                            val root = GkdRuleDocument.fromModels(listOf(base))
                            GkdRuleDocument.load(GkdRuleDocument.changeCustom(root, base, requested)).models.single()
                        }
                        onSave(target.first, target.second, changed)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        message = e.message ?: "保存失败，请检查规则"
                        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                    } finally {
                        saving = false
                    }
                }
            }
        }
    }
}

private fun copyDiagnostic(context: android.content.Context, text: String) {
    runCatching {
        context.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("快照诊断", text))
        android.widget.Toast.makeText(context, "诊断信息已复制，可粘贴发送", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** 视口内平移范围：缩放锚点在左上，内容须始终盖住整个视口。 */
private fun clampOffset(x: Float, y: Float, scale: Float, w: Float, h: Float): Offset {
    if (scale <= 1f) return Offset.Zero
    return Offset(x.coerceIn(w * (1f - scale), 0f), y.coerceIn(h * (1f - scale), 0f))
}

/**
 * 点选画布：保存的画面（或静态控件布局）+ 控件框线。
 * 支持双指缩放 / 拖动与放大、缩小、还原按钮——小按钮在原图上也能精确点选；
 * 无图片时按面积从小到大放置标签、重叠即跳过，不再堆叠在一起。
 */
@Composable
private fun ControlsCanvas(frame: LearningSnapshot, selected: Int?, screenshot: Bitmap?,
    mark: Pair<Float, Float>?, onPoint: (Int, Int) -> Unit) {
    val c = mc
    val latest by rememberUpdatedState(onPoint)
    val visible = remember(frame) {
        frame.tree.nodes.filter { it.attr["visibleToUser"].toString() == "true" &&
            it.attr["editable"].toString() != "true" }
            .sortedByDescending { it.attr.int("width").toLong() * it.attr.int("height") }
    }
    var scale by remember(frame) { mutableFloatStateOf(1f) }
    var offset by remember(frame) { mutableStateOf(Offset.Zero) }
    var viewport by remember(frame) { mutableStateOf(IntSize.Zero) }
    val minSide = 8.dp
    val labelSp = 11.sp
    Box(Modifier.fillMaxWidth()) {
        Canvas(
            Modifier.aspectRatio(frame.width.toFloat() / frame.height).clipToBounds()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                }
                .background(c.card)
                .onSizeChanged { viewport = it }
                .pointerInput(frame) {
                    detectTapGestures { p ->
                        if (p.x >= 0 && p.y >= 0 && p.x < size.width && p.y < size.height) {
                            val (x, y) = frame.sourcePoint(p.x, p.y, size.width, size.height)
                            latest(x, y)
                        }
                    }
                }
                // 手势位置与点选同处画布内容坐标系（缩放、平移在绘制层内生效）。
                // 未放大时单指拖动一律不拦截：页面照常从图片上滚动（与参考实现一致）；
                // 放大后单指拖动平移、双指缩放才接管事件。
                .pointerInput(frame) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var zooming = false
                        var travelled = 0f
                        var active = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) zooming = true
                            val pan = event.calculatePan()
                            travelled += pan.getDistance()
                            if (!active) {
                                // 已被外层滚动消费的单指拖动不再抢回；双指缩放除外
                                val taken = event.changes.any { it.isConsumed }
                                val zoom = event.calculateZoom()
                                val starts = zooming && (zoom != 1f || pressed.any { it.positionChangedIgnoreConsumed() })
                                if (starts || (scale > 1f && travelled > viewConfiguration.touchSlop && !taken)) active = true
                                if (!active) continue
                            }
                            val before = scale
                            val next = if (zooming) (before * event.calculateZoom()).coerceIn(1f, 6f) else before
                            val centroid = if (zooming) event.calculateCentroid(useCurrent = true) else Offset.Zero
                            offset = clampOffset(
                                offset.x + pan.x * before + centroid.x * (before - next),
                                offset.y + pan.y * before + centroid.y * (before - next),
                                next, size.width.toFloat(), size.height.toFloat(),
                            )
                            scale = next
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                },
        ) {
            val sx = size.width / frame.width
            val sy = size.height / frame.height
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save()
            canvas.clipRect(0f, 0f, size.width, size.height)
            if (screenshot != null) canvas.drawBitmap(screenshot, null, android.graphics.RectF(0f, 0f, size.width, size.height),
                Paint(Paint.FILTER_BITMAP_FLAG))
            // 无图布局模式：按面积从小到大放标签，重叠即跳过；选中节点优先且必显示。
            val labels = HashMap<Int, String>()
            if (screenshot == null) {
                val placed = ArrayList<RectF>()
                val ordered = visible.sortedBy { node -> node.attr.int("width").toLong() * node.attr.int("height") }.toMutableList()
                visible.firstOrNull { it.id == selected }?.let { ordered.remove(it); ordered.add(0, it) }
                for (node in ordered) {
                    val a = node.attr
                    val l = a.int("left") * sx; val t = a.int("top") * sy
                    val r = a.int("right") * sx; val b = a.int("bottom") * sy
                    if (r <= l || b <= t || b - t < minSide.toPx() || r - l < minSide.toPx() ||
                        b - t > size.height * .22f) continue
                    paint.textSize = minOf(labelSp.toPx(), (b - t) * .7f)
                    val label = li.gkd.app.learning.directMarkLabel(node).substringAfterLast('.').take(28)
                    val count = paint.breakText(label, true, r - l, null)
                    if (count <= 0) continue
                    val text = label.take(count)
                    val half = paint.measureText(text) / 2f
                    val halfH = paint.textSize * .75f
                    val cx = (l + r) / 2f; val cy = (t + b) / 2f
                    val rect = RectF(cx - half - 2f, cy - halfH, cx + half + 2f, cy + halfH)
                    val chosen = node.id == selected
                    if (!chosen && placed.any { RectF.intersects(it, rect) }) continue
                    placed += rect
                    labels[node.id] = text
                }
            }
            for (node in visible.sortedBy { it.id == selected }) {
                val a = node.attr
                val l = a.int("left") * sx; val t = a.int("top") * sy
                val r = a.int("right") * sx; val b = a.int("bottom") * sy
                if (r <= l || b <= t) continue
                val chosen = selected == node.id
                if (screenshot == null) {
                    // 无图时用层级深浅着色表示结构，选中节点高亮底色。
                    paint.style = Paint.Style.FILL
                    paint.color = (if (chosen) c.accentText else c.textPrimary)
                        .copy(alpha = if (chosen) .14f else (.02f + .004f * a.int("depth")).coerceAtMost(.07f)).toArgb()
                    canvas.drawRect(l, t, r, b, paint)
                }
                paint.style = Paint.Style.STROKE
                paint.color = c.accentText.copy(alpha = if (chosen) 1f else .48f).toArgb()
                paint.strokeWidth = if (chosen) 2.5.dp.toPx() else .7.dp.toPx()
                canvas.drawRect(l, t, r, b, paint)
                val label = labels[node.id] ?: continue
                paint.style = Paint.Style.FILL
                paint.color = c.textPrimary.toArgb()
                paint.textSize = minOf(labelSp.toPx(), (b - t) * .7f)
                canvas.drawText(label, (l + r) / 2f, (t + b - paint.ascent() - paint.descent()) / 2f, paint)
            }
            // 落点准星（与规则 position 求值同一坐标）：对准它就能看到实际点击位置。
            if (mark != null) {
                val mx = mark.first * sx
                val my = mark.second * sy
                paint.style = Paint.Style.STROKE
                paint.color = c.accentText.toArgb()
                paint.strokeWidth = 1.6.dp.toPx()
                val radius = 7.dp.toPx()
                val arm = radius * 1.7f
                canvas.drawCircle(mx, my, radius, paint)
                canvas.drawLine(mx - arm, my, mx + arm, my, paint)
                canvas.drawLine(mx, my - arm, mx, my + arm, paint)
            }
            canvas.restore()
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun zoomTo(target: Float) {
                val before = scale
                val next = target.coerceIn(1f, 6f)
                if (before == next || viewport.width == 0) return
                // 以视口中心为锚点缩放，再看得到的位置不跳走。
                val cx = (viewport.width / 2f - offset.x) / before
                val cy = (viewport.height / 2f - offset.y) / before
                offset = clampOffset(viewport.width / 2f - cx * next, viewport.height / 2f - cy * next, next,
                    viewport.width.toFloat(), viewport.height.toFloat())
                scale = next
            }
            val enabled = scale > 1f
            OutlinePill("放大", enabled = scale < 6f, small = true) { zoomTo(scale * 2f) }
            OutlinePill("缩小", enabled = enabled, small = true) { zoomTo(scale / 2f) }
            if (enabled) OutlinePill("还原", small = true) { zoomTo(1f) }
        }
    }
}
