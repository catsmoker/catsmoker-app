package com.catsmoker.app.telemetry

/**
 * Decides whether the SurfaceFlinger frame-rate channel is still worth polling.
 *
 * The channel is chosen by privilege, not by whether it answers: with root or Shizuku the engine
 * commits to `dumpsys SurfaceFlinger --timestats`, and without them it counts its own vsyncs. On the
 * POCO X3 NFC (Android 15, 2026-11-27) the command does answer but its dump **sometimes carries no
 * `averageFPS` at all** — `--timestats -dump` reported `layerName = none` with only `missedFrames`,
 * while the same command answered normally minutes later (1–3 FPS on a static screen), and `--list`
 * and `--latency` answer throughout. Because the channel was chosen by privilege alone, the app had
 * no answer for those windows: it published "lost" and kept polling, so a run of them read as a
 * permanently unreadable FPS even though the vsync fallback was available and idle.
 *
 * So a run of lost polls hands the reading to the fallback, and one poll in [reprobeAfterPolls]
 * tries again — the fallback must not become the permanent answer either, because SurfaceFlinger is
 * the only channel that reports the *displayed* rate rather than this app's own.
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

    /** True while the fallback owns the reading; the poll loop then skips SurfaceFlinger. */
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
