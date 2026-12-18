package com.catsmoker.app.telemetry

/**
 * Decides whether the SurfaceFlinger frame-rate channel is still worth polling.
 *
 * The channel is chosen by privilege, not by whether it answers: with root or Shizuku the engine
 * commits to `dumpsys SurfaceFlinger --timestats`, and without them it reports why it has no
 * reading. On the POCO X3 NFC (Android 15, 2026-11-27) the command answers but its dump
 * **sometimes carries no layer counters at all** — `--timestats -dump` reported `layerName = none`
 * with only `missedFrames`, while the same command answered normally minutes later, and `--list`
 * and `--latency` answer throughout. Polling it every second through such a window forks two
 * privileged shells a second for an answer that is not coming, which costs battery on the device
 * whose frame rate is being measured.
 *
 * So a run of lost polls parks the channel, and one poll in [reprobeAfterPolls] tries again. Parking
 * is a cost decision, not a claim that the measurement is impossible: the caller reports the reason
 * it has no reading from the poll itself, and a later re-probe can succeed without any user action.
 * A device that answers nothing at all is a device whose platform has no per-layer TimeStats; the
 * engine reports that as [com.catsmoker.app.telemetry.model.MetricReadStatus.Unsupported] rather
 * than asking for a privilege that cannot change it.
 *
 * Kept free of Android types so the give-up and re-probe boundaries are unit-tested rather than
 * implied by the poll loop.
 */
internal class SurfaceFlingerChannelGate(
    private val giveUpAfterLostPolls: Int,
    private val reprobeAfterPolls: Int
) {
    init {
        require(giveUpAfterLostPolls > 0) { "a channel that gives up on the first gap is not a gate" }
        require(reprobeAfterPolls > 0) { "a gate that never re-probes cannot recover" }
    }

    /** True while the channel is parked and the poll loop skips SurfaceFlinger. */
    var disabled = false
        private set

    private var consecutiveLost = 0
    private var pollsSinceReprobe = 0

    /** True when this tick should ask SurfaceFlinger; the re-probe tick re-enables it. */
    fun shouldPoll(): Boolean {
        if (!disabled) return true
        if (++pollsSinceReprobe < reprobeAfterPolls) return false
        disabled = false
        pollsSinceReprobe = 0
        consecutiveLost = 0
        return true
    }

    /** A real reading arrived: the channel works, however many gaps preceded it. */
    fun onReading() {
        consecutiveLost = 0
        pollsSinceReprobe = 0
        disabled = false
    }

    /** A poll produced nothing usable. Enough of them in a row means the channel is dead here. */
    fun onLost() {
        if (consecutiveLost < giveUpAfterLostPolls) consecutiveLost++
        if (consecutiveLost >= giveUpAfterLostPolls) disabled = true
    }

    /** Exposed for the test that pins how many losses it takes to hand over. */
    val lostPolls: Int get() = consecutiveLost
}
