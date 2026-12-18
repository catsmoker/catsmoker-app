package com.catsmoker.app.telemetry

/**
 * Cost accounting for the engine's polling loops.
 *
 * Every row on the overlay is fed by a loop, and the loops share one privileged channel that costs
 * hundreds of milliseconds per command. When the app spent a few percent of a core behind a dark
 * screen there was no way to say *which* loop was spending it: `execMs` exists only on the
 * frame-rate channel. This closes the aggregated sums and emits one line per window, so a cost
 * question is answered by reading a log rather than by guessing from the process's total CPU.
 *
 * Deliberately not a `MetricDiagnostics` record: that is a per-metric, deduplicated *state* for the
 * user-facing diagnostics view. This is per-loop accounting for whoever is looking at a log, and it
 * must stay quiet enough to leave on (one line per loop per window, not one per iteration).
 */
class LoopTiming(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clock: () -> Long
) {

    private class Window(var rounds: Int = 0, var totalMs: Long = 0L, var maxMs: Long = 0L)

    private val windows = LinkedHashMap<String, Window>()
    private var windowStartMs = clock()

    /**
     * Records one iteration of [name] taking [durationMs].
     *
     * @return a finished line for every loop when the window closes, otherwise null.
     */
    fun record(name: String, durationMs: Long): List<String>? {
        synchronized(this) {
            val window = windows.getOrPut(name) { Window() }
            window.rounds++
            window.totalMs += durationMs
            if (durationMs > window.maxMs) window.maxMs = durationMs
            val now = clock()
            if (now - windowStartMs < windowMs) return null
            val lines = windows.map { (loop, w) ->
                val mean = if (w.rounds == 0) 0L else w.totalMs / w.rounds
                "loop=$loop rounds=${w.rounds} mean=${mean}ms max=${w.maxMs}ms window=${now - windowStartMs}ms"
            }
            windows.clear()
            windowStartMs = now
            return lines
        }
    }

    companion object {
        /** One line per loop per minute is quiet in a log and fine-grained enough to spot a hog. */
        const val DEFAULT_WINDOW_MS = 60_000L
    }
}
