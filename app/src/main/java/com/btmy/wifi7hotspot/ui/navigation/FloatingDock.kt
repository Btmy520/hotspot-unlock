package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class DockDestination(val label: Int) {
    Dashboard(R.string.ui_dock_console),
    Profiles(R.string.ui_dock_configuration),
    Settings(R.string.ui_dock_advanced),
}

@Composable
internal fun FloatingDock(
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateLayerColor = MaterialTheme.colorScheme.onSurface
    val focusOutlineColor = MaterialTheme.colorScheme.secondary
    val focusHoverIndication = remember(stateLayerColor, focusOutlineColor) {
        FocusHoverIndication(
            stateLayerColor = stateLayerColor,
            focusOutlineColor = focusOutlineColor,
            shape = BrandShapes.dockIndicator,
        )
    }
    val indicatorColor = MaterialTheme.colorScheme.primaryContainer
    // Read animated position only inside drawBehind (Draw phase) so sliding and Dock width
    // stretching both run at 120fps with zero SubcomposeLayout or per-frame recomposition.
    val positionState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Dock selection slide",
    )
    var revealGeneration by remember { mutableIntStateOf(1) }
    var showActiveLabel by remember { mutableStateOf(true) }
    LaunchedEffect(revealGeneration) {
        showActiveLabel = true
        delay(NavLabelAutoHideDelayMs)
        showActiveLabel = false
    }
    val largeFont = LocalDensity.current.fontScale >= DockLargeFontThreshold
    Surface(
        modifier = modifier,
        shape = AppPillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        shadowElevation = 3.dp,
    ) {
        val gap = 2.dp
        val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
        val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        BoxWithConstraints(
            Modifier
                .padding(6.dp)
                .drawBehind {
                    val count = DockDestination.entries.size
                    val gapPx = gap.toPx()
                    val itemWidthPx = ((size.width - gapPx * (count - 1)) / count).coerceAtLeast(0f)
                    val visualPos = if (layoutDirection == LayoutDirection.Rtl) {
                        (count - 1) - positionState.value
                    } else {
                        positionState.value
                    }
                    val x = (itemWidthPx + gapPx) * visualPos
                    val radius = size.height * 0.5f
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(x, 0f),
                        size = Size(itemWidthPx, size.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                },
        ) {
            val labelStyle = if (maxWidth >= 280.dp) {
                MaterialTheme.typography.labelMedium
            } else {
                MaterialTheme.typography.labelSmall
            }
            Row(
                Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                DockDestination.entries.forEach { destination ->
                    val active = selected == destination
                    val labelVisible = active && showActiveLabel
                    val labelText = stringResource(destination.label)
                    val content by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                        label = "Dock content color",
                    )
                    Column(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 58.dp)
                            .clip(BrandShapes.dockIndicator)
                            .selectable(
                                selected = active,
                                role = Role.Tab,
                                interactionSource = remember { MutableInteractionSource() },
                                // Suppress touch press ripple so the shared sliding pill stays the
                                // sole selection visual, while preserving focus/hover state layers.
                                indication = focusHoverIndication,
                                onClick = {
                                    revealGeneration++
                                    onSelect(destination)
                                },
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            dockIcons.getValue(destination),
                            contentDescription = if (labelVisible) null else labelText,
                            tint = content,
                            modifier = Modifier.size(if (labelVisible) 21.dp else 24.dp),
                        )
                        AnimatedVisibility(
                            visible = labelVisible,
                            enter = expandVertically(
                                animationSpec = spatialSizeSpec,
                                expandFrom = Alignment.Top,
                            ) + fadeIn(animationSpec = effectsSpec),
                            exit = shrinkVertically(
                                animationSpec = spatialSizeSpec,
                                shrinkTowards = Alignment.Top,
                            ) + fadeOut(animationSpec = effectsSpec),
                            label = "Dock active label",
                        ) {
                            Text(
                                labelText,
                                color = content,
                                style = labelStyle,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = if (largeFont) 2 else 1,
                                softWrap = largeFont,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Adaptive vertical Navigation Rail paired with FloatingDock for Medium (foldables) and
 * Expanded (tablets) width classes. Shows icon-only on inactive tabs and smoothly reveals the
 * localized responsive label only on the active tab.
 */
@Composable
internal fun AdaptiveNavigationRail(
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    extended: Boolean,
    modifier: Modifier = Modifier,
) {
    val stateLayerColor = MaterialTheme.colorScheme.onSurface
    val focusOutlineColor = MaterialTheme.colorScheme.secondary
    val focusHoverIndication = remember(stateLayerColor, focusOutlineColor) {
        FocusHoverIndication(
            stateLayerColor = stateLayerColor,
            focusOutlineColor = focusOutlineColor,
            shape = BrandShapes.dockIndicator,
        )
    }
    val indicatorColor = MaterialTheme.colorScheme.primaryContainer
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val positionState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Rail selection slide",
    )
    var revealGeneration by remember { mutableIntStateOf(1) }
    var showActiveLabel by remember { mutableStateOf(true) }
    LaunchedEffect(revealGeneration) {
        showActiveLabel = true
        delay(NavLabelAutoHideDelayMs)
        showActiveLabel = false
    }
    val largeFont = LocalDensity.current.fontScale >= DockLargeFontThreshold
    val railWidth = if (extended) AppSpacing.extendedRailWidth else AppSpacing.compactRailWidth
    val itemHeight = if (extended) 54.dp else 62.dp
    val itemGap = 6.dp

    Surface(
        modifier = modifier.width(railWidth),
        shape = if (extended) BrandShapes.card else AppPillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        shadowElevation = 3.dp,
    ) {
        Box(
            Modifier
                .padding(8.dp)
                .drawBehind {
                    val count = DockDestination.entries.size
                    val gapPx = itemGap.toPx()
                    val itemHeightPx = ((size.height - gapPx * (count - 1)) / count).coerceAtLeast(0f)
                    val y = (itemHeightPx + gapPx) * positionState.value
                    val radius = if (extended) itemHeightPx * 0.5f else minOf(size.width, itemHeightPx) * 0.5f
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(0f, y),
                        size = Size(size.width, itemHeightPx),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(itemGap),
            ) {
                DockDestination.entries.forEach { destination ->
                    val active = selected == destination
                    val labelVisible = active && showActiveLabel
                    val labelText = stringResource(destination.label)
                    val content by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                        label = "Rail content color",
                    )
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight)
                        .clip(BrandShapes.dockIndicator)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = focusHoverIndication,
                            onClick = {
                                revealGeneration++
                                onSelect(destination)
                            },
                        )
                    if (extended) {
                        Row(
                            modifier = itemModifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        ) {
                            Icon(
                                dockIcons.getValue(destination),
                                contentDescription = if (labelVisible) null else labelText,
                                tint = content,
                                modifier = Modifier.size(if (labelVisible) 22.dp else 24.dp),
                            )
                            AnimatedVisibility(
                                visible = labelVisible,
                                enter = expandHorizontally(
                                    animationSpec = spatialSizeSpec,
                                    expandFrom = Alignment.Start,
                                ) + fadeIn(animationSpec = effectsSpec),
                                exit = shrinkHorizontally(
                                    animationSpec = spatialSizeSpec,
                                    shrinkTowards = Alignment.Start,
                                ) + fadeOut(animationSpec = effectsSpec),
                                label = "Extended rail active label",
                            ) {
                                Text(
                                    labelText,
                                    color = content,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = itemModifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        ) {
                            Icon(
                                dockIcons.getValue(destination),
                                contentDescription = if (labelVisible) null else labelText,
                                tint = content,
                                modifier = Modifier.size(if (labelVisible) 21.dp else 24.dp),
                            )
                            AnimatedVisibility(
                                visible = labelVisible,
                                enter = expandVertically(
                                    animationSpec = spatialSizeSpec,
                                    expandFrom = Alignment.Top,
                                ) + fadeIn(animationSpec = effectsSpec),
                                exit = shrinkVertically(
                                    animationSpec = spatialSizeSpec,
                                    shrinkTowards = Alignment.Top,
                                ) + fadeOut(animationSpec = effectsSpec),
                                label = "Compact rail active label",
                            ) {
                                Text(
                                    labelText,
                                    color = content,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = if (largeFont) 2 else 1,
                                    softWrap = largeFont,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Three separate multi-layered MD3E polygon buttons arranged on a 90° orbit around the Start button.
 * - Split/retract animation: when [expanded] toggles, the 3 polygon buttons emerge radially out of
 *   the Start button center `(cx, cy)` (or retract back inside it) via M3 MotionScheme springs.
 * - Multi-polygon layering: each button renders a concentric outer + rotated inner MaterialShapes
 *   polygon pair (Cookie6Sided -> Sunny outer halo + Cookie9Sided inner core on selection).
 * - Ephemeral comet trail: dual M3 spatial springs streak a tapering wake across the air-gap when
 *   switching buttons, vanishing completely at rest so the 3 buttons float independently.
 * - Bottom small capsule: displays the localized module name at the bottom edge and auto-hides
 *   after 2.2s of inactivity.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArcFloatingDock(
    expanded: Boolean,
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = AppTheme.reducedMotion
    val stateLayerColor = MaterialTheme.colorScheme.onSurface
    val focusOutlineColor = MaterialTheme.colorScheme.secondary
    val focusHoverIndication = remember(stateLayerColor, focusOutlineColor) {
        FocusHoverIndication(
            stateLayerColor = stateLayerColor,
            focusOutlineColor = focusOutlineColor,
            shape = CircleShape,
        )
    }

    // Pre-warm polygon Morphs off the main thread so the first tap never stalls on Frame #0.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            val scratch = Path()
            SatelliteOuterMorph.toPath(progress = 0.5f, path = scratch)
            SatelliteInnerMorph.toPath(progress = 0.5f, path = scratch)
        }
    }

    val spatialExpandSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val spatialCollapseSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val fastEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()

    // Staggered radial split-from-FAB animatables (1f = fanned out around FAB, 0f = tucked inside FAB).
    val initialSplit = if (expanded) 1f else 0f
    val splitStates = remember {
        List(DockDestination.entries.size) { Animatable(initialSplit) }
    }
    var previousExpanded by remember { mutableStateOf(expanded) }
    LaunchedEffect(expanded, reducedMotion, spatialExpandSpec, spatialCollapseSpec) {
        if (expanded == previousExpanded) return@LaunchedEffect
        previousExpanded = expanded
        if (reducedMotion) {
            val snapTarget = if (expanded) 1f else 0f
            splitStates.forEach { it.snapTo(snapTarget) }
            return@LaunchedEffect
        }
        if (expanded) {
            splitStates.forEachIndexed { idx, anim ->
                launch {
                    if (idx > 0) delay(idx * SplitStaggerStepMs)
                    anim.animateTo(1f, animationSpec = spatialExpandSpec)
                }
            }
        } else {
            val lastIdx = splitStates.lastIndex
            splitStates.forEachIndexed { idx, anim ->
                launch {
                    val revIdx = lastIdx - idx
                    if (revIdx > 0) delay(revIdx * CollapseStaggerStepMs)
                    anim.animateTo(0f, animationSpec = spatialCollapseSpec)
                }
            }
        }
    }

    val anyVisible = expanded || splitStates.any { it.value > 0.005f }

    // Dual MD3E spatial springs create an ephemeral comet wake across the gap between buttons.
    val headState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Satellite comet head",
    )
    val tailState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "Satellite comet tail",
    )
    val tapPulse = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()

    var revealGeneration by remember { mutableIntStateOf(1) }
    var showBottomCapsule by remember { mutableStateOf(expanded) }
    LaunchedEffect(revealGeneration, expanded) {
        if (!expanded) {
            showBottomCapsule = false
            return@LaunchedEffect
        }
        showBottomCapsule = true
        delay(NavLabelAutoHideDelayMs)
        showBottomCapsule = false
    }

    if (!anyVisible) return

    val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val orbitRadius = AppSpacing.arcDockOrbitRadius
    val satelliteSize = AppSpacing.arcDockSatelliteSize
    val clusterSize = AppSpacing.arcDockClusterSize
    val fabRadius = AppSpacing.arcDockFabSize / 2
    val cometPrimaryContainer = MaterialTheme.colorScheme.primaryContainer
    val cometPrimary = MaterialTheme.colorScheme.primary

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(clusterSize),
    ) {
        val centeredBottomCapsule = maxWidth >= 560.dp
        val capsuleContainerMod = if (centeredBottomCapsule) {
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
        } else {
            val availableStartWidth = (maxWidth - clusterSize - 8.dp).coerceAtLeast(96.dp)
            Modifier
                .align(Alignment.BottomStart)
                .width(availableStartWidth)
                .padding(bottom = 14.dp)
        }

        Box(
            modifier = capsuleContainerMod,
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = showBottomCapsule && expanded,
                enter = expandVertically(
                    animationSpec = spatialSizeSpec,
                    expandFrom = Alignment.Bottom,
                ) + fadeIn(animationSpec = fastEffectsSpec),
                exit = shrinkVertically(
                    animationSpec = spatialSizeSpec,
                    shrinkTowards = Alignment.Bottom,
                ) + fadeOut(animationSpec = fastEffectsSpec),
                label = "Arc bottom module capsule",
            ) {
                Row(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .shadow(3.dp, AppPillShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer, AppPillShape)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            AppPillShape,
                        )
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                    AnimatedContent(
                        targetState = selected,
                        transitionSpec = {
                            fadeIn(animationSpec = fastEffectsSpec) togetherWith
                                fadeOut(animationSpec = fastEffectsSpec)
                        },
                        label = "Bottom capsule text crossfade",
                    ) { targetDest ->
                        Text(
                            text = stringResource(targetDest.label),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 3 independent layered polygon satellite buttons emerging from Start button center (cx, cy).
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(clusterSize)
                .selectableGroup()
                .drawBehind {
                    val minDeploy = splitStates.minOf { it.value }.coerceIn(0f, 1f)
                    if (minDeploy <= 0.25f) return@drawBehind
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    val fabRadiusPx = fabRadius.toPx()
                    val cx = if (isRtl) fabRadiusPx else size.width - fabRadiusPx
                    val cy = size.height - fabRadiusPx
                    val orbitPx = orbitRadius.toPx() * minDeploy
                    val wakeBaseWidth = satelliteSize.toPx() * 0.72f

                    val headRaw = 180f + headState.value * 45f
                    val tailRaw = 180f + tailState.value * 45f
                    val headDeg = if (isRtl) 540f - headRaw else headRaw
                    val tailDeg = if (isRtl) 540f - tailRaw else tailRaw
                    val deltaDeg = headDeg - tailDeg
                    val arcTopLeft = Offset(cx - orbitPx, cy - orbitPx)
                    val arcSize = Size(orbitPx * 2f, orbitPx * 2f)

                    // Ephemeral inter-button comet ribbon: streaks across the air-gap on click,
                    // completely invisible (0 alpha) at rest.
                    if (abs(deltaDeg) > 0.4f) {
                        val segments = 8
                        for (step in 0 until segments) {
                            val f0 = step.toFloat() / segments.toFloat()
                            val f1 = (step + 1).toFloat() / segments.toFloat()
                            val segStart = tailDeg + deltaDeg * f0
                            val segSweep = deltaDeg * (f1 - f0) * 1.25f
                            val widthFactor = 0.22f + 0.62f * f1 * f1
                            val wakeAlpha = (0.12f + 0.46f * f1) * minDeploy
                            drawArc(
                                color = cometPrimaryContainer.copy(alpha = wakeAlpha.coerceIn(0f, 1f)),
                                startAngle = segStart,
                                sweepAngle = segSweep,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = Stroke(
                                    width = wakeBaseWidth * widthFactor,
                                    cap = StrokeCap.Round,
                                ),
                            )
                        }
                        drawArc(
                            color = cometPrimary.copy(alpha = (0.28f * minDeploy).coerceIn(0f, 1f)),
                            startAngle = tailDeg + deltaDeg * 0.22f,
                            sweepAngle = deltaDeg * 0.72f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = wakeBaseWidth * 0.26f, cap = StrokeCap.Round),
                        )
                    } else if (tapPulse.value > 0.01f) {
                        val haloSweep = 22f * tapPulse.value
                        drawArc(
                            color = cometPrimary.copy(alpha = 0.26f * tapPulse.value * minDeploy),
                            startAngle = headDeg - haloSweep * 0.5f,
                            sweepAngle = haloSweep,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = wakeBaseWidth * 0.75f, cap = StrokeCap.Round),
                        )
                    }
                },
        ) {
            val count = DockDestination.entries.size
            DockDestination.entries.forEachIndexed { index, destination ->
                val active = selected == destination
                val splitAnim = splitStates[index]
                val activeProgressState = animateFloatAsState(
                    targetValue = if (active) 1f else 0f,
                    animationSpec = spatialCollapseSpec,
                    label = "Satellite polygon morph",
                )
                val outerColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    animationSpec = colorSpec,
                    label = "Satellite outer polygon color",
                )
                val outerStrokeColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f),
                    animationSpec = colorSpec,
                    label = "Satellite outer polygon stroke",
                )
                val innerColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                    animationSpec = colorSpec,
                    label = "Satellite inner polygon color",
                )
                val iconColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = colorSpec,
                    label = "Satellite icon color",
                )

                val angleDeg = AppSpacing.arcDockItemAngleDegrees(index, count)
                val effectiveDeg = if (isRtlLayout) 540f - angleDeg else angleDeg
                val angleRad = Math.toRadians(effectiveDeg.toDouble())
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val labelText = stringResource(destination.label)

                val outerPath = remember { Path() }
                val innerPath = remember { Path() }
                val polyMatrix = remember { Matrix() }

                Box(
                    modifier = Modifier
                        .offset {
                            val clusterPx = clusterSize.roundToPx()
                            val fabRadiusPx = fabRadius.toPx()
                            // Allow expressive spring overshoot (> 1f) during radial split!
                            val split = splitAnim.value.coerceAtLeast(0f)
                            val orbitPx = orbitRadius.toPx() * split
                            val halfItemPx = satelliteSize.toPx() * 0.5f
                            val cx = if (isRtlLayout) fabRadiusPx else clusterPx - fabRadiusPx
                            val cy = clusterPx - fabRadiusPx
                            IntOffset(
                                x = (cx + orbitPx * cosA - halfItemPx).roundToInt(),
                                y = (cy + orbitPx * sinA - halfItemPx).roundToInt(),
                            )
                        }
                        .size(satelliteSize)
                        .graphicsLayer {
                            val splitClamped = splitAnim.value.coerceIn(0f, 1f)
                            val activeBoost = 1f + 0.08f * activeProgressState.value.coerceIn(0f, 1f)
                            val splitScale = (0.28f + 0.72f * splitClamped) * activeBoost
                            scaleX = splitScale
                            scaleY = splitScale
                            alpha = (splitClamped * 1.4f).coerceIn(0f, 1f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    // Strictly convex CircleShape Level 2 shadow disc avoids concave shadow stalls.
                    Box(
                        modifier = Modifier
                            .size(satelliteSize * 0.74f)
                            .shadow(elevation = 3.dp, shape = CircleShape)
                            .drawBehind { drawCircle(color = outerColorState.value) },
                    )
                    // Two concentric counter-angled MaterialShapes polygons create jewel-like MD3E depth.
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val morphP = activeProgressState.value.coerceIn(0f, 1f)
                                val splitRot = (1f - splitAnim.value.coerceIn(0f, 1f)) * -36f

                                // Layer 1: Outer sculpted polygon halo (Cookie6Sided -> Sunny)
                                outerPath.rewind()
                                SatelliteOuterMorph.toPath(progress = morphP, path = outerPath)
                                polyMatrix.reset()
                                polyMatrix.scale(size.width, size.height)
                                outerPath.transform(polyMatrix)
                                outerPath.translate(size.center - outerPath.getBounds().center)

                                withTransform({
                                    rotate(degrees = splitRot + morphP * 22.5f, pivot = size.center)
                                }) {
                                    drawPath(path = outerPath, color = outerColorState.value)
                                    drawPath(
                                        path = outerPath,
                                        color = outerStrokeColorState.value,
                                        style = Stroke(width = 1.2.dp.toPx()),
                                    )
                                }

                                // Layer 2: Inner raised facet (30°-offset Cookie6Sided -> Cookie9Sided)
                                val innerScale = 0.78f + 0.04f * morphP
                                val innerW = size.width * innerScale
                                val innerH = size.height * innerScale
                                innerPath.rewind()
                                SatelliteInnerMorph.toPath(progress = morphP, path = innerPath)
                                polyMatrix.reset()
                                polyMatrix.scale(innerW, innerH)
                                innerPath.transform(polyMatrix)
                                innerPath.translate(size.center - innerPath.getBounds().center)

                                withTransform({
                                    rotate(
                                        degrees = 30f + splitRot * 0.5f - morphP * 14f,
                                        pivot = size.center,
                                    )
                                }) {
                                    drawPath(path = innerPath, color = innerColorState.value)
                                }
                            }
                            .clip(CircleShape)
                            .selectable(
                                selected = active,
                                enabled = expanded,
                                role = Role.Tab,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = focusHoverIndication,
                                onClick = {
                                    revealGeneration++
                                    coroutineScope.launch {
                                        tapPulse.snapTo(1f)
                                        tapPulse.animateTo(0f, animationSpec = fastEffectsSpec)
                                    }
                                    onSelect(destination)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            dockIcons.getValue(destination),
                            contentDescription = labelText,
                            tint = iconColorState.value,
                            modifier = Modifier.size(SatelliteIconSize),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SatelliteOuterMorph: Morph by lazy {
    Morph(start = MaterialShapes.Cookie6Sided, end = MaterialShapes.Sunny)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SatelliteInnerMorph: Morph by lazy {
    Morph(start = MaterialShapes.Cookie6Sided, end = MaterialShapes.Cookie9Sided)
}

private val SatelliteIconSize = 25.dp
private const val SplitStaggerStepMs = 38L
private const val CollapseStaggerStepMs = 28L

/** Draws M3 focus/hover state layers without touch press ripple. */
private data class FocusHoverIndication(
    val stateLayerColor: Color,
    val focusOutlineColor: Color,
    val shape: Shape,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        FocusHoverIndicationNode(interactionSource, stateLayerColor, focusOutlineColor, shape)
}

private class FocusHoverIndicationNode(
    private val interactionSource: InteractionSource,
    private val stateLayerColor: Color,
    private val focusOutlineColor: Color,
    private val shape: Shape,
) : Modifier.Node(), DrawModifierNode {
    private var isFocused = false
    private var isHovered = false

    override fun onAttach() {
        coroutineScope.launch {
            var focusCount = 0
            var hoverCount = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount = (focusCount - 1).coerceAtLeast(0)
                    is HoverInteraction.Enter -> hoverCount++
                    is HoverInteraction.Exit -> hoverCount = (hoverCount - 1).coerceAtLeast(0)
                }
                val focusedNow = focusCount > 0
                val hoveredNow = hoverCount > 0
                if (isFocused != focusedNow || isHovered != hoveredNow) {
                    isFocused = focusedNow
                    isHovered = hoveredNow
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (isFocused || isHovered) {
            val outline = shape.createOutline(size, layoutDirection, this)
            val stateAlpha = if (isFocused) FocusStateLayerAlpha else HoverStateLayerAlpha
            drawOutline(outline = outline, color = stateLayerColor.copy(alpha = stateAlpha))
            if (isFocused) {
                drawOutline(
                    outline = outline,
                    color = focusOutlineColor,
                    style = Stroke(width = FocusOutlineWidth.toPx()),
                )
            }
        }
    }
}

private const val HoverStateLayerAlpha = 0.08f
private const val FocusStateLayerAlpha = 0.10f
private val FocusOutlineWidth = 2.dp
private const val DockLargeFontThreshold = 1.5f
private const val NavLabelAutoHideDelayMs = 2200L

private val dockIcons = DockDestination.entries.associateWith { destination ->
    ImageVector.Builder(destination.name, 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            when (destination) {
                DockDestination.Dashboard -> {
                    // Rounded 4-card Material Dashboard bento grid.
                    // Top-left tall card (3.5..10.5, 3.5..13.0)
                    moveTo(5.5f, 3.5f); lineTo(8.5f, 3.5f)
                    quadTo(10.5f, 3.5f, 10.5f, 5.5f); lineTo(10.5f, 11f)
                    quadTo(10.5f, 13f, 8.5f, 13f); lineTo(5.5f, 13f)
                    quadTo(3.5f, 13f, 3.5f, 11f); lineTo(3.5f, 5.5f)
                    quadTo(3.5f, 3.5f, 5.5f, 3.5f); close()
                    // Top-right compact card (13.5..20.5, 3.5..9.0)
                    moveTo(15.5f, 3.5f); lineTo(18.5f, 3.5f)
                    quadTo(20.5f, 3.5f, 20.5f, 5.5f); lineTo(20.5f, 7f)
                    quadTo(20.5f, 9f, 18.5f, 9f); lineTo(15.5f, 9f)
                    quadTo(13.5f, 9f, 13.5f, 7f); lineTo(13.5f, 5.5f)
                    quadTo(13.5f, 3.5f, 15.5f, 3.5f); close()
                    // Bottom-left compact card (3.5..10.5, 16.0..20.5)
                    moveTo(5.5f, 16f); lineTo(8.5f, 16f)
                    quadTo(10.5f, 16f, 10.5f, 18f); lineTo(10.5f, 18.5f)
                    quadTo(10.5f, 20.5f, 8.5f, 20.5f); lineTo(5.5f, 20.5f)
                    quadTo(3.5f, 20.5f, 3.5f, 18.5f); lineTo(3.5f, 18f)
                    quadTo(3.5f, 16f, 5.5f, 16f); close()
                    // Bottom-right tall card (13.5..20.5, 12.0..20.5)
                    moveTo(15.5f, 12f); lineTo(18.5f, 12f)
                    quadTo(20.5f, 12f, 20.5f, 14f); lineTo(20.5f, 18.5f)
                    quadTo(20.5f, 20.5f, 18.5f, 20.5f); lineTo(15.5f, 20.5f)
                    quadTo(13.5f, 20.5f, 13.5f, 18.5f); lineTo(13.5f, 14f)
                    quadTo(13.5f, 12f, 15.5f, 12f); close()
                }
                DockDestination.Profiles -> {
                    // Rounded tune sliders with circular thumb rings.
                    moveTo(3.5f, 6f); lineTo(7.5f, 6f)
                    moveTo(11.5f, 6f); lineTo(20.5f, 6f)
                    moveTo(9.5f, 4f)
                    arcTo(2f, 2f, 0f, false, true, 9.5f, 8f)
                    arcTo(2f, 2f, 0f, false, true, 9.5f, 4f); close()
                    moveTo(3.5f, 12f); lineTo(13.5f, 12f)
                    moveTo(17.5f, 12f); lineTo(20.5f, 12f)
                    moveTo(15.5f, 10f)
                    arcTo(2f, 2f, 0f, false, true, 15.5f, 14f)
                    arcTo(2f, 2f, 0f, false, true, 15.5f, 10f); close()
                    moveTo(3.5f, 18f); lineTo(8.5f, 18f)
                    moveTo(12.5f, 18f); lineTo(20.5f, 18f)
                    moveTo(10.5f, 16f)
                    arcTo(2f, 2f, 0f, false, true, 10.5f, 20f)
                    arcTo(2f, 2f, 0f, false, true, 10.5f, 16f); close()
                }
                DockDestination.Settings -> {
                    // Rounded Material gear outline + centered circular hub.
                    moveTo(9.6f, 3.6f); lineTo(14.4f, 3.6f); lineTo(15.3f, 6.2f)
                    lineTo(18.1f, 5.4f); lineTo(20.5f, 9.6f); lineTo(18.4f, 11.4f)
                    lineTo(18.4f, 12.6f); lineTo(20.5f, 14.4f); lineTo(18.1f, 18.6f)
                    lineTo(15.3f, 17.8f); lineTo(14.4f, 20.4f); lineTo(9.6f, 20.4f)
                    lineTo(8.7f, 17.8f); lineTo(5.9f, 18.6f); lineTo(3.5f, 14.4f)
                    lineTo(5.6f, 12.6f); lineTo(5.6f, 11.4f); lineTo(3.5f, 9.6f)
                    lineTo(5.9f, 5.4f); lineTo(8.7f, 6.2f); close()
                    moveTo(12f, 9f)
                    arcTo(3f, 3f, 0f, false, true, 12f, 15f)
                    arcTo(3f, 3f, 0f, false, true, 12f, 9f); close()
                }
            }
        }
    }.build()
}
