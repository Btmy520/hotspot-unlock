package com.btmy.wifi7hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegulatoryUnlockHelperTest {

    @Test
    fun parseOutputReadsUnlockedLockedAndConcurrencyBypassSnapshots() {
        val unlocked = RegulatoryUnlockHelper.parseOutput(
            "some banner\nREGDOM|US|59|1\n",
        )
        assertNotNull(unlocked)
        assertEquals("US", unlocked!!.countryCode)
        assertEquals(59, unlocked.sixGhzReadyChannels)
        assertTrue(unlocked.forcedActive)
        assertTrue(unlocked.isSixGhzUnlocked)
        assertFalse(unlocked.concurrencyBypassActive)
        assertFalse(unlocked.busy)

        val bypassActive = RegulatoryUnlockHelper.parseOutput("REGDOM|US|59|1|1")
        assertNotNull(bypassActive)
        assertTrue(bypassActive!!.concurrencyBypassActive)
        assertTrue(bypassActive.isSixGhzUnlocked)

        val locked = RegulatoryUnlockHelper.parseOutput("REGDOM|CN|0|0|0")
        assertNotNull(locked)
        assertEquals("CN", locked!!.countryCode)
        assertEquals(0, locked.sixGhzReadyChannels)
        assertFalse(locked.forcedActive)
        assertFalse(locked.isSixGhzUnlocked)
        assertFalse(locked.concurrencyBypassActive)

        val unknownCc = RegulatoryUnlockHelper.parseOutput("REGDOM|UNKNOWN|0|0")
        assertNotNull(unknownCc)
        assertNull(unknownCc!!.countryCode)

        assertNull(RegulatoryUnlockHelper.parseOutput(""))
        assertNull(RegulatoryUnlockHelper.parseOutput("REGDOM|US|bad|1"))
    }

    @Test
    fun unlockRestoreAndConcurrencyBypassCommandsPassPosixSyntaxAndSafetyChecks() {
        val unlockCmd = RegulatoryUnlockHelper.buildUnlockClientCommand()
        assertTrue(unlockCmd.contains("/data/local/tmp/wifi7core\" driver-inject --json"))
        assertTrue(unlockCmd.contains("cmd wifi force-country-code enabled US"))
        assertTrue(unlockCmd.contains("iw reg set US"))
        assertTrue(unlockCmd.contains("cmd wifi start-scan"))
        assertFalse("Must not hardcode kiwi_v2 chip name", unlockCmd.contains("kiwi_v2"))
        assertFalse("Must not hardcode peach_v2 chip name", unlockCmd.contains("peach_v2"))
        assertFalse("Must not touch mutable /data INI paths", unlockCmd.contains("/data/vendor/wifi"))

        val restoreCmd = RegulatoryUnlockHelper.buildRestoreDefaultCommand()
        assertTrue(restoreCmd.contains("cmd wifi force-country-code disabled"))
        assertTrue(restoreCmd.contains("rm -f \"/dev/.hu6g_reg_client_unlocked\""))

        val bypassEnable = RegulatoryUnlockHelper.buildSetConcurrencyBypassCommand(true)
        assertTrue(bypassEnable.contains("driver-inject --concurrency-bypass --json"))
        assertTrue(bypassEnable.contains("/dev/.hu6g_concurrency_bypass_ready"))
        assertTrue(bypassEnable.contains("/dev/.hu6g_inject_state"))
        assertTrue(bypassEnable.contains("ensure_wifi_on"))
        assertTrue(bypassEnable.contains("wait_wifi_off"))
        assertFalse("Must never run rmmod -f", bypassEnable.contains("rmmod -f"))

        val bypassDisable = RegulatoryUnlockHelper.buildSetConcurrencyBypassCommand(false)
        assertTrue(bypassDisable.contains("driver-inject --revert --json"))
        assertTrue(bypassDisable.contains("rm -f \"/dev/.hu6g_concurrency_bypass_ready\""))

        val multiBandBody = RegulatoryUnlockHelper.buildEnsureMultiBandDriverBody()
        assertTrue(multiBandBody.contains("driver-inject --concurrency-bypass --json"))
        assertFalse(multiBandBody.contains("kiwi"))
        assertFalse(multiBandBody.contains("peach"))

        val applyPipeline6g = RegulatoryUnlockHelper.buildConcurrencyBypassApplyPipeline(
            applyCommand = "'/data/local/tmp/wifi7core' --lang zh apply --band 6g --width 320",
            isSixGhz = true,
        )
        assertTrue(applyPipeline6g.contains("driver-inject --concurrency-bypass --json"))
        assertTrue(applyPipeline6g.contains("ensure_wifi_on"))
        assertTrue(applyPipeline6g.contains("cmd wifi force-country-code enabled US"))

        val applyPipeline5g = RegulatoryUnlockHelper.buildConcurrencyBypassApplyPipeline(
            applyCommand = "'/data/local/tmp/wifi7core' --lang zh apply --band 5g --width 160",
            isSixGhz = false,
        )
        assertTrue(applyPipeline5g.contains("ensure_wifi_on"))

        val shFile = java.io.File("/bin/sh")
        if (shFile.canExecute()) {
            listOf(
                RegulatoryUnlockHelper.buildProbeCommand(),
                unlockCmd,
                restoreCmd,
                bypassEnable,
                bypassDisable,
                multiBandBody,
                applyPipeline6g,
                applyPipeline5g,
            ).forEach { script ->
                val proc = ProcessBuilder("/bin/sh", "-n", "-c", script)
                    .redirectErrorStream(true)
                    .start()
                val errOut = proc.inputStream.bufferedReader().readText()
                val rc = proc.waitFor()
                assertEquals("POSIX syntax check failed: $errOut", 0, rc)
            }
        }
    }
}
