package com.catsmoker.app.integrations.ads

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.review.ReviewManagerFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Manages Google Play In-App Review flow for the Play Store variant.
 *
 * Uses the official ReviewManager API to request and launch the native review dialog.
 * Tracks review request state locally to avoid excessive prompts and respect Google's quotas.
 *
 * ## Threading
 *
 * Both entry points run on the main thread. `launchReviewFlow` is handed an activity and starts a
 * Play Store–hosted dialog, so it belongs on the thread that owns that activity; `await()` suspends
 * instead of blocking, which is what the API's own samples rely on. This also means the
 * [InAppReviewManager.requestReviewManually] fallback can start an activity directly.
 *
 * ## What a completed task means
 *
 * `launchReviewFlow` completes as soon as the request is accepted. It does not report, and cannot
 * report, whether a dialog was actually shown: Google owns the quota. A caller must therefore treat
 * completion as "handled" and keep its store-listing fallback for the failure path only.
 */
@Singleton
class PlayReviewManager @Inject constructor(
    @ApplicationContext private val context: Context
) : InAppReviewManager {

    private val reviewManager: ReviewManager = ReviewManagerFactory.create(context)
    private val prefs: SharedPreferences = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    /**
     * One review flow at a time. A repeated "Rate App" tap while a request is in flight is dropped
     * rather than queued: two overlapping flows would race for the same quota and could stack the
     * listing on top of a dialog that is already up.
     */
    private val flowInFlight = AtomicBoolean(false)

    companion object {
        // Preference keys for tracking review requests
        private const val KEY_LAST_REVIEW_REQUEST_TIME = "last_review_request_time"
        private const val KEY_REVIEW_REQUEST_COUNT = "review_request_count"
        private const val KEY_LAST_REVIEW_VERSION_CODE = "last_review_version_code"
        /**
         * Launch counter for the version currently installed. Reset to 1 on the first launch
         * after an update, so a fresh version is never asked for a rating before the user has
         * had a chance to see it.
         */
        private const val KEY_VERSION_LAUNCH_COUNT = "review_version_launch_count"
        private const val KEY_VERSION_LAUNCH_VERSION = "review_version_launch_version_code"

        // Minimum time between review requests (90 days in milliseconds)
        private const val MIN_REVIEW_INTERVAL_MS = 90L * 24 * 60 * 60 * 1000
        // Maximum review requests per version
        private const val MAX_REQUESTS_PER_VERSION = 2
        // Launches of *this* version before it may prompt; the post-update launch counts as the first
        private const val MIN_LAUNCHES_PER_VERSION = 3
    }

    /**
     * Requests a review flow if conditions are met.
     *
     * Conditions:
     * - Not a fresh install (app has been used for a while)
     * - Minimum time interval has passed since last request
     * - Haven't exceeded max requests for this version
     * - User has had positive engagement (launched app multiple times)
     *
     * An automatic prompt never falls back to the store listing; it simply does nothing when Play
     * cannot provide the flow.
     *
     * @param activity The activity to launch the review flow from
     * @param scope Coroutine scope for async operations
     */
    override fun requestReviewIfEligible(activity: Activity, scope: CoroutineScope) {
        scope.launch(Dispatchers.Main) {
            if (!flowInFlight.compareAndSet(false, true)) return@launch
            try {
                recordVersionLaunch()
                if (isEligibleForReview()) {
                    launchReviewFlow(activity)
                    recordReviewRequest()
                }
            } catch (_: Exception) {
                // Automatic prompt: stay silent. Play Core reports a missing or outdated store, an
                // exhausted quota and a cancelled flow through the same failed task.
            } finally {
                flowInFlight.set(false)
            }
        }
    }

    /**
     * Checks if the user is eligible for a review request.
     */
    private fun isEligibleForReview(): Boolean {
        val launchCount = prefs.getInt("app_launch_count", 0)
        val lastRequestTime = prefs.getLong(KEY_LAST_REVIEW_REQUEST_TIME, 0)
        val requestCount = prefs.getInt(KEY_REVIEW_REQUEST_COUNT, 0)
        val lastReviewVersionCode = prefs.getInt(KEY_LAST_REVIEW_VERSION_CODE, -1)
        val currentVersionCode = getVersionCode()

        // Don't ask on first few launches
        if (launchCount < 10) return false

        // A new version is not reviewed sight unseen: the launch right after an update used to
        // prompt within seconds, before the user had seen what changed. Requiring a few launches
        // of *this* version keeps the ask away from the first-run-after-update experience.
        if (versionLaunchCount(currentVersionCode) < MIN_LAUNCHES_PER_VERSION) return false

        // Don't ask if we've already asked too many times for this version
        if (lastReviewVersionCode == currentVersionCode && requestCount >= MAX_REQUESTS_PER_VERSION) {
            return false
        }

        // Respect minimum interval between requests
        val now = System.currentTimeMillis()
        if (now - lastRequestTime < MIN_REVIEW_INTERVAL_MS) {
            return false
        }

        return true
    }

    /** Launches of the installed version so far; a new version starts the count over. */
    private fun versionLaunchCount(currentVersionCode: Int): Int {
        if (prefs.getInt(KEY_VERSION_LAUNCH_VERSION, -1) != currentVersionCode) return 0
        return prefs.getInt(KEY_VERSION_LAUNCH_COUNT, 0)
    }

    /** Counts one launch of the installed version, resetting the count when the version changes. */
    private fun recordVersionLaunch() {
        val currentVersionCode = getVersionCode()
        val count = versionLaunchCount(currentVersionCode) + 1
        prefs.edit {
            putInt(KEY_VERSION_LAUNCH_VERSION, currentVersionCode)
            putInt(KEY_VERSION_LAUNCH_COUNT, count)
        }
    }

    /**
     * Requests review info and launches the review flow, rethrowing whatever Play Core reports.
     */
    private suspend fun launchReviewFlow(activity: Activity) {
        val reviewInfo = reviewManager.requestReviewFlow().await()
        reviewManager.launchReviewFlow(activity, reviewInfo).await()
    }

    /**
     * Records a review request attempt.
     */
    private fun recordReviewRequest() {
        val currentVersionCode = getVersionCode()
        // The count is per version: carry it only when the stored version matches, otherwise
        // the previous version's exhausted count would silently cap every later version at one.
        val previousCount = if (
            prefs.getInt(KEY_LAST_REVIEW_VERSION_CODE, -1) == currentVersionCode
        ) prefs.getInt(KEY_REVIEW_REQUEST_COUNT, 0) else 0
        prefs.edit {
            putLong(KEY_LAST_REVIEW_REQUEST_TIME, System.currentTimeMillis())
            putInt(KEY_REVIEW_REQUEST_COUNT, previousCount + 1)
            putInt(KEY_LAST_REVIEW_VERSION_CODE, currentVersionCode)
        }
    }

    /**
     * Gets the current app version code.
     */
    private fun getVersionCode(): Int {
        return try {
            androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(context.packageName, 0)
            ).toInt()
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Manually triggers a review request (explicit "Rate App" action).
     *
     * Bypasses the eligibility checks but still respects Google's display quotas. [onUnavailable]
     * runs only when the flow could not be requested or launched at all; a completed flow is
     * reported by staying silent, because the caller must not cover a possible dialog with the
     * store listing.
     */
    override fun requestReviewManually(
        activity: Activity,
        scope: CoroutineScope,
        onUnavailable: () -> Unit,
    ) {
        if (!flowInFlight.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Main) {
            try {
                launchReviewFlow(activity)
                recordReviewRequest()
            } catch (_: Exception) {
                // No Play Store, an outdated Play Core, or a task that failed outright: this is the
                // one case where the listing is the honest answer.
                onUnavailable()
            } finally {
                flowInFlight.set(false)
            }
        }
    }
}
