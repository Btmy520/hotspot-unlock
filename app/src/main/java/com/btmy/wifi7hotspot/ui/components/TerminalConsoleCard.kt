package com.btmy.wifi7hotspot.ui.components

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.TerminalExportFormat
import com.btmy.wifi7hotspot.TerminalLogBuffer
import com.btmy.wifi7hotspot.TerminalLogEntry
import com.btmy.wifi7hotspot.TerminalLogLevel
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.StatusColors
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers

private const val LargeFontCapsuleThreshold = 1.5f
private val CompactDockMinWidth = 260.dp
private val FiveActionSingleRowMinWidth = 460.dp

private data class CapsuleActionSpec(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val emphasized: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Resolves Material 3 Expressive semantic foreground color for a [TerminalLogLevel] against
 * `surfaceContainerLowest`.
 * 中文：依据当前 Material 3 动态配色与语义状态色板解析终端日志级别对应的文本前景色。
 */
internal fun terminalLevelColor(
    level: TerminalLogLevel,
    scheme: ColorScheme,
    status: StatusColors,
): Color = when (level) {
    TerminalLogLevel.INFO -> scheme.onSurface
    TerminalLogLevel.COMMAND -> scheme.primary
    TerminalLogLevel.SUCCESS -> status.success
    TerminalLogLevel.WARN -> status.warning
    TerminalLogLevel.ERROR -> status.danger
}

/**
 * Material 3 Expressive Real-time Kernel Console card for the Compose Dashboard.
 * Uses borderless tonal hierarchy (`surfaceContainer` card + `surfaceContainerLowest` log viewport),
 * an interactive `AppPillShape` command input bar, and an adaptive capsule action bar
 * (Clear, Probe, Expand, Copy).
 * 中文：严格遵循 Material 3 Expressive 规范的实时内核控制台卡片：采用无描边色调层级
 * （`surfaceContainer` 卡片嵌套 `surfaceContainerLowest` 日志视口）、胶囊命令输入框与自适应胶囊操作条。
 */
@Composable
fun TerminalConsoleCard(
    logs: List<TerminalLogEntry>,
    modifier: Modifier = Modifier,
    canUseRoot: Boolean = false,
    refreshEnabled: Boolean = true,
    commandRunning: Boolean = false,
    commandInputEnabled: Boolean = true,
    onRunCommand: (String) -> Unit = {},
    onRefreshStatus: () -> Unit = {},
    onCopyLogs: () -> Unit = {},
    onExportLogs: (TerminalExportFormat) -> Unit = {},
    onExportLogsToUri: (Uri, String) -> Unit = { _, _ -> },
    onClearLogs: () -> Unit = {},
) {
    var inlineExpanded by rememberSaveable { mutableStateOf(true) }
    var showFullDialog by rememberSaveable { mutableStateOf(false) }
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var pendingSafFileName by rememberSaveable { mutableStateOf("") }
    var commandDraft by rememberSaveable { mutableStateOf("") }
    val launchSafExport: (() -> Unit)? = if (LocalActivityResultRegistryOwner.current != null) {
        val createDocumentLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri ->
            if (uri != null) {
                val fallback = pendingSafFileName.ifBlank {
                    TerminalLogBuffer.buildExportFileName(TerminalExportFormat.TXT)
                }
                onExportLogsToUri(uri, fallback)
            }
        }
        val launchAction: () -> Unit = {
            val suggested = TerminalLogBuffer.buildExportFileName(TerminalExportFormat.TXT)
            pendingSafFileName = suggested
            createDocumentLauncher.launch(suggested)
        }
        launchAction
    } else {
        null
    }
    val reducedMotion = AppTheme.reducedMotion
    val scheme = MaterialTheme.colorScheme
    val statusColors = AppTheme.statusColors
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
    val transcript = remember(logs, scheme, statusColors) {
        buildTerminalTranscript(logs, scheme, statusColors)
    }
    val lastEntryId = logs.lastOrNull()?.id ?: 0L

    fun submitCommand() {
        val trimmed = commandDraft.trim()
        if (trimmed.isEmpty() || !commandInputEnabled || commandRunning) return
        commandDraft = ""
        onRunCommand(trimmed)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = BrandShapes.card,
        color = scheme.surfaceContainer,
        contentColor = scheme.onSurface,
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
                Surface(
                    shape = AppPillShape,
                    color = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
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
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = AppPillShape,
                    color = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ui_console_lines_count, logs.size),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = ChevronDownIcon,
                            contentDescription = toggleStateLabel,
                            modifier = Modifier
                                .size(14.dp)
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TerminalViewport(
                        transcript = transcript,
                        isEmpty = logs.isEmpty(),
                        lastEntryId = lastEntryId,
                        reducedMotion = reducedMotion,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(192.dp),
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TerminalCommandInputBar(
                            value = commandDraft,
                            onValueChange = { commandDraft = it },
                            enabled = commandInputEnabled,
                            running = commandRunning,
                            reducedMotion = reducedMotion,
                            onSubmit = ::submitCommand,
                        )
                        TerminalCommonCommandsRow(
                            commands = TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot),
                            canUseRoot = canUseRoot,
                            selectedCommand = commandDraft.trim(),
                            enabled = commandInputEnabled && !commandRunning,
                            onRunQuickProbe = onRunCommand,
                            onSelectCommand = { commandDraft = it },
                        )
                    }
                    TerminalCapsuleActionBar(
                        hasLogs = logs.isNotEmpty(),
                        refreshEnabled = refreshEnabled,
                        showExpandButton = true,
                        reducedMotion = reducedMotion,
                        onRefreshStatus = onRefreshStatus,
                        onExpand = { showFullDialog = true },
                        onExportLogs = { showExportDialog = true },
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
            canUseRoot = canUseRoot,
            commandDraft = commandDraft,
            onCommandDraftChange = { commandDraft = it },
            commandInputEnabled = commandInputEnabled,
            commandRunning = commandRunning,
            onRunQuickProbe = onRunCommand,
            onSubmitCommand = ::submitCommand,
            reducedMotion = reducedMotion,
            refreshEnabled = refreshEnabled,
            onRefreshStatus = onRefreshStatus,
            onExportLogs = { showExportDialog = true },
            onCopyLogs = onCopyLogs,
            onClearLogs = onClearLogs,
            onDismiss = { showFullDialog = false },
        )
    }

    if (showExportDialog) {
        TerminalExportDialog(
            lineCount = logs.size,
            onExportDirect = { format ->
                showExportDialog = false
                onExportLogs(format)
            },
            onExportCustomLocation = launchSafExport?.let { launcher ->
                {
                    showExportDialog = false
                    launcher()
                }
            },
            onDismiss = { showExportDialog = false },
        )
    }
}

@Composable
private fun TerminalViewport(
    transcript: AnnotatedString,
    isEmpty: Boolean,
    lastEntryId: Long,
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
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
    ) {
        SelectionContainer {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(12.dp),
            ) {
                if (isEmpty) {
                    Text(
                        text = stringResource(R.string.ui_console_empty),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                        ).tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun TerminalCommandInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    running: Boolean,
    reducedMotion: Boolean,
    onSubmit: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val canSubmit = enabled && !running && value.isNotBlank()
    val runInteraction = remember { MutableInteractionSource() }
    val runPressed by runInteraction.collectIsPressedAsState()
    val runScale by animateFloatAsState(
        targetValue = if (runPressed && canSubmit && !reducedMotion) 0.96f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Console run capsule scale",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppSpacing.minimumTouchTarget),
        shape = AppPillShape,
        color = scheme.surfaceContainerLowest,
        contentColor = scheme.onSurface,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "$",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = scheme.primary,
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.ui_console_input_placeholder),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        ),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled && !running,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = scheme.onSurface,
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { onSubmit() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty() && !running) {
                Surface(
                    onClick = { onValueChange("") },
                    shape = AppPillShape,
                    color = Color.Transparent,
                    contentColor = scheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = ClearInputIcon,
                            contentDescription = stringResource(R.string.ui_console_clear_input),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Surface(
                onClick = onSubmit,
                enabled = canSubmit,
                interactionSource = runInteraction,
                shape = AppPillShape,
                color = if (canSubmit) scheme.primary else scheme.surfaceContainerHigh,
                contentColor = if (canSubmit) scheme.onPrimary else scheme.onSurfaceVariant,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .graphicsLayer {
                        scaleX = runScale
                        scaleY = runScale
                    }
                    .alpha(if (canSubmit || running) 1f else 0.6f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = scheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = RunCommandIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.ui_console_send),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalCommonCommandsRow(
    commands: List<String>,
    canUseRoot: Boolean,
    selectedCommand: String,
    enabled: Boolean,
    onRunQuickProbe: (String) -> Unit,
    onSelectCommand: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val quickProbes = buildList {
        add(stringResource(R.string.ui_console_diag_5g) to TerminalLogBuffer.CMD_DIAG_5G)
        if (canUseRoot) {
            add(stringResource(R.string.ui_console_diag_6g) to TerminalLogBuffer.CMD_DIAG_6G)
            add(stringResource(R.string.ui_console_diag_ini) to TerminalLogBuffer.CMD_DIAG_INI)
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.ui_console_presets_label),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            quickProbes.forEach { (label, shortcut) ->
                Surface(
                    onClick = { onRunQuickProbe(shortcut) },
                    enabled = enabled,
                    shape = AppPillShape,
                    color = scheme.tertiaryContainer,
                    contentColor = scheme.onTertiaryContainer,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .alpha(if (enabled) 1f else 0.45f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = RunCommandIcon,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            commands.forEach { cmd ->
                val isSelected = selectedCommand == cmd
                Surface(
                    onClick = { onSelectCommand(cmd) },
                    enabled = enabled,
                    shape = AppPillShape,
                    color = if (isSelected) scheme.secondaryContainer else scheme.surfaceContainerHigh,
                    contentColor = if (isSelected) scheme.onSecondaryContainer else scheme.onSurface,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .alpha(if (enabled) 1f else 0.45f),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = cmd,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                            softWrap = false,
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
    onExportLogs: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
) {
    val utilityActions = buildList {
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
    }
    val outputActions = listOf(
        CapsuleActionSpec(
            label = stringResource(R.string.ui_console_export),
            icon = ExportConsoleIcon,
            enabled = hasLogs,
            emphasized = true,
            onClick = onExportLogs,
        ),
        CapsuleActionSpec(
            label = stringResource(R.string.ui_console_copy),
            icon = CopyConsoleIcon,
            enabled = hasLogs,
            emphasized = false,
            onClick = onCopyLogs,
        ),
    )
    val actions = utilityActions + outputActions

    val largeFont = LocalDensity.current.fontScale >= LargeFontCapsuleThreshold
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (largeFont || maxWidth < CompactDockMinWidth) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions.chunked(2).forEach { rowActions ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowActions.forEach { action ->
                            TerminalCapsulePillButton(
                                spec = action,
                                reducedMotion = reducedMotion,
                                compact = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else if (actions.size >= 5 && maxWidth < FiveActionSingleRowMinWidth) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                        utilityActions.forEach { action ->
                            TerminalCapsulePillButton(
                                spec = action,
                                reducedMotion = reducedMotion,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    outputActions.forEach { action ->
                        TerminalCapsulePillButton(
                            spec = action,
                            reducedMotion = reducedMotion,
                            compact = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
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
                        val slotWeight = if (action.label.length >= 6) 1.16f else 1f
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
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        spec.emphasized && spec.enabled -> scheme.primaryContainer
        spec.emphasized -> scheme.surfaceContainerHighest
        compact -> scheme.surfaceContainerLowest
        else -> scheme.surfaceContainerHigh
    }
    val contentColor = when {
        spec.emphasized && spec.enabled -> scheme.onPrimaryContainer
        spec.enabled -> scheme.onSurface
        else -> scheme.onSurfaceVariant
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
            .heightIn(min = AppSpacing.minimumTouchTarget)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (spec.enabled) 1f else 0.45f),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 4.dp else 12.dp,
                vertical = 10.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(
                if (compact) 3.dp else 5.dp,
                Alignment.CenterHorizontally,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                modifier = Modifier.size(if (compact) 14.dp else 15.dp),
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
    canUseRoot: Boolean,
    commandDraft: String,
    onCommandDraftChange: (String) -> Unit,
    commandInputEnabled: Boolean,
    commandRunning: Boolean,
    onRunQuickProbe: (String) -> Unit,
    onSubmitCommand: () -> Unit,
    reducedMotion: Boolean,
    refreshEnabled: Boolean,
    onRefreshStatus: () -> Unit,
    onExportLogs: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 880.dp)
                .fillMaxHeight(0.86f),
            shape = BrandShapes.hero,
            color = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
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
                        color = scheme.secondaryContainer,
                        contentColor = scheme.onSecondaryContainer,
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
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = AppPillShape,
                        color = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurface,
                        modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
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
                    reducedMotion = reducedMotion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                TerminalCommandInputBar(
                    value = commandDraft,
                    onValueChange = onCommandDraftChange,
                    enabled = commandInputEnabled,
                    running = commandRunning,
                    reducedMotion = reducedMotion,
                    onSubmit = onSubmitCommand,
                )
                TerminalCommonCommandsRow(
                    commands = TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot),
                    canUseRoot = canUseRoot,
                    selectedCommand = commandDraft.trim(),
                    enabled = commandInputEnabled && !commandRunning,
                    onRunQuickProbe = onRunQuickProbe,
                    onSelectCommand = onCommandDraftChange,
                )
                TerminalCapsuleActionBar(
                    hasLogs = logs.isNotEmpty(),
                    refreshEnabled = refreshEnabled,
                    showExpandButton = false,
                    reducedMotion = reducedMotion,
                    onRefreshStatus = onRefreshStatus,
                    onExpand = {},
                    onExportLogs = onExportLogs,
                    onCopyLogs = onCopyLogs,
                    onClearLogs = onClearLogs,
                )
            }
        }
    }
}

@Composable
private fun TerminalExportDialog(
    lineCount: Int,
    onExportDirect: (TerminalExportFormat) -> Unit,
    onExportCustomLocation: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = BrandShapes.hero,
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.ui_console_export_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.ui_console_export_summary, lineCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                TerminalExportOptionRow(
                    title = stringResource(R.string.ui_console_export_log),
                    subtitle = stringResource(R.string.ui_console_export_log_hint),
                    containerColor = scheme.primaryContainer,
                    contentColor = scheme.onPrimaryContainer,
                    onClick = { onExportDirect(TerminalExportFormat.LOG) },
                )
                TerminalExportOptionRow(
                    title = stringResource(R.string.ui_console_export_txt),
                    subtitle = stringResource(R.string.ui_console_export_txt_hint),
                    containerColor = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                    onClick = { onExportDirect(TerminalExportFormat.TXT) },
                )
                if (onExportCustomLocation != null) {
                    TerminalExportOptionRow(
                        title = stringResource(R.string.ui_console_export_picker),
                        subtitle = stringResource(R.string.ui_console_export_picker_hint),
                        containerColor = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurface,
                        onClick = onExportCustomLocation,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.ui_console_export_cancel))
            }
        },
    )
}

@Composable
private fun TerminalExportOptionRow(
    title: String,
    subtitle: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = BrandShapes.card,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppSpacing.minimumTouchTarget),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = ExportConsoleIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun buildTerminalTranscript(
    logs: List<TerminalLogEntry>,
    scheme: ColorScheme,
    status: StatusColors,
): AnnotatedString = buildAnnotatedString {
    logs.forEachIndexed { index, entry ->
        if (index > 0) append('\n')
        if (entry.timestamp.isNotEmpty()) {
            withStyle(SpanStyle(color = scheme.onSurfaceVariant)) {
                append('[')
                append(entry.timestamp)
                append("] ")
            }
        }
        withStyle(
            SpanStyle(
                color = terminalLevelColor(entry.level, scheme, status),
                fontWeight = if (entry.level == TerminalLogLevel.COMMAND) FontWeight.SemiBold else FontWeight.Normal,
            ),
        ) {
            append(entry.message)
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

private val ClearInputIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleClearInput",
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
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }.build()
}

private val RunCommandIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleRunCommand",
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
            moveTo(7f, 5f); lineTo(19f, 12f); lineTo(7f, 19f); close()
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

private val ExportConsoleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ConsoleExport",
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
            moveTo(12f, 4f); lineTo(12f, 15f)
            moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
            moveTo(5f, 16f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 16f)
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
