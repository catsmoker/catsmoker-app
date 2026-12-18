package com.catsmoker.app.screens.home

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.catsmoker.app.telemetry.model.MetricsState
import kotlinx.coroutines.delay

/** The chart always shows the last thirty seconds, whatever the sample count turns out to be. */
internal const val HOME_CHART_WINDOW_MS = 30_000L

/** One sample per second; the chart's scroll speed follows from this and the window, not from frames. */
private const val HOME_CHART_SAMPLE_INTERVAL_MS = 1_000L

/**
 * One row of the Home chart: five readings taken at the same instant.
 *
 * The timestamp is what makes the chart honest. Every series used to be an independent list drawn
 * by index across the full width, so two channels with different lengths were silently interpolated
 * onto the same span — Ping with four samples and CPU with twelve were both stretched to the edges.
 * A row here is recorded once, at one instant, so all five series share a single x for that second,
 * and a channel that had no reading keeps `null` instead of borrowing a neighbour's value.
 *
 * `ram` holds the used gigabytes, not a ratio: `ramTotal` is still the y-axis bound, exactly like
 * the engine's `ramHistory` before this.
 */
data class ChartSample(
    val timestampMs: Long,
    val fps: Float? = null,
    val cpu: Float? = null,
    val ram: Float? = null,
    val temp: Float? = null,
    val ping: Float? = null
)

/**
 * The Home chart's fixed-time window: appends one [ChartSample] per second and forgets anything that
 * has scrolled past the left edge.
 *
 * Deliberately pure — no clock of its own, no coroutines, no Compose. [record] takes the timestamp
 * so a test can drive thirty seconds in a few lines, and so the UI can sample from the same
 * monotonic clock it will project with.
 *
 * A sample that is older than the window is dropped, except for the single newest one just before
 * the boundary. That anchor is what lets the line leave through the left edge at the same speed as
 * the rest of the chart: the chart clips its canvas, so the segment from the anchor to the first
 * in-window sample is cut cleanly instead of the whole series popping out one second early.
 */
class HomeChartTimeline(private val windowMs: Long = HOME_CHART_WINDOW_MS) {

    private val entries = ArrayList<ChartSample>(64)

    /** Upper bound for a window filled at one sample per second, plus the anchor and a spare. */
    private val maxSamples = (windowMs / HOME_CHART_SAMPLE_INTERVAL_MS).toInt() + 2

    /** The samples currently inside the window, oldest first. The last one is the right edge. */
    fun snapshot(): List<ChartSample> = entries.toList()

    /**
     * Appends one synchronized reading and returns the new window.
     *
     * A timestamp that does not advance is ignored rather than replacing the previous row: two
     * readings at one x would draw a vertical spike that never happened.
     */
    fun record(
        nowMs: Long,
        fps: Float?,
        cpu: Float?,
        ram: Float?,
        temp: Float?,
        ping: Float?
    ): List<ChartSample> {
        val previous = entries.lastOrNull()
        if (previous != null && nowMs <= previous.timestampMs) return snapshot()
        entries.add(ChartSample(nowMs, fps, cpu, ram, temp, ping))
        prune(nowMs)
        while (entries.size > maxSamples) entries.removeAt(0)
        return snapshot()
    }

    private fun prune(windowEndMs: Long) {
        val windowStartMs = homeChartWindowStartMs(windowEndMs, windowMs)
        var firstInside = 0
        while (firstInside < entries.size && entries[firstInside].timestampMs < windowStartMs) {
            firstInside++
        }
        val keepFrom = (firstInside - 1).coerceAtLeast(0)
        if (keepFrom > 0) entries.subList(0, keepFrom).clear()
    }
}

/** Left edge of a window ending at [windowEndMs]. */
internal fun homeChartWindowStartMs(
    windowEndMs: Long,
    windowMs: Long = HOME_CHART_WINDOW_MS
): Long = windowEndMs - windowMs

/**
 * Timestamp → x projection: the right edge is "now" and one second is exactly `width / windowSeconds`.
 *
 * This single function is why every line moves left together. Index-based mapping could not do it:
 * two seconds of samples spread over the full width moved at a speed that depended on how many
 * samples existed, so warming up looked like a different chart from a settled one.
 */
internal fun homeChartX(
    timestampMs: Long,
    windowEndMs: Long,
    widthPx: Float,
    windowMs: Long = HOME_CHART_WINDOW_MS
): Float = widthPx * ((timestampMs - homeChartWindowStartMs(windowEndMs, windowMs)).toFloat() / windowMs.toFloat())

/** Vertical hairline positions at every whole [stepMs] inside the window, in pixels. */
internal fun homeChartGridXs(
    windowEndMs: Long,
    widthPx: Float,
    stepMs: Long = 10_000L,
    windowMs: Long = HOME_CHART_WINDOW_MS
): List<Float> {
    val xs = ArrayList<Float>(4)
    var timestampMs = windowEndMs - stepMs
    while (timestampMs > homeChartWindowStartMs(windowEndMs, windowMs)) {
        xs.add(homeChartX(timestampMs, windowEndMs, widthPx, windowMs))
        timestampMs -= stepMs
    }
    return xs
}

/** One projected point. A plain pair so the geometry can be asserted without a graphics layer. */
internal data class HomeChartPoint(val x: Float, val y: Float)

/**
 * Largest timestamp step still treated as "the next tick" rather than as a hole.
 *
 * One second is the cadence, so a scheduling slip of a few hundred milliseconds must not break the
 * line; a step of more than 1.5 s means a tick was actually missed (Home stopped, the device dozed),
 * and the chart has no reading for that interval.
 */
internal const val HOME_CHART_MAX_SAMPLE_GAP_MS = 1_500L

/**
 * Projects one channel into contiguous path segments, breaking wherever a sample has no reading.
 *
 * Returns a list rather than a `Path` so a unit test can check exactly where the line breaks; the
 * draw code turns each segment into `moveTo`/`lineTo`, which is also why a paused channel leaves a
 * gap instead of a straight line bridging the interval it was never measured in.
 *
 * A timestamp step larger than [HOME_CHART_MAX_SAMPLE_GAP_MS] breaks the line for the same reason:
 * after a background pause the rows on either side are real, but the interval between them was never
 * sampled, and drawing across it would invent a trend.
 *
 * The vertical scale is the channel's own peak bounded below by [baseMax] — the same normalisation
 * the chart has always used — so a 45 % CPU load and a 60 FPS target do not share a scale.
 */
internal fun homeChartSeries(
    samples: List<ChartSample>,
    selector: (ChartSample) -> Float?,
    windowEndMs: Long,
    widthPx: Float,
    heightPx: Float,
    baseMax: Float,
    windowMs: Long = HOME_CHART_WINDOW_MS
): List<List<HomeChartPoint>> {
    if (samples.isEmpty() || widthPx <= 0f || heightPx <= 0f) return emptyList()

    var peak = 0f
    for (sample in samples) {
        val value = selector(sample)
        if (value != null && value.isFinite() && value > peak) peak = value
    }
    val scale = peak.coerceAtLeast(baseMax).coerceAtLeast(1f)

    val segments = ArrayList<List<HomeChartPoint>>(2)
    var current: ArrayList<HomeChartPoint>? = null
    var previousTimestampMs: Long? = null
    for (sample in samples) {
        val previous = previousTimestampMs
        previousTimestampMs = sample.timestampMs
        if (previous != null && sample.timestampMs - previous > HOME_CHART_MAX_SAMPLE_GAP_MS) {
            current = null
        }
        val value = selector(sample)
        if (value == null || !value.isFinite()) {
            // Every segment is already in `segments` when it is created, so a gap only ends the
            // run; re-adding here would emit the same segment twice.
            current = null
            continue
        }
        val point = HomeChartPoint(
            x = homeChartX(sample.timestampMs, windowEndMs, widthPx, windowMs),
            y = heightPx * (1f - value / scale)
        )
        val segment = current ?: ArrayList<HomeChartPoint>(maxSamplesFor(windowMs)).also {
            current = it
            segments.add(it)
        }
        segment.add(point)
    }
    return segments
}

/** Expected rows for a full window, used to size the segment lists up front. */
private fun maxSamplesFor(windowMs: Long): Int =
    (windowMs / HOME_CHART_SAMPLE_INTERVAL_MS).toInt() + 2

/**
 * Records the Home chart's rows, one per second, while Home is `STARTED`.
 *
 * The tick is a plain `delay`, not a frame callback: the cube already asks for a frame every
 * vertical blank, and sampling the chart from that loop would recompose the card at the panel rate
 * to produce one row a second. One `delay(1_000)` per second is the whole cadence.
 *
 * The current [state] and the live rate are read through [rememberUpdatedState], so the loop is not
 * restarted every time a reading changes — it would otherwise lose the accumulated window at the
 * live surface's 500 ms publish cadence.
 *
 * `fps` prefers the engine's external reading and falls back to the Home surface's own rate; when
 * the surface is paused that rate is null, so the FPS line simply has no sample for those seconds
 * while CPU, RAM, SoC and Ping keep recording. That is the honest gap the chart now draws.
 */
@Composable
fun rememberHomeChartSamples(
    state: MetricsState,
    liveFps: Int?
): List<ChartSample> {
    val timeline = remember { HomeChartTimeline() }
    var samples by remember { mutableStateOf<List<ChartSample>>(emptyList()) }
    val latestState = rememberUpdatedState(state)
    val latestLiveFps = rememberUpdatedState(liveFps)
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(timeline, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val reading = latestState.value
                samples = timeline.record(
                    nowMs = SystemClock.elapsedRealtime(),
                    fps = (reading.fps ?: latestLiveFps.value)?.toFloat(),
                    cpu = reading.cpuPercentage?.toFloat(),
                    ram = reading.ramUsedGb,
                    temp = reading.displayTempC,
                    ping = reading.pingMs?.toFloat()
                )
                delay(HOME_CHART_SAMPLE_INTERVAL_MS)
            }
        }
    }

    return samples
}
