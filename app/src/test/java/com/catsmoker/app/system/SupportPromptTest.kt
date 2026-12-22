package com.catsmoker.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The support prompt's cadence, opt-out and language-restart rules. */
class SupportPromptTest {

    @Test
    fun `prompt stays quiet until the twelfth real launch`() {
        val fresh = SupportPromptState()
        assertFalse(shouldShowSupportDialog(launchCount = 0, state = fresh))
        assertFalse(shouldShowSupportDialog(launchCount = 1, state = fresh))
        assertFalse(shouldShowSupportDialog(launchCount = 5, state = fresh))
        assertFalse(shouldShowSupportDialog(launchCount = 11, state = fresh))
        assertTrue(shouldShowSupportDialog(launchCount = 12, state = fresh))
    }

    @Test
    fun `after the first showing the prompt waits a full interval`() {
        val shown = onSupportDialogShown(SupportPromptState(), launchCount = 12)
        assertEquals(1, shown.timesShown)
        assertEquals(12, shown.lastShownLaunch)

        assertFalse(shouldShowSupportDialog(launchCount = 13, state = shown))
        assertFalse(shouldShowSupportDialog(launchCount = 29, state = shown))
        assertTrue(shouldShowSupportDialog(launchCount = 30, state = shown))

        // ...and again a full interval after the second showing.
        val second = onSupportDialogShown(shown, launchCount = 30)
        assertFalse(shouldShowSupportDialog(launchCount = 47, state = second))
        assertTrue(shouldShowSupportDialog(launchCount = 48, state = second))
    }

    @Test
    fun `do-not-show-again silences the prompt forever`() {
        val never = SupportPromptState(timesShown = 1, neverAskAgain = true, lastShownLaunch = 12)
        assertFalse(shouldShowSupportDialog(launchCount = 100, state = never))
        assertFalse(shouldShowSupportDialog(launchCount = 129, state = never))
    }

    @Test
    fun `onboarding never shows the prompt`() {
        assertFalse(
            shouldShowSupportDialog(
                launchCount = 60,
                state = SupportPromptState(),
                isFirstRun = true,
            )
        )
    }

    @Test
    fun `a language restart neither counts as a launch nor shows the prompt`() {
        // The restart must not bump app_launch_count...
        assertFalse(shouldCountLaunch(fromLanguageRestart = true))
        assertTrue(shouldCountLaunch(fromLanguageRestart = false))
        // ...and even in a state where the prompt is due it stays hidden for that relaunch, so
        // switching languages mid-session can never pop the dialog again.
        assertFalse(
            shouldShowSupportDialog(
                launchCount = 12,
                state = SupportPromptState(),
                isLanguageRestart = true,
            )
        )
        assertTrue(
            shouldShowSupportDialog(
                launchCount = 12,
                state = SupportPromptState(),
                isLanguageRestart = false,
            )
        )
    }

    @Test
    fun `do-not-show-again is offered from the very first showing`() {
        assertTrue(showNeverAskOption(SupportPromptState()))
        assertTrue(showNeverAskOption(SupportPromptState(timesShown = 1)))
        assertTrue(showNeverAskOption(SupportPromptState(timesShown = 7, neverAskAgain = true)))
    }
}
