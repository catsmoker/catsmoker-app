package com.catsmoker.app.platform.shell

/** A root manager app found on the device, with the name its own UI uses. */
data class RootManager(
    val packageName: String,
    val label: String,
    /** Whether a launcher activity exists, so a button can open it. */
    val launchable: Boolean
)

/**
 * The exact outcome of one root request — what the user needs to see when a Magisk / KernelSU /
 * APatch prompt did not produce a grant, and what a bug report needs to tell the cases apart.
 *
 * Every member names a different side of the failure, because "Root was not granted. Check the
 * prompt or your root manager" was one sentence for seven unrelated causes:
 * - [Granted] — `su` answered with UID 0.
 * - [NoBinary] — no executable `su` on the device and no root manager installed; nothing to ask.
 * - [ManagerInstalledNoSu] — a root manager app is installed but `su` is unreachable (hidden in
 *   KernelSU/APatch, or the app has no shell access in that manager).
 * - [DeniedByManager] — `su` started and was refused, usually without showing a prompt. The
 *   manager already holds a **Deny** rule for CatSmoker, or its popups/notifications are muted.
 * - [TimedOut] — `su` started and never answered; the prompt is suppressed/blocked or the daemon
 *   is unresponsive.
 * - [NotRootUid] — `su` ran but returned another UID (a wrapper script, or a manager in a mode
 *   that hands out a non-root shell).
 * - [ShellError] — the request itself failed (exec error, libsu failure). The CatSmoker side.
 */
sealed interface RootRequestResult {
    data class Granted(val binaryPath: String?, val manager: RootManager?) : RootRequestResult

    data object NoBinary : RootRequestResult

    data class ManagerInstalledNoSu(val manager: RootManager) : RootRequestResult

    data class DeniedByManager(
        val binaryPath: String,
        val exitCode: Int?,
        val stderr: String?,
        val elapsedMs: Long,
        val manager: RootManager?
    ) : RootRequestResult

    data class TimedOut(
        val binaryPath: String,
        val timeoutSeconds: Long,
        val manager: RootManager?
    ) : RootRequestResult

    data class NotRootUid(val binaryPath: String, val actualOutput: String) : RootRequestResult

    data class ShellError(
        val binaryPath: String?,
        val exceptionName: String,
        val message: String?,
        val manager: RootManager?
    ) : RootRequestResult

    /** True only for [Granted]; the rest all mean "no usable root shell". */
    val isGranted: Boolean get() = this is Granted
}

/**
 * What one `su` invocation actually did, before any interpretation.
 *
 * Kept as plain data (no Android types, no libsu types) so the classification below is a pure
 * function with unit tests instead of guesswork.
 */
data class RootProbeObservation(
    /** Absolute `su` path when one was resolved; null when only a PATH lookup was attempted. */
    val binaryPath: String?,
    val manager: RootManager?,
    /** Wall time spent on the `su` invocation, prompt included. */
    val elapsedMs: Long,
    val timeoutSeconds: Long,
    /** True when the process was actually launched. */
    val started: Boolean,
    /** Process exit code, or null when it never exited (timed out / never started). */
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    /** Exception that prevented or ended the launch, when there was one. */
    val exceptionName: String? = null,
    val exceptionMessage: String? = null
)

/**
 * Turns one raw `su` observation into the user-facing [RootRequestResult].
 *
 * Pure: the rules are the whole diagnosis, so they are unit-tested for every branch.
 */
object RootResultClassifier {

    /** A refusal that returns faster than this never waited for a person to tap Allow. */
    const val FAST_REFUSAL_MS = 1500L

    fun classify(obs: RootProbeObservation): RootRequestResult {
        val manager = obs.manager
        val binary = obs.binaryPath

        // Never launched: the exec itself failed. Which failure depends on what is on the device.
        if (!obs.started || obs.exceptionName != null && obs.exitCode == null && obs.stdout.isBlank()) {
            if (obs.exceptionName != null) {
                return when {
                    binary == null && manager == null -> RootRequestResult.NoBinary
                    binary == null && manager != null -> RootRequestResult.ManagerInstalledNoSu(manager)
                    else -> RootRequestResult.ShellError(binary, obs.exceptionName, obs.exceptionMessage, manager)
                }
            }
            return if (binary == null && manager == null) RootRequestResult.NoBinary
            else RootRequestResult.ShellError(binary, "NoProcess", obs.exceptionMessage, manager)
        }

        // Started and never exited: the prompt is waiting for an answer that never came, or the
        // daemon did not respond.
        val exitCode = obs.exitCode
        if (exitCode == null) {
            return RootRequestResult.TimedOut(
                binaryPath = binary ?: "su",
                timeoutSeconds = obs.timeoutSeconds,
                manager = manager
            )
        }

        val uid = firstUid(obs.stdout)
        if (uid == 0) return RootRequestResult.Granted(binary, manager)

        val combined = (obs.stdout + "\n" + obs.stderr).trim()
        // "su: not found" / "inaccessible or not found" is the OS refusing to exec, not a manager
        // decision: keep it out of the Deny diagnosis.
        if (exitCode == 127 || isExecFailure(combined)) {
            return if (binary == null && manager == null) {
                RootRequestResult.NoBinary
            } else if (manager != null && binary == null) {
                RootRequestResult.ManagerInstalledNoSu(manager)
            } else {
                RootRequestResult.ShellError(binary, "ExecFailed", combined.ifEmpty { null }, manager)
            }
        }

        if (uid != null && uid != 0) {
            return RootRequestResult.NotRootUid(binaryPath = binary ?: "su", actualOutput = combined)
        }

        // A clean exit that never produced a UID: the manager refused. Fast refusals are the
        // signature of a stored Deny rule (no prompt was ever shown).
        return RootRequestResult.DeniedByManager(
            binaryPath = binary ?: "su",
            exitCode = exitCode,
            stderr = obs.stderr.trim().ifEmpty { null },
            elapsedMs = obs.elapsedMs,
            manager = manager
        )
    }

    /** The first numeric UID printed by `id -u`, or null when the output carries none. */
    fun firstUid(stdout: String): Int? = stdout.lineSequence()
        .map { it.trim() }
        .firstOrNull { line -> line.isNotEmpty() && line.length <= 5 && line.all(Char::isDigit) }
        ?.toIntOrNull()

    private fun isExecFailure(text: String): Boolean {
        if (text.isEmpty()) return false
        return text.contains("not found", ignoreCase = true) ||
            text.contains("inaccessible", ignoreCase = true) ||
            text.contains("no such file", ignoreCase = true)
    }

    /** True when the refusal came back too quickly to have waited for a person. */
    fun isFastRefusal(obs: RootProbeObservation): Boolean = obs.elapsedMs in 1..FAST_REFUSAL_MS
}
