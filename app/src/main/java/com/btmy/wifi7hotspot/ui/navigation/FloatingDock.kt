package com.btmy.wifi7hotspot.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.FloatingToolbarDefaults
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class DockDestination(val label: Int) {
    Dashboard(R.string.ui_dock_console),
    Profiles(R.string.ui_dock_configuration),
    Settings(R.string.ui_dock_advanced),
}

/**
 * Material 3 Expressive floating capsule dock strictly aligned to [FloatingToolbarDefaults] specs:
 * - Container: `64.dp` standard height (`FloatingToolbarDefaults.ContainerSize`), `8.dp` inner
 *   content padding (`48.dp` M3 minimum touch target per tab), `4.dp` inter-item spacing,
 *   full-pill container shape, borderless tonal `surfaceContainerHigh`, and `6.dp` shadow elevation.
 * - Color roles: sliding `secondaryContainer` / `onSecondaryContainer` active indicator pill
 *   preserving `primary` / `primaryContainer` hierarchy for the companion Start/Stop FAB.
 * - Motion: spring-driven sliding indicator (0 recompositions via `drawBehind`) with right-side
 *   `labelLarge` auto-hiding smoothly after [NavLabelAutoHideDelayMs] (2.2 s).
 *
 * 中文：严格遵循 Material 3 Expressive `FloatingToolbarDefaults` 规范的悬浮胶囊导航栏：
 * `64.dp` 标准高度、`8.dp` 内边距（单项 `48.dp` 触摸目标）、`4.dp` 项间距、无硬描边
 * `surfaceContainerHigh` 层次表面与 `secondaryContainer` 滑动指示胶囊，选中标签在 2.2 秒后
 * 无抖动平滑收起。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FloatingDock(
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    modifier: Modifier = Modifier,
    externalRevealKey: Int = 0,
) {
    val reducedMotion = AppTheme.reducedMotion
    val stateLayerColor = MaterialTheme.colorScheme.onSurface
    val focusOutlineColor = MaterialTheme.colorScheme.secondary
    val focusHoverIndication = remember(stateLayerColor, focusOutlineColor) {
        FocusHoverIndication(
            stateLayerColor = stateLayerColor,
            focusOutlineColor = focusOutlineColor,
            shape = BrandShapes.dockIndicator,
        )
    }
    val indicatorColor = MaterialTheme.colorScheme.secondaryContainer
    val positionState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Dock selection slide",
    )
    var revealGeneration by remember { mutableIntStateOf(1) }
    var showActiveLabel by remember { mutableStateOf(true) }
    LaunchedEffect(revealGeneration, externalRevealKey) {
        showActiveLabel = true
        delay(NavLabelAutoHideDelayMs)
        showActiveLabel = false
    }

    val largeFont = LocalDensity.current.fontScale >= DockLargeFontThreshold
    val tabHeight = if (largeFont) ClassicDockLargeFontItemHeight else ClassicDockItemHeight
    // Critically-damped MD3E effects spring (dampingRatio = 1.0) prevents negative undershoot
    // rebound at 0, eliminating any end-of-animation icon twitch when returning to 3 pure buttons.
    val labelProgressSpec = if (reducedMotion) {
        MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    } else {
        MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    }
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()

    val destinations = DockDestination.entries
    val progressStates = destinations.map { destination ->
        val labelVisible = selected == destination && showActiveLabel
        animateFloatAsState(
            targetValue = if (labelVisible) 1f else 0f,
            animationSpec = labelProgressSpec,
            label = "Dock right label progress",
        )
    }

    Surface(
        modifier = modifier,
        shape = FloatingToolbarDefaults.ContainerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = FloatingToolbarDefaults.ContainerExpandedElevation,
    ) {
        val gap = ClassicDockBetweenSpace
        BoxWithConstraints(
            Modifier
                .padding(ClassicDockContentPadding)
                .drawBehind {
                    val count = destinations.size
                    val gapPx = gap.toPx()
                    val usableW = (size.width - gapPx * (count - 1)).coerceAtLeast(0f)
                    val weights = FloatArray(count) { idx ->
                        1f + ActiveTabExtraWeight * progressStates[idx].value.coerceIn(0f, 1f)
                    }
                    val weightSum = weights.sum().coerceAtLeast(1f)
                    val widths = FloatArray(count) { idx -> usableW * (weights[idx] / weightSum) }
                    val lefts = FloatArray(count)
                    if (layoutDirection == LayoutDirection.Rtl) {
                        var cursor = 0f
                        for (idx in count - 1 downTo 0) {
                            lefts[idx] = cursor
                            cursor += widths[idx] + gapPx
                        }
                    } else {
                        var cursor = 0f
                        for (idx in 0 until count) {
                            lefts[idx] = cursor
                            cursor += widths[idx] + gapPx
                        }
                    }
                    val pos = positionState.value
                    val seg = if (pos <= 1f) 0 else 1
                    val frac = pos - seg.toFloat()
                    val rawLeft = lefts[seg] + (lefts[seg + 1] - lefts[seg]) * frac
                    val rawWidth = widths[seg] + (widths[seg + 1] - widths[seg]) * frac
                    val clampedW = rawWidth.coerceIn(0f, size.width)
                    val clampedX = rawLeft.coerceIn(0f, (size.width - clampedW).coerceAtLeast(0f))
                    val radius = size.height * 0.5f
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(clampedX, 0f),
                        size = Size(clampedW, size.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                },
        ) {
            val labelStyle = if (maxWidth >= 232.dp) {
                MaterialTheme.typography.labelLarge
            } else {
                MaterialTheme.typography.labelMedium
            }
            Layout(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                content = {
                    destinations.forEachIndexed { idx, destination ->
                        val active = selected == destination
                        val labelVisible = active && showActiveLabel
                        val labelText = stringResource(destination.label)
                        val progressState = progressStates[idx]
                        val contentColor by animateColorAsState(
                            targetValue = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = colorSpec,
                            label = "Dock content color",
                        )
                        HorizontalDockTabItem(
                            icon = dockIcons.getValue(destination),
                            labelText = labelText,
                            labelStyle = labelStyle,
                            contentColor = contentColor,
                            labelVisible = labelVisible,
                            progressProvider = { progressState.value },
                            modifier = Modifier
                                .height(tabHeight)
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
                                .padding(horizontal = 8.dp),
                        )
                    }
                },
            ) { measurables, constraints ->
                val count = measurables.size
                val totalW = constraints.maxWidth
                val gapPx = gap.roundToPx()
                val usableW = (totalW - gapPx * (count - 1)).coerceAtLeast(0)
                val weights = FloatArray(count) { idx ->
                    1f + ActiveTabExtraWeight * progressStates[idx].value.coerceIn(0f, 1f)
                }
                val weightSum = weights.sum().coerceAtLeast(1f)
                var allocated = 0
                val itemWidths = IntArray(count) { idx ->
                    if (idx == count - 1) {
                        (usableW - allocated).coerceAtLeast(0)
                    } else {
                        val w = (usableW * (weights[idx] / weightSum)).roundToInt()
                        allocated += w
                        w
                    }
                }
                val placeables = measurables.mapIndexed { idx, measurable ->
                    val w = itemWidths[idx]
                    measurable.measure(Constraints.fixedWidth(w))
                }
                val height = placeables.maxOfOrNull { it.height } ?: 0
                layout(totalW, height) {
                    var cursorX = 0
                    placeables.forEach { placeable ->
                        placeable.placeRelative(cursorX, (height - placeable.height) / 2)
                        cursorX += placeable.width + gapPx
                    }
                }
            }
        }
    }
}

/** Zero-twitch horizontal [Icon + right-side auto-hiding Label] item inside the unified capsule. */
@Composable
private fun HorizontalDockTabItem(
    icon: ImageVector,
    labelText: String,
    labelStyle: androidx.compose.ui.text.TextStyle,
    contentColor: Color,
    labelVisible: Boolean,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val p = progressProvider().coerceIn(0f, 1f)
    val composeLabel = labelVisible || p > 0.002f
    Layout(
        modifier = modifier,
        content = {
            Icon(
                imageVector = icon,
                contentDescription = if (composeLabel) null else labelText,
                tint = contentColor,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        val scale = 1f - 0.0833f * curP
                        scaleX = scale
                        scaleY = scale
                    },
            )
            if (composeLabel) {
                Text(
                    text = labelText,
                    color = contentColor,
                    style = labelStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        alpha = ((curP - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    },
                )
            }
        },
    ) { measurables, constraints ->
        val curP = progressProvider().coerceIn(0f, 1f)
        val iconPlaceable = measurables[0].measure(Constraints())
        val gapPx = ClassicDockIconLabelGap.toPx()
        val maxTextW = (constraints.maxWidth - iconPlaceable.width - gapPx.roundToInt()).coerceAtLeast(0)
        val textPlaceable = if (measurables.size > 1 && maxTextW > 0) {
            measurables[1].measure(Constraints(maxWidth = maxTextW))
        } else {
            null
        }

        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val visualIconW = iconPlaceable.width * (1f - 0.0833f * curP)
        val textSpanW = if (textPlaceable != null) (gapPx + textPlaceable.width) * curP else 0f
        val groupW = visualIconW + textSpanW
        val groupStart = (width - groupW) * 0.5f

        val iconX = (groupStart + visualIconW * 0.5f - iconPlaceable.width * 0.5f).roundToInt()
        val iconY = (height - iconPlaceable.height) / 2

        layout(width, height) {
            iconPlaceable.placeRelative(iconX, iconY)
            if (textPlaceable != null && curP > 0.002f) {
                val textX = (groupStart + visualIconW + gapPx * curP).roundToInt()
                val textY = (height - textPlaceable.height) / 2
                textPlaceable.placeRelative(textX, textY)
            }
        }
    }
}

private const val ActiveTabExtraWeight = 0.72f
private val ClassicDockIconLabelGap = 6.dp
internal val ClassicDockContainerHeight = 64.dp
internal val ClassicDockContentPadding = 8.dp
internal val ClassicDockItemHeight = 48.dp
internal val ClassicDockLargeFontItemHeight = 52.dp
internal val ClassicDockBetweenSpace = 4.dp
internal val ClassicDockToFabGap = 8.dp
internal val ClassicDockMaxWidth = 312.dp

/**Adaptive vertical Navigation Rail paired with FloatingDock for Medium (foldables) and
 * Expanded (tablets) width classes. Shows icon-only on inactive tabs and smoothly reveals the
 * localized responsive label only on the active tab.
 */
@Composable
internal fun AdaptiveNavigationRail(
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    extended: Boolean,
    modifier: Modifier = Modifier,
    externalRevealKey: Int = 0,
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
    val indicatorColor = MaterialTheme.colorScheme.secondaryContainer
    val labelProgressSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val positionState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Rail selection slide",
    )
    var revealGeneration by remember { mutableIntStateOf(1) }
    var showActiveLabel by remember { mutableStateOf(true) }
    LaunchedEffect(revealGeneration, externalRevealKey) {
        showActiveLabel = true
        delay(NavLabelAutoHideDelayMs)
        showActiveLabel = false
    }
    val largeFont = LocalDensity.current.fontScale >= DockLargeFontThreshold
    val railWidth = if (extended) AppSpacing.extendedRailWidth else AppSpacing.compactRailWidth
    val itemHeight = if (extended) 54.dp else if (largeFont) 68.dp else 62.dp
    val itemGap = 6.dp

    Surface(
        modifier = modifier.width(railWidth),
        shape = if (extended) BrandShapes.card else AppPillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                    val labelProgressState = animateFloatAsState(
                        targetValue = if (labelVisible) 1f else 0f,
                        animationSpec = labelProgressSpec,
                        label = "Rail label progress",
                    )
                    val content by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.onSecondaryContainer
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
                        HorizontalRailTabItem(
                            icon = dockIcons.getValue(destination),
                            labelText = labelText,
                            contentColor = content,
                            labelVisible = labelVisible,
                            progressProvider = { labelProgressState.value },
                            modifier = itemModifier.padding(horizontal = 14.dp),
                        )
                    } else {
                        VerticalDockTabItem(
                            icon = dockIcons.getValue(destination),
                            labelText = labelText,
                            labelStyle = MaterialTheme.typography.labelMedium,
                            contentColor = content,
                            largeFont = largeFont,
                            labelVisible = labelVisible,
                            progressProvider = { labelProgressState.value },
                            modifier = itemModifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Zero-twitch vertical [Icon + auto-hiding Label] layout for FloatingDock and compact Rail.
 * Scales both the icon (24dp <-> 21dp) and the 2dp inter-item gap continuously by `p` (0f..1f),
 * avoiding the 1-frame `Arrangement.spacedBy` jump when the label unmounts at `p == 0f`.
 */
@Composable
private fun VerticalDockTabItem(
    icon: ImageVector,
    labelText: String,
    labelStyle: androidx.compose.ui.text.TextStyle,
    contentColor: Color,
    largeFont: Boolean,
    labelVisible: Boolean,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val p = progressProvider().coerceIn(0f, 1f)
    val composeLabel = labelVisible || p > 0.002f
    Layout(
        modifier = modifier,
        content = {
            Icon(
                imageVector = icon,
                contentDescription = if (composeLabel) null else labelText,
                tint = contentColor,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        val scale = 1f - 0.125f * curP
                        scaleX = scale
                        scaleY = scale
                    },
            )
            if (composeLabel) {
                Text(
                    text = labelText,
                    color = contentColor,
                    style = labelStyle,
                    textAlign = TextAlign.Center,
                    maxLines = if (largeFont) 2 else 1,
                    softWrap = largeFont,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        alpha = ((curP - 0.12f) / 0.88f).coerceIn(0f, 1f)
                    },
                )
            }
        },
    ) { measurables, constraints ->
        val curP = progressProvider().coerceIn(0f, 1f)
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val iconPlaceable = measurables[0].measure(loose)
        val textPlaceable = if (measurables.size > 1) measurables[1].measure(loose) else null

        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val gapPx = 2.dp.toPx()
        val visualIconH = iconPlaceable.height * (1f - 0.125f * curP)
        val textSpanH = if (textPlaceable != null) (gapPx + textPlaceable.height) * curP else 0f
        val groupH = visualIconH + textSpanH
        val groupTop = (height - groupH) * 0.5f

        val iconX = (width - iconPlaceable.width) / 2
        val iconY = (groupTop + visualIconH * 0.5f - iconPlaceable.height * 0.5f).roundToInt()

        layout(width, height) {
            iconPlaceable.placeRelative(iconX, iconY)
            if (textPlaceable != null && curP > 0.002f) {
                val textX = (width - textPlaceable.width) / 2
                val textY = (groupTop + visualIconH + gapPx * curP).roundToInt()
                textPlaceable.placeRelative(textX, textY)
            }
        }
    }
}

/** Zero-twitch horizontal [Icon + auto-hiding Label] layout for Extended Navigation Rail. */
@Composable
private fun HorizontalRailTabItem(
    icon: ImageVector,
    labelText: String,
    contentColor: Color,
    labelVisible: Boolean,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val p = progressProvider().coerceIn(0f, 1f)
    val composeLabel = labelVisible || p > 0.002f
    Layout(
        modifier = modifier,
        content = {
            Icon(
                imageVector = icon,
                contentDescription = if (composeLabel) null else labelText,
                tint = contentColor,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        val scale = 1f - 0.0833f * curP
                        scaleX = scale
                        scaleY = scale
                    },
            )
            if (composeLabel) {
                Text(
                    text = labelText,
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer {
                        val curP = progressProvider().coerceIn(0f, 1f)
                        alpha = ((curP - 0.12f) / 0.88f).coerceIn(0f, 1f)
                    },
                )
            }
        },
    ) { measurables, constraints ->
        val curP = progressProvider().coerceIn(0f, 1f)
        val iconPlaceable = measurables[0].measure(Constraints())
        val gapPx = 10.dp.toPx()
        val maxTextW = (constraints.maxWidth - iconPlaceable.width - gapPx.roundToInt()).coerceAtLeast(0)
        val textPlaceable = if (measurables.size > 1) {
            measurables[1].measure(Constraints(maxWidth = maxTextW))
        } else {
            null
        }

        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val visualIconW = iconPlaceable.width * (1f - 0.0833f * curP)
        val textSpanW = if (textPlaceable != null) (gapPx + textPlaceable.width) * curP else 0f
        val groupW = visualIconW + textSpanW
        val groupStart = (width - groupW) * 0.5f

        val iconX = (groupStart + visualIconW * 0.5f - iconPlaceable.width * 0.5f).roundToInt()
        val iconY = (height - iconPlaceable.height) / 2

        layout(width, height) {
            iconPlaceable.placeRelative(iconX, iconY)
            if (textPlaceable != null && curP > 0.002f) {
                val textX = (groupStart + visualIconW + gapPx * curP).roundToInt()
                val textY = (height - textPlaceable.height) / 2
                textPlaceable.placeRelative(textX, textY)
            }
        }
    }
}

/**
 * Three separate single-layer MD3E polygon buttons arranged on a 90° orbit around the Start button,
 * drawing dynamically from all 35 official Google [MaterialShapes] via a shuffle-bag dispenser.
 * - Split/retract animation: when [expanded] toggles, the 3 buttons emerge radially out of the
 *   Start button center `(cx, cy)` (or retract back inside it) via M3 MotionScheme springs.
 * - Clean single-layer polygon: each button morphs smoothly between two distinct shapes from the
 *   full 35-shape MD3E catalog (`surfaceContainerHigh` idle -> `secondaryContainer` active).
 * - Ephemeral droplet sparks: dual M3 spatial springs leap discrete droplets across the air-gap
 *   when switching buttons, vanishing completely at rest.
 * - Bottom MD3E floating capsule: borderless `surfaceContainerHigh` pill (`40.dp` min height)
 *   showing the localized module name and auto-hiding after 2.2 s of inactivity.
 *
 * 中文：环绕底部启停按钮 90° 轨道分布的三枚独立单层 MD3E 多边形导航按钮，通过洗牌袋机制
 * 完整接入 Google 官方全部 35 个 [MaterialShapes] 形态并支持平滑变形与选中旋转；底部状态
 * 胶囊严格遵循 MD3E 无硬描边悬浮材质，静止 2.2 秒后自动收起。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArcFloatingDock(
    expanded: Boolean,
    selected: DockDestination,
    onSelect: (DockDestination) -> Unit,
    modifier: Modifier = Modifier,
    externalRevealKey: Int = 0,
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

    // Shuffle-bag dispenser cycling evenly through all 35 official MD3E MaterialShapes.
    val shapeDeck = remember { Md3eShapeDeck(Md3eSatelliteShapePool.size) }
    var shapeAssignments by remember {
        mutableStateOf(shapeDeck.nextAssignments(DockDestination.entries.size, previousIdleIndices = null))
    }
    LaunchedEffect(shapeAssignments) {
        withContext(Dispatchers.Default) {
            val scratch = Path()
            shapeAssignments.forEach { (idleIdx, activeIdx) ->
                md3eMorphFor(idleIdx, activeIdx).toPath(progress = 0.5f, path = scratch)
            }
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
        if (expanded) {
            // Draw 3 fresh distinct MD3E polygons from the 35-shape shuffle bag on every summon.
            shapeAssignments = shapeDeck.nextAssignments(
                count = DockDestination.entries.size,
                previousIdleIndices = shapeAssignments.map { it.first },
            )
        }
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

    // Dual MD3E spatial springs drive discrete micro-droplet sparks hopping between separate buttons.
    val headState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Satellite droplet head",
    )
    val tailState = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "Satellite droplet tail",
    )

    var revealGeneration by remember { mutableIntStateOf(1) }
    var showBottomCapsule by remember { mutableStateOf(expanded) }
    LaunchedEffect(revealGeneration, externalRevealKey, expanded) {
        if (!expanded) {
            showBottomCapsule = false
            return@LaunchedEffect
        }
        showBottomCapsule = true
        delay(NavLabelAutoHideDelayMs)
        showBottomCapsule = false
    }

    if (!anyVisible) return

    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val orbitRadius = AppSpacing.arcDockOrbitRadius
    val satelliteSize = AppSpacing.arcDockSatelliteSize
    val clusterSize = AppSpacing.arcDockClusterSize
    val fabRadius = AppSpacing.arcDockFabSize / 2
    val dropletColor = MaterialTheme.colorScheme.primary
    val idleBorderBaseColor = MaterialTheme.colorScheme.outlineVariant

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
                Surface(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .heightIn(min = 40.dp),
                    shape = FloatingToolbarDefaults.ContainerShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = FloatingToolbarDefaults.ContainerCollapsedElevation,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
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
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 3 independent single-layer polygon buttons emerging from Start button center (cx, cy).
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(clusterSize)
                .selectableGroup()
                .drawBehind {
                    val minDeploy = splitStates.minOf { it.value }.coerceIn(0f, 1f)
                    if (minDeploy <= 0.35f) return@drawBehind
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    val fabRadiusPx = fabRadius.toPx()
                    val cx = if (isRtl) fabRadiusPx else size.width - fabRadiusPx
                    val cy = size.height - fabRadiusPx
                    val orbitPx = orbitRadius.toPx() * minDeploy

                    val headRaw = 180f + headState.value * 45f
                    val tailRaw = 180f + tailState.value * 45f
                    val headDeg = if (isRtl) 540f - headRaw else headRaw
                    val tailDeg = if (isRtl) 540f - tailRaw else tailRaw
                    val deltaDeg = headDeg - tailDeg
                    val absDelta = abs(deltaDeg)

                    // Crisp MD3E micro-droplet sparks leaping across the air-gap between separate
                    // polygon buttons during selection switches (0 alpha / 0 clutter at rest).
                    if (absDelta > 2.0f) {
                        val intensity = ((absDelta - 2.0f) / 18f).coerceIn(0f, 1f) * minDeploy
                        val dropletCount = 4
                        for (i in 0 until dropletCount) {
                            val frac = 0.22f + 0.58f * (i.toFloat() / (dropletCount - 1).toFloat())
                            val deg = tailDeg + deltaDeg * frac
                            val rad = Math.toRadians(deg.toDouble())
                            val dx = cx + orbitPx * cos(rad).toFloat()
                            val dy = cy + orbitPx * sin(rad).toFloat()
                            val dropletRadius = (2.2f + 3.4f * frac).dp.toPx() * (0.55f + 0.45f * intensity)
                            val dropletAlpha = ((0.22f + 0.56f * frac) * intensity).coerceIn(0f, 1f)
                            drawCircle(
                                color = dropletColor.copy(alpha = dropletAlpha),
                                radius = dropletRadius,
                                center = Offset(dx, dy),
                            )
                        }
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

                // Selected menu button rotates continuously in DrawScope (icon remains upright at 0°),
                // opening with an expressive MD3E spatial twirl kick and coasting smoothly on deselect.
                val spinAngle = remember { Animatable(0f) }
                var hasSpun by remember { mutableStateOf(false) }
                var reTapCount by remember { mutableIntStateOf(0) }
                val spinning = active && expanded && windowFocused
                LaunchedEffect(spinning, reducedMotion, reTapCount) {
                    if (spinning && !reducedMotion) {
                        hasSpun = true
                        val kickStart = spinAngle.value % 360f
                        spinAngle.snapTo(kickStart)
                        spinAngle.animateTo(
                            targetValue = kickStart + SatelliteSelectKickDegrees,
                            animationSpec = spatialExpandSpec,
                        )
                        while (isActive) {
                            val base = spinAngle.value % 360f
                            spinAngle.snapTo(base)
                            spinAngle.animateTo(
                                targetValue = base + 360f,
                                animationSpec = tween(
                                    durationMillis = SatelliteSpinDurationMs,
                                    easing = LinearEasing,
                                ),
                            )
                        }
                    } else if (hasSpun && !reducedMotion && expanded) {
                        hasSpun = false
                        val current = spinAngle.value % 360f
                        spinAngle.snapTo(current)
                        spinAngle.animateTo(
                            targetValue = current + SatelliteStopCoastDegrees,
                            animationSpec = spatialExpandSpec,
                        )
                    }
                }

                val containerColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                    animationSpec = colorSpec,
                    label = "Satellite container color",
                )
                val iconColorState = animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.onSecondaryContainer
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

                val (idleShapeIdx, activeShapeIdx) = shapeAssignments[index]
                val buttonMorph = remember(idleShapeIdx, activeShapeIdx) {
                    md3eMorphFor(idleShapeIdx, activeShapeIdx)
                }
                val reusablePath = remember { Path() }
                val polyMatrix = remember { Matrix() }

                Box(
                    modifier = Modifier
                        .offset {
                            val clusterPx = clusterSize.roundToPx()
                            val fabRadiusPx = fabRadius.toPx()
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
                    // Compact convex CircleShape shadow disc (0.40x) stays inscribed inside all 35
                    // official MD3E polygons (including Pill, SemiCircle, Arrow, Triangle, Heart)
                    // while avoiding concave clipPath shadows that trigger Android 16 Skia ANRs.
                    Box(
                        modifier = Modifier
                            .size(satelliteSize * SatelliteShadowDiscRatio)
                            .shadow(elevation = 3.dp, shape = CircleShape)
                            .drawBehind { drawCircle(color = containerColorState.value) },
                    )
                    // Single clean MD3E polygon layer (rotates while selected; Icon stays upright).
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val morphP = activeProgressState.value.coerceIn(0f, 1f)
                                val splitRot = (1f - splitAnim.value.coerceIn(0f, 1f)) * -28f

                                reusablePath.rewind()
                                buttonMorph.toPath(progress = morphP, path = reusablePath)
                                val uniformScale = minOf(size.width, size.height)
                                polyMatrix.reset()
                                polyMatrix.scale(uniformScale, uniformScale)
                                reusablePath.transform(polyMatrix)
                                reusablePath.translate(size.center - reusablePath.getBounds().center)

                                withTransform({
                                    rotate(
                                        degrees = splitRot + spinAngle.value,
                                        pivot = size.center,
                                    )
                                }) {
                                    drawPath(path = reusablePath, color = containerColorState.value)
                                    val borderAlpha = 0.22f * (1f - morphP)
                                    if (borderAlpha > 0.01f) {
                                        drawPath(
                                            path = reusablePath,
                                            color = idleBorderBaseColor.copy(alpha = borderAlpha),
                                            style = Stroke(width = 1.dp.toPx()),
                                        )
                                    }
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
                                    if (active) {
                                        reTapCount++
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

/**
 * Complete catalog of all 35 official Google Material 3 Expressive [MaterialShapes] polygons
 * (material3 1.5.0) powering the radial Arc Dock satellite buttons.
 * 中文：完整收录 Material 3 Expressive（1.5.0）全部 35 个官方多边形形态，供环绕 Dock 卫星按钮
 * 通过洗牌袋轮换使用。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val Md3eSatelliteShapePool: List<RoundedPolygon> by lazy {
    listOf(
        // Geometric fundamentals (11) / 基础几何（11）
        MaterialShapes.Circle,
        MaterialShapes.Square,
        MaterialShapes.Slanted,
        MaterialShapes.Arch,
        MaterialShapes.Fan,
        MaterialShapes.Arrow,
        MaterialShapes.SemiCircle,
        MaterialShapes.Oval,
        MaterialShapes.Pill,
        MaterialShapes.Triangle,
        MaterialShapes.Diamond,
        // Shells, gems & sun (5) / 贝壳、宝石与太阳（5）
        MaterialShapes.ClamShell,
        MaterialShapes.Pentagon,
        MaterialShapes.Gem,
        MaterialShapes.Sunny,
        MaterialShapes.VerySunny,
        // Cookies, ghost & clovers (8) / 曲奇、幽灵与幸运草（8）
        MaterialShapes.Cookie4Sided,
        MaterialShapes.Cookie6Sided,
        MaterialShapes.Cookie7Sided,
        MaterialShapes.Cookie9Sided,
        MaterialShapes.Cookie12Sided,
        MaterialShapes.Ghostish,
        MaterialShapes.Clover4Leaf,
        MaterialShapes.Clover8Leaf,
        // Bursts, blossoms, clouds, pixels & playful (11) / 星爆、花朵、像素与趣味（11）
        MaterialShapes.Burst,
        MaterialShapes.SoftBurst,
        MaterialShapes.Boom,
        MaterialShapes.SoftBoom,
        MaterialShapes.Flower,
        MaterialShapes.Puffy,
        MaterialShapes.PuffyDiamond,
        MaterialShapes.PixelCircle,
        MaterialShapes.PixelTriangle,
        MaterialShapes.Bun,
        MaterialShapes.Heart,
    )
}

internal const val Md3eMorphCacheCapacity = 64

private val Md3eMorphCache = object : LinkedHashMap<Int, Morph>(Md3eMorphCacheCapacity, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Morph>?): Boolean =
        size > Md3eMorphCacheCapacity
}

internal fun md3eMorphFor(idleIdx: Int, activeIdx: Int): Morph {
    val pool = Md3eSatelliteShapePool
    val safeIdle = idleIdx.coerceIn(0, pool.lastIndex)
    val safeActive = activeIdx.coerceIn(0, pool.lastIndex)
    val key = (safeIdle shl 8) or safeActive
    return synchronized(Md3eMorphCache) {
        Md3eMorphCache.getOrPut(key) {
            Morph(start = pool[safeIdle], end = pool[safeActive])
        }
    }
}

/**
 * Bounded shuffle-bag dispenser guaranteeing that repeated Arc Dock summons evenly traverse all
 * [poolSize] official MD3E polygons without adjacent per-slot repeats or duplicate buttons.
 * 中文：35 形态洗牌袋抽签器：保证单次召唤的 3 枚按钮互不重样、相邻召唤同一按钮不重复，并在
 * 连续召唤中均匀轮遍全部 35 个官方 MD3E 多边形。
 */
internal class Md3eShapeDeck(
    private val poolSize: Int,
    private val random: Random = Random.Default,
) {
    private val idleBag = ArrayDeque<Int>(poolSize)

    init {
        require(poolSize >= 4) { "poolSize must be >= 4, got $poolSize" }
    }

    fun nextAssignments(count: Int, previousIdleIndices: List<Int>?): List<Pair<Int, Int>> {
        require(count in 1 until poolSize) { "count must be in 1..${poolSize - 1}" }
        val chosenIdle = ArrayList<Int>(count)
        for (slot in 0 until count) {
            val prevForSlot = previousIdleIndices?.getOrNull(slot)
            chosenIdle += drawNextIdle(forbidden = chosenIdle, avoidPrevious = prevForSlot)
        }
        return chosenIdle.map { idle ->
            var active = random.nextInt(poolSize - 1)
            if (active >= idle) active += 1
            idle to active
        }
    }

    private fun drawNextIdle(forbidden: List<Int>, avoidPrevious: Int?): Int {
        if (idleBag.size < 2) {
            refillBag()
        }
        val bestIdx = idleBag.indexOfFirst { idx ->
            idx !in forbidden && idx != avoidPrevious
        }
        if (bestIdx >= 0) {
            return idleBag.removeAt(bestIdx)
        }
        // Bag only contains forbidden/previous entries: refill fresh deck and re-pick cleanly.
        refillBag()
        val retryIdx = idleBag.indexOfFirst { idx ->
            idx !in forbidden && idx != avoidPrevious
        }.takeIf { it >= 0 } ?: idleBag.indexOfFirst { it !in forbidden }
        return idleBag.removeAt(retryIdx.coerceAtLeast(0))
    }

    private fun refillBag() {
        val existing = idleBag.toHashSet()
        val fresh = (0 until poolSize).filter { it !in existing }.shuffled(random)
        fresh.forEach { idleBag.addLast(it) }
    }
}

private const val SatelliteShadowDiscRatio = 0.40f
private val SatelliteIconSize = 25.dp
private const val SplitStaggerStepMs = 38L
private const val CollapseStaggerStepMs = 28L
private const val SatelliteSelectKickDegrees = 72f
private const val SatelliteStopCoastDegrees = 20f
private const val SatelliteSpinDurationMs = 9_600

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
