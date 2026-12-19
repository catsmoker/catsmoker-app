package com.catsmoker.app.platform.shell

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.catsmoker.app.platform.permissions.AccessStatus
import com.topjohnwu.superuser.Shell
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.catsmoker.app.format.ignoreFailure

/** Owns the exact libsu shell whose UID was verified. libsu's default cached shell is unrelated. */
internal class RootAccess(context: Context, private val scope: CoroutineScope) {
    private val consent =
        context.applicationContext.getSharedPreferences("privilege_consent", Context.MODE_PRIVATE)
    private val lock = Any()

    /** Guards the shell's pipe: executors hold the read side, [close] holds the write side. */
    private val shellIo = java.util.concurrent.locks.ReentrantReadWriteLock()
    private var shell: Shell? = null
    private var probe: Deferred<Unit>? = null
    private var probeHasConsent = false
    private var revision = 0
    private val _status = MutableStateFlow(AccessStatus.VERIFYING)
    val status = _status.asStateFlow()

    /**
     * A root manager can revoke future `su` calls while an existing UID-0 process stays alive.
     * Replace that process on foreground return. Background consumers only inspect the live
     * session; they never open a new `su` dialog on a timer.
     */
    fun refresh(request: Boolean = false): Deferred<Unit> = synchronized(lock) {
        if (request) consent.edit { putBoolean("root_requested", true) }
        // A verified shell that is still alive already answers this call. Rebuilding it would
        // tear down a working pipe and leave a window (up to PROBE_TIMEOUT_SECONDS) in which
        // `shell` is null, so concurrent privileged commands — the 4 s telemetry poll and a
        // resolution write, for instance — would see no root at all and report a refusal that
        // never happened. Only a real request re-verifies.
        if (!request && shell?.isAlive == true) {
            _status.value = AccessStatus.GRANTED
            return scope.async { }
        }
        // An existing `su` on disk is proof enough to try. The consent flags live in
        // SharedPreferences, and the platform can hand the app an empty copy of that file after a
        // backup restore, a user-data migration or an OS upgrade — which used to turn a rooted
        // phone into "Root not available" until the user hunted down the grant button again.
        // Probing is safe: Magisk only shows its dialog when the user actually asks for root.
        val seen = consent.getBoolean("root_seen", false)
        val binary = rootBinaryPath()
        val probeAllowed = seen || request || binary != null
        val previous = probe?.takeIf { it.isActive }
        if (previous != null && (!request || probeHasConsent)) return previous

        val oldShell = shell
        shell = null
        _status.value = AccessStatus.VERIFYING
        val probeId = ++revision
        probeHasConsent = probeAllowed
        scope.async {
            previous?.join()
            close(oldShell)
            val candidate = if (probeAllowed) buildShell(binary) else null
            val verified = candidate?.takeIf { it.isRoot && it.isAlive }
            if (candidate !== verified) close(candidate)
            synchronized(lock) {
                if (revision == probeId) {
                    shell = verified
                    if (verified != null) consent.edit { putBoolean("root_seen", true) }
                    _status.value = when {
                        verified != null -> AccessStatus.GRANTED
                        binary != null || seen || request -> AccessStatus.DENIED
                        else -> AccessStatus.UNAVAILABLE
                    }
                } else {
                    close(verified)
                }
            }
        }.also { probe = it }
    }

    fun currentShell(): Shell? = synchronized(lock) {
        val current = shell ?: return null
        if (current.isAlive) return current
        shell = null
        _status.value = AccessStatus.DISCONNECTED
        null
    }

    /**
     * Runs [block] against the live root shell while holding the read side of [shellIo].
     *
     * libsu reads a command's output from the shell's pipe. Closing that shell on another thread
     * while a reader is still blocked raises `InterruptedIOException: read interrupted by close()
     * on another thread` and the job reports exit -1 even though root never refused it. Telemetry
     * polls every few seconds and [refresh] runs on foreground return, so the two overlap for
     * real: an audit of the resolution apply caught exactly that, with `wm density` reporting
     * failure while `wm size` had already succeeded. Closing under the write side means a refresh
     * can no longer pull the pipe out from under a running command.
     *
     * @return the block's value, or null when there is no live shell to run it on.
     */
    fun <T> useShell(block: (Shell) -> T): T? {
        val read = shellIo.readLock()
        read.lock()
        try {
            val current = currentShell() ?: return null
            return block(current)
        } finally {
            read.unlock()
        }
    }

    /**
     * The absolute `su` this device actually has, or null when none is reachable.
     *
     * libsu's own discovery (`Utils.isAppGrantedRoot`) only scans `System.getenv("PATH")`, and
     * `BuilderImpl.build()` then execs the bare name `su`, so the shell is only as good as the
     * inherited PATH. On Magisk system-as-root builds (Xiaomi/POCO MIUI, Android 11+) `su` lives
     * at `/product/bin/su` or `/debug_ramdisk/su`; a process that started before those mounts were
     * visible — or whose PATH was set by the zygote — has neither, and libsu then reports no root
     * even though `su` runs fine. Resolving the path here and passing it to the builder removes
     * PATH from the decision entirely.
     */
    private fun rootBinaryPath(): String? =
        ROOT_PATHS.firstOrNull { File(it).canExecute() }
            ?: System.getenv("PATH").orEmpty().split(':')
                .filter { it.isNotEmpty() }
                .map { File(it, "su") }
                .firstOrNull { it.canExecute() }
                ?.absolutePath

    /**
     * Builds the root shell on [binary] when one was resolved.
     *
     * `build(cmd...)` runs `Runtime.exec(cmd)` verbatim and skips libsu's internal `su`-on-PATH
     * check, which is what made a working Magisk install read as "Root not available". The
     * default (PATH-based) builder stays as a fallback for layouts we do not enumerate.
     */
    private fun buildShell(binary: String?): Shell? = try {
        val builder = Shell.Builder.create().setTimeout(PROBE_TIMEOUT_SECONDS)
        if (binary != null) builder.build(binary) else builder.build()
    } catch (t: Throwable) {
        Log.w(TAG, "Root probe could not start a shell: ${t::class.java.name}: ${t.message}", t)
        null
    }

    private fun close(shell: Shell?) {
        if (shell == null) return
        // Write side: waits for every in-flight useShell reader to finish first.
        val write = shellIo.writeLock()
        write.lock()
        try {
            ignoreFailure { shell.close() }
        } finally {
            write.unlock()
        }
    }

    private companion object {
        const val TAG = "RootAccess"
        const val PROBE_TIMEOUT_SECONDS = 20L
        /**
         * Where root managers put their `su`, in the order the shells resolve it.
         *
         * `/product/bin/su` and `/debug_ramdisk/su` are the Magisk paths on Android 11+ system-as-root
         * devices (Xiaomi/POCO MIUI included); omitting them made a rooted phone report "Root not
         * available" because no candidate shell was ever built. `/system/bin/su` stays for older
         * layouts, and the provider data-dir paths cover KernelSU and APatch.
         */
        val ROOT_PATHS = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su", "/su/bin/su",
            "/product/bin/su", "/debug_ramdisk/su",
            "/data/adb/magisk/su", "/data/adb/ksu/bin/su", "/data/adb/apatch/bin/su"
        )
    }
}
