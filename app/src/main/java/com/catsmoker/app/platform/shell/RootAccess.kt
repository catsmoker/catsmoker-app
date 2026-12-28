package com.catsmoker.app.platform.shell

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.catsmoker.app.R
import com.catsmoker.app.platform.permissions.AccessStatus
import com.topjohnwu.superuser.Shell
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import com.catsmoker.app.format.ignoreFailure

/**
 * Owns the exact libsu shell whose UID was verified, and the one `su` request that can pop the
 * root manager's prompt.
 *
 * ## Why the automatic probe no longer runs `su`
 *
 * The app used to call `su` on cold start and again on every `onActivityResumed`, whenever a `su`
 * binary existed on disk. That is how a rooted phone ends up with **no prompt at all**: Magisk,
 * KernelSU and APatch each remember a per-app decision, and an automatic request the user never
 * saw — fired before the UI was up, or racing a resume — is answered with a silent refusal. The
 * manager then stores **Deny** (or starts ignoring the app), and from that point on the user's own
 * tap on "Request root" produces neither a dialog nor an error. The only way back is to clear the
 * app's entry in the manager by hand.
 *
 * So:
 * - A **passive** probe (`request = false`, from `PermissionManager` on start and on resume) only
 *   re-verifies a grant this app already held (`root_seen`), or one the user explicitly asked for
 *   and that was never refused. It never opens a prompt.
 * - An **explicit** request (`request = true`, the user tapped Request root) always runs a fresh
 *   interactive `su` — an in-flight passive probe is never reused to answer it — and returns a
 *   structured [RootRequestResult] naming exactly which side failed.
 *
 * ## Why a fresh re-check exists ([refresh] with `fresh = true`)
 *
 * A grant this app already holds is served from the cached libsu shell (`shell.isAlive`), which is
 * what keeps per-command checks cheap. That shortcut is also why a root change in the manager was
 * invisible until the app was force-closed: revoking root in Magisk/KernelSU does not kill a
 * root shell that is already running, so `isAlive` kept answering GRANTED, and a stored Deny
 * (after a refused automatic probe) vetoed the passive probe forever, so a grant never showed up.
 *
 * The explicit Refresh tap and the resume that follows a trip to the manager therefore pass
 * `fresh = true`: the cached shell is discarded and a new `su` is asked directly — regardless of a
 * stored Deny — with a short timeout when the manager already has a decision. Grant and revoke are
 * both detected in the running process.
 *
 * Nothing here is inferred: the UID comes from `id -u`, the exit code and stderr from the process
 * itself, and the elapsed time is measured around the invocation.
 */
internal class RootAccess(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val consent =
        appContext.getSharedPreferences("privilege_consent", Context.MODE_PRIVATE)
    private val lock = Any()

    /** Guards the shell's pipe: executors hold the read side, [close] holds the write side. */
    private val shellIo = java.util.concurrent.locks.ReentrantReadWriteLock()
    private var shell: Shell? = null
    private var probe: Deferred<RootRequestResult>? = null
    private var probeInteractive = false
    private var revision = 0
    private val _status = MutableStateFlow(AccessStatus.VERIFYING)
    val status = _status.asStateFlow()

    /** Outcome of the last probe or explicit request, for the UI diagnostics dialog. */
    private val _lastResult = MutableStateFlow<RootRequestResult?>(null)
    val lastResult = _lastResult.asStateFlow()

    /**
     * Passive verification only — never an interactive request. See [request] for that.
     *
     * Called by `PermissionManager` on start and on every resume, and by the features that need a
     * live shell before running a command. See the class comment for why an automatic call never
     * invokes `su` unless this app already held a grant.
     *
     * @param fresh discard the cached shell and ask `su` again even if this app previously stored
     *   a Deny. Passed by the explicit Refresh tap and by the resume that follows a trip to the root
     *   manager, where the grant may have just been given or revoked.
     */
    fun refresh(fresh: Boolean = false): Deferred<Unit> = scope.async {
        // Planning is real I/O and it is called from `onActivityResumed`, i.e. on the main thread
        // every time the app comes back to the foreground: `rootBinaryPath` stats up to a dozen
        // candidate paths and `detectManager` asks PackageManager about three packages. Deciding
        // what to probe therefore happens on the IO pool too — only the state publication touches
        // the shared fields, under the same lock as before.
        val outcome = withContext(Dispatchers.IO) {
            synchronized(lock) {
                // A verified shell that is still alive already answers this call. Rebuilding it
                // would tear down a working pipe and leave a window in which concurrent
                // privileged commands — the 4 s telemetry poll and a resolution write, for
                // instance — would see no root at all and report a refusal that never happened.
                //
                // Unless a fresh verdict was asked for: a running root shell survives the manager
                // revoking this app, so "alive" cannot stand in for "still granted".
                if (!fresh && shell?.isAlive == true) {
                    _status.value = AccessStatus.GRANTED
                    return@withContext null
                }
                planProbe(request = false, fresh = fresh)
            }
        }
        outcome?.await()
        Unit
    }

    /**
     * The user's explicit request for root.
     *
     * Always runs a fresh interactive `su` (a running passive verification does not answer it) and
     * returns the classified outcome. The result is also published to [lastResult].
     */
    fun request(): Deferred<RootRequestResult> {
        val existing = synchronized(lock) {
            consent.edit {
                putBoolean(KEY_REQUESTED, true)
                putBoolean(KEY_DENIED, false)
            }
            // Never reuse a passive in-flight probe: an interactive request is the whole point.
            if (probe?.isActive == true && probeInteractive) probe!!
            else planProbe(request = true)
        }
        // planProbe always launches for an explicit request; the fallback only satisfies the type
        // and reports an app-side failure rather than pretending the request succeeded.
        return existing ?: scope.async {
            RootRequestResult.ShellError(rootBinaryPath(), "ProbeNotStarted", null, detectManager())
        }
    }

    /**
     * Chooses between "report what is on disk" and "actually run `su`", then launches the probe.
     *
     * Must be called while holding [lock]. Returns the in-flight probe, or null when nothing was
     * launched (the status was already published).
     */
    private fun planProbe(request: Boolean, fresh: Boolean = false): Deferred<RootRequestResult>? {
        val seen = consent.getBoolean(KEY_SEEN, false)
        val requested = consent.getBoolean(KEY_REQUESTED, false)
        val denied = consent.getBoolean(KEY_DENIED, false)
        val binary = rootBinaryPath()
        val manager = detectManager()
        // Passive probes re-verify an existing grant only. Never open a new `su` prompt in the
        // background: an unanswered automatic request is what makes a manager store a Deny rule.
        //
        // `fresh` is the exception, and it is not background: the user tapped Refresh, or just came
        // back from the manager. The stored Deny may describe the old decision, so it cannot veto
        // the re-check the user asked for.
        val mayProbe = request || fresh || seen || (requested && !denied)
        if (!mayProbe) {
            _status.value = when {
                binary != null || manager != null -> AccessStatus.DENIED
                else -> AccessStatus.UNAVAILABLE
            }
            return null
        }
        val previous = probe?.takeIf { it.isActive }
        // An explicit request must not be answered by an in-flight passive verification.
        if (previous != null && (!request || probeInteractive)) return previous

        val oldShell = shell
        shell = null
        _status.value = AccessStatus.VERIFYING
        val probeId = ++revision
        probeInteractive = request
        // A fresh re-check runs after the manager already holds a decision, so no prompt is
        // expected: a silent `su` must not hold the refresh for the full interactive timeout.
        val timeoutSeconds = when {
            request -> PROBE_TIMEOUT_SECONDS
            fresh && (seen || requested || denied) -> FRESH_PROBE_TIMEOUT_SECONDS
            else -> PROBE_TIMEOUT_SECONDS
        }
        val deferred = scope.async(Dispatchers.IO) {
            previous?.join()
            close(oldShell)
            val observation = runSuProbe(binary, manager, timeoutSeconds)
            val result = RootResultClassifier.classify(observation)
            val verified = if (result is RootRequestResult.Granted) {
                val candidate = buildShell(binary)
                candidate?.takeIf { it.isRoot && it.isAlive }?.also { fresh ->
                    if (candidate !== fresh) close(candidate)
                }
            } else null
            synchronized(lock) {
                if (revision == probeId) {
                    shell = verified
                    val finalResult = if (verified != null && result !is RootRequestResult.Granted) {
                        RootRequestResult.Granted(binary, manager)
                    } else if (verified == null && result is RootRequestResult.Granted) {
                        // `su` answered 0 but no persistent shell could be built: report the shell
                        // failure rather than a grant nothing can use.
                        RootRequestResult.ShellError(binary, "ShellUnavailable", null, manager)
                    } else result
                    _lastResult.value = finalResult
                    _status.value = when {
                        verified != null -> AccessStatus.GRANTED
                        binary != null || manager != null -> AccessStatus.DENIED
                        else -> AccessStatus.UNAVAILABLE
                    }
                    val hadGrant = consent.getBoolean(KEY_SEEN, false)
                    if (verified != null) consent.edit {
                        putBoolean(KEY_SEEN, true)
                        putBoolean(KEY_DENIED, false)
                    } else {
                        // A grant that no longer verifies is forgotten, and a hidden failure is
                        // treated like a refusal: re-probing `su` on every resume is exactly what
                        // makes a manager record Deny for the app. The next tap asks again.
                        consent.edit {
                            putBoolean(KEY_SEEN, false)
                            if (request || hadGrant) putBoolean(KEY_DENIED, true)
                        }
                    }
                    logResult(finalResult, observation)
                } else {
                    close(verified)
                }
            }
            result
        }
        probe = deferred
        return deferred
    }

    /**
     * One real `su` invocation: `id -u`, then exit.
     *
     * `su` is the root manager's own shell — Magisk, KernelSU and APatch all read commands from
     * stdin, so writing the one question and closing the pipe works on every one of them, with no
     * `-c` flag support to depend on. The exit code, stderr and elapsed time are the evidence the
     * classifier works from.
     */
    private suspend fun runSuProbe(
        binary: String?,
        manager: RootManager?,
        timeoutSeconds: Long = PROBE_TIMEOUT_SECONDS
    ): RootProbeObservation =
        withContext(Dispatchers.IO) {
            val command = binary ?: "su"
            val startedAt = SystemClock.elapsedRealtime()
            val process = try {
                ProcessBuilder(command).start()
            } catch (t: Throwable) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                Log.w(TAG, "su exec failed: $command (${t.javaClass.name}: ${t.message})")
                return@withContext RootProbeObservation(
                    binaryPath = binary,
                    manager = manager,
                    elapsedMs = elapsed,
                    timeoutSeconds = timeoutSeconds,
                    started = false,
                    exitCode = null,
                    stdout = "",
                    stderr = "",
                    exceptionName = t.javaClass.name,
                    exceptionMessage = t.message
                )
            }
            try {
                // The shell reads stdin; closing it after the exit line cannot leave su hanging.
                ignoreFailure {
                    process.outputStream.use { out ->
                        out.write("id -u\nexit\n".toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // A shell that already died will report its exit status below.
            }
            val stdout = StringBuilder()
            val stderr = StringBuilder()
            val outReader = drainThread(process.inputStream, stdout)
            val errReader = drainThread(process.errorStream, stderr)
            val finished = try {
                process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!finished) ignoreFailure { process.destroyForcibly() }
            outReader.join(DRAIN_JOIN_MS)
            errReader.join(DRAIN_JOIN_MS)
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            RootProbeObservation(
                binaryPath = binary,
                manager = manager,
                elapsedMs = elapsed,
                timeoutSeconds = timeoutSeconds,
                started = true,
                exitCode = if (finished) runCatching { process.exitValue() }.getOrNull() else null,
                stdout = stdout.toString(),
                stderr = stderr.toString()
            )
        }

    private fun drainThread(stream: InputStream, into: StringBuilder): Thread =
        Thread {
            runCatching {
                stream.bufferedReader().use { reader ->
                    val buffer = CharArray(512)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read <= 0) break
                        synchronized(into) { into.append(buffer, 0, read) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

    private fun logResult(result: RootRequestResult, observation: RootProbeObservation) {
        val manager = observation.manager?.let { "${it.packageName} (${it.label})" } ?: "none"
        val line = "root request -> $result | binary=${observation.binaryPath ?: "su(path)"} " +
            "manager=$manager elapsedMs=${observation.elapsedMs} exit=${observation.exitCode} " +
            "stderr=${observation.stderr.trim().take(200)}"
        if (result is RootRequestResult.Granted) Log.i(TAG, line) else Log.w(TAG, line)
    }

    /**
     * Whether the root manager has a recorded decision for this app, in any direction.
     *
     * When it does, a `su` invocation is answered from that stored decision without prompting, so
     * a re-check on resume cannot create the unanswered automatic prompt (and stored Deny) this
     * class exists to avoid. Callers use it to decide when a passive refresh may ask again.
     */
    fun hasRecordedDecision(): Boolean = consent.getBoolean(KEY_SEEN, false) ||
        consent.getBoolean(KEY_REQUESTED, false) ||
        consent.getBoolean(KEY_DENIED, false)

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
     * The installed root manager, if any.
     *
     * Read from the three packages the manifest already declares in `<queries>`. A manager that is
     * installed while `su` is unreachable is the KernelSU/APatch case where the app has no shell
     * grant, and naming it is what turns "not found" into "open KernelSU and enable shell".
     */
    private fun detectManager(): RootManager? {
        val pm = appContext.packageManager
        return MANAGER_PACKAGES.firstNotNullOfOrNull { (pkg, labelRes) ->
            val installed = runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            if (!installed) return@firstNotNullOfOrNull null
            RootManager(
                packageName = pkg,
                label = appContext.getString(labelRes),
                launchable = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() != null
            )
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
     * Builds the long-lived libsu shell on [binary] when one was resolved.
     *
     * `build(cmd...)` runs `Runtime.exec(cmd)` verbatim and skips libsu's internal `su`-on-PATH
     * check, which is what made a working Magisk install read as "Root not available". The
     * default (PATH-based) builder stays as a fallback for layouts we do not enumerate. By the
     * time this runs the grant is already cached by the manager, so no second prompt appears.
     */
    private fun buildShell(binary: String?): Shell? = try {
        val builder = Shell.Builder.create().setTimeout(PROBE_TIMEOUT_SECONDS)
        if (binary != null) builder.build(binary) else builder.build()
    } catch (t: Throwable) {
        Log.w(TAG, "Root shell could not start: ${t::class.java.name}: ${t.message}", t)
        null
    }

    /**
     * Closes the cached root shell, leaving the status untouched.
     *
     * Used right before a deliberate process restart so no privileged pipe is left mid-write when
     * the process goes away. The next probe rebuilds the shell as usual.
     */
    fun releaseShell() {
        val old = synchronized(lock) {
            val current = shell
            shell = null
            current
        }
        close(old)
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
         * Timeout for a fresh re-check after the manager already holds a decision.
         *
         * No prompt is expected there, so a `su` that does not answer in this window is treated as
         * a refusal instead of freezing the Refresh for the full interactive prompt timeout.
         */
        const val FRESH_PROBE_TIMEOUT_SECONDS = 6L
        const val DRAIN_JOIN_MS = 250L

        /** Consent bookkeeping. All three are written by this class only. */
        const val KEY_REQUESTED = "root_requested"
        const val KEY_SEEN = "root_seen"
        const val KEY_DENIED = "root_denied_by_user_request"

        /**
         * Root managers the manifest declares in `<queries>`, with the name the manager's own UI
         * shows. Order matters only when two are installed (a migration leaves both).
         */
        val MANAGER_PACKAGES = listOf(
            "com.topjohnwu.magisk" to R.string.core_root_manager_magisk,
            "me.weishu.kernelsu" to R.string.core_root_manager_kernelsu,
            "me.bmax.apatch" to R.string.core_root_manager_apatch
        )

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
