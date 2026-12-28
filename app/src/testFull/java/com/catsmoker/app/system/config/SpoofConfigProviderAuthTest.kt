package com.catsmoker.app.system.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoofConfigProviderAuthTest {

    @Test
    fun explicitPackageMustBelongToCallingUid() {
        val uidPackages = setOf("com.game.a", "com.game.b")
        assertEquals("com.game.b", resolvePackageNameForUid(uidPackages, "com.game.a", "com.game.b"))
        assertNull(resolvePackageNameForUid(uidPackages, "com.game.a", "com.evil"))
    }

    @Test
    fun callingPackageMustBelongToCallingUid() {
        val uidPackages = setOf("com.game.a")
        assertEquals("com.game.a", resolvePackageNameForUid(uidPackages, "com.game.a", null))
        assertNull(resolvePackageNameForUid(uidPackages, "com.evil", null))
        assertNull(resolvePackageNameForUid(uidPackages, null, null))
    }

    @Test
    fun failedOrEmptyUidLookupFailsClosed() {
        assertNull(resolvePackageNameForUid(emptySet(), "com.game.a", "com.game.a"))
        assertNull(resolvePackageNameForUid(emptySet(), "com.game.a", null))
    }

    @Test
    fun ownUidKeepsPreviewBranch() {
        assertEquals("com.preview", resolvePackageNameForTest(
            callingUid = 1000,
            callingPackage = null,
            explicitPackage = "com.preview",
            ourUid = 1000,
            ourPackageName = "com.catsmoker.app",
            packageManager = null
        ))
        assertEquals("com.catsmoker.app", resolvePackageNameForTest(
            callingUid = 1000,
            callingPackage = null,
            explicitPackage = null,
            ourUid = 1000,
            ourPackageName = "com.catsmoker.app",
            packageManager = null
        ))
    }

    @Test
    fun moduleApkOnlyForOwnUidOrAssignedCaller() {
        assertTrue(isModuleApkCallerAuthorized(1000, 1000, emptySet()) { false })
        assertFalse(isModuleApkCallerAuthorized(2000, 1000, emptySet()) { true })
        assertFalse(isModuleApkCallerAuthorized(2000, 1000, setOf("com.evil")) { false })
        assertTrue(
            isModuleApkCallerAuthorized(2000, 1000, setOf("com.game")) { it == "com.game" }
        )
    }

    @Test
    fun universalHookAuthorizesTargetableCallerWithoutAssignedProfile() {
        assertTrue(
            isModuleApkCallerAuthorized(
                callingUid = 2000,
                ourUid = 1000,
                callerPackages = setOf("com.game"),
                universalHookEnabled = true,
                isTargetable = { it == "com.game" },
                hasAssignedProfile = { false }
            )
        )
        assertFalse(
            isModuleApkCallerAuthorized(
                callingUid = 2000,
                ourUid = 1000,
                callerPackages = setOf("com.game"),
                universalHookEnabled = false,
                isTargetable = { it == "com.game" },
                hasAssignedProfile = { false }
            )
        )
        assertFalse(
            isModuleApkCallerAuthorized(
                callingUid = 2000,
                ourUid = 1000,
                callerPackages = setOf("com.system"),
                universalHookEnabled = true,
                isTargetable = { false },
                hasAssignedProfile = { false }
            )
        )
        assertFalse(
            isModuleApkCallerAuthorized(
                callingUid = 2000,
                ourUid = 1000,
                callerPackages = emptySet(),
                universalHookEnabled = true,
                isTargetable = { true },
                hasAssignedProfile = { true }
            )
        )
    }

    @Test
    fun foreignCallerWithNoPackageManagerFailsClosed() {
        assertNull(resolvePackageNameForTest(
            callingUid = 2000,
            callingPackage = "com.game.a",
            explicitPackage = "com.game.a",
            ourUid = 1000,
            ourPackageName = "com.catsmoker.app",
            packageManager = null
        ))
    }
}
