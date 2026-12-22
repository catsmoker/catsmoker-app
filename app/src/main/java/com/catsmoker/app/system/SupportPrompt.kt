package com.catsmoker.app.system

/**
 * Support-dialog prompt state, persisted in `app_prefs` next to `app_launch_count`.
 *
 * Pure data + pure policy so the rules stay unit-tested — the Activity only reads/writes prefs.
 *
 * Cadence: the first prompt only after the user has actually come back to the app a dozen times
 * ([SUPPORT_PROMPT_FIRST_LAUNCH] real launches), then at most once every
 * [SUPPORT_PROMPT_INTERVAL] real launches. A language-switch restart is not a real launch: it
 * neither bumps the counter nor consumes a prompt, so switching languages mid-session can never
 * make the dialog reappear.
 */
internal data class SupportPromptState(
    val timesShown: Int = 0,
    val neverAskAgain: Boolean = false,
    /** Real-launch number the dialog last appeared at; 0 means it has never been shown. */
    val lastShownLaunch: Int = 0,
)

/** Real launches before the very first prompt. */
internal const val SUPPORT_PROMPT_FIRST_LAUNCH = 12

/** Real launches between prompts once the first one has been shown. */
internal const val SUPPORT_PROMPT_INTERVAL = 18

/**
 * Whether this activity start counts as a real launch.
 *
 * A restart we triggered ourselves to apply a new language re-opens the Activity in the same
 * user session. Counting it would inflate `app_launch_count` and push the prompt cadence — and
 * re-showing the dialog on a language switch is exactly the annoyance this rule removes.
 */
internal fun shouldCountLaunch(fromLanguageRestart: Boolean): Boolean = !fromLanguageRestart

internal fun shouldShowSupportDialog(
    launchCount: Int,
    state: SupportPromptState,
    isFirstRun: Boolean = false,
    isLanguageRestart: Boolean = false,
): Boolean {
    if (isFirstRun || isLanguageRestart || state.neverAskAgain) return false
    if (launchCount < SUPPORT_PROMPT_FIRST_LAUNCH) return false
    if (state.lastShownLaunch <= 0) return true
    return launchCount - state.lastShownLaunch >= SUPPORT_PROMPT_INTERVAL
}

/**
 * "Do not show again" is offered from the very first showing — the user should never have to sit
 * through the dialog twice before being allowed to opt out.
 */
@Suppress("UNUSED_PARAMETER")
internal fun showNeverAskOption(state: SupportPromptState): Boolean = true

internal fun onSupportDialogShown(
    state: SupportPromptState,
    launchCount: Int,
): SupportPromptState = state.copy(
    timesShown = state.timesShown + 1,
    lastShownLaunch = launchCount,
)
