package com.catsmoker.app.platform.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Diagnosis rules for a failed `su` request.
 *
 * These branches are the difference between "install root" and "Magisk already has CatSmoker set
 * to Deny" — the second one is what a silent refusal means, and the app used to print the same
 * sentence for both.
 */
class RootResultClassifierTest {

    private val magisk = RootManager("com.topjohnwu.magisk", "Magisk", launchable = true)

    private fun obs(
        binaryPath: String? = "/system/bin/su",
        manager: RootManager? = magisk,
        elapsedMs: Long = 120,
        started: Boolean = true,
        exitCode: Int? = 1,
        stdout: String = "",
        stderr: String = "",
        exceptionName: String? = null,
        exceptionMessage: String? = null
    ) = RootProbeObservation(
        binaryPath = binaryPath,
        manager = manager,
        elapsedMs = elapsedMs,
        timeoutSeconds = 20,
        started = started,
        exitCode = exitCode,
        stdout = stdout,
        stderr = stderr,
        exceptionName = exceptionName,
        exceptionMessage = exceptionMessage
    )

    @Test
    fun uidZeroIsAGrant() {
        val result = RootResultClassifier.classify(obs(exitCode = 0, stdout = "0\n"))
        assertTrue(result is RootRequestResult.Granted)
        assertEquals("/system/bin/su", (result as RootRequestResult.Granted).binaryPath)
    }

    @Test
    fun noBinaryAndNoManagerIsNoBinary() {
        val result = RootResultClassifier.classify(
            obs(binaryPath = null, manager = null, started = false, exitCode = null,
                exceptionName = "java.io.IOException", exceptionMessage = "Cannot run program \"su\"")
        )
        assertEquals(RootRequestResult.NoBinary, result)
    }

    @Test
    fun installedManagerWithoutSuIsNamedExplicitly() {
        val result = RootResultClassifier.classify(
            obs(binaryPath = null, manager = magisk, started = false, exitCode = null,
                exceptionName = "java.io.IOException", exceptionMessage = "error=13, Permission denied")
        )
        assertTrue(result is RootRequestResult.ManagerInstalledNoSu)
        assertEquals(magisk, (result as RootRequestResult.ManagerInstalledNoSu).manager)
    }

    @Test
    fun fastCleanRefusalIsDeniedByManager() {
        // Magisk answering a stored Deny rule: su starts and exits 1 at once, no prompt shown.
        val result = RootResultClassifier.classify(
            obs(elapsedMs = 90, exitCode = 1, stderr = "Permission denied")
        )
        assertTrue(result is RootRequestResult.DeniedByManager)
        val denied = result as RootRequestResult.DeniedByManager
        assertEquals(1, denied.exitCode)
        assertEquals(90L, denied.elapsedMs)
        assertEquals("Permission denied", denied.stderr)
        assertEquals(magisk, denied.manager)
    }

    @Test
    fun refusalWithoutStderrStillCarriesTheManager() {
        val result = RootResultClassifier.classify(obs(elapsedMs = 40, exitCode = 1, stderr = "  \n"))
        assertTrue(result is RootRequestResult.DeniedByManager)
        assertEquals(null, (result as RootRequestResult.DeniedByManager).stderr)
    }

    @Test
    fun noExitWithinTheTimeoutIsATimeout() {
        // The prompt never got an answer: the process is still alive when the wait expires.
        val result = RootResultClassifier.classify(
            obs(elapsedMs = 20_000, exitCode = null, started = true)
        )
        assertTrue(result is RootRequestResult.TimedOut)
        val timedOut = result as RootRequestResult.TimedOut
        assertEquals(20L, timedOut.timeoutSeconds)
        assertEquals("/system/bin/su", timedOut.binaryPath)
        assertEquals(magisk, timedOut.manager)
    }

    @Test
    fun suReturningAnotherUidIsNotAGrant() {
        val result = RootResultClassifier.classify(
            obs(exitCode = 0, stdout = "2000\n")
        )
        assertTrue(result is RootRequestResult.NotRootUid)
        assertEquals("2000", (result as RootRequestResult.NotRootUid).actualOutput)
    }

    @Test
    fun execFailedAfterResolvingTheBinaryIsAShellError() {
        val result = RootResultClassifier.classify(
            obs(exitCode = 127, stderr = "su: not found")
        )
        assertTrue(result is RootRequestResult.ShellError)
        assertFalse(result.isGranted)
    }

    @Test
    fun exceptionAfterStartIsReportedAsAShellError() {
        val result = RootResultClassifier.classify(
            obs(started = true, exitCode = null, exceptionName = "java.io.IOException",
                exceptionMessage = "Broken pipe")
        )
        assertTrue(result is RootRequestResult.ShellError)
        val error = result as RootRequestResult.ShellError
        assertEquals("java.io.IOException", error.exceptionName)
        assertEquals("Broken pipe", error.message)
    }

    @Test
    fun shellErrorWithoutBinaryOrManagerDegradesToNoBinary() {
        val result = RootResultClassifier.classify(
            obs(binaryPath = null, manager = null, started = false, exitCode = null,
                exceptionName = "java.io.IOException", exceptionMessage = "Cannot run program")
        )
        assertEquals(RootRequestResult.NoBinary, result)
    }

    @Test
    fun onlyGrantedCountsAsGranted() {
        assertTrue(RootRequestResult.Granted("/system/bin/su", magisk).isGranted)
        assertFalse(RootRequestResult.NoBinary.isGranted)
        assertFalse(RootRequestResult.ManagerInstalledNoSu(magisk).isGranted)
        assertFalse(RootRequestResult.DeniedByManager("su", 1, null, 10, magisk).isGranted)
        assertFalse(RootRequestResult.TimedOut("su", 20, magisk).isGranted)
        assertFalse(RootRequestResult.NotRootUid("su", "2000").isGranted)
        assertFalse(RootRequestResult.ShellError("su", "IOException", null, magisk).isGranted)
    }

    @Test
    fun firstUidReadsOnlyTheNumericLine() {
        assertEquals(0, RootResultClassifier.firstUid("0\n"))
        assertEquals(0, RootResultClassifier.firstUid("noise\n0\nmore"))
        assertEquals(10123, RootResultClassifier.firstUid("10123"))
        assertEquals(null, RootResultClassifier.firstUid("Permission denied"))
        assertEquals(null, RootResultClassifier.firstUid(""))
    }
}
