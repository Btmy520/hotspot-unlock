package com.btmy.wifi7hotspot.ui.screens.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import android.net.Uri
import com.btmy.wifi7hotspot.AppLanguage
import com.btmy.wifi7hotspot.LanguageSettings
import com.btmy.wifi7hotspot.PrivilegeState
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.RegulatoryDomainState
import com.btmy.wifi7hotspot.TerminalExportFormat
import com.btmy.wifi7hotspot.TerminalLogEntry
import com.btmy.wifi7hotspot.ui.components.ChannelSelector
import com.btmy.wifi7hotspot.ui.components.ConnectedOptionGroup
import com.btmy.wifi7hotspot.ui.components.LanguageSelector
import com.btmy.wifi7hotspot.ui.components.PrivilegeChannelSelector
import com.btmy.wifi7hotspot.ui.components.SectionCard
import com.btmy.wifi7hotspot.ui.components.SignalHero
import com.btmy.wifi7hotspot.ui.components.SignalHeroCard
import com.btmy.wifi7hotspot.ui.components.SignalMetricGrid
import com.btmy.wifi7hotspot.ui.components.TerminalConsoleCard
import com.btmy.wifi7hotspot.ui.components.WifiGenerationSelector
import com.btmy.wifi7hotspot.ui.components.privilegeBackendUi
import com.btmy.wifi7hotspot.ui.components.rememberTactileCardState
import com.btmy.wifi7hotspot.ui.components.tactileCardMotion
import com.btmy.wifi7hotspot.ui.components.wifiGenerationSummaryRes
import com.btmy.wifi7hotspot.ui.components.wifiGenerationUi
import com.btmy.wifi7hotspot.ui.screens.profiles.BandwidthAdjustment
import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.SecurityAdjustmentReason
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode
import com.btmy.wifi7hotspot.ui.theme.UiThemeMode
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers
import kotlin.math.roundToInt

/**
 * Presentation lifecycle states rendered by `SignalHero` and the dashboard action FAB.
 * Describes UI status semantics rather than raw CLI responses or inferred radio capabilities.
 * 中文：控制台主卡与启停按钮呈现的热点生命周期状态枚举，仅表达界面状态语义而非未核验的射频推断。
 */
enum class SignalState(val label: Int, val detail: Int, val action: Int) {
    Idle(R.string.ui_home_idle, R.string.ui_home_idle_detail, R.string.ui_home_start),
    Starting(R.string.ui_home_starting, R.string.ui_home_starting_detail, R.string.ui_home_starting),
    Running(R.string.ui_home_running, R.string.ui_home_running_detail, R.string.ui_home_stop),
    Stopping(R.string.ui_home_stopping, R.string.ui_home_stopping_detail, R.string.ui_home_stopping),
    Error(R.string.ui_home_error, R.string.ui_home_error_detail, R.string.ui_home_retry),
    Unknown(R.string.ui_home_unknown, R.string.ui_home_unknown_detail, R.string.ui_home_refresh),
}

/**
 * Immutable telemetry snapshot rendered by [HomeScreen] and `SignalHero`.
 * Live bindings set [isPreviewSample] to `false`; isolated previews use synthetic [forState] samples.
 * 中文：供控制台与射频主卡渲染的不可变遥测快照；真实后台数据将 `isPreviewSample` 置为 `false` 以与预览样本严格隔离。
 */
@Immutable
data class HomeSample(
    val state: SignalState,
    val channel: Int? = null,
    val widthMhz: Int? = null,
    val clientRateMbps: Int? = null,
    val band: RadioConfig.Band? = null,
    val bandLabel: String? = null,
    val wifiGeneration: WifiGeneration? = null,
    val protocolLabel: String? = null,
    val security: RadioConfig.Security? = null,
    val securityLabel: String? = null,
    val ssid: String? = null,
    val isHiddenSsid: Boolean = false,
    val statusDetail: String? = null,
    val rateLabel: String? = null,
    val frequencyMhz: Int? = null,
    val protocolEvidence: String? = null,
    val securityEvidence: String? = null,
    val multiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    val companionSummary: String? = null,
    val isPreviewSample: Boolean = true,
) {
    companion object {
        /**
         * Builds a preview-only [HomeSample] for [state] derived from [draft] (never real device data).
         * 中文：依据草稿参数构建仅用于 UI 预览的样本快照（绝不代表真实设备状态）。
         */
        fun forState(
            state: SignalState,
            draft: RadioDraftState = RadioDraftState(),
        ) = if (state == SignalState.Running) {
            val dualCompanion = draft.multiBandMode.companionBand?.let { compBand ->
                "+ ${compBand.displayName} CH ${draft.multiBandMode.companionChannel} · ${draft.multiBandMode.companionBandwidthMhz} MHz"
            }
            HomeSample(
                state = state,
                channel = draft.displayChannel,
                widthMhz = draft.bandwidthMhz,
                clientRateMbps = draft.maxNegotiatedRateMbps,
                band = draft.band,
                bandLabel = if (draft.multiBandMode.isDualBand) {
                    draft.multiBandMode.displayLabel
                } else {
                    draft.band.displayName
                },
                wifiGeneration = draft.wifiGeneration,
                protocolLabel = draft.protocolStandard,
                security = draft.security,
                securityLabel = securityMetricLabel(draft.security),
                multiBandMode = draft.multiBandMode,
                companionSummary = dualCompanion,
                isPreviewSample = true,
            )
        } else HomeSample(state, isPreviewSample = true)
    }
}

/**
 * Dashboard screen pairing the tonal device-identity card, Signal Atlas hero card, metric grid,
 * and collapsible Real-time Kernel Console card.
 * Switches to a balanced two-pane bento layout on landscape foldables and tablets.
 * 中文：主控制台页面，组合设备标识卡片、射频主视觉及指标网格，并在底部内嵌实时内核终端控制台；
 * 在折叠屏与平板宽屏下自动切换双栏便当布局。
 */
@Composable
fun HomeScreen(
    sample: HomeSample,
    modifier: Modifier = Modifier,
    privilegedRfChip: String? = null,
    uiLayoutMode: UiLayoutMode = UiLayoutMode.AUTO,
    terminalLogs: List<TerminalLogEntry> = emptyList(),
    canUseRoot: Boolean = false,
    terminalRefreshEnabled: Boolean = false,
    terminalCommandRunning: Boolean = false,
    terminalCommandEnabled: Boolean = false,
    onRunTerminalCommand: (String) -> Unit = {},
    onRefreshTerminalStatus: () -> Unit = {},
    onCopyTerminalLogs: () -> Unit = {},
    onExportTerminalLogs: (TerminalExportFormat) -> Unit = {},
    onExportTerminalLogsToUri: (Uri, String) -> Unit = { _, _ -> },
    onClearTerminalLogs: () -> Unit = {},
) {
    val deviceHeader = rememberDeviceHeader()
    val radioInfo = rememberDeviceRadioInfo(privilegedRfChip = privilegedRfChip)
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (AppSpacing.usesTwoPaneContent(maxWidth, fontScale, uiLayoutMode)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    SignalHeroCard(
                        sample = sample,
                        modifier = Modifier.weight(1.22f),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    ) {
                        DeviceHeaderCard(header = deviceHeader, radioInfo = radioInfo)
                        SignalMetricGrid(sample = sample)
                    }
                }
                TerminalConsoleCard(
                    logs = terminalLogs,
                    canUseRoot = canUseRoot,
                    refreshEnabled = terminalRefreshEnabled,
                    commandRunning = terminalCommandRunning,
                    commandInputEnabled = terminalCommandEnabled,
                    onRunCommand = onRunTerminalCommand,
                    onRefreshStatus = onRefreshTerminalStatus,
                    onCopyLogs = onCopyTerminalLogs,
                    onExportLogs = onExportTerminalLogs,
                    onExportLogsToUri = onExportTerminalLogsToUri,
                    onClearLogs = onClearTerminalLogs,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
            ) {
                DeviceHeaderCard(header = deviceHeader, radioInfo = radioInfo)
                SignalHero(sample)
                TerminalConsoleCard(
                    logs = terminalLogs,
                    canUseRoot = canUseRoot,
                    refreshEnabled = terminalRefreshEnabled,
                    commandRunning = terminalCommandRunning,
                    commandInputEnabled = terminalCommandEnabled,
                    onRunCommand = onRunTerminalCommand,
                    onRefreshStatus = onRefreshTerminalStatus,
                    onCopyLogs = onCopyTerminalLogs,
                    onExportLogs = onExportTerminalLogs,
                    onExportLogsToUri = onExportTerminalLogsToUri,
                    onClearLogs = onClearTerminalLogs,
                )
            }
        }
    }
}

@Composable
private fun DeviceHeaderCard(
    header: DeviceHeader,
    radioInfo: DeviceRadioInfo,
    modifier: Modifier = Modifier,
) {
    val tactile = rememberTactileCardState()
    val reducedMotion = AppTheme.reducedMotion
    val spatialOffsetSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    var showRadioHardware by rememberSaveable { mutableStateOf(false) }
    var tapTracker by remember { mutableStateOf(HeaderTapTracker()) }
    Surface(
        onClick = {
            val result = recordHeaderTap(
                tracker = tapTracker,
                nowMs = SystemClock.elapsedRealtime(),
            )
            tapTracker = result.tracker
            if (result.toggled) {
                showRadioHardware = !showRadioHardware
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .tactileCardMotion(tactile),
        shape = BrandShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        interactionSource = tactile.interactionSource,
    ) {
        AnimatedContent(
            targetState = showRadioHardware,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                val enter = if (reducedMotion) {
                    fadeIn(animationSpec = effectsSpec)
                } else {
                    slideInVertically(animationSpec = spatialOffsetSpec) { fullHeight ->
                        if (targetState) fullHeight / 3 else -fullHeight / 3
                    } + fadeIn(animationSpec = effectsSpec)
                }
                val exit = if (reducedMotion) {
                    fadeOut(animationSpec = fastEffectsSpec)
                } else {
                    slideOutVertically(animationSpec = spatialOffsetSpec) { fullHeight ->
                        if (targetState) -fullHeight / 3 else fullHeight / 3
                    } + fadeOut(animationSpec = fastEffectsSpec)
                }
                (enter togetherWith exit).using(
                    SizeTransform(clip = false) { _, _ -> spatialSizeSpec },
                )
            },
            label = "Device header identity toggle",
        ) { showingRadio ->
            if (!showingRadio) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppSpacing.card, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        header.title,
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!header.subtitle.isNullOrBlank()) {
                        Surface(
                            shape = AppPillShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Text(
                                header.subtitle,
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            } else {
                val unknownLabel = stringResource(R.string.ui_device_hardware_unknown)
                val scheme = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppSpacing.card, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeviceHardwareRow(
                        tag = stringResource(R.string.ui_device_baseband_label),
                        value = radioInfo.baseband ?: unknownLabel,
                        tagContainerColor = scheme.secondaryContainer,
                        tagContentColor = scheme.onSecondaryContainer,
                        isHeading = true,
                    )
                    DeviceHardwareRow(
                        tag = stringResource(R.string.ui_device_rf_label),
                        value = radioInfo.rfHardware ?: unknownLabel,
                        tagContainerColor = scheme.tertiaryContainer,
                        tagContentColor = scheme.onTertiaryContainer,
                        isHeading = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceHardwareRow(
    tag: String,
    value: String,
    tagContainerColor: Color,
    tagContentColor: Color,
    isHeading: Boolean,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = AppPillShape,
            color = tagContainerColor,
            contentColor = tagContentColor,
        ) {
            Text(
                tag,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }
        Text(
            value,
            modifier = if (isHeading) Modifier.semantics { heading() } else Modifier,
            style = MaterialTheme.typography.titleMedium.tabularNumbers(),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Resolved device marketing name and optional model subtitle for the dashboard header. 中文：控制台顶栏展示的设备名与副标题。 */
internal data class DeviceHeader(val title: String, val subtitle: String?)

/** Resolved baseband firmware version and Wi-Fi/SoC RF hardware identifier. 中文：设备基带版本与射频芯片/SoC 硬件标识。 */
internal data class DeviceRadioInfo(
    val baseband: String?,
    val rfHardware: String?,
)

/** Tap-counter state tracking rapid multi-tap gestures on the device header card. 中文：记录设备卡片连击次数与时间戳的状态。 */
internal data class HeaderTapTracker(
    val count: Int = 0,
    val lastTapMs: Long = 0L,
)

/** Outcome of [recordHeaderTap] indicating updated state and whether hardware view toggled. 中文：设备头点击统计结果及是否触发硬件视图切换。 */
internal data class HeaderTapResult(
    val tracker: HeaderTapTracker,
    val toggled: Boolean,
)

/**
 * Advances the multi-tap detector used to reveal baseband and RF hardware info on the device header card.
 * 中文：推进设备头连击检测状态机，在时间窗内达到阈值（默认 5 连击）时切换基带与射频硬件信息展示。
 */
internal fun recordHeaderTap(
    tracker: HeaderTapTracker,
    nowMs: Long,
    threshold: Int = DeviceHeaderToggleTapCount,
    windowMs: Long = DeviceHeaderTapWindowMs,
): HeaderTapResult {
    val withinWindow = tracker.count > 0 &&
        nowMs >= tracker.lastTapMs &&
        (nowMs - tracker.lastTapMs) <= windowMs
    val nextCount = if (withinWindow) tracker.count + 1 else 1
    return if (nextCount >= threshold) {
        HeaderTapResult(tracker = HeaderTapTracker(), toggled = true)
    } else {
        HeaderTapResult(
            tracker = HeaderTapTracker(count = nextCount, lastTapMs = nowMs),
            toggled = false,
        )
    }
}

private fun cleanHardwareToken(raw: String?): String? = raw?.trim()?.takeIf {
    it.isNotEmpty() && !it.equals(UnknownHardwareToken, ignoreCase = true)
}

/**
 * Combines Android `Build` identifiers and optional Root-probed WLAN PCI/driver strings into [DeviceRadioInfo].
 * 中文：整合 Android `Build` 硬件字段与可选 Root 实测无线网卡标识，生成干净的基带与射频硬件信息。
 */
internal fun resolveDeviceRadioInfo(
    radioVersion: String?,
    socManufacturer: String?,
    socModel: String?,
    board: String?,
    hardware: String?,
    sku: String?,
    privilegedRfChip: String? = null,
): DeviceRadioInfo {
    val basebandParts = radioVersion
        ?.split(',')
        ?.mapNotNull(::cleanHardwareToken)
        ?.distinct()
        .orEmpty()
    val baseband = basebandParts.takeIf { it.isNotEmpty() }?.joinToString(" / ")

    val cleanManufacturer = cleanHardwareToken(socManufacturer)
    val cleanSocModel = cleanHardwareToken(socModel)
    val socSummary = when {
        cleanManufacturer != null && cleanSocModel != null &&
            cleanSocModel.startsWith(cleanManufacturer, ignoreCase = true) -> cleanSocModel
        cleanManufacturer != null && cleanSocModel != null -> "$cleanManufacturer $cleanSocModel"
        cleanSocModel != null -> cleanSocModel
        cleanManufacturer != null -> cleanManufacturer
        else -> null
    }
    val cleanBoard = cleanHardwareToken(board)
    val cleanHardware = cleanHardwareToken(hardware)
    val cleanSku = cleanHardwareToken(sku)
    val cleanPrivilegedRf = cleanHardwareToken(privilegedRfChip)

    val rfParts = buildList {
        if (cleanPrivilegedRf != null) {
            add(cleanPrivilegedRf)
            if (socSummary != null && !cleanPrivilegedRf.contains(socSummary, ignoreCase = true)) {
                add(socSummary)
            }
        } else {
            if (socSummary != null) add(socSummary)
            val platform = cleanBoard ?: cleanHardware
            if (platform != null && none { it.contains(platform, ignoreCase = true) }) {
                add(platform)
            }
            if (cleanSku != null && none { it.contains(cleanSku, ignoreCase = true) }) {
                add(cleanSku)
            }
        }
    }
    val rfHardware = rfParts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    return DeviceRadioInfo(baseband = baseband, rfHardware = rfHardware)
}

@Composable
private fun rememberDeviceRadioInfo(privilegedRfChip: String? = null): DeviceRadioInfo {
    if (LocalInspectionMode.current) {
        return remember(privilegedRfChip) {
            DeviceRadioInfo(baseband = null, rfHardware = privilegedRfChip)
        }
    }
    return remember(privilegedRfChip) {
        resolveDeviceRadioInfo(
            radioVersion = runCatching { Build.getRadioVersion() }.getOrNull(),
            socManufacturer = Build.SOC_MANUFACTURER,
            socModel = Build.SOC_MODEL,
            board = Build.BOARD,
            hardware = Build.HARDWARE,
            sku = Build.SKU,
            privilegedRfChip = privilegedRfChip,
        )
    }
}

private const val DeviceHeaderToggleTapCount = 5
private const val DeviceHeaderTapWindowMs = 2500L
private const val UnknownHardwareToken = "unknown"

/**
 * Formats a concise device title and non-redundant model subtitle from system device name and `Build` fields.
 * 中文：根据系统设备名称与厂商/型号字段生成不重复的控制台设备标题与副标题。
 */
internal fun resolveDeviceHeader(
    deviceName: String?,
    manufacturer: String?,
    model: String?,
): DeviceHeader {
    val cleanName = deviceName?.trim()?.takeIf { it.isNotEmpty() }
    val cleanManufacturer = manufacturer?.trim()?.takeIf { it.isNotEmpty() }
    val cleanModel = model?.trim()?.takeIf { it.isNotEmpty() }

    val modelWithBrand = when {
        cleanManufacturer != null && cleanModel != null &&
            cleanModel.startsWith(cleanManufacturer, ignoreCase = true) -> cleanModel
        cleanManufacturer != null && cleanModel != null -> "$cleanManufacturer $cleanModel"
        cleanModel != null -> cleanModel
        cleanManufacturer != null -> cleanManufacturer
        else -> "Android"
    }

    if (cleanName == null) {
        return DeviceHeader(title = modelWithBrand, subtitle = null)
    }

    val subtitle = when {
        cleanModel == null -> null
        cleanName.contains(cleanModel, ignoreCase = true) -> null
        cleanManufacturer != null && !cleanName.contains(cleanManufacturer, ignoreCase = true) ->
            "$cleanManufacturer · $cleanModel"
        else -> cleanModel
    }
    return DeviceHeader(title = cleanName, subtitle = subtitle)
}

@Composable
private fun rememberDeviceHeader(): DeviceHeader {
    if (LocalInspectionMode.current) {
        return remember { DeviceHeader(title = "Android Device", subtitle = null) }
    }
    val context = LocalContext.current
    return remember(context) {
        val rawName = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()
        resolveDeviceHeader(
            deviceName = rawName,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
        )
    }
}

/**
 * Radio configuration screen for editing band, primary channel, bandwidth slider, and security mode.
 * Adapts between single-column and two-pane layouts and gates Root-only 6 GHz options via [canUse6Ghz].
 * 中文：射频配置页，提供频段、主信道、频宽滑块与加密模式编辑，支持宽屏双栏排布并按权限门禁控制 6 GHz 选项。
 */
@Composable
fun ProfilesScreen(
    draft: RadioDraftState,
    onDraftChange: (RadioDraftState) -> Unit,
    modifier: Modifier = Modifier,
    availableChannels: List<Int>? = null,
    channelHint: String? = null,
    canUse6Ghz: Boolean = true,
    onBlockedSixGhz: () -> Unit = {},
    controlsEnabled: Boolean = true,
    uiLayoutMode: UiLayoutMode = UiLayoutMode.AUTO,
) {
    val bands = RadioDraftPolicy.allowedBands(draft.wifiGeneration, canUse6Ghz = canUse6Ghz)
    val multiBandModes = RadioDraftPolicy.allowedMultiBandModes(draft.wifiGeneration, canUse6Ghz = canUse6Ghz)
    val allowedWidths = draft.allowedBandwidths
    val activeGenLabel = stringResource(wifiGenerationUi(draft.wifiGeneration).labelRes)
    val clampHint = when (val notice = draft.adjustmentNotice) {
        is BandwidthAdjustment.ClampedByChannel -> stringResource(
            R.string.ui_profiles_width_clamped_channel,
            notice.channel,
            notice.fromMhz,
            notice.toMhz,
        )
        is BandwidthAdjustment.ClampedByBand -> stringResource(
            R.string.ui_profiles_width_clamped_band,
            notice.band.displayName,
            notice.fromMhz,
            notice.toMhz,
        )
        is BandwidthAdjustment.ClampedByGeneration -> stringResource(
            R.string.ui_profiles_width_clamped_generation,
            stringResource(wifiGenerationUi(notice.generation).labelRes),
            notice.fromMhz,
            notice.toMhz,
        )
        is BandwidthAdjustment.ClampedByMultiBand -> stringResource(
            R.string.ui_profiles_width_clamped_multiband,
            notice.mode.displayLabel,
            notice.fromMhz,
            notice.toMhz,
        )
        null -> null
    }
    val spatialExpandSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val effectsEnterSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val effectsExitSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val fontScale = LocalDensity.current.fontScale
    val radioCard: @Composable (Modifier) -> Unit = { cardModifier ->
        SectionCard(title = stringResource(R.string.ui_profiles_radio_title), modifier = cardModifier) {
            AnimatedVisibility(
                visible = canUse6Ghz && multiBandModes.size > 1,
                enter = expandVertically(
                    animationSpec = spatialExpandSpec,
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = effectsEnterSpec),
                exit = shrinkVertically(
                    animationSpec = spatialExpandSpec,
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = effectsExitSpec),
                label = "Root multi-band concurrency selector",
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                    SingleChoiceField(
                        label = stringResource(R.string.ui_multiband_field_label),
                        choices = multiBandModes.map { mode -> stringResource(multiBandOptionLabelRes(mode)) },
                        selectedIndex = multiBandModes.indexOf(draft.multiBandMode).coerceAtLeast(0),
                        enabled = controlsEnabled,
                        onSelect = { index ->
                            val chosen = multiBandModes[index]
                            onDraftChange(draft.selectMultiBandMode(chosen, canUse6Ghz = canUse6Ghz))
                        },
                    )
                    AnimatedVisibility(
                        visible = draft.multiBandMode.isDualBand,
                        enter = expandVertically(
                            animationSpec = spatialExpandSpec,
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = effectsEnterSpec),
                        exit = shrinkVertically(
                            animationSpec = spatialExpandSpec,
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = effectsExitSpec),
                        label = "Dual-band topology summary",
                    ) {
                        multiBandHintRes(draft.multiBandMode)?.let { hintRes ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    stringResource(hintRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = !draft.multiBandMode.isDualBand,
                enter = expandVertically(
                    animationSpec = spatialExpandSpec,
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = effectsEnterSpec),
                exit = shrinkVertically(
                    animationSpec = spatialExpandSpec,
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = effectsExitSpec),
                label = "Single-band capsule selector",
            ) {
                SingleChoiceField(
                    label = stringResource(R.string.ui_layout_band),
                    choices = bands.map { it.displayName },
                    selectedIndex = bands.indexOf(draft.band).coerceAtLeast(0),
                    enabled = controlsEnabled,
                    onSelect = { index ->
                        val chosen = bands[index]
                        if (chosen == RadioConfig.Band.BAND_6G && !canUse6Ghz) {
                            onBlockedSixGhz()
                        } else {
                            onDraftChange(draft.selectBand(chosen))
                        }
                    },
                )
            }
            AnimatedVisibility(
                visible = draft.usesSixGhz && canUse6Ghz,
                enter = expandVertically(
                    animationSpec = spatialExpandSpec,
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = effectsEnterSpec),
                exit = shrinkVertically(
                    animationSpec = spatialExpandSpec,
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = effectsExitSpec),
                label = "6 GHz regulatory inline warning",
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = AppTheme.statusColors.warningContainer,
                    contentColor = AppTheme.statusColors.onWarningContainer,
                ) {
                    Text(
                        stringResource(R.string.ui_6g_regulatory_inline_hint),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            draft.bandFallbackNotice?.let { notice ->
                SupportingText(
                    stringResource(
                        R.string.ui_profiles_band_fallback_generation,
                        stringResource(wifiGenerationUi(notice.generation).labelRes),
                        notice.fromBand.displayName,
                        notice.toBand.displayName,
                    ),
                )
            }
            val channelFieldLabel = if (draft.multiBandMode.isDualBand) {
                stringResource(R.string.ui_multiband_primary_channel_label, draft.band.displayName)
            } else {
                stringResource(R.string.ui_layout_channel)
            }
            val widthFieldLabel = if (draft.multiBandMode.isDualBand) {
                stringResource(R.string.ui_multiband_primary_width_label, draft.band.displayName)
            } else {
                stringResource(R.string.ui_layout_width_mhz)
            }
            ChannelDropdownField(
                label = channelFieldLabel,
                wifiGeneration = draft.wifiGeneration,
                band = draft.band,
                selectedChannel = draft.primaryChannel,
                onSelectChannel = { channel -> onDraftChange(draft.selectChannel(channel)) },
                availableChannels = availableChannels,
                channelHint = channelHint,
                enabled = controlsEnabled,
            )
            BandwidthSliderField(
                label = widthFieldLabel,
                allowedWidths = allowedWidths,
                selectedWidth = draft.bandwidthMhz,
                onSelectWidth = { width -> onDraftChange(draft.selectBandwidth(width)) },
                adjustmentHint = clampHint,
                enabled = controlsEnabled,
            )
            AnimatedRadioRateEstimate(
                generationLabel = activeGenLabel,
                bandLabel = if (draft.multiBandMode.isDualBand) {
                    draft.multiBandMode.displayLabel
                } else {
                    draft.band.displayName
                },
                bandwidthMhz = draft.bandwidthMhz,
                companionBandwidthMhz = if (draft.multiBandMode.isDualBand) {
                    draft.multiBandMode.companionBandwidthMhz
                } else 0,
                rateMbps = draft.maxNegotiatedRateMbps,
            )
        }
    }
    val securityCard: @Composable (Modifier) -> Unit = { cardModifier ->
        SectionCard(title = stringResource(R.string.ui_home_security), modifier = cardModifier) {
            val securityModes = RadioConfig.Security.entries
            ConnectedOptionGroup(
                choices = securityModes.map(::securityOptionLabel),
                selectedIndex = securityModes.indexOf(draft.security),
                enabled = controlsEnabled,
                isOptionEnabled = { index -> draft.isSecurityAllowed(securityModes[index]) },
                onSelect = { index -> onDraftChange(draft.selectSecurity(securityModes[index])) },
            )
            if (draft.band == RadioConfig.Band.BAND_6G) {
                SupportingText(stringResource(R.string.ui_profiles_security_6g_only))
            } else if (draft.wifiGeneration == WifiGeneration.WIFI_7) {
                SupportingText(stringResource(R.string.ui_profiles_security_wifi7_hint))
            }
            draft.securityNotice?.let { notice ->
                val noticeRes = when (notice.reason) {
                    SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3 -> R.string.ui_profiles_security_adjusted_6g
                    SecurityAdjustmentReason.WIFI_7_REQUIRES_WPA3_OR_MIXED -> R.string.ui_profiles_security_adjusted_wifi7
                }
                SupportingText(
                    stringResource(
                        noticeRes,
                        securityOptionLabel(notice.fromSecurity),
                        securityOptionLabel(notice.toSecurity),
                    ),
                )
            }
        }
    }
    PageColumn(stringResource(R.string.ui_dock_configuration), modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (AppSpacing.usesTwoPaneContent(maxWidth, fontScale, uiLayoutMode)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    radioCard(Modifier.weight(1.2f))
                    securityCard(Modifier.weight(1f))
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                ) {
                    radioCard(Modifier.fillMaxWidth())
                    securityCard(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/**
 * Advanced settings screen covering layout/dock style, app language, privilege backend, Root-only
 * 6 GHz regulatory & STA+AP concurrency controls, Wi-Fi generation, SSID broadcast, and save behavior.
 * 中文：高级设置页，涵盖布局与导航样式、语言、特权通道、仅 Root 可见的 6 GHz 监管域与并发绕过开关及射频高级参数。
 */
@Composable
fun SettingsScreen(
    draft: RadioDraftState,
    onDraftChange: (RadioDraftState) -> Unit,
    modifier: Modifier = Modifier,
    privilegeState: PrivilegeState? = null,
    onSelectPrivilege: ((PrivilegeState.Backend) -> Unit)? = null,
    privilegeEnabled: Boolean = true,
    languageEnabled: Boolean = true,
    controlsEnabled: Boolean = true,
    restartHotspotOnSave: Boolean = true,
    onRestartHotspotOnSaveChange: (Boolean) -> Unit = {},
    uiLayoutMode: UiLayoutMode = UiLayoutMode.AUTO,
    onSelectUiLayoutMode: (UiLayoutMode) -> Unit = {},
    uiDockStyle: UiDockStyle = UiDockStyle.ARC,
    onSelectUiDockStyle: (UiDockStyle) -> Unit = {},
    uiThemeMode: UiThemeMode = UiThemeMode.SYSTEM,
    onSelectUiThemeMode: (UiThemeMode) -> Unit = {},
    regulatoryState: RegulatoryDomainState? = null,
    autoUnlockRegdomOnLaunch: Boolean = false,
    onUnlockClientSixGhz: () -> Unit = {},
    onRestoreDefaultRegdom: () -> Unit = {},
    onAutoUnlockRegdomChange: (Boolean) -> Unit = {},
    bypassStaApConcurrency: Boolean = false,
    concurrencyBypassBusy: Boolean = false,
    onBypassStaApConcurrencyChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current
    val fontScale = LocalDensity.current.fontScale
    var selectedLanguage by remember(context, inspectionMode) {
        mutableStateOf(
            if (inspectionMode) AppLanguage.Choice.CHINESE else LanguageSettings.choice(context),
        )
    }
    var previewPrivilegeKey by rememberSaveable { mutableStateOf(PrivilegeState.Backend.ROOT.name) }
    val selectedPrivilege = privilegeState?.backend
        ?: (PrivilegeState.Backend.entries.firstOrNull { it.name == previewPrivilegeKey }
            ?: PrivilegeState.Backend.ROOT)
    val activePrivilegeUi = privilegeBackendUi(selectedPrivilege)
    val activeGenerationUi = wifiGenerationUi(draft.wifiGeneration)
    val layoutModes = UiLayoutMode.entries
    val dockStyles = UiDockStyle.entries
    val themeModes = UiThemeMode.entries
    val layoutCard: @Composable () -> Unit = {
        SectionCard(title = stringResource(R.string.ui_layout_mode_title)) {
            ConnectedOptionGroup(
                choices = layoutModes.map { mode -> stringResource(uiLayoutModeLabelRes(mode)) },
                selectedIndex = layoutModes.indexOf(uiLayoutMode),
                enabled = true,
                onSelect = { idx -> onSelectUiLayoutMode(layoutModes[idx]) },
            )
            SupportingText(stringResource(R.string.ui_layout_mode_hint))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FieldLabel(stringResource(R.string.ui_dock_style_title))
            ConnectedOptionGroup(
                choices = dockStyles.map { style -> stringResource(uiDockStyleLabelRes(style)) },
                selectedIndex = dockStyles.indexOf(uiDockStyle),
                enabled = true,
                onSelect = { idx -> onSelectUiDockStyle(dockStyles[idx]) },
            )
            SupportingText(stringResource(R.string.ui_dock_style_hint))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FieldLabel(stringResource(R.string.ui_theme_mode_title))
            ConnectedOptionGroup(
                choices = themeModes.map { mode -> stringResource(uiThemeModeLabelRes(mode)) },
                selectedIndex = themeModes.indexOf(uiThemeMode),
                enabled = true,
                onSelect = { idx -> onSelectUiThemeMode(themeModes[idx]) },
            )
            SupportingText(stringResource(R.string.ui_theme_mode_hint))
        }
    }
    val languageCard: @Composable () -> Unit = {
        SectionCard(title = stringResource(R.string.language_title)) {
            LanguageSelector(
                selected = selectedLanguage,
                enabled = languageEnabled,
                onSelect = { choice ->
                    if (choice != selectedLanguage) {
                        selectedLanguage = choice
                        if (!inspectionMode) {
                            LanguageSettings.save(context, choice)
                            context.findActivity()?.recreate()
                        }
                    }
                },
            )
        }
    }
    val privilegeCard: @Composable () -> Unit = {
        SectionCard(title = stringResource(R.string.btn_privilege)) {
            val channelLabel = stringResource(activePrivilegeUi.labelRes)
            val statusText = when {
                privilegeState == null -> stringResource(
                    R.string.privilege_status,
                    channelLabel,
                    stringResource(R.string.privilege_unchecked),
                )
                privilegeState.isReady -> stringResource(
                    R.string.privilege_ready,
                    channelLabel,
                    privilegeState.uid,
                )
                else -> stringResource(
                    R.string.privilege_status,
                    channelLabel,
                    stringResource(privilegeAvailabilityLabelRes(privilegeState.availability)),
                )
            }
            Text(
                statusText,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = if (privilegeState?.isReady == true) AppTheme.statusColors.success
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrivilegeChannelSelector(
                selected = selectedPrivilege,
                enabled = privilegeEnabled,
                onSelect = { backend ->
                    if (onSelectPrivilege != null) {
                        onSelectPrivilege(backend)
                    } else {
                        previewPrivilegeKey = backend.name
                    }
                },
            )
        }
    }
    val rootReady = privilegeState?.canUse6Ghz() ?: (selectedPrivilege == PrivilegeState.Backend.ROOT && inspectionMode)
    val regdomBusy = regulatoryState?.busy == true
    val regdomUnlocked = regulatoryState?.isSixGhzUnlocked == true
    val regdomCard: @Composable () -> Unit = {
        SectionCard(title = stringResource(R.string.ui_regdom_card_title)) {
            val statusLine = when {
                regdomBusy -> stringResource(R.string.ui_regdom_status_busy)
                !rootReady -> stringResource(R.string.ui_regdom_status_need_root)
                regulatoryState == null -> stringResource(R.string.ui_regdom_status_unknown)
                regdomUnlocked -> stringResource(
                    R.string.ui_regdom_status_unlocked,
                    regulatoryState.countryCode ?: "US",
                    regulatoryState.sixGhzReadyChannels,
                )
                else -> stringResource(
                    R.string.ui_regdom_status_locked,
                    regulatoryState.countryCode ?: "--",
                )
            }
            Text(
                statusLine,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = if (regdomUnlocked && rootReady) AppTheme.statusColors.success
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SupportingText(stringResource(R.string.ui_regdom_card_hint))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
            ) {
                Button(
                    onClick = onUnlockClientSixGhz,
                    enabled = controlsEnabled && !regdomBusy,
                ) {
                    Text(
                        stringResource(
                            if (regdomUnlocked) R.string.ui_regdom_btn_reapply else R.string.ui_regdom_btn_unlock,
                        ),
                    )
                }
                if (rootReady && (regdomUnlocked || regulatoryState?.forcedActive == true)) {
                    FilledTonalButton(
                        onClick = onRestoreDefaultRegdom,
                        enabled = controlsEnabled && !regdomBusy,
                    ) {
                        Text(stringResource(R.string.ui_regdom_btn_restore))
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSwitchRow(
                title = stringResource(R.string.ui_regdom_auto_launch_title),
                supportingText = stringResource(R.string.ui_regdom_auto_launch_hint),
                checked = autoUnlockRegdomOnLaunch,
                onCheckedChange = { checked ->
                    if (controlsEnabled && !regdomBusy && !concurrencyBypassBusy) {
                        onAutoUnlockRegdomChange(checked)
                    }
                },
            )
        }
    }
    val bypassLiveInMemory = regulatoryState?.concurrencyBypassActive == true ||
        (inspectionMode && bypassStaApConcurrency && rootReady)
    val concurrencyBypassCard: @Composable () -> Unit = {
        SectionCard(title = stringResource(R.string.ui_concurrency_bypass_card_title)) {
            val bypassStatusText = when {
                concurrencyBypassBusy -> stringResource(R.string.ui_concurrency_bypass_status_busy)
                !rootReady -> stringResource(R.string.ui_concurrency_bypass_status_need_root)
                bypassLiveInMemory -> stringResource(R.string.ui_concurrency_bypass_status_active)
                bypassStaApConcurrency -> stringResource(R.string.ui_concurrency_bypass_status_armed)
                else -> stringResource(R.string.ui_concurrency_bypass_status_default)
            }
            Text(
                bypassStatusText,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = if (bypassLiveInMemory && rootReady) AppTheme.statusColors.success
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsSwitchRow(
                title = stringResource(R.string.ui_concurrency_bypass_switch_title),
                supportingText = stringResource(R.string.ui_concurrency_bypass_switch_hint),
                checked = bypassStaApConcurrency && rootReady,
                onCheckedChange = { checked ->
                    if (controlsEnabled && !concurrencyBypassBusy && !regdomBusy) {
                        onBypassStaApConcurrencyChange(checked)
                    }
                },
            )
        }
    }
    val radioAdvancedCard: @Composable (Modifier) -> Unit = { cardModifier ->
        SectionCard(title = stringResource(R.string.ui_layout_radio), modifier = cardModifier) {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
                FieldLabel(stringResource(R.string.ui_wifi_gen_field_label))
                WifiGenerationSelector(
                    selected = draft.wifiGeneration,
                    canUse6Ghz = rootReady,
                    onSelect = { generation ->
                        if (controlsEnabled) onDraftChange(draft.selectWifiGeneration(generation))
                    },
                )
                SupportingText(stringResource(wifiGenerationSummaryRes(draft.wifiGeneration, canUse6Ghz = rootReady)))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSwitchRow(
                title = stringResource(R.string.ui_layout_broadcast),
                supportingText = stringResource(R.string.ui_layout_broadcast_hint),
                checked = draft.ssidBroadcast,
                onCheckedChange = { checked ->
                    if (controlsEnabled) onDraftChange(draft.selectSsidBroadcast(checked))
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSwitchRow(
                title = stringResource(R.string.ui_settings_restart_on_save_title),
                supportingText = stringResource(R.string.ui_settings_restart_on_save_hint),
                checked = restartHotspotOnSave,
                onCheckedChange = { checked ->
                    if (controlsEnabled) onRestartHotspotOnSaveChange(checked)
                },
            )
        }
    }
    val rootCardSpatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val rootCardEnterEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val rootCardExitEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val rootOnlyCards: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = rootReady,
            enter = expandVertically(
                animationSpec = rootCardSpatialSpec,
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = rootCardEnterEffects),
            exit = shrinkVertically(
                animationSpec = rootCardSpatialSpec,
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = rootCardExitEffects),
            label = "Settings Root-only cards",
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
            ) {
                regdomCard()
                concurrencyBypassCard()
            }
        }
    }
    PageColumn(stringResource(R.string.ui_dock_advanced), modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (AppSpacing.usesTwoPaneContent(maxWidth, fontScale, uiLayoutMode)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    ) {
                        layoutCard()
                        languageCard()
                        privilegeCard()
                    }
                    Column(
                        modifier = Modifier.weight(1.15f),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                    ) {
                        rootOnlyCards()
                        radioAdvancedCard(Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                ) {
                    layoutCard()
                    languageCard()
                    privilegeCard()
                    rootOnlyCards()
                    radioAdvancedCard(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Maps a [MultiBandMode] to its localized selector label string resource. 中文：返回多频模式对应的选择器文案资源 ID。 */
internal fun multiBandOptionLabelRes(mode: MultiBandMode): Int = when (mode) {
    MultiBandMode.SINGLE -> R.string.ui_multiband_single
    MultiBandMode.DUAL_24G_5G -> R.string.ui_multiband_24_5
    MultiBandMode.DUAL_24G_6G -> R.string.ui_multiband_24_6
    MultiBandMode.DUAL_5G_6G -> R.string.ui_multiband_5_6
}

/**
 * Maps a dual-band [MultiBandMode] to its topology explanation resource, or `null` for single-band.
 * 中文：返回双频模式的拓扑说明资源 ID，单频模式返回 `null`。
 */
internal fun multiBandHintRes(mode: MultiBandMode): Int? = when (mode) {
    MultiBandMode.SINGLE -> null
    MultiBandMode.DUAL_24G_5G -> R.string.ui_multiband_hint_24_5
    MultiBandMode.DUAL_24G_6G -> R.string.ui_multiband_hint_24_6
    MultiBandMode.DUAL_5G_6G -> R.string.ui_multiband_hint_5_6
}

/** Maps a [UiLayoutMode] to its localized label string resource. 中文：返回界面布局模式对应的本地化文案资源 ID。 */
internal fun uiLayoutModeLabelRes(mode: UiLayoutMode): Int = when (mode) {
    UiLayoutMode.AUTO -> R.string.ui_layout_mode_auto
    UiLayoutMode.PHONE -> R.string.ui_layout_mode_phone
    UiLayoutMode.FOLDABLE -> R.string.ui_layout_mode_foldable
    UiLayoutMode.TABLET -> R.string.ui_layout_mode_tablet
}

/** Maps a [UiDockStyle] to its localized label string resource. 中文：返回导航栏样式对应的本地化文案资源 ID。 */
internal fun uiDockStyleLabelRes(style: UiDockStyle): Int = when (style) {
    UiDockStyle.CLASSIC -> R.string.ui_dock_style_classic
    UiDockStyle.ARC -> R.string.ui_dock_style_arc
}

/** Maps a [UiThemeMode] to its localized label string resource. 中文：返回色彩主题模式对应的本地化文案资源 ID。 */
internal fun uiThemeModeLabelRes(mode: UiThemeMode): Int = when (mode) {
    UiThemeMode.SYSTEM -> R.string.ui_theme_mode_system
    UiThemeMode.LIGHT -> R.string.ui_theme_mode_light
    UiThemeMode.DARK -> R.string.ui_theme_mode_dark
    UiThemeMode.OLED -> R.string.ui_theme_mode_oled
}

/** Maps a [PrivilegeState.Availability] to its localized status string resource. 中文：返回特权通道可用性枚举对应的本地化状态文案资源 ID。 */
internal fun privilegeAvailabilityLabelRes(availability: PrivilegeState.Availability): Int = when (availability) {
    PrivilegeState.Availability.UNCHECKED -> R.string.privilege_unchecked
    PrivilegeState.Availability.CHECKING -> R.string.privilege_checking
    PrivilegeState.Availability.NEEDS_PERMISSION -> R.string.privilege_needs_permission
    PrivilegeState.Availability.UNAVAILABLE -> R.string.privilege_unavailable
    PrivilegeState.Availability.DENIED -> R.string.privilege_denied
    PrivilegeState.Availability.TIMED_OUT -> R.string.privilege_timed_out
    PrivilegeState.Availability.DISCONNECTED -> R.string.privilege_disconnected
    PrivilegeState.Availability.FAILED -> R.string.privilege_failed
    PrivilegeState.Availability.READY -> R.string.privilege_verified
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun PageColumn(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        content()
    }
}

@Composable
private fun FieldLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun SupportingText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SingleChoiceField(
    label: String,
    choices: List<String>,
    selectedIndex: Int? = null,
    enabled: Boolean = false,
    onSelect: (Int) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
        FieldLabel(label)
        ConnectedOptionGroup(
            choices = choices,
            selectedIndex = selectedIndex,
            enabled = enabled,
            onSelect = onSelect,
        )
    }
}

private fun securityOptionLabel(mode: RadioConfig.Security): String = when (mode) {
    RadioConfig.Security.WPA2_PSK -> "WPA2"
    RadioConfig.Security.WPA2_WPA3_MIXED -> "WPA2/WPA3"
    RadioConfig.Security.WPA3_SAE -> "WPA3"
}

private fun securityMetricLabel(mode: RadioConfig.Security): String = when (mode) {
    RadioConfig.Security.WPA2_PSK -> "WPA2-PSK"
    RadioConfig.Security.WPA2_WPA3_MIXED -> "WPA2/WPA3"
    RadioConfig.Security.WPA3_SAE -> "WPA3-SAE"
}

@Composable
private fun ChannelDropdownField(
    label: String,
    wifiGeneration: WifiGeneration,
    band: RadioConfig.Band,
    selectedChannel: Int,
    onSelectChannel: (Int) -> Unit,
    modifier: Modifier = Modifier,
    availableChannels: List<Int>? = null,
    channelHint: String? = null,
    enabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
        FieldLabel(label)
        ChannelSelector(
            wifiGeneration = wifiGeneration,
            band = band,
            selectedChannel = selectedChannel,
            onSelectChannel = onSelectChannel,
            availableChannels = availableChannels,
            enabled = enabled,
        )
        channelHint?.let { SupportingText(it) }
    }
}

/** Dynamic M3 discrete Slider whose stops adapt to the active (band, primaryChannel) policy
 * and animates smoothly along the track using the active M3 MotionScheme spatial spring.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BandwidthSliderField(
    label: String,
    allowedWidths: List<Int>,
    selectedWidth: Int,
    onSelectWidth: (Int) -> Unit,
    adjustmentHint: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val singleStop = allowedWidths.size <= 1
    val selectedIndex = allowedWidths.indexOf(selectedWidth).coerceAtLeast(0)
    val currentValueLabel = stringResource(R.string.ui_profiles_width_value, selectedWidth)
    val targetFraction = if (singleStop) 0f else selectedIndex.toFloat() / allowedWidths.lastIndex.toFloat()
    val animatedFraction = remember { Animatable(targetFraction) }
    val slideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(targetFraction, slideSpec) {
        animatedFraction.animateTo(targetValue = targetFraction, animationSpec = slideSpec)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.grid)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FieldLabel(label)
            AnimatedBandwidthValue(targetWidthMhz = selectedWidth, singleStop = singleStop)
        }
        // Isolate key(allowedWidths) inside its own Box so recreating SliderState cannot collide
        // with conditional sibling nodes (fixed-only / clamp hints) in the surrounding Column.
        Box(Modifier.fillMaxWidth()) {
            key(allowedWidths) {
                val maxIndex = allowedWidths.lastIndex.coerceAtLeast(1)
                val sliderState = rememberSliderState(
                    value = (animatedFraction.value * maxIndex).coerceIn(0f, maxIndex.toFloat()),
                    steps = if (singleStop) 0 else (allowedWidths.size - 2).coerceAtLeast(0),
                    trackRange = 0f..maxIndex.toFloat(),
                )
                // Allow continuous spring-interpolated positions between discrete tick dots.
                sliderState.shouldAutoSnap = false
                LaunchedEffect(sliderState, maxIndex) {
                    snapshotFlow { animatedFraction.value }.collect { fraction ->
                        sliderState.value = (fraction * maxIndex).coerceIn(0f, maxIndex.toFloat())
                    }
                }
                Slider(
                    state = sliderState,
                    onValueChange = { rawValue ->
                        val idx = rawValue.roundToInt().coerceIn(0, allowedWidths.lastIndex)
                        val width = allowedWidths[idx]
                        if (width != selectedWidth) {
                            onSelectWidth(width)
                        }
                    },
                    enabled = enabled && !singleStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { stateDescription = currentValueLabel },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.grid),
            horizontalArrangement = if (singleStop) Arrangement.Start else Arrangement.SpaceBetween,
        ) {
            allowedWidths.forEachIndexed { index, width ->
                val isCurrent = index == selectedIndex
                Text(
                    width.toString(),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = if (isCurrent && !singleStop) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        if (singleStop) {
            SupportingText(stringResource(R.string.ui_profiles_width_fixed_only, allowedWidths.first()))
        }
        adjustmentHint?.let { SupportingText(it) }
    }
}

@Composable
private fun rememberNumericCounterSpec(): FiniteAnimationSpec<Int> {
    val reducedMotion = AppTheme.reducedMotion
    return remember(reducedMotion) {
        if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = NumericCounterStiffness,
                visibilityThreshold = 1,
            )
        }
    }
}

/** Leaf composable isolating bandwidth number roll-up recompositions from the Slider track. */
@Composable
private fun AnimatedBandwidthValue(targetWidthMhz: Int, singleStop: Boolean) {
    val animatedWidth by animateIntAsState(
        targetValue = targetWidthMhz,
        animationSpec = rememberNumericCounterSpec(),
        label = "Bandwidth value counter",
    )
    Text(
        stringResource(R.string.ui_profiles_width_value, animatedWidth),
        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
        color = if (singleStop) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Leaf composable rolling both bandwidth (MHz) and negotiated PHY rate (Mbps) smoothly. */
@Composable
private fun AnimatedRadioRateEstimate(
    generationLabel: String,
    bandLabel: String,
    bandwidthMhz: Int,
    companionBandwidthMhz: Int = 0,
    rateMbps: Int,
) {
    val counterSpec = rememberNumericCounterSpec()
    val animatedWidth by animateIntAsState(
        targetValue = bandwidthMhz,
        animationSpec = counterSpec,
        label = "Estimate bandwidth counter",
    )
    val animatedRate by animateIntAsState(
        targetValue = rateMbps,
        animationSpec = counterSpec,
        label = "Estimate PHY rate counter",
    )
    val labelText = if (companionBandwidthMhz > 0) {
        stringResource(
            R.string.ui_profiles_phy_rate_dual_estimate,
            generationLabel,
            bandLabel,
            animatedWidth,
            companionBandwidthMhz,
            animatedRate,
        )
    } else {
        stringResource(
            R.string.ui_profiles_phy_rate_estimate,
            generationLabel,
            bandLabel,
            animatedWidth,
            animatedRate,
        )
    }
    Text(
        labelText,
        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val NumericCounterStiffness = 380f

@Composable
private fun SettingsSwitchRow(
    title: String,
    supportingText: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppSpacing.minimumListHeight)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.card),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            SupportingText(supportingText)
        }
        // onCheckedChange = null delegates toggle semantics to the full-row toggleable modifier.
        Switch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

/**
 * Preview-only interactive state selector kept separate from the production [HomeScreen].
 * 中文：仅用于界面预览的状态样本切换画廊，与生产 [HomeScreen] 解耦。
 */
@Composable
fun HomeSampleGallery(modifier: Modifier = Modifier) {
    var route by rememberSaveable { mutableStateOf(SignalState.Unknown.name) }
    val state = SignalState.entries.firstOrNull { it.name == route } ?: SignalState.Unknown
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
        Text(stringResource(R.string.ui_home_sample_selector), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap)) {
            SignalState.entries.forEach { item ->
                FilterChip(selected = state == item, onClick = { route = item.name },
                    label = { Text(stringResource(item.label)) })
            }
        }
        HomeScreen(HomeSample.forState(state))
    }
}

/**
 * Compose `@PreviewParameterProvider` supplying one [HomeSample] for each [SignalState].
 * 中文：Compose 预览参数提供器，为每个 [SignalState] 枚举值生成对应的示例快照。
 */
class HomePreviewSamples : PreviewParameterProvider<HomeSample> {
    override val values = SignalState.entries.asSequence().map { HomeSample.forState(it) }
}

@Preview(name = "Home / light", widthDp = 360, heightDp = 900)
@Preview(name = "Home / dark", widthDp = 360, heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Home / 200%", widthDp = 360, heightDp = 900, fontScale = 2f)
@Preview(name = "Home / foldable", widthDp = 700, heightDp = 820)
@Preview(name = "Home / tablet", widthDp = 1040, heightDp = 760)
@Composable
private fun HomePreview(@PreviewParameter(HomePreviewSamples::class) sample: HomeSample) {
    AppTheme(dynamicColor = false) {
        HomeScreen(sample, Modifier.verticalScroll(rememberScrollState()).padding(AppSpacing.page))
    }
}
