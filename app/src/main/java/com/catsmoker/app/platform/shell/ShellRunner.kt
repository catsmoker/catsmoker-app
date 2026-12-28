package com.catsmoker.app.platform.shell

import android.content.Context
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.catsmoker.app.IFileService
import com.catsmoker.app.platform.io.AtomicFileWriter
import com.catsmoker.app.platform.io.MAX_COMMAND_OUTPUT_CHARS
import com.catsmoker.app.platform.io.MAX_USER_FILE_BYTES
import com.catsmoker.app.platform.io.drainBoundedLines
import com.catsmoker.app.platform.io.drainBoundedText
import com.catsmoker.app.platform.io.readBoundedBytes
import com.catsmoker.app.platform.thermal.ThermalReflectMapper
import com.topjohnwu.superuser.Shell
import moe.shizuku.server.IRemoteProcess
import rikka.shizuku.Shizuku
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.catsmoker.app.format.ignoreFailure

internal const val MAX_SHIZUKU_FILE_BYTES = 8 * 1024 * 1024

/**
 * Single entry point for privileged execution. Prefers root, then Shizuku (an already-bound
 * user service, else the one-shot remote shell — see [execShizukuRemote]), then an
 * unprivileged shell. Never retries downward from root.
 */
@Singleton
class ShellRunner @Inject constructor(
    @ApplicationContext private val context: Context
) {

    /** Outcome of a command, including the exit code so callers can tell success from silence. */
    data class ExecResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val backend: Backend? = null
    ) {
        val isSuccess: Boolean get() = exitCode == 0

        /** stdout when present, otherwise stderr — for surfacing a single line to the user. */
        val text: String get() = stdout.ifBlank { stderr }

        companion object {
            val FAILED = ExecResult(-1, "", "")

            /**
             * No privileged channel answered and the caller forbade the app-UID fallback.
             * exitCode -2 is distinct from a real exit code so a caller can tell
             * "could not run privileged" from "ran and failed" (exit 20 and friends).
             */
            val NO_PRIVILEGE = ExecResult(
                -2, "", "no privileged channel (root or Shizuku) is available"
            )
        }
    }

    data class Backend(val transport: Transport, val uid: Int)
    enum class Transport { APP, SHIZUKU, DIRECT_ROOT }

    /** Android attributes package suspensions to the caller (root and shell are separate owners). */
    internal enum class PrivilegedIdentity(val uid: Int) {
        ROOT(0), SHELL(2000)
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val rootAccess = RootAccess(context, scope)
    private val shizukuAccess = ShizukuAccess(context, scope)
    val rootAccessStatus = rootAccess.status
    val shizukuAccessState = shizukuAccess.state

    private val appShellLock = Any()
    private var appShell: Shell? = null

    // ---------------------------------------------------------------- privileges

    /**
     * Starts a background re-probe. Callers that are about to read [isRootAvailable] must await
     * the returned [Deferred] first — the probe tears the old shell down before building the new
     * one, so an immediate read always says "no root" even on a working device.
     */
    fun refreshRootPermission(fresh: Boolean = false): Deferred<Unit> = rootAccess.refresh(fresh)

    /**
     * Re-verifies both privileged channels before a privileged operation.
     *
     * The root re-probe can wait up to its full prompt timeout when `su` is installed but does not
     * answer (a revoked grant, an unanswered manager prompt). A Shizuku session that is already
     * verified is never made to wait behind that: the root probe gets a short bound and the
     * operation proceeds on Shizuku when root does not answer.
     */
    suspend fun refreshPrivilegedChannels() {
        shizukuAccess.verify()
        val shizukuReady = shizukuAccessState.value.canExecute
        if (rootAccess.currentShell() != null) return
        if (shizukuReady) {
            withTimeoutOrNull(ROOT_REFRESH_BOUND_MS) { rootAccess.refresh().await() }
        } else {
            rootAccess.refresh().await()
        }
    }

    /**
     * The user's explicit root request, with the exact reason it failed when it did.
     *
     * [requestRootPermission] stays as the boolean form for callers that only branch on success;
     * the permissions screen uses this one to name the failing side (no `su`, refused by the
     * manager, prompt timed out, CatSmoker shell error).
     */
    suspend fun requestRootResult(): RootRequestResult = rootAccess.request().await()

    /** Outcome of the most recent root request or verification, for the diagnostics dialog. */
    val rootRequestResult: StateFlow<RootRequestResult?> get() = rootAccess.lastResult

    suspend fun requestRootPermission(): Boolean = requestRootResult().isGranted

    /**
     * Stops this runner's background probe coroutines and closes the cached shells.
     *
     * Called before a deliberate process restart: a probe still awaiting a shell job, or a
     * lingering `su` prompt nobody can see, would otherwise outlive the activity and hold the
     * relaunch behind a dead dialog. Cancelling the children leaves the runner's scope active, so
     * a caller that does not actually exit (a launch that failed) still gets a working runner on
     * the next probe.
     */
    fun cancelPendingWork() {
        ignoreFailure { scope.coroutineContext[Job]?.cancelChildren() }
        ignoreFailure { rootAccess.releaseShell() }
        synchronized(appShellLock) {
            ignoreFailure { appShell?.close() }
            appShell = null
        }
    }

    /**
     * Whether the root manager already holds a decision for this app (granted, refused or
     * requested). See [RootAccess.hasRecordedDecision].
     */
    fun rootDecisionRecorded(): Boolean = rootAccess.hasRecordedDecision()

    fun isRootAvailable(): Boolean = rootAccess.currentShell() != null
    fun hasPrivilege(): Boolean = isRootAvailable() || shizukuAccessState.value.canExecute
    fun isShizukuRunning(): Boolean = shizukuAccessState.value.binderConnected
    fun refreshShizukuPermission() = shizukuAccess.refresh()

    suspend fun requestShizukuPermission(): Boolean = withContext(Dispatchers.IO) {
        shizukuAccess.requestPermission() && shizukuAccessState.value.canExecute
    }

    suspend fun verifyShizukuAccess(): ShizukuAccessState = withContext(Dispatchers.IO) {
        shizukuAccess.verify()
        shizukuAccessState.value
    }

    /** Live synchronous re-verify of the Shizuku binder grant for requirement gates. */
    fun verifyShizukuAccessNow(): ShizukuAccessState = shizukuAccess.verify().let { shizukuAccessState.value }

    fun markShizukuServiceUnreachable() = shizukuAccess.invalidateHelper()

    /**
     * Binds the privileged UserService (IFileService) for one verified Shizuku session.
     * The expected session prevents a stale grant or a different server UID from being reused.
     */
    internal suspend fun privilegedHelper(expected: ShizukuAccess.Session): IFileService? =
        withContext(Dispatchers.IO) { shizukuAccess.helper(expected) }

    /** Returns the current verified Shizuku session, if one is usable. */
    internal fun verifiedShizukuSession(): ShizukuAccess.Session? = shizukuAccess.verify()

    // ------------------------------------------------------------------ execute

    /** Joins [args] into a command line, quoting any argument that needs it. */
    private fun joinArgs(args: Array<out String>): String = args.joinToString(" ") { arg ->
        if (arg.isEmpty() || arg.any { it.isWhitespace() || it in SHELL_METACHARACTERS }) {
            "'" + arg.replace("'", "'\\''") + "'"
        } else {
            arg
        }
    }

    /** Executes a command with each argument safely quoted. */
    suspend fun execSafe(vararg args: String): String = exec(joinArgs(args))

    /** Executes a command with each argument safely quoted, reporting the exit code. */
    suspend fun execSafeResult(vararg args: String): ExecResult = execResult(joinArgs(args))

    suspend fun exec(command: String): String = execResult(command).stdout

    /**
     * Runs [command] through the best available channel and reports stdout, stderr and the
     * exit code. [redactCommand] keeps file payloads out of failure logs. Prefer this over [exec]
     * whenever success matters: many `settings put` and
     * `cmd` invocations succeed with completely empty stdout.
     *
     * @param allowAppFallback when false, an unavailable privileged transport fails the call
     *   instead of silently retrying at the app UID. See [execPrivilegedOnly].
     */
    suspend fun execResult(
        command: String,
        redactCommand: Boolean = false,
        allowAppFallback: Boolean = true
    ): ExecResult = withContext(Dispatchers.IO) {
        val diagnosticCommand = if (redactCommand) "<redacted>" else command
        execPrivileged(command, diagnosticCommand)?.let { return@withContext it }
        if (!allowAppFallback) return@withContext ExecResult.NO_PRIVILEGE

        // libsu's default main shell can try `su`. This fallback must stay the app UID.
        val result = runCatching { executeInShell(unprivilegedShell(), command,
            Backend(Transport.APP, android.os.Process.myUid())) }.getOrNull()
            ?: return@withContext ExecResult.FAILED
        if (!result.isSuccess) {
            Log.w(TAG, "Unprivileged shell failed (exit ${result.exitCode}): $diagnosticCommand")
        }
        result
    }

    /**
     * Registers a privileged command that must never degrade to the app UID.
     *
     * The `wm` family is the reason this exists: the size write lands as a secure setting, but
     * `cmd window` is not even visible to an app UID, so a fallback turns a privileged write
     * into an exit-20 no-op while the caller still believes it succeeded. A resolution apply
     * that hits that path leaves the display resized but with a stale density — exactly the
     * half-applied state the caller cannot detect. Commands that already required privilege to
     * be attempted belong here; anything that is genuinely fine unprivileged keeps [execResult].
     */
    suspend fun execPrivilegedOnly(vararg args: String): ExecResult =
        execResult(joinArgs(args), allowAppFallback = false)

    private fun unprivilegedShell(): Shell = synchronized(appShellLock) {
        appShell?.takeIf { it.isAlive } ?: Shell.Builder.create().setFlags(Shell.FLAG_NON_ROOT_SHELL)
            .setTimeout(5).build().also { appShell = it }
    }

    private fun executeInShell(shell: Shell, command: String, backend: Backend): ExecResult {
        val out = mutableListOf<String>()
        val err = mutableListOf<String>()
        // A directly constructed libsu job returns no output unless destinations are set.
        val result = shell.newJob().add(command).to(out, err).exec()
        return ExecResult(result.code, out.joinToString("\n"), err.joinToString("\n"), backend)
    }

    /** Observation only: discovering UID 1000 is not a claim that it can perform a mutation. */
    internal fun authorizedShizukuUid(): Int? = shizukuAccess.verify()?.uid

    internal suspend fun preferredPrivilegedIdentity(): PrivilegedIdentity? = withContext(Dispatchers.IO) {
        if (rootShellOrNull() != null) PrivilegedIdentity.ROOT else shizukuIdentity()
    }

    /** A missing privilege channel is not permission to replay the command as the app UID. */
    internal suspend fun execPrivilegedSafeResult(
        vararg args: String,
        identity: PrivilegedIdentity? = null
    ): ExecResult? = execPrivilegedResult(joinArgs(args), identity)

    internal suspend fun execPrivilegedResult(
        command: String,
        identity: PrivilegedIdentity? = null
    ): ExecResult? = withContext(Dispatchers.IO) { execPrivileged(command, command, identity) }

    /** Some Android operations are caller-owned, so UID 0 cannot stand in for the Shell UID. */
    internal suspend fun execAsShellViaRoot(vararg args: String): ExecResult? {
        val uid = PrivilegedIdentity.SHELL.uid
        val script = """[ "${'$'}(id -u)" = $uid ] || exit 126; exec ${joinArgs(args)}"""
        // Use su's positional UID and stdin: its -c/UID argument order differs across managers.
        val input = joinArgs(arrayOf("printf", "%s\\n", script))
        return execPrivilegedResult("$input | su $uid", identity = PrivilegedIdentity.ROOT)
    }

    /** Long-running root work can keep a handle to its own process instead of stopping libsu. */
    internal suspend fun execCancellableRootSafeResult(
        vararg args: String,
        timeoutSeconds: Long,
        onOutputLine: (String) -> Unit = {},
        onProcessChanged: (Process?) -> Unit
    ): ExecResult? = withContext(Dispatchers.IO) {
        if (rootShellOrNull() == null) return@withContext null
        val process = try {
            val command = """[ "${'$'}(id -u)" = 0 ] || exit 126; exec ${joinArgs(args)}"""
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (e: Exception) {
            Log.w(TAG, "Root process could not start", e)
            return@withContext null
        }
        var finished = false
        try {
            onProcessChanged(process)
            var output: String? = null
            val reader = Thread {
                output = runCatching {
                    process.inputStream.bufferedReader().use { it.readCommandOutput(onOutputLine) }
                }.getOrNull()
            }.apply { isDaemon = true; start() }
            finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) return@withContext ExecResult.FAILED
            reader.join(DRAIN_JOIN_MILLIS)
            if (reader.isAlive) return@withContext ExecResult.FAILED
            ExecResult(process.exitValue(), output ?: return@withContext ExecResult.FAILED, "")
        } catch (e: Exception) {
            Log.w(TAG, "Root process lost its result", e)
            ExecResult.FAILED
        } finally {
            if (!finished) ignoreFailure { process.destroyForcibly() }
            ignoreFailure { process.inputStream.close() }
            ignoreFailure { process.errorStream.close() }
            ignoreFailure { process.outputStream.close() }
            onProcessChanged(null)
        }
    }

    internal suspend fun execStreamingShizukuSafeResult(
        vararg args: String,
        identity: PrivilegedIdentity,
        timeoutSeconds: Long,
        onOutputLine: (String) -> Unit
    ): ExecResult? = withContext(Dispatchers.IO) {
        val session = shizukuAccess.verify()?.takeIf { it.canExecute && it.uid == identity.uid }
            ?: return@withContext null
        execShizukuRemoteRaw(
            session, joinArgs(args), ByteArray(0), timeoutSeconds = timeoutSeconds,
            onOutputLine = onOutputLine
        )
    }

    private fun java.io.BufferedReader.readCommandOutput(onOutputLine: (String) -> Unit): String =
        drainBoundedLines(MAX_COMMAND_OUTPUT_CHARS, onOutputLine)

    private fun rootShellOrNull(): Shell? = rootAccess.currentShell()

    private fun shizukuIdentity(): PrivilegedIdentity? {
        val uid = authorizedShizukuUid() ?: return null
        return PrivilegedIdentity.entries.firstOrNull { it.uid == uid }
    }

    private suspend fun execPrivileged(
        command: String,
        diagnosticCommand: String,
        identity: PrivilegedIdentity? = null
    ): ExecResult? {
        if (identity != PrivilegedIdentity.SHELL) {
            // A command that arrives before the shell has been built (cold start, first tap after
            // resume) must wait for the verification instead of reporting a refusal it never got.
            // A working Shizuku channel is not held behind a `su` that will not answer: the root
            // probe is bounded there and the command falls through to Shizuku below.
            if (rootAccess.currentShell() == null) {
                if (shizukuAccessState.value.canExecute) {
                    withTimeoutOrNull(ROOT_REFRESH_BOUND_MS) { rootAccess.refresh().await() }
                } else {
                    rootAccess.refresh().await()
                }
            }
            // Held under RootAccess's read lock so a concurrent refresh cannot close the shell
            // mid-read (which libsu reports as an interrupted pipe and exit -1).
            val root = rootAccess.useShell { shell ->
                runCatching { executeInShell(shell, command, Backend(Transport.DIRECT_ROOT, 0)) }.getOrNull()
            }
            if (root != null) {
                if (!root.isSuccess) Log.w(TAG, "Root exec failed (exit ${root.exitCode}): $diagnosticCommand")
                return root
            }
        }
        val session = shizukuAccess.verify()?.takeIf { it.canExecute } ?: return null
        if (identity != null && session.uid != identity.uid) return null
        val backend = Backend(Transport.SHIZUKU, session.uid)
        shizukuAccess.helper(session)?.let { service ->
            try {
                val remote = service.executeForResult(arrayOf("sh", "-c", command))
                return ExecResult(
                    exitCode = remote.exitCode,
                    stdout = remote.output.orEmpty(),
                    stderr = remote.error.orEmpty(),
                    backend = backend
                )
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku service exec failed, dropping proxy", e)
                shizukuAccess.invalidateHelper(service)
                // Binder can lose a result after running the command. Never replay it.
                return ExecResult.FAILED.copy(backend = backend)
            }
        }

        return execShizukuRemoteRaw(session, command, ByteArray(0))?.copy(backend = backend)
    }

    /**
     * A one-shot command does not need the UserService. Use the verified server directly so
     * a replacement Binder cannot run it under a different UID while the helper is binding.
     */
    private fun execShizukuRemoteRaw(
        session: ShizukuAccess.Session,
        command: String,
        stdin: ByteArray,
        preserveStdoutBytes: Boolean = false,
        timeoutSeconds: Long = REMOTE_COMMAND_TIMEOUT_SECONDS,
        onOutputLine: ((String) -> Unit)? = null
    ): ExecResult? {
        if (shizukuAccess.verify() !== session) return null
        val remoteProcess = session.server.newProcess(arrayOf("sh", "-c", command), null, null)
            ?: return ExecResult.FAILED

        var finished = false
        return try {
            // Both pipes must be drained concurrently; reading stdout/stderr to EOF in one
            // thread can deadlock the moment either pipe fills its buffer.
            var stdout: String? = null
            var stderr: String? = null
            // IRemoteProcess.getInputStream/ErrorStream/OutputStream return ParcelFileDescriptor.
            val stdoutStream = ParcelFileDescriptor.AutoCloseInputStream(remoteProcess.getInputStream())
            val stderrStream = ParcelFileDescriptor.AutoCloseInputStream(remoteProcess.getErrorStream())
            val stdoutCharset = if (preserveStdoutBytes) Charsets.ISO_8859_1 else Charsets.UTF_8
            val stdoutDrainer = Thread {
                stdout = runCatching {
                    stdoutStream.bufferedReader(stdoutCharset).use { reader ->
                        if (onOutputLine == null) reader.drainBoundedText(MAX_COMMAND_OUTPUT_CHARS)
                        else reader.drainBoundedLines(MAX_COMMAND_OUTPUT_CHARS, onOutputLine)
                    }
                }.getOrNull()
            }.apply { isDaemon = true; start() }
            val errDrainer = Thread {
                stderr = runCatching {
                    stderrStream.bufferedReader(stdoutCharset).use { it.drainBoundedText(MAX_COMMAND_OUTPUT_CHARS) }
                }.getOrNull()
            }.apply { isDaemon = true; start() }

            try {
                val inputWritten = runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(remoteProcess.getOutputStream()).use { it.write(stdin) }
                }.isSuccess
                if (!inputWritten && stdin.isNotEmpty()) return ExecResult.FAILED
                // Process.waitFor(timeout) polls exitValue() on the app side. The Binder proxy
                // turns "not exited yet" into IllegalArgumentException, which that poll does not catch.
                // Shizuku's own timed wait polls on the server, where the exception keeps its type.
                finished = remoteProcess.waitForTimeout(timeoutSeconds, TimeUnit.SECONDS.name)
                if (!finished) return ExecResult.FAILED
                stdoutDrainer.join(DRAIN_JOIN_MILLIS)
                errDrainer.join(DRAIN_JOIN_MILLIS)
                if (stdoutDrainer.isAlive || errDrainer.isAlive) return ExecResult.FAILED
                ExecResult(
                    remoteProcess.exitValue(),
                    stdout?.let { if (preserveStdoutBytes) it else it.trimEnd('\n') } ?: return ExecResult.FAILED,
                    stderr?.trimEnd('\n') ?: return ExecResult.FAILED
                )
            } finally {
                ignoreFailure { stdoutStream.close() }
                ignoreFailure { stderrStream.close() }
            }
        } catch (e: Exception) {
            // The command may already have taken effect; a lost response must not replay it
            // under another UID or be treated as a successful read.
            Log.w(TAG, "Shizuku remote exec lost its result", e)
            ExecResult.FAILED
        } finally {
            if (!finished) ignoreFailure { remoteProcess.destroy() }
        }
    }

    suspend fun trimCaches(): Boolean =
        execPrivilegedOnly("pm", "trim-caches", "4G").isSuccess

    // -------------------------------------------------------------- file bytes

    /**
     * Reads [path] through a bounded file descriptor when the helper supports it, no
     * fork; the remote-shell fallback maps each stdout byte through ISO-8859-1 without trimming,
     * so non-UTF-8 bytes and trailing newlines survive.
     *
     * Three outcomes, kept distinct for the caller:
     * - non-null, non-empty — the file's bytes;
     * - non-null, **empty** — an empty file or a missing path below an accessible directory;
     * - null — unavailable, unreadable, oversized, or an interrupted transfer.
     *
     * [forceBind] makes a blocked bind pay one attempt — used by the save editor's READ step,
     * where "the helper wasn't up yet" must not read as "Shizuku is broken".
     */
    suspend fun readFileDirect(path: String, forceBind: Boolean = false): ByteArray? = withContext(Dispatchers.IO) {
        val session = shizukuAccess.verify()?.takeIf { it.canExecute } ?: return@withContext null
        val service = shizukuAccess.helper(session, forceBind)
        val bytes = if (service?.supportsDescriptorTransfer() != true) null else try {
            service.openFileForRead(path)?.let { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBoundedBytes(MAX_SHIZUKU_FILE_BYTES) }
            }
        } catch (_: Exception) {
            return@withContext null
        }
        val escaped = joinArgs(arrayOf(path))
        val missing = 44
        bytes ?: execShizukuRemoteRaw(
            session,
            "p=$escaped; " +
                "if [ ! -e \"\$p\" ] && [ ! -L \"\$p\" ]; then " +
                "d=\$(dirname -- \"\$p\"); " +
                "while [ ! -e \"\$d\" ] && [ ! -L \"\$d\" ]; do d=\$(dirname -- \"\$d\"); done; " +
                "[ -d \"\$d\" ] && [ -x \"\$d\" ] && ls -a -- \"\$d\" >/dev/null || exit 1; exit $missing; fi; " +
                "[ -f \"\$p\" ] && head -c ${MAX_SHIZUKU_FILE_BYTES + 1} -- \"\$p\"",
            ByteArray(0), preserveStdoutBytes = true
        )?.let { result ->
            when {
                result.exitCode == missing -> ByteArray(0)
                result.isSuccess && result.stdout.length <= MAX_SHIZUKU_FILE_BYTES ->
                    result.stdout.toByteArray(Charsets.ISO_8859_1)
                else -> null
            }
        }
    }

    /**
     * Writes [bytes] over [path]; the boolean is the channel's own flush answer, not just "a
     * command was sent". The user service writes and fsyncs inside its own process; the
     * remote-shell fallback stages the bytes in /data/local/tmp (shell-uid-writable, the same
     * staging file BattleGrounds_GFX uses) and `cp`s them over the target — the cp exit code
     * is that channel's report. Null when no service is bound at all (no answer), distinct
     * from a false (the channel refused).
     */
    suspend fun writeFileDirect(path: String, bytes: ByteArray): Boolean? = withContext(Dispatchers.IO) {
        if (bytes.size > MAX_SHIZUKU_FILE_BYTES) return@withContext false
        val session = shizukuAccess.verify()?.takeIf { it.canExecute } ?: return@withContext null
        val service = shizukuAccess.helper(session)
        if (service?.supportsDescriptorTransfer() != true) {
            return@withContext writeFileViaRemoteShell(session, path, bytes)
        }
        try {
            val staged = File.createTempFile("shizuku-write-", ".tmp", context.cacheDir)
            try {
                staged.writeBytes(bytes)
                ParcelFileDescriptor.open(staged, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    service.writeFileFromDescriptor(path, descriptor, bytes.size)
                }
            } finally {
                staged.delete()
            }
        } catch (_: Exception) {
            shizukuAccess.invalidateHelper(service)
            // A lost Binder reply does not establish whether the write reached disk.
            false
        }
    }

    private fun IFileService.supportsDescriptorTransfer(): Boolean =
        runCatching { fileTransferVersion() >= 1 }.getOrDefault(false)

    /**
     * The remote-shell write path. A null return means the channel never answered (binder
     * gone, permission missing); false means it answered and refused — the caller reports
     * those differently. The staging file is unlinked in a finally so no shell-owned leftover
     * accumulates in /data/local/tmp.
     */
    private fun writeFileViaRemoteShell(session: ShizukuAccess.Session, path: String, bytes: ByteArray): Boolean? {
        val command = AtomicFileWriter.shellCommand("-", path, AtomicFileWriter.md5Hex(bytes))
        return execShizukuRemoteRaw(session, command, bytes)?.isSuccess
    }

    /**
     * Replaces [path] atomically through the best privileged channel (root, then Shizuku, then the
     * app UID), using the shared [AtomicFileWriter] staging/fsync/owner-mode/rename/read-back rule.
     * The payload is staged in the app cache only where the chosen channel can read that file;
     * the Shizuku remote-shell path streams the bytes over stdin instead.
     */
    suspend fun writeFileAtomically(path: String, bytes: ByteArray): ExecResult = withContext(Dispatchers.IO) {
        if (bytes.size > MAX_USER_FILE_BYTES) {
            return@withContext ExecResult(-1, "", "file too large")
        }
        val expected = AtomicFileWriter.md5Hex(bytes)
        val staged = File.createTempFile("catsmoker-atomic-", ".tmp", context.cacheDir).apply {
            writeBytes(bytes)
        }
        try {
            if (rootAccess.currentShell() == null) {
                if (shizukuAccessState.value.canExecute) {
                    withTimeoutOrNull(ROOT_REFRESH_BOUND_MS) { rootAccess.refresh().await() }
                } else {
                    rootAccess.refresh().await()
                }
            }
            val rootCommand = AtomicFileWriter.shellCommand(staged.absolutePath, path, expected)
            val root = rootAccess.useShell { shell ->
                runCatching {
                    executeInShell(shell, rootCommand, Backend(Transport.DIRECT_ROOT, 0))
                }.getOrNull()
            }
            if (root != null) {
                if (!root.isSuccess) Log.w(TAG, "Atomic root write failed (exit ${root.exitCode}): $path")
                return@withContext root
            }

            val session = shizukuAccess.verify()?.takeIf { it.canExecute }
            if (session != null) {
                val backend = Backend(Transport.SHIZUKU, session.uid)
                val service = shizukuAccess.helper(session)
                if (service?.supportsDescriptorTransfer() == true) {
                    return@withContext try {
                        val ok = ParcelFileDescriptor.open(staged, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            service.writeFileFromDescriptor(path, fd, bytes.size)
                        }
                        if (ok) ExecResult(0, "", "", backend)
                        else ExecResult(1, "", "atomic write failed", backend)
                    } catch (_: Exception) {
                        shizukuAccess.invalidateHelper(service)
                        ExecResult.FAILED.copy(backend = backend)
                    }
                }
                val remote = execShizukuRemoteRaw(
                    session,
                    AtomicFileWriter.shellCommand("-", path, expected),
                    bytes
                )
                return@withContext (remote ?: ExecResult.FAILED).copy(backend = backend)
            }

            val app = runCatching {
                executeInShell(
                    unprivilegedShell(),
                    AtomicFileWriter.shellCommand(staged.absolutePath, path, expected),
                    Backend(Transport.APP, android.os.Process.myUid())
                )
            }.getOrNull() ?: ExecResult.FAILED
            if (!app.isSuccess) Log.w(TAG, "Atomic app-UID write failed (exit ${app.exitCode}): $path")
            app
        } finally {
            staged.delete()
        }
    }

    private suspend fun bindUserService() =
        shizukuAccess.verify()?.takeIf { it.canExecute }?.let { shizukuAccess.helper(it) }

    // ------------------------------------------------------------------ thermal

    /**
     * The thermal service's own temperature objects, read through the binder in-process and
     * re-emitted as the `Temperature{mValue=, mType=, mName=}` lines the dumpsys parser
     * already understands (see [ThermalReflectMapper]).
     *
     * After the reference's `readViaReflection`: `ServiceManager.getService`, the
     * `IThermalService$Stub.asInterface` bridge, then any `*Temperature*` getter with a
     * best-guess arity (0-arg first — the platform's own `getCurrentTemperatures()` takes
     * none — then 1- and 2-arg attempts). Every step is guarded: a missing class, method or
     * service reads as "" so the strategy loop moves on, and foreign objects in the result
     * are skipped by the mapper rather than fabricated into readings.
     */
    private fun readThermalViaReflection(): String {
        return runCatching {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "thermalservice") as? IBinder
                ?: return ""
            val stubClass = Class.forName("android.os.IThermalService\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val service = asInterface.invoke(null, binder) ?: return ""
            val getters = service.javaClass.methods
                .filter {
                    it.name.contains("emperature", ignoreCase = true) &&
                        !it.name.contains("threshold", ignoreCase = true)
                }
                .sortedBy { it.parameterCount }
            for (getter in getters) {
                val result = runCatching {
                    when (getter.parameterCount) {
                        0 -> getter.invoke(service)
                        1 -> getter.invoke(service, 0)
                        2 -> getter.invoke(service, 0, 0)
                        else -> null
                    }
                }.getOrNull() ?: continue
                val items: List<Any?> = when (result) {
                    is Array<*> -> result.toList()
                    is Collection<*> -> result.toList()
                    else -> continue
                }
                val lines = ThermalReflectMapper.mapAll(items)
                if (lines.isNotEmpty()) return lines.joinToString("\n")
            }
            ""
        }.getOrDefault("")
    }

    private enum class ThermalStrategy {
        /**
         * First: the thermal binder read in-process. No shell fork, no sysfs permissions, no
         * privilege — when the service answers, it answers with the HAL's own objects.
         */
        REFLECTION,
        SYSFS_DIRECT, DUMPSYS, SERVICE_SYSFS, SHELL_SYSFS,
        /**
         * Last resort, and deliberately so: the platform's own throttle state with no
         * zone temperatures attached. It answers "is the device throttling" on builds
         * where sysfs and dumpsys both refuse — never a substitute for real sensors.
         */
        POWER_MANAGER_STATUS
    }

    /** Cached winning strategy; reset to null whenever it stops producing readings. */
    @Volatile
    private var resolvedThermalStrategy: ThermalStrategy? = null

    /** Discovered (type, temp) sysfs file pairs, cached after the first successful sweep. */
    @Volatile
    private var sysfsZones: List<Pair<File, File>>? = null

    /**
     * Reads thermal sensors, preferring whichever channel worked last time.
     * Binder reflection comes first because it needs no privileges and no process fork; direct
     * sysfs second for the same reasons minus the service dependency.
     *
     * @return raw text for [com.catsmoker.app.telemetry.parsers.ThermalServiceParser],
     *   or an empty string when no channel produced anything.
     */
    suspend fun readThermal(): String = withContext(Dispatchers.IO) {
        resolvedThermalStrategy?.let { cached ->
            val output = runThermalStrategy(cached)
            if (output.isNotBlank()) return@withContext output
            // The cached path went quiet (SELinux change, HAL restart) — re-resolve next time.
            resolvedThermalStrategy = null
        }

        for (strategy in ThermalStrategy.entries) {
            val output = runThermalStrategy(strategy)
            if (output.isNotBlank()) {
                resolvedThermalStrategy = strategy
                // The only witness to which channel serves this device: dashboard
                // temperatures cannot say whether they came from the binder, sysfs,
                // or dumpsys, and the distinction matters (privilege-free REFLECTION
                // vs shell-dependent fallbacks) when debugging thermal surprises.
                Log.d(TAG, "thermal strategy resolved: $strategy")
                return@withContext output
            }
        }
        ""
    }

    private suspend fun runThermalStrategy(strategy: ThermalStrategy): String = when (strategy) {
        ThermalStrategy.REFLECTION ->
            // Hidden-API enforcement (API 28+) rejects IThermalService$Stub.asInterface for any
            // targetSdk we ship — logcat shows "max-target-o, reflection, denied" — so the attempt
            // can only cost a warning and a Play non-SDK-interface flag. API 27 is the one level
            // where this path was never blocked, and minSdk is 27, so it stays for exactly that.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) readThermalViaReflection() else ""
        ThermalStrategy.SYSFS_DIRECT -> readSysfsDirect()
        ThermalStrategy.DUMPSYS -> if (hasPrivilege()) exec("dumpsys thermalservice") else ""
        ThermalStrategy.SERVICE_SYSFS -> if (isRootAvailable()) {
            // Root can read the zones directly through SHELL_SYSFS; binding the Shizuku helper
            // would spawn a second privileged process for nothing.
            ""
        } else {
            runCatching { bindUserService()?.readSysfsThermal().orEmpty() }.getOrDefault("")
        }
        ThermalStrategy.SHELL_SYSFS -> if (hasPrivilege()) {
            exec(
                "for z in /sys/class/thermal/thermal_zone*; do " +
                    "echo \"\$(cat \$z/type 2>/dev/null):\$(cat \$z/temp 2>/dev/null)\"; done"
            )
        } else {
            ""
        }
        ThermalStrategy.POWER_MANAGER_STATUS -> readPowerManagerStatus()
    }

    /**
     * The platform's throttle state via `PowerManager.getCurrentThermalStatus`
     * (API 29+, no privilege — the same channel DebugOverlay's ThermalDataSource
     * reads, adapted to this pipeline's text contract).
     *
     * Emits only the `Thermal Status:` line the parser already understands, so a
     * status-only reading parses with zero sensors and a real status instead of a
     * fabricated temperature. Out-of-range or unavailable reads as "" so the
     * strategy loop keeps it honest.
     */
    private fun readPowerManagerStatus(): String {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return ""
        return runCatching {
            val pm = context.getSystemService(android.os.PowerManager::class.java) ?: return ""
            val status = pm.currentThermalStatus
            if (status in 0..7) "Thermal Status: $status" else ""
        }.getOrDefault("")
    }

    private fun readSysfsDirect(): String {
        val zones = sysfsZones ?: discoverSysfsZones().also { sysfsZones = it }
        if (zones.isEmpty()) return ""
        val sb = StringBuilder()
        for ((typeFile, tempFile) in zones) {
            val type = runCatching { typeFile.readText().trim() }.getOrNull()?.ifEmpty { null } ?: continue
            val temp = runCatching { tempFile.readText().trim() }.getOrNull()?.ifEmpty { null } ?: continue
            sb.append(type).append(':').append(temp).append('\n')
        }
        if (sb.isEmpty()) sysfsZones = null // Permissions changed; rediscover next call.
        return sb.toString()
    }

    private fun discoverSysfsZones(): List<Pair<File, File>> = try {
        File("/sys/class/thermal")
            .listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") }
            ?.sortedBy { it.name }
            ?.mapNotNull { zone ->
                val type = File(zone, "type")
                val temp = File(zone, "temp")
                if (type.canRead() && temp.canRead()) {
                    val name = runCatching { type.readText().trim().lowercase() }.getOrNull().orEmpty()
                    if (name.contains("trip") || name.contains("threshold") || name.contains("shutdown") ||
                        name.contains("limit") || name.contains("max") || name.contains("critical") ||
                        name.contains("hot") || name.contains("alert") || name.contains("warning") ||
                        name.contains("passive") || name.contains("active") || name.contains("target")
                    ) {
                        null
                    } else {
                        type to temp
                    }
                } else null
            }
            .orEmpty()
    } catch (_: Throwable) {
        emptyList()
    }

    // --------------------------------------------------------------- /proc/stat

    private enum class ProcStatStrategy { DIRECT, ROOT_SHELL, SERVICE, SHELL }

    @Volatile
    private var resolvedProcStatStrategy: ProcStatStrategy? = null

    /**
     * Reads /proc/stat, which SELinux hides from untrusted_app on most Android 10+ builds.
     *
     * Order is cheapest-and-highest-privilege first: a plain read when SELinux allows it, then a
     * root shell, then — only when there is no root — the Shizuku binder, which avoids a fork but
     * costs a helper process.
     *
     * @return the file contents, or an empty string when no channel can reach it.
     */
    suspend fun readProcStat(): String = withContext(Dispatchers.IO) {
        resolvedProcStatStrategy?.let { cached ->
            val output = runProcStatStrategy(cached)
            if (output.isNotBlank()) return@withContext output
            resolvedProcStatStrategy = null
        }

        for (strategy in ProcStatStrategy.entries) {
            val output = runProcStatStrategy(strategy)
            if (output.isNotBlank()) {
                resolvedProcStatStrategy = strategy
                return@withContext output
            }
        }
        ""
    }

    private suspend fun runProcStatStrategy(strategy: ProcStatStrategy): String = when (strategy) {
        ProcStatStrategy.DIRECT -> runCatching { File(PROC_STAT).readText() }.getOrDefault("")
        // exec() routes through root when it is available, so this is the root channel.
        ProcStatStrategy.ROOT_SHELL -> if (isRootAvailable()) execSafe("cat", PROC_STAT) else ""
        ProcStatStrategy.SERVICE -> if (isRootAvailable()) {
            ""
        } else {
            runCatching { bindUserService()?.readProcStat().orEmpty() }.getOrDefault("")
        }
        ProcStatStrategy.SHELL -> if (hasPrivilege()) execSafe("cat", PROC_STAT) else ""
    }

    // ---------------------------------------------------------------- lifecycle

    private companion object {
        const val TAG = "ShellRunner"
        const val PROC_STAT = "/proc/stat"
        const val REMOTE_COMMAND_TIMEOUT_SECONDS = 30L
        const val DRAIN_JOIN_MILLIS = 1000L

        /**
         * How long a command or a pre-flight check waits for root when Shizuku can already
         * execute. Root keeps priority when it answers promptly; it never holds Shizuku hostage
         * for the full `su` prompt timeout.
         */
        const val ROOT_REFRESH_BOUND_MS = 1_500L
        val SHELL_METACHARACTERS = charArrayOf(
            '"', '\'', '$', '`', '\\', '!', '*', '?', '[', ']', '(', ')', '{', '}',
            '|', '&', ';', '<', '>', '~', '#'
        )
    }
}
