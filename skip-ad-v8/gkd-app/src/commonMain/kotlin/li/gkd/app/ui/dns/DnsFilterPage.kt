package li.gkd.app.ui.dns

import androidx.compose.runtime.Composable

/**
 * DNS 过滤页面。
 *
 * 只在 Android 上有实现：它依赖 [android.net.VpnService] 与前台服务。
 * 桌面端不提供该入口，也不会导航到这里。
 *
 * [onBack] 由宿主注入，而不是从 [li.gkd.app.ui.MainViewModel] 取导航器——
 * 该页面会被独立 Activity（WebUI 桥接）打开，那条路径上没有宿主的 Compose 导航树，
 * 直接 requireCurrent() 会抛异常。
 */
@Composable expect fun DnsFilterPage(onBack: () -> Unit)
