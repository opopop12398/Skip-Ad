package li.gkd.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import li.gkd.app.priv.gkdPrivilegeUiConfig
import li.gkd.app.util.ToastUtils
import priv.kit.ui.PrivilegeScaffold
import priv.kit.ui.PrivilegeUiViewModel

/**
 * v2.1.42 品牌主题色板——与 H5 主体同源（assets/www/style.css :root）：
 * --brand #059669 / --brand-deep #047857 / --brand-soft #e2f5ea / 页底
 * #F2F7F3。用户指令「UI符合我们主题就行」——v2.1.41 沿用 Material 默认
 * 色板（深色系统下深底蓝调）被点名「四不像」，本版对齐我们恒浅色绿系。
 */
private val ShieldBrandGreen = Color(0xFF059669)
private val ShieldBrandGreenDeep = Color(0xFF047857)
private val ShieldBrandSoft = Color(0xFFE2F5EA)
private val ShieldPageBackground = Color(0xFFF2F7F3)
private val ShieldSurface = Color(0xFFFFFFFF)
private val ShieldOnSurfaceDim = Color(0xFF374151)

private val shieldLightColors =
    lightColorScheme(
        primary = ShieldBrandGreen,
        onPrimary = Color.White,
        primaryContainer = ShieldBrandSoft,
        onPrimaryContainer = ShieldBrandGreenDeep,
        secondary = ShieldBrandGreenDeep,
        onSecondary = Color.White,
        secondaryContainer = ShieldBrandSoft,
        onSecondaryContainer = ShieldBrandGreenDeep,
        tertiary = ShieldBrandGreen,
        background = ShieldPageBackground,
        onBackground = Color(0xFF111827),
        surface = ShieldSurface,
        onSurface = Color(0xFF111827),
        surfaceVariant = Color(0xFFE8F0EB),
        onSurfaceVariant = Color(0xFF4B5563),
        outline = Color(0xFF9CA3AF),
        surfaceDim = ShieldOnSurfaceDim,
    )

private val shieldDarkColors =
    darkColorScheme(
        primary = Color(0xFF34D399),
        onPrimary = Color(0xFF064E3B),
        primaryContainer = Color(0xFF065F46),
        onPrimaryContainer = Color(0xFFD1FAE5),
        secondary = Color(0xFF34D399),
        background = Color(0xFF10231C),
        onBackground = Color(0xFFE6F2EC),
        surface = Color(0xFF182A22),
        onSurface = Color(0xFFE6F2EC),
        surfaceVariant = Color(0xFF24362E),
        onSurfaceVariant = Color(0xFFB7C9C0),
    )

/**
 * v2.1.29 特权服务（触摸优化通道）连接页——#2434 大麦开屏实锤驱动。
 *
 * 病灶：大麦等顽固开屏的跳过按钮对无障碍注入手势「视而不见」——引擎日志
 * 实锤 clickCenter 派发成功但广告不消失；GKD 同场景需要用户开启「触摸
 * 优化/特权服务」（shell 身份 InputManager.tap 注入真实输入）。本产品
 * 引擎 ClickCenter 早已内建特权优先链（privilege.tap → a11y 手势回退），
 * 但 H5 侧没有任何连接入口（用户原话「开屏卫士没有触摸优化开关这些，
 * 特权服务也没有」）。
 *
 * 本活动 = 连接入口的原生载体：直接承载 priv-kit 的 [PrivilegeScaffold]
 * （与 GKD「特权服务」页同一组件——v2.1.42 对齐 GKD 分类形态：ROOT /
 * ADB（无线配对）/ 手动 / 外部 四通道 Tab + 设备指纹 + 本地网络/电池
 * 优化引导，品牌绿主题），连接成功后 PrivilegeApi 的 serverState 收集器
 * 自动建立 PrivilegeContext，全部坐标类动作即刻切换特权通道，规则零改动。
 * 入口：H5 功能页「特权服务」行（#feat-priv-row → privilegeOpen）直拉本页。
 *
 * 返回行为：默认顶栏 back → vm.dispatchBackClick()=false → 系统 back
 * 分发器 finish 本活动（GKD 同款链路，无需覆写）。
 */
class PrivilegeServiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // v2.1.42（用户指令「UI符合我们主题就行」）：v2.1.41 沿用 Material
            // 默认色板被点名「四不像」——本版换品牌绿主题（与 H5 主体同源色板）。
            // 基调恒浅色（v8.0.8 定案 H5 主体恒浅色，本页同一基调）；系统深色时
            // 用品牌绿深色板（避免刺眼，且不再出现 Material 默认蓝调）。
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) shieldDarkColors else shieldLightColors,
            ) {
                val app = LocalContext.current.applicationContext
                val viewModel =
                    remember {
                        // 直接构造（Activity 生命周期即 VM 生命周期——本页
                        // 单一持有者，无需 ViewModelProvider 工厂注册）。
                        ShieldPrivilegeViewModel(app as android.app.Application)
                    }
                /* v2.1.49（用户实锤「特权模式内部的 UI 和卫士不太和谐」）：
                 * 对齐 GKD 同款 Scaffold 用法——① modifier fillMaxSize（缺省时
                 * 库内布局尺寸受限）；② topBar 塞 GkPrivilegeTopBar（返回键 +
                 * 信息按钮——GKD PrivilegeServicePage.android.kt 同款组件，
                 * 品牌绿 TopBar 与卫士整体视觉一致；库默认 topBar 是 Material
                 * 蓝调样式，即用户截图的「不和谐」本体）。 */
                PrivilegeScaffold(
                    modifier = Modifier.fillMaxSize(),
                    viewModel = viewModel,
                    onShowToast = { message -> ToastUtils.show(message) },
                    topBar = {
                        li.gkd.app.ui.page.GkPrivilegeTopBar(
                            onBack = { finish() },
                            onInfo = {
                                ToastUtils.show("特权服务：以更高权限执行点击（ROOT/ADB/手动脚本）——连接后坐标类动作自动走特权通道，规则无需改动")
                            },
                        )
                    },
                )
            }
        }
    }
}

/**
 * 宿主 VM：仅携带本产品 [gkdPrivilegeUiConfig]（Shizuku 外部启动器 +
 * priv.sh 手动脚本通道）；返回键走默认链（dispatchBackClick=false →
 * 系统 back 分发器 finish——GKD 同款）。
 */
private class ShieldPrivilegeViewModel(application: android.app.Application) :
    PrivilegeUiViewModel(application, gkdPrivilegeUiConfig)
