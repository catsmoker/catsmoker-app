package com.catsmoker.app.screens.spoofing.games.unreal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: pins the pure thunk matching and rewrite rules of the Unreal GPM/PerfSight hook.
 *
 * These thunks are Tencent GPM/PerfSight-specific, not stock Unreal: a class with none of them
 * produces an empty plan and the hook cleanly aborts without installing anything.
 */
class UnrealGpmTierHookTest {

    private fun shape(name: String, returnsInt: Boolean = true, intArgCount: Int = 1) =
        UnrealGpmThunkPolicy.ThunkShape(name, returnsInt, intArgCount)

    @Test
    fun gameActivityConstantMatchesStockUnrealHost() {
        assertEquals("com.epicgames.unreal.GameActivity", UNREAL_GAME_ACTIVITY)
    }

    // ------------------------------------------------------------------ name matching

    @Test
    fun deviceLevelGettersAreMatchedByPrefix() {
        assertTrue(UnrealGpmThunkPolicy.isDeviceLevelGetter("AndroidThunkJava_getDeviceLevel"))
        assertTrue(UnrealGpmThunkPolicy.isDeviceLevelGetter("AndroidThunkJava_getDeviceLevelByQcc"))
        assertTrue(UnrealGpmThunkPolicy.isDeviceLevelGetter("AndroidThunkJava_getDeviceLevelByString"))
        assertTrue(UnrealGpmThunkPolicy.isDeviceLevelGetter("AndroidThunkJava_getDeviceLevelSyncFromServerByQcc"))
    }

    @Test
    fun nonGetterNamesAreNotMatched() {
        assertFalse(UnrealGpmThunkPolicy.isDeviceLevelGetter("AndroidThunkJava_setDeviceLevel"))
        assertFalse(UnrealGpmThunkPolicy.isDeviceLevelGetter("getDeviceLevel"))
        assertFalse(UnrealGpmThunkPolicy.isDeviceLevelGetter("androidthunkjava_getDeviceLevel"))
        assertFalse(UnrealGpmThunkPolicy.isDeviceLevelGetter("getDeviceLevelByQcc"))
        assertFalse(UnrealGpmThunkPolicy.isDeviceLevelGetter(""))
    }

    @Test
    fun onlyTheTwoKnownSettersAreMatchedWithTheirTiers() {
        assertEquals(6, UnrealGpmThunkPolicy.forcedTierForSetter("AndroidThunkJava_setDeviceLevel"))
        assertEquals(7, UnrealGpmThunkPolicy.forcedTierForSetter("AndroidThunkJava_setQuality"))
        assertNull(UnrealGpmThunkPolicy.forcedTierForSetter("AndroidThunkJava_getDeviceLevelByQcc"))
        assertNull(UnrealGpmThunkPolicy.forcedTierForSetter("AndroidThunkJava_setDeviceLevel2"))
        assertNull(UnrealGpmThunkPolicy.forcedTierForSetter("setQuality"))
        assertNull(UnrealGpmThunkPolicy.forcedTierForSetter(""))
    }

    // ------------------------------------------------------------------------- planning

    @Test
    fun missingGameActivityIsACleanAbort() {
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = false,
            methods = listOf(shape("AndroidThunkJava_getDeviceLevelByQcc"))
        )
        assertTrue(plan.abort)
        assertTrue(plan.getters.isEmpty())
        assertTrue(plan.setters.isEmpty())
    }

    @Test
    fun vanillaUnrealWithNoThunksPlansNothingToHook() {
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = listOf(
                shape("onCreate", returnsInt = false, intArgCount = 0),
                shape("AndroidThunkJava_ShowConsoleWindow", returnsInt = false, intArgCount = 0),
                shape("AndroidThunkJava_KeepScreenOn", returnsInt = false, intArgCount = 0)
            )
        )
        assertFalse(plan.abort)
        assertTrue(plan.getters.isEmpty())
        assertTrue(plan.setters.isEmpty())
    }

    @Test
    fun planCollectsIntReturningGettersAndBothSetters() {
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = listOf(
                shape("AndroidThunkJava_getDeviceLevelByQcc", returnsInt = true, intArgCount = 0),
                shape("AndroidThunkJava_getDeviceLevelByString", returnsInt = true, intArgCount = 0),
                shape("AndroidThunkJava_setDeviceLevel", returnsInt = false, intArgCount = 1),
                shape("AndroidThunkJava_setQuality", returnsInt = false, intArgCount = 1),
                shape("unrelatedMethod", returnsInt = true, intArgCount = 1)
            )
        )
        assertFalse(plan.abort)
        assertEquals(
            setOf(
                "AndroidThunkJava_getDeviceLevelByQcc",
                "AndroidThunkJava_getDeviceLevelByString"
            ),
            plan.getters
        )
        assertEquals(
            mapOf(
                "AndroidThunkJava_setDeviceLevel" to 6,
                "AndroidThunkJava_setQuality" to 7
            ),
            plan.setters
        )
    }

    @Test
    fun stringReturningGetterOverloadIsNotCountedOrRewritten() {
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = listOf(shape("AndroidThunkJava_getDeviceLevelByString", returnsInt = false, intArgCount = 0))
        )
        assertFalse(plan.abort)
        assertTrue(plan.getters.isEmpty())
        assertTrue(plan.setters.isEmpty())
    }

    @Test
    fun setterWithoutIntArgumentIsNotCounted() {
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = listOf(
                shape("AndroidThunkJava_setDeviceLevel", returnsInt = false, intArgCount = 0),
                shape("AndroidThunkJava_setQuality", returnsInt = false, intArgCount = 0)
            )
        )
        assertTrue(plan.setters.isEmpty())
    }

    // ------------------------------------------------------------------------ rewriting

    @Test
    fun getterResultIsForcedToTopDeviceLevel() {
        assertEquals(6, UnrealGpmThunkPolicy.rewriteGetterResult(0))
        assertEquals(6, UnrealGpmThunkPolicy.rewriteGetterResult(2))
        assertEquals(6, UnrealGpmThunkPolicy.rewriteGetterResult(-1))
        assertEquals(6, UnrealGpmThunkPolicy.rewriteGetterResult(7))
    }

    @Test
    fun nonIntGetterResultsAreLeftUntouched() {
        assertEquals("5", UnrealGpmThunkPolicy.rewriteGetterResult("5"))
        assertNull(UnrealGpmThunkPolicy.rewriteGetterResult(null))
        assertEquals(5L, UnrealGpmThunkPolicy.rewriteGetterResult(5L))
        assertEquals(false, UnrealGpmThunkPolicy.rewriteGetterResult(false))
    }

    @Test
    fun setterIntArgumentIsForcedToItsTier() {
        val args = arrayOf<Any?>(2)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 6))
        assertEquals(6, args[0])

        val quality = arrayOf<Any?>(1)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(quality, 7))
        assertEquals(7, quality[0])
    }

    @Test
    fun setterLeavesNonIntArgumentsAloneAndRewritesEveryIntArg() {
        val args = arrayOf<Any?>("hello", 2, 3L, 1)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7))
        assertEquals("hello", args[0])
        assertEquals(7, args[1])
        assertEquals(3L, args[2])
        assertEquals(7, args[3])
    }

    @Test
    fun setterWithNoIntArgumentReportsNoChange() {
        val args = arrayOf<Any?>("x", true, null)
        assertFalse(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7))
        assertEquals("x", args[0])
        assertEquals(true, args[1])
        assertNull(args[2])
    }
}
