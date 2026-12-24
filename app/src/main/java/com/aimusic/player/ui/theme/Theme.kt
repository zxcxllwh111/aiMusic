package com.aimusic.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.aimusic.player.data.repository.AccentColor
import com.aimusic.player.data.repository.PlayerStyle

/**
 * 主题档位：跟随系统 / 深色 / 纯黑 OLED / 亮色。
 *
 * 持久化里存的是 [name]，数据层另有一份白名单 `SettingsRepository.THEME_MODE_KEYS`，
 * 两边必须保持一致（单测会断言）。
 */
enum class ThemeMode(val label: String) {
    /** 跟随系统深浅色 */
    SYSTEM("跟随系统"),
    /** 默认档：近黑底 + 品牌红，保持原有观感 */
    DARK("深色"),
    /** 纯黑 OLED：背景纯黑，省电 */
    OLED("纯黑"),
    LIGHT("亮色"),
    ;

    /** 结合系统深浅色算出这次到底是不是深色底 */
    fun resolveDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        DARK, OLED -> true
        LIGHT -> false
    }

    companion object {
        /** 不认识的键（更老的版本、手改过的配置）落回默认档，不抛异常 */
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.name == key } ?: DARK
    }
}

/** 播放页封面样式：黑胶（默认）或大圆角封面。两种都是沉浸式深色。 */
val LocalPlayerStyle = staticCompositionLocalOf { PlayerStyle.VINYL }

/** 当前强调色档位；DYNAMIC 时各页面仍然读 [NcmRed] 等 token，无需关心来源 */
val LocalAccentColor = staticCompositionLocalOf { AccentColor.NCM_RED }

/**
 * 一套完整的页面配色。深色 / 纯黑 OLED / 亮色各一份，通过 [LocalAppColors] 下发。
 *
 * 播放页（全屏封面页、歌词页）是沉浸式深色，**不跟随主题**，
 * 所以它的配色单独放在下面的顶层常量里，不进入本数据类。
 */
@Immutable
data class AppColors(
    val isDark: Boolean,
    /** 是否纯黑 OLED 底（页面里极少数需要区分纯黑和近黑的地方用） */
    val isOled: Boolean,
    /** 强调色（品牌主色）：深色下提亮，亮色下压深，保证各自背景上的对比度 */
    val red: Color,
    val redLight: Color,
    /** 半透明主色：圆形图标底、选中态填充 */
    val redSoft: Color,
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    /** 迷你播放器这类浮层的半透明底 */
    val surfaceTranslucent: Color,
    val border: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val brandGradient: Brush,
)

// ---------------------------------------------------------------------------
// 强调色色带：每个档位在深色 / 亮色底上各一组「主色 + 提亮 + 半透明填充」
// ---------------------------------------------------------------------------

private data class AccentRamp(val main: Color, val light: Color, val soft: Color)

/** 一个强调色档位的四份色值（深色主色/浅色档、亮色主色/浅色档），均为 ARGB。 */
data class AccentBandColors(
    val darkMain: Long,
    val darkLight: Long,
    val lightMain: Long,
    val lightLight: Long,
)

/**
 * 强调色色带词表。主题渲染与单元测试（`AccentBandContrastTest`）共用这一份，
 * 避免「测试里抄一遍色值、改了主题测试却仍旧绿的假绿」：
 * 单测会拿每个 `*Main` 按 WCAG 4.5:1 校验自动选出的前景色是否真的够读。
 *
 * 设计约定：深色主题用亮色主色 + 深色墨字，亮色主题用深色主色 + 白字。
 */
val ACCENT_BAND_COLORS: Map<AccentColor, AccentBandColors> = mapOf(
    // 亮色主色由 0xFFE53935 压深到 0xFFD32F2F：后者与白字 4.98:1，前者只有 4.23:1
    AccentColor.NCM_RED to AccentBandColors(0xFFFF4A55L, 0xFFFF7A82L, 0xFFD32F2FL, 0xFFEF5350L),
    AccentColor.OCEAN_BLUE to AccentBandColors(0xFF4A90FFL, 0xFF83B4FFL, 0xFF1E6FE0L, 0xFF4A8FF0L),
    // 亮色主色由 0xFF1B9663 压深到 0xFF0F7A52：白字从 3.76:1 提到 5.35:1
    AccentColor.FOREST_GREEN to AccentBandColors(0xFF3FC98AL, 0xFF7FE3B4L, 0xFF0F7A52L, 0xFF43B682L),
    AccentColor.AMBER_GOLD to AccentBandColors(0xFFF2B33DL, 0xFFFFCE73L, 0xFFC08208L, 0xFFDFA522L),
    AccentColor.VIOLET to AccentBandColors(0xFFA98BFFL, 0xFFC7B2FFL, 0xFF7B4FE0L, 0xFF9C78F0L),
)

private fun ramp(main: Color, light: Color, isDark: Boolean): AccentRamp =
    AccentRamp(
        main = main,
        light = light,
        // 深色底用 15% 填充，亮色底用 12%，与原有红值一致
        soft = main.copy(alpha = if (isDark) 0.15f else 0.12f),
    )

/**
 * 把 [AccentColor] 解析成实际色值。
 *
 * DYNAMIC（跟随封面）用 [dynamicMain]（当前封面主色）；取不到、或算出来的颜色在
 * 当前底上对比度不够时，落回经典红的色带，保证文字/图标始终看得清。
 */
private fun accentRamp(
    accent: AccentColor,
    dynamicMain: Color?,
    isDark: Boolean,
): AccentRamp {
    if (accent != AccentColor.DYNAMIC) {
        val band = ACCENT_BAND_COLORS.getValue(accent)
        return if (isDark) {
            ramp(Color(band.darkMain), Color(band.darkLight), true)
        } else {
            ramp(Color(band.lightMain), Color(band.lightLight), false)
        }
    }
    val seed = dynamicMain ?: return accentRamp(AccentColor.NCM_RED, null, isDark)
    // 封面主色往往偏灰或偏亮：按底色调一下明度，再派生提亮档
    val tuned = when {
        isDark && seed.luminance() < 0.22f -> lerp(seed, Color.White, 0.34f)
        !isDark && seed.luminance() > 0.72f -> lerp(seed, Color.Black, 0.28f)
        else -> seed
    }
    // 再兜一层：封面主色可能正好落在「白字墨字都不够 4.5:1」的中间带，往能读的一头推
    val readable = ensureReadableAccent(tuned, preferWhiteText = !isDark)
    val light =
        if (isDark) lerp(readable, Color.White, 0.32f) else lerp(readable, Color.White, 0.20f)
    return ramp(readable, light, isDark)
}

private fun darkAppColors(accent: AccentRamp): AppColors = AppColors(
    isDark = true,
    isOled = false,
    red = accent.main,
    redLight = accent.light,
    redSoft = accent.soft,
    background = Color(0xFF0E0E10),
    surface = Color(0xFF17171A),
    surfaceHigh = Color(0xFF1F1F24),
    surfaceTranslucent = Color(0xF218181C),
    border = Color(0xFF2A2A31),
    divider = Color(0xFF232329),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF9A9AA2),
    textTertiary = Color(0xFF6C6C75),
    // 顶部品牌渐变：顶部微亮，向下融进页面背景，避免整块高饱和色块
    brandGradient = Brush.verticalGradient(listOf(Color(0xFF1C1C21), Color(0xFF0E0E10))),
)

private fun oledAppColors(accent: AccentRamp): AppColors = AppColors(
    isDark = true,
    isOled = true,
    red = accent.main,
    redLight = accent.light,
    redSoft = accent.soft,
    // 纯黑：背景全黑，靠微亮表面和细描边分层（不用阴影）
    background = Color(0xFF000000),
    surface = Color(0xFF0A0A0C),
    surfaceHigh = Color(0xFF141418),
    surfaceTranslucent = Color(0xF2000000),
    border = Color(0xFF26262B),
    divider = Color(0xFF1C1C20),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF9A9AA2),
    textTertiary = Color(0xFF6C6C75),
    brandGradient = Brush.verticalGradient(listOf(Color(0xFF121214), Color(0xFF000000))),
)

private fun lightAppColors(accent: AccentRamp): AppColors = AppColors(
    isDark = false,
    isOled = false,
    red = accent.main,
    redLight = accent.light,
    redSoft = accent.soft,
    background = Color(0xFFF6F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFFFFFFF),
    surfaceTranslucent = Color(0xF2FFFFFF),
    border = Color(0xFFE7E7EC),
    divider = Color(0xFFEFEFF3),
    textPrimary = Color(0xFF17171A),
    textSecondary = Color(0xFF6B6B75),
    textTertiary = Color(0xFF9A9AA2),
    // 亮色：白 → 浅灰，底部一条细分割线负责收口
    brandGradient = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF6F6F8))),
)

private val LocalAppColors = staticCompositionLocalOf { darkAppColors(accentRamp(AccentColor.NCM_RED, null, true)) }

// ---------------------------------------------------------------------------
// 兼容层：保留原有的顶层 token 名字，改为读 composition local，
// 因此各页面里已有的 `AppBackground` / `TextPrimary` 等引用无需改动。
// ---------------------------------------------------------------------------

val NcmRed: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.red

val NcmRedLight: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.redLight

val NcmRedSoft: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.redSoft

val AppBackground: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.background

val AppSurface: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.surface

val AppSurfaceHigh: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.surfaceHigh

val AppSurfaceTranslucent: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.surfaceTranslucent

val AppBorder: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.border

val DividerColor: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.divider

val TextPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.textPrimary

val TextSecondary: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.textSecondary

val TextTertiary: Color
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.textTertiary

val BrandGradient: Brush
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.brandGradient

/** 当前是否深色（给需要按主题分支的少量地方用） */
val isDarkTheme: Boolean
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.isDark

/** 当前是否纯黑 OLED 底 */
val isOledTheme: Boolean
    @Composable @ReadOnlyComposable get() = LocalAppColors.current.isOled

// ---------------------------------------------------------------------------
// 播放页 / 歌词页专用：永远是深色，与主题档位、强调色无关
// ---------------------------------------------------------------------------

val PlayerBgTop = Color(0xFF2A1013)
val PlayerBgBottom = Color(0xFF0A0A0C)
val PlayerTextPrimary = Color(0xFFFFFFFF)
val PlayerTextSecondary = Color(0xB3FFFFFF)
val PlayerTextTertiary = Color(0x73FFFFFF)

/**
 * 强调色上的前景文字。
 *
 * 这些色值会垫在普通尺寸的按钮 / 选中态 Chip 文字下面（例如设置页的分段 Chip、
 * 搜索页的音源 Chip），普通字号按 WCAG 要求 4.5:1，不能用 3:1 的大字号阀值。
 * 因此：白字够 4.5:1 就用白字，否则换墨字；两者都不够时取更清楚的那个（色带表已保证
 * 静态档位不会落到这一支，只有跟随封面的极端种子才可能，且已在 [ensureReadableAccent] 里推正）。
 */
private val InkOnAccent = Color(0xFF16161A)

/** 普通字号文本的对比度下限 */
private const val MIN_ACCENT_CONTRAST = 4.5f

/** 强调色底上的前景色：按钮文字、选中 Chip 文字都用它，不要写死 [Color.White]。 */
val AccentOnPrimary: Color
    @Composable @ReadOnlyComposable get() = onAccentColor(NcmRed)

private fun contrastRatio(foreground: Color, background: Color): Float {
    val a = foreground.luminance()
    val b = background.luminance()
    val hi = maxOf(a, b)
    val lo = minOf(a, b)
    return (hi + 0.05f) / (lo + 0.05f)
}

private fun onAccentColor(accent: Color): Color {
    val onWhite = contrastRatio(Color.White, accent)
    if (onWhite >= MIN_ACCENT_CONTRAST) return Color.White
    val onInk = contrastRatio(InkOnAccent, accent)
    if (onInk >= MIN_ACCENT_CONTRAST) return InkOnAccent
    return if (onInk > onWhite) InkOnAccent else Color.White
}

/**
 * 跟随封面时把主色推离「白字墨字都不够 4.5:1」的中间灰带：
 * 亮色主题优先压深（配白字），深色主题优先提亮（配墨字），尽量不破坏原本的色相。
 */
private fun ensureReadableAccent(seed: Color, preferWhiteText: Boolean): Color {
    fun readable(color: Color): Boolean =
        maxOf(
            contrastRatio(Color.White, color),
            contrastRatio(InkOnAccent, color),
        ) >= MIN_ACCENT_CONTRAST

    if (readable(seed)) return seed
    val first = if (preferWhiteText) Color.Black else Color.White
    val second = if (preferWhiteText) Color.White else Color.Black
    var candidate = seed
    repeat(16) {
        candidate = lerp(candidate, first, 0.08f)
        if (readable(candidate)) return candidate
    }
    candidate = seed
    repeat(16) {
        candidate = lerp(candidate, second, 0.08f)
        if (readable(candidate)) return candidate
    }
    return candidate
}

private fun darkScheme(c: AppColors): ColorScheme = darkColorScheme(
    primary = c.red,
    onPrimary = onAccentColor(c.red),
    primaryContainer = c.red.copy(alpha = 0.24f).compositeOver(c.surface),
    onPrimaryContainer = c.redLight,
    secondary = Color(0xFFC9C9CE),
    onSecondary = Color(0xFF1A1A1D),
    background = c.background,
    onBackground = c.textPrimary,
    surface = c.surface,
    onSurface = c.textPrimary,
    surfaceVariant = c.surfaceHigh,
    onSurfaceVariant = c.textSecondary,
    surfaceContainerLowest = c.background,
    surfaceContainerLow = c.surface,
    surfaceContainer = c.surfaceHigh,
    surfaceContainerHigh = Color(0xFF26262C),
    surfaceContainerHighest = Color(0xFF2C2C33),
    outline = Color(0xFF4A4A52),
    outlineVariant = c.border,
    error = Color(0xFFFF6B6B),
)

private fun lightScheme(c: AppColors): ColorScheme = lightColorScheme(
    primary = c.red,
    onPrimary = onAccentColor(c.red),
    primaryContainer = c.red.copy(alpha = 0.16f).compositeOver(Color.White),
    onPrimaryContainer = c.red,
    secondary = Color(0xFF5A5A62),
    onSecondary = Color.White,
    background = c.background,
    onBackground = c.textPrimary,
    surface = c.surface,
    onSurface = c.textPrimary,
    surfaceVariant = Color(0xFFF1F1F4),
    onSurfaceVariant = c.textSecondary,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBFBFC),
    surfaceContainer = Color(0xFFF4F4F7),
    surfaceContainerHigh = Color(0xFFEDEDF1),
    surfaceContainerHighest = Color(0xFFE6E6EB),
    outline = Color(0xFFB8B8C0),
    outlineVariant = c.border,
    error = Color(0xFFD32F2F),
)

/**
 * 全局主题：默认深色沉浸（近黑底 + 品牌红点缀），可在设置里切到
 * 跟随系统 / 深色 / 纯黑 OLED / 亮色，并可换强调色与播放页封面样式。
 * 播放页与歌词页始终是沉浸深色，不参与切换。
 *
 * @param dynamicAccent 当前播放歌曲封面主色（仅在 [accentColor] 为 DYNAMIC 时生效）
 * @param playerStyle 播放页封面样式，通过 [LocalPlayerStyle] 下发给播放页
 */
@Composable
fun AiMusicTheme(
    mode: ThemeMode = ThemeMode.DARK,
    accentColor: AccentColor = AccentColor.NCM_RED,
    dynamicAccent: Color? = null,
    playerStyle: PlayerStyle = PlayerStyle.VINYL,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = mode.resolveDark(systemDark)
    val oled = mode == ThemeMode.OLED
    val colors = remember(dark, oled, accentColor, dynamicAccent) {
        when {
            oled -> oledAppColors(accentRamp(accentColor, dynamicAccent, true))
            dark -> darkAppColors(accentRamp(accentColor, dynamicAccent, true))
            else -> lightAppColors(accentRamp(accentColor, dynamicAccent, false))
        }
    }
    val scheme = remember(colors) { if (colors.isDark) darkScheme(colors) else lightScheme(colors) }
    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalPlayerStyle provides playerStyle,
        LocalAccentColor provides accentColor,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
