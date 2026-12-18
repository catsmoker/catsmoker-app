package com.catsmoker.app.screens.gaming.audio

import android.content.Context
import android.os.Build
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.audio.PrivilegedUserServiceBackend
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Provides the per-app audio backend. Privileged-only by design.
 *
 * There is exactly one real backend ([PrivilegedUserServiceBackend]): per-app gain needs
 * the hidden PlayerProxy chain, which only the Shizuku/Root UserService process may call.
 * No unprivileged "standard" backend exists — an app-UID effect cannot attach to another
 * app's session, so anything it rendered would be a fake slider.
 *
 * The provider re-binds whenever privilege state changes and the capability flow always
 * names the missing piece (start Shizuku, grant root, …) instead of hiding the mixer.
 */
@Singleton
class AudioBackendProvider @Inject constructor(
    @Suppress("unused") @ApplicationContext private val context: Context,
    private val shellRunner: ShellRunner
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bindMutex = Mutex()

    private val _backend = MutableStateFlow<AudioBackend?>(null)
    val backend: StateFlow<AudioBackend?> = _backend.asStateFlow()

    /** Re-binds the privileged helper whenever a privilege channel appears or disappears. */
    private val _capability = MutableStateFlow<AudioCapabilityState?>(AudioCapabilityState.Probing)
    val capability: StateFlow<AudioCapabilityState?> = _capability.asStateFlow()

    init {
        // combine emits immediately from both StateFlows, so one collector is enough; a
        // second one-off launch here would race the first bind on startup.
        scope.launch {
            combine(
                shellRunner.rootAccessStatus,
                shellRunner.shizukuAccessState
            ) { root, shizuku -> root.isGranted to shizuku.canExecute }
                .distinctUntilChanged()
                .collect { selectBackend() }
        }
    }

    /**
     * One un-backoffed rebind attempt for the mixer's Retry CTA. Safe to call from the UI
     * whenever the capability reads [AudioCapabilityState.TemporarilyUnavailable]: the
     * underlying Shizuku connect still honours its own backoff, so hammering Retry cannot
     * wedge the binder, and a success flips the capability to Available mid-call.
     */
    suspend fun retry(): Boolean = bindMutex.withLock {
        val backend = _backend.value as? PrivilegedUserServiceBackend
            ?: PrivilegedUserServiceBackend(context, shellRunner)
        val bound = backend.retry()
        val capability = backend.capability.value
        if (bound) {
            _backend.value = backend
        } else {
            backend.release()
            if (_backend.value === backend) _backend.value = null
        }
        _capability.value = capability
        bound
    }

    private suspend fun selectBackend() = bindMutex.withLock {
        val existing = _backend.value as? PrivilegedUserServiceBackend
        if (Build.VERSION.SDK_INT < PrivilegedUserServiceBackend.MIN_API) {
            existing?.release()
            _backend.value = null
            _capability.value = AudioCapabilityState.AndroidVersionUnsupported
            return@withLock
        }
        val backend = existing ?: PrivilegedUserServiceBackend(context, shellRunner)
        val bound = backend.bind()
        val capability = backend.capability.value
        if (bound) {
            _backend.value = backend
        } else {
            backend.release()
            _backend.value = null
        }
        _capability.value = capability
    }
}
