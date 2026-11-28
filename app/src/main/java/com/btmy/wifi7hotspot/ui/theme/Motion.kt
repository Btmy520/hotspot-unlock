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

/**
 * Accessibility motion preference: [System] respects OS animation scaling; [Reduced] removes spatial motion.
 * 中文：无障碍动效偏好：[System] 遵循系统动画缩放，[Reduced] 关闭位移/缩放等空间动效。
 */
enum class MotionPreference { System, Reduced }

/** Material 3 motion physics preset (`Expressive` springy vs `Standard` utilitarian). 中文：Material 3 动效风格（表现型或标准型）。 */
enum class MotionStyle { Expressive, Standard }

/** Resolved runtime motion policy combining preference, style, and OS animator scale. 中文：综合偏好、风格与系统动画缩放后的生效动效策略。 */
internal enum class MotionPolicy { Expressive, Standard, Reduced, Disabled }

/**
 * Resolves the effective [MotionPolicy] from user preference, style, and OS animation duration scale.
 * 中文：结合用户偏好、动效风格与系统动画时长倍率解析最终生效的 [MotionPolicy]。
 */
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

/**
 * Maps a [MotionPolicy] to its backing Material 3 [MotionScheme].
 * 中文：将 [MotionPolicy] 映射为对应的 Material 3 [MotionScheme]。
 */
internal fun MotionPolicy.scheme(): MotionScheme = when (this) {
    MotionPolicy.Expressive -> MotionScheme.expressive()
    MotionPolicy.Standard -> StandardScheme
    MotionPolicy.Reduced -> ReducedScheme
    MotionPolicy.Disabled -> DisabledScheme
}

/** CompositionLocal carrying the active [MotionPolicy] down the UI tree. 中文：向界面子树传递当前生效动效策略的 CompositionLocal。 */
internal val LocalMotionPolicy = staticCompositionLocalOf { MotionPolicy.Expressive }

/**
 * Scopes dense forms or lists to the official standard motion scheme without weakening accessibility policy.
 * 中文：为表单或列表子树限定使用标准动效方案，同时保留减弱/关闭动效的无障碍约束。
 */
@Composable
fun StandardMotion(content: @Composable () -> Unit) {
    val parent = LocalMotionPolicy.current
    val policy = if (parent == MotionPolicy.Expressive) MotionPolicy.Standard else parent
    CompositionLocalProvider(LocalMotionPolicy provides policy) {
        MaterialExpressiveTheme(motionScheme = policy.scheme(), content = content)
    }
}

/**
 * Observes `Settings.Global.ANIMATOR_DURATION_SCALE` while composed (re-reads after registration to avoid
 * races; returns `1f` in IDE preview without querying Android settings).
 * 中文：在组合期间监听系统全局动画时长倍率（注册后立即复读避免竞态，IDE 预览直接返回 `1f`）。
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
