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
            "/data/local/tmp/wifi7core apply --band 6g --width 320 --channel 5 --sec wpa3 --ax true --be true --lang zh --hidden-ssid true",
            wifi7SixG.buildApplyCommand("zh"),
        )

        val fallback = wifi7SixG.fallbackFromSixGhzIfNeeded(canUse6Ghz = false)
        assertEquals(RadioConfig.Band.BAND_5G, fallback.band)
        assertEquals(160, fallback.bandwidthMhz)
        assertEquals(0, fallback.primaryChannel)
        assertFalse(fallback.ssidBroadcast)

        val wifi6Broadcast = fallback.selectWifiGeneration(WifiGeneration.WIFI_6).selectSsidBroadcast(true)
        assertEquals(
            "/data/local/tmp/wifi7core apply --band 5g --width 160 --channel 0 --sec wpa3 --ax true --be false --lang en --hidden-ssid false",
            wifi6Broadcast.buildApplyCommand("en"),
        )

        val wifi5Hidden = wifi6Broadcast.selectWifiGeneration(WifiGeneration.WIFI_5)
            .selectBandwidth(80)
            .selectSsidBroadcast(false)
        assertEquals(
            "/data/local/tmp/wifi7core apply --band 5g --width 80 --channel 0 --sec wpa3 --ax false --be false --lang zh --hidden-ssid true",
            wifi5Hidden.buildApplyCommand("zh"),
        )
    }

    @Test fun sanitizeControlOutputLineStripsTagsAndRedactsSecrets() {
        assertEquals(
            "Firmware settled on 80 MHz",
            sanitizeControlOutputLine("[!] Firmware settled on 80 MHz"),
        )
        assertEquals(
            "Waiting for CSA channel switch",
            sanitizeControlOutputLine("[*] Waiting for CSA channel switch"),
        )
        val bilingual = "[!] 操作执行失败: vendor adaptation failed: vendor RF post-configuration failed: " +
            "Firmware started at 80 MHz (ch 36, requested 160 MHz). Turn off phone Wi-Fi and retry. | " +
            "固件实际以 80 MHz（信道 36）启动，未达到请求的 160 MHz。建议关闭手机 Wi-Fi 后重试。"
        assertEquals(
            "固件实际以 80 MHz（信道 36）启动，未达到请求的 160 MHz。建议关闭手机 Wi-Fi 后重试。",
            sanitizeControlOutputLine(bilingual, preferChinese = true),
        )
        assertEquals(
            "Firmware started at 80 MHz (ch 36, requested 160 MHz). Turn off phone Wi-Fi and retry.",
            sanitizeControlOutputLine(bilingual, preferChinese = false),
        )
        assertEquals(
            "正在等待主信道切换 36 -> 64（160 MHz）...",
            sanitizeControlOutputLine(
                "[*] Waiting for CSA channel switch 36 -> 64 (160 MHz)... | 正在等待主信道切换 36 -> 64（160 MHz）...",
                preferChinese = true,
            ),
        )
        assertNull(sanitizeControlOutputLine("[*] passphrase=secret"))
        assertNull(sanitizeControlOutputLine("plain unprefixed line"))
        assertNull(sanitizeControlOutputLine("   "))
    }

    @Test fun observedProtocolPrefersVerifiedClientOverFrameworkStandard() {
        assertEquals("802.11be", observedProtocolLabel("wifi7", 6, RadioConfig.Band.BAND_5G))
        assertEquals(WifiGeneration.WIFI_7, observedWifiGeneration("wifi7", 6, RadioConfig.Band.BAND_5G))
        assertEquals("802.11ax (6E)", observedProtocolLabel(null, 6, RadioConfig.Band.BAND_6G))
        assertEquals(WifiGeneration.WIFI_6E, observedWifiGeneration(null, 6, RadioConfig.Band.BAND_6G))
        assertNull(observedProtocolLabel(null, null, RadioConfig.Band.BAND_5G))

        // PHY120 AIDL V1 hostapd reports reportedStandard=6 even while 802.11be is active.
        assertEquals(
            "802.11be",
            observedProtocolLabel(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = true),
        )
        assertEquals(
            WifiGeneration.WIFI_7,
            observedWifiGeneration(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = true),
        )
        // Under ADB/Shizuku (hostapd conf unreadable -> null), active SoftApConfiguration 11be stays Wi-Fi 7.
        assertEquals(
            WifiGeneration.WIFI_7,
            observedWifiGeneration(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = null),
        )
        assertEquals(
            "802.11be",
            observedProtocolLabel(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = null),
        )
        // If hostapd explicitly disabled 11be (ieee80211be=0), honestly report Wi-Fi 6 / 802.11ax.
        assertEquals(
            WifiGeneration.WIFI_6,
            observedWifiGeneration(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = false),
        )
        assertEquals(
            "802.11ax",
            observedProtocolLabel(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = true, hostapd11beEnabled = false),
        )
        // Explicit Wi-Fi 6 configuration keeps Wi-Fi 6 / 802.11ax.
        assertEquals(
            WifiGeneration.WIFI_6,
            observedWifiGeneration(null, 6, RadioConfig.Band.BAND_5G, wifi7Requested = false, hostapd11beEnabled = null),
        )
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
              "security": "wpa3",
              "reported_standard": 6,
              "wifi6_requested": true,
              "wifi7_requested": true
            }
            """.trimIndent(),
        )!!
        val matchingAuto = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = RadioConfig.Band.BAND_5G,
            primaryChannel = 0,
            bandwidthMhz = 160,
            security = RadioConfig.Security.WPA3_SAE,
            ssidBroadcast = true,
        )
        // PHY120 reports wifiStandard=6 even when Wi-Fi 7 (802.11be) is requested; must not false-positive.
        assertFalse(running5g.differsFromDraft(matchingAuto))
        // Toggling hidden SSID or Wi-Fi generation on 5 GHz now accurately requires restart.
        assertTrue(running5g.differsFromDraft(matchingAuto.selectSsidBroadcast(false)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectWifiGeneration(WifiGeneration.WIFI_6)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectWifiGeneration(WifiGeneration.WIFI_5)))
        // Changing width, locked channel, band, or security requires hotspot restart.
        assertTrue(running5g.differsFromDraft(matchingAuto.selectBandwidth(80)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectChannel(149)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectBand(RadioConfig.Band.BAND_24G)))
        assertTrue(running5g.differsFromDraft(matchingAuto.selectSecurity(RadioConfig.Security.WPA2_WPA3_MIXED)))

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

    @Test fun parseStatusJsonDecodesStaConcurrencyFieldsWithSafeDefaults() {
        val withSta = parseStatusJson(
            """
            {
              "is_running": true,
              "band": "5g",
              "bandwidth_mhz": 80,
              "frequency": 5180,
              "channel": 36,
              "sta_connected": true,
              "sta_frequency": 2412
            }
            """.trimIndent(),
        )
        assertNotNull(withSta)
        assertTrue(withSta!!.staConnected)
        assertEquals(2412, withSta.staFrequencyMhz)

        val omitted = parseStatusJson("""{"is_running": true, "sta_frequency": 0}""")
        assertNotNull(omitted)
        assertFalse(omitted!!.staConnected)
        assertNull(omitted.staFrequencyMhz)
        assertNull(omitted.hostapd11beEnabled)

        val hostapd11beOn = parseStatusJson(
            """{"is_running": true, "band": "5g", "bandwidth_mhz": 160, "frequency": 5220, "channel": 44, "reported_standard": 6, "wifi7_requested": true, "hostapd_11be_enabled": true}""",
        )!!
        assertEquals(true, hostapd11beOn.hostapd11beEnabled)

        val hostapd11beOff = parseStatusJson(
            """{"is_running": true, "band": "5g", "bandwidth_mhz": 160, "frequency": 5220, "channel": 44, "reported_standard": 6, "wifi7_requested": true, "hostapd_11be_enabled": false}""",
        )!!
        assertEquals(false, hostapd11beOff.hostapd11beEnabled)
        assertTrue(hostapd11beOff.differsFromDraft(RadioDraftState(wifiGeneration = WifiGeneration.WIFI_7)))
    }

    @Test fun buildDisableWifiAndRetryCommandDisablesStaAndRespectsEngineSwitch() {
        val stopCmd = "/data/local/tmp/wifi7core stop --lang zh"
        val fiveG160 = RadioDraftState(
            wifiGeneration = WifiGeneration.WIFI_7,
            band = RadioConfig.Band.BAND_5G,
            primaryChannel = 0,
            bandwidthMhz = 160,
            security = RadioConfig.Security.WPA3_SAE,
            ssidBroadcast = true,
        )
        val sameEngine = fiveG160.buildDisableWifiAndRetryCommand(
            languageCode = "zh",
            currentlyRunning = true,
            currentBand = RadioConfig.Band.BAND_5G,
            stopCommand = stopCmd,
        )
        assertTrue(sameEngine.contains("svc wifi disable"))
        assertTrue(sameEngine.contains("Wifi is connected"))
        assertTrue(sameEngine.contains("${fiveG160.buildApplyCommand("zh")} && (cmd wifi set-wifi-enabled enabled"))
        assertTrue(sameEngine.contains("svc wifi enable"))
        assertFalse(sameEngine.contains(stopCmd))

        val crossEngine = fiveG160.selectBand(RadioConfig.Band.BAND_6G).buildDisableWifiAndRetryCommand(
            languageCode = "en",
            currentlyRunning = true,
            currentBand = RadioConfig.Band.BAND_5G,
            stopCommand = stopCmd,
        )
        assertTrue(crossEngine.contains("svc wifi disable"))
        assertTrue(crossEngine.contains("$stopCmd && /data/local/tmp/wifi7core apply --band 6g"))
        assertFalse(crossEngine.contains("cmd wifi set-wifi-enabled enabled"))
    }
}
