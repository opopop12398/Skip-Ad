package li.gkd.app.ui.dns

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import li.gkd.app.dns.DnsVpnService
import li.gkd.app.dns.Prefs
import li.gkd.app.dns.SubEntry
import li.gkd.app.dns.SubStore
import li.gkd.app.ui.component.GkTextSwitch
import java.util.UUID

@Composable
internal fun DnsSubsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf(Prefs.loadSubs()) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SubEntry?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var builtinEnabled by remember { mutableStateOf(Prefs.builtinEnabled) }

    fun persist(next: List<SubEntry>) {
        Prefs.saveSubs(next)
        subs = Prefs.loadSubs()
    }

    fun updateOne(sub: SubEntry) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { SubStore.download(ctx, sub) } }
            busy = false
            result.onSuccess { download ->
                val next = Prefs.loadSubs()
                next.firstOrNull { it.id == sub.id }?.let {
                    it.count = download.count
                    it.updatedAt = System.currentTimeMillis()
                }
                persist(next)
                DnsVpnService.reloadIfRunning(ctx)
                toastMessage(ctx, "已更新 ${download.count} 条规则")
            }.onFailure {
                toastMessage(ctx, "更新失败：${it.message}")
            }
        }
    }

    fun updateAll() {
        if (busy) return
        busy = true
        scope.launch {
            var ok = 0
            var fail = 0
            withContext(Dispatchers.IO) {
                val list = Prefs.loadSubs()
                list.filter { it.enabled }.forEach { sub ->
                    runCatching { SubStore.download(ctx, sub) }
                        .onSuccess { d ->
                            sub.count = d.count
                            sub.updatedAt = System.currentTimeMillis()
                            ok++
                        }
                        .onFailure { fail++ }
                }
                Prefs.saveSubs(list)
            }
            busy = false
            subs = Prefs.loadSubs()
            Prefs.lastUpdateAll = System.currentTimeMillis()
            DnsVpnService.reloadIfRunning(ctx)
            toastMessage(ctx, "更新完成：成功 $ok，失败 $fail")
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                BuiltinRow(
                    enabled = builtinEnabled,
                    onEnabledChange = {
                        builtinEnabled = it
                        Prefs.builtinEnabled = it
                        DnsVpnService.reloadIfRunning(ctx)
                    },
                    name = Prefs.builtinName,
                    count = Prefs.builtinCount,
                    updatedAt = Prefs.builtinUpdatedAt,
                )
                HorizontalDivider()
            }
            items(subs, key = { it.id }) { sub ->
                SubRow(
                    sub = sub,
                    busy = busy,
                    onEnabledChange = { checked ->
                        val next = Prefs.loadSubs()
                        next.firstOrNull { it.id == sub.id }?.enabled = checked
                        persist(next)
                        DnsVpnService.reloadIfRunning(ctx)
                    },
                    onClick = { editing = sub },
                )
                HorizontalDivider()
            }
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    if (subs.isEmpty()) {
                        Text(
                            text = "还没有订阅源，点下方按钮添加",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { updateAll() },
                modifier = Modifier.weight(1f),
                enabled = !busy && subs.isNotEmpty(),
            ) {
                Text(if (busy) "更新中…" else "更新全部")
            }
            OutlinedButton(
                onClick = { showAdd = true },
                modifier = Modifier.weight(1f),
            ) {
                Text("添加订阅")
            }
        }
    }

    editing?.let { sub ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(sub.name.ifBlank { sub.url }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(sub.url, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = "规则 ${sub.count} 条 · 更新于 ${formatTimestamp(sub.updatedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton(
                        onClick = {
                            updateOne(sub)
                            editing = null
                        },
                    ) {
                        Text("立即更新")
                    }
                    TextButton(
                        onClick = {
                            val next = Prefs.loadSubs().filterNot { it.id == sub.id }
                            persist(next)
                            editing = null
                            DnsVpnService.reloadIfRunning(ctx)
                            toastMessage(ctx, "已删除 ${sub.name.ifBlank { sub.url }}")
                        },
                    ) {
                        Text("删除")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("关闭") }
            },
        )
    }

    if (showAdd) {
        AddSubDialog(
            onConfirm = { name, url ->
                val next = Prefs.loadSubs()
                next.add(
                    SubEntry(
                        id = UUID.randomUUID().toString(),
                        name = name.ifBlank { "未命名订阅" },
                        url = url,
                    ),
                )
                persist(next)
                showAdd = false
                DnsVpnService.reloadIfRunning(ctx)
            },
            onDismiss = { showAdd = false },
        )
    }
}

@Composable
private fun BuiltinRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    name: String,
    count: Int,
    updatedAt: Long,
) {
    Column(Modifier.fillMaxWidth()) {
        GkTextSwitch(
            title = name,
            subtitle = "内置策略 · ${if (count > 0) "$count 条" else "使用打包副本"} · ${formatTimestamp(updatedAt)}",
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
    }
}

@Composable
private fun SubRow(
    sub: SubEntry,
    busy: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = sub.name.ifBlank { sub.url },
                modifier = Modifier.padding(start = 16.dp, top = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = "${sub.count} 条 · ${formatTimestamp(sub.updatedAt)}",
                modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        androidx.compose.material3.Switch(
            checked = sub.enabled,
            onCheckedChange = onEnabledChange,
            enabled = !busy,
        )
    }
}

@Composable
private fun AddSubDialog(
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加订阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("规则地址") },
                    placeholder = { Text("https:// 或 http://") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), url.trim()) },
                enabled = url.isNotBlank(),
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
