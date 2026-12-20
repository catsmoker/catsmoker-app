package com.catsmoker.app.screens.permissions

/** Pending choices are not consent or Android grants. Only explicit actions apply them. */
data class OnboardingState(
    val step: Step = Step.LANGUAGE,
    val agreed: Boolean = false,
    /** A checked draft is not an applied analytics choice. */
    val analytics: Boolean = DEFAULT_ANALYTICS_SELECTION,
    val inventory: Boolean = false,
    val usage: Boolean = false,
    val notifications: Boolean = false,
) {
    /**
     * The first-run order is fixed. Language comes first because it decides the copy every later
     * step is read in, then the theme it is read on, then the terms, then the permission
     * checklist. The checklist is two steps and not one: it carries eleven capabilities and no
     * step may scroll, so the half the user is asked about stays on screen with its footer.
     */
    enum class Step { LANGUAGE, THEME, AGREEMENT, PERMISSIONS_ACCESS, PERMISSIONS_SYSTEM }

    fun back(): OnboardingState = copy(step = when (step) {
        Step.LANGUAGE -> Step.LANGUAGE
        Step.THEME -> Step.LANGUAGE
        Step.AGREEMENT -> Step.THEME
        Step.PERMISSIONS_ACCESS -> Step.AGREEMENT
        Step.PERMISSIONS_SYSTEM -> Step.PERMISSIONS_ACCESS
    })

    /** Selecting a language applies it and restarts the process; this is the exit from the step. */
    fun continueLanguage(): OnboardingState = copy(step = Step.THEME)

    fun continueTheme(): OnboardingState = copy(step = Step.AGREEMENT)

    fun continueAgreement(): OnboardingState =
        if (step == Step.AGREEMENT && agreed) {
            copy(step = Step.PERMISSIONS_ACCESS)
        } else this

    fun continueAccess(): OnboardingState =
        if (step == Step.PERMISSIONS_ACCESS) {
            copy(step = Step.PERMISSIONS_SYSTEM)
        } else this

    /** Only the last step finishes the flow, and only with the terms accepted. */
    fun canFinish(): Boolean = step == Step.PERMISSIONS_SYSTEM && agreed

    companion object {
        /**
         * Must agree with [com.catsmoker.app.application.privacy.AnalyticsConsent.DEFAULT_ENABLED]:
         * a draft that starts ticked pre-selects a consent the stored default denies, which the
         * audit recorded as a misleading step (CS-003). An unticked box is still only a draft.
         */
        const val DEFAULT_ANALYTICS_SELECTION = false
    }
}
