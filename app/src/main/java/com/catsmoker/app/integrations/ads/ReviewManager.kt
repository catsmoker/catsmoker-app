package com.catsmoker.app.integrations.ads

import android.app.Activity
import kotlinx.coroutines.CoroutineScope

/**
 * Interface for requesting in-app reviews.
 * Play Store variant uses Google Play In-App Review API.
 * Full variant provides a no-op implementation.
 */
interface InAppReviewManager {
    /**
     * Requests a review flow if the user is eligible.
     * Eligibility criteria are implementation-specific.
     */
    fun requestReviewIfEligible(activity: Activity, scope: CoroutineScope)

    /**
     * Manually triggers a review request (for explicit user action like "Rate App" button).
     * Bypasses eligibility checks but still respects platform quotas.
     *
     * [onUnavailable] runs when Google Play could not hand over the flow at all — no Play Store,
     * an outdated Play Core, a failed request task, or a failed launch task. It does *not* run when
     * the flow completed: per the Play In-App Review contract a completed
     * `launchReviewFlow(...)` task only means the request was accepted, never that a dialog was
     * displayed, so a caller must not treat completion as a reason to open the store listing. That
     * would put the listing on top of the dialog whenever the quota did allow it.
     *
     * Called on the main thread, so [onUnavailable] may start an activity directly.
     */
    fun requestReviewManually(
        activity: Activity,
        scope: CoroutineScope,
        onUnavailable: () -> Unit,
    )
}
