package li.gkd.app.ui.dns

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import li.gkd.app.dns.DnsVpnService
import li.gkd.app.dns.Prefs

@Composable
internal fun DnsRulesTab() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(Prefs.customRules) }
    var saved by remember { mutableStateOf(Prefs.customRules) }
    var dirty by remember { mutableStateOf(false) }

    val effectiveLines =
        remember(text) {
            text.lineSequence().map { it.trim() }.count { it.isNotEmpty() && !it.startsWith("#") }
        }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "每行一条规则：`||example.com^` 拦截，`@@||example.com^` 放行，`#` 开头为注释。保存后立即生效。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                dirty = it != saved
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            placeholder = { Text("在此输入自定义规则…") },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "有效规则 $effectiveLines 条" + if (dirty) " · 未保存" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
            Column(Modifier.weight(1f)) {}
            OutlinedButton(
                onClick = {
                    text = saved
                    dirty = false
                },
                enabled = dirty,
            ) {
                Text("还原")
            }
            Button(
                onClick = {
                    Prefs.customRules = text
                    saved = text
                    dirty = false
                    DnsVpnService.reloadIfRunning(ctx)
                    toastMessage(ctx, "已保存并生效")
                },
                enabled = dirty,
            ) {
                Text("保存")
            }
        }
    }
}
