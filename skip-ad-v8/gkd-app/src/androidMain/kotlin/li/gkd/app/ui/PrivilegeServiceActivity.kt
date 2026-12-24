package li.gkd.app.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import li.gkd.app.priv.PrivilegeServiceStatus
import li.gkd.app.priv.gkdPrivilegeUiConfig
import li.gkd.app.priv.privilegeServiceStatusFlow
import li.gkd.app.ui.module.IconTile
import li.gkd.app.ui.module.LSCard
import li.gkd.app.ui.module.LSHorizontalDivider
import li.gkd.app.ui.module.ModuleBackground
import li.gkd.app.ui.module.ModuleMotion
import li.gkd.app.ui.module.ModuleSpace
import li.gkd.app.ui.module.ModuleTheme
import li.gkd.app.ui.module.RoundIconButton
import li.gkd.app.ui.module.SubpageBar
import li.gkd.app.ui.module.bouncyClickable
import li.gkd.app.ui.module.enableModuleEdgeToEdge
import li.gkd.app.ui.module.enableModuleWindowTransition
import li.gkd.app.ui.module.mc
import li.gkd.app.ui.module.resolveModuleDark
import priv.kit.ui.PrivilegeScaffold
import priv.kit.ui.PrivilegeUi
import priv.kit.ui.PrivilegeUiViewModel
import java.util.Locale

/**
 * v2.1.29 特权服务（触摸优化通道）连接页——#2434 大麦开屏实锤驱动。
 *
 * 病灶：大麦等顽固开屏的跳过按钮对无障碍注入手势「视而不见」——引擎日志
 * 实锤 clickCenter 派发成功但广告不消失；GKD 同场景需要用户开启「触摸
 * 优化/特权服务」（shell 身份 InputManager.tap 注入真实输入）。本产品
 * 引擎 ClickCenter 早已内建特权优先链（privilege.tap → a11y 手势回退），
 * 本活动 = 连接入口的原生载体：直接承载 priv-kit 的 [PrivilegeScaffold]
 * （与 GKD「特权服务」页同一组件，ROOT / ADB（无线配对）/ 手动 / 外部 四通道）。
 *
 * v2.1.73 特权服务页 UI 深度优化（业务链路零改动——授权/启动/停止/状态检测/
 * 从系统设置返回后的刷新仍全部由 priv-kit ViewModel 与 PrivilegeScaffold 承担）：
 * ① 顶栏：模块通用玻璃 [SubpageBar]，副标题随真实服务状态变化（运行中 / 正在恢复连接 /
 *    尚未启动），右侧状态胶囊（AnimatedContent 淡入缩放切换）+ 说明按钮；
 * ② 状态卡与授权面板：借 [ModuleTheme] 的完整 Material ColorScheme 角色重新着色——
 *    surfaceContainerLow 为半透玻璃面（压在模块液态光斑上）、tertiaryContainer 为品牌浅绿
 *    （运行中）、errorContainer 为危险浅底（停止/受限）、secondaryContainer 为警示浅底
 *    （自动恢复提示），圆角统一 18dp、按钮/Tab/弹窗全部品牌绿——与规则/应用/白名单页
 *    同一视觉语言；
 * ③ 状态反馈：priv-kit 的 onShowToast 全部收进页内玻璃提示条（顶部展开/收起，
 *    失败类用警示色、成功类用品牌浅绿，4.2s 自动收起，点一下立即收起），不再依赖系统 Toast；
 * ④ 授权说明：信息按钮展开/收起页内折叠卡（手风琴，箭头旋转 90°，展开 300ms ease-out、
 *    收起 220ms ease-in；内容分五组：为什么需要 / 权限用于什么 / 你需要做什么 /
 *    如何判断成功 / 授权失败怎么办），替代原来只弹一条 Toast 的说明；
 * ⑤ 动效：只对状态胶囊、页内提示条、说明折叠做短促合成层动效（150-300ms，可逆，
 *    尊重系统动画缩放）；不触碰系统授权跳转、Activity 生命周期与状态刷新时机。
 */
class PrivilegeServiceActivity : ComponentActivity() {
    /**
     * v2.1.74 修复（测试缺陷 D2）：priv-kit 的文案跟随系统 Locale（Compose Resources 取
     * `Locale.current` / Android 资源取 Activity resources 配置）；英文系统下状态卡/Tab/
     * 面板/日志全英文，而顶栏与说明卡是中文 → 中英混排。
     * 本 Activity 单独固定为简体中文，不影响应用其它 Activity：
     * ① attachBaseContext 使用 zh-CN 资源配置，并覆写 getResources() 让 Activity 资源、
     *   Compose Resources 的 Android 侧查找都命中中文；
     * ② 组合期提供 zh-CN 的 LocalConfiguration（不替换 LocalContext，避免破坏 LocalActivity）；
     * ③ 进程默认 Locale 设为简体中文 + priv-kit setLocale 负责其后台配对通知文案。
     */
    private var localizedResources: Resources? = null
    private var localizedConfiguration: Configuration? = null

    override fun attachBaseContext(newBase: Context) {
        val config = Configuration(newBase.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        val localized = newBase.createConfigurationContext(config)
        localizedResources = localized.resources
        localizedConfiguration = localized.resources.configuration
        super.attachBaseContext(localized)
    }

    override fun getResources(): Resources = localizedResources ?: super.getResources()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { Locale.setDefault(Locale.SIMPLIFIED_CHINESE) }
        runCatching { PrivilegeUi.setLocale(Locale.SIMPLIFIED_CHINESE) }
        enableModuleWindowTransition()
        val dark = resolveModuleDark(this)
        enableModuleEdgeToEdge(dark)
        val zhConfig = localizedConfiguration
        setContent {
            if (zhConfig != null) {
                CompositionLocalProvider(LocalConfiguration provides zhConfig) {
                    ModuleTheme(dark = dark) {
                        ModuleBackground { PrivilegeHost(activity = this@PrivilegeServiceActivity) }
                    }
                }
            } else {
                ModuleTheme(dark = dark) {
                    ModuleBackground { PrivilegeHost(activity = this@PrivilegeServiceActivity) }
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

/** 页内反馈消息（id 让同文案重复出现也能重新触发入场与计时）。 */
private data class PrivilegeFeedback(val id: Long, val text: String)

@Composable
private fun PrivilegeHost(activity: ComponentActivity) {
    val c = mc
    val context = LocalContext.current
    val viewModel =
        remember {
            // 直接构造（Activity 生命周期即 VM 生命周期——本页单一持有者，无需工厂注册）。
            ShieldPrivilegeViewModel(context.applicationContext as Application)
        }
    // 真实服务状态（与 H5 功能页特权行、原生 PrivilegeApi 同一数据源：
    // Privilege.serverState + PrivilegeUi.desiredEnabled）。
    val status by privilegeServiceStatusFlow.collectAsStateWithLifecycle()
    var helpOpen by rememberSaveable { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<PrivilegeFeedback?>(null) }
    LaunchedEffect(feedback?.id) {
        if (feedback != null) {
            delay(4200)
            feedback = null
        }
    }

    PrivilegeScaffold(
        modifier = Modifier.fillMaxSize(),
        viewModel = viewModel,
        // 容器透明：让 ModuleBackground 的液态光斑从半透玻璃面板下透出（与其它原生页同底）。
        containerColor = Color.Transparent,
        contentColor = c.textPrimary,
        onShowToast = { message ->
            if (message.isNotBlank()) feedback = PrivilegeFeedback(System.nanoTime(), message)
        },
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                SubpageBar(
                    title = "特权服务",
                    subtitle =
                        when (status) {
                            PrivilegeServiceStatus.Connected -> "以更高权限执行点击 · 服务运行中"
                            PrivilegeServiceStatus.DisconnectedDesired -> "以更高权限执行点击 · 正在恢复连接"
                            PrivilegeServiceStatus.Disconnected -> "以更高权限执行点击 · 尚未启动"
                        },
                    onBack = { activity.finish() },
                    trailing = {
                        PrivilegeStatusChip(status)
                        Spacer(Modifier.width(6.dp))
                        RoundIconButton(Icons.Outlined.Info, "授权说明") { helpOpen = !helpOpen }
                    },
                )
                // 状态反馈条（来自真实业务结果：启动失败 / 复制成功 / 授权受限等）
                AnimatedVisibility(
                    visible = feedback != null,
                    enter = fadeIn(tween(180)) + expandVertically(animationSpec = tween(220, easing = ModuleMotion.fluid), expandFrom = Alignment.Top),
                    exit = fadeOut(tween(140)) + shrinkVertically(animationSpec = tween(180, easing = ModuleMotion.emphasized), shrinkTowards = Alignment.Top),
                ) {
                    feedback?.let { item ->
                        PrivilegeFeedbackBanner(
                            text = item.text,
                            modifier = Modifier.padding(start = ModuleSpace.page, end = ModuleSpace.page, top = 10.dp),
                            onDismiss = { feedback = null },
                        )
                    }
                }
                // 授权说明折叠卡（手风琴：展开/收回收敛，箭头同步旋转）
                AnimatedVisibility(
                    visible = helpOpen,
                    enter = fadeIn(tween(200)) + expandVertically(animationSpec = tween(300, easing = ModuleMotion.fluid), expandFrom = Alignment.Top),
                    exit = fadeOut(tween(140)) + shrinkVertically(animationSpec = tween(220, easing = ModuleMotion.emphasized), shrinkTowards = Alignment.Top),
                ) {
                    PrivilegeHelpPanel(
                        modifier = Modifier.padding(start = ModuleSpace.page, end = ModuleSpace.page, top = 10.dp),
                        onCollapse = { helpOpen = false },
                    )
                }
                if (helpOpen) Spacer(Modifier.height(6.dp))
            }
        },
    )
}

/** 顶栏状态胶囊：运行中（品牌绿）/ 恢复中（警示琥珀）/ 未启动（中性灰）；纯文字+圆点，不只靠颜色。 */
@Composable
private fun PrivilegeStatusChip(status: PrivilegeServiceStatus) {
    val c = mc
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            (fadeIn(tween(180)) + scaleIn(initialScale = 0.94f, animationSpec = tween(180))) togetherWith
                (fadeOut(tween(120)) + scaleOut(targetScale = 0.94f, animationSpec = tween(120)))
        },
        label = "privilegeStatusChip",
    ) { value ->
        val label =
            when (value) {
                PrivilegeServiceStatus.Connected -> "运行中"
                PrivilegeServiceStatus.DisconnectedDesired -> "恢复中"
                PrivilegeServiceStatus.Disconnected -> "未启动"
            }
        val dot =
            when (value) {
                PrivilegeServiceStatus.Connected -> c.accent
                PrivilegeServiceStatus.DisconnectedDesired -> c.warn
                PrivilegeServiceStatus.Disconnected -> c.textTertiary
            }
        val bg =
            when (value) {
                PrivilegeServiceStatus.Connected -> c.accentSoft
                PrivilegeServiceStatus.DisconnectedDesired -> if (c.dark) Color(0x33F5A623) else Color(0xFFFFF8EC)
                PrivilegeServiceStatus.Disconnected -> c.choicePillBg
            }
        val fg =
            when (value) {
                PrivilegeServiceStatus.Connected -> c.accentText
                PrivilegeServiceStatus.DisconnectedDesired -> c.warn
                PrivilegeServiceStatus.Disconnected -> c.textSecondary
            }
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
        }
    }
}

/** 失败消息判定（v2.1.74 修复测试缺陷 D3：补齐英文关键词——priv-kit 在非中文环境下
 * 会给出 `Root is not available` / `Startup failed` 等英文错误，旧实现只匹配中文，
 * 导致授权失败被误标成「品牌浅绿 + 对勾」的成功样式）。 */
private fun isPrivilegeFailureMessage(text: String): Boolean {
    val lower = text.lowercase()
    val zh = listOf("失败", "错误", "无法", "异常", "受限", "不足", "超时", "拒绝", "取消", "不可用", "不支持", "未授权", "无权限", "未找到")
    if (zh.any { text.contains(it) }) return true
    val en = listOf(
        "failed", "failure", "error", "exception", "not available", "unavailable",
        "denied", "timeout", "timed out", "cannot", "can't", "unable", "refused",
        "unsupported", "invalid", "not found", "no permission", "cancel",
    )
    return en.any { lower.contains(it) }
}

/** 页内反馈提示条：成功类品牌浅绿 + 对勾，失败类警示浅底 + 警示图标；点一下收起。 */
@Composable
private fun PrivilegeFeedbackBanner(text: String, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    val c = mc
    val warn = isPrivilegeFailureMessage(text)
    val fg = if (warn) c.warn else c.accentText
    val bg = if (warn) (if (c.dark) Color(0x33F5A623) else Color(0xFFFFF8EC)) else c.accentSoft
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .bouncyClickable(pressedScale = 0.99f, role = Role.Button, onClick = onDismiss)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (warn) Icons.Filled.ErrorOutline else Icons.Filled.TaskAlt,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 12.5.sp, lineHeight = 18.sp, color = if (warn) c.warn else c.textPrimary, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** 授权说明折叠卡：标题行点按收起，内部五组说明可滚动（展开高度封顶 260dp）。 */
@Composable
private fun PrivilegeHelpPanel(modifier: Modifier = Modifier, onCollapse: () -> Unit) {
    val c = mc
    LSCard(modifier, padding = 0.dp) {
        Row(
            Modifier.fillMaxWidth().bouncyClickable(role = Role.Button, onClick = onCollapse).padding(horizontal = ModuleSpace.rowH, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Icons.Outlined.Info, label = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("授权说明", fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
                Text("为什么需要 · 用于什么 · 如何算成功", fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textSecondary)
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "收起说明",
                tint = c.textTertiary,
                modifier = Modifier.graphicsLayer { rotationZ = 90f }.size(18.dp),
            )
        }
        LSHorizontalDivider()
        Column(
            Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(horizontal = ModuleSpace.rowH, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HelpBlock("为什么需要", "部分开屏广告的跳过按钮不响应无障碍注入的手势点击，需要以更高权限（ROOT / ADB / 手动脚本 / 外部启动器）注入一次真实点击或滑动。")
            HelpBlock("权限用于什么", "仅在检测到开屏广告时执行一次点击或滑动，用于跳过广告；不读取聊天内容、不收集个人信息、不上传数据。")
            HelpBlock("你需要做什么", "在下方选择设备支持的授权方式：ROOT 可直接授权；ADB 按提示开启无线调试并配对；手动方式复制命令到电脑或终端执行；已安装外部启动器时按其提示授权。")
            HelpBlock("如何判断成功", "本页状态卡片变为「服务运行中」并显示权限来源，顶栏状态胶囊变为「运行中」；之后坐标类点击会自动走特权通道，规则无需改动。")
            HelpBlock("授权失败怎么办", "页面会给出失败提示或启动日志：按对应方式重新授权；暂时无法授权也可以直接返回，卫士会继续用无障碍手势点击，基础跳过不受影响。")
        }
    }
}

@Composable
private fun HelpBlock(title: String, body: String) {
    val c = mc
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(c.accent))
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = c.textHeading)
        }
        Spacer(Modifier.height(3.dp))
        Text(body, fontSize = 12.5.sp, lineHeight = 19.sp, color = c.textSecondary)
    }
}

/**
 * 宿主 VM：仅携带本产品 [gkdPrivilegeUiConfig]（Shizuku 外部启动器 +
 * priv.sh 手动脚本通道）；返回键走默认链（dispatchBackClick=false →
 * 系统 back 分发器 finish——GKD 同款）。
 */
private class ShieldPrivilegeViewModel(application: Application) :
    PrivilegeUiViewModel(application, gkdPrivilegeUiConfig)
