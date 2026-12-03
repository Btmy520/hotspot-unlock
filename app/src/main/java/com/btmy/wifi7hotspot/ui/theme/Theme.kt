package com.btmy.wifi7hotspot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Root Material 3 Expressive theme for the app (`minSdk 33` guarantees dynamic color APIs).
 * Defaults follow system dark theme, wallpaper dynamic colors, and OS animation accessibility settings.
 * 中文：应用根级 Material 3 Expressive 主题（`minSdk 33` 原生支持动态取色），默认跟随系统深浅色、壁纸动态色彩与无障碍动效设置。
 */
@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    pureBlackOled: Boolean = false,
    motionPreference: MotionPreference = MotionPreference.System,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // Resolve in composition so wallpaper/configuration changes update the active scheme.
    val scheme = selectColorScheme(darkTheme, dynamicColor, pureBlackOled) {
        if (it) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val status = remember(darkTheme, scheme) { statusColors(darkTheme, scheme) }
    val policy = motionPolicy(
        motionPreference, MotionStyle.Expressive, rememberSystemAnimationScale(),
    )
    CompositionLocalProvider(LocalStatusColors provides status, LocalMotionPolicy provides policy) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppShapes,
            motionScheme = policy.scheme(),
            content = content,
        )
    }
}

/**
 * Selects dynamic or brand fallback [ColorScheme] with optional pure-black OLED surface remapping,
 * using a lazy provider for easy JVM verification.
 * 中文：按开关选择动态壁纸配色或品牌兜底配色，并按需叠加 `#000000` OLED 纯黑表面映射，通过延迟提供器便于在 JVM 单元测试中校验。
 */
internal fun selectColorScheme(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    pureBlackOled: Boolean = false,
    dynamicScheme: (Boolean) -> ColorScheme,
): ColorScheme {
    val base = when {
        dynamicColor -> dynamicScheme(darkTheme)
        darkTheme -> BrandDarkColors
        else -> BrandLightColors
    }
    return if (darkTheme && pureBlackOled) oledPureBlackColorScheme(base) else base
}

/**
 * CompositionLocal accessors for app-specific theme extensions ([statusColors], [reducedMotion]).
 * 中文：应用扩展主题令牌的便捷访问入口（语义状态色板与减弱动效标志）。
 */
object AppTheme {
    /** Active semantic status color tokens for the current composition. 中文：当前组合树生效的语义状态色板。 */
    val statusColors: StatusColors
        @Composable @ReadOnlyComposable get() = LocalStatusColors.current

    /**
     * Whether spatial motion should be suppressed due to user or OS accessibility settings.
     * 中文：当前是否处于减弱或关闭空间动效的无障碍模式。
     */
    val reducedMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalMotionPolicy.current.let {
            it == MotionPolicy.Reduced || it == MotionPolicy.Disabled
        }
}
