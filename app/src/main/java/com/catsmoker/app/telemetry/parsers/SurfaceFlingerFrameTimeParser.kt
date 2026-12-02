package com.catsmoker.app.telemetry.parsers

/**
 * The busiest attributable layer in a SurfaceFlinger TimeStats window. Layer fields
 * stay together so a missing histogram or FrameTimeline counter remains unavailable.
 */
object SurfaceFlingerFrameTimeParser {

    data class FrameTimeStats(
        val p95Ms: Int,
        val p99Ms: Int,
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

    private fun histogramDelta(before: Map<Int, Long>?, after: Map<Int, Long>?): FrameTimeStats? {
        if (before == null || after == null) return null
        val buckets = (before.keys + after.keys).sorted().map { ms ->
            val difference = after.getOrDefault(ms, 0) - before.getOrDefault(ms, 0)
            if (difference < 0L) return null
            ms to difference
        }
        val total = buckets.sumOf { it.second }
        if (total <= 0L) return null
        return FrameTimeStats(
            p95Ms = percentile(buckets, total, 95),
            p99Ms = percentile(buckets, total, 99),
            samples = total
        )
    }

    /** Nearest-rank percentile over ascending histogram buckets (null-safe by construction). */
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
