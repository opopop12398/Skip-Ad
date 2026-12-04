package li.gkd.app.ui.dns

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.ui.theme.GkTheme

/**
 * DNS 过滤的独立宿主。
 *
 * 8.2.x 起主界面完全由 WebView（assets/www）渲染，Compose 树不再参与显示，
 * 因此 DNS 页面无法挂进宿主导航，改由 H5 的「我的 → DNS 过滤」经
 * [li.gkd.app.ui.webui.WebUiBridge.openDnsFilter] 拉起本 Activity。
 *
 * 这里刻意不依赖 [li.gkd.app.ui.MainViewModel]：该 ViewModel 绑定主 Activity 的
 * 导航树，在本 Activity 中取用会抛异常。
 */
class DnsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark =
                SettingsRepository.settings.value.enableDarkTheme
                    ?: ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES)
            GkTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                DnsFilterPage(onBack = { finish() })
            }
        }
    }
}
