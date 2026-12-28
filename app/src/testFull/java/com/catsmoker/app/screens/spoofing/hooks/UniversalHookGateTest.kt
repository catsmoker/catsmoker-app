package com.catsmoker.app.screens.spoofing.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: pins the system/OEM/own-package deny list and Safe Mode filtering of the universal engine hooks.
 */
class UniversalHookGateTest {

    private fun targetable(packageName: String, systemFlagged: Boolean? = false, safeModePackages: Set<String> = emptySet()) =
        UniversalHookGate.isTargetable(packageName, systemFlagged, safeModePackages = safeModePackages)

    @Test
    fun ownPackageIsAlwaysBlocked() {
        assertFalse(targetable("com.catsmoker.app", null))
        assertFalse(targetable(UniversalHookGate.OWN_PACKAGE, false))
    }

    @Test
    fun frameworkAndSystemPackagesAreBlockedByPrefix() {
        val blocked = listOf(
            "android",
            "androidx.core",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.google.android.gms",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.nexuslauncher",
            "com.samsung.android.lool",
            "com.sec.android.app.camera",
            "com.oneplus.security",
            "com.coloros.safecenter",
            "com.oplus.appdetail",
            "com.miui.home",
            "com.xiaomi.account",
            "com.huawei.systemmanager",
            "com.hihonor.systemmanager",
            "com.qualcomm.qti.telephonyservice",
            "com.mediatek.ims"
        )
        for (pkg in blocked) {
            assertFalse("$pkg must be blocked", targetable(pkg, null))
            assertFalse("$pkg must stay blocked even if PM says non-system", targetable(pkg, false))
        }
    }

    @Test
    fun neverSpoofListIsBlockedEvenWithoutSystemPrefix() {
        val neverSpoof = listOf(
            "com.bbl.mobilebanking",
            "com.sbi.YONO",
            "com.hdfcbank.payzapp",
            "com.csam.icici.bank.imobile",
            "com.topjohnwu.magisk",
            "me.weishu.kernelsu",
            "me.bmax.apatch",
            "org.lsposed.manager",
            "org.matrix.vector.manager",
            "moe.shizuku.privileged.api"
        )
        for (pkg in neverSpoof) {
            assertFalse("$pkg must be blocked", targetable(pkg, false))
            assertFalse("$pkg must be blocked on unknown PM state", targetable(pkg, null))
        }
    }

    @Test
    fun flagSystemBlocksAnOtherwiseAllowedPackage() {
        assertFalse(targetable("com.example.oemgame", systemFlagged = true))
    }

    @Test
    fun normalGamesAreAllowed() {
        val games = listOf(
            "com.Chillgaming.oneState",
            "com.tencent.mhadv",
            "com.garena.game.mho",
            "com.supercell.clashroyale",
            "com.roblox.client",
            "com.mojang.minecraftpe",
            "com.epicgames.fortnite",
            "jp.konami.pesam"
        )
        for (pkg in games) {
            assertTrue("$pkg must be allowed", targetable(pkg, false))
        }
    }

    @Test
    fun safeModeBlocksUniversalHooksWhileNonSafeGamesPass() {
        val safeMode = setOf("com.Chillgaming.oneState", "com.tencent.mhadv")
        assertFalse("Safe mode package must be blocked", targetable("com.Chillgaming.oneState", false, safeModePackages = safeMode))
        assertFalse("Safe mode package must be blocked", targetable("com.tencent.mhadv", false, safeModePackages = safeMode))
        assertTrue("Non-safe package must pass", targetable("com.supercell.clashroyale", false, safeModePackages = safeMode))
    }

    @Test
    fun parseSafeModePackagesHandlesEdgeCases() {
        val raw = "com.foo.bar, com.baz.qux\n com.foo.bar \n invalid-pkg ,, com.valid.app "
        val parsed = UniversalHookGate.parseSafeModePackages(raw)
        assertEquals(setOf("com.foo.bar", "com.baz.qux", "com.valid.app"), parsed)
        assertEquals(emptySet<String>(), UniversalHookGate.parseSafeModePackages(null))
        assertEquals(emptySet<String>(), UniversalHookGate.parseSafeModePackages(""))
    }

    @Test
    fun failedPackageManagerLookupFallsBackToTheNameGates() {
        assertTrue(targetable("com.supercell.clashroyale", systemFlagged = null))
        assertFalse(targetable("com.android.systemui", systemFlagged = null))
        assertFalse(targetable("com.google.android.gms", systemFlagged = null))
        assertFalse(targetable("com.catsmoker.app", systemFlagged = null))
        assertFalse(targetable("com.topjohnwu.magisk", systemFlagged = null))
    }

    @Test
    fun emptyPackageNameIsRejected() {
        assertFalse(targetable("", null))
    }
}
