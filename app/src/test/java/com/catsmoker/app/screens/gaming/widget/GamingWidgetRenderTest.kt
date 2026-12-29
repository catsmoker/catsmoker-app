package com.catsmoker.app.screens.gaming.widget

import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.mode.GamingModeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The single-button widget's decision table, pinned.
 *
 * Which face the button shows, what a tap does, and whether the face is empty for the spinning arc
 * are one pure mapping from the engine's state plus the two gates. A device test cannot cover this
 * cheaply (it would need a launcher, a granted root shell and an accepted agreement), so the
 * mapping is asserted here instead.
 */
class GamingWidgetRenderTest {

    private fun resolve(
        state: GamingModeState,
        hasPrivilege: Boolean = true,
        termsAccepted: Boolean = true
    ) = GamingWidgetRender.resolve(state, hasPrivilege, termsAccepted)

    @Test
    fun idleOffersTheBoostTap() {
        val model = resolve(GamingModeState.Idle)
        assertEquals(GamingWidgetStatus.IDLE, model.status)
        assertEquals(R.string.widget_gaming_status_idle, model.statusLabel)
        assertTrue(model.showEmblem)
        assertFalse("no spinner while nothing runs", model.showSpinner)
        assertTrue(model.powerEnabled)
        assertTrue(model.powerStarts)
        assertFalse(model.openAppOnTap)
    }

    @Test
    fun activeReadsAsOnAndReverts() {
        val model = resolve(GamingModeState.Active)
        assertEquals(GamingWidgetStatus.ACTIVE, model.status)
        assertEquals(R.string.widget_gaming_status_active, model.statusLabel)
        assertTrue(model.showEmblem)
        assertFalse(model.showSpinner)
        assertTrue(model.powerEnabled)
        assertFalse("the same button reverts an active session", model.powerStarts)
        assertFalse(model.openAppOnTap)
    }

    @Test
    fun aRunningSweepEmptiesTheFaceForTheSpinner() {
        // The overlap bug's fix, as a rule: while a sweep runs there is no emblem and no word, so
        // the rotating arc is the only thing in the middle of the badge.
        val enabling = resolve(GamingModeState.Enabling(0.4f))
        val disabling = resolve(GamingModeState.Disabling)
        val checking = resolve(GamingModeState.Checking)
        listOf(enabling, disabling, checking).forEach { model ->
            assertEquals(GamingWidgetStatus.WORKING, model.status)
            assertEquals(R.string.widget_gaming_status_working, model.statusLabel)
            assertFalse("the emblem must step aside for the spinner", model.showEmblem)
            assertTrue("the spinner is the working state's whole point", model.showSpinner)
            assertFalse(model.powerEnabled)
            assertFalse(model.powerStarts)
            assertFalse(model.openAppOnTap)
        }
    }

    @Test
    fun interruptedOffersRestoreAndNeverStartsASecondSession() {
        val model = resolve(GamingModeState.Interrupted(suspendedPackages = 3))
        assertEquals(GamingWidgetStatus.INTERRUPTED, model.status)
        assertEquals(R.string.widget_gaming_status_interrupted, model.statusLabel)
        assertTrue(model.showEmblem)
        assertFalse(model.showSpinner)
        assertTrue(model.powerEnabled)
        assertFalse(model.powerStarts)
        assertFalse(model.openAppOnTap)
    }

    @Test
    fun noPrivilegeLocksTheButtonAndSendsTheTapToTheApp() {
        val model = resolve(GamingModeState.Idle, hasPrivilege = false)
        assertEquals(GamingWidgetStatus.NEEDS_ACCESS, model.status)
        assertEquals(R.string.widget_gaming_status_needs_access, model.statusLabel)
        assertTrue(model.showEmblem)
        assertFalse(model.showSpinner)
        // Still tappable: the tap is the way into the app that grants the access.
        assertTrue(model.powerEnabled)
        assertTrue(model.openAppOnTap)
    }

    @Test
    fun unacceptedTermsLockTheButtonEvenWhenTheSessionWouldAllowATap() {
        listOf(GamingModeState.Idle, GamingModeState.Active).forEach { state ->
            val model = resolve(state, termsAccepted = false)
            assertEquals(GamingWidgetStatus.NEEDS_ACCESS, model.status)
            assertEquals(R.string.widget_gaming_status_needs_access, model.statusLabel)
            assertTrue(model.openAppOnTap)
        }
    }

    @Test
    fun anEngineRefusalStillOffersTheBoostTap() {
        val model = resolve(GamingModeState.Error("refused"))
        assertEquals(GamingWidgetStatus.IDLE, model.status)
        assertTrue(model.powerStarts)
        assertFalse(model.openAppOnTap)
    }

    @Test
    fun everyTapStateIsANamedFaceOfItsOwn() {
        // The button is the whole widget: if two states shared a face the home screen would have no
        // way to tell them apart, so every state a tap can land in gets its own status.
        val statuses = listOf(
            resolve(GamingModeState.Idle),
            resolve(GamingModeState.Active),
            resolve(GamingModeState.Enabling(0.1f)),
            resolve(GamingModeState.Interrupted(suspendedPackages = 1)),
            resolve(GamingModeState.Idle, hasPrivilege = false)
        ).map { it.status }
        assertEquals(statuses.size, statuses.distinct().size)
    }

    @Test
    fun onlyTheRunningSweepShowsTheSpinner() {
        val spinners = listOf(
            resolve(GamingModeState.Idle),
            resolve(GamingModeState.Active),
            resolve(GamingModeState.Enabling(0.5f)),
            resolve(GamingModeState.Interrupted(suspendedPackages = 2)),
            resolve(GamingModeState.Idle, hasPrivilege = false)
        ).map { it.showSpinner }
        assertEquals(listOf(false, false, true, false, false), spinners)
    }

    @Test
    fun theSpinnerAndTheEmblemNeverShareTheFace() {
        val models = listOf(
            resolve(GamingModeState.Idle),
            resolve(GamingModeState.Active),
            resolve(GamingModeState.Enabling(0.2f)),
            resolve(GamingModeState.Disabling),
            resolve(GamingModeState.Checking),
            resolve(GamingModeState.Interrupted(suspendedPackages = 1)),
            resolve(GamingModeState.Error("refused")),
            resolve(GamingModeState.Idle, hasPrivilege = false)
        )
        models.forEach { model ->
            assertFalse(
                "emblem and spinner overlapped for ${model.status}",
                model.showEmblem && model.showSpinner
            )
        }
    }

    @Test
    fun anIdleAndAnActiveStateAreNeverTheSameFace() {
        val idle = resolve(GamingModeState.Idle)
        val active = resolve(GamingModeState.Active)
        assertNotEquals(idle.status, active.status)
        assertNotEquals(idle.statusLabel, active.statusLabel)
    }
}
