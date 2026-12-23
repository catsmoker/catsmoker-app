package com.catsmoker.app.screens.editgamefiles.games.onestate

import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.lifecycle.ViewModel
import com.catsmoker.app.R
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.platform.shell.ShizukuAccessState
import com.catsmoker.app.screens.editgamefiles.storage.ConfigBackupStore
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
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
 * Strategy for applying a target FPS N (see [OneStateConfigEditor.apply]):
 * 1. N <= 30 → `targetFrameRate = [30, 60]` with all presets `targetFps = 0` (stock)
 * 2. N > 30  → `targetFrameRate = [30, N]` with all presets `targetFps = 1`, so the row reads
 *    `30 | N` with `N` selected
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
 * GameManager 60 Hz clamp (Android 12+/API 31+):
 * - After writing JSON, run: cmd game set --fps <fps> com.Chillgaming.oneState — this is the
 *   only step that lifts the 60 Hz display override.
 * - On restore: cmd game reset com.Chillgaming.oneState
 * - Treat cmd game failure as non-fatal warning (ROM/device may not support it)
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
) : ViewModel() {

    companion object {
        const val PACKAGE = "com.Chillgaming.oneState"
        private const val CONFIG_RELATIVE_PATH = "/Android/data/$PACKAGE/files/configs/graphics-config-cache.json"
        private const val CONFIG_FILE_NAME = "graphics-config-cache.json"
        private const val LAUNCH_ACTIVITY = "com.Chillgaming.oneState/com.chillbase.games.ChillbaseActivity"

        val FPS_OPTIONS = listOf(
            FpsOption("30", 30),
            FpsOption("60", 60),
            FpsOption("90", 90),
            FpsOption("120", 120),
            FpsOption("144", 144),
            FpsOption("Custom", -1), // -1 signals custom input
        )

        data class FpsOption(val label: String, val value: Int)
    }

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

    /** Reads the config from this device's shared storage. */
    suspend fun readConfig(): ConfigReadResult = readConfigAt(deviceConfigPath())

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
     * Applies the target FPS cap to the config.
     *
     * The engine cap is one half of the change: the other half is the `cmd game set --fps` call at
     * the end, and that is what actually lifts Android's 60 Hz display override. Neither is a
     * guaranteed frame rate — see the class notes for the measured numbers.
     *
     * @param targetFps Target FPS (e.g., 30, 60, 90, 120, 144). Must be > 0.
     * @return Result with success status and message.
     */
    suspend fun applyConfig(targetFps: Int): ApplyResult = withContext(Dispatchers.IO) {
        if (targetFps <= 0) return@withContext ApplyResult(false, appContext.getString(R.string.onestate_invalid_fps))

        // A write needs the same channel a read does. Checked here as well as in readConfig so a
        // stale in-memory document cannot carry a write attempt past a grant that has since gone.
        probePrivilege()?.let { reason ->
            return@withContext ApplyResult(false, privilegeMessage(reason))
        }

        // Ensure we have current config
        if (currentConfig == null) {
            when (val read = readConfig()) {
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
        val stopResult = shellRunner.execSafeResult("am", "force-stop", PACKAGE)
        if (!stopResult.isSuccess) {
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
            OneStateConfigEditor.apply(copy, targetFps)
        } catch (e: IllegalArgumentException) {
            return@withContext ApplyResult(false, e.message ?: appContext.getString(R.string.onestate_config_not_found))
        } catch (_: Exception) {
            return@withContext ApplyResult(false, appContext.getString(R.string.onestate_read_failed, "invalid JSON"))
        }

        // Write and verify modified config through a read-back
        val modifiedBytes = modified.toString().toByteArray(StandardCharsets.UTF_8)
        val writeResult = writeConfig(path, modifiedBytes)
        if (!writeResult.success) return@withContext writeResult
        currentConfig = modified
        currentRawBytes = modifiedBytes

        // Lift GameManager 60 Hz clamp via cmd game (Android 12+/API 31+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cmdResult = shellRunner.execSafeResult("cmd", "game", "set", "--fps", targetFps.toString(), PACKAGE)
            if (!cmdResult.isSuccess) {
                // Non-fatal: some ROMs/devices don't support cmd game fps override
                return@withContext ApplyResult(true, appContext.getString(R.string.onestate_applied_warning_game_manager, targetFps))
            }
        }

        ApplyResult(true, appContext.getString(R.string.onestate_applied, targetFps))
    }

    /** Writes [bytes] to [path] through the privileged channel and verifies by reading back. */
    private suspend fun writeConfig(path: String, bytes: ByteArray): ApplyResult = withContext(Dispatchers.IO) {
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

        // Root fallback (writeFileDirect returns false if Shizuku channel refused)
        if (shellRunner.isRootAvailable()) {
            val tempFile = File.createTempFile("onestate_write_", ".tmp", appContext.cacheDir)
            try {
                tempFile.writeBytes(bytes)
                val mkdir = shellRunner.execSafeResult("mkdir", "-p", parentDir)
                if (!mkdir.isSuccess) return@withContext ApplyResult(false, appContext.getString(R.string.onestate_mkdir_failed, mkdir.exitCode))
                val cp = shellRunner.execSafeResult("cp", "-f", tempFile.absolutePath, path)
                if (!cp.isSuccess) return@withContext ApplyResult(false, appContext.getString(R.string.onestate_cp_failed, cp.exitCode))
                // Preserve ownership from parent directory
                val owner = shellRunner.execSafe("stat", "-c", "%u:%g", parentDir).trim()
                if (owner.matches(Regex("^\\d+:\\d+$"))) {
                    shellRunner.execSafe("chown", owner, path)
                }
                return@withContext if (verifyWritten(path, bytes)) {
                    ApplyResult(true, "")
                } else {
                    ApplyResult(false, appContext.getString(R.string.onestate_write_unverified))
                }
            } finally {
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
    suspend fun restoreLatestBackup(): ApplyResult = withContext(Dispatchers.IO) {
        probePrivilege()?.let { reason ->
            return@withContext ApplyResult(false, privilegeMessage(reason))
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
        if (!stopResult.isSuccess) {
            return@withContext ApplyResult(false, appContext.getString(R.string.gt_stop_refused))
        }

        // Write restored bytes verbatim (no text round-trip can corrupt non-UTF-8 content)
        val writeResult = writeConfig(deviceConfigPath(), bytes)
        if (!writeResult.success) return@withContext writeResult
        currentConfig = null
        currentRawBytes = null

        // Reset GameManager override
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            shellRunner.execSafe("cmd", "game", "reset", PACKAGE)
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
