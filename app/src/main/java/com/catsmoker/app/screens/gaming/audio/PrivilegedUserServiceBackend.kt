package com.catsmoker.app.screens.gaming.audio

import android.content.Context
import android.os.Build
import com.catsmoker.app.IFileService
import com.catsmoker.app.platform.shell.ShellRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Privileged audio backend running through the Shizuku/Root UserService ([IFileService]).
 *
 * The service process runs as shell UID 2000 (or root when the Shizuku server is rooted),
 * where `MODIFY_AUDIO_ROUTING` and `DUMP` are granted. Inside that process the hidden-API
 * chain `IAudioService.getActivePlaybackConfigurations()` -> `AudioPlaybackConfiguration.getPlayerProxy()`
 * -> `PlayerProxy.setVolume(0..1)` is reachable; the app's own UID can neither call the
 * hidden API nor attach an effect to another app's session, so per-app gain is
 * privileged-only by design (no unprivileged fake slider).
 *
 * Without privilege this backend reports the exact missing piece via [AudioCapabilityState]
 * and renders nothing.
 */
internal class PrivilegedUserServiceBackend(
    @Suppress("unused") private val context: Context,
    private val shellRunner: ShellRunner
) : AudioBackend {

    /** Bounds a single UI-triggered Retry tap; the underlying addUserService has its own backoff. */
    private val bindRetryTimeoutMs = 3_000L

    private val _capability = MutableStateFlow<AudioCapabilityState?>(AudioCapabilityState.Probing)
    override val capability: StateFlow<AudioCapabilityState?> = _capability.asStateFlow()

    private var service: IFileService? = null

    /**
     * Re-binds the privileged helper. Called by [AudioBackendProvider] whenever privilege
     * state changes; also the first thing any operation does so a freshly started Shizuku
     * is picked up without a screen restart.
     */
    suspend fun bind(): Boolean {
        _capability.value = AudioCapabilityState.Probing
        // The hidden-API helper is a Shizuku UserService. It runs as shell UID 2000, or as
        // root UID 0 when the Shizuku server itself was started with root; libsu root alone
        // cannot host this binder, so there is no separate root branch to pretend otherwise.
        val verified = shellRunner.verifiedShizukuSession()?.takeIf { it.canExecute }
        if (verified == null) {
            // Name the channel the user can actually fix: a connected-but-ungranted Shizuku
            // needs the grant, while a stopped Shizuku needs starting (which also covers a
            // rooted device whose root shell is present but no Shizuku session is running).
            _capability.value = when {
                shellRunner.isShizukuRunning() -> AudioCapabilityState.ShizukuUnauthorized
                else -> AudioCapabilityState.ShizukuDisconnected
            }
            return false
        }
        val helper = shellRunner.privilegedHelper(verified)
        if (helper == null) {
            _capability.value = AudioCapabilityState.TemporarilyUnavailable
            return false
        }
        service = helper
        _capability.value = AudioCapabilityState.Available(
            backendName = "UserService (uid ${verified.uid})"
        )
        return true
    }

    /**
     * Single un-backoffed rebind attempt for the UI Retry CTA: clears the current
     * (possibly stale) binding and re-runs [bind] under a short timeout so a Retry tap
     * never hangs the caller. ShizukuAccess's own 10 s connect backoff still applies to
     * the underlying addUserService call; this wrapper only bounds the caller's wait.
     */
    suspend fun retry(): Boolean {
        service = null
        return withTimeoutOrNull(bindRetryTimeoutMs) { bind() } ?: false
    }

    /**
     * Runs a privileged call with binder-death recovery. Only a transport failure
     * ([android.os.RemoteException], including DeadObjectException when the daemon died) drops
     * the binding and retries once on a fresh bind; a parsed false refusal or malformed payload
     * is an answer, not daemon death, and must not disturb the live session.
     */
    private suspend fun <T> readWithService(
        block: suspend (IFileService) -> T,
        onUnavailable: () -> T
    ): T {
        var svc: IFileService? = service
        if (svc == null && bind()) svc = service
        if (svc == null) return onUnavailable()
        val bound = svc
        return try {
            withContext(Dispatchers.IO) { block(bound) }
        } catch (e: android.os.RemoteException) {
            shellRunner.markShizukuServiceUnreachable()
            service = null
            var retrySvc: IFileService? = null
            if (bind()) retrySvc = service
            if (retrySvc == null) onUnavailable() else try {
                withContext(Dispatchers.IO) { block(retrySvc) }
            } catch (retry: android.os.RemoteException) {
                retry.addSuppressed(e)
                shellRunner.markShizukuServiceUnreachable()
                service = null
                onUnavailable()
            }
        }
    }

    override suspend fun getActivePlayers(): Result<List<AudioPlayerRef>> = try {
        Result.success(
            readWithService(
                block = { svc -> parsePlayersJson(svc.getActiveAudioPlayers()) },
                onUnavailable = { throw IllegalStateException("UserService not bound") }
            )
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // Includes malformed wire JSON: reported as a failed read, never as "no players".
        Result.failure(e)
    }

    override suspend fun setPlayerVolume(piid: Int, volume: Float): Boolean = try {
        // A refused volume (stale piid, player gone) returns false; it is not daemon death.
        readWithService(
            block = { svc -> svc.setPlayerVolume(piid, volume.coerceIn(0f, 1f)) },
            onUnavailable = { false }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    override suspend fun getBluetoothCodecInfo(): BluetoothCodecInfo? = try {
        readWithService(
            block = { svc -> parseBluetoothCodecJson(svc.getBluetoothCodecStatus()) },
            onUnavailable = { null }
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    override suspend fun setBluetoothCodecPreference(codec: String): Boolean = try {
        // readWithService, not withService: a false here means the binder declined the codec
        // (not in the device's list, no device connected), not that the daemon died — it must
        // not trigger the unbind-and-rebind path.
        readWithService(
            block = { svc -> codec.isNotBlank() && svc.setBluetoothCodecPreference(codec) },
            onUnavailable = { false }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    override suspend fun getBluetoothBatteryLevel(): Int? = try {
        readWithService(
            block = { svc -> sanitizeBatteryLevel(svc.getBluetoothBatteryLevel()) },
            onUnavailable = { null }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Owned by this process for its whole lifetime. The UserService daemon is not: it outlives the
     * app, so this token is the only thing that tells it the app is gone. It must never be
     * replaced per call — that would unlink the previous recipient and leave an orphan policy.
     */
    private val routeOwnerToken = android.os.Binder()

    override suspend fun setAppAudioRoutes(uids: IntArray, target: AudioRouteTarget): Boolean {
        if (uids.isEmpty()) return false
        return try {
            readWithService(
                block = { svc ->
                    svc.setAppAudioRoutes(uids, target.wireType, target.deviceAddress, routeOwnerToken)
                },
                // A refused policy means the device list changed or the mix limits were hit; that is
                // an answer, not a dead daemon, so it must not trigger the unbind-and-rebind path.
                onUnavailable = { false }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun clearAppAudioRoutes(): Boolean = try {
        readWithService(
            block = { svc -> svc.clearAppAudioRoutes() },
            onUnavailable = { false }
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    override fun release() {
        service = null
        _capability.value = null
    }

    companion object {
        /** AudioPlaybackConfiguration / PlayerProxy were added as SystemApi in P. */
        const val MIN_API = Build.VERSION_CODES.P // 28

        // Android package names: dot-separated segments of [a-z][a-z0-9_]*; rejecting
        // anything else keeps shell metacharacters out of the AppOps command.
        private val PACKAGE_NAME = Regex("""^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$""")

        fun isValidPackageName(name: String): Boolean = name.length <= 255 && PACKAGE_NAME.matches(name)

        /**
         * Parses the JSON wire format of [IFileService.getActiveAudioPlayers] into player refs.
         *
         * Pure and companion-level so the wire-format contract is unit-testable without a
         * privileged session; the service side owns producing this shape (see FileService).
         */
        internal fun parsePlayersJson(json: String): List<AudioPlayerRef> {
            val players = mutableListOf<AudioPlayerRef>()
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                players.add(
                    AudioPlayerRef(
                        packageName = obj.getString("packageName"),
                        uid = obj.getInt("uid"),
                        piid = obj.getInt("piid"),
                        sessionId = obj.getInt("sessionId"),
                        trackName = obj.optString("trackName").takeIf { it.isNotBlank() }
                    )
                )
            }
            return players
        }
    }
}
