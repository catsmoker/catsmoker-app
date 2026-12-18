package com.catsmoker.app.screens.gaming.cleaning

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.catsmoker.app.features.gamingtools.tools.cleaner.CleanerSweepWorker
import com.catsmoker.app.screens.gaming.schedule.ScheduleAnchor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the recurring junk sweep's WorkManager enrollment, mirroring
 * [com.catsmoker.app.screens.gaming.compilation.DexoptSweepScheduler] exactly — including the
 * anchor discipline that keeps a preserved enqueue time from making the work overdue and running a
 * deletion sweep the moment the switch is touched. [ScheduleAnchor] holds the reasoning; this class
 * only wires it to WorkManager, with battery-not-low constraints (a storage walk plus deletions is
 * real I/O, not something to run on the last percent).
 *
 * WorkManager persists the periodic work across reboots itself, so no boot receiver is needed.
 */
@Singleton
class CleanerSweepScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scheduleStore: CleanerScheduleStore
) {
    /** Applies the store's current enabled/interval — enable, disable, or retune. */
    fun apply() {
        val workManager = WorkManager.getInstance(context)
        if (!scheduleStore.isEnabled()) {
            workManager.cancelUniqueWork(CleanerSweepWorker.UNIQUE_WORK_NAME)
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
        scheduleStore.setNotBeforeMillis(anchor)
        val request = PeriodicWorkRequestBuilder<CleanerSweepWorker>(
            scheduleStore.getIntervalHours().toLong(), TimeUnit.HOURS
        )
            .setInitialDelay((anchor - now).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniquePeriodicWork(
            CleanerSweepWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            request
        )
    }

    private fun existingNextRunNow(): Long? = runCatching {
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(CleanerSweepWorker.UNIQUE_WORK_NAME)
            .get()
            .asSequence()
            .filter { !it.state.isFinished }
            .map { it.nextScheduleTimeMillis }
            .maxOrNull()
    }.getOrNull()

    /** When the next scheduled sweep may start, or null when nothing is scheduled or it is unknowable. */
    suspend fun nextScheduledRunAt(): Long? = withContext(Dispatchers.IO) {
        if (!scheduleStore.isEnabled()) return@withContext null
        val anchor = scheduleStore.getNotBeforeMillis()
        val workEstimate = runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(CleanerSweepWorker.UNIQUE_WORK_NAME)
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
