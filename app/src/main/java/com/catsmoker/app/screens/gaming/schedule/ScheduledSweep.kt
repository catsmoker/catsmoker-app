package com.catsmoker.app.screens.gaming.schedule

/**
 * When the next recurring sweep may start, and whether a queued occurrence may run.
 *
 * ## Why this exists
 *
 * The schedule used to be re-applied with `ExistingPeriodicWorkPolicy.UPDATE`, which — per the
 * androidx [documentation](https://developer.android.com/reference/androidx/work/ExistingPeriodicWorkPolicy#UPDATE)
 * — *"preserves enqueue time"*. That is right for retuning an interval, and wrong the moment the
 * preserved anchor is older than one period: WorkManager then considers the work overdue and runs
 * it as soon as the constraints are met. The practical result was that enabling the schedule, or
 * changing its interval, could begin a compile sweep in the same second — which is what the
 * scheduling bug looked like from the outside.
 *
 * Two rules fix it, and both live here so they are testable without WorkManager:
 *
 * 1. [ScheduleAnchor.nextRun] never returns an instant in the past, and refuses to keep an anchor
 *    that is implausibly far ahead. A missed occurrence is never read as permission to run now.
 * 2. [SweepGate] re-checks the anchor *inside* the worker. Even if a scheduler hands us an
 *    occurrence that is early (a preserved anchor, a Doze catch-up, an OEM re-delivery), the sweep
 *    stands aside instead of compiling.
 *
 * Scheduling is configuration. These types are the whole distance between "a setting is on" and
 * "a compile runs", and nothing outside them may act on the first as if it were the second.
 */
object ScheduleAnchor {

    /**
     * The earliest instant the next run may start.
     *
     * @param nowMillis the current wall clock.
     * @param intervalMillis the configured period.
     * @param existingNextRunMillis WorkManager's current estimate for the unique work, or null.
     *
     * An existing estimate is kept only while it is genuinely in the future and no further away
     * than one period — that is what makes an interval change *retune* rather than restart the
     * countdown. Anything else (no estimate, an overdue one, or an implausible future one) is
     * replaced with a full period from now, so a stale anchor can never make the work due.
     */
    fun nextRun(nowMillis: Long, intervalMillis: Long, existingNextRunMillis: Long?): Long {
        val fullPeriod = intervalMillis.coerceAtLeast(MIN_INTERVAL_MILLIS)
        val existing = existingNextRunMillis
        return if (existing != null && existing > nowMillis && existing - nowMillis <= fullPeriod) {
            existing
        } else {
            nowMillis + fullPeriod
        }
    }

    /** WorkManager refuses a periodic request shorter than 15 minutes. */
    const val MIN_INTERVAL_MILLIS = 15L * 60L * 1000L
}

/** Every queue, one place: a scheduled occurrence may run only if all of these hold. */
object SweepGate {

    /**
     * The one decision a `CoroutineWorker` makes before touching a compiler.
     *
     * @param nowMillis wall clock at the moment the worker runs.
     * @param enabled the persisted schedule switch. Configuration, not a command — but a run that
     *   starts while it is off is a run the user has already revoked.
     * @param notBeforeMillis the anchor [ScheduleAnchor.nextRun] produced. A worker that fires
     *   before it is running an occurrence nobody scheduled.
     * @param anotherRunInFlight whether a manual sweep (or a previous scheduled one) already holds
     *   the engine. Two loops over the same package list would double every compile.
     */
    fun verdict(
        nowMillis: Long,
        enabled: Boolean,
        notBeforeMillis: Long,
        anotherRunInFlight: Boolean
    ): Verdict = when {
        !enabled -> Verdict.Disabled
        nowMillis < notBeforeMillis -> Verdict.NotYetDue
        anotherRunInFlight -> Verdict.AlreadyRunning
        else -> Verdict.Allowed
    }

    enum class Verdict {
        /** The occurrence is authorized: this is the only value that may begin compiling. */
        Allowed,

        /** The user switched the schedule off while this run was queued. */
        Disabled,

        /** Early — a preserved anchor or a re-delivery. Stand aside; do not compile. */
        NotYetDue,

        /** A sweep is already running; a second one would duplicate every compile. */
        AlreadyRunning
    }
}
