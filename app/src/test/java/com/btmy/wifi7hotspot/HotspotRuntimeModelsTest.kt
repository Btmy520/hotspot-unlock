package com.btmy.wifi7hotspot

import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotRuntimeModelsTest {

    @Test fun parseStatusJsonDecodesRunningAndStoppedSnapshots() {
        val runningRaw = """
            noise before json
            {
              "is_running": true,
              "ssid": "OPPO \"Find\" X7",
              "is_hidden": true,
              "band": "5g",
              "bandwidth_mhz": 160,
              "frequency": 5180,
              "channel": 36,
              "security": "wpa3",
              "reported_standard": 8,
              "phy_rate_mbps": 2882,
              "phy_rate_is_estimate": true
            }
        """.trimIndent()
        val running = parseStatusJson(runningRaw)
        assertNotNull(running)
        assertTrue(running!!.isRunning)
        assertEquals("OPPO \"Find\" X7", running.ssid)
        assertTrue(running.isHidden)
        assertEquals(RadioConfig.Band.BAND_5G, running.band)
        assertEquals(160, running.bandwidthMhz)
        assertEquals(5180, running.frequencyMhz)
        assertEquals(36, running.channel)
        assertEquals(RadioConfig.Security.WPA3_SAE, running.security)
        assertEquals(8, running.reportedStandard)
        assertEquals(2882, running.phyRateMbps)

        val stopped = parseStatusJson("""{"is_running": false, "ssid": "--", "frequency": 0, "channel": 0}""")
        assertNotNull(stopped)
        assertFalse(stopped!!.isRunning)
        assertNull(stopped.ssid)
        assertNull(stopped.band)
        assertNull(stopped.channel)

        // Missing boolean is_running must fail parsing rather than fabricate stopped state.
        assertNull(parseStatusJson("""{"ssid": "Broken"}"""))
    }

    @Test fun parseStatusJsonInfersBandFromFrequencyWhenBandOmitted() {
        val sixGhz = parseStatusJson("""{"is_running": true, "frequency": 5975, "channel": 5}""")
        assertNotNull(sixGhz)
        assertEquals(RadioConfig.Band.BAND_6G, sixGhz!!.band)
        assertEquals(5, sixGhz.channel)
    }

    @Test fun parseClientTelemetryJsonValidatesSchemaAndPeers() {
        val ready = parseClientTelemetryJson(
            """
            {
              "schema_version": 1,
              "status": "ready",
              "sampled_at_ms": 1700000000000,
              "clients": [
                {
                  "interface": "wlan2",
                  "mac": "aa:bb:cc:dd:ee:ff",
                  "connected_seconds": 15,
                  "tx_kbps": 2882000,
                  "rx_kbps": 2402000,
                  "tx_packets": 100,
                  "rx_packets": 80,
                  "protocol": "wifi7",
                  "protocol_evidence": "kernel_rate"
                }
              ]
            }
            """.trimIndent(),
        )
        assertNotNull(ready)
        assertEquals("ready", ready!!.status)
        assertEquals(1, ready.peers.size)
        assertEquals("wlan2", ready.peers[0].interfaceName)
        assertEquals(2882000L, ready.peers[0].txKbps)
        assertEquals("wifi7", ready.peers[0].protocol)

        val rootRequired = parseClientTelemetryJson("""{"schema_version": 1, "status": "root_required"}""")
        assertNotNull(rootRequired)
        assertEquals("root_required", rootRequired!!.status)
        assertTrue(rootRequired.peers.isEmpty())

        assertNull(parseClientTelemetryJson("""{"schema_version": 2, "status": "ready"}"""))
    }

    @Test fun parseDeviceChannelsJsonFiltersValidChannels() {
        assertEquals(listOf(36, 40, 149), parseDeviceChannelsJson("[36, 40, 36, 149, 0, 999]"))
        assertEquals(emptyList<Int>(), parseDeviceChannelsJson("[]"))
        assertNull(parseDeviceChannelsJson("not json"))
    }

    @Test fun parsePrivilegedWlanChipExtractsKernelIdentifiers() {
        val pciUevent = """
            DRIVER=cnss_pci
            PCI_CLASS=28000
            PCI_ID=17CB:1107
            MODALIAS=pci:v000017CBd00001107
        """.trimIndent()
        assertEquals("PCI 17CB:1107 (cnss_pci)", parsePrivilegedWlanChip(pciUevent))
        assertEquals("qcom,wcn6750-wifi", parsePrivilegedWlanChip("OF_COMPATIBLE_0=qcom,wcn6750-wifi"))
        assertNull(parsePrivilegedWlanChip(""))
    }

    @Test fun radioDraftBuildsExactCoreApplyCommandAndEnforcesSixGhzFallback() {
        val wifi7SixG = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = RadioConfig.Band.BAND_6G,
            primaryChannel = 5,
            bandwidthMhz = 320,
            security = RadioConfig.Security.WPA3_SAE,
            ssidBroadcast = false,
        )
        assertEquals(
            "/data/local/tmp/wifi7core apply --band 6g --width 320 --channel 5 --sec wpa3 --be true --lang zh --hidden-ssid true",
            wifi7SixG.buildApplyCommand("zh"),
        )

        val fallback = wifi7SixG.fallbackFromSixGhzIfNeeded(canUse6Ghz = false)
        assertEquals(RadioConfig.Band.BAND_5G, fallback.band)
        assertEquals(160, fallback.bandwidthMhz)
        assertEquals(0, fallback.primaryChannel)
        assertFalse(fallback.ssidBroadcast)

        val wifi6Broadcast = fallback.selectWifiGeneration(WifiGeneration.WIFI_6).selectSsidBroadcast(true)
        assertEquals(
            "/data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --be false --lang en --hidden-ssid false",
            wifi6Broadcast.buildApplyCommand("en"),
        )
    }

    @Test fun observedProtocolPrefersVerifiedClientOverFrameworkStandard() {
        assertEquals("802.11be", observedProtocolLabel("wifi7", 6, RadioConfig.Band.BAND_5G))
        assertEquals(WifiGeneration.WIFI_7, observedWifiGeneration("wifi7", 6, RadioConfig.Band.BAND_5G))
        assertEquals("802.11ax (6E)", observedProtocolLabel(null, 6, RadioConfig.Band.BAND_6G))
        assertEquals(WifiGeneration.WIFI_6E, observedWifiGeneration(null, 6, RadioConfig.Band.BAND_6G))
        assertNull(observedProtocolLabel(null, null, RadioConfig.Band.BAND_5G))
    }

    @Test fun runtimeStatusDetectsWhenRunningHotspotNeedsRestartForNewDraft() {
        val running5g = parseStatusJson(
            """
            {
              "is_running": true,
              "ssid": "TestAP",
              "is_hidden": false,
              "band": "5g",
              "bandwidth_mhz": 160,
              "frequency": 5180,
              "channel": 36,
              "security": "wpa3"
            }
            """.trimIndent(),
        )!!
        val matchingAuto = RadioDraftState(
            band = RadioConfig.Band.BAND_5G,
            primaryChannel = 0,
            bandwidthMhz = 160,
            security = RadioConfig.Security.WPA3_SAE,
            ssidBroadcast = true,
        )
        assertFalse(running5g.differsFromDraft(matchingAuto))
        // Framework SoftAP does not report real hidden state, so 5 GHz hidden toggle must not false-positive.
        assertFalse(running5g.differsFromDraft(matchingAuto.selectSsidBroadcast(false)))
        // Changing width, locked channel, band, or security requires hotspot restart.
        assertTrue(running5g.differsFromDraft(matchingAuto.selectBandwidth(80)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectChannel(149)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectBand(RadioConfig.Band.BAND_24G)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectSecurity(RadioConfig.Security.WPA2_PSK)))

        // Standalone 6 GHz genuinely tracks hidden SSID and detects broadcast mismatch.
        val running6gHidden = parseStatusJson(
            """
            {
              "is_running": true,
              "ssid": "[隐藏] Test6G",
              "is_hidden": true,
              "band": "6g",
              "bandwidth_mhz": 320,
              "frequency": 5975,
              "channel": 5,
              "security": "wpa3"
            }
            """.trimIndent(),
        )!!
        val sixGDraftBroadcast = RadioDraftState(
            band = RadioConfig.Band.BAND_6G,
            primaryChannel = 5,
            bandwidthMhz = 320,
            security = RadioConfig.Security.WPA3_SAE,
            ssidBroadcast = true,
        )
        assertTrue(running6gHidden.differsFromDraft(sixGDraftBroadcast))
        assertFalse(running6gHidden.differsFromDraft(sixGDraftBroadcast.selectSsidBroadcast(false)))

        // Stopped hotspot never asks for a running-hotspot restart.
        val stopped = parseStatusJson("""{"is_running": false}""")!!
        assertFalse(stopped.differsFromDraft(matchingAuto))
    }
}
