package com.catsmoker.app.integrations.ads

import android.app.Activity
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/**
 * ViewModel wrapper for InAppReviewManager.
 * Variant-specific implementations of InAppReviewManager are provided via Hilt modules.
 */
@HiltViewModel
class ReviewViewModel @Inject constructor(
    private val reviewManager: InAppReviewManager
) : ViewModel() {

    fun requestReviewIfEligible(activity: Activity, scope: CoroutineScope) {
        reviewManager.requestReviewIfEligible(activity, scope)
    }

    fun requestReviewManually(
        activity: Activity,
        scope: CoroutineScope,
        onUnavailable: () -> Unit,
    ) {
        reviewManager.requestReviewManually(activity, scope, onUnavailable)
    }
}
