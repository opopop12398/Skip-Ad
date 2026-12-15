package li.gkd.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import li.gkd.app.priv.gkdPrivilegeUiConfig
import li.gkd.app.util.ToastUtils
import priv.kit.ui.PrivilegeScaffold
import priv.kit.ui.PrivilegeUiViewModel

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
 * （与 GKD「特权服务」页同一组件——ADB 无线配对 / Shizuku / 脚本三通道
 * 全套 UI），连接成功后 PrivilegeApi 的 serverState 收集器自动建立
 * PrivilegeContext，全部坐标类动作即刻切换特权通道，规则零改动。
 *
 * 返回行为：默认顶栏 back → vm.dispatchBackClick()=false → 系统 back
 * 分发器 finish 本活动（GKD 同款链路，无需覆写）。
 */
class PrivilegeServiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // H5 主体恒浅色（v8.0.8 定案），本页保持同一基调；系统深色时
            // 用 m3 深色板避免刺眼（页面独立于 H5，无跨页跳变问题）。
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
            ) {
                val app = LocalContext.current.applicationContext
                val viewModel =
                    remember {
                        // 直接构造（Activity 生命周期即 VM 生命周期——本页
                        // 单一持有者，无需 ViewModelProvider 工厂注册）。
                        ShieldPrivilegeViewModel(app as android.app.Application)
                    }
                PrivilegeScaffold(
                    viewModel = viewModel,
                    onShowToast = { message -> ToastUtils.show(message) },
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
