package com.btmy.wifi7hotspot.ui.navigation

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.btmy.wifi7hotspot.FrameworkChannelState
import com.btmy.wifi7hotspot.PrivilegeState
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.RegulatoryDomainState
import com.btmy.wifi7hotspot.TerminalExportFormat
import com.btmy.wifi7hotspot.TerminalLogBuffer
import com.btmy.wifi7hotspot.TerminalLogEntry
import com.btmy.wifi7hotspot.TerminalLogLevel
import com.btmy.wifi7hotspot.ui.components.flatCardElevation
import com.btmy.wifi7hotspot.ui.components.rememberTactileCardState
import com.btmy.wifi7hotspot.ui.components.tactileCardMotion
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode
import com.btmy.wifi7hotspot.ui.theme.UiThemeMode
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers
import com.btmy.wifi7hotspot.ui.screens.home.HomeSampleGallery
import com.btmy.wifi7hotspot.ui.screens.home.HomeScreen
import com.btmy.wifi7hotspot.ui.screens.home.ProfilesScreen
import com.btmy.wifi7hotspot.ui.screens.home.SettingsScreen
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.screens.home.uiDockStyleLabelRes
import com.btmy.wifi7hotspot.ui.screens.home.uiLayoutModeLabelRes
import com.btmy.wifi7hotspot.ui.screens.profiles.ConfigBarPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.ConfigBarPrimaryAction
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Destination(val label: Int, val description: Int) {
    Home(R.string.ui_nav_home, R.string.ui_home_placeholder),
    Radio(R.string.ui_nav_radio, R.string.ui_radio_placeholder),
    Diagnostics(R.string.ui_nav_diagnostics, R.string.ui_diagnostics_placeholder),
}

/**
 * Live backend state and action bindings supplied by `ComposeMainActivity`; null in isolated UI preview mode.
 * 中文：由 `ComposeMainActivity` 注入的实时后台状态与操作回调集合；独立 UI 预览模式下为 `null`。
 */
@Stable
data class HotspotLiveBindings(
    val liveSample: HomeSample,
    val privilegeState: PrivilegeState,
    val availableChannels: List<Int>?,
    val channelHint: String?,
    val privilegedRfChip: String?,
    val operationBusy: Boolean,
    val canUse6Ghz: Boolean,
    val runningConfigDiffers: Boolean,
    val runningConfigKey: String,
    val staConcurrencyBlocking: Boolean = false,
    val staFrequencyMhz: Int? = null,
    val suppressMismatchRestart: Boolean = false,
    val showSixGhzRootDialog: Boolean,
    val regulatoryState: RegulatoryDomainState? = null,
    val autoUnlockRegdomOnLaunch: Boolean = false,
    val bypassStaApConcurrency: Boolean = false,
    val concurrencyBypassBusy: Boolean = false,
    val snackbarMessage: String?,
    val snackbarVersion: Int,
    val terminalLogs: List<TerminalLogEntry> = emptyList(),
    val terminalCommandRunning: Boolean = false,
    val onToggleHotspot: (RadioDraftState) -> Unit,
    val onCancelStartup: () -> Unit = {},
    val onSaveOnly: (RadioDraftState) -> Unit,
    val onSaveAndRestartRadio: (RadioDraftState) -> Unit,
    val onDisableWifiAndRetry: (RadioDraftState) -> Unit = {},
    val onSelectPrivilege: (PrivilegeState.Backend) -> Unit,
    val onUnlockClientSixGhz: () -> Unit = {},
    val onRestoreDefaultRegdom: () -> Unit = {},
    val onAutoUnlockRegdomChange: (Boolean) -> Unit = {},
    val onBypassStaApConcurrencyChange: (Boolean) -> Unit = {},
    val onBlockedSixGhz: () -> Unit,
    val onDismissSixGhzDialog: () -> Unit,
    val onDraftChanged: (RadioDraftState) -> Unit,
    val onConsumeSnackbar: () -> Unit,
    val onClearTerminalLogs: () -> Unit = {},
    val onCopyTerminalLogs: () -> Unit = {},
    val onExportTerminalLogs: (TerminalExportFormat) -> Unit = {},
    val onExportTerminalLogsToUri: (Uri, String) -> Unit = { _, _ -> },
    val onRefreshTerminalStatus: () -> Unit = {},
    val onRunTerminalCommand: (String) -> Unit = {},
)

private const val PendingActionStart = "start"
private const val PendingActionSaveRestart = "save_restart"

/**
 * Three-page Compose navigation shell (Dashboard, Profiles, Settings) shared by production and `uiPreview`.
 * Coordinates horizontal paging, adaptive dock/rail layouts, pending-config bar, and 6 GHz compliance dialogs.
 * 中文：控制台、配置与设置三页导航外壳（生产与 `uiPreview` 共用），统筹滑动分页、自适应导航、待应用配置条与 6 GHz 合规弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotApp(
    modifier: Modifier = Modifier,
    sampleState: SignalState = SignalState.Unknown,
    onToggleHotspot: () -> Unit = {},
    liveBindings: HotspotLiveBindings? = null,
    uiThemeMode: UiThemeMode = UiThemeMode.SYSTEM,
    onSelectUiThemeMode: ((UiThemeMode) -> Unit)? = null,
) {
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current
    val initialPersistedDraft = remember(context, inspectionMode, liveBindings != null) {
        if (liveBindings != null && !inspectionMode) RadioDraftStore.load(context) else RadioDraftState()
    }
    val initialRestartOnSave = remember(context, inspectionMode, liveBindings != null) {
        if (liveBindings != null && !inspectionMode) RadioDraftStore.loadRestartOnSave(context) else true
    }
    val initialLayoutMode = remember(context, inspectionMode, liveBindings != null) {
        if (liveBindings != null && !inspectionMode) RadioDraftStore.loadUiLayoutMode(context) else UiLayoutMode.AUTO
    }
    val initialDockStyle = remember(context, inspectionMode, liveBindings != null) {
        if (liveBindings != null && !inspectionMode) RadioDraftStore.loadUiDockStyle(context) else UiDockStyle.ARC
    }
    var route by rememberSaveable { mutableStateOf(DockDestination.Dashboard.name) }
    val selected = DockDestination.entries.firstOrNull { it.name == route } ?: DockDestination.Dashboard
    var savedDraft by rememberSaveable(stateSaver = RadioDraftState.Saver) {
        mutableStateOf(initialPersistedDraft)
    }
    var radioDraft by rememberSaveable(stateSaver = RadioDraftState.Saver) {
        mutableStateOf(initialPersistedDraft)
    }
    var restartHotspotOnSave by rememberSaveable { mutableStateOf(initialRestartOnSave) }
    var previewBypassConcurrency by rememberSaveable { mutableStateOf(false) }
    var layoutModeKey by rememberSaveable { mutableStateOf(initialLayoutMode.key) }
    var dockStyleKey by rememberSaveable { mutableStateOf(initialDockStyle.key) }
    var previewThemeModeKey by rememberSaveable { mutableStateOf(uiThemeMode.key) }
    val activeLayoutMode = UiLayoutMode.fromKey(layoutModeKey)
    val activeDockStyle = UiDockStyle.fromKey(dockStyleKey)
    val activeThemeMode = if (onSelectUiThemeMode != null) uiThemeMode else UiThemeMode.fromKey(previewThemeModeKey)
    val reducedMotion = AppTheme.reducedMotion
    fun selectThemeMode(mode: UiThemeMode) {
        if (onSelectUiThemeMode != null) {
            onSelectUiThemeMode(mode)
        } else {
            previewThemeModeKey = mode.key
        }
    }
    fun selectLayoutMode(mode: UiLayoutMode) {
        layoutModeKey = mode.key
        if (liveBindings != null && !inspectionMode) {
            RadioDraftStore.saveUiLayoutMode(context, mode)
        }
    }
    fun selectDockStyle(style: UiDockStyle) {
        dockStyleKey = style.key
        if (liveBindings != null && !inspectionMode) {
            RadioDraftStore.saveUiDockStyle(context, style)
        }
    }
    var pendingSixGhzAction by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedMismatchSignature by rememberSaveable { mutableStateOf<String?>(null) }
    var previewRestartPhase by remember { mutableStateOf<SignalState?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val savedOnlyNotice = stringResource(R.string.ui_config_saved_only_notice)
    val consoleCopiedNotice = stringResource(R.string.ui_console_copied)
    val consoleExportedTemplate = stringResource(R.string.ui_console_exported, "%s")
    val previewConsoleCleared = stringResource(R.string.console_cleared).trim()
    val previewSampleLine1 = stringResource(R.string.ui_console_preview_sample_1)
    val previewSampleLine2 = stringResource(R.string.ui_console_preview_sample_2)
    val previewSampleLine3 = stringResource(R.string.ui_console_preview_sample_3)
    var previewTerminalLogs by remember(previewSampleLine1, previewSampleLine2, previewSampleLine3) {
        mutableStateOf(
            listOf(
                TerminalLogEntry(1L, "12:00:00", TerminalLogLevel.SUCCESS, previewSampleLine1),
                TerminalLogEntry(2L, "12:00:01", TerminalLogLevel.COMMAND, previewSampleLine2),
                TerminalLogEntry(3L, "12:00:02", TerminalLogLevel.SUCCESS, previewSampleLine3),
            ),
        )
    }
    val pageSwipeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val pagerState = rememberPagerState(initialPage = selected.ordinal) {
        DockDestination.entries.size
    }
    var navLabelRevealKey by remember { mutableIntStateOf(0) }
    var programmaticTargetPage by remember { mutableStateOf<Int?>(null) }

    fun navigateTo(destination: DockDestination) {
        if (route != destination.name) {
            route = destination.name
        }
        navLabelRevealKey++
        val targetIdx = destination.ordinal
        if (pagerState.currentPage != targetIdx || pagerState.isScrollInProgress) {
            programmaticTargetPage = targetIdx
            coroutineScope.launch {
                try {
                    if (reducedMotion) {
                        pagerState.scrollToPage(targetIdx)
                    } else {
                        pagerState.animateScrollToPage(
                            page = targetIdx,
                            animationSpec = pageSwipeSpec,
                        )
                    }
                } finally {
                    if (programmaticTargetPage == targetIdx) {
                        programmaticTargetPage = null
                    }
                }
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { pageIdx ->
            if (programmaticTargetPage == null) {
                val swiped = DockDestination.entries[pageIdx]
                if (route != swiped.name) {
                    route = swiped.name
                    navLabelRevealKey++
                }
            }
        }
    }

    if (liveBindings != null) {
        LaunchedEffect(liveBindings.canUse6Ghz) {
            val wasClean = radioDraft.hasSameConfigAs(savedDraft)
            val adjusted = radioDraft.fallbackFromSixGhzIfNeeded(liveBindings.canUse6Ghz)
            if (adjusted != radioDraft) {
                radioDraft = adjusted
                if (wasClean) {
                    savedDraft = adjusted.clearNotices()
                }
            }
        }
        LaunchedEffect(radioDraft, liveBindings.privilegeState) {
            liveBindings.onDraftChanged(radioDraft)
        }
        LaunchedEffect(liveBindings.snackbarVersion, liveBindings.snackbarMessage) {
            val message = liveBindings.snackbarMessage
            if (!message.isNullOrBlank()) {
                snackbarHostState.showSnackbar(message)
                liveBindings.onConsumeSnackbar()
            }
        }
    } else if (previewRestartPhase != null) {
        LaunchedEffect(previewRestartPhase, reducedMotion) {
            when (previewRestartPhase) {
                SignalState.Stopping -> {
                    if (!reducedMotion) delay(450L)
                    previewRestartPhase = SignalState.Starting
                }
                SignalState.Starting -> {
                    if (!reducedMotion) delay(550L)
                    previewRestartPhase = null
                }
                else -> previewRestartPhase = null
            }
        }
    }

    val previewSample = remember(sampleState, radioDraft, previewRestartPhase) {
        val activePreviewState = previewRestartPhase ?: sampleState
        if (previewRestartPhase != null) {
            HomeSample(state = activePreviewState, isPreviewSample = true)
        } else {
            HomeSample.forState(activePreviewState, radioDraft)
        }
    }
    val effectiveSample = liveBindings?.liveSample ?: previewSample
    val effectiveState = effectiveSample.state
    val isBusy = (liveBindings?.operationBusy ?: false) || previewRestartPhase != null
    val isHotspotRunning = effectiveState == SignalState.Running
    val isPrivilegeChecking = liveBindings?.privilegeState?.availability == PrivilegeState.Availability.CHECKING
    val hasPendingChanges = !radioDraft.hasSameConfigAs(savedDraft)
    val mismatchSignature = remember(liveBindings?.runningConfigKey, radioDraft) {
        "${liveBindings?.runningConfigKey}|${radioDraft.multiBandMode.key}:${radioDraft.wifiGeneration.key}:${radioDraft.band.key}:" +
            "${radioDraft.primaryChannel}:${radioDraft.bandwidthMhz}:${radioDraft.security.key}:${radioDraft.ssidBroadcast}"
    }
    val notDismissed = dismissedMismatchSignature != mismatchSignature
    val needsRuntimeRestart = (liveBindings?.runningConfigDiffers == true) && notDismissed
    val staConcurrencyBlocking = (liveBindings?.staConcurrencyBlocking == true) && notDismissed
    val configBarPolicy = RadioDraftPolicy.resolveConfigBarPolicy(
        restartOnSave = restartHotspotOnSave,
        isHotspotRunning = isHotspotRunning,
        hasUnsavedEdits = hasPendingChanges,
        runningConfigDiffers = needsRuntimeRestart,
        staConcurrencyBlocking = staConcurrencyBlocking,
        suppressMismatchRestart = liveBindings?.suppressMismatchRestart == true,
    )
    val showConfigActionBar = !isBusy && configBarPolicy.visible

    fun commitSaveOnly() {
        val committed = radioDraft.clearNotices()
        radioDraft = committed
        savedDraft = committed
        if (liveBindings != null) {
            liveBindings.onSaveOnly(committed)
        } else {
            coroutineScope.launch { snackbarHostState.showSnackbar(savedOnlyNotice) }
        }
    }

    fun commitSaveAndRestart() {
        val committed = radioDraft.clearNotices()
        radioDraft = committed
        savedDraft = committed
        dismissedMismatchSignature = null
        if (liveBindings != null) {
            if (liveBindings.privilegeState.isReady) {
                navigateTo(DockDestination.Dashboard)
            }
            liveBindings.onSaveAndRestartRadio(committed)
        } else {
            navigateTo(DockDestination.Dashboard)
            if (sampleState == SignalState.Running) {
                previewRestartPhase = SignalState.Stopping
            } else {
                onToggleHotspot()
            }
        }
    }

    var configOverlayHeightPx by remember { mutableStateOf(0) }
    var classicDockHeightPx by remember { mutableStateOf(0) }
    val pageStates = rememberSaveableStateHolder()
    val slideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val isActiveOrBusy = isBusy ||
        effectiveState == SignalState.Running ||
        effectiveState == SignalState.Starting ||
        effectiveState == SignalState.Stopping
    val canCancelStartup = RadioDraftPolicy.canCancelStartup(
        isStarting = effectiveState == SignalState.Starting,
        isCancelling = false,
    )
    val fabEnabled = RadioDraftPolicy.isActionFabEnabled(
        isBusy = isBusy,
        isStarting = effectiveState == SignalState.Starting,
        isCancelling = false,
    )

    @Composable
    fun ActionFabControl(
        fabModifier: Modifier = Modifier,
        buttonSize: Dp = 68.dp,
        shadowDiscSize: Dp = 58.dp,
        iconSize: Dp = 26.dp,
    ) {
        HotspotActionFab(
            active = effectiveState == SignalState.Running ||
                effectiveState == SignalState.Starting ||
                effectiveState == SignalState.Stopping,
            visible = true,
            actionLabel = stringResource(
                if (canCancelStartup) R.string.ui_home_cancel_startup else effectiveState.action,
            ),
            stateLabel = stringResource(effectiveState.label),
            enabled = fabEnabled,
            buttonSize = buttonSize,
            shadowDiscSize = shadowDiscSize,
            iconSize = iconSize,
            onClick = {
                if (canCancelStartup) {
                    if (liveBindings != null) {
                        liveBindings.onCancelStartup()
                    } else {
                        previewRestartPhase = null
                    }
                    return@HotspotActionFab
                }
                val needsRegulatoryPrompt = RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                    band = radioDraft.band,
                    isActiveOrBusy = isActiveOrBusy,
                    privilegeReady = liveBindings?.privilegeState?.isReady ?: true,
                    canUse6Ghz = liveBindings?.canUse6Ghz ?: true,
                    multiBandMode = radioDraft.multiBandMode,
                )
                if (needsRegulatoryPrompt) {
                    pendingSixGhzAction = PendingActionStart
                } else if (liveBindings != null) {
                    if (!isActiveOrBusy && liveBindings.privilegeState.isReady) {
                        val committed = radioDraft.clearNotices()
                        radioDraft = committed
                        savedDraft = committed
                        navigateTo(DockDestination.Dashboard)
                    }
                    liveBindings.onToggleHotspot(radioDraft)
                } else {
                    if (!isActiveOrBusy) {
                        savedDraft = radioDraft.clearNotices()
                        navigateTo(DockDestination.Dashboard)
                    }
                    onToggleHotspot()
                }
            },
            modifier = fabModifier,
        )
    }

    @Composable
    fun PendingConfigOverlay(barModifier: Modifier = Modifier) {
        PendingRadioConfigBar(
            draft = radioDraft,
            policy = configBarPolicy,
            hasUnsavedEdits = hasPendingChanges,
            staFrequencyMhz = liveBindings?.staFrequencyMhz,
            enabled = !isBusy,
            onSecondaryAction = {
                if (hasPendingChanges) {
                    radioDraft = savedDraft
                } else {
                    dismissedMismatchSignature = mismatchSignature
                }
            },
            onSaveOnly = ::commitSaveOnly,
            onSaveAndRestart = {
                val canUse6Ghz = liveBindings?.canUse6Ghz ?: true
                val privilegeReady = liveBindings?.privilegeState?.isReady ?: true
                if (radioDraft.requiresRoot && !canUse6Ghz) {
                    liveBindings.onBlockedSixGhz()
                } else if (radioDraft.usesSixGhz && privilegeReady) {
                    pendingSixGhzAction = PendingActionSaveRestart
                } else {
                    commitSaveAndRestart()
                }
            },
            onDisableWifiAndRetry = {
                val committed = radioDraft.clearNotices()
                radioDraft = committed
                savedDraft = committed
                dismissedMismatchSignature = null
                if (liveBindings != null) {
                    if (committed.requiresRoot && !liveBindings.canUse6Ghz) {
                        liveBindings.onBlockedSixGhz()
                    } else {
                        if (liveBindings.privilegeState.isReady) {
                            navigateTo(DockDestination.Dashboard)
                        }
                        liveBindings.onDisableWifiAndRetry(committed)
                    }
                }
            },
            modifier = barModifier,
        )
    }

    @Composable
    fun PageHost(
        bottomClearance: Dp,
        pagePadding: Dp,
        maxContentWidth: Dp,
        hostModifier: Modifier = Modifier,
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = hostModifier.clipToBounds(),
            verticalAlignment = Alignment.Top,
            beyondViewportPageCount = 0,
        ) { pageIndex ->
            val page = DockDestination.entries[pageIndex]
            pageStates.SaveableStateProvider(page.name) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = bottomClearance)
                        .padding(pagePadding),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentModifier = Modifier
                        .widthIn(max = maxContentWidth)
                        .fillMaxWidth()
                    if (page == DockDestination.Dashboard) {
                        HomeScreen(
                            sample = effectiveSample,
                            modifier = contentModifier,
                            privilegedRfChip = liveBindings?.privilegedRfChip,
                            uiLayoutMode = activeLayoutMode,
                            terminalLogs = liveBindings?.terminalLogs ?: previewTerminalLogs,
                            canUseRoot = liveBindings?.canUse6Ghz ?: true,
                            terminalRefreshEnabled = if (liveBindings != null) {
                                !isBusy && !liveBindings.terminalCommandRunning
                            } else {
                                true
                            },
                            terminalCommandRunning = liveBindings?.terminalCommandRunning ?: false,
                            terminalCommandEnabled = if (liveBindings != null) {
                                !isBusy && !liveBindings.terminalCommandRunning
                            } else {
                                true
                            },
                            onRunTerminalCommand = { rawCmd ->
                                if (liveBindings != null) {
                                    liveBindings.onRunTerminalCommand(rawCmd)
                                } else {
                                    val trimmed = rawCmd.trim()
                                    if (trimmed.equals("clear", ignoreCase = true)) {
                                        val nextId = (previewTerminalLogs.lastOrNull()?.id ?: 0L) + 1L
                                        previewTerminalLogs = listOf(
                                            TerminalLogEntry(nextId, "12:00:00", TerminalLogLevel.SUCCESS, previewConsoleCleared),
                                        )
                                    } else if (trimmed.isNotEmpty()) {
                                        val nextId = (previewTerminalLogs.lastOrNull()?.id ?: 0L) + 1L
                                        previewTerminalLogs = previewTerminalLogs + listOf(
                                            TerminalLogEntry(nextId, "12:00:03", TerminalLogLevel.COMMAND, "$ $trimmed"),
                                            TerminalLogEntry(nextId + 1L, "12:00:03", TerminalLogLevel.INFO, previewSampleLine3),
                                        )
                                    }
                                }
                            },
                            onRefreshTerminalStatus = {
                                if (liveBindings != null) {
                                    liveBindings.onRefreshTerminalStatus()
                                } else {
                                    val nextId = (previewTerminalLogs.lastOrNull()?.id ?: 0L) + 1L
                                    previewTerminalLogs = previewTerminalLogs + listOf(
                                        TerminalLogEntry(nextId, "12:00:03", TerminalLogLevel.COMMAND, previewSampleLine2),
                                        TerminalLogEntry(nextId + 1L, "12:00:03", TerminalLogLevel.SUCCESS, previewSampleLine3),
                                    )
                                }
                            },
                            onCopyTerminalLogs = {
                                if (liveBindings != null) {
                                    liveBindings.onCopyTerminalLogs()
                                } else {
                                    coroutineScope.launch { snackbarHostState.showSnackbar(consoleCopiedNotice) }
                                }
                            },
                            onExportTerminalLogs = { format ->
                                if (liveBindings != null) {
                                    liveBindings.onExportTerminalLogs(format)
                                } else {
                                    val previewName = TerminalLogBuffer.buildExportFileName(format)
                                    val notice = consoleExportedTemplate.replace(
                                        "%s",
                                        "Download/${TerminalLogBuffer.EXPORT_SUBDIR}/$previewName",
                                    )
                                    coroutineScope.launch { snackbarHostState.showSnackbar(notice) }
                                }
                            },
                            onExportTerminalLogsToUri = { uri, fallbackName ->
                                if (liveBindings != null) {
                                    liveBindings.onExportTerminalLogsToUri(uri, fallbackName)
                                } else {
                                    val notice = consoleExportedTemplate.replace("%s", fallbackName)
                                    coroutineScope.launch { snackbarHostState.showSnackbar(notice) }
                                }
                            },
                            onClearTerminalLogs = {
                                if (liveBindings != null) {
                                    liveBindings.onClearTerminalLogs()
                                } else {
                                    val nextId = (previewTerminalLogs.lastOrNull()?.id ?: 0L) + 1L
                                    previewTerminalLogs = listOf(
                                        TerminalLogEntry(nextId, "12:00:00", TerminalLogLevel.SUCCESS, previewConsoleCleared),
                                    )
                                }
                            },
                        )
                    } else if (page == DockDestination.Profiles) {
                        ProfilesScreen(
                            draft = radioDraft,
                            onDraftChange = { radioDraft = it },
                            modifier = contentModifier,
                            availableChannels = liveBindings?.availableChannels,
                            channelHint = liveBindings?.channelHint,
                            canUse6Ghz = liveBindings?.canUse6Ghz ?: true,
                            onBlockedSixGhz = { liveBindings?.onBlockedSixGhz?.invoke() },
                            controlsEnabled = !isBusy,
                            uiLayoutMode = activeLayoutMode,
                        )
                    } else {
                        SettingsScreen(
                            draft = radioDraft,
                            onDraftChange = { radioDraft = it },
                            modifier = contentModifier,
                            privilegeState = liveBindings?.privilegeState,
                            onSelectPrivilege = liveBindings?.onSelectPrivilege,
                            privilegeEnabled = !isBusy && !isPrivilegeChecking,
                            languageEnabled = !isBusy && !isPrivilegeChecking,
                            controlsEnabled = !isBusy,
                            restartHotspotOnSave = restartHotspotOnSave,
                            onRestartHotspotOnSaveChange = { enabled ->
                                restartHotspotOnSave = enabled
                                if (enabled) {
                                    dismissedMismatchSignature = null
                                }
                                if (liveBindings != null && !inspectionMode) {
                                    RadioDraftStore.saveRestartOnSave(context, enabled)
                                }
                            },
                            uiLayoutMode = activeLayoutMode,
                            onSelectUiLayoutMode = ::selectLayoutMode,
                            uiDockStyle = activeDockStyle,
                            onSelectUiDockStyle = ::selectDockStyle,
                            uiThemeMode = activeThemeMode,
                            onSelectUiThemeMode = ::selectThemeMode,
                            regulatoryState = liveBindings?.regulatoryState,
                            autoUnlockRegdomOnLaunch = liveBindings?.autoUnlockRegdomOnLaunch ?: false,
                            onUnlockClientSixGhz = { liveBindings?.onUnlockClientSixGhz?.invoke() },
                            onRestoreDefaultRegdom = { liveBindings?.onRestoreDefaultRegdom?.invoke() },
                            onAutoUnlockRegdomChange = { enabled ->
                                liveBindings?.onAutoUnlockRegdomChange?.invoke(enabled)
                            },
                            bypassStaApConcurrency = liveBindings?.bypassStaApConcurrency ?: previewBypassConcurrency,
                            concurrencyBypassBusy = liveBindings?.concurrencyBypassBusy ?: false,
                            onBypassStaApConcurrencyChange = { enabled ->
                                if (liveBindings != null) {
                                    liveBindings.onBypassStaApConcurrencyChange(enabled)
                                } else {
                                    previewBypassConcurrency = enabled
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val realDensity = LocalDensity.current
            val previewScale = AppSpacing.previewDensityScale(maxWidth, activeLayoutMode)
            val effectiveDensity = remember(realDensity, previewScale) {
                if (previewScale >= 0.999f) realDensity
                else Density(density = realDensity.density * previewScale, fontScale = realDensity.fontScale)
            }
            CompositionLocalProvider(LocalDensity provides effectiveDensity) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val currentDensity = LocalDensity.current
                    val configOverlayHeight = with(currentDensity) { configOverlayHeightPx.toDp() }
                    val classicDockHeight = with(currentDensity) { classicDockHeightPx.toDp() }
                    val usesRail = AppSpacing.usesNavigationRail(maxWidth, activeLayoutMode)
                    val extendedRail = AppSpacing.usesExtendedRail(maxWidth, activeLayoutMode)
                    val isArcStyle = activeDockStyle == UiDockStyle.ARC
                    val showLeftRail = usesRail && !isArcStyle
                    val pagePadding = if (activeLayoutMode == UiLayoutMode.PHONE) {
                        AppSpacing.page
                    } else {
                        AppSpacing.pagePadding(maxWidth)
                    }
                    val compactMaxWidth = if (activeLayoutMode == UiLayoutMode.PHONE) {
                        AppSpacing.phonePreviewMaxWidth
                    } else {
                        AppSpacing.maxReadableContentWidth
                    }
                    val bottomInset = if (usesRail) pagePadding else AppSpacing.page
                    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
                    val fastEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()

                    // Smoothly scale the single persistent Start/Stop FAB between Classic
                    // (64dp = FloatingToolbarDefaults.ContainerSize) and Arc (80dp).
                    val fabBtnSize by animateDpAsState(
                        targetValue = if (isArcStyle) AppSpacing.arcDockFabSize else ClassicDockContainerHeight,
                        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        label = "Start FAB size",
                    )
                    val fabDiscSize by animateDpAsState(
                        targetValue = if (isArcStyle) AppSpacing.arcDockFabShadowDiscSize else 54.dp,
                        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        label = "Start FAB disc size",
                    )
                    val fabIcoSize by animateDpAsState(
                        targetValue = if (isArcStyle) AppSpacing.arcDockFabIconSize else 26.dp,
                        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        label = "Start FAB icon size",
                    )

                    Row(Modifier.fillMaxSize()) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showLeftRail,
                            enter = expandHorizontally(
                                animationSpec = spatialSizeSpec,
                                expandFrom = Alignment.Start,
                            ) + fadeIn(animationSpec = effectsSpec),
                            exit = shrinkHorizontally(
                                animationSpec = spatialSizeSpec,
                                shrinkTowards = Alignment.Start,
                            ) + fadeOut(animationSpec = fastEffectsSpec),
                            label = "Adaptive navigation rail",
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = AppSpacing.page, top = pagePadding, bottom = pagePadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                AdaptiveNavigationRail(
                                    selected = selected,
                                    onSelect = ::navigateTo,
                                    extended = extendedRail,
                                    externalRevealKey = navLabelRevealKey,
                                )
                            }
                        }

                        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                            val paneWidth = maxWidth
                            val sideBySideConfigBar = when {
                                showLeftRail -> true
                                isArcStyle -> paneWidth >= 560.dp
                                else -> false
                            }
                            val configEndPadding = when {
                                showLeftRail -> pagePadding + ClassicDockContainerHeight + ClassicDockToFabGap
                                isArcStyle && sideBySideConfigBar ->
                                    pagePadding + AppSpacing.arcDockClusterSize + AppSpacing.cardGap
                                else -> pagePadding
                            }
                            val baseNavClearance = when {
                                isArcStyle -> AppSpacing.arcDockClusterSize + bottomInset + AppSpacing.grid
                                showLeftRail -> ClassicDockContainerHeight + bottomInset + AppSpacing.grid
                                else -> classicDockHeight.coerceAtLeast(ClassicDockContainerHeight) + bottomInset + AppSpacing.titleGap
                            }
                            val configBottomPadding = if (sideBySideConfigBar) bottomInset else baseNavClearance
                            val targetPageClearance = if (sideBySideConfigBar) {
                                maxOf(baseNavClearance, configOverlayHeight + bottomInset)
                            } else {
                                baseNavClearance + configOverlayHeight
                            }
                            val smoothClearance by animateDpAsState(
                                targetValue = targetPageClearance,
                                animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                label = "Page bottom clearance",
                            )

                            PageHost(
                                bottomClearance = smoothClearance,
                                pagePadding = pagePadding,
                                maxContentWidth = if (usesRail) AppSpacing.maxExpandedContentWidth else compactMaxWidth,
                                hostModifier = Modifier.fillMaxSize(),
                            )

                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(start = pagePadding, end = configEndPadding)
                                    .padding(bottom = smoothClearance + AppSpacing.grid),
                            )

                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(
                                        start = pagePadding,
                                        end = configEndPadding,
                                        bottom = configBottomPadding,
                                    )
                                    .onSizeChanged { configOverlayHeightPx = it.height },
                                contentAlignment = Alignment.Center,
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = showConfigActionBar,
                                    enter = expandVertically(
                                        animationSpec = spatialSizeSpec,
                                        expandFrom = Alignment.Bottom,
                                    ) + fadeIn(animationSpec = effectsSpec),
                                    exit = shrinkVertically(
                                        animationSpec = spatialSizeSpec,
                                        shrinkTowards = Alignment.Bottom,
                                    ) + fadeOut(animationSpec = fastEffectsSpec),
                                    label = "Pending radio config bar",
                                ) {
                                    PendingConfigOverlay(
                                        barModifier = Modifier
                                            .widthIn(max = if (usesRail) 640.dp else 560.dp)
                                            .fillMaxWidth(),
                                    )
                                }
                            }

                            // Layer 2 (behind Start button): 3 separate single-layer MD3E polygon buttons
                            // splitting radially out of the Start button center (unique shapes per summon).
                            ArcFloatingDock(
                                expanded = isArcStyle,
                                selected = selected,
                                onSelect = ::navigateTo,
                                externalRevealKey = navLabelRevealKey,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(start = pagePadding, end = pagePadding, bottom = bottomInset),
                            )

                            // Layer 3: Classic bottom FloatingDock — aligned to MD3E FloatingToolbar
                            // (64dp height, 8dp ToolbarToFabGap, 16dp ScreenOffset, max 312dp width).
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .fillMaxWidth()
                                    .padding(
                                        start = pagePadding,
                                        end = pagePadding + ClassicDockContainerHeight + ClassicDockToFabGap,
                                        bottom = bottomInset,
                                    ),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !isArcStyle && !usesRail,
                                    enter = slideInVertically(
                                        animationSpec = slideSpec,
                                        initialOffsetY = { fullHeight -> fullHeight * 2 },
                                    ) + fadeIn(animationSpec = effectsSpec),
                                    exit = slideOutVertically(
                                        animationSpec = slideSpec,
                                        targetOffsetY = { fullHeight -> fullHeight * 2 },
                                    ) + fadeOut(animationSpec = fastEffectsSpec),
                                    label = "Classic dock vertical sink",
                                ) {
                                    FloatingDock(
                                        selected = selected,
                                        onSelect = ::navigateTo,
                                        externalRevealKey = navLabelRevealKey,
                                        modifier = Modifier
                                            .widthIn(max = ClassicDockMaxWidth)
                                            .fillMaxWidth()
                                            .onSizeChanged { classicDockHeightPx = it.height },
                                    )
                                }
                            }

                            // Layer 4 (frontmost): Single persistent Start/Stop button anchored at BottomEnd
                            // so satellite polygon buttons visually emerge from / tuck into its core.
                            ActionFabControl(
                                buttonSize = fabBtnSize,
                                shadowDiscSize = fabDiscSize,
                                iconSize = fabIcoSize,
                                fabModifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = pagePadding, bottom = bottomInset),
                            )
                        }
                    }
                }
            }
        }
        if (liveBindings?.showSixGhzRootDialog == true) {
            AlertDialog(
                onDismissRequest = liveBindings.onDismissSixGhzDialog,
                title = { Text(stringResource(R.string.title_6g_unavailable)) },
                text = { Text(stringResource(R.string.warn_6g_requires_root)) },
                confirmButton = {
                    TextButton(onClick = liveBindings.onDismissSixGhzDialog) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            )
        }
        if (pendingSixGhzAction != null) {
            val action = pendingSixGhzAction
            AlertDialog(
                onDismissRequest = { pendingSixGhzAction = null },
                title = { Text(stringResource(R.string.ui_6g_regulatory_title)) },
                text = { Text(stringResource(R.string.ui_6g_regulatory_message)) },
                dismissButton = {
                    TextButton(onClick = { pendingSixGhzAction = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingSixGhzAction = null
                            if (!radioDraft.usesSixGhz) return@TextButton
                            if (action == PendingActionSaveRestart) {
                                commitSaveAndRestart()
                            } else if (liveBindings != null) {
                                val committed = radioDraft.clearNotices()
                                radioDraft = committed
                                savedDraft = committed
                                navigateTo(DockDestination.Dashboard)
                                liveBindings.onToggleHotspot(committed)
                            } else {
                                savedDraft = radioDraft.clearNotices()
                                navigateTo(DockDestination.Dashboard)
                                onToggleHotspot()
                            }
                        },
                    ) {
                        Text(stringResource(R.string.ui_6g_regulatory_confirm_start))
                    }
                },
            )
        }
    }
}

@Composable
private fun PendingRadioConfigBar(
    draft: RadioDraftState,
    policy: ConfigBarPolicy,
    hasUnsavedEdits: Boolean,
    staFrequencyMhz: Int?,
    enabled: Boolean,
    onSecondaryAction: () -> Unit,
    onSaveOnly: () -> Unit,
    onSaveAndRestart: () -> Unit,
    onDisableWifiAndRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tactile = rememberTactileCardState()
    val channelText = if (draft.primaryChannel == RadioDraftPolicy.AUTO_CHANNEL) {
        stringResource(R.string.ui_config_summary_auto)
    } else {
        stringResource(R.string.ui_config_summary_ch, draft.primaryChannel)
    }
    val securityShort = when (draft.security) {
        RadioConfig.Security.WPA2_PSK -> "WPA2"
        RadioConfig.Security.WPA2_WPA3_MIXED -> "WPA2/WPA3"
        RadioConfig.Security.WPA3_SAE -> "WPA3"
    }
    val isStaAction = policy.primaryAction == ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY
    val isStaChannelLock = isStaAction &&
        draft.band != RadioConfig.Band.BAND_6G &&
        draft.primaryChannel != RadioDraftPolicy.AUTO_CHANNEL &&
        (draft.band != RadioConfig.Band.BAND_5G || draft.bandwidthMhz < 160)
    val summary = if (isStaAction) {
        val staBandLabel = staFrequencyMhz?.let { freq ->
            when (FrameworkChannelState.bandFromFrequency(freq)) {
                FrameworkChannelState.Band.GHZ_24 -> "2.4 GHz"
                FrameworkChannelState.Band.GHZ_5 -> "5 GHz"
                FrameworkChannelState.Band.GHZ_6 -> "6 GHz"
                FrameworkChannelState.Band.UNKNOWN -> "Wi-Fi"
            }
        } ?: "Wi-Fi"
        if (isStaChannelLock) {
            stringResource(
                R.string.ui_sta_concurrency_bar_subtitle_channel,
                staBandLabel,
                draft.band.displayName,
                draft.primaryChannel,
            )
        } else {
            stringResource(
                R.string.ui_sta_concurrency_bar_subtitle,
                staBandLabel,
                draft.band.displayName,
                draft.bandwidthMhz,
            )
        }
    } else {
        buildList {
            if (draft.multiBandMode.isDualBand) {
                add(draft.multiBandMode.displayLabel)
            } else {
                add(draft.band.displayName)
            }
            add(channelText)
            if (draft.multiBandMode.isDualBand) {
                add("${draft.bandwidthMhz}+${draft.multiBandMode.companionBandwidthMhz} MHz")
            } else {
                add("${draft.bandwidthMhz} MHz")
            }
            add(securityShort)
            if (!draft.ssidBroadcast) {
                add(stringResource(R.string.ui_config_summary_hidden))
            }
        }.joinToString(" · ")
    }

    val titleRes = when (policy.primaryAction) {
        ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY -> when {
            draft.band == RadioConfig.Band.BAND_6G -> R.string.ui_sta_concurrency_bar_title_6g
            isStaChannelLock -> R.string.ui_sta_concurrency_bar_title_channel
            else -> R.string.ui_sta_concurrency_bar_title_5g
        }
        ConfigBarPrimaryAction.SAVE_AND_RESTART,
        ConfigBarPrimaryAction.RESTART_ONLY,
        -> R.string.ui_config_restart_required_title
        ConfigBarPrimaryAction.SAVE_ONLY,
        ConfigBarPrimaryAction.SAVE_AND_START,
        -> R.string.ui_config_pending_title
    }
    val primaryRes = when (policy.primaryAction) {
        ConfigBarPrimaryAction.SAVE_ONLY -> R.string.ui_config_save_settings
        ConfigBarPrimaryAction.SAVE_AND_START -> R.string.ui_config_save_and_start
        ConfigBarPrimaryAction.SAVE_AND_RESTART -> R.string.ui_config_save_and_restart_hotspot
        ConfigBarPrimaryAction.RESTART_ONLY -> R.string.ui_config_restart_hotspot
        ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY -> R.string.ui_sta_concurrency_disable_wifi_retry
    }
    val primaryClick = when (policy.primaryAction) {
        ConfigBarPrimaryAction.SAVE_ONLY -> onSaveOnly
        ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY -> onDisableWifiAndRetry
        else -> onSaveAndRestart
    }
    val secondaryRes = if (hasUnsavedEdits) {
        R.string.ui_config_discard
    } else {
        R.string.ui_config_restart_later
    }

    Surface(
        onClick = {},
        modifier = modifier.tactileCardMotion(tactile),
        shape = BrandShapes.card,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
        shadowElevation = 0.dp,
        interactionSource = tactile.interactionSource,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.card, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextButton(
                    onClick = onSecondaryAction,
                    enabled = enabled,
                ) {
                    Text(stringResource(secondaryRes))
                }
                if (policy.showSaveOnlyTonal) {
                    FilledTonalButton(
                        onClick = onSaveOnly,
                        enabled = enabled,
                    ) {
                        Text(stringResource(R.string.ui_config_save_only))
                    }
                }
                Button(
                    onClick = primaryClick,
                    enabled = enabled,
                ) {
                    Text(stringResource(primaryRes))
                }
            }
        }
    }
}

/** Alternative navigation retained for later information-architecture decisions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NavigationShellPreview(modifier: Modifier = Modifier) {
    // Stable route key survives Activity recreation and compact/expanded layout changes.
    var route by rememberSaveable { mutableStateOf(Destination.Home.name) }
    val selected = Destination.entries.firstOrNull { it.name == route } ?: Destination.Home
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= AppSpacing.railBreakpoint
        val pagePadding = AppSpacing.pagePadding(maxWidth)
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                NavigationRail {
                    Destination.entries.forEach { destination ->
                        NavigationRailItem(
                            selected = selected == destination,
                            onClick = { route = destination.name },
                            icon = { DestinationIcon(destination) },
                            label = { Text(stringResource(destination.label)) },
                            alwaysShowLabel = true,
                        )
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                // Rail handles its own insets; the content scaffold owns the remaining area.
                topBar = {
                    TopAppBar(title = {
                        Text(stringResource(if (selected == Destination.Home) R.string.app_name else selected.label))
                    })
                },
                bottomBar = {
                    if (!wide) {
                        NavigationBar {
                            Destination.entries.forEach { destination ->
                                NavigationBarItem(
                                    selected = selected == destination,
                                    onClick = { route = destination.name },
                                    icon = { DestinationIcon(destination) },
                                    label = { Text(stringResource(destination.label)) },
                                    alwaysShowLabel = true,
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Column(
                    Modifier.fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = pagePadding, vertical = AppSpacing.page),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.group),
                ) {
                    Text(stringResource(selected.label), style = MaterialTheme.typography.headlineSmall)
                    if (selected == Destination.Home) {
                        HomeSampleGallery()
                    } else {
                        val tactile = rememberTactileCardState()
                        Card(
                            onClick = {},
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactileCardMotion(tactile),
                            elevation = flatCardElevation(),
                            interactionSource = tactile.interactionSource,
                        ) {
                            Column(
                                Modifier.padding(AppSpacing.card),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                            ) {
                                Text(stringResource(R.string.ui_placeholder_title), style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(selected.description), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.ui_preview_notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(destination: Destination) {
    Icon(
        imageVector = navigationIcons.getValue(destination),
        contentDescription = null, // Navigation item's visible label supplies its accessible name.
        modifier = Modifier.size(AppSpacing.icon),
    )
}

// Original line symbols on a 24-unit vector grid. Rendered color comes from the M3 Icon role.
private val navigationIcons = Destination.entries.associateWith { destination ->
    ImageVector.Builder(
        name = destination.name,
        defaultWidth = AppSpacing.icon,
        defaultHeight = AppSpacing.icon,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
            when (destination) {
                Destination.Home -> {
                    moveTo(3f, 10f); lineTo(12f, 3f); lineTo(21f, 10f)
                    moveTo(6f, 9f); lineTo(6f, 21f); lineTo(18f, 21f); lineTo(18f, 9f)
                    moveTo(10f, 21f); lineTo(10f, 15f); lineTo(14f, 15f); lineTo(14f, 21f)
                }
                Destination.Radio -> {
                    moveTo(4f, 19f); lineTo(4f, 14f)
                    moveTo(9f, 19f); lineTo(9f, 10f)
                    moveTo(14f, 19f); lineTo(14f, 6f)
                    moveTo(19f, 19f); lineTo(19f, 3f)
                }
                Destination.Diagnostics -> {
                    moveTo(3f, 12f); lineTo(7f, 12f); lineTo(10f, 5f)
                    lineTo(14f, 19f); lineTo(17f, 12f); lineTo(21f, 12f)
                }
            }
        }
    }.build()
}

@Preview(name = "Navigation / phone", widthDp = 360, heightDp = 800)
@Preview(name = "Navigation / dark / 200%", widthDp = 360, heightDp = 800,
    fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Navigation / foldable unfolded", widthDp = 700, heightDp = 820)
@Preview(name = "Navigation / rail", widthDp = 840, heightDp = 600)
@Preview(name = "Navigation / tablet", widthDp = 1180, heightDp = 800)
@Composable
private fun NavigationPreview() {
    AppTheme(dynamicColor = false) { HotspotApp() }
}
