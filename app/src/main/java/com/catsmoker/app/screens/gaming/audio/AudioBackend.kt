package com.catsmoker.app.screens.gaming.audio

import android.content.pm.PackageInfo
import kotlinx.coroutines.flow.StateFlow

/**
 * Per-app audio control backend contract.
 *
 * Both `full` and `playstore` flavors ship the same privileged audio capabilities.
 * What differs per flavor is the four edition-level boundaries (spoofing, updater,
 * ad network, VPN/billing), not whether a reading or a tool needs privileges.
 *
 * The order of preference is fixed:
 * 1. Public Android API where one exists (none for per-app gain on AOSP 15)
 * 2. Shizuku where the API is hidden or requires WRITE_SECURE_SETTINGS
 * 3. Root only through a Shizuku server running as root (uid 0); libsu root alone cannot
 *    host the hidden-API UserService binder, so the capability state names Shizuku there
 * 4. Otherwise a capability state that says exactly which of these is missing
 *
 * A missing reading carries the reason it is missing, not a generic "Unsupported".
 * [AudioCapabilityState] distinguishes the exact reason so the UI can name the
 * next action (start Shizuku, grant root, enable usage access) or say the device
 * cannot do it, and never both.
 */
interface AudioBackend {

    /** Current capability state — null until the first probe completes. */
    val capability: StateFlow<AudioCapabilityState?>

    /**
     * Returns all currently active audio players with their package name, UID,
     * and player proxy interface identifier (piid).
     *
     * This is the authoritative source for the live mixer UI. An empty list means
     * no players are currently active, not that the backend is broken.
     */
    suspend fun getActivePlayers(): Result<List<AudioPlayerRef>>

    /**
     * Sets the volume gain for a specific player identified by [piid].
     *
     * @param piid Player Interface ID from [AudioPlayerRef.piid]
     * @param volume Gain factor, clamped to 0.0f..1.0f (1.0f = unity)
     * @return true when an active player with that [piid] was found and its privileged
     * PlayerProxy accepted the call. The platform exposes no getter for a player's current
     * gain, so this confirms acceptance against a live player, not a read-back value.
     */
    suspend fun setPlayerVolume(piid: Int, volume: Float): Boolean

    /**
     * Reads the active A2DP codec plus the headset's codec lists, or null when no A2DP device
     * is connected or the privileged side cannot read the binder. Null means "not readable",
     * never "guessed".
     */
    suspend fun getBluetoothCodecInfo(): BluetoothCodecInfo?

    /**
     * Asks the connected headset to prefer [codec]. The write is a preference, not a guarantee:
     * callers must re-read [getBluetoothCodecInfo] after a short settle window to confirm.
     */
    suspend fun setBluetoothCodecPreference(codec: String): Boolean

    /**
     * The connected headset's battery level in 0..100, or null when the device does not report
     * one. A single level is all most headsets expose; never split it into per-side values.
     */
    suspend fun getBluetoothBatteryLevel(): Int?

    /**
     * Pins playback of [uids] to [target] by registering a RENDER `AudioPolicy` mix.
     *
     * Only one policy is held at a time: a second call replaces the first, because two mixes
     * routing the same UID to different devices is not something the audio policy engine can
     * honour — the later registration would silently win on one row and not the other.
     *
     * The privileged side links a DeathRecipient to a binder owned by this process and drops the
     * policy when it dies. The UserService is a daemon that outlives the app, so without that link
     * a crash or force-stop would leave the game's audio pinned until the device rebooted.
     */
    suspend fun setAppAudioRoutes(uids: IntArray, target: AudioRouteTarget): Boolean

    /** Drops the policy registered by [setAppAudioRoutes], if any. Safe to call repeatedly. */
    suspend fun clearAppAudioRoutes(): Boolean

    /** Releases any held resources. Called when the backend is swapped or torn down. */
    fun release()
}

/**
 * Represents an active audio player discovered through the privileged UserService's
 * `IAudioService.getActivePlaybackConfigurations()` reflection.
 *
 * The `piid` (Player Interface ID) is the opaque handle used by `PlayerProxy.setVolume`.
 */
data class AudioPlayerRef(
    val packageName: String,
    val uid: Int,
    val piid: Int,
    val sessionId: Int,
    /** Human-readable track name if available, else package name. */
    val trackName: String?
)

/**
 * Capability state for per-app audio control.
 *
 * Follows the same pattern as [com.catsmoker.app.telemetry.model.MetricReadStatus]:
 * the state names the next action or says the device cannot do it, and never both.
 */
sealed interface AudioCapabilityState {
    /** The backend is ready and can enumerate/control players. */
    data class Available(val backendName: String) : AudioCapabilityState

    /** A probe is in progress. */
    object Probing : AudioCapabilityState

    /** Shizuku is not connected. User action: start Shizuku. */
    object ShizukuDisconnected : AudioCapabilityState

    /** Shizuku is connected but the helper is not authorized. User action: grant Shizuku permission. */
    object ShizukuUnauthorized : AudioCapabilityState

    /** Root (libsu) is not available. User action: grant root. */
    object PrivilegeDenied : AudioCapabilityState

    /** A required runtime permission is missing. User action: grant the named permission. */
    data class PermissionRequired(val permission: String) : AudioCapabilityState

    /** The Android version does not support the required APIs. */
    object AndroidVersionUnsupported : AudioCapabilityState

    /** The backend is fundamentally unsupported on this device (no Shizuku, no root, no API). */
    object Unsupported : AudioCapabilityState

    /** The parser or transport failed transiently. */
    object TemporarilyUnavailable : AudioCapabilityState

    /** A human-readable summary for the UI. */
    val summary: String
        get() = when (this) {
            is Available -> "Per-app audio control available via ${backendName}"
            is Probing -> "Checking audio backend…"
            is ShizukuDisconnected -> "Shizuku not connected — start Shizuku to enable per-app audio"
            is ShizukuUnauthorized -> "Shizuku connected but not authorized — grant permission in Shizuku app"
            is PrivilegeDenied -> "Root access required — grant root to enable per-app audio"
            is PermissionRequired -> "Permission required: ${permission}"
            is AndroidVersionUnsupported -> "Android 9+ required for per-app audio control"
            is Unsupported -> "No supported audio backend on this device"
            is TemporarilyUnavailable -> "Audio backend temporarily unavailable — retrying…"
        }

    /** Whether the backend can currently perform operations. */
    val isOperational: Boolean
        get() = this is Available
}