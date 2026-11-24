package com.btmy.wifi7hotspot.ui.navigation

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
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
import com.btmy.wifi7hotspot.ui.components.flatCardElevation
import com.btmy.wifi7hotspot.ui.components.rememberTactileCardState
import com.btmy.wifi7hotspot.ui.components.tactileCardMotion
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode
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

/** Live backend bindings supplied by ComposeMainActivity; null in isolated UI preview mode. */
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
    val snackbarMessage: String?,
    val snackbarVersion: Int,
    val onToggleHotspot: (RadioDraftState) -> Unit,
    val onCancelStartup: () -> Unit = {},
    val onSaveOnly: (RadioDraftState) -> Unit,
    val onSaveAndRestartRadio: (RadioDraftState) -> Unit,
    val onDisableWifiAndRetry: (RadioDraftState) -> Unit = {},
    val onSelectPrivilege: (PrivilegeState.Backend) -> Unit,
    val onUnlockClientSixGhz: () -> Unit = {},
    val onRestoreDefaultRegdom: () -> Unit = {},
    val onAutoUnlockRegdomChange: (Boolean) -> Unit = {},
    val onBlockedSixGhz: () -> Unit,
    val onDismissSixGhzDialog: () -> Unit,
    val onDraftChanged: (RadioDraftState) -> Unit,
    val onConsumeSnackbar: () -> Unit,
)

private const val PendingActionStart = "start"
private const val PendingActionSaveRestart = "save_restart"

/** Three-page Compose navigation shell shared by the real app (with liveBindings) and uiPreview. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotApp(
    modifier: Modifier = Modifier,
    sampleState: SignalState = SignalState.Unknown,
    onToggleHotspot: () -> Unit = {},
    liveBindings: HotspotLiveBindings? = null,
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
    var layoutModeKey by rememberSaveable { mutableStateOf(initialLayoutMode.key) }
    var dockStyleKey by rememberSaveable { mutableStateOf(initialDockStyle.key) }
    var dockTransitionFrom by remember { mutableStateOf<UiDockStyle?>(null) }
    var quickLayoutExpanded by rememberSaveable { mutableStateOf(false) }
    val activeLayoutMode = UiLayoutMode.fromKey(layoutModeKey)
    val activeDockStyle = UiDockStyle.fromKey(dockStyleKey)
    val reducedMotion = AppTheme.reducedMotion
    fun selectLayoutMode(mode: UiLayoutMode) {
        layoutModeKey = mode.key
        if (mode == UiLayoutMode.AUTO) {
            quickLayoutExpanded = false
        }
        if (liveBindings != null && !inspectionMode) {
            RadioDraftStore.saveUiLayoutMode(context, mode)
        }
    }
    fun selectDockStyle(style: UiDockStyle) {
        val current = UiDockStyle.fromKey(dockStyleKey)
        if (style != current) {
            dockTransitionFrom = if (reducedMotion) null else current
        }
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
        "${liveBindings?.runningConfigKey}|${radioDraft.wifiGeneration.key}:${radioDraft.band.key}:" +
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
                route = DockDestination.Dashboard.name
            }
            liveBindings.onSaveAndRestartRadio(committed)
        } else {
            route = DockDestination.Dashboard.name
            if (sampleState == SignalState.Running) {
                previewRestartPhase = SignalState.Stopping
            } else {
                onToggleHotspot()
            }
        }
    }

    var dockHeightPx by remember { mutableStateOf(0) }
    var railOverlayHeightPx by remember { mutableStateOf(0) }
    var arcOverlayHeightPx by remember { mutableStateOf(0) }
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
                )
                if (needsRegulatoryPrompt) {
                    pendingSixGhzAction = PendingActionStart
                } else if (liveBindings != null) {
                    if (!isActiveOrBusy && liveBindings.privilegeState.isReady) {
                        val committed = radioDraft.clearNotices()
                        radioDraft = committed
                        savedDraft = committed
                        route = DockDestination.Dashboard.name
                    }
                    liveBindings.onToggleHotspot(radioDraft)
                } else {
                    if (!isActiveOrBusy) {
                        savedDraft = radioDraft.clearNotices()
                        route = DockDestination.Dashboard.name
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
                if (radioDraft.band == RadioConfig.Band.BAND_6G && !canUse6Ghz) {
                    liveBindings?.onBlockedSixGhz?.invoke()
                } else if (radioDraft.band == RadioConfig.Band.BAND_6G && privilegeReady) {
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
                    if (committed.band == RadioConfig.Band.BAND_6G && !liveBindings.canUse6Ghz) {
                        liveBindings.onBlockedSixGhz()
                    } else {
                        if (liveBindings.privilegeState.isReady) {
                            route = DockDestination.Dashboard.name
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
        verticalTransition: Boolean,
        hostModifier: Modifier = Modifier,
    ) {
        AnimatedContent(
            targetState = selected,
            modifier = hostModifier.clipToBounds(),
            transitionSpec = {
                if (reducedMotion) {
                    // Reduced keeps standard crossfade; OS-disabled animations snap via DisabledScheme.
                    fadeIn(animationSpec = effectsSpec) togetherWith fadeOut(animationSpec = effectsSpec)
                } else {
                    val forward = targetState.ordinal > initialState.ordinal
                    val direction = if (verticalTransition) {
                        if (forward) AnimatedContentTransitionScope.SlideDirection.Up
                        else AnimatedContentTransitionScope.SlideDirection.Down
                    } else {
                        if (forward) AnimatedContentTransitionScope.SlideDirection.Left
                        else AnimatedContentTransitionScope.SlideDirection.Right
                    }
                    (slideIntoContainer(direction, animationSpec = slideSpec) togetherWith
                        slideOutOfContainer(direction, animationSpec = slideSpec)).using(null)
                }
            },
            label = "Dock page slide",
        ) { page ->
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
                            regulatoryState = liveBindings?.regulatoryState,
                            autoUnlockRegdomOnLaunch = liveBindings?.autoUnlockRegdomOnLaunch ?: false,
                            onUnlockClientSixGhz = { liveBindings?.onUnlockClientSixGhz?.invoke() },
                            onRestoreDefaultRegdom = { liveBindings?.onRestoreDefaultRegdom?.invoke() },
                            onAutoUnlockRegdomChange = { enabled ->
                                liveBindings?.onAutoUnlockRegdomChange?.invoke(enabled)
                            },
                        )
                    }
                }
            }
        }
    }

    // Native 1:1 quick layout switcher header sits above the scaled preview viewport so even
    // when previewing 1120dp Tablet mode on a slab phone, switching back stays finger-friendly.
    Column(modifier.fillMaxSize()) {
        LayoutQuickSwitchBar(
            activeMode = activeLayoutMode,
            activeDockStyle = activeDockStyle,
            expanded = quickLayoutExpanded || activeLayoutMode != UiLayoutMode.AUTO,
            onExpand = { quickLayoutExpanded = true },
            onSelectMode = ::selectLayoutMode,
            onToggleDockStyle = {
                selectDockStyle(
                    if (activeDockStyle == UiDockStyle.ARC) UiDockStyle.CLASSIC else UiDockStyle.ARC,
                )
            },
        )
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
                    val dockHeight = with(currentDensity) { dockHeightPx.toDp() }
                    val railOverlayHeight = with(currentDensity) { railOverlayHeightPx.toDp() }
                    val arcOverlayHeight = with(currentDensity) { arcOverlayHeightPx.toDp() }
                    val usesRail = AppSpacing.usesNavigationRail(maxWidth, activeLayoutMode)
                    val extendedRail = AppSpacing.usesExtendedRail(maxWidth, activeLayoutMode)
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

                    val showLeftRail = usesRail &&
                        activeDockStyle == UiDockStyle.CLASSIC &&
                        dockTransitionFrom == null

                    if (showLeftRail) {
                        val fabClearance = 68.dp + pagePadding + AppSpacing.grid
                        val fabHorizontalClearance = pagePadding + 68.dp + AppSpacing.cardGap
                        Row(Modifier.fillMaxSize()) {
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
                                    onSelect = { route = it.name },
                                    extended = extendedRail,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                PageHost(
                                    bottomClearance = maxOf(railOverlayHeight, fabClearance),
                                    pagePadding = pagePadding,
                                    maxContentWidth = AppSpacing.maxExpandedContentWidth,
                                    verticalTransition = true,
                                    hostModifier = Modifier.fillMaxSize(),
                                )
                                SnackbarHost(
                                    hostState = snackbarHostState,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(start = pagePadding, end = fabHorizontalClearance)
                                        .padding(bottom = maxOf(railOverlayHeight, pagePadding) + AppSpacing.grid),
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .onSizeChanged { railOverlayHeightPx = it.height }
                                        .padding(
                                            start = pagePadding,
                                            end = fabHorizontalClearance,
                                            top = AppSpacing.cardGap,
                                            bottom = pagePadding,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = showConfigActionBar,
                                        enter = expandVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            expandFrom = Alignment.Bottom,
                                        ) + fadeIn(animationSpec = effectsSpec),
                                        exit = shrinkVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            shrinkTowards = Alignment.Bottom,
                                        ) + fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                                        label = "Pending radio config bar",
                                    ) {
                                        PendingConfigOverlay(
                                            barModifier = Modifier
                                                .widthIn(max = 640.dp)
                                                .fillMaxWidth(),
                                        )
                                    }
                                }
                                // Floating Start/Stop button always anchored at bottom-right of the layout.
                                ActionFabControl(
                                    fabModifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = pagePadding, bottom = pagePadding),
                                )
                            }
                        }
                    } else {
                        // Unified non-rail Box keeps PageHost continuously mounted across Classic <-> Arc
                        // transitions so scroll state never resets during the 360° orbital animation.
                        val isArcTarget = activeDockStyle == UiDockStyle.ARC
                        val bottomInset = if (usesRail) pagePadding else AppSpacing.cardGap
                        val arcBaseClearance = AppSpacing.arcDockClusterSize + bottomInset + AppSpacing.grid
                        val sideBySideConfigBar = isArcTarget && maxWidth >= 560.dp
                        val configEndPadding = if (sideBySideConfigBar) {
                            pagePadding + AppSpacing.arcDockClusterSize + AppSpacing.cardGap
                        } else {
                            pagePadding
                        }
                        val targetClearance = if (isArcTarget) {
                            if (sideBySideConfigBar) maxOf(arcBaseClearance, arcOverlayHeight)
                            else arcBaseClearance + arcOverlayHeight
                        } else {
                            dockHeight.coerceAtLeast(88.dp)
                        }
                        val smoothClearance by animateDpAsState(
                            targetValue = targetClearance,
                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                            label = "Bottom dock clearance",
                        )

                        Box(Modifier.fillMaxSize()) {
                            PageHost(
                                bottomClearance = smoothClearance,
                                pagePadding = pagePadding,
                                maxContentWidth = if (usesRail) AppSpacing.maxExpandedContentWidth else compactMaxWidth,
                                verticalTransition = usesRail,
                                hostModifier = Modifier.fillMaxSize(),
                            )
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(start = pagePadding, end = configEndPadding)
                                    .padding(bottom = smoothClearance + AppSpacing.grid),
                            )

                            val transitionOrigin = dockTransitionFrom
                            if (transitionOrigin != null) {
                                DockStyleOrbitTransition(
                                    fromStyle = transitionOrigin,
                                    toStyle = activeDockStyle,
                                    selected = selected,
                                    actionFab = { fabMod, btnSize, discSize, icoSize ->
                                        ActionFabControl(
                                            fabModifier = fabMod,
                                            buttonSize = btnSize,
                                            shadowDiscSize = discSize,
                                            iconSize = icoSize,
                                        )
                                    },
                                    onTransitionFinished = { dockTransitionFrom = null },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(start = pagePadding, end = pagePadding, bottom = bottomInset),
                                )
                            } else if (isArcTarget) {
                                val configBottomPadding = if (sideBySideConfigBar) bottomInset else arcBaseClearance
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .padding(
                                            start = pagePadding,
                                            end = configEndPadding,
                                            bottom = configBottomPadding,
                                        )
                                        .onSizeChanged { arcOverlayHeightPx = it.height },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = showConfigActionBar,
                                        enter = expandVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            expandFrom = Alignment.Bottom,
                                        ) + fadeIn(animationSpec = effectsSpec),
                                        exit = shrinkVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            shrinkTowards = Alignment.Bottom,
                                        ) + fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                                        label = "Pending radio config bar (arc)",
                                    ) {
                                        PendingConfigOverlay(
                                            barModifier = Modifier
                                                .widthIn(max = if (usesRail) 640.dp else 560.dp)
                                                .fillMaxWidth(),
                                        )
                                    }
                                }
                                ArcFloatingDock(
                                    selected = selected,
                                    onSelect = { route = it.name },
                                    actionFab = { fabMod ->
                                        ActionFabControl(
                                            fabModifier = fabMod,
                                            buttonSize = AppSpacing.arcDockFabSize,
                                            shadowDiscSize = AppSpacing.arcDockFabShadowDiscSize,
                                            iconSize = AppSpacing.arcDockFabIconSize,
                                        )
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(start = pagePadding, end = pagePadding, bottom = bottomInset),
                                )
                            } else {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .onSizeChanged { dockHeightPx = it.height }
                                        .padding(horizontal = AppSpacing.page, vertical = AppSpacing.cardGap),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                                ) {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = showConfigActionBar,
                                        enter = expandVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            expandFrom = Alignment.Bottom,
                                        ) + fadeIn(animationSpec = effectsSpec),
                                        exit = shrinkVertically(
                                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                                            shrinkTowards = Alignment.Bottom,
                                        ) + fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                                        label = "Pending radio config bar",
                                    ) {
                                        PendingConfigOverlay(
                                            barModifier = Modifier
                                                .widthIn(max = 560.dp)
                                                .fillMaxWidth(),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                                    ) {
                                        FloatingDock(
                                            selected = selected,
                                            onSelect = { route = it.name },
                                            modifier = Modifier.weight(1f),
                                        )
                                        ActionFabControl()
                                    }
                                }
                            }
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
                            if (radioDraft.band != RadioConfig.Band.BAND_6G) return@TextButton
                            if (action == PendingActionSaveRestart) {
                                commitSaveAndRestart()
                            } else if (liveBindings != null) {
                                val committed = radioDraft.clearNotices()
                                radioDraft = committed
                                savedDraft = committed
                                route = DockDestination.Dashboard.name
                                liveBindings.onToggleHotspot(committed)
                            } else {
                                savedDraft = radioDraft.clearNotices()
                                route = DockDestination.Dashboard.name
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
private fun LayoutQuickSwitchBar(
    activeMode: UiLayoutMode,
    activeDockStyle: UiDockStyle,
    expanded: Boolean,
    onExpand: () -> Unit,
    onSelectMode: (UiLayoutMode) -> Unit,
    onToggleDockStyle: () -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppSpacing.page, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (expanded) Alignment.CenterHorizontally else Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = onToggleDockStyle,
            shape = AppPillShape,
            color = if (activeDockStyle == UiDockStyle.ARC) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (activeDockStyle == UiDockStyle.ARC) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            Text(
                stringResource(
                    R.string.ui_dock_style_quick_chip,
                    stringResource(uiDockStyleLabelRes(activeDockStyle)),
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (!expanded) {
            Surface(
                onClick = onExpand,
                shape = AppPillShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Text(
                    stringResource(
                        R.string.ui_layout_quick_chip,
                        stringResource(uiLayoutModeLabelRes(activeMode)),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        } else {
            Surface(
                shape = AppPillShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UiLayoutMode.entries.forEach { mode ->
                        val selected = mode == activeMode
                        Surface(
                            onClick = { onSelectMode(mode) },
                            shape = AppPillShape,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else Color.Transparent,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        ) {
                            Text(
                                stringResource(uiLayoutModeLabelRes(mode)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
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
            add(draft.band.displayName)
            add(channelText)
            add("${draft.bandwidthMhz} MHz")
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
