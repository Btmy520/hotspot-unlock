package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Deep Current fallback light color scheme (design spec §3.1).
 * Generated at build time with Material Color Utilities 0.3.0 (`SchemeTonalSpot`, seed `#006A6A`,
 * contrast level 0); all roles including fixed and surface tones are explicit.
 * 中文：深海蓝绿品牌浅色兜底色板（设计规范 §3.1），由 Material Color Utilities 构建期预生成，
 * 显式涵盖全部固定色与表面层次角色，APK 内不携带运行时调色板生成器。
 */
val BrandLightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF006A6A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9CF1F0),
    onPrimaryContainer = Color(0xFF004F4F),
    inversePrimary = Color(0xFF80D5D4),
    secondary = Color(0xFF4A6363),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCE8E7),
    onSecondaryContainer = Color(0xFF324B4B),
    tertiary = Color(0xFF4B607C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD3E4FF),
    onTertiaryContainer = Color(0xFF334863),
    background = Color(0xFFF4FBFA),
    onBackground = Color(0xFF161D1D),
    surface = Color(0xFFF4FBFA),
    onSurface = Color(0xFF161D1D),
    surfaceVariant = Color(0xFFDAE5E4),
    onSurfaceVariant = Color(0xFF3F4948),
    surfaceTint = Color(0xFF006A6A),
    inverseSurface = Color(0xFF2B3231),
    inverseOnSurface = Color(0xFFECF2F1),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = Color(0xFF6F7979),
    outlineVariant = Color(0xFFBEC9C8),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF4FBFA),
    surfaceDim = Color(0xFFD5DBDA),
    surfaceContainer = Color(0xFFE9EFEE),
    surfaceContainerHigh = Color(0xFFE3E9E9),
    surfaceContainerHighest = Color(0xFFDDE4E3),
    surfaceContainerLow = Color(0xFFEFF5F4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    primaryFixed = Color(0xFF9CF1F0),
    primaryFixedDim = Color(0xFF80D5D4),
    onPrimaryFixed = Color(0xFF002020),
    onPrimaryFixedVariant = Color(0xFF004F4F),
    secondaryFixed = Color(0xFFCCE8E7),
    secondaryFixedDim = Color(0xFFB0CCCB),
    onSecondaryFixed = Color(0xFF051F1F),
    onSecondaryFixedVariant = Color(0xFF324B4B),
    tertiaryFixed = Color(0xFFD3E4FF),
    tertiaryFixedDim = Color(0xFFB3C8E8),
    onTertiaryFixed = Color(0xFF041C35),
    onTertiaryFixedVariant = Color(0xFF334863),
)

/**
 * Deep Current fallback dark color scheme paired with [BrandLightColors].
 * 中文：与 [BrandLightColors] 配套的深海蓝绿品牌深色兜底色板。
 */
val BrandDarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF80D5D4),
    onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF004F4F),
    onPrimaryContainer = Color(0xFF9CF1F0),
    inversePrimary = Color(0xFF006A6A),
    secondary = Color(0xFFB0CCCB),
    onSecondary = Color(0xFF1B3534),
    secondaryContainer = Color(0xFF324B4B),
    onSecondaryContainer = Color(0xFFCCE8E7),
    tertiary = Color(0xFFB3C8E8),
    onTertiary = Color(0xFF1C314B),
    tertiaryContainer = Color(0xFF334863),
    onTertiaryContainer = Color(0xFFD3E4FF),
    background = Color(0xFF0E1514),
    onBackground = Color(0xFFDDE4E3),
    surface = Color(0xFF0E1514),
    onSurface = Color(0xFFDDE4E3),
    surfaceVariant = Color(0xFF3F4948),
    onSurfaceVariant = Color(0xFFBEC9C8),
    surfaceTint = Color(0xFF80D5D4),
    inverseSurface = Color(0xFFDDE4E3),
    inverseOnSurface = Color(0xFF2B3231),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF889392),
    outlineVariant = Color(0xFF3F4948),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF343A3A),
    surfaceDim = Color(0xFF0E1514),
    surfaceContainer = Color(0xFF1A2121),
    surfaceContainerHigh = Color(0xFF252B2B),
    surfaceContainerHighest = Color(0xFF2F3636),
    surfaceContainerLow = Color(0xFF161D1D),
    surfaceContainerLowest = Color(0xFF090F0F),
    primaryFixed = Color(0xFF9CF1F0),
    primaryFixedDim = Color(0xFF80D5D4),
    onPrimaryFixed = Color(0xFF002020),
    onPrimaryFixedVariant = Color(0xFF004F4F),
    secondaryFixed = Color(0xFFCCE8E7),
    secondaryFixedDim = Color(0xFFB0CCCB),
    onSecondaryFixed = Color(0xFF051F1F),
    onSecondaryFixedVariant = Color(0xFF324B4B),
    tertiaryFixed = Color(0xFFD3E4FF),
    tertiaryFixedDim = Color(0xFFB3C8E8),
    onTertiaryFixed = Color(0xFF041C35),
    onTertiaryFixedVariant = Color(0xFF334863),
)

/**
 * Semantic status color tokens (success, warning, info, danger).
 * Always pair each foreground or container role with its matching on-color and a text label.
 * 中文：语义状态色彩令牌集合（成功、警告、中性信息、危险）；前景与容器必须与对应 on-color 及文字标签成对使用。
 */
@Immutable
data class StatusColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
)

/**
 * Builds [StatusColors] for the active theme mode and Material [ColorScheme].
 * Semantic green/amber stay recognizable under dynamic color, info stays neutral, and danger aliases
 * the active M3 error roles; contrast is verified by `ThemeTokensTest`.
 * 中文：按当前深浅色模式与 [ColorScheme] 构建语义状态色板；动态取色下仍保持绿/琥珀辨识度，
 * 信息态保持中性，危险态复用当前 M3 error 角色，对比度由单元测试校验。
 */
internal fun statusColors(darkTheme: Boolean, scheme: ColorScheme): StatusColors = StatusColors(
    success = if (darkTheme) Color(0xFF8BD7A4) else Color(0xFF176B3A),
    onSuccess = if (darkTheme) Color(0xFF00391B) else Color(0xFFFFFFFF),
    successContainer = if (darkTheme) Color(0xFF00522A) else Color(0xFFA6F3BE),
    onSuccessContainer = if (darkTheme) Color(0xFFA6F3BE) else Color(0xFF00210E),
    warning = if (darkTheme) Color(0xFFF3C060) else Color(0xFF795900),
    onWarning = if (darkTheme) Color(0xFF402D00) else Color(0xFFFFFFFF),
    warningContainer = if (darkTheme) Color(0xFF5C4300) else Color(0xFFFFDEA0),
    onWarningContainer = if (darkTheme) Color(0xFFFFDEA0) else Color(0xFF261900),
    info = scheme.onSurfaceVariant,
    onInfo = scheme.surface,
    infoContainer = scheme.surfaceContainerHigh,
    onInfoContainer = scheme.onSurface,
    danger = scheme.error,
    onDanger = scheme.onError,
    dangerContainer = scheme.errorContainer,
    onDangerContainer = scheme.onErrorContainer,
)

/**
 * User-selectable color theme mode supporting system Light/Dark and pure-black OLED rendering.
 * 中文：用户可选的色彩主题模式，支持跟随系统、浅色、深色以及纯黑 `#000000` OLED 取色模式。
 */
enum class UiThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    OLED("oled"),
    ;

    /** Resolves whether dark color roles should be active given [systemDarkTheme]. 中文：结合系统深色状态解析当前是否启用深色主题。 */
    fun resolveDarkTheme(systemDarkTheme: Boolean): Boolean = when (this) {
        SYSTEM -> systemDarkTheme
        LIGHT -> false
        DARK, OLED -> true
    }

    /** Whether true `#000000` OLED surface remapping is enabled. 中文：是否启用 `#000000` 纯黑 OLED 表面映射。 */
    val isPureBlackOled: Boolean
        get() = this == OLED

    companion object {
        /** Resolves a persisted key to [UiThemeMode], defaulting to [SYSTEM]. 中文：将持久化键值解析为主题模式，缺省回退至 [SYSTEM]。 */
        fun fromKey(raw: String?): UiThemeMode =
            entries.firstOrNull { it.key == raw } ?: SYSTEM
    }
}

/**
 * Remaps any dark Material 3 [ColorScheme] (dynamic wallpaper or brand fallback) onto a pure
 * `#000000` OLED background and recessed surface while preserving wallpaper hue tinting across
 * elevated tonal containers without harsh borders.
 * 中文：将任意深色 Material 3 [ColorScheme]（含动态壁纸取色与品牌兜底色板）映射至 `#000000` 纯黑 OLED 背景与
 * 内嵌视口，同时保留高阶卡片/胶囊的动态色相色调层级。
 */
fun oledPureBlackColorScheme(darkScheme: ColorScheme): ColorScheme = darkScheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(Color.Black, darkScheme.surfaceContainerLow, 0.35f),
    surfaceContainer = lerp(Color.Black, darkScheme.surfaceContainer, 0.55f),
    surfaceContainerHigh = lerp(Color.Black, darkScheme.surfaceContainerHigh, 0.65f),
    surfaceContainerHighest = lerp(Color.Black, darkScheme.surfaceContainerHighest, 0.72f),
    surfaceBright = lerp(Color.Black, darkScheme.surfaceBright, 0.75f),
)

/** CompositionLocal providing active [StatusColors] within [AppTheme]. 中文：向主题子树提供当前语义状态色板的 CompositionLocal。 */
internal val LocalStatusColors = staticCompositionLocalOf {
    statusColors(darkTheme = false, scheme = BrandLightColors)
}
