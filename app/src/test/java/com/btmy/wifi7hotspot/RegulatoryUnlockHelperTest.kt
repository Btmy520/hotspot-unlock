package com.btmy.wifi7hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegulatoryUnlockHelperTest {

    @Test
    fun parseOutputReadsUnlockedAndLockedRegdomSnapshots() {
        val unlocked = RegulatoryUnlockHelper.parseOutput(
            "some banner\nREGDOM|US|59|1\n",
        )
        assertNotNull(unlocked)
        assertEquals("US", unlocked!!.countryCode)
        assertEquals(59, unlocked.sixGhzReadyChannels)
        assertTrue(unlocked.forcedActive)
        assertTrue(unlocked.isSixGhzUnlocked)
        assertFalse(unlocked.busy)

        val locked = RegulatoryUnlockHelper.parseOutput("REGDOM|CN|0|0")
        assertNotNull(locked)
        assertEquals("CN", locked!!.countryCode)
        assertEquals(0, locked.sixGhzReadyChannels)
        assertFalse(locked.forcedActive)
        assertFalse(locked.isSixGhzUnlocked)

        val unknownCc = RegulatoryUnlockHelper.parseOutput("REGDOM|UNKNOWN|0|0")
        assertNotNull(unknownCc)
        assertNull(unknownCc!!.countryCode)

        assertNull(RegulatoryUnlockHelper.parseOutput(""))
        assertNull(RegulatoryUnlockHelper.parseOutput("REGDOM|US|bad|1"))
    }

    @Test
    fun unlockAndRestoreCommandsIncludeNonPersistentSafetyAndScanTrigger() {
        val unlockCmd = RegulatoryUnlockHelper.buildUnlockClientCommand()
        assertTrue(unlockCmd.contains("cmd wifi force-country-code enabled US"))
        assertTrue(unlockCmd.contains("iw reg set US"))
        assertTrue(unlockCmd.contains("cmd wifi start-scan"))
        assertTrue(unlockCmd.contains("/sys/module/firmware_class/parameters/path"))
        assertTrue(unlockCmd.contains("mount -t tmpfs"))
        assertTrue(unlockCmd.contains("cleanup_mount"))

        val restoreCmd = RegulatoryUnlockHelper.buildRestoreDefaultCommand()
        assertTrue(restoreCmd.contains("cmd wifi force-country-code disabled"))
        assertTrue(restoreCmd.contains("rm -f \"/dev/.hu6g_reg_client_unlocked\""))
    }
}
