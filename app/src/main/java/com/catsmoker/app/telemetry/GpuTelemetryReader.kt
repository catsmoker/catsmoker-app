package com.catsmoker.app.telemetry

import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.parsers.GpuTelemetryParser
import java.io.File

/**
 * Reads GPU utilization and core clock from the vendor sysfs nodes.
 *
 * Two facts the design follows from, both measured on the POCO X3 NFC (SM7150, Android 15,
 * 2026-10-19):
 * - The nodes exist and are world-readable by mode, but SELinux denies both `untrusted_app`
 *   and `shell` (`EACCES` from `cat` for both UIDs, values readable under `su`) — so the
 *   reading is a privilege-gated one and must say so instead of showing a dash.
 * - The vendor vocabulary is a small, closed set per silicon vendor: Qualcomm's kgsl
 *   (`gpu_busy_percentage` `%`, `gpubusy` counters, `clock_mhz`), Mali's `mali0/utilization`
 *   plus its devfreq dir, and MediaTek's GED HAL. The candidate tables below are that set;
 *   a device with none of them reports [MetricReadStatus.Unsupported].
 *
 * Read order per poll: plain file I/O first (free, works wherever the policy allows), then —
 * only when nothing was readable and the app holds root/Shizuku — a single batched `cat`
 * over every candidate in one shell fork. A node in the batch that does not exist prints
 * nothing and costs nothing; the batch exists so eight candidate nodes never mean eight
 * forked processes every five seconds.
 *
 * The [MetricReadStatus] is derived from what actually happened, never from "we expected
 * this device to have a GPU": no value with no privilege is `PrivilegeDenied`, no value with
 * privilege and no node text is `Unsupported`, and node text that read but parsed to nothing
 * is `ParseFailed`.
 */
object GpuTelemetryReader {

    /** One candidate node, and how its text is read. */
    data class Node(val path: String, val kind: Kind)

    enum class Kind { UTILIZATION, BUSY_PAIR, CLOCK_HZ, CLOCK_KHZ, CLOCK_MHZ }

    /**
     * Utilization candidates in probe order. Qualcomm's `gpu_busy_percentage` is the
     * direct percentage; `gpubusy` is the same kernel's counter pair, kept as the fallback
     * for kernels that publish only that; Mali exposes `utilization` under the `mali0`
     * misc device; MediaTek's GED HAL exposes `gpu_utilization`.
     */
    val UTILIZATION_NODES: List<Node> = listOf(
        Node("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", Kind.UTILIZATION),
        Node("/sys/class/kgsl/kgsl-3d0/gpubusy", Kind.BUSY_PAIR),
        Node("/sys/class/misc/mali0/device/utilization", Kind.UTILIZATION),
        Node("/sys/kernel/ged/hal/gpu_utilization", Kind.UTILIZATION)
    )

    /**
     * Clock candidates in probe order. `clock_mhz` is MHz by its own name; the devfreq and
     * `gpuclk` nodes are Hz; GED reports kHz. The unit is declared here, never guessed
     * from the value.
     */
    val CLOCK_NODES: List<Node> = listOf(
        Node("/sys/class/kgsl/kgsl-3d0/clock_mhz", Kind.CLOCK_MHZ),
        Node("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", Kind.CLOCK_HZ),
        Node("/sys/class/kgsl/kgsl-3d0/gpuclk", Kind.CLOCK_HZ),
        Node("/sys/kernel/ged/hal/current_freq", Kind.CLOCK_KHZ),
        Node("/sys/class/devfreq/gpufreq/cur_freq", Kind.CLOCK_HZ)
    )

    /** The devfreq root the dynamic GPU clock candidates are enumerated under. */
    private val DEVFREQ_ROOT = File("/sys/class/devfreq")

    /** Marker prefix used to attribute each `cat` in the batched privileged sweep. */
    private const val MARKER = "##catsmoker "

    /**
     * The devfreq directories that belong to the GPU, by their own names: ARM's Mali
     * driver registers `*.mali`, some kernels register `gpu`, others `gpufreq`. A directory
     * that merely mentions a GPU elsewhere in its name is not guessed at.
     */
    fun devfreqGpuDirs(root: File = DEVFREQ_ROOT): List<File> =
        runCatching {
            root.listFiles { file ->
                file.isDirectory && file.name in GPU_DEVFREQ_NAMES
            }?.sortedBy { it.name }.orEmpty()
        }.getOrDefault(emptyList())

    private val GPU_DEVFREQ_NAMES = setOf("gpu", "gpufreq", "mali", "gpu_core")

    /** Every node this reader probes: the static tables plus the devfreq-native nodes. */
    fun candidates(devfreqRoot: File = DEVFREQ_ROOT): List<Node> =
        UTILIZATION_NODES +
            CLOCK_NODES +
            devfreqGpuDirs(devfreqRoot).map { Node(File(it, "cur_freq").path, Kind.CLOCK_HZ) }

    /** What one poll produced: the values, and why when one is missing. */
    data class Reading(
        val utilizationPercent: Int?,
        val clockMhz: Int?,
        val status: MetricReadStatus
    )

    /**
     * Assembles a reading from node text, in candidate order: the first node that parses
     * supplies each metric, independently of the other. Pure, so the selection rule is
     * testable without a device.
     *
     * @param privileged whether the caller could have used root/Shizuku for these nodes —
     *   it only shapes the explanation for a missing value, never the value itself.
     */
    fun assemble(values: List<Pair<Node, String?>>, privileged: Boolean): Reading {
        var utilization: Int? = null
        var clock: Int? = null
        var sawText = false
        for ((node, raw) in values) {
            if (!raw.isNullOrBlank()) sawText = true
            when (node.kind) {
                Kind.UTILIZATION -> if (utilization == null) {
                    utilization = GpuTelemetryParser.parseUtilization(raw)
                }
                Kind.BUSY_PAIR -> if (utilization == null) {
                    utilization = GpuTelemetryParser.parseBusyPair(raw)
                }
                Kind.CLOCK_HZ -> if (clock == null) {
                    clock = GpuTelemetryParser.parseClockMhz(raw, GpuTelemetryParser.ClockUnit.HZ)
                }
                Kind.CLOCK_KHZ -> if (clock == null) {
                    clock = GpuTelemetryParser.parseClockMhz(raw, GpuTelemetryParser.ClockUnit.KHZ)
                }
                Kind.CLOCK_MHZ -> if (clock == null) {
                    clock = GpuTelemetryParser.parseClockMhz(raw, GpuTelemetryParser.ClockUnit.MHZ)
                }
            }
        }
        val status = when {
            utilization != null || clock != null -> MetricReadStatus.Ok
            // No value and no privilege: the nodes exist on the kernels this app targets,
            // but SELinux hides them from the app UID — the actionable reason is privilege.
            !privileged -> MetricReadStatus.PrivilegeDenied
            // Privileged and still no text: this kernel exposes none of the vocabulary.
            !sawText -> MetricReadStatus.Unsupported
            // Text arrived but nothing in it was a reading.
            else -> MetricReadStatus.ParseFailed
        }
        return Reading(utilization, clock, status)
    }

    /**
     * Attributes each `cat` in a batched sweep to its node. Text between two markers
     * belongs to the marker that opened it; a node whose marker never appeared was not
     * read at all and stays null.
     */
    fun parseBatchOutput(output: String, nodes: List<Node>): List<Pair<Node, String?>> {
        val result = ArrayList<Pair<Node, String?>>(nodes.size)
        for ((index, node) in nodes.withIndex()) {
            val marker = MARKER + node.path
            val start = output.indexOf(marker)
            if (start < 0) {
                result += node to null
                continue
            }
            val bodyStart = start + marker.length
            val next = nodes.asSequence()
                .drop(index + 1)
                .map { output.indexOf(MARKER + it.path, bodyStart) }
                .firstOrNull { it >= 0 } ?: output.length
            val body = output.substring(bodyStart, next).trim()
            result += node to body.ifEmpty { null }
        }
        return result
    }

    /**
     * The batched privileged sweep: one shell fork for every candidate node.
     *
     * Ends with `; true` because a sweep whose last `cat` hits an absent node would otherwise
     * exit 1, and the shell wrapper logs that as a failed root exec even though every read
     * that could happen did happen (PoCO X3 NFC, 2026-10-20).
     */
    fun batchCommand(nodes: List<Node>): String =
        nodes.joinToString("; ") { node ->
            "echo '$MARKER${node.path}'; cat ${node.path} 2>/dev/null"
        } + "; true"

    /**
     * Bounds how often a poll may touch nodes the platform has already refused.
     *
     * SELinux answers every `canRead()` on a kgsl/devfreq node with an `avc: denied` audit
     * line, measured at five lines every four seconds on the POCO X3 NFC (2026-11-27) — about
     * 4,500 lines an hour, in the very buffer this app exists to read. The refusal cannot
     * change while the app runs, so asking again on every poll buys nothing.
     *
     * It is not latched forever, though: a user who grants root, a driver that finishes probing
     * after boot, and a hotplugged devfreq directory all appear without an app restart. One poll
     * in [reprobeAfterPolls] therefore tries the direct path again, which caps the cost at five
     * denials every five minutes instead of thirty thousand an hour.
     */
    internal class DirectReadGate(private val reprobeAfterPolls: Int) {
        init {
            require(reprobeAfterPolls > 0) { "a gate that never re-probes cannot recover" }
        }

        private var latched = false
        private var skippedPolls = 0

        /** True when this poll should attempt file I/O; the re-probe poll clears the latch. */
        fun allowDirectRead(): Boolean {
            if (!latched) return true
            if (++skippedPolls < reprobeAfterPolls) return false
            latched = false
            skippedPolls = 0
            return true
        }

        /** The direct read answered: keeping it costs the log nothing, so never suppress it. */
        fun onDirectValue() {
            latched = false
            skippedPolls = 0
        }

        /** A privileged batch answered, or nothing did: stop asking these nodes every poll. */
        fun latch() {
            latched = true
            skippedPolls = 0
        }

        /** Exposed for the test that pins the latch's effect on the poll count. */
        val isLatched: Boolean get() = latched
    }

    /** One poll in this many re-attempts a latched direct read; at the 4 s cadence, five minutes. */
    private const val REPROBE_AFTER_EMPTY_POLLS = 75

    /** Session-long memory of whether the vendor nodes answered the app UID directly. */
    private val gate = DirectReadGate(REPROBE_AFTER_EMPTY_POLLS)

    /**
     * The GPU devfreq nodes from the last enumeration.
     *
     * Listing `/sys/class/devfreq` is itself denied to the app UID on the POCO X3 NFC
     * (`vendor_sysfs_devfreq:… tclass=dir`, one `avc: denied` per poll), so the listing is part of
     * what the gate suppresses — it happened on every poll even after the node reads stopped.
     * Cached rather than skipped: the privileged batch below still wants these nodes, and devfreq
     * directories appear or vanish only when a driver binds, which the re-probe poll covers.
     */
    private var devfreqNodes: List<Node>? = null

    /** [candidates] for one poll, listing the devfreq root only when it is worth the syscall. */
    private fun pollCandidates(refreshDevfreq: Boolean): List<Node> {
        val devfreq = if (refreshDevfreq || devfreqNodes == null) {
            devfreqGpuDirs()
                .map { Node(File(it, "cur_freq").path, Kind.CLOCK_HZ) }
                .also { devfreqNodes = it }
        } else {
            devfreqNodes.orEmpty()
        }
        return UTILIZATION_NODES + CLOCK_NODES + devfreq
    }

    /**
     * One poll. Direct file I/O first; when that yields nothing and privilege exists, one
     * batched shell read. Never throws: a diagnostics number is not worth the process.
     */
    suspend fun read(shellRunner: ShellRunner): Reading {
        // One gate decision per poll: it is also what decides whether the devfreq root may be
        // listed again, so a latched reader does no denied syscall anywhere in the poll.
        val probeDirect = gate.allowDirectRead()
        val nodes = pollCandidates(refreshDevfreq = probeDirect)
        val privileged = shellRunner.hasPrivilege()
        val direct = if (probeDirect) {
            nodes.map { it to readDirect(it.path) }
        } else {
            emptyList()
        }
        val reading = assemble(direct, privileged = false)
        if (reading.utilizationPercent != null || reading.clockMhz != null) {
            gate.onDirectValue()
            return reading
        }
        if (!privileged) {
            gate.latch()
            return reading
        }
        val output = runCatching { shellRunner.exec(batchCommand(nodes)) }.getOrDefault("")
        if (output.isBlank()) {
            gate.latch()
            return assemble(direct, privileged = true)
        }
        val read = assemble(parseBatchOutput(output, nodes), privileged = true)
        // Whatever the batch produced, it either answered for the direct path or proved the
        // nodes are absent — in both cases the next polls have nothing to gain from them.
        gate.latch()
        return read
    }

    /** One node as plain file text, or null when it does not exist / is not readable. */
    private fun readDirect(path: String): String? = runCatching {
        val file = File(path)
        if (!file.canRead()) return null
        file.readText()
    }.getOrNull()
}
