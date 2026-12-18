package com.catsmoker.app.screens.gaming.performanceoverlay

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.catsmoker.app.R
import com.catsmoker.app.telemetry.model.CpuClusterReading
import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.model.MetricsState
import java.util.Locale

/**
 * The families the readout's rows are grouped into.
 *
 * Eleven separate switches in one flat column was a wall of controls with no shape to it: FPS sat
 * next to power draw and nothing said which rows answer the same question. The groups are the
 * question each row answers, so the selector can be read in four short glances instead of eleven
 * lines, and each group reports how many of its rows are on.
 *
 * The membership is derived from [OverlayMetric.group] rather than declared here, so a metric cannot
 * belong to no group or to two of them.
 */
enum class OverlayMetricGroup(@StringRes val labelRes: Int) {
    Performance(R.string.gt_overlay_group_performance),
    Cpu(R.string.gt_overlay_group_cpu),
    Gpu(R.string.gt_overlay_group_gpu),
    Memory(R.string.gt_overlay_group_memory),
    Thermal(R.string.gt_overlay_group_thermal);

    /** This group's rows, in declaration order — the same order the overlay prints them in. */
    val metrics: List<OverlayMetric> get() = OverlayMetric.entries.filter { it.group == this }

    companion object {
        /** Every group that owns at least one row, so an empty heading can never be drawn. */
        val populated: List<OverlayMetricGroup> get() = entries.filter { it.metrics.isNotEmpty() }
    }
}

/**
 * Every row the performance overlay can show, its label, and what it is worth switching on.
 *
 * The overlay used to draw a fixed list of nine rows with English labels compiled into the service,
 * so a metric nobody wanted still took a line on screen and every label was untranslated. A row is
 * now a value in this enum: the service builds one line per enabled entry, and the label comes from
 * a resource.
 *
 * [defaultVisible] is deliberately conservative — FPS, 1 % low, Hz, CPU and GPU. Advanced rows exist,
 * are one tap away, and are off until asked for, because a nine-line block over a game is worse than
 * a five-line one that can be extended.
 *
 * Declaration order is the overlay's print order and the storage order; the selector groups these
 * values by [group] but never reorders them.
 *
 * @param requiresPrivilege the row can only be filled through a privileged channel (root or
 *   Shizuku). Kept as a *requirement* rather than a hidden flag: the row stays visible and
 *   selectable without the privilege, it just says what it is waiting for.
 * @param minSdk the API level the underlying measurement needs regardless of privilege.
 *
 * The colour a metric's *value* is drawn in is not here: it comes from [OverlayPalette], which the
 * user can edit as a whole. A second per-metric colour would be a setting nobody could change.
 */
enum class OverlayMetric(
    @StringRes val labelRes: Int,
    val group: OverlayMetricGroup,
    val defaultVisible: Boolean,
    val requiresPrivilege: Boolean = false,
    val minSdk: Int = MIN_SDK_ANY
) {
    Fps(R.string.overlay_label_fps, OverlayMetricGroup.Performance, true, requiresPrivilege = true),
    Low1(R.string.overlay_label_low1, OverlayMetricGroup.Performance, true, requiresPrivilege = true),
    Hz(R.string.overlay_label_hz, OverlayMetricGroup.Performance, true),
    FrameTime(R.string.overlay_label_frametime, OverlayMetricGroup.Performance, false, requiresPrivilege = true),
    Cpu(R.string.overlay_label_cpu, OverlayMetricGroup.Cpu, true),
    CpuClocks(R.string.overlay_label_cpuclocks, OverlayMetricGroup.Cpu, false),
    Gpu(R.string.overlay_label_gpu, OverlayMetricGroup.Gpu, true),
    Ram(R.string.overlay_label_ram, OverlayMetricGroup.Memory, false),
    Temp(R.string.overlay_label_temp, OverlayMetricGroup.Thermal, false),
    Thermal(R.string.overlay_label_thermal, OverlayMetricGroup.Thermal, false, minSdk = 30),
    Power(R.string.overlay_label_power, OverlayMetricGroup.Thermal, false);

    companion object {
        fun fromName(name: String): OverlayMetric? = entries.firstOrNull { it.name == name }

        val defaults: Set<String> = entries.filter { it.defaultVisible }.map { it.name }.toSet()

        /** The rows selected with nothing stored yet — FPS, 1 % low, Hz, CPU, GPU. */
        val defaultSelection: Set<OverlayMetric> get() = entries.filter { it.defaultVisible }.toSet()
    }
}

/**
 * What a selector row can say about this device right now.
 *
 * The distinction that matters is between *a permission this user can grant* and *a capability the
 * hardware or the OS does not have*. Collapsing the two into one grey row is what produced the
 * "needs root/Shizuku" message on a phone whose Shizuku access was already granted.
 */
enum class MetricAvailability(@StringRes val reasonRes: Int?) {
    /** The row can be measured; [reasonRes] is null because there is nothing to explain. */
    Available(null),

    /** Reachable, but only through root or Shizuku, and this device has neither right now. */
    NeedsPrivilege(R.string.core_read_privilege),

    /** The OS this app is running on has no API for this measurement, privilege or not. */
    NeedsNewerAndroid(R.string.core_read_android_unsupported)
}

/**
 * The device facts availability depends on, passed in rather than read from a global so the rule
 * stays a pure function that a unit test can pin.
 *
 * @param sdkInt `Build.VERSION.SDK_INT`.
 * @param hasPrivilege whether a privileged channel (root or granted Shizuku) can execute commands.
 */
data class MetricEnvironment(val sdkInt: Int, val hasPrivilege: Boolean)

/** Which of the three answers applies to this row on this device. */
fun OverlayMetric.availability(environment: MetricEnvironment): MetricAvailability = when {
    minSdk > environment.sdkInt -> MetricAvailability.NeedsNewerAndroid
    requiresPrivilege && !environment.hasPrivilege -> MetricAvailability.NeedsPrivilege
    else -> MetricAvailability.Available
}

/**
 * The one-tap selections offered above the groups.
 *
 * [Essential] is exactly the set a fresh install starts with, so a user who made a mess of the
 * selection has a way back that does not require remembering which five rows those were.
 */
enum class OverlayMetricPreset(@StringRes val labelRes: Int) {
    Essential(R.string.gt_overlay_preset_essential),
    All(R.string.gt_overlay_preset_all),
    Clear(R.string.gt_overlay_clear);

    /** The selection this preset applies. */
    val selection: Set<OverlayMetric> get() = when (this) {
        Essential -> OverlayMetric.defaultSelection
        All -> OverlayMetric.entries.toSet()
        Clear -> emptySet()
    }
}

/**
 * Which rows the user chose, persisted by name so a new metric can be added without rewriting the
 * stored set and a removed one cannot resurrect a row nobody can see how to switch off.
 *
 * An empty stored set is a legitimate answer — the Clear preset — and is distinguished from "nothing
 * has been stored yet", which is what resolves to the defaults. The previous version folded the two
 * together and silently re-enabled five rows after the user cleared them.
 */
class OverlayMetricPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)

    fun enabled(): Set<OverlayMetric> {
        val stored = prefs.getStringSet(KEY, null) ?: return OverlayMetric.defaultSelection
        return stored.mapNotNull { OverlayMetric.fromName(it) }.toSet()
    }

    fun setEnabled(enabled: Set<OverlayMetric>) {
        prefs.edit { putStringSet(KEY, enabled.map { it.name }.toSet()) }
    }

    private companion object {
        const val KEY = "overlay_metrics"
    }
}

/** "No minSdk requirement" for a metric the platform serves at any level this app ships to. */
private const val MIN_SDK_ANY = 0

/**
 * Turns metric values into the short strings the overlay draws.
 *
 * Pure and separated from the service so the arithmetic — unit conversions, the percentile triple,
 * the cluster list — is unit-tested rather than verified by looking at a phone. Every function
 * returns null when its inputs cannot produce an honest string, and the caller prints the metric's
 * [MetricReadStatus] label instead of a dash or a zero.
 */
object OverlayFormat {

    fun fps(value: Int?): String? = value?.toString()

    /** 1 % low is a frame rate like any other; it is only shown once the window has a real tail. */
    fun low1(value: Int?): String? = value?.toString()

    fun hz(value: Float?): String? {
        val v = value?.takeIf { it.isFinite() && it > 0f } ?: return null
        return String.format(Locale.US, "%.1f Hz", v)
    }

    /** `avg / p95 / p99 ms` — the three frame-time facts from one histogram, or nothing. */
    fun frameTime(avgMs: Int?, p95Ms: Int?, p99Ms: Int?): String? {
        val avg = avgMs ?: return null
        val p95 = p95Ms ?: return null
        val p99 = p99Ms ?: return null
        return "$avg/$p95/$p99 ms"
    }

    fun cpu(percent: Int?): String? = percent?.let { "$it%" }

    /**
     * Current frequency of every cluster, little to big, in GHz.
     *
     * A cluster whose `cur_freq` could not be read is printed as its maximum with a `?`, never as
     * 0 GHz: an unreadable node and a powered-down cluster are different facts, and the topology
     * still matters even when one number is missing. [KernelInfo.clusterReadings] already reports
     * an unreadable node as null, so a value that arrives here as 0 is a real offline cluster.
     */
    fun clocks(clusters: List<CpuClusterReading>): String? {
        if (clusters.isEmpty()) return null
        val parts = clusters.map { cluster ->
            val mhz = cluster.currentMhz
            if (mhz == null) {
                String.format(Locale.US, "?%.1f", cluster.maxMhz / 1000f)
            } else {
                String.format(Locale.US, "%.1f", mhz / 1000f)
            }
        }
        return parts.joinToString(" / ") + " GHz"
    }

    /** `34% 490MHz` — utilization and clock, either half omitted when it was not read. */
    fun gpu(utilizationPercent: Int?, clockMhz: Int?): String? {
        val parts = listOfNotNull(
            utilizationPercent?.let { "$it%" },
            clockMhz?.let { "${it}MHz" }
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    fun ram(usedGb: Float?, totalGb: Float?): String? {
        val used = usedGb ?: return null
        return if (totalGb != null) {
            String.format(Locale.US, "%.1f / %.1f GB", used, totalGb)
        } else {
            String.format(Locale.US, "%.1f GB", used)
        }
    }

    fun temp(celsius: Float?, isSoc: Boolean): String? {
        val value = celsius ?: return null
        return String.format(Locale.US, "%.1f°C %s", value, if (isSoc) "SoC" else "Batt")
    }

    /**
     * `PowerManager.getThermalHeadroom(0)` as a percentage of the platform's severe threshold.
     *
     * 0 % is fully cool and 100 % has reached the threshold the platform uses to start throttling;
     * the number is a load ratio, not remaining capacity, which is why it is labelled "thermal load"
     * and never "headroom left".
     */
    fun thermal(load: Float?): String? {
        val value = load?.takeIf { it.isFinite() } ?: return null
        return "${(value * 100).toInt()}%"
    }

    fun power(watts: Float?): String? = watts?.let { String.format(Locale.US, "%.2f W", it) }

    /** The line for one metric, or null when the value is unavailable (caller prints the reason). */
    fun value(metric: OverlayMetric, state: MetricsState): String? = when (metric) {
        OverlayMetric.Fps -> fps(state.fps)
        OverlayMetric.Low1 -> low1(state.fps1PercentLow)
        OverlayMetric.Hz -> hz(state.displayRefreshHz)
        OverlayMetric.FrameTime -> frameTime(state.frameTimeAvgMs, state.frameTimeP95Ms, state.frameTimeP99Ms)
        OverlayMetric.Cpu -> cpu(state.cpuPercentage)
        OverlayMetric.CpuClocks -> clocks(state.cpuClusters)
        OverlayMetric.Gpu -> gpu(state.gpuUtilizationPercent, state.gpuClockMhz)
        OverlayMetric.Ram -> ram(state.ramUsedGb, state.ramTotalGb)
        OverlayMetric.Temp -> temp(state.displayTempC, state.displayTempIsSoc)
        OverlayMetric.Thermal -> thermal(state.thermalHeadroom)
        OverlayMetric.Power -> power(state.powerW)
    }

    /**
     * Why [metric] has no value.
     *
     * Several metrics derive from the same SurfaceFlinger window, so they inherit its status; the
     * statistics need additional conditions of their own (a 1 % tail needs enough frames), and those
     * are reported as "collecting" rather than borrowing a status that would be wrong.
     */
    fun status(metric: OverlayMetric, state: MetricsState): MetricReadStatus = when (metric) {
        OverlayMetric.Fps -> state.fpsReadStatus
        OverlayMetric.Low1 -> when {
            state.fps1PercentLow != null -> state.fpsReadStatus
            state.fpsReadStatus != MetricReadStatus.Ok -> state.fpsReadStatus
            else -> MetricReadStatus.InsufficientSamples
        }
        OverlayMetric.FrameTime -> when {
            state.frameTimeP95Ms != null -> state.fpsReadStatus
            state.fpsReadStatus != MetricReadStatus.Ok -> state.fpsReadStatus
            else -> MetricReadStatus.InsufficientSamples
        }
        OverlayMetric.Hz -> state.displayRefreshHzStatus
        OverlayMetric.Cpu -> state.cpuReadStatus
        OverlayMetric.CpuClocks -> state.cpuClusterReadStatus
        OverlayMetric.Gpu -> state.gpuReadStatus
        OverlayMetric.Ram -> state.ramReadStatus
        OverlayMetric.Temp -> state.displayTempReadStatus
        OverlayMetric.Thermal -> state.thermalHeadroomStatus
        OverlayMetric.Power -> state.powerReadStatus
    }

    /** `FPS: 60` — the label in the app language, then the value or the reason it has none. */
    fun row(metric: OverlayMetric, state: MetricsState, label: String, reason: String): String {
        val value = value(metric, state)
        return "$label: ${value ?: reason}"
    }
}
