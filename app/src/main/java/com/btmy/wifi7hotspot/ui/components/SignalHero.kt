package com.btmy.wifi7hotspot.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import kotlin.math.roundToInt
import com.btmy.wifi7hotspot.R
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.SpectrumBlock
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme
import com.btmy.wifi7hotspot.ui.theme.BrandShapes
import com.btmy.wifi7hotspot.ui.theme.tabularNumbers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class SignalHeroPalette(
    val heroContainer: Color,
    val onHeroContainer: Color,
    val pillContainer: Color,
    val onPillContainer: Color,
    val icon: ImageVector,
)

private data class HeroBadgesSnapshot(
    val wifiGeneration: WifiGeneration?,
    val widthMhz: Int?,
    val securityLabel: String?,
    val companionSummary: String?,
)

/**
 * Signal Atlas dashboard hero card paired with the decoupled 2×2 RF telemetry detail grid.
 * Static UI contract: preview sample values never masquerade as live device observations.
 * 中文：主控制台射频状态大卡与解耦的 2×2 射频遥测网格组合；预览样本绝不冒充真实设备实测数据。
 */
@Composable
fun SignalHero(sample: HomeSample, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
    ) {
        SignalHeroCard(sample = sample)
        SignalMetricGrid(sample = sample)
    }
}

/**
 * Standalone Signal Atlas hero card so foldable and tablet two-pane layouts can place it beside
 * the device identity header and 2×2 RF telemetry grid.
 * 中文：独立拆出的射频主视觉卡片，便于折叠屏与平板双栏布局将其与设备信息头及 2×2 指标网格并排排布。
 */
@Composable
internal fun SignalHeroCard(sample: HomeSample, modifier: Modifier = Modifier) {
    val state = sample.state
    val isRunning = state == SignalState.Running
    val stateLabel = stringResource(state.label)
    val reducedMotion = AppTheme.reducedMotion
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val palette = signalHeroPalette(state)

    val hasTransientDetail = state == SignalState.Error ||
        state == SignalState.Starting ||
        state == SignalState.Stopping ||
        !sample.statusDetail.isNullOrBlank()
    var lastTransientState by remember { mutableStateOf<SignalState?>(null) }
    var lastTransientDetail by remember { mutableStateOf<String?>(null) }
    if (hasTransientDetail) {
        lastTransientState = state
        lastTransientDetail = sample.statusDetail
    }

    val currentBadges = if (isRunning) {
        HeroBadgesSnapshot(
            wifiGeneration = sample.wifiGeneration,
            widthMhz = sample.widthMhz,
            securityLabel = sample.securityLabel,
            companionSummary = sample.companionSummary,
        )
    } else null
    var lastBadges by remember { mutableStateOf<HeroBadgesSnapshot?>(null) }
    if (currentBadges != null) {
        lastBadges = currentBadges
    }
    val displayBadges = currentBadges ?: lastBadges

    val heroBg by animateColorAsState(
        targetValue = palette.heroContainer,
        animationSpec = colorSpec,
        label = "Hero container color",
    )
    val heroFg by animateColorAsState(
        targetValue = palette.onHeroContainer,
        animationSpec = colorSpec,
        label = "Hero content color",
    )
    val pillBg by animateColorAsState(
        targetValue = palette.pillContainer,
        animationSpec = colorSpec,
        label = "Hero pill container color",
    )
    val pillFg by animateColorAsState(
        targetValue = palette.onPillContainer,
        animationSpec = colorSpec,
        label = "Hero pill content color",
    )

    val activeSpectrumBlock = remember(sample.band, sample.channel, sample.widthMhz, isRunning) {
        if (isRunning && sample.band != null && sample.channel != null && sample.widthMhz != null) {
            RadioDraftPolicy.spectrumBlock(sample.band, sample.channel, sample.widthMhz)
        } else null
    }
    val heroTactile = rememberTactileCardState()
    Surface(
        onClick = {},
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = stateLabel
                liveRegion = LiveRegionMode.Polite
            }
            .tactileCardMotion(heroTactile),
        shape = BrandShapes.hero,
        color = heroBg,
        contentColor = heroFg,
        shadowElevation = 0.dp,
        interactionSource = heroTactile.interactionSource,
    ) {
        Box(Modifier.fillMaxWidth()) {
            val windowFocused = LocalWindowInfo.current.isWindowFocused
            HeroMaterialShapesBackdrop(
                spinning = (isRunning || state == SignalState.Starting) && windowFocused,
                reducedMotion = reducedMotion,
                modifier = Modifier.matchParentSize(),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(HeroPadding),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.card),
            ) {
                // Header: semantic status pill.
                StatusPill(
                    icon = palette.icon,
                    label = stateLabel,
                    containerColor = pillBg,
                    contentColor = pillFg,
                )

                // Hero Rate Stage: giant tabular PHY rate + MD3E spring-expanded transient/error details.
                Column {
                    Text(
                        sample.rateLabel ?: stringResource(R.string.metric_rate_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = heroFg.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.height(AppSpacing.grid))
                    HeroRateDisplay(
                        rateMbps = sample.clientRateMbps,
                        contentColor = heroFg,
                    )
                    AnimatedVisibility(
                        visible = hasTransientDetail,
                        enter = expandVertically(
                            animationSpec = spatialSizeSpec,
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = effectsSpec),
                        exit = shrinkVertically(
                            animationSpec = spatialSizeSpec,
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = fastEffectsSpec),
                        label = "Hero transient detail expand",
                    ) {
                        val shownState = if (hasTransientDetail) state else lastTransientState
                        val shownDetail = if (hasTransientDetail) sample.statusDetail else lastTransientDetail
                        if (shownState != null) {
                            Column(
                                modifier = Modifier.padding(top = AppSpacing.grid),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
                            ) {
                                Text(
                                    shownDetail ?: stringResource(shownState.detail),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = heroFg.copy(alpha = 0.88f),
                                )
                                if (shownState == SignalState.Starting || shownState == SignalState.Stopping) {
                                    StatusProgressIndicator(stringResource(R.string.ui_home_in_progress))
                                }
                            }
                        }
                    }
                }

                // Signature Signal Atlas inset: live IEEE 802.11 spectrum occupancy ruler.
                SpectrumAtlasPanel(
                    band = sample.band,
                    bandLabel = sample.bandLabel,
                    channel = sample.channel,
                    widthMhz = sample.widthMhz,
                    block = activeSpectrumBlock,
                    active = isRunning,
                )

                // Identity & MD3E spring-expanded Signal Badges footer.
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                    ) {
                        val ssidIconRes = sample.wifiGeneration?.let { wifiGenerationUi(it).iconRes }
                            ?: R.drawable.ic_wifi
                        val ssidDisplay = when {
                            !isRunning -> "--"
                            !sample.ssid.isNullOrBlank() -> if (sample.isHiddenSsid) {
                                sample.ssid + stringResource(R.string.ui_live_ssid_hidden_suffix)
                            } else {
                                sample.ssid
                            }
                            sample.isPreviewSample -> stringResource(R.string.ui_layout_sample_ssid)
                            else -> "--"
                        }
                        Icon(
                            painter = painterResource(ssidIconRes),
                            contentDescription = null,
                            tint = heroFg,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            stringResource(R.string.label_ssid) + ssidDisplay,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = heroFg,
                        )
                    }
                    AnimatedVisibility(
                        visible = isRunning && displayBadges != null,
                        enter = expandVertically(
                            animationSpec = spatialSizeSpec,
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = effectsSpec),
                        exit = shrinkVertically(
                            animationSpec = spatialSizeSpec,
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = fastEffectsSpec),
                        label = "Hero signal badges expand",
                    ) {
                        displayBadges?.let { badges ->
                            // Keep top gap inside AnimatedVisibility so collapse finishes cleanly with zero snap.
                            Column {
                                Spacer(Modifier.height(AppSpacing.titleGap))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
                                    verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
                                ) {
                                    badges.wifiGeneration?.let { gen ->
                                        HeroSignalBadge(stringResource(shortGenerationLabelRes(gen)))
                                    }
                                    badges.widthMhz?.let { width ->
                                        HeroSignalBadge(stringResource(R.string.ui_layout_width_value, width))
                                    }
                                    badges.companionSummary?.let { companion ->
                                        HeroSignalBadge(companion)
                                    }
                                    badges.securityLabel?.let { security ->
                                        HeroSignalBadge(security)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Decoupled 2×2 RF telemetry detail grid (Channel, Width, Protocol, Security), collapsing to a
 * single column at `>= 1.5x` accessibility font scale.
 * 中文：解耦的 2×2 射频遥测指标网格（信道、频宽、协议、加密），在 `>= 1.5x` 无障碍大字号下自动转为单列。
 */
@Composable
internal fun SignalMetricGrid(sample: HomeSample, modifier: Modifier = Modifier) {
    val isRunning = sample.state == SignalState.Running
    val activeSpectrumBlock = remember(sample.band, sample.channel, sample.widthMhz, isRunning) {
        if (isRunning && sample.band != null && sample.channel != null && sample.widthMhz != null) {
            RadioDraftPolicy.spectrumBlock(sample.band, sample.channel, sample.widthMhz)
        } else null
    }
    val largeFont = LocalDensity.current.fontScale >= LargeFontThreshold
    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { tile ->
            val channelEvidence = when {
                sample.bandLabel != null && sample.frequencyMhz != null ->
                    stringResource(R.string.ui_live_channel_freq, sample.bandLabel, sample.frequencyMhz)
                sample.bandLabel != null -> sample.bandLabel
                else -> stringResource(R.string.ui_home_no_data)
            }
            MetricTile(
                label = stringResource(R.string.metric_channel_label),
                value = sample.channel?.toString(),
                unit = null,
                evidence = channelEvidence,
                modifier = tile,
            )
        },
        { tile ->
            MetricTile(
                label = stringResource(R.string.ui_home_width),
                value = sample.widthMhz?.toString(),
                unit = "MHz",
                evidence = activeSpectrumBlock?.let {
                    stringResource(R.string.ui_hero_spectrum_span, it.blockStartMhz, it.blockEndMhz)
                } ?: stringResource(R.string.ui_home_no_data),
                modifier = tile,
            )
        },
        { tile ->
            MetricTile(
                label = stringResource(R.string.metric_proto_label),
                value = sample.protocolLabel,
                unit = null,
                evidence = sample.protocolEvidence
                    ?: sample.wifiGeneration?.let { stringResource(shortGenerationLabelRes(it)) }
                    ?: stringResource(R.string.ui_home_no_data),
                modifier = tile,
            )
        },
        { tile ->
            MetricTile(
                label = stringResource(R.string.metric_sec_label),
                value = sample.securityLabel,
                unit = null,
                evidence = sample.securityEvidence
                    ?: sample.security?.let { stringResource(securityDescriptionRes(it)) }
                    ?: stringResource(R.string.ui_home_no_data),
                modifier = tile,
            )
        },
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
    ) {
        if (largeFont) {
            tiles.forEach { it(Modifier.fillMaxWidth()) }
        } else {
            // MetricTile uses single-line text at standard font scales so row height stays fixed
            // without animateContentSize fighting IntrinsicSize.Max double-pass layout on start.
            tiles.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.cardGap),
                ) {
                    row.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        modifier = Modifier.animateContentSize(
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        ),
        shape = AppPillShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** Leaf composable displaying the hero rate with a stable node tree (no teardown churn on start). */
@Composable
private fun HeroRateDisplay(rateMbps: Int?, contentColor: Color) {
    val reducedMotion = AppTheme.reducedMotion
    val counterSpec: FiniteAnimationSpec<Float> = remember(reducedMotion) {
        if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = HeroRateStiffness,
                visibilityThreshold = 0.5f,
            )
        }
    }
    val animatedRate = remember { Animatable(rateMbps?.toFloat() ?: 0f) }
    var hadRate by remember { mutableStateOf(rateMbps != null) }
    LaunchedEffect(rateMbps, counterSpec) {
        if (rateMbps != null) {
            if (!hadRate) {
                // Snap immediately on Idle -> Running so first-start expansion isn't burdened by
                // 40 frames of large display-font text shaping.
                animatedRate.snapTo(rateMbps.toFloat())
            } else {
                animatedRate.animateTo(rateMbps.toFloat(), counterSpec)
            }
            hadRate = true
        } else {
            hadRate = false
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
        itemVerticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = if (rateMbps != null) animatedRate.value.roundToInt().toString() else "--",
            style = MaterialTheme.typography.displayMedium.tabularNumbers(),
            fontWeight = FontWeight.Bold,
            color = contentColor,
        )
        if (rateMbps != null) {
            Text(
                "Mbps",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor.copy(alpha = 0.85f),
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun SpectrumAtlasPanel(
    band: RadioConfig.Band?,
    bandLabel: String?,
    channel: Int?,
    widthMhz: Int?,
    block: SpectrumBlock?,
    active: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val insetBg = scheme.surfaceContainerLow
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val spatialFloatSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val slowEffectsSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    var lastBand by remember { mutableStateOf<RadioConfig.Band?>(null) }
    var lastBandLabel by remember { mutableStateOf<String?>(null) }
    if (active && band != null) {
        lastBand = band
        lastBandLabel = bandLabel
    }
    val displayBand = if (active) band else lastBand
    val displayBandLabel = if (active) bandLabel else lastBandLabel
    val (axisMinMhz, axisMaxMhz) = when (displayBand) {
        RadioConfig.Band.BAND_24G -> 2400 to 2484
        RadioConfig.Band.BAND_6G -> 5925 to 7125
        else -> DefaultAxisMinMhz to DefaultAxisMaxMhz
    }
    val coordLabel = if (active && channel != null && widthMhz != null) {
        stringResource(R.string.ui_hero_spectrum_coord, channel, widthMhz)
    } else "--"
    val spanLabel = if (active && block != null) {
        stringResource(R.string.ui_hero_spectrum_span, block.blockStartMhz, block.blockEndMhz)
    } else {
        stringResource(R.string.ui_home_no_radio)
    }
    val spectrumDescription = if (active && bandLabel != null && channel != null && widthMhz != null && block != null) {
        stringResource(
            R.string.ui_hero_spectrum_desc_active,
            bandLabel,
            channel,
            widthMhz,
            block.blockStartMhz,
            block.blockEndMhz,
        )
    } else {
        stringResource(R.string.ui_hero_spectrum_desc_idle)
    }

    val spectrumTactile = rememberTactileCardState()
    Surface(
        onClick = {},
        modifier = Modifier
            .fillMaxWidth()
            .tactileCardMotion(spectrumTactile),
        shape = MaterialTheme.shapes.large,
        color = insetBg,
        contentColor = scheme.onSurface,
        shadowElevation = 0.dp,
        interactionSource = spectrumTactile.interactionSource,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(AppSpacing.grid),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.ui_hero_spectrum_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    // Keep opacity visible through retraction (slowEffectsSpec) while shrinking + scaling back
                    // toward the title so the band capsule visibly retracts instead of blinking out.
                    AnimatedVisibility(
                        visible = active && displayBand != null,
                        enter = expandHorizontally(
                            animationSpec = spatialSizeSpec,
                            expandFrom = Alignment.Start,
                            clip = false,
                        ) + scaleIn(
                            initialScale = 0.35f,
                            transformOrigin = TransformOrigin(0f, 0.5f),
                            animationSpec = spatialFloatSpec,
                        ) + fadeIn(animationSpec = slowEffectsSpec),
                        exit = shrinkHorizontally(
                            animationSpec = spatialSizeSpec,
                            shrinkTowards = Alignment.Start,
                            clip = false,
                        ) + scaleOut(
                            targetScale = 0.35f,
                            transformOrigin = TransformOrigin(0f, 0.5f),
                            animationSpec = spatialFloatSpec,
                        ) + fadeOut(animationSpec = slowEffectsSpec),
                        label = "Spectrum band badge",
                    ) {
                        displayBand?.let { shownBand ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(AppSpacing.titleGap))
                                Surface(
                                    shape = AppPillShape,
                                    color = scheme.tertiaryContainer,
                                    contentColor = scheme.onTertiaryContainer,
                                ) {
                                    Text(
                                        displayBandLabel ?: shownBand.displayName,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    coordLabel,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) scheme.primary else scheme.onSurfaceVariant,
                )
            }

            SpectrumRulerCanvas(
                block = block,
                active = active,
                contentDescription = spectrumDescription,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.ui_hero_spectrum_mhz, axisMinMhz),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    spanLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.ui_hero_spectrum_mhz, axisMaxMhz),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SpectrumRulerCanvas(
    block: SpectrumBlock?,
    active: Boolean,
    contentDescription: String,
) {
    val scheme = MaterialTheme.colorScheme
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val slowEffectsSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()

    // Retain the last active block while retracting so the occupied channel smoothly collapses
    // back into its primary-channel coordinate on stop instead of disappearing in a single frame.
    var lastBlock by remember { mutableStateOf<SpectrumBlock?>(null) }
    val showBlock = active && block != null
    if (showBlock) {
        lastBlock = block
    }
    val renderBlock = if (showBlock) block else lastBlock

    val startAnim = remember { Animatable(0f) }
    val endAnim = remember { Animatable(0f) }
    val primaryAnim = remember { Animatable(0f) }
    var wasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(renderBlock, showBlock, spatialSpec) {
        if (renderBlock != null && showBlock) {
            if (!wasVisible) {
                // First appearance or re-entry from stopped: snap directly to channel coordinates
                // so the block blooms cleanly in place without sliding from a stale position.
                startAnim.snapTo(renderBlock.startFraction)
                endAnim.snapTo(renderBlock.endFraction)
                primaryAnim.snapTo(renderBlock.primaryFraction)
            } else {
                launch { startAnim.animateTo(renderBlock.startFraction, spatialSpec) }
                launch { endAnim.animateTo(renderBlock.endFraction, spatialSpec) }
                launch { primaryAnim.animateTo(renderBlock.primaryFraction, spatialSpec) }
            }
            wasVisible = true
        } else if (!showBlock) {
            wasVisible = false
        }
    }

    // Read animated presence & alpha only inside Canvas draw scope (0 recompositions/frame).
    val presenceState = animateFloatAsState(
        targetValue = if (showBlock) 1f else 0f,
        animationSpec = spatialSpec,
        label = "Spectrum channel presence",
    )
    val alphaState = animateFloatAsState(
        targetValue = if (showBlock) 1f else 0f,
        animationSpec = slowEffectsSpec,
        label = "Spectrum channel alpha",
    )

    val railColor = scheme.surfaceContainerHighest
    val tickColor = scheme.outlineVariant
    val activeBlockColor = scheme.primary
    val beaconColor = scheme.onPrimary

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clearAndSetSemantics { this.contentDescription = contentDescription },
    ) {
        val dotRadius = 2.75.dp.toPx()
        val railTop = 10.dp.toPx()
        val railHeight = 20.dp.toPx()
        val railRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())

        // Full-band ruler rail.
        drawRoundRect(
            color = railColor,
            topLeft = Offset(0f, railTop),
            size = Size(size.width, railHeight),
            cornerRadius = railRadius,
        )

        // Graduated frequency ruler ticks below the rail.
        val tickCount = 24
        val tickTop = railTop + railHeight + 3.dp.toPx()
        val strokePx = 1.dp.toPx()
        val usableWidth = (size.width - strokePx * 2f).coerceAtLeast(0f)
        for (i in 0..tickCount) {
            val x = strokePx + usableWidth * (i.toFloat() / tickCount.toFloat())
            val isMajor = i % 4 == 0
            val tickHeight = if (isMajor) 7.dp.toPx() else 4.dp.toPx()
            drawLine(
                color = if (isMajor) tickColor else tickColor.copy(alpha = 0.65f),
                start = Offset(x, tickTop),
                end = Offset(x, tickTop + tickHeight),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }

        val presence = presenceState.value.coerceIn(0f, 1f)
        val alpha = alphaState.value.coerceIn(0f, 1f)
        if (renderBlock != null && presence > 0.01f && alpha > 0.01f) {
            val minWidthPx = 12.dp.toPx()
            val rawLeft = startAnim.value * size.width
            val rawRight = endAnim.value * size.width
            val fullWidth = (rawRight - rawLeft).coerceAtLeast(minWidthPx).coerceAtMost(size.width)
            val fullCenter = (rawLeft + rawRight) * 0.5f
            val fullLeft = (fullCenter - fullWidth * 0.5f).coerceIn(0f, size.width - fullWidth)

            val primaryX = (primaryAnim.value * size.width).coerceIn(
                fullLeft + 3.dp.toPx(),
                fullLeft + fullWidth - 3.dp.toPx(),
            )
            // Expand outward from / retract back into primaryX on start & stop.
            val currentWidth = (fullWidth * presence).coerceAtLeast(0f)
            val currentLeft = (primaryX - (primaryX - fullLeft) * presence)
                .coerceIn(0f, (size.width - currentWidth).coerceAtLeast(0f))
            val radiusPx = minOf(8.dp.toPx(), currentWidth * 0.5f, railHeight * 0.5f)

            drawRoundRect(
                color = activeBlockColor.copy(alpha = alpha),
                topLeft = Offset(currentLeft, railTop),
                size = Size(currentWidth, railHeight),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            )

            // Primary channel beacon marker inside the block + crown dot above the rail.
            val railCenterY = railTop + railHeight * 0.5f
            val beaconHalfHeight = (railHeight * 0.5f - 4.dp.toPx()) * presence
            if (beaconHalfHeight > 0.5f) {
                drawLine(
                    color = beaconColor.copy(alpha = alpha),
                    start = Offset(primaryX, railCenterY - beaconHalfHeight),
                    end = Offset(primaryX, railCenterY + beaconHalfHeight),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            val currentDotRadius = dotRadius * presence
            if (currentDotRadius > 0.25f) {
                drawCircle(
                    color = activeBlockColor.copy(alpha = alpha),
                    radius = currentDotRadius,
                    center = Offset(primaryX, dotRadius + 1.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun HeroSignalBadge(text: String) {
    Surface(
        shape = AppPillShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Official Google Material 3 Expressive organic shapes acting as Hero background gears.
 * Rendered inside ONE drawBehind Canvas using pre-built Paths and ONE frame clock coroutine
 * (0 graphicsLayer RenderNodes, 0 Outline.Generic clipping, 0 recompositions/frame).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeroMaterialShapesBackdrop(
    spinning: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val softBurstColor = scheme.primary.copy(alpha = 0.11f)
    val cookie9Color = scheme.tertiary.copy(alpha = 0.13f)
    val clover4Color = scheme.secondary.copy(alpha = 0.10f)

    // Pre-build scaled, origin-centered Paths once per density so Hero height expansion
    // never re-converts RoundedPolygons or allocates new Paths.
    val cachedPaths = remember(density) {
        with(density) {
            HeroGearPaths(
                softBurst = buildCenteredShapePath(MaterialShapes.SoftBurst, 188.dp.toPx()),
                cookie9 = buildCenteredShapePath(MaterialShapes.Cookie9Sided, 112.dp.toPx()),
                clover4 = buildCenteredShapePath(MaterialShapes.Clover4Leaf, 92.dp.toPx()),
            )
        }
    }

    val phaseSeconds = remember { Animatable(0f) }
    var hasSpun by remember { mutableStateOf(false) }
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(spinning, reducedMotion) {
        if (spinning && !reducedMotion) {
            hasSpun = true
            var lastNanos = 0L
            while (isActive) {
                val nowNanos = withFrameNanos { it }
                if (lastNanos != 0L) {
                    val dtSec = ((nowNanos - lastNanos) * 1e-9f).coerceIn(0f, 0.05f)
                    val next = phaseSeconds.value + dtSec
                    phaseSeconds.snapTo(
                        if (next >= BackdropPhaseWrapSeconds) next - BackdropPhaseWrapSeconds else next,
                    )
                }
                lastNanos = nowNanos
            }
        } else if (hasSpun && !reducedMotion) {
            hasSpun = false
            phaseSeconds.animateTo(
                targetValue = phaseSeconds.value + GearStopCoastSeconds,
                animationSpec = spatialSpec,
            )
        }
    }

    Spacer(
        modifier = modifier.drawBehind {
            val t = phaseSeconds.value
            val softDeg = (t * (360f / SoftBurstSpinSeconds)) % 360f
            val cookieDeg = -(t * (360f / Cookie9SpinSeconds)) % 360f
            val cloverDeg = (t * (360f / Clover4SpinSeconds)) % 360f

            val softHalf = 94.dp.toPx()
            val cookieHalf = 56.dp.toPx()
            val cloverHalf = 46.dp.toPx()

            drawGearPath(
                path = cachedPaths.softBurst,
                color = softBurstColor,
                centerX = size.width - softHalf + 44.dp.toPx(),
                centerY = softHalf - 48.dp.toPx(),
                degrees = softDeg,
            )
            drawGearPath(
                path = cachedPaths.cookie9,
                color = cookie9Color,
                centerX = size.width - cookieHalf + 32.dp.toPx(),
                centerY = size.height * 0.5f + 18.dp.toPx(),
                degrees = cookieDeg,
            )
            drawGearPath(
                path = cachedPaths.clover4,
                color = clover4Color,
                centerX = cloverHalf - 28.dp.toPx(),
                centerY = size.height - cloverHalf + 28.dp.toPx(),
                degrees = cloverDeg,
            )
        },
    )
}

private class HeroGearPaths(
    val softBurst: Path,
    val cookie9: Path,
    val clover4: Path,
)

private fun buildCenteredShapePath(polygon: RoundedPolygon, sizePx: Float): Path {
    val path = polygon.toPath().asComposePath()
    val matrix = Matrix().apply { scale(sizePx, sizePx) }
    path.transform(matrix)
    path.translate(-path.getBounds().center)
    return path
}

private fun DrawScope.drawGearPath(
    path: Path,
    color: Color,
    centerX: Float,
    centerY: Float,
    degrees: Float,
) {
    translate(left = centerX, top = centerY) {
        rotate(degrees = degrees, pivot = Offset.Zero) {
            drawPath(path = path, color = color)
        }
    }
}

private fun shortGenerationLabelRes(generation: WifiGeneration): Int = when (generation) {
    WifiGeneration.WIFI_5 -> R.string.ui_hero_gen_short_5
    WifiGeneration.WIFI_6 -> R.string.ui_hero_gen_short_6
    WifiGeneration.WIFI_6E -> R.string.ui_hero_gen_short_6e
    WifiGeneration.WIFI_7 -> R.string.ui_hero_gen_short_7
}

private fun securityDescriptionRes(security: RadioConfig.Security): Int = when (security) {
    RadioConfig.Security.WPA2_PSK -> R.string.metric_sec_desc_wpa2
    RadioConfig.Security.WPA2_WPA3_MIXED -> R.string.metric_sec_desc_mixed
    RadioConfig.Security.WPA3_SAE -> R.string.metric_sec_desc_wpa3
}

@Composable
private fun signalHeroPalette(state: SignalState): SignalHeroPalette {
    val status = AppTheme.statusColors
    val scheme = MaterialTheme.colorScheme
    return when (state) {
        SignalState.Running -> SignalHeroPalette(
            heroContainer = scheme.surfaceContainerHigh,
            onHeroContainer = scheme.onSurface,
            pillContainer = status.success,
            onPillContainer = status.onSuccess,
            icon = statusIcons.getValue(state),
        )
        SignalState.Error -> SignalHeroPalette(
            heroContainer = scheme.errorContainer,
            onHeroContainer = scheme.onErrorContainer,
            pillContainer = status.danger,
            onPillContainer = status.onDanger,
            icon = statusIcons.getValue(state),
        )
        SignalState.Starting, SignalState.Stopping -> SignalHeroPalette(
            heroContainer = scheme.surfaceContainerHigh,
            onHeroContainer = scheme.onSurface,
            pillContainer = scheme.secondary,
            onPillContainer = scheme.onSecondary,
            icon = statusIcons.getValue(state),
        )
        SignalState.Idle, SignalState.Unknown -> SignalHeroPalette(
            heroContainer = scheme.surfaceContainerHigh,
            onHeroContainer = scheme.onSurface,
            pillContainer = scheme.surfaceContainerHighest,
            onPillContainer = scheme.onSurface,
            icon = statusIcons.getValue(state),
        )
    }
}

private val statusIcons = SignalState.entries.associateWith { state ->
    ImageVector.Builder(
        name = "SignalState_${state.name}",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            when (state) {
                SignalState.Running -> {
                    moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7.5f)
                }
                SignalState.Error -> {
                    moveTo(12f, 5.5f); lineTo(12f, 13.5f)
                    moveTo(12f, 18f); lineTo(12f, 18.1f)
                }
                SignalState.Starting, SignalState.Stopping -> {
                    moveTo(5f, 9f); lineTo(19f, 9f)
                    moveTo(15f, 5.5f); lineTo(19f, 9f); lineTo(15f, 12.5f)
                    moveTo(19f, 15f); lineTo(5f, 15f)
                    moveTo(9f, 11.5f); lineTo(5f, 15f); lineTo(9f, 18.5f)
                }
                SignalState.Idle -> {
                    moveTo(7.5f, 7.5f); lineTo(16.5f, 7.5f)
                    lineTo(16.5f, 16.5f); lineTo(7.5f, 16.5f); close()
                }
                SignalState.Unknown -> {
                    moveTo(9f, 9f)
                    curveTo(9f, 6.2f, 15f, 6.2f, 15f, 9.2f)
                    curveTo(15f, 11.4f, 12f, 11.8f, 12f, 14.2f)
                    moveTo(12f, 18f); lineTo(12f, 18.1f)
                }
            }
        }
    }.build()
}

private val HeroPadding = 20.dp
private const val LargeFontThreshold = 1.5f
private const val HeroRateStiffness = 380f
private const val SoftBurstSpinSeconds = 28f
private const val Cookie9SpinSeconds = 22f
private const val Clover4SpinSeconds = 18f
// LCM(28, 22, 18) = 2772 s wraps all 3 gears simultaneously with zero angle discontinuity.
private const val BackdropPhaseWrapSeconds = 2_772f
private const val GearStopCoastSeconds = 0.75f
private const val DefaultAxisMinMhz = 5150
private const val DefaultAxisMaxMhz = 5850
