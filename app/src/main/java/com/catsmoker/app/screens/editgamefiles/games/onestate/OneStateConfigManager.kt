package com.catsmoker.app.screens.editgamefiles.games.onestate

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import com.catsmoker.app.R
import com.catsmoker.app.platform.io.MAX_USER_FILE_BYTES
import com.catsmoker.app.platform.io.readBoundedBytes
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.platform.shell.ShizukuAccessState
import com.catsmoker.app.screens.editgamefiles.storage.ConfigBackupStore
import com.catsmoker.app.screens.gaming.graphics.GameInterventions
import com.catsmoker.app.screens.gaming.mode.RefreshRateController
import com.catsmoker.app.screens.gaming.mode.SettingValue
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.inject.Inject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext

/**
 * OneState RP graphics configuration editor.
 *
 * Target file: /sdcard/Android/data/com.Chillgaming.oneState/files/configs/graphics-config-cache.json
 *
 * Schema (key fields):
 * {
 *   "config": {
 *     "common": { "adaptiveGraphics": false, "graphicsApi": 0 },
 *     "qualityCurves": { "targetFrameRate": [30, 60] },
 *     "presets": {
 *       "High": { "targetFps": 0, ... },
 *       "Medium": { "targetFps": 0, ... },
 *       "Minimal": { "targetFps": 0, ... },
 *       "Ultra": { "targetFps": 1, ... }
 *     }
 *   }
 * }
 *
 * Preset `targetFps` is an INDEX into `qualityCurves.targetFrameRate`.
 * Stock array = [30, 60] → index 0 = 30 FPS, index 1 = 60 FPS.
 *
 * The array is a two-slot table, not a free list: the in-game Settings → Graphics "Frame rate
 * limit" row draws one option per slot (slot 0 = `[0]`, slot 1 = `[1]`) and highlights the slot
 * named by the current preset's `targetFps`. Entries past index 1 are ignored, and an
 * out-of-range index highlights nothing.
 *
 * Strategy for applying a target FPS N to the slot the user picked (see
 * [OneStateConfigEditor.apply]):
 * 1. Slot 1 → `targetFrameRate = [30, N]` with all presets `targetFps = 1`, so the row reads
 *    `30 | N` with `N` selected
 * 2. Slot 0 → `targetFrameRate = [N, 60]` with all presets `targetFps = 0`, so the row reads
 *    `N | 60` with `N` selected
 * 3. Preserve ALL other fields untouched (fingerprintHash, resolution, featureFlags, adaptive,
 *    `adaptive.byRecommendedPreset` (absolute rates, not indexes), the other qualityCurves)
 *
 * What this edit does and does not do (measured on the reference POCO, One State RP v1.5.0):
 * - It raises the engine's own frame cap. Preset `targetFps` index 0 with `[30, 120]` produced
 *   exactly 30.3 avg FPS, so the game reads the index; with the cap at 120 the main menu reached
 *   71.6–71.9 avg FPS (1% low 62.5, 8 ms present cadence) instead of the 62.4 the stock run
 *   stayed at under the same 120 Hz override.
 * - It does **not** raise the display above 60 Hz. The game's SurfaceView votes
 *   `frameRate = 0.00` (Undefined) in every state, so without the Android Game Mode override the
 *   compositor keeps `frameRateOverride` at 60 Hz and nothing above 60 is ever presented. On the
 *   60 Hz display the main menu measures 62.5 FPS whatever the file says.
 * - In the world the GPU is the limit, not the cap: Low preset measured 50.2 → 54.6 avg FPS.
 * - The in-game row keeps showing `30 | N` while the edit is applied — Restore Backup returns the
 *   stock `[30, 60]` and its `30 | 60` row byte-for-byte.
 * - `graphicsApi` is never written: v1.5.0's Unity player always starts on OpenGL ES
 *   (`cpuVulkanInUse = 0` even with `graphicsApi: 1` in the file).
 *
 * Display pacing (Android 12+/API 31+):
 * - The engine cap alone never lifts the 60 Hz SurfaceView vote. Pacing goes through CatSmoker's
 *   shared [GameInterventions] helper (the same `device_config game_overlay` + `cmd game` table
 *   Gaming Mode uses), so a Shizuku-only user gets the same >60 Hz pacing a root user does — no
 *   second copy of the Game Mode code in this editor.
 * - On restore the override is reset with `cmd game reset com.Chillgaming.oneState`.
 * - When pacing cannot run (SAF-only, no root and no Shizuku) the write still happens and the
 *   result says plainly that >60 Hz pacing needs Shizuku, Root or CatSmoker Gaming Mode.
 *
 * Write channel (Root / Shizuku / SAF):
 * - The user picks the channel explicitly for every Apply and Restore — the editor never picks one
 *   silently and never falls back to another channel without saying so.
 * - SAF keeps a persisted `OpenDocumentTree` grant for the game's configs folder so a device with
 *   neither Root nor Shizuku (Android <10, or Android <14 without Shizuku) can still read and write
 *   the file. The grant is verified against `persistedUriPermissions` before every use.
 *
 * The file lives under `Android/data`, which only a privileged reader can reach, so "the file
 * is missing" and "we are not allowed to look" used to collapse into one message. [readConfig]
 * now reports them as separate outcomes: [ConfigReadResult.PermissionRequired] carries the
 * reason to show and the action to offer, and [ConfigReadResult.ConfigNotFound] is only
 * returned once privilege is known to work. The UI maps those outcomes to strings so the
 * message a user sees names the thing that is actually missing.
 */
@HiltViewModel
class OneStateConfigManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val shellRunner: ShellRunner,
    private val backupStore: ConfigBackupStore,
    private val gameInterventions: GameInterventions,
    private val refreshController: RefreshRateController,
) : ViewModel() {

    companion object {
        const val PACKAGE = "com.Chillgaming.oneState"
        private const val CONFIG_RELATIVE_PATH = "/Android/data/$PACKAGE/files/configs/graphics-config-cache.json"
        private const val CONFIG_FILE_NAME = "graphics-config-cache.json"
        private const val LAUNCH_ACTIVITY = "com.Chillgaming.oneState/com.chillbase.games.ChillbaseActivity"

        /** Sentinel for the Custom entry — a rate the user types, never written as `-1`. */
        const val CUSTOM_FPS = -1

        /**
         * The four rates the editor offers. `Uncapped` is the measured value
         * [OneStateConfigEditor.UNCAPPED_FPS] (999): `[30, -1]` was measured on the reference POCO
         * clamping the engine to 30.3 FPS, so the editor never writes a negative rate.
         */
        val FPS_OPTIONS = listOf(
            FpsOption(R.string.onestate_fps_30, 30),
            FpsOption(R.string.onestate_fps_60, 60),
            FpsOption(R.string.onestate_fps_uncapped, OneStateConfigEditor.UNCAPPED_FPS),
            FpsOption(R.string.onestate_fps_custom_option, CUSTOM_FPS),
        )

        data class FpsOption(@StringRes val labelRes: Int, val value: Int)

        private const val PREFS = "onestate_prefs"
        private const val KEY_SAF_TREE = "saf_tree_uri"
    }

    /** Where the file is read from and written to. Chosen by the user, never guessed. */
    enum class AccessMethod { ROOT, SHIZUKU, SAF }

    /**
     * Outcome of a read. Privilege is its own case so a refusal can never be reported as an
     * absent file: `Android/data` is unreadable to an unprivileged app, which is the exact
     * situation that used to surface as "Config not found".
     */
    sealed interface ConfigReadResult {
        data class Loaded(val config: JsonObject) : ConfigReadResult

        /** Privileged access is missing; [reason] names the next action to offer. */
        data class PermissionRequired(val reason: PrivilegeReason) : ConfigReadResult

        /** Privilege works, so the file genuinely is not there (the game has never run). */
        data object ConfigNotFound : ConfigReadResult

        /** Privilege works and the file is there, but could not be read or parsed. */
        data class Error(val detail: String) : ConfigReadResult
    }

    /** What is missing on the privileged path, in the order the UI offers to fix it. */
    enum class PrivilegeReason {
        /** Shizuku is running and Catsmoker has not been granted access yet. */
        SHIZUKU_NOT_GRANTED,

        /** Shizuku is installed but not started. */
        SHIZUKU_NOT_RUNNING,

        /** Neither root nor a usable Shizuku channel is available. */
        NO_PRIVILEGE,
    }

    /** Current parsed config, null if not yet read or file missing. */
    var currentConfig: JsonObject? = null
        private set

    /** Exact bytes last read from disk, kept so backups are the real pre-image. */
    private var currentRawBytes: ByteArray? = null

    /** Shizuku grant state, so the screen can reload the moment access lands. */
    val shizukuAccess: StateFlow<ShizukuAccessState> = shellRunner.shizukuAccessState

    /** The overlay row the device held before this session's Apply, for an exact undo. */
    private var pacingPriorOverlay: SettingValue? = null

    /** Reads the config from this device's shared storage through the privileged channel. */
    suspend fun readConfig(): ConfigReadResult = readConfigAt(deviceConfigPath())

    /**
     * Reads the config, trying the privileged channel first and the persisted SAF grant second.
     *
     * SAF is only used when privilege is genuinely missing, so a device that has Root or Shizuku
     * keeps reading the real disk file and a device that has neither still sees its config.
     */
    suspend fun readConfigWithPreferred(): ConfigReadResult {
        val privileged = readConfig()
        if (privileged is ConfigReadResult.Loaded) return privileged
        if (safTreeUri() == null) return privileged
        val saf = readConfigViaSaf()
        return if (saf is ConfigReadResult.Loaded) saf else privileged
    }

    /** Reads the config through the persisted SAF folder grant, or says why it cannot. */
    suspend fun readConfigViaSaf(): ConfigReadResult = withContext(Dispatchers.IO) {
        val doc = safConfigDocument()
            ?: return@withContext ConfigReadResult.Error(appContext.getString(R.string.onestate_saf_folder_missing))
        val bytes = runCatching { openBytes(doc) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            currentConfig = null
            currentRawBytes = null
            return@withContext ConfigReadResult.Error(appContext.getString(R.string.onestate_read_failed, "SAF"))
        }
        val parsed = runCatching { JsonParser.parseString(String(bytes, StandardCharsets.UTF_8)).asJsonObject }
            .getOrNull()
        if (parsed == null) {
            currentConfig = null
            currentRawBytes = null
            return@withContext ConfigReadResult.Error("configuration file is not valid JSON")
        }
        currentConfig = parsed
        currentRawBytes = bytes
        ConfigReadResult.Loaded(parsed)
    }

    // =========================================================================================
    // SAF folder grant
    // =========================================================================================

    /** Keeps the folder the user picked for SAF. The system persists the grant itself. */
    fun setSafTreeUri(uri: Uri) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_SAF_TREE, uri.toString()) }
    }

    /** The stored SAF folder, or null when none was picked. */
    fun safTreeUri(): Uri? =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SAF_TREE, null)?.let(Uri::parse)

    /**
     * True only when the stored folder still carries a live read+write grant. The saved URI string
     * alone is not evidence — a grant can be revoked while the app sits in the background.
     */
    fun safGrantAlive(): Boolean {
        val uri = safTreeUri() ?: return false
        return appContext.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
    }

    /** Finds graphics-config-cache.json under the granted tree (directly or one folder down). */
    private fun safConfigDocument(): DocumentFile? {
        val uri = safTreeUri() ?: return null
        if (!safGrantAlive()) return null
        val tree = runCatching { DocumentFile.fromTreeUri(appContext, uri) }.getOrNull() ?: return null
        tree.findFile(CONFIG_FILE_NAME)?.let { return it }
        // The user may have picked a parent (`files`, `Android/data/<pkg>`). Walk one level of
        // folders, never a recursive sweep: the picker is asked for the configs folder itself.
        val candidates = listOf("configs", "files", "Android", "data")
        var current: DocumentFile = tree
        for (name in candidates) {
            current = current.findFile(name) ?: break
            current.findFile(CONFIG_FILE_NAME)?.let { return it }
        }
        return null
    }

    private fun openBytes(doc: DocumentFile): ByteArray? =
        appContext.contentResolver.openInputStream(doc.uri)?.use { it.readBoundedBytes(MAX_USER_FILE_BYTES) }

    /** Writes [bytes] through SAF and proves it by reading the document back. */
    private fun writeViaSaf(bytes: ByteArray): Boolean {
        val doc = safConfigDocument() ?: return false
        val wrote = runCatching {
            appContext.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(bytes) }
        }.isSuccess
        if (!wrote) return false
        val readBack = runCatching { openBytes(doc) }.getOrNull()
        return readBack != null && readBack.contentEquals(bytes)
    }

    /**
     * Reads [path] and classifies the outcome.
     *
     * Kept separate from [readConfig] because Android's `Environment` stub throws on the JVM;
     * unit tests pass an explicit path to exercise the privilege/absence split without it.
     */
    internal suspend fun readConfigAt(path: String): ConfigReadResult = withContext(Dispatchers.IO) {
        probePrivilege()?.let { reason ->
            currentConfig = null
            currentRawBytes = null
            return@withContext ConfigReadResult.PermissionRequired(reason)
        }

        val bytes = shellRunner.readFileDirect(path, forceBind = true) ?: readRootFile(path)

        if (bytes == null || bytes.isEmpty()) {
            currentConfig = null
            currentRawBytes = null
            return@withContext when {
                !fileExists(path) -> ConfigReadResult.ConfigNotFound
                bytes == null -> ConfigReadResult.Error("privileged read failed")
                else -> ConfigReadResult.Error("configuration file is empty")
            }
        }

        val parsed = runCatching { JsonParser.parseString(String(bytes, StandardCharsets.UTF_8)).asJsonObject }
            .getOrNull()
        if (parsed == null) {
            currentConfig = null
            currentRawBytes = null
            return@withContext ConfigReadResult.Error("configuration file is not valid JSON")
        }
        currentConfig = parsed
        currentRawBytes = bytes
        ConfigReadResult.Loaded(parsed)
    }

    /**
     * Null when a privileged channel can act on the file, otherwise the reason it cannot.
     *
     * Root is checked first because it needs no user grant; Shizuku is then asked directly
     * (`verifyShizukuAccess` re-reads the binder) so a grant made while this screen was open
     * is seen without a restart.
     */
    private suspend fun probePrivilege(): PrivilegeReason? = runCatching {
        if (shellRunner.isRootAvailable()) return@runCatching null
        val shizuku = shellRunner.verifyShizukuAccess()
        if (shizuku.canExecute) return@runCatching null
        when {
            shizuku.status == AccessStatus.DENIED -> PrivilegeReason.SHIZUKU_NOT_GRANTED
            shizuku.binderConnected || shizuku.status == AccessStatus.DISCONNECTED ->
                PrivilegeReason.SHIZUKU_NOT_RUNNING

            else -> PrivilegeReason.NO_PRIVILEGE
        }
    }.getOrElse { PrivilegeReason.NO_PRIVILEGE }

    /** True when the file is present, tested through the same privileged channel. */
    private suspend fun fileExists(path: String): Boolean =
        shellRunner.execSafeResult("test", "-e", path).isSuccess

    /** Reads the file via root shell (base64 encoded to preserve binary safety). */
    private suspend fun readRootFile(path: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!shellRunner.isRootAvailable()) return@withContext null
        val sizeResult = shellRunner.execSafeResult("stat", "-c", "%s", path)
        if (!sizeResult.isSuccess) return@withContext null
        val size = sizeResult.stdout.trim().toLongOrNull() ?: return@withContext null
        if (size !in 0L..16_777_216L) return@withContext null

        val encoded = shellRunner.execSafeResult("base64", path)
        if (!encoded.isSuccess) return@withContext null
        runCatching { java.util.Base64.getMimeDecoder().decode(encoded.stdout) }.getOrNull()
    }

    /** Asks Shizuku for the grant; the screen refreshes once this returns. */
    suspend fun requestShizukuPermission(): Boolean = shellRunner.requestShizukuPermission()

    /**
     * Applies [targetFps] to slot [slotIndex] (0 or 1) through the [method] the user picked.
     *
     * The engine cap is one half of the change: the other half is the display pacing, which goes
     * through CatSmoker's shared [GameInterventions] helper on whichever privileged channel exists.
     * Neither is a guaranteed frame rate — see the class notes for the measured numbers.
     *
     * @throws IllegalArgumentException never — an out-of-range rate returns a refused [ApplyResult].
     */
    suspend fun applyConfig(
        targetFps: Int,
        slotIndex: Int,
        method: AccessMethod,
    ): ApplyResult = withContext(Dispatchers.IO) {
        if (targetFps !in OneStateConfigEditor.FPS_RANGE) {
            return@withContext ApplyResult(false, appContext.getString(R.string.onestate_invalid_fps))
        }
        // Only the two slots the in-game row draws can be written; anything else would point the
        // presets at a slot the game ignores.
        if (slotIndex !in OneStateConfigEditor.SLOT_RANGE) {
            return@withContext ApplyResult(false, appContext.getString(R.string.onestate_invalid_slot))
        }

        // The chosen channel has to exist before anything is read, backed up or written.
        channelRefusal(method)?.let { return@withContext ApplyResult(false, it) }

        // Ensure we have current config
        if (currentConfig == null) {
            val read = if (method == AccessMethod.SAF) readConfigViaSaf() else readConfig()
            when (read) {
                is ConfigReadResult.Loaded -> Unit
                is ConfigReadResult.PermissionRequired ->
                    return@withContext ApplyResult(false, privilegeMessage(read.reason))

                ConfigReadResult.ConfigNotFound ->
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_config_not_found))

                is ConfigReadResult.Error ->
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_read_failed, read.detail))
            }
        }
        val config = currentConfig!!
        val path = deviceConfigPath()

        // Force-stop the game before writing: it rewrites the cache on launch and exit, so a
        // write that lands under a running game is undone. `am force-stop` exits 0 for a package
        // that is not running, so a non-zero code is a refused call, not "nothing to stop" —
        // reporting success there would claim an edit the game is about to overwrite.
        // A SAF-only device has no shell to stop the game with; the write still goes ahead (the
        // user is told to close the game) while a privileged device that refuses the stop is
        // reported as refused, exactly as before.
        val stopResult = shellRunner.execSafeResult("am", "force-stop", PACKAGE)
        if (!stopResult.isSuccess && probePrivilege() != null) {
            return@withContext ApplyResult(false, appContext.getString(R.string.gt_stop_refused))
        }

        // Backup the exact bytes read from disk, not a reserialized form of the parsed object.
        val originalBytes: ByteArray = currentRawBytes
            ?: config.toString().toByteArray(StandardCharsets.UTF_8)
        val saved = backupStore.save(PACKAGE, CONFIG_FILE_NAME, originalBytes)
        if (saved == null) {
            return@withContext ApplyResult(false, appContext.getString(R.string.onestate_backup_failed))
        }

        // Mutate a private copy through the pure transform so unknown fields survive and a
        // failed write leaves the in-memory currentConfig at the disk pre-image.
        val modified = try {
            val copy = JsonParser.parseString(String(originalBytes, StandardCharsets.UTF_8)).asJsonObject
            OneStateConfigEditor.apply(copy, targetFps, slotIndex)
        } catch (e: IllegalArgumentException) {
            return@withContext ApplyResult(false, e.message ?: appContext.getString(R.string.onestate_config_not_found))
        } catch (_: Exception) {
            return@withContext ApplyResult(false, appContext.getString(R.string.onestate_read_failed, "invalid JSON"))
        }

        // Write and verify modified config through a read-back
        val modifiedBytes = modified.toString().toByteArray(StandardCharsets.UTF_8)
        val writeResult = writeConfig(path, modifiedBytes, method)
        if (!writeResult.success) return@withContext writeResult
        currentConfig = modified
        currentRawBytes = modifiedBytes

        // Display pacing is a separate lever with its own honest outcome. It needs a privileged
        // shell (the shared Game Mode helper is built on `device_config` + `cmd game`), so a
        // SAF-only write says so instead of pretending the display moved.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return@withContext ApplyResult(true, appContext.getString(R.string.onestate_applied, targetFps))
        }
        val privilege = probePrivilege()
        if (privilege != null) {
            return@withContext ApplyResult(true, appContext.getString(R.string.onestate_saf_notice))
        }
        // The engine cap (999 for Uncapped) is a file number, not a refresh rate: handing it
        // straight to `device_config game_overlay` asked the compositor to pace at 999 Hz. The
        // pacing hint is clamped to what the panel can actually present, and it is only worth
        // sending when both the request and the panel are faster than 60 Hz.
        val panelPeakHz = runCatching { refreshController.peakHzInt() }.getOrDefault(0)
        val pacingHz = OneStateConfigEditor.pacingHz(targetFps, panelPeakHz)
        if (pacingHz == null) {
            // Nothing to pace at (cap 30/60, or a 60 Hz panel). A leftover intervention from a
            // previous Uncapped apply would keep pacing the display for a file that no longer
            // asks for it, so it is reset exactly like Restore does.
            shellRunner.execSafe("cmd", "game", "reset", PACKAGE)
            return@withContext ApplyResult(true, appContext.getString(R.string.onestate_applied, targetFps))
        }
        // Remember what the device held before this write, so Restore can put it back rather
        // than leave whatever the overlay table now says.
        pacingPriorOverlay = when (val prior = gameInterventions.readOverlay(PACKAGE)) {
            is GameInterventions.OverlayValue.Set -> SettingValue(prior.value, existed = true)
            GameInterventions.OverlayValue.Unset -> SettingValue("", existed = false)
            is GameInterventions.OverlayValue.Unreadable -> null
        }
        val paced = gameInterventions.apply(PACKAGE, pacingHz)
        return@withContext if (paced.applied) {
            ApplyResult(
                true,
                appContext.getString(R.string.onestate_applied, targetFps) + " " +
                    appContext.getString(R.string.onestate_pacing_applied, pacingHz),
            )
        } else {
            ApplyResult(
                true,
                appContext.getString(R.string.onestate_applied, targetFps) + " " +
                    appContext.getString(R.string.onestate_pacing_refused, paced.refusal ?: "refused"),
            )
        }
    }

    /**
     * Null when [method] can act on the file here, otherwise the message to show.
     *
     * Root and Shizuku are asked directly rather than inferred from a cached flag, and SAF is
     * asked for a live grant — a revoked permission must read as unavailable, not as a write
     * that silently went nowhere.
     */
    private suspend fun channelRefusal(method: AccessMethod): String? = when (method) {
        AccessMethod.ROOT ->
            if (shellRunner.isRootAvailable()) null
            else appContext.getString(R.string.onestate_method_unavailable, appContext.getString(R.string.gf_method_root))

        AccessMethod.SHIZUKU -> {
            val shizuku = shellRunner.verifyShizukuAccess()
            if (shizuku.canExecute) null
            else appContext.getString(
                R.string.onestate_method_unavailable,
                appContext.getString(R.string.gf_method_shizuku),
            )
        }

        AccessMethod.SAF -> {
            if (safConfigDocument() != null) null
            else appContext.getString(R.string.onestate_saf_folder_missing)
        }
    }

    /** Writes [bytes] to [path] through the chosen channel and verifies by reading back. */
    private suspend fun writeConfig(path: String, bytes: ByteArray, method: AccessMethod): ApplyResult = withContext(Dispatchers.IO) {
        if (method == AccessMethod.SAF) {
            return@withContext if (writeViaSaf(bytes)) ApplyResult(true, "")
            else ApplyResult(false, appContext.getString(R.string.onestate_write_unverified))
        }
        // Textual parent: the path is always absolute, and `File.parentFile` is nullable in a
        // way that would turn a missing directory into an NPE instead of a reported failure.
        val parentDir = path.substringBeforeLast('/', "")

        // writeFileDirect handles Shizuku binder, remote shell fallback, and root internally
        val direct = shellRunner.writeFileDirect(path, bytes)
        if (direct == true) {
            return@withContext if (verifyWritten(path, bytes)) {
                ApplyResult(true, "")
            } else {
                ApplyResult(false, appContext.getString(R.string.onestate_write_unverified))
            }
        }

        // Root fallback (writeFileDirect returns false if Shizuku channel refused).
        if (shellRunner.isRootAvailable()) {
            val tempFile = File.createTempFile("onestate_write_", ".tmp", appContext.cacheDir)
            val stagingDir = parentDir.ifEmpty { "/" }
            var stagedPath: String? = null
            var moved = false
            try {
                tempFile.writeBytes(bytes)
                val mkdir = shellRunner.execSafeResult("mkdir", "-p", stagingDir)
                if (!mkdir.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_mkdir_failed, mkdir.exitCode))
                }
                // Stage beside the target and rename atomically, matching the other privileged
                // writers: cp directly over the live file can leave a torn config on interruption.
                val remoteTemp = "$stagingDir/.onestate_write_${UUID.randomUUID()}.tmp"
                stagedPath = remoteTemp
                val cp = shellRunner.execSafeResult("cp", "-f", tempFile.absolutePath, remoteTemp)
                if (!cp.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, cp.exitCode))
                }
                val sync = shellRunner.execSafeResult("sync", remoteTemp)
                if (!sync.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, sync.exitCode))
                }
                val existing = shellRunner.execSafeResult("test", "-f", path).isSuccess
                val ownerMode = if (existing) {
                    shellRunner.execSafe("stat", "-c", "%u:%g %a", path).trim()
                } else {
                    shellRunner.execSafe("stat", "-c", "%u:%g", stagingDir).trim() + " 660"
                }
                if (!Regex("^\\d+:\\d+ \\d+$").matches(ownerMode)) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_write_unverified))
                }
                val owner = ownerMode.substringBefore(' ')
                val mode = ownerMode.substringAfter(' ')
                val chown = shellRunner.execSafeResult("chown", owner, remoteTemp)
                if (!chown.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, chown.exitCode))
                }
                val chmod = shellRunner.execSafeResult("chmod", mode, remoteTemp)
                if (!chmod.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, chmod.exitCode))
                }
                val mv = shellRunner.execSafeResult("mv", "-f", remoteTemp, path)
                if (!mv.isSuccess) {
                    return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, mv.exitCode))
                }
                moved = true
                return@withContext if (verifyWritten(path, bytes)) {
                    ApplyResult(true, "")
                } else {
                    ApplyResult(false, appContext.getString(R.string.onestate_write_unverified))
                }
            } finally {
                if (!moved) stagedPath?.let { shellRunner.execSafeResult("rm", "-f", it) }
                tempFile.delete()
            }
        }

        // writeFileDirect returns null when no Shizuku channel answered at all
        // In that case we already tried root above, so no channel available
        ApplyResult(false, appContext.getString(R.string.onestate_no_write_channel))
    }

    /** Confirms the persisted file bytes match what was written, via either privileged reader. */
    private suspend fun verifyWritten(path: String, expected: ByteArray): Boolean {
        val direct = shellRunner.readFileDirect(path, forceBind = true)
        if (direct != null && direct.contentEquals(expected)) return true
        if (shellRunner.isRootAvailable()) {
            val root = readRootFile(path)
            if (root != null && root.contentEquals(expected)) return true
        }
        return false
    }

    /**
     * Restores the most recent backup.
     *
     * Privilege is checked before the backup lookup so a grant-less tap says what is missing
     * instead of claiming there are no backups.
     */
    suspend fun restoreLatestBackup(method: AccessMethod): ApplyResult = withContext(Dispatchers.IO) {
        if (method == AccessMethod.SAF) {
            if (safConfigDocument() == null) {
                return@withContext ApplyResult(false, appContext.getString(R.string.onestate_saf_folder_missing))
            }
        } else {
            probePrivilege()?.let { reason ->
                return@withContext ApplyResult(false, privilegeMessage(reason))
            }
        }

        val backups = backupStore.list(PACKAGE)
        val latest = backups.firstOrNull { it.originalName == CONFIG_FILE_NAME }
            ?: return@withContext ApplyResult(false, appContext.getString(R.string.onestate_no_backups))

        val bytes = backupStore.readBytes(latest, expectedPackage = PACKAGE)
            ?: return@withContext ApplyResult(false, appContext.getString(R.string.onestate_backup_unreadable))

        // Force-stop the game. A refusal is not "already stopped": `am force-stop` exits 0 for a
        // package that is not running, so a non-zero code means the shell refused the call and
        // the running game would overwrite the restored file on its next save.
        val stopResult = shellRunner.execSafeResult("am", "force-stop", PACKAGE)
        if (!stopResult.isSuccess && probePrivilege() != null) {
            return@withContext ApplyResult(false, appContext.getString(R.string.gt_stop_refused))
        }

        // Write restored bytes verbatim (no text round-trip can corrupt non-UTF-8 content)
        val writeResult = writeConfig(deviceConfigPath(), bytes, method)
        if (!writeResult.success) return@withContext writeResult
        currentConfig = null
        currentRawBytes = null

        // Undo the display pacing through the shared helper: the `game_overlay` row goes back to
        // what the device held before Apply (or is deleted when there was none), and the mode is
        // reset. `cmd game reset` alone left the overlay row behind on the reference POCO, which
        // kept the panel paced at 120 Hz for a file that no longer asked for it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val prior = pacingPriorOverlay
            if (prior != null) {
                gameInterventions.restore(PACKAGE, prior)
            } else {
                shellRunner.execSafe("device_config", "delete", "game_overlay", PACKAGE)
            }
            shellRunner.execSafe("cmd", "game", "reset", PACKAGE)
            pacingPriorOverlay = null
        }

        ApplyResult(true, appContext.getString(R.string.onestate_restored, latest.formattedTimestamp()))
    }

    /** The file's absolute path; resolved per call so no Android static is touched at construction. */
    private fun deviceConfigPath(): String =
        Environment.getExternalStorageDirectory().absolutePath + CONFIG_RELATIVE_PATH

    /** Message for a refused privileged action, reusing the permission screen's wording. */
    private fun privilegeMessage(reason: PrivilegeReason): String = when (reason) {
        PrivilegeReason.SHIZUKU_NOT_GRANTED -> appContext.getString(R.string.core_perm_shizuku_not_granted)
        PrivilegeReason.SHIZUKU_NOT_RUNNING -> appContext.getString(R.string.core_perm_shizuku_not_running)
        PrivilegeReason.NO_PRIVILEGE -> appContext.getString(R.string.onestate_privilege_required)
    }

    /** Data class for apply/restore results. */
    data class ApplyResult(val success: Boolean, val message: String)
}
