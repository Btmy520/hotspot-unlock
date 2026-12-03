package com.btmy.wifi7hotspot.ui.screens.profiles

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.btmy.wifi7hotspot.RadioConfig

/**
 * Supported Wi-Fi protocol generations for radio capability validation and theoretical PHY estimation.
 * PHY rates align with `rust/wifi7core/src/domain/bandwidth.rs` (2x2 MIMO).
 * 中文：支持的 Wi-Fi 协议代际枚举，用于射频配置校验与理论 2x2 MIMO 协商速率估算（与 `wifi7core` 对齐）。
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

/**
 * Multi-band concurrent hotspot operating schemes (single-band or Root-only dual-band links).
 * 中文：单频或 Root 双频并发热点运行模式枚举，定义主/副链路频段及默认副链路参数。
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
        /** Resolves a persisted key to [MultiBandMode], defaulting to [SINGLE]. 中文：将持久化键值解析为多频模式，未知时回退至单频。 */
        fun fromKey(key: String?): MultiBandMode =
            entries.firstOrNull { it.key == key } ?: SINGLE
    }
}

/**
 * Pure JVM RF draft validation and policy rules reusing [RadioConfig]'s IEEE 802.11 channel tables.
 * Free of Android UI dependencies so all regulatory, bandwidth, and concurrency rules stay unit-testable.
 * 中文：纯 JVM 射频草稿校验与策略规则集，复用 [RadioConfig] 信道表，覆盖频宽裁剪、加密门禁与并发判定。
 */
object RadioDraftPolicy {
    /**
     * Master fail-closed feature gate: multi-radio / dual-band concurrent AP is currently disabled (`[S5]`).
     * 中文：多射频/双频并发主功能门禁开关，默认关闭并执行失败闭合拦截（`[S5]`）。
     */
    const val MULTI_RADIO_FEATURE_ENABLED: Boolean = false

    /**
     * Returns generations allowed under current privilege (hides 6 GHz-only Wi-Fi 6E without Root).
     * 中文：按当前权限返回可选 Wi-Fi 代际列表，无 Root 时隐藏仅支持 6 GHz 的 Wi-Fi 6E。
     */
    fun allowedGenerations(canUse6Ghz: Boolean = true): List<WifiGeneration> =
        WifiGeneration.entries.filter { canUse6Ghz || it != WifiGeneration.WIFI_6E }

    /**
     * Returns bands permitted for [generation] and Root availability ([canUse6Ghz]).
     * 中文：结合目标代际与 6 GHz Root 权限门禁返回允许选择的频段列表。
     */
    fun allowedBands(generation: WifiGeneration, canUse6Ghz: Boolean = true): List<RadioConfig.Band> =
        if (generation.supports6Ghz && canUse6Ghz) {
            listOf(RadioConfig.Band.BAND_24G, RadioConfig.Band.BAND_5G, RadioConfig.Band.BAND_6G)
        } else {
            listOf(RadioConfig.Band.BAND_24G, RadioConfig.Band.BAND_5G)
        }

    /**
     * Returns multi-band schemes allowed for [generation] and Root privilege; always `[SINGLE]` while gated off.
     * 中文：返回当前代际与权限下允许的多频并发模式；功能门禁关闭或无 Root 时仅返回单频。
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

    /**
     * Candidate primary channels for [band], prefixed with [AUTO_CHANNEL] (0 = Auto ACS).
     * 中文：返回指定频段的候选主信道列表，首项固定为 `0`（自动信道选择 ACS）。
     */
    fun primaryChannels(band: RadioConfig.Band): List<Int> =
        listOf(AUTO_CHANNEL) + RadioConfig.getDefaultChannels(band, MIN_BANDWIDTH_MHZ)

    /**
     * Allowed channel widths (MHz) for ([band], [primaryChannel]) assuming Wi-Fi 7 capability.
     * 中文：返回指定频段与主信道在 Wi-Fi 7 能力下允许的信道频宽（MHz）列表。
     */
    fun allowedBandwidths(band: RadioConfig.Band, primaryChannel: Int): List<Int> =
        allowedBandwidths(WifiGeneration.WIFI_7, band, primaryChannel)

    /**
     * Allowed channel widths (MHz) for ([generation], [band], [primaryChannel], [multiBandMode]):
     * 2.4 GHz `20..40`; 5 GHz `20..160` (per-channel block caps); 6 GHz `20..320` (Wi-Fi 6E / HBS cap at 160).
     * 中文：计算指定代际、频段、主信道与多频组合下合规的频宽档位列表（含 5G/6G 信道边界与 HBS 上限约束）。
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

    /**
     * Theoretical 2x2 MIMO negotiated PHY rate (Mbps), aligned with `rust/wifi7core` `Bandwidth::phy_rate_mbps`.
     * 中文：估算理论 2x2 MIMO 单链路物理层协商速率（Mbps），与 Rust 核心表保持一致。
     */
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

    /**
     * Combined 2x2 MIMO theoretical negotiated PHY rate across active links (single or dual-band).
     * 中文：计算单频或双频并发模式下所有活跃链路的理论 2x2 MIMO 协商总速率（Mbps）。
     */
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

    /**
     * Returns the IEEE 802.11 protocol standard label for [generation] on [band].
     * 中文：返回指定代际与频段对应的 IEEE 802.11 协议标准标签。
     */
    fun protocolStandard(generation: WifiGeneration, band: RadioConfig.Band): String = when (generation) {
        WifiGeneration.WIFI_7 -> "802.11be"
        WifiGeneration.WIFI_6E -> if (band == RadioConfig.Band.BAND_6G) "802.11ax (6E)" else "802.11ax"
        WifiGeneration.WIFI_6 -> "802.11ax"
        WifiGeneration.WIFI_5 -> if (band == RadioConfig.Band.BAND_24G) "802.11n" else "802.11ac"
    }

    /**
     * Returns a representative preview channel when [primaryChannel] is [AUTO_CHANNEL] (0).
     * 中文：当主信道为自动（0）时，返回该频段用于 UI 预览的代表信道编号。
     */
    fun sampleDisplayChannel(band: RadioConfig.Band, primaryChannel: Int): Int =
        if (primaryChannel != AUTO_CHANNEL) primaryChannel
        else when (band) {
            RadioConfig.Band.BAND_24G -> 6
            RadioConfig.Band.BAND_5G -> 36
            RadioConfig.Band.BAND_6G -> 5
        }

    /**
     * Computes the exact IEEE 802.11 bonded frequency block for ([band], [channel], [bandwidthMhz]).
     * 中文：计算指定频段、主信道与频宽对应的 IEEE 802.11 绑定频谱区间与中心频点。
     */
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

    /** Sentinel channel value representing Automatic Channel Selection (ACS). 中文：表示自动信道选择（ACS）的哨兵值 0。 */
    const val AUTO_CHANNEL: Int = 0
    /** Minimum legal IEEE 802.11 channel bandwidth in MHz. 中文：最小标准信道频宽（20 MHz）。 */
    const val MIN_BANDWIDTH_MHZ: Int = 20
    /** Maximum channel bandwidth in MHz prior to Wi-Fi 7 (802.11be). 中文：Wi-Fi 7 之前代际的最大信道频宽（160 MHz）。 */
    const val MAX_PRE_WIFI7_BANDWIDTH_MHZ: Int = 160
    /** High-band simultaneous (5G+6G) primary bandwidth cap in MHz. 中文：5G+6G 高频段并发时主链路频宽上限（160 MHz）。 */
    const val MAX_HBS_BANDWIDTH_MHZ: Int = 160

    /**
     * Returns whether tapping Start should pause for the 6 GHz regulatory confirmation dialog.
     * Never blocks stopping an active hotspot, non-6 GHz bands, or missing Root gates.
     * 中文：判断点击启动前是否应弹出 6 GHz 射频合规确认框，绝不阻断停止操作或非 6 GHz 频段。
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

    /**
     * Resolves visibility and button semantics for the pending radio configuration action bar
     * according to the "restart on save" preference and verified STA+AP concurrency state.
     * 中文：根据保存重启策略、草稿差异及实测 STA+AP 并发受限状态，计算底部配置操作条的显隐与按钮语义。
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

    /**
     * Returns whether an active phone Wi-Fi (STA) connection is verified to be limiting or blocking
     * the requested profile (5 GHz 160 MHz clamped, 6 GHz AP blocked, or same-band SCC channel lock).
     * 中文：判断当前已连接的手机 Wi-Fi（STA）是否确实导致 5G 160MHz 降频宽、6G 启动受阻或同频 SCC 锁信道。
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

    /**
     * Returns whether [mode] is allowed under ([generation], [band]): 6 GHz mandates pure WPA3-SAE (`[S5]`),
     * and Android `SoftApManager` strips 802.11be on pure WPA2-PSK so Wi-Fi 7 requires WPA3 or Mixed.
     * 中文：校验加密模式在目标代际与频段下是否合规：6 GHz 强制纯 WPA3-SAE（`[S5]`），Wi-Fi 7 禁止纯 WPA2-PSK。
     */
    fun isSecurityAllowed(
        generation: WifiGeneration,
        band: RadioConfig.Band,
        mode: RadioConfig.Security,
    ): Boolean = mode.allowedOn(band) &&
        (generation != WifiGeneration.WIFI_7 || mode != RadioConfig.Security.WPA2_PSK)

    /**
     * Coerces [requested] into a compliant security mode when restoring drafts or switching generation/band.
     * 中文：在读取草稿或切换代际/频段时将不兼容加密模式自动收敛至合法安全选项。
     */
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

    /**
     * Returns whether tapping the primary action FAB during startup should cancel the in-flight launch.
     * 中文：判断热点处于启动中且未在取消态时，点击主操作按钮是否应触发中止启动。
     */
    fun canCancelStartup(isStarting: Boolean, isCancelling: Boolean): Boolean =
        isStarting && !isCancelling

    /**
     * Keeps the Dashboard action FAB enabled during startup so users can abort an in-flight apply anytime.
     * 中文：在热点启动过程中保持主操作 FAB 可点击，便于用户随时中断阻塞的启动流程。
     */
    fun isActionFabEnabled(isBusy: Boolean, isStarting: Boolean, isCancelling: Boolean): Boolean =
        !isBusy || canCancelStartup(isStarting = isStarting, isCancelling = isCancelling)
}

/**
 * Primary action semantics displayed on the floating pending-configuration bar.
 * 中文：底部待生效射频配置浮条的主按钮行为语义枚举。
 */
enum class ConfigBarPrimaryAction {
    SAVE_ONLY,
    SAVE_AND_START,
    SAVE_AND_RESTART,
    RESTART_ONLY,
    DISABLE_WIFI_AND_RETRY,
}

/**
 * Computed visibility and button layout policy for the pending-configuration action bar.
 * 中文：底部配置操作浮条的显隐状态、主按钮行为及辅助按钮展示策略。
 */
@Immutable
data class ConfigBarPolicy(
    val visible: Boolean,
    val primaryAction: ConfigBarPrimaryAction,
    val showSaveOnlyTonal: Boolean,
)

/**
 * Normalized IEEE 802.11 channel occupancy geometry for rendering on the active band's spectrum ruler.
 * 中文：用于在控制台频谱标尺上绘制信道占用区间的归一化 IEEE 802.11 频段几何参数。
 */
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

/**
 * Transient notice describing why the user's selected bandwidth was automatically clamped.
 * 中文：记录频宽被自动向下裁剪原因的瞬态提示密封接口（受频段、信道、代际或双频约束）。
 */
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

/** Reason why a draft's security mode was automatically upgraded or coerced. 中文：草稿加密模式被自动调整的原因枚举。 */
enum class SecurityAdjustmentReason {
    SIX_GHZ_REQUIRES_WPA3,
    WIFI_7_REQUIRES_WPA3_OR_MIXED,
}

/** Transient notice recording an automatic security-mode coercion on draft edit. 中文：记录草稿加密模式自动合规升级的瞬态提示。 */
@Immutable
data class SecurityAdjustment(
    val band: RadioConfig.Band,
    val fromSecurity: RadioConfig.Security,
    val toSecurity: RadioConfig.Security,
    val reason: SecurityAdjustmentReason = SecurityAdjustmentReason.SIX_GHZ_REQUIRES_WPA3,
)

/** Transient notice recording a band fallback triggered by switching Wi-Fi generation. 中文：切换代际触发频段自动回退时的瞬态提示。 */
@Immutable
data class BandFallbackAdjustment(
    val generation: WifiGeneration,
    val fromBand: RadioConfig.Band,
    val toBand: RadioConfig.Band,
)

/**
 * Immutable user radio configuration draft shared across Dashboard, Profiles, and Settings (UDF).
 * Represents desired intent only and is kept strictly separate from live observed `RuntimeHotspotStatus`.
 * 中文：跨控制台、配置与设置页共享的不可变射频配置草稿（单向数据流），仅代表用户意图，不与实测运行态混用。
 */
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

    /** Returns whether [mode] is legal under this draft's generation and band. 中文：判断指定加密模式在当前草稿下是否合规。 */
    fun isSecurityAllowed(mode: RadioConfig.Security): Boolean =
        RadioDraftPolicy.isSecurityAllowed(wifiGeneration, band, mode)

    /**
     * Returns a normalized draft after switching to [newGeneration], clamping band, width, and security.
     * 中文：切换目标 Wi-Fi 代际并自动联动裁剪不兼容的频段、频宽与加密方式，生成对应瞬态提示。
     */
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

    /**
     * Switches to [newMode] when permitted by generation, privilege, and feature gate, normalizing band/width.
     * 中文：在代际、权限与门禁允许时切换多频并发模式，并自动归一化主频段、频宽与加密配置。
     */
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

    /**
     * Switches single-band operating frequency to [newBand], resetting channel to Auto and clamping width/security.
     * 中文：切换单频工作频段，将主信道重置为自动并按新频段规则裁剪频宽与加密模式。
     */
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

    /**
     * Selects primary channel [newChannel] and clamps [bandwidthMhz] if the channel's RF block is narrower.
     * 中文：更新主信道编号；若新信道支持的最大频宽更窄，则自动向下裁剪频宽并记录提示。
     */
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

    /** Updates target bandwidth to [newWidthMhz] (clamped into [allowedBandwidths]). 中文：更新目标频宽并确保落在允许档位内。 */
    fun selectBandwidth(newWidthMhz: Int): RadioDraftState {
        val allowed = allowedBandwidths
        val resolved = if (newWidthMhz in allowed) newWidthMhz else clampBandwidth(newWidthMhz, allowed)
        return copy(
            bandwidthMhz = resolved,
            adjustmentNotice = null,
            bandFallbackNotice = null,
        )
    }

    /** Updates security mode to [newSecurity] if allowed on this band/generation. 中文：在合规前提下切换热点加密模式。 */
    fun selectSecurity(newSecurity: RadioConfig.Security): RadioDraftState {
        if (!isSecurityAllowed(newSecurity) || newSecurity == security) return this
        return copy(security = newSecurity, securityNotice = null)
    }

    /** Toggles whether the hotspot broadcasts its SSID (`false` = hidden SSID). 中文：切换热点 SSID 广播开关（关闭即隐藏热点）。 */
    fun selectSsidBroadcast(broadcast: Boolean): RadioDraftState =
        if (broadcast == ssidBroadcast) this else copy(ssidBroadcast = broadcast)

    /**
     * Compares only persisted radio configuration fields, ignoring transient UI adjustment notices.
     * 中文：仅比较可持久化的射频配置字段是否一致，忽略界面瞬态裁剪提示。
     */
    fun hasSameConfigAs(other: RadioDraftState): Boolean =
        wifiGeneration == other.wifiGeneration &&
            band == other.band &&
            primaryChannel == other.primaryChannel &&
            bandwidthMhz == other.bandwidthMhz &&
            security == other.security &&
            ssidBroadcast == other.ssidBroadcast &&
            multiBandMode == other.multiBandMode

    /**
     * Clears transient validation and clamp notices once a draft is saved or restored.
     * 中文：在保存或重置草稿后清空瞬态频宽、加密与频段回退提示。
     */
    fun clearNotices(): RadioDraftState =
        if (adjustmentNotice == null && securityNotice == null && bandFallbackNotice == null) {
            this
        } else {
            copy(adjustmentNotice = null, securityNotice = null, bandFallbackNotice = null)
        }

    /**
     * Normalizes away gated multi-radio or Root-only modes (6 GHz, Wi-Fi 6E) when [canUse6Ghz] is false.
     * 中文：当多射频门禁关闭或失去 Root 权限时，将草稿自动回落至 5 GHz 单频合规配置。
     */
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

    /**
     * Builds the `wifi7core apply` shell command (single-band; multi-radio fail-closed behind gate).
     * 中文：构建对应的 `wifi7core apply` 执行命令（单频走核心 CLI，多射频受功能门禁硬阻断）。
     */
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

    /**
     * Builds the radio restart command when applying edits; stops the active engine first whenever
     * switching between standalone 6 GHz / dual-band (`swlan0`/`swlan1`) and Android framework SoftAP.
     * 中文：构建配置变更后的重启命令；跨独立 6 GHz/双频与系统框架 SoftAP 引擎时先执行停止再应用。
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

    /**
     * Turns off phone Wi-Fi (STA), waits briefly for driver concurrency to release 160 MHz / 6 GHz,
     * applies the profile, and automatically re-enables phone Wi-Fi once 5 GHz 160 MHz succeeds;
     * invoked only after explicit user confirmation.
     * 中文：仅在用户显式点击确认后关闭手机 Wi-Fi（STA）并短暂等待驱动释放并发约束，随后重试启动热点；
     * 若 5 GHz 160 MHz 热点确认开启成功，自动重新打开手机 Wi-Fi 免去手动恢复。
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
        val reenableWifiSuffix = if (band == RadioConfig.Band.BAND_5G && bandwidthMhz >= 160) {
            " && (cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 || svc wifi enable >/dev/null 2>&1 || true)"
        } else {
            ""
        }
        return "(cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || svc wifi disable >/dev/null 2>&1 || true); " +
            "i=0; while [ \$i -lt 16 ]; do " +
            "(cmd wifi status 2>/dev/null | grep -q 'Wifi is connected' || iw dev wlan0 link 2>/dev/null | grep -q 'Connected to') || break; " +
            "sleep 0.25; i=\$((i+1)); done; sleep 0.5; $restartCmd$reenableWifiSuffix"
    }

    private fun clampBandwidth(requested: Int, allowed: List<Int>): Int =
        allowed.lastOrNull { it <= requested } ?: allowed.first()

    companion object {
        /**
         * Compose `rememberSaveable` [Saver] preserving draft state across configuration changes
         * and re-validating restored values through [RadioDraftPolicy].
         * 中文：Compose `rememberSaveable` 序列化器，跨配置变更保留草稿并在恢复时经 [RadioDraftPolicy] 归一化。
         */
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
