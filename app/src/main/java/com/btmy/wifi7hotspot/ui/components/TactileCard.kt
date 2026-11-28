package com.btmy.wifi7hotspot.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Shared tactile press state for clickable Material 3 Expressive cards.
 * Keeps interaction scaling strictly in the Draw/Layer phase with zero recompositions per frame.
 * 中文：可点击 MD3E 卡片共享的触感按压状态，将缩放动效限定在绘制/图层阶段以实现零重组。
 */
@Stable
class TactileCardState internal constructor(
    val interactionSource: MutableInteractionSource,
    internal val pressProgress: State<Float>,
)

/**
 * Tracks press interactions and drives a brisk damped dip followed by an MD3E `fastSpatialSpec` rebound.
 * Respects [AppTheme.reducedMotion] by disabling scaling while preserving ripple and focus/hover layers.
 * 中文：监听卡片按压交互并驱动快速下沉与弹簧回弹；开启减弱动效时禁用缩放，同时保留水波纹与焦点反馈。
 */
@Composable
fun rememberTactileCardState(): TactileCardState {
    val interactionSource = remember { MutableInteractionSource() }
    val progress = remember { Animatable(0f) }
    val reducedMotion = AppTheme.reducedMotion
    val releaseSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    LaunchedEffect(interactionSource, reducedMotion, releaseSpec) {
        if (reducedMotion) {
            progress.snapTo(0f)
            return@LaunchedEffect
        }
        var activePress: PressInteraction.Press? = null
        var dipJob: Job? = null
        var reboundJob: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    activePress = interaction
                    reboundJob?.cancel()
                    dipJob?.cancel()
                    dipJob = launch {
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = TactilePressInSpec,
                        )
                    }
                }
                is PressInteraction.Release -> {
                    if (activePress == null || interaction.press == activePress) {
                        activePress = null
                        reboundJob?.cancel()
                        val pendingDip = dipJob
                        reboundJob = launch {
                            // Inside verticalScroll, quick taps emit Press and Release back-to-back
                            // after TapIndicationDelay. Waiting for the brisk dip guarantees every
                            // quick tap visibly pulses before springing back.
                            pendingDip?.join()
                            progress.animateTo(
                                targetValue = 0f,
                                animationSpec = releaseSpec,
                            )
                        }
                    }
                }
                is PressInteraction.Cancel -> {
                    if (activePress == null || interaction.press == activePress) {
                        activePress = null
                        dipJob?.cancel()
                        reboundJob?.cancel()
                        reboundJob = launch {
                            progress.animateTo(
                                targetValue = 0f,
                                animationSpec = releaseSpec,
                            )
                        }
                    }
                }
            }
        }
    }

    return remember(interactionSource, progress) {
        TactileCardState(
            interactionSource = interactionSource,
            pressProgress = progress.asState(),
        )
    }
}

/**
 * Applies size-normalized optical press scaling in the `graphicsLayer` phase without rebuilding shapes.
 * 中文：在 `graphicsLayer` 阶段按卡片尺寸归一化施加光学按压缩放，避免重复构建圆角轮廓。
 */
fun Modifier.tactileCardMotion(state: TactileCardState): Modifier = graphicsLayer {
    val progress = state.pressProgress.value
    if (progress != 0f) {
        val scale = tactileCardScale(
            progress = progress,
            widthPx = size.width,
            heightPx = size.height,
            insetPx = TactileInset.toPx(),
        )
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Tonal-only elevation with `0.dp` shadow across all states so custom continuous-corner cards
 * never trigger Android 16 Skia shadow tessellation stalls during hover, press, or focus.
 * 中文：全状态 0dp 阴影的纯色阶卡片高度配置，避免连续圆角卡片在交互时触发 Android 16 Skia 阴影网格重建卡顿。
 */
@Composable
internal fun flatCardElevation(): CardElevation = CardDefaults.cardElevation(
    defaultElevation = 0.dp,
    pressedElevation = 0.dp,
    focusedElevation = 0.dp,
    hoveredElevation = 0.dp,
    draggedElevation = 0.dp,
    disabledElevation = 0.dp,
)

/**
 * Computes the optical scale factor for a card of `(widthPx, heightPx)` at normalized press [progress].
 * 中文：根据卡片像素尺寸、目标内缩量与按压进度计算归一化光学缩放比例。
 */
internal fun tactileCardScale(
    progress: Float,
    widthPx: Float,
    heightPx: Float,
    insetPx: Float,
): Float {
    if (progress == 0f || widthPx <= 0f || heightPx <= 0f || insetPx <= 0f) return 1f
    val maxDimension = maxOf(widthPx, heightPx)
    val maxReduction = ((insetPx * 2f) / maxDimension).coerceIn(MinScaleReduction, MaxScaleReduction)
    return 1f - maxReduction * progress
}

private val TactileInset = 4.5.dp
private const val MinScaleReduction = 0.018f
private const val MaxScaleReduction = 0.042f

private val TactilePressInSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 2800f,
    visibilityThreshold = 0.06f,
)
