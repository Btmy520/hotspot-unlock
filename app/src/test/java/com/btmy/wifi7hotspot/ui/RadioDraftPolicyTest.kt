package com.btmy.wifi7hotspot.ui

import com.btmy.wifi7hotspot.RadioConfig.Band
import com.btmy.wifi7hotspot.RadioConfig.Security
import com.btmy.wifi7hotspot.ui.screens.home.DeviceHeader
import com.btmy.wifi7hotspot.ui.screens.home.DeviceRadioInfo
import com.btmy.wifi7hotspot.ui.screens.home.HeaderTapTracker
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.screens.home.recordHeaderTap
import com.btmy.wifi7hotspot.ui.screens.home.resolveDeviceHeader
import com.btmy.wifi7hotspot.ui.screens.home.resolveDeviceRadioInfo
import com.btmy.wifi7hotspot.ui.screens.profiles.BandFallbackAdjustment
import com.btmy.wifi7hotspot.ui.screens.profiles.BandwidthAdjustment
import com.btmy.wifi7hotspot.ui.screens.profiles.ConfigBarPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.ConfigBarPrimaryAction
import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.SecurityAdjustment
import com.btmy.wifi7hotspot.ui.screens.profiles.SecurityAdjustmentReason
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioDraftPolicyTest {
    @Test fun bandLimitsMatchStandardCaps() {
        assertEquals(listOf(20, 40), RadioDraftPolicy.allowedBandwidths(Band.BAND_24G, 0))
        assertEquals(listOf(20, 40, 80, 160), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 0))
        assertEquals(listOf(20, 40, 80, 160, 320), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 0))
    }

    @Test fun fiveGhzChannelDeterminesBandwidthCap() {
        // Channel 64 sits inside the UNII-1/2A 160 MHz block (36..64).
        assertEquals(listOf(20, 40, 80, 160), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 64))
        assertEquals(listOf(20, 40, 80, 160), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 36))
        assertEquals(listOf(20, 40, 80, 160), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 100))
        // Channel 149 (UNII-3) and 132..144 top out at 80 MHz.
        assertEquals(listOf(20, 40, 80), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 149))
        assertEquals(listOf(20, 40, 80), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 161))
        assertEquals(listOf(20, 40, 80), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 132))
        // Channel 165 is standalone 20 MHz only.
        assertEquals(listOf(20), RadioDraftPolicy.allowedBandwidths(Band.BAND_5G, 165))
    }

    @Test fun sixGhzChannelDeterminesBandwidthCap() {
        assertEquals(listOf(20, 40, 80, 160, 320), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 1))
        assertEquals(listOf(20, 40, 80, 160, 320), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 5))
        assertEquals(listOf(20, 40, 80, 160, 320), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 221))
        assertEquals(listOf(20, 40), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 225))
        assertEquals(listOf(20, 40), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 229))
        assertEquals(listOf(20), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 2))
        assertEquals(listOf(20), RadioDraftPolicy.allowedBandwidths(Band.BAND_6G, 233))
    }

    @Test fun twoPointFourGhzAllowsTwentyAndFortyOnAllChannels() {
        for (ch in 1..13) {
            assertEquals(listOf(20, 40), RadioDraftPolicy.allowedBandwidths(Band.BAND_24G, ch))
        }
    }

    @Test fun switchingChannel64To149To165ClampsBandwidthAndReportsReason() {
        val on64 = RadioDraftState(band = Band.BAND_5G, primaryChannel = 64, bandwidthMhz = 160)
        val on149 = on64.selectChannel(149)
        assertEquals(149, on149.primaryChannel)
        assertEquals(80, on149.bandwidthMhz)
        assertEquals(BandwidthAdjustment.ClampedByChannel(149, 160, 80), on149.adjustmentNotice)

        val on165 = on149.selectChannel(165)
        assertEquals(20, on165.bandwidthMhz)
        assertEquals(BandwidthAdjustment.ClampedByChannel(165, 80, 20), on165.adjustmentNotice)

        val backTo64 = on165.selectChannel(64)
        // Moving back to a wider channel preserves user's 20 MHz choice and clears clamp notice.
        assertEquals(20, backTo64.bandwidthMhz)
        assertNull(backTo64.adjustmentNotice)
        assertEquals(listOf(20, 40, 80, 160), backTo64.allowedBandwidths)
    }

    @Test fun switchingBandResetsChannelToAutoAndClampsOnlyWhenNeeded() {
        val on6g320 = RadioDraftState(band = Band.BAND_6G, primaryChannel = 5, bandwidthMhz = 320)
        val on5g = on6g320.selectBand(Band.BAND_5G)
        assertEquals(0, on5g.primaryChannel)
        assertEquals(160, on5g.bandwidthMhz)
        assertEquals(BandwidthAdjustment.ClampedByBand(Band.BAND_5G, 320, 160), on5g.adjustmentNotice)

        val on24g = on5g.selectBand(Band.BAND_24G)
        assertEquals(0, on24g.primaryChannel)
        assertEquals(40, on24g.bandwidthMhz)
        assertEquals(BandwidthAdjustment.ClampedByBand(Band.BAND_24G, 160, 40), on24g.adjustmentNotice)

        val backTo5g = on24g.selectBand(Band.BAND_5G)
        assertEquals(40, backTo5g.bandwidthMhz)
        assertNull(backTo5g.adjustmentNotice)

        val manual = on5g.selectBandwidth(80)
        assertEquals(80, manual.bandwidthMhz)
        assertNull(manual.adjustmentNotice)
    }

    @Test fun primaryChannelsAlwaysStartWithAutoAndContainBandExtremes() {
        val ch5 = RadioDraftPolicy.primaryChannels(Band.BAND_5G)
        assertEquals(0, ch5.first())
        assertTrue(64 in ch5 && 149 in ch5 && 165 in ch5)

        val ch6 = RadioDraftPolicy.primaryChannels(Band.BAND_6G)
        assertEquals(0, ch6.first())
        assertTrue(1 in ch6 && 2 in ch6 && 229 in ch6 && 233 in ch6)
    }

    @Test fun sixGhzEnforcesWpa3AndRejectsWpa2WithoutSilentRewrite() {
        val on5gWpa2 = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_6E,
            band = Band.BAND_5G,
            security = Security.WPA2_PSK,
        )
        assertTrue(on5gWpa2.isSecurityAllowed(Security.WPA2_PSK))
        assertTrue(on5gWpa2.isSecurityAllowed(Security.WPA2_WPA3_MIXED))

        val on6g = on5gWpa2.selectBand(Band.BAND_6G)
        assertEquals(Security.WPA3_SAE, on6g.security)
        assertEquals(
            SecurityAdjustment(Band.BAND_6G, Security.WPA2_PSK, Security.WPA3_SAE),
            on6g.securityNotice,
        )
        assertFalse(on6g.isSecurityAllowed(Security.WPA2_PSK))
        assertFalse(on6g.isSecurityAllowed(Security.WPA2_WPA3_MIXED))
        assertTrue(on6g.isSecurityAllowed(Security.WPA3_SAE))

        // Disallowed selections on 6 GHz must be rejected without mutating state.
        assertEquals(on6g, on6g.selectSecurity(Security.WPA2_PSK))
        assertEquals(on6g, on6g.selectSecurity(Security.WPA2_WPA3_MIXED))

        // Switching back to 5 GHz clears 6 GHz notice and re-allows WPA2/mixed.
        val backTo5g = on6g.selectBand(Band.BAND_5G)
        assertNull(backTo5g.securityNotice)
        val mixed = backTo5g.selectSecurity(Security.WPA2_WPA3_MIXED)
        assertEquals(Security.WPA2_WPA3_MIXED, mixed.security)

        // Switching from 5 GHz WPA3 to 6 GHz produces no adjustment notice.
        val alreadyWpa3 = RadioDraftState(band = Band.BAND_5G, security = Security.WPA3_SAE)
            .selectBand(Band.BAND_6G)
        assertEquals(Security.WPA3_SAE, alreadyWpa3.security)
        assertNull(alreadyWpa3.securityNotice)
    }

    @Test fun wifi7DisallowsPureWpa2AndUpgradesToMixedOnGenerationSwitch() {
        val wifi7On5g = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = Band.BAND_5G,
            security = Security.WPA3_SAE,
        )
        assertFalse(wifi7On5g.isSecurityAllowed(Security.WPA2_PSK))
        assertTrue(wifi7On5g.isSecurityAllowed(Security.WPA2_WPA3_MIXED))
        assertTrue(wifi7On5g.isSecurityAllowed(Security.WPA3_SAE))
        // Pure WPA2-PSK must be rejected under Wi-Fi 7 (Android SoftApManager strips 802.11be on WPA2).
        assertEquals(wifi7On5g, wifi7On5g.selectSecurity(Security.WPA2_PSK))

        val switchedToMixed = wifi7On5g.selectSecurity(Security.WPA2_WPA3_MIXED)
        assertEquals(Security.WPA2_WPA3_MIXED, switchedToMixed.security)

        // Switching from Wi-Fi 6 + WPA2-PSK to Wi-Fi 7 auto-upgrades to WPA2/WPA3 Mixed with notice.
        val wifi6Wpa2 = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_6,
            band = Band.BAND_5G,
            security = Security.WPA2_PSK,
        )
        val upgraded = wifi6Wpa2.selectWifiGeneration(WifiGeneration.WIFI_7)
        assertEquals(Security.WPA2_WPA3_MIXED, upgraded.security)
        assertEquals(
            SecurityAdjustment(
                band = Band.BAND_5G,
                fromSecurity = Security.WPA2_PSK,
                toSecurity = Security.WPA2_WPA3_MIXED,
                reason = SecurityAdjustmentReason.WIFI_7_REQUIRES_WPA3_OR_MIXED,
            ),
            upgraded.securityNotice,
        )

        // Switching from Wi-Fi 6 + WPA2/WPA3 Mixed to Wi-Fi 7 keeps mixed without adjustment notice.
        val alreadyMixed = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_6,
            band = Band.BAND_5G,
            security = Security.WPA2_WPA3_MIXED,
        ).selectWifiGeneration(WifiGeneration.WIFI_7)
        assertEquals(Security.WPA2_WPA3_MIXED, alreadyMixed.security)
        assertNull(alreadyMixed.securityNotice)

        // Persisted draft coercion heals legacy Wi-Fi 7 + WPA2 to WPA2/WPA3 Mixed (and 6 GHz to WPA3).
        assertEquals(
            Security.WPA2_WPA3_MIXED,
            RadioDraftPolicy.coerceSecurity(WifiGeneration.WIFI_7, Band.BAND_5G, Security.WPA2_PSK),
        )
        assertEquals(
            Security.WPA3_SAE,
            RadioDraftPolicy.coerceSecurity(WifiGeneration.WIFI_7, Band.BAND_6G, Security.WPA2_PSK),
        )
    }

    @Test fun wifi5AndWifi6HideSixGhzAndFallbackFromSixGhzToFiveGhz() {
        assertEquals(listOf(Band.BAND_24G, Band.BAND_5G), RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_5))
        assertEquals(listOf(Band.BAND_24G, Band.BAND_5G), RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_6))
        assertEquals(listOf(Band.BAND_24G, Band.BAND_5G, Band.BAND_6G), RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_6E))
        assertEquals(listOf(Band.BAND_24G, Band.BAND_5G, Band.BAND_6G), RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_7))

        val onWifi7SixG = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = Band.BAND_6G,
            primaryChannel = 5,
            bandwidthMhz = 320,
        )
        val downgradedToWifi6 = onWifi7SixG.selectWifiGeneration(WifiGeneration.WIFI_6)
        assertEquals(Band.BAND_5G, downgradedToWifi6.band)
        assertEquals(RadioDraftPolicy.AUTO_CHANNEL, downgradedToWifi6.primaryChannel)
        assertEquals(160, downgradedToWifi6.bandwidthMhz)
        assertEquals(2402, downgradedToWifi6.maxNegotiatedRateMbps)
        assertEquals(
            BandFallbackAdjustment(WifiGeneration.WIFI_6, Band.BAND_6G, Band.BAND_5G),
            downgradedToWifi6.bandFallbackNotice,
        )
        assertEquals(
            BandwidthAdjustment.ClampedByGeneration(WifiGeneration.WIFI_6, 320, 160),
            downgradedToWifi6.adjustmentNotice,
        )
        // Attempting to pick 6 GHz while on Wi-Fi 6 is ignored.
        assertEquals(downgradedToWifi6, downgradedToWifi6.selectBand(Band.BAND_6G))
    }

    @Test fun wifi6ECapsSixGhzAt160MhzWhileWifi7Opens320Mhz() {
        assertEquals(
            listOf(20, 40, 80, 160),
            RadioDraftPolicy.allowedBandwidths(WifiGeneration.WIFI_6E, Band.BAND_6G, 5),
        )
        assertEquals(
            listOf(20, 40, 80, 160, 320),
            RadioDraftPolicy.allowedBandwidths(WifiGeneration.WIFI_7, Band.BAND_6G, 5),
        )
        val on6e = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = Band.BAND_6G,
            primaryChannel = 5,
            bandwidthMhz = 320,
        ).selectWifiGeneration(WifiGeneration.WIFI_6E)
        assertEquals(Band.BAND_6G, on6e.band)
        assertEquals(5, on6e.primaryChannel)
        assertEquals(160, on6e.bandwidthMhz)
        assertEquals(2402, on6e.maxNegotiatedRateMbps)
        assertNull(on6e.bandFallbackNotice)
        assertEquals(
            BandwidthAdjustment.ClampedByGeneration(WifiGeneration.WIFI_6E, 320, 160),
            on6e.adjustmentNotice,
        )
    }

    @Test fun phyRatesAndHomeSampleTrackSelectedWifiGenerationAndBand() {
        // Wi-Fi 6 5 GHz tops out at 2402 Mbps (160 MHz), 1201 Mbps (80 MHz).
        assertEquals(2402, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_6, Band.BAND_5G, 160))
        assertEquals(1201, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_6, Band.BAND_5G, 80))
        // Wi-Fi 7 opens 2882 Mbps on 160 MHz and 5764 Mbps on 320 MHz.
        assertEquals(2882, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_7, Band.BAND_5G, 160))
        assertEquals(5764, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_7, Band.BAND_6G, 320))
        // Wi-Fi 5 caps at 1733 Mbps on 5 GHz 160 MHz and 300 Mbps on 2.4 GHz 40 MHz.
        assertEquals(1733, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_5, Band.BAND_5G, 160))
        assertEquals(300, RadioDraftPolicy.phyRateMbps(WifiGeneration.WIFI_5, Band.BAND_24G, 40))

        val wifi6Draft = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_6,
            band = Band.BAND_5G,
            primaryChannel = 64,
            bandwidthMhz = 160,
            security = Security.WPA2_WPA3_MIXED,
        )
        val running = HomeSample.forState(SignalState.Running, wifi6Draft)
        assertEquals(64, running.channel)
        assertEquals(160, running.widthMhz)
        assertEquals(2402, running.clientRateMbps)
        assertEquals("5 GHz", running.bandLabel)
        assertEquals("802.11ax", running.protocolLabel)
        assertEquals("WPA2/WPA3", running.securityLabel)

        val idle = HomeSample.forState(SignalState.Idle, wifi6Draft)
        assertNull(idle.channel)
        assertNull(idle.clientRateMbps)
        assertNull(idle.bandLabel)
        assertNull(idle.protocolLabel)
        assertNull(idle.securityLabel)
    }

    @Test fun spectrumBlockCoversExactIeeeBoundariesAcrossAllBands() {
        // 5 GHz UNII-1/2A 160 MHz block (36..64 -> 5170..5330 MHz), primary beacons at opposite ends.
        val ch36w160 = RadioDraftPolicy.spectrumBlock(Band.BAND_5G, 36, 160)
        assertEquals(5170, ch36w160.blockStartMhz)
        assertEquals(5330, ch36w160.blockEndMhz)
        assertEquals(5180, ch36w160.primaryCenterMhz)

        val ch64w160 = RadioDraftPolicy.spectrumBlock(Band.BAND_5G, 64, 160)
        assertEquals(5170, ch64w160.blockStartMhz)
        assertEquals(5330, ch64w160.blockEndMhz)
        assertEquals(5320, ch64w160.primaryCenterMhz)
        assertTrue(ch64w160.primaryFraction > ch36w160.primaryFraction)

        // 5 GHz UNII-3 80 MHz block (149..161 -> 5735..5815 MHz) & standalone ch 165 (20 MHz).
        val ch149w80 = RadioDraftPolicy.spectrumBlock(Band.BAND_5G, 149, 80)
        assertEquals(5735, ch149w80.blockStartMhz)
        assertEquals(5815, ch149w80.blockEndMhz)
        val ch165w20 = RadioDraftPolicy.spectrumBlock(Band.BAND_5G, 165, 20)
        assertEquals(5815, ch165w20.blockStartMhz)
        assertEquals(5835, ch165w20.blockEndMhz)

        // 2.4 GHz HT40+ (ch 1) and HT40- (ch 11) stay within 2400..2484 MHz.
        val ch1w40 = RadioDraftPolicy.spectrumBlock(Band.BAND_24G, 1, 40)
        assertEquals(2402, ch1w40.blockStartMhz)
        assertEquals(2442, ch1w40.blockEndMhz)
        val ch11w40 = RadioDraftPolicy.spectrumBlock(Band.BAND_24G, 11, 40)
        assertEquals(2432, ch11w40.blockStartMhz)
        assertEquals(2472, ch11w40.blockEndMhz)

        // 6 GHz 320 MHz block (ch 5 -> 5945..6265 MHz) and special ch 2 (5925..5945 MHz).
        val ch5w320 = RadioDraftPolicy.spectrumBlock(Band.BAND_6G, 5, 320)
        assertEquals(5945, ch5w320.blockStartMhz)
        assertEquals(6265, ch5w320.blockEndMhz)
        assertTrue(ch5w320.startFraction in 0f..1f && ch5w320.endFraction in ch5w320.startFraction..1f)

        val ch2w20 = RadioDraftPolicy.spectrumBlock(Band.BAND_6G, 2, 20)
        assertEquals(5925, ch2w20.blockStartMhz)
        assertEquals(5945, ch2w20.blockEndMhz)
    }

    @Test fun deviceHeaderPrefersDeviceNameAndAvoidsDuplicateModel() {
        assertEquals(
            DeviceHeader("OPPO Find X7 Ultra", "PHY120"),
            resolveDeviceHeader("OPPO Find X7 Ultra", "OPPO", "PHY120"),
        )
        assertEquals(
            DeviceHeader("My Phone", "OPPO · PHY120"),
            resolveDeviceHeader("My Phone", "OPPO", "PHY120"),
        )
        assertEquals(
            DeviceHeader("Pixel 9 Pro", null),
            resolveDeviceHeader("Pixel 9 Pro", "Google", "Pixel 9 Pro"),
        )
        assertEquals(
            DeviceHeader("OPPO PHY120", null),
            resolveDeviceHeader(null, "OPPO", "PHY120"),
        )
        assertEquals(
            DeviceHeader("Pixel 9 Pro", null),
            resolveDeviceHeader("   ", "Pixel", "Pixel 9 Pro"),
        )
    }

    @Test fun deviceRadioInfoDeduplicatesBasebandAndNormalizesRfHardware() {
        // Dual-SIM identical baseband tokens collapse to a single value; unknown SKU is skipped.
        assertEquals(
            DeviceRadioInfo(baseband = "Q_V1_P14", rfHardware = "QTI SM8650 · pineapple"),
            resolveDeviceRadioInfo(
                radioVersion = "Q_V1_P14,Q_V1_P14",
                socManufacturer = "QTI",
                socModel = "SM8650",
                board = "pineapple",
                hardware = "qcom",
                sku = "unknown",
            ),
        )
        // Distinct dual-SIM basebands and valid RF SKU are preserved cleanly.
        assertEquals(
            DeviceRadioInfo(baseband = "MODEM_A / MODEM_B", rfHardware = "Google Tensor G4 · caiman · GR83Y"),
            resolveDeviceRadioInfo(
                radioVersion = "MODEM_A, MODEM_B",
                socManufacturer = "Google",
                socModel = "Tensor G4",
                board = "caiman",
                hardware = "caiman",
                sku = "GR83Y",
            ),
        )
        // Missing/unknown radio fields stay null (never fabricated).
        assertEquals(
            DeviceRadioInfo(baseband = null, rfHardware = null),
            resolveDeviceRadioInfo(
                radioVersion = "unknown, ",
                socManufacturer = "unknown",
                socModel = "",
                board = null,
                hardware = "unknown",
                sku = null,
            ),
        )
        // Future privileged discrete RF chip takes priority alongside SoC identity.
        assertEquals(
            DeviceRadioInfo(baseband = "Q_V1_P14", rfHardware = "WCN7851 · QTI SM8650"),
            resolveDeviceRadioInfo(
                radioVersion = "Q_V1_P14",
                socManufacturer = "QTI",
                socModel = "SM8650",
                board = "pineapple",
                hardware = "qcom",
                sku = "unknown",
                privilegedRfChip = "WCN7851",
            ),
        )
    }

    @Test fun deviceHeaderFiveTapToggleRequiresFiveTapsWithinWindow() {
        var tracker = HeaderTapTracker()
        for (i in 1..4) {
            val step = recordHeaderTap(tracker, nowMs = i * 300L)
            assertFalse("Tap $i should not toggle yet", step.toggled)
            assertEquals(i, step.tracker.count)
            tracker = step.tracker
        }
        val fifth = recordHeaderTap(tracker, nowMs = 1500L)
        assertTrue("Fifth tap must toggle", fifth.toggled)
        assertEquals(0, fifth.tracker.count)

        // Pausing longer than the tap window resets the streak cleanly.
        val first = recordHeaderTap(fifth.tracker, nowMs = 2000L)
        val second = recordHeaderTap(first.tracker, nowMs = 2400L)
        val expired = recordHeaderTap(second.tracker, nowMs = 6000L)
        assertFalse(expired.toggled)
        assertEquals(1, expired.tracker.count)
    }

    @Test fun sixGhzRegulatoryPromptAppliesOnlyWhenStartingEligibleSixGhz() {
        assertTrue(
            RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                band = Band.BAND_6G,
                isActiveOrBusy = false,
                privilegeReady = true,
                canUse6Ghz = true,
            ),
        )
        // Never block stopping an already-active hotspot, non-6 GHz bands, or missing Root/privilege.
        assertFalse(
            RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                band = Band.BAND_6G,
                isActiveOrBusy = true,
                privilegeReady = true,
                canUse6Ghz = true,
            ),
        )
        assertFalse(
            RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                band = Band.BAND_5G,
                isActiveOrBusy = false,
                privilegeReady = true,
                canUse6Ghz = true,
            ),
        )
        assertFalse(
            RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                band = Band.BAND_6G,
                isActiveOrBusy = false,
                privilegeReady = false,
                canUse6Ghz = true,
            ),
        )
        assertFalse(
            RadioDraftPolicy.shouldPromptSixGhzRegulatoryStart(
                band = Band.BAND_6G,
                isActiveOrBusy = false,
                privilegeReady = true,
                canUse6Ghz = false,
            ),
        )
    }

    @Test fun radioDraftDirtyCheckIgnoresTransientNoticesAndBuildsEngineAwareRestartCommand() {
        val base = RadioDraftState(band = Band.BAND_5G, primaryChannel = 64, bandwidthMhz = 160)
        val clampedTo149 = base.selectChannel(149)
        assertFalse(base.hasSameConfigAs(clampedTo149))
        assertTrue(clampedTo149.hasSameConfigAs(clampedTo149.clearNotices()))

        val stopCmd = "/data/local/tmp/wifi7core stop --lang zh"
        // Same engine (5 GHz -> 5 GHz) relies on atomic bridge restart inside apply.
        val sameEngine = clampedTo149.buildRestartRadioCommand(
            languageCode = "zh",
            currentlyRunning = true,
            currentBand = Band.BAND_5G,
            stopCommand = stopCmd,
        )
        assertEquals(clampedTo149.buildApplyCommand("zh"), sameEngine)

        // Crossing between standalone 6 GHz and Android SoftAP explicitly stops the old engine first.
        val leaveSixG = clampedTo149.buildRestartRadioCommand(
            languageCode = "zh",
            currentlyRunning = true,
            currentBand = Band.BAND_6G,
            stopCommand = stopCmd,
        )
        assertEquals("$stopCmd && ${clampedTo149.buildApplyCommand("zh")}", leaveSixG)

        val enterSixG = base.selectBand(Band.BAND_6G).buildRestartRadioCommand(
            languageCode = "zh",
            currentlyRunning = true,
            currentBand = Band.BAND_5G,
            stopCommand = stopCmd,
        )
        assertTrue(enterSixG.startsWith("$stopCmd && /data/local/tmp/wifi7core apply --band 6g"))

        // Stopped hotspot applies directly without prepending stop.
        val fromStopped = base.selectBand(Band.BAND_6G).buildRestartRadioCommand(
            languageCode = "zh",
            currentlyRunning = false,
            currentBand = null,
            stopCommand = stopCmd,
        )
        assertFalse(fromStopped.contains("&&"))
    }

    @Test fun configBarPolicyRespectsRestartHotspotOnSaveSetting() {
        // Restart-on-save ON: running + unsaved edits -> Save & Restart Hotspot.
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.SAVE_AND_RESTART,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = true,
                hasUnsavedEdits = true,
                runningConfigDiffers = true,
            ),
        )
        // Restart-on-save ON: running + already saved but drifting -> Restart Hotspot.
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.RESTART_ONLY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = true,
                hasUnsavedEdits = false,
                runningConfigDiffers = true,
            ),
        )
        // Restart-on-save ON: stopped + unsaved edits -> Save & Start (with Save Only secondary).
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.SAVE_AND_START,
                showSaveOnlyTonal = true,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = false,
                hasUnsavedEdits = true,
                runningConfigDiffers = false,
            ),
        )
        // Restart-on-save OFF: unsaved edits -> Save Only (never restarts active hotspot).
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.SAVE_ONLY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = false,
                isHotspotRunning = true,
                hasUnsavedEdits = true,
                runningConfigDiffers = true,
            ),
        )
        // Restart-on-save OFF: once saved, running drift does not nag for restart.
        assertEquals(
            ConfigBarPolicy(
                visible = false,
                primaryAction = ConfigBarPrimaryAction.SAVE_ONLY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = false,
                isHotspotRunning = true,
                hasUnsavedEdits = false,
                runningConfigDiffers = true,
            ),
        )
    }

    @Test fun actionFabRemainsClickableWhileStartingSoUserCanCancelAtAnyTime() {
        // Idle / Running: not busy -> clickable, not a startup cancellation.
        assertFalse(RadioDraftPolicy.canCancelStartup(isStarting = false, isCancelling = false))
        assertTrue(RadioDraftPolicy.isActionFabEnabled(isBusy = false, isStarting = false, isCancelling = false))

        // Starting: busy, yet FAB stays enabled so the user can abort startup immediately.
        assertTrue(RadioDraftPolicy.canCancelStartup(isStarting = true, isCancelling = false))
        assertTrue(RadioDraftPolicy.isActionFabEnabled(isBusy = true, isStarting = true, isCancelling = false))

        // Stopping / Cancelling: busy and not cancellable -> disabled until stop finishes.
        assertFalse(RadioDraftPolicy.canCancelStartup(isStarting = false, isCancelling = false))
        assertFalse(RadioDraftPolicy.isActionFabEnabled(isBusy = true, isStarting = false, isCancelling = false))
        assertFalse(RadioDraftPolicy.canCancelStartup(isStarting = true, isCancelling = true))
        assertFalse(RadioDraftPolicy.isActionFabEnabled(isBusy = true, isStarting = true, isCancelling = true))
    }

    @Test fun staConcurrencyBlockDetectsDowngraded5g160AndFailed6gOnlyWhenStaConnected() {
        val fiveG160 = RadioDraftState(band = Band.BAND_5G, bandwidthMhz = 160)
        val fiveG80 = RadioDraftState(band = Band.BAND_5G, bandwidthMhz = 80)
        val sixG = RadioDraftState(band = Band.BAND_6G, bandwidthMhz = 320)

        assertTrue(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = fiveG160,
                isHotspotRunning = true,
                observedBand = Band.BAND_5G,
                observedWidthMhz = 80,
                staConnected = true,
                lastApplyFailedForDraft = false,
            ),
        )
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = fiveG160,
                isHotspotRunning = true,
                observedBand = Band.BAND_5G,
                observedWidthMhz = 80,
                staConnected = false,
                lastApplyFailedForDraft = false,
            ),
        )
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = fiveG160,
                isHotspotRunning = true,
                observedBand = Band.BAND_5G,
                observedWidthMhz = 160,
                staConnected = true,
                lastApplyFailedForDraft = false,
            ),
        )
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = fiveG80,
                isHotspotRunning = true,
                observedBand = Band.BAND_5G,
                observedWidthMhz = 80,
                staConnected = true,
                lastApplyFailedForDraft = false,
            ),
        )
        assertTrue(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = sixG,
                isHotspotRunning = false,
                observedBand = null,
                observedWidthMhz = null,
                staConnected = true,
                lastApplyFailedForDraft = true,
            ),
        )
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = sixG,
                isHotspotRunning = false,
                observedBand = null,
                observedWidthMhz = null,
                staConnected = true,
                lastApplyFailedForDraft = false,
            ),
        )
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = sixG,
                isHotspotRunning = false,
                observedBand = null,
                observedWidthMhz = null,
                staConnected = false,
                lastApplyFailedForDraft = true,
            ),
        )

        // Same-band STA SCC channel lock (e.g. 2.4 GHz ch 6 forced onto STA ch 1 / 2412 MHz).
        val twoGCh6 = RadioDraftState(band = Band.BAND_24G, primaryChannel = 6, bandwidthMhz = 20)
        assertTrue(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = twoGCh6,
                isHotspotRunning = true,
                observedBand = Band.BAND_24G,
                observedWidthMhz = 20,
                staConnected = true,
                lastApplyFailedForDraft = true,
                observedChannel = 1,
                observedFrequencyMhz = 2412,
                staFrequencyMhz = 2412,
            ),
        )
        // Different STA frequency is not an SCC channel lock.
        assertFalse(
            RadioDraftPolicy.isStaConcurrencyBlock(
                draft = twoGCh6,
                isHotspotRunning = true,
                observedBand = Band.BAND_24G,
                observedWidthMhz = 20,
                staConnected = true,
                lastApplyFailedForDraft = true,
                observedChannel = 1,
                observedFrequencyMhz = 2412,
                staFrequencyMhz = 5745,
            ),
        )
        // Disable-Wi-Fi retry prioritizes non-privileged `cmd wifi set-wifi-enabled disabled` for ADB/Shizuku.
        val retryCmd = twoGCh6.buildDisableWifiAndRetryCommand(
            languageCode = "zh",
            currentlyRunning = true,
            currentBand = Band.BAND_24G,
            stopCommand = "/data/local/tmp/wifi7core stop --lang zh",
        )
        val cmdWifiIdx = retryCmd.indexOf("cmd wifi set-wifi-enabled disabled")
        val svcWifiIdx = retryCmd.indexOf("svc wifi disable")
        assertTrue(cmdWifiIdx in 0 until svcWifiIdx)
    }

    @Test fun configBarPolicyReplacesLoopingRestartWithDisableWifiOrHidesAfterFailedApply() {
        // Verified STA concurrency replaces looping RESTART_ONLY with DISABLE_WIFI_AND_RETRY.
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = true,
                hasUnsavedEdits = false,
                runningConfigDiffers = true,
                staConcurrencyBlocking = true,
                suppressMismatchRestart = true,
            ),
        )
        // Even with restartOnSave OFF, an active verified STA block offers explicit one-tap fix.
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.DISABLE_WIFI_AND_RETRY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = false,
                isHotspotRunning = true,
                hasUnsavedEdits = false,
                runningConfigDiffers = true,
                staConcurrencyBlocking = true,
            ),
        )
        // Unsaved edits still allow saving normally instead of getting stuck behind STA action.
        assertEquals(
            ConfigBarPolicy(
                visible = true,
                primaryAction = ConfigBarPrimaryAction.SAVE_AND_RESTART,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = true,
                hasUnsavedEdits = true,
                runningConfigDiffers = true,
                staConcurrencyBlocking = true,
            ),
        )
        // Without STA concurrency, failed apply suppresses the looping RESTART_ONLY nag bar.
        assertEquals(
            ConfigBarPolicy(
                visible = false,
                primaryAction = ConfigBarPrimaryAction.RESTART_ONLY,
                showSaveOnlyTonal = false,
            ),
            RadioDraftPolicy.resolveConfigBarPolicy(
                restartOnSave = true,
                isHotspotRunning = true,
                hasUnsavedEdits = false,
                runningConfigDiffers = true,
                staConcurrencyBlocking = false,
                suppressMismatchRestart = true,
            ),
        )
    }

    @Test fun multiBandSchemesComputeCombinedRatesAndHbsClampsSixGhzTo160MhzWhenExplicitlyEnabled() {
        val base6g320 = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = Band.BAND_6G,
            primaryChannel = 37,
            bandwidthMhz = 320,
            security = Security.WPA3_SAE,
        )
        val dual24_6 = base6g320.selectMultiBandMode(MultiBandMode.DUAL_24G_6G, featureEnabled = true)
        assertEquals(Band.BAND_6G, dual24_6.band)
        assertEquals(320, dual24_6.bandwidthMhz)
        assertEquals(6452, dual24_6.maxNegotiatedRateMbps)

        // Switching to HBS 5G+6G clamps 6 GHz primary link from 320 MHz to 160 MHz (4323 Mbps total).
        val dual5_6 = dual24_6.selectMultiBandMode(MultiBandMode.DUAL_5G_6G, featureEnabled = true)
        assertEquals(Band.BAND_6G, dual5_6.band)
        assertEquals(160, dual5_6.bandwidthMhz)
        assertEquals(listOf(20, 40, 80, 160), dual5_6.allowedBandwidths)
        assertEquals(
            BandwidthAdjustment.ClampedByMultiBand(MultiBandMode.DUAL_5G_6G, 320, 160),
            dual5_6.adjustmentNotice,
        )
        assertEquals(4323, dual5_6.maxNegotiatedRateMbps)

        // 2.4G + 5G configures 5 GHz primary link (up to 160 MHz -> 2882 + 688 = 3570 Mbps).
        val dual24_5 = dual5_6
            .selectMultiBandMode(MultiBandMode.DUAL_24G_5G, featureEnabled = true)
            .selectBandwidth(160)
        assertEquals(Band.BAND_5G, dual24_5.band)
        assertEquals(160, dual24_5.bandwidthMhz)
        assertEquals(3570, dual24_5.maxNegotiatedRateMbps)
    }

    @Test fun withoutRootHidesSixGhzCapsuleMultiBandAndWifi6eAndFallsBackCleanly() {
        // Band capsule collapses from [2.4G, 5G, 6G] to [2.4G, 5G] when Root is absent.
        assertEquals(
            listOf(Band.BAND_24G, Band.BAND_5G),
            RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_7, canUse6Ghz = false),
        )
        assertEquals(
            listOf(Band.BAND_24G, Band.BAND_5G, Band.BAND_6G),
            RadioDraftPolicy.allowedBands(WifiGeneration.WIFI_7, canUse6Ghz = true),
        )
        // Multi-band modes stay hidden by default (MULTI_RADIO_FEATURE_ENABLED=false), and also without Root.
        assertEquals(
            listOf(MultiBandMode.SINGLE),
            RadioDraftPolicy.allowedMultiBandModes(WifiGeneration.WIFI_7, canUse6Ghz = true),
        )
        assertEquals(
            listOf(MultiBandMode.SINGLE),
            RadioDraftPolicy.allowedMultiBandModes(WifiGeneration.WIFI_7, canUse6Ghz = false, featureEnabled = true),
        )
        assertEquals(
            MultiBandMode.entries,
            RadioDraftPolicy.allowedMultiBandModes(WifiGeneration.WIFI_7, canUse6Ghz = true, featureEnabled = true),
        )
        // Wi-Fi 6E hides without Root while Wi-Fi 5/6/7 stay available.
        assertEquals(
            listOf(WifiGeneration.WIFI_5, WifiGeneration.WIFI_6, WifiGeneration.WIFI_7),
            RadioDraftPolicy.allowedGenerations(canUse6Ghz = false),
        )

        // Even with Root active, fallback normalizes any stale dual-band draft to SINGLE while feature is disabled.
        val staleDual = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = Band.BAND_6G,
            bandwidthMhz = 320,
        ).selectMultiBandMode(MultiBandMode.DUAL_24G_6G, featureEnabled = true)
        assertEquals(MultiBandMode.SINGLE, staleDual.fallbackFromSixGhzIfNeeded(canUse6Ghz = true).multiBandMode)

        // Losing Root resets dual-band + 6 GHz + Wi-Fi 6E cleanly to Single + 5 GHz + Wi-Fi 6.
        val rootDraft = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_6E,
            band = Band.BAND_6G,
            bandwidthMhz = 160,
        ).selectMultiBandMode(MultiBandMode.DUAL_24G_6G, featureEnabled = true)
        val nonRoot = rootDraft.fallbackFromSixGhzIfNeeded(canUse6Ghz = false)
        assertEquals(MultiBandMode.SINGLE, nonRoot.multiBandMode)
        assertEquals(WifiGeneration.WIFI_6, nonRoot.wifiGeneration)
        assertEquals(Band.BAND_5G, nonRoot.band)
        assertFalse(nonRoot.requiresRoot)
    }
}
