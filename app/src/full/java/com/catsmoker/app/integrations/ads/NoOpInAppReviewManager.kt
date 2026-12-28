package com.catsmoker.app.integrations.ads

import android.app.Activity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Full-distribution no-op review manager. Full builds do not depend on Play Core review;
 * automatic prompts do nothing and explicit requests fall through to the caller's store listing.
 */
@Singleton
class NoOpInAppReviewManager @Inject constructor() : InAppReviewManager {
    override fun requestReviewIfEligible(activity: Activity, scope: CoroutineScope) = Unit

    override fun requestReviewManually(
        activity: Activity,
        scope: CoroutineScope,
        onUnavailable: () -> Unit,
    ) {
        onUnavailable()
    }
}
