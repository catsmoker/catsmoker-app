package com.catsmoker.app.screens.home

import kotlin.math.roundToInt

/** One published reading from the Home live surface: integer rate and the mean interval behind it. */
data class LiveFrameSnapshot(
    val uiFps: Int?,
    val frameTimeMs: Double?
) {
    companion object {
        val Empty = LiveFrameSnapshot(uiFps = null, frameTimeMs = null)
    }
}

/**
 * Measures the frame clock the UI is actually drawn on.
 *
 * The engine deliberately excludes CatSmoker's own package, because the app must never present
 * its own process as a game's frame rate (see `FrameRateCapabilityTest`). Home therefore measures
 * its own frame callbacks — the refresh the user is looking at — and labels the result as a UI
 * reading, never as a game FPS.
 *
 * Two rules keep the number honest:
 * - a gap longer than [maximumSpikeNanos] is not a frame interval. Resuming from background or a
 *   stalled main thread would otherwise land as 3 FPS for a second; the window is dropped instead.
 * - no reading is published until the window holds at least [minimumWindowNanos] of samples, so the
 *   first frame after start cannot be shown as a rate.
 *
 * Measurement and display cadence are separate. Every accepted frame extends the window and
 * recomputes the mean, but the publishable [uiFps]/[frameTimeMs] pair is only refreshed every
 * [publishIntervalNanos]. At 120 Hz the mean moves by a fraction of a millisecond per frame, and
 * repainting the text 120 times a second made the digits flicker between neighbouring values
 * without telling the user anything new. Twice a second is fast enough to read as live and slow
 * enough that the number is stable. The published value is always a real average; only *when* it
 * is shown is throttled.
 *
 * Motion is kept separate from both. [phase] is the cube's normalised turn, advanced by [advance]
 * on every frame — including a spike, where the interval is clamped to [maximumTravelDeltaNanos]
 * instead of being dropped. The measurement window must forget a 900 ms pause; the cube must not
 * stop dead for it, or the surface's speed stops being a fair comparison between a smooth run and
 * a hitched one. Clamping also stops a 200 ms hitch from teleporting the cube, which would read as
 * a dropped frame even when none was dropped.
 */
class HomeLiveFrameMeter(
    private val windowNanos: Long = 750_000_000L,
    private val maximumSpikeNanos: Long = 250_000_000L,
    private val maximumTravelDeltaNanos: Long = 50_000_000L,
    private val minimumWindowNanos: Long = 250_000_000L,
    private val maximumIntervals: Int = 240,
    /** Cube turns per second: 0.28 is one calm full rotation every ~3.6 seconds. */
    private val cyclesPerSecond: Double = 0.28,
    /** How often the on-screen reading may change: twice a second. */
    private val publishIntervalNanos: Long = 500_000_000L
) {
    private val intervals = ArrayDeque<Long>()
    private var lastFrameNanos: Long? = null

    /** Latest real average, recomputed on every accepted frame; only published on cadence. */
    private var measuredUiFps: Int? = null
    private var measuredFrameTimeMs: Double? = null
    private var lastPublishedNanos: Long? = null

    var uiFps: Int? = null
        private set

    var frameTimeMs: Double? = null
        private set

    /** Total clamped draw time reproduced by [phase]; kept for tests and continuity checks. */
    var travelNanos: Long = 0L
        private set

    /** Normalised cube turn in `[0.0, 1.0)`. Double so an all-day session cannot drift. */
    var phase: Double = 0.0
        private set

    /** Drops the window, the anchor frame and the cube turn, so a resume restarts from zero. */
    fun reset() {
        intervals.clear()
        lastFrameNanos = null
        measuredUiFps = null
        measuredFrameTimeMs = null
        lastPublishedNanos = null
        uiFps = null
        frameTimeMs = null
        travelNanos = 0L
        phase = 0.0
    }

    fun onFrame(frameTimeNanos: Long): LiveFrameSnapshot {
        val previous = lastFrameNanos
        lastFrameNanos = frameTimeNanos
        if (previous == null) return snapshot()

        val delta = frameTimeNanos - previous
        if (delta <= 0L) return snapshot()
        if (delta > maximumSpikeNanos) {
            intervals.clear()
            measuredUiFps = null
            measuredFrameTimeMs = null
            // The next valid window publishes as soon as it exists; the text must not wait out a
            // cadence that belonged to the run before the stall.
            lastPublishedNanos = null
            uiFps = null
            frameTimeMs = null
            // lastFrameNanos already updated to the spike frame — it becomes the new anchor for
            // resume. The cube still moves, by the clamped amount, so the surface never freezes.
            advance(delta)
            return snapshot()
        }

        intervals.addLast(delta)
        while (intervals.size > 1 && intervals.sum() - intervals.first() >= windowNanos) {
            intervals.removeFirst()
        }
        while (intervals.size > maximumIntervals) {
            intervals.removeFirst()
        }
        recompute()
        publish(frameTimeNanos)
        advance(delta)
        return snapshot()
    }

    fun snapshot(): LiveFrameSnapshot = LiveFrameSnapshot(uiFps = uiFps, frameTimeMs = frameTimeMs)

    /** Advances the cube by at most [maximumTravelDeltaNanos] of the frame's real interval. */
    private fun advance(deltaNanos: Long) {
        val clamped = deltaNanos.coerceAtMost(maximumTravelDeltaNanos)
        travelNanos += clamped
        phase = (phase + clamped / 1_000_000_000.0 * cyclesPerSecond) % 1.0
    }

    /** Copies the latest average into the published pair — first reading at once, then on cadence. */
    private fun publish(frameTimeNanos: Long) {
        val fps = measuredUiFps
        val frameTime = measuredFrameTimeMs
        if (fps == null || frameTime == null) {
            uiFps = null
            frameTimeMs = null
            return
        }
        val last = lastPublishedNanos
        if (last == null || frameTimeNanos - last >= publishIntervalNanos) {
            uiFps = fps
            frameTimeMs = frameTime
            lastPublishedNanos = frameTimeNanos
        }
    }

    private fun recompute() {
        if (intervals.size < 2) {
            measuredUiFps = null
            measuredFrameTimeMs = null
            return
        }
        val span = intervals.sum()
        if (span < minimumWindowNanos) {
            measuredUiFps = null
            measuredFrameTimeMs = null
            return
        }
        val meanNanos = span.toDouble() / intervals.size
        if (meanNanos <= 0.0) {
            measuredUiFps = null
            measuredFrameTimeMs = null
            return
        }
        measuredUiFps = (1_000_000_000.0 / meanNanos).roundToInt()
        measuredFrameTimeMs = meanNanos / 1_000_000.0
    }
}
