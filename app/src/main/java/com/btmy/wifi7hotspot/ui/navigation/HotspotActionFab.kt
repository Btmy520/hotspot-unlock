package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Circular hotspot start/stop action button paired with `FloatingDock` or `ArcFloatingDock`.
 * Morphs from `MaterialShapes.Circle` (stopped) into a rotating 12-scallop `MaterialShapes.Cookie12Sided`
 * (active) strictly in the Draw phase (0 recompositions/frame, 0 concave `clipPath`).
 * 中文：与导航栏配套的圆形热点启停主按钮，在绘制阶段将圆形平滑变形为持续旋转的 12 瓣曲奇形（零重组、无凹多边形裁剪）。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HotspotActionFab(
    active: Boolean,
    visible: Boolean,
    actionLabel: String,
    stateLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = DockActionButtonSize,
    shadowDiscSize: Dp = DockActionShadowDiscSize,
    iconSize: Dp = DockActionIconSize,
) {
    val reducedMotion = AppTheme.reducedMotion
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val spinning = active && visible && windowFocused

    // Pre-warm Morph & cubic interpolation off the UI thread right after first composition
    // so the very first tap never stalls on lazy polygon matching or JIT warmup.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            val scratch = Path()
            DockActionMorph.toPath(progress = 0.5f, path = scratch)
        }
    }

    val morphProgressState = animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = spatialSpec,
        label = "Dock action morph",
    )
    val activeIconProgressState = animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = effectsSpec,
        label = "Dock action icon fade",
    )

    // Continuous GPU-only petal spin while active and visible (0 recompositions/frame).
    val spinAngle = remember { Animatable(0f) }
    var hasSpun by remember { mutableStateOf(false) }
    LaunchedEffect(spinning, reducedMotion) {
        if (spinning && !reducedMotion) {
            hasSpun = true
            while (isActive) {
                val base = spinAngle.value % 360f
                spinAngle.snapTo(base)
                spinAngle.animateTo(
                    targetValue = base + 360f,
                    animationSpec = tween(
                        durationMillis = DockActionSpinDurationMs,
                        easing = LinearEasing,
                    ),
                )
            }
        } else if (hasSpun && !reducedMotion && visible) {
            hasSpun = false
            val current = spinAngle.value % 360f
            spinAngle.snapTo(current)
            spinAngle.animateTo(
                targetValue = current + DockActionStopCoastDegrees,
                animationSpec = spatialSpec,
            )
        }
    }
    val containerColorState = animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.primaryContainer,
        animationSpec = colorSpec,
        label = "Dock action container color",
    )
    val contentColorState = animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onPrimaryContainer,
        animationSpec = colorSpec,
        label = "Dock action content color",
    )

    // Pre-allocate reusable Path & Matrix so every morph frame allocates 0 bytes on heap.
    val reusablePath = remember { Path() }
    val reusableMatrix = remember { Matrix() }
    val interactionSource = remember { MutableInteractionSource() }
    val fabRipple = remember(buttonSize) { ripple(bounded = false, radius = buttonSize / 2) }

    // Pre-create both vector painters upfront so first tap never parses stopSquareIcon on Frame #0.
    val playPainter = rememberVectorPainter(playTriangleIcon)
    val stopPainter = rememberVectorPainter(stopSquareIcon)

    Box(
        modifier = modifier.size(buttonSize),
        contentAlignment = Alignment.Center,
    ) {
        // Strictly convex CircleShape shadow disc (avoids Android 16 Skia concave shadow ANR)
        // painted in Draw phase so container color animation causes 0 recompositions.
        Spacer(
            modifier = Modifier
                .size(shadowDiscSize)
                .shadow(elevation = 3.dp, shape = CircleShape)
                .drawBehind { drawCircle(color = containerColorState.value) },
        )
        // Draw the morphing polygon directly in Draw phase without Outline.Generic clipPath:
        // eliminates per-frame recomposition AND first-frame Vulkan stencil-clip shader stalls.
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { rotationZ = spinAngle.value }
                .drawBehind {
                    val p = morphProgressState.value.coerceIn(0f, 1f)
                    reusablePath.rewind()
                    DockActionMorph.toPath(progress = p, path = reusablePath)
                    reusableMatrix.reset()
                    reusableMatrix.scale(size.width, size.height)
                    reusablePath.transform(reusableMatrix)
                    reusablePath.translate(size.center - reusablePath.getBounds().center)
                    drawPath(path = reusablePath, color = containerColorState.value)
                }
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = fabRipple,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    contentDescription = actionLabel
                    role = Role.Button
                    stateDescription = stateLabel
                },
        )
        // Crossfade & tint pre-cached vector painters in Draw phase (0 recompositions/frame).
        Spacer(
            modifier = Modifier
                .size(iconSize)
                .drawBehind {
                    val stopAlpha = activeIconProgressState.value.coerceIn(0f, 1f)
                    val playAlpha = 1f - stopAlpha
                    val tint = ColorFilter.tint(contentColorState.value)
                    if (playAlpha > 0.01f) {
                        with(playPainter) { draw(size = size, alpha = playAlpha, colorFilter = tint) }
                    }
                    if (stopAlpha > 0.01f) {
                        with(stopPainter) { draw(size = size, alpha = stopAlpha, colorFilter = tint) }
                    }
                },
        )
    }
}

// Cached immutable Morph avoids repeating polygon feature matching on the main thread.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val DockActionMorph: Morph by lazy {
    Morph(start = MaterialShapes.Circle, end = MaterialShapes.Cookie12Sided)
}

private val playTriangleIcon = ImageVector.Builder(
    name = "HotspotStartPlay",
    defaultWidth = 26.dp,
    defaultHeight = 26.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        // Optically centered rounded play triangle (centroid near x = 12, y = 12).
        moveTo(8.5f, 6.8f)
        curveTo(8.5f, 5.65f, 9.75f, 4.95f, 10.75f, 5.55f)
        lineTo(18.65f, 10.75f)
        curveTo(19.55f, 11.3f, 19.55f, 12.7f, 18.65f, 13.25f)
        lineTo(10.75f, 18.45f)
        curveTo(9.75f, 19.05f, 8.5f, 18.35f, 8.5f, 17.2f)
        close()
    }
}.build()

private val stopSquareIcon = ImageVector.Builder(
    name = "HotspotStop",
    defaultWidth = 26.dp,
    defaultHeight = 26.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        // Rounded Material stop square centered on a 24dp grid (6..18 with 2dp corners).
        moveTo(8f, 6f)
        lineTo(16f, 6f)
        curveTo(17.1f, 6f, 18f, 6.9f, 18f, 8f)
        lineTo(18f, 16f)
        curveTo(18f, 17.1f, 17.1f, 18f, 16f, 18f)
        lineTo(8f, 18f)
        curveTo(6.9f, 18f, 6f, 17.1f, 6f, 16f)
        lineTo(6f, 8f)
        curveTo(6f, 6.9f, 6.9f, 6f, 8f, 6f)
        close()
    }
}.build()

private val DockActionButtonSize = 68.dp
private val DockActionShadowDiscSize = 58.dp
private val DockActionIconSize = 26.dp
private const val DockActionSpinDurationMs = 12_000
private const val DockActionStopCoastDegrees = 15f
