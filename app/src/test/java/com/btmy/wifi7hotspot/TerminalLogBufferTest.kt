package com.btmy.wifi7hotspot

import androidx.compose.ui.graphics.luminance
import com.btmy.wifi7hotspot.ui.components.terminalLevelColor
import com.btmy.wifi7hotspot.ui.theme.BrandDarkColors
import com.btmy.wifi7hotspot.ui.theme.BrandLightColors
import com.btmy.wifi7hotspot.ui.theme.statusColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalLogBufferTest {

    @Test fun ringBufferCapsEntriesAndKeepsNewestLines() {
        var tick = 0
        val buffer = TerminalLogBuffer(maxEntries = 3, clock = { "12:00:0${tick++}" })
        buffer.append("line 1")
        buffer.append("line 2\r\nline 3\n\n   \nline 4")

        val snap = buffer.snapshot()
        assertEquals(3, snap.size)
        assertEquals(listOf("line 2", "line 3", "line 4"), snap.map { it.message })
        assertEquals(listOf(2L, 3L, 4L), snap.map { it.id })
    }

    @Test fun redactsCredentialsAcrossCliJsonAndConfigFormats() {
        val cliRedacted = TerminalLogBuffer.redactTerminalLine(
            "/data/local/tmp/wifi7core apply --passphrase 'SuperSecret 123' --psk=deadbeef --band 5g",
        )
        assertFalse(cliRedacted.contains("SuperSecret"))
        assertFalse(cliRedacted.contains("deadbeef"))
        assertTrue(cliRedacted.contains("--passphrase [REDACTED]"))
        assertTrue(cliRedacted.contains("--psk=[REDACTED]"))
        assertTrue(cliRedacted.contains("--band 5g"))

        val jsonRedacted = TerminalLogBuffer.redactTerminalLine(
            """{"ssid":"TestNet","passphrase":"MyWifiPass!","preSharedKey":"Key999"}""",
        )
        assertFalse(jsonRedacted.contains("MyWifiPass"))
        assertFalse(jsonRedacted.contains("Key999"))
        assertTrue(jsonRedacted.contains(""""passphrase":"[REDACTED]""""))
        assertTrue(jsonRedacted.contains(""""preSharedKey":"[REDACTED]""""))

        val kvRedacted = TerminalLogBuffer.redactTerminalLine(
            "wpa_passphrase=TopSecretValue sae_password=\"QuotedPass\"",
        )
        assertFalse(kvRedacted.contains("TopSecretValue"))
        assertFalse(kvRedacted.contains("QuotedPass"))
        assertTrue(kvRedacted.contains("wpa_passphrase=[REDACTED]"))
        assertTrue(kvRedacted.contains("sae_password=[REDACTED]"))
    }

    @Test fun stripsAnsiSequencesAndBoundsHugeLines() {
        val cleaned = TerminalLogBuffer.redactTerminalLine("\u001B[32m[OK] Ready\u001B[0m")
        assertEquals("[OK] Ready", cleaned)

        val huge = "x".repeat(800)
        val bounded = TerminalLogBuffer.redactTerminalLine(huge)
        assertEquals(512, bounded.length)
        assertTrue(bounded.endsWith("…"))
    }

    @Test fun classifiesSemanticLogLevels() {
        assertEquals(TerminalLogLevel.COMMAND, TerminalLogBuffer.classifyTerminalLogLevel("$ wifi7core status"))
        assertEquals(TerminalLogLevel.SUCCESS, TerminalLogBuffer.classifyTerminalLogLevel("[OK] Done"))
        assertEquals(TerminalLogLevel.SUCCESS, TerminalLogBuffer.classifyTerminalLogLevel("[Ready] Engine ready"))
        assertEquals(TerminalLogLevel.ERROR, TerminalLogBuffer.classifyTerminalLogLevel("[!] Apply failed"))
        assertEquals(TerminalLogLevel.ERROR, TerminalLogBuffer.classifyTerminalLogLevel("ERR_ROOT_REQUIRED"))
        assertEquals(TerminalLogLevel.ERROR, TerminalLogBuffer.classifyTerminalLogLevel("命令执行失败"))
        assertEquals(TerminalLogLevel.WARN, TerminalLogBuffer.classifyTerminalLogLevel("[WARN] Fallback channel"))
        assertEquals(TerminalLogLevel.INFO, TerminalLogBuffer.classifyTerminalLogLevel("[*] Probing status..."))
    }

    @Test fun summarizesMultilineScriptsAndRedactsExport() {
        val multiLineScript = """
            set -e
            touch /dev/.hu6g_bypass_sta_ap
            /data/local/tmp/wifi7core apply --band 6g --width 320 --passphrase secretpass
        """.trimIndent()
        val summary = TerminalLogBuffer.formatCommandLine(multiLineScript)
        assertFalse(summary.contains("secretpass"))
        assertTrue(summary.startsWith("$ /data/local/tmp/wifi7core apply --band 6g"))
        assertTrue(summary.contains("[REDACTED]"))
        assertTrue(summary.endsWith("(+2 lines)"))

        val exported = TerminalLogBuffer.exportPlainText(
            listOf(
                TerminalLogEntry(1L, "10:00:00", TerminalLogLevel.INFO, "password=leaked"),
            ),
        )
        assertEquals("[10:00:00] password=[REDACTED]", exported)
    }

    @Test fun buildsSanitizedExportFileNamesAndDocuments() {
        val logName = TerminalLogBuffer.buildExportFileName(TerminalExportFormat.LOG, 0L)
        val txtName = TerminalLogBuffer.buildExportFileName(TerminalExportFormat.TXT, 0L)
        assertTrue(logName.startsWith("hotspot-console-") && logName.endsWith(".log"))
        assertTrue(txtName.startsWith("hotspot-console-") && txtName.endsWith(".txt"))
        assertEquals("application/octet-stream", TerminalExportFormat.LOG.mimeType)
        assertEquals("text/plain", TerminalExportFormat.TXT.mimeType)

        val doc = TerminalLogBuffer.buildExportDocument(
            entries = listOf(
                TerminalLogEntry(1L, "08:00:00", TerminalLogLevel.COMMAND, "$ wifi7core probe-6g"),
                TerminalLogEntry(2L, "08:00:01", TerminalLogLevel.INFO, "sae_password=SuperSecret999"),
            ),
            deviceModel = "PHY120",
            sdkInt = 35,
            exportedAt = "2026-12-08 08:00:05",
        )
        assertTrue(doc.contains("# Exported: 2026-12-08 08:00:05"))
        assertTrue(doc.contains("# Device: PHY120 (API 35)"))
        assertTrue(doc.contains("# Lines: 2"))
        assertTrue(doc.contains("[08:00:00] $ wifi7core probe-6g"))
        assertTrue(doc.contains("[08:00:01] sae_password=[REDACTED]"))
        assertFalse(doc.contains("SuperSecret999"))
        assertFalse(doc.contains("# Security:"))
        assertTrue(doc.endsWith("\n"))
    }

    @Test fun clearResetsEntriesAndOptionallySeedsReadyNotice() {
        val buffer = TerminalLogBuffer(clock = { "11:22:33" })
        buffer.append("first line")
        val cleared = buffer.clear("[Ready] Logs cleared")
        assertEquals(1, cleared.size)
        assertEquals(TerminalLogLevel.SUCCESS, cleared[0].level)
        assertEquals("[11:22:33] [Ready] Logs cleared", cleared[0].toPlainLine())
    }

    @Test fun terminalLevelColorsMeetContrastInLightAndDarkModes() {
        listOf(false to BrandLightColors, true to BrandDarkColors).forEach { (dark, scheme) ->
            val status = statusColors(dark, scheme)
            val bgLum = scheme.surfaceContainerLowest.luminance()
            TerminalLogLevel.entries.forEach { level ->
                val fg = terminalLevelColor(level, scheme, status)
                assertEquals("$dark/$level must be opaque", 1f, fg.alpha, 0f)
                val lumPair = listOf(fg.luminance(), bgLum).sorted()
                val ratio = (lumPair[1] + 0.05f) / (lumPair[0] + 0.05f)
                assertTrue("Terminal $dark/$level contrast $ratio < 4.5:1", ratio >= 4.5f)
            }
        }
    }

    @Test fun resolvesInteractiveTerminalCommandShortcuts() {
        assertEquals(ResolvedTerminalCommand.Empty, TerminalLogBuffer.resolveTerminalCommand("   "))
        assertEquals(ResolvedTerminalCommand.Clear, TerminalLogBuffer.resolveTerminalCommand("CLEAR"))
        assertEquals(
            ResolvedTerminalCommand.Execute("/data/local/tmp/wifi7core"),
            TerminalLogBuffer.resolveTerminalCommand("wifi7core"),
        )
        assertEquals(
            ResolvedTerminalCommand.Execute("/data/local/tmp/wifi7core status --json"),
            TerminalLogBuffer.resolveTerminalCommand("  wifi7core status --json  "),
        )
        assertEquals(
            ResolvedTerminalCommand.Execute("iw dev"),
            TerminalLogBuffer.resolveTerminalCommand("iw dev"),
        )
        assertTrue(TerminalLogBuffer.COMMON_TERMINAL_COMMANDS.isNotEmpty())
        TerminalLogBuffer.COMMON_TERMINAL_COMMANDS.forEach { preset ->
            assertTrue(
                "Preset '$preset' must resolve to Execute",
                TerminalLogBuffer.resolveTerminalCommand(preset) is ResolvedTerminalCommand.Execute,
            )
        }

        // Built-in one-tap diagnostic probes respect Root vs non-Root privilege gating.
        val diag5g = TerminalLogBuffer.resolveTerminalCommand("diag-5g") as ResolvedTerminalCommand.Execute
        assertFalse(diag5g.requiresRoot)
        assertTrue(diag5g.shellCommand.contains("ro.product.model"))
        assertTrue(diag5g.shellCommand.contains("dumpsys wifi"))
        assertTrue(diag5g.shellCommand.contains("grep -v \"^Resource Name:\""))
        assertTrue(diag5g.shellCommand.contains("dumpsys tethering"))
        assertTrue(diag5g.shellCommand.contains("logcat -d"))
        assertTrue(diag5g.shellCommand.contains("tail -n 25"))
        assertTrue(diag5g.displayLabel!!.contains("diag-5g"))

        val diag6g = TerminalLogBuffer.resolveTerminalCommand("DIAG-6G") as ResolvedTerminalCommand.Execute
        assertTrue(diag6g.requiresRoot)
        assertTrue(diag6g.shellCommand.contains("/data/local/tmp/wifi7core probe-6g"))
        assertTrue(diag6g.shellCommand.contains("WCNSS_qcom_cfg.ini"))
        assertFalse("diag-6g must not hardcode kiwi|peach chip names", diag6g.shellCommand.contains("kiwi|peach"))
        assertTrue(diag6g.shellCommand.contains("hostapd_cli"))
        assertTrue(diag6g.shellCommand.contains("getenforce"))
        assertTrue(diag6g.shellCommand.contains("bdwlan*"))
        assertTrue(diag6g.shellCommand.contains("iw phy"))

        val diagIni = TerminalLogBuffer.resolveTerminalCommand("diag-ini") as ResolvedTerminalCommand.Execute
        assertTrue(diagIni.requiresRoot)
        assertTrue(diagIni.shellCommand.contains("BandCapability"))
        assertTrue(diagIni.shellCommand.contains("gChannelBondingMode24GHz"))
        assertTrue(diagIni.shellCommand.contains("override_ht20_40_24g"))
        assertTrue(diagIni.shellCommand.contains("gEnableApOBSSProt"))

        // Non-Root command presets hide Root-only telemetry and 6G probe commands.
        assertFalse(TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot = false).contains("wifi7core clients --json"))
        assertFalse(TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot = false).contains("wifi7core probe-6g"))
        assertTrue(TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot = true).contains("wifi7core clients --json"))
        assertTrue(TerminalLogBuffer.commonCommandsForPrivilege(canUseRoot = true).contains("wifi7core probe-6g"))
    }
}
