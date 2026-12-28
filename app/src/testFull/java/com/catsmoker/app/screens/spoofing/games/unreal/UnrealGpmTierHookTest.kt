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
 *
 * Both Unreal host descriptors are pinned: UE5/stock builds use `com.epicgames.unreal.GameActivity`
 * and built UE4 projects (Delta Force Mobile, `com.proxima.dfm`) use
 * `com.epicgames.ue4.GameActivity`.
 */
class UnrealGpmTierHookTest {

    private fun shape(name: String, returnsInt: Boolean = true, intArgCount: Int = 1) =
        UnrealGpmThunkPolicy.ThunkShape(name, returnsInt, intArgCount)

    // ------------------------------------------------------------------ host class constants

    @Test
    fun gameActivityConstantMatchesStockUnrealHost() {
        assertEquals("com.epicgames.unreal.GameActivity", UNREAL_GAME_ACTIVITY)
    }

    @Test
    fun ue4GameActivityConstantMatchesBuiltUe4Host() {
        assertEquals("com.epicgames.ue4.GameActivity", UNREAL_UE4_GAME_ACTIVITY)
    }

    @Test
    fun bothHostsAreProbedUe5First() {
        assertEquals(
            listOf("com.epicgames.unreal.GameActivity", "com.epicgames.ue4.GameActivity"),
            UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES
        )
    }

    // ------------------------------------------------------------------ host resolution

    @Test
    fun choosesUe5HostWhenBothArePresent() {
        assertEquals(
            "com.epicgames.unreal.GameActivity",
            UnrealGpmThunkPolicy.chooseHostClass(
                listOf("com.epicgames.unreal.GameActivity", "com.epicgames.ue4.GameActivity")
            )
        )
    }

    @Test
    fun choosesUe4HostWhenOnlyUe4IsPresent() {
        assertEquals(
            "com.epicgames.ue4.GameActivity",
            UnrealGpmThunkPolicy.chooseHostClass(listOf("com.epicgames.ue4.GameActivity"))
        )
    }

    @Test
    fun missingBothHostsIsACleanNullChoice() {
        assertNull(UnrealGpmThunkPolicy.chooseHostClass(emptyList()))
        assertNull(UnrealGpmThunkPolicy.chooseHostClass(listOf("com.example.OtherActivity")))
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

    @Test
    fun setTargetFramerateIsDeliberatelyNotASetter() {
        assertEquals("AndroidThunkJava_setTargetFramerate", UnrealGpmThunkPolicy.SET_TARGET_FRAMERATE)
        assertNull(UnrealGpmThunkPolicy.forcedTierForSetter(UnrealGpmThunkPolicy.SET_TARGET_FRAMERATE))
        assertNull(UnrealGpmThunkPolicy.setterArgIndex(UnrealGpmThunkPolicy.SET_TARGET_FRAMERATE))
    }

    @Test
    fun bothTierSettersRewriteArgumentSlotZero() {
        assertEquals(0, UnrealGpmThunkPolicy.setterArgIndex("AndroidThunkJava_setDeviceLevel"))
        assertEquals(0, UnrealGpmThunkPolicy.setterArgIndex("AndroidThunkJava_setQuality"))
        assertNull(UnrealGpmThunkPolicy.setterArgIndex("unrelatedMethod"))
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
    fun ue4ThunkSetPlansGettersAndBothSetters() {
        // The exact method shapes verified on Delta Force Mobile's
        // com.epicgames.ue4.GameActivity: two String args on the getters, (I) / (II) setters.
        val plan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = listOf(
                shape("AndroidThunkJava_getDeviceLevelByQcc", returnsInt = true, intArgCount = 0),
                shape("AndroidThunkJava_getDeviceLevelByString", returnsInt = true, intArgCount = 0),
                shape("AndroidThunkJava_getDeviceLevelSyncFromServerByQcc", returnsInt = true, intArgCount = 0),
                shape("AndroidThunkJava_setDeviceLevel", returnsInt = false, intArgCount = 1),
                shape("AndroidThunkJava_setQuality", returnsInt = false, intArgCount = 2),
                shape("AndroidThunkJava_setTargetFramerate", returnsInt = false, intArgCount = 1),
                shape("onCreate", returnsInt = false, intArgCount = 0)
            )
        )
        assertFalse(plan.abort)
        assertEquals(
            setOf(
                "AndroidThunkJava_getDeviceLevelByQcc",
                "AndroidThunkJava_getDeviceLevelByString",
                "AndroidThunkJava_getDeviceLevelSyncFromServerByQcc"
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
        // setTargetFramerate is present on the class but never planned for hooking.
        assertFalse(plan.setters.containsKey("AndroidThunkJava_setTargetFramerate"))
        assertFalse(plan.getters.contains("AndroidThunkJava_setTargetFramerate"))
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
    fun setDeviceLevelTierSlotIsForcedToSix() {
        val args = arrayOf<Any?>(2)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 6))
        assertEquals(6, args[0])
    }

    @Test
    fun setQualityTwoArgSignatureOnlyRewritesTheTierSlot() {
        // setQuality(II): the first int is the quality tier, the second is unverified and must
        // survive untouched.
        val args = arrayOf<Any?>(1, 42)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7, 0))
        assertEquals(7, args[0])
        assertEquals(42, args[1])
    }

    @Test
    fun setQualityWithNonIntSecondArgumentLeavesItAlone() {
        val args = arrayOf<Any?>(1, "preserve-me")
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7))
        assertEquals(7, args[0])
        assertEquals("preserve-me", args[1])
    }

    @Test
    fun nonDefaultArgIndexRewritesOnlyThatSlot() {
        val args = arrayOf<Any?>(1, 2, 3)
        assertTrue(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7, 1))
        assertEquals(1, args[0])
        assertEquals(7, args[1])
        assertEquals(3, args[2])
    }

    @Test
    fun setterWithNoIntAtTierSlotReportsNoChange() {
        val args = arrayOf<Any?>("x", true, null)
        assertFalse(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7))
        assertEquals("x", args[0])
        assertEquals(true, args[1])
        assertNull(args[2])
    }

    @Test
    fun outOfRangeArgIndexIsANoOp() {
        val args = arrayOf<Any?>(1)
        assertFalse(UnrealGpmThunkPolicy.rewriteSetterArgs(args, 7, 5))
        assertEquals(1, args[0])
    }
}
