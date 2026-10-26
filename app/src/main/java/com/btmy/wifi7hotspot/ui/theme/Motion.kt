package com.btmy.wifi7hotspot.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

/** System always respects disabled OS animations; Reduced removes spatial movement. */
enum class MotionPreference { System, Reduced }

enum class MotionStyle { Expressive, Standard }

internal enum class MotionPolicy { Expressive, Standard, Reduced, Disabled }

internal fun motionPolicy(
    preference: MotionPreference,
    style: MotionStyle,
    systemAnimationScale: Float,
): MotionPolicy = when {
    systemAnimationScale <= 0f -> MotionPolicy.Disabled
    preference == MotionPreference.Reduced -> MotionPolicy.Reduced
    style == MotionStyle.Standard -> MotionPolicy.Standard
    else -> MotionPolicy.Expressive
}

private val StandardScheme = MotionScheme.standard()

/** Keep effects on the official standard scheme; remove shape/position/size movement. */
private object ReducedScheme : MotionScheme by StandardScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
}

/** Also snaps effects when OS animations are disabled, including custom consumers. */
private object DisabledScheme : MotionScheme by ReducedScheme {
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

internal fun MotionPolicy.scheme(): MotionScheme = when (this) {
    MotionPolicy.Expressive -> MotionScheme.expressive()
    MotionPolicy.Standard -> StandardScheme
    MotionPolicy.Reduced -> ReducedScheme
    MotionPolicy.Disabled -> DisabledScheme
}

internal val LocalMotionPolicy = staticCompositionLocalOf { MotionPolicy.Expressive }

/** Scope dense forms/lists to the official standard scheme without losing accessibility policy. */
@Composable
fun StandardMotion(content: @Composable () -> Unit) {
    val parent = LocalMotionPolicy.current
    val policy = if (parent == MotionPolicy.Expressive) MotionPolicy.Standard else parent
    CompositionLocalProvider(LocalMotionPolicy provides policy) {
        MaterialExpressiveTheme(motionScheme = policy.scheme(), content = content)
    }
}

/** Observe only while composed; re-read after registration to avoid a missed-change race.
 * Compose itself honors nonzero OS duration scaling. Preview never queries Android settings.
 */
@Composable
internal fun rememberSystemAnimationScale(): Float {
    if (LocalInspectionMode.current) return 1f
    val resolver = LocalContext.current.contentResolver
    fun readScale() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    var scale by remember(resolver) { mutableFloatStateOf(readScale()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { scale = readScale() }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        scale = readScale()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return scale
}
