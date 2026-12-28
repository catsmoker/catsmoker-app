package com.catsmoker.app.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.catsmoker.app.platform.device.DeviceCapabilities
import com.catsmoker.app.platform.display.DisplayRefreshRateProvider
import com.catsmoker.app.platform.apps.ForegroundWatcher
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.mode.KernelInfo
import com.catsmoker.app.screens.gaming.network.PingParser
import com.catsmoker.app.telemetry.model.FpsSource
import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.model.MetricsState
import com.catsmoker.app.telemetry.parsers.CpuInfoTopParser
import com.catsmoker.app.telemetry.parsers.CpuStatParser
import com.catsmoker.app.telemetry.parsers.RollingFrameHistogram
import com.catsmoker.app.telemetry.parsers.SurfaceFlingerFrameTimeParser
import com.catsmoker.app.telemetry.parsers.ThermalHeadroom
import com.catsmoker.app.telemetry.parsers.ThermalServiceParser
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import com.catsmoker.app.format.ignoreFailure

/** Reference-counted owners of the singleton [MetricsEngine]; stopping happens on the last release. */
internal class MetricsOwnerLease {
    private val owners = linkedSetOf<Any>()

    /** Returns true when [owner] is the first active owner, so telemetry must start. */
    @Synchronized
    fun acquire(owner: Any): Boolean {
        val first = owners.isEmpty()
        owners.add(owner)
        return first
    }

    /** Returns true when no owner remains, so telemetry may stop. */
    @Synchronized
    fun release(owner: Any): Boolean {
        owners.remove(owner)
        return owners.isEmpty()
    }
}

class MetricsEngine(
    private val context: Context,
    private val shellRunner: ShellRunner,
    private val refreshRates: DisplayRefreshRateProvider? = null,
    private val diagnostics: MetricDiagnostics = MetricDiagnostics(),
    private val activeGamePackage: () -> String? = { null }
) {
    private val _state = MutableStateFlow(MetricsState())
    val state: StateFlow<MetricsState> = _state.asStateFlow()

    private val _fpsHistory = MutableStateFlow<List<Int>>(emptyList())
    val fpsHistory: StateFlow<List<Int>> = _fpsHistory.asStateFlow()

    private val _cpuHistory = MutableStateFlow<List<Int>>(emptyList())
    val cpuHistory: StateFlow<List<Int>> = _cpuHistory.asStateFlow()

    private val _ramHistory = MutableStateFlow<List<Float>>(emptyList())
    val ramHistory: StateFlow<List<Float>> = _ramHistory.asStateFlow()

    private val _tempHistory = MutableStateFlow<List<Float>>(emptyList())
    val tempHistory: StateFlow<List<Float>> = _tempHistory.asStateFlow()

    private val _pingHistory = MutableStateFlow<List<Int>>(emptyList())
    val pingHistory: StateFlow<List<Int>> = _pingHistory.asStateFlow()

    private var scope = newScope()
    @Volatile
    private var isRunning = false
    private val ownerLease = MetricsOwnerLease()

    /** `elapsedRealtime` of [start], so the watchdog can tell "not yet" from "never". */
    private var startedAt = 0L

    private var previousRx = 0L
    private var previousTx = 0L
    private var lastNetworkTime = 0L

    private var previousCpuTimes: CpuStatParser.CpuTimes? = null

    /** True once /proc/stat has been read successfully; makes it the authority for total CPU. */
    @Volatile
    private var procStatUsable = false

    /** True once `--timestats -enable` has succeeded, so dumps are worth taking. */
    private var timestatsEnabled = false

    private var trackedGame: String? = null
    private var lastGameCounters = emptyMap<String, SurfaceFlingerFrameTimeParser.LayerCounters>()
    private var lastTimeStatsMs = 0L
    private var lastTimeStatsStart: Long? = null

    /**
     * Whether SurfaceFlinger owns the FPS reading at all.
     *
     * True once a poll has produced a usable interval, so the channel is not re-armed every tick.
     * [SurfaceFlingerChannelGate] holds the separate question of whether to stop asking for a while —
     * see its doc for the ROM that made that necessary.
     */
    /** Cached foreground package and the tick it was resolved on. */
    private var lastFocus: Pair<Long, String?>? = null

    /**
     * The privilege state the frame-rate channel was last armed for.
     *
     * A Shizuku grant arrives while the app is running (the dialog is answered with the screen
     * already open), and a cached probe result from the ticks before it would keep the row on
     * "Shizuku access not granted" for as long as the gate's back-off lasts. Comparing this each
     * tick is what makes the grant take effect on the next tick instead of after a restart.
     */
    private var lastPrivilege: Boolean? = null

    /**
     * The device-wide TimeStats counter and the sum of this package's layer counters, last tick.
     *
     * Together they decide whether the still frame reading is a still screen or a platform that does
     * not report per-layer statistics at all — see [frozenLayerPolls].
     */
    private var lastGlobalFrames: Int? = null
    private var lastLayerFrames: Int? = null

    /**
     * Consecutive ticks where the compositor presented frames but no per-layer counter moved.
     *
     * Measured on the POCO X3 NFC (Android 15, 2026-12-08): ten swipes across a launcher that was
     * visibly presenting left every per-layer `totalFrames` byte-identical, while the dump's own
     * device-wide `totalFrames` advanced. A still per-layer reading is therefore *not* evidence that
     * nothing is drawn, and polling it forever would fork a privileged shell a second for a number
     * that will never arrive. After [SF_FROZEN_AFTER_POLLS] such ticks the channel is parked and the
     * row says `unsupported on this device`, which is the truth: no privilege supplies per-layer
     * frame statistics on this platform.
     */
    private var frozenLayerPolls = 0

    /**
     * `elapsedRealtime` of the last frame-rate publish, the last one that carried a number, and the
     * moment the row last entered `Loading`.
     *
     * The watchdog reads these: a row that has said "reading…" for longer than
     * [FPS_LOADING_TIMEOUT_MS] is not collecting, it is stuck, and a number that has not been
     * refreshed for [READING_STALE_AFTER_MS] is a stale reading that must not be presented as a
     * current one.
     */
    private var lastFpsPublishAt = 0L
    private var lastFpsOkAt: Long? = null
    private var fpsLoadingSince: Long? = null

    /**
     * The reason the watchdog gave for a frame-rate row that never settled.
     *
     * Held until the provider publishes something that is not [MetricReadStatus.Loading], or the
     * tracked target changes. Without it the next one-second poll re-armed `Loading`, the watchdog
     * fired again eight seconds later, and the row flipped between "reading…" and the reason for as
     * long as the session lasted — the same non-answer, just alternating.
     */
    private var fpsStuckStatus: MetricReadStatus? = null

    /** Which source the last frame-rate attempt used, for the diagnostic line. */
    private var lastFpsProvider = "none"

    /**
     * The ftrace frame-rate provider, built on first use.
     *
     * It is the only source that produced real numbers on the measured device, where every
     * `dumpsys` interface is empty for a native renderer (see [AtraceFrameProbe]).
     */
    private val atraceProbe by lazy { AtraceFrameProbe(shellRunner) }

    /** True once ftrace has produced a reading for [trackedGame]; it is then tried first. */
    private var atraceWorks = false

    /** When the last trace ran, so the probe cannot trace on every single poll. */
    private var lastAtraceProbeAt = 0L

    /** The last ftrace reading, repeated between traces so the row is not blank on the off-cycle. */
    private var lastAtraceLayer: SurfaceFlingerFrameTimeParser.GameLayer? = null

    /**
     * Several seconds of frame durations, accumulated for the 1 % low.
     *
     * One poll interval carries 30-60 frames, and a 1 % tail needs a hundred, so the tail is measured
     * over a window rather than per tick. See [RollingFrameHistogram].
     */
    private val rollingFrameTime = RollingFrameHistogram(windowMs = ROLLING_TAIL_WINDOW_MS)

    /** Per-loop cost accounting: which of the six loops is spending the privileged channel. */
    private val loopTiming = LoopTiming { android.os.SystemClock.elapsedRealtime() }

    /**
     * Records one step *inside* a loop against the same window, so "the frame-rate loop takes 878 ms"
     * can be split into the dump, the trace probe and everything else.
     */
    private fun timedStep(name: String, startedAt: Long) {
        loopTiming
            .record(name, android.os.SystemClock.elapsedRealtime() - startedAt)
            ?.forEach { Log.i(TAG_POLL, it) }
    }

    /** When the thermal headroom row was last refreshed, for the same staleness rule. */
    private var lastThermalPublishAt = 0L

    private val sfGate = SurfaceFlingerChannelGate(
        giveUpAfterLostPolls = SF_GIVE_UP_AFTER_LOST_POLLS,
        reprobeAfterPolls = SF_REPROBE_POLLS
    )

    /**
     * The push thermal listener, registered once per [start]. Null below API 29 (where the
     * platform has no such listener) or when registration throws — the 10 s poll below then
     * remains the only channel, exactly as before.
     */
    private var thermalStatusListener: PowerManager.OnThermalStatusChangedListener? = null

    /** Registers [owner] and starts polling only when it is the first active owner. */
    fun acquire(owner: Any) = synchronized(this) {
        if (ownerLease.acquire(owner)) startInternal()
    }

    /** Unregisters [owner]; stops polling only when the last owner releases the engine. */
    fun release(owner: Any) = synchronized(this) {
        if (ownerLease.release(owner) && isRunning) stopInternal()
    }

    private fun startInternal() {
        if (isRunning) return
        if (!scope.isActive) {
            scope = newScope()
        }
        isRunning = true
        startedAt = android.os.SystemClock.elapsedRealtime()

        scope.launch {
            combine(shellRunner.rootAccessStatus, shellRunner.shizukuAccessState) { root, shizuku ->
                root.isGranted to shizuku.canExecute
            }.distinctUntilChanged().collect { (root, shizuku) ->
                _state.update { it.copy(hasRoot = root, hasShizuku = shizuku) }
            }
        }

        // 2. Heavy Monitor: Top Processes & Detailed Info.
        // Every twenty seconds, not ten: the loop forks a privileged `top`, which the per-loop timing
        // measured at 509-527 ms per round — 5 % of a core to refresh a process list nothing on the
        // overlay depends on. A list of the five busiest processes does not change meaningfully in
        // ten seconds.
        pollLoop(name = "heavy", interval = 20.seconds, stagger = 1.seconds) {
            if (shellRunner.hasPrivilege()) {
                pollHeavyMetrics()
            }
        }

        startSystemStatsPoll()
        startHighCadencePoll()
        startBackgroundShellPoll()
        startFpsMonitor()
        startReadingWatchdog()
        startThermalStatusListener()
    }

    /**
     * Push thermal-status updates (API 29+): the platform calls back on throttle-state
     * changes instead of the poll discovering them up to 10 s later.
     *
     * The callback writes only [MetricsState.thermalStatus] (plus an Ok status — a pushed
     * status IS a reading); sensors and the polled verdict stay the poll's. A push arriving
     * between polls is overwritten by the next poll either way, so the two can never
     * disagree for longer than one poll interval.
     */
    private fun startThermalStatusListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (thermalStatusListener != null) return
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            _state.update {
                it.copy(
                    thermalStatus = status,
                    thermalReadStatus = MetricReadStatus.Ok
                )
            }
        }
        runCatching {
            power.addThermalStatusListener(context.mainExecutor, listener)
        }.onSuccess {
            thermalStatusListener = listener
        }.onFailure {
            Log.w(TAG, "Thermal status listener refused", it)
        }
    }

    private fun stopThermalStatusListener() {
        // removeThermalStatusListener exists only from API 29; below that there is
        // never a listener to remove (start returns early there too).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            thermalStatusListener = null
            return
        }
        val listener = thermalStatusListener ?: return
        thermalStatusListener = null
        ignoreFailure {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            power?.removeThermalStatusListener(listener)
        }
    }

    private fun stopInternal() {
        isRunning = false
        scope.cancel()
        stopThermalStatusListener()
        timestatsEnabled = false
        trackedGame = null
        lastGameCounters = emptyMap()
        // The next start re-establishes both: a stale stats window or a stale privilege snapshot
        // would make the first tick of a new session read the previous one's answer.
        lastTimeStatsStart = null
        lastPrivilege = null
        resetFrozenLayerEvidence()
        sfGate.onReading()
    }

    /** Forgets the "is the per-layer counter frozen" evidence; it is a fact about one channel. */
    private fun resetFrozenLayerEvidence() {
        frozenLayerPolls = 0
        lastGlobalFrames = null
        lastLayerFrames = null
    }

    private fun newScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Launches a polling loop that runs [body] every [interval] until [stop], beginning after
     * [stagger] so the loops do not all fork shell commands on the same tick.
     *
     * @param setup runs once after [stagger] and before the first iteration, for baseline capture.
     */
    private fun pollLoop(
        name: String,
        interval: Duration,
        stagger: Duration = Duration.ZERO,
        setup: (suspend () -> Unit)? = null,
        body: suspend () -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            if (stagger > Duration.ZERO) delay(stagger)
            setup?.let { guarded(it) }
            while (isRunning) {
                // A dark screen presents no frames and shows no rows: every loop is asleep until the
                // display comes back. Measured on the POCO X3 NFC, this is the difference between
                // 5.5 % of a core behind a locked screen and under one percent.
                if (screenIsOn()) {
                    val startedAt = android.os.SystemClock.elapsedRealtime()
                    guarded(body)
                    loopTiming
                        .record(name, android.os.SystemClock.elapsedRealtime() - startedAt)
                        ?.forEach { Log.i(TAG_POLL, it) }
                }
                delay(interval)
            }
        }
    }

    /**
     * Runs [block], absorbing whatever it throws so one bad reading cannot end the process.
     *
     * These loops live on a background dispatcher where nothing above them can catch anything, and
     * a diagnostics number is never worth the app: an `ExceptionInInitializerError` out of a
     * parser's regex used to take the whole process down. Hence [Throwable] and not `Exception` —
     * a failed static initializer is an `Error`. Cancellation is rethrown so [stop] still ends the
     * loop.
     */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            // A command that times out cancels through the same path as a real shutdown. Rethrowing
            // it killed the whole poll loop — one slow probe ended frame-rate measurement for the
            // rest of the session, with no warning and no recovery. Only a genuine shutdown may stop
            // the loop.
            if (!scope.isActive) throw e
            Log.w(TAG, "Metrics poll cancelled (timeout), continuing", e)
        } catch (t: Throwable) {
            Log.w(TAG, "Metrics poll failed", t)
        }
    }

    /**
     * Frame rate of the application in the foreground, plus the display's live refresh rate.
     *
     * ## What is measured
     *
     * The target package is resolved on every tick from the foreground — the app the user is
     * actually looking at — not from a Gaming Mode selection that can be stale, and not from
     * CatSmoker itself. Its frames are then counted from SurfaceFlinger's own presentation
     * timeline for that package's layers.
     *
     * ## Why there is no vsync fallback any more
     *
     * This used to fall back to counting CatSmoker's own `Choreographer` callbacks and publish that
     * number as "UI FPS". That number tracks the panel and this app's main thread; it is not the
     * frame rate of anything the user is playing, and no label made it honest. Without root or
     * Shizuku the row now reports why it has no reading instead of showing a plausible-looking
     * number that measures the wrong thing. The fallback channel and its clamp were deleted with
     * it, so no second source can claim this metric again.
     */
    /**
     * Guarantees that no metric shows "reading…" (or a stale number) indefinitely.
     *
     * ## Why a separate loop
     *
     * Every guarantee inside a poll can be defeated by that poll not running: a privileged command
     * that blocks on a wedged binder, a coroutine that threw before it published, a target that never
     * resolves. A watchdog on its own coroutine cannot be blocked by any of those, and it is the only
     * component that can answer "how long has this row been saying that?".
     *
     * Two rules, both about honesty rather than about looks:
     *
     *  - a row in [MetricReadStatus.Loading] for longer than [FPS_LOADING_TIMEOUT_MS] is not
     *    collecting, it is stuck; it gets the reason that actually applies (a missing usage-access
     *    permission when there is no privileged focus read either, otherwise no measurable surface);
     *  - a number that has not been refreshed for [READING_STALE_AFTER_MS] is dropped rather than
     *    presented as current, because a frame rate from ten seconds ago describes a screen that is
     *    no longer there.
     */
    private fun startReadingWatchdog() = pollLoop(
        name = "watchdog",
        interval = 1.seconds,
        stagger = 2.seconds
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        val state = _state.value

        val stuckLoading = state.fpsReadStatus == MetricReadStatus.Loading &&
            fpsLoadingSince?.let { now - it > FPS_LOADING_TIMEOUT_MS } == true
        val staleReading = state.fps != null &&
            lastFpsOkAt?.let { now - it > READING_STALE_AFTER_MS } == true

        if (stuckLoading || staleReading) {
            val reason = if (!ForegroundWatcher.hasUsageAccess(context) && !shellRunner.hasPrivilege()) {
                // Nothing can name the app in front: no usage-access grant and no privileged focus
                // read. That is a permission the user can grant, not a hardware limit.
                MetricReadStatus.PermissionRequired
            } else {
                MetricReadStatus.NoRenderingSurface
            }
            lastFpsProvider = PROVIDER_WATCHDOG
            fpsStuckStatus = reason
            publishFps(
                null,
                reason,
                detail = if (stuckLoading) {
                    "no publish for ${now - (fpsLoadingSince ?: now)} ms while loading"
                } else {
                    "reading expired after ${now - (lastFpsOkAt ?: now)} ms without a refresh"
                }
            )
        }

        if (state.thermalHeadroomStatus == MetricReadStatus.Loading &&
            lastThermalPublishAt == 0L && now - startedAt > FPS_LOADING_TIMEOUT_MS
        ) {
            // The headroom provider never answered at all. Say so once instead of leaving the row on
            // "reading…" for the life of the session.
            publishThermalHeadroom(null, MetricReadStatus.TemporarilyUnavailable, "no answer")
        }
    }

    /**
     * Every two seconds, not every second.
     *
     * The privileged read is the most expensive thing this app does: `dumpsys SurfaceFlinger
     * --timestats -dump` and its on-device filter take ~100 ms, and the Shizuku round trip around
     * them another ~200-300 ms. Measured on the POCO X3 NFC over 60 one-second samples of `top`,
     * with PUBG in front: 19.4 % of a core at a one-second cadence, 16.2 % at two — less than half
     * the polls, but the per-poll cost rose from 297 ms to 402 ms, so the saving is a fifth rather
     * than half. The reported rate is unchanged (40.0 fps against a 39.7 fps overlay-off baseline)
     * and each interval now carries twice the frames, which is what the 1 % low window wants.
     */
    private fun startFpsMonitor() = pollLoop(
        name = "fps",
        interval = FPS_POLL_INTERVAL_SECONDS.seconds,
        stagger = 1.seconds
    ) {
        publishRefreshRate()
        if (!screenIsOn()) {
            // Nothing is being presented, so there is nothing to measure — but the focused package is
            // still the game, and without this guard the readout forked a privileged shell every two
            // seconds behind a dark screen. Measured on the POCO X3 NFC over 60 one-second samples
            // of `top`: 16.2 % of a core with the display on, 5.5 % with it off (2 % on a quiet
            // sample, 25 % on a spike) — the remaining cost is the app's other periodic reads, not
            // the frame-rate poll.
            return@pollLoop
        }
        val privileged = shellRunner.hasPrivilege()
        if (privileged != lastPrivilege) {
            onPrivilegeChanged(privileged)
        }
        val focused = focusedPackage()
        if (focused != trackedGame) {
            trackedGame = focused
            // A new target is a new question: let the row say "reading…" for it again.
            fpsStuckStatus = null
            // …and a new target has to earn its own frame source.
            atraceWorks = false
            lastAtraceLayer = null
            lastAtraceProbeAt = 0L
            rollingFrameTime.clear()
            timestatsEnabled = false
            lastGameCounters = emptyMap()
            lastTimeStatsStart = null
            resetFrozenLayerEvidence()
            sfGate.onReading()
            _fpsHistory.value = emptyList()
            publishFps(null, MetricReadStatus.Loading)
        }
        // The gate parks SurfaceFlinger's *counters*. The producer side is a different channel, and
        // on the measured device it was readable for the whole time the counters said nothing — the
        // gate was parking the only working source along with the dead one.
        val countersWorthPolling = sfGate.shouldPoll()
        val tracedWhileParked = focused != null && privileged && !countersWorthPolling &&
            (publishFromAtrace(focused, cached = true) || publishFromAtrace(focused, cached = false))
        if (focused != null && privileged && (countersWorthPolling || tracedWhileParked)) {
            if (countersWorthPolling) pollSurfaceFlingerFps(focused)
        } else {
            timestatsEnabled = false
            lastGameCounters = emptyMap()
            publishFps(
                null,
                when {
                    focused == null -> MetricReadStatus.Loading
                    // The channel was probed and answered nothing until the gate stopped asking:
                    // the platform on this device does not expose per-layer frame statistics, which
                    // is a permanent property, not a privilege the user can grant. Reporting
                    // "requires root" here sent users to grant a privilege that changes nothing.
                    sfGate.disabled -> MetricReadStatus.Unsupported
                    else -> missingPrivilegeStatus()
                }
            )
        }
    }

    /**
     * Re-arms the frame-rate channel after a privilege change, in either direction.
     *
     * Everything the previous attempt cached is a fact about the *old* privilege: whether
     * `--timestats -enable` worked, which layers the last dump carried, and how many polls the gate
     * had written off. A grant therefore starts from a clean slate and is tried on the next tick,
     * and a revocation stops the engine from claiming it still has a channel.
     */
    private fun onPrivilegeChanged(privileged: Boolean) {
        lastPrivilege = privileged
        timestatsEnabled = false
        lastGameCounters = emptyMap()
        lastTimeStatsStart = null
        lastFocus = null
        resetFrozenLayerEvidence()
        sfGate.onReading()
        if (privileged) {
            // The row was carrying a privilege reason; it is now waiting on a reading, not a grant.
            publishFpsAsync(MetricReadStatus.Loading)
        }
    }

    /** Publishes the "still waiting" status from a non-suspend context. */
    private fun publishFpsAsync(status: MetricReadStatus) {
        scope.launch(Dispatchers.Main) {
            _state.update {
                it.copy(
                    fps = null,
                    fps1PercentLow = null,
                    frameTimeAvgMs = null,
                    frameTimeP95Ms = null,
                    frameTimeP99Ms = null,
                    fpsReadStatus = status
                )
            }
        }
    }

    /**
     * The display's currently reported rate, polled with the frame counter.
     *
     * This is the mode rate the platform is using right now — on an adaptive panel it follows the
     * chosen mode, and it is never presented as the application's frame rate. It needs no privilege,
     * which is why it is published even when the frame counter cannot run.
     */
    private fun publishRefreshRate() {
        val hz = refreshRates?.getCurrentRefreshRate()
        _state.update {
            it.copy(
                displayRefreshHz = hz,
                displayRefreshHzStatus = when {
                    refreshRates == null -> MetricReadStatus.Unsupported
                    hz != null && hz > 0f -> MetricReadStatus.Ok
                    else -> MetricReadStatus.EmptyOutput
                }
            )
        }
    }

    /**
     * Whether the display is on.
     *
     * Read through [android.os.PowerManager] rather than inferred from frame counters, because it
     * decides whether to spend a privileged command at all. A device that cannot answer is treated as
     * on: hiding a working readout is worse than one wasted poll.
     */
    private fun screenIsOn(): Boolean = runCatching {
        context.getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true
    }.getOrDefault(true)

    /**
     * The package in the foreground, or null when it cannot be identified.
     *
     * Usage events are the cheap, unprivileged answer and are queried first; a privileged
     * `dumpsys window` focus read is the fallback for devices without usage access. The result is
     * cached for one tick so the one-second poll issues at most one query per second.
     *
     * CatSmoker itself is never a target: while its own screens (or its own overlay windows) are in
     * front there is no other application's frame rate to report, and counting this app's own overlay
     * redraws would publish a plausible number for the wrong thing.
     */
    private suspend fun focusedPackage(): String? {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = lastFocus
        if (cached != null && now - cached.first < FOCUS_CACHE_MS) return cached.second
        val fromUsage = withContext(Dispatchers.IO) {
            val usageStats = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
            // A fresh event is the best answer, but "nothing resumed in the last 15 s" is what a user
            // idling in a game looks like — not "no foreground app". Asking again over a longer
            // window costs one query and only happens while the short one is empty; the answer is
            // still the *latest* resume in that window, so it can only fill a gap, never override a
            // fresher one. Without this, a granted privilege still left the FPS row on "reading…"
            // for as long as the game had been open.
            ForegroundWatcher.queryLatestForegroundPackage(
                context, usageStats, now - FOCUS_LOOKBACK_MS, now
            ) ?: ForegroundWatcher.queryLatestForegroundPackage(
                context, usageStats, now - FOCUS_IDLE_LOOKBACK_MS, now
            )
        }
        val resolved = (fromUsage ?: if (shellRunner.hasPrivilege()) readFocusedFromWindowManager() else null)
            ?.takeIf { it != context.packageName }
        lastFocus = now to resolved
        return resolved
    }

    /** `mCurrentFocus=Window{… u0 com.example/.Game}` — the package only. */
    private suspend fun readFocusedFromWindowManager(): String? {
        val dump = shellRunner.execSafeResult("dumpsys", "window") .stdout
        return FOCUSED_WINDOW.findAll(dump).lastOrNull()?.groupValues?.get(1)
    }

    /**
     * The reason a privileged read cannot run, for a call site that has already established that
     * there is no privilege.
     *
     * A disconnected Shizuku session and a refused grant are different problems with different
     * fixes, so they are not collapsed into one label. There is deliberately no "privilege is
     * available" branch: a caller that reaches here without one is asking the wrong question, and
     * what this used to answer in that case — "needs root/Shizuku" while root or Shizuku was
     * granted — is exactly the misleading message the capability model exists to prevent. A grant
     * that lands between the tick's check and the call therefore reads as `TemporarilyUnavailable`,
     * which asks for nothing and is retried a second later.
     */
    private fun missingPrivilegeStatus(): MetricReadStatus {
        val shizuku = shellRunner.shizukuAccessState.value
        return when {
            shizuku.canExecute -> MetricReadStatus.TemporarilyUnavailable
            shizuku.binderConnected -> MetricReadStatus.ShizukuUnauthorized
            else -> MetricReadStatus.ShizukuDisconnected
        }
    }

    /**
     * One SurfaceFlinger TimeStats interval for the focused package.
     *
     * ## Why every failure has its own state
     *
     * This used to publish [missingPrivilegeStatus] for an enable or dump that failed, which on a
     * phone whose Shizuku grant was in place produced "needs root/Shizuku" — a claim that was false
     * in the only way that matters, because the privilege was already there. The three failures are
     * now kept apart:
     *
     *  - the privileged channel vanished between the tick's check and the call → the privilege
     *    reason is real, and is reported;
     *  - the command ran and the platform refused to collect per-layer statistics →
     *    [MetricReadStatus.Unsupported], because no privilege changes that;
     *  - the command ran and returned nothing this tick → [MetricReadStatus.TemporarilyUnavailable],
     *    which asks the user for nothing and is retried.
     *
     * ## Why the dump is filtered on the device (measured, not assumed)
     *
     * A full `--timestats -dump` on a 120 Hz Android 15 device is **1 115 391 bytes / 8 663 lines**
     * (POCO X3 NFC, 2026-12-08). A Shizuku UserService replies with that text inside one Binder
     * parcel, and the transaction dies before it arrives:
     *
     * ```
     * W/ShellRunner: Shizuku service exec failed, dropping proxy
     * android.os.DeadObjectException: Transaction failed on small parcel; remote process probably
     *   died, but this could also be caused by running out of binder buffer space
     *   at com.catsmoker.app.IFileService$Stub$Proxy.executeForResult(IFileService.java:301)
     * ```
     *
     * Every tick therefore failed *with privilege granted*, which is what the old code reported as
     * `PrivilegeDenied`. The fix is not to stop asking for the dump but to stop shipping 1 MB through
     * a binder: the shell keeps `statsStart` and the layer blocks whose name contains the focused
     * package, and only the fields [SurfaceFlingerFrameTimeParser] reads survive. That is 14 950
     * bytes for the same device and the same instant.
     *
     * ## Why the app-UID fallback is off
     *
     * `dumpsys` needs the DUMP permission, which an app UID does not hold, so the unprivileged
     * fallback could only ever turn "the privileged channel is gone" into an exit code that reads
     * like a broken command. [ShellRunner.execResult] with `allowAppFallback = false` keeps those two
     * answers distinct.
     */
    private suspend fun pollSurfaceFlingerFps(packageName: String) {
        // Once ftrace has produced numbers for this app it is the primary source: the compositor did
        // not answer for a native renderer, and running the (much larger) dumpsys first every second
        // would only spend work to learn the same thing again.
        if (atraceWorks) {
            // Once ftrace has answered for this app it stays the authority until it stops answering.
            // Only repeating the last window and then falling through to the compositor was the
            // regression: this device's per-layer counters are frozen while it presents, so the
            // compositor's poll published "no usable interval" — with no value — every time the
            // repeat went stale, and FPS, frame time and the 1 % low blanked for a couple of seconds
            // every few seconds. The probe is throttled by CYCLE_MS, so asking for a fresh one here
            // costs nothing when it is not due.
            if (publishFromAtrace(packageName, cached = true)) return
            if (publishFromAtrace(packageName, cached = false)) return
        }
        lastFpsProvider = PROVIDER_TIMESTATS
        if (!timestatsEnabled) {
            val enable = shellRunner.execPrivilegedOnly("dumpsys", "SurfaceFlinger", "--timestats", "-enable")
            when {
                enable.exitCode == NO_PRIVILEGE_EXIT -> {
                    sfGate.onLost()
                    publishFps(null, missingPrivilegeStatus())
                    return
                }
                // The binder lost the reply (or the helper died mid-call): the command may or may not
                // have run, which is a retry, not a verdict about the device.
                enable.exitCode == CHANNEL_LOST_EXIT -> {
                    sfGate.onLost()
                    publishFps(null, MetricReadStatus.TemporarilyUnavailable)
                    return
                }
                // The platform has no TimeStats to turn on. Privilege cannot supply it, so the row
                // stops asking for privilege and says the measurement is not available here.
                !enable.isSuccess -> {
                    sfGate.onLost()
                    publishFps(
                        null,
                        MetricReadStatus.Unsupported,
                        exitCode = enable.exitCode,
                        detail = "timestats -enable failed"
                    )
                    return
                }
                else -> timestatsEnabled = true
            }
        }

        // Timed because the diagnostic line has to answer "did it run, and how long did it take?" —
        // the two facts that separate a wedged binder from a provider that answered nothing.
        val dumpStartedAt = android.os.SystemClock.elapsedRealtime()
        val dump = shellRunner.execResult(
            surfaceFlingerDumpCommand(packageName),
            allowAppFallback = false
        )
        val dumpMs = android.os.SystemClock.elapsedRealtime() - dumpStartedAt
        timedStep("fps.dump", dumpStartedAt)
        val now = android.os.SystemClock.elapsedRealtime()
        if (trackedGame != packageName) {
            publishFps(null, MetricReadStatus.Loading)
            return
        }
        if (dump.exitCode == NO_PRIVILEGE_EXIT) {
            sfGate.onLost()
            publishFps(null, missingPrivilegeStatus(), dumpMs, dump.exitCode, "no privileged channel")
            return
        }
        if (dump.exitCode == CHANNEL_LOST_EXIT || !dump.isSuccess) {
            sfGate.onLost()
            publishFps(
                null,
                MetricReadStatus.TemporarilyUnavailable,
                dumpMs,
                dump.exitCode,
                dump.stderr.take(160).ifBlank { "exit ${dump.exitCode}" }
            )
            return
        }
        val start = SurfaceFlingerFrameTimeParser.collectionStart(dump.stdout)
        if (start == null) {
            // The command ran and the platform reported no TimeStats window at all: it is not
            // collecting per-layer statistics, which no privilege can change. This is the only
            // "answered nothing" answer that is permanent — and so the only one worth parking for.
            sfGate.onLost()
            publishFps(null, MetricReadStatus.Unsupported, dumpMs, dump.exitCode, "no TimeStats window")
            return
        }
        val counters = SurfaceFlingerFrameTimeParser.parseCounters(dump.stdout, packageName)
        val sameWindow = start == lastTimeStatsStart
        val layer = if (sameWindow) {
            SurfaceFlingerFrameTimeParser.interval(lastGameCounters, counters, now - lastTimeStatsMs)
        } else null
        // The interval's frame durations feed the rolling window the 1 % low is measured over: one
        // poll carries 30-60 frames and a 1 % tail needs a hundred. Summed across the app's layers
        // because the tail is about the app's frames, not about one buffer.
        if (sameWindow) {
            val intervalBuckets = counters.keys.mapNotNull { name ->
                SurfaceFlingerFrameTimeParser.histogramBuckets(
                    lastGameCounters[name]?.histogram,
                    counters[name]?.histogram
                )
            }.flatten().groupingBy { it.first }.fold(0L) { acc, (_, count) -> acc + count }
            if (intervalBuckets.isNotEmpty()) {
                rollingFrameTime.add(now, intervalBuckets.map { it.key to it.value })
            }
        }
        val globalFrames = SurfaceFlingerFrameTimeParser.globalFrames(dump.stdout)
        val layerFrames = counters.values.sumOf { it.frames }
        val previousGlobal = lastGlobalFrames
        val compositorAdvanced = globalFrames != null && previousGlobal != null &&
            globalFrames > previousGlobal
        val layersFroze = layerFrames == lastLayerFrames
        lastGlobalFrames = globalFrames
        lastLayerFrames = layerFrames
        lastGameCounters = counters
        lastTimeStatsMs = now
        lastTimeStatsStart = start
        if (layer != null) {
            frozenLayerPolls = 0
            sfGate.onReading()
            publishFps(
                layer,
                MetricReadStatus.Ok,
                dumpMs,
                dump.exitCode,
                "layers=${counters.size} global=$globalFrames samples=${rollingFrameTime.samples()}",
                cumulativeTail = true
            )
            return
        }
        if (compositorAdvanced && layersFroze) frozenLayerPolls++ else frozenLayerPolls = 0
        // One interval of "the compositor advanced, the per-layer counters did not" is enough to try
        // the producer side. Waiting for the verdict threshold spent three polls — fifteen seconds on
        // the lab phone — saying "collecting" for a device that has a working ftrace channel. The
        // verdict below still needs the full evidence before it calls the counters dead.
        if (frozenLayerPolls >= SF_FROZEN_AFTER_POLLS / 2 && publishFromAtrace(packageName, cached = false)) {
            return
        }
        if (frozenLayerPolls >= SF_FROZEN_AFTER_POLLS) {
            // The compositor drew frames during the same interval in which every per-layer counter
            // stood still, so this platform does not report per-layer statistics — but it does
            // report the producer side through ftrace. Try that before declaring the metric
            // unmeasurable, which is what the row said for a release.
            if (publishFromAtrace(packageName, cached = false)) return
            sfGate.onLost()
            publishFps(
                null,
                MetricReadStatus.Unsupported,
                dumpMs,
                dump.exitCode,
                "per-layer counters frozen: global $lastGlobalFrames advanced, layers did not"
            )
            return
        }
        // The channel answered properly and simply has nothing to divide yet. That is not a lost
        // channel: on a static screen the counters legitimately do not move, and counting those ticks
        // as failures parked the channel after ten idle seconds and then reported "unsupported on this
        // device" for a device that had been measuring fine a moment earlier (seen on the lab phone,
        // 2026-12-08, while the launcher sat still).
        if (counters.isEmpty() && publishFromAtrace(packageName, cached = false)) return
        sfGate.onReading()
        publishFps(
            null,
            if (counters.isEmpty()) {
                // Not one layer in the dump belongs to the app in front: it presents through
                // nothing SurfaceFlinger can name (a menu, an app between surfaces).
                MetricReadStatus.NoRenderingSurface
            } else {
                // The layers are there and the baseline is still being established, or the
                // counters did not move because nothing was presented this second.
                MetricReadStatus.InsufficientSamples
            },
            dumpMs,
            dump.exitCode,
            "layers=${counters.size} global=$globalFrames delta=$layerFrames"
        )
    }

    /**
     * Publishes the app's own frame production, measured from ftrace.
     *
     * ## What it does
     *
     * Runs [AtraceFrameProbe] for one short window, parses the marker timestamps, and publishes the
     * resulting rate and frame-time statistics. On the measured device this is the *only* source that
     * answers for a native renderer: `--latency` returns the panel period alone and per-layer
     * `--timestats` counters never move.
     *
     * ## Why it is throttled
     *
     * A trace is real work on the render path, and this app exists to measure performance rather than
     * to cost it. One window every [AtraceFrameProbe.CYCLE_MS] keeps the row updating every couple of seconds
     * while leaving the render path alone for most of the time; the last reading is re-published in
     * between instead of blanking the row.
     *
     * @param cached true when the caller only wants the existing reading repeated (the off-cycle).
     * @return false when nothing was published, so the caller can fall through to another provider.
     */
    private suspend fun publishFromAtrace(packageName: String, cached: Boolean): Boolean {
        if (!shellRunner.hasPrivilege()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (cached) {
            // Repeating a reading is only honest while it is recent; a stale one is the very thing
            // the watchdog exists to drop.
            val previous = lastAtraceLayer ?: return false
            // …and only until the next window is due. Waiting for the reading to go *stale* before
            // probing again (ten seconds) was letting a one-second window stand for ten: the loop
            // repeated it, the 1 % low gathered ~38 frames per window and the row read
            // "collecting 38/100" forever, which is the defect this channel exists to avoid.
            if (now - lastAtraceProbeAt > AtraceFrameProbe.CYCLE_MS) return false
            lastFpsProvider = PROVIDER_ATRACE
            publishFps(previous, MetricReadStatus.Ok, detail = "repeat of the last trace window")
            return true
        }
        if (now - lastAtraceProbeAt < AtraceFrameProbe.CYCLE_MS) return false
        lastAtraceProbeAt = now
        lastFpsProvider = PROVIDER_ATRACE
        val probeStartedAt = android.os.SystemClock.elapsedRealtime()
        val result = atraceProbe.probe(packageName, AtraceFrameProbe.TRACE_WINDOW_MS)
        timedStep("fps.atrace", probeStartedAt)
        val layer = result.layer
        if (!result.exitCode.let { it == 0 || it == CHANNEL_LOST_EXIT }) {
            // Recorded rather than swallowed: "the probe ran and was refused" and "the probe was never
            // reached" look identical to the user, and only this line tells them apart.
            diagnostics.record(
                MetricDiagnostics.Record(
                    channel = CHANNEL_FPS,
                    provider = PROVIDER_ATRACE,
                    status = MetricReadStatus.TemporarilyUnavailable,
                    foreground = packageName,
                    privilege = privilegeLabel(),
                    execMs = result.execMs,
                    exitCode = result.exitCode,
                    detail = result.detail,
                    lastOkAtMs = lastFpsOkAt
                )
            )
            // atrace is not usable here at all (no permission, no ftrace): let the caller fall through
            // to the compositor's own counters.
            return false
        }
        if (layer == null) {
            // A window with no markers means the app queued nothing for that second — a menu, a
            // loading pause, a static screen. Downgrading the row on one such window made it flicker
            // between the rate and "collecting…" every few seconds, so a recent reading stands
            // instead; past [READING_STALE_AFTER_MS] it is dropped like any other stale value.
            lastAtraceLayer?.let { previous ->
                if (now - lastAtraceProbeAt <= READING_STALE_AFTER_MS && lastAtraceProbeAt > 0L) {
                    publishFps(previous, MetricReadStatus.Ok, result.execMs, result.exitCode, "quiet window; last reading stands")
                    return true
                }
            }
            lastAtraceLayer = null
            publishFps(
                null,
                MetricReadStatus.InsufficientSamples,
                result.execMs,
                result.exitCode,
                result.detail
            )
            return true
        }
        atraceWorks = true
        lastAtraceLayer = layer
        runCatching { sfGate.onReading() }
        // The ftrace window carries individual frame durations, so it feeds the same rolling window
        // the histogram feeds: one code path for the tail, whichever provider is answering.
        if (result.buckets.isNotEmpty()) rollingFrameTime.add(now, result.buckets)
        publishFps(
            layer,
            MetricReadStatus.Ok,
            result.execMs,
            result.exitCode,
            "${result.detail} via ftrace samples=${rollingFrameTime.samples()}",
            cumulativeTail = true
        )
        return true
    }

    /**
     * The `--timestats -dump` pipeline, filtered on the device before the reply crosses Binder.
     *
     * Only what [SurfaceFlingerFrameTimeParser] reads survives: the stats window id, and — for layer
     * blocks whose name contains [packageName] — the package line, the frame counters and the
     * `present2present` histogram. On the measured device this takes the reply from 1 115 391 bytes
     * to 14 950, which is the difference between a DeadObjectException and a reading.
     *
     * The package is single-quoted with the one escape a POSIX shell needs (`'`), so a package name
     * can never break out of the awk program it is substituted into.
     */
    private fun surfaceFlingerDumpCommand(packageName: String): String {
        val quoted = packageName.replace("'", "'\\''")
        return "dumpsys SurfaceFlinger --timestats -dump | " +
            "awk -v p='$quoted' 'BEGIN{keep=0} " +
            "/^statsStart[[:space:]]*=/ {print; next} " +
            "/^layerName[[:space:]]*=/ {keep = (index(\$0, p) > 0); if (keep) print; next} " +
            // The device-wide counter lives before the first layer block. It is kept because it is
            // the only witness that the compositor is still presenting while the per-layer counters
            // are not — the difference between a still screen and a ROM that reports nothing.
            "keep == 0 && /^totalFrames[[:space:]]*=/ {print; next} " +
            "keep && /^(packageName|totalFrames|totalTimelineFrames|jankyFrames)[[:space:]]*=/ " +
            "{print; next} " +
            "keep && /present2present histogram is as below:/ {print; getline; print; next}'"
    }

    /** Publishes the frame-rate row and the statistics that come from the same histogram. */
    private suspend fun publishFps(
        layer: SurfaceFlingerFrameTimeParser.GameLayer?,
        status: MetricReadStatus,
        execMs: Long? = null,
        exitCode: Int? = null,
        detail: String? = null,
        cumulativeTail: Boolean = false
    ) = withContext(Dispatchers.Main) {
            // A verdict stands until a *provider* says something new: see [fpsStuckStatus]. The
            // watchdog's own line must not clear it, or the next poll would re-arm Loading and the
            // row would alternate between the two forever.
            if (status == MetricReadStatus.Loading && fpsStuckStatus != null) return@withContext
            if (status != MetricReadStatus.Loading && lastFpsProvider != PROVIDER_WATCHDOG) fpsStuckStatus = null
            val fps = layer?.fps?.roundToInt()
            val jank = layer?.jankyFrames
            val total = layer?.timelineFrames
            val frameTime = layer?.frameTime
            // The 1 % low is the one statistic that is a property of a population: it comes from the
            // rolling window, never from this interval alone (30-60 frames cannot carry a 1 % tail).
            // When [cumulativeTail] is set the caller already folded this reading into the window.
            val tail = if (cumulativeTail) rollingFrameTime.stats() else null
            _state.update {
                it.copy(
                    fps = fps,
                    jankyFrames = jank,
                    jankPercent = if (jank != null && total != null) jank * 100f / total else null,
                    frameTimeP95Ms = frameTime?.p95Ms,
                    frameTimeP99Ms = frameTime?.p99Ms,
                    frameTimeAvgMs = frameTime?.avgMs,
                    fps1PercentLow = tail?.onePercentLowFps ?: frameTime?.onePercentLowFps,
                    fpsTailSamples = rollingFrameTime.samples(),
                    fpsTailAvailable = tail != null || frameTime != null || layer == null,
                    frameSampleCount = frameTime?.samples,
                    fpsSource = if (fps != null) FpsSource.SurfaceFlinger else FpsSource.None,
                    focusedPackage = trackedGame,
                    fpsReadStatus = status
                )
            }
            fps?.let { _fpsHistory.push(it) }
            val now = android.os.SystemClock.elapsedRealtime()
            lastFpsPublishAt = now
            if (fps != null) lastFpsOkAt = now
            fpsLoadingSince = if (status == MetricReadStatus.Loading) fpsLoadingSince ?: now else null
            diagnostics.record(
                MetricDiagnostics.Record(
                    channel = CHANNEL_FPS,
                    provider = lastFpsProvider,
                    status = status,
                    foreground = trackedGame,
                    surface = layer?.name,
                    privilege = privilegeLabel(),
                    execMs = execMs,
                    exitCode = exitCode,
                    detail = detail,
                    samples = frameTime?.samples,
                    lastOkAtMs = lastFpsOkAt
                )
            )
        }

    /** A one-line description of the privilege channel, for the diagnostic record. */
    private fun privilegeLabel(): String {
        if (shellRunner.isRootAvailable()) return "root"
        val shizuku = shellRunner.shizukuAccessState.value
        return when {
            shizuku.canExecute -> "shizuku:granted/uid=${shizuku.uid}"
            shizuku.binderConnected -> "shizuku:connected/unauthorized"
            else -> "shizuku:disconnected"
        }
    }

    /**
     * Appends [value] to a bounded history, dropping the oldest entry once [HISTORY_CAP] is hit.
     * Publishing a fresh immutable list is what lets Compose see the change.
     */
    private fun <T> MutableStateFlow<List<T>>.push(value: T) {
        val current = this.value
        this.value = if (current.size < HISTORY_CAP) {
            current + value
        } else {
            current.subList(current.size - HISTORY_CAP + 1, current.size) + value
        }
    }

    private fun startSystemStatsPoll() = pollLoop(
        name = "system",
        interval = 5.seconds,
        setup = {
            previousRx = TrafficStats.getTotalRxBytes()
            previousTx = TrafficStats.getTotalTxBytes()
            lastNetworkTime = android.os.SystemClock.elapsedRealtime()
        }
    ) {
        val ram = readRam()
        // One sticky broadcast serves both the temperature/level and the voltage half of the power
        // calculation, so the two readings are also from the same instant.
        val battery = batteryIntent()
        val batteryReading = readBattery(battery)
        val power = readPowerDraw(battery)
        val (rx, tx) = getNetworkSpeeds()
        // Per-cluster MHz from cpufreq policy dirs: plain sysfs file reads, no privilege, no
        // shell fork — with a privileged `cat` fallback on kernels that deny the app UID
        // (SELinux) but serve root/Shizuku. A locked-down kernel simply yields no policies.
        val filePolicies = KernelInfo.readPolicies()
        // A policy only maps when BOTH current and max came back: max alone cannot place a
        // reading, and cur alone cannot rank it (see the lab device, where max reads for the
        // app UID but cur does not). Anything less falls through to the shell below.
        val policies = if (filePolicies.any { it.curKhz != null && it.maxKhz != null }) {
            filePolicies
        } else if (shellRunner.hasPrivilege()) {
            // The listing itself can be hidden from the app UID too: enumerate through the
            // privileged shell, then read each node through it. Same nulls-when-unreadable
            // contract as the file path.
            val root = "/sys/devices/system/cpu/cpufreq"
            val dirs = runCatching { shellRunner.execSafe("ls", root) }.getOrNull()
                ?.lineSequence()
                ?.map { it.trim() }
                ?.filter { it.startsWith("policy") }
                ?.map { File(root, it) }
                ?.toList()
                .orEmpty()
            KernelInfo.readPoliciesSuspend(dirs) { file ->
                runCatching { shellRunner.execSafe("cat", file.path) }
                    .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            }
        } else {
            emptyList()
        }
        val clusters = KernelInfo.mapClusterState(policies)
        // The GPU's own nodes (kgsl / Mali / GED): plain file reads where the policy allows,
        // one batched privileged `cat` where it does not. Shares this poll's cadence — the
        // utilization counter is a window average, so a faster poll would only re-read it.
        val gpu = GpuTelemetryReader.read(shellRunner)

        withContext(Dispatchers.Main) {
            _state.update {
                it.copy(
                    ramUsedGb = ram.usedGb,
                    ramTotalGb = ram.totalGb,
                    ramReadStatus = ram.status,
                    batteryTempC = batteryReading.tempC,
                    batteryLevel = batteryReading.level,
                    batteryReadStatus = batteryReading.status,
                    powerW = power.watts,
                    powerReadStatus = power.status,
                    networkRxKbps = rx,
                    networkTxKbps = tx,
                    cpuClusterEffMhz = clusters.effMhz,
                    cpuClusterPerfMhz = clusters.perfMhz,
                    cpuClusterUltraMhz = clusters.ultraMhz,
                    cpuClusterReadStatus = if (clusters.effMhz != null || clusters.perfMhz != null || clusters.ultraMhz != null) {
                        MetricReadStatus.Ok
                    } else {
                        MetricReadStatus.EmptyOutput
                    },
                    cpuClusters = KernelInfo.clusterReadings(policies).map {
                        com.catsmoker.app.telemetry.model.CpuClusterReading(it.currentMhz, it.maxMhz)
                    },
                    gpuUtilizationPercent = gpu.utilizationPercent,
                    gpuClockMhz = gpu.clockMhz,
                    gpuReadStatus = gpu.status
                )
            }
            // Only real readings enter the sparklines; a missing sample would otherwise be drawn
            // as a dip to zero that never happened.
            ram.usedGb?.let { _ramHistory.push(it) }
            // Graph the SoC temperature when we have it; battery is the fallback.
            _state.value.displayTempC?.let { _tempHistory.push(it) }
        }
    }

    private fun startHighCadencePoll() = pollLoop(
        name = "cadence",
        interval = 4.seconds,
        stagger = 500.milliseconds
    ) {
        val cpu = pollCpuPercentage()
        // Resolved off the main thread so the state update below is a pure decision.
        val unreadableStatus = if (procStatUsable) {
            null
        } else {
            cpuStatusWhenProcStatUnreadable(shellRunner.hasPrivilege(), cpu.status)
        }

        withContext(Dispatchers.Main) {
            _state.update {
                when {
                    // A real delta between two /proc/stat samples: the authority for total CPU.
                    cpu.percent != null ->
                        it.copy(cpuPercentage = cpu.percent, cpuReadStatus = MetricReadStatus.Ok)
                    // Privileged: `top` in the heavy poll owns this field and publishes its own
                    // status. Overwriting it would erase a real reading.
                    unreadableStatus == null && !procStatUsable -> it
                    // Nothing else will ever answer: publish the reason this sample has no reading
                    // (the first sample of a readable /proc/stat has no delta yet, and a hidden
                    // /proc/stat without privilege is PrivilegeDenied).
                    else -> it.copy(
                        cpuPercentage = null,
                        cpuReadStatus = unreadableStatus ?: cpu.status
                    )
                }
            }
            cpu.percent?.let { _cpuHistory.push(it) }
        }
    }

    private fun startBackgroundShellPoll() = pollLoop(
        name = "shell",
        interval = 10.seconds,
        stagger = 2.seconds
    ) {
        // Guarded on its own: a thermal read that fails should not also cost the ping reading.
        guarded { pollThermalMetrics() }
        // Needs no privilege and shares the same slow cadence, so a NaN from polling too fast
        // cannot happen here.
        guarded { pollThermalHeadroom() }
        val ping = performPing()

        withContext(Dispatchers.Main) {
            _state.update { it.copy(pingMs = ping.millis, pingReadStatus = ping.status) }
            ping.millis?.let { _pingHistory.push(it) }
        }
    }

    private suspend fun pollThermalMetrics() {
        // readThermal() prefers direct sysfs, which needs no privileges — always worth trying.
        val result = ThermalServiceParser.parse(shellRunner.readThermal())
        val status = when {
            result == null -> if (shellRunner.hasPrivilege()) {
                MetricReadStatus.EmptyOutput
            } else {
                MetricReadStatus.PrivilegeDenied
            }
            // A nonzero throttle state is itself a reading (the PowerManager rung emits
            // status-only text on builds where no zone is readable). Zero stays
            // ParseFailed: NONE is indistinguishable from "nothing reported".
            result.hasAnySensor || result.thermalStatus != 0 -> MetricReadStatus.Ok
            else -> MetricReadStatus.ParseFailed
        }
        withContext(Dispatchers.Main) {
            _state.update {
                it.copy(
                    thermalCpuC = result?.cpuC,
                    thermalGpuC = result?.gpuC,
                    thermalSkinC = result?.skinC,
                    thermalNpuC = result?.npuC,
                    thermalStatus = result?.thermalStatus ?: 0,
                    thermalReadStatus = status
                )
            }
        }
    }

    /**
     * Thermal headroom from `PowerManager.getThermalHeadroom` (API 30+): how much of the
     * thermal envelope is in use, forecast [THERMAL_HEADROOM_FORECAST_SECONDS] ahead, where
     * 1.0 is the SEVERE throttle threshold.
     *
     * This is the official no-privilege channel for the same fact the dumpsys thermal poll
     * reports — it works without root or Shizuku. NaN (unsupported HAL, or polled too fast)
     * becomes Unsupported, never 0.0, via [ThermalHeadroom.classify]. Below API 30 the API
     * does not exist, so the status is Unsupported without ever calling it.
     */
    /**
     * Thermal headroom from `PowerManager.getThermalHeadroom` — how much of the thermal envelope is
     * in use, forecast [THERMAL_HEADROOM_FORECAST_SECONDS] ahead, where 1.0 is the SEVERE threshold.
     *
     * ## Why every branch publishes
     *
     * This used to `return` when the call threw, leaving the row on `Loading` for the rest of the
     * session — "reading…" forever, with nothing to grant and nothing to retry. The last lab device
     * (POCO X3 NFC, Android 15) reports `HAL Ready: false` with `Temperature headroom thresholds:
     * [0.0, 0.0]`, so the platform has no headroom to give and the call can throw or answer NaN
     * depending on when it is asked. Both are states the row must be able to name:
     *
     *  - NaN, or a value the classifier rejects → [MetricReadStatus.Unsupported]: this device has no
     *    headroom channel (a hardware/HAL fact, not a privilege one);
     *  - an exception, or a service that is not ready yet → [MetricReadStatus.TemporarilyUnavailable],
     *    which asks for nothing and is retried on the next 10 s poll.
     *
     * The value is never substituted: battery temperature is a different measurement, and this row is
     * labelled as thermal load rather than as a temperature precisely because it is not one.
     */
    private suspend fun pollThermalHeadroom() {
        // getThermalHeadroom exists only from API 30. The DeviceCapabilities check below
        // says the same thing, but lint cannot see through it — this direct SDK branch
        // is what proves the call site safe on minSdk 27.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            publishThermalHeadroom(null, MetricReadStatus.AndroidVersionUnsupported, "sdk ${Build.VERSION.SDK_INT}")
            return
        }
        val caps = DeviceCapabilities.detect(
            DeviceCapabilities.DeviceInfo(sdkInt = Build.VERSION.SDK_INT)
        )
        if (!caps.supportsThermalHeadroom) {
            publishThermalHeadroom(null, MetricReadStatus.Unsupported, "no headroom capability")
            return
        }
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return publishThermalHeadroom(null, MetricReadStatus.Unsupported, "no PowerManager")
        val raw = try {
            power.getThermalHeadroom(THERMAL_HEADROOM_FORECAST_SECONDS)
        } catch (e: Exception) {
            // A HAL that is not ready, or a service that went away: retryable, and named as such
            // instead of leaving the row on "reading…".
            Log.w(TAG, "Thermal headroom read failed", e)
            publishThermalHeadroom(
                null,
                MetricReadStatus.TemporarilyUnavailable,
                "threw ${e.javaClass.simpleName}"
            )
            return
        }
        val reading = ThermalHeadroom.classify(raw)
        publishThermalHeadroom(
            reading.headroom,
            reading.status,
            if (raw.isNaN()) "NaN" else "raw=$raw"
        )
    }

    /** Publishes the headroom row and its diagnostic line; the single path for this metric. */
    private suspend fun publishThermalHeadroom(
        value: Float?,
        status: MetricReadStatus,
        detail: String?
    ) = withContext(Dispatchers.Main) {
        lastThermalPublishAt = android.os.SystemClock.elapsedRealtime()
        _state.update { it.copy(thermalHeadroom = value, thermalHeadroomStatus = status) }
        diagnostics.record(
            MetricDiagnostics.Record(
                channel = CHANNEL_THERMAL,
                provider = "power.thermalHeadroom",
                status = status,
                privilege = "none-required",
                detail = detail,
                lastOkAtMs = if (value != null) lastThermalPublishAt else null
            )
        )
    }

    private suspend fun pollHeavyMetrics() {

        var cpuInfoOutput = shellRunner.exec("top -n 1 -b")
        if (cpuInfoOutput.isBlank()) {
            cpuInfoOutput = shellRunner.exec("dumpsys cpuinfo")
        }

        val totalCpu = CpuInfoTopParser.parseTotalCpu(cpuInfoOutput)
        val topProcesses = CpuInfoTopParser.parseTopProcesses(cpuInfoOutput)
        val topProcess = topProcesses.firstOrNull()

        withContext(Dispatchers.Main) {
            val cpuVal = totalCpu?.roundToInt()
            _state.update {
                val base = it.copy(
                    topProcesses = topProcesses,
                    topProcessName = topProcess?.name,
                    topProcessCpuPercent = topProcess?.cpuPercent ?: 0f,
                    topProcessReadStatus = if (topProcesses.isNotEmpty()) {
                        MetricReadStatus.Ok
                    } else {
                        MetricReadStatus.EmptyOutput
                    }
                )
                when {
                    // /proc/stat deltas are the authority for total CPU; `top`'s snapshot only fills
                    // in when that channel is unavailable, otherwise the reading visibly flip-flops
                    // between two different measurement methods.
                    procStatUsable -> base
                    cpuVal != null ->
                        base.copy(cpuPercentage = cpuVal, cpuReadStatus = MetricReadStatus.Ok)
                    else -> base.copy(
                        cpuPercentage = null,
                        cpuReadStatus = if (cpuInfoOutput.isBlank()) {
                            MetricReadStatus.EmptyOutput
                        } else {
                            MetricReadStatus.ParseFailed
                        }
                    )
                }
            }
            // This channel owns the reading while /proc/stat is unreadable, so it feeds the graph too.
            if (!procStatUsable) cpuVal?.let { _cpuHistory.push(it) }
        }
    }

    /**
     * @param percent total CPU load, or null when this poll produced no reading.
     * @param status why, when [percent] is null.
     */
    private data class CpuReading(val percent: Int?, val status: MetricReadStatus)

    /**
     * Total CPU load from the delta between two `/proc/stat` samples.
     *
     * A single sample is not a reading — the file holds cumulative jiffies since boot, so the first
     * poll can only establish a baseline. That is reported as still loading rather than as 0.
     */
    private suspend fun pollCpuPercentage(): CpuReading {
        return try {
            // ShellRunner caches whichever channel works (direct read, privileged binder, shell),
            // so this does not fork a process per poll.
            val text = shellRunner.readProcStat()
            procStatUsable = text.isNotBlank()
            if (!procStatUsable) {
                // SELinux hides /proc/stat from untrusted_app on most Android 10+ builds, so with no
                // privileged channel there is nothing to read.
                return CpuReading(
                    null,
                    if (shellRunner.hasPrivilege()) {
                        MetricReadStatus.EmptyOutput
                    } else {
                        MetricReadStatus.PrivilegeDenied
                    }
                )
            }

            val current = CpuStatParser.parseTotalCpuLine(text.lines())
            val prev = previousCpuTimes
            previousCpuTimes = current
            when {
                current == null -> CpuReading(null, MetricReadStatus.ParseFailed)
                prev == null -> CpuReading(null, MetricReadStatus.Loading)
                else -> CpuStatParser.calculateCpuUsage(prev, current)
                    ?.let { CpuReading(it, MetricReadStatus.Ok) }
                    // Two samples with no jiffies between them: there is no interval to measure
                    // over yet. Not a failure, and not a 0% either.
                    ?: CpuReading(null, MetricReadStatus.Loading)
            }
        } catch (e: Exception) {
            Log.w(TAG, "CPU load read failed", e)
            CpuReading(null, MetricReadStatus.ParseFailed)
        }
    }

    /**
     * @param millis the round-trip time, or null when no reply came back.
     * @param status why, when [millis] is null.
     */
    private data class PingReading(val millis: Int?, val status: MetricReadStatus)

    /**
     * Round-trip time to [PING_HOST], read from `ping`'s own `time=` field as the reference does.
     *
     * A run that produces no `time=` means no reply arrived — the link is down, the host is blocked,
     * or `ping` is unavailable. That is reported as no reading, not as 0 ms, which no network
     * achieves.
     */
    private suspend fun performPing(): PingReading {
        return try {
            // -W bounds the wait so a dead link cannot stall this poll for the shell's timeout.
            // Shared PingParser (consolidation C2): one `time=` rule for dashboard + DNS diagnostics.
            val output = shellRunner.execSafe("ping", "-c", "1", "-W", PING_TIMEOUT_SECONDS.toString(), PING_HOST)
            val millis = PingParser.parseTimeMs(output)
            if (millis != null) {
                PingReading(millis, MetricReadStatus.Ok)
            } else if (output.contains("time=")) {
                PingReading(null, MetricReadStatus.ParseFailed)
            } else {
                // ping ran but nothing came back: unreachable or blocked, not a broken reading.
                PingReading(null, MetricReadStatus.EmptyOutput)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ping failed", e)
            PingReading(null, MetricReadStatus.EmptyOutput)
        }
    }

    private data class RamReading(
        val usedGb: Float?,
        val totalGb: Float?,
        val status: MetricReadStatus
    )

    /**
     * RAM from `/proc/meminfo`, the same source the reference implementation reads, with
     * ActivityManager as the fallback when the file is unreadable.
     *
     * `MemAvailable` is the kernel's own estimate of what a new allocation could actually get, and
     * is the number other tools report; `MemFree + Buffers + Cached` is the pre-3.14 equivalent and
     * is used only on a kernel that does not publish `MemAvailable`. When neither channel produces
     * a total, this reports no value — a 0 GB device does not exist.
     */
    private fun readRam(): RamReading {
        val fromProc = runCatching { parseMemInfo() }
            .onFailure { Log.w(TAG, "/proc/meminfo read failed", it) }
            .getOrNull()
        if (fromProc != null) return fromProc

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return RamReading(null, null, MetricReadStatus.Unsupported)
        return runCatching {
            val mi = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(mi)
            if (mi.totalMem <= 0L) {
                RamReading(null, null, MetricReadStatus.EmptyOutput)
            } else {
                RamReading(
                    usedGb = (mi.totalMem - mi.availMem).toFloat() / BYTES_PER_GB,
                    totalGb = mi.totalMem.toFloat() / BYTES_PER_GB,
                    status = MetricReadStatus.Ok
                )
            }
        }.getOrElse { RamReading(null, null, MetricReadStatus.ParseFailed) }
    }

    /** @return the reading, or null when `/proc/meminfo` is unreadable or carries no total. */
    private fun parseMemInfo(): RamReading? {
        val file = File(PROC_MEMINFO)
        if (!file.canRead()) return null

        var totalKb = 0f
        var availKb = -1f
        var freeKb = 0f
        var buffersKb = 0f
        var cachedKb = 0f
        file.forEachLine { line ->
            val key = line.substringBefore(':', "").trim()
            if (key.isEmpty() || !line.contains(':')) return@forEachLine
            // Lines read "MemTotal:       7856132 kB" — the number is the first token after the colon.
            val value = line.substringAfter(':').trim().split(WHITESPACE).firstOrNull()
                ?.toFloatOrNull() ?: return@forEachLine
            when (key) {
                "MemTotal" -> totalKb = value
                "MemAvailable" -> availKb = value
                "MemFree" -> freeKb = value
                "Buffers" -> buffersKb = value
                // "Cached" only; "SwapCached" is a different figure and must not be folded in.
                "Cached" -> cachedKb = value
            }
        }
        if (totalKb <= 0f) return null

        val usedKb = if (availKb >= 0f) totalKb - availKb else totalKb - freeKb - buffersKb - cachedKb
        return RamReading(
            usedGb = (usedKb / KB_PER_GB).coerceAtLeast(0f),
            totalGb = totalKb / KB_PER_GB,
            status = MetricReadStatus.Ok
        )
    }

    private data class BatteryReading(
        val tempC: Float?,
        val level: Int?,
        val status: MetricReadStatus
    )

    /**
     * The sticky `ACTION_BATTERY_CHANGED` broadcast, which carries level, temperature and voltage.
     *
     * Fetched once per poll and shared by the readings that need it: passing a null receiver returns
     * the last broadcast immediately, but it is still a binder round-trip per call.
     */
    private fun batteryIntent(): Intent? = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()

    /**
     * Battery temperature and charge level from the sticky `ACTION_BATTERY_CHANGED` broadcast, the
     * same source the reference implementation uses. Needs no permission.
     */
    private fun readBattery(intent: Intent?): BatteryReading {
        if (intent == null) return BatteryReading(null, null, MetricReadStatus.EmptyOutput)

        // EXTRA_TEMPERATURE is tenths of a degree Celsius. A device whose health HAL does not
        // report it leaves the extra absent, and a stubbed HAL reports exactly 0 — neither is a
        // battery at 0.0 °C, so neither becomes a displayed temperature.
        val rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempC = if (rawTemp == Int.MIN_VALUE || rawTemp == 0) null else rawTemp / 10f
        return BatteryReading(
            tempC = tempC,
            level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1).takeIf { it >= 0 },
            status = if (tempC != null) MetricReadStatus.Ok else MetricReadStatus.Unsupported
        )
    }

    private data class PowerReading(val watts: Float?, val status: MetricReadStatus)

    /**
     * Total device power draw at the battery.
     *
     * This is the only real measurement Android exposes to an app: `BATTERY_PROPERTY_CURRENT_NOW`
     * in microamps, times `EXTRA_VOLTAGE` in millivolts. There is no per-app or per-SoC power meter
     * without privileges, so the figure is the whole device.
     *
     * Both readings are taken as the platform documents them. A device that does not implement
     * `CURRENT_NOW` answers `Integer.MIN_VALUE` or 0, and a build that reports the current in the
     * wrong unit produces a product far outside what a phone battery can deliver — in either case
     * this returns no value and logs the raw numbers, rather than scaling a guess into range.
     */
    private fun readPowerDraw(intent: Intent?): PowerReading {
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: return PowerReading(null, MetricReadStatus.Unsupported)

        val currentUa = runCatching {
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }.getOrNull() ?: return PowerReading(null, MetricReadStatus.Unsupported)

        // 0 is included in the unsupported answers: a battery that is neither charging nor
        // discharging while the screen is on does not exist, so 0 means the HAL has no value.
        if (currentUa == Int.MIN_VALUE || currentUa == 0) {
            return PowerReading(null, MetricReadStatus.Unsupported)
        }

        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        if (voltageMv <= 0) return PowerReading(null, MetricReadStatus.Unsupported)

        // µA × mV is 10^-9 W. The sign only says charging or discharging, so the magnitude is the
        // draw either way.
        val watts = abs(currentUa.toDouble()) * voltageMv.toDouble() / MICRO_AMP_MILLI_VOLT_PER_WATT
        if (watts !in MIN_PLAUSIBLE_WATTS..MAX_PLAUSIBLE_WATTS) {
            // Warned once per process: this poll runs every few seconds, and a build that
            // reports milliamps where microamps are documented trips it on every single tick —
            // spamming the very logcat this app is for. The diagnosis does not change between
            // ticks, so repeating it adds heat and noise, never information.
            if (!powerUnitWarned.getAndSet(true)) {
                Log.w(
                    TAG,
                    "Discarding implausible power reading: current_now=$currentUa uA, " +
                        "voltage=$voltageMv mV -> $watts W. This build most likely reports current_now " +
                        "in a unit other than the documented microamps; there is no way to tell which " +
                        "from here, so no value is shown rather than a rescaled guess."
                )
            }
            return PowerReading(null, MetricReadStatus.ParseFailed)
        }
        return PowerReading(watts.toFloat(), MetricReadStatus.Ok)
    }

    private fun getNetworkSpeeds(): Pair<Float, Float> {
        val currentRx = TrafficStats.getTotalRxBytes()
        val currentTx = TrafficStats.getTotalTxBytes()
        val currentTime = android.os.SystemClock.elapsedRealtime()

        val timeDiffSec = (currentTime - lastNetworkTime) / 1000f
        if (timeDiffSec <= 0) return 0f to 0f

        val rxSpeed = ((currentRx - previousRx) / 1024f) / timeDiffSec
        val txSpeed = ((currentTx - previousTx) / 1024f) / timeDiffSec

        previousRx = currentRx
        previousTx = currentTx
        lastNetworkTime = currentTime

        return rxSpeed.coerceAtLeast(0f) to txSpeed.coerceAtLeast(0f)
    }

    private companion object {
        const val TAG = "MetricsEngine"

        /** Loop cost lines go to their own tag so they can be read without the metric chatter. */
        const val TAG_POLL = "CatsmokerPoll"

        /**
         * Whether the milliamps-instead-of-microamps diagnosis has been logged already.
         * Per process, not per poll: affected builds trip the plausibility band on every
         * tick, and the message never changes.
         */
        val powerUnitWarned = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Sparkline window, in samples. */
        const val HISTORY_CAP = 60

        /** How far back a foreground event may be and still describe "what is in front now". */
        const val FOCUS_LOOKBACK_MS = 15_000L

        /**
         * The window used only when the short one is empty — an app that has been in front for
         * longer than [FOCUS_LOOKBACK_MS] has no recent resume event, and answering "no foreground
         * app" there is wrong rather than cautious.
         */
        const val FOCUS_IDLE_LOOKBACK_MS = 5 * 60_000L

        /** The foreground package is resolved once per tick at most. */
        const val FOCUS_CACHE_MS = 900L

        /** `mCurrentFocus=Window{… u0 pkg/Activity}` — group 1 is the package. */
        val FOCUSED_WINDOW = Regex("""mCurrentFocus=Window\{[^}]*? ([A-Za-z0-9_.]+)/""")

        /** `mFocusedApp=… pkg/Activity` — a second source when mCurrentFocus names a popup. */
        val FOCUSED_APP = Regex("""mFocusedApp=.*? ([A-Za-z0-9_.]+)/""")
        const val PING_HOST = "8.8.8.8"
        const val PING_TIMEOUT_SECONDS = 2

        /**
         * How far ahead the thermal-headroom forecast looks, in seconds. Forecasts further out
         * are less accurate as conditions change; 10 s matches a gaming glance cadence while the
         * 10 s poll interval keeps the API's own once-per-second limit far away.
         */
        const val THERMAL_HEADROOM_FORECAST_SECONDS = 10

        const val PROC_MEMINFO = "/proc/meminfo"
        val WHITESPACE = Regex("\\s+")
        const val KB_PER_GB = 1024f * 1024f
        const val BYTES_PER_GB = 1024f * 1024f * 1024f

        /** µA × mV divided by this is watts. */
        const val MICRO_AMP_MILLI_VOLT_PER_WATT = 1_000_000_000.0

        /**
         * The band a real battery reading falls in. Below it means the device reported the current
         * in the wrong unit (milliamps where microamps are documented, a factor of 1000 low); above
         * it is beyond what any phone battery delivers even on the fastest charger.
         */
        const val MIN_PLAUSIBLE_WATTS = 0.02
        const val MAX_PLAUSIBLE_WATTS = 150.0


        /** Ordinary gaps after a clear do not immediately switch the channel. */
        const val SF_GIVE_UP_AFTER_LOST_POLLS = 10

        /**
         * Resume probing promptly if a game that temporarily stopped presenting comes back.
         */
        const val SF_REPROBE_POLLS = 5

        /**
         * Consecutive intervals in which the compositor advanced and no per-layer counter did before
         * the per-layer reading is declared unavailable on this platform. Five seconds is long enough
         * that a genuinely still screen is not misread, and short enough that a device which cannot
         * measure stops paying for a privileged `dumpsys` every second.
         */
        const val SF_FROZEN_AFTER_POLLS = 5

        /** Channel ids used by the diagnostic records. */
        const val CHANNEL_FPS = "fps"
        const val CHANNEL_THERMAL = "thermal"

        /** Provider names, as they appear in the diagnostic line. */
        const val PROVIDER_TIMESTATS = "surfaceflinger-timestats"

    /** The watchdog is a reason-giver, not a source: its records say so. */
    const val PROVIDER_WATCHDOG = "watchdog"

    /** ftrace production markers: the provider that answers where the compositor's counters do not. */
    const val PROVIDER_ATRACE = "atrace-gfx"

    /**
     * How much frame history the 1 % low is measured over.
     *
     * Sized by the slower provider. The compositor's histograms arrive as 55-114 frames every
     * two-second poll and fill a tail almost immediately; the ftrace fallback carries ~39 frames per
     * one-second probe, one probe every ~3.5 s. A ten-second window held two or three of those — 78
     * frames on the lab phone, just under the hundred a 1 % tail needs — so the row hovered between
     * "collecting 78/100" and a number. Fifteen seconds holds four probes (~156 frames) and still
     * describes the recent past.
     */
    const val ROLLING_TAIL_WINDOW_MS = 15_000L

    /** Cadence of the privileged SurfaceFlinger read; see [startFpsMonitor] for the measurement. */
    const val FPS_POLL_INTERVAL_SECONDS = 2L

        /**
         * How long a row may say "reading…" before the watchdog replaces it with the reason that
         * applies. Long enough for a two-sample baseline plus one slow privileged command, short
         * enough that the user is never left waiting on a provider that will not answer.
         */
        const val FPS_LOADING_TIMEOUT_MS = 8_000L

        /** How long a measured value stays "current"; older than this and it is not shown at all. */
        const val READING_STALE_AFTER_MS = 10_000L

        /**
         * [ShellRunner.ExecResult.NO_PRIVILEGE]'s exit code: no privileged channel answered at all,
         * as opposed to a command that ran and failed under its own exit code.
         */
        const val NO_PRIVILEGE_EXIT = -2

        /**
         * [ShellRunner.ExecResult.FAILED]'s exit code: a privileged channel existed and the call did
         * not come back. Transport-level, so it says nothing about whether the device can measure.
         */
        const val CHANNEL_LOST_EXIT = -1
    }
}

/**
 * What the 4 s loop may publish for total CPU when `/proc/stat` produced no delta.
 *
 * With privilege, the 10 s `top` snapshot owns the field (see `pollHeavyMetrics`) and publishing
 * here would erase a reading that came from the other channel. Without privilege
 * that loop never runs at all — `start()` gates it — so waiting for it left the dashboard on the
 * "loading" glyph for the whole session on a phone with neither root nor Shizuku (POCO X3 NFC,
 * Android 15, 2026-11-27). Returning [status] turns that into the actionable `root?`.
 *
 * `null` therefore means "another channel owns this field", not "nothing to say".
 */
internal fun cpuStatusWhenProcStatUnreadable(
    hasPrivilege: Boolean,
    status: MetricReadStatus
): MetricReadStatus? = if (hasPrivilege) null else status
