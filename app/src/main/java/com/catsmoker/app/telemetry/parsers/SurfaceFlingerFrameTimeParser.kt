package com.catsmoker.app.telemetry.parsers

/**
 * The busiest attributable layer in a SurfaceFlinger TimeStats window. Layer fields
 * stay together so a missing histogram or FrameTimeline counter remains unavailable.
 */
object SurfaceFlingerFrameTimeParser {

    /**
     * Frame-time statistics from one `present2present` histogram delta.
     *
     * @param avgMs mean frame duration over the window, weighted by bucket count.
     * @param onePercentLowFps 1000 / (mean duration of the slowest 1 % of frames). The mean of the
     *   slowest tail rather than the single worst frame, which one 300 ms hitch would dominate.
     */
    data class FrameTimeStats(
        val p95Ms: Int,
        val p99Ms: Int,
        val avgMs: Int,
        val onePercentLowFps: Int?,
        val samples: Long
    )

    data class GameLayer(
        val name: String,
        val frameCount: Int,
        val fps: Float,
        val frameTime: FrameTimeStats?,
        val jankyFrames: Int?,
        val timelineFrames: Int?
    )

    data class LayerCounters(
        val frames: Int,
        val histogram: Map<Int, Long>?,
        val jankyFrames: Int?,
        val timelineFrames: Int?
    )

    private val LAYER_NAME = Regex("""(?m)^[ \t]*layerName[ \t]*=[ \t]*(.+)$""")
    private val SURFACE_VIEW_PREFIX = Regex("""^(?:[0-9a-fA-F]+[ \t]+)?SurfaceView(?:\[| - )""")
    private val PACKAGE_NAME = Regex("""(?m)^[ \t]*packageName[ \t]*=[ \t]*([^\r\n]*)""")
    private val TOTAL_FRAMES = Regex("""(?m)^[ \t]*totalFrames[ \t]*=[ \t]*(\d+)[ \t]*$""")
    private val STATS_START = Regex("""(?m)^[ \t]*statsStart[ \t]*=[ \t]*(\d+)[ \t]*$""")
    private val JANKY_FRAMES = Regex("""(?m)^[ \t]*jankyFrames[ \t]*=[ \t]*(\d+)[ \t]*$""")
    private val TIMELINE_FRAMES = Regex("""(?m)^[ \t]*totalTimelineFrames[ \t]*=[ \t]*(\d+)[ \t]*$""")
    private val LAYER_HISTOGRAM = Regex("""present2present histogram is as below:""")
    private val BUCKET = Regex("""(\d+)ms=(\d+)""")

    fun collectionStart(dump: String): Long? =
        STATS_START.find(dump)?.groupValues?.get(1)?.toLongOrNull()

    /**
     * The dump's own device-wide frame counter: `totalFrames` in the block before the first layer.
     *
     * Only useful as a cross-check. On some ROMs the compositor keeps this counter moving while the
     * per-layer counters it prints alongside it stay frozen, so comparing the two is the only way to
     * prove that a still per-layer reading means "this platform does not report per-layer statistics"
     * rather than "nothing is being drawn" — see `MetricsEngine.pollSurfaceFlingerFps`.
     */
    fun globalFrames(dump: String): Int? {
        val layerless = dump.substringBefore("layerName")
        return TOTAL_FRAMES.find(layerless)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun parseCounters(dump: String, packageName: String): Map<String, LayerCounters> {
        val layers = LAYER_NAME.findAll(dump).toList()
        return layers.mapIndexedNotNull { index, header ->
            val name = header.groupValues[1].trim()
            val block = dump.substring(header.range.last + 1, layers.getOrNull(index + 1)?.range?.first ?: dump.length)
            val reportedPackage = PACKAGE_NAME.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val component = SURFACE_VIEW_PREFIX.replaceFirst(name, "")
            val belongsToGame = if (reportedPackage.isNotEmpty()) reportedPackage == packageName
                else component.startsWith("$packageName/")
            if (!belongsToGame) return@mapIndexedNotNull null

            val frames = TOTAL_FRAMES.find(block)?.groupValues?.get(1)?.toIntOrNull()
                ?: return@mapIndexedNotNull null
            val histogram = LAYER_HISTOGRAM.find(block)?.let { parseHistogram(block.substring(it.range.last)) }
            val timeline = TIMELINE_FRAMES.find(block)?.groupValues?.get(1)?.toIntOrNull()
            val janky = JANKY_FRAMES.find(block)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { timeline != null && it <= timeline }
            name to LayerCounters(frames, histogram, janky, timeline)
        }.groupingBy { it.first }.reduce { name, accumulated, next ->
            // SurfaceFlinger can print the same layer once per display/render-rate bucket.
            name to merge(accumulated.second, next.second)
        }.mapValues { (_, entry) -> entry.second }
    }

    private fun merge(first: LayerCounters, second: LayerCounters): LayerCounters {
        val before = first.histogram
        val after = second.histogram
        val histogram = if (before != null && after != null) {
            (before.keys + after.keys).associateWith { before.getOrDefault(it, 0) + after.getOrDefault(it, 0) }
        } else null
        return LayerCounters(
            first.frames + second.frames,
            histogram,
            sum(first.jankyFrames, second.jankyFrames),
            sum(first.timelineFrames, second.timelineFrames)
        )
    }

    private fun sum(first: Int?, second: Int?): Int? =
        if (first != null && second != null) first + second else null

    fun interval(
        previous: Map<String, LayerCounters>,
        current: Map<String, LayerCounters>,
        elapsedMs: Long
    ): GameLayer? {
        if (elapsedMs <= 0) return null
        return current.mapNotNull { (name, after) ->
            val before = previous[name] ?: return@mapNotNull null
            val frames = (after.frames - before.frames).takeIf { it > 0 } ?: return@mapNotNull null
            val timeline = delta(before.timelineFrames, after.timelineFrames)?.takeIf { it > 0 }
            val jank = delta(before.jankyFrames, after.jankyFrames)?.takeIf { timeline != null && it <= timeline }
            GameLayer(name, frames, frames * (1000f / elapsedMs), histogramDelta(before.histogram, after.histogram), jank, timeline)
        }.maxWithOrNull(compareBy<GameLayer> { it.frameCount }.thenBy { it.name })
    }

    private fun delta(before: Int?, after: Int?): Int? =
        if (before != null && after != null && after >= before) after - before else null

    private fun parseHistogram(text: String): Map<Int, Long>? {
        val line = text.lineSequence()
            .drop(1)
            .firstOrNull { it.isNotBlank() }
            ?: return null
        return BUCKET.findAll(line).mapNotNull { match ->
            val ms = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val count = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            ms to count
        }.toMap().takeIf { it.isNotEmpty() }
    }

    /**
     * This interval's frame durations, as ascending `[durationMs -> frames]` buckets.
     *
     * Exposed separately from [histogramDelta] because a one-second interval carries only 30-60
     * frames, and a 1 % tail needs a hundred: the caller accumulates several intervals and asks for
     * the statistics once the window is long enough. Guessing a tail from 40 frames would report a
     * single hitch as the sustained worst case.
     */
    fun histogramBuckets(
        before: Map<Int, Long>?,
        after: Map<Int, Long>?
    ): List<Pair<Int, Long>>? {
        if (before == null || after == null) return null
        return (before.keys + after.keys).sorted().map { ms ->
            val difference = after.getOrDefault(ms, 0) - before.getOrDefault(ms, 0)
            if (difference < 0L) return null
            ms to difference
        }.takeIf { buckets -> buckets.any { it.second > 0L } }
    }

    private fun histogramDelta(before: Map<Int, Long>?, after: Map<Int, Long>?): FrameTimeStats? {
        val buckets = histogramBuckets(before, after) ?: return null
        return statsFromBuckets(buckets, buckets.sumOf { it.second })
    }

    /**
     * Frame-time statistics from ascending `[durationMs -> frameCount]` buckets.
     *
     * Shared with [AtraceFrameTraceParser], which derives the same buckets from individual marker
     * timestamps instead of the compositor's histogram: a rate is only comparable between the two
     * sources if both apply the same percentile rule, the same 1 %-low rule and the same
     * minimum-sample gate.
     */
    fun statsFromBuckets(buckets: List<Pair<Int, Long>>, total: Long): FrameTimeStats? {
        if (total <= 0L || buckets.isEmpty()) return null
        return FrameTimeStats(
            p95Ms = percentile(buckets, total, 95),
            p99Ms = percentile(buckets, total, 99),
            avgMs = weightedMeanMs(buckets, total),
            onePercentLowFps = onePercentLow(buckets, total),
            samples = total
        )
    }

    /** Count-weighted mean bucket duration, in whole milliseconds. */
    private fun weightedMeanMs(buckets: List<Pair<Int, Long>>, total: Long): Int {
        val weighted = buckets.sumOf { (ms, count) -> ms.toDouble() * count }
        return Math.round(weighted / total).toInt()
    }

    /**
     * 1 % low FPS: the mean duration of the slowest 1 % of frames, converted to a rate.
     *
     * The window must carry at least [MIN_TAIL_FRAMES] frames before a 1 % tail is meaningful —
     * with 40 frames the "slowest 1 %" is a fraction of a frame, and rounding that up would report
     * a single hitch as the sustained worst case. Buckets are walked from slowest to fastest until
     * the tail is covered, then the covered part of the boundary bucket is counted pro rata so the
     * tail size is exact rather than a whole bucket too large.
     */
    private fun onePercentLow(buckets: List<Pair<Int, Long>>, total: Long): Int? {
        if (total < MIN_TAIL_FRAMES) return null
        val tail = maxOf(1L, total / 100L)
        var remaining = tail
        var durationSum = 0.0
        for ((ms, count) in buckets.asReversed()) {
            if (remaining <= 0L) break
            val taken = minOf(count, remaining)
            durationSum += ms.toDouble() * taken
            remaining -= taken
        }
        if (remaining > 0L) return null
        val meanMs = durationSum / tail
        if (meanMs <= 0.0) return null
        return Math.round(1000.0 / meanMs).toInt()
    }

    /** Nearest-rank percentile over ascending histogram buckets (null-safe by construction). */
    /** Below this many frames the 1 % tail is smaller than one frame and is not reported. */
    const val MIN_TAIL_FRAMES = 100L

    private fun percentile(buckets: List<Pair<Int, Long>>, total: Long, p: Int): Int {
        val rank = (total * p + 99L) / 100L
        var cumulative = 0L
        for ((ms, count) in buckets) {
            cumulative += count
            if (cumulative >= rank) return ms
        }
        return buckets.last().first
    }
}
