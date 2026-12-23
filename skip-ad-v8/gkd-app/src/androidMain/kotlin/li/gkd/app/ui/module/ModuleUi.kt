package li.gkd.app.ui.module

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 规则 / 应用模块共用设计系统。
 *
 * 结构与视觉令牌对齐参考实现（C17 口径：大圆角半透明卡片、绿字胶囊、底部锚定
 * 的双胶囊弹窗、52dp 胶囊开关），强调色沿用卫士品牌绿，保证与卫士其余页面一致。
 * 不引入新的第三方依赖：卡片的毛玻璃用半透明实底 + 上亮下暗的光边描边模拟。
 */
data class ModuleColors(
    val background: Color,
    val card: Color,
    val cardBorder: Color,
    val sectionTitle: Color,
    val textHeading: Color,
    val textPrimary: Color,
    val textMetric: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentText: Color,
    val switchOnTrack: Color,
    val switchOnThumb: Color,
    val switchOffTrack: Color,
    val switchOffThumb: Color,
    val divider: Color,
    val badgeBg: Color,
    val badgeText: Color,
    val neutralPillBg: Color,
    val neutralPillText: Color,
    val actionPillBg: Color,
    val actionPillBorder: Color,
    val choicePillBg: Color,
    val choicePillText: Color,
    val glassFill: Color,
    val edgeTop: Color,
    val edgeBottom: Color,
    val warn: Color,
)

/* v2.1.60 视觉令牌对齐 H5（:root）：规则/应用模块原为灰白系
 * 与 H5 首页/功能页（绿白系）割裂——用户实锤「模块间不一致」。
 * 此处为令牌层统一：两模块所有层级（列表/详情/弹层/磁贴行）一处改全局生效。
 * 对照 H5 style.css :root：bg #f7fbf8 / card #ffffff / line #eaf2ec /
 * ink #0c2015 / sub #66796e / brand #059669 / brand-deep #047857 /
 * brand-soft #e2f5ea / radius 18px；开关滑轨取 .slider 渐变中值。 */
private val LightColors =
    ModuleColors(
        background = Color(0xFFF7FBF8),
        card = Color(0xFFFFFFFF),
        cardBorder = Color(0xFFEAF2EC),
        sectionTitle = Color(0xFF047857),
        textHeading = Color(0xFF0C2015),
        textPrimary = Color(0xFF0C2015),
        textMetric = Color(0xFF183C31),
        textSecondary = Color(0xFF66796E),
        textTertiary = Color(0xFF7A8C82),
        accent = Color(0xFF059669),
        accentSoft = Color(0xFFE2F5EA),
        accentText = Color(0xFF047857),
        switchOnTrack = Color(0xFF059669),
        switchOnThumb = Color(0xFFFFFFFF),
        switchOffTrack = Color(0xFFDEE2E9),
        switchOffThumb = Color(0xFFFFFFFF),
        divider = Color(0xFFEAF2EC),
        badgeBg = Color(0xFFE2F5EA),
        badgeText = Color(0xFF047857),
        neutralPillBg = Color(0xFFEAF2EC),
        neutralPillText = Color(0xFF45685C),
        actionPillBg = Color(0x24059669),
        actionPillBorder = Color.Transparent,
        choicePillBg = Color(0xFFEBEEF1),
        choicePillText = Color(0xFF505962),
        glassFill = Color(0xB8FFFFFF),
        edgeTop = Color(0xFFFFFFFF),
        edgeBottom = Color(0x8CFFFFFF),
        warn = Color(0xFFB45309),
    )

/* v2.1.60 暗色对齐 H5 html[data-theme=dark] 底面（#141d18 面 / #22302a 边）。 */
private val DarkColors =
    ModuleColors(
        background = Color(0xFF141D18),
        card = Color(0xFF1A2620),
        cardBorder = Color(0xFF22302A),
        sectionTitle = Color(0xFF92D9BA),
        textHeading = Color(0xFFE4EDE8),
        textPrimary = Color(0xFFE4EDE8),
        textMetric = Color(0xFFDCE5E0),
        textSecondary = Color(0xFF9DB3A5),
        textTertiary = Color(0xFF7F958A),
        accent = Color(0xFF34D399),
        accentSoft = Color(0xFF122E26),
        accentText = Color(0xFF3EDCAE),
        switchOnTrack = Color(0xFF0E9F6E),
        switchOnThumb = Color(0xFFFFFFFF),
        switchOffTrack = Color(0xFF22302A),
        switchOffThumb = Color(0xFF5F7268),
        divider = Color(0xFF22302A),
        badgeBg = Color(0xFF122E26),
        badgeText = Color(0xFF3EDCAE),
        neutralPillBg = Color(0xFF1A2620),
        neutralPillText = Color(0xFFD9E7E1),
        actionPillBg = Color(0xFF24443B),
        actionPillBorder = Color(0xFF3B6658),
        choicePillBg = Color(0xFF34383E),
        choicePillText = Color(0xFFE0E4E9),
        glassFill = Color(0xA91A382F),
        edgeTop = Color(0x70FFFFFF),
        edgeBottom = Color(0x3DFFFFFF),
        warn = Color(0xFFFBBF24),
    )

val LocalModuleColors = compositionLocalOf { LightColors }

/** 便捷取色 */
val mc: ModuleColors
    @Composable get() = LocalModuleColors.current

/** 间距令牌 */
object ModuleSpace {
    val page = 16.dp
    val headerAfter = 20.dp
    val rulesGap = 10.dp
    val card = 16.dp
    val groupBefore = 22.dp
    val groupAfter = 8.dp
    /** v2.1.58 信息卡行内距（InfoRow）。 */
    val item = 14.dp
}

/** 动效令牌：通用曲线 + 带过冲的主角曲线；时长短、无固定拖尾。 */
object ModuleMotion {
    val fluid = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.9f, 0.15f, 1f)
    val emphasized = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    const val press = 140
    const val expand = 240
}

@Composable
fun ModuleTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) DarkColors else LightColors
    val scheme: ColorScheme =
        if (dark) {
            darkColorScheme(
                primary = c.accent,
                onPrimary = Color(0xFF06231B),
                background = c.background,
                onBackground = c.textPrimary,
                surface = c.card,
                onSurface = c.textPrimary,
                surfaceVariant = Color(0xFF23262B),
                onSurfaceVariant = c.textSecondary,
                outline = c.cardBorder,
                outlineVariant = c.divider,
            )
        } else {
            lightColorScheme(
                primary = c.accent,
                onPrimary = Color.White,
                background = c.background,
                onBackground = c.textPrimary,
                surface = c.card,
                onSurface = c.textPrimary,
                surfaceVariant = Color(0xFFF1F2F5),
                onSurfaceVariant = c.textSecondary,
                outline = c.cardBorder,
                outlineVariant = c.divider,
            )
        }
    CompositionLocalProvider(LocalModuleColors provides c) {
        MaterialTheme(
            colorScheme = scheme,
            typography =
                Typography(
                    headlineLarge = androidx.compose.ui.text.TextStyle(fontSize = 27.sp, fontWeight = FontWeight.Bold),
                    titleLarge = androidx.compose.ui.text.TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold),
                    titleMedium = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    bodyLarge = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                    bodyMedium = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                    bodySmall = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                ),
            content = content,
        )
    }
}

/**
 * 原生规则 / 应用页的深浅色：与 H5「深色模式」共用同一份设置
 * （webui_kv.uiDark：on=始终深色 / custom=自定义时段 / sys=跟随系统 / 空=始终浅色），
 * 保证从功能页进入原生页时明暗不跳变。
 */
fun resolveModuleDark(context: android.content.Context): Boolean {
    val kv = runCatching { context.getSharedPreferences("webui_kv", android.content.Context.MODE_PRIVATE) }.getOrNull()
    val mode = kv?.getString("uiDark", "") ?: ""
    return when (mode) {
        "on" -> true
        "custom" -> {
            val from = kv?.getString("uiDarkFrom", "19:00") ?: "19:00"
            val to = kv?.getString("uiDarkTo", "07:00") ?: "07:00"
            fun minutes(hm: String): Int? =
                runCatching {
                    val (h, m) = hm.split(":")
                    h.toInt() * 60 + m.toInt()
                }.getOrNull()
            val f = minutes(from)
            val t = minutes(to)
            val cal = java.util.Calendar.getInstance()
            val now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
            if (f == null || t == null) false else if (f <= t) now in f until t else now >= f || now < t
        }
        "sys" ->
            (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        else -> false
    }
}

/** 页面底色（与卡片半透明配合）。 */
@Composable
fun ModuleBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = mc
    Box(modifier.fillMaxSize().background(c.background)) { content() }
}

/** 大圆角卡片：半透明底 + 上亮下暗的光边描边。 */
@Composable
fun LSCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    radius: Dp = 18.dp, /* v2.1.60 对齐 H5 --radius 18px（原 22dp 偏大） */
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mc
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.glassFill, shape)
            .border(
                1.dp,
                Brush.verticalGradient(listOf(c.edgeTop, Color.Transparent, c.edgeBottom)),
                shape,
            )
            .padding(padding),
        content = content,
    )
}

/** 分组标题 + 一行副注。 */
@Composable
fun SectionHeader(title: String, hint: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.sectionTitle)
        if (hint != null) {
            Spacer(Modifier.width(7.dp))
            Text(hint, fontSize = 12.sp, color = c.textSecondary)
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** 设置行：标题 + 副标题 + 尾部控件，整行可点。 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = mc
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(), indication = ripple(), onClick = onClick)
                } else {
                    Modifier
                },
            ).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            it()
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.textHeading)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 12.sp, lineHeight = 18.sp, color = c.textSecondary)
            }
        }
        trailing?.invoke()
    }
}

/** 开关：先改本地状态让滑块立刻动，再回调写回数据。 */
@Composable
fun LSSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = mc
    var local by remember { androidx.compose.runtime.mutableStateOf(checked) }
    androidx.compose.runtime.LaunchedEffect(checked) { local = checked }
    Switch(
        checked = local,
        onCheckedChange = { v ->
            local = v
            onCheckedChange(v)
        },
        enabled = enabled,
        colors =
            SwitchDefaults.colors(
                checkedThumbColor = c.switchOnThumb,
                checkedTrackColor = c.switchOnTrack,
                checkedBorderColor = c.switchOnTrack,
                uncheckedThumbColor = c.switchOffThumb,
                uncheckedTrackColor = c.switchOffTrack,
                uncheckedBorderColor = c.switchOffTrack,
            ),
    )
}

/** 绿色药丸（可点）。 */
@Composable
fun GreenPill(text: String, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val c = mc
    Surface(
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(50),
        color = c.actionPillBg,
        border = BorderStroke(1.dp, c.actionPillBorder),
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = if (small) 14.dp else 18.dp, vertical = if (small) 6.dp else 8.dp),
            fontSize = if (small) 12.sp else 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) c.accentText else c.textTertiary,
        )
    }
}

/** 中性药丸（可点）。 */
@Composable
fun OutlinePill(text: String, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val c = mc
    Surface(
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(50),
        color = c.choicePillBg,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = if (small) 12.dp else 18.dp, vertical = if (small) 5.dp else 8.dp),
            fontSize = if (small) 12.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            color = c.choicePillText,
        )
    }
}

/** 小标签。 */
@Composable
fun TinyBadge(text: String, color: Color? = null, textColor: Color? = null) {
    val c = mc
    Surface(shape = RoundedCornerShape(6.dp), color = color ?: c.badgeBg) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = textColor ?: c.badgeText,
        )
    }
}

/** 顶部页面副标题。 */
@Composable
fun PageHeader(subtitle: String, trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Column(Modifier.padding(start = 4.dp, end = if (trailing == null) 0.dp else 4.dp, top = 8.dp, bottom = ModuleSpace.headerAfter)) {
        if (trailing != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { trailing() }
        }
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(subtitle, fontSize = 12.sp, color = c.textSecondary)
        }
    }
}

/** 子页顶栏：圆形返回键 + 标题（居中）+ 可选尾部动作。 */
@Composable
fun SubpageBar(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, start = ModuleSpace.page, end = ModuleSpace.page).height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(c.card).border(1.dp, c.cardBorder, CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.ArrowBack, contentDescription = "返回", tint = c.textPrimary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        if (trailing != null) trailing() else Spacer(Modifier.size(40.dp))
    }
}

/** 子页说明文字。 */
@Composable
fun SubpageIntro(text: String) {
    Text(text, modifier = Modifier.padding(top = 14.dp, bottom = 14.dp), fontSize = 12.sp, lineHeight = 18.sp, color = mc.textSecondary)
}

/** 分割线。 */
@Composable
fun LSHorizontalDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(mc.divider))
}

/** 可单选芯片。 */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = mc
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier =
            Modifier
                .clip(shape)
                .background(if (selected) c.actionPillBg else c.choicePillBg)
                .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) c.accentText else c.choicePillText,
        )
    }
}

/**
 * 全局弹窗：靠下不居中（手指够得到）、28dp 圆角、标题居中加粗、底部两个等宽
 * 48dp 胶囊——整颗胶囊都可点（取消灰、确认绿加粗）。
 */
@Composable
fun LsAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    onConfirm: (() -> Unit)? = null,
    onDismissClick: (() -> Unit)? = null,
) {
    val c = mc
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = ModuleSpace.page).padding(bottom = 56.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = c.card, shadowElevation = 8.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 22.dp, bottom = 16.dp)) {
                    title?.let {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { it() }
                        Spacer(Modifier.height(14.dp))
                    }
                    text?.invoke()
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (dismissButton != null) {
                            Box(
                                Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(50)).background(c.choicePillBg)
                                    .clickable { (onDismissClick ?: onDismissRequest)() },
                                contentAlignment = Alignment.Center,
                            ) { dismissButton() }
                        }
                        Box(
                            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(50)).background(c.actionPillBg)
                                .border(1.dp, c.actionPillBorder, RoundedCornerShape(50))
                                .clickable(enabled = onConfirm != null) { onConfirm?.invoke() },
                            contentAlignment = Alignment.Center,
                        ) { confirmButton() }
                    }
                }
            }
        }
    }
}

/** 圆形图标按钮（44dp 触控区，视觉 18dp 图标）。 */
@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val c = mc
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = tint ?: if (enabled) c.textSecondary else c.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 圆底筛选按钮（页面标题右侧）。 */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val c = mc
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(50)).background(c.card).border(1.dp, c.cardBorder, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = c.textPrimary, modifier = Modifier.size(22.dp))
    }
}

/** 下拉菜单：标题 / 可选项 / 分组开关，卡片底色、18dp 圆角。 */
@Composable
fun LsDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mc
    androidx.compose.material3.DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(18.dp),
        containerColor = c.card,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        Column(Modifier.padding(vertical = 6.dp), content = content)
    }
}

@Composable
fun LsMenuCaption(text: String) {
    Text(text, fontSize = 12.sp, color = mc.textSecondary, modifier = Modifier.padding(horizontal = ModuleSpace.page, vertical = 6.dp))
}

/** 菜单里的单选项：选中项打勾并着强调色。 */
@Composable
fun LsMenuChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = mc
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = ModuleSpace.page, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = if (selected) c.accentText else c.textPrimary, modifier = Modifier.weight(1f))
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.Check, contentDescription = null, tint = c.accentText, modifier = Modifier.size(18.dp))
        }
    }
}

/** 菜单里的多选项（右侧方框勾选）。 */
@Composable
fun LsMenuCheck(
    text: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val c = mc
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = ModuleSpace.page, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = c.textPrimary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors =
                androidx.compose.material3.CheckboxDefaults.colors(
                    checkedColor = c.accent,
                    uncheckedColor = c.textTertiary,
                    checkmarkColor = Color.White,
                ),
        )
    }
}

/** 居中的加载指示。 */
@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator(color = mc.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
    }
}

/** 页面内提示条（琥珀色，用于「全局开屏广告已关闭」这类需要用户注意的说明）。 */
@Composable
fun NoticeCard(text: String) {
    val c = mc
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.warn.copy(alpha = 0.12f))
            .border(1.dp, c.warn.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Text(text, fontSize = 12.5.sp, lineHeight = 19.sp, color = c.warn) }
}

/**
 * 应用图标：进程内 LRU 缓存；组合期只查内存，未命中在 IO 线程解码，
 * 不在组合线程读磁盘（列表滚动时每行都会调用）。
 */
object AppIconCache {
    private const val MAX = 160
    private val cache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean = size > MAX
    }

    fun getCached(pkg: String): ImageBitmap? = synchronized(cache) { cache[pkg] }

    suspend fun load(context: android.content.Context, pkg: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val pm: PackageManager = context.packageManager
                val drawable = pm.getApplicationIcon(pkg)
                val bmp: Bitmap? = (drawable as? BitmapDrawable)?.bitmap ?: run {
                    val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96
                    val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                        val canvas = android.graphics.Canvas(b)
                        drawable.setBounds(0, 0, w, h)
                        drawable.draw(canvas)
                    }
                }
                bmp?.asImageBitmap()
            }.getOrNull().also { synchronized(cache) { cache[pkg] = it } }
        }
}

@Composable
fun AppIcon(pkg: String, size: Dp = 40.dp, radius: Dp = 12.dp) {
    val context = LocalContext.current
    val c = mc
    var icon by remember(pkg) { androidx.compose.runtime.mutableStateOf(AppIconCache.getCached(pkg)) }
    if (icon == null) {
        androidx.compose.runtime.LaunchedEffect(pkg) {
            val loaded = AppIconCache.load(context, pkg)
            if (loaded != null) icon = loaded
        }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(radius)).background(c.neutralPillBg), contentAlignment = Alignment.Center) {
        val bmp = icon
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = pkg,
                modifier = Modifier.size(size - 6.dp).clip(RoundedCornerShape(radius - 2.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(pkg.take(1).uppercase(), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textTertiary)
        }
    }
}

/** 圆形图标按钮（列表行尾的同步 / 编辑 / 删除等）。 */
@Composable
fun CircleIconButton(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val c = mc
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (tint != null) tint else if (enabled) c.textSecondary else c.textTertiary, modifier = Modifier.size(18.dp))
    }
}
