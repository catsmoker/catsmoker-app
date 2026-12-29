package com.catsmoker.app.screens.spoofing.state

import com.catsmoker.app.BuildConfig

import com.catsmoker.app.R


import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.apps.GameEngine
import com.catsmoker.app.platform.display.DisplayRefreshRateProvider
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.spoofing.appassignment.AppEngineDetector
import com.catsmoker.app.screens.gaming.mode.PrivilegeCommands
import com.catsmoker.app.screens.spoofing.components.SpoofProfileSharing
import com.catsmoker.app.screens.spoofing.data.device.GraphicsApiDetector
import com.catsmoker.app.screens.spoofing.data.model.DevicePreset
import com.catsmoker.app.screens.spoofing.data.model.DeviceProfile
import com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository
import com.catsmoker.app.screens.spoofing.hooks.MemoryHooks
import com.catsmoker.app.screens.spoofing.hooks.UniversalHookGate
import com.catsmoker.app.screens.spoofing.hooks.XposedConfig
import com.catsmoker.app.screens.spoofing.tools.MagiskModuleBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.catsmoker.app.format.ignoreFailure

@HiltViewModel
class SpoofDeviceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shellRunner: ShellRunner,
    // The panel's peak decides which rung of a package's frame-rate ladder wins, so the refresh
    // reader is injected here too — the display-fact owners are split by question, not by caller.
    private val displayRefreshRate: DisplayRefreshRateProvider,
    private val graphicsApi: GraphicsApiDetector,
    val repository: SpoofRepository
) : ViewModel() {

    data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Bitmap,
        val systemApp: Boolean,
        val isGame: Boolean,
        val assignedProfileName: String? = null,
        /**
         * Engine the row can show as a badge, classified off the main thread after the list is
         * published. Null means "no engine recognised" (or not classified yet) — never a guess.
         */
        val engine: GameEngine? = null
    )

    data class UiState(
        val isRooted: Boolean = false,
        /**
         * Active root provider(s), named from a privileged probe. Empty while unrooted and
         * also when root answered but no known provider could be identified — the UI keeps
         * those two cases distinct.
         */
        val rootProviders: Set<RootProvider> = emptySet(),
        /**
         * Shizuku's binder answers. Shizuku does not enable spoofing (Xposed and the
         * Magisk module both need root), but it is the app's fallback shell for game
         * tools, so "no root" must not read as "no privilege at all".
         */
        val shizukuRunning: Boolean = false,
        /** Shizuku is running and this app holds its permission grant. */
        val shizukuGranted: Boolean = false,
        /**
         * Whether the Xposed module is proven loaded: own-process heartbeat fresh OR the
         * Vector daemon log shows our load (which survives the reinstall that wipes the
         * heartbeat). False still covers "framework absent", "module disabled" and "never
         * injected" — the detail line in [xposedEvidence] is what tells those apart.
         */
        val moduleActive: Boolean = false,
        /**
         * Read-only Vector activation evidence (framework, manager-enabled state, scope,
         * heartbeat, daemon-log proof). All-unknown until a privileged probe answers —
         * never assumed absent.
         */
        val xposedEvidence: VectorActivation.Evidence = VectorActivation.Evidence(),
        /**
         * The generated Magisk module's on-device state (`fpsunlocker` dir).
         * UNKNOWN until a privileged probe answers — never assumed absent.
         */
        val magiskModuleStatus: SpoofMethodConflict.MagiskModuleStatus =
            SpoofMethodConflict.MagiskModuleStatus.UNKNOWN,
        /**
         * True only when the automatic Vector deactivation was attempted and did not verify.
         * The banner then stays visible with a retry action instead of pretending the
         * conflict went away.
         */
        val conflictResolutionFailed: Boolean = false,
        val isRefreshing: Boolean = false,
        /**
         * Live opt-in for the local app inventory. False leaves [apps] empty by design, so the
         * assignment screens offer the grant instead of showing an empty list.
         */
        val inventoryConsent: Boolean = false,
        /**
         * Outcome of the last attempt to publish the assignment config into Settings.Global.
         *
         * The hooks read their config from there, so an assignment that never reached it is not
         * active in any target app. Held as state (not only a toast) so the hub can keep saying
         * so until a publish actually lands.
         */
        val configPublishStatus: ConfigPublishStatus = ConfigPublishStatus.IDLE,
        /**
         * True once the privileged probe has answered at least once. Until then the all-false
         * defaults below are "not known yet", not "checked and absent", and the hub says
         * "Checking…" rather than claiming root and Shizuku are missing.
         */
        val hasProbed: Boolean = false,
        /** True while the Magisk ZIP is being built + written, so the card can show busy. */
        val isGeneratingMagisk: Boolean = false,
        /** False until the store has actually been read, so an empty list is not read as "none". */
        val storeLoaded: Boolean = false,
        val profiles: List<SpoofRepository.ProfileEntry> = emptyList(),
        /** User-owned presets (created + imported) for the preset selectors. */
        val userPresets: List<SpoofRepository.UserPreset> = emptyList(),
        val assignments: Map<String, String> = emptyMap(),
        /** Per-package frame-rate ladders; a non-empty one owns the package over [assignments]. */
        val rateAssignments: Map<String, List<SpoofRepository.RateCandidate>> = emptyMap(),
        /**
         * The panel's measured peak in Hz, as the ladder picker read it. Zero until the first read,
         * so the UI can decline to name a winner rather than guess one.
         */
        val panelPeakHz: Float = 0f,
        val apps: List<AppEntry> = emptyList(),
        val isLoadingApps: Boolean = false,
        val safeModePackages: Set<String> = emptySet(),
        val applyScreenMetrics: Boolean = false,
        /**
         * Universal Unity FPS uncap, for every game rather than one package. Off until the user
         * switches it on, like every other memory hook.
         */
        val unityFpsEnabled: Boolean = false,
        /**
         * The cap the universal Unity hook raises to: 90, 120 or [MemoryHooks.UNITY_FPS_UNLIMITED].
         * Always one of [MemoryHooks.UNITY_FPS_TARGETS].
         */
        val unityFpsTarget: Int = MemoryHooks.UNITY_FPS_DEFAULT_TARGET,
        /**
         * Unreal Tencent GPM/PerfSight tier unlock (only games shipping those thunks).
         * Off until the user switches it on, like every other memory hook.
         */
        val unrealHookEnabled: Boolean = false
    ) {
        /** Active universal engine hook count (`0..2`) for the hub summary card. */
        val activeUniversalHookCount: Int
            get() = MemoryHooks.activeUniversalHookCount(unityFpsEnabled, unrealHookEnabled)

        /**
         * Whether Xposed is active for CatSmoker, as one property instead of a per-caller
         * computation.
         *
         * The Environment Status card and the Magisk generator gate both read this: the two used
         * to differ because the generator re-probed the device with its own shell call, so a
         * status that read "active" could still let a module through (or the reverse).
         */
        val isXposedActive: Boolean
            get() = SpoofMethodConflict.isXposedActive(xposedEvidence, moduleActive)
    }

    /** Where the last config publish ended. [IDLE] = nothing published yet this process. */
    enum class ConfigPublishStatus { IDLE, PUBLISHED, NO_PRIVILEGE, FAILED }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /**
     * Set when this screen has just sent the user to a manager app (root, Xposed or Shizuku).
     *
     * The resume that follows is the one moment the manager's answer has usually just changed, so
     * the next refresh asks for a fresh root verdict instead of reusing the cached shell — that is
     * what makes a grant or a revoke show up without force-closing the app.
     */
    private var freshProbeOnReturn: Boolean = false

    /**
     * Engine verdicts already computed for this process, keyed by package.
     *
     * Concurrent because two list loads can overlap and neither owns the map exclusively.
     */
    private val engineCache = ConcurrentHashMap<String, GameEngine>()

    /**
     * Packages the engine pass has answered for, hits and misses alike.
     *
     * "Neither engine" is a real answer and has to be remembered too, or the APK of every game
     * with no recognisable engine would be re-read on every list load. A set rather than a null
     * value in [engineCache], which `ConcurrentHashMap` does not accept.
     */
    private val enginesChecked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Packages whose engine pass is in flight, so overlapping loads cannot double-scan one APK. */
    private val enginesRunning: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    private val deviceContext by lazy { context.createDeviceProtectedStorageContext() }
    private val userPrefs by lazy { openXposedPrefs(context) }
    private val devicePrefs by lazy { openXposedPrefs(deviceContext) }
    private val hookPrefs by lazy {
        context.getSharedPreferences(MemoryHooks.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val accessPrefs = context.getSharedPreferences(GamingAccessConsent.PREFS, Context.MODE_PRIVATE)
    private val accessListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val allowed = GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)
        _uiState.update {
            if (allowed) it.copy(inventoryConsent = true)
            else it.copy(apps = emptyList(), isLoadingApps = false, inventoryConsent = false)
        }
    }

    init {
        accessPrefs.registerOnSharedPreferenceChangeListener(accessListener)
        _uiState.update {
            it.copy(
                inventoryConsent = GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY),
                unityFpsEnabled = hookPrefs.getBoolean(MemoryHooks.PREF_UNITY_FPS_ENABLED, false),
                unityFpsTarget = MemoryHooks.normalizeUnityFpsTarget(
                    hookPrefs.getInt(MemoryHooks.PREF_UNITY_FPS_TARGET, MemoryHooks.UNITY_FPS_DEFAULT_TARGET)
                ),
                unrealHookEnabled = hookPrefs.getBoolean(MemoryHooks.PREF_UNREAL_HOOK_ENABLED, false)
            )
        }
        refreshStatus()
        observeStore()
    }

    override fun onCleared() {
        accessPrefs.unregisterOnSharedPreferenceChangeListener(accessListener)
    }

    /**
     * Mirrors every published store snapshot into [uiState].
     *
     * This single collector is what makes a newly created profile appear straight away: the
     * repository publishes a whole new snapshot per change, so no call site has to remember to
     * re-emit the list — and none can accidentally publish a list it has already mutated in place,
     * which is what previously left the screen showing stale profiles.
     */
    private fun observeStore() {
        viewModelScope.launch {
            repository.state.collect { data ->
                if (data == null) return@collect
                _uiState.update { state ->
                    // Re-read with every snapshot: the peak is what picks the ladder winner, and a
                    // foldable posture change or display switch must re-pick on the next publish.
                    val panelPeakHz = displayRefreshRate.getMaxHardwareRefreshRate()
                    state.copy(
                        storeLoaded = true,
                        profiles = data.profiles,
                        userPresets = data.userPresets,
                        assignments = data.assignments,
                        rateAssignments = data.rateAssignments,
                        panelPeakHz = panelPeakHz,
                        safeModePackages = parsePackageList(
                            data.globalProperties[XposedConfig.KEY_SAFE_MODE_PACKAGES]
                        ),
                        applyScreenMetrics = XposedConfig.isFlagEnabled(
                            data.globalProperties[XposedConfig.KEY_APPLY_SCREEN_METRICS]
                        ),
                        // Assignment labels are derived here, so they cannot drift from the store.
                        apps = state.apps.map { app ->
                            val assigned = assignedLabelFor(data, app.packageName, panelPeakHz)
                            if (app.assignedProfileName == assigned) app
                            else app.copy(assignedProfileName = assigned)
                        }
                    )
                }
            }
        }
        // The flow only carries a snapshot once something has read the file.
        viewModelScope.launch { repository.loadData() }
    }

    /**
     * The label an app row shows: the ladder winner's profile name when the package
     * has a ladder, otherwise the plainly assigned profile's name.
     *
     * Only the winning profile is named — never the tier it won at. The row answers
     * "which profile does this app use", not "at how many Hz".
     */
    private fun assignedLabelFor(
        data: SpoofRepository.StoreData,
        packageName: String,
        panelPeakHz: Float
    ): String? {
        val ladder = data.rateAssignments[packageName].orEmpty()
            .filter { candidate -> data.profiles.any { it.id == candidate.profileId } }
        if (ladder.isNotEmpty() && panelPeakHz > 0f) {
            val winner = SpoofRepository.pickRateCandidate(ladder, panelPeakHz)
            val name = winner?.let { w -> data.profiles.firstOrNull { it.id == w.profileId }?.name }
            if (name != null) return name
            return context.getString(R.string.spoof_ladder_label)
        }
        return data.assignments[packageName]?.let { id ->
            data.profiles.firstOrNull { it.id == id }?.name
        }
    }

    /** Both per-package lists parse through the same pure validator/deduplicator as the Xposed module. */
    private fun parsePackageList(raw: String?): Set<String> =
        UniversalHookGate.parseSafeModePackages(raw)

    /**
     * Runs a store mutation and reports a persistence failure rather than letting the UI imply the
     * change was saved.
     *
     * @return true when the new snapshot reached disk and was published.
     */
    private suspend fun mutateStore(
        transform: (SpoofRepository.StoreData) -> SpoofRepository.StoreData
    ): Boolean =
        try {
            repository.update(transform)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _toasts.tryEmit(
                context.getString(
                    R.string.spoof_error_save,
                    e.message ?: context.getString(R.string.spoof_error_write_failed)
                )
            )
            false
        }

    /**
     * Re-probes root and reports what the shell actually answered.
     *
     * [silent] suppresses the root-status toast, for the automatic refresh on returning
     * from another screen or the root manager. State changes that need an explanation
     * (a verified conflict disable, or a failed one) still toast.
     *
     * The probe is forced. [ShellRunner.isRootAvailable] serves a cached verdict for
     * [ShellRunner.ROOT_CHECK_COOLDOWN_MS] so the many callers that ask per command do not each pay
     * for a shell round-trip — but this one is user-initiated, and an unforced call made it a lie:
     * a user who granted root in Magisk after the first probe got the stale `false` back plus a
     * "Status Refreshed" toast, and "Open Root Manager" stayed hidden with no way to reveal it.
     * [com.catsmoker.app.screens.permissions.PermissionViewModel] forces for the same reason.
     */
    fun refreshStatus(silent: Boolean = false) {
        _uiState.update { it.copy(isRefreshing = true) }
        // The explicit Refresh tap and the resume that follows a trip to the root/Xposed manager
        // are the two moments the device answer may have just changed. Both ask for a fresh root
        // verdict — discarding the cached shell and ignoring a stored Deny — instead of trusting
        // the previous one, which is what kept a grant or a revoke invisible until app restart.
        //
        // A resume also re-checks fresh when the manager already holds a decision for this app:
        // `su` then answers from that decision without prompting (so the unanswered-prompt Deny
        // this app guards against cannot happen), and a grant or revoke made in the manager is
        // seen immediately rather than after a restart.
        val fresh = !silent || freshProbeOnReturn || shellRunner.rootDecisionRecorded()
        freshProbeOnReturn = false
        viewModelScope.launch(Dispatchers.IO) {
            // The probe replaces the shell, so the read has to wait for this exact verdict.
            shellRunner.refreshRootPermission(fresh).await()
            var rooted = shellRunner.isRootAvailable()
            // Re-read the Shizuku grant: the status card used to show only root, so a
            // Shizuku-only device read as "No root access detected" and nothing else —
            // true about spoofing, false about the rest of the app.
            shellRunner.refreshShizukuPermission()
            val shizukuRunning = shellRunner.isShizukuRunning()
            val shizukuGranted = shellRunner.shizukuAccessState.value.canExecute
            // Own prefs file, own UID on both sides: the module writes it from inside
            // our process, we read it here. A heartbeat older than this process proves
            // nothing (it was written by a previous process, possibly before the
            // install/update), so freshness is bounded by both age and process start.
            val heartbeatFresh = XposedConfig.isHeartbeatFresh(
                openXposedPrefs(context).getLong(XposedConfig.KEY_MODULE_HEARTBEAT_ELAPSED, 0L),
                SystemClock.elapsedRealtime(),
                Process.getStartElapsedRealtime()
            )
            // ONE privileged round-trip for every status fact. The card used to cost a dozen
            // sequential `su` calls, which is what made Refresh feel stuck.
            var snapshot = if (rooted) {
                probeStatusSnapshot(heartbeatFresh)
            } else {
                StatusSnapshot(
                    rootProviders = emptySet(),
                    evidence = VectorActivation.Evidence(heartbeatFresh = heartbeatFresh),
                    magiskModuleStatus = SpoofMethodConflict.MagiskModuleStatus.UNKNOWN
                )
            }
            // A shell that died while the app was away (a revoke in the manager) answers nothing.
            // One fresh re-verification turns that into the manager's real answer instead of a
            // card stuck on the previous Xposed/root verdict.
            if (rooted && !snapshot.answered) {
                shellRunner.refreshRootPermission(fresh = true).await()
                rooted = shellRunner.isRootAvailable()
                snapshot = if (rooted) {
                    probeStatusSnapshot(heartbeatFresh)
                } else {
                    StatusSnapshot(
                        rootProviders = emptySet(),
                        evidence = VectorActivation.Evidence(heartbeatFresh = heartbeatFresh),
                        magiskModuleStatus = SpoofMethodConflict.MagiskModuleStatus.UNKNOWN
                    )
                }
            }
            var evidence = snapshot.evidence
            val magiskStatus = snapshot.magiskModuleStatus

            // The two mechanisms are both supported choices, never simultaneous ones. When
            // the Catsmoker module is installed and Vector's manager row for our package is
            // enabled, deactivate only that row through Vector's own CLI, then re-read the
            // row. The manager row — not the old heartbeat — is the gate, so a successful
            // disable cannot be retried forever by a still-running hooked process.
            var conflictResolutionFailed = false
            var disabledVector = false
            if (SpoofMethodConflict.shouldDisableVector(evidence.moduleEnabled, magiskStatus)) {
                disabledVector = disableVectorIntegration()
                if (disabledVector) {
                    snapshot = probeStatusSnapshot(heartbeatFresh)
                    evidence = snapshot.evidence
                    conflictResolutionFailed = evidence.moduleEnabled != false
                } else {
                    conflictResolutionFailed = true
                }
            }
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        isRooted = rooted,
                        rootProviders = snapshot.rootProviders,
                        shizukuRunning = shizukuRunning,
                        shizukuGranted = shizukuGranted,
                        moduleActive = evidence.loadedProof,
                        xposedEvidence = evidence,
                        magiskModuleStatus = magiskStatus,
                        conflictResolutionFailed = conflictResolutionFailed,
                        isRefreshing = false,
                        hasProbed = true
                    )
                }
                // Naming the verdict is the point of a user-initiated refresh: "Status
                // Refreshed" alone left a user staring at a hidden root-only button with
                // no idea the probe said no. A resume refresh stays silent unless it
                // changed the framework state — repeating "Root access available" every
                // time the user comes back from the manager is noise, not a verdict.
                val restartHint = fresh && !rooted && needsRestartForPrivilegeProfile()
                val message = when {
                    disabledVector && !conflictResolutionFailed ->
                        context.getString(R.string.spoof_method_conflict_disabled)
                    conflictResolutionFailed ->
                        context.getString(R.string.spoof_method_conflict_disable_failed)
                    silent && !restartHint -> null
                    rooted -> context.getString(R.string.spoof_root_available)
                    restartHint -> context.getString(R.string.spoof_root_unavailable) + "\n" +
                        context.getString(R.string.spoof_root_restart_hint)
                    else -> context.getString(R.string.spoof_root_unavailable)
                }
                if (message != null) _toasts.tryEmit(message)
            }
        }
    }

    /** Every status fact the card shows, read in one privileged shell round-trip. */
    private data class StatusSnapshot(
        val rootProviders: Set<RootProvider>,
        val evidence: VectorActivation.Evidence,
        val magiskModuleStatus: SpoofMethodConflict.MagiskModuleStatus,
        /** False when the privileged probe produced no answer at all (dead/stale shell). */
        val answered: Boolean = true
    )

    /**
     * The whole status probe as ONE privileged shell command.
     *
     * Each `su` call pays process spawn plus binder latency, so the twelve sequential probes this
     * replaces made a refresh on a slow su manager take seconds — long enough that the card
     * looked hung. The script answers everything (root providers, Vector CLI existence/status/
     * modules/scope/log, LSPosed's SQLite row, the Magisk module directory) and the output is
     * split on `@@SECTION` markers here.
     *
     * Read-only, and the manager row is re-read every time: that is what makes toggling Xposed
     * from ON to OFF show up on the very next Refresh instead of trusting a cached verdict.
     */
    private suspend fun probeStatusSnapshot(heartbeatFresh: Boolean): StatusSnapshot {
        val result = shellRunner.execResult(statusProbeScript(), allowAppFallback = false)
        val noAnswer = StatusSnapshot(
            rootProviders = emptySet(),
            evidence = VectorActivation.Evidence(heartbeatFresh = heartbeatFresh),
            magiskModuleStatus = SpoofMethodConflict.MagiskModuleStatus.UNKNOWN,
            answered = false
        )
        if (!result.isSuccess && result.stdout.isBlank()) return noAnswer
        val sections = splitProbeSections(result.stdout)
        if (sections.isEmpty()) return noAnswer

        val pm = context.packageManager
        fun installed(pkg: String): Boolean = try {
            pm.getPackageInfo(pkg, 0) != null
        } catch (_: Exception) {
            false
        }
        fun flag(name: String): Boolean = sections[name].orEmpty().trim() == "1"
        fun answered(name: String): Boolean = sections[name].orEmpty().isNotBlank()

        val providers = RootProviderDetector.detect(
            RootProviderSignals(
                magiskVersion = answered("MAGISK_VER"),
                magiskDir = flag("MAGISK_DIR"),
                magiskManager = installed("com.topjohnwu.magisk"),
                kernelsuVersion = answered("KSU_VER"),
                kernelsuDir = flag("KSU_DIR"),
                kernelsuManager = installed("me.weishu.kernelsu"),
                apatchVersion = answered("AP_VER"),
                apatchDir = flag("AP_DIR"),
                apatchManager = installed("me.bmax.apatch")
            )
        )

        val evidence = if (flag("CLI")) {
            val own = context.packageName
            val scope = VectorActivation.parseScopeLs(sections["SCOPE"].orEmpty())
            val log = VectorActivation.parseLogCat(
                sections["LOG"].orEmpty(),
                // Only loads from this base.apk count. The daemon log survives reinstalls
                // and updates, so an old line from a previous install would otherwise keep
                // the card claiming a load that this installation never had.
                currentApkPath = context.packageCodePath
            )
            // Name the target processes behind the load UIDs (own UID excluded — an
            // own-process load is heartbeat-class evidence, reported separately).
            val ownUid = context.applicationInfo.uid
            val targetUids = log.loadUids.filter { it != ownUid }
            VectorActivation.Evidence(
                framework = VectorActivation.Framework.VECTOR,
                frameworkVersion = VectorActivation.parseFrameworkVersion(sections["STATUS"].orEmpty()),
                // The manager row decides "on" vs "off": a row the manager no longer lists
                // reads as disabled (not as unknown), so disabling CatSmoker in the manager
                // clears the Xposed block on the next Refresh.
                moduleEnabled = VectorActivation.parseModulesLsStrict(
                    sections["MODULES"].orEmpty(),
                    own
                ),
                scopePackages = scope,
                selfInScope = scope?.contains(own) == true,
                heartbeatFresh = heartbeatFresh,
                logOwnLoad = log.ownLoad,
                loadUids = log.loadUids,
                loadedTargets = resolveLoadedTargets(targetUids),
                logSpoofTargets = log.spoofTargets
            )
        } else {
            // No Vector CLI says nothing about LSPosed, which has no such CLI but does load
            // this module. The single script already tried `sqlite3`; when the shell has no
            // sqlite3 the database is copied into our cache and read here instead.
            val lspOut = sections["LSP"].orEmpty()
            val lspEnabled = when {
                lspOut.contains("LSPDB=") -> {
                    val raw = lspOut.lineSequence()
                        .firstOrNull { it.startsWith("LSPDB=") }
                        ?.removePrefix("LSPDB=")
                        ?.trim()
                        .orEmpty()
                    if (raw.isEmpty()) false else VectorActivation.parseLsposedEnabled(raw)
                }
                lspOut.contains("LSPNODB") -> null
                else -> probeLsposedModuleEnabled()
            }
            VectorActivation.Evidence(
                heartbeatFresh = heartbeatFresh,
                moduleEnabled = lspEnabled
            )
        }

        val magiskStatus = if (flag("MAGISK_MOD")) {
            SpoofMethodConflict.parseMagiskModuleStatus(
                hasPrivilege = true,
                dirExists = true,
                disableExists = flag("MAGISK_MOD_DISABLE")
            )
        } else {
            SpoofMethodConflict.MagiskModuleStatus.ABSENT
        }

        return StatusSnapshot(
            rootProviders = providers,
            evidence = evidence,
            magiskModuleStatus = magiskStatus
        )
    }

    /**
     * The one script [probeStatusSnapshot] runs. Every section is printed between `@@NAME`
     * marker lines, so the parser reads one stdout blob instead of a dozen shell results.
     */
    private fun statusProbeScript(): String {
        val own = context.packageName
        val cli = VectorActivation.CLI_PATH
        val db = VectorActivation.LSPOSED_DB_PATH
        val modDir = "/data/adb/modules/${MagiskModuleBuilder.MODULE_ID}"
        val d = "$"
        return buildString {
            appendLine("CLI='$cli'")
            appendLine("MODDIR='$modDir'")
            appendLine("echo '@@CLI'")
            appendLine("if [ -x \"${d}CLI\" ]; then echo 1; else echo 0; fi")
            appendLine("echo '@@STATUS'")
            appendLine("\"${d}CLI\" status 2>/dev/null")
            appendLine("echo '@@MODULES'")
            appendLine("\"${d}CLI\" modules ls 2>/dev/null")
            appendLine("echo '@@SCOPE'")
            appendLine("\"${d}CLI\" scope ls '$own' 2>/dev/null")
            appendLine("echo '@@LOG'")
            // Static patterns, static path: the only grep in the codebase, bounded to our own
            // TAG plus our own module-load lines, so a long daemon log never crosses the shell
            // channel whole.
            appendLine("\"${d}CLI\" log cat 2>/dev/null | grep -F -e 'CatsmokerLSP' -e 'Loading legacy module $own'")
            appendLine("echo '@@LSP'")
            appendLine("if [ -f '$db' ]; then")
            appendLine("  if command -v sqlite3 >/dev/null 2>&1; then")
            appendLine("    printf 'LSPDB='; sqlite3 '$db' \"SELECT enabled FROM modules WHERE module_pkg_name='$own' LIMIT 1;\"")
            appendLine("  else echo LSPNOSQLITE; fi")
            appendLine("else echo LSPNODB; fi")
            appendLine("echo '@@MAGISK_MOD'")
            appendLine("if [ -d \"${d}MODDIR\" ]; then echo 1; else echo 0; fi")
            appendLine("echo '@@MAGISK_MOD_DISABLE'")
            appendLine("if [ -e \"${d}MODDIR/disable\" ]; then echo 1; else echo 0; fi")
            // Version commands at their PATH name and then at the private data-dir path:
            // Magisk's binary is not always exported to a `su` shell.
            appendLine("echo '@@MAGISK_VER'")
            appendLine("magisk -V 2>/dev/null || /data/adb/magisk/magisk -V 2>/dev/null")
            appendLine("echo '@@MAGISK_DIR'")
            appendLine("if [ -d /data/adb/magisk ]; then echo 1; else echo 0; fi")
            appendLine("echo '@@KSU_VER'")
            appendLine("ksud -V 2>/dev/null || /data/adb/ksud -V 2>/dev/null")
            appendLine("echo '@@KSU_DIR'")
            appendLine("if [ -d /data/adb/ksu ] || [ -d /data/adb/ksud ]; then echo 1; else echo 0; fi")
            appendLine("echo '@@AP_VER'")
            appendLine("apd -V 2>/dev/null || /data/adb/apd -V 2>/dev/null")
            appendLine("echo '@@AP_DIR'")
            appendLine("if [ -d /data/adb/ap ] || [ -d /data/adb/apd ]; then echo 1; else echo 0; fi")
        }
    }

    /** Splits a marker-delimited probe answer into its sections. */
    private fun splitProbeSections(stdout: String): Map<String, String> {
        val out = LinkedHashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        for (line in stdout.lineSequence()) {
            if (line.startsWith("@@")) {
                val builder = StringBuilder()
                out[line.removePrefix("@@").trim()] = builder
                current = builder
            } else {
                current?.appendLine(line)
            }
        }
        return out.mapValues { it.value.toString() }
    }

    /**
     * Resolves the packages behind daemon-log load UIDs in one shell call. Only runs when the
     * log actually named another process, which is the rare case.
     */
    private suspend fun resolveLoadedTargets(uids: List<Int>): Set<String> {
        if (uids.isEmpty()) return emptySet()
        val script = uids.joinToString("\n") { uid ->
            "echo '@@UID $uid'; pm list packages --uid $uid 2>/dev/null"
        }
        val out = shellRunner.execResult(script, allowAppFallback = false).stdout
        return VectorActivation.parseUidPackages(out)
    }

    /**
     * Turns off only Catsmoker's own row in Vector, through Vector's supported CLI command.
     *
     * `modules disable <pkg>` changes the manager state for this package; it does not stop
     * the daemon, disable the framework, or touch another module. The caller verifies with
     * a fresh `modules ls` rather than treating the command's exit code as proof. A process
     * already injected at the moment of the disable keeps the injected code until it is
     * restarted, which is why the UI reports the manager row and does not force-stop games.
     */
    private suspend fun disableVectorIntegration(): Boolean {
        val own = context.packageName
        val result = shellRunner.execSafeResult(
            VectorActivation.CLI_PATH,
            "modules",
            "disable",
            own
        )
        if (!result.isSuccess) return false
        val enabled = VectorActivation.parseModulesLs(
            shellRunner.execSafeResult(VectorActivation.CLI_PATH, "modules", "ls").stdout,
            own
        )
        return enabled == false
    }

    /**
     * Reads CatSmoker's enabled row from LSPosed's SQLite config through root.
     *
     * Two read paths: `sqlite3` when the shell has it, otherwise copy the database (plus
     * `-wal`/`-shm` when present) into the app's cache and query that private copy with
     * Android's SQLiteDatabase. A missing file, missing table or unreadable copy returns
     * null (unknown), never a guessed disabled/enabled answer. A readable database with
     * no row for our package returns false: the manager does not know us as enabled.
     */
    private suspend fun probeLsposedModuleEnabled(): Boolean? {
        val dbPath = VectorActivation.LSPOSED_DB_PATH
        val own = VectorActivation.OWN_PACKAGE
        val viaSqlite3 = shellRunner.execResult(
            "if [ -f '$dbPath' ]; then " +
                "if command -v sqlite3 >/dev/null 2>&1; then " +
                "printf 'LSPDB='; sqlite3 '$dbPath' " +
                "\"SELECT enabled FROM modules WHERE module_pkg_name='$own' LIMIT 1;\"; " +
                "else echo LSPNOSQLITE; fi; " +
                "else echo LSPNODB; fi",
            allowAppFallback = false
        )
        val sqliteOut = viaSqlite3.stdout.trim()
        if (viaSqlite3.isSuccess && sqliteOut.startsWith("LSPDB=")) {
            val raw = sqliteOut.removePrefix("LSPDB=").trim()
            if (raw.isEmpty()) return false
            VectorActivation.parseLsposedEnabled(raw)?.let { return it }
        }
        if (sqliteOut.contains("LSPNODB")) return null

        val probeDir = File(context.cacheDir, "lsposed_probe")
        val copy = File(probeDir, "modules_config.db")
        val copied = listOf(copy, File("${copy.absolutePath}-wal"), File("${copy.absolutePath}-shm"))
        copied.forEach { it.delete() }
        if (!probeDir.exists() && !probeDir.mkdirs()) return null
        val copyCommand =
            "cp -f '$dbPath' '${copy.absolutePath}' && " +
                "{ [ ! -f '$dbPath-wal' ] || cp -f '$dbPath-wal' '${copy.absolutePath}-wal'; } && " +
                "{ [ ! -f '$dbPath-shm' ] || cp -f '$dbPath-shm' '${copy.absolutePath}-shm'; } && " +
                "{ chmod 644 '${copy.absolutePath}' '${copy.absolutePath}-wal' '${copy.absolutePath}-shm' " +
                "2>/dev/null || true; }"
        val result = shellRunner.execResult(copyCommand, allowAppFallback = false)
        if (!result.isSuccess) {
            copied.forEach { it.delete() }
            return null
        }
        return try {
            SQLiteDatabase.openDatabase(
                copy.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                db.rawQuery(
                    "SELECT enabled FROM modules WHERE module_pkg_name = ? LIMIT 1",
                    arrayOf(own)
                ).use { cursor ->
                    if (cursor.moveToFirst()) !cursor.isNull(0) && cursor.getInt(0) != 0
                    else false
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            copied.forEach { it.delete() }
        }
    }

    // --- Profile Management ---

    /**
     * Presets as the UI shows them: the author-curated [SpoofRepository.getPresets],
     * the blank Custom template, then the user's own presets (created + imported).
     * Custom and user presets are appended here — never inside `getPresets()` — so
     * the curated list stays exactly the verified models. Deleted user presets are
     * gone from the store, so they never appear here.
     */
    fun presetsForPicker(): List<DevicePreset> =
        repository.getPresets() +
            SpoofRepository.createCustomTemplate() +
            (repository.state.value?.userPresets.orEmpty().map { it.toDevicePreset() })

    fun createProfile(name: String, preset: DevicePreset? = null) {
        viewModelScope.launch {
            val profileName = name.trim()
            if (profileName.isEmpty()) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_name_empty))
                return@launch
            }
            // Copy semantics: a preset is an immutable template — the new profile is an
            // independent object, so later edits (or preset deletion) can never rewrite it.
            // `user:` ids resolve against the stored user presets, not the built-ins.
            // A null preset (Custom Configuration chosen without values) copies nothing:
            // a blank profile for manual editing.
            val newProfile = if (preset == null) {
                DeviceProfile().apply { applyFallbacks() }
            } else {
                val presetProfile = resolvePresetProfile(preset.id) ?: preset.profile
                presetProfile.copy()
            }
            val entry = SpoofRepository.ProfileEntry(
                UUID.randomUUID().toString(),
                uniqueName(profileName),
                newProfile
            )
            // A new list rather than an in-place add: the published snapshot genuinely differs, so
            // the collector pushes it to the list screen without waiting for a navigation.
            if (mutateStore { it.copy(profiles = SpoofRepository.ensureDefault(it.profiles) + entry) }) {
                _toasts.tryEmit(context.getString(R.string.spoof_toast_created, entry.name))
            }
        }
    }

    private fun resolvePresetProfile(presetId: String): DeviceProfile? {
        if (!presetId.startsWith("user:")) return null
        val id = presetId.removePrefix("user:")
        return repository.state.value?.userPresets?.firstOrNull { it.id == id }?.profile
    }

    /** Conflict-safe name against the current snapshot — imports/creates never overwrite. */
    private fun uniqueName(base: String): String {
        val existing = repository.state.value?.profiles?.map { it.name }?.toSet().orEmpty()
        return SpoofProfileSharing.uniqueProfileName(base, existing)
    }

    /**
     * Persists a validated import preview as a new independent profile with a fresh ID.
     * The [chosenName] comes from the preview dialog (editable on conflict).
     */
    fun confirmImport(preview: SpoofProfileSharing.ImportPreview, chosenName: String) {
        viewModelScope.launch {
            val entry = SpoofRepository.ProfileEntry(
                UUID.randomUUID().toString(),
                uniqueName(chosenName.ifBlank { preview.name }),
                preview.profile.copy()
            )
            if (mutateStore { it.copy(profiles = SpoofRepository.ensureDefault(it.profiles) + entry) }) {
                _toasts.tryEmit(context.getString(R.string.spoof_toast_imported, entry.name))
            }
        }
    }

    // --- User preset library (templates only — never assigned to apps) ---

    /**
     * Saves the given values as a reusable user preset. The stored preset is a copy:
     * later profile edits cannot rewrite it, and profiles made from it hold their own
     * copies, so deleting the preset never destroys a profile.
     */
    fun createUserPreset(name: String, profile: DeviceProfile, imported: Boolean = false) {
        viewModelScope.launch {
            val presetName = name.trim()
            if (presetName.isEmpty()) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_name_empty))
                return@launch
            }
            val existing = repository.state.value?.userPresets?.map { it.name }?.toSet().orEmpty()
            val entry = SpoofRepository.UserPreset(
                UUID.randomUUID().toString(),
                SpoofProfileSharing.uniqueProfileName(presetName, existing),
                profile.copy(),
                imported
            )
            if (mutateStore { it.copy(userPresets = it.userPresets + entry) }) {
                _toasts.tryEmit(context.getString(R.string.spoof_toast_preset_saved, entry.name))
            }
        }
    }

    /** Removes a user preset. Profiles created from it keep their own values. */
    fun deleteUserPreset(presetId: String) {
        viewModelScope.launch {
            val id = presetId.removePrefix("user:")
            if (repository.loadData().userPresets.none { it.id == id }) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_gone))
                return@launch
            }
            if (mutateStore { it.copy(userPresets = it.userPresets.filterNot { p -> p.id == id }) }) {
                _toasts.tryEmit(context.getString(R.string.spoof_toast_preset_deleted))
            }
        }
    }

    /** Persists a validated import preview as a user preset (for the preset selector). */
    fun confirmImportAsPreset(preview: SpoofProfileSharing.ImportPreview, chosenName: String) {
        viewModelScope.launch {
            val existing = repository.state.value?.userPresets?.map { it.name }?.toSet().orEmpty()
            val entry = SpoofRepository.UserPreset(
                UUID.randomUUID().toString(),
                SpoofProfileSharing.uniqueProfileName(chosenName.ifBlank { preview.name }, existing),
                preview.profile.copy(),
                imported = true
            )
            if (mutateStore { it.copy(userPresets = it.userPresets + entry) }) {
                _toasts.tryEmit(context.getString(R.string.spoof_toast_preset_saved, entry.name))
            }
        }
    }

    // --- Export / Share (FileProvider + Sharesheet, same pattern as LogsViewModel) ---

    /**
     * Writes the profile as versioned JSON to cache and opens the system Sharesheet —
     * Messaging, Email, Telegram, WhatsApp, Quick Share, Files, anything that takes
     * `application/json`. Only a URI crosses the binder (never the JSON itself), so
     * large profiles cannot hit TransactionTooLarge.
     */
    fun shareProfile(profileId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val entry = repository.loadData().profiles.firstOrNull { it.id == profileId }
                ?: run {
                    _toasts.emit(context.getString(R.string.spoof_error_gone))
                    return@launch
                }
            try {
                val dir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
                dir.listFiles()
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(MAX_KEPT_SHARES - 1)
                    ?.forEach { ignoreFailure { it.delete() } }
                val safe = entry.name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                    .take(32).ifBlank { "profile" }
                val file = File(dir, "catsmoker-profile-$safe.${SpoofProfileSharing.EXPORT_EXTENSION}")
                file.writeText(
                    SpoofProfileSharing.exportToJson(
                        entry,
                        appVersion = BuildConfig.VERSION_NAME
                    )
                )
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = SpoofProfileSharing.EXPORT_MIME_TYPE
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, entry.name)
                    // ClipData carries the URI to the share sheet; without it the chooser cannot
                    // read the stream type for a preview and logs a ChooserPreview warning.
                    clipData = ClipData.newUri(context.contentResolver, entry.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                withContext(Dispatchers.Main) {
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(intent, entry.name).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }.onFailure {
                        _toasts.tryEmit(context.getString(R.string.spoof_error_no_share_target))
                    }
                }
            } catch (_: Exception) {
                _toasts.emit(context.getString(R.string.spoof_error_export_failed, entry.name))
            }
        }
    }

    private companion object {
        /** Cache subdir holding shared profile files (served by the FileProvider `cache-path`). */
        const val SHARE_DIR = "shared"

        /** Old shared files kept; the newest write makes room before writing. */
        const val MAX_KEPT_SHARES = 5
    }

    fun updateProfile(profileId: String, name: String, profile: DeviceProfile) {
        viewModelScope.launch {
            val data = repository.loadData()
            val target = data.profiles.firstOrNull { it.id == profileId }
            if (target == null) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_gone))
                return@launch
            }
            // The Default Profile's name is fixed — values stay editable, the name does not.
            val profileName = if (SpoofRepository.isDefault(target)) {
                SpoofRepository.DEFAULT_PROFILE_NAME
            } else {
                name.trim()
            }
            if (profileName.isEmpty()) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_name_empty))
                return@launch
            }
            val saved = mutateStore { current ->
                current.copy(
                    profiles = current.profiles.map { entry ->
                        if (entry.id == profileId) {
                            SpoofRepository.ProfileEntry(profileId, profileName, profile)
                        } else {
                            entry
                        }
                    }
                )
            }
            if (saved) {
                syncXposedConfig()
                _toasts.tryEmit(context.getString(R.string.spoof_toast_updated))
            }
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            val data = repository.loadData()
            val target = data.profiles.firstOrNull { it.id == profileId }
            if (target == null) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_gone))
                return@launch
            }
            // Matched by fixed name, never by position: the Default Profile cannot be
            // deleted even if store order ever changes, and no valid state has zero profiles.
            if (SpoofRepository.isDefault(target)) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_default))
                return@launch
            }
            if (data.profiles.size <= 1) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_last))
                return@launch
            }
            val saved = mutateStore { current ->
                current.copy(
                    profiles = current.profiles.filterNot { it.id == profileId },
                    // An assignment names a profile by id, so it cannot outlive the profile — and
                    // so does every rung of every frame-rate ladder, with an emptied ladder
                    // removed entirely rather than left as a package key resolving to nothing.
                    assignments = current.assignments.filterValues { it != profileId },
                    rateAssignments = current.rateAssignments
                        .mapValues { (_, ladder) -> ladder.filterNot { it.profileId == profileId } }
                        .filterValues { it.isNotEmpty() }
                )
            }
            if (saved) {
                syncXposedConfig()
                _toasts.tryEmit(context.getString(R.string.spoof_toast_deleted))
            }
        }
    }

    // --- App Assignments ---

    // Partial visibility is intentional: unseen packages simply stay unknown to the scope picker.
    fun loadApps() {
        if (!GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)) {
            _uiState.update { it.copy(apps = emptyList(), isLoadingApps = false) }
            _toasts.tryEmit(context.getString(R.string.policy_access_needed))
            return
        }
        if (_uiState.value.apps.isNotEmpty()) return
        _uiState.update { it.copy(isLoadingApps = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val packages = pm.getInstalledPackages(0)
            val apps = packages.mapNotNull { pkg ->
                val appInfo = pkg.applicationInfo ?: return@mapNotNull null
                if (pkg.packageName == context.packageName || pkg.packageName == "android") return@mapNotNull null

                val isGame = appInfo.category == ApplicationInfo.CATEGORY_GAME
                AppEntry(
                    label = appInfo.loadLabel(pm).toString(),
                    packageName = pkg.packageName,
                    icon = appInfo.loadIcon(pm).toBitmap(96, 96),
                    systemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    isGame = isGame
                )
            }.sortedWith(
                compareByDescending<SpoofDeviceViewModel.AppEntry> { it.isGame }
                    .thenBy { it.label.lowercase() }
            )
            // Only the rows the badge can appear on: a non-game app is never classified, so a
            // phone with four hundred packages does not pay four hundred manifest reads for a
            // badge it can never show.
            val engineCandidates = apps.filter { it.isGame }.map { it.packageName }

            withContext(Dispatchers.Main) {
                if (!GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)) {
                    _uiState.update { it.copy(apps = emptyList(), isLoadingApps = false) }
                    return@withContext
                }
                // Labels come from the same derivation the store collector uses, so a ladder
                // package shows its winner here too rather than looking unassigned until the next
                // store change.
                val data = repository.state.value
                _uiState.update { state ->
                    state.copy(
                        isLoadingApps = false,
                        apps = apps.map { app ->
                            app.copy(
                                assignedProfileName = data
                                    ?.let { assignedLabelFor(it, app.packageName, state.panelPeakHz) }
                            )
                        }
                    )
                }
            }
            classifyEngines(engineCandidates)
        }
    }

    /**
     * Fills in the engine badge for the game rows, after the list is already on screen.
     *
     * Kept out of the list build on purpose: reading every game's manifest and, for the ones whose
     * activities name no engine, its APK's library table is real IO and belongs on [Dispatchers.IO],
     * never on the frame that renders the list. Verdicts are cached per package for the life of the
     * process, so a reappearing row never scans an APK again — while a game installed since the last
     * load still gets its badge, which a one-shot "already ran" flag would have denied it.
     */
    private fun classifyEngines(candidates: List<String>) {
        if (candidates.isEmpty() || !GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)) {
            return
        }
        // Only the packages no pass has answered for yet, and only one pass per package at a time:
        // this is what replaces the old once-per-process flag.
        val pending = candidates.filter { it !in enginesChecked && enginesRunning.add(it) }
        if (pending.isEmpty() && engineCache.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val found = LinkedHashMap<String, GameEngine>()
            // The rows are rebuilt by every load, so what is already known is re-applied here even
            // when there is nothing left to scan.
            candidates.forEach { pkg -> engineCache[pkg]?.let { found[pkg] = it } }
            if (pending.isNotEmpty()) {
                val pm = context.packageManager
                try {
                    for (pkg in pending) {
                        val engine = AppEngineDetector.detect(pm, pkg)
                        enginesChecked.add(pkg)
                        if (engine != null) {
                            engineCache[pkg] = engine
                            found[pkg] = engine
                        }
                    }
                } finally {
                    enginesRunning.removeAll(pending)
                }
            }
            if (found.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    if (state.apps.none { it.packageName in found && it.engine != found[it.packageName] }) state
                    else state.copy(
                        apps = state.apps.map { entry ->
                            val engine = found[entry.packageName] ?: return@map entry
                            if (entry.engine == engine) entry else entry.copy(engine = engine)
                        }
                    )
                }
            }
        }
    }

    fun assignProfile(packageName: String, profileId: String?) {
        viewModelScope.launch {
            val saved = mutateStore { current ->
                val assignments = LinkedHashMap(current.assignments)
                if (profileId == null) {
                    assignments.remove(packageName)
                } else {
                    assignments[packageName] = profileId
                }
                current.copy(
                    assignments = assignments,
                    // A single explicit choice replaces the ladder it would otherwise be shadowed
                    // by — "this one profile" and "a rung per tier" are different answers, and
                    // leaving both would let a stale ladder win after the user picked the other.
                    rateAssignments = current.rateAssignments - packageName
                )
            }
            // The collector re-derives every app's label from the new snapshot.
            if (saved) syncXposedConfig()
        }
    }

    /**
     * Force stops [packageName] so the next launch picks up its new spoofing profile.
     *
     * Needs root or Shizuku: `am force-stop` is refused for any package but our own from an
     * unprivileged shell (the same limit `AutoForceStopService` documents), so the refusal is
     * reported instead of pretending the app was stopped. Returns true only when the shell
     * accepted the command, which is what drives the caller's checkmark.
     */
    suspend fun forceStopApp(packageName: String): Boolean {
        if (!shellRunner.hasPrivilege()) {
            _toasts.tryEmit(context.getString(R.string.gt_needs_root_shizuku_close))
            return false
        }
        val result = shellRunner.execSafeResult(*PrivilegeCommands.forceStopArgs(packageName))
        if (result.isSuccess) {
            _toasts.tryEmit(context.getString(R.string.spoof_toast_force_stopped, packageName))
        } else {
            _toasts.tryEmit(
                context.getString(
                    R.string.spoof_error_force_stop,
                    packageName,
                    result.text.ifBlank { "exit ${result.exitCode}" }
                )
            )
        }
        return result.isSuccess
    }

    /**
     * Adds one rung to a package's frame-rate ladder: the profile to show the game when the
     * panel's peak earns [rateHz].
     *
     * No current UI entry point — the App Assignment dialog assigns single profiles only.
     * Kept because ladders stored by older versions keep resolving through
     * `resolveProfileForPackage`, and removing the writers would strand that data with
     * no management path at all.
     *
     * The reference's `rate` can be an array (`[90,120]`) on one model; here that is spelled out
     * as the same profile added at each rate it covers, which the pick rule treats identically.
     * Adding a pair that already exists is a no-op, and the package's plain assignment is cleared
     * because a non-empty ladder owns the package.
     */
    fun assignRateCandidate(packageName: String, profileId: String, rateHz: Int) {
        viewModelScope.launch {
            if (rateHz <= 0) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_rate))
                return@launch
            }
            if (repository.loadData().profiles.none { it.id == profileId }) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_gone))
                return@launch
            }
            val saved = mutateStore { current ->
                val ladder = current.rateAssignments[packageName].orEmpty()
                    .filterNot { it.profileId == profileId && it.rateHz == rateHz } +
                    SpoofRepository.RateCandidate(profileId, rateHz)
                current.copy(
                    rateAssignments = current.rateAssignments + (packageName to ladder),
                    assignments = current.assignments - packageName
                )
            }
            if (saved) syncXposedConfig()
        }
    }

    /** Removes one rung (profile *and* rate identify it); the last rung removes the ladder. */
    fun removeRateCandidate(packageName: String, profileId: String, rateHz: Int) {
        viewModelScope.launch {
            val saved = mutateStore { current ->
                val ladder = current.rateAssignments[packageName].orEmpty()
                    .filterNot { it.profileId == profileId && it.rateHz == rateHz }
                val rateAssignments =
                    if (ladder.isEmpty()) current.rateAssignments - packageName
                    else current.rateAssignments + (packageName to ladder)
                current.copy(rateAssignments = rateAssignments)
            }
            if (saved) syncXposedConfig()
        }
    }

    // --- Global Config ---

    /**
     * The single Safe Mode switch: ON is a full skip (device spoofing and the universal memory
     * hooks are both skipped), OFF is normal spoofing.
     *
     * The retired "keep Android version real" list has no UI any more. A package left in it by an
     * older build still works — the module keeps honouring the list — and is cleared the first
     * time this toggle touches that package, so the two can never disagree and no legacy entry
     * needs a migration.
     */
    fun toggleSafeMode(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            val saved = mutateStore { current ->
                val safePackages = parsePackageList(current.globalProperties[XposedConfig.KEY_SAFE_MODE_PACKAGES]).toMutableSet()

                if (enabled) {
                    safePackages.add(packageName)
                } else {
                    safePackages.remove(packageName)
                }
                // The legacy `version_bypass.packages` list is left exactly as stored: the screen that
                // used to edit it is gone, so touching it here could only delete a value the user has
                // no way to set again. XposedConfig.applyUserLists still honours whatever is stored.
                val globals = LinkedHashMap(current.globalProperties)
                if (safePackages.isEmpty()) {
                    globals.remove(XposedConfig.KEY_SAFE_MODE_PACKAGES)
                } else {
                    globals[XposedConfig.KEY_SAFE_MODE_PACKAGES] = UniversalHookGate.formatSafeModePackages(safePackages)
                }
                current.copy(globalProperties = globals)
            }
            // The list rides inside rendered profiles *and* is published to Settings.Global on its
            // own, so the universal memory hooks can respect it without the module parsing any
            // profile. syncXposedConfig() publishes both; it is the same path this toggle always
            // took, so nothing about the published config is left stale by the rewrite.
            if (saved) syncXposedConfig()
        }
    }

    // --- Legacy / Root Support ---

    /**
     * Writes a flashable Magisk module for [profileId] to the document the user chose through
     * `ActivityResultContracts.CreateDocument`.
     *
     * The module carries the profile's **model identity only** — four `*.model` keys plus the
     * PixelProps game switch — not the profile. See [MagiskModuleBuilder.MODEL_KEYS]: this text goes
     * to `resetprop` before the framework starts, and a device-wide `ro.hardware` or
     * `ro.product.cpu.abi` that disagrees with the real silicon costs a boot rather than a detection.
     * The in-process channels still deliver the whole profile, so nothing the user configured is
     * lost — it is delivered by the path that cannot brick anything.
     *
     * Each refusal is reported rather than swallowed: the old body returned silently when no profile
     * existed, leaving the button looking broken.
     */
    fun generateMagiskModule(profileId: String, destination: Uri) {
        if (_uiState.value.isGeneratingMagisk) return
        // Hard gate on the exact state the Environment Status card shows. It used to run its own
        // shell probe here, which is how a card reading "Xposed is active" and a generator that
        // still wrote a module disagreed. One state, one verdict, no second probe.
        if (_uiState.value.isXposedActive) {
            _toasts.tryEmit(context.getString(R.string.spoof_magisk_xposed_blocked_title))
            return
        }
        _uiState.update { it.copy(isGeneratingMagisk = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Re-read the same published state at the moment of writing: the folder picker
                // gives the user several seconds, and a refresh in that window may have reported
                // Xposed active. No probe of its own — the screen's verdict is the gate.
                if (_uiState.value.isXposedActive) {
                    _toasts.emit(context.getString(R.string.spoof_magisk_xposed_blocked_title))
                    return@launch
                }
                val data = repository.loadData()
                val entry = data.profiles.firstOrNull { it.id == profileId }
                if (entry == null) {
                    _toasts.emit(context.getString(R.string.spoof_error_gone))
                    return@launch
                }

                val rendered = repository.renderConfig(entry.profile, data.globalProperties)
                val spec = MagiskModuleBuilder.ModuleSpec(
                    systemProperties = XposedConfig.filterToSystemProperties(rendered),
                    versionName = BuildConfig.VERSION_NAME,
                    versionCode = BuildConfig.VERSION_CODE,
                    profileName = entry.name,
                    spoofedModel = entry.profile.model,
                    // This app's own APK rides along so the module can restore it after the app is
                    // gone — installed once by service.sh, only when this package is absent. The
                    // builder streams it from disk; a missing file just omits the member, and the
                    // spoofed module itself is still complete.
                    companionApk = ownApkFile()
                )

                val flashed = MagiskModuleBuilder.bootSafeProperties(spec)
                if (flashed.isEmpty()) {
                    // Not a write failure — a profile with no model has nothing this channel can
                    // deliver. Saying so beats a ZIP that flashes cleanly and changes nothing.
                    _toasts.emit(context.getString(R.string.spoof_error_no_model, entry.name))
                    return@launch
                }

                writeModuleToDocument(destination, spec)
                _toasts.emit(context.getString(R.string.spoof_magisk_saved_success))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _toasts.emit(
                    context.getString(
                        R.string.spoof_error_zip,
                        e.message ?: context.getString(R.string.spoof_error_write_failed)
                    )
                )
            } finally {
                _uiState.update { it.copy(isGeneratingMagisk = false) }
            }
        }
    }

    /**
     * This device's own APK file, or null when it is absent — the running `sourceDir` is readable
     * by the app itself on every Android this app supports, so null in practice means a split-APK
     * layout we did not anticipate rather than a permission problem, and the module simply ships
     * without the recovery member. No bytes are read here: the ZIP builder streams the file.
     */
    private fun ownApkFile(): File? = try {
        context.applicationInfo.sourceDir?.let { File(it).takeIf(File::isFile) }
    } catch (_: Exception) {
        null
    }

    /** @throws java.io.IOException when the chosen document could not be written. */
    private fun writeModuleToDocument(uri: Uri, spec: MagiskModuleBuilder.ModuleSpec) {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the selected file for writing")
        out.use { MagiskModuleBuilder.write(it, spec) }
    }

    /**
     * Re-publishes the assignment config after a privilege grant or a failed write.
     *
     * The hooks read Settings.Global, so "publish failed" is only cleared by writing again —
     * refreshing the status card would just re-read the same missing state.
     */
    fun republishConfig() {
        syncXposedConfig()
    }

    /** Asks the su manager for root; the status card's own button, so a refusal is visible. */
    fun requestRoot() {
        // The user may accept the prompt in a manager window; the resume afterwards re-checks fresh.
        freshProbeOnReturn = true
        viewModelScope.launch {
            val granted = shellRunner.requestRootPermission()
            if (!granted) _toasts.tryEmit(context.getString(R.string.core_perm_root_denied))
            refreshStatus(silent = true)
        }
    }

    /** Asks Shizuku for the shell grant, or opens the app when the service is not running. */
    fun requestShizuku() {
        viewModelScope.launch {
            if (shellRunner.isShizukuRunning()) {
                shellRunner.requestShizukuPermission()
            } else {
                openShizukuApp()
            }
            refreshStatus(silent = true)
        }
    }

    /** Opens Shizuku so the user can start the service the spoofing hub reads status from. */
    fun openShizukuApp() {
        val intent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (intent != null) {
            freshProbeOnReturn = true
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                _toasts.tryEmit(context.getString(R.string.onb_settings_unavailable))
            }
        } else {
            _toasts.tryEmit(context.getString(R.string.core_perm_shizuku_not_running))
        }
    }

    fun launchRootManager() {
        val pm = context.packageManager
        val pkgs = arrayOf("com.topjohnwu.magisk", "me.weishu.kernelsu", "me.bmax.apatch")
        val intent = pkgs.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
        if (intent != null) {
            // The grant may have just been toggled in that manager: the resume re-checks fresh.
            freshProbeOnReturn = true
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            _toasts.tryEmit(context.getString(R.string.spoof_error_no_manager))
        }
    }

    /**
     * Relaunches CatSmoker in a fresh process so an Xposed module enabled in the manager
     * is injected into it.
     *
     * The restart used to be handed to an `AlarmManager` alarm that fired 350 ms after this
     * process exited. When the alarm did not fire — exact-alarm throttling, battery saver, a
     * dozing device — the app was simply gone with no relaunch, which is the freeze users
     * reported. The launcher intent is now started directly and the process ends right after:
     * `CLEAR_TASK` drops the old task, so the next launch is a genuinely new process that binds
     * the newly enabled Xposed module.
     *
     * In-flight work is cancelled first: a running status probe or module write would otherwise
     * still be holding a shell job while the process goes away, and a pending su prompt can
     * outlive the activity and block the relaunch behind a dialog nobody can see.
     */
    fun restartApp() {
        // Coroutines first: cancelling them is non-blocking, so it is safe on the UI thread.
        ignoreFailure { viewModelScope.coroutineContext[Job]?.cancelChildren() }
        LocaleHelper.restartApp(
            context = context,
            shellRunner = shellRunner,
            languageRestart = false,
            onLaunchFailed = { _toasts.tryEmit(context.getString(R.string.spoof_error_gone)) },
        )
    }

    /**
     * KernelSU and APatch bind-mount their `su` into an app's namespace when the app process
     * starts. An app-profile or mount-namespace change made in the manager therefore does not
     * reach a process that is already running, and a fresh probe in that process honestly still
     * answers "denied". Naming the restart is the useful answer; presenting the old verdict as
     * final is not.
     */
    private fun needsRestartForPrivilegeProfile(): Boolean {
        val pm = context.packageManager
        return listOf("me.weishu.kernelsu", "me.bmax.apatch").any { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    /**
     * Opens the installed Xposed manager (Vector first, then LSPosed), which is where
     * this module is enabled and scoped.
     *
     * Spoofing needs a framework manager, not a root manager, so this is a separate
     * entry point from [launchRootManager] - the assignment warning offers exactly this
     * action when the module is not active.
     */
    fun launchXposedManager() {
        val pm = context.packageManager
        // Known manager packages, most specific first. Vector (the Matrix fork of LSPosed) and
        // LSPosed are what this module ships against; the EdXposed/classic installers are kept so
        // an older framework still resolves instead of falling through to the toast.
        val known = arrayOf(
            "org.matrix.vector.manager",
            "org.lsposed.manager",
            "io.github.lsposed.manager",
            "org.meowcat.edxposed.manager",
            "de.robv.android.xposed.installer"
        )
        val intent = known.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
            ?: findXposedManagerByName(pm)
        if (intent != null) {
            // The module row may have just been toggled in that manager: the resume re-checks.
            freshProbeOnReturn = true
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                // Manager present but not launchable (disabled/removed between the lookup and the
                // launch): the toast is the same fallback as no manager at all.
                _toasts.tryEmit(context.getString(R.string.spoof_error_no_xposed_manager))
            }
        } else {
            _toasts.tryEmit(context.getString(R.string.spoof_error_no_xposed_manager))
        }
    }

    /**
     * Last-resort lookup: the installed packages whose name says "Xposed framework manager".
     *
     * A fork that renamed its package (or a manager installed under a vendor build) would miss
     * the curated list above, so the framework managers already known to the device are scanned
     * once and the first launchable one wins. Returns null rather than guessing at an unrelated
     * app: opening the wrong package would be worse than saying no manager was found.
     */
    private fun findXposedManagerByName(pm: android.content.pm.PackageManager): Intent? {
        val installed = runCatching {
            pm.getInstalledApplications(0).map { it.packageName }
        }.getOrDefault(emptyList())
        val candidates = installed.filter { pkg ->
            (pkg.contains("xposed", ignoreCase = true) ||
                pkg.contains("lsposed", ignoreCase = true) ||
                pkg.contains("vector.manager", ignoreCase = true)) &&
                pkg != context.packageName
        }.sortedBy { it.length }
        return candidates.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
    }

    /**
     * Switches the universal Unity FPS uncap on or off.
     *
     * The app-side preference is the UI's source of truth and lands first, then the
     * `Settings.Global` flag the module reads from inside every game process. A publish that
     * cannot land is reported instead of leaving a switch that looks on while no game sees it,
     * and running targets are told to reload either way.
     */
    fun setUnityFpsEnabled(enabled: Boolean) {
        hookPrefs.edit(commit = true) { putBoolean(MemoryHooks.PREF_UNITY_FPS_ENABLED, enabled) }
        _uiState.update { it.copy(unityFpsEnabled = enabled) }
        publishUnityFps(target = null, enabled = if (enabled) "1" else "0", key = MemoryHooks.UNITY_FPS_ENABLED_KEY)
    }

    /**
     * Picks the cap the universal Unity hook raises to. Only a value from
     * [MemoryHooks.UNITY_FPS_TARGETS] is accepted; anything else keeps the current cap.
     */
    fun setUnityFpsTarget(targetFps: Int) {
        val target = MemoryHooks.normalizeUnityFpsTarget(targetFps)
        hookPrefs.edit(commit = true) { putInt(MemoryHooks.PREF_UNITY_FPS_TARGET, target) }
        _uiState.update { it.copy(unityFpsTarget = target) }
        publishUnityFps(target = target, enabled = null, key = MemoryHooks.UNITY_FPS_TARGET_KEY)
    }

    /**
     * Switches the Unreal Tencent GPM/PerfSight tier unlock on or off.
     *
     * Same channel as the Unity switch: the app-side preference is the UI's source of truth and
     * lands first, then the `Settings.Global` flag the module reads inside every game process.
     */
    fun setUnrealHookEnabled(enabled: Boolean) {
        hookPrefs.edit(commit = true) { putBoolean(MemoryHooks.PREF_UNREAL_HOOK_ENABLED, enabled) }
        _uiState.update { it.copy(unrealHookEnabled = enabled) }
        publishMemoryFlag(MemoryHooks.UNREAL_HOOK_ENABLED_KEY, if (enabled) "1" else "0")
    }

    /** Writes one of the two universal Unity FPS flags to `Settings.Global` and pokes targets. */
    private fun publishUnityFps(target: Int?, enabled: String?, key: String) {
        val value = enabled ?: target?.toString() ?: return
        publishMemoryFlag(key, value)
    }

    /**
     * Publishes one memory-hook flag to `Settings.Global`, ensures the Safe Mode package list is
     * synced too (in case it predated this build), verifies the write landed, and tells every
     * running target to reload.
     */
    private fun publishMemoryFlag(key: String, value: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = shellRunner.execSafeResult("settings", "put", "global", key, value)
            val landed = result.isSuccess && runCatching {
                android.provider.Settings.Global.getString(context.contentResolver, key)
            }.getOrNull() == value
            if (!landed) {
                _toasts.tryEmit(context.getString(R.string.spoof_hook_publish_failed))
            } else if (shellRunner.hasPrivilege()) {
                val safeRaw = repository.loadData().globalProperties[XposedConfig.KEY_SAFE_MODE_PACKAGES]
                putGlobalSafeModePackages(safeRaw)
            }
            context.sendBroadcast(Intent(XposedConfig.ACTION_CONFIG_CHANGED))
        }
    }

    /**
     * Mirrors the current assignments into Settings.Global and tells running targets to reload.
     *
     * [com.catsmoker.app.system.config.SpoofConfigProvider] is the primary channel, but
     * package-visibility filtering hides our authority from most apps on API 30+, so the Xposed
     * module needs a copy it can read without touching us. Writing there needs shell rights —
     * Shizuku is enough, root is not required.
     */
    private fun syncXposedConfig() {
        viewModelScope.launch(Dispatchers.IO) {
            val data = repository.loadData()

            // Per-package sections: this is what makes an assignment actually reach the hooks.
            // Ladder packages resolve through the same picker the provider uses, against the peak
            // measured now — the config a rung's profile renders to must be the one the panel
            // earned at the moment of publishing, not a winner frozen earlier.
            val panelPeakHz = displayRefreshRate.getMaxHardwareRefreshRate()
            // Vulkan keys are only useful when Vulkan is the live graphics API; publishing them
            // on a GLES-only device creates a model/GPU disagreement that anti-cheat readers
            // can spot (see F-04 in the audit report).
            val vulkanLive = graphicsApi.isVulkanLive()
            // Track whether any configured profile carries Vulkan keys, before stripping:
            // the toast needs to tell the user their Vulkan keys were dropped.
            val vulkanKeysConfigured = (data.assignments.keys + data.rateAssignments.keys).mapNotNull { packageName ->
                SpoofRepository.resolveProfileForPackage(data, packageName, panelPeakHz)
            }.any { profile ->
                repository.renderConfig(profile, data.globalProperties).let { hasVulkanKeys(it) }
            }
            val packageConfigs = (data.assignments.keys + data.rateAssignments.keys).mapNotNull { packageName ->
                val profile = SpoofRepository.resolveProfileForPackage(data, packageName, panelPeakHz)
                    ?: return@mapNotNull null
                var config = repository.renderConfig(profile, data.globalProperties)
                if (vulkanLive == false) {
                    config = stripVulkanKeys(config)
                }
                packageName to config
            }.toMap()
            val sections = XposedConfig.renderSections(packageConfigs)

            // The single-profile fallback can only hold one, so prefer one the user assigned
            // over whichever profile happens to sit first in the list.
            val assignedId = data.assignments.values.firstOrNull()
            val fallbackProfile = data.profiles.firstOrNull { it.id == assignedId }?.profile
                ?: data.profiles.firstOrNull()?.profile
            var rendered = fallbackProfile?.let { repository.renderConfig(it, data.globalProperties) }
            if (vulkanLive == false) {
                rendered = rendered?.let { stripVulkanKeys(it) }
            }

            if (rendered != null) writeStringToBoth(XposedConfig.KEY_DEVICE_PROPS, rendered)

            val safeModeRaw = data.globalProperties[XposedConfig.KEY_SAFE_MODE_PACKAGES]
            if (shellRunner.hasPrivilege()) {
                var allLanded = putGlobalBase64(XposedConfig.KEY_GLOBAL_PROFILES_B64, sections)
                // The legacy channel's target list stays assignment-only on purpose: that channel
                // carries one profile for every listed package, so a ladder package listed here
                // would receive some other package's winner instead of its own section above.
                allLanded = putGlobalBase64(
                    XposedConfig.KEY_GLOBAL_TARGET_PACKAGES_B64,
                    data.assignments.keys.joinToString("\n")
                ) && allLanded
                if (rendered != null) {
                    allLanded = putGlobalBase64(XposedConfig.KEY_GLOBAL_DEVICE_PROPS_B64, rendered) && allLanded
                }
                allLanded = putGlobalSafeModePackages(safeModeRaw) && allLanded
                // The published state is the writes that actually landed, never the attempt.
                _uiState.update {
                    it.copy(
                        configPublishStatus = if (allLanded) ConfigPublishStatus.PUBLISHED
                        else ConfigPublishStatus.FAILED
                    )
                }
                // repository.save() already broadcast, but that was before these writes landed.
                context.sendBroadcast(Intent(XposedConfig.ACTION_CONFIG_CHANGED))
            } else if (sections.isNotEmpty() || !safeModeRaw.isNullOrBlank()) {
                // Assignments or Safe Mode entries exist but no privilege channel can publish them:
                // hooks in target apps will never receive the config or exclusion list.
                _uiState.update { it.copy(configPublishStatus = ConfigPublishStatus.NO_PRIVILEGE) }
                _toasts.tryEmit(context.getString(R.string.spoof_error_privilege_required))
            }
            // Warn when Vulkan keys were configured but Vulkan is not the live API: they were
            // stripped from the published config, so nothing will read them in target apps.
            if (vulkanLive == false && vulkanKeysConfigured) {
                _toasts.tryEmit(context.getString(R.string.spoof_error_vulkan_not_live))
            }
        }
    }

    /** Whether a rendered `key=value` config carries any Vulkan spoof keys. */
    private fun hasVulkanKeys(rendered: String): Boolean =
        XposedConfig.parseDeviceProps(rendered).keys.any { XposedConfig.isVulkanKey(it) }

    /** Returns [rendered] with Vulkan keys removed, or the input unchanged when it has none. */
    private fun stripVulkanKeys(rendered: String): String {
        val props = XposedConfig.parseDeviceProps(rendered)
        val stripped = props.filterKeys { !XposedConfig.isVulkanKey(it) }
        if (stripped.size == props.size) return rendered
        return stripped.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }

    /**
     * @return true only when the value is actually readable back from Settings.Global.
     *
     * The exit code alone is not evidence: `settings put` returns 0 for a namespace that refuses
     * the write, and "published" is exactly the claim this status exists to stop making on a
     * write that never landed. The same key is read by the hooks and by XposedModule, so a
     * successful read-back is the same view of the setting they will get.
     */
    /**
     * Publishes the sanitized Safe Mode package list to `Settings.Global` as plain CSV (or deletes
     * the key when empty), skipping the shell write if the live global already matches.
     */
    private suspend fun putGlobalSafeModePackages(raw: String?): Boolean {
        val key = XposedConfig.KEY_GLOBAL_SAFE_MODE_PACKAGES
        val formatted = UniversalHookGate.formatSafeModePackages(
            UniversalHookGate.parseSafeModePackages(raw)
        )
        val current = runCatching {
            android.provider.Settings.Global.getString(context.contentResolver, key)
        }.getOrNull()
        if (formatted.isEmpty()) {
            if (current.isNullOrEmpty()) return true
            val result = shellRunner.execSafeResult("settings", "delete", "global", key)
            val cleared = result.isSuccess && runCatching {
                android.provider.Settings.Global.getString(context.contentResolver, key)
            }.getOrNull().isNullOrEmpty()
            if (!cleared) _toasts.tryEmit(context.getString(R.string.spoof_error_publish, key))
            return cleared
        }
        if (current == formatted) return true
        val result = shellRunner.execSafeResult("settings", "put", "global", key, formatted)
        val stored = if (result.isSuccess) {
            runCatching { android.provider.Settings.Global.getString(context.contentResolver, key) }.getOrNull()
        } else null
        val landed = result.isSuccess && stored == formatted
        if (!landed) _toasts.tryEmit(context.getString(R.string.spoof_error_publish, key))
        return landed
    }

    private suspend fun putGlobalBase64(key: String, value: String): Boolean {
        val encoded = Base64.encodeToString(value.toByteArray(), Base64.NO_WRAP)
        val result = shellRunner.execSafeResult("settings", "put", "global", key, encoded)
        val stored = if (result.isSuccess) {
            runCatching { android.provider.Settings.Global.getString(context.contentResolver, key) }.getOrNull()
        } else null
        val landed = result.isSuccess && stored == encoded
        if (!landed) _toasts.tryEmit(context.getString(R.string.spoof_error_publish, key))
        return landed
    }

    private fun writeStringToBoth(k: String, v: String) {
        userPrefs.edit(commit = true) { putString(k, v) }
        devicePrefs.edit(commit = true) { putString(k, v) }
    }

    /**
     * The hooks read their configuration from `Settings.Global`, not from this file, so the
     * preferences never need world access. `MODE_WORLD_READABLE` has thrown since targetSdk 24 —
     * this app targets 37 — which made the old try/catch a no-op; private mode is the only mode this
     * file has ever actually used in production.
     */
    private fun openXposedPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(XposedConfig.PREFS_NAME, Context.MODE_PRIVATE)
}
