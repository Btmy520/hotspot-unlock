package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

/** Curved 90° orbital Dock wrapping concentrically around the bottom-right Start/Stop button.
 * Draws the annular rounded-cap track and liquid sliding indicator in DrawScope (0 allocations,
 * 0 recompositions/frame) while keeping surrounding empty space 100% touch-transparent.
 */
@Composable
internal fun ArcFloatingDock(
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    actionFab: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateLayerColor = MaterialTheme.colorScheme.onSurface
    val focusOutlineColor = MaterialTheme.colorScheme.secondary
    val focusHoverIndication = remember(stateLayerColor, focusOutlineColor) {
        FocusHoverIndication(
            stateLayerColor = stateLayerColor,
            focusOutlineColor = focusOutlineColor,
            shape = CircleShape,
        )
    }
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val indicatorColor = MaterialTheme.colorScheme.primaryContainer
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val positionState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Arc dock orbital slide",
    )
    var revealGeneration by remember { mutableIntStateOf(1) }
    var showActiveLabel by remember { mutableStateOf(true) }
    LaunchedEffect(revealGeneration) {
        showActiveLabel = true
        delay(NavLabelAutoHideDelayMs)
        showActiveLabel = false
    }

    val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val orbitRadius = AppSpacing.arcDockOrbitRadius
    val trackHalfWidth = AppSpacing.arcDockTrackThickness / 2
    val clusterSize = AppSpacing.arcDockClusterSize
    val fabRadius = ArcFabAnchorRadius
    val itemTouchSize = ArcItemTouchSize
    val reusableTrackPath = remember { Path() }

    val activeAngleRad = Math.toRadians(
        AppSpacing.arcDockItemAngleDegrees(selected.ordinal, DockDestination.entries.size).toDouble(),
    )
    val activeCenterFromRight = fabRadius - orbitRadius * cos(activeAngleRad).toFloat()
    val activeCenterFromBottom = fabRadius - orbitRadius * sin(activeAngleRad).toFloat()
    val labelEndPadding = activeCenterFromRight + trackHalfWidth + 6.dp
    val labelBottomPadding = (activeCenterFromBottom - 16.dp).coerceAtLeast(2.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(clusterSize),
    ) {
        // Click-triggered localized label pill aligned right beside the active orbital button;
        // uses non-consuming Box modifiers so touches always pass through when needed.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = labelEndPadding, bottom = labelBottomPadding),
        ) {
            AnimatedVisibility(
                visible = showActiveLabel,
                enter = expandHorizontally(
                    animationSpec = spatialSizeSpec,
                    expandFrom = Alignment.End,
                ) + fadeIn(animationSpec = effectsSpec),
                exit = shrinkHorizontally(
                    animationSpec = spatialSizeSpec,
                    shrinkTowards = Alignment.End,
                ) + fadeOut(animationSpec = effectsSpec),
                label = "Arc dock active label",
            ) {
                Box(
                    modifier = Modifier
                        .shadow(2.dp, AppPillShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, AppPillShape)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            AppPillShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(selected.label),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 144dp × 144dp concentric orbital dock + bottom-right Start/Stop button.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(clusterSize)
                .selectableGroup()
                .drawBehind {
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    val fabRadiusPx = fabRadius.toPx()
                    val cx = if (isRtl) fabRadiusPx else size.width - fabRadiusPx
                    val cy = size.height - fabRadiusPx
                    val orbitPx = orbitRadius.toPx()
                    val halfTrackPx = trackHalfWidth.toPx()

                    buildArcDockPath(
                        path = reusableTrackPath,
                        cx = cx,
                        cy = cy,
                        orbitPx = orbitPx,
                        halfTrackPx = halfTrackPx,
                        isRtl = isRtl,
                    )
                    val ambientShadowDy = 2.5.dp.toPx()
                    val keyShadowDy = 1.dp.toPx()
                    withTransform({ translate(left = 0f, top = ambientShadowDy) }) {
                        drawPath(reusableTrackPath, Color.Black.copy(alpha = 0.11f))
                    }
                    withTransform({ translate(left = 0f, top = keyShadowDy) }) {
                        drawPath(reusableTrackPath, Color.Black.copy(alpha = 0.07f))
                    }
                    drawPath(reusableTrackPath, surfaceColor)
                    drawPath(
                        path = reusableTrackPath,
                        color = borderColor,
                        style = Stroke(width = 1.dp.toPx()),
                    )

                    val pos = positionState.value
                    val travel = abs(pos - pos.roundToInt().toFloat())
                    val sweepDeg = 0.25f + travel * 28f
                    val baseDeg = 180f + pos * 45f
                    val centerDeg = if (isRtl) 540f - baseDeg else baseDeg
                    drawArc(
                        color = indicatorColor,
                        startAngle = centerDeg - sweepDeg * 0.5f,
                        sweepAngle = sweepDeg,
                        useCenter = false,
                        topLeft = Offset(cx - orbitPx, cy - orbitPx),
                        size = Size(orbitPx * 2f, orbitPx * 2f),
                        style = Stroke(width = ArcIndicatorDiameter.toPx(), cap = StrokeCap.Round),
                    )
                },
        ) {
            val count = DockDestination.entries.size
            DockDestination.entries.forEachIndexed { index, destination ->
                val active = selected == destination
                val labelText = stringResource(destination.label)
                val content by animateColorAsState(
                    if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                    label = "Arc dock icon color",
                )
                val angleDeg = AppSpacing.arcDockItemAngleDegrees(index, count)
                val effectiveDeg = if (isRtlLayout) 540f - angleDeg else angleDeg
                val angleRad = Math.toRadians(effectiveDeg.toDouble())
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()

                Box(
                    modifier = Modifier
                        .offset {
                            val clusterPx = clusterSize.roundToPx()
                            val fabRadiusPx = fabRadius.toPx()
                            val orbitPx = orbitRadius.toPx()
                            val halfItemPx = itemTouchSize.toPx() * 0.5f
                            val cx = if (isRtlLayout) fabRadiusPx else clusterPx - fabRadiusPx
                            val cy = clusterPx - fabRadiusPx
                            IntOffset(
                                x = (cx + orbitPx * cosA - halfItemPx).roundToInt(),
                                y = (cy + orbitPx * sinA - halfItemPx).roundToInt(),
                            )
                        }
                        .size(itemTouchSize)
                        .clip(CircleShape)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = focusHoverIndication,
                            onClick = {
                                revealGeneration++
                                onSelect(destination)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        dockIcons.getValue(destination),
                        contentDescription = labelText,
                        tint = content,
                        modifier = Modifier.size(23.dp),
                    )
                }
            }

            actionFab(Modifier.align(Alignment.BottomEnd))
        }
    }
}

private fun buildArcDockPath(
    path: Path,
    cx: Float,
    cy: Float,
    orbitPx: Float,
    halfTrackPx: Float,
    isRtl: Boolean,
) {
    path.rewind()
    val rOut = orbitPx + halfTrackPx
    val rIn = (orbitPx - halfTrackPx).coerceAtLeast(1f)
    if (!isRtl) {
        // LTR bottom-end quadrant: 180° (left of FAB) -> 270° (above FAB).
        path.arcTo(Rect(cx - rOut, cy - rOut, cx + rOut, cy + rOut), 180f, 90f, forceMoveTo = true)
        path.arcTo(
            Rect(cx - halfTrackPx, cy - orbitPx - halfTrackPx, cx + halfTrackPx, cy - orbitPx + halfTrackPx),
            270f,
            180f,
            forceMoveTo = false,
        )
        path.arcTo(Rect(cx - rIn, cy - rIn, cx + rIn, cy + rIn), 270f, -90f, forceMoveTo = false)
        path.arcTo(
            Rect(cx - orbitPx - halfTrackPx, cy - halfTrackPx, cx - orbitPx + halfTrackPx, cy + halfTrackPx),
            0f,
            180f,
            forceMoveTo = false,
        )
    } else {
        // RTL bottom-end (screen left) mirror: 0° (right of FAB) -> -90°/270° (above FAB).
        path.arcTo(Rect(cx - rOut, cy - rOut, cx + rOut, cy + rOut), 0f, -90f, forceMoveTo = true)
        path.arcTo(
            Rect(cx - halfTrackPx, cy - orbitPx - halfTrackPx, cx + halfTrackPx, cy - orbitPx + halfTrackPx),
            270f,
            -180f,
            forceMoveTo = false,
        )
        path.arcTo(Rect(cx - rIn, cy - rIn, cx + rIn, cy + rIn), 270f, 90f, forceMoveTo = false)
        path.arcTo(
            Rect(cx + orbitPx - halfTrackPx, cy - halfTrackPx, cx + orbitPx + halfTrackPx, cy + halfTrackPx),
            180f,
            -180f,
            forceMoveTo = false,
        )
    }
    path.close()
}

private val ArcFabAnchorRadius = 34.dp
private val ArcItemTouchSize = 48.dp
private val ArcIndicatorDiameter = 44.dp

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
