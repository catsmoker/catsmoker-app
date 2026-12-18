package com.catsmoker.app.telemetry.parsers

import com.catsmoker.app.telemetry.parsers.SurfaceFlingerFrameTimeParser.FrameTimeStats

/**
 * The last few seconds of frame durations, so a 1 % low can be reported at all.
 *
 * ## Why a rolling window
 *
 * The compositor is sampled once a second, and one second of a 30-60 fps game is 30-60 frames — well
 * below the hundred a 1 % tail needs. Reporting the tail of a single interval would either be absent
 * forever (the row said "collecting…" permanently) or be computed from too few frames and report one
 * hitch as the sustained worst case. Accumulating a few seconds of real histograms gives the tail a
 * population without inventing anything: every frame counted here was queued by the app.
 *
 * ## What it is not
 *
 * Not a re-derivation of FPS or frame time — those stay per-interval, so the rate shown is the rate
 * now. Only the *tail* statistic, which is inherently about a population, is accumulated.
 */
internal class RollingFrameHistogram(
    private val windowMs: Long,
    private val maxIntervals: Int = 8
) {

    private class Slice(val atMs: Long, val buckets: Map<Int, Long>)

    private val slices = ArrayDeque<Slice>()

    /** Adds one interval's histogram and forgets anything older than the window. */
    fun add(atMs: Long, buckets: List<Pair<Int, Long>>) {
        if (buckets.isEmpty()) return
        slices.addLast(Slice(atMs, buckets.associate { it.first to it.second }))
        while (slices.isNotEmpty() && (atMs - slices.first().atMs > windowMs || slices.size > maxIntervals)) {
            slices.removeFirst()
        }
    }

    /** The window's statistics, or null while it still holds fewer than [MIN_TAIL_FRAMES] frames. */
    fun stats(): FrameTimeStats? {
        if (slices.isEmpty()) return null
        val merged = sortedMapOf<Int, Long>()
        slices.forEach { slice ->
            slice.buckets.forEach { (ms, count) -> merged[ms] = (merged[ms] ?: 0L) + count }
        }
        val buckets = merged.map { it.key to it.value }
        val total = buckets.sumOf { it.second }
        if (total < SurfaceFlingerFrameTimeParser.MIN_TAIL_FRAMES) return null
        return SurfaceFlingerFrameTimeParser.statsFromBuckets(buckets, total)
    }

    /** Frames currently in the window — what "collecting 45/100" counts. */
    fun samples(): Long = slices.sumOf { slice -> slice.buckets.values.sum() }

    /** Lets the engine drop the window when the target changes, so no frame crosses apps. */
    fun clear() = slices.clear()
}
