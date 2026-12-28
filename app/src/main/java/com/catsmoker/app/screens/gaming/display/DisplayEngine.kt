package com.catsmoker.app.screens.gaming.display

import com.catsmoker.app.platform.display.AttachedDisplay
import com.catsmoker.app.platform.display.DisplayModeCatalog
import com.catsmoker.app.platform.display.DisplayRateMath
import com.catsmoker.app.platform.display.FramePacing
import com.catsmoker.app.screens.gaming.mode.RefreshRateController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the display engine currently sees.
 *
 * @param appRenderHz the rate applications are rendering at, when the metrics engine is
 *   producing one. Reported apart from [AttachedDisplay.currentHz] on purpose: the monitor
 *   running at 120 Hz and the app rendering at 120 frames do not follow from each other, and
 *   presenting them as one number is the fake-FPS claim this feature must not make.
 * @param revertSeconds the countdown left on a risky change, or null when nothing is pending.
 */
data class DisplayEngineState(
    val displays: List<AttachedDisplay> = emptyList(),
    val probe: DisplayProbe = DisplayProbe(),
    val snapshot: DisplaySnapshot? = null,
    val revertSeconds: Int? = null,
    val lastReport: DisplayApplyReport? = null,
    val backendIncludesHiddenInterfaces: Boolean = false
) {
    val builtIn: AttachedDisplay? get() = displays.firstOrNull { it.isDefault }
    val external: AttachedDisplay? get() = displays.firstOrNull { it.isExternal && it.isOn }
}

/**
 * The outcome of one attempt, in the terms the UI and the automation report use.
 *
 * @param applied whether the requested rate was observed afterwards — not whether a call was
 *   accepted. A mechanism that returns success and changes nothing reports `applied = false`.
 * @param observedHz the rate the display was actually running at when the report was made.
 */
data class DisplayApplyReport(
    val requestedHz: Float? = null,
    val backend: DisplayBackend? = null,
    val applied: Boolean = false,
    val observedHz: Float? = null,
    val pacing: FramePacing? = null,
    val refusedReason: String? = null,
    val details: List<String> = emptyList(),
    val revertSeconds: Int? = null
) {
    /** One line for the automation's `status` payload and the UI's summary row. */
    val summary: String
        get() = when {
            refusedReason != null -> "refused: $refusedReason"
            applied && requestedHz != null -> "${DisplayPlanner.formatHz(requestedHz)} Hz via ${backend ?: "settings"}"
            applied -> "applied via ${backend ?: "settings"}"
            else -> "not applied"
        }
}

/**
 * The capability-based refresh-rate engine.
 *
 * Its job is ordering, not mechanism. The mechanisms are one settings pair, one composer policy
 * and one vendor switch, and none of them works everywhere: the settings rows cannot switch a
 * mode, the composer policy needs `ACCESS_SURFACE_FLINGER`, and Samsung's DeX switch only lifts
 * DeX's own filter. So the engine plans per device (see [DisplayPlanner]), tries the plan, then
 * **re-reads the display** and reports what actually happened. Every write is preceded by a
 * snapshot of what was there, and a mode switch — the change that can blank a monitor — carries
 * a countdown that puts it back unless the user keeps it.
 */
@Singleton
class DisplayEngine @Inject constructor(
    private val catalog: DisplayModeCatalog,
    private val refreshRates: com.catsmoker.app.platform.display.DisplayRefreshRateProvider,
    private val refreshController: RefreshRateController,
    private val backend: VariantDisplayBackend,
    private val snapshots: DisplaySnapshotStore
) {
    private val _state = MutableStateFlow(DisplayEngineState())
    val state: StateFlow<DisplayEngineState> = _state.asStateFlow()

    suspend fun observeDisplays() {
        catalog.observe().collect { displays -> _state.update { it.copy(displays = displays) } }
    }

    private var revertJob: Job? = null
    private val changes = Mutex()

    /** The countdown's own scope, so it survives the caller that started it going away. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Re-reads the displays and the privileged probe; the answer changes on every hotplug.
     *
     * @param recheckPrivilege drops the cached firmware probe first. Used when the screen comes
     *   back from a Root/Shizuku grant: only the prerequisite changed, and the cached "no
     *   privilege" answer would otherwise keep the composer rows refused for the rest of the
     *   process.
     */
    suspend fun refresh(recheckPrivilege: Boolean = false) {
        if (recheckPrivilege) backend.invalidate()
        val probe = backend.probe()
        _state.update {
            it.copy(
                displays = catalog.read(),
                probe = probe,
                snapshot = snapshots.load(),
                backendIncludesHiddenInterfaces = backend.usesHiddenInterfaces
            )
        }
    }

    /**
     * Requests [rateHz] on the display with [displayId].
     *
     * @param interactive true when a person is watching and can answer the countdown. A
     *   background automation request passes false: it cannot confirm, so a change that would
     *   need confirmation is refused rather than made unrecoverable.
     */
    suspend fun apply(displayId: Int, rateHz: Float, interactive: Boolean): DisplayApplyReport =
        changes.withLock { applyRequest(displayId, rateHz, interactive) }

    suspend fun applyMaximum(displayId: Int): DisplayApplyReport =
        changes.withLock { applyRequest(displayId, rateHz = null, interactive = true) }

    private suspend fun applyRequest(displayId: Int, rateHz: Float?, interactive: Boolean): DisplayApplyReport {
        if (snapshots.load()?.pendingConfirm == true) {
            return report(DisplayApplyReport(refusedReason = "Confirm or restore the pending display change first"))
        }
        refresh()
        val target = catalog.read().firstOrNull { it.id == displayId }
            ?: return report(DisplayApplyReport(refusedReason = "That display is not connected"))

        val canWriteSettings = refreshController.canWrite()
        val probe = _state.value.probe
        val plan = if (rateHz == null) DisplayPlanner.planMaximum(target, probe, canWriteSettings)
        else DisplayPlanner.plan(target, rateHz, probe, canWriteSettings)
        if (plan is DisplayPlan.Refused) return report(DisplayApplyReport(refusedReason = plan.reason))

        val risky = plan is DisplayPlan.Composer && plan.switchesMode
        if (risky && !interactive) {
            return report(
                DisplayApplyReport(
                    refusedReason = "Switching this display's mode needs the confirmation countdown, " +
                        "which a background request cannot show. Change it from the app first."
                )
            )
        }

        recordSnapshot(target, plan, pendingConfirm = risky)

        val outcome = when (plan) {
            is DisplayPlan.Composer -> applyComposer(target, plan)
            is DisplayPlan.Settings -> applySettings(target, plan)
            is DisplayPlan.Refused -> DisplayApplyReport(refusedReason = plan.reason)
        }
        if (risky && outcome.applied) {
            startCountdown()
        } else if (!outcome.applied && risky) {
            val rollback = restoreSnapshot()
            if (!rollback.applied) {
                return report(outcome.copy(
                    refusedReason = rollback.refusedReason,
                    details = outcome.details + listOfNotNull(outcome.refusedReason) + rollback.details
                ))
            }
        }
        return report(outcome)
    }

    /**
     * Puts everything in the snapshot back.
     *
     * Also the emergency reset: it reads the snapshot from disk rather than from memory, so it
     * works from a cold start after the process that made the change is gone.
     */
    suspend fun restore(): DisplayApplyReport = changes.withLock { restoreSnapshot() }

    private suspend fun restoreSnapshot(): DisplayApplyReport {
        revertJob?.takeUnless { it == currentCoroutineContext()[Job] }?.cancel()
        revertJob = null
        _state.update { it.copy(revertSeconds = null) }
        val snapshot = snapshots.load()
            ?: return report(DisplayApplyReport(refusedReason = "There is no saved display state to restore"))

        val details = mutableListOf<String>()

        val failedModes = mutableMapOf<Int, StoredMode>()
        val acceptedModes = mutableMapOf<Int, StoredMode>()
        // Composer first: a stored mode is what a blanked external display needs back.
        for ((displayId, stored) in snapshot.displayModes) {
            if (catalog.read().none { display ->
                    display.id == displayId && display.modes.any {
                        it.id == stored.modeId &&
                            kotlin.math.abs(it.refreshRateHz - stored.refreshRateHz) <= DisplayRateMath.HZ_TOLERANCE
                    }
                }
            ) {
                failedModes[displayId] = stored
                details += "display $displayId -> mode ${stored.modeId}: display or mode unavailable"
                continue
            }
            val outcome = backend.applyModeSpecs(
                displayId = displayId.toLong(),
                modeId = stored.modeId,
                minHz = stored.refreshRateHz,
                maxHz = stored.refreshRateHz
            )
            if (outcome.ok) {
                acceptedModes[displayId] = stored
            } else {
                details += "display $displayId -> mode ${stored.modeId}: not restored (${outcome.detail})"
                failedModes[displayId] = stored
            }
        }

        // Legacy restore path only: pre-M9 snapshots could record a Samsung pacesetter override.
        // The current probe/planner never selects it, but an old pending snapshot must still be
        // able to clear or re-pin it. Last-in first-out: clear it before the modes settle.
        var pacesetterRestored = true
        if (snapshot.needsPacesetterRestore) {
            val pacesetter = backend.setPacesetter(snapshot.forcedPacesetter)
            pacesetterRestored = pacesetter.ok
            details += when {
                !pacesetter.ok -> "pacesetter: not restored (${pacesetter.detail})"
                snapshot.forcedPacesetter == null -> "pacesetter: cleared"
                else -> "pacesetter: repinned to ${snapshot.forcedPacesetter}"
            }
        }
        // Legacy marker only: never written by the current planner; old snapshots with an
        // unknown original DeX value stay honest instead of guessing a restore.
        if (snapshot.dexHighResolution != null) {
            details += "DeX high refresh: original value was never recorded; setting left unchanged"
        }

        var ratesOk = true
        if (snapshot.needsSettingsRestore) {
            ratesOk = refreshController.restoreRates(
                minHz = snapshot.minRefreshRate?.toFloatOrNull(),
                peakHz = snapshot.peakRefreshRate?.toFloatOrNull()
            )
            details += if (ratesOk) "refresh-rate rows restored" else "refresh-rate rows not restored"
        }
        for ((displayId, stored) in acceptedModes) {
            val observed = catalog.awaitMode(displayId, stored.modeId)
            val restored = observed?.id == stored.modeId &&
                kotlin.math.abs(observed.refreshRateHz - stored.refreshRateHz) <= DisplayRateMath.HZ_TOLERANCE
            details += "display $displayId -> mode ${stored.modeId}: " +
                if (restored) "restored" else "not confirmed (active mode ${observed?.id ?: "unknown"})"
            if (!restored) failedModes[displayId] = stored
        }

        val remaining = snapshot.copy(
            minRefreshRate = snapshot.minRefreshRate.takeUnless { ratesOk },
            peakRefreshRate = snapshot.peakRefreshRate.takeUnless { ratesOk },
            settingsTouched = !ratesOk,
            displayModes = failedModes,
            forcedPacesetter = snapshot.forcedPacesetter.takeUnless { pacesetterRestored },
            pacesetterTouched = !pacesetterRestored,
            dexHighResolution = null
        )
        if (remaining.isEmpty) snapshots.clear() else snapshots.save(remaining)
        return report(
            DisplayApplyReport(
                applied = remaining.isEmpty && snapshot.dexHighResolution == null,
                refusedReason = when {
                    !remaining.isEmpty -> "Display restore incomplete; retry Restore"
                    snapshot.dexHighResolution != null -> "The original DeX high-resolution setting is unknown"
                    else -> null
                },
                details = details
            )
        )
    }

    /** Keeps a pending change and drops the countdown. */
    suspend fun confirm() = changes.withLock {
        if (revertJob == null) return@withLock
        revertJob?.cancel()
        revertJob = null
        snapshots.load()?.let { snapshots.save(it.copy(pendingConfirm = false)) }
        _state.update { it.copy(revertSeconds = null, snapshot = snapshots.load()) }
    }

    /**
     * Rolls back a change that was never confirmed — called at startup.
     *
     * The stored `pendingConfirm` flag is the only evidence left after a process death, and a
     * change nobody saw working must not be adopted silently.
     */
    suspend fun recoverIfNeeded(): DisplayApplyReport? = changes.withLock {
        if (revertJob != null || snapshots.load()?.pendingConfirm != true) return@withLock null
        val report = restoreSnapshot()
        report.copy(details = report.details + "previous change was not confirmed")
    }

    // ------------------------------------------------------------------ mechanisms

    private suspend fun applyComposer(target: AttachedDisplay, plan: DisplayPlan.Composer): DisplayApplyReport {
        val outcome = backend.applyModeSpecs(
            displayId = plan.displayId,
            modeId = plan.mode.id,
            minHz = plan.mode.refreshRateHz,
            maxHz = plan.mode.refreshRateHz
        )
        if (!outcome.ok) {
            return report(
                DisplayApplyReport(
                    requestedHz = plan.mode.refreshRateHz,
                    backend = DisplayBackend.DISPLAY_MODE_SPECS,
                    refusedReason = outcome.detail ?: "The composer refused the mode change"
                )
            )
        }
        // Re-read: the composer accepting a policy is not the display being in the mode.
        val observedMode = catalog.awaitMode(target.id, plan.mode.id)
        val observed = observedMode?.refreshRateHz
        val landed = observedMode?.id == plan.mode.id && observed != null &&
            kotlin.math.abs(observed - plan.mode.refreshRateHz) <= DisplayRateMath.HZ_TOLERANCE
        return report(
            DisplayApplyReport(
                requestedHz = plan.mode.refreshRateHz,
                backend = DisplayBackend.DISPLAY_MODE_SPECS,
                applied = landed,
                observedHz = observed,
                pacing = plan.pacing,
                details = buildList {
                    outcome.readBack?.let { add("composer policy $it") }
                    add("mode ${plan.mode.id} at ${plan.mode.width}x${plan.mode.height}")
                    if (!landed) add("active mode ${observedMode?.id ?: "unknown"} at " +
                        (observed?.let { "${DisplayPlanner.formatHz(it)} Hz" } ?: "an unknown rate"))
                },
                refusedReason = if (landed) null else "The display did not switch to that mode"
            )
        )
    }

    private suspend fun applySettings(target: AttachedDisplay, plan: DisplayPlan.Settings): DisplayApplyReport {
        val result = refreshController.writeRates(minHz = plan.rateHz, peakHz = plan.rateHz)
        val observed = if (result.minOk || result.peakOk) catalog.awaitRefreshRate(target.id, plan.rateHz)
        else catalog.read().firstOrNull { it.id == target.id }?.currentHz
        val landed = (result.minOk || result.peakOk) && observed != null &&
            kotlin.math.abs(observed - plan.rateHz) <= DisplayRateMath.HZ_TOLERANCE
        return report(
            DisplayApplyReport(
                requestedHz = plan.rateHz,
                backend = DisplayBackend.STANDARD_SETTINGS,
                applied = landed,
                observedHz = observed,
                pacing = plan.pacing,
                details = buildList {
                    if (result.minOk) add("min_refresh_rate = ${DisplayPlanner.formatHz(plan.rateHz)}")
                    if (result.peakOk) add("peak_refresh_rate = ${DisplayPlanner.formatHz(plan.rateHz)}")
                    observed?.let { add("panel now at ${DisplayPlanner.formatHz(it)} Hz") }
                    add("the settings rows ask; the display manager may still override them")
                },
                refusedReason = if (landed) null else "The display did not reach the requested rate"
            )
        )
    }

    // ------------------------------------------------------------------ safety

    /**
     * Records what is there before writing anything.
     *
     * Existing values are kept rather than re-read, so a second change does not snapshot the
     * first one's result and then "restore" to it.
     */
    private suspend fun recordSnapshot(target: AttachedDisplay, plan: DisplayPlan, pendingConfirm: Boolean) {
        val existing = snapshots.load() ?: DisplaySnapshot(
            recordedAt = System.currentTimeMillis(),
            settingsTouched = false,
            pacesetterTouched = false
        )
        val captureSettings = plan is DisplayPlan.Settings && !existing.needsSettingsRestore
        val modes = existing.displayModes.toMutableMap()
        val active = target.activeMode
        if (active != null && plan is DisplayPlan.Composer) {
            modes.putIfAbsent(target.id, StoredMode(active.id, active.refreshRateHz, active.width, active.height))
        }
        snapshots.save(
            existing.copy(
                minRefreshRate = if (captureSettings) refreshController.readMinHz()?.toString() else existing.minRefreshRate,
                peakRefreshRate = if (captureSettings) refreshController.readPeakHz()?.toString() else existing.peakRefreshRate,
                settingsTouched = captureSettings || existing.needsSettingsRestore,
                pacesetterTouched = existing.needsPacesetterRestore,
                displayModes = modes,
                pendingConfirm = pendingConfirm
            )
        )
    }

    /** Arms the countdown for a mode switch: unconfirmed means rolled back. */
    private fun startCountdown() {
        revertJob?.cancel()
        _state.update { it.copy(revertSeconds = CONFIRM_SECONDS) }
        revertJob = scope.launch {
            var remaining = CONFIRM_SECONDS
            while (remaining > 0) {
                _state.update { it.copy(revertSeconds = remaining) }
                delay(1_000)
                remaining--
            }
            // Only undo what is still pending: a confirm during the last second wins the race.
            changes.withLock {
                if (snapshots.load()?.pendingConfirm == true) restoreSnapshot()
            }
        }
    }

    private fun report(report: DisplayApplyReport): DisplayApplyReport {
        _state.update { it.copy(lastReport = report, snapshot = snapshots.load()) }
        return report
    }

    /** Peak rate of the built-in panel, so the UI can say what "max" means on this phone. */
    fun panelPeakHz(): Float = refreshRates.getMaxHardwareRefreshRate()

    private companion object {
        /** How long a mode switch waits for the user before it is undone. */
        const val CONFIRM_SECONDS = 20
    }
}
