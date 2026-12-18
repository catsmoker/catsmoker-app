package com.catsmoker.app.telemetry.parsers

/**
 * Frames per second and frame time from ftrace, for devices whose compositor reports no per-layer
 * counters.
 *
 * ## Why this exists
 *
 * On the measured device (POCO X3 NFC, Android 15) every cheaper sampled interface is empty for a
 * game: `dumpsys SurfaceFlinger --latency <layer>` returns only the panel period, per-layer
 * `--timestats` counters never advance (186 layers, 0 moved, while the display-wide counter advanced
 * by 296), and `dumpsys gfxinfo` counts only HWUI frames. The frame rate was therefore reported as
 * "unsupported on this device".
 *
 * It is not unsupported. SurfaceFlinger's producer side is visible to any `shell` caller through
 * ftrace: each buffer the app queues emits a `tracing_mark_write ... onFrameAvailable - <surface>`
 * marker carrying a monotonic timestamp. Counting those markers, and differencing their timestamps,
 * is a real measurement of the app's own frame production — no refresh-rate substitute involved.
 *
 * ## What was measured before it was written
 *
 * A 60 fps video, a 30 fps video and the same 60 fps video again, 3 s each, counted through
 * `atrace -t 3 gfx`:
 *
 * | source | `onFrameAvailable` in 3 s | implied rate |
 * | --- | --- | --- |
 * | 60 fps video | 180 | 60.0 |
 * | 30 fps video | 90 | 30.0 |
 * | 60 fps video (repeat) | 180 | 60.0 |
 *
 * One marker per queued frame, and the rate halves exactly when the source does. The 180-byte reply
 * (timestamps only) is what makes this affordable through a Binder channel that cannot carry the
 * 1.1 MB `--timestats` dump.
 *
 * ## Limits, stated rather than hidden
 *
 * - Tracing costs CPU on the device for as long as it runs; the caller must sample in short windows
 *   rather than trace continuously.
 * - A marker is one *queued* frame. Frames the compositor later drops still count, so this is the
 *   app's production rate, not a present rate. That is the number a player wants ("is the game
 *   rendering at 60?"), and it is why the row is labelled as the app's frame rate.
 * - The ftrace clock is the raw monotonic clock; only differences are used, so it does not matter
 *   where it starts.
 */
object AtraceFrameTraceParser {

    /** Below this many markers a rate is noise, not a measurement. */
    const val MIN_FRAMES = 6

    /**
     * One probe window's worth of marker timestamps.
     *
     * @param stdout lines of timestamps in seconds, as the on-device `sed` pipeline printed them.
     * @param windowMs how long the trace was asked to run for, used only as a sanity bound.
     * @param layerToken the layer fragment the pipeline filtered on, kept for the diagnostic line.
     */
    fun parse(
        stdout: String,
        windowMs: Long,
        layerToken: String
    ): SurfaceFlingerFrameTimeParser.GameLayer? {
        val buckets = buckets(stdout, windowMs) ?: return null
        val frames = stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { it.toDoubleOrNull() }.sorted().toList().size
        val spanSeconds = spans(stdout)?.let { it.second - it.first } ?: return null
        return SurfaceFlingerFrameTimeParser.GameLayer(
            name = layerToken,
            frameCount = frames,
            fps = ((frames - 1) * 1000.0 / (spanSeconds * 1000.0)).toFloat(),
            frameTime = SurfaceFlingerFrameTimeParser.statsFromBuckets(buckets, buckets.sumOf { it.second }),
            jankyFrames = null,
            timelineFrames = null
        )
    }

    /**
     * This window's frame durations as `[durationMs -> frames]` buckets.
     *
     * Shared with the engine's rolling window so the 1 % low can be measured over several seconds
     * whichever provider is answering — the compositor's histogram or these markers.
     */
    fun buckets(stdout: String, windowMs: Long): List<Pair<Int, Long>>? {
        val span = spans(stdout) ?: return null
        if (span.second - span.first > windowMs * MAX_SPAN_OVERSHOOT / 1000.0) return null
        val stamps = allStamps(stdout)
        if (stamps.size < MIN_FRAMES) return null
        val durationsMs = stamps.zipWithNext { a, b -> (b - a) * 1000.0 }
        val buckets = durationsMs
            .groupingBy { Math.round(it).toInt() }
            .eachCount()
            .map { (ms, count) -> ms to count.toLong() }
            .sortedBy { it.first }
        return buckets.takeIf { b -> b.sumOf { it.second } >= MIN_FRAMES }
    }

    /** Every parsed timestamp, ascending; empty when the reply carries nothing usable. */
    fun allStamps(stdout: String): List<Double> = stdout.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { it.toDoubleOrNull() }
        .sorted()
        .toList()

    /** First and last timestamp, when there are enough of them to describe a window. */
    private fun spans(stdout: String): Pair<Double, Double>? {
        val stamps = allStamps(stdout)
        if (stamps.size < MIN_FRAMES) return null
        return stamps.first() to stamps.last()
    }

    /** A span this much longer than the requested window means the data is not from this window. */
    private const val MAX_SPAN_OVERSHOOT = 2
}
