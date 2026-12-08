package com.btmy.wifi7hotspot

import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiBandHotspotHelperTest {

    @Test
    fun multiRadioFeatureGateIsDisabledByDefaultAndPassesThroughCommands() {
        assertFalse(RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED)
        assertFalse(MultiBandHotspotHelper.ENABLED)

        // Default policy exposes only SINGLE even when Root (canUse6Ghz = true) is active.
        assertEquals(
            listOf(MultiBandMode.SINGLE),
            RadioDraftPolicy.allowedMultiBandModes(WifiGeneration.WIFI_7, canUse6Ghz = true),
        )
        // Selecting a dual-band mode via default UI path is a no-op while disabled.
        val singleDraft = RadioDraftState()
        assertEquals(
            MultiBandMode.SINGLE,
            singleDraft.selectMultiBandMode(MultiBandMode.DUAL_24G_6G, canUse6Ghz = true).multiBandMode,
        )
        // Stop and status commands pass straight through to wifi7core without multi-band wrappers.
        val coreStop = "'/data/local/tmp/wifi7core' --lang zh stop"
        val coreStatus = "'/data/local/tmp/wifi7core' --lang zh status --json"
        assertEquals(coreStop, MultiBandHotspotHelper.wrapStopCommand(coreStop))
        assertEquals(coreStatus, MultiBandHotspotHelper.buildStatusCommand(coreStatus))

        // Direct start invocation fails closed while disabled.
        val forcedDual = singleDraft.selectMultiBandMode(
            MultiBandMode.DUAL_24G_6G,
            canUse6Ghz = true,
            featureEnabled = true,
        )
        var threw = false
        try {
            forcedDual.buildApplyCommand("zh")
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue("Dual-band apply must fail closed when MULTI_RADIO_FEATURE_ENABLED=false", threw)
    }

    @Test
    fun layoutCalculationsMatchIeee6GhzAnd5GhzChannelTables() {
        val ch37w320 = MultiBandHotspotHelper.layout6g(primary = 37, widthMhz = 320)
        assertEquals(137, ch37w320.opClass)
        assertEquals(2, ch37w320.heOperChwidth)
        assertEquals(47, ch37w320.heCenterSeg0)
        assertEquals(4, ch37w320.ehtOperChwidth)
        assertEquals(63, ch37w320.ehtCenterSeg0)

        val ch37w160 = MultiBandHotspotHelper.layout6g(primary = 37, widthMhz = 160)
        assertEquals(134, ch37w160.opClass)
        assertEquals(2, ch37w160.heOperChwidth)
        assertEquals(47, ch37w160.heCenterSeg0)
        assertEquals(2, ch37w160.ehtOperChwidth)
        assertEquals(47, ch37w160.ehtCenterSeg0)

        val ch2w20 = MultiBandHotspotHelper.layout6g(primary = 2, widthMhz = 20)
        assertEquals(136, ch2w20.opClass)

        val ch149w80 = MultiBandHotspotHelper.layout5g(primary = 149, widthMhz = 80)
        assertEquals("ht_capab=[HT40+]\n", ch149w80.htCapabLine)
        assertEquals(1, ch149w80.operChwidth)
        assertEquals(155, ch149w80.centerSeg0)
        assertFalse(ch149w80.needsDfs)

        val ch36w160 = MultiBandHotspotHelper.layout5g(primary = 36, widthMhz = 160)
        assertEquals("ht_capab=[HT40+]\n", ch36w160.htCapabLine)
        assertEquals(2, ch36w160.operChwidth)
        assertEquals(50, ch36w160.centerSeg0)
        assertTrue(ch36w160.needsDfs)

        val ch40w80 = MultiBandHotspotHelper.layout5g(primary = 40, widthMhz = 80)
        assertEquals("ht_capab=[HT40-]\n", ch40w80.htCapabLine)
        assertEquals(42, ch40w80.centerSeg0)
        assertFalse(ch40w80.needsDfs)
    }

    @Test
    fun dormantDualBandScriptsMaintainPosixSyntaxAndDualSubnetInvariants() {
        val dual24g5g80 = RadioDraftState()
            .selectMultiBandMode(MultiBandMode.DUAL_24G_5G, featureEnabled = true)
            .selectBandwidth(80)
        val dual24g5g160 = RadioDraftState()
            .selectMultiBandMode(MultiBandMode.DUAL_24G_5G, featureEnabled = true)
            .selectBandwidth(160)
        val dual24g6g320 = RadioDraftState()
            .selectMultiBandMode(MultiBandMode.DUAL_24G_6G, featureEnabled = true)
        val dual5g6g160 = RadioDraftState()
            .selectMultiBandMode(MultiBandMode.DUAL_5G_6G, featureEnabled = true)

        val cmd24_5_80 = MultiBandHotspotHelper.buildStartCommand(dual24g5g80, "zh", allowWhenDisabledForTest = true)
        val cmd24_5_160 = MultiBandHotspotHelper.buildStartCommand(dual24g5g160, "en", allowWhenDisabledForTest = true)
        val cmd24_6 = MultiBandHotspotHelper.buildStartCommand(dual24g6g320, "zh", allowWhenDisabledForTest = true)
        val cmd5_6 = MultiBandHotspotHelper.buildStartCommand(dual5g6g160, "zh", allowWhenDisabledForTest = true)
        val stopSnippet = MultiBandHotspotHelper.buildStopSnippet()
        val statusCmd = MultiBandHotspotHelper.buildStatusCommand(
            "'/data/local/tmp/wifi7core' --lang zh status --json",
            allowWhenDisabledForTest = true,
        )

        for (cmd in listOf(cmd24_5_80, cmd24_5_160, cmd24_6, cmd5_6)) {
            assertFalse(cmd.contains("bridge=hu_br0"))
            assertFalse(cmd.contains("noscan=1"))
            assertFalse(cmd.contains("OPPO Find X7 Ultra"))
            assertTrue(cmd.contains("WiFi7-Hotspot"))
            assertTrue(cmd.contains("/system/bin/hostapd_cli"))
            assertTrue(cmd.contains("mld_ap=0"))
            assertTrue(cmd.contains("ctrl_interface=/data/vendor/wifi/hostapd/hu_mb/a"))
            assertTrue(cmd.contains("ctrl_interface=/data/vendor/wifi/hostapd/hu_mb/b"))
            assertTrue(cmd.contains("ip addr add 192.168.60.1/24 dev swlan0"))
            assertTrue(cmd.contains("ip addr add 192.168.61.1/24 dev swlan1"))
            assertTrue(cmd.contains("wifi7core dhcp-server --iface swlan0"))
            assertTrue(cmd.contains("wifi7core dhcp-server --iface swlan1"))
        }
        assertTrue(
            "2.4G companion STA alignment must flip both HT40+ and HT40- symmetrically",
            cmd24_5_80.contains("s/^ht_capab=\\[HT40-\\]/ht_capab=[HT40+]/"),
        )

        val shFile = File("/bin/sh")
        if (shFile.canExecute()) {
            listOf(cmd24_5_80, cmd24_5_160, cmd24_6, cmd5_6, stopSnippet, statusCmd).forEach { script ->
                val proc = ProcessBuilder("/bin/sh", "-n", "-c", script)
                    .redirectErrorStream(true)
                    .start()
                val errOut = proc.inputStream.bufferedReader().readText()
                val rc = proc.waitFor()
                assertEquals("POSIX syntax check failed: $errOut", 0, rc)
            }
        }
    }

    @Test
    fun statusParserRoundtripsDualBandJsonSnapshot() {
        val sampleJson = """
            {"is_running":true,"multi_band_mode":"2.4g+6g","ssid":"My \"Home\" WiFi","is_hidden":false,"band":"6g","channel":37,"frequency":6135,"bandwidth_mhz":320,"secondary_band":"2.4g","secondary_channel":6,"secondary_frequency":2437,"secondary_bandwidth_mhz":40,"security":"wpa3","reported_standard":8,"wifi6_requested":true,"wifi7_requested":true,"hostapd_11be_enabled":true,"phy_rate_mbps":6452,"phy_rate_is_estimate":true,"sta_connected":true,"sta_frequency":5180}
        """.trimIndent()
        val parsed = parseStatusJson(sampleJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.isRunning)
        assertEquals(MultiBandMode.DUAL_24G_6G, parsed.multiBandMode)
        assertEquals(RadioConfig.Band.BAND_6G, parsed.band)
        assertEquals(320, parsed.bandwidthMhz)
        assertEquals(RadioConfig.Band.BAND_24G, parsed.secondaryBand)
        assertEquals(6, parsed.secondaryChannel)
        assertEquals(40, parsed.secondaryBandwidthMhz)
        assertEquals(6452, parsed.phyRateMbps)
    }
}
