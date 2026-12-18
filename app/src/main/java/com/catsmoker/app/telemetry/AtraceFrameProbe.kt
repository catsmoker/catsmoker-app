package com.catsmoker.app.telemetry

import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.telemetry.parsers.AtraceFrameTraceParser
import com.catsmoker.app.telemetry.parsers.SurfaceFlingerFrameTimeParser

/**
 * The frame-rate provider that works when the compositor's own counters do not.
 *
 * It asks ftrace for one short window of SurfaceFlinger's production markers and filters them on the
 * device, so the reply that crosses Binder is a list of timestamps (a few hundred bytes) rather than
 * the multi-megabyte trace. See [AtraceFrameTraceParser] for the measurements that justify it and for
 * what the number does and does not mean.
 *
 * ## Why the filter runs on the device
 *
 * `atrace -t 1 gfx` produced ~59 000 trace lines / ~10 MB of text for three seconds on the measured
 * device. Returning that through Shizuku is the same failure the 1.1 MB `--timestats` dump hit
 * (`DeadObjectException: Transaction failed on small parcel`). The `sed` stage therefore keeps only
 * the marker timestamps for one layer, which is 30-60 short lines per second.
 *
 * ## Cost
 *
 * Tracing is not free and this class cannot make it free: each sample is a real trace of the render
 * path for [TRACE_WINDOW_MS]. The engine samples one window every [CYCLE_MS] rather than tracing
 * continuously, and prefers any cheaper provider that is actually producing numbers.
 */
class AtraceFrameProbe(private val shellRunner: ShellRunner) {

    data class Result(
        val layer: SurfaceFlingerFrameTimeParser.GameLayer?,
        val execMs: Long,
        val exitCode: Int,
        val detail: String,
        /** This window's frame durations, for the rolling 1 %-low window. */
        val buckets: List<Pair<Int, Long>> = emptyList()
    )

    /**
     * Counts the frames [packageName] queued during one trace window.
     *
     * @param packageName the foreground app; it is only ever substituted into a `sed` address, and
     *   package names are `[A-Za-z0-9._]`, so it cannot break out of the program.
     */
    suspend fun probe(packageName: String, windowMs: Long = TRACE_WINDOW_MS): Result {
        val token = surfaceToken(packageName)
        val started = android.os.SystemClock.elapsedRealtime()
        val result = shellRunner.execResult(
            command(token, windowMs),
            allowAppFallback = false
        )
        val execMs = android.os.SystemClock.elapsedRealtime() - started
        if (!result.isSuccess) {
            return Result(null, execMs, result.exitCode, "atrace exit ${result.exitCode}")
        }
        val markers = result.stdout.lineSequence().count { it.isNotBlank() }
        return Result(
            layer = AtraceFrameTraceParser.parse(result.stdout, windowMs, token),
            execMs = execMs,
            exitCode = result.exitCode,
            detail = if (markers < AtraceFrameTraceParser.MIN_FRAMES) {
                "markers=$markers (need >= ${AtraceFrameTraceParser.MIN_FRAMES})"
            } else {
                "markers=$markers"
            },
            buckets = AtraceFrameTraceParser.buckets(result.stdout, windowMs).orEmpty()
        )
    }

    companion object {
        /**
         * One sample window, and the reason it is a whole second.
         *
         * `atrace -t` counts **seconds**, not milliseconds. Passing a millisecond figure is measured
         * on the device as a hung probe: `atrace -t 700` is an eleven-minute trace, the privileged
         * channel abandoned it after sixty seconds, and the abandoned readers blocked the device's
         * tracer for everything else afterwards. One second carries 30 markers at 30 fps and 60 at
         * 60 fps — comfortably above the parser's minimum — and finishes in about 1.4 s.
         */
        const val TRACE_WINDOW_MS = 1_000L

        /**
         * How often the engine may open a new window.
         *
         * A trace runs on the render path, so this is the difference between measuring a game and
         * slowing it down: one second of tracing every three leaves the render path alone for
         * two-thirds of the time and still refreshes the row every three seconds.
         *
         * Raising it to five seconds to save that ~1.3 s probe was tried and reverted. It made no
         * measurable difference to the probe count — the loop repeats its last window until that
         * reading is ten seconds old and only then probes again, so the cadence is governed by
         * staleness, not by this constant — and it halved the frames reaching the 1 % low: the row sat
         * at "collecting 76/100" in a static scene, which is the defect this whole round started
         * with.
         */
        const val CYCLE_MS = 3_000L

        /** Small on purpose: the filter discards most of it, so a large buffer only wastes memory. */
        private const val BUFFER_KB = 4096

        /**
         * The layer fragment to filter on.
         *
         * A game's window is a `SurfaceView[<pkg>/...]` layer (Unity, Unreal, and every other native
         * renderer present through a `SurfaceView`); matching only the package would also count the
         * activity's own buffer layer and inflate the rate.
         */
        internal fun surfaceToken(packageName: String): String = "SurfaceView[$packageName/"

        /**
         * Escapes a layer fragment for use as a `sed` address.
         *
         * `SurfaceView[com.tencent.ig/` carries characters that mean something else in a regular
         * expression: `[` opens a bracket expression (unterminated, which `sed` rejects with
         * "bad pattern"), `.` matches any character, and `/` would end the address itself. Measured
         * on the device: leaving `[` unescaped made the whole pipeline fail and read as "no frames".
         */
        internal fun escapeSedAddress(token: String): String {
            val escaped = StringBuilder(token.length + 8)
            token.forEach { char ->
                if (char in SED_META) escaped.append('\\')
                escaped.append(char)
            }
            return escaped.toString()
        }

        /**
         * The on-device pipeline.
         *
         * The trailing `sed` is what keeps the reply small enough for the privileged channel: it
         * drops every line that is not a production marker for this layer, then keeps only the
         * timestamp field. `2>/dev/null` swallows atrace's own "capturing trace..." chatter.
         */
        internal fun command(token: String, windowMs: Long): String = buildString {
            // Seconds, not milliseconds: see [TRACE_WINDOW_MS].
            append("atrace -t ")
            append(windowMs / 1_000L)
            append(" -b ")
            append(BUFFER_KB)
            append(" gfx 2>/dev/null | sed -nE '/onFrameAvailable/!d; /")
            append(escapeSedAddress(token))
            append("/!d; s/.* ([0-9]+\\.[0-9]+): tracing_mark_write.*/\\1/p'")
        }

        private const val SED_META = "[]()./*^$+?|{}\\"
    }
}
