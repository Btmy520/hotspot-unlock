package com.btmy.wifi7hotspot

import androidx.compose.ui.graphics.luminance
import com.btmy.wifi7hotspot.ui.components.TerminalPalette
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

    @Test fun clearResetsEntriesAndOptionallySeedsReadyNotice() {
        val buffer = TerminalLogBuffer(clock = { "11:22:33" })
        buffer.append("first line")
        val cleared = buffer.clear("[Ready] Logs cleared")
        assertEquals(1, cleared.size)
        assertEquals(TerminalLogLevel.SUCCESS, cleared[0].level)
        assertEquals("[11:22:33] [Ready] Logs cleared", cleared[0].toPlainLine())
    }

    @Test fun terminalPaletteMeetsWcagAaaContrast() {
        val bgLum = TerminalPalette.background.luminance()
        val foregrounds = mapOf(
            "timestamp" to TerminalPalette.timestamp,
            "info" to TerminalPalette.info,
            "command" to TerminalPalette.command,
            "success" to TerminalPalette.success,
            "warn" to TerminalPalette.warn,
            "error" to TerminalPalette.error,
        )
        foregrounds.forEach { (name, fg) ->
            assertEquals("$name must be opaque", 1f, fg.alpha, 0f)
            val ratio = (fg.luminance() + 0.05f) / (bgLum + 0.05f)
            assertTrue("Terminal $name contrast $ratio < 7.0:1", ratio >= 7.0f)
        }
        val headerRatio = (TerminalPalette.headerLabel.luminance() + 0.05f) /
            (TerminalPalette.headerBar.luminance() + 0.05f)
        assertTrue("Terminal headerLabel contrast $headerRatio < 7.0:1", headerRatio >= 7.0f)
        val liveRatio = (TerminalPalette.liveBadgeText.luminance() + 0.05f) /
            (TerminalPalette.liveBadgeBg.luminance() + 0.05f)
        assertTrue("Terminal liveBadge contrast $liveRatio < 7.0:1", liveRatio >= 7.0f)
    }
}
