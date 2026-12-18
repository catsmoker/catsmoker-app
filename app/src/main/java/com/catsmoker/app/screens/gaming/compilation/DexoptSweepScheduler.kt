package com.catsmoker.app.screens.gaming.compilation

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.catsmoker.app.features.gamingtools.tools.booster.DexoptSweepWorker
import com.catsmoker.app.screens.gaming.schedule.ScheduleAnchor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the recurring sweep's WorkManager enrollment.
 *
 * ## The anchor, and why the enrollment is no longer `UPDATE`
 *
 * This class used to re-apply the schedule with [ExistingPeriodicWorkPolicy.UPDATE], which keeps
 * the *original* enqueue time. That is correct while the stored anchor is still ahead of us, and
 * wrong as soon as it is not: WorkManager then sees periodic work whose period already elapsed and
 * runs it immediately — so toggling the switch (or changing the interval) could begin a compile
 * sweep in the same second. See [ScheduleAnchor] for the full account.
 *
 * Every enrollment now uses `CANCEL_AND_REENQUEUE` with an explicit initial delay derived from
 * [ScheduleAnchor.nextRun], and records that instant in the store:
 *
 * - Enabling the schedule schedules a run one full period from now; it never compiles now.
 * - Retuning the interval keeps an anchor still in the future, so "every 24 hours" does not
 *   quietly become "24 hours after your last visit".
 * - An overdue anchor (missed occurrence, offline device, reinstall) is replaced with a full
 *   period from now instead of firing immediately.
 * - The worker re-checks the recorded anchor, so even a WorkManager decision to run early cannot
 *   begin compiling.
 */
@Singleton
class DexoptSweepScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scheduleStore: DexoptScheduleStore
) {
    /** Applies the store's current enabled/interval to WorkManager — enable, disable, or retune. */
    fun apply() {
        val workManager = WorkManager.getInstance(context)
        if (!scheduleStore.isEnabled()) {
            workManager.cancelUniqueWork(DexoptSweepWorker.UNIQUE_WORK_NAME)
            scheduleStore.clearNotBeforeMillis()
            return
        }
        val intervalMs = TimeUnit.HOURS.toMillis(scheduleStore.getIntervalHours().toLong())
        val now = System.currentTimeMillis()
        val anchor = ScheduleAnchor.nextRun(
            nowMillis = now,
            intervalMillis = intervalMs,
            existingNextRunMillis = existingNextRunNow()
        )
        // Persisted before the request is enqueued: if WorkManager acts on the request instantly,
        // the worker's own check must already find the anchor in place.
        scheduleStore.setNotBeforeMillis(anchor)
        val delay = (anchor - now).coerceAtLeast(0L)
        val request = PeriodicWorkRequestBuilder<DexoptSweepWorker>(
            scheduleStore.getIntervalHours().toLong(), TimeUnit.HOURS
        )
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            // A sweep warms the phone up for minutes; doing that on the last percent of battery
            // is a trade the user did not make.
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniquePeriodicWork(
            DexoptSweepWorker.UNIQUE_WORK_NAME,
            // Not UPDATE: that would carry the old enqueue time into the new request, which is the
            // one input that can make the work due before the anchor above.
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            request
        )
    }

    /**
     * WorkManager's current estimate for this unique work, read synchronously.
     *
     * Only used to decide whether an existing countdown is worth keeping; it is never trusted as
     * an execution permission. A finished or missing row reads as null, which [ScheduleAnchor]
     * turns into a full period from now.
     */
    private fun existingNextRunNow(): Long? = runCatching {
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(DexoptSweepWorker.UNIQUE_WORK_NAME)
            .get()
            .asSequence()
            .filter { !it.state.isFinished }
            .map { it.nextScheduleTimeMillis }
            .maxOrNull()
    }.getOrNull()

    /**
     * When the next scheduled run may start, or null when nothing is scheduled.
     *
     * The answer is the earlier of WorkManager's estimate and the recorded anchor, ignoring
     * anything already in the past — a past estimate is reported as "unknown" rather than as a
     * date months ago. It is derived from the same anchor the worker enforces, not a second opinion.
     */
    suspend fun nextScheduledRunAt(): Long? = withContext(Dispatchers.IO) {
        if (!scheduleStore.isEnabled()) return@withContext null
        val anchor = scheduleStore.getNotBeforeMillis()
        val workEstimate = runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(DexoptSweepWorker.UNIQUE_WORK_NAME)
                .get()
                .asSequence()
                .filter { !it.state.isFinished }
                .map { it.nextScheduleTimeMillis }
                .maxOrNull()
        }.getOrNull()
        val now = System.currentTimeMillis()
        listOfNotNull(anchor.takeIf { it > now }, workEstimate?.takeIf { it > now }).minOrNull()
    }
}
