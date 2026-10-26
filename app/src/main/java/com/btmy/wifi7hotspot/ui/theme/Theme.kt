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

/** minSdk 33 guarantees dynamic-color APIs. Defaults follow system appearance and wallpaper.
 * Settings persistence and the launcher migration belong to later UI features.
 */
@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    motionPreference: MotionPreference = MotionPreference.System,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // Resolve in composition so wallpaper/configuration changes update the active scheme.
    val scheme = selectColorScheme(darkTheme, dynamicColor) {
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

/** Lazy dynamic provider keeps fallback independent of Android settings and easy to verify. */
internal fun selectColorScheme(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    dynamicScheme: (Boolean) -> ColorScheme,
): ColorScheme = when {
    dynamicColor -> dynamicScheme(darkTheme)
    darkTheme -> BrandDarkColors
    else -> BrandLightColors
}

object AppTheme {
    val statusColors: StatusColors
        @Composable @ReadOnlyComposable get() = LocalStatusColors.current

    val reducedMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalMotionPolicy.current.let {
            it == MotionPolicy.Reduced || it == MotionPolicy.Disabled
        }
}
