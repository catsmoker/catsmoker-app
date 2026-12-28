package com.catsmoker.app.screens.spoofing.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: pins the system/OEM/own-package deny list of the universal engine hooks
 * ([XposedModule.universalHookTargetable] delegates here).
 */
class UniversalHookGateTest {

    private fun targetable(packageName: String, systemFlagged: Boolean? = false) =
        UniversalHookGate.isTargetable(packageName, systemFlagged)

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
    fun failedPackageManagerLookupFallsBackToTheNameGates() {
        // systemFlagged = null means the PM lookup failed: normal games pass, denied names do not.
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
