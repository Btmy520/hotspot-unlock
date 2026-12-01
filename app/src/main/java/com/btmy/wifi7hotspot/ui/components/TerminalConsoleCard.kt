package com.btmy.wifi7hotspot.ui.components

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.TerminalLogEntry
import com.btmy.wifi7hotspot.TerminalLogLevel
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.ContinuousCornerShape
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

/**
 * High-contrast dark terminal color tokens (all foreground roles exceed WCAG AAA 7:1 against
 * [background] and [headerBar] in both light and dark app themes).
 * 中文：高对比度暗色终端色彩令牌（所有前景色相对终端底色与标题栏均满足 WCAG AAA 7:1 以上对比度）。
 */
internal object TerminalPalette {
    val background: Color = Color(0xFF0A1111)
    val headerBar: Color = Color(0xFF111C1C)
    val border: Color = Color(0xFF203232)
    val headerLabel: Color = Color(0xFFA2BCBA)
    val liveBadgeBg: Color = Color(0xFF132E25)
    val liveBadgeText: Color = Color(0xFFA6F3BE)
    val dotCoral: Color = Color(0xFFE57373)
    val dotAmber: Color = Color(0xFFF5C96B)
    val dotMint: Color = Color(0xFF6DD59C)
    val timestamp: Color = Color(0xFF8CA6A4)
    val info: Color = Color(0xFFD9EAE8)
    val command: Color = Color(0xFF7CE0DE)
    val success: Color = Color(0xFFC4EDD0)
    val warn: Color = Color(0xFFF5C96B)
    val error: Color = Color(0xFFFF9E96)

    /** Resolves foreground color for a [TerminalLogLevel]. 中文：按终端日志级别返回对应前景色。 */
    fun colorFor(level: TerminalLogLevel): Color = when (level) {
        TerminalLogLevel.INFO -> info
        TerminalLogLevel.COMMAND -> command
        TerminalLogLevel.SUCCESS -> success
        TerminalLogLevel.WARN -> warn
        TerminalLogLevel.ERROR -> error
    }
}

private val TerminalWindowShape = ContinuousCornerShape(18.dp)
private const val LargeFontCapsuleThreshold = 1.5f

private data class CapsuleActionSpec(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val emphasized: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Material 3 Expressive Real-time Kernel Console card for the Compose Dashboard.
 * Pairs a chrome-framed dark monospace terminal viewport with a unified bottom capsule toolbar
 * (Clear, Probe, Expand, Copy) and an enlarged full-height inspection dialog.
 * 中文：面向 Compose 主控制台的实时内核终端卡片，包含带窗口顶栏的暗色等宽终端视口、底部胶囊式操作条
 * （清空 / 探测 / 放大 / 复制）以及全屏放大排查弹窗。
 */
@Composable
fun TerminalConsoleCard(
    logs: List<TerminalLogEntry>,
    modifier: Modifier = Modifier,
    refreshEnabled: Boolean = true,
    onRefreshStatus: () -> Unit = {},
    onCopyLogs: () -> Unit = {},
    onClearLogs: () -> Unit = {},
) {
    var inlineExpanded by rememberSaveable { mutableStateOf(true) }
    var showFullDialog by rememberSaveable { mutableStateOf(false) }
    val reducedMotion = AppTheme.reducedMotion
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val chevronRotation by animateFloatAsState(
        targetValue = if (inlineExpanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "Console chevron rotation",
    )
    val toggleStateLabel = stringResource(
        if (inlineExpanded) R.string.ui_console_collapse else R.string.ui_console_show,
    )
    val transcript = remember(logs) { buildTerminalTranscript(logs) }
    val lastEntry = logs.lastOrNull()
    val lastEntryId = lastEntry?.id ?: 0L
    val statusDotTargetColor = when (lastEntry?.level) {
        TerminalLogLevel.ERROR -> AppTheme.statusColors.danger
        TerminalLogLevel.WARN -> AppTheme.statusColors.warning
        TerminalLogLevel.COMMAND -> MaterialTheme.colorScheme.primary
        else -> AppTheme.statusColors.success
    }
    val statusDotColor by animateColorAsState(
        targetValue = statusDotTargetColor,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "Console status indicator dot",
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = BrandShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.card),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .clickable(
                        role = Role.Button,
                        onClick = { inlineExpanded = !inlineExpanded },
                    )
                    .heightIn(min = AppSpacing.minimumTouchTarget)
                    .padding(horizontal = 2.dp)
                    .semantics { stateDescription = toggleStateLabel },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Surface(
                        shape = AppPillShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TerminalPromptIcon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.console_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.ui_console_redacted_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = AppPillShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ui_console_lines_count, logs.size),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = ChevronDownIcon,
                            contentDescription = toggleStateLabel,
                            modifier = Modifier
                                .size(15.dp)
                                .rotate(
                                    if (reducedMotion) {
                                        if (inlineExpanded) 180f else 0f
                                    } else {
                                        chevronRotation
                                    },
                                ),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = inlineExpanded,
                enter = expandVertically(
                    animationSpec = spatialSizeSpec,
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = effectsSpec),
                exit = shrinkVertically(
                    animationSpec = spatialSizeSpec,
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = fastEffectsSpec),
                label = "Terminal console body",
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TerminalViewport(
                        transcript = transcript,
                        isEmpty = logs.isEmpty(),
                        lastEntryId = lastEntryId,
                        lastLevel = lastEntry?.level,
                        reducedMotion = reducedMotion,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(228.dp),
                    )
                    TerminalCapsuleActionBar(
                        hasLogs = logs.isNotEmpty(),
                        refreshEnabled = refreshEnabled,
                        showExpandButton = true,
                        reducedMotion = reducedMotion,
                        onRefreshStatus = onRefreshStatus,
                        onExpand = { showFullDialog = true },
                        onCopyLogs = onCopyLogs,
                        onClearLogs = onClearLogs,
                    )
                }
            }
        }
    }

    if (showFullDialog) {
        TerminalConsoleDialog(
            logs = logs,
            transcript = transcript,
            lastEntryId = lastEntryId,
            lastLevel = lastEntry?.level,
            reducedMotion = reducedMotion,
            refreshEnabled = refreshEnabled,
            onRefreshStatus = onRefreshStatus,
            onCopyLogs = onCopyLogs,
            onClearLogs = onClearLogs,
            onDismiss = { showFullDialog = false },
        )
    }
}

@Composable
private fun TerminalViewport(
    transcript: AnnotatedString,
    isEmpty: Boolean,
    lastEntryId: Long,
    lastLevel: TerminalLogLevel?,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(lastEntryId, scrollState.maxValue) {
        if (lastEntryId > 0L && scrollState.maxValue > 0) {
            if (reducedMotion) {
                scrollState.scrollTo(scrollState.maxValue)
            } else {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
        }
    }
    val liveDotColor = when (lastLevel) {
        TerminalLogLevel.ERROR -> TerminalPalette.error
        TerminalLogLevel.WARN -> TerminalPalette.warn
        TerminalLogLevel.COMMAND -> TerminalPalette.command
        else -> TerminalPalette.dotMint
    }
    Surface(
        modifier = modifier,
        shape = TerminalWindowShape,
        color = TerminalPalette.background,
        contentColor = TerminalPalette.info,
        border = BorderStroke(1.dp, TerminalPalette.border),
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Subtle terminal window chrome bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TerminalPalette.headerBar)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(TerminalPalette.dotCoral))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(TerminalPalette.dotAmber))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(TerminalPalette.dotMint))
                }
                Text(
                    text = "wifi7core · shell",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        letterSpacing = 0.2.sp,
                    ),
                    color = TerminalPalette.headerLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = AppPillShape,
                    color = TerminalPalette.liveBadgeBg,
                    contentColor = TerminalPalette.liveBadgeText,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(liveDotColor),
                        )
                        Text(
                            text = "LIVE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.5.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = TerminalPalette.border)
            SelectionContainer(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (isEmpty) {
                        Text(
                            text = stringResource(R.string.ui_console_empty),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                            ).tabularNumbers(),
                            color = TerminalPalette.timestamp,
                        )
                    } else {
                        Text(
                            text = transcript,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                            ).tabularNumbers(),
                            softWrap = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalCapsuleActionBar(
    hasLogs: Boolean,
    refreshEnabled: Boolean,
    showExpandButton: Boolean,
    reducedMotion: Boolean,
    onRefreshStatus: () -> Unit,
    onExpand: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
) {
    val actions = buildList {
        add(
            CapsuleActionSpec(
                label = stringResource(R.string.btn_clear_log),
                icon = ClearConsoleIcon,
                enabled = hasLogs,
                onClick = onClearLogs,
            ),
        )
        add(
            CapsuleActionSpec(
                label = stringResource(R.string.ui_console_refresh),
                icon = ProbeConsoleIcon,
                enabled = refreshEnabled,
                onClick = onRefreshStatus,
            ),
        )
        if (showExpandButton) {
            add(
                CapsuleActionSpec(
                    label = stringResource(R.string.ui_console_expand),
                    icon = ExpandConsoleIcon,
                    enabled = true,
                    onClick = onExpand,
                ),
            )
        }
        add(
            CapsuleActionSpec(
                label = stringResource(R.string.ui_console_copy),
                icon = CopyConsoleIcon,
                enabled = hasLogs,
                emphasized = true,
                onClick = onCopyLogs,
            ),
        )
    }

    val largeFont = LocalDensity.current.fontScale >= LargeFontCapsuleThreshold
    if (largeFont) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEach { action ->
                TerminalCapsulePillButton(
                    spec = action,
                    reducedMotion = reducedMotion,
                    compact = false,
                )
            }
        }
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AppPillShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEach { action ->
                    val slotWeight = if (action.label.length >= 6) 1.18f else 1f
                    TerminalCapsulePillButton(
                        spec = action,
                        reducedMotion = reducedMotion,
                        compact = true,
                        modifier = Modifier.weight(slotWeight),
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalCapsulePillButton(
    spec: CapsuleActionSpec,
    reducedMotion: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && spec.enabled && !reducedMotion) 0.96f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Console capsule press scale",
    )
    val containerColor = when {
        spec.emphasized && spec.enabled -> MaterialTheme.colorScheme.primaryContainer
        spec.emphasized -> MaterialTheme.colorScheme.surfaceContainerHighest
        compact -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        spec.emphasized && spec.enabled -> MaterialTheme.colorScheme.onPrimaryContainer
        spec.enabled -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = spec.onClick,
        enabled = spec.enabled,
        interactionSource = interactionSource,
        shape = AppPillShape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 0.dp,
        modifier = modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (spec.enabled) 1f else 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 8.dp else 14.dp,
                vertical = 10.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = spec.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (spec.emphasized) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TerminalConsoleDialog(
    logs: List<TerminalLogEntry>,
    transcript: AnnotatedString,
    lastEntryId: Long,
    lastLevel: TerminalLogLevel?,
    reducedMotion: Boolean,
    refreshEnabled: Boolean,
    onRefreshStatus: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 880.dp)
                .fillMaxHeight(0.84f),
            shape = BrandShapes.hero,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(AppSpacing.card),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = AppPillShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TerminalPromptIcon,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.console_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${stringResource(R.string.ui_console_lines_count, logs.size)} · ${stringResource(R.string.ui_console_redacted_hint)}",
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = AppPillShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.ui_console_close),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                TerminalViewport(
                    transcript = transcript,
                    isEmpty = logs.isEmpty(),
                    lastEntryId = lastEntryId,
                    lastLevel = lastLevel,
                    reducedMotion = reducedMotion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                TerminalCapsuleActionBar(
                    hasLogs = logs.isNotEmpty(),
                    refreshEnabled = refreshEnabled,
                    showExpandButton = false,
                    reducedMotion = reducedMotion,
                    onRefreshStatus = onRefreshStatus,
                    onExpand = {},
                    onCopyLogs = onCopyLogs,
                    onClearLogs = onClearLogs,
                )
            }
        }
    }
}

private fun buildTerminalTranscript(logs: List<TerminalLogEntry>): AnnotatedString =
    buildAnnotatedString {
        logs.forEachIndexed { index, entry ->
            if (index > 0) append('\n')
            if (entry.timestamp.isNotEmpty()) {
                withStyle(SpanStyle(color = TerminalPalette.timestamp)) {
                    append('[')
                    append(entry.timestamp)
                    append("] ")
                }
            }
            withStyle(
                SpanStyle(
                    color = TerminalPalette.colorFor(entry.level),
                    fontWeight = if (entry.level == TerminalLogLevel.COMMAND) FontWeight.SemiBold else FontWeight.Normal,
                ),
            ) {
                append(entry.message)
            }
        }
        if (logs.isNotEmpty()) {
            append('\n')
            withStyle(SpanStyle(color = TerminalPalette.command)) {
                append("$ ")
            }
            withStyle(SpanStyle(color = TerminalPalette.timestamp)) {
                append("▌")
            }
        }
    }

private val TerminalPromptIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "TerminalPrompt",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4f, 7f)
            lineTo(10f, 12f)
            lineTo(4f, 17f)
            moveTo(12.5f, 17f)
            lineTo(20f, 17f)
        }
    }.build()
}

private val ChevronDownIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleChevronDown",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        }
    }.build()
}

private val ClearConsoleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleClear",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(9f, 4f); lineTo(15f, 4f)
            moveTo(7f, 7f); lineTo(8f, 19f); lineTo(16f, 19f); lineTo(17f, 7f)
            moveTo(10.5f, 11f); lineTo(10.5f, 15.5f)
            moveTo(13.5f, 11f); lineTo(13.5f, 15.5f)
        }
    }.build()
}

private val ProbeConsoleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleProbe",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(19f, 12f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, 16.95f, 7.05f)
            moveTo(19f, 4f); lineTo(19f, 8.5f); lineTo(14.5f, 8.5f)
        }
    }.build()
}

private val ExpandConsoleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleExpand",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
            moveTo(20f, 4f); lineTo(13.5f, 10.5f)
            moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
            moveTo(4f, 20f); lineTo(10.5f, 13.5f)
        }
    }.build()
}

private val CopyConsoleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleCopy",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 19f); lineTo(9f, 19f); close()
            moveTo(15f, 9f); lineTo(15f, 5f); lineTo(5f, 5f); lineTo(5f, 15f); lineTo(9f, 15f)
        }
    }.build()
}

@Preview(name = "Terminal console / light", widthDp = 360, showBackground = true)
@Preview(name = "Terminal console / dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Terminal console / 200%", widthDp = 360, fontScale = 2f)
@Composable
private fun TerminalConsolePreview() {
    AppTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            TerminalConsoleCard(
                logs = listOf(
                    TerminalLogEntry(1L, "16:20:01", TerminalLogLevel.SUCCESS, "[Ready] RF tuning engine ready..."),
                    TerminalLogEntry(2L, "16:20:02", TerminalLogLevel.COMMAND, "$ /data/local/tmp/wifi7core apply --band 5g --width 160 --channel 36 --sec wpa3"),
                    TerminalLogEntry(3L, "16:20:04", TerminalLogLevel.INFO, "[*] Starting SoftAP via BinderBridge..."),
                    TerminalLogEntry(4L, "16:20:07", TerminalLogLevel.SUCCESS, "[OK] Command executed successfully (code: 0)"),
                ),
                modifier = Modifier.padding(AppSpacing.page),
            )
        }
    }
}
