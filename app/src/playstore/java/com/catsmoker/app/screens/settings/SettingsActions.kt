package com.catsmoker.app.screens.settings

import android.app.Activity
import android.content.Context
import com.catsmoker.app.application.distribution.DistributionSupportAction

/** Opens this app's Google Play Store listing so the user can rate it. Play variant only. */
fun openRateApp(context: Context) {
    DistributionSupportAction.open(context)
}

/**
 * Runs the "Rate App" action exactly once.
 *
 * The in-app review dialog is the preferred answer and the listing is its fallback, not a second
 * half of the same click. [requestReview] is handed the hosting activity and an `onUnavailable`
 * callback that it must call — once — only when Play could not provide the flow; opening the
 * listing unconditionally is the bug this function exists to make impossible.
 *
 * A missing activity means the dialog has no host at all (the row is rendered outside one), which
 * is already the fallback case.
 */
internal fun requestReviewOrOpenListing(
    activity: Activity?,
    requestReview: (activity: Activity, onUnavailable: () -> Unit) -> Unit,
    openListing: () -> Unit,
) {
    if (activity == null) {
        openListing()
        return
    }
    requestReview(activity) { openListing() }
}
