package li.gkd.app.ui.module

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Shapes
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 规则 / 应用 / 白名单模块共用设计系统。
 *
 * v2.1.67 液态玻璃对齐 H5（style.css 液态玻璃段）：页面底色上铺三个静态绿色光斑
 * （.glass-bg 同位同色），卡片为 135° 半透明白渐变面（--lg-c1/2/3）+ 1dp 高光描边环
 * （.card::before）+ 顶部镜面提亮（.card::after）+ 柔和投影。光斑与卡面都是静态绘制，
 * 没有常驻动画（省电红线：毛玻璃 = 静态零动画）。
 * 不引入新的第三方依赖。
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
    /* ── v2.1.67 液态玻璃令牌（对照 H5 style.css）── */
    /** 卡面 135° 渐变三停：--lg-c1 / --lg-c2 / --lg-c3。 */
    val glassC1: Color,
    val glassC2: Color,
    val glassC3: Color,
    /** 1dp 高光描边环四停（.card::before 与底描边合成后的等效值）。 */
    val glassRing1: Color,
    val glassRing2: Color,
    val glassRing3: Color,
    val glassRing4: Color,
    /** 顶部镜面提亮两停（.card::after：0% → 22% → 42% 渐隐）。 */
    val glassSpec1: Color,
    val glassSpec2: Color,
    /** 卡片投影色（light: 墨绿 / dark: 黑）。 */
    val glassShadow: Color,
    /** 页面光斑三色（.glass-bg i:nth-child(1..3)，暗色按 H5 口径降到 30% 亮度）。 */
    val blob1: Color,
    val blob2: Color,
    val blob3: Color,
    /** 弹窗卡面（H5 --lg-dlg：不随通透度变化，遮罩上保持高不透）。 */
    val dialogFill: Color,
    /** v2.1.68 主按钮渐变两停（H5 .sync-btn：--brand → --brand-deep），深浅色同一组，白字对比稳定。 */
    val primaryC1: Color,
    val primaryC2: Color,
    /** v2.1.68 危险操作按钮底（H5 .btn-danger #DC2626）。 */
    val danger: Color,
    val dark: Boolean,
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
        // v2.1.72 卡面回归 DESIGN.md 液态玻璃：仅作为无渐变场合的回退底色
        card = Color(0xFFFFFFFF),
        // v2.1.72 对齐 H5 --line #eaf2ec（原 #E4EEE8 偏灰）
        cardBorder = Color(0xFFEAF2EC),
        sectionTitle = Color(0xFF047857),
        textHeading = Color(0xFF0C2015),
        textPrimary = Color(0xFF0C2015),
        textMetric = Color(0xFF183C31),
        textSecondary = Color(0xFF66796E),
        textTertiary = Color(0xFF7A8C82),
        accent = Color(0xFF059669),
        // v2.1.72 对齐 H5 --brand-soft #e2f5ea
        accentSoft = Color(0xFFE2F5EA),
        accentText = Color(0xFF047857),
        switchOnTrack = Color(0xFF34C759),
        switchOnThumb = Color(0xFFFFFFFF),
        switchOffTrack = Color(0xFFDEE2E9),
        switchOffThumb = Color(0xFFFFFFFF),
        divider = Color(0xFFEAF2EC),
        badgeBg = Color(0xFFE2F5EA),
        badgeText = Color(0xFF047857),
        neutralPillBg = Color(0xFFEFF5F1),
        neutralPillText = Color(0xFF45685C),
        actionPillBg = Color(0xFFE2F5EA),
        actionPillBorder = Color.Transparent,
        choicePillBg = Color(0xFFEEF2EF),
        choicePillText = Color(0xFF45685C),
        glassFill = Color(0x94FFFFFF),
        edgeTop = Color(0xFFFFFFFF),
        edgeBottom = Color(0x8CFFFFFF),
        warn = Color(0xFFB45309),
        // v2.1.72 玻璃卡面三停对齐 H5 --lg-c1/2/3（.58/.30/.46 白）
        glassC1 = Color(0x94FFFFFF),
        glassC2 = Color(0x4DFFFFFF),
        glassC3 = Color(0x75FFFFFF),
        // v2.1.72 高光描边环四停对齐 H5 .card::before（.80/.16/.06/.50 白）
        glassRing1 = Color(0xCCFFFFFF),
        glassRing2 = Color(0x29FFFFFF),
        glassRing3 = Color(0x0FFFFFFF),
        glassRing4 = Color(0x80FFFFFF),
        glassSpec1 = Color(0x57FFFFFF),
        glassSpec2 = Color(0x14FFFFFF),
        glassShadow = Color(0x800C2015),
        // v2.1.72 光斑与 H5 .glass-bg 同强度（H5 42/35/38%，径向模糊后略收一档）
        blob1 = Color(0x5210B981),
        blob2 = Color(0x422DD4BF),
        blob3 = Color(0x4A059669),
        dialogFill = Color(0xFFFFFFFF),
        primaryC1 = Color(0xFF059669),
        primaryC2 = Color(0xFF047857),
        danger = Color(0xFFDC2626),
        dark = false,
    )

/* v2.1.60 暗色对齐 H5 html[data-theme=dark] 底面；v2.1.67 底色与卡面渐变改按
 * H5 暗色液态玻璃口径（底 #101713，卡面 --lg-c1d/2d/3d）。 */
private val DarkColors =
    ModuleColors(
        background = Color(0xFF101713),
        // v2.1.72 对齐 H5 深色 --card #17211c / --line #26352e / --ink #e6efe9 / --sub #93a89b
        card = Color(0xFF17211C),
        cardBorder = Color(0xFF26352E),
        sectionTitle = Color(0xFF34D399),
        textHeading = Color(0xFFE6EFE9),
        textPrimary = Color(0xFFE6EFE9),
        textMetric = Color(0xFFDCE5E0),
        textSecondary = Color(0xFF93A89B),
        textTertiary = Color(0xFF7F958A),
        accent = Color(0xFF10B981),
        accentSoft = Color(0x2910B981),
        accentText = Color(0xFF34D399),
        switchOnTrack = Color(0xFF0E9F6E),
        switchOnThumb = Color(0xFFFFFFFF),
        switchOffTrack = Color(0xFF22302A),
        switchOffThumb = Color(0xFF5F7268),
        divider = Color(0xFF26352E),
        badgeBg = Color(0x2910B981),
        badgeText = Color(0xFF34D399),
        neutralPillBg = Color(0xFF1A2620),
        neutralPillText = Color(0xFFD9E7E1),
        actionPillBg = Color(0x2910B981),
        actionPillBorder = Color.Transparent,
        choicePillBg = Color(0xFF2A352F),
        choicePillText = Color(0xFFD9E7E1),
        glassFill = Color(0xA91A382F),
        edgeTop = Color(0x70FFFFFF),
        edgeBottom = Color(0x3DFFFFFF),
        warn = Color(0xFFF5A623),
        glassC1 = Color(0x9E18231D),
        glassC2 = Color(0x6B101814),
        glassC3 = Color(0x8516201B),
        glassRing1 = Color(0x54FFFFFF),
        glassRing2 = Color(0x21FFFFFF),
        glassRing3 = Color(0x12FFFFFF),
        glassRing4 = Color(0x3DFFFFFF),
        glassSpec1 = Color(0x17FFFFFF),
        glassSpec2 = Color(0x08FFFFFF),
        glassShadow = Color(0xB3000000),
        blob1 = Color(0x2010B981),
        blob2 = Color(0x1B2DD4BF),
        blob3 = Color(0x1D059669),
        dialogFill = Color(0xFF1A2620),
        primaryC1 = Color(0xFF059669),
        primaryC2 = Color(0xFF047857),
        danger = Color(0xFFDC2626),
        dark = true,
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
    /** v2.1.72 液态玻璃卡：4dp 低透明墨绿投影（H5 --shadow 两级折算），够浮起不晕开。 */
    val cardElevation = 4.dp
    /** v2.1.68 分组列表卡：行左右内距 / 上下内距（卡面自己不留内边距）。 */
    val rowH = 16.dp
    val rowV = 11.dp
    /** v2.1.68 分组标题与上一张卡片之间。 */
    val groupTop = 22.dp
}

/** 动效令牌：通用曲线 + 带过冲的主角曲线；时长短、无固定拖尾。 */
object ModuleMotion {
    val fluid = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.9f, 0.15f, 1f)
    val emphasized = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    const val press = 140
    const val expand = 240
    /** v2.1.67 页内切页：进场略长于退场（主角先到、配角让位）。 */
    const val pageEnter = 260
    const val pageExit = 170
}

@Composable
fun ModuleTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) DarkColors else LightColors
    /* v2.1.72 双端 Token 映射（DESIGN.md）：Compose ColorScheme 与 H5 :root 一一对应。
     * 特权重置页等依赖 MaterialTheme 的组件（Chip / Fab / Surface / TopAppBar）因此
     * 与原生模块页、H5 页得到同一组品牌绿、底面色与描边色，不再各自一套参数。
     * v2.1.73：补齐全部 surfaceContainer* / *Container 角色与 Shapes——
     * 特权服务页由 priv-kit 的 Material 组件承载，其状态卡、面板、Tab、弹窗全部读
     * 这些角色：surfaceContainerLow 配半透白/深色玻璃面（底下的液态光斑透出），
     * tertiaryContainer 映射品牌浅绿（运行中），errorContainer 映射危险浅底（停止/受限），
     * secondaryContainer 映射警示浅底（自动恢复提示），shape 走 DESIGN.md 四档圆角。 */
    val scheme: ColorScheme =
        if (dark) {
            darkColorScheme(
                primary = c.accent,
                onPrimary = Color(0xFF06231B),
                primaryContainer = Color(0x3310B981),
                onPrimaryContainer = c.accentText,
                secondary = c.accentText,
                onSecondary = Color(0xFF06231B),
                secondaryContainer = Color(0x33F5A623),
                onSecondaryContainer = Color(0xFFF5A623),
                tertiary = c.accent,
                onTertiary = Color(0xFF06231B),
                tertiaryContainer = Color(0x4010B981),
                onTertiaryContainer = c.accentText,
                background = c.background,
                onBackground = c.textPrimary,
                surface = c.card,
                onSurface = c.textPrimary,
                surfaceVariant = Color(0xFF1A2620),
                onSurfaceVariant = c.textSecondary,
                surfaceTint = c.accent,
                surfaceDim = Color(0xFF0C120F),
                surfaceBright = Color(0xFF1E2A24),
                surfaceContainerLowest = Color(0xFF0C120F),
                surfaceContainerLow = Color(0xCC18231D),
                surfaceContainer = Color(0xD91A2620),
                surfaceContainerHigh = Color(0xFA1F2B25),
                surfaceContainerHighest = Color(0xFF1A2620),
                outline = c.cardBorder,
                outlineVariant = c.divider,
                error = Color(0xFFF2555A),
                onError = Color.White,
                errorContainer = Color(0xFF3A2022),
                onErrorContainer = Color(0xFFFFB4B6),
                inverseSurface = Color(0xFFE6EFE9),
                inverseOnSurface = Color(0xFF17211C),
                inversePrimary = Color(0xFF059669),
                scrim = Color(0x99000000),
            )
        } else {
            lightColorScheme(
                primary = c.accent,
                onPrimary = Color.White,
                primaryContainer = c.accentSoft,
                onPrimaryContainer = c.accentText,
                secondary = c.accentText,
                onSecondary = Color.White,
                secondaryContainer = Color(0xFFFFF8EC),
                onSecondaryContainer = c.warn,
                tertiary = c.accent,
                onTertiary = Color.White,
                tertiaryContainer = Color(0xFFDDF5E8),
                onTertiaryContainer = c.accentText,
                background = c.background,
                onBackground = c.textPrimary,
                surface = c.card,
                onSurface = c.textPrimary,
                surfaceVariant = Color(0xFFF2F7F3),
                onSurfaceVariant = c.textSecondary,
                surfaceTint = c.accent,
                surfaceDim = Color(0xFFE8EFEA),
                surfaceBright = Color(0xFFFFFFFF),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xCCFFFFFF),
                surfaceContainer = Color(0xD9FFFFFF),
                surfaceContainerHigh = Color(0xF2FFFFFF),
                surfaceContainerHighest = Color(0xFFF2F7F3),
                outline = c.cardBorder,
                outlineVariant = c.divider,
                error = c.danger,
                onError = Color.White,
                errorContainer = Color(0xFFFDF3F2),
                onErrorContainer = Color(0xFFB91C1C),
                inverseSurface = c.textHeading,
                inverseOnSurface = Color.White,
                inversePrimary = Color(0xFF6EE7B7),
                scrim = Color(0x8C040C08),
            )
        }
    CompositionLocalProvider(LocalModuleColors provides c) {
        MaterialTheme(
            colorScheme = scheme,
            typography =
                Typography(
                    headlineLarge = androidx.compose.ui.text.TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp),
                    titleLarge = androidx.compose.ui.text.TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
                    titleMedium = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp),
                    titleSmall = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
                    bodyLarge = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 22.5.sp),
                    bodyMedium = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
                    bodySmall = androidx.compose.ui.text.TextStyle(fontSize = 11.5.sp, lineHeight = 16.sp),
                    labelLarge = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
                    labelMedium = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
                ),
            shapes =
                Shapes(
                    extraSmall = RoundedCornerShape(10.dp), // --radius-sm
                    small = RoundedCornerShape(14.dp), // --radius-md
                    medium = RoundedCornerShape(18.dp), // --radius-lg 卡片
                    large = RoundedCornerShape(22.dp), // --radius-xl 主卡/弹窗
                    extraLarge = RoundedCornerShape(22.dp),
                ),
            content = content,
        )
    }
}

/**
 * 读取 H5 `store.set` 写入 `webui_kv` 的字符串值。
 *
 * v2.1.74 修复（测试缺陷 D1）：H5 `store.set` 对所有值做 `JSON.stringify` 再
 * `kvSet`，所以 SharedPreferences 里实际存的是带引号的 `"on"` / `"\"19:00\""`；
 * 旧实现直接 `getString` 后按裸值比较，`"on"` 永远不等于 `on` → 原生页面恒为浅色，
 * 自定义时段的 `uiDarkFrom/uiDarkTo` 也因引号导致 `split(":")` 解析失败。
 * 这里统一按 JSON 字符串解码；同时兼容历史裸值（不带引号时原样返回）。
 */
private fun readKvString(raw: String?): String {
    val s = raw?.trim().orEmpty()
    if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
        return runCatching { org.json.JSONTokener(s).nextValue() as? String ?: s }.getOrDefault(s)
    }
    return s
}

/**
 * 原生规则 / 应用 / 白名单 / 特权服务页的深浅色：与 H5「深色模式」共用同一份设置
 * （webui_kv.uiDark：on=始终深色 / custom=自定义时段 / sys=跟随系统 / 空=始终浅色），
 * 保证从功能页进入原生页时明暗不跳变。
 */
fun resolveModuleDark(context: android.content.Context): Boolean {
    val kv = runCatching { context.getSharedPreferences("webui_kv", android.content.Context.MODE_PRIVATE) }.getOrNull()
    val mode = readKvString(kv?.getString("uiDark", ""))
    return when (mode) {
        "on" -> true
        "custom" -> {
            val from = readKvString(kv?.getString("uiDarkFrom", "19:00")).ifBlank { "19:00" }
            val to = readKvString(kv?.getString("uiDarkTo", "07:00")).ifBlank { "07:00" }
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

/**
 * v2.1.67 原生页的沉浸式状态栏 / 导航栏：图标明暗跟随卫士自己的深色设置
 * （默认的 auto 档只认系统夜间模式——「卫士深色 + 系统浅色」时状态栏图标是深色，
 * 压在深色页面上看不清）。窗口底色同步页面底色，避免主题里的浅色底在首帧透出。
 */
fun ComponentActivity.enableModuleEdgeToEdge(dark: Boolean) {
    // v2.1.69：改用 auto 样式。androidx.activity 1.13 的 SystemBarStyle.light 在
    // Android 10 及以上会把浅色遮罩（90% 白）直接设成状态栏背景色，绿色页面顶部
    // 因此被盖成一条白带（用户截图逐像素复核：状态栏区域 = 页面颜色叠 90% 白）。
    // auto 样式在 Android 10 及以上把状态栏 / 导航栏背景设为透明并关闭系统自动
    // 追加的对比度遮罩，页面底色铺到状态栏后面；图标明暗仍跟随卫士自己的深色设置。
    val style = SystemBarStyle.auto(ModuleLightScrim, ModuleDarkScrim) { dark }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable((if (dark) DarkColors else LightColors).background.toArgb()))
}

/** 与 androidx 官方 edge-to-edge 示例同值的系统栏 scrim（仅 API 26-28 生效）。 */
private const val ModuleLightScrim = 0xE6FFFFFF.toInt()
private const val ModuleDarkScrim = 0x801B1B1B.toInt()

/** 页面底色 + 三个静态光斑（与 H5 .glass-bg 同位同色；径向渐变表达 blur，零动画）。 */
@Composable
fun ModuleBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = mc
    Box(
        modifier
            .fillMaxSize()
            .background(c.background)
            .drawWithCache {
                val w = size.width
                val h = size.height
                // (圆心, 半径, 颜色)：H5 三个光斑按 340/300/380px + blur 66-88px 折算到屏宽比例
                val blobs =
                    listOf(
                        Triple(Offset(w * 0.18f, w * 0.20f), w * 0.64f, c.blob1),
                        Triple(Offset(w * 0.82f, h * 0.24f + w * 0.38f), w * 0.55f, c.blob2),
                        Triple(Offset(w * 0.65f, h - w * 0.13f), w * 0.71f, c.blob3),
                    )
                val brushes =
                    blobs.map { (center, radius, color) ->
                        // v2.1.72：两停硬边（68% 实心）在浅色底上会看出圆盘轮廓；改为
                        // 0 → 42%(62% 浓度) → 100% 透明的连续衰减，等效 H5 blur(66-88px) 的柔边。
                        Brush.radialGradient(
                            colorStops =
                                arrayOf(
                                    0f to color,
                                    0.42f to color.copy(alpha = color.alpha * 0.62f),
                                    0.72f to color.copy(alpha = color.alpha * 0.24f),
                                    1f to Color.Transparent,
                                ),
                            center = center,
                            radius = radius,
                        )
                    }
                onDrawBehind { brushes.forEach { drawRect(it) } }
            },
    ) { content() }
}

/** 卡片内的次级面（搜索框、列表行、圆底按钮）：裁形 + 半透实底 + 细描边。 */
fun Modifier.glassSurface(shape: Shape, fill: Color, border: Color): Modifier =
    this.clip(shape).background(fill, shape).border(1.dp, border, shape)

/**
 * 按压缩放层（对齐 H5 .card:active / .btn:active 的弹簧回弹）：只在按压期间动，
 * 松手回位。要放在裁形与底色之前——这样整颗元素（底色、描边、内容）一起缩放，
 * 并且不产生常驻动画。
 *
 * v2.1.70 弹簧调校：MediumBouncy（阻尼 0.5）的过冲接近 16%，回弹明显、拖尾偏长，
 * 快速连点时像「果冻晃」。降到 LowBouncy（阻尼 0.75，过冲 ~3%）：仍是弹簧的
 * 活手感，但 140ms 内收敛——按压反馈的推荐区间 100-160ms。
 */
@Composable
fun Modifier.pressedScaleLayer(
    interaction: MutableInteractionSource,
    pressedScale: Float = 0.97f,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by
        animateFloatAsState(
            targetValue = if (pressed) pressedScale else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
            label = "pressScale",
        )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 无底色的可点区域（设置行等）：缩放 + 涟漪，涟漪范围就是本元素的区域。 */
@Composable
fun Modifier.bouncyClickable(
    enabled: Boolean = true,
    role: Role? = null,
    pressedScale: Float = 0.97f,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .pressedScaleLayer(interaction, pressedScale)
        .clickable(interactionSource = interaction, indication = ripple(), enabled = enabled, role = role, onClick = onClick)
}

/**
 * 玻璃面 + 点击（搜索结果行、列表行、圆底按钮）：缩放层在最外，其次裁形 / 底色 / 描边，
 * 点击在最里——涟漪被裁进形状，按压时整行一起缩放。
 */
@Composable
fun Modifier.glassClickable(
    shape: Shape,
    fill: Color,
    border: Color,
    enabled: Boolean = true,
    role: Role? = null,
    pressedScale: Float = 0.985f,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .pressedScaleLayer(interaction, pressedScale)
        .glassSurface(shape, fill, border)
        .clickable(interactionSource = interaction, indication = ripple(), enabled = enabled, role = role, onClick = onClick)
}

/**
 * 按钮底面（H5 .btn 口径：13dp 圆角、实色底、无边框）：缩放层在最外、裁形与底色在内、
 * 点击在最里（涟漪不溢出圆角）。v2.1.68 起不再是全圆胶囊——页面上的小胶囊太多，
 * 一层层叠在玻璃卡上正是「层次堆叠」的来源。
 */
@Composable
private fun PillSurface(
    color: Color,
    border: Color?,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressedScaleLayer(interaction, 0.96f)
            .clip(shape)
            .background(color, shape)
            .then(if (border != null && border.alpha > 0f) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * 液态玻璃卡片（v2.1.72 重做，对齐 H5 `.card` + DESIGN.md）：
 * ① 135° 半透明白渐变三停（--lg-c1/2/3）——光斑层从卡面下透色，等效 H5 玻璃卡；
 * ② 1dp 渐变高光描边环（H5 .card::before 四停）；
 * ③ 顶部 160° 镜面提亮（H5 .card::after，0% → 22% → 42% 渐隐）；
 * ④ 墨绿低透明软投影（H5 --shadow 两级折算为 4dp 单层）。
 * 全部是静态绘制，无 backdrop 采样（模糊预算只给顶栏/弹窗），滚动零额外重采样。
 */
@Composable
fun LSCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    radius: Dp = 18.dp, /* 对齐 H5 --radius 18px */
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mc
    val shape = RoundedCornerShape(radius)
    val fill =
        Brush.linearGradient(
            0f to c.glassC1,
            0.46f to c.glassC2,
            1f to c.glassC3,
        )
    val ring =
        Brush.linearGradient(
            0f to c.glassRing1,
            0.38f to c.glassRing2,
            0.62f to c.glassRing3,
            1f to c.glassRing4,
        )
    val shadowTint = if (c.dark) Color(0x8C000000) else Color(0x290C2015)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(ModuleSpace.cardElevation, shape, clip = false, ambientColor = shadowTint, spotColor = shadowTint)
            .clip(shape)
            .background(fill, shape)
            .drawWithCache {
                // 160° 镜面高光：从左上角斜向衰减
                val spec =
                    Brush.linearGradient(
                        colorStops =
                            arrayOf(
                                0f to c.glassSpec1,
                                0.22f to c.glassSpec2,
                                0.42f to Color.Transparent,
                                1f to Color.Transparent,
                            ),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.32f + 1f, size.height),
                    )
                onDrawBehind { drawRect(spec) }
            }
            .border(1.dp, ring, shape)
            .padding(padding),
        content = content,
    )
}

/**
 * 分组标题（H5 .feat-group-title / .feat-group-hint 口径）：13sp 加粗墨色标题，
 * 副注另起一行放在标题下方，可换行——v2.1.67 把副注挤在标题右侧单行截断，
 * 「联网时自动同步，可更换或添加」只看得到半句。
 */
@Composable
fun SectionHeader(title: String, hint: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    // 上方留白比下方多：分组标题属于下一张卡，不属于上一张（H5 .feat-group-title 的上下外边距同理）
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading)
            if (!hint.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(hint, fontSize = 11.5.sp, lineHeight = 16.sp, color = c.textSecondary)
            }
        }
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
    val click =
        if (onClick != null) {
            Modifier.bouncyClickable(pressedScale = 0.985f, onClick = onClick)
        } else {
            Modifier
        }
    Row(
        Modifier
            .fillMaxWidth()
            .then(click)
            .padding(vertical = 10.dp),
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

/**
 * 开关（v2.1.69）：与 H5 `.switch` 同一款极简开关——48×28 轨道、22 球钮。
 * 此前用 Material3 的 Switch（52×32、纯色粗轨），比 H5 的大一圈也重一截。
 * 球钮位移只动 translation（合成层属性），松手按弹簧曲线回位。
 *
 * v2.1.70 两处调校：
 * - 弹簧：MediumBouncy（阻尼 0.5）拖尾 ~500ms，拨起来「飘」；降到 LowBouncy
 *   （阻尼 0.75）后 ~140ms 收敛、保留一丝弹性——开关是高频控件，响应要脆。
 * - 颜色：开启渐变从 iOS 绿（#20B848/#34C759/#42D666）换成品牌翠绿
 *   （#34D399/#10B981/#059669），与全站主色同族，不再「两种绿」。
 */
@Composable
fun LSSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    var local by remember { mutableStateOf(checked) }
    LaunchedEffect(checked) { local = checked }
    val progress by
        animateFloatAsState(
            targetValue = if (local) 1f else 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
            label = "switchThumb",
        )
    /* v2.1.73 按压微拉伸（对齐 H5 `.switch:active .slider::before { scaleX(1.12) }`）：
     * 按下时球钮横向鼓一点、纵向略压，松手 120ms 回弹——给「即将被拖动」的预期感。
     * 只动 scale（合成层），不改布局；一次点击仍只触发一次 onCheckedChange。 */
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressStretch by animateFloatAsState(targetValue = if (pressed) 1f else 0f, animationSpec = tween(120), label = "switchPress")
    val c = mc
    val off =
        if (c.dark) {
            listOf(Color(0xFF4B574F), Color(0xFF3C4841), Color(0xFF34403A))
        } else {
            listOf(Color(0xFFC9CED6), Color(0xFFDEE2E9), Color(0xFFE7EAF0))
        }
    val on = listOf(Color(0xFF34D399), Color(0xFF10B981), Color(0xFF059669))
    val track =
        Brush.verticalGradient(
            listOf(lerp(off[0], on[0], progress), lerp(off[1], on[1], progress), lerp(off[2], on[2], progress)),
        )
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp, 28.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .clip(CircleShape)
            .background(track)
            .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape)
            .toggleable(value = local, interactionSource = interaction, indication = null, enabled = enabled, role = Role.Switch) { v ->
                local = v
                onCheckedChange(v)
            },
    ) {
        // 状态标记：关 = 右侧灰色圆环，开 = 左侧白色短竖条
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = 31.dp)
                .size(7.dp)
                .graphicsLayer { alpha = 1f - progress }
                .border(1.5.dp, Color(0xFF8A909C), CircleShape),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = 10.dp)
                .size(5.dp, 12.dp)
                .graphicsLayer { alpha = progress }
                .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(3.dp)),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 3.dp)
                .size(22.dp)
                .graphicsLayer {
                    translationX = 20.dp.toPx() * progress
                    scaleX = 1f + 0.12f * pressStretch
                    scaleY = 1f - 0.04f * pressStretch
                }
                .shadow(3.dp, CircleShape)
                .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFF7F8FA), Color(0xFFE6E9F0))), CircleShape),
        )
    }
}

/** 绿色浅底药丸（可点）。 */
@Composable
fun GreenPill(text: String, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val c = mc
    PillSurface(color = c.actionPillBg, border = c.actionPillBorder, enabled = enabled, onClick = onClick) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = if (small) 14.dp else 18.dp, vertical = if (small) 6.dp else 8.dp),
            fontSize = if (small) 12.sp else 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) c.accentText else c.textTertiary,
        )
    }
}

/** 品牌绿实底药丸（主操作：检查更新 / 保存 / 添加）。 */
@Composable
fun PrimaryPill(text: String, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val c = mc
    PillSurface(color = if (enabled) c.accent else c.choicePillBg, border = null, enabled = enabled, onClick = onClick) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = if (small) 14.dp else 18.dp, vertical = if (small) 6.dp else 8.dp),
            fontSize = if (small) 12.sp else 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) Color.White else c.textTertiary,
        )
    }
}

/** 中性药丸（可点）。 */
@Composable
fun OutlinePill(text: String, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    val c = mc
    PillSurface(color = c.choicePillBg, border = null, enabled = enabled, onClick = onClick) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = if (small) 12.dp else 18.dp, vertical = if (small) 5.dp else 8.dp),
            fontSize = if (small) 12.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) c.choicePillText else c.textTertiary,
        )
    }
}

/** 小标签（v2.1.72 对齐 H5 徽标口径：胶囊形、11sp / 700、6×2 内距）。 */
@Composable
fun TinyBadge(text: String, color: Color? = null, textColor: Color? = null) {
    val c = mc
    Surface(shape = RoundedCornerShape(50), color = color ?: c.badgeBg) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
            color = textColor ?: c.badgeText,
        )
    }
}

/**
 * 首页页头：大标题 + 一行副注 + 可选尾部动作（v2.1.67 起带页面标题，
 * 此前只有一行灰色副注、页面没有层级锚点）。
 */
@Composable
fun PageHeader(title: String, subtitle: String = "", trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Column(Modifier.padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = ModuleSpace.headerAfter)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                fontSize = 24.sp,
                lineHeight = 31.sp,
                fontWeight = FontWeight.Bold,
                color = c.textHeading,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, fontSize = 12.5.sp, lineHeight = 18.sp, color = c.textSecondary)
        }
    }
}

/** 当前应用版本名（原生顶栏右侧版本胶囊，与 H5 .ver-chip 同款）。 */
@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    }
}

/**
 * 原生模块顶栏（v2.1.72，对齐 H5 `.topbar`）：
 * 液态玻璃条（浅色 rgba(242,247,243,.86) / 深色 rgba(12,18,15,.88)）+ 品牌盾牌标识 +
 * 页面标题 + 右侧版本胶囊与操作钮，顶部内缘一条白色 rim 内发光（H5 同款）。
 * 原生页与 H5 页并排时顶部结构一致：左边同一个 logo，右边同一个版本胶囊。
 */
@Composable
fun ModuleTopBar(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = mc
    val version = rememberVersionName()
    val fill = if (c.dark) Color(0xE00C120F) else Color(0xDBF2F7F3)
    val rim = if (c.dark) Color(0x3AFFFFFF) else Color(0x8CFFFFFF)
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(fill)
                .drawWithCache {
                    val bar = Brush.verticalGradient(0f to rim, 0.22f to Color.Transparent)
                    onDrawBehind { drawRect(bar) }
                },
        ) {
            Spacer(Modifier.statusBarsPadding())
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 品牌标识：品牌绿圆角方块 + 白色盾牌（对应 H5 #brand-logo）
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            Brush.linearGradient(
                                if (c.dark) listOf(Color(0xFF34D399), Color(0xFF10B981)) else listOf(Color(0xFF10B981), Color(0xFF059669)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Shield, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, fontSize = 11.5.sp, lineHeight = 15.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                trailing?.invoke()
                if (trailing != null) Spacer(Modifier.width(6.dp))
                if (version.isNotBlank()) {
                    // 与 H5 .ver-chip 同款：品牌浅底胶囊 + 深绿版本号
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(c.accentSoft).padding(horizontal = 9.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("v$version", fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = c.accentText)
                    }
                }
            }
        }
        // 底缘细线：顶栏与滚动内容的分界
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider.copy(alpha = if (c.dark) 0.6f else 0.8f)))
    }
}

/**
 * 子页顶栏（v2.1.72 液态玻璃版，对齐 H5 `.topbar` + `.feat-head`）：
 * 玻璃条 + 圆形返回键（品牌浅底）+ 17sp 标题靠左 + 尾部动作。
 * 自带状态栏内边距；固定在页面最上方，与主页面 ModuleTopBar 同一材质。
 */
@Composable
fun SubpageBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = mc
    val fill = if (c.dark) Color(0xE00C120F) else Color(0xDBF2F7F3)
    val rim = if (c.dark) Color(0x3AFFFFFF) else Color(0x8CFFFFFF)
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(fill)
                .drawWithCache {
                    val bar = Brush.verticalGradient(0f to rim, 0.22f to Color.Transparent)
                    onDrawBehind { drawRect(bar) }
                },
        ) {
            Spacer(Modifier.statusBarsPadding())
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = ModuleSpace.page, top = 8.dp, bottom = 8.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(c.accentSoft).bouncyClickable(pressedScale = 0.94f, role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = "返回", tint = c.accentText, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = c.textHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, fontSize = 11.5.sp, lineHeight = 15.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                trailing?.invoke()
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider.copy(alpha = if (c.dark) 0.6f else 0.8f)))
    }
}

/** 子页说明文字。 */
@Composable
fun SubpageIntro(text: String) {
    Text(text, modifier = Modifier.padding(horizontal = 4.dp), fontSize = 12.5.sp, lineHeight = 19.sp, color = mc.textSecondary)
}

/** 分隔线：卡内通栏细线（H5 .switch-row 的 border-top）；[inset] 让两端各缩进一点，不贴圆角。 */
@Composable
fun LSHorizontalDivider(inset: Dp = 0.dp) {
    Box(Modifier.fillMaxWidth().padding(horizontal = inset).height(1.dp).background(mc.divider))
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
                .glassClickable(shape, if (selected) c.actionPillBg else c.choicePillBg, Color.Transparent, enabled = enabled, role = Role.RadioButton, onClick = onClick)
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
 * 弹窗：靠下不居中（手指够得到）、28dp 圆角、标题居中加粗、底部两个等宽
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
    destructive: Boolean = false,
) {
    val c = mc
    /* v2.1.72 弹入：0.94 → 1 带轻微回弹 + 淡入（只动合成层属性）。
     * v2.1.73 补退场（ui-motion 弹窗与菜单）：取消/点遮罩/返回键先 150ms 缩回 0.96
     * 并淡出，再通知调用方关窗——打开与关闭路径对称，不再硬消失；
     * 确认键不延迟业务动作（立即执行 onConfirm），避免为动效拖慢真实操作。 */
    var entered by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val dismissScope = rememberCoroutineScope()
    fun dismissWithAnimation(action: () -> Unit) {
        if (leaving) return
        leaving = true
        dismissScope.launch {
            delay(160)
            action()
        }
    }
    LaunchedEffect(Unit) { entered = true }
    val settled = entered && !leaving
    val pop by animateFloatAsState(
        targetValue = if (settled) 1f else (if (leaving) 0.96f else 0.94f),
        animationSpec =
            if (leaving) {
                tween(150, easing = ModuleMotion.emphasized)
            } else {
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium)
            },
        label = "dlgPop",
    )
    val fade by animateFloatAsState(targetValue = if (settled) 1f else 0f, animationSpec = tween(150), label = "dlgFade")
    val shape = RoundedCornerShape(22.dp)
    val dlgFill = Brush.linearGradient(0f to c.dialogFill.copy(alpha = 0.96f), 1f to c.dialogFill.copy(alpha = 0.9f))
    val ring = Brush.linearGradient(0f to c.glassRing1, 0.5f to c.glassRing4.copy(alpha = 0.35f), 1f to c.glassRing4)
    Dialog(
        onDismissRequest = { dismissWithAnimation(onDismissRequest) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = ModuleSpace.page).padding(bottom = 56.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .graphicsLayer {
                        scaleX = pop
                        scaleY = pop
                        alpha = fade
                    }
                    .shadow(12.dp, shape, clip = false, ambientColor = c.glassShadow, spotColor = c.glassShadow)
                    .clip(shape)
                    .background(dlgFill, shape)
                    .drawWithCache {
                        val spec =
                            Brush.linearGradient(
                                colorStops = arrayOf(0f to c.glassSpec1, 0.22f to c.glassSpec2, 0.42f to Color.Transparent, 1f to Color.Transparent),
                                start = Offset.Zero,
                                end = Offset(size.width * 0.32f + 1f, size.height),
                            )
                        onDrawBehind { drawRect(spec) }
                    }
                    .border(1.dp, ring, shape)
                    .padding(horizontal = 20.dp)
                    .padding(top = 22.dp, bottom = 16.dp),
            ) {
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
                                .bouncyClickable(pressedScale = 0.97f, role = Role.Button) { dismissWithAnimation(onDismissClick ?: onDismissRequest) }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { dismissButton() }
                    }
                    // 确认键按语义实色（H5 .btn-primary 品牌绿 / .btn-danger 红），白字 + 顶部内高光
                    val confirmFill: Brush =
                        if (destructive) {
                            SolidColor(c.danger)
                        } else {
                            Brush.linearGradient(listOf(Color(0xFF10B981), c.primaryC1, c.primaryC2))
                        }
                    Box(
                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(50)).background(confirmFill)
                            .drawWithCache {
                                val rim = Brush.verticalGradient(0f to Color(0x33FFFFFF), 0.46f to Color(0x00FFFFFF))
                                onDrawBehind { drawRect(rim) }
                            }
                            .bouncyClickable(enabled = onConfirm != null, pressedScale = 0.97f, role = Role.Button) { onConfirm?.invoke() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { confirmButton() }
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
        Modifier.size(44.dp).clip(CircleShape).bouncyClickable(enabled = enabled, role = Role.Button, onClick = onClick),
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
    // v2.1.72：玻璃圆钮——品牌浅底 + 深绿图标，和 H5 .feat-ico / 顶栏圆钮同族
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(c.accentSoft).bouncyClickable(pressedScale = 0.94f, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = c.accentText, modifier = Modifier.size(20.dp))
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
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(18.dp),
        containerColor = c.dialogFill,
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
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(role = Role.RadioButton, onClick = onClick)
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
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = ModuleSpace.page, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = c.textPrimary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors =
                CheckboxDefaults.colors(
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
        CircularProgressIndicator(color = mc.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
    }
}

/**
 * 列表加载占位（v2.1.69）：与真实行同构的灰色块，而不是一个孤零零的转圈。
 * 静态绘制，不带闪烁动画（省电红线）。
 */
@Composable
fun SkeletonRows(modifier: Modifier = Modifier, count: Int = 4) {
    val c = mc
    val block = c.neutralPillBg
    Column(modifier.fillMaxWidth()) {
        repeat(count) { index ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = ModuleSpace.rowH, vertical = ModuleSpace.rowV),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(block))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.38f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(block))
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.fillMaxWidth(0.62f).height(11.dp).clip(RoundedCornerShape(5.dp)).background(block))
                }
            }
            if (index < count - 1) LSHorizontalDivider(ModuleSpace.rowH)
        }
    }
}

/** 页面内提示条（琥珀色，用于「全局开屏广告已关闭」这类需要用户注意的说明）。 */
@Composable
fun NoticeCard(text: String) {
    val c = mc
    // v2.1.68：卡内提示不再套一层琥珀描边小卡（玻璃上叠玻璃），只留警示色圆点 + 文字
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(c.warn))
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 12.5.sp, lineHeight = 19.sp, color = c.warn)
    }
}

/**
 * 应用图标：进程内 LRU 缓存；组合期只查内存，未命中在 IO 线程解码，
 * 不在组合线程读磁盘（列表滚动时每行都会调用）。
 *
 * v2.1.67：位图统一压到 [MAX_EDGE] 以内。应用图标原始位图在高清屏上可达 324-432px，
 * 160 个缓存上限最坏要占 60MB+；行内只画 32-58dp，压到 192px 后单张 ≤147KB，
 * 列表滚动更顺、内存更省（白名单页同用这一份缓存）。
 */
object AppIconCache {
    private const val MAX = 160
    private const val MAX_EDGE = 192
    private val cache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>): Boolean = size > MAX
    }

    fun getCached(pkg: String): ImageBitmap? = synchronized(cache) { cache[pkg] }

    suspend fun load(context: android.content.Context, pkg: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val pm: PackageManager = context.packageManager
                val drawable = pm.getApplicationIcon(pkg)
                val source = (drawable as? BitmapDrawable)?.bitmap
                val bmp: Bitmap? =
                    if (source != null) {
                        if (source.width <= MAX_EDGE && source.height <= MAX_EDGE) {
                            source
                        } else {
                            val ratio = MAX_EDGE.toFloat() / maxOf(source.width, source.height)
                            Bitmap.createScaledBitmap(source, (source.width * ratio).toInt().coerceAtLeast(1), (source.height * ratio).toInt().coerceAtLeast(1), true)
                        }
                    } else {
                        val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96
                        val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96
                        val ratio = minOf(1f, MAX_EDGE.toFloat() / maxOf(w, h))
                        val bw = (w * ratio).toInt().coerceAtLeast(1)
                        val bh = (h * ratio).toInt().coerceAtLeast(1)
                        Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { b ->
                            drawable.setBounds(0, 0, bw, bh)
                            drawable.draw(Canvas(b))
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
        LaunchedEffect(pkg) {
            val loaded = AppIconCache.load(context, pkg)
            if (loaded != null) icon = loaded
        }
    }
    // v2.1.68：图标铺满圆角方块。此前图标缩进 3dp 垫在一块浅灰绿底上，列表里像一格格小盒子。
    val shape = RoundedCornerShape(radius)
    Box(Modifier.size(size).clip(shape).background(c.neutralPillBg), contentAlignment = Alignment.Center) {
        val bmp = icon
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = pkg,
                modifier = Modifier.fillMaxSize().clip(shape),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(pkg.take(1).uppercase(), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textTertiary)
        }
    }
}

/* ═══════════ v2.1.68 分组列表组件（对应 H5 .feat-ico / .btn / .sw-* 口径）═══════════
 * 设计原则（Apple Liquid Glass 使用指引 + Haze / Compose 玻璃效果实践）：
 * 1. 玻璃只做「浮在内容之上的容器」——一个分组 = 一张玻璃卡，卡内不再出现第二层玻璃；
 * 2. 卡内只放：文字、实色图标底块、实色按钮、开关、通栏细线；
 * 3. 同类条目合并进一张卡用细线分隔，不再一条一张卡。
 * ═════════════════════════════════════════════════════════════════════════════════ */

/** 图标底块（H5 .feat-ico）：浅绿实色、12dp 圆角、深绿图标，没有描边和投影。 */
@Composable
fun IconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    label: String? = null,
) {
    val c = mc
    Box(modifier.size(size).clip(RoundedCornerShape(12.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = c.accentText, modifier = Modifier.size(size * 0.52f))
    }
}

/** 首字底块：订阅源这类没有图标的对象，用名称首字做锚点。 */
@Composable
fun LetterTile(text: String, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val c = mc
    Box(modifier.size(size).clip(RoundedCornerShape(12.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
        Text(text.take(1).ifBlank { "?" }, fontSize = (size.value * 0.43f).sp, fontWeight = FontWeight.Bold, color = c.accentText)
    }
}

/** 统计数字（不加底块）：大数字 + 小标签，一行并排放两三个。 */
@Composable
fun StatNumber(value: String, label: String, modifier: Modifier = Modifier) {
    val c = mc
    Column(modifier) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.textMetric, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = c.textTertiary, maxLines = 1)
    }
}

/**
 * 页面按钮（H5 .btn 口径：13dp 圆角、实色底、700 字重）。
 * primary = 品牌绿渐变实底白字（.sync-btn），否则浅绿实底深绿字（.btn-ghost）。
 */
@Composable
fun ModuleButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    done: Boolean = false,
    onClick: () -> Unit,
) {
    val c = mc
    // v2.1.72 对齐 H5 `.btn` / `.sync-btn`：14dp 圆角、46dp 高、品牌绿 160° 渐变 + 顶部内高光
    val shape = RoundedCornerShape(14.dp)
    val solid = c.actionPillBg
    val content = if (done || !primary) c.accentText else Color.White
    val interaction = remember { MutableInteractionSource() }
    val shadowTint = if (primary && !done) c.accent.copy(alpha = 0.45f) else Color.Transparent
    Row(
        modifier
            .heightIn(min = 46.dp)
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.5f }
            .then(if (primary && !done) Modifier.shadow(6.dp, shape, clip = false, ambientColor = shadowTint, spotColor = shadowTint) else Modifier)
            .pressedScaleLayer(interaction, 0.97f)
            .clip(shape)
            .background(
                if (primary && !done) {
                    Brush.linearGradient(0f to Color(0xFF10B981), 0.5f to c.primaryC1, 1f to c.primaryC2)
                } else {
                    SolidColor(solid)
                },
                shape,
            )
            .drawWithCache {
                if (primary && !done) {
                    val rim = Brush.verticalGradient(0f to Color(0x3DFFFFFF), 0.46f to Color(0x00FFFFFF))
                    onDrawBehind { drawRect(rim) }
                } else {
                    onDrawBehind {}
                }
            }
            .clickable(interactionSource = interaction, indication = ripple(), enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            busy -> {
                CircularProgressIndicator(color = content, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text("检查中…", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = content)
            }
            done -> {
                Icon(Icons.Filled.TaskAlt, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("已更新", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = content)
            }
            else -> Text(text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = content, maxLines = 1)
        }
    }
}

/**
 * 文字操作（图标 + 文字，44dp 高命中区）：列表行内的「同步 / 修改 / 删除」。
 * v2.1.68 用来替换行尾的小胶囊和圆形图标钮——一排带底色的小控件叠在卡片上最显零碎。
 */
@Composable
fun TextAction(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val c = mc
    val tint =
        when {
            !enabled -> c.textTertiary
            danger -> c.warn
            accent -> c.accentText
            else -> c.textPrimary
        }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .bouncyClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 1)
    }
}

/** 搜索框：实底圆角输入框（应用列表 / 局部关闭 / 添加应用共用一个）。 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索应用名或包名",
) {
    val c = mc
    val shape = RoundedCornerShape(14.dp)
    // v2.1.72 玻璃输入框：半透白渐变面 + 白色描边环 + 内缘高光，与卡片同一材质族
    val fill = Brush.linearGradient(0f to c.glassC1, 0.55f to c.glassC3, 1f to c.glassC3)
    val border = Brush.linearGradient(0f to c.glassRing1.copy(alpha = 0.55f), 1f to c.glassRing4.copy(alpha = 0.4f))
    Row(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = c.accentText.copy(alpha = 0.75f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, fontSize = 14.sp, color = c.textTertiary)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = c.textPrimary),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(28.dp).clip(CircleShape).background(c.accentSoft).clickable(role = Role.Button, onClick = { onValueChange("") }), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Clear, contentDescription = "清除", tint = c.accentText, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** 分组块（v2.1.68）：分组标题 + 紧随的一张玻璃卡。卡内无内边距，行自己留边，细线才能通栏。 */
@Composable
fun GroupCard(
    title: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        SectionHeader(title, hint)
        Spacer(Modifier.height(8.dp))
        LSCard(content = content)
    }
}

/** 键值行（应用详情信息卡）：左标签右值，不再给每一行套底色。 */
@Composable
fun KeyValueRow(label: String, value: String) {
    val c = mc
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 13.sp, lineHeight = 19.sp, color = c.textSecondary, modifier = Modifier.width(72.dp))
        Text(
            value,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 圆形图标按钮（列表行尾的同步 / 编辑 / 删除等）。 */
@Composable
fun CircleIconButton(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val c = mc
    Box(
        Modifier.size(36.dp).clip(CircleShape).bouncyClickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (tint != null) tint else if (enabled) c.textSecondary else c.textTertiary, modifier = Modifier.size(18.dp))
    }
}

/* ═══════════ v2.1.72 双端统一：液态玻璃页面骨架组件（规则 / 应用 / 白名单共用）═══════════ */

/**
 * 页面主卡（对齐 H5 `.hero-card`，22dp 大圆角 + 白→浅绿 160° 渐变 + 浅绿描边）：
 * 规则页顶部「订阅 + 战绩」、空状态主卡用它，一屏只有这一张比普通卡片「高一阶」。
 */
@Composable
fun ModuleHero(
    modifier: Modifier = Modifier,
    padding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = mc
    val shape = RoundedCornerShape(22.dp)
    val fill =
        if (c.dark) {
            Brush.linearGradient(0f to Color(0xFF182A20), 1f to Color(0xFF10231A))
        } else {
            Brush.linearGradient(0f to Color(0xFFFFFFFF), 1f to Color(0xFFE8F8EE))
        }
    val border = if (c.dark) Color(0xFF1F4A36) else Color(0xFFBCE6CD)
    val shadowTint = if (c.dark) Color(0x8C000000) else Color(0x240C2015)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(ModuleSpace.cardElevation + 2.dp, shape, clip = false, ambientColor = shadowTint, spotColor = shadowTint)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, border, shape)
            .padding(padding),
        content = content,
    )
}

/** 战绩数字（对齐 H5 `.stats-card .stat`：24sp / 800 / 品牌深绿，下方 12sp 辅助标签）。 */
@Composable
fun HeroStat(value: String, label: String, modifier: Modifier = Modifier) {
    val c = mc
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold, color = c.accentText, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSecondary, maxLines = 1)
    }
}

/** 战绩栏里的细竖线（H5 `.stat + .stat { border-left }`）。 */
@Composable
fun StatDivider(height: Dp = 30.dp) {
    Box(Modifier.width(1.dp).height(height).background(mc.divider))
}

/**
 * 分组列表的单行玻璃底（v2.1.72）：一整组应用行拼成一张连续玻璃面板——
 * 首行圆上角、末行圆下角、中间行方角，背后是同一张渐变面，视觉上就是一张被行切开的
 * 液态玻璃卡，但每行独立布局，长列表不整卡重组也不整卡重绘（性能优先于装饰）。
 */
@Composable
fun GlassRowFrame(
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    role: Role? = null,
    content: @Composable () -> Unit,
) {
    val c = mc
    val r = 18.dp
    val shape =
        RoundedCornerShape(
            topStart = if (first) r else 0.dp,
            topEnd = if (first) r else 0.dp,
            bottomStart = if (last) r else 0.dp,
            bottomEnd = if (last) r else 0.dp,
        )
    val fill = Brush.linearGradient(0f to c.glassC1, 0.5f to c.glassC2, 1f to c.glassC3)
    val base =
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill, shape)
            .then(
                if (first) {
                    Modifier.border(
                        1.dp,
                        Brush.linearGradient(0f to c.glassRing1, 0.4f to c.glassRing2, 1f to c.glassRing4),
                        shape,
                    )
                } else {
                    Modifier
                },
            )
    Box(
        if (onClick != null) base.bouncyClickable(role = role, onClick = onClick) else base,
    ) { content() }
}

/** 分组行之间的内缩细线（与卡内 LSHorizontalDivider 同色同高）。 */
@Composable
fun GlassRowDivider(inset: Dp = ModuleSpace.rowH) {
    Box(Modifier.fillMaxWidth().padding(horizontal = inset).height(1.dp).background(mc.divider))
}

/**
 * 空状态（v2.1.72 统一版）：品牌浅底图标块 + 15sp 标题 + 12.5sp 说明 + 可选唯一下一步按钮。
 * 应用 / 白名单 / 搜索无结果 / 快照空态统一走这一个组件，不再各页各写一套。
 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = mc
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(18.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.accentText, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textHeading, textAlign = TextAlign.Center)
        Spacer(Modifier.height(5.dp))
        Text(text, fontSize = 12.5.sp, lineHeight = 19.sp, color = c.textSecondary, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            ModuleButton(actionText, primary = true, modifier = Modifier.widthIn(min = 168.dp), onClick = onAction)
        }
    }
}

/**
 * 原生页活动切换淡入淡出（v2.1.72 页面切换顺滑轮）：
 * H5 与原生模块页互跳此前走系统默认转场，中低端机上会看到一帧黑白闪；
 * 进出一律短淡入淡出（200ms，系统动画缩放为 0 时系统自动跳过），只动窗口合成层。
 */
fun ComponentActivity.enableModuleWindowTransition() {
    @Suppress("DEPRECATION")
    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
}

/** 原生页 finish 时同步给退出转场（配合 enableModuleWindowTransition）。 */
fun ComponentActivity.finishWithModuleTransition() {
    finish()
    @Suppress("DEPRECATION")
    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
}
