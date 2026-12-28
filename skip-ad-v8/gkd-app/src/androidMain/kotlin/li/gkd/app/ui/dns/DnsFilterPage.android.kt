package li.gkd.app.ui.dns

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import li.gkd.app.dns.DnsInfo
import li.gkd.app.dns.Prefs
import li.gkd.app.ui.component.GkIconButton
import li.gkd.app.ui.component.GkIcons
import li.gkd.app.ui.component.GkScaffold
import li.gkd.app.ui.component.GkTopAppBar

private val DNS_TABS = listOf("概览", "订阅", "规则", "日志", "设置")

@Composable
actual fun DnsFilterPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    // Prefs 是全局单例，界面任何一次读写之前必须初始化；服务侧也会 init，但 UI 可能先到。
    // DnsInfo 同理：版本号从 PackageManager 读，设置页与备份都会用到。
    remember {
        Prefs.init(ctx.applicationContext)
        DnsInfo.init(ctx.applicationContext)
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    GkScaffold(
        topBar = {
            Column {
                GkTopAppBar(
                    navigationIcon = {
                        GkIconButton(
                            imageVector = GkIcons.ArrowBack,
                            onClick = onBack,
                        )
                    },
                    title = { Text("DNS 过滤") },
                )
                TabRow(selectedTabIndex = tab) {
                    DNS_TABS.forEachIndexed { index, title ->
                        Tab(
                            selected = tab == index,
                            onClick = { tab = index },
                            text = { Text(title) },
                        )
                    }
                }
            }
        },
    ) { contentPadding ->
        Box(Modifier.fillMaxSize().padding(contentPadding)) {
            when (tab) {
                0 -> DnsOverviewTab()
                1 -> DnsSubsTab()
                2 -> DnsRulesTab()
                3 -> DnsLogTab(onOpenRules = { tab = 2 })
                else -> DnsSettingsTab()
            }
        }
    }
}
