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

/** Shared tactile press state for clickable M3 Expressive cards.
 * Keeps interaction animation strictly in the Draw/Layer phase (0 recompositions/frame).
 */
@Stable
class TactileCardState internal constructor(
    val interactionSource: MutableInteractionSource,
    internal val pressProgress: State<Float>,
)

/** Tracks card press interactions and drives a brisk damped press-in dip followed by an
 * MD3 Expressive `fastSpatialSpec` spring rebound. Respects `AppTheme.reducedMotion` by
 * disabling spatial scaling while preserving M3 bounded ripple & focus/hover state layers.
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

/** Applies size-normalized optical press scaling in the Draw/Layer phase without rebuilding shapes. */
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

/** Tonal-only elevation with 0.dp shadow across all states so custom continuous-corner cards
 * never trigger Android 16 Skia shadow tessellation during hover/press/focus.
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
