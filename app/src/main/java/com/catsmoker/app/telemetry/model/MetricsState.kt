package com.catsmoker.app.telemetry.model

import com.catsmoker.app.telemetry.parsers.ProcessCpuInfo

/**
 * Where a frame-rate reading came from.
 *
 * There is one channel now. A vsync counter used to be published here as a fallback, which measured
 * this app's own frames rather than anything the user was playing; it is gone, and a device without
 * privileged access reports why it has no frame rate instead of reporting a different quantity.
 */
enum class FpsSource {
    /**
     * Presentations from a layer attributed to the active Gaming Mode package.
     * This needs root or Shizuku.
     */
    SurfaceFlinger,

    /** Nothing has produced a reading yet. */
    None
}

/**
 * Every live metric, with a null wherever the device did not give a reading.
 *
 * Null is never substituted with 0: a missing sensor and a genuine zero are different facts, and
 * only the metric's [MetricReadStatus] can say which one applies.
 */
data class MetricsState(
    val fps: Int? = null,
    val fpsSource: FpsSource = FpsSource.None,
    val fpsReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    /**
     * The panel's live rate (the vsync denominator) and measured maximum, or null without the
     * display provider. Both measured, never caps: the ceiling only bounds the fallback count
     * below, it never lowers anything the device reports.
     */
    val fpsTargetHz: Float? = null,
    val fpsCeilingHz: Float? = null,

    /**
     * 1 % low FPS from the same histogram as [fps]: `1000 / mean duration of the slowest 1 % of
     * frames` in the measurement window. Null until the window carries
     * [com.catsmoker.app.telemetry.parsers.SurfaceFlingerFrameTimeParser.MIN_TAIL_FRAMES] frames,
     * because a 1 % tail smaller than one frame is a single hitch, not a sustained low.
     */
    val fps1PercentLow: Int? = null,

    /** Mean frame duration over the same window, in milliseconds. */
    val frameTimeAvgMs: Int? = null,

    /** Frames the frame-time statistics were computed from, so the UI can say "collecting". */
    val frameSampleCount: Long? = null,

    /**
     * How many frame durations the 1 % low has accumulated so far.
     *
     * The tail needs a hundred frames, and at 30-60 fps that is two to four seconds of history. The
     * count is exposed so the row can say "collecting 45/100" instead of an open-ended "collecting…"
     * that is indistinguishable from a broken provider.
     */
    val fpsTailSamples: Long = 0L,

    /** False when no provider on this device yields per-frame durations, so a tail cannot exist. */
    val fpsTailAvailable: Boolean = true,

    /**
     * Package whose frames [fps] describes: the application that was in the foreground when the
     * window was sampled. Null while nothing could be identified.
     */
    val focusedPackage: String? = null,

    /**
     * The display's currently reported refresh rate in Hz — the live mode rate, not the panel's
     * maximum. Null when the platform reports nothing usable.
     */
    val displayRefreshHz: Float? = null,
    val displayRefreshHzStatus: MetricReadStatus = MetricReadStatus.Loading,

    /**
     * Janky FrameTimeline frames for the measured game layer in the current window.
     */
    val jankyFrames: Int? = null,

    /**
     * Share of that layer's FrameTimeline frames marked janky, or null without timeline data.
     */
    val jankPercent: Float? = null,

    /**
     * Frame-time percentiles from the same `--timestats` dump as [fps]: the bucket the 95th
     * and 99th frame of the window landed in, in milliseconds. They share [fpsReadStatus] —
     * same dump, same privilege, same gap — and are null whenever the histogram is absent, so
     * a stutter the average hides is visible without inventing a number. Null on the
     * Choreographer fallback, exactly like [jankyFrames].
     */
    val frameTimeP95Ms: Int? = null,
    val frameTimeP99Ms: Int? = null,

    /**
     * Total CPU load across all cores, or null when it could not be measured. `/proc/stat` is
     * hidden from ordinary apps by SELinux on most builds, so this usually needs root or Shizuku.
     */
    val cpuPercentage: Int? = null,
    val cpuReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    /**
     * Per-cluster current frequencies in MHz (efficiency / performance / ultra), each null
     * when its cluster cannot be placed. Read from cpufreq policy dirs — no privilege, no
     * shell — so a locked-down kernel simply yields nulls with [cpuClusterReadStatus].
     */
    val cpuClusterEffMhz: Int? = null,
    val cpuClusterPerfMhz: Int? = null,
    val cpuClusterUltraMhz: Int? = null,
    val cpuClusterReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    /**
     * Every CPU cluster the kernel exposes, ordered by maximum frequency (little → big).
     *
     * The three fields above collapse the topology to "efficiency/performance/ultra", which loses
     * an intermediate cluster on a four-cluster SoC and mislabels one on a single-cluster device.
     * This list is the real topology: one entry per policy that reported a maximum, with its
     * current frequency when the kernel answered.
     */
    val cpuClusters: List<CpuClusterReading> = emptyList(),

    /**
     * The 3D core: utilization in whole percent and the current core clock in MHz, from the
     * vendor's own sysfs nodes (kgsl / Mali / MediaTek GED — see
     * [com.catsmoker.app.telemetry.GpuTelemetryReader]). No public Android API
     * reports either fact, and the nodes are commonly hidden from the app UID by SELinux, so
     * both are null with [gpuReadStatus] saying why: root/Shizuku needed, or a kernel that
     * exposes none of the vocabulary. Null is never a 0 the device did not report.
     */
    val gpuUtilizationPercent: Int? = null,
    val gpuClockMhz: Int? = null,
    val gpuReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    val ramUsedGb: Float? = null,
    val ramTotalGb: Float? = null,
    val ramReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    val batteryTempC: Float? = null,
    val batteryLevel: Int? = null,
    val batteryReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    /** Total device power draw at the battery, in watts, or null when it cannot be measured. */
    val powerW: Float? = null,
    val powerReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    val networkRxKbps: Float = 0f,
    val networkTxKbps: Float = 0f,

    /** Round-trip time to the ping host, or null when no reply came back. Never 0. */
    val pingMs: Int? = null,
    val pingReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    // Null means "no such sensor / not readable" — distinct from a genuine 0 °C reading.
    val thermalCpuC: Float? = null,
    val thermalGpuC: Float? = null,
    val thermalSkinC: Float? = null,
    val thermalNpuC: Float? = null,
    val thermalStatus: Int = 0,
    val thermalReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    /**
     * `PowerManager.getThermalHeadroom` (API 30+): 0.0 is full headroom, 1.0 the SEVERE
     * threshold, above 1.0 heavier throttling. Needs no privilege. Null with [thermalHeadroomStatus]
     * when the HAL exposes nothing (NaN) or the version predates the API.
     */
    val thermalHeadroom: Float? = null,
    val thermalHeadroomStatus: MetricReadStatus = MetricReadStatus.Loading,

    val topProcesses: List<ProcessCpuInfo> = emptyList(),
    val topProcessName: String? = null,
    val topProcessCpuPercent: Float = 0f,
    val topProcessReadStatus: MetricReadStatus = MetricReadStatus.Loading,

    val hasRoot: Boolean = false,
    val hasShizuku: Boolean = false
) {
    /**
     * Temperature to headline in compact readouts: the hottest SoC sensor when the thermal service
     * gives us one, otherwise the battery sensor. Null when neither reported anything.
     */
    val displayTempC: Float?
        get() = thermalCpuC ?: thermalGpuC ?: thermalSkinC ?: thermalNpuC ?: batteryTempC

    /** True when [displayTempC] came from the SoC rather than the battery. */
    val displayTempIsSoc: Boolean
        get() = thermalCpuC != null || thermalGpuC != null || thermalSkinC != null || thermalNpuC != null

    /** The status behind [displayTempC], so an absent temperature can explain itself. */
    val displayTempReadStatus: MetricReadStatus
        get() = when {
            displayTempIsSoc -> thermalReadStatus
            batteryTempC != null -> batteryReadStatus
            // Neither channel produced a value; the thermal one carries the more specific reason.
            thermalReadStatus != MetricReadStatus.Ok -> thermalReadStatus
            else -> batteryReadStatus
        }
}

/**
 * One CPU cluster as the kernel reports it.
 *
 * [maxMhz] is what ranks the cluster; [currentMhz] is null when that node could not be read, which
 * is a different fact from 0 MHz (an offline core) and is never substituted with a zero.
 */
data class CpuClusterReading(
    val currentMhz: Int?,
    val maxMhz: Int
)
