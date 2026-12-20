package com.catsmoker.app.screens.editgamefiles

import com.catsmoker.app.platform.io.InputTooLargeException
import com.catsmoker.app.platform.io.readBoundedBytes

import com.catsmoker.app.R

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.editgamefiles.games.genshin.GenshinConfigTemplate
import com.catsmoker.app.screens.editgamefiles.games.grid.GridPreferences
import com.catsmoker.app.screens.editgamefiles.games.newstate.NewStateIniTransform
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgBackupPairing
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgExportPlan
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgGameManagerFps
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgProfilePreview
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSafAccess
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSavePatcher
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSaveSelection
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSaveVerification
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserCustom
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserCustomLock
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserSettings
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUploadPlan
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgWriteGuard
import com.catsmoker.app.screens.editgamefiles.games.roblox.RobloxConfig
import com.catsmoker.app.screens.editgamefiles.games.starrail.HsrGameManager
import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaConfigManager
import com.catsmoker.app.platform.storage.SafGrants
import com.catsmoker.app.screens.editgamefiles.model.GameConfig
import com.catsmoker.app.screens.editgamefiles.model.GameProfile
import com.catsmoker.app.screens.editgamefiles.model.GameType
import com.catsmoker.app.screens.editgamefiles.model.GameUploadTarget
import com.catsmoker.app.screens.editgamefiles.storage.ConfigBackupStore
import com.catsmoker.app.screens.editgamefiles.storage.ProfilePushPlan
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.EnumMap
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class EditGameFilesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shellRunner: ShellRunner,
    private val hsrGameManager: HsrGameManager,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    data class ScopedDocument(val game: GameType, val fileIndex: Int, val uri: Uri)

    sealed class EditEvent {
        data class Toast(val message: String, val isLong: Boolean = false) : EditEvent()
        object LaunchFilePicker : EditEvent()
        data object LaunchSafPicker : EditEvent()
        /**
         * Launches the folder picker, optionally at a starting location — [initialUri] is the
         * game's `Android/data/<package>` tree from [PubgSafAccess], null on Android 10 and
         * below where it was reachable anyway. The hint only moves the picker's initial view;
         * the grant is still exactly what the user confirms.
         */
        data class LaunchFolderPicker(val initialUri: Uri? = null) : EditEvent()
        /**
         * Opens the SAF "create document" picker for a detached export. The suggested name is the
         * only thing the picker needs; the bytes are already resolved and held by the view model
         * until the picker answers, so a cancelled picker costs nothing.
         */
        data class LaunchExportDocument(val suggestedName: String) : EditEvent()
        object ShowZArchiverDialog : EditEvent()
        /**
         * Opens the Shizuku app so the user can start the service. Emitted instead of a bare
         * "Shizuku is not running" toast: that message told the user what was missing with no
         * way to fix it from where they were.
         */
        object OpenShizukuApp : EditEvent()
    }

    /** Which card started the running job. One job at a time: the active card shows the bar + spinner, the rest only disable. */
    enum class BusyArea {
        PROFILE_PUSH,
        CUSTOM_UPLOAD,
        SAVE_READ,
        SAVE_APPLY,
        RESET,
        RESTORE,
        BACKUP_DELETE,
        PREVIEW,
        EXPORT
    }

    data class UiState(
        val isLoading: Boolean = false,
        val busyArea: BusyArea? = null,
        val selectedGame: GameType = GameType.NONE,
        val checkingInstalls: Boolean = true,
        val installRevision: Int = 0,
        val installedPackages: Map<GameType, String> = emptyMap(),
        /**
         * Per-game install state, probed once when the screen opens — `null` = not probed yet,
         * so a chip can show "unknown" instead of guessing. The profile games used to have no
         * surface for this at all (the fact came out only when LAUNCH GAME was pressed), which
         * is why selecting a not-installed game looked identical to selecting an installed one
         * until the very last step.
         */
        val installedGames: Map<GameType, Boolean> = emptyMap(),
        val selectedProfile: Int = 0,
        /**
         * True when the selected profile's push must read the device's file first — to keep its
         * own `[BackUp DeviceProfile]` tail (PUBG's `UserCustom.ini`) or to patch the save's
         * fields in place (`Active.sav` profiles). The method chooser hides ZARCHIVER while set:
         * a manual copy cannot read the current file, so it could neither preserve that section
         * nor patch the values the profile names.
         */
        val selectedProfileNeedsExistingFile: Boolean = false,
        /**
         * The `UserCustom.ini` generator's selections, as upstream spinner positions. Only the
         * generated UserCustom profile reads them; they reset when the game changes so a
         * selection cannot leak from one game to the next. Every change clears
         * [profilePreview], because a preview measured for the previous options describes a
         * different payload.
         */
        val generatorOptions: PubgUserCustom.GeneratorOptions = PubgUserCustom.GeneratorOptions(),
        /**
         * True when the selected profile is the *generated* `UserCustom.ini` one — the only
         * profile whose bytes come from [generatorOptions]. The profile card renders the
         * generator controls only while this is set, so the save profiles (whose bytes are
         * patched, not generated) never show a template editor that would do nothing.
         */
        val showGeneratorOptions: Boolean = false,
        /**
         * The `UserSettings.ini` profile's two options, as upstream dropdown positions: sound
         * quality (Default/Low/High/Ultra) and water reflection (Disable/Enable). Only that
         * profile reads them; they reset when the game changes for the same reason
         * [generatorOptions] does. Every change clears [profilePreview].
         */
        val userSettingsSound: Int = 0,
        val userSettingsWater: Int = 0,
        /**
         * True when the selected profile is the generated `UserSettings.ini` one. It shares
         * [GameProfile.assetPath] == null and the preserve flag with the `UserCustom.ini`
         * profile, so the two need distinct flags: showing the fourteen `UserCustom` spinners
         * under a file they do not write would promise edits the push would not make.
         */
        val showUserSettingsOptions: Boolean = false,
        /**
         * What the last preview found: how many entries the profile carries, how many the file
         * holds, and how many a write would remove. Null until a preview runs (or after the
         * selection changes) — the card then shows no preview rather than a stale one.
         */
        val profilePreview: PubgProfilePreview.Result? = null,
        /** True while APPLY is waiting for the user to accept a replacement that removes entries. */
        val showReplaceConfirm: Boolean = false,
        /** String-resource IDs of the selected game's profile labels — resolved in Compose so a language switch re-renders them (a resolved string cached here would survive `recreate()` in the old language). */
        val profileLabelResIds: List<Int> = emptyList(),
        /**
         * The selected game's own config-file name for UI labels — the reset button and its
         * dialog once hardcoded "ACTIVE.SAV" and showed it under Genshin too. Null when no
         * game is selected; the reset button itself is hidden when the game has no reset.
         */
        val configFileLabel: String? = null,
        /**
         * The selected game's package name, so the GAME NOT FOUND card can name the exact
         * package the probe looked for instead of a one-size-fits-all claim. The card's
         * message once hardcoded "no PUBG-family package …" and said it under Genshin, whose
         * probe never looks at a PUBG package at all. Null for the embedded editors (their
         * packages resolve inside their own managers) — they render their own failure cards.
         */
        val gamePackageName: String? = null,
        val canReset: Boolean = false,
        /** Custom upload is a PUBG `Active.sav` affordance — hidden for games with templated configs. */
        val canUploadCustom: Boolean = false,
        /** Supported custom-file types for the selected game, in display order. */
        val uploadTargets: List<GameUploadTarget> = emptyList(),
        /** Index into [uploadTargets]; changing it clears the picked file. */
        val selectedUploadTarget: Int = 0,
        /** Resolved destination of the selected type, shown before the user commits. */
        val uploadDestination: String? = null,
        /** The inline save editor exists for this game — PUBG's verified GVAS layout only. */
        val canPatchSave: Boolean = false,
        /**
         * True when the selected game's file opens only under root
         * ([GameConfig.rootOnlyIniPath] — PUBG: New State, backlog item M168): the method chooser never
         * appears, the profile card carries the root note, and the restore chooser offers only
         * the root channel.
         */
        val rootOnlyIni: Boolean = false,
        /**
         * What the game's save actually holds, read through the editor's channel. Null until a
         * read succeeds; the editor's chips stay disabled until then — it edits the values the
         * file carries, never assumed defaults.
         */
        val saveRead: PubgSavePatcher.ReadResult? = null,
        /**
         * The last apply's read-back — what the file holds *now*, per the house rule that the
         * device's own answer is the report. Null when nothing has been applied yet.
         */
        val savePatchReport: String? = null,
        /** The save editor's pending edits, keyed by property name — chip selections before APPLY. */
        val saveEdits: Map<String, Int> = emptyMap(),
        /** Display name of the picked import file; null until one is chosen. */
        val selectedFileName: String? = null,
        val showMethodChooser: Boolean = false,
        val showResetChooser: Boolean = false,
        /** Saved backups of the selected game's config, newest first — populated when the dialog opens. */
        val backups: List<ConfigBackupStore.Entry> = emptyList(),
        val showBackupDialog: Boolean = false,
        val showRestoreChooser: Boolean = false,
        /**
         * "Show anyway" override for a confirmed-missing install. False until the user taps
         * the small secondary button on the GAME NOT FOUND card — then the profile editor
         * renders below the card even though the probe still says absent. Reset on every
         * game selection (each game needs its own explicit tap); re-probes never clear it,
         * so installing/uninstalling while the screen sits open keeps the user's choice.
         * The card itself stays visible while set — the screen never pretends the game is
         * installed.
         */
        val showEditorAnyway: Boolean = false,
        val scopedDocument: ScopedDocument? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<EditEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<EditEvent> = _events.asSharedFlow()

    private val gameConfigs: MutableMap<GameType, GameConfig> = EnumMap(GameType::class.java)
    private val customUploadPrefs by lazy { context.getSharedPreferences("custom_upload_prefs", Context.MODE_PRIVATE) }

    private var selectedFileUri: Uri? = null
    /** Bytes resolved by EXPORT AS FILE, held only until the document picker answers. */
    private var pendingExportBytes: ByteArray? = null
    private var pendingExportName: String? = null
    private var pendingAction: (() -> Unit)? = null
    private var customPackagePending: String? = null
    private var pendingRestore: ConfigBackupStore.Entry? = null

    /**
     * The bytes the last shown preview was measured against. Both write paths re-read the target
     * and compare, so a plan cannot be applied to a file the game rewrote between preview and
     * write (see [PubgWriteGuard]).
     */
    private var previewGuard: PubgWriteGuard.Guard? = null

    private val backupStore by lazy { ConfigBackupStore(context) }

    init {
        initializeGameConfigs()
        savedState.get<String>(SELECTED_GAME)?.let(::savedGame)?.let { game ->
            updateGameSelection(game, savedState.get<Boolean>(SHOW_EDITOR_ANYWAY) == true)
            val document = savedState.get<Bundle>(SCOPED_DOCUMENT_RESULT)
            val uri = document?.getString("uri")?.toUri()
            if (document != null && uri != null && document.getString("game") == game.name) {
                _uiState.update { it.copy(scopedDocument = ScopedDocument(game, document.getInt("file"), uri)) }
            }
        }
        probeInstallStates()
    }

    private fun savedGame(name: String): GameType? = GameType.entries.firstOrNull { it.name == name }

    private fun initializeGameConfigs() {
        populateGameConfigs(gameConfigs)
    }

    /**
     * One package-manager probe per game, off the main thread, so every picker row can show
     * install state up front. Public: the ON_RESUME hook and the GAME NOT FOUND card's
     * Re-check button re-run it — the probe ran once per view model for most of this screen's
     * life, which made the dots lie after an install/uninstall while the app stayed open: the
     * user installs the game, comes back, and the red dot claims it is still missing.
     * [PackageManager.getPackageInfo] — the same check WuWa's own
     * editor makes (`WuwaConfigViewModel.refresh`), not `getLaunchIntentForPackage`: a
     * launch intent can be null for a real install (games that ship no MAIN launcher
     * activity, or launcher-disabled installs), and the dot must not call that "not
     * installed". What a game without a launch intent *does* break is launching, which is
     * why the launch button's own probe stays `getLaunchIntentForPackage` — it reports the
     * device's honest "Game not installed" when the launcher is what's missing.
     *
     * Package ownership: every game's package set has one owner. Profile games and Genshin
     * carry theirs in [gameConfigs]; WuWa's and GRID's live as constants in their editors
     * ([WuwaConfigManager.PACKAGE], [GridPreferences.PACKAGE]); HSR's five variants live only
     * in [HsrGameManager] — the manager answers the probe itself. The root-only dynamic sweep
     * (HSR store variants beyond the known five) stays the editor's load-time probe; a variant
     * found only there shows "unknown" here rather than a false "not installed".
     */
    private var installProbeJob: Job? = null

    fun probeInstallStates() {
        installProbeJob?.cancel()
        _uiState.update { it.copy(checkingInstalls = true) }
        installProbeJob = viewModelScope.launch(Dispatchers.IO) {
            val results = fileEngineeringGames.mapValues { (_, definition) ->
                definition.probeInstallation(::probePackage)
            }
            withContext(Dispatchers.Main) {
                _uiState.update { state -> state.copy(
                    checkingInstalls = false,
                    installRevision = state.installRevision + 1,
                    installedGames = results.mapNotNull { (game, result) -> result.installed?.let { game to it } }.toMap(),
                    installedPackages = results.mapNotNull { (game, result) -> result.installedPackage?.let { game to it } }.toMap()
                ) }
            }
        }
    }

    /**
     * One package-manager probe: true = installed, false = query answered and the package is
     * not there, null = the query threw (package-visibility filtering) — "unknown", never a
     * false "not installed". This is what lets a dot say "I don't know" instead of guessing.
     */
    private fun probePackage(pkg: String): Boolean? = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        null
    }

    /**
     * Selecting a game. Editor-backed entries (including Roblox — [GameType.embeddedEditor])
     * select like any other game: the screen swaps its body to that game's inline editor, and
     * every profile-push control below is hidden for them, because their editors own their
     * games' files and pushing a bundled template over them is exactly what those games must
     * not get.
     */
    fun onGameSelected(game: GameType) {
        savedState[SELECTED_GAME] = game.name
        savedState[SHOW_EDITOR_ANYWAY] = false
        savedState.get<Bundle>(SCOPED_DOCUMENT_REQUEST)?.let { request ->
            savedState[SCOPED_DOCUMENT_REQUEST] = Bundle(request).apply { putBoolean("invalidated", true) }
        }
        savedState.remove<Bundle>(SCOPED_DOCUMENT_RESULT)
        updateGameSelection(game, showAnyway = false)
        probeInstallStates()
    }

    private fun updateGameSelection(game: GameType, showAnyway: Boolean) {
        val config = gameConfigs[game]
        val uploadTargets = config?.uploadTargets.orEmpty()
        selectedFileUri = null
        _uiState.update {
            it.copy(
                selectedGame = game,
                selectedProfile = 0,
                generatorOptions = PubgUserCustom.GeneratorOptions(),
                showGeneratorOptions = isGeneratedProfile(config?.profiles?.firstOrNull()),
                userSettingsSound = 0,
                userSettingsWater = 0,
                showUserSettingsOptions = isUserSettingsProfile(config?.profiles?.firstOrNull()),

                selectedProfileNeedsExistingFile =
                    ProfilePushPlan.needsExistingFile(config?.profiles?.firstOrNull()),
                profileLabelResIds = config?.profiles?.map(GameProfile::labelRes).orEmpty(),
                configFileLabel = config?.resetFileLabel,
                // The exact package the GAME NOT FOUND card should name — the one the probe
                // actually checked, not a family-level guess.
                gamePackageName = fileEngineeringGames[game]?.storePackage,
                canReset = config?.resetFilePath != null,
                canUploadCustom = config?.allowCustomUpload == true,
                uploadTargets = uploadTargets,
                selectedUploadTarget = 0,
                uploadDestination = uploadTargets.firstOrNull()
                    ?.destination(Environment.getExternalStorageDirectory().path),
                selectedFileName = null,
                canPatchSave = config?.supportsSavePatching == true,
                rootOnlyIni = config?.rootOnlyIniPath != null,
                // A fresh selection starts the editor from "read the file first" — a stale
                // read from the previously selected game would describe the wrong file.
                saveRead = null,
                savePatchReport = null,
                saveEdits = emptyMap(),
                // Each game needs its own explicit "Show anyway" tap — a carried-over
                // override would reveal a different game's editor unasked.
                showEditorAnyway = showAnyway,
                profilePreview = null,
                showReplaceConfirm = false,
                scopedDocument = null
            )
        }
        previewGuard = null
    }
    /** One generator spinner position changed; the payload a push would build changed with it. */
    fun onGeneratorOptionsChanged(options: PubgUserCustom.GeneratorOptions) {
        _uiState.update {
            it.copy(
                generatorOptions = options,
                profilePreview = null,
                showReplaceConfirm = false
            )
        }
        previewGuard = null
    }

    /**
     * One `UserSettings.ini` option changed. Same invalidation as
     * [onGeneratorOptionsChanged]: the stored preview described the previous two CVar values.
     */
    fun onUserSettingsOptionsChanged(sound: Int, water: Int) {
        _uiState.update {
            it.copy(
                userSettingsSound = sound,
                userSettingsWater = water,
                profilePreview = null,
                showReplaceConfirm = false
            )
        }
        previewGuard = null
    }

    fun onProfileSelected(profile: Int) {
        val config = gameConfigs[_uiState.value.selectedGame]
        val selected = config?.profiles?.getOrNull(profile)
        val needsExisting = ProfilePushPlan.needsExistingFile(selected)
        _uiState.update {
            it.copy(
                selectedProfile = profile,
                selectedProfileNeedsExistingFile = needsExisting,
                showGeneratorOptions = isGeneratedProfile(selected),
                showUserSettingsOptions = isUserSettingsProfile(selected),
                // The stored preview describes the previous profile's write; keeping it would
                // put another profile's counts above this one's APPLY button.
                profilePreview = null,
                showReplaceConfirm = false
            )
        }
        previewGuard = null
    }

    /**
     * A profile whose bytes are generated at push time ([GameProfile.assetPath] is null) *and*
     * that generates a `UserCustom.ini` section ([GameProfile.preserveDeviceProfileBackup]) —
     * the only profile the generator controls describe. A generated save profile has no asset
     * because it patches the device's save, and must not show a template editor.
     */
    private fun isGeneratedProfile(profile: GameProfile?): Boolean =
        profile != null && profile.assetPath == null && profile.preserveDeviceProfileBackup &&
            profile.targetFile == USER_CUSTOM_INI

    /**
     * The generated `UserSettings.ini` profile — the counterpart of [isGeneratedProfile], keyed
     * on the file the profile writes rather than on the preserve flag both generated profiles
     * share. Its bytes come from [UiState.userSettingsSound] and [UiState.userSettingsWater].
     */
    private fun isUserSettingsProfile(profile: GameProfile?): Boolean =
        profile != null && profile.assetPath == null && profile.targetFile == USER_SETTINGS_INI


    /**
     * The GAME NOT FOUND card's small secondary "Show anyway" action: reveals the profile
     * editor below the card even though the probe says absent. One-way — once shown it
     * stays shown until another game is selected (which resets it) or the screen's
     * ViewModel is cleared. Installed/unknown games never need it; the screen only offers
     * the button when the probe confirmed "no".
     */
    fun onShowEditorAnyway() {
        savedState[SHOW_EDITOR_ANYWAY] = true
        _uiState.update { it.copy(showEditorAnyway = true) }
    }

    fun beginScopedDocumentPick(game: GameType, fileIndex: Int): Boolean {
        if (game != _uiState.value.selectedGame ||
            additionalGameEditors[game]?.files?.getOrNull(fileIndex) == null ||
            savedState.get<Bundle>(SCOPED_DOCUMENT_REQUEST) != null) return false
        savedState[SCOPED_DOCUMENT_REQUEST] = Bundle().apply {
            putString("game", game.name)
            putInt("file", fileIndex)
        }
        return true
    }

    fun completeScopedDocumentPick(uri: Uri?) {
        val request = savedState.remove<Bundle>(SCOPED_DOCUMENT_REQUEST) ?: return
        val game = _uiState.value.selectedGame
        if (uri == null || request.getBoolean("invalidated") || request.getString("game") != game.name) return
        savedState[SCOPED_DOCUMENT_RESULT] = request.apply { putString("uri", uri.toString()) }
        _uiState.update { it.copy(scopedDocument = ScopedDocument(game, request.getInt("file"), uri)) }
    }

    fun onScopedDocumentHandled(document: ScopedDocument) {
        if (_uiState.value.scopedDocument != document) return
        savedState.remove<Bundle>(SCOPED_DOCUMENT_RESULT)
        _uiState.update { it.copy(scopedDocument = null) }
    }

    fun onApplyProfile() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        // A root-only config (New State) has no asset to push and no channel but root: run its
        // transform directly, never the method chooser — none of its entries could reach the
        // file, and offering them would be a promise they cannot keep.
        if (config.rootOnlyIniPath != null) {
            applyRootOnlyIni(config)
            return
        }
        val profile = requireSelectedProfile(config) ?: return
        // Only the PUBG profiles have a replace-or-patch shape to preview; a whole-file template
        // (Genshin) goes straight to the chooser as before.
        if (config.packageName !in PUBG_PACKAGES.values) {
            _uiState.update { it.copy(showMethodChooser = true) }
            return
        }
        launchIoWithLoading(BusyArea.PREVIEW) {
            if (gameConfigs[_uiState.value.selectedGame] !== config || selectedProfileOf(config) != profile) {
                return@launchIoWithLoading false
            }
            val preview = previewOf(config, profile)
            withContext(Dispatchers.Main) { handlePreviewBeforePush(preview) }
            true
        }
    }

    /** What the destination file holds, or that no channel could read it. */
    private sealed interface PreviewRead {
        data class Known(
            val result: PubgProfilePreview.Result,
            val guard: PubgWriteGuard.Guard?
        ) : PreviewRead

        /** No privileged channel answered, so the change genuinely cannot be previewed. */
        data object Unreadable : PreviewRead
    }

    private suspend fun previewOf(
        config: GameConfig,
        profile: GameProfile?
    ): PreviewRead {
        val bytes = readTargetBytes(targetPathOf(config, profile)) ?: return PreviewRead.Unreadable
        val result = PubgProfilePreview.of(bytes, assetBytes(config, profile), profile, config.requiresDeviceModel)
        // The guard travels with the preview: every write path re-reads the target and compares,
        // so a plan measured before the game rewrote its file cannot be applied to the new one.
        val guard = PubgWriteGuard.guardOf(
            config.packageName,
            profile?.targetFile ?: config.saveFile,
            bytes.takeIf { it.isNotEmpty() }
        )
        return PreviewRead.Known(result, guard)
    }

    /**
     * The confirmation gate APPLY passes through: an unreadable destination still opens the
     * chooser (the push itself will report the real reason), a refused or pointless write stops
     * here with the file's own reason, and a replacement that removes entries asks once before
     * the chooser opens. Anything else proceeds as before.
     */
    private fun handlePreviewBeforePush(preview: PreviewRead) {
        when (preview) {
            PreviewRead.Unreadable -> {
                previewGuard = null
                _uiState.update {
                    it.copy(profilePreview = null, showReplaceConfirm = false, showMethodChooser = true)
                }
            }
            is PreviewRead.Known -> {
                previewGuard = preview.guard
                val result = preview.result
                when {
                    result.refusal.isNotEmpty() -> {
                        showSnackbar(
                            context.getString(
                                R.string.gf_profile_patch_refused,
                                result.refusal.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                            )
                        )
                        _uiState.update { it.copy(profilePreview = result, showReplaceConfirm = false) }
                    }
                    result.profileProblem != null -> {
                        showSnackbar(context.getString(R.string.gf_upload_not_usercustom))
                        _uiState.update { it.copy(profilePreview = result, showReplaceConfirm = false) }
                    }
                    result.operation == PubgProfilePreview.Operation.NO_CHANGE -> {
                        showSnackbar(context.getString(R.string.gf_profile_nothing_to_apply))
                        _uiState.update { it.copy(profilePreview = result, showReplaceConfirm = false) }
                    }
                    result.needsConfirmation -> _uiState.update {
                        it.copy(
                            profilePreview = result,
                            showReplaceConfirm = true,
                            showMethodChooser = false
                        )
                    }
                    else -> _uiState.update {
                        it.copy(
                            profilePreview = result,
                            showReplaceConfirm = false,
                            showMethodChooser = true
                        )
                    }
                }
            }
        }
    }

    /**
     * A write path found the target different from the bytes the preview measured.
     *
     * Nothing has been written at this point. The old preview is dropped, the file is re-read and
     * the updated result is put back in front of the user: a destructive replacement asks again,
     * a benign one reopens the delivery chooser, and a file that can no longer be measured says
     * so instead of looping through the chooser.
     */
    private suspend fun abortStalePreview(
        config: GameConfig,
        profile: GameProfile?
    ) {
        previewGuard = null
        val refreshed = previewOf(config, profile)
        withContext(Dispatchers.Main) {
            showSnackbar(context.getString(R.string.gf_source_changed))
            if (refreshed is PreviewRead.Unreadable) {
                _uiState.update {
                    it.copy(profilePreview = null, showReplaceConfirm = false, showMethodChooser = false)
                }
            } else {
                handlePreviewBeforePush(refreshed)
            }
        }
    }

    /** PREVIEW CHANGES: measure the selected profile against the file on the device. */
    fun onPreviewProfile() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val profile = requireSelectedProfile(config) ?: return
        launchIoWithLoading(BusyArea.PREVIEW) {
            if (gameConfigs[_uiState.value.selectedGame] !== config) return@launchIoWithLoading false
            if (selectedProfileOf(config) != profile) return@launchIoWithLoading false
            when (val preview = previewOf(config, profile)) {
                PreviewRead.Unreadable -> withContext(Dispatchers.Main) {
                    previewGuard = null
                    showSnackbar(context.getString(R.string.gf_preview_unreadable))
                }
                is PreviewRead.Known -> withContext(Dispatchers.Main) {
                    previewGuard = preview.guard
                    _uiState.update { it.copy(profilePreview = preview.result, showReplaceConfirm = false) }
                }
            }
            true
        }
    }

    fun dismissReplaceConfirm() = _uiState.update { it.copy(showReplaceConfirm = false) }

    /** The user accepted a replacement that removes entries: open the delivery chooser. */
    fun onConfirmReplace() {
        _uiState.update { it.copy(showReplaceConfirm = false, showMethodChooser = true) }
    }

    /**
     * EXPORT AS FILE: the bytes APPLY would write, handed to the document picker instead of the
     * game. Nothing on the device is read for a profile that does not need it, and nothing is
     * written anywhere until the user picks a destination.
     */
    fun onExportProfile() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val profile = requireSelectedProfile(config) ?: return
        launchIoWithLoading(BusyArea.EXPORT) {
            if (gameConfigs[_uiState.value.selectedGame] !== config) return@launchIoWithLoading false
            val existing = if (ProfilePushPlan.needsExistingFile(profile)) {
                val bytes = readTargetBytes(targetPathOf(config, profile))
                if (bytes == null) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(R.string.gf_preview_unreadable))
                    }
                    return@launchIoWithLoading false
                }
                bytes.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val plan = when (val outcome = PubgExportPlan.plan(
                config = config,
                profile = profile,
                existing = existing,
                asset = assetBytes(config, profile)
            )) {
                is PubgExportPlan.Outcome.Ready -> outcome.plan
                is PubgExportPlan.Outcome.Refused -> {
                    withContext(Dispatchers.Main) {
                        showSnackbar(
                            context.getString(
                                R.string.gf_profile_patch_refused,
                                outcome.reasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                            )
                        )
                    }
                    return@launchIoWithLoading false
                }
                PubgExportPlan.Outcome.NothingToApply -> {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(R.string.gf_profile_nothing_to_apply))
                    }
                    return@launchIoWithLoading false
                }
            }
            // The same gate a picked upload passes: an export is only worth offering when the
            // bytes are a file the editor would accept.
            offerExport(plan)
        }
    }

    /**
     * EXPORT EDITED SAVE: the inline editor's pending patch as a detached copy.
     *
     * The bytes come from [PubgSavePatcher.patch] - the same call APPLY makes - so the range
     * check, the layout check and the all-or-nothing refusal decide an export exactly as they
     * decide a write. The game's file is only read, never replaced, which is what makes this the
     * usable path on a device with no privileged channel.
     */
    fun onExportEditedSave() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val edits = _uiState.value.saveEdits
        if (edits.isEmpty()) {
            showSnackbar(context.getString(R.string.gf_pick_tier_first))
            return
        }
        launchIoWithLoading(BusyArea.EXPORT) {
            if (gameConfigs[_uiState.value.selectedGame] !== config) return@launchIoWithLoading false
            val original = pullSaveBytes(config) ?: return@launchIoWithLoading true
            val patched = when (val result = PubgSavePatcher.patch(original, edits)) {
                is PubgSavePatcher.PatchResult.Ok -> result
                is PubgSavePatcher.PatchResult.Refused -> {
                    withContext(Dispatchers.Main) {
                        showSnackbar(
                            context.getString(
                                R.string.gf_save_changed,
                                result.reasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                            )
                        )
                    }
                    return@launchIoWithLoading false
                }
            }
            offerExport(PubgExportPlan.planPatched(config, patched.data))
        }
    }

    /**
     * Hands [plan] to the document picker, but only after the same validation an upload passes.
     * Shared by the profile export and the edited-save export so neither can bypass the gate.
     */
    private suspend fun offerExport(plan: PubgExportPlan.Plan): Boolean {
        val invalid = PubgUploadPlan.validate(plan.bytes, plan.format)
        if (invalid != null) {
            withContext(Dispatchers.Main) {
                showSnackbar(context.getString(uploadInvalidMessage(invalid)))
            }
            return false
        }
        pendingExportBytes = plan.bytes
        pendingExportName = plan.fileName
        withContext(Dispatchers.Main) {
            _events.tryEmit(EditEvent.LaunchExportDocument(plan.fileName))
        }
        return true
    }

    /**
     * The document picker answered. The bytes are written once, then read back through the same
     * provider: a truncated or rewritten document is the failure mode a user-chosen destination
     * adds, and it is reported instead of being announced as an export.
     */
    fun onExportDocumentPicked(uri: Uri?) {
        val bytes = pendingExportBytes
        val name = pendingExportName
        pendingExportBytes = null
        pendingExportName = null
        if (uri == null || bytes == null) return
        launchIoWithLoading(BusyArea.EXPORT) {
            val written = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                } != null
            }.getOrDefault(false)
            if (!written) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_export_unverified))
                }
                return@launchIoWithLoading false
            }
            val readBack = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (!PubgExportPlan.verify(readBack, bytes)) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_export_unverified))
                }
                return@launchIoWithLoading false
            }
            withContext(Dispatchers.Main) {
                showSnackbar(context.getString(R.string.gf_export_done, name.orEmpty()))
            }
            true
        }
    }

    private fun uploadInvalidMessage(invalid: PubgUploadPlan.Invalid): Int = when (invalid) {
        PubgUploadPlan.Invalid.EMPTY -> R.string.gf_upload_empty
        PubgUploadPlan.Invalid.NOT_GVAS -> R.string.gf_upload_not_gvas
        PubgUploadPlan.Invalid.NOT_USER_CUSTOM_INI -> R.string.gf_upload_not_usercustom
    }

    // ------------------------------------------------------------- save editor (PUBG)

    /**
     * Reads the game's save through root or Shizuku and reports what it holds. The editor edits
     * only values it has seen in the file, so this runs before the chips enable — the same
     * read-back-first discipline Gaming Mode uses before it writes anything.
     */
    fun onReadSave() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        if (config.packageName !in PUBG_PACKAGES.values) return
        launchIoWithLoading(BusyArea.SAVE_READ) {
            val bytes = pullSaveBytes(config) ?: return@launchIoWithLoading true
            val read = PubgSavePatcher.read(bytes)
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        saveRead = read,
                        saveEdits = emptyMap(),
                        savePatchReport = null
                    )
                }
                when (read.layout()) {
                    PubgSavePatcher.SaveLayout.NOT_GVAS ->
                        showSnackbar(context.getString(R.string.gf_not_pubg_save))
                    // A real save whose fields this editor's layout check cannot verify is what a
                    // game update that moved or retyped them looks like. Saying so is the honest
                    // report: every group in the editor stays disabled, so nothing is written over
                    // a layout nobody verified.
                    PubgSavePatcher.SaveLayout.UNRECOGNIZED ->
                        showSnackbar(context.getString(R.string.gf_save_field_unsupported))
                    else -> showSnackbar(read.summary())
                }
            }
            true
        }
    }

    /** Selects or clears one tier's edit set from the editor's chips. */
    fun onSaveEditSelected(name: String, value: Int?) {
        _uiState.update { state ->
            val edits = when {
                value == null -> PubgSaveSelection.clear(state.saveEdits, name)
                name == PubgSavePatcher.FIELD_BATTLE_FPS ->
                    PubgSaveSelection.toggleFps(state.saveRead, state.saveEdits, value)
                name == PubgSavePatcher.FIELD_BATTLE_RENDER ->
                    PubgSaveSelection.toggleRender(state.saveRead, state.saveEdits, value)
                name == PubgSavePatcher.FIELD_BATTLE_STYLE ->
                    PubgSaveSelection.toggleStyle(state.saveRead, state.saveEdits, value)
                name == PubgSavePatcher.FIELD_TP_VIEW -> {
                    // Both camera fields move together — a lone TpViewValue beside the file's
                    // own FpViewValue would be a half-identity the references never ship.
                    val preset = PubgSavePatcher.VIEW_PRESETS.firstOrNull { it.tpView == value }
                    if (preset != null) {
                        PubgSaveSelection.toggleView(state.saveRead, state.saveEdits, preset)
                    } else {
                        state.saveEdits
                    }
                }
                else -> state.saveEdits + (name to value)
            }
            state.copy(saveEdits = edits)
        }
    }

    /**
     * Applies the selected edits to the save: pull, back up, patch, push, read back. All four
     * steps run through the same privileged channel as every other overwrite here — pull and
     * push via the direct binder channel (root cp fallback), the patch itself in-process
     * ([PubgSavePatcher]), and the pre-write backup through [ConfigBackupStore] like every
     * other write this screen makes.
     */
    fun onApplySaveEdits() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val edits = _uiState.value.saveEdits
        if (edits.isEmpty()) {
            showSnackbar(context.getString(R.string.gf_pick_tier_first))
            return
        }
        launchIoWithLoading(BusyArea.SAVE_APPLY) {
            check(shellRunner.execSafeResult("am", "force-stop", config.packageName).isSuccess) {
                "Could not stop the game; no write was attempted."
            }
            val original = pullSaveBytes(config)
                ?: return@launchIoWithLoading true // the pull already reported its failure
            val patched = when (val result = PubgSavePatcher.patch(original, edits)) {
                is PubgSavePatcher.PatchResult.Ok -> result
                is PubgSavePatcher.PatchResult.Refused -> {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(R.string.gf_save_changed,
                            result.reasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }))
                    }
                    return@launchIoWithLoading true
                }
            }
            // The unified FPS sync writes two files, so both get their undo point before either
            // is replaced. The ini is read and backed up first so its snapshot is never newer
            // than the save's: a restore then pairs the save with the ceiling it actually ran
            // with (PubgBackupPairing). No undo point means no write for either file.
            // The tier comes from the effective selection, never from one pending field:
            // selecting 120 over a save that already holds BattleFPS/LobbyFPS 8 leaves only
            // FPSLevel pending, and asking the edit map for BattleFPS finds nothing on the
            // device that matters most (the one with an inconsistent save), silently skipping
            // both the ini ceiling and the GameManager override.
            val targetFps = PubgSaveSelection.selectedFps(_uiState.value.saveRead, edits)
            val userCustomDir = PubgUploadPlan.userCustomDir(config.packageName)
            val userCustomPath = Environment.getExternalStorageDirectory().path + userCustomDir + USER_CUSTOM_INI
            val currentIni = if (targetFps != null) readTargetBytes(userCustomPath) else null
            val syncedIniBytes = targetFps?.let { PubgUserCustom.syncFpsInExistingIni(currentIni, it) }
            if (syncedIniBytes != null && currentIni != null &&
                backupStore.save(config.packageName, USER_CUSTOM_INI, currentIni) == null
            ) {
                showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                return@launchIoWithLoading false
            }
            // No undo point means no write: the patched save is about to replace the only copy
            // of the player's file, and ConfigBackupStore.save reports failure instead of
            // pretending a backup exists.
            if (backupStore.save(config.packageName, config.saveFile, original) == null) {
                showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                return@launchIoWithLoading false
            }
            if (!pushSaveBytes(config, patched.data)) return@launchIoWithLoading false

            // Verify the whole payload so a change outside the edited fields cannot pass.
            // Keep the field comparison for failure messages when selected values differ.
            val outcome = pullSaveOutcome(config)
            if (outcome is PullOutcome.NoChannel && shellRunner.isShizukuRunning()) {
                shellRunner.markShizukuServiceUnreachable()
            }
            val readBackBytes = (outcome as? PullOutcome.Ok)?.bytes
            val readBack = readBackBytes?.let { PubgSavePatcher.read(it) }
            val bytesMatch = readBackBytes?.contentEquals(patched.data) == true
            val mismatches = readBack?.let { PubgSaveVerification.mismatches(it, edits) }.orEmpty()
            var verified = bytesMatch && mismatches.isEmpty()
            // Unified FPS sync: the verified save and the on-device `UserCustom.ini` are one
            // transaction, not a write plus a footnote. The ini's undo point and the save's were
            // taken above, in that order; here the ini is unlocked, written through the same
            // staged channel and read back. An ini that cannot be unlocked or written puts the
            // save back to the bytes it replaced (companionOrRollBack's contract), so the game
            // never reads a save asking for a tier no other file agrees with. The save is the
            // primary only because its verification is what licensed the ini write at all.
            val saveDir = Environment.getExternalStorageDirectory().path + config.saveDir
            val savePath = saveDir + config.saveFile
            var pairRolledBack = false
            val syncedIni = if (verified && syncedIniBytes != null && currentIni != null) {
                val saveWrite = PairWrite(savePath, saveDir, patched.data, original)
                // A previously locked ini is read-only until root clears the mode; it is locked
                // again once the high-tier bytes are verified on disk.
                if (!setUserCustomIniLock(userCustomPath, false)) {
                    // The ini cannot even be opened for the write, so the pair cannot be
                    // completed: undo the save now rather than after a doomed push.
                    pairRolledBack = true
                    verified = false
                    undoPrimary(saveWrite, failedPath = userCustomPath)
                    false
                } else {
                    val written = pushCompanion(
                        saveWrite,
                        PairWrite(userCustomPath, userCustomDir, syncedIniBytes, currentIni)
                    )
                    if (written && PubgUserCustomLock.shouldLock(targetFps)) {
                        setUserCustomIniLock(userCustomPath, true)
                    }
                    if (!written) {
                        pairRolledBack = true
                        verified = false
                    }
                    written
                }
            } else false
            // A rolled-back pair leaves the device holding the pre-apply save again, so the
            // screen must describe those bytes and not the ones just taken off disk.
            val visibleReadBack = if (pairRolledBack) PubgSavePatcher.read(original) else readBack
            // Cold-start choreography (the reference's push-then-start shape): PUBG reads
            // Active.sav at launch, so a running game would keep playing the old values —
            // and overwrite the file with them on exit. Stop it after a verified push; the
            // manual LAUNCH GAME button cold-starts it. Best-effort: a refused stop keeps
            // the applied values (reported below), it just needs a manual restart.
            val stopped = verified
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        saveRead = visibleReadBack ?: it.saveRead,
                        // Only a verified apply clears the chips: a mismatch or a rolled-back
                        // pair keeps the request visible so it can be retried instead of
                        // silently lost.
                        saveEdits = if (verified) emptyMap() else it.saveEdits,
                        savePatchReport = visibleReadBack?.summary(),
                        // The save changed, so a profile preview measured against the previous
                        // bytes no longer describes it. A rollback put those bytes back.
                        profilePreview = if (verified) null else it.profilePreview
                    )
                }
                when {
                    // [pushCompanion]/[undoPrimary] already named the file that broke the pair
                    // and said whether the save was put back; a second message about a
                    // verification that "failed" would contradict it.
                    pairRolledBack -> Unit
                    readBack == null -> showSnackbar(
                        if (outcome is PullOutcome.Missing) {
                            context.getString(R.string.gf_written_no_readback)
                        } else {
                            context.getString(R.string.gf_no_privileged_channel)
                        }
                    )
                    mismatches.isNotEmpty() -> showSnackbar(
                        context.getString(
                            R.string.gf_save_verify_failed,
                            mismatches.joinToString(" · ") { "${it.field}: ${it.actual ?: "—"} ≠ ${it.expected}" }
                        )
                    )
                    !verified -> showSnackbar(context.getString(R.string.gf_upload_verify_failed, config.saveFile))
                    else -> {
                        val applied = context.getString(R.string.gf_applied_holds, readBack.summary())
                        val lifted = targetFps?.let { withContext(Dispatchers.IO) { applyGameManagerFps(config.packageName, it) } }
                        val message = listOfNotNull(applied, if (syncedIni) context.getString(R.string.gf_usercustom_fps_synced) else null, lifted).joinToString(" ")
                        showSnackbar(
                            if (stopped) {
                                "$message ${context.getString(R.string.gf_game_stopped_relaunch)}"
                            } else {
                                message
                            }
                        )
                    }
                }
            }
            true
        }
    }

    /**
     * The save's bytes, or null with the failure already reported. Two distinct nulls:
     * [PullOutcome.Missing] means the privileged channel answered and the file is not there
     * (the game has not created it yet); [PullOutcome.NoChannel] means no privileged channel
     * could answer at all. The old single message collapsed both into "launch the game once",
     * which read as nonsense on a device where root and Shizuku were both gone.
     */
    private sealed interface PullOutcome {
        // Bytes are carried by identity; content equality is defined explicitly so
        // a data-class copy never compares array references.
        data class Ok(val bytes: ByteArray) : PullOutcome {
            override fun equals(other: Any?): Boolean = other is Ok && bytes.contentEquals(other.bytes)
            override fun hashCode(): Int = bytes.contentHashCode()
        }
        data object Missing : PullOutcome
        data object NoChannel : PullOutcome
    }

    /**
     * The absolute path a profile writes to: its own directory and file name when it carries
     * them (`UserCustom.ini` under `Saved/Config/Android/`), the config's save otherwise.
     */
    private fun targetPathOf(config: GameConfig, profile: GameProfile?): String =
        Environment.getExternalStorageDirectory().path +
            (profile?.targetDir ?: config.saveDir) +
            (profile?.targetFile ?: config.saveFile)

    /**
     * Bytes of an arbitrary profile target. `null` means no privileged channel answered;
     * an empty array means a channel answered and the file is not there.
     */
    private suspend fun readTargetBytes(path: String): ByteArray? {
        shellRunner.readFileDirect(path, forceBind = true)?.let { return it }
        if (shellRunner.isRootAvailable()) return readRootFileIfPresent(path)
        return null
    }

    private suspend fun pullSaveOutcome(config: GameConfig): PullOutcome {
        val destPath = (Environment.getExternalStorageDirectory().path + config.saveDir) + config.saveFile

        // Direct binder read first: one call inside the service's own process. This removed
        // the multi-second apply on Shizuku devices, where every `cp` used to cost a fork and
        // the first one after a cold start additionally the user-service spawn. forceBind
        // clears a stale block-cache first — an explicit user action deserves one real
        // attempt, not the cached memory of a previous failure. When the user service itself
        // cannot start (wedged daemon, version-gated restart), readFileDirect still answers
        // through the reference's remote-shell channel, so this line no longer collapses to
        // null just because a helper refused to spawn. Its empty answer is the file's absence
        // — the existence probe every write below is gated on.
        shellRunner.readFileDirect(destPath, forceBind = true)?.let { bytes ->
            return if (bytes.isNotEmpty()) PullOutcome.Ok(bytes) else PullOutcome.Missing
        }

        // Root path (readFileDirect returns null without any Shizuku channel): a straight
        // read through the root shell's own process.
        if (shellRunner.isRootAvailable()) {
            val pull = withContext(Dispatchers.IO) {
                File.createTempFile("pubgread_", "_" + config.saveFile, context.externalCacheDir ?: context.cacheDir)
            }
            try {
                pull.delete()
                val result = shellRunner.execSafeResult("cp", "-f", destPath, pull.absolutePath)
                if (result.isSuccess && pull.exists() && pull.length() > 0L) {
                    return PullOutcome.Ok(pull.readBytes())
                }
                return PullOutcome.Missing
            } finally {
                pull.delete()
            }
        }

        // Every Shizuku channel answered with null and root is absent. This is now genuinely
        // "no channel": the binder does not answer, the permission is missing, or the remote
        // process itself refused — not merely "the helper did not start".
        return PullOutcome.NoChannel
    }

    private suspend fun pullSaveBytes(config: GameConfig): ByteArray? {
        val outcome = pullSaveOutcome(config)
        val bytes: ByteArray? = when (outcome) {
            is PullOutcome.Ok -> outcome.bytes
            PullOutcome.Missing -> {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        context.getString(R.string.gf_save_not_created, config.saveFile, config.saveDir)
                    )
                }
                null
            }
            PullOutcome.NoChannel -> {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        if (shellRunner.isShizukuRunning()) context.getString(R.string.gf_shizuku_channel_unavailable)
                        else context.getString(R.string.gf_no_privileged_channel)
                    )
                }
                null
            }
        }
        // The reference tool reports its Shizuku failures through the command's own exit code,
        // never through a helper-lifecycle state; mirror that by dropping the stale proxy when
        // a read came back channel-less while the binder still pings, so the next attempt
        // starts from a fresh bind rather than a cached dead one.
        if (outcome is PullOutcome.NoChannel && shellRunner.isShizukuRunning()) shellRunner.markShizukuServiceUnreachable()
        return bytes
    }

    /**
     * Writes [bytes] over the game's save and reports what storage actually holds, not what
     * was sent: the direct binder channel's own flush-and-sync answer first, else the cp
     * exit code over root, else the shell fallback — each verified by a read-back at the
     * caller ([onApplySaveEdits]).
     */
    private suspend fun pushSaveBytes(config: GameConfig, bytes: ByteArray): Boolean {
        val destDir = Environment.getExternalStorageDirectory().path + config.saveDir
        val destPath = destDir + config.saveFile
        return pushFileBytes(destPath, destDir, bytes)
    }

    /**
     * Writes [bytes] to [destPath] atomically and reports what storage holds afterwards.
     *
     * The payload is staged as a dot-file in [destDir] first, fsynced, given the target's own
     * owner/mode, and only then renamed over the destination with `mv -f`. The target therefore
     * holds either its old bytes or the new ones, never a mixture, and a failure before the
     * rename leaves it untouched — the same shape [performPrivilegedCopy] uses. The binder
     * channel stages in place (it mkdirs and fsyncs inside the service); root and the remote
     * shell stage with `cp`. The returned verdict is a read-back comparison, not the copy's
     * exit code: the reason `Active.sav` looked applied while the ini was truncated.
     *
     * @param preferRoot skips the binder channel, so a restore the user sent through root does
     *   not silently land through Shizuku instead.
     */
    private suspend fun pushFileBytes(
        destPath: String,
        destDir: String,
        bytes: ByteArray,
        preferRoot: Boolean = false
    ): Boolean {
        val remoteTemp = destDir + "." + destPath.substringAfterLast('/') +
            ".catsmoker-" + UUID.randomUUID() + ".tmp"
        var staged = false
        try {
            if (!preferRoot) staged = shellRunner.writeFileDirect(remoteTemp, bytes) == true
            if (!staged) {
                val pushFile = withContext(Dispatchers.IO) {
                    File.createTempFile("pubgpush_", "_", context.externalCacheDir ?: context.cacheDir)
                }
                try {
                    pushFile.writeBytes(bytes) // fresh by this app: no privileged-uid leftover
                    val mkdir = shellRunner.execSafeResult("mkdir", "-p", destDir)
                    if (!mkdir.isSuccess) {
                        withContext(Dispatchers.Main) {
                            showSnackbar(context.getString(R.string.gf_mkdir_failed, mkdir.exitCode, destDir))
                        }
                        return false
                    }
                    val copy = shellRunner.execSafeResult("cp", "-f", pushFile.absolutePath, remoteTemp)
                    if (!copy.isSuccess) {
                        withContext(Dispatchers.Main) {
                            showSnackbar(context.getString(R.string.gf_cp_failed, copy.exitCode, copy.stderr.ifBlank { context.getString(R.string.gf_no_output) }))
                        }
                        return false
                    }
                } finally {
                    pushFile.delete()
                }
                staged = true
            }

            // The new inode reaches disk before it takes the target's name: after the rename a
            // crash can no longer be repaired by rewriting the temp.
            val sync = shellRunner.execSafeResult("sync", remoteTemp)
            if (!sync.isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_cp_failed, sync.exitCode, sync.stderr.ifBlank { context.getString(R.string.gf_no_output) }))
                }
                return false
            }
            // `mv` swaps the inode, so owner and mode travel with the temp. An existing target
            // keeps the owner/mode it had; a seed takes the directory owner and 0660, exactly
            // like the profile push. A game that cannot read its own config is a failed write.
            val exists = shellRunner.execSafeResult("test", "-f", destPath).isSuccess
            val ownerMode = if (exists) {
                shellRunner.execSafe("stat", "-c", "%u:%g %a", destPath).trim()
            } else {
                shellRunner.execSafe("stat", "-c", "%u:%g", destDir).trim() + " 660"
            }
            if (!Regex("^\\d+:\\d+ \\d+$").matches(ownerMode)) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_permissions_failed, "stat $destPath"))
                }
                return false
            }
            val chown = shellRunner.execSafeResult("chown", ownerMode.substringBefore(' '), remoteTemp)
            if (!chown.isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(
                        R.string.gf_permissions_failed,
                        "chown ${chown.exitCode}: ${chown.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                    ))
                }
                return false
            }
            val chmod = shellRunner.execSafeResult("chmod", ownerMode.substringAfter(' '), remoteTemp)
            if (!chmod.isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(
                        R.string.gf_permissions_failed,
                        "chmod ${chmod.exitCode}: ${chmod.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                    ))
                }
                return false
            }
            // SELinux context stays best-effort: FUSE synthesizes it, and a missing restorecon
            // on some builds must not block an otherwise verified write.
            shellRunner.execSafeResult("sh", "-c", "restorecon '$remoteTemp' 2>/dev/null || true")

            val move = shellRunner.execSafeResult("mv", "-f", remoteTemp, destPath)
            if (!move.isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_cp_failed, move.exitCode, move.stderr.ifBlank { context.getString(R.string.gf_no_output) }))
                }
                return false
            }
            staged = false

            // The copy is not the verdict: read the device's file back and compare it with the
            // bytes that were meant to land.
            val readBack = shellRunner.readFileDirect(destPath, forceBind = true)
                ?: if (shellRunner.isRootAvailable()) readRootFile(destPath) else null
            if (readBack == null || !readBack.contentEquals(bytes)) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_written_no_readback))
                }
                return false
            }
            return true
        } finally {
            // A failure after staging leaves only our own dot-file behind: the target was never
            // touched before the rename. NonCancellable: a cancelled write must still clean up.
            if (staged) withContext(NonCancellable) { shellRunner.execSafe("rm", "-f", remoteTemp) }
        }
    }

    fun dismissMethodChooser() = _uiState.update { it.copy(showMethodChooser = false) }

    /**
     * One file of a paired write: where it lands, the bytes going in, and the bytes it held.
     *
     * [previous] is the undo payload — the pre-write bytes this app read back, already stashed in
     * [backupStore] before either file was touched. It is null only for a seed, where the game had
     * written no file yet and there is nothing to put back.
     */
    private class PairWrite(
        val path: String,
        val dir: String,
        val bytes: ByteArray,
        val previous: ByteArray?,
        val preferRoot: Boolean = false,
    )

    /**
     * Writes [companion] after [primary] is already verified on disk, and puts [primary] back when
     * it cannot be written.
     *
     * Two files cannot be replaced by one inode swap, so "transactional" here means an explicit,
     * verified undo rather than a promise of atomicity: the pair ends either fully applied, or
     * with the primary holding the bytes it held before the apply. The rollback travels the same
     * staged channel as every other write ([pushFileBytes]) and its own read-back is the
     * verification — a rollback that cannot be confirmed is reported as a failure, never counted
     * as one.
     *
     * @return true only when [companion] is verified on disk.
     */
    private suspend fun pushCompanion(primary: PairWrite, companion: PairWrite): Boolean {
        if (pushFileBytes(companion.path, companion.dir, companion.bytes, companion.preferRoot)) {
            return true
        }
        undoPrimary(primary, failedPath = companion.path)
        return false
    }

    /**
     * Restores [primary] to its pre-write bytes and says so, naming the file that broke the pair.
     *
     * Called both when the companion write fails and when it cannot even be attempted (a locked
     * `UserCustom.ini` that root refuses to unlock). A primary without [PairWrite.previous] was
     * seeded from nothing and is reported as unrestorable instead of being deleted silently.
     */
    private suspend fun undoPrimary(primary: PairWrite, failedPath: String): Boolean {
        val previous = primary.previous
        val restored = previous != null &&
            pushFileBytes(primary.path, primary.dir, previous, primary.preferRoot)
        withContext(Dispatchers.Main) {
            showSnackbar(
                context.getString(
                    if (restored) R.string.gf_pair_rolled_back else R.string.gf_pair_rollback_failed,
                    File(failedPath).name,
                    File(primary.path).name,
                )
            )
        }
        return restored
    }

    /**
     * Entry point for the reset channel: deletes the game's own `Active.sav` so
     * it regenerates one from defaults on the next launch — the clean revert for everything
     * this screen pushed, which the reference implements as `deleteActiveSavWithShizuku()` /
     * `deleteActiveSavWithSAF()` in `reference/gamingtools/BattleGrounds_GFX-main`.
     */
    fun onResetSave() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        if (config.resetFilePath == null) {
            showSnackbar(context.getString(R.string.gf_not_reset_deletable))
            return
        }
        _uiState.update { it.copy(showResetChooser = true) }
    }

    fun dismissResetChooser() = _uiState.update { it.copy(showResetChooser = false) }

    fun onResetMethodSelected(which: Int) {
        _uiState.update { it.copy(showResetChooser = false) }
        when (which) {
            0 -> performRootAction(
                rootAction = { resetViaShizuku(rootSelected = true) },
                fallbackAction = { resetViaShizuku() }
            )
            1 -> resetViaShizuku()
            2 -> resetViaSaf()
        }
    }

    /**
     * Runs the selected ROOT action through root, falling back to Shizuku only when root is
     * unavailable.
     */
    private fun performRootAction(rootAction: () -> Unit, fallbackAction: () -> Unit) {
        if (!shellRunner.isRootAvailable()) {
            // Ask the su manager right here: the tap either grants root and continues, or the
            // refusal is named and the Shizuku path runs. Naming the fallback before asking read
            // as a verdict on a request the user had not been asked for yet.
            viewModelScope.launch {
                val granted = shellRunner.requestRootPermission()
                withContext(Dispatchers.Main) {
                    if (granted) {
                        rootAction()
                    } else {
                        showSnackbar(context.getString(R.string.gf_root_fallback))
                        fallbackAction()
                    }
                }
            }
            return
        }
        rootAction()
    }

    private fun resetViaShizuku(rootSelected: Boolean = false) {
        val game = _uiState.value.selectedGame
        val config = gameConfigs[game] ?: return
        val path = config.resetFilePath ?: return
        launchIoWithLoading(BusyArea.RESET) {
            if (!rootSelected && !ensureShizukuAccess()) return@launchIoWithLoading false
            if (_uiState.value.selectedGame != game) return@launchIoWithLoading false
            // Existence probe first: rm -f succeeds on a file that is not there, so the old
            // exit-code-only report announced "deleted" for a file that never existed. The
            // empty read answers "not there" and gets its own message — "nothing to reset",
            // matching what the SAF reset path already reported.
            val existing = if (rootSelected) readRootFileIfPresent(path)
            else shellRunner.readFileDirect(path, forceBind = true)
            val message = when {
                existing == null ->
                    if (rootSelected) context.getString(R.string.gf_existing_unreadable)
                    else if (shellRunner.isShizukuRunning()) context.getString(R.string.gf_shizuku_channel_unavailable_short)
                    else context.getString(R.string.gf_no_privileged_channel)
                existing.isEmpty() -> context.getString(R.string.gf_not_there_nothing, config.resetFileLabel)
                else -> {
                    // Backup-before-reset: every overwrite stashes the pre-write bytes, and a
                    // reset that deletes without stashing would be the one write the restore
                    // path cannot undo. A failed backup aborts the delete — same contract as
                    // the overwrite channels — rather than deleting unrecoverably.
                    val backedUp = backupStore.save(config.packageName, File(path).name, existing) != null
                    if (!backedUp) {
                        context.getString(R.string.gf_reset_backup_failed, config.resetFileLabel)
                    } else {
                        val result = shellRunner.execSafeResult("rm", "-f", path)
                        when {
                            result.isSuccess ->
                                context.getString(R.string.gf_deleted_rebuilds, config.resetFileLabel)
                            else -> context.getString(R.string.gf_rm_failed, result.exitCode, result.stderr.ifBlank { context.getString(R.string.gf_no_output) })
                        }
                    }
                }
            }
            // A reset drops the tier the game asked for, so Android's own override goes with it.
            val cleared = if (existing != null && existing.isNotEmpty()) {
                applyGameManagerFps(config.packageName, 60)
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                showSnackbar(listOfNotNull(message, cleared).joinToString(" "))
            }
            true
        }
    }

    private fun resetViaSaf() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        if (config.resetFilePath == null) return
        val treeUri = getCustomGameTreeUri(config.packageName)
        if (treeUri != null) {
            performSafReset(treeUri, config)
        } else {
            // Deleting needs a persisted tree grant for the game's data folder — same shape as
            // the custom-upload channel: remember the package, park the real work in
            // pendingAction, and onCustomFolderPicked runs it once the grant exists.
            customPackagePending = config.packageName
            pendingAction = {
                getCustomGameTreeUri(config.packageName)?.let { performSafReset(it, config) }
            }
            _events.tryEmit(EditEvent.LaunchFolderPicker(PubgSafAccess.initialFolderUri(config.packageName, Build.VERSION.SDK_INT)))
        }
    }

    private fun performSafReset(treeUri: Uri, config: GameConfig) {
        val path = config.resetFilePath ?: return
        launchIoWithLoading(BusyArea.RESET) {
            when (deleteSafDocument(treeUri, config, path)) {
                SafDeleteResult.DELETED -> showSnackbar(context.getString(R.string.gf_deleted_rebuilds, config.resetFileLabel))
                SafDeleteResult.NOT_FOUND -> showSnackbar(context.getString(R.string.gf_not_found_nothing, config.resetFileLabel))
                SafDeleteResult.BACKUP_FAILED -> showSnackbar(context.getString(R.string.gf_reset_backup_failed, config.resetFileLabel))
                SafDeleteResult.FAILED -> showSnackbar(context.getString(R.string.gf_provider_refused_delete))
            }
            true
        }
    }

    /** Keeps the four SAF outcomes distinct rather than collapsing to a boolean. */
    private enum class SafDeleteResult { DELETED, NOT_FOUND, BACKUP_FAILED, FAILED }

    private fun deleteSafDocument(
        treeUri: Uri,
        config: GameConfig,
        absolutePath: String
    ): SafDeleteResult {
        // The tree grant is rooted at the game's Android/data/<pkg> folder, and resetFilePath is
        // absolute from /storage/emulated/0 — strip the game-data prefix to get the document-id
        // tail, the same construction the reference builds from its picked folder id.
        val gameDataRoot = "/storage/emulated/0/Android/data/${config.packageName}"
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri) +
                absolutePath.removePrefix(gameDataRoot)
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val exists = DocumentFile.fromSingleUri(context, uri)?.exists() == true
            if (!exists) return SafDeleteResult.NOT_FOUND
            // Backup-before-reset, same contract as the shell channel: read the current bytes
            // through the grant and stash them first; an unreadable file or a failed stash
            // aborts the delete rather than deleting unrecoverably.
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) return SafDeleteResult.BACKUP_FAILED
            if (backupStore.save(config.packageName, File(absolutePath).name, bytes) == null) {
                return SafDeleteResult.BACKUP_FAILED
            }
            if (DocumentsContract.deleteDocument(context.contentResolver, uri)) SafDeleteResult.DELETED
            else SafDeleteResult.FAILED
        } catch (_: Exception) {
            SafDeleteResult.FAILED
        }
    }

    /**
     * Backup & restore channel. Every overwrite this screen performs first saves
     * the game's current file through [ConfigBackupStore]; this is the way back. From the
     * references' safety-backup systems — `hsrgraphicdroid-main` ("Safety Backup System") and
     * `WuWa-Config-Android-main/config/BackupStore.kt` — which both restore by pushing the saved
     * bytes back through the *same* channel that overwrote them, never by a side door.
     */
    fun onRestoreBackup() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val backups = backupStore.list(config.packageName)
        if (backups.isEmpty()) {
            showSnackbar(context.getString(R.string.gf_no_backups))
            return
        }
        _uiState.update { it.copy(backups = backups, showBackupDialog = true) }
    }

    fun dismissBackupDialog() = _uiState.update { it.copy(showBackupDialog = false) }

    fun onBackupChosen(entry: ConfigBackupStore.Entry) {
        _uiState.update { it.copy(showBackupDialog = false, showRestoreChooser = true) }
        pendingRestore = entry
    }

    fun dismissRestoreChooser() {
        pendingRestore = null
        _uiState.update { it.copy(showRestoreChooser = false) }
    }

    fun onRestoreMethodSelected(which: Int) {
        _uiState.update { it.copy(showRestoreChooser = false) }
        val entry = pendingRestore ?: return
        pendingRestore = null
        // A root-only config has exactly one channel — its file is another app's private
        // data — so every choice lands on the root restore, which is also the only button the
        // screen offers for it.
        val config = gameConfigs[_uiState.value.selectedGame]
        if (config != null && config.rootOnlyIniPath != null) {
            restoreRootOnlyIni(config, entry)
            return
        }
        when (which) {
            0 -> performRootAction(
                rootAction = { restoreViaShizuku(entry, rootSelected = true) },
                fallbackAction = { restoreViaShizuku(entry) }
            )
            1 -> restoreViaShizuku(entry)
            2 -> restoreViaSaf(entry)
        }
    }

    fun onDeleteBackup(entry: ConfigBackupStore.Entry) {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        launchIoWithLoading(BusyArea.BACKUP_DELETE) {
            if (!backupStore.delete(entry)) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_delete_backup_failed)) }
            } else {
                val remaining = backupStore.list(config.packageName)
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(backups = remaining, showBackupDialog = remaining.isNotEmpty()) }
                }
            }
            true
        }
    }

    private fun restoreViaShizuku(entry: ConfigBackupStore.Entry, rootSelected: Boolean = false) {
        val game = _uiState.value.selectedGame
        val config = gameConfigs[game] ?: return
        launchIoWithLoading(BusyArea.RESTORE) {
            if (!rootSelected && !ensureShizukuAccess()) return@launchIoWithLoading false
            if (_uiState.value.selectedGame != game) return@launchIoWithLoading false
            val bytes = readBackupForRestore(config, entry)
                ?: return@launchIoWithLoading run {
                    withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_unreadable)) }
                    true
                }
            // The restore payload is written by this app under a fresh name, then copied over the
            // game's file by the privileged shell — the same ownership split as a profile push,
            // so no privileged-uid leftover can sit on a path this app later writes.
            // The entry's own file name picks the target: a profile whose file is not the
            // config's `saveFile` (`UserCustom.ini`) must get its bytes back into its own file
            // and directory, never into `Active.sav`.
            val profile = profileForBackup(config, entry)
            val targetName = profile?.targetFile ?: config.saveFile
            val destDir = Environment.getExternalStorageDirectory().path +
                (profile?.targetDir ?: config.saveDir)
            val destPath = destDir + targetName
            // A save restore puts its paired ini back too, so both pre-restore snapshots are
            // taken here and in the apply's own order: the ini FIRST, then the save. A snapshot
            // taken the other way round would pair this save generation with an ini written
            // after it on the next restore (PubgBackupPairing).
            val pairedIni = pairedIniRestore(config, entry)
            // Read once: the snapshot below and the pair's undo payload are the same bytes, and a
            // second read would race the game for them.
            val currentIni = pairedIni?.let { readCurrentFileForBackup(it.path) }
            if (pairedIni != null) {
                if (currentIni != null &&
                    backupStore.save(config.packageName, USER_CUSTOM_INI, currentIni) == null
                ) {
                    withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_failed_refused)) }
                    return@launchIoWithLoading false
                }
            }
            // The marker under the list promises the restore is reversible, so take the
            // bytes being replaced first — a restore of the wrong generation is otherwise
            // the end of the newer file.
            val current = if (rootSelected) {
                val exists = shellRunner.execSafeResult("test", "-f", destPath)
                when {
                    exists.isSuccess -> {
                        val bytes = readRootFile(destPath)
                        if (bytes == null) {
                            withContext(Dispatchers.Main) {
                                showSnackbar(context.getString(R.string.gf_existing_unreadable))
                            }
                            return@launchIoWithLoading false
                        }
                        bytes
                    }
                    exists.exitCode == 1 -> null
                    else -> {
                        withContext(Dispatchers.Main) {
                            showSnackbar(context.getString(R.string.gf_existing_unreadable))
                        }
                        return@launchIoWithLoading false
                    }
                }
            } else {
                readCurrentFileForBackup(destPath)
            }
            if (current != null && backupStore.save(config.packageName, targetName, current) == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_failed_refused)) }
                return@launchIoWithLoading false
            }
            // A locked UserCustom.ini (0440) is read-only through FUSE until root clears the mode.
            if (targetName == USER_CUSTOM_INI && !setUserCustomIniLock(destPath, false)) {
                return@launchIoWithLoading false
            }
            // Same atomic staging and read-back as the apply: a restore that reported success
            // from a copy exit code was the old failure mode.
            val restored = pushFileBytes(destPath, destDir, bytes, preferRoot = rootSelected)
            // The rename carries the locked file's mode onto the restored bytes; the game's own
            // 0660 is what a restore must leave behind.
            if (restored && targetName == USER_CUSTOM_INI) setUserCustomIniLock(destPath, false)
            // A save restore must put the FPS ceiling back too: the unified apply wrote both
            // files, so reverting one would leave the ini at the newer value. The pair is one
            // transaction here as well: an ini that cannot be restored puts the save back to the
            // bytes this restore replaced, which is exactly the undo it just recorded.
            val paired = if (restored && pairedIni != null) {
                val saveWrite = PairWrite(destPath, destDir, bytes, current, preferRoot = rootSelected)
                val iniWrite = PairWrite(
                    pairedIni.path,
                    pairedIni.dir,
                    pairedIni.bytes,
                    currentIni,
                    preferRoot = rootSelected,
                )
                if (!setUserCustomIniLock(pairedIni.path, false)) {
                    undoPrimary(saveWrite, failedPath = pairedIni.path)
                    false
                } else {
                    val iniRestored = pushCompanion(saveWrite, iniWrite)
                    // A restore leaves the game's own 0660 behind, never the locked mode.
                    if (iniRestored) setUserCustomIniLock(pairedIni.path, false)
                    iniRestored
                }
            } else false
            // The restored profile may ask for 60, so no stale override may outlive it. A pair
            // that was rolled back left the save as it was, so its override is untouched too.
            val fullyRestored = restored && (pairedIni == null || paired)
            val cleared = if (fullyRestored) applyGameManagerFps(config.packageName, 60) else null
            if (fullyRestored) {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        listOfNotNull(
                            context.getString(R.string.gf_restored_backup, entry.formattedTimestamp()),
                            if (paired) context.getString(R.string.gf_usercustom_restored) else null,
                            cleared
                        ).joinToString(" ")
                    )
                }
            }
            true
        }
    }

    /** The `UserCustom.ini` payload that a save restore must put back alongside the save. */
    private data class PairedIniRestore(val path: String, val dir: String, val bytes: ByteArray)

    /**
     * Resolves the `UserCustom.ini` snapshot that belongs with [entry] when it is the game's
     * save, so the FPS ceiling reverts with it (see [PubgBackupPairing]). An entry for another
     * file restores alone. Resolved before any pre-restore snapshot is written, so the new
     * snapshot cannot become its own pair.
     */
    private fun pairedIniRestore(
        config: GameConfig,
        entry: ConfigBackupStore.Entry
    ): PairedIniRestore? {
        if (entry.originalName != config.saveFile) return null
        val iniProfile = config.profiles.firstOrNull { it.targetFile == USER_CUSTOM_INI } ?: return null
        val iniEntries = backupStore.list(config.packageName).filter { it.originalName == USER_CUSTOM_INI }
        val timestamp = PubgBackupPairing.pairedIniTimestamp(entry.timestamp, iniEntries.map { it.timestamp })
            ?: return null
        val iniEntry = iniEntries.firstOrNull { it.timestamp == timestamp } ?: return null
        val iniBytes = backupStore.readBytes(iniEntry, expectedPackage = config.packageName) ?: return null
        val destDir = Environment.getExternalStorageDirectory().path +
            (iniProfile.targetDir ?: config.saveDir)
        return PairedIniRestore(destDir + USER_CUSTOM_INI, destDir, iniBytes)
    }

    /**
     * The file a restore is about to replace, for the pre-restore backup — through the direct
     * binder channel when it answers, else the root shell. Null means the file is missing or
     * unreadable, never "no channel"; a missing file needs no backup.
     */
    private suspend fun readCurrentFileForBackup(path: String): ByteArray? {
        val direct = shellRunner.readFileDirect(path, forceBind = true)
        if (direct != null && direct.isNotEmpty()) return direct
        return readRootFile(path)?.takeIf { it.isNotEmpty() }
    }

    private fun restoreViaSaf(entry: ConfigBackupStore.Entry) {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val treeUri = getCustomGameTreeUri(config.packageName)
        if (treeUri != null) {
            performSafRestore(treeUri, config, entry)
        } else {
            // Same shape as the reset channel: remember the game, park the restore in
            // pendingAction, and the folder grant runs it once it exists.
            customPackagePending = config.packageName
            pendingAction = {
                getCustomGameTreeUri(config.packageName)?.let { performSafRestore(it, config, entry) }
            }
            _events.tryEmit(EditEvent.LaunchFolderPicker(PubgSafAccess.initialFolderUri(config.packageName, Build.VERSION.SDK_INT)))
        }
    }

    private fun performSafRestore(treeUri: Uri, config: GameConfig, entry: ConfigBackupStore.Entry) {
        launchIoWithLoading(BusyArea.RESTORE) {
            val bytes = readBackupForRestore(config, entry)
            if (bytes == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_unreadable)) }
                return@launchIoWithLoading true
            }
            val profile = profileForBackup(config, entry)
            val targetName = profile?.targetFile ?: config.saveFile
            val dir = getOrCreateTargetDir(treeUri, config, profile?.targetDir)
            if (dir == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_provider_refused_folder)) }
                return@launchIoWithLoading true
            }
            // The marker under the backup list promises the restore is reversible, so the bytes
            // being replaced are stashed first. `findFile` distinguishes "not created yet" from
            // "present": a present file that cannot be read has no backup, and overwriting it
            // would destroy the only copy without a way back.
            val existing = dir.findFile(targetName)
            val current = if (existing == null) {
                null
            } else {
                runCatching {
                    context.contentResolver.openInputStream(existing.uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (existing != null && current == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_existing_unreadable)) }
                return@launchIoWithLoading false
            }
            if (current != null && current.isNotEmpty() && backupStore.save(config.packageName, targetName, current) == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_failed_refused)) }
                return@launchIoWithLoading false
            }
            val target = existing ?: dir.createFile(MIME_BINARY, targetName)
            if (target == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_provider_refused_create)) }
                return@launchIoWithLoading true
            }
            context.contentResolver.openOutputStream(target.uri, "wt")?.use { it.write(bytes) }
                ?: return@launchIoWithLoading run {
                    withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_provider_refused_write)) }
                    true
                }
            // The write call is not the verdict: read the provider's own bytes back and compare
            // them with the backup being restored. A provider that accepts the stream but writes
            // nothing or partially used to still produce "Restored ...".
            val readBack = runCatching {
                context.contentResolver.openInputStream(target.uri)?.use { it.readBytes() }
            }.getOrNull()
            val message = if (readBack == null || !readBack.contentEquals(bytes)) {
                context.getString(R.string.gf_written_no_readback)
            } else {
                context.getString(R.string.gf_restored_backup, entry.formattedTimestamp())
            }
            // Same reasoning as the privileged restore: a verified restore clears the override.
            val cleared = if (readBack != null && readBack.contentEquals(bytes)) {
                applyGameManagerFps(config.packageName, 60)
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                showSnackbar(listOfNotNull(message, cleared).joinToString(" "))
            }
            true
        }
    }

    // ------------------------------------------------------ root-only INI (New State)

    /**
     * Applies the New State INI transform (backlog item M168; field verification pending) — the
     * reference module's choreography
     * minus its concealment commands: the game is force-stopped first (it rewrites its own
     * settings on exit), the current bytes are read, transformed and backed up, the transform
     * is written back, the file keeps the reference's `chmod 0440` lock, and the result is
     * read back so the report is what the device holds — never what was sent.
     *
     * Root-only by construction: the path is another app's private data directory, so there is
     * no fallback channel to offer.
     */
    private fun applyRootOnlyIni(config: GameConfig) {
        val path = config.rootOnlyIniPath ?: return
        if (!shellRunner.isRootAvailable()) {
            showSnackbar(context.getString(R.string.gf_newstate_need_root))
            return
        }
        launchIoWithLoading(BusyArea.PROFILE_PUSH) {
            check(shellRunner.execSafeResult("am", "force-stop", config.packageName).isSuccess) {
                "Could not stop the game; no write was attempted."
            }
            // Existence first, so "the game never wrote it" and "the channel died mid-read"
            // stay distinct messages.
            if (!shellRunner.execSafeResult("test", "-f", path).isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_save_not_created, config.saveFile, config.saveDir))
                }
                return@launchIoWithLoading true
            }
            val original = readRootFile(path)
            if (original == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_newstate_read_failed)) }
                return@launchIoWithLoading true
            }
            val transform = NewStateIniTransform.apply(original)
            if (!transform.matched) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_newstate_unrecognized)) }
                return@launchIoWithLoading true
            }
            if (!transform.changed) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_newstate_already)) }
                return@launchIoWithLoading true
            }
            // No undo point means no write: the transform is about to replace the only copy of
            // the game's INI, and ConfigBackupStore.save reports failure instead of pretending
            // a backup exists. The old code discarded that result and overwrote anyway.
            if (backupStore.save(config.packageName, config.saveFile, original) == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_failed_refused)) }
                return@launchIoWithLoading false
            }
            val pushFile = File.createTempFile("push_", "_" + config.saveFile, context.externalCacheDir ?: context.cacheDir)
            try {
                pushFile.writeBytes(transform.bytes)
                // `cp` over the existing file keeps its inode, owner and mode — which is why
                // the reference's pre-write `chmod 0777` has nothing to do here, and why the
                // write is a copy rather than a delete-and-recreate.
                val copy = rootCommand("cp", "-f", pushFile.absolutePath, path)
                if (!copy.isSuccess) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(R.string.gf_cp_failed, copy.exitCode, copy.stderr.ifBlank { context.getString(R.string.gf_no_output) }))
                    }
                    return@launchIoWithLoading true
                }
                val chmod = rootCommand("chmod", "0440", path)
                if (!chmod.isSuccess) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(
                            R.string.gf_permissions_failed,
                            "chmod ${chmod.exitCode}: ${chmod.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                        ))
                    }
                    return@launchIoWithLoading false
                }
                val readBack = readRootFile(path)
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        if (readBack != null && readBack.contentEquals(transform.bytes)) {
                            context.getString(R.string.gf_newstate_applied)
                        } else {
                            context.getString(R.string.gf_written_no_readback)
                        }
                    )
                }
                true
            } finally {
                pushFile.delete()
            }
        }
    }

    /** Restores one of a root-only config's backups to the same path [applyRootOnlyIni] writes. */
    private fun restoreRootOnlyIni(config: GameConfig, entry: ConfigBackupStore.Entry) {
        val path = config.rootOnlyIniPath ?: return
        if (!shellRunner.isRootAvailable()) {
            showSnackbar(context.getString(R.string.gf_newstate_need_root))
            return
        }
        launchIoWithLoading(BusyArea.RESTORE) {
            val bytes = readBackupForRestore(config, entry)
            if (bytes == null) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_unreadable)) }
                return@launchIoWithLoading true
            }
            val tempFile = File.createTempFile("restore_", "_" + config.saveFile, context.externalCacheDir ?: context.cacheDir)
            try {
                tempFile.writeBytes(bytes)
                check(shellRunner.execSafeResult("am", "force-stop", config.packageName).isSuccess) {
                    "Could not stop the game; no write was attempted."
                }
                // The backup list promises a reversible restore, so stash the live file's bytes
                // first. Existence first, so "the game never wrote it" stays distinct from "it
                // exists but cannot be read" — that one has no backup and must not be replaced.
                val exists = shellRunner.execSafeResult("test", "-f", path).isSuccess
                if (exists) {
                    val current = readRootFile(path)
                    if (current == null) {
                        withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_existing_unreadable)) }
                        return@launchIoWithLoading false
                    }
                    if (backupStore.save(config.packageName, config.saveFile, current) == null) {
                        withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_backup_failed_refused)) }
                        return@launchIoWithLoading false
                    }
                }
                val copy = rootCommand("cp", "-f", tempFile.absolutePath, path)
                if (!copy.isSuccess) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(R.string.gf_cp_failed, copy.exitCode, copy.stderr.ifBlank { context.getString(R.string.gf_no_output) }))
                    }
                    return@launchIoWithLoading true
                }
                // `cp` over an existing file keeps its owner; a file that had to be re-created
                // would otherwise stay root-owned and unreadable by the game, so the owner is
                // taken from the app's own directory (whose owner is the app's UID). The result
                // is checked: announcing "restored" over a file the game cannot read is exactly
                // the failure this path exists to avoid.
                if (!exists) {
                    val uid = shellRunner.execSafe("stat", "-c", "%u", NewStateIniTransform.CONFIG_DIR).trim()
                    if (uid.toLongOrNull() != null) {
                        val chown = rootCommand("chown", "$uid:$uid", path)
                        if (!chown.isSuccess) {
                            withContext(Dispatchers.Main) {
                                showSnackbar(context.getString(
                                    R.string.gf_permissions_failed,
                                    "chown ${chown.exitCode}: ${chown.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                                ))
                            }
                            return@launchIoWithLoading false
                        }
                    }
                }
                val chmod = rootCommand("chmod", "0440", path)
                if (!chmod.isSuccess) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(context.getString(
                            R.string.gf_permissions_failed,
                            "chmod ${chmod.exitCode}: ${chmod.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                        ))
                    }
                    return@launchIoWithLoading false
                }
                // The copy is not the verdict either: compare the bytes the device now holds
                // with the backup being restored.
                val readBack = readRootFile(path)
                val message = if (readBack == null || !readBack.contentEquals(bytes)) {
                    context.getString(R.string.gf_written_no_readback)
                } else {
                    context.getString(R.string.gf_restored_backup, entry.formattedTimestamp())
                }
                withContext(Dispatchers.Main) { showSnackbar(message) }
                true
            } finally {
                tempFile.delete()
            }
        }
    }

    /** Root-created copies of private 0600 files are not readable by the app UID. */
    private suspend fun readRootFile(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val size = rootCommand("stat", "-c", "%s", path)
        if (!size.isSuccess || size.stdout.trim().toLongOrNull() !in 0L..16_777_216L) return@withContext null
        val encoded = rootCommand("base64", path)
        if (!encoded.isSuccess) null else runCatching { java.util.Base64.getMimeDecoder().decode(encoded.stdout) }.getOrNull()
    }

    private suspend fun rootCommand(vararg args: String): ShellRunner.ExecResult =
        shellRunner.execSafeResult("sh", "-c", "[ \"\$(id -u)\" = 0 ] || exit 1; exec \"\$@\"", "catsmoker", *args)

    /** Keeps a missing root-readable file distinct from an existing file that root could not read. */
    private suspend fun readRootFileIfPresent(path: String): ByteArray? {
        val probe = rootCommand("test", "-f", path)
        if (!probe.isSuccess) return if (probe.exitCode == 1) ByteArray(0) else null
        return readRootFile(path)
    }

    fun onMethodSelected(which: Int) {
        _uiState.update { it.copy(showMethodChooser = false) }
        when (which) {
            0 -> performRootAction(
                rootAction = { checkAndStartRootAction() },
                fallbackAction = { checkAndStartShizukuAction() }
            )
            1 -> checkAndStartShizukuAction()
            2 -> {
                _events.tryEmit(EditEvent.LaunchSafPicker)
            }
            3 -> {
                pendingAction = { handleZArchiverAction() }
                handleZArchiverAction()
            }
        }
    }

    fun onSelectFile() {
        _events.tryEmit(EditEvent.LaunchFilePicker)
    }

    fun onCustomFilePicked(uri: Uri) {
        setCustomSelection(uri)
    }

    /**
     * Switches the file type before a pick. The old selection is cleared because a file chosen
     * for `Active.sav` must never be written to `UserCustom.ini` (or vice versa) by accident.
     */
    fun onUploadTargetSelected(index: Int) {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val target = config.uploadTargets.getOrNull(index) ?: return
        setCustomSelection(null)
        _uiState.update {
            it.copy(
                selectedUploadTarget = index,
                uploadDestination = target.destination(
                    Environment.getExternalStorageDirectory().path
                )
            )
        }
    }

    fun onUploadFile() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val target = config.uploadTargets
            .getOrNull(_uiState.value.selectedUploadTarget)
            ?: return showSnackbar(context.getString(R.string.gf_upload_type_unsupported))
        uploadCustomContent(
            selectedFileUri,
            context.getString(R.string.gf_select_file_first),
            context.getString(R.string.custom_upload_success_file),
            target = target,
            shAction = { uri, cfg, t -> uploadCustomFileWithShizuku(uri, cfg, t) },
            safAction = { uri, cfg, t -> uploadCustomFileWithSaf(uri, cfg, t) }
        )
    }

    fun onClearSelection() {
        setCustomSelection(null)
    }

    fun onSafPicked(treeUri: Uri) {
        performSafFileCopy(treeUri, _uiState.value.selectedGame)
    }

    /**
     * The bytes a delivery channel should push for [profile], after the game's own transform.
     *
     * A profile with no `assetPath` is generated, not bundled: PUBG's save profiles carry field
     * edits only (the asset is never read), the `UserCustom.ini` profile is built from the user's
     * generator options right here, and the `UserSettings.ini` profile from its two dropdowns —
     * which is why a changed option invalidates the preview. Only the model-naming games have a
     * bundled transform: Genshin's template must carry the device's real `Build.MODEL` or the
     * game's lookup misses it and the pushed file changes nothing.
     */
    private fun assetBytes(config: GameConfig, profile: GameProfile?): ByteArray {
        if (profile?.assetPath == null) {
            // Both generated PUBG profiles carry `preserveDeviceProfileBackup`, so the file name
            // is what tells them apart — keying on the flag pushed UserCustom bytes into
            // UserSettings.ini.
            if (profile?.targetFile == USER_SETTINGS_INI) {
                val state = _uiState.value
                return PubgUserSettings.template(state.userSettingsSound, state.userSettingsWater)
            }
            // Save profiles patch fields; their asset would be empty anyway.
            if (profile?.preserveDeviceProfileBackup != true) return ByteArray(0)
            return PubgUserCustom.build(
                _uiState.value.generatorOptions,
                isLite = config.packageName == PUBG_PACKAGES[GameType.PUBG_LITE]
            )
        }
        val raw = context.assets.open(profile.assetPath).use { it.readBytes() }
        if (!config.requiresDeviceModel) return raw
        return GenshinConfigTemplate.withThisDevice(String(raw, Charsets.UTF_8))
            .toByteArray(Charsets.UTF_8)
    }

    private fun performSafFileCopy(treeUri: Uri, game: GameType) {
        val config = gameConfigs[game] ?: return
        val profile = requireSelectedProfile(config) ?: return
        launchIoWithLoading(BusyArea.PROFILE_PUSH, successMessage = context.getString(R.string.gf_success_saf)) {
            val pickedDir = DocumentFile.fromTreeUri(context, treeUri) ?: throw IOException("Cannot write")
            // A profile may target its own file name (`UserCustom.ini`) — the picked folder
            // must hold that file, and the name keys the backup the same way.
            val targetName = profile.targetFile ?: config.saveFile
            val existingFile = pickedDir.findFile(targetName)
            // `length() > 0` used to collapse "present but unreadable" into "absent", which
            // made the plan seed the bundled asset over a file it had never read and never
            // backed up. Only a genuinely absent file is a seed now.
            val existingBytes = if (existingFile == null) {
                null
            } else {
                runCatching {
                    context.contentResolver.openInputStream(existingFile.uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (existingFile != null && existingBytes == null) {
                showSnackbar(context.getString(R.string.gf_existing_unreadable))
                return@launchIoWithLoading false
            }
            // SAF reaches a folder the user picked, but the same rule applies: a preview measured
            // before the game rewrote its file must not decide this write.
            if (PubgWriteGuard.isStale(previewGuard, config.packageName, targetName, existingBytes)) {
                abortStalePreview(config, profile)
                return@launchIoWithLoading false
            }
            // What the profile means on this device, decided once for every channel
            // (ProfilePushPlan): seed a missing save, patch specific fields of an existing one,
            // merge a preserve-tail INI, or refuse when the file's layout cannot be verified.
            // Rewriting the device's own bytes was the old behaviour here and reported success
            // while changing nothing.
            val plan = ProfilePushPlan.resolve(
                existing = existingBytes,
                asset = assetBytes(config, profile),
                profile = profile,
                requiresDeviceModel = config.requiresDeviceModel
            )
            val inputBytes = when (plan) {
                is ProfilePushPlan.Result.Bytes -> plan.bytes
                is ProfilePushPlan.Result.Refused -> {
                    showSnackbar(context.getString(
                        R.string.gf_profile_patch_refused,
                        plan.fieldReasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                    ))
                    return@launchIoWithLoading false
                }
                ProfilePushPlan.Result.NothingToApply -> {
                    showSnackbar(context.getString(R.string.gf_profile_nothing_to_apply))
                    return@launchIoWithLoading false
                }
            }
            // Safety backup before the overwrite — the bytes the device actually held, never
            // the payload about to replace them. A file the game never wrote backs up nothing;
            // a backup that cannot be written aborts the push, because there would be no way
            // back from the write (ConfigBackupStore.save reports failure for exactly this).
            if (existingBytes != null && existingBytes.isNotEmpty()) {
                if (backupStore.save(config.packageName, targetName, existingBytes) == null) {
                    showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                    return@launchIoWithLoading false
                }
            }
            val file = existingFile ?: pickedDir.createFile(MIME_BINARY, targetName) ?: throw IOException("Cannot create file")
            context.contentResolver.openOutputStream(file.uri, "wt")?.use { it.write(inputBytes) }
                ?: throw IOException("Cannot open $targetName for writing")
            // The write call is not the verdict: read the provider's own bytes back and compare
            // them with what was meant to be written. A null stream used to fall through to
            // `true` and report a success that never happened.
            val readBack = runCatching {
                context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            }.getOrNull()
            if (readBack == null || !readBack.contentEquals(inputBytes)) {
                throw IOException("read-back at $targetName does not match the written bytes")
            }
            true
        }
    }

    fun onCustomFolderPicked(uri: Uri) {
        if (!SafGrants.takePersisted(context, uri, requireWrite = true)) {
            // The picker returned but the provider did not record a persistable grant: keep
            // nothing, do not run the parked write against a folder we cannot reach, and say so.
            customPackagePending = null
            pendingAction = null
            showSnackbar(context.getString(R.string.gf_grant_lost))
            return
        }
        customPackagePending?.let { pkg ->
            customUploadPrefs.edit { putString(getCustomPrefsKey(pkg), uri.toString()) }
        }
        pendingAction?.invoke()
        pendingAction = null
    }

    fun onLaunchGame() {
        val selected = _uiState.value.selectedGame
        val definition = fileEngineeringGames[selected] ?: return
        val packageName = _uiState.value.installedPackages[selected]
            ?: definition.probeInstallation(::probePackage).installedPackage
            ?: definition.storePackage
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure {
                showSnackbar(context.getString(R.string.gf_game_not_installed_toast))
            }
        } else {
            showSnackbar(context.getString(R.string.gf_game_not_installed_toast))
        }
    }

    /**
     * The selected profile, or a snackbar naming the step that is missing. Every push channel
     * gates on "a profile is selected", not on "an asset path exists": the PUBG profiles are
     * generated, so they legitimately have no bundled file behind them.
     */
    private fun requireSelectedProfile(config: GameConfig): GameProfile? {
        val profile = selectedProfileOf(config)
        if (profile == null) showSnackbar(context.getString(R.string.apply_profile_first))
        return profile
    }

    /** The selected profile of [config] — the same clamping rule [requireSelectedProfile] uses. */
    private fun selectedProfileOf(config: GameConfig): GameProfile? =
        config.profiles.getOrNull(_uiState.value.selectedProfile.coerceAtMost(config.profiles.lastIndex))

    /**
     * The profile a backup entry belongs to, by the original file name [ConfigBackupStore]
     * keeps in its `<timestamp>_<name>` layout — how a restore finds the right file and
     * directory for a profile that does not target the config's own `saveFile`.
     */
    private fun profileForBackup(config: GameConfig, entry: ConfigBackupStore.Entry): GameProfile? {
        return config.profiles.firstOrNull { it.targetFile == entry.originalName }
    }

    private fun readBackupForRestore(config: GameConfig, entry: ConfigBackupStore.Entry): ByteArray? {
        if (config.packageName in PUBG_PACKAGES.values && entry.originalName != config.saveFile &&
            profileForBackup(config, entry) == null
        ) return null
        return backupStore.readBytes(entry, expectedPackage = config.packageName)
    }

    private fun setCustomSelection(fileUri: Uri?) {
        selectedFileUri = fileUri
        _uiState.update {
            it.copy(
                // The raw name, not a formatted sentence: the screen resolves the localized
                // "Selected: …" at composition so a language switch cannot leave stale copy.
                selectedFileName = fileUri?.let { uri ->
                    getDisplayName(uri) ?: uri.toString()
                }
            )
        }
    }

    private fun uploadCustomContent(
        uri: Uri?,
        msg: String,
        success: String,
        target: GameUploadTarget,
        shAction: suspend (ByteArray, GameConfig, GameUploadTarget) -> Boolean,
        safAction: (ByteArray, GameConfig, GameUploadTarget) -> Boolean
    ) {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        if (uri == null) {
            showSnackbar(context.getString(R.string.custom_upload_failed, msg))
            return
        }
        launchIoWithLoading(BusyArea.CUSTOM_UPLOAD, successMessage = success) {
            val limit = PubgUploadPlan.uploadLimit(target.format)
            val imported = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBoundedBytes(limit) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: InputTooLargeException) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_upload_too_large, limit / 1024))
                }
                return@launchIoWithLoading false
            } catch (_: Exception) {
                null
            }
            if (imported == null) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_upload_unreadable))
                }
                return@launchIoWithLoading false
            }
            val invalid = PubgUploadPlan.validate(imported, target.format)
            if (invalid != null) {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        context.getString(
                            when (invalid) {
                                PubgUploadPlan.Invalid.EMPTY -> R.string.gf_upload_empty
                                PubgUploadPlan.Invalid.NOT_GVAS -> R.string.gf_upload_not_gvas
                                PubgUploadPlan.Invalid.NOT_USER_CUSTOM_INI -> R.string.gf_upload_not_usercustom
                            }
                        )
                    )
                }
                return@launchIoWithLoading false
            }
            val shizuku = shellRunner.verifyShizukuAccess()
            val canUseShizuku = shizuku.canExecute ||
                (shizuku.binderConnected && shellRunner.requestShizukuPermission())
            if (gameConfigs[_uiState.value.selectedGame] !== config) return@launchIoWithLoading false
            if (canUseShizuku) shAction(imported, config, target)
            else safAction(imported, config, target)
        }
    }

    private suspend fun uploadCustomFileWithShizuku(
        imported: ByteArray,
        config: GameConfig,
        target: GameUploadTarget
    ): Boolean {
        val root = Environment.getExternalStorageDirectory().path
        val destDir = root + target.directory.trimEnd('/')
        val targetPath = "$destDir/${target.fileName}"
        val tempFile = File(
            context.externalCacheDir ?: context.cacheDir,
            "Custom_${target.fileName}"
        )
        return try {
            check(shellRunner.execSafeResult("test", "-d", "$root/Android/data/${config.packageName}").isSuccess) {
                "The game's data directory is missing or inaccessible. Run the game first."
            }
            check(shellRunner.execSafeResult("am", "force-stop", config.packageName).isSuccess) {
                "Could not stop the game; no write was attempted."
            }
            val exists = shellRunner.execSafeResult("test", "-f", targetPath).isSuccess
            val existingBytes = shellRunner.readFileDirect(targetPath, forceBind = true)
            if (existingBytes == null) {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        if (shellRunner.isShizukuRunning()) context.getString(R.string.gf_shizuku_channel_unavailable_short)
                        else context.getString(R.string.gf_no_privileged_channel)
                    )
                }
                return false
            }
            check(!exists || existingBytes.isNotEmpty()) { "The current file is unreadable; no write was attempted." }
            val existing = existingBytes.takeIf { it.isNotEmpty() }
            val payload = PubgUploadPlan.payload(imported, existing, target.format)
            check(existing == null || backupStore.save(config.packageName, target.fileName, existing) != null) {
                "Backup failed; refusing to overwrite the current file."
            }
            // A locked UserCustom.ini is read-only through FUSE until root restores the mode.
            if (target.fileName == USER_CUSTOM_INI && !setUserCustomIniLock(targetPath, false)) {
                return false
            }
            check(shellRunner.execSafeResult("mkdir", "-p", destDir).isSuccess) { "The target directory is not writable." }
            tempFile.writeBytes(payload)
            val copy = shellRunner.execSafeResult("cp", "-f", tempFile.absolutePath, targetPath)
            if (!copy.isSuccess) {
                withContext(Dispatchers.Main) {
                    showSnackbar(
                        context.getString(
                            R.string.gf_cp_failed,
                            copy.exitCode,
                            copy.stderr.ifBlank { context.getString(R.string.gf_no_output) }
                        )
                    )
                }
                return false
            }
            // The copy's exit code is not the report: read the destination back and compare
            // the actual bytes before claiming success.
            val readBack = shellRunner.readFileDirect(targetPath, forceBind = true)
            if (readBack == null || !readBack.contentEquals(payload)) {
                withContext(Dispatchers.Main) {
                    showSnackbar(context.getString(R.string.gf_upload_verify_failed, targetPath))
                }
                return false
            }
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                showSnackbar(
                    context.getString(
                        R.string.custom_upload_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                )
            }
            false
        } finally {
            tempFile.delete()
        }
    }

    private fun uploadCustomFileWithSaf(
        imported: ByteArray,
        config: GameConfig,
        target: GameUploadTarget
    ): Boolean {
        val treeUri = getCustomGameTreeUri(config.packageName)
            ?: run {
                requestCustomGameFolderAccess(config.packageName)
                return false
            }
        return try {
            val targetDir = getOrCreateTargetDir(treeUri, config, target.directory) ?: return false
            val existingFile = targetDir.findFile(target.fileName)
            val existing = existingFile?.let { file ->
                runCatching {
                    context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            check(existingFile == null || existing != null) { "The existing file is unreadable; no write was attempted." }
            val payload = PubgUploadPlan.payload(imported, existing, target.format)
            // Preserve the provider's existing document identity and refuse unbacked overwrites.
            check(existing == null || existing.isEmpty() || backupStore.save(config.packageName, target.fileName, existing) != null) {
                "Backup failed; refusing to overwrite the current file."
            }
            val file = existingFile ?: targetDir.createFile(MIME_BINARY, target.fileName) ?: return false
            context.contentResolver.openOutputStream(file.uri, "wt")?.use { output ->
                output.write(payload)
            } ?: return false
            // Verify by reading the provider's own bytes back, not by the write call returning.
            val readBack = runCatching {
                context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            }.getOrNull()
            if (readBack == null || !readBack.contentEquals(payload)) {
                showSnackbar(
                    context.getString(R.string.gf_upload_verify_failed, target.fileName)
                )
                false
            } else {
                true
            }
        } catch (e: Exception) {
            showSnackbar(
                context.getString(
                    R.string.custom_upload_failed,
                    e.message ?: e.javaClass.simpleName
                )
            )
            false
        }
    }

    private fun requestCustomGameFolderAccess(packageName: String) {
        pendingAction = null
        customPackagePending = packageName
        _events.tryEmit(EditEvent.LaunchFolderPicker(PubgSafAccess.initialFolderUri(packageName, Build.VERSION.SDK_INT)))
        showSnackbar(context.getString(R.string.custom_upload_need_folder_access, packageName))
    }

    private fun getCustomGameTreeUri(packageName: String): Uri? =
        customUploadPrefs.getString(getCustomPrefsKey(packageName), null)?.toUri()?.takeIf {
            // A stored URI is only usable while the OS still lists the persisted grant; a
            // revoked permission must lead the caller to request the folder again.
            SafGrants.hasPersisted(context, it, requireWrite = true)
        }

    private fun getCustomPrefsKey(packageName: String): String = "saf_tree_uri_$packageName"

    private fun getOrCreateTargetDir(
        treeUri: Uri,
        config: GameConfig,
        saveDirOverride: String? = null
    ): DocumentFile? {
        val base = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        // The tree the user picked is the game's Android/data root, and the config's saveDir says
        // where the game actually reads from — PUBG nests seven levels, Genshin sits directly in
        // files/. Derived rather than hardcoded so a game added without its own branch works.
        // [saveDirOverride] is a profile's own target directory (UserCustom.ini sits in
        // Saved/Config/Android, not SaveGames) — same descent, different tail.
        val pathSegments = (saveDirOverride ?: config.saveDir).trim('/').split('/').filter { it.isNotBlank() }
        var current = base
        for (segment in pathSegments) {
            val next = current.findFile(segment) ?: current.createDirectory(segment)
            if (next == null) return null
            current = next
        }
        return current
    }

    private fun getDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1 && it.moveToFirst()) it.getString(index) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun checkAndStartShizukuAction() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        performPrivilegedCopy(config)
    }

    private suspend fun ensureShizukuAccess(): Boolean {
        val current = shellRunner.verifyShizukuAccess()
        if (current.canExecute || current.binderConnected && shellRunner.requestShizukuPermission()) return true
        val reason = when {
            !shellRunner.isShizukuRunning() -> R.string.gf_shizuku_not_running
            current.status.isGranted -> R.string.gf_shizuku_channel_unavailable_short
            else -> R.string.gf_shizuku_denied
        }
        showSnackbar(context.getString(reason))
        // A stopped Shizuku service cannot be fixed from inside this app; open Shizuku itself so
        // the next tap works instead of repeating the same refusal.
        if (!shellRunner.isShizukuRunning()) _events.tryEmit(EditEvent.OpenShizukuApp)
        return false
    }

    private fun checkAndStartRootAction() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        if (selectedProfileOf(config) == null) {
            showSnackbar(context.getString(R.string.apply_profile_first))
            return
        }
        performPrivilegedCopy(config, rootSelected = true)
    }

    /**
     * Applies or clears the read-only lock on the on-device `UserCustom.ini`.
     *
     * The lock is only real through root on the lower `/data/media/0` path — FUSE silently
     * ignores `chmod` through `/sdcard` (measured on the reference POCO, see
     * [PubgUserCustomLock]). Without root there is nothing to apply or verify, so locking returns
     * false and unlocking returns true (the caller's write proceeds and reports its own failure if
     * FUSE refuses it). The reported mode is checked back with `stat`, so a failed `chmod` is
     * never treated as locked or unlocked.
     */
    private suspend fun setUserCustomIniLock(path: String, locked: Boolean): Boolean {
        val media = PubgUserCustomLock.mediaPath(path)
        if (!shellRunner.isRootAvailable() || media == null) return !locked
        val mode = if (locked) PubgUserCustomLock.MODE_LOCKED else PubgUserCustomLock.MODE_UNLOCKED
        val chmod = rootCommand("chmod", mode, media)
        val stat = if (chmod.isSuccess) rootCommand("stat", "-c", "%a", media) else null
        val ok = stat?.isSuccess == true && PubgUserCustomLock.reportsMode(stat.stdout, mode)
        // Both directions are load-bearing: an ini that would not unlock cannot take the new
        // tier, and one that would not lock back can be reverted by the game at the Lobby — the
        // exact failure the lock exists to prevent. Neither is silent.
        if (!ok) {
            withContext(Dispatchers.Main) {
                showSnackbar(context.getString(R.string.gf_permissions_failed, "chmod $mode $media"))
            }
        }
        return ok
    }

    /**
     * Lifts or clears Android's own per-uid frame-rate override for a PUBG package.
     *
     * The save edit and the generated profile only change what the game asks for; GameManager keeps
     * its own vote, and on the reference device it stayed at 60 while the panel ran at 120 Hz. This
     * is best-effort on purpose: `cmd game` is hidden before Android 12 and absent on some ROMs, and
     * a missing override must never fail an otherwise verified file write.
     *
     * @return a status line to append to the success message, or null when no call was possible.
     */
    private suspend fun applyGameManagerFps(packageName: String, fps: Int): String? {
        if (!PubgGameManagerFps.supported) return null
        val result = runCatching {
            shellRunner.execSafeResult(*PubgGameManagerFps.arguments(packageName, fps).toTypedArray())
        }.getOrNull()
        return if (result?.isSuccess == true) {
            context.getString(R.string.gf_game_manager_lifted, fps)
        } else {
            context.getString(R.string.gf_game_manager_unsupported)
        }
    }

    private fun performPrivilegedCopy(config: GameConfig, rootSelected: Boolean = false) {
        val profile = requireSelectedProfile(config) ?: return
        val successMessage = context.getString(
            if (rootSelected) R.string.gf_success_root else R.string.gf_success_shizuku
        )
        launchIoWithLoading(BusyArea.PROFILE_PUSH, successMessage = successMessage) {
            if (!rootSelected && !ensureShizukuAccess()) return@launchIoWithLoading false
            if (gameConfigs[_uiState.value.selectedGame] !== config ||
                selectedProfileOf(config) != profile
            ) return@launchIoWithLoading false
            var pushFile: File? = null
            // Remote staging name, cleared once the swap succeeds so the cleanup below only
            // removes a temp file that is actually still there.
            var remoteTempPath: String? = null
            try {
                val cacheDir = context.externalCacheDir ?: context.cacheDir
                // A profile may carry its own target — `UserCustom.ini` lands in
                // `Saved/Config/Android/`, not `SaveGames/` — and its file name also keys its
                // backups, so a restore returns the right bytes to the right file.
                val targetName = profile.targetFile ?: config.saveFile
                val destDir = Environment.getExternalStorageDirectory().path +
                    (profile.targetDir ?: config.saveDir)
                val destPath = destDir + targetName

                val gameRoot = "${Environment.getExternalStorageDirectory().path}/Android/data/${config.packageName}"
                check(shellRunner.execSafeResult("test", "-d", gameRoot).isSuccess) {
                    "The game's data directory is missing or inaccessible. Run the game first."
                }
                check(shellRunner.execSafeResult("am", "force-stop", config.packageName).isSuccess) {
                    "Could not stop the game; no write was attempted."
                }
                val exists = shellRunner.execSafeResult("test", "-f", destPath).isSuccess
                // Only a proven absent target may be seeded; unreadable is not absent.
                val existingBytes = if (rootSelected) readRootFileIfPresent(destPath)
                else shellRunner.readFileDirect(destPath, forceBind = true)
                if (existingBytes == null) {
                    withContext(Dispatchers.Main) {
                        showSnackbar(
                            if (rootSelected) context.getString(R.string.gf_existing_unreadable)
                            else if (shellRunner.isShizukuRunning()) context.getString(R.string.gf_shizuku_channel_unavailable_short)
                            else context.getString(R.string.gf_no_privileged_channel)
                        )
                    }
                    return@launchIoWithLoading false
                }
                check(!exists || existingBytes.isNotEmpty()) { "The current file is unreadable; no write was attempted." }
                val existing = existingBytes.takeIf { it.isNotEmpty() }

                // Unified PUBG FPS sync: whichever of the two files this profile writes, the other
                // file and the GameManager vote are brought to the same tier in the same apply.
                // `Unlock 120 FPS` (a save profile) syncs the on-device UserCustom.ini ceiling; the
                // generated UserCustom.ini profile patches Active.sav's FPS ints when the save
                // exists; both end with the `cmd game` override. The tier is derived once here.
                val externalRoot = Environment.getExternalStorageDirectory().path
                val targetIsIni = profile.targetFile == USER_CUSTOM_INI
                val userCustomDirPath = externalRoot + PubgUploadPlan.userCustomDir(config.packageName)
                val userCustomPath = userCustomDirPath + USER_CUSTOM_INI
                val saveDirPath = externalRoot + config.saveDir
                val savePath = saveDirPath + config.saveFile
                val syncFps = when {
                    profile.saveEdits.isNotEmpty() ->
                        PubgGameManagerFps.fpsOf(profile.saveEdits[PubgSavePatcher.FIELD_BATTLE_FPS])
                    targetIsIni -> PubgUserCustom.fpsValue(_uiState.value.generatorOptions.fps)
                    else -> null
                }
                val currentIniForSync = if (profile.saveEdits.isNotEmpty() && syncFps != null) {
                    readTargetBytes(userCustomPath)
                } else null
                val syncedIniBytes = if (profile.saveEdits.isNotEmpty() && syncFps != null) {
                    PubgUserCustom.syncFpsInExistingIni(currentIniForSync, syncFps)
                } else null

                // The preview the user confirmed described these bytes; if the game rewrote its
                // file since (a finished match writes Active.sav, a settings change writes
                // UserCustom.ini), the counts on screen no longer describe what would be
                // replaced. Stop, re-measure and ask again rather than applying a stale plan.
                if (PubgWriteGuard.isStale(previewGuard, config.packageName, targetName, existing)) {
                    abortStalePreview(config, profile)
                    return@launchIoWithLoading false
                }

                // Safety backup before the overwrite — the bytes the device actually held, not
                // the payload about to replace them (see ConfigBackupStore). A file the game
                // never wrote backs up nothing. A backup that cannot be written aborts the
                // push: without it the user has no way back from the write.
                // The ini undo point is written first when a save profile also syncs the ini, so
                // its snapshot is never newer than the save's: a paired restore
                // (PubgBackupPairing) then finds the ceiling that actually ran with that save.
                if (syncedIniBytes != null && currentIniForSync != null && currentIniForSync.isNotEmpty()) {
                    if (backupStore.save(config.packageName, USER_CUSTOM_INI, currentIniForSync) == null) {
                        showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                        return@launchIoWithLoading false
                    }
                }
                if (existing != null) {
                    if (backupStore.save(config.packageName, targetName, existing) == null) {
                        showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                        return@launchIoWithLoading false
                    }
                }

                // What the profile means on this device — the same decision every channel makes
                // (ProfilePushPlan). Patching the fields the profile names replaced the old
                // "prefer the file already there" branch, which rewrote the device's bytes with
                // themselves and reported success without changing anything.
                val inputBytes: ByteArray = when (val plan = ProfilePushPlan.resolve(
                    existing = existing,
                    asset = assetBytes(config, profile),
                    profile = profile,
                    requiresDeviceModel = config.requiresDeviceModel
                )) {
                    is ProfilePushPlan.Result.Bytes -> plan.bytes
                    is ProfilePushPlan.Result.Refused -> {
                        showSnackbar(context.getString(
                            R.string.gf_profile_patch_refused,
                            plan.fieldReasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                        ))
                        return@launchIoWithLoading false
                    }
                    ProfilePushPlan.Result.NothingToApply -> {
                        showSnackbar(context.getString(R.string.gf_profile_nothing_to_apply))
                        return@launchIoWithLoading false
                    }
                }

                // Applying the generated UserCustom.ini profile must not leave Active.sav at the
                // old tier: when the save exists and the chosen tier is one it can carry
                // (60/90), patch its FPS ints too. Its undo point is taken after the ini's, so
                // the pair keeps the apply order. 30/40 have no save tier and sync nothing.
                var saveSyncPrevious: ByteArray? = null
                val saveSyncBytes: ByteArray? = if (targetIsIni && syncFps != null) {
                    val syncEdits = PubgSavePatcher.fpsEdits(syncFps)
                    if (syncEdits.isEmpty()) null else {
                        val currentSave = readTargetBytes(savePath)
                        if (currentSave == null) {
                            showSnackbar(context.getString(
                                if (rootSelected) R.string.gf_existing_unreadable
                                else if (shellRunner.isShizukuRunning()) R.string.gf_shizuku_channel_unavailable_short
                                else R.string.gf_no_privileged_channel
                            ))
                            return@launchIoWithLoading false
                        }
                        if (currentSave.isEmpty()) null else when (
                            val syncPatch = PubgSavePatcher.patch(currentSave, syncEdits)
                        ) {
                            is PubgSavePatcher.PatchResult.Ok -> {
                                if (backupStore.save(config.packageName, config.saveFile, currentSave) == null) {
                                    showSnackbar(context.getString(R.string.gf_backup_failed_refused))
                                    return@launchIoWithLoading false
                                }
                                // The same bytes the undo point just kept: the pair's rollback
                                // payload, read once.
                                saveSyncPrevious = currentSave
                                syncPatch.data
                            }
                            is PubgSavePatcher.PatchResult.Refused -> {
                                showSnackbar(context.getString(
                                    R.string.gf_profile_patch_refused,
                                    syncPatch.reasons.entries.joinToString(" · ") { "${it.key} — ${it.value}" }
                                ))
                                return@launchIoWithLoading false
                            }
                        }
                    }
                } else null

                // A locked UserCustom.ini (0440, see PubgUserCustomLock) is read-only through FUSE,
                // so clear the lock before replacing or restoring it. Every ini this apply touches
                // is opened here, before either file is replaced: an unlock that only fails after
                // the other file has landed is the partial pair this transaction exists to
                // prevent.
                if (targetIsIni && !setUserCustomIniLock(destPath, false)) {
                    return@launchIoWithLoading false
                }
                if (syncedIniBytes != null && !setUserCustomIniLock(userCustomPath, false)) {
                    return@launchIoWithLoading false
                }

                // The push file is created and written by this app alone, under a fresh name on
                // every run, so no privileged-uid leftover can ever be sitting on it.
                pushFile = File.createTempFile("push_", "_" + config.saveFile, cacheDir)
                pushFile.writeBytes(inputBytes)

                // Every step reports its own verdict. The old code discarded both results and
                // announced success unconditionally, so a failed mkdir or a refused copy still
                // produced a success message unconditionally.
                val mkdir = shellRunner.execSafeResult("mkdir", "-p", destDir)
                if (!mkdir.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_cp_failed,
                        mkdir.exitCode,
                        mkdir.stderr.ifBlank { context.getString(R.string.gf_no_output) }
                    ))
                    return@launchIoWithLoading false
                }
                // The payload lands on a dot-file inside the destination directory first. The
                // old `cp -f` truncated the live file in place, so a write interrupted by
                // process death or power loss left a torn config whose only intact copy was
                // the backup. The temp is on the same filesystem as the target, so `mv` is a
                // single rename(2): the target holds either the old bytes or the new ones,
                // never a mixture, and a failed copy leaves it untouched.
                val remoteTemp = destDir + "." + config.saveFile + ".catsmoker-" + UUID.randomUUID() + ".tmp"
                remoteTempPath = remoteTemp
                val copy = shellRunner.execSafeResult("cp", "-f", pushFile.absolutePath, remoteTemp)
                if (!copy.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_cp_failed,
                        copy.exitCode,
                        copy.stderr.ifBlank { context.getString(R.string.gf_no_output) }
                    ))
                    return@launchIoWithLoading false
                }
                // The new inode's contents reach the disk before it takes the target's name:
                // after the rename, a crash can no longer be repaired by rewriting the temp.
                val sync = shellRunner.execSafeResult("sync", remoteTemp)
                if (!sync.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_cp_failed,
                        sync.exitCode,
                        sync.stderr.ifBlank { context.getString(R.string.gf_no_output) }
                    ))
                    return@launchIoWithLoading false
                }

                // `mv` swaps the inode, so owner and mode travel with the temp file rather
                // than with the old target: both are set before the swap. An existing target
                // keeps the exact owner/mode it had (cp-over used to inherit them; a rename
                // cannot); a seed has no game-written file to inherit from and takes the game
                // directory's owner with a 0660 mode (owner and group read/write). A game
                // that cannot read or rewrite its own config is a broken write, not a
                // best-effort detail — both failures abort here, like the New State restore's
                // checked chown/chmod. The SELinux context stays best-effort: FUSE
                // synthesizes it, and a missing restorecon on some builds must not block an
                // otherwise verified write.
                val ownerMode = if (existing != null) {
                    shellRunner.execSafe("stat", "-c", "%u:%g %a", destPath).trim()
                } else {
                    shellRunner.execSafe("stat", "-c", "%u:%g", destDir).trim() + " 660"
                }
                if (!Regex("^\\d+:\\d+ \\d+$").matches(ownerMode)) {
                    showSnackbar(context.getString(
                        R.string.gf_permissions_failed,
                        "stat $destPath"
                    ))
                    return@launchIoWithLoading false
                }
                val chown = shellRunner.execSafeResult(
                    "chown", ownerMode.substringBefore(' '), remoteTemp
                )
                if (!chown.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_permissions_failed,
                        "chown ${chown.exitCode}: ${chown.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                    ))
                    return@launchIoWithLoading false
                }
                val chmod = shellRunner.execSafeResult(
                    "chmod", ownerMode.substringAfter(' '), remoteTemp
                )
                if (!chmod.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_permissions_failed,
                        "chmod ${chmod.exitCode}: ${chmod.stderr.ifBlank { context.getString(R.string.gf_no_output) }}"
                    ))
                    return@launchIoWithLoading false
                }
                shellRunner.execSafeResult(
                    "sh", "-c", "restorecon '$remoteTemp' 2>/dev/null || true"
                )
                val move = shellRunner.execSafeResult("mv", "-f", remoteTemp, destPath)
                if (!move.isSuccess) {
                    showSnackbar(context.getString(
                        R.string.gf_cp_failed,
                        move.exitCode,
                        move.stderr.ifBlank { context.getString(R.string.gf_no_output) }
                    ))
                    return@launchIoWithLoading false
                }
                remoteTempPath = null

                // The copy is not the verdict either: read the device's file back and compare it
                // with the bytes that were meant to land.
                val readBack = if (rootSelected) readRootFile(destPath)
                else shellRunner.readFileDirect(destPath, forceBind = true)
                if (readBack == null || !readBack.contentEquals(inputBytes)) {
                    throw IOException("read-back at $destPath does not match the written bytes")
                }
                // Companion write, as one transaction with the file above: a save profile gets the
                // same ceiling into UserCustom.ini, an ini profile gets Active.sav's FPS ints
                // patched. A companion that cannot be written puts the verified target back to
                // the bytes it replaced, so the pair never describes two different tiers.
                val companion: PairWrite? = when {
                    syncedIniBytes != null ->
                        PairWrite(userCustomPath, userCustomDirPath, syncedIniBytes, currentIniForSync)
                    saveSyncBytes != null ->
                        PairWrite(savePath, saveDirPath, saveSyncBytes, saveSyncPrevious)
                    else -> null
                }
                if (companion != null &&
                    !pushCompanion(PairWrite(destPath, destDir, inputBytes, existing), companion)
                ) {
                    return@launchIoWithLoading false
                }
                // The ini whose bytes are now verified on disk — the profile's own target, or the
                // companion a save profile synced — is locked again for the 90/120 tiers so PUBG
                // 4.7.0 cannot revert it at Lobby. A failed lock reports itself.
                val writtenIni = when {
                    targetIsIni -> destPath
                    syncedIniBytes != null -> userCustomPath
                    else -> null
                }
                if (writtenIni != null && syncFps != null && PubgUserCustomLock.shouldLock(syncFps)) {
                    setUserCustomIniLock(writtenIni, true)
                }
                // The files just changed, so a preview measured against the old bytes no longer
                // describes them. Dropping it is cheaper than explaining stale counts.
                previewGuard = null
                _uiState.update { it.copy(profilePreview = null) }
                // The files now ask for the chosen tier, but Android's own override still sits at
                // the game's last vote, so the same lift the save editor performs applies here.
                if (syncFps != null) {
                    applyGameManagerFps(config.packageName, syncFps)?.let { message ->
                        withContext(Dispatchers.Main) { showSnackbar(message) }
                    }
                }

                true
            } catch (e: Exception) {
                throw e
            } finally {
                pushFile?.delete()
                // A failure after staging leaves only our own dot-file behind: the target was
                // never touched before the rename, so there is nothing else to restore.
                // NonCancellable: a cancelled push must still be able to remove its temp.
                remoteTempPath?.let { withContext(NonCancellable) { shellRunner.execSafe("rm", "-f", it) } }
            }
        }
    }

    private fun handleZArchiverAction() {
        val config = gameConfigs[_uiState.value.selectedGame] ?: return
        val profile = requireSelectedProfile(config) ?: return
        // Defense in depth for the chooser's hidden row: this profile's payload depends on the
        // file already on the device, which a manual copy cannot read.
        if (ProfilePushPlan.needsExistingFile(profile)) {
            showSnackbar(context.getString(R.string.gf_zarchiver_unavailable))
            return
        }
        launchIoWithLoading(BusyArea.PROFILE_PUSH) {
            pasteFileToDownloads(config, profile)
            withContext(Dispatchers.Main) { _events.tryEmit(EditEvent.ShowZArchiverDialog) }
            true
        }
    }

    @Throws(IOException::class)
    private fun pasteFileToDownloads(config: GameConfig, profile: GameProfile?) {
        // Exported through the same transform as a direct push, so the manual file the user moves
        // with ZArchiver carries this device's model rather than the placeholder.
        val inputBytes = assetBytes(config, profile)
        // The file has to land under the name the game reads, which for a profile is its own
        // target (`UserCustom.ini`), not the config's save file.
        val displayName = profile?.targetFile ?: config.saveFile
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                android.content.ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
            ) ?: throw IOException("MediaStore failed")
            context.contentResolver.openOutputStream(uri)?.use { it.write(inputBytes) }
        } else {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), displayName).writeBytes(inputBytes)
        }
    }

    fun launchZArchiver(): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(ZARCHIVER_PACKAGE)
        return if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } else {
            openPlayStore(ZARCHIVER_PACKAGE)
        }
    }

    /**
     * Opens the game's Play Store listing — the GAME NOT FOUND card's one-tap install path,
     * same fallback chain [launchZArchiver] has always used: market app first, browser URL
     * when no market app answers. Never throws; false only means every launcher refused.
     */
    fun openPlayStore(packageName: String): Boolean {
        return try {
            val marketIntent = Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(marketIntent)
            true
        } catch (_: Exception) {
            try {
                val webIntent = Intent(
                    Intent.ACTION_VIEW,
                    "https://play.google.com/store/apps/details?id=$packageName&hl=en".toUri()
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
                true
            } catch (_: Exception) {
                showSnackbar(context.getString(R.string.fe_store_unavailable))
                false
            }
        }
    }

    fun showSnackbar(message: String) {
        _events.tryEmit(EditEvent.Toast(message, isLong = true))
    }

    private fun launchIoWithLoading(
        area: BusyArea,
        successMessage: String? = null,
        task: suspend () -> Boolean
    ) {
        if (_uiState.value.isLoading) return
        _uiState.update { it.copy(isLoading = true, busyArea = area) }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = try {
                task()
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isLoading = false, busyArea = null) }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { showSnackbar(context.getString(R.string.gf_failed, e.message)) }
                false
            }
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(isLoading = false, busyArea = null) }
                if (ok && successMessage != null) showSnackbar(successMessage)
            }
        }
    }

    private companion object {
        const val SELECTED_GAME = "file_engineering_game"
        const val SHOW_EDITOR_ANYWAY = "file_engineering_show_anyway"
        const val SCOPED_DOCUMENT_REQUEST = "scoped_document_request"
        const val SCOPED_DOCUMENT_RESULT = "scoped_document_result"
        private const val MIME_BINARY = "application/octet-stream"
        private const val ZARCHIVER_PACKAGE = "ru.zdevs.zarchiver"

        /**
         * The two generated PUBG profiles, by the file they write. Both have `assetPath == null`
         * and `preserveDeviceProfileBackup == true`, so the file name is the only thing that
         * tells the `UserCustom.ini` generator apart from the `UserSettings.ini` one.
         */
        private const val USER_CUSTOM_INI = "UserCustom.ini"
        private const val USER_SETTINGS_INI = "UserSettings.ini"

    }
}
