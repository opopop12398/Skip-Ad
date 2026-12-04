package li.gkd.app.ui.dns

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * 桌面端占位。
 *
 * DNS 过滤依赖 [android.net.VpnService]，桌面版没有对应能力；入口仍在设置页可见，
 * 点进来给出明确说明，避免用户以为是加载失败。
 */
@Composable
actual fun DnsFilterPage(onBack: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("DNS 过滤依赖 Android 的 VpnService，当前平台不可用")
    }
}
