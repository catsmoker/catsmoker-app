package com.catsmoker.app.platform.permissions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The API-level and flavor support matrix the requirement gate is built on.
 *
 * These are the decisions that used to be scattered `Build.VERSION.SDK_INT` checks inside feature
 * screens, where a missing guard silently locked a working feature (Bluetooth on Android 8-11) or
 * offered a permission the platform does not define.
 */
class RequirementRulesTest {

    @Test
    fun bluetoothIsOnlyARequirementFromAndroid12() {
        assertFalse(RequirementRules.bluetoothRuntimePermissionRequired(27))
        assertFalse(RequirementRules.bluetoothRuntimePermissionRequired(30))
        assertTrue(RequirementRules.bluetoothRuntimePermissionRequired(31))
        assertTrue(RequirementRules.bluetoothRuntimePermissionRequired(34))
    }

    @Test
    fun notificationsBecomeARuntimePermissionAtApi33() {
        assertFalse(RequirementRules.notificationsRuntimePermissionRequired(32))
        assertTrue(RequirementRules.notificationsRuntimePermissionRequired(33))
    }

    @Test
    fun legacyStorageOnlyExistsBelowAndroid11() {
        assertTrue(RequirementRules.legacyStorageSupported(27))
        assertTrue(RequirementRules.legacyStorageSupported(29))
        assertFalse(RequirementRules.legacyStorageSupported(30))
    }

    @Test
    fun allFilesAccessNeedsBothAndroid11AndTheFullFlavor() {
        assertTrue(RequirementRules.allFilesSupported(30, hasAllFilesAccessCapability = true))
        assertTrue(RequirementRules.allFilesSupported(34, hasAllFilesAccessCapability = true))
        // Play has no MANAGE_EXTERNAL_STORAGE declaration, so the row is unsupported there even on
        // a modern OS — it must never be offered as a grant that can never be held.
        assertFalse(RequirementRules.allFilesSupported(34, hasAllFilesAccessCapability = false))
        assertFalse(RequirementRules.allFilesSupported(29, hasAllFilesAccessCapability = true))
    }

    @Test
    fun storageRequirementMatchesTheDeviceAndFlavor() {
        // Android 11+ full: all-files.
        assertEquals(
            AppPermission.ALL_FILES,
            RequirementRules.storageRequirement(33, hasAllFilesAccessCapability = true)
        )
        // Android 11+ playstore: neither channel is available to it, and the cleaner falls back to
        // its privileged channel instead of pretending a grant exists.
        assertEquals(
            null,
            RequirementRules.storageRequirement(33, hasAllFilesAccessCapability = false)
        )
        // Android 8-10: the legacy runtime permission on both flavors.
        assertEquals(
            AppPermission.LEGACY_STORAGE,
            RequirementRules.storageRequirement(29, hasAllFilesAccessCapability = true)
        )
    }

    @Test
    fun onlyGrantedSatisfiesAndVerifyingIsNeitherGrantedNorDenied() {
        assertTrue(RequirementRules.isSatisfied(listOf(AccessStatus.GRANTED)))
        assertTrue(
            RequirementRules.isSatisfied(listOf(AccessStatus.GRANTED, AccessStatus.GRANTED))
        )
        // An empty requirement list is not a satisfied gate: isSatisfied answers about a set.
        assertFalse(RequirementRules.isSatisfied(emptyList()))
        // Denied never satisfies.
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.GRANTED, AccessStatus.DENIED)))
        // A probe still running is not a grant: firing an action on it would run the tool before
        // the OS answered.
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.VERIFYING)))
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.GRANTED, AccessStatus.VERIFYING)))
        // Remaining states cannot satisfy a gate either.
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.UNAVAILABLE)))
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.DISCONNECTED)))
        assertFalse(RequirementRules.isSatisfied(listOf(AccessStatus.UNSUPPORTED)))
    }
}
