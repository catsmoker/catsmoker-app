package com.catsmoker.app.screens.spoofing.state

import com.catsmoker.app.screens.spoofing.state.SpoofMethodConflict.MagiskModuleStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoofMethodConflictTest {

    @Test
    fun conflictRequiresInstalledMagiskModuleAndEnabledOrLoadedVector() {
        assertTrue(SpoofMethodConflict.isConflict(true, false, MagiskModuleStatus.INSTALLED))
        assertTrue(SpoofMethodConflict.isConflict(null, true, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.isConflict(null, false, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.isConflict(false, true, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.isConflict(true, true, MagiskModuleStatus.DISABLED))
        assertFalse(SpoofMethodConflict.isConflict(true, true, MagiskModuleStatus.ABSENT))
        assertFalse(SpoofMethodConflict.isConflict(true, true, MagiskModuleStatus.UNKNOWN))
    }

    @Test
    fun autoDisableOnlyTargetsAnEnabledVectorRowWithInstalledMagiskModule() {
        assertTrue(SpoofMethodConflict.shouldDisableVector(true, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.shouldDisableVector(false, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.shouldDisableVector(null, MagiskModuleStatus.INSTALLED))
        assertFalse(SpoofMethodConflict.shouldDisableVector(true, MagiskModuleStatus.DISABLED))
        assertFalse(SpoofMethodConflict.shouldDisableVector(true, MagiskModuleStatus.UNKNOWN))
    }

    @Test
    fun magiskStatusNeverTreatsUnknownPrivilegeAsAbsent() {
        assertEquals(
            MagiskModuleStatus.UNKNOWN,
            SpoofMethodConflict.parseMagiskModuleStatus(
                hasPrivilege = false,
                dirExists = false,
                disableExists = false
            )
        )
        assertEquals(
            MagiskModuleStatus.ABSENT,
            SpoofMethodConflict.parseMagiskModuleStatus(
                hasPrivilege = true,
                dirExists = false,
                disableExists = false
            )
        )
        assertEquals(
            MagiskModuleStatus.DISABLED,
            SpoofMethodConflict.parseMagiskModuleStatus(
                hasPrivilege = true,
                dirExists = true,
                disableExists = true
            )
        )
        assertEquals(
            MagiskModuleStatus.INSTALLED,
            SpoofMethodConflict.parseMagiskModuleStatus(
                hasPrivilege = true,
                dirExists = true,
                disableExists = false
            )
        )
    }
}
