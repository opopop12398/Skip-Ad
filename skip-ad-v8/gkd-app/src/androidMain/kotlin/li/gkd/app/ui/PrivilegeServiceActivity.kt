package li.gkd.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import li.gkd.app.priv.gkdPrivilegeUiConfig
import li.gkd.app.ui.module.ModuleBackground
import li.gkd.app.ui.module.ModuleTheme
import li.gkd.app.ui.module.RoundIconButton
import li.gkd.app.ui.module.SubpageBar
import li.gkd.app.ui.module.enableModuleEdgeToEdge
import li.gkd.app.ui.module.enableModuleWindowTransition
import li.gkd.app.ui.module.resolveModuleDark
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
 * 本活动 = 连接入口的原生载体：直接承载 priv-kit 的 [PrivilegeScaffold]
 * （与 GKD「特权服务」页同一组件）。
 *
 * v2.1.72 视觉统一（对齐规则 / 应用 / 白名单与 H5 的液态玻璃语言）：
 * ① 改用 [ModuleTheme]（双端 Token 映射：品牌绿 / 底面色 / 描边 / 圆角 / 字体与原生模块页
 *    和 H5 同一组参数，深色口径与 H5「深色模式」共用 resolveModuleDark 同一份设置）；
 * ② 顶栏换成模块通用的 [SubpageBar]（玻璃条 + 品牌浅底返回键 + 17sp 标题 + 圆形说明钮），
 *    与其它原生子页顶部结构一致；
 * ③ 窗口进出与其它原生页同一短淡入淡出。
 * 授权流程、系统调用、[ShieldPrivilegeViewModel] 配置与回调契约完全未改。
 */
class PrivilegeServiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableModuleWindowTransition()
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        setContent {
            ModuleTheme(dark = dark) {
                ModuleBackground {
                    val app = LocalContext.current.applicationContext
                    val viewModel =
                        remember {
                            // 直接构造（Activity 生命周期即 VM 生命周期——本页
                            // 单一持有者，无需 ViewModelProvider 工厂注册）。
                            ShieldPrivilegeViewModel(app as android.app.Application)
                        }
                    PrivilegeScaffold(
                        modifier = Modifier.fillMaxSize(),
                        viewModel = viewModel,
                        onShowToast = { message -> ToastUtils.show(message) },
                        topBar = {
                            SubpageBar(
                                title = "特权服务",
                                onBack = { finish() },
                                trailing = {
                                    RoundIconButton(Icons.Outlined.Info, "特权服务说明") {
                                        ToastUtils.show("特权服务：以更高权限执行点击（ROOT/ADB/手动脚本）——连接后坐标类动作自动走特权通道，规则无需改动")
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
}

/**
 * 宿主 VM：仅携带本产品 [gkdPrivilegeUiConfig]（Shizuku 外部启动器 +
 * priv.sh 手动脚本通道）；返回键走默认链（dispatchBackClick=false →
 * 系统 back 分发器 finish——GKD 同款）。
 */
private class ShieldPrivilegeViewModel(application: android.app.Application) :
    PrivilegeUiViewModel(application, gkdPrivilegeUiConfig)
