package com.catsmoker.app.screens.gaming

import com.catsmoker.app.screens.gaming.mode.GamingModeService

import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.graphics.DisplayOverrideCommands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.format.formatBytes
import com.catsmoker.app.platform.display.DisplayMetricsProvider
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.PermissionManager
import com.catsmoker.app.platform.permissions.RequirementRules
import com.catsmoker.app.application.distribution.VariantCapabilities
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.GameInfo
import com.catsmoker.app.screens.gaming.apps.AutoForceStopService
import com.catsmoker.app.screens.gaming.apps.SuspendExemptStore
import com.catsmoker.app.screens.gaming.apps.SuspendListStore
import com.catsmoker.app.screens.gaming.audio.AudioBoostController
import com.catsmoker.app.screens.gaming.cleaning.CleanerPatternStore
import com.catsmoker.app.screens.gaming.cleaning.CleanerScheduleStore
import com.catsmoker.app.screens.gaming.cleaning.CleanerSweepScheduler
import com.catsmoker.app.screens.gaming.cleaning.CleaningFeature
import com.catsmoker.app.screens.gaming.compilation.CompileScope
import com.catsmoker.app.screens.gaming.compilation.CompileScopes
import com.catsmoker.app.screens.gaming.compilation.CompileTarget
import com.catsmoker.app.screens.gaming.compilation.AppBoosterService
import com.catsmoker.app.screens.gaming.compilation.DexoptScheduleStore
import com.catsmoker.app.screens.gaming.compilation.DexoptSweepScheduler
import com.catsmoker.app.screens.gaming.crosshair.CrosshairOverlayService
import com.catsmoker.app.screens.gaming.crosshair.CrosshairPositionStore
import com.catsmoker.app.screens.gaming.glyph.GlyphController
import com.catsmoker.app.screens.gaming.glyph.GlyphSyncStore
import com.catsmoker.app.screens.gaming.graphics.AngleDriverOptions
import com.catsmoker.app.screens.gaming.graphics.AnimationScaleKind
import com.catsmoker.app.screens.gaming.graphics.GameDeveloperOptions
import com.catsmoker.app.screens.gaming.mode.GameSessionManager
import com.catsmoker.app.screens.gaming.mode.GameSessionService
import com.catsmoker.app.screens.gaming.mode.GamingEngine
import com.catsmoker.app.screens.gaming.mode.GamingModeAdvancedStore
import com.catsmoker.app.screens.gaming.mode.GamingModeJobRunner
import com.catsmoker.app.screens.gaming.mode.GamingModeProgress
import com.catsmoker.app.screens.gaming.mode.GamingModeRestoreResult
import com.catsmoker.app.screens.gaming.mode.GamingModeState
import com.catsmoker.app.screens.gaming.mode.StorageTrim
import com.catsmoker.app.screens.gaming.mode.SuspensionRescueDialogState
import com.catsmoker.app.screens.gaming.mode.SuspensionRescueResult
import com.catsmoker.app.screens.gaming.network.BackgroundDataRestrictor
import com.catsmoker.app.screens.gaming.network.DnsFeature
import com.catsmoker.app.screens.gaming.network.PingParser
import com.catsmoker.app.screens.gaming.performanceoverlay.PerformanceOverlayPositionStore
import com.catsmoker.app.screens.gaming.performanceoverlay.PerformanceOverlayService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import com.catsmoker.app.screens.gaming.graphics.GameInterventions
import com.catsmoker.app.screens.gaming.graphics.ResolutionMode
import com.catsmoker.app.screens.gaming.mode.PointerSpeed
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_RES_LOG_ENTRIES = 50

/** Appends one resolution log line and keeps only the newest [limit] entries. */
internal fun appendResLog(
    current: List<String>,
    entry: String,
    limit: Int = MAX_RES_LOG_ENTRIES
): List<String> = (current + entry).takeLast(limit.coerceAtLeast(0))

@HiltViewModel
class GamingToolsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gamingEngine: GamingEngine,
    private val gamingModeJobs: GamingModeJobRunner,
    private val gameAutomation: com.catsmoker.app.screens.gaming.automation.GameAutomation,
    private val gameSessionManager: GameSessionManager,
    private val shellRunner: ShellRunner,
    private val permissions: PermissionManager,
    private val gameDeveloperOptions: GameDeveloperOptions,
    private val angleDriverOptions: AngleDriverOptions,
    private val audioBoostController: AudioBoostController,
    private val suspendListStore: SuspendListStore,
    private val suspendExemptStore: SuspendExemptStore,
    private val crosshairPositionStore: CrosshairPositionStore,
    private val performanceOverlayPositionStore: PerformanceOverlayPositionStore,
    private val cleanerPatternStore: CleanerPatternStore,
    private val backgroundDataRestrictor: BackgroundDataRestrictor,
    private val dnsFeature: DnsFeature,
    /** Shared with spoof profiles so both features quote the same display numbers. */
    private val displayMetrics: DisplayMetricsProvider,
    private val dexoptScheduleStore: DexoptScheduleStore,
    private val dexoptSweepScheduler: DexoptSweepScheduler,
    private val cleanerScheduleStore: CleanerScheduleStore,
    private val cleanerSweepScheduler: CleanerSweepScheduler,
    private val glyphController: GlyphController,
    private val glyphSyncStore: GlyphSyncStore,
    /** Remembers whether the Gaming Mode card's Advanced group is open. */
    private val gamingModeAdvancedStore: GamingModeAdvancedStore,
    private val gameSettingsStore: GameSettingsStore
) : ViewModel() {

    /**
     * The process-scoped boost/EQ effect owner, surfaced to the audio card so the 10-band EQ
     * reads and writes the same instance the boost slider drives. Not created per screen: the
     * effect sits on the global mix and must outlive navigation.
     */
    val audioEffects: AudioBoostController get() = audioBoostController

    data class UiState(
        val isRooted: Boolean = false,
        val isShizukuActive: Boolean = false,
        val authorizedShizukuUid: Int? = null,
        /**
         * Whether `Settings.Global` can be written at all — root, Shizuku, or a granted
         * `WRITE_SECURE_SETTINGS`. The last one works without either privileged channel, so gating
         * the animation scales on root/Shizuku alone would hide a control that does work.
         */
        val canWriteGlobalSettings: Boolean = false,
        val isOverlayRunning: Boolean = false,
        /**
         * True while the performance readout is accepting touches so it can be dragged.
         *
         * Surfaced because it is not a cosmetic state: in this mode the readout takes the taps
         * that would otherwise reach the game, so the UI has to say it is on and offer the way out.
         */
        val isOverlayMoveMode: Boolean = false,
        /** True when the readout sits somewhere other than the default corner, so a reset is worth offering. */
        val isOverlayMoved: Boolean = false,
        val isCrosshairRunning: Boolean = false,
        /**
         * True while the crosshair overlay is accepting touches so it can be dragged.
         *
         * Surfaced because it is not a cosmetic state: in this mode the overlay takes the taps that
         * would otherwise reach the game, so the UI has to say it is on and offer the way out.
         */
        val isCrosshairMoveMode: Boolean = false,
        /** True when the crosshair sits somewhere other than centre, so a re-centre is worth offering. */
        val isCrosshairOffCentre: Boolean = false,
        /**
         * The real network-policy state read from `cmd netpolicy`, or null before the first read.
         * Every field inside it can itself be null when the device would not report that part.
         */
        val backgroundDataStatus: BackgroundDataRestrictor.Status? = null,
        /** True while a `cmd netpolicy` write is in flight, so the switch cannot be double-driven. */
        val isChangingBackgroundData: Boolean = false,
        /** Whether this app is the one holding the restriction on, per its own record. */
        val backgroundDataEngaged: Boolean = false,
        /**
         * The real Private DNS configuration read from the device, or null before the first read.
         * Includes the resolvers the active network is actually using, which is the only honest
         * evidence that a change took effect.
         */
        val dnsStatus: DnsFeature.Status? = null,
        /** True while a `private_dns_*` write is in flight. */
        val isChangingDns: Boolean = false,
        /**
         * Measured reply ms per provider address, or null per address when it never replied.
         * Null map = never measured; a measured round that answered nothing is an empty map
         * only if every address failed — each address keeps its own null.
         */
        val dnsPingMs: Map<String, Int?>? = null,
        /** True while the provider ping round is running. */
        val isMeasuringDnsPing: Boolean = false,
        val isDndEnabled: Boolean? = null,
        val isChangingDnd: Boolean = false,
        val isBoostingRam: Boolean = false,
        /** Last RAM-boost outcome, exactly as measured. null before the first run. */
        val ramResult: String? = null,
        /** True while `fstrim` is running, so the button cannot be double-driven. */
        val isTrimmingStorage: Boolean = false,
        /** Last trim outcome, exactly as measured. null before the first run. */
        val storageTrimResult: String? = null,
        val isScanningJunk: Boolean = false,
        val isCleaningJunk: Boolean = false,
        val boostLevel: Int = 0,
        /** Whether the DynamicsProcessing boost effect is attached and has control. Null = not attempted yet. */
        val boostSupported: Boolean? = null,
        val audioOutput: String? = null,
        val games: List<GameInfo> = emptyList(),
        val selectedGamePkg: String? = null,
        val allApps: List<GameInfo> = emptyList(),
        val isPickingGame: Boolean = false,
        /** Package with a pre-launch compile in flight, or null when none is running. */
        val optimizingGamePkg: String? = null,
        /**
         * Which set the App Compile card would compile.
         *
         * Three named scopes replaced a two-chip selector that also re-listed every game inside the
         * card: the workspace already has one game picker at the top, and a second list here let the
         * two disagree about which game was meant. [ThisGame] therefore resolves from the profile
         * that is already selected rather than from a choice made twice.
         */
        val compileScope: CompileScope = CompileScope.ThisGame,
        /**
         * Outcome of the last clean, or null when none has run since this screen opened.
         *
         * This replaced a rolling list of log lines rendered in a terminal view: the same measured
         * counts, held as numbers so the card can state the result in one line.
         */
        val cleanResult: CleaningFeature.CleanResult? = null,
        /** Last junk scan, including what it could not reach. null until the first scan runs. */
        val scanReport: CleaningFeature.ScanReport? = null,
        val showAggressiveCleanWarning: Boolean = false,
        /**
         * The user's own keep entries — paths or bare names the scan must never claim. Read at
         * construction so the editor shows the persisted truth rather than a blank it invented.
         */
        val cleanerKeepEntries: Set<String> = emptySet(),
        /** The user's own clean patterns (regex text matched against the whole path). */
        val cleanerCleanPatterns: Set<String> = emptySet(),
        val isAutoForceStopActive: Boolean = false,
        /** The "Usage access" appop the auto force-stop watcher reads foreground apps through. */
        val usageAccess: AccessStatus = AccessStatus.VERIFYING,
        /** Live opt-in for the local app inventory; a schedule without it cannot run. */
        val inventoryConsent: Boolean = false,
        /** Live storage capability for the cleaner (all-files on 11+, legacy below). */
        val storageGranted: Boolean = false,
        /** True once the OS reports notifications off; a foreground service would be silent. */
        val notificationsDenied: Boolean = false,
        /** Whether the automation receiver is exempt from battery optimisation. */
        val batteryExempt: Boolean = false,
        /** Whether the auto game session monitor is armed (service running). */
        val isGameSessionActive: Boolean = false,
        /** Package holding an auto-started session right now, or null when none. */
        val gameSessionPkg: String? = null,
        /**
         * Extra packages frozen at Gaming Mode activation on top of the automatic sweep.
         * Read at construction so the editor shows the persisted truth rather than a blank.
         */
        val extraSuspendPackages: Set<String> = emptySet(),
        /** True while the suspend-list app picker is open. */
        val isPickingSuspendPackage: Boolean = false,
        /**
         * Apps the Gaming Mode suspend sweep must leave running — the user's exception list.
         * Read at construction so the editor shows the persisted truth rather than a blank.
         */
        val suspendExemptPackages: Set<String> = emptySet(),
        /**
         * Picker source for the keep list: the packages the sweep can reach on this device,
         * labelled and iconed. Loaded once at construction so the staged list resolves names,
         * and again whenever the picker opens so an install/uninstall in between shows up.
         */
        val suspendExemptCandidateApps: List<GameInfo> = emptyList(),
        /** True while the keep-list app picker is open. */
        val isPickingSuspendExemptPackage: Boolean = false,
        /**
         * Whether the Gaming Mode card's "Advanced" group (both app pickers) is open. Read at
         * construction from the store, so a restart shows the shape the user left.
         */
        val isGamingModeAdvancedExpanded: Boolean = false,

        // Resolution Changer State
        /**
         * This panel's own resolution and density, or null when the device would not report it.
         * Null must be shown as unavailable — never as zeros.
         */
        val nativeResolution: DisplayMetricsProvider.Snapshot? = null,
        /** Which API or command produced [nativeResolution], so the numbers stay attributable. */
        val resolutionSource: String = "",
        /** The `wm size` / `wm density` override in force, or null when the panel runs natively. */
        val activeOverride: DisplayMetricsProvider.Snapshot? = null,
        val resolutionStateVerified: Boolean = false,
        /**
         * Native or Custom: the resolution card's only two modes.
         *
         * A mode plus a percentage replaces the old fixed list of downscales, which offered five
         * ways to say "smaller" and made "back to the panel's own size" indistinguishable from
         * "scale to 100 %".
         */
        val resolutionMode: ResolutionMode = ResolutionMode.Native,
        /** Scale on the Custom slider, in whole percent. Ignored in Native. */
        val resolutionPercent: Int = 100,
        /**
         * Lowest percentage this panel can actually take, derived from [DisplayMetricsProvider]
         * own limits rather than hard-coded, so the slider never offers a size that would be
         * refused on a small screen.
         */
        val resolutionMinPercent: Int = 100,
        val widthInput: String = "",
        val heightInput: String = "",
        val dpiInput: String = "",
        /** Why the typed values cannot be applied, or null when they can. */
        val resValidationError: String? = null,
        val isApplyingResolution: Boolean = false,
        val resLog: List<String> = emptyList(),
        /** Set while a risky-but-legal change is waiting for confirmation; carries the real reason. */
        val resWarning: String? = null,

        // Scheduled dexopt sweep
        /** Whether the recurring ART sweep is enrolled in WorkManager. */
        val dexoptScheduleEnabled: Boolean = false,
        /** Hours between scheduled runs — one of [DexoptScheduleStore.INTERVAL_CHOICES]. */
        val dexoptIntervalHours: Int = DexoptScheduleStore.DEFAULT_INTERVAL_HOURS,
        /**
         * When WorkManager itself expects the next run, or null when nothing is scheduled or it
         * could not be read. An estimate, not a promise — Doze defers background work.
         */
        val dexoptNextRunAt: Long? = null,
        val cleanScheduleEnabled: Boolean = false,
        /** Hours between scheduled sweeps - one of [CleanerScheduleStore.INTERVAL_CHOICES]. */
        val cleanIntervalHours: Int = CleanerScheduleStore.DEFAULT_INTERVAL_HOURS,
        val cleanNextRunAt: Long? = null,
        // ---- Gaming Mode recovery ----
        /** True while Restore Apps is waking a previous session's suspended packages. */
        val isRestoringApps: Boolean = false,
        /** Last Restore Apps outcome, cleared when Gaming Mode is next activated. */
        val restoreResult: GamingModeRestoreResult? = null,
        /**
         * Package picked for the graphics-driver choice, or null before selection. Defaults to
         * the first game once the library loads, so the card never shows a picker with nothing
         * picked.
         */
        val anglePkg: String? = null,
        /** Driver the table currently holds for [anglePkg], or null when it holds none. */
        val angleDriver: AngleDriverOptions.Driver? = null,
        /** True while an ANGLE write is in flight, so the chips cannot be double-driven. */
        val isChangingAngleDriver: Boolean = false
    ) {
        /**
         * Whether the width/height/DPI fields accept typing.
         *
         * Only Custom allows it. In Native the fields are a read-out of the panel's own size, and
         * letting them be edited made them a claim the mode no longer backed — the numbers on
         * screen and the numbers about to be written could differ with nothing saying so.
         */
        val resolutionEditable: Boolean get() = resolutionMode == ResolutionMode.Custom

        /**
         * Every scope resolved against the current workspace, keyed by scope.
         *
         * Derived rather than stored so it cannot go stale: the resolution depends on the selected
         * profile and the installed-games list, and a copy updated by hand would keep offering a
         * game that was uninstalled or a scope that no longer has a profile behind it.
         */
        val compileTargets: Map<CompileScope, CompileTarget>
            get() = CompileScope.entries.associateWith { scope ->
                CompileScopes.resolve(scope, selectedGamePkg, games.map { it.packageName })
            }
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    private var syncGamesJob: Job? = null
    private var syncGamesGeneration = 0

    private val _suspensionRescue = MutableStateFlow<SuspensionRescueDialogState?>(null)
    internal val suspensionRescue = _suspensionRescue.asStateFlow()
    private var suspensionRescueScan: Job? = null

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    val gamingState = gamingEngine.state
    /** What activation actually applied, verified per setting. Drives the hero card's result rows. */
    val gamingReport = gamingEngine.report
    /** Leftovers from a previous session, with the evidence behind each entry. */
    val gamingRecovery = gamingEngine.recovery
    /** Whether a session record is open, so the power button must revert rather than start. */
    val isGamingSessionOpen = gamingEngine.sessionOpen
    /** Packages this app verified as suspended, for the suspension list's status badges. */
    val suspendedPackages = gamingEngine.suspendedPackages
    val isFixedPerformanceMode = gamingEngine.isFixedPerformanceMode
    val boosterLog = gamingEngine.boosterLog
    val boosterState = gamingEngine.boosterState
    val boosterHistory = gamingEngine.boosterHistory
    val animationScales = gamingEngine.animationScales
    val alwaysFinishActivities = gamingEngine.alwaysFinishActivities
    val backgroundProcessLimit = gamingEngine.backgroundProcessLimit
    /** The three Developer Options gaming switches, as last read from the device. */
    val gameDevOptions = gameDeveloperOptions.state

    private val appPrefs by lazy { context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE) }
    private val focusMode by lazy { com.catsmoker.app.screens.gaming.mode.StandaloneFocusMode(context, appPrefs) }

    /** Target held while the confirmation dialog is up, so the dialog cannot alter what gets applied. */
    private var pendingResApply: DisplayMetricsProvider.Snapshot? = null

    private val serviceStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            when (intent.action) {
                CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STARTED ->
                    _uiState.update { it.copy(isCrosshairRunning = true) }
                CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STOPPED ->
                    // Tearing the overlay down ends move mode with it, so the switch must clear too or
                    // the UI would keep claiming the overlay is eating taps after it is gone.
                    _uiState.update { it.copy(isCrosshairRunning = false, isCrosshairMoveMode = false) }
                AutoForceStopService.ACTION_SERVICE_STOPPED ->
                    // The service can end from its notification's Stop button, which the switch's own
                    // tap knows nothing about — the state follows the service's report, not the request.
                    _uiState.update { it.copy(isAutoForceStopActive = false) }
                AutoForceStopService.ACTION_SERVICE_STARTED ->
                    _uiState.update { it.copy(isAutoForceStopActive = true) }
                GameSessionService.ACTION_SERVICE_STOPPED ->
                    _uiState.update { it.copy(isGameSessionActive = false, gameSessionPkg = null) }
                GameSessionService.ACTION_SERVICE_STARTED ->
                    _uiState.update { it.copy(isGameSessionActive = true) }
                PerformanceOverlayService.ACTION_SERVICE_STARTED ->
                    _uiState.update { it.copy(isOverlayRunning = true) }
                PerformanceOverlayService.ACTION_SERVICE_STOPPED ->
                    // Tearing the overlay down ends move mode with it, so the switch must clear too
                    // or the UI would keep claiming the readout is eating taps after it is gone.
                    _uiState.update { it.copy(isOverlayRunning = false, isOverlayMoveMode = false) }
                PerformanceOverlayService.ACTION_MOVE_MODE_CHANGED -> {
                    // Driven by the service's own report rather than by the tap that requested it:
                    // the notification's Done action can end move mode without the UI.
                    val moving = intent.getBooleanExtra(PerformanceOverlayService.EXTRA_MOVE_MODE, false)
                    _uiState.update {
                        it.copy(
                            isOverlayMoveMode = moving,
                            isOverlayMoved = performanceOverlayPositionStore.movedFromDefault
                        )
                    }
                }
                CrosshairOverlayService.ACTION_CROSSHAIR_MOVE_MODE_CHANGED -> {
                    // Driven by the service's own report rather than by the tap that requested it: the
                    // notification and the overlay's Done button can both end move mode without the UI.
                    val moving = intent.getBooleanExtra(CrosshairOverlayService.EXTRA_MOVE_MODE, false)
                    _uiState.update {
                        it.copy(
                            isCrosshairMoveMode = moving,
                            isCrosshairOffCentre = crosshairPositionStore.isOffCentre
                        )
                    }
                }
            }
        }
    }

    private var scanJob: Job? = null
    private var cleanJob: Job? = null
    private var resolutionRefreshJob: Job? = null
    private val accessPrefs = context.getSharedPreferences(
        com.catsmoker.app.application.privacy.GamingAccessConsent.PREFS, Context.MODE_PRIVATE
    )
    private val accessListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        syncGames()
        loadSuspendExemptCandidates()
        if (_suspensionRescue.value != null && !GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)) {
            suspensionRescueScan?.cancel()
            _suspensionRescue.value = SuspensionRescueDialogState.Blocked(R.string.policy_access_needed)
        }
    }

    init {
        viewModelScope.launch {
            gameSettingsStore.selection.collect { selection ->
                if (_uiState.value.selectedGamePkg != selection.packageName) {
                    restoreGameInputs(selection)
                }
            }
        }
        accessPrefs.registerOnSharedPreferenceChangeListener(accessListener)
        _uiState.update {
            it.copy(
                        isCrosshairOffCentre = crosshairPositionStore.isOffCentre,
                isOverlayMoved = performanceOverlayPositionStore.movedFromDefault,
                boostLevel = appPrefs.getInt("boost_level", 0),
                extraSuspendPackages = suspendListStore.getSuspendPackages(),
                suspendExemptPackages = suspendExemptStore.getExemptPackages(),
                isGamingModeAdvancedExpanded = gamingModeAdvancedStore.isExpanded(),
                dexoptScheduleEnabled = dexoptScheduleStore.isEnabled(),
                dexoptIntervalHours = dexoptScheduleStore.getIntervalHours(),
                cleanScheduleEnabled = cleanerScheduleStore.isEnabled(),
                cleanIntervalHours = cleanerScheduleStore.getIntervalHours(),
                cleanerKeepEntries = cleanerPatternStore.getKeepEntries(),
                cleanerCleanPatterns = cleanerPatternStore.getCleanPatterns()
            )
        }
        // WorkManager persists periodic work across reboots and app updates, so the schedule may
        // exist from a previous session even though nothing re-enrolled it this launch — the
        // next-run estimate is read from WorkManager, not assumed from the switch.
        viewModelScope.launch { refreshDexoptScheduleState() }
        viewModelScope.launch { refreshCleanScheduleState() }
        val startupBoostLevel = _uiState.value.boostLevel
        // AudioBoostController confines its own state to one serial thread; no IO dispatch needed.
        viewModelScope.launch {
            audioBoostController.applyBoost(startupBoostLevel)
        }

        val filter = IntentFilter().apply {
            addAction(CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STARTED)
            addAction(CrosshairOverlayService.ACTION_CROSSHAIR_SERVICE_STOPPED)
            addAction(CrosshairOverlayService.ACTION_CROSSHAIR_MOVE_MODE_CHANGED)
            addAction(PerformanceOverlayService.ACTION_SERVICE_STARTED)
            addAction(PerformanceOverlayService.ACTION_SERVICE_STOPPED)
            addAction(PerformanceOverlayService.ACTION_MOVE_MODE_CHANGED)
            addAction(AutoForceStopService.ACTION_SERVICE_STOPPED)
            addAction(AutoForceStopService.ACTION_SERVICE_STARTED)
            addAction(GameSessionService.ACTION_SERVICE_STOPPED)
            addAction(GameSessionService.ACTION_SERVICE_STARTED)
        }
        ContextCompat.registerReceiver(context, serviceStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // Privilege state is collected, never sampled once: the channels publish every probe
        // (foreground return, Shizuku binder death, sync tap) and this screen follows.
        viewModelScope.launch {
            permissions.root.collect { status ->
                _uiState.update { it.copy(isRooted = status.isGranted) }
            }
        }
        viewModelScope.launch {
            permissions.shizuku.collect { access ->
                _uiState.update {
                    it.copy(
                        isShizukuActive = access.canExecute,
                        authorizedShizukuUid = access.uid
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                permissions.root,
                permissions.shizuku,
                permissions.android.map { it[AppPermission.WRITE_SECURE_SETTINGS] }
            ) { root, shizuku, secureSettings ->
                root.isGranted || shizuku.canExecute || secureSettings.isGranted
            }.distinctUntilChanged().collect { canWrite ->
                _uiState.update { it.copy(canWriteGlobalSettings = canWrite) }
            }
        }
        viewModelScope.launch {
            permissions.android.map { it[AppPermission.USAGE] }.distinctUntilChanged()
                .collect { status -> _uiState.update { it.copy(usageAccess = status) } }
        }
        viewModelScope.launch {
            permissions.android.collect { access ->
                val storagePermission = RequirementRules.storageRequirement(
                    android.os.Build.VERSION.SDK_INT,
                    VariantCapabilities.HAS_ALL_FILES_ACCESS
                )
                _uiState.update {
                    it.copy(
                        inventoryConsent = access.inventoryConsent,
                        storageGranted = storagePermission?.let { perm -> access[perm].isGranted } == true,
                        notificationsDenied = access[AppPermission.NOTIFICATIONS] == AccessStatus.DENIED
                    )
                }
            }
        }
        viewModelScope.launch {
            permissions.android.map { it[AppPermission.BATTERY_EXEMPTION] }.distinctUntilChanged()
                .collect { status ->
                    _uiState.update { it.copy(batteryExempt = status == AccessStatus.GRANTED) }
                }
        }
        syncState()
        // The keep list's labels, so a persisted pick resolves to its app name on first render
        // rather than to a package string. Cheap (one PackageManager pass) and refreshed again
        // whenever the picker opens.
        loadSuspendExemptCandidates()
        // An armed monitor survives process death as a preference but not as a service: if it
        // was armed, the watch resumes now rather than sitting armed-but-blind. Mirrors the
        // engine's own recovery of a persisted-active Gaming Mode.
        if (gameSessionManager.isEnabled()) {
            val canWatch = GamingAccessConsent.allows(context, GamingAccessConsent.USAGE) &&
                permissions.checkStatus(AppPermission.USAGE).isGranted &&
                shellRunner.hasPrivilege()
            if (canWatch) {
                try {
                    ContextCompat.startForegroundService(context, Intent(context, GameSessionService::class.java))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    gameSessionManager.setEnabled(false)
                    _uiState.update { it.copy(isGameSessionActive = false) }
                    _toasts.tryEmit(context.getString(R.string.gt_vm_service_start_failed, e.message ?: e.javaClass.simpleName))
                }
            } else {
                // A persisted "armed" flag with no live consent/permission/privilege must not keep
                // claiming the monitor is active; disarm it and let the switch show the truth.
                gameSessionManager.setEnabled(false)
                _uiState.update { it.copy(isGameSessionActive = false) }
            }
        }

        viewModelScope.launch {
            // AudioBoostController re-attaches its effects when the output route changes; mirror the
            // device it landed on so the card shows what is actually being boosted.
            audioBoostController.outputDevice.collect { device ->
                _uiState.update { it.copy(audioOutput = device) }
            }
        }

        viewModelScope.launch {
            // Track whether the DynamicsProcessing effect actually attached and has control.
            // Null -> not attempted; true -> boosting works; false -> slider would be a lie.
            audioBoostController.effectsAttached.collect { attached ->
                _uiState.update { it.copy(boostSupported = attached) }
            }
        }

        viewModelScope.launch {
            // The Glyph strip is a mirror of the loading bar above, nothing more: the engine's own
            // state decides what the LEDs show, so the two can never disagree about how far along
            // the run is. Collecting here (rather than at the start button) also catches the first
            // emission after the screen reopens mid-run.
            gamingEngine.state.collect { state -> mirrorOnGlyph(state) }
        }

        refreshResolutionState()
    }

    /**
     * Mirrors one Gaming Mode state onto the Glyph Interface.
     *
     * Pure display: nothing here can fail the run, and on a non-Nothing phone every controller
     * call is a silent no-op. [GamingModeState.Active] deliberately maps to `complete()` rather
     * than starting a new animation — the controller ignores a completion it did not see the
     * start of, so opening this screen while a session is already active does not blink.
     *
     * Every deactivation path (power button, notification, game-session auto-off, `onTaskRemoved`
     * revert) funnels through `GamingEngine.toggleGamingMode(false)` and therefore through this
     * one `Disabling` emission. Mirroring that state is what makes the reverse work from all of
     * them, not just the button — no per-entry-point hook is needed, and none can be forgotten.
     */
    private fun mirrorOnGlyph(state: GamingModeState) {
        if (!glyphSyncStore.isEnabled()) {
            // The user turned the mirror off while a run was live: clear what is already lit.
            glyphController.cancel()
            return
        }
        when (state) {
            is GamingModeState.Enabling -> {
                glyphController.start()
                glyphController.setProgress((state.progress * 100f).roundToInt())
            }
            GamingModeState.Active -> glyphController.complete()
            // The shutdown bar: `Disabling` carries no per-step progress, so the drain runs on the
            // same 1.5 s clock as the card's own reverse tween. Clearing here instead (what this
            // used to do) is why the lights vanished the instant Gaming Mode was switched off.
            GamingModeState.Disabling ->
                // REVERSE_DURATION_MS is Int because Compose's `tween` takes Int; the controller
                // works in millis-on-uptime, hence the widening at this single conversion point.
                glyphController.startReverse(GamingModeProgress.REVERSE_DURATION_MS.toLong())
            // The revert often completes before the 1.5 s tween does; letting the drain finish
            // (it closes its own session at 0 %) avoids cutting the lights mid-unwind, which is
            // the same abrupt pop the reverse exists to replace.
            GamingModeState.Idle -> if (!glyphController.isDraining) glyphController.cancel()
            // Checking, Interrupted and Error all mean "no run to show". Error can arrive after
            // Enabling has already lit the strip, so this must actively clear it.
            else -> glyphController.cancel()
        }
    }

    /**
     * Called by the screen when it leaves the foreground.
     *
     * The Glyph bar stands for a bar the user can no longer see, so leaving the screen drops the
     * lights instead of leaving an ownerless progress ring running behind another app.
     */
    fun onHostStopped() {
        glyphController.cancel()
    }

    override fun onCleared() {
        accessPrefs.unregisterOnSharedPreferenceChangeListener(accessListener)
        // AudioBoostController is deliberately *not* released here. It is a process-scoped singleton
        // whose effects sit on the global output mix so the boost keeps working once the user leaves
        // this screen for a game. Releasing it here also latched its `released` flag, so every later
        // applyBoost() became a no-op and the slider reported a boost that no longer existed.
        try {
            context.unregisterReceiver(serviceStateReceiver)
        } catch (_: Exception) {}
        // The Glyph binding is process-wide and holds a service connection: it must not outlive
        // the screen that owns it. cancel() closes the session, turns the LEDs off and unbinds.
        glyphController.release()
    }

    // ---- Privilege / Shizuku ----

    /**
     * The sync action and the first composition both ask for a fresh probe; the collected
     * flows above publish the answer. `wm size` needs a privileged channel, so a channel
     * appearing can turn a metrics-only reading into the panel's real native resolution.
     */
    fun refreshPrivilegeState() {
        permissions.refreshPrivileges()
        refreshResolutionState()
    }

    // Recent picks influence the next visit, never re-order this visit after a tap.
    private val libraryRecentOrder = gameSettingsStore.recentPackages()

    // ---- Game library ----

    fun syncGames() {
        syncGamesGeneration++
        syncGamesJob?.cancel()
        syncGamesJob = null
        if (!com.catsmoker.app.application.privacy.GamingAccessConsent.allows(context,
                com.catsmoker.app.application.privacy.GamingAccessConsent.INVENTORY)) {
            _uiState.update { it.copy(games = emptyList(), allApps = emptyList(), anglePkg = null) }
            gameSettingsStore.select(null)
            restoreGameInputs(gameSettingsStore.selection.value)
            gameSessionManager.setGames(emptySet())
            return
        }
        val generation = syncGamesGeneration
        syncGamesJob = viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val userAdded = appPrefs.getStringSet("user_games", emptySet()) ?: emptySet()
            val removedGames = appPrefs.getStringSet("removed_games", emptySet()) ?: emptySet()

            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val activities = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)

            val newGames = mutableListOf<GameInfo>()
            for (ri in activities) {
                val ai = ri.activityInfo.applicationInfo
                val pkg = ai.packageName
                // An explicit removal beats automatic discovery: without this check the category
                // scan put a removed game straight back on the next refresh, which is why Remove
                // looked broken for games the library had found by itself.
                if (!GameLibrarySelection.isVisible(
                        pkg = pkg,
                        autoDiscovered = ai.category == ApplicationInfo.CATEGORY_GAME,
                        userGames = userAdded,
                        removedGames = removedGames
                    )
                ) continue
                newGames.add(GameInfo(ai.loadLabel(pm).toString(), pkg, ai.loadIcon(pm)))
            }
            val games = GameLibraryOrdering.ordered(newGames, libraryRecentOrder,
                { it.packageName }, { it.appName })
            withContext(Dispatchers.Main) {
                if (generation != syncGamesGeneration) return@withContext
                if (!com.catsmoker.app.application.privacy.GamingAccessConsent.allows(context,
                        com.catsmoker.app.application.privacy.GamingAccessConsent.INVENTORY)) return@withContext
                _uiState.update { it.copy(games = games) }
                gameSettingsStore.reconcile(games.map { it.packageName }.toSet())
                restoreGameInputs(gameSettingsStore.selection.value)
                // The session monitor's game set follows the library: uninstalled games stop
                // triggering sessions without any extra step.
                gameSessionManager.setGames(games.map { game -> game.packageName }.toSet())
            }
        }
    }

    fun toggleGameSelection(pkg: String) {
        if (_uiState.value.games.none { it.packageName == pkg }) return
        gameSettingsStore.toggle(pkg)
        restoreGameInputs(gameSettingsStore.selection.value)
    }

    fun selectGame(pkg: String?) {
        if (pkg != null && _uiState.value.games.none { it.packageName == pkg }) return
        gameSettingsStore.select(pkg)
        restoreGameInputs(gameSettingsStore.selection.value)
    }

    private fun restoreGameInputs(selection: GameSettingsRepository.Selection) {
        pendingResApply = null
        val saved = selection.settings
        val native = _uiState.value.nativeResolution
        val (mode, percent) = saved.resolutionMode to saved.resolutionPercent
        val minPercent = _uiState.value.resolutionMinPercent
        val clamped = percent.coerceIn(minPercent, 100)
        // Native describes the panel, not the saved numbers: re-seeding from the profile's own
        // width/height is what a restored Custom scale needs, and a Native profile has none.
        val target = if (mode == ResolutionMode.Native) native else native?.let {
            displayMetrics.scaledBy(clamped, it)
        }
        _uiState.update {
            it.copy(
                selectedGamePkg = selection.packageName,
                anglePkg = selection.packageName,
                angleDriver = null,
                isChangingAngleDriver = false,
                resolutionMode = mode,
                resolutionPercent = clamped,
                widthInput = target?.widthPixels?.toString() ?: saved.width,
                heightInput = target?.heightPixels?.toString() ?: saved.height,
                dpiInput = target?.densityDpi?.toString() ?: saved.dpi,
                resWarning = null
            )
        }
        revalidateResInputs()
        refreshAngleDriver()
    }

    private fun rememberResolutionInputs() {
        val state = _uiState.value
        val pkg = state.selectedGamePkg
        val changed = { current: GameSettings ->
            current.copy(
                resolutionMode = state.resolutionMode,
                resolutionPercent = state.resolutionPercent,
                // Written alongside the mode so a build that only knows the old single-string
                // shape still reads the same choice instead of an empty field.
                resolutionId = if (state.resolutionMode == ResolutionMode.Native) RESOLUTION_ID_NATIVE
                else "$RESOLUTION_ID_SCALE_PREFIX${state.resolutionPercent}",
                width = state.widthInput,
                height = state.heightInput,
                dpi = state.dpiInput
            )
        }
        // A Global pick writes the defaults profile itself, not a per-game record: every later
        // game with no display fields of its own inherits these exact values.
        if (pkg == null) gameSettingsStore.updateDefaults(changed)
        else gameSettingsStore.update(pkg, changed)
    }

    // Partial visibility is fine: the picker just lists whatever the platform returns.
    fun loadAllApps() {
        if (!com.catsmoker.app.application.privacy.GamingAccessConsent.allows(context,
                com.catsmoker.app.application.privacy.GamingAccessConsent.INVENTORY)) {
            _uiState.update { it.copy(allApps = emptyList(), isPickingGame = false) }
            _toasts.tryEmit(context.getString(R.string.policy_access_needed))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .asSequence()
                .filter { ((it.flags and ApplicationInfo.FLAG_SYSTEM) == 0) || (it.category == ApplicationInfo.CATEGORY_GAME) }
                .map { ai -> GameInfo(ai.loadLabel(pm).toString(), ai.packageName, ai.loadIcon(pm)) }
                .sortedBy { it.appName.lowercase() }
                .toList()

            withContext(Dispatchers.Main) {
                if (!com.catsmoker.app.application.privacy.GamingAccessConsent.allows(context,
                        com.catsmoker.app.application.privacy.GamingAccessConsent.INVENTORY)) return@withContext
                _uiState.update { it.copy(allApps = apps) }
            }
        }
    }

    fun onAddGameClicked() {
        _uiState.update { it.copy(isPickingGame = true) }
        loadAllApps()
    }

    fun dismissGamePicker() {
        _uiState.update { it.copy(isPickingGame = false) }
    }

    fun addGameToLibrary(pkg: String) {
        val selection = GameLibrarySelection.add(
            pkg = pkg,
            userGames = appPrefs.getStringSet("user_games", emptySet()) ?: emptySet(),
            removedGames = appPrefs.getStringSet("removed_games", emptySet()) ?: emptySet()
        )
        appPrefs.edit {
            putStringSet("user_games", selection.userGames)
            putStringSet("removed_games", selection.removedGames)
        }
        _uiState.update { it.copy(isPickingGame = false) }
        syncGames()
    }

    /**
     * Removes a game from the visible library without uninstalling it.
     *
     * The exclusion set is written here, not just the user-added set: most entries were discovered
     * from Android's game category and never lived in `user_games`, so editing that set alone left
     * the next discovery pass free to re-add them. `syncGames()` reads the exclusion and the list
     * refreshes immediately; the persisted entry survives a restart until the user picks the game
     * again, which clears it in [addGameToLibrary].
     */
    fun removeGameFromLibrary(pkg: String) {
        val selection = GameLibrarySelection.remove(
            pkg = pkg,
            userGames = appPrefs.getStringSet("user_games", emptySet()) ?: emptySet(),
            removedGames = appPrefs.getStringSet("removed_games", emptySet()) ?: emptySet()
        )
        appPrefs.edit {
            putStringSet("user_games", selection.userGames)
            putStringSet("removed_games", selection.removedGames)
        }
        // The row disappears before the rescan finishes; the rescan then confirms it stays gone.
        _uiState.update { state ->
            state.copy(games = state.games.filterNot { it.packageName == pkg })
        }
        if (gameSettingsStore.selection.value.packageName == pkg) selectGame(null)
        syncGames()
    }

    // ---- Tool Actions ----

    fun syncState() {
        val dndEnabled = focusMode.active()
        _uiState.update {
            it.copy(
                isOverlayRunning = PerformanceOverlayService.isRunning,
                isOverlayMoveMode = PerformanceOverlayService.isInMoveMode,
                isOverlayMoved = performanceOverlayPositionStore.movedFromDefault,
                isCrosshairRunning = CrosshairOverlayService.isRunning,
                // Both read from the service and the store rather than kept from last time: the
                // overlay's own controls can have moved or re-centred the crosshair while this screen
                // was closed.
                isCrosshairMoveMode = CrosshairOverlayService.isInMoveMode,
                isCrosshairOffCentre = crosshairPositionStore.isOffCentre,
                isDndEnabled = dndEnabled
            )
        }
        // Developer Options edits the same three settings, so re-read them rather than trusting the
        // value cached when this screen was last open.
        gamingEngine.refreshAnimationScales()
        // Data Saver can equally be changed from Settings, so the switch is driven by a fresh read of
        // the policy rather than by whatever this app last did.
        refreshBackgroundDataStatus()
        refreshDnsStatus()
        // Same for the Developer Options switches: they are the platform's own settings, and both
        // Developer Options and gaming mode can have moved them since this screen was last open.
        viewModelScope.launch { gameDeveloperOptions.refresh() }
        // Same for the ANGLE driver table: Developer Options edits the same two keys.
        refreshAngleDriver()
        // The monitor's live session holder, so the compact row reflects the service.
        refreshGameSessionPkg()
    }

    /** Starts a foreground service without hiding a platform refusal; the UI learns it failed. */
    private fun startServiceChecked(intent: Intent): Boolean = try {
        ContextCompat.startForegroundService(context, intent)
        true
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        _toasts.tryEmit(context.getString(R.string.gt_vm_service_start_failed, e.message ?: e.javaClass.simpleName))
        false
    }

    fun toggleOverlay(enable: Boolean) {
        val intent = Intent(context, PerformanceOverlayService::class.java)
        if (enable) {
            if (!permissions.checkStatus(AppPermission.OVERLAY).isGranted) {
                _toasts.tryEmit(context.getString(R.string.gt_vm_action_blocked))
                return
            }
            startServiceChecked(intent)
        } else {
            context.stopService(intent)
            _uiState.update { it.copy(isOverlayMoveMode = false) }
        }
    }

    fun toggleCrosshair(enable: Boolean) {
        if (enable) {
            if (!permissions.checkStatus(AppPermission.OVERLAY).isGranted) {
                _toasts.tryEmit(context.getString(R.string.gt_vm_action_blocked))
                return
            }
            startCrosshairService()
        } else {
            // Stopping clears move mode as a side effect, and the receiver will confirm it.
            context.stopService(Intent(context, CrosshairOverlayService::class.java))
            _uiState.update { it.copy(isCrosshairMoveMode = false) }
        }
    }

    private fun startCrosshairService() {
        // The style itself is not passed in: the service reads it from CrosshairStyleStore, so the
        // overlay and the card can never disagree about which design is live.
        startServiceChecked(Intent(context, CrosshairOverlayService::class.java))
    }

    /**
     * Turns the crosshair's drag mode on or off.
     *
     * The state is not set here: the service broadcasts what it actually did and the receiver applies
     * it. That matters because move mode has three other exits the UI does not go through — the
     * overlay's own Done button, the notification, and turning the crosshair off — so treating the
     * request as the answer would leave this switch disagreeing with the overlay.
     */
    fun setCrosshairMoveMode(enable: Boolean) {
        if (!_uiState.value.isCrosshairRunning) return
        val action = if (enable) {
            CrosshairOverlayService.ACTION_ENTER_MOVE_MODE
        } else {
            CrosshairOverlayService.ACTION_EXIT_MOVE_MODE
        }
        startServiceChecked(Intent(context, CrosshairOverlayService::class.java).setAction(action))
    }

    /** Puts the crosshair back in the middle, both on screen and in the store. */
    fun recentreCrosshair() {
        if (_uiState.value.isCrosshairRunning) {
            startServiceChecked(
                Intent(context, CrosshairOverlayService::class.java)
                    .setAction(CrosshairOverlayService.ACTION_RESET_POSITION)
            )
        } else {
            // With no overlay up there is nothing to move, but the stored offset still has to go or
            // the next start would put the crosshair back where it was.
            crosshairPositionStore.clear()
        }
        _uiState.update { it.copy(isCrosshairOffCentre = false) }
    }

    /**
     * Turns the readout's drag mode on or off.
     *
     * The state is not set here: the service broadcasts what it actually did and the receiver
     * applies it. That matters because move mode has exits the UI does not go through — the
     * notification's Done action and turning the overlay off — so treating the request as the
     * answer would leave this switch disagreeing with the overlay.
     */
    fun setOverlayMoveMode(enable: Boolean) {
        if (!_uiState.value.isOverlayRunning) return
        val action = if (enable) {
            PerformanceOverlayService.ACTION_ENTER_MOVE_MODE
        } else {
            PerformanceOverlayService.ACTION_EXIT_MOVE_MODE
        }
        startServiceChecked(Intent(context, PerformanceOverlayService::class.java).setAction(action))
    }

    /** Puts the readout back in the default corner, both on screen and in the store. */
    fun resetOverlayPosition() {
        if (_uiState.value.isOverlayRunning) {
            startServiceChecked(
                Intent(context, PerformanceOverlayService::class.java)
                    .setAction(PerformanceOverlayService.ACTION_RESET_POSITION)
            )
        } else {
            // With no overlay up there is nothing to move, but the stored position still has to go
            // or the next start would put the readout back where it was.
            performanceOverlayPositionStore.clear()
        }
        _uiState.update { it.copy(isOverlayMoved = false) }
    }

    /**
     * Turns Android's Data Saver on and exempts the game library from it.
     *
     * One of the two independent halves of Background Data Restriction; the other is [setVpnFirewall].
     * They are separate mechanisms with separate strengths, so the user picks either, both, or
     * neither — see [BackgroundDataRestrictor] and [VpnFirewall] for what each one really does.
     */
    fun setBackgroundDataRestriction(enable: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isChangingBackgroundData = true) }
            val outcome = if (enable) {
                backgroundDataRestrictor.enable(_uiState.value.games.map { it.packageName })
            } else {
                backgroundDataRestrictor.disable()
            }
            _toasts.tryEmit(outcome.message)
            _uiState.update { it.copy(isChangingBackgroundData = false) }
            refreshBackgroundDataStatus()
        }
    }

    /** Re-reads the real policy state, so the toggle reflects the system and not a local guess. */
    fun refreshBackgroundDataStatus() {
        viewModelScope.launch {
            val status = backgroundDataRestrictor.status()
            _uiState.update {
                it.copy(
                    backgroundDataStatus = status,
                    backgroundDataEngaged = backgroundDataRestrictor.isEngaged()
                )
            }
        }
    }

    // ---- Private DNS ----

    /**
     * Re-reads `private_dns_mode`, `private_dns_specifier` and the resolvers the active network is
     * using. Private DNS is equally settable from Settings, so nothing here is cached from a write.
     */
    fun refreshDnsStatus() {
        viewModelScope.launch {
            val status = dnsFeature.status()
            _uiState.update { it.copy(dnsStatus = status) }
        }
    }

    /**
     * Points Private DNS at one of the providers, or clears the choice.
     *
     * Replaces buttons that wrote `net.dns1`/`net.dns2` — properties nothing on Android has read since
     * version 5 — so every press reported success and changed nothing. See [DnsFeature].
     */
    fun applyDnsProvider(provider: DnsFeature.Provider) = changeDns { dnsFeature.apply(provider) }

    fun setDnsAutomatic() = changeDns { dnsFeature.setAutomatic() }

    fun disableDns() = changeDns { dnsFeature.disable() }

    /**
     * Pings each provider's first resolver once and records the reply times side by side, so
     * the fastest resolver is a measurement rather than a reputation.
     *
     * Measure-only: a fast resolver shortens lookups, it does not lower in-game ping — the
     * card's own ping explainer says exactly that, and this round does not touch any setting.
     * Runs on IO because four sequential bounded waits are seconds of wall time; `-W 2`
     * bounds each wait so a dead address cannot stall the round.
     */
    fun measureDnsPing() = viewModelScope.launch(Dispatchers.IO) {
        // A second tap while a session is running is refused, not queued: each pass pings every
        // provider, so overlapping sessions would double the traffic and race their published
        // results against each other.
        if (_uiState.value.isMeasuringDnsPing) return@launch
        _uiState.update { it.copy(isMeasuringDnsPing = true, dnsPingMs = null) }
        val results = linkedMapOf<String, Int?>()
        for (provider in DnsFeature.PROVIDERS) {
            val host = provider.addresses.firstOrNull() ?: continue
            val output = runCatching {
                shellRunner.execSafe("ping", "-c", "1", "-W", "2", host)
            }.getOrNull().orEmpty()
            // Keyed by provider, not by address: a provider may publish several addresses and the
            // tile asks for its own measurement rather than one shared between them.
            results[provider.id] = PingParser.parseTimeMs(output)
            // Published as each one answers, so a slow or unreachable provider cannot hold the
            // whole set back until the last one times out.
            val partial = results.toMap()
            _uiState.update { it.copy(dnsPingMs = partial) }
        }
        _uiState.update { it.copy(isMeasuringDnsPing = false) }
    }

    private fun changeDns(action: suspend () -> DnsFeature.Outcome) {
        viewModelScope.launch {
            _uiState.update { it.copy(isChangingDns = true) }
            val outcome = action()
            _toasts.tryEmit(outcome.message)
            _uiState.update { it.copy(isChangingDns = false) }
            // The resolver list takes a moment to be renegotiated, so this read can still show the
            // previous servers. Reporting what is there now is still honest; the user can re-open the
            // card to see the new list once the network has settled.
            refreshDnsStatus()
        }
    }

    fun toggleDnd(enable: Boolean): Boolean {
        if (!focusMode.hasAccess()) return false
        if (_uiState.value.isChangingDnd) return true
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            (isGamingSessionOpen.value || gamingState.value is GamingModeState.Enabling)
        ) return true
        _uiState.update { it.copy(isChangingDnd = true) }
        viewModelScope.launch {
            try {
                if (!withContext(Dispatchers.IO) { focusMode.setEnabled(enable) }) {
                    _toasts.tryEmit(context.getString(R.string.gt_focus_change_unconfirmed))
                }
            } finally {
                val active = focusMode.active()
                _uiState.update { it.copy(isDndEnabled = active, isChangingDnd = false) }
            }
        }
        return true
    }

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    /**
     * Intent that opens this app's all-files-access screen, which is what the cleaner needs before
     * it can walk shared storage on Android 11+. Returns null below API 30, where the runtime
     * storage permission covers it instead.
     */
    fun allFilesAccessIntent(): Intent? {
        return com.catsmoker.app.platform.storage.StorageAccess.settingsIntent(context)
    }

    // ---- System cleaner ----

    fun scanForJunk() {
        // A storage sweep can take a while; a second tap replaces the first instead of
        // racing it to publish results.
        scanJob?.cancel()
        _uiState.update { it.copy(cleanResult = null, scanReport = null, isScanningJunk = true) }
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                // The user's own keep/clean rules are read at scan start, so a rule added after
                // this point lands in the next scan rather than half-applying to this one.
                val report = CleaningFeature.scan(
                    context,
                    shellRunner,
                    cleanerPatternStore.getKeepEntries(),
                    cleanerPatternStore.getCleanPatterns()
                )
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(scanReport = report) }
                }
                // Say plainly whether anything could be read at all: an empty result after a real
                // sweep and an empty result because storage was unreachable are different facts.
                _toasts.tryEmit(
                    when {
                        !report.scannedAnything -> context.getString(R.string.gt_vm_scan_denied)
                        report.results.isEmpty() -> context.getString(R.string.gt_vm_scan_empty)
                        else -> {
                            val count = report.totalItems
                            // Empty items still count even though they free no bytes.
                            if (report.totalBytes == 0L) {
                                context.resources.getQuantityString(R.plurals.gt_vm_scan_empty_items, count, count)
                            } else {
                                context.resources.getQuantityString(
                                    R.plurals.gt_vm_scan_found, count, formatBytes(report.totalBytes), count
                                )
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _toasts.tryEmit(context.getString(R.string.gt_vm_scan_fail, e.message ?: context.getString(R.string.gt_vm_something_wrong)))
            } finally {
                // Not a suspend call, so it still runs after cancellation.
                _uiState.update { it.copy(isScanningJunk = false) }
            }
        }
    }

    fun onPerformMaintenance(categories: List<CleaningFeature.Category>) {
        if (categories.any { it.isAggressive }) {
            pendingCleanCategories = categories
            _uiState.update { it.copy(showAggressiveCleanWarning = true) }
        } else {
            performCategorizedMaintenance(categories)
        }
    }

    private var pendingCleanCategories: List<CleaningFeature.Category> = emptyList()

    fun confirmAggressiveClean() {
        _uiState.update { it.copy(showAggressiveCleanWarning = false) }
        performCategorizedMaintenance(pendingCleanCategories)
        pendingCleanCategories = emptyList()
    }

    fun dismissAggressiveCleanWarning() {
        _uiState.update { it.copy(showAggressiveCleanWarning = false) }
    }

    private fun performCategorizedMaintenance(categories: List<CleaningFeature.Category>) {
        if (cleanJob?.isActive == true) return
        val report = _uiState.value.scanReport
        if (report == null) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_scan_first))
            return
        }
        val resultsToClean = report.results.filter { it.category in categories }
        if (resultsToClean.isEmpty()) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_clean_none_ticked))
            return
        }
        _uiState.update { it.copy(isCleaningJunk = true, cleanResult = null) }
        cleanJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = CleaningFeature.clean(shellRunner, resultsToClean)
                withContext(Dispatchers.Main) {
                    _uiState.update { state ->
                        // Drop the cleaned categories: those paths are gone, so their sizes
                        // would otherwise stay on screen as phantom reclaimable space.
                        state.copy(
                            cleanResult = result,
                            scanReport = state.scanReport?.let { current ->
                                current.copy(
                                    results = current.results.filterNot { it.category in categories }
                                )
                            }
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _toasts.tryEmit(context.getString(R.string.gt_vm_clean_fail, e.message ?: context.getString(R.string.gt_vm_something_wrong)))
            } finally {
                _uiState.update { it.copy(isCleaningJunk = false) }
            }
        }
    }

    // ---- Cleaner user rules ----

    /**
     * Adds a keep entry (an absolute path or a bare file name the scan must never claim).
     *
     * A rule change does not retro-edit the last scan's report — it applies from the next scan,
     * so what the list on screen shows stays exactly what that scan measured.
     */
    fun addCleanerKeepEntry(entry: String) {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return
        cleanerPatternStore.addKeepEntry(trimmed)
        _uiState.update { it.copy(cleanerKeepEntries = cleanerPatternStore.getKeepEntries()) }
        _toasts.tryEmit(context.getString(R.string.gt_vm_keep_will))
    }

    fun removeCleanerKeepEntry(entry: String) {
        cleanerPatternStore.removeKeepEntry(entry)
        _uiState.update { it.copy(cleanerKeepEntries = cleanerPatternStore.getKeepEntries()) }
    }

    /**
     * Adds a clean pattern (regular-expression text matched against the whole path). Rejected
     * with a toast when the text is not a valid regex, so storage never holds a pattern that
     * would make every future scan throw.
     */
    fun addCleanerCleanPattern(pattern: String) {
        if (cleanerPatternStore.addCleanPattern(pattern) == null) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_pattern_bad))
            return
        }
        _uiState.update { it.copy(cleanerCleanPatterns = cleanerPatternStore.getCleanPatterns()) }
        _toasts.tryEmit(context.getString(R.string.gt_vm_pattern_will))
    }

    fun removeCleanerCleanPattern(pattern: String) {
        cleanerPatternStore.removeCleanPattern(pattern)
        _uiState.update { it.copy(cleanerCleanPatterns = cleanerPatternStore.getCleanPatterns()) }
    }

    // ---- Gaming engine actions ----

    // GamingEngine snapshots the settings it later restores, so nothing may write them first:
    // anything applied before captureAndSaveSnapshot() gets recorded as the "original" value and
    // survives deactivation. It already covers every command the old esports pass ran.
    //
    // Both toggles run on the app-scoped GamingModeJobRunner, never on viewModelScope: activation
    // takes about a minute and a half, and a phone that closes the activity mid-run (screen off,
    // aggressive OEM activity finishing) used to cancel it and report the cancellation as a
    // failure with some levers already written. The card's own state comes from the engine's
    // flow, so the screen still shows the truth when it reopens.
    fun activateGamingMode() {
        _uiState.update { it.copy(restoreResult = null) }
        // The service used to be started unconditionally, then refuse the target in its first
        // millisecond and stop itself: the only thing the user saw was a notification that flashed
        // and vanished. Ask the same preconditions here, where the answer can be shown — and
        // always, not only when a game happens to be selected: with no selection (the defaults
        // session) the refusal used to be skipped here and swallowed inside the service.
        val pkg = _uiState.value.selectedGamePkg
        val refusal = gameAutomation.prepareUnavailableReason(pkg, requireInventoryConsent = false)
        if (refusal != null) {
            android.util.Log.w(TAG, "Gaming Mode refused for $pkg: $refusal")
            _toasts.tryEmit(context.getString(gamingModeRefusalMessage(refusal)))
            return
        }
        // startServiceChecked reports a platform refusal (foreground-service restrictions) instead
        // of letting it pass as “nothing happened”.
        startServiceChecked(
            Intent(context, GamingModeService::class.java)
                .setAction(GamingModeService.ACTION_PREPARE)
                .putExtra(GamingModeService.EXTRA_GAME, pkg)
        )
    }

    /**
     * The sentence shown when the power button refuses to start, keyed by the failed predicate.
     *
     * A missing agreement is the one refusal the user cannot fix from the Gaming Tools screen, so
     * it names where to go; every other refusal is the optional-access consent, which the same
     * Permissions screen owns.
     */
    private fun gamingModeRefusalMessage(reason: String): Int = when {
        reason == "terms_not_accepted" -> R.string.gt_gm_agreement_needed
        reason == "inventory_consent_required" -> R.string.policy_access_needed
        else -> R.string.policy_access_needed
    }

    fun deactivateGamingMode() {
        gameAutomation.restoreFromUi()
    }

    /**
     * Closes an interrupted session whatever the device answered, so an un-restorable value can
     * never leave the power button re-running the same failing revert forever. Leftover refusals
     * stay in the report on the card.
     */
    fun forceClearGamingMode() {
        gamingModeJobs.forceClear()
    }

    /**
     * Wakes only the apps a previous session recorded, leaving system settings to the power
     * button. The outcome is carried as counts so the card can say success, partial or failure
     * instead of a bare "done".
     */
    fun restoreSuspendedApps() = viewModelScope.launch {
        if (_uiState.value.isRestoringApps) return@launch
        _uiState.update { it.copy(isRestoringApps = true, restoreResult = null) }
        try {
            val result = gamingModeJobs.restoreApps().await()
            _uiState.update { it.copy(restoreResult = result) }
            if (result.refusedWhileActive) {
                _toasts.tryEmit(context.getString(R.string.gt_gm_restore_active))
            }
        } finally {
            _uiState.update { it.copy(isRestoringApps = false) }
        }
    }

    internal fun openSuspensionRescue() {
        if (_suspensionRescue.value != null) return
        _suspensionRescue.value = SuspensionRescueDialogState.Scanning
        suspensionRescueScan = viewModelScope.launch {
            _suspensionRescue.value = when (val result = gamingEngine.listSuspensionRescueApps()) {
                is SuspensionRescueResult.Success -> SuspensionRescueDialogState.Showing(result.value)
                is SuspensionRescueResult.Blocked -> SuspensionRescueDialogState.Blocked(result.reason)
            }
        }
    }

    internal fun closeSuspensionRescue() {
        if (_suspensionRescue.value == SuspensionRescueDialogState.Restoring) return
        suspensionRescueScan?.cancel()
        _suspensionRescue.value = null
    }

    internal fun restoreSelectedSuspensions(requested: Set<String>) {
        val visible = _suspensionRescue.value as? SuspensionRescueDialogState.Showing ?: return
        val selected = visible.apps.map { it.packageName }.intersect(requested)
        if (selected.isEmpty()) return
        _suspensionRescue.value = SuspensionRescueDialogState.Restoring
        viewModelScope.launch {
            val result = gamingModeJobs.restoreSelectedSuspensions(selected).await()
            if (_suspensionRescue.value != SuspensionRescueDialogState.Restoring) return@launch
            _suspensionRescue.value = when (result) {
                is SuspensionRescueResult.Success -> SuspensionRescueDialogState.Showing(
                    visible.apps.filterNot { it.packageName in result.value },
                    available = result.value.size,
                    unconfirmed = selected.size - result.value.size
                )
                is SuspensionRescueResult.Blocked -> SuspensionRescueDialogState.Blocked(result.reason)
            }
        }
    }

    fun boostRam() = viewModelScope.launch {
        _uiState.update { it.copy(isBoostingRam = true, ramResult = null) }
        // manualBoostRam() owns the whole sequence, including the cache trim, so its before/after
        // reading covers everything that was freed rather than starting after the trim.
        val result = gamingEngine.manualBoostRam()
        val message = when {
            result.freedMb == null ->
                context.resources.getQuantityString(
                    R.plurals.gt_vm_ram_unknown,
                    result.stoppedCount,
                    result.stoppedCount
                )
            else -> context.resources.getQuantityString(
                R.plurals.gt_vm_ram_done,
                result.stoppedCount,
                result.freedMb,
                result.stoppedCount
            )
        }
        _uiState.update { it.copy(isBoostingRam = false, ramResult = message) }
        _toasts.emit(message)
    }

    /**
     * Trims free filesystem blocks so writes stay fast during play.
     *
     * Needs root or Shizuku: an ordinary app UID cannot issue a trim, so without privilege the
     * button reports that instead of running one that cannot work. `fstrim -v` is tried first
     * because it is the only channel that reports bytes, but some builds do not ship the binary
     * (toybox has no `fstrim` there). When it yields no measurement, Android's own `sm fstrim`
     * runs the trim through vold, which succeeds without a byte count — reported as finished
     * without a measurement, never as a 0 the device never said.
     */
    fun trimStorage() = viewModelScope.launch {
        _uiState.update { it.copy(isTrimmingStorage = true, storageTrimResult = null) }
        val message = if (!shellRunner.hasPrivilege()) {
            context.getString(R.string.gt_trim_need)
        } else {
            val direct = shellRunner.execResult("fstrim -v /data /cache")
            // Only the direct command reports bytes. Run the platform fallback when it reported
            // none, so a device without the binary still trims instead of claiming failure.
            val platform = if (StorageTrim.parse(direct.text) == null) {
                shellRunner.execResult("sm fstrim")
            } else {
                null
            }
            when (
                val outcome = StorageTrim.outcome(
                    direct = StorageTrim.Attempt(direct.text, direct.exitCode),
                    platform = platform?.let { StorageTrim.Attempt(it.text, it.exitCode) }
                )
            ) {
                is StorageTrim.Outcome.Measured -> {
                    val total = formatBytes(outcome.trimmed.totalBytes)
                    if (outcome.trimmed.failedMounts > 0) {
                        context.resources.getQuantityString(
                            R.plurals.gt_trim_some,
                            outcome.trimmed.failedMounts,
                            total,
                            outcome.trimmed.failedMounts
                        )
                    } else {
                        context.getString(R.string.gt_trim_done, total)
                    }
                }
                StorageTrim.Outcome.TrimmedWithoutReport ->
                    context.getString(R.string.gt_trim_done_unmeasured)
                is StorageTrim.Outcome.Failed ->
                    context.getString(
                        R.string.gt_trim_no,
                        outcome.detail.ifBlank { context.getString(R.string.gt_trim_no_reason) }
                    )
            }
        }
        _uiState.update { it.copy(isTrimmingStorage = false, storageTrimResult = message) }
        _toasts.tryEmit(message)
    }

    /**
     * Starts an App Compile sweep over whichever set the card has selected.
     *
     * Compiling every user app takes minutes, so it belongs to a foreground service rather than
     * viewModelScope — closing the screen must not abandon a half-finished dexopt run. Progress
     * reaches the UI through gamingEngine.boosterLog / boosterState.
     *
     * The scope is resolved here rather than in the service: [CompileTarget.packages] is the card's
     * own answer to "which apps", and passing it through unchanged keeps the service's view of the
     * run identical to the one the user was shown. A null list is All Apps — the engine's own
     * eligible inventory, which the UI deliberately cannot enumerate.
     */
    fun runBooster(force: Boolean) {
        val state = _uiState.value
        val target = state.compileTargets[state.compileScope] ?: return
        if (!target.selectable) return
        ContextCompat.startForegroundService(
            context,
            AppBoosterService.startIntent(context, BOOSTER_MODE, force, target.packages)
        )
    }

    fun stopBooster() {
        // Same launch route as the notification's Stop action: the service posts its notification
        // immediately on either path, which is what a startForegroundService start requires.
        ContextCompat.startForegroundService(context, AppBoosterService.stopIntent(context))
    }

    /**
     * Enrolls (or removes) the recurring dexopt sweep. WorkManager, not the switch, decides
     * whether the schedule exists afterwards — the state published here includes the next-run
     * estimate it answers with, so a refused enrollment shows as "not scheduled" rather than a
     * switch that flipped and did nothing.
     */
    fun setDexoptSchedule(enabled: Boolean) = viewModelScope.launch {
        // Re-check the live privileged channel and inventory consent before recording an opt-in,
        // so a schedule can never be left enabled with nothing able to run it.
        if (enabled && (!shellRunner.hasPrivilege() ||
                !GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY))
        ) {
            dexoptScheduleStore.setEnabled(false)
            dexoptSweepScheduler.apply()
            refreshDexoptScheduleState()
            _toasts.emit(context.getString(R.string.gt_vm_action_blocked))
            return@launch
        }
        dexoptScheduleStore.setEnabled(enabled)
        dexoptSweepScheduler.apply()
        refreshDexoptScheduleState()
        _toasts.emit(
            if (enabled && _uiState.value.dexoptNextRunAt != null) {
                context.getString(R.string.gt_vm_sched_on, dexoptScheduleStore.getIntervalHours())
            } else if (enabled) {
                context.getString(R.string.gt_vm_sched_on_unknown)
            } else {
                context.getString(R.string.gt_vm_sched_off)
            }
        )
    }

    /**
     * Changes the interval of an existing schedule without restarting its countdown
     * (ExistingPeriodicWorkPolicy.UPDATE — see [DexoptSweepScheduler]).
     */
    fun setDexoptInterval(hours: Int) = viewModelScope.launch {
        dexoptScheduleStore.setIntervalHours(hours)
        // Re-apply even when disabled, so the stored interval is what the next enable uses.
        dexoptSweepScheduler.apply()
        refreshDexoptScheduleState()
    }

    private suspend fun refreshDexoptScheduleState() {
        val next = dexoptSweepScheduler.nextScheduledRunAt()
        _uiState.update {
            it.copy(
                dexoptScheduleEnabled = dexoptScheduleStore.isEnabled(),
                dexoptIntervalHours = dexoptScheduleStore.getIntervalHours(),
                dexoptNextRunAt = next
            )
        }
    }

    /**
     * Enrolls (or removes) the recurring junk sweep. Same contract as the dexopt schedule:
     * WorkManager decides afterwards, and the published state carries its answer. Off by
     * default — an unattended sweep deletes files, so it starts only on explicit opt-in —
     * and aggressive buckets stay manual-only in every run (see
     * [com.catsmoker.app.features.gamingtools.tools.cleaner.CleanerSweepWorker]).
     */
    fun setCleanSchedule(enabled: Boolean) = viewModelScope.launch {
        // Live-check for a working channel before recording the opt-in: a revoked permission must
        // not leave a dead recurring sweep enrolled. Storage and Root/Shizuku are alternatives —
        // either one lets the sweep reach the buckets it cleans.
        if (enabled && !withContext(Dispatchers.IO) { permissions.hasFileAccessChannel() }) {
            cleanerScheduleStore.setEnabled(false)
            cleanerSweepScheduler.apply()
            refreshCleanScheduleState()
            _toasts.emit(context.getString(R.string.gt_vm_action_blocked))
            return@launch
        }
        cleanerScheduleStore.setEnabled(enabled)
        cleanerSweepScheduler.apply()
        refreshCleanScheduleState()
        _toasts.emit(
            if (enabled && _uiState.value.cleanNextRunAt != null) {
                context.getString(R.string.gt_vm_sched_on, cleanerScheduleStore.getIntervalHours())
            } else if (enabled) {
                context.getString(R.string.gt_vm_sched_on_unknown)
            } else {
                context.getString(R.string.gt_vm_sched_off)
            }
        )
    }

    /** Changes the interval of an existing schedule without restarting its countdown. */
    fun setCleanInterval(hours: Int) = viewModelScope.launch {
        cleanerScheduleStore.setIntervalHours(hours)
        // Re-apply even when disabled, so the stored interval is what the next enable uses.
        cleanerSweepScheduler.apply()
        refreshCleanScheduleState()
    }

    private suspend fun refreshCleanScheduleState() {
        val next = cleanerSweepScheduler.nextScheduledRunAt()
        _uiState.update {
            it.copy(
                cleanScheduleEnabled = cleanerScheduleStore.isEnabled(),
                cleanIntervalHours = cleanerScheduleStore.getIntervalHours(),
                cleanNextRunAt = next
            )
        }
    }

    // Only the governor lock. Refresh rate and touch response belong to gaming mode, which
    // snapshots them — turning this switch off must not delete settings the user never changed.
    fun toggleFixedPerformance(enabled: Boolean) = viewModelScope.launch {
        // The engine reports whether the framework accepted the request, so a build without the
        // command produces a real explanation instead of a switch that flips and does nothing.
        val outcome = gamingEngine.toggleFixedPerformanceMode(enabled)
        if (!outcome.accepted || !enabled) _toasts.emit(outcome.message)
    }

    /** The render scale the next Gaming Mode activation writes into the game intervention. */
    val interventionDownscale = gameSettingsStore.selection.map { it.settings.downscale }
        .stateIn(viewModelScope, SharingStarted.Eagerly, gameSettingsStore.selection.value.settings.downscale)
    /** The touch speed for the next activation, or null for stock (untouched). */
    val pointerSpeedChoice = gameSettingsStore.selection.map { it.settings.pointerSpeed }
        .stateIn(viewModelScope, SharingStarted.Eagerly, gameSettingsStore.selection.value.settings.pointerSpeed)
    /**
     * Chooses the render scale (or null for full resolution). A pure preference write, so the
     * toast confirms the stored choice rather than a device round-trip — the device verdict
     * arrives with the next activation's report row.
     */
    fun setInterventionDownscale(factor: Float?) {
        val pkg = _uiState.value.selectedGamePkg
        val stored = GameInterventions.sanitizeDownscale(factor)
        if (pkg == null) gameSettingsStore.updateDefaults { it.copy(downscale = stored) }
        else gameSettingsStore.update(pkg) { it.copy(downscale = stored) }
        _toasts.tryEmit(
            if (stored == null) context.getString(R.string.gt_downscale_off_set)
            else context.getString(R.string.gt_downscale_set, formatDownscale(stored))
        )
    }

    /** `0.85x` — trailing zeros dropped, matching the intervention entry's own spelling. */
    private fun formatDownscale(factor: Float): String =
        String.format(Locale.US, "%.2f", factor).trimEnd('0').trimEnd('.') + "x"

    /**
     * Chooses the touch speed (or null for stock). A pure preference write; the device verdict
     * arrives with the next activation's report row.
     */
    fun setPointerSpeedChoice(speed: Int?) {
        val pkg = _uiState.value.selectedGamePkg
        val stored = PointerSpeed.sanitize(speed)
        if (pkg == null) gameSettingsStore.updateDefaults { it.copy(pointerSpeed = stored) }
        else gameSettingsStore.update(pkg) { it.copy(pointerSpeed = stored) }
        _toasts.tryEmit(
            if (stored == null) context.getString(R.string.gt_pointer_stock_set)
            else context.getString(R.string.gt_pointer_set, formatPointerSpeed(stored))
        )
    }

    /** `+2`, `-3` — sign always shown, so slower and faster never look alike. */
    private fun formatPointerSpeed(speed: Int): String =
        if (speed > 0) "+$speed" else "$speed"

    fun onBoostChange(level: Int) {
        appPrefs.edit { putInt("boost_level", level) }
        audioBoostController.applyBoost(level)
        _uiState.update { it.copy(boostLevel = level) }
    }

    /**
     * Sets one animation scale, the way Developer Options does — one setting, applied on selection.
     *
     * The engine verifies the write by reading the setting back, so the toast reports what the
     * system actually holds now rather than that a command was issued.
     */
    fun setAnimationScale(scale: AnimationScaleKind, value: Float) = viewModelScope.launch {
        if (gamingEngine.setAnimationScale(scale, value)) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_scale_set, animationScaleLabel(scale), formatScale(value)))
        } else {
            _toasts.tryEmit(context.getString(R.string.gt_vm_scale_fail, animationScaleLabel(scale), animationScaleBlockReason()))
        }
    }

    /** Localized animation-scale name. The engine enum keeps the `Settings.Global` keys. */
    private fun animationScaleLabel(scale: AnimationScaleKind): String = context.getString(
        when (scale) {
            AnimationScaleKind.WINDOW -> R.string.gt_vm_anim_window
            AnimationScaleKind.TRANSITION -> R.string.gt_vm_anim_transition
            AnimationScaleKind.ANIMATOR -> R.string.gt_vm_anim_animator
        }
    )

    /** Why a write was refused, when the reason is knowable. Empty when the cause is device-specific. */
    private fun animationScaleBlockReason(): String =
        if (gamingEngine.canWriteAnimationScales()) "" else context.getString(R.string.gt_vm_scale_need)

    /** `0.5x`, `1x`, `10x` — trailing `.0` dropped, as Developer Options labels them. */
    private fun formatScale(value: Float): String =
        if (value % 1f == 0f) "${value.toInt()}x" else "${value}x"

    // GamingEngine owns both toggles: it holds the StateFlow the UI observes and merges
    // activity_manager_constants without clobbering unrelated entries.
    fun toggleAlwaysFinish(enabled: Boolean) = viewModelScope.launch {
        gamingEngine.toggleAlwaysFinishActivities(enabled)
    }

    fun toggleBackgroundLimit(enabled: Boolean) = viewModelScope.launch {
        gamingEngine.toggleBackgroundProcessLimit(enabled)
    }

    /**
     * The two Developer Options gaming switches this app can actually drive (force-peak
     * refresh and game frame-rate), each reporting what the device actually allows.
     *
     * The platform's third switch, "Show refresh rate", is deliberately not offered:
     * its SurfaceFlinger backdoor refuses the `shell` caller on Android 14+, so no
     * supported configuration could move it — see [GameDeveloperOptions].
     */
    fun setForcePeakRefreshRate(enabled: Boolean) = viewModelScope.launch {
        val result = gameDeveloperOptions.setForcePeakRefreshRate(enabled)
        _toasts.tryEmit(devOptionToast(context.getString(R.string.gt_dev_peak), enabled, result))
    }

    fun setGameDefaultFrameRateDisabled(enabled: Boolean) = viewModelScope.launch {
        val result = gameDeveloperOptions.setGameDefaultFrameRateDisabled(enabled)
        _toasts.tryEmit(devOptionToast(context.getString(R.string.gt_dev_game_speed), enabled, result))
    }

    /**
     * Picks the package the graphics-driver card acts on and reads what the table holds for it.
     *
     * The read is a provider call that needs no privilege, so the card shows the device's
     * answer even before root/Shizuku is granted — unlike the chips, which stay disabled.
     */
    fun selectAnglePackage(pkg: String?) {
        pkg?.let(::selectGame)
    }

    /** Re-reads the driver for the picked package. */
    fun refreshAngleDriver() = viewModelScope.launch {
        val pkg = _uiState.value.anglePkg ?: return@launch
        val driver = angleDriverOptions.driverFor(pkg)
        _uiState.update { if (it.anglePkg == pkg) it.copy(angleDriver = driver) else it }
    }

    /**
     * Chooses the graphics driver for the picked package, confirmed by a read-back of both
     * lists — the toast reports what the table holds now, including entries other tools wrote,
     * rather than that a command was issued.
     */
    fun setAngleDriver(driver: AngleDriverOptions.Driver) = viewModelScope.launch {
        val pkg = _uiState.value.anglePkg ?: return@launch
        _uiState.update { it.copy(isChangingAngleDriver = true) }
        val outcome = angleDriverOptions.setDriver(pkg, driver)
        val current = angleDriverOptions.driverFor(pkg)
        _uiState.update {
            if (it.anglePkg == pkg) it.copy(angleDriver = current, isChangingAngleDriver = false) else it
        }
        _toasts.tryEmit(
            if (outcome.applied) {
                context.getString(R.string.gt_angle_set, pkg, driverLabel(driver))
            } else {
                context.getString(
                    R.string.gt_angle_no,
                    outcome.refusal ?: context.getString(R.string.gt_angle_no_reason)
                )
            }
        )
    }

    /** Localized driver name. The stored tokens stay the platform's English words. */
    private fun driverLabel(driver: AngleDriverOptions.Driver): String = context.getString(
        when (driver) {
            AngleDriverOptions.Driver.ANGLE -> R.string.gt_angle_angle
            AngleDriverOptions.Driver.NATIVE -> R.string.gt_angle_native
            AngleDriverOptions.Driver.DEFAULT -> R.string.gt_angle_default
        }
    )

    /** Names the setting and what the device did with it — never a success the read-back denies. */
    private fun devOptionToast(
        label: String,
        requested: Boolean,
        state: GameDeveloperOptions.ToggleState
    ): String = when (state.enabled) {
        requested -> context.getString(
            if (requested) R.string.gt_vm_dev_on else R.string.gt_vm_dev_off, label
        )
        null ->
            context.getString(
                R.string.gt_vm_dev_unknown,
                label,
                state.unavailableReason?.let { context.getString(R.string.gt_vm_dev_unknown_reason, it) }.orEmpty()
            )
        else ->
            context.getString(
                R.string.gt_vm_dev_fail,
                label,
                state.unavailableReason?.let { context.getString(R.string.gt_vm_dev_fail_reason, it) }.orEmpty()
            )
    }

    fun toggleAutoForceStop(enabled: Boolean) {
        if (enabled) {
            val canWatch = GamingAccessConsent.allows(context, GamingAccessConsent.USAGE) &&
                permissions.checkStatus(AppPermission.USAGE).isGranted &&
                shellRunner.hasPrivilege()
            if (!canWatch) {
                _toasts.tryEmit(context.getString(R.string.gt_vm_action_blocked))
                return
            }
            if (!AutoForceStopService.start(context)) {
                _toasts.tryEmit(context.getString(R.string.gt_vm_service_start_failed, "AutoForceStopService"))
            }
        } else {
            AutoForceStopService.stop(context)
        }
    }

    /**
     * Arms or disarms the auto game session monitor.
     *
     * Arming refreshes the library first so the monitor's game set is the current one, then
     * starts its service; the service itself reports usage-access and privilege gaps in its
     * notification rather than pretending to watch. The switch follows the service's stop
     * broadcast, like every other service switch on this screen.
     */
    fun toggleGameSession(enabled: Boolean) {
        if (enabled) {
            val canWatch = GamingAccessConsent.allows(context, GamingAccessConsent.USAGE) &&
                permissions.checkStatus(AppPermission.USAGE).isGranted &&
                shellRunner.hasPrivilege()
            if (!canWatch) {
                _toasts.tryEmit(context.getString(R.string.gt_vm_action_blocked))
                return
            }
            syncGames()
            gameSessionManager.setEnabled(true)
            if (!GameSessionService.start(context)) {
                gameSessionManager.setEnabled(false)
                _toasts.tryEmit(context.getString(R.string.gt_vm_service_start_failed, "GameSessionService"))
            }
        } else {
            gameSessionManager.setEnabled(false)
            GameSessionService.stop(context)
        }
    }

    /** Mirrors the monitor's live session holder so the card can name the game being boosted. */
    fun refreshGameSessionPkg() {
        _uiState.update { it.copy(gameSessionPkg = gameSessionManager.sessionActivePkg.value) }
    }

    /**
     * Picks an extra package to freeze at Gaming Mode activation (or removes it when already
     * picked). The store returns the list afterwards, so the UI shows the persisted truth.
     */
    fun toggleExtraSuspendPackage(pkg: String) {
        val newSet = suspendListStore.toggleSuspendPackage(pkg)
        // An app is either kept or frozen, never both. Adding it here drops it from the keep
        // list; the two stores would otherwise hold the same package with opposite meanings,
        // and the engine resolves that overlap as "kept" — the UI must not show it as frozen.
        val exemptAfter = if (pkg in newSet) suspendExemptStore.removeExemptPackage(pkg)
        else suspendExemptStore.getExemptPackages()
        _uiState.update {
            it.copy(
                extraSuspendPackages = newSet,
                suspendExemptPackages = exemptAfter,
                isPickingSuspendPackage = false
            )
        }
    }

    fun removeExtraSuspendPackage(pkg: String) {
        val newSet = suspendListStore.removeSuspendPackage(pkg)
        _uiState.update { it.copy(extraSuspendPackages = newSet) }
    }

    fun showSuspendPicker() {
        _uiState.update { it.copy(isPickingSuspendPackage = true) }
        loadAllApps()
    }

    fun dismissSuspendPicker() {
        _uiState.update { it.copy(isPickingSuspendPackage = false) }
    }

    /**
     * Picks an app to keep running during Gaming Mode (or removes it when already picked).
     * The store returns the set afterwards, so the UI shows the persisted truth.
     */
    fun toggleSuspendExemptPackage(pkg: String) {
        val newSet = suspendExemptStore.toggleExemptPackage(pkg)
        // The same mutual exclusion as [toggleExtraSuspendPackage], in the other direction.
        val suspendAfter = if (pkg in newSet) suspendListStore.removeSuspendPackage(pkg)
        else suspendListStore.getSuspendPackages()
        _uiState.update {
            it.copy(
                suspendExemptPackages = newSet,
                extraSuspendPackages = suspendAfter,
                isPickingSuspendExemptPackage = false
            )
        }
    }

    fun removeSuspendExemptPackage(pkg: String) {
        val newSet = suspendExemptStore.removeExemptPackage(pkg)
        _uiState.update { it.copy(suspendExemptPackages = newSet) }
    }

    fun showSuspendExemptPicker() {
        _uiState.update { it.copy(isPickingSuspendExemptPackage = true) }
        loadSuspendExemptCandidates()
    }

    fun dismissSuspendExemptPicker() {
        _uiState.update { it.copy(isPickingSuspendExemptPackage = false) }
    }

    /**
     * Opens or closes the Gaming Mode card's "Advanced" group and remembers the choice.
     *
     * This is presentation only: it never touches [SuspendExemptStore] or [SuspendListStore], so
     * folding the group cannot change which apps are kept or frozen. The flag is written before the
     * state update so a process death right after the tap keeps the shape the user just chose.
     */
    fun toggleGamingModeAdvanced() {
        val expanded = !_uiState.value.isGamingModeAdvancedExpanded
        gamingModeAdvancedStore.setExpanded(expanded)
        _uiState.update { it.copy(isGamingModeAdvancedExpanded = expanded) }
    }

    /**
     * Loads the keep list's picker source: the packages the sweep can reach, labelled. Reloaded
     * on every picker open (a package installed since the screen opened should be pickable) and
     * once at construction, so the staged list resolves names rather than package names.
     */
    private fun loadSuspendExemptCandidates() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val apps = gamingEngine.suspendCandidatePackages()
                .mapNotNull { pkg ->
                    runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        GameInfo(ai.loadLabel(pm).toString(), pkg, ai.loadIcon(pm))
                    }.getOrNull()
                }
                .sortedBy { it.appName.lowercase() }
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(suspendExemptCandidateApps = apps) }
            }
        }
    }

    /**
     * Starts the game and nothing else.
     *
     * It deliberately does not touch gaming mode: activation changes refresh rate, suspends other
     * apps and turns on Do Not Disturb, and doing that as a side effect of "Launch" applied
     * system-wide changes the user never asked for — and left them applied, because the launch path
     * never called the matching deactivation. Gaming mode is the hero card's switch alone.
     */
    fun launchGame(pkg: String) = viewModelScope.launch {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_cannot_open))
            return@launch
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            _toasts.tryEmit(context.getString(R.string.gt_vm_open_fail, e.message ?: e.javaClass.simpleName))
        }
    }

    /**
     * Switches which set App Compile would cover. Pure selection — it starts nothing.
     *
     * A blocked scope cannot be selected at all: "This Game" under the Global profile has no single
     * package to compile, and showing it as selected would promise a run that would immediately have
     * nothing to do.
     */
    fun onCompileScopeChange(scope: CompileScope) {
        val state = _uiState.value
        if (state.compileTargets[scope]?.selectable != true) return
        _uiState.update { it.copy(compileScope = scope) }
    }

    /**
     * Compiles one game (`speed-profile`) before it is played — the pre-launch pass.
     *
     * Also records the package as the card's single-game scope, so the library
     * button deep-links into the unified App Compile Optimisation system with the
     * game already chosen. Runs on the engine's own scope discipline (the sweep
     * lock serializes it against a full sweep), so the card's busy marker is the
     * only local state: the result toast reports what the platform said.
     */
    fun optimizeGame(pkg: String) = viewModelScope.launch {
        _uiState.update { it.copy(optimizingGamePkg = pkg, compileScope = CompileScope.ThisGame) }
        val result = gamingEngine.runSinglePackageOptimization(pkg)
        _uiState.update { it.copy(optimizingGamePkg = null) }
        val message = when {
            result.skipped -> context.getString(R.string.gt_game_opt_skip, pkg)
            result.succeeded && result.detail.isBlank() ->
                context.getString(R.string.gt_game_opt_done, pkg)
            result.succeeded ->
                context.getString(R.string.gt_game_opt_done_detail, pkg, result.detail)
            else -> context.getString(R.string.gt_game_opt_fail, pkg, result.detail)
        }
        _toasts.emit(message)
    }

    // ---- Resolution Changer Logic ----

    fun onResWidthChange(v: String) = updateResInputs(width = v)
    fun onResHeightChange(v: String) = updateResInputs(height = v)
    fun onResDpiChange(v: String) = updateResInputs(dpi = v)

    /**
     * Switches between Native and Custom and re-seeds the exact fields from what that mode means.
     *
     * Nothing is written here: the fields only describe the pending target, and Apply is still the
     * one action that touches the device. Native seeds from the panel's own size, Custom from the
     * current slider percentage.
     */
    fun onResolutionModeSelected(mode: ResolutionMode) {
        val state = _uiState.value
        if (state.resolutionMode == mode) return
        _uiState.update { it.copy(resolutionMode = mode) }
        syncResolutionInputs()
        revalidateResInputs()
        rememberResolutionInputs()
    }

    /**
     * Moves the Custom slider. Clamped to the panel's own floor so a drag cannot land on a size the
     * platform would refuse, and the exact fields follow so nothing is applied unseen.
     */
    fun onResolutionPercentChange(percent: Int) {
        val state = _uiState.value
        val clamped = percent.coerceIn(state.resolutionMinPercent, 100)
        if (state.resolutionPercent == clamped && state.resolutionMode == ResolutionMode.Custom) return
        _uiState.update { it.copy(resolutionMode = ResolutionMode.Custom, resolutionPercent = clamped) }
        syncResolutionInputs()
        revalidateResInputs()
    }

    /**
     * Writes the chosen scale to the profile — once per drag, not once per pixel of it.
     *
     * A slider emits a value on every frame; persisting each one would rewrite the profile dozens
     * of times for one gesture and make the saved setting depend on where the finger stopped mid-frame.
     */
    fun onResolutionPercentCommitted() {
        if (_uiState.value.resolutionMode != ResolutionMode.Custom) return
        rememberResolutionInputs()
    }

    /**
     * Re-derives the exact fields from the current mode and percentage.
     *
     * The fields are the single source of truth for what Apply writes, so they are re-seeded from
     * the mode rather than left holding whatever the previous mode's numbers were.
     */
    private fun syncResolutionInputs() {
        _uiState.update { state ->
            val target = state.resolutionPendingTarget()
            state.copy(
                widthInput = target?.widthPixels?.toString() ?: "",
                heightInput = target?.heightPixels?.toString() ?: "",
                dpiInput = target?.densityDpi?.toString() ?: ""
            )
        }
        revalidateResInputs()
    }

    /**
     * The snapshot the current mode and percentage describe, or null when the panel is unreadable.
     *
     * Native resolves to the panel's own size; Custom resolves through [DisplayMetricsProvider.scaledBy],
     * which is also what refuses a percentage this screen cannot take.
     */
    private fun UiState.resolutionPendingTarget(): DisplayMetricsProvider.Snapshot? {
        val native = nativeResolution ?: return null
        if (!native.isValid) return null
        return when (resolutionMode) {
            ResolutionMode.Native -> native
            ResolutionMode.Custom -> displayMetrics.scaledBy(resolutionPercent, native)
        }
    }

    /**
     * Applies a typed value.
     *
     * Only reachable in Custom — the fields are read-only in Native, so that the panel's own size
     * cannot drift away from the mode that describes it. The guard is repeated here rather than left
     * to the UI: a state update that silently reinterpreted Native as Custom is exactly the kind of
     * thing a screen change could reintroduce.
     */
    private fun updateResInputs(width: String? = null, height: String? = null, dpi: String? = null) {
        if (_uiState.value.resolutionMode != ResolutionMode.Custom) return
        _uiState.update {
            it.copy(
                widthInput = width?.take(16) ?: it.widthInput,
                heightInput = height?.take(16) ?: it.heightInput,
                dpiInput = dpi?.take(16) ?: it.dpiInput
            )
        }
        revalidateResInputs()
        rememberResolutionInputs()
    }

    /**
     * Reads the display through the shared [DisplayMetricsProvider] and, when a privileged channel
     * exists, through `wm size` / `wm density` as well.
     *
     * The two are not interchangeable: the metrics report the resolution *currently in force*, so
     * they follow an existing override, while `wm` also names the panel's own resolution. Presets
     * are therefore built from the `wm` reading whenever it is available, and the source of the
     * numbers is published so the screen can attribute them.
     */
    private fun refreshResolutionState() {
        if (_uiState.value.isApplyingResolution) return
        resolutionRefreshJob?.cancel()
        resolutionRefreshJob = viewModelScope.launch {
            val metrics = displayMetrics.current()
            val wm = readWmState()

            val native = wm?.physical ?: metrics.takeIf { it.isValid }
            val override = wm?.override
            val minPercent = minOverridePercent(native)

            _uiState.update { state ->
                // Keep whatever the user has already typed; only seed the fields on the first read.
                val seed = state.widthInput.isBlank() && state.heightInput.isBlank()
                val applied = override ?: native
                state.copy(
                    nativeResolution = native,
                    resolutionSource = when {
                        wm != null -> DisplayMetricsProvider.Source.SHELL_WM.plainLabel
                        native != null -> metrics.source.plainLabel
                        else -> DisplayMetricsProvider.Source.UNAVAILABLE.plainLabel
                    },
                    activeOverride = override,
                    resolutionStateVerified = wm != null,
                    resolutionMinPercent = minPercent,
                    // A floor that moved above the stored scale (a different panel) would leave the
                    // slider pinned past its own end, so the percentage is re-clamped on every read.
                    resolutionPercent = state.resolutionPercent.coerceIn(minPercent, 100),
                    widthInput = if (seed) applied?.widthPixels?.toString() ?: "" else state.widthInput,
                    heightInput = if (seed) applied?.heightPixels?.toString() ?: "" else state.heightInput,
                    dpiInput = if (seed) applied?.densityDpi?.toString() ?: "" else state.dpiInput
                )
            }
            revalidateResInputs()
        }
    }

    /**
     * Lowest percentage this panel accepts, by asking [DisplayMetricsProvider.scaledBy] itself.
     *
     * Sweeping the real function rather than re-deriving its two limits keeps the slider's floor and
     * the platform's refusal in agreement: if the density or surface-size rule changes, the slider
     * follows without a second copy of the arithmetic. Returns 100 when nothing smaller is legal, so
     * the slider degrades to a single position instead of an inverted range.
     */
    private fun minOverridePercent(native: DisplayMetricsProvider.Snapshot?): Int {
        if (native == null || !native.isValid) return 100
        return (MIN_OVERRIDE_PERCENT..100).firstOrNull {
            displayMetrics.scaledBy(it, native) != null
        } ?: 100
    }

    /**
     * Re-checks the typed values and publishes the reason they cannot be applied, if any.
     *
     * Everything rejected here is something the platform or the system UI genuinely cannot handle;
     * values that merely deserve caution are allowed through and confirmed instead.
     */
    private fun revalidateResInputs() {
        _uiState.update { it.copy(resValidationError = validateResInputs(it)) }
    }

    private fun validateResInputs(state: UiState): String? {
        val native = state.nativeResolution
        val width = state.widthInput.trim().toIntOrNull()
        val height = state.heightInput.trim().toIntOrNull()
        val dpi = state.dpiInput.trim().toIntOrNull()

        if (state.widthInput.isBlank() || state.heightInput.isBlank() || state.dpiInput.isBlank()) {
            return context.getString(R.string.gt_vm_res_fill)
        }
        if (width == null || height == null || dpi == null) return context.getString(R.string.gt_vm_res_whole)

        val min = DisplayMetricsProvider.MIN_DIMENSION_PX
        if (width < min || height < min) return context.getString(R.string.gt_vm_res_min, min)
        if (dpi < DisplayMetricsProvider.MIN_DENSITY_DPI || dpi > DisplayMetricsProvider.MAX_DENSITY_DPI) {
            return context.getString(
                R.string.gt_vm_res_dpi,
                DisplayMetricsProvider.MIN_DENSITY_DPI,
                DisplayMetricsProvider.MAX_DENSITY_DPI
            )
        }
        if (native != null && native.isValid) {
            val maxWidth = native.widthPixels * MAX_SUPERSAMPLE_FACTOR
            val maxHeight = native.heightPixels * MAX_SUPERSAMPLE_FACTOR
            if (width > maxWidth || height > maxHeight) {
                return context.getString(
                    R.string.gt_vm_res_big,
                    MAX_SUPERSAMPLE_FACTOR,
                    native.sizeLabel
                )
            }
        }
        return null
    }

    /**
     * Applies the typed values, asking for confirmation first when they are risky but legal.
     *
     * The confirmation cases are real hazards rather than a blanket warning: an aspect ratio the
     * panel does not have letterboxes or crops the system UI, and rendering above the native pixel
     * count costs GPU time for no visible gain on this panel.
     */
    fun applyResolutionChanges() {
        val state = _uiState.value
        val error = validateResInputs(state)
        if (error != null) {
            _uiState.update { it.copy(resValidationError = error) }
            logRes(context.getString(R.string.gt_vm_res_not_changed, error))
            return
        }
        val target = DisplayMetricsProvider.Snapshot(
            widthPixels = state.widthInput.trim().toInt(),
            heightPixels = state.heightInput.trim().toInt(),
            densityDpi = state.dpiInput.trim().toInt(),
            source = DisplayMetricsProvider.Source.SHELL_WM
        )

        val warning = resolutionWarning(target, state.nativeResolution)
        if (warning != null) {
            pendingResApply = target
            _uiState.update { it.copy(resWarning = warning) }
        } else {
            executeResolution(target)
        }
    }

    private fun resolutionWarning(
        target: DisplayMetricsProvider.Snapshot,
        native: DisplayMetricsProvider.Snapshot?
    ): String? {
        if (native == null || !native.isValid) {
            return context.getString(R.string.gt_vm_res_warn_unknown, target.label)
        }
        val nativeAspect = maxOf(native.widthPixels, native.heightPixels).toFloat() /
            minOf(native.widthPixels, native.heightPixels)
        val targetAspect = maxOf(target.widthPixels, target.heightPixels).toFloat() /
            minOf(target.widthPixels, target.heightPixels)
        if (abs(targetAspect - nativeAspect) / nativeAspect > MAX_ASPECT_DRIFT) {
            return context.getString(R.string.gt_vm_res_warn_shape, target.sizeLabel, native.sizeLabel)
        }
        if (target.widthPixels > native.widthPixels || target.heightPixels > native.heightPixels) {
            return context.getString(R.string.gt_vm_res_warn_bigger, target.sizeLabel, native.sizeLabel)
        }
        return null
    }

    fun confirmResWarning() {
        _uiState.update { it.copy(resWarning = null) }
        pendingResApply?.let { executeResolution(it) }
        pendingResApply = null
    }

    fun dismissResWarning() {
        _uiState.update { it.copy(resWarning = null) }
        pendingResApply = null
        logRes(context.getString(R.string.gt_vm_res_cancelled))
    }

    fun resetResolutionChanges() {
        runResolutionChange {
            val (sizeArgs, densityArgs) = DisplayOverrideCommands.reset
            val size = runDisplayWrite(sizeArgs)
            val density = runDisplayWrite(densityArgs)

            if (!size.isSuccess) logRes(context.getString(R.string.gt_vm_res_size_fail, failureDetail(size)))
            if (!density.isSuccess) logRes(context.getString(R.string.gt_vm_res_density_fail, failureDetail(density)))

            val after = readWmState()
            when {
                after == null ->
                    if (size.isSuccess && density.isSuccess) {
                        logRes(context.getString(R.string.gt_vm_res_reset_unconfirmed))
                    }
                after.override == null ->
                    logRes(context.getString(R.string.gt_vm_res_reset_done, after.physical.label))
                else -> logRes(context.getString(R.string.gt_vm_res_still, after.override.label))
            }
        }
    }

    private fun executeResolution(target: DisplayMetricsProvider.Snapshot) {
        runResolutionChange {
            val before = readWmState() ?: run {
                logRes(context.getString(R.string.gt_res_state_unverified))
                return@runResolutionChange
            }
            // Size before density: the density that suits a size is only meaningful once it is set.
            val (sizeArgs, densityArgs) = DisplayOverrideCommands.apply(target)
            val size = runDisplayWrite(sizeArgs)
            val density = if (size.isSuccess) {
                runDisplayWrite(densityArgs)
            } else {
                null
            }

            if (!size.isSuccess) {
                logRes(context.getString(R.string.gt_vm_res_size_only_fail, failureDetail(size)))
                return@runResolutionChange
            }
            if (density != null && !density.isSuccess) {
                // A size without its density is the half-applied display this feature exists to
                // avoid: the screen is rescaled but the UI stays at the old sharpness. Put the
                // previous pair back and say the change did not happen, instead of leaving the
                // device in a state the user never asked for.
                val restored = restoreResolution(before)
                logRes(
                    context.getString(
                        if (restored) R.string.gt_vm_res_density_rolled_back
                        else R.string.gt_vm_res_density_partial,
                        failureDetail(density)
                    )
                )
                return@runResolutionChange
            }

            // `wm` exits 0 without checking the value took, so the read-back is what decides.
            val after = readWmState()
            val applied = after?.override ?: after?.physical
            when {
                applied == null -> logRes(context.getString(R.string.gt_vm_res_set_unconfirmed, target.label))
                applied.isSameSizeAndDensity(target) -> logRes(context.getString(R.string.gt_vm_res_set_done, target.label))
                else -> logRes(context.getString(R.string.gt_vm_res_mismatch, target.label, applied.label))
            }
        }
    }

    private fun runResolutionChange(change: suspend () -> Unit) {
        viewModelScope.launch {
            if (_uiState.value.isApplyingResolution) return@launch
            resolutionRefreshJob?.cancel()
            _uiState.update {
                it.copy(isApplyingResolution = true, activeOverride = null, resolutionStateVerified = false)
            }
            try {
                if (requirePrivilegeForResolution()) change()
            } finally {
                _uiState.update { it.copy(isApplyingResolution = false) }
                refreshResolutionState()
            }
        }
    }

    /**
     * Undoes a size write that could not be paired with its density.
     *
     * @return true only when the previous pair is confirmed by a read-back, so the caller never
     *   claims a rollback it did not achieve.
     */
    private suspend fun restoreResolution(before: DisplayOverrideCommands.Readback): Boolean {
        before.restoreCommands.forEach { runDisplayWrite(it) }
        return readWmState() == before
    }

    private suspend fun runDisplayWrite(args: List<String>): ShellRunner.ExecResult {
        // Privileged-only: `cmd window` is unreachable from the app UID, so the fallback would
        // turn this write into a silent no-op the caller cannot distinguish from success.
        val result = shellRunner.execPrivilegedOnly(*args.toTypedArray())
        val backend = result.backend?.let {
            context.getString(R.string.gt_command_backend_uid, it.transport.name, it.uid)
        } ?: context.getString(R.string.gt_command_backend_unavailable)
        logRes(context.getString(R.string.gt_command_result, args.joinToString(" "), backend, result.exitCode))
        return result
    }

    /** @return true when a privileged channel exists; logs the real reason when it does not. */
    private suspend fun requirePrivilegeForResolution(): Boolean {
        if (com.catsmoker.app.screens.gaming.mode.GamingEnvironment.hasExternalDisplay(context)) {
            logRes(context.getString(R.string.gt_res_external_display_blocked))
            return false
        }
        val privileged = withContext(Dispatchers.IO) { shellRunner.hasPrivilege() }
        if (!privileged) {
            logRes(context.getString(R.string.gt_vm_res_log_priv))
            _toasts.tryEmit(context.getString(R.string.gt_vm_res_need))
        }
        return privileged
    }

    /** Missing either reading leaves the current override state unverified. */
    private suspend fun readWmState(): DisplayOverrideCommands.Readback? = withContext(Dispatchers.IO) {
        if (!shellRunner.hasPrivilege()) return@withContext null
        val (sizeArgs, densityArgs) = DisplayOverrideCommands.readback
        // Privileged-only, for the same reason as the write: a degraded app-UID `wm` call fails
        // and would be read here as "the phone would not confirm it", blaming the device for a
        // transport the caller never had.
        val sizeOut = shellRunner.execPrivilegedOnly(*sizeArgs.toTypedArray()).takeIf { it.isSuccess }?.stdout.orEmpty()
        val densityOut = shellRunner.execPrivilegedOnly(*densityArgs.toTypedArray()).takeIf { it.isSuccess }?.stdout.orEmpty()
        DisplayOverrideCommands.parseReadback(sizeOut, densityOut)
    }

    private fun failureDetail(result: ShellRunner.ExecResult): String =
        result.text.takeIf { it.isNotBlank() }
            ?.let { context.getString(R.string.gt_vm_res_fail_detail, it.lineSequence().first().trim()) }
            .orEmpty()

    private fun logRes(m: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _uiState.update { it.copy(resLog = appendResLog(it.resLog, "[$time] $m")) }
    }

    private companion object {
        /**
         * Legacy form of the resolution choice, written into the profile's existing `resolutionId`
         * field so the stored shape stays readable by builds that predate the mode/percent pair.
         */
        const val RESOLUTION_ID_NATIVE = "native"
        const val RESOLUTION_ID_SCALE_PREFIX = "scale_"

        /** Lowest percentage the Custom slider will offer, before the panel's own limits raise it. */
        const val MIN_OVERRIDE_PERCENT = 25

        /**
         * The one compile filter the sweep runs.
         *
         * `speed` is the only mode with a gaming rationale and the one the reference project uses;
         * the picker that used to offer `verify`/`quicken`/`speed-profile` alongside it was removed
         * because two of those make a game slower, which is not a choice worth presenting.
         */
        const val BOOSTER_MODE = "speed"

        /** Beyond this the target's aspect ratio no longer matches the panel's. */
        const val MAX_ASPECT_DRIFT = 0.02f

        /** Rendering further above native than this is refused outright, not just warned about. */
        const val MAX_SUPERSAMPLE_FACTOR = 2
        const val TAG = "GamingToolsViewModel"
    }
}

/** Size and density equality, ignoring which API each reading came from. */
private fun DisplayMetricsProvider.Snapshot.isSameSizeAndDensity(
    other: DisplayMetricsProvider.Snapshot?
): Boolean = other != null &&
    widthPixels == other.widthPixels &&
    heightPixels == other.heightPixels &&
    densityDpi == other.densityDpi
