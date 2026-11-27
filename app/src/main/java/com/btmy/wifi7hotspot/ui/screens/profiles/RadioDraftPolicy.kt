package com.btmy.wifi7hotspot.ui.screens.profiles

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.btmy.wifi7hotspot.RadioConfig

/** Supported Wi-Fi protocol generations for local radio capability preview and draft rules.
 * PHY rates match rust/wifi7core/src/domain/bandwidth.rs (2x2 MIMO).
 */
enum class WifiGeneration(
    val key: String,
    val supports6Ghz: Boolean,
    val supports320Mhz: Boolean,
) {
    WIFI_5("wifi5", supports6Ghz = false, supports320Mhz = false),
    WIFI_6("wifi6", supports6Ghz = false, supports320Mhz = false),
    WIFI_6E("wifi6e", supports6Ghz = true, supports320Mhz = false),
    WIFI_7("wifi7", supports6Ghz = true, supports320Mhz = true),
}

/** Multi-band concurrent hotspot operating schemes.
 * Dual-band modes bridge two simultaneous AP vdevs (`swlan0` + `swlan1`) onto `hu_br0` via Root.
 */
enum class MultiBandMode(
    val key: String,
    val primaryBand: RadioConfig.Band?,
    val companionBand: RadioConfig.Band?,
    val companionChannel: Int,
    val companionBandwidthMhz: Int,
) {
    SINGLE(
        key = "single",
        primaryBand = null,
        companionBand = null,
        companionChannel = 0,
        companionBandwidthMhz = 0,
    ),
    DUAL_24G_5G(
        key = "2.4g+5g",
        primaryBand = RadioConfig.Band.BAND_5G,
        companionBand = RadioConfig.Band.BAND_24G,
        companionChannel = 6,
        companionBandwidthMhz = 40,
    ),
    DUAL_24G_6G(
        key = "2.4g+6g",
        primaryBand = RadioConfig.Band.BAND_6G,
        companionBand = RadioConfig.Band.BAND_24G,
        companionChannel = 6,
        companionBandwidthMhz = 40,
    ),
    DUAL_5G_6G(
        key = "5g+6g",
        primaryBand = RadioConfig.Band.BAND_6G,
        companionBand = RadioConfig.Band.BAND_5G,
        companionChannel = 149,
        companionBandwidthMhz = 80,
    );

    val isDualBand: Boolean
        get() = this != SINGLE

    val requiresRoot: Boolean
        get() = this != SINGLE

    val requiresSixGhz: Boolean
        get() = this == DUAL_24G_6G || this == DUAL_5G_6G

    val displayLabel: String
        get() = when (this) {
            SINGLE -> "Single"
            DUAL_24G_5G -> "2.4G + 5G"
            DUAL_24G_6G -> "2.4G + 6G"
            DUAL_5G_6G -> "5G + 6G"
        }

    companion object {
        fun fromKey(key: String?): MultiBandMode =
            entries.firstOrNull { it.key == key } ?: SINGLE
    }
}

/** Pure RF draft validation rules reusing RadioConfig's IEEE 802.11 channel tables.
 * Keeping the policy free of Android UI types makes it unit-testable on the JVM and
 * ready to accept device-filtered channel lists once wifi7core is wired in.
 */
object RadioDraftPolicy {
    /** Master feature gate: Multi-radio / dual-band concurrent AP is temporarily disabled. */
    const val MULTI_RADIO_FEATURE_ENABLED: Boolean = false

    /** Generations available under current privilege (hides 6 GHz-only Wi-Fi 6E without Root). */
    fun allowedGenerations(canUse6Ghz: Boolean = true): List<WifiGeneration> =
        WifiGeneration.entries.filter { canUse6Ghz || it != WifiGeneration.WIFI_6E }

    /** Bands available under the selected Wi-Fi generation and Root availability. */
    fun allowedBands(generation: WifiGeneration, canUse6Ghz: Boolean = true): List<RadioConfig.Band> =
        if (generation.supports6Ghz && canUse6Ghz) {
            listOf(RadioConfig.Band.BAND_24G, RadioConfig.Band.BAND_5G, RadioConfig.Band.BAND_6G)
        } else {
            listOf(RadioConfig.Band.BAND_24G, RadioConfig.Band.BAND_5G)
        }

    /** Multi-band concurrent schemes available under the selected generation and Root privilege.
     * Always returns `[SINGLE]` while [MULTI_RADIO_FEATURE_ENABLED] is `false`.
     */
    fun allowedMultiBandModes(
        generation: WifiGeneration,
        canUse6Ghz: Boolean = true,
        featureEnabled: Boolean = MULTI_RADIO_FEATURE_ENABLED,
    ): List<MultiBandMode> = when {
        !featureEnabled || !canUse6Ghz -> listOf(MultiBandMode.SINGLE)
        generation.supports6Ghz -> MultiBandMode.entries
        else -> listOf(MultiBandMode.SINGLE, MultiBandMode.DUAL_24G_5G)
    }

    /** Candidate primary channels for a band, starting with 0 (Auto ACS). */
    fun primaryChannels(band: RadioConfig.Band): List<Int> =
        listOf(AUTO_CHANNEL) + RadioConfig.getDefaultChannels(band, MIN_BANDWIDTH_MHZ)

    /** Allowed bandwidths (MHz) for the selected (band, primaryChannel) pair. */
    fun allowedBandwidths(band: RadioConfig.Band, primaryChannel: Int): List<Int> =
        allowedBandwidths(WifiGeneration.WIFI_7, band, primaryChannel)

    /** Allowed bandwidths (MHz) for the selected (generation, band, primaryChannel, multiBandMode) tuple.
     * - 2.4 GHz: 20, 40
     * - 5 GHz: Auto / 36..64 / 100..128 -> 20..160; 132..144 / 149..161 -> 20..80; 165 -> 20
     * - 6 GHz: Wi-Fi 6E caps at 160 MHz; Wi-Fi 7 opens 320 MHz on complete wide blocks (1, 5..221)
     * - HBS 5G+6G: FastConnect 7800 high-band pool is 320 MHz total, capping primary 6 GHz link at 160 MHz.
     */
    fun allowedBandwidths(
        generation: WifiGeneration,
        band: RadioConfig.Band,
        primaryChannel: Int,
        multiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    ): List<Int> {
        val hbsCap = if (multiBandMode == MultiBandMode.DUAL_5G_6G) MAX_HBS_BANDWIDTH_MHZ else Int.MAX_VALUE
        val bandWidths = RadioConfig.getAvailableBandwidths(band)
            .filter { (generation.supports320Mhz || it <= MAX_PRE_WIFI7_BANDWIDTH_MHZ) && it <= hbsCap }
        if (primaryChannel == AUTO_CHANNEL) return bandWidths.ifEmpty { listOf(MIN_BANDWIDTH_MHZ) }
        val supported = bandWidths.filter { width ->
            RadioConfig.getDefaultChannels(band, width).contains(primaryChannel)
        }
        return supported.ifEmpty { listOf(MIN_BANDWIDTH_MHZ) }
    }

    /** Theoretical 2x2 MIMO negotiated PHY rate (Mbps), aligned with rust/wifi7core Bandwidth::phy_rate_mbps. */
    fun phyRateMbps(
        generation: WifiGeneration,
        band: RadioConfig.Band,
        bandwidthMhz: Int,
    ): Int = when (generation) {
        WifiGeneration.WIFI_7 -> when {
            bandwidthMhz <= 20 -> 344
            bandwidthMhz <= 40 -> 688
            bandwidthMhz <= 80 -> 1441
            bandwidthMhz <= 160 -> 2882
            else -> 5764
        }
        WifiGeneration.WIFI_6, WifiGeneration.WIFI_6E -> when {
            bandwidthMhz <= 20 -> 287
            bandwidthMhz <= 40 -> 574
            bandwidthMhz <= 80 -> 1201
            else -> 2402
        }
        WifiGeneration.WIFI_5 -> if (band == RadioConfig.Band.BAND_24G) {
            if (bandwidthMhz <= 20) 144 else 300
        } else {
            when {
                bandwidthMhz <= 20 -> 173
                bandwidthMhz <= 40 -> 400
                bandwidthMhz <= 80 -> 867
                else -> 1733
            }
        }
    }

    /** Combined 2x2 MIMO theoretical negotiated PHY rate across active links (single or dual-band). */
    fun totalPhyRateMbps(
        generation: WifiGeneration,
        multiBandMode: MultiBandMode,
        band: RadioConfig.Band,
        primaryBandwidthMhz: Int,
    ): Int {
        val primaryRate = phyRateMbps(generation, band, primaryBandwidthMhz)
        val companionBand = multiBandMode.companionBand ?: return primaryRate
        val companionRate = phyRateMbps(generation, companionBand, multiBandMode.companionBandwidthMhz)
        return primaryRate + companionRate
    }

    /** IEEE 802.11 protocol label for the active generation and band. */
    fun protocolStandard(generation: WifiGeneration, band: RadioConfig.Band): String = when (generation) {
        WifiGeneration.WIFI_7 -> "802.11be"
        WifiGeneration.WIFI_6E -> if (band == RadioConfig.Band.BAND_6G) "802.11ax (6E)" else "802.11ax"
        WifiGeneration.WIFI_6 -> "802.11ax"
        WifiGeneration.WIFI_5 -> if (band == RadioConfig.Band.BAND_24G) "802.11n" else "802.11ac"
    }

    /** Representative preview channel when primaryChannel is Auto (0). */
    fun sampleDisplayChannel(band: RadioConfig.Band, primaryChannel: Int): Int =
        if (primaryChannel != AUTO_CHANNEL) primaryChannel
        else when (band) {
            RadioConfig.Band.BAND_24G -> 6
            RadioConfig.Band.BAND_5G -> 36
            RadioConfig.Band.BAND_6G -> 5
        }

    /** Exact IEEE 802.11 bonded frequency block for the active (band, channel, bandwidthMhz). */
    fun spectrumBlock(
        band: RadioConfig.Band,
        channel: Int,
        bandwidthMhz: Int,
    ): SpectrumBlock = when (band) {
        RadioConfig.Band.BAND_24G -> {
            val min = 2400
            val max = 2484
            val center = (2407 + 5 * channel).coerceIn(2412, 2472)
            val (start, end) = if (bandwidthMhz <= 20) {
                (center - 10).coerceAtLeast(min) to (center + 10).coerceAtMost(max)
            } else if (channel <= 7) {
                // HT40+: secondary channel sits above primary channel.
                (center - 10).coerceAtLeast(min) to (center + 30).coerceAtMost(max)
            } else {
                // HT40-: secondary channel sits below primary channel.
                (center - 30).coerceAtLeast(min) to (center + 10).coerceAtMost(max)
            }
            SpectrumBlock(min, max, center, start, end)
        }
        RadioConfig.Band.BAND_5G -> {
            val min = 5150
            val max = 5850
            val center = 5000 + 5 * channel
            if (channel == 165 || bandwidthMhz <= 20) {
                SpectrumBlock(min, max, center, center - 10, center + 10)
            } else {
                val anchor = when {
                    channel <= 64 -> 5170
                    channel <= 144 -> 5490
                    else -> 5735
                }
                val idx = ((center - anchor) / bandwidthMhz).coerceAtLeast(0)
                val start = anchor + idx * bandwidthMhz
                SpectrumBlock(min, max, center, start, (start + bandwidthMhz).coerceAtMost(max))
            }
        }
        RadioConfig.Band.BAND_6G -> {
            val min = 5925
            val max = 7125
            if (channel == 2) {
                SpectrumBlock(min, max, 5935, 5925, 5945)
            } else {
                val center = 5950 + 5 * channel
                val anchor = 5945
                val idx = ((center - anchor) / bandwidthMhz).coerceAtLeast(0)
                val rawStart = anchor + idx * bandwidthMhz
                val end = (rawStart + bandwidthMhz).coerceAtMost(max)
                val start = (end - bandwidthMhz).coerceAtLeast(anchor)
                SpectrumBlock(min, max, center, start, end)
            }
        }
    }

    const val AUTO_CHANNEL: Int = 0
    const val MIN_BANDWIDTH_MHZ: Int = 20
    const val MAX_PRE_WIFI7_BANDWIDTH_MHZ: Int = 160
    const val MAX_HBS_BANDWIDTH_MHZ: Int = 160

    /** Whether tapping Start should pause for the 6 GHz regulatory compliance confirmation dialog.
     * Never blocks stopping a running hotspot, non-6 GHz bands, or missing privilege/Root gates.
     */
    fun shouldPromptSixGhzRegulatoryStart(
        band: RadioConfig.Band,
        isActiveOrBusy: Boolean,
        privilegeReady: Boolean,
        canUse6Ghz: Boolean,
        multiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    ): Boolean =
        (band == RadioConfig.Band.BAND_6G || multiBandMode.requiresSixGhz) &&
            !isActiveOrBusy && privilegeReady && canUse6Ghz

    /** Resolves visibility and button semantics for the pending radio configuration bar
     * according to the user's Settings toggle ("restart hotspot after config changes")
     * and verified STA+AP concurrency state.
     */
    fun resolveConfigBarPolicy(
        restartOnSave: Boolean,
        isHotspotRunning: Boolean,
        hasUnsavedEdits: Boolean,
        runningConfigDiffers: Boolean,
        staConcurrencyBlocking: Boolean = false,
        suppressMismatchRestart: Boolean = false,
    ): ConfigBarPolicy {
        if (!hasUnsavedEdits && staConcurrencyBlocking) {
            return ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY,
                showSaveOnlyTonal = false,
            )
        }
        if (!restartOnSave) {
            return ConfigBarPolicy(
                visible = hasUnsavedEdits,
                primaryAction = ConfigBarPrimaryAction.SAVE_ONLY,
                showSaveOnlyTonal = false,
            )
        }
        val showMismatchRestart = isHotspotRunning && runningConfigDiffers && !suppressMismatchRestart
        val visible = hasUnsavedEdits || showMismatchRestart
        val primary = when {
            isHotspotRunning && hasUnsavedEdits -> ConfigBarPrimaryAction.SAVE_AND_RESTART
            isHotspotRunning -> ConfigBarPrimaryAction.RESTART_ONLY
            else -> ConfigBarPrimaryAction.SAVE_AND_START
        }
        return ConfigBarPolicy(
            visible = visible,
            primaryAction = primary,
            showSaveOnlyTonal = !isHotspotRunning && hasUnsavedEdits,
        )
    }

    /** Whether an active phone Wi-Fi (STA) connection is verified to be limiting or blocking
     * the requested radio profile (5 GHz 160 MHz clamped to < 160 MHz, 6 GHz AP blocked,
     * or same-band explicit channel forced onto the STA channel via SCC).
     */
    fun isStaConcurrencyBlock(
        draft: RadioDraftState,
        isHotspotRunning: Boolean,
        observedBand: RadioConfig.Band?,
        observedWidthMhz: Int?,
        staConnected: Boolean,
        lastApplyFailedForDraft: Boolean,
        observedChannel: Int? = null,
        observedFrequencyMhz: Int? = null,
        staFrequencyMhz: Int? = null,
    ): Boolean {
        if (!staConnected) return false
        val fiveGhz160Downgraded = isHotspotRunning &&
            draft.band == RadioConfig.Band.BAND_5G &&
            draft.bandwidthMhz >= 160 &&
            observedBand == RadioConfig.Band.BAND_5G &&
            observedWidthMhz != null &&
            observedWidthMhz < 160
        val sixGhzStaBlocked = !isHotspotRunning &&
            lastApplyFailedForDraft &&
            draft.band == RadioConfig.Band.BAND_6G
        val staSccChannelLocked = isHotspotRunning &&
            draft.primaryChannel != AUTO_CHANNEL &&
            observedBand == draft.band &&
            observedChannel != null &&
            observedChannel != draft.primaryChannel &&
            observedFrequencyMhz != null &&
            staFrequencyMhz != null &&
            observedFrequencyMhz == staFrequencyMhz
        return fiveGhz160Downgraded || sixGhzStaBlocked || staSccChannelLocked
    }

    /** Whether a security mode is permitted under the selected (generation, band) pair.
     * - 6 GHz mandates pure WPA3-SAE.
     * - Android SoftApManager (ApConfigUtil.is11beDisabledForSecurityType) strips 802.11be on pure WPA2-PSK,
     *   so Wi-Fi 7 requires WPA2/WPA3 Mixed or WPA3-SAE.
     */
    fun isSecurityAllowed(
        generation: WifiGeneration,
        band: RadioConfig.Band,
        mode: RadioConfig.Security,
    ): Boolean = mode.allowedOn(band) &&
        (generation != WifiGeneration.WIFI_7 || mode != RadioConfig.Security.WPA2_PSK)

    /** Resolves a valid security mode when restoring or switching generation/band. */
    fun coerceSecurity(
        generation: WifiGeneration,
        band: RadioConfig.Band,
        requested: RadioConfig.Security?,
    ): RadioConfig.Security {
        if (requested != null && isSecurityAllowed(generation, band, requested)) return requested
        return when {
            band == RadioConfig.Band.BAND_6G -> RadioConfig.Security.WPA3_SAE
            generation == WifiGeneration.WIFI_7 && requested == RadioConfig.Security.WPA2_PSK ->
                RadioConfig.Security.WPA2_WPA3_MIXED
            else -> RadioConfig.Security.WPA3_SAE
        }
    }

    /** Whether tapping the primary action button while busy should cancel an in-flight startup. */
    fun canCancelStartup(isStarting: Boolean, isCancelling: Boolean): Boolean =
        isStarting && !isCancelling

    /** Keeps the Dashboard action FAB interactive during Starting so users can abort at any time. */
    fun isActionFabEnabled(isBusy: Boolean, isStarting: Boolean, isCancelling: Boolean): Boolean =
        !isBusy || canCancelStartup(isStarting = isStarting, isCancelling = isCancelling)
}

enum class ConfigBarPrimaryAction {
    SAVE_ONLY,
    SAVE_AND_START,
    SAVE_AND_RESTART,
    RESTART_ONLY,
    DISABLE_WIFI_AND_RETRY,
}

@Immutable
data class ConfigBarPolicy(
    val visible: Boolean,
    val primaryAction: ConfigBarPrimaryAction,
    val showSaveOnlyTonal: Boolean,
)

/** Normalized IEEE 802.11 channel occupancy geometry on the active band's spectrum ruler. */
@Immutable
data class SpectrumBlock(
    val bandMinMhz: Int,
    val bandMaxMhz: Int,
    val primaryCenterMhz: Int,
    val blockStartMhz: Int,
    val blockEndMhz: Int,
) {
    val startFraction: Float
        get() = ((blockStartMhz - bandMinMhz).toFloat() / (bandMaxMhz - bandMinMhz).toFloat()).coerceIn(0f, 1f)

    val endFraction: Float
        get() = ((blockEndMhz - bandMinMhz).toFloat() / (bandMaxMhz - bandMinMhz).toFloat()).coerceIn(startFraction, 1f)

    val primaryFraction: Float
        get() = ((primaryCenterMhz - bandMinMhz).toFloat() / (bandMaxMhz - bandMinMhz).toFloat()).coerceIn(0f, 1f)
}

sealed interface BandwidthAdjustment {
    val fromMhz: Int
    val toMhz: Int

    @Immutable
    data class ClampedByBand(
        val band: RadioConfig.Band,
        override val fromMhz: Int,
        override val toMhz: Int,
    ) : BandwidthAdjustment

    @Immutable
    data class ClampedByChannel(
        val channel: Int,
        override val fromMhz: Int,
        override val toMhz: Int,
    ) : BandwidthAdjustment

    @Immutable
    data class ClampedByGeneration(
        val generation: WifiGeneration,
        override val fromMhz: Int,
        override val toMhz: Int,
    ) : BandwidthAdjustment

    @Immutable
    data class ClampedByMultiBand(
        val mode: MultiBandMode,
        override val fromMhz: Int,
        override val toMhz: Int,
    ) : BandwidthAdjustment
}

enum class SecurityAdjustmentReason {
    SIX_GHZ_REQUIRES_WPA3,
    WIFI_7_REQUIRES_WPA3_OR_MIXED,
}

@Immutable
data class SecurityAdjustment(
    val band: RadioConfig.Band,
    val fromSecurity: RadioConfig.Security,
    val toSecurity: RadioConfig.Security,
    val reason: SecurityAdjustmentReason = SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3,
)

@Immutable
data class BandFallbackAdjustment(
    val generation: WifiGeneration,
    val fromBand: RadioConfig.Band,
    val toBand: RadioConfig.Band,
)

/** Immutable draft state shared across Dashboard, Profiles, and Settings (Unidirectional Data Flow). */
@Immutable
data class RadioDraftState(
    val wifiGeneration: WifiGeneration = WifiGeneration.WIFI_7,
    val band: RadioConfig.Band = RadioConfig.Band.BAND_5G,
    val primaryChannel: Int = RadioDraftPolicy.AUTO_CHANNEL,
    val bandwidthMhz: Int = 160,
    val security: RadioConfig.Security = RadioConfig.Security.WPA3_SAE,
    val ssidBroadcast: Boolean = true,
    val multiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    val adjustmentNotice: BandwidthAdjustment? = null,
    val securityNotice: SecurityAdjustment? = null,
    val bandFallbackNotice: BandFallbackAdjustment? = null,
) {
    val allowedBands: List<RadioConfig.Band>
        get() = RadioDraftPolicy.allowedBands(wifiGeneration)

    val allowedBandwidths: List<Int>
        get() = RadioDraftPolicy.allowedBandwidths(wifiGeneration, band, primaryChannel, multiBandMode)

    val selectedBandwidthIndex: Int
        get() = allowedBandwidths.indexOf(bandwidthMhz).coerceAtLeast(0)

    val primaryLinkRateMbps: Int
        get() = RadioDraftPolicy.phyRateMbps(wifiGeneration, band, bandwidthMhz)

    val companionLinkRateMbps: Int
        get() = multiBandMode.companionBand?.let {
            RadioDraftPolicy.phyRateMbps(wifiGeneration, it, multiBandMode.companionBandwidthMhz)
        } ?: 0

    val maxNegotiatedRateMbps: Int
        get() = RadioDraftPolicy.totalPhyRateMbps(wifiGeneration, multiBandMode, band, bandwidthMhz)

    val requiresRoot: Boolean
        get() = multiBandMode.requiresRoot ||
            band == RadioConfig.Band.BAND_6G ||
            wifiGeneration == WifiGeneration.WIFI_6E

    val usesSixGhz: Boolean
        get() = band == RadioConfig.Band.BAND_6G || multiBandMode.requiresSixGhz

    val protocolStandard: String
        get() = RadioDraftPolicy.protocolStandard(wifiGeneration, band)

    val displayChannel: Int
        get() = RadioDraftPolicy.sampleDisplayChannel(band, primaryChannel)

    fun isSecurityAllowed(mode: RadioConfig.Security): Boolean =
        RadioDraftPolicy.isSecurityAllowed(wifiGeneration, band, mode)

    fun selectWifiGeneration(newGeneration: WifiGeneration): RadioDraftState {
        if (newGeneration == wifiGeneration) return this
        val validModes = RadioDraftPolicy.allowedMultiBandModes(newGeneration, canUse6Ghz = true)
        val resolvedMode = when {
            multiBandMode in validModes -> multiBandMode
            MultiBandMode.DUAL_24G_5G in validModes -> MultiBandMode.DUAL_24G_5G
            else -> MultiBandMode.SINGLE
        }
        val validBands = RadioDraftPolicy.allowedBands(newGeneration)
        val desiredBand = resolvedMode.primaryBand ?: band
        val resolvedBand = if (desiredBand in validBands) desiredBand else RadioConfig.Band.BAND_5G
        val bandChanged = resolvedBand != band
        val resolvedChannel = if (bandChanged) RadioDraftPolicy.AUTO_CHANNEL else primaryChannel
        val allowed = RadioDraftPolicy.allowedBandwidths(newGeneration, resolvedBand, resolvedChannel, resolvedMode)
        val clamped = clampBandwidth(bandwidthMhz, allowed)
        val widthNotice = if (clamped != bandwidthMhz) {
            BandwidthAdjustment.ClampedByGeneration(newGeneration, bandwidthMhz, clamped)
        } else null
        val fallbackNotice = if (bandChanged) {
            BandFallbackAdjustment(newGeneration, band, resolvedBand)
        } else null
        val resolvedSecurity = RadioDraftPolicy.coerceSecurity(newGeneration, resolvedBand, security)
        val secNotice = if (resolvedSecurity != security) {
            val reason = if (resolvedBand == RadioConfig.Band.BAND_6G) {
                SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3
            } else {
                SecurityAdjustmentReason.WIFI_7_REQUIRES_WPA3_OR_MIXED
            }
            SecurityAdjustment(resolvedBand, security, resolvedSecurity, reason)
        } else null
        return RadioDraftState(
            wifiGeneration = newGeneration,
            band = resolvedBand,
            primaryChannel = resolvedChannel,
            bandwidthMhz = clamped,
            security = resolvedSecurity,
            ssidBroadcast = ssidBroadcast,
            multiBandMode = resolvedMode,
            adjustmentNotice = widthNotice,
            securityNotice = secNotice,
            bandFallbackNotice = fallbackNotice,
        )
    }

    fun selectMultiBandMode(
        newMode: MultiBandMode,
        canUse6Ghz: Boolean = true,
        featureEnabled: Boolean = RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED,
    ): RadioDraftState {
        if (newMode !in RadioDraftPolicy.allowedMultiBandModes(wifiGeneration, canUse6Ghz, featureEnabled) ||
            newMode == multiBandMode
        ) return this
        val targetBand = newMode.primaryBand ?: band
        val bandChanged = targetBand != band
        val resolvedChannel = if (bandChanged) RadioDraftPolicy.AUTO_CHANNEL else primaryChannel
        val allowed = RadioDraftPolicy.allowedBandwidths(wifiGeneration, targetBand, resolvedChannel, newMode)
        val desiredWidth = when {
            !newMode.isDualBand -> bandwidthMhz
            newMode == MultiBandMode.DUAL_24G_5G && bandChanged ->
                if (bandwidthMhz > allowed.last()) bandwidthMhz else maxOf(bandwidthMhz, 80)
            bandChanged && bandwidthMhz < allowed.last() -> allowed.last()
            else -> bandwidthMhz
        }
        val clamped = clampBandwidth(desiredWidth, allowed)
        val widthNotice = if (clamped < bandwidthMhz) {
            if (newMode == MultiBandMode.DUAL_5G_6G && targetBand == RadioConfig.Band.BAND_6G) {
                BandwidthAdjustment.ClampedByMultiBand(newMode, bandwidthMhz, clamped)
            } else {
                BandwidthAdjustment.ClampedByBand(targetBand, bandwidthMhz, clamped)
            }
        } else null
        val resolvedSecurity = RadioDraftPolicy.coerceSecurity(wifiGeneration, targetBand, security)
        val secNotice = if (resolvedSecurity != security) {
            SecurityAdjustment(
                band = targetBand,
                fromSecurity = security,
                toSecurity = resolvedSecurity,
                reason = SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3,
            )
        } else null
        return RadioDraftState(
            wifiGeneration = wifiGeneration,
            band = targetBand,
            primaryChannel = resolvedChannel,
            bandwidthMhz = clamped,
            security = resolvedSecurity,
            ssidBroadcast = ssidBroadcast,
            multiBandMode = newMode,
            adjustmentNotice = widthNotice,
            securityNotice = secNotice,
            bandFallbackNotice = null,
        )
    }

    fun selectBand(newBand: RadioConfig.Band): RadioDraftState {
        if (multiBandMode.isDualBand) return this
        if (newBand !in allowedBands || newBand == band) return this
        val allowed = RadioDraftPolicy.allowedBandwidths(wifiGeneration, newBand, RadioDraftPolicy.AUTO_CHANNEL)
        val clamped = clampBandwidth(bandwidthMhz, allowed)
        val widthNotice = if (clamped != bandwidthMhz) {
            BandwidthAdjustment.ClampedByBand(newBand, bandwidthMhz, clamped)
        } else null
        val resolvedSecurity = RadioDraftPolicy.coerceSecurity(wifiGeneration, newBand, security)
        val secNotice = if (resolvedSecurity != security) {
            SecurityAdjustment(
                band = newBand,
                fromSecurity = security,
                toSecurity = resolvedSecurity,
                reason = SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3,
            )
        } else null
        return RadioDraftState(
            wifiGeneration = wifiGeneration,
            band = newBand,
            primaryChannel = RadioDraftPolicy.AUTO_CHANNEL,
            bandwidthMhz = clamped,
            security = resolvedSecurity,
            ssidBroadcast = ssidBroadcast,
            multiBandMode = MultiBandMode.SINGLE,
            adjustmentNotice = widthNotice,
            securityNotice = secNotice,
            bandFallbackNotice = null,
        )
    }

    fun selectChannel(newChannel: Int): RadioDraftState {
        if (newChannel == primaryChannel) return this
        val allowed = RadioDraftPolicy.allowedBandwidths(wifiGeneration, band, newChannel, multiBandMode)
        val clamped = clampBandwidth(bandwidthMhz, allowed)
        val notice = if (clamped != bandwidthMhz) {
            BandwidthAdjustment.ClampedByChannel(newChannel, bandwidthMhz, clamped)
        } else null
        return copy(
            primaryChannel = newChannel,
            bandwidthMhz = clamped,
            adjustmentNotice = notice,
            bandFallbackNotice = null,
        )
    }

    fun selectBandwidth(newWidthMhz: Int): RadioDraftState {
        val allowed = allowedBandwidths
        val resolved = if (newWidthMhz in allowed) newWidthMhz else clampBandwidth(newWidthMhz, allowed)
        return copy(
            bandwidthMhz = resolved,
            adjustmentNotice = null,
            bandFallbackNotice = null,
        )
    }

    fun selectSecurity(newSecurity: RadioConfig.Security): RadioDraftState {
        if (!isSecurityAllowed(newSecurity) || newSecurity == security) return this
        return copy(security = newSecurity, securityNotice = null)
    }

    fun selectSsidBroadcast(broadcast: Boolean): RadioDraftState =
        if (broadcast == ssidBroadcast) this else copy(ssidBroadcast = broadcast)

    /** Compares only persisted radio configuration fields, ignoring transient UI adjustment notices. */
    fun hasSameConfigAs(other: RadioDraftState): Boolean =
        wifiGeneration == other.wifiGeneration &&
            band == other.band &&
            primaryChannel == other.primaryChannel &&
            bandwidthMhz == other.bandwidthMhz &&
            security == other.security &&
            ssidBroadcast == other.ssidBroadcast &&
            multiBandMode == other.multiBandMode

    /** Clears transient validation/clamp notices once a draft is saved or restored. */
    fun clearNotices(): RadioDraftState =
        if (adjustmentNotice == null && securityNotice == null && bandFallbackNotice == null) {
            this
        } else {
            copy(adjustmentNotice = null, securityNotice = null, bandFallbackNotice = null)
        }

    /** Falls back from disabled Multi-Radio or Root-only modes (6 GHz, Wi-Fi 6E) when unavailable. */
    fun fallbackFromSixGhzIfNeeded(canUse6Ghz: Boolean): RadioDraftState {
        var current = this
        if ((!RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED || !canUse6Ghz) &&
            current.multiBandMode != MultiBandMode.SINGLE
        ) {
            current = current.copy(multiBandMode = MultiBandMode.SINGLE)
        }
        if (canUse6Ghz) return current
        if (current.wifiGeneration == WifiGeneration.WIFI_6E) {
            current = current.selectWifiGeneration(WifiGeneration.WIFI_6)
        }
        if (current.band == RadioConfig.Band.BAND_6G) {
            current = current.selectBand(RadioConfig.Band.BAND_5G)
        }
        return current
    }

    /** Builds the apply shell invocation (single-band wifi7core; multi-radio disabled behind feature gate). */
    fun buildApplyCommand(languageCode: String): String {
        check(security.allowedOn(band)) { "Security mode is not allowed on the selected band" }
        val lang = if (languageCode == "zh") "zh" else "en"
        if (multiBandMode.isDualBand) {
            check(RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED) {
                "Multi-radio concurrent hotspot feature is currently disabled"
            }
            return com.btmy.wifi7hotspot.MultiBandHotspotHelper.buildStartCommand(this, lang)
        }
        val wifi6Enabled = wifiGeneration != WifiGeneration.WIFI_5
        val wifi7Enabled = wifiGeneration == WifiGeneration.WIFI_7
        val hiddenSsid = !ssidBroadcast
        return "/data/local/tmp/wifi7core apply --band ${band.key} --width $bandwidthMhz " +
            "--channel $primaryChannel --sec ${security.key} --ax $wifi6Enabled --be $wifi7Enabled " +
            "--lang $lang --hidden-ssid $hiddenSsid"
    }

    /** Builds the radio restart command when saving configuration changes.
     * Crossing between standalone 6 GHz / dual-band (`swlan0`/`swlan1`) and Android framework SoftAP
     * explicitly stops the previous engine before applying the new radio profile.
     */
    fun buildRestartRadioCommand(
        languageCode: String,
        currentlyRunning: Boolean,
        currentBand: RadioConfig.Band?,
        stopCommand: String,
        currentMultiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    ): String {
        val applyCmd = buildApplyCommand(languageCode)
        val switchesEngine = currentlyRunning && (
            currentMultiBandMode != multiBandMode ||
                multiBandMode.isDualBand ||
                currentMultiBandMode.isDualBand ||
                ((currentBand == RadioConfig.Band.BAND_6G) != (band == RadioConfig.Band.BAND_6G))
            )
        return if (switchesEngine) "$stopCommand && $applyCmd" else applyCmd
    }

    /** Turns off phone Wi-Fi (STA), waits briefly for STA teardown so driver concurrency releases
     * 160 MHz / 6 GHz, then applies the radio profile. Invoked only on explicit user action.
     */
    fun buildDisableWifiAndRetryCommand(
        languageCode: String,
        currentlyRunning: Boolean,
        currentBand: RadioConfig.Band?,
        stopCommand: String,
        currentMultiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    ): String {
        val restartCmd = buildRestartRadioCommand(
            languageCode = languageCode,
            currentlyRunning = currentlyRunning,
            currentBand = currentBand,
            stopCommand = stopCommand,
            currentMultiBandMode = currentMultiBandMode,
        )
        return "(cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || svc wifi disable >/dev/null 2>&1 || true); " +
            "i=0; while [ \$i -lt 16 ]; do " +
            "(cmd wifi status 2>/dev/null | grep -q 'Wifi is connected' || iw dev wlan0 link 2>/dev/null | grep -q 'Connected to') || break; " +
            "sleep 0.25; i=\$((i+1)); done; sleep 0.5; $restartCmd"
    }

    private fun clampBandwidth(requested: Int, allowed: List<Int>): Int =
        allowed.lastOrNull { it <= requested } ?: allowed.first()

    companion object {
        val Saver: Saver<RadioDraftState, Any> = listSaver(
            save = {
                listOf(
                    it.band.key,
                    it.primaryChannel,
                    it.bandwidthMhz,
                    it.security.key,
                    it.wifiGeneration.key,
                    it.ssidBroadcast,
                    it.multiBandMode.key,
                )
            },
            restore = { saved ->
                val genKey = saved.getOrNull(4) as? String
                val generation = WifiGeneration.entries.firstOrNull { it.key == genKey }
                    ?: WifiGeneration.WIFI_7
                val rawMode = MultiBandMode.fromKey(saved.getOrNull(6) as? String)
                val mode = if (rawMode in RadioDraftPolicy.allowedMultiBandModes(generation, canUse6Ghz = true)) {
                    rawMode
                } else {
                    MultiBandMode.SINGLE
                }
                val bandKey = saved.getOrNull(0) as? String
                val requestedBand = mode.primaryBand
                    ?: RadioConfig.Band.entries.firstOrNull { it.key == bandKey }
                    ?: RadioConfig.Band.BAND_5G
                val band = if (requestedBand in RadioDraftPolicy.allowedBands(generation)) {
                    requestedBand
                } else {
                    RadioConfig.Band.BAND_5G
                }
                val channel = (saved.getOrNull(1) as? Int)?.takeIf {
                    it in RadioDraftPolicy.primaryChannels(band)
                } ?: RadioDraftPolicy.AUTO_CHANNEL
                val allowed = RadioDraftPolicy.allowedBandwidths(generation, band, channel, mode)
                val requestedWidth = (saved.getOrNull(2) as? Int) ?: allowed.last()
                val width = allowed.lastOrNull { it <= requestedWidth } ?: allowed.first()
                val savedSec = RadioConfig.Security.fromKey(saved.getOrNull(3) as? String)
                val sec = RadioDraftPolicy.coerceSecurity(generation, band, savedSec)
                val broadcast = (saved.getOrNull(5) as? Boolean) ?: true
                RadioDraftState(
                    wifiGeneration = generation,
                    band = band,
                    primaryChannel = channel,
                    bandwidthMhz = width,
                    security = sec,
                    ssidBroadcast = broadcast,
                    multiBandMode = mode,
                )
            },
        )
    }
}
