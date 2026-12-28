package com.catsmoker.app.screens.gaming.audio

import android.content.Context
import android.content.pm.PackageManager
import com.catsmoker.app.screens.gaming.GameSettingsStore
import com.catsmoker.app.screens.gaming.mode.commitRecoveryRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class AppVolumeStatus {
    READ, VERIFIED, CHANGED, UNKNOWN, UNSUPPORTED, UNAVAILABLE, DENIED, INVALID_TARGET, FAILED
}

internal data class AppVolumeReply(
    val status: AppVolumeStatus,
    val volume: Int? = null,
    val backendUid: Int? = null
)

internal data class AppVolumeState(
    val reply: AppVolumeReply,
    val appUid: Int? = null,
    val saved: Int? = null,
    val canRestore: Boolean = false
)

@Singleton
class AppVolumeController @Inject internal constructor(
    @ApplicationContext private val context: Context,
    private val backendProvider: AudioBackendProvider,
    private val settings: GameSettingsStore
) {
    private companion object {
        const val TAG = "AppVolumeController"
    }

    private val recovery = context.getSharedPreferences("app_volume_recovery", Context.MODE_PRIVATE)
    private val changes = Mutex()

    /** Local gain cache by piid — PlayerProxy.setVolume is write-only, no getter. */
    private val gainCache = mutableMapOf<Int, Float>()

    /**
     * Whether per-app volume is operational, derived from the backend's capability state.
     * Null until the backend reports a state; false once the backend proves it lacks the
     * methods or the Android version cannot support it.
     */
    private val capabilityScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal val supportsAppVolume: StateFlow<Boolean?> = backendProvider.capability
        .map { cap -> supportsAppVolumeFor(cap) }
        .stateIn(
            scope = capabilityScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    internal suspend fun read(pkg: String): AppVolumeState = access(pkg) { target, _ ->
        runBackend(target.uid)
    }

    internal suspend fun save(pkg: String, percent: Int?): AppVolumeState = access(pkg) { target, _ ->
        val reply = runBackend(target.uid)
        if (reply.status == AppVolumeStatus.READ || reply.status == AppVolumeStatus.UNKNOWN) {
            settings.update(pkg) { it.copy(appVolumePercent = percent) }
        }
        reply
    }

    internal suspend fun apply(pkg: String, percent: Int, session: Boolean = false): AppVolumeState = access(pkg) { target, record ->
        if (record != null && record.session != session) return@access AppVolumeReply(AppVolumeStatus.CHANGED)
        val reply = runBackend(target.uid)
        if (reply.status != AppVolumeStatus.READ && reply.status != AppVolumeStatus.UNKNOWN) {
            return@access reply
        }
        // UNKNOWN means this player has no gain applied by CatSmoker yet; the old value is
        // unknowable, so the recovery record records the requested value as its baseline.
        val current = reply.volume
        if (record != null && current != null && !record.owns(current)) {
            return@access reply.copy(status = AppVolumeStatus.CHANGED)
        }
        if (current != null && current == percent) {
            return@access reply.copy(status = AppVolumeStatus.VERIFIED)
        }
        val pending = Record(
            target,
            original = record?.original ?: current ?: percent,
            requested = percent,
            previous = current ?: percent,
            session = session
        )
        withContext(NonCancellable) {
            if (!recovery.commitRecoveryRecord { putString(pkg, pending.encode()) }) {
                return@withContext reply.copy(status = AppVolumeStatus.FAILED)
            }
            val outcome = runBackend(target.uid, current, percent)
            if (outcome.status == AppVolumeStatus.VERIFIED) {
                recovery.commitRecoveryRecord { putString(pkg, pending.copy(previous = percent).encode()) }
            } else if (outcome.status == AppVolumeStatus.DENIED || outcome.status == AppVolumeStatus.CHANGED ||
                outcome.status == AppVolumeStatus.UNSUPPORTED
            ) {
                recovery.commitRecoveryRecord { putString(pkg, record?.encode()) }
            }
            outcome
        }
    }

    internal suspend fun restore(pkg: String): AppVolumeState = access(pkg) { target, record ->
        restoreRecord(pkg, target, record)
    }

    internal suspend fun restoreSession(pkg: String): Boolean = withContext(Dispatchers.IO) {
        changes.withLock {
            val record = load(pkg)?.takeIf { it.session } ?: return@withLock true
            val target = resolve(pkg) ?: return@withLock false
            if (record.target != target) return@withLock recovery.commitRecoveryRecord { remove(pkg) }
            restoreRecord(pkg, target, record).status in setOf(AppVolumeStatus.VERIFIED, AppVolumeStatus.CHANGED)
        }
    }

    private suspend fun restoreRecord(pkg: String, target: Target, record: Record?): AppVolumeReply {
        val reply = runBackend(target.uid)
        if (reply.status != AppVolumeStatus.READ) return reply
        val current = reply.volume ?: return reply
        if (record == null) return reply
        return withContext(NonCancellable) {
            val outcome = when {
                current == record.original -> reply.copy(status = AppVolumeStatus.VERIFIED)
                !record.owns(current) -> reply.copy(status = AppVolumeStatus.CHANGED)
                else -> runBackend(target.uid, current, record.original)
            }
            if (outcome.status == AppVolumeStatus.VERIFIED || outcome.status == AppVolumeStatus.CHANGED) {
                if (!recovery.commitRecoveryRecord { remove(pkg) }) {
                    return@withContext outcome.copy(status = AppVolumeStatus.FAILED)
                }
            }
            outcome
        }
    }

    /**
     * Runs the backend for a UID-wide per-app volume operation, mapping the
     * [AudioBackend] capability state to [AppVolumeStatus] so the UI keeps its
     * existing vocabulary.
     *
     * @param uid UID of the target app
     * @param expected If non-null, the backend will only write when the cached gain for the
     *                 target piid equals [expected] (percent 0..100). This prevents stale
     *                 writes when the player was re-bound or the slider moved concurrently.
     * @param requested Target gain percent 0..100. Null = read-only.
     */
    private suspend fun runBackend(uid: Int, expected: Int? = null, requested: Int? = null): AppVolumeReply {
        val backend = backendProvider.backend.value
            ?: return AppVolumeReply(AppVolumeStatus.UNAVAILABLE)
        val cap = backend.capability.value
        if (cap != null && !cap.isOperational) {
            return AppVolumeReply(appVolumeStatusFor(cap))
        }
        val playerResult = try {
            backend.getActivePlayers()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Reading active players failed", e)
            return AppVolumeReply(AppVolumeStatus.FAILED)
        }
        val playerError = playerResult.exceptionOrNull()
        if (playerError is CancellationException) throw playerError
        if (playerError != null) {
            android.util.Log.w(TAG, "Reading active players failed", playerError)
            return AppVolumeReply(AppVolumeStatus.FAILED)
        }
        val players = playerResult.getOrNull()
            ?: return AppVolumeReply(AppVolumeStatus.FAILED)
        // Per-app volume by UID: find players owned by this UID
        val owned = players.filter { it.uid == uid }
        if (owned.isEmpty()) {
            return AppVolumeReply(AppVolumeStatus.READ, 100)
        }
        // Volume is per-player in the unified model; report the first player's cached gain.
        val target = owned.first()
        val piid = target.piid
        val cachedGain = gainCache[piid]
        if (cachedGain == null) {
            // setVolume is write-only: without a value CatSmoker itself applied there is no
            // honest reading to show. A write can still be attempted directly.
            if (requested == null) return AppVolumeReply(AppVolumeStatus.UNKNOWN)
            val gain = (requested / 100f).coerceIn(0f, 1f)
            val applied = backend.setPlayerVolume(piid, gain)
            if (!applied) return AppVolumeReply(AppVolumeStatus.FAILED)
            gainCache[piid] = gain
            return AppVolumeReply(AppVolumeStatus.VERIFIED, requested)
        }
        val currentPercent = (cachedGain * 100).toInt().coerceIn(0, 100)

        // If an expected value is provided, verify the cache matches before writing.
        if (expected != null && expected != currentPercent) {
            return AppVolumeReply(AppVolumeStatus.CHANGED, currentPercent)
        }

        if (requested != null && requested != currentPercent) {
            val gain = (requested / 100f).coerceIn(0f, 1f)
            val applied = backend.setPlayerVolume(piid, gain)
            if (!applied) return AppVolumeReply(AppVolumeStatus.FAILED, currentPercent)
            gainCache[piid] = gain
            return AppVolumeReply(AppVolumeStatus.VERIFIED, requested)
        }
        return AppVolumeReply(AppVolumeStatus.READ, currentPercent)
    }

    private suspend fun access(
        pkg: String,
        operation: suspend (Target, Record?) -> AppVolumeReply
    ): AppVolumeState = withContext(Dispatchers.IO) {
        changes.withLock {
            val target = resolve(pkg)
                ?: return@withLock AppVolumeState(AppVolumeReply(AppVolumeStatus.INVALID_TARGET))
            val reply = operation(target, load(pkg)?.takeIf { it.target == target })
            AppVolumeState(reply, target.uid, settings.read(pkg).appVolumePercent, load(pkg)?.target == target)
        }
    }

    private fun resolve(pkg: String): Target? {
        return try {
            val info = context.packageManager.getPackageInfo(pkg, 0)
            val uid = info.applicationInfo?.uid ?: return null
            // A UID-wide change must not affect peers hidden by package visibility.
            if (info.sharedUserId != null || !context.packageManager.getPackagesForUid(uid).orEmpty()
                    .contentEquals(arrayOf(pkg))
            ) null else Target(uid, info.firstInstallTime)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun load(pkg: String): Record? = runCatching {
        val fields = recovery.getString(pkg, null)?.split(':') ?: return null
        require(fields.size == 6)
        Record(
            Target(fields[0].toInt(), fields[1].toLong()),
            fields[2].toInt(), fields[3].toInt(), fields[4].toInt(), fields[5].toBooleanStrict()
        )
    }.getOrNull()

    internal data class Target(val uid: Int, val installedAt: Long)

    internal data class Record(
        val target: Target, val original: Int, val requested: Int, val previous: Int, val session: Boolean
    ) {
        fun owns(percent: Int) = percent == requested || percent == previous
        fun encode() = "${target.uid}:${target.installedAt}:$original:$requested:$previous:$session"
    }
}

/**
 * Maps a non-operational [AudioCapabilityState] to the status the per-app volume UI shows.
 *
 * Pure and internal so the mapping is unit-testable without a backend; a disconnected Shizuku
 * is UNAVAILABLE (start Shizuku and the write can succeed), a refused grant is DENIED (the
 * action is the grant itself), and a device that cannot run the APIs at all is UNSUPPORTED.
 */
internal fun appVolumeStatusFor(cap: AudioCapabilityState): AppVolumeStatus = when (cap) {
    is AudioCapabilityState.ShizukuDisconnected -> AppVolumeStatus.UNAVAILABLE
    is AudioCapabilityState.ShizukuUnauthorized -> AppVolumeStatus.DENIED
    is AudioCapabilityState.PrivilegeDenied -> AppVolumeStatus.DENIED
    is AudioCapabilityState.PermissionRequired -> AppVolumeStatus.DENIED
    is AudioCapabilityState.AndroidVersionUnsupported -> AppVolumeStatus.UNSUPPORTED
    is AudioCapabilityState.Unsupported -> AppVolumeStatus.UNSUPPORTED
    else -> AppVolumeStatus.FAILED
}

/**
 * Whether per-app volume is operational, derived from the backend's capability state.
 * Null until the backend reports a state; false once the backend proves it lacks the
 * methods or the Android version cannot support it. Refused-but-open states (disconnected
 * Shizuku, unauthorized) leave the verdict open so a later grant can still succeed.
 */
internal fun supportsAppVolumeFor(cap: AudioCapabilityState?): Boolean? = when (cap) {
    null -> null
    is AudioCapabilityState.Available -> true
    is AudioCapabilityState.AndroidVersionUnsupported -> false
    is AudioCapabilityState.Unsupported -> false
    else -> null
}