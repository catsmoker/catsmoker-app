package com.catsmoker.app.screens.spoofing.state

import com.catsmoker.app.BuildConfig

import com.catsmoker.app.R

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.display.DisplayRefreshRateProvider
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.mode.PrivilegeCommands
import com.catsmoker.app.screens.spoofing.components.SpoofProfileSharing
import com.catsmoker.app.screens.spoofing.data.device.GraphicsApiDetector
import com.catsmoker.app.screens.spoofing.data.model.DevicePreset
import com.catsmoker.app.screens.spoofing.data.model.DeviceProfile
import com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository
import com.catsmoker.app.screens.spoofing.hooks.XposedConfig
import com.catsmoker.app.screens.spoofing.tools.MagiskModuleBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
        val assignedProfileName: String? = null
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
        /** Packages that keep the real Android version while everything else stays spoofed. */
        val versionBypassPackages: Set<String> = emptySet(),
        val applyScreenMetrics: Boolean = false
    )

    /** Where the last config publish ended. [IDLE] = nothing published yet this process. */
    enum class ConfigPublishStatus { IDLE, PUBLISHED, NO_PRIVILEGE, FAILED }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    private val deviceContext by lazy { context.createDeviceProtectedStorageContext() }
    private val userPrefs by lazy { openXposedPrefs(context) }
    private val devicePrefs by lazy { openXposedPrefs(deviceContext) }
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
            it.copy(inventoryConsent = GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY))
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
                        versionBypassPackages = parsePackageList(
                            data.globalProperties[XposedConfig.KEY_VERSION_BYPASS_PACKAGES]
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

    /** Both per-package lists split the same way the reference does, so either side writes identically. */
    private fun parsePackageList(raw: String?): Set<String> =
        raw?.split(',', '\n')?.map(String::trim)?.filter(String::isNotEmpty)?.toSet() ?: emptySet()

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
        viewModelScope.launch(Dispatchers.IO) {
            // The probe replaces the shell, so the read has to wait for this exact verdict.
            shellRunner.refreshRootPermission().await()
            val rooted = shellRunner.isRootAvailable()
            val rootProviders = if (rooted) probeRootProviders() else emptySet()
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
            var evidence = probeVectorEvidence(rooted, heartbeatFresh)
            val magiskStatus = probeMagiskModuleStatus(rooted)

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
                    evidence = probeVectorEvidence(rooted, heartbeatFresh)
                    conflictResolutionFailed = evidence.moduleEnabled != false
                } else {
                    conflictResolutionFailed = true
                }
            }
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        isRooted = rooted,
                        rootProviders = rootProviders,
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
                val message = when {
                    disabledVector && !conflictResolutionFailed ->
                        context.getString(R.string.spoof_method_conflict_disabled)
                    conflictResolutionFailed ->
                        context.getString(R.string.spoof_method_conflict_disable_failed)
                    silent -> null
                    rooted -> context.getString(R.string.spoof_root_available)
                    else -> context.getString(R.string.spoof_root_unavailable)
                }
                if (message != null) _toasts.tryEmit(message)
            }
        }
    }

    /**
     * Reads provider signals and lets [RootProviderDetector] name the active root.
     *
     * Version commands are tried first at their PATH name and then at the private data-dir
     * path because Magisk's binary is not always exported to a `su` shell; manager packages
     * are used only together with the provider's own directory, so a leftover manager APK
     * cannot be mistaken for the provider that currently grants root.
     */
    private suspend fun probeRootProviders(): Set<RootProvider> {
        val pm = context.packageManager
        fun installed(pkg: String): Boolean = try {
            pm.getPackageInfo(pkg, 0) != null
        } catch (_: Exception) {
            false
        }
        suspend fun version(commands: List<List<String>>): Boolean = commands.any { command ->
            val result = shellRunner.execSafeResult(*command.toTypedArray())
            result.isSuccess && result.stdout.isNotBlank()
        }
        suspend fun exists(path: String): Boolean =
            shellRunner.execSafeResult("test", "-d", path).isSuccess

        return RootProviderDetector.detect(
            RootProviderSignals(
                magiskVersion = version(
                    listOf(
                        listOf("magisk", "-V"),
                        listOf("/data/adb/magisk/magisk", "-V")
                    )
                ),
                magiskDir = exists("/data/adb/magisk"),
                magiskManager = installed("com.topjohnwu.magisk"),
                kernelsuVersion = version(
                    listOf(
                        listOf("ksud", "-V"),
                        listOf("/data/adb/ksud", "-V")
                    )
                ),
                kernelsuDir = exists("/data/adb/ksu") || exists("/data/adb/ksud"),
                kernelsuManager = installed("me.weishu.kernelsu"),
                apatchVersion = version(
                    listOf(
                        listOf("apd", "-V"),
                        listOf("/data/adb/apd", "-V")
                    )
                ),
                apatchDir = exists("/data/adb/ap") || exists("/data/adb/apd"),
                apatchManager = installed("me.bmax.apatch")
            )
        )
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
     * Reads Vector activation evidence without touching anything.
     *
     * Only root can see the daemon (`/data/adb` is root-only, and Vector's CLI lives
     * there), so without root every field stays unknown and the heartbeat remains the
     * only signal. With root, four read-only CLI calls separate "enabled in the manager"
     * (`modules ls`) from "the daemon will inject us" (`scope ls`) from "the daemon did
     * load us and our hooks ran" (`log cat`). The log grep keeps the daemon's full log
     * off the binder — only our own TAG lines travel back.
     */
    private suspend fun probeVectorEvidence(
        rooted: Boolean,
        heartbeatFresh: Boolean
    ): VectorActivation.Evidence {
        if (!rooted) return VectorActivation.Evidence(heartbeatFresh = heartbeatFresh)
        val cliExists = shellRunner.execSafeResult("test", "-x", VectorActivation.CLI_PATH).isSuccess
        if (!cliExists) {
            // No Vector CLI says nothing about LSPosed, which has no such CLI but does load
            // this module. The probe stays UNKNOWN; the heartbeat/log proof above still
            // decides ACTIVE. Reporting ABSENT here turned "no Vector" into "no framework",
            // which is false on every LSPosed install.
            return VectorActivation.Evidence(heartbeatFresh = heartbeatFresh)
        }
        val own = context.packageName
        val version = VectorActivation.parseFrameworkVersion(
            shellRunner.execSafeResult(VectorActivation.CLI_PATH, "status").stdout
        )
        val enabled = VectorActivation.parseModulesLs(
            shellRunner.execSafeResult(VectorActivation.CLI_PATH, "modules", "ls").stdout, own
        )
        val scope = VectorActivation.parseScopeLs(
            shellRunner.execSafeResult(VectorActivation.CLI_PATH, "scope", "ls", own).stdout
        )
        // Static patterns, static path: the only grep in the codebase, bounded to our
        // own TAG plus our own module-load lines, so a long daemon log never crosses
        // the shell channel whole. (OWN_PACKAGE is a compile-time constant.)
        val log = VectorActivation.parseLogCat(
            shellRunner.execResult(
                "${VectorActivation.CLI_PATH} log cat | grep -F -e 'CatsmokerLSP' " +
                    "-e 'Loading legacy module ${VectorActivation.OWN_PACKAGE}'"
            ).stdout,
            // Only loads from this base.apk count. The daemon log survives reinstalls
            // and updates, so an old line from a previous install would otherwise keep
            // the card claiming a load that this installation never had.
            currentApkPath = context.packageCodePath
        )
        // Name the target processes behind the load UIDs (own UID excluded — an
        // own-process load is heartbeat-class evidence, reported separately).
        // `pm list packages --uid` is read-only; an unreadable UID is skipped, never
        // guessed.
        val ownUid = context.applicationInfo.uid
        val loadedTargets = log.loadUids
            .filter { it != ownUid }
            .flatMapTo(LinkedHashSet()) { uid ->
                VectorActivation.parseUidPackages(
                    shellRunner.execSafeResult("pm", "list", "packages", "--uid", uid.toString()).stdout
                )
            }
        return VectorActivation.Evidence(
            framework = VectorActivation.Framework.VECTOR,
            frameworkVersion = version,
            moduleEnabled = enabled,
            scopePackages = scope,
            selfInScope = scope?.contains(own) == true,
            heartbeatFresh = heartbeatFresh,
            logOwnLoad = log.ownLoad,
            loadUids = log.loadUids,
            loadedTargets = loadedTargets,
            logSpoofTargets = log.spoofTargets
        )
    }

    /**
     * Reads the generated Magisk module's on-device state without touching it.
     *
     * `/data/adb` is root-only, so without privilege the answer is honestly
     * UNKNOWN (a blind read would report Absent on every non-rooted phone that
     * never had the module — indistinguishable from a real absence, so it must
     * not be claimed). A present directory with Magisk's own `disable` flag is
     * inert rather than active.
     */
    private suspend fun probeMagiskModuleStatus(hasPrivilege: Boolean): SpoofMethodConflict.MagiskModuleStatus {
        if (!hasPrivilege) return SpoofMethodConflict.MagiskModuleStatus.UNKNOWN
        val dir = "/data/adb/modules/${MagiskModuleBuilder.MODULE_ID}"
        val dirExists = shellRunner.execSafeResult("test", "-d", dir).isSuccess
        if (!dirExists) return SpoofMethodConflict.MagiskModuleStatus.ABSENT
        val disabled = shellRunner.execSafeResult("test", "-e", "$dir/disable").isSuccess
        return SpoofMethodConflict.parseMagiskModuleStatus(
            hasPrivilege = true, dirExists = true, disableExists = disabled
        )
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

    fun toggleSafeMode(packageName: String, enabled: Boolean) =
        toggleGlobalPackageList(XposedConfig.KEY_SAFE_MODE_PACKAGES, packageName, enabled)

    /**
     * Packages that keep the real Android version while the rest of the profile stays spoofed
     * (M113). Independent of safe mode; when both list a package the module resolves safe mode
     * first, and the screen text states that precedence.
     */
    fun toggleVersionBypass(packageName: String, enabled: Boolean) =
        toggleGlobalPackageList(XposedConfig.KEY_VERSION_BYPASS_PACKAGES, packageName, enabled)

    /** One package list lives under one `globalProperties` key; both toggles share this writer. */
    private fun toggleGlobalPackageList(key: String, packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            val saved = mutateStore { current ->
                val packages = parsePackageList(current.globalProperties[key]).toMutableSet()

                if (enabled) packages.add(packageName) else packages.remove(packageName)

                val globals = LinkedHashMap(current.globalProperties)
                // Dropping the key when nothing is listed keeps the rendered config clean, the same
                // way the reference's updateSafeModePackages does.
                if (packages.isEmpty()) {
                    globals.remove(key)
                } else {
                    globals[key] = packages.joinToString(",")
                }
                current.copy(globalProperties = globals)
            }
            // Both lists ride along inside every rendered profile, so the hooks need the republish.
            if (saved) syncXposedConfig()
        }
    }

    // --- Legacy / Root Support ---

    /**
     * Exports the first stored profile as a flashable Magisk module.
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
    fun installBundledMagiskZip() {
        if (_uiState.value.isGeneratingMagisk) return
        _uiState.update { it.copy(isGeneratingMagisk = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = repository.loadData()
                val entry = data.profiles.firstOrNull()
                if (entry == null) {
                    _toasts.emit(context.getString(R.string.spoof_error_no_profile))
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
                    // gone — installed once by service.sh, only when this package is absent. A read
                    // failure just omits the member; the spoofed module itself is still complete.
                    companionApk = readOwnApk()
                )

                val flashed = MagiskModuleBuilder.bootSafeProperties(spec)
                if (flashed.isEmpty()) {
                    // Not a write failure — a profile with no model has nothing this channel can
                    // deliver. Saying so beats a ZIP that flashes cleanly and changes nothing.
                    _toasts.emit(context.getString(R.string.spoof_error_no_model, entry.name))
                    return@launch
                }

                saveModuleToDownloads(spec)
                // The held-back count is named here as well as in the installer banner: a
                // five-property module reads as broken unless the omission is stated as a choice,
                // and a user may never read the banner as carefully as a toast they asked for.
                val held = MagiskModuleBuilder.omittedKeys(spec).size
                val caveat = if (held == 0) "" else
                    context.resources.getQuantityString(R.plurals.spoof_magisk_held, held, held)
                // Same for the bundled APK: its size is the reason a user might not want it, so the
                // toast says it is there rather than letting the ZIP quietly double.
                val bundled = if (spec.companionApk != null) context.getString(R.string.spoof_magisk_bundled) else ""
                _toasts.emit(
                    context.resources.getQuantityString(
                        R.plurals.spoof_magisk_saved,
                        flashed.size,
                        entry.name,
                        flashed.size,
                        caveat,
                        bundled
                    )
                )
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
     * This device's own APK, or null when it cannot be read — the running `sourceDir` is readable by
     * the app itself on every Android this app supports, so null in practice means a split-APK
     * layout we did not anticipate rather than a permission problem, and the module simply ships
     * without the recovery member.
     */
    private fun readOwnApk(): ByteArray? = try {
        context.applicationInfo.sourceDir?.let { File(it).readBytes() }
    } catch (_: Exception) {
        null
    }

    /** @throws java.io.IOException when Downloads could not be written, so the caller can report it. */
    private fun saveModuleToDownloads(spec: MagiskModuleBuilder.ModuleSpec) {
        val name = "catsmoker_spoof_magisk.zip"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw IOException("MediaStore refused a Downloads entry")
            context.contentResolver.openOutputStream(uri).use { out ->
                MagiskModuleBuilder.write(
                    out ?: throw IOException("Could not open $name for writing"),
                    spec
                )
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            FileOutputStream(File(dir, name)).use { out -> MagiskModuleBuilder.write(out, spec) }
        }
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
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            _toasts.tryEmit(context.getString(R.string.spoof_error_no_manager))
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
        val pkgs = arrayOf("org.matrix.vector.manager", "org.lsposed.manager")
        val intent = pkgs.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            _toasts.tryEmit(context.getString(R.string.spoof_error_no_manager))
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
                // The published state is the writes that actually landed, never the attempt.
                _uiState.update {
                    it.copy(
                        configPublishStatus = if (allLanded) ConfigPublishStatus.PUBLISHED
                        else ConfigPublishStatus.FAILED
                    )
                }
                // repository.save() already broadcast, but that was before these writes landed.
                context.sendBroadcast(Intent(XposedConfig.ACTION_CONFIG_CHANGED))
            } else if (sections.isNotEmpty()) {
                // Assignments exist but no privilege channel can publish them: hooks in target
                // apps will never receive the config, so spoofing silently does nothing. Tell
                // the user instead of leaving them to wonder (see F-01 in the audit report).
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
