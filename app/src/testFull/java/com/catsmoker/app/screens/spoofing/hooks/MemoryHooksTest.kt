package com.catsmoker.app.screens.spoofing.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: pins the fail-closed parsing of the `Settings.Global` switches and the Unity cap
 * normalisation. Only the literal `"1"` written by the app counts as consent.
 */
class MemoryHooksTest {

    @Test
    fun onlyTheExactLiteralOneIsOn() {
        assertTrue(MemoryHooks.parseFlag("1"))
    }

    @Test
    fun zeroNullJunkAndLookalikesAreOff() {
        for (raw in listOf(null, "", "0", "true", "TRUE", "on", "yes", " 1", "1 ", "01", "1\n", "2", "-1")) {
            assertFalse("raw=$raw must be off", MemoryHooks.parseFlag(raw))
        }
    }

    @Test
    fun globalKeysAreDistinctAndPrefixed() {
        for (key in listOf(
            MemoryHooks.UNITY_FPS_ENABLED_KEY,
            MemoryHooks.UNITY_FPS_TARGET_KEY,
            MemoryHooks.UNREAL_HOOK_ENABLED_KEY
        )) {
            assertTrue("$key must be catsmoker_-prefixed", key.startsWith("catsmoker_"))
        }
        val all = listOf(MemoryHooks.UNITY_FPS_ENABLED_KEY, MemoryHooks.UNITY_FPS_TARGET_KEY, MemoryHooks.UNREAL_HOOK_ENABLED_KEY)
        assertEquals(all.size, all.distinct().size)
    }

    @Test
    fun offeredCapsAreExactly90_120AndUnlimited() {
        assertEquals(listOf(90, 120, -1), MemoryHooks.UNITY_FPS_TARGETS)
        assertEquals(120, MemoryHooks.UNITY_FPS_DEFAULT_TARGET)
    }

    @Test
    fun normaliseAcceptsOnlyOfferedCaps() {
        assertEquals(90, MemoryHooks.normalizeUnityFpsTarget(90))
        assertEquals(120, MemoryHooks.normalizeUnityFpsTarget(120))
        assertEquals(-1, MemoryHooks.normalizeUnityFpsTarget(-1))
    }

    @Test
    fun normaliseFallsBackToDefaultForAnythingElse() {
        for (bad in listOf(null, 0, 30, 60, 144, 240, -2, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals("value=$bad", MemoryHooks.UNITY_FPS_DEFAULT_TARGET, MemoryHooks.normalizeUnityFpsTarget(bad))
        }
    }

    @Test
    fun storedTargetStringParsesOnlyOfferedCaps() {
        assertEquals(90, MemoryHooks.parseUnityFpsTarget("90"))
        assertEquals(120, MemoryHooks.parseUnityFpsTarget("120"))
        assertEquals(-1, MemoryHooks.parseUnityFpsTarget("-1"))
    }

    @Test
    fun storedTargetStringJunkFallsBackToDefault() {
        for (bad in listOf(null, "", "0", " 90", "90 ", "abc", "144", "999999999999999999999")) {
            assertEquals("raw=$bad", MemoryHooks.UNITY_FPS_DEFAULT_TARGET, MemoryHooks.parseUnityFpsTarget(bad))
        }
    }

    @Test
    fun activeUniversalHookCountReflectsBothSwitches() {
        assertEquals(0, MemoryHooks.activeUniversalHookCount(false, false))
        assertEquals(1, MemoryHooks.activeUniversalHookCount(true, false))
        assertEquals(1, MemoryHooks.activeUniversalHookCount(false, true))
        assertEquals(2, MemoryHooks.activeUniversalHookCount(true, true))
    }
}
