package com.catsmoker.app.telemetry

import android.util.Log
import com.catsmoker.app.telemetry.model.MetricReadStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One line of evidence per measurement channel: which provider ran, what it answered, and why the
 * row says what it says.
 *
 * ## Why this exists
 *
 * The frame-rate rows spent a release saying "reading…" on a phone whose privilege was granted, and
 * nothing in the app could say which of the six things that can go wrong had happened: the target
 * package was never resolved, the command never ran, the command ran and answered nothing, the
 * answer could not be parsed, the counters never moved, or the numbers never reached the UI. A status
 * label alone cannot tell those apart — it is one word for six faults. Recording the provider, the
 * exit code, the timing and the surface name turns "it does not work" into a specific sentence.
 *
 * ## Where it goes
 *
 * [Log.i] on [TAG], which is the buffer the app's own Logs screen already streams
 * (`logcat -v threadtime -T 200`), so it is visible in-app with no new screen, no card on the main
 * interface, and nothing sent off the device. [rows] is for callers that want the latest record
 * without parsing log text.
 *
 * One line per *change* is written: a provider that fails identically every second for a minute is
 * one fact, and repeating it sixty times would push everything else out of the tail buffer.
 */
@Singleton
class MetricDiagnostics @Inject constructor() {

    /**
     * @param channel the metric family this record describes — `fps` covers the frame-time and
     *   1 %-low statistics because they come from the same histogram.
     * @param provider the concrete source that produced (or failed to produce) the reading.
     * @param status what the row will show.
     * @param foreground the package the reading is about, when one was identified.
     * @param surface the layer or surface that was selected, when the provider names one.
     * @param privilege the privilege channel that was used, e.g. `shizuku:granted/uid=0`.
     * @param execMs how long the provider call took, when it was measured.
     * @param exitCode the command's exit status, when one exists.
     * @param detail a short, single-line, sanitized note — layer count, histogram total, error class.
     * @param samples how many frame samples the window carried.
     * @param lastOkAtMs `elapsedRealtime` of the last successful reading for this channel.
     */
    data class Record(
        val channel: String,
        val provider: String,
        val status: MetricReadStatus,
        val foreground: String? = null,
        val surface: String? = null,
        val privilege: String? = null,
        val execMs: Long? = null,
        val exitCode: Int? = null,
        val detail: String? = null,
        val samples: Long? = null,
        val lastOkAtMs: Long? = null
    ) {
        /** The one line this record becomes in logcat, and in the Logs screen. */
        fun format(nowMs: Long): String = buildString {
            append("channel=").append(channel)
            append(" provider=").append(provider)
            append(" status=").append(status.name)
            foreground?.let { append(" fg=").append(it) }
            surface?.let { append(" surface=").append(surface) }
            privilege?.let { append(" priv=").append(it) }
            execMs?.let { append(" execMs=").append(it) }
            exitCode?.let { append(" exit=").append(it) }
            samples?.let { append(" samples=").append(it) }
            lastOkAtMs?.let { append(" lastOkAgoMs=").append((nowMs - it).coerceAtLeast(0)) }
            detail?.let { append(" detail=\"").append(it.take(DETAIL_LIMIT).replace('\n', ' ')).append('"') }
        }

        private companion object {
            const val DETAIL_LIMIT = 200
        }
    }

    private val _rows = MutableStateFlow<Map<String, Record>>(emptyMap())

    /** Latest record per channel, for a caller that wants structure rather than log text. */
    val rows: StateFlow<Map<String, Record>> = _rows.asStateFlow()

    /** The last line written, so an identical repeat is not logged again. */
    private val lastLines = mutableMapOf<String, String>()

    fun record(record: Record) {
        _rows.update { it + (record.channel to record) }
        val now = android.os.SystemClock.elapsedRealtime()
        val line = record.format(now)
        // Progress counts as news even when the status repeats: a rising sample count or a new
        // surface names a different fact and is worth a line.
        val key = line.substringBefore(" lastOkAgoMs=").substringBefore(" samples=")
        if (lastLines.put(record.channel, key) == key) return
        Log.i(TAG, line)
    }

    companion object {
        const val TAG = "CatsmokerTelemetry"
    }
}
