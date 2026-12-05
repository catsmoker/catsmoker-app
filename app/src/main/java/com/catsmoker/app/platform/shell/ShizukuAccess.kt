package com.catsmoker.app.platform.shell

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.catsmoker.app.BuildConfig
import com.catsmoker.app.IFileService
import com.catsmoker.app.platform.permissions.AccessStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IShizukuService
import moe.shizuku.server.IShizukuServiceConnection
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants.*
import com.catsmoker.app.format.ignoreFailure

data class ShizukuAccessState(
    val status: AccessStatus = AccessStatus.VERIFYING,
    val helper: AccessStatus = AccessStatus.DISCONNECTED,
    val binderConnected: Boolean = false,
    val uid: Int? = null
) {
    val canExecute: Boolean get() = status.isGranted && (uid == 0 || uid == 2000)
}

/** The grant, server UID, and UserService proxy must all belong to the same Binder session. */
internal class ShizukuAccess(private val context: Context, private val scope: CoroutineScope) {
    class Session(val server: IShizukuService, val uid: Int) {
        val binder: IBinder get() = server.asBinder()
        val canExecute: Boolean get() = uid == 0 || uid == 2000
    }

    private class PermissionRequest(val binder: IBinder, val code: Int) {
        val result = CompletableDeferred<Boolean>()
    }

    private val lock = Any()
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(ShizukuAccessState())
    val state = _state.asStateFlow()
    private var session: Session? = null
    private var lastBinder: IBinder? = null
    private var receivedBinder = false
    private var request: PermissionRequest? = null
    private var nextRequestCode = 0
    private var binding: HelperBinding? = null
    private var bindBlockedUntil = 0L

    init {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { refresh() }
        Shizuku.addRequestPermissionResultListener { code, _ ->
            scope.launch {
                synchronized(lock) {
                    val finished = request?.takeIf { it.code == code }
                    if (finished != null) request = null
                    val verified = verifyLocked()
                    finished?.result?.complete(verified?.binder === finished.binder)
                }
            }
        }
        scope.launch {
            for (signal in refreshRequests) verify()
        }
        refresh()
    }

    fun refresh() {
        refreshRequests.trySend(Unit)
    }

    fun verify(): Session? = synchronized(lock) { verifyLocked() }

    private fun verifyLocked(): Session? {
        val binder = Shizuku.getBinder()?.takeIf { it.isBinderAlive }
        if (binder !== lastBinder) {
            dropBindingLocked()
            bindBlockedUntil = 0L
            session = null
            request?.result?.complete(false)
            request = null
            lastBinder = binder
        }
        if (binder == null) {
            val installed = receivedBinder || runCatching {
                context.packageManager.getApplicationInfo(SHIZUKU_MANAGER, 0)
            }.isSuccess
            _state.value = ShizukuAccessState(if (installed) AccessStatus.DISCONNECTED else AccessStatus.UNAVAILABLE)
            return null
        }
        receivedBinder = true

        val server = IShizukuService.Stub.asInterface(binder)
        val verified = try {
            // Shizuku.checkSelfPermission caches a positive grant for the lifetime of the SDK.
            // Ask this exact Binder instead, including before calls to the already-bound helper.
            if (server.checkSelfPermission()) {
                AccessStatus.GRANTED to (session?.uid ?: server.uid)
            } else {
                AccessStatus.DENIED to null
            }
        } catch (_: Exception) {
            when {
                !binder.isBinderAlive -> AccessStatus.DISCONNECTED
                Shizuku.isPreV11() -> AccessStatus.UNSUPPORTED
                else -> AccessStatus.UNAVAILABLE
            } to null
        }
        if (Shizuku.getBinder() !== binder) {
            refresh()
            return null
        }

        val (status, uid) = verified
        val current = uid?.let { session ?: Session(server, it) }
        session = current
        if (current == null) {
            dropBindingLocked()
            bindBlockedUntil = 0L
        } else {
            request?.result?.complete(true)
            request = null
        }
        _state.value = ShizukuAccessState(
            status = if (request != null && status == AccessStatus.DENIED) AccessStatus.VERIFYING else status,
            helper = when {
                current != null && !current.canExecute -> AccessStatus.UNSUPPORTED
                binding?.proxy != null -> AccessStatus.GRANTED
                binding != null -> AccessStatus.VERIFYING
                else -> AccessStatus.DISCONNECTED
            },
            binderConnected = binder.isBinderAlive,
            uid = uid
        )
        return current
    }

    suspend fun requestPermission(): Boolean {
        val pending = synchronized(lock) {
            if (verifyLocked() != null) return true
            request?.let { return@synchronized it }
            if (_state.value.status != AccessStatus.DENIED) return false
            val binder = lastBinder ?: return false
            val newRequest = PermissionRequest(binder, ++nextRequestCode)
            request = newRequest
            _state.value = _state.value.copy(status = AccessStatus.VERIFYING)
            try {
                IShizukuService.Stub.asInterface(binder).requestPermission(newRequest.code)
            } catch (e: Exception) {
                Log.w(TAG, "Could not request Shizuku permission", e)
                request = null
                newRequest.result.complete(verifyLocked() != null)
            }
            newRequest
        }
        return pending.result.await()
    }

    suspend fun helper(expected: Session, forceBind: Boolean = false): IFileService? {
        val current = synchronized(lock) {
            if (session !== expected || Shizuku.getBinder() !== expected.binder) return null
            binding?.let { existing ->
                val proxy = existing.proxy
                if (proxy == null || proxy.asBinder().isBinderAlive) return@synchronized existing
                dropBindingLocked()
            }
            if (!forceBind && SystemClock.elapsedRealtime() < bindBlockedUntil) return null
            HelperBinding(expected).also {
                binding = it
                _state.value = _state.value.copy(helper = AccessStatus.VERIFYING)
                scope.launch { connectHelper(it) }
            }
        }
        val proxy = current.result.await() ?: return null
        return proxy.takeIf { verify() === expected && it.asBinder().isBinderAlive }
    }

    fun invalidateHelper(proxy: IFileService? = null) = synchronized(lock) {
        if (proxy == null || binding?.proxy === proxy) {
            dropBindingLocked()
            bindBlockedUntil = 0L
            _state.value = _state.value.copy(helper = AccessStatus.DISCONNECTED)
        }
    }

    private suspend fun connectHelper(connection: HelperBinding) {
        try {
            // Authorization can change between scheduling the bind and entering this coroutine.
            if (verify() !== connection.session) return
            connection.session.server.addUserService(connection, helperArgs().apply {
                putBoolean(USER_SERVICE_ARG_DAEMON, true)
                putBoolean(USER_SERVICE_ARG_DEBUGGABLE, BuildConfig.DEBUG)
                putInt(USER_SERVICE_ARG_VERSION_CODE, BuildConfig.VERSION_CODE)
                putString(USER_SERVICE_ARG_PROCESS_NAME, "service")
            })
            withTimeoutOrNull(BIND_TIMEOUT_MS) { connection.result.await() }
        } catch (e: Exception) {
            Log.w(TAG, "Could not bind Shizuku file service", e)
        } finally {
            synchronized(lock) {
                if (binding === connection && connection.proxy == null) {
                    dropBindingLocked()
                    bindBlockedUntil = SystemClock.elapsedRealtime() + BIND_RETRY_INTERVAL_MS
                    _state.value = _state.value.copy(helper = AccessStatus.DISCONNECTED)
                }
            }
        }
    }

    private inner class HelperBinding(val session: Session) : IShizukuServiceConnection.Stub() {
        val result = CompletableDeferred<IFileService?>()
        var proxy: IFileService? = null
        val death = IBinder.DeathRecipient { died() }

        override fun connected(service: IBinder?) {
            scope.launch {
                synchronized(lock) {
                    if (binding !== this@HelperBinding || verifyLocked() !== session) return@launch
                    if (service == null || !service.isBinderAlive ||
                        runCatching { service.linkToDeath(death, 0) }.isFailure
                    ) {
                        result.complete(null)
                        return@launch
                    }
                    proxy = IFileService.Stub.asInterface(service)
                    _state.value = _state.value.copy(helper = AccessStatus.GRANTED)
                    result.complete(proxy)
                }
            }
        }

        override fun died() {
            scope.launch {
                synchronized(lock) {
                    if (binding === this@HelperBinding) invalidateHelper()
                }
            }
        }
    }

    private fun dropBindingLocked() {
        val old = binding ?: return
        binding = null
        old.result.complete(null)
        old.proxy?.asBinder()?.let { ignoreFailure { it.unlinkToDeath(old.death, 0) } }
        // Only newer servers support removing one callback without shutting down the daemon.
        scope.launch {
            ignoreFailure {
                if (Shizuku.getBinder() === old.session.binder) {
                    val serverSupportsRemove = runCatching {
                        val version = Shizuku.getVersion()
                        if (version >= 14) true
                        else if (version == 13) {
                            // getServerPatchVersion is @RestrictTo(library) — call via reflection
                            val method = Shizuku::class.java.getDeclaredMethod("getServerPatchVersion")
                            method.isAccessible = true
                            (method.invoke(null) as Int) >= 4
                        } else false
                    }.getOrElse { false }
                    if (serverSupportsRemove) {
                        old.session.server.removeUserService(old, helperArgs().apply {
                            putBoolean(USER_SERVICE_ARG_REMOVE, false)
                        })
                    }
                }
            }
        }
    }

    private fun helperArgs() = Bundle().apply {
        putParcelable(USER_SERVICE_ARG_COMPONENT, ComponentName(context.packageName, FILE_SERVICE_CLASS))
        putString(USER_SERVICE_ARG_TAG, "catsmoker_file_service")
    }

    private companion object {
        const val TAG = "ShizukuAccess"
        const val FILE_SERVICE_CLASS = "com.catsmoker.app.features.editgamefiles.service.FileService"
        const val SHIZUKU_MANAGER = "moe.shizuku.privileged.api"
        const val BIND_TIMEOUT_MS = 3_000L
        const val BIND_RETRY_INTERVAL_MS = 10_000L
    }
}
