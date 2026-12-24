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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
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
        // v2.1.67：卡内次级面（搜索框 / 列表行 / 圆底按钮）改半透白，让光斑从下面透出
        card = Color(0xFFFFFFFF),
        cardBorder = Color(0xFFE4EEE8),
        sectionTitle = Color(0xFF047857),
        textHeading = Color(0xFF0C2015),
        textPrimary = Color(0xFF0C2015),
        textMetric = Color(0xFF183C31),
        textSecondary = Color(0xFF66796E),
        textTertiary = Color(0xFF7A8C82),
        accent = Color(0xFF059669),
        accentSoft = Color(0xFFE6F4EC),
        accentText = Color(0xFF047857),
        switchOnTrack = Color(0xFF34C759),
        switchOnThumb = Color(0xFFFFFFFF),
        switchOffTrack = Color(0xFFDEE2E9),
        switchOffThumb = Color(0xFFFFFFFF),
        divider = Color(0xFFEDF3EF),
        badgeBg = Color(0xFFE2F5EA),
        badgeText = Color(0xFF047857),
        neutralPillBg = Color(0xF2EAF2EC),
        neutralPillText = Color(0xFF45685C),
        actionPillBg = Color(0xFFE2F5EA),
        actionPillBorder = Color.Transparent,
        choicePillBg = Color(0xFFEEF2EF),
        choicePillText = Color(0xFF45685C),
        glassFill = Color(0x94FFFFFF),
        edgeTop = Color(0xFFFFFFFF),
        edgeBottom = Color(0x8CFFFFFF),
        warn = Color(0xFFB45309),
        glassC1 = Color(0x94FFFFFF),
        glassC2 = Color(0x4DFFFFFF),
        glassC3 = Color(0x75FFFFFF),
        glassRing1 = Color(0xE6FFFFFF),
        glassRing2 = Color(0x94FFFFFF),
        glassRing3 = Color(0x8AFFFFFF),
        glassRing4 = Color(0xBFFFFFFF),
        glassSpec1 = Color(0x57FFFFFF),
        glassSpec2 = Color(0x14FFFFFF),
        glassShadow = Color(0x800C2015),
        // v2.1.70 光斑减淡：v2.1.69 卡面改不透明后，光斑只在卡间隙露出，
        // 42%/35%/38% 的原透明度在间隙里成片发绿（用户实锤「颜色不太好」）；
        // 降到 28%/22%/26%，页面底色回到安静的浅绿白，绿意只做底衬。
        blob1 = Color(0x4710B981),
        blob2 = Color(0x382DD4BF),
        blob3 = Color(0x42059669),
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
        card = Color(0xFF1B2621),
        cardBorder = Color(0xFF2B3831),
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
        badgeBg = Color(0xFF173A30),
        badgeText = Color(0xFF3EDCAE),
        neutralPillBg = Color(0xEB1A2620),
        neutralPillText = Color(0xFFD9E7E1),
        actionPillBg = Color(0xFF17382E),
        actionPillBorder = Color.Transparent,
        choicePillBg = Color(0xFF2A352F),
        choicePillText = Color(0xFFD9E7E1),
        glassFill = Color(0xA91A382F),
        edgeTop = Color(0x70FFFFFF),
        edgeBottom = Color(0x3DFFFFFF),
        warn = Color(0xFFFBBF24),
        glassC1 = Color(0x9E18231D),
        glassC2 = Color(0x6B101814),
        glassC3 = Color(0x8516201B),
        glassRing1 = Color(0x54FFFFFF),
        glassRing2 = Color(0x22FFFFFF),
        glassRing3 = Color(0x1CFFFFFF),
        glassRing4 = Color(0x3DFFFFFF),
        glassSpec1 = Color(0x17FFFFFF),
        glassSpec2 = Color(0x08FFFFFF),
        glassShadow = Color(0xB3000000),
        blob1 = Color(0x2010B981),
        blob2 = Color(0x1B2DD4BF),
        blob3 = Color(0x1D059669),
        dialogFill = Color(0xFF1F2B25),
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
    /** v2.1.69 卡片投影降到 2dp：10dp 的彩色投影在实机上像一圈光晕，卡片看着像浮起的椭圆。 */
    val cardElevation = 2.dp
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
 * 原生规则 / 应用 / 白名单页的深浅色：与 H5「深色模式」共用同一份设置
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
                        // 实心圆盘占 68%，其余是 blur 过渡带
                        Brush.radialGradient(
                            colorStops = arrayOf(0f to color, 0.68f to color, 1f to Color.Transparent),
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
 * 卡片（v2.1.69 起为不透明实色面）。
 *
 * v2.1.67–68 用半透明白渐变 + 高光描边 + 顶部镜面提亮去模拟 H5 的玻璃卡面，
 * 但原生侧没有背景模糊：实机上卡内会透出一块方角色块，边界与内容边界重合
 * （用户截图逐像素复核：左右边界 = 内容左右边界；2.1.66 的不透明白卡没有）。
 * 现改为不透明实色 + 1dp 细描边 + 2dp 浅投影——一层干净的白色面板浮在页面底色上。
 * glassC* / glassRing* / glassSpec* 令牌保留未用，H5 侧的玻璃配方不受影响。
 */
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
            .shadow(ModuleSpace.cardElevation, shape)
            .background(c.card, shape)
            .border(1.dp, c.cardBorder, shape)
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
            .toggleable(value = local, enabled = enabled, role = Role.Switch) { v ->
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
                .graphicsLayer { translationX = 20.dp.toPx() * progress }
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

/**
 * 首页页头：大标题 + 一行副注 + 可选尾部动作（v2.1.67 起带页面标题，
 * 此前只有一行灰色副注、页面没有层级锚点）。
 */
@Composable
fun PageHeader(title: String, subtitle: String = "", trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Column(Modifier.padding(start = 4.dp, end = if (trailing == null) 0.dp else 4.dp, top = 6.dp, bottom = ModuleSpace.headerAfter)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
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

/**
 * 子页顶栏：圆形返回键 + 标题（居中）+ 可选尾部动作。
 * v2.1.68：自带状态栏内边距——此前各子页直接从屏幕顶边起排，标题压在状态栏下面
 * （用户截图实锤「修改订阅源」标题与时间重叠）。
 */
@Composable
fun SubpageBar(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val c = mc
    Spacer(Modifier.statusBarsPadding())
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, start = ModuleSpace.page, end = ModuleSpace.page).height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).glassClickable(CircleShape, c.card, c.cardBorder, role = Role.Button, onClick = onBack),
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
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = ModuleSpace.page).padding(bottom = 56.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = c.dialogFill, shadowElevation = 8.dp) {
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
                                    .clickable { (onDismissClick ?: onDismissRequest)() }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) { dismissButton() }
                        }
                        // v2.1.68：确认键按语义实色（H5 .btn-primary 品牌绿 / .btn-danger 红），白字
                        val confirmFill: Brush =
                            if (destructive) SolidColor(c.danger) else Brush.linearGradient(listOf(c.primaryC1, c.primaryC2))
                        Box(
                            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(50)).background(confirmFill)
                                .clickable(enabled = onConfirm != null) { onConfirm?.invoke() }
                                .padding(horizontal = 8.dp),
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
    Box(
        Modifier.size(40.dp).glassClickable(CircleShape, c.card, c.cardBorder, role = Role.Button, onClick = onClick),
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
    size: Dp = 36.dp,
    label: String? = null,
) {
    val c = mc
    Box(modifier.size(size).clip(RoundedCornerShape(10.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = c.accentText, modifier = Modifier.size(size * 0.56f))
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
    val shape = RoundedCornerShape(13.dp)
    val solid = c.actionPillBg
    val content = if (done || !primary) c.accentText else Color.White
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.45f }
            .pressedScaleLayer(interaction, 0.98f)
            .clip(shape)
            .background(if (primary && !done) Brush.linearGradient(listOf(c.primaryC1, c.primaryC2)) else SolidColor(solid), shape)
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
    Row(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(c.card, shape)
            .border(1.dp, c.cardBorder, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(18.dp))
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
            Box(Modifier.size(28.dp).clip(CircleShape).clickable(role = Role.Button, onClick = { onValueChange("") }), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Clear, contentDescription = "清除", tint = c.textTertiary, modifier = Modifier.size(18.dp))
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
