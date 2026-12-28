package com.catsmoker.app.screens.spoofing.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: pins the pure target/raise rules of [UnityFrameRateDelivery] on the JVM.
 *
 * The Android/native path (bridge load, il2cpp probe, icall call) is device-only; these tests
 * lock the arithmetic that decides which ceiling is attempted and when the setter may be called.
 */
class UnityFrameRateDeliveryTest {

    // ---------------------------------------------------------------- target resolution

    @Test
    fun chosenCapsBelowPanelPeakAreKept() {
        assertEquals(90, UnityFrameRatePolicy.resolveTarget(90, 120))
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(120, 144))
        assertEquals(60, UnityFrameRatePolicy.resolveTarget(60, 90))
    }

    @Test
    fun chosenCapAbovePanelPeakIsClampedToThePeak() {
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(144, 120))
        assertEquals(90, UnityFrameRatePolicy.resolveTarget(120, 90))
        assertEquals(60, UnityFrameRatePolicy.resolveTarget(90, 60))
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(Int.MAX_VALUE, 120))
    }

    @Test
    fun exactPeakIsUnchanged() {
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(120, 120))
        assertEquals(90, UnityFrameRatePolicy.resolveTarget(90, 90))
    }

    @Test
    fun unlimitedMinusOneResolvesToPanelPeak() {
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(MemoryHooks.UNITY_FPS_UNLIMITED, 120))
        assertEquals(90, UnityFrameRatePolicy.resolveTarget(-1, 90))
    }

    @Test
    fun panelPeakSentinelZeroResolvesToPanelPeak() {
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(MemoryHooks.UNITY_FPS_PANEL_PEAK, 120))
    }

    @Test
    fun otherNonPositiveRequestsAreTreatedAsNoExplicitCap() {
        // Invalid values can never reach schedule() through the UI (normalizeUnityFpsTarget
        // rejects them), but the policy must still answer honestly: the panel is the ceiling.
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(-5, 120))
        assertEquals(120, UnityFrameRatePolicy.resolveTarget(Int.MIN_VALUE, 120))
    }

    @Test
    fun unreadablePanelPeakResolvesToZeroNeverARate() {
        assertEquals(0, UnityFrameRatePolicy.resolveTarget(90, 0))
        assertEquals(0, UnityFrameRatePolicy.resolveTarget(-1, 0))
        assertEquals(0, UnityFrameRatePolicy.resolveTarget(120, -60))
    }

    // --------------------------------------------------------------------- raise-only

    @Test
    fun raisesWhenUnityReportsALowerPositiveRate() {
        assertTrue(UnityFrameRatePolicy.shouldRaise(current = 30, target = 90))
        assertTrue(UnityFrameRatePolicy.shouldRaise(current = 30, target = 120))
        assertTrue(UnityFrameRatePolicy.shouldRaise(current = 60, target = 90))
        assertTrue(UnityFrameRatePolicy.shouldRaise(current = 119, target = 120))
    }

    @Test
    fun neverLowersOrRewritesAnAlreadyHigherGame() {
        // Raise-only: a game already above the chosen target keeps its rate.
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 120, target = 90))
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 90, target = 90))
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 121, target = 120))
    }

    @Test
    fun unlimitedAndPlatformDefaultAreNeverRaisedOver() {
        // -1 = Unity's platform default (already at panel refresh), 0 = no cap.
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = -1, target = 120))
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 0, target = 120))
    }

    @Test
    fun negativeNativeStageCodesAreTerminalNoOps() {
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = -2, target = 120)) // NO_RESOLVER
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = -3, target = 120)) // NO_GETTER
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = -4, target = 120)) // NO_LIBRARY
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = -5, target = 120)) // CALL_FAILED
    }

    @Test
    fun aNonPositiveTargetIsNeverRaisedTo() {
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 30, target = 0))
        assertFalse(UnityFrameRatePolicy.shouldRaise(current = 30, target = -1))
    }

    @Test
    fun endToEndDecisionsForTheOfferedSwitches() {
        // 120 Hz panel, 60 fps game, user picks each offered option.
        val peak = 120
        for (requested in listOf(90, 120, -1)) {
            val target = UnityFrameRatePolicy.resolveTarget(requested, peak)
            assertTrue("requested=$requested should raise a 60 fps game", UnityFrameRatePolicy.shouldRaise(60, target))
        }
        // 60 Hz panel clamps every option to 60: a game already at 60 is left alone, 30 is raised.
        for (requested in listOf(90, 120, -1)) {
            val target = UnityFrameRatePolicy.resolveTarget(requested, 60)
            assertEquals(60, target)
            assertFalse(UnityFrameRatePolicy.shouldRaise(60, target))
            assertTrue(UnityFrameRatePolicy.shouldRaise(30, target))
        }
    }
}
