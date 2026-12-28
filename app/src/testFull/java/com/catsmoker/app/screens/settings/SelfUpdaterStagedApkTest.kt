package com.catsmoker.app.screens.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full-only: the staged update APK must survive Android's "install unknown apps" trip.
 *
 * The installer permission is not held by default, so the common first update ends at Settings,
 * not at the installer. The old flow deleted the just-downloaded (and signature-verified) APK in
 * its `finally` block on that path, which forced a full re-download once the permission was
 * granted.
 */
class SelfUpdaterStagedApkTest {

    @Test
    fun apkIsKeptWhileTheUserGrantsTheInstallerPermission() {
        assertTrue(SelfUpdater.keepStagedApk(SelfUpdater.InstallOutcome.NEEDS_INSTALL_PERMISSION))
    }

    @Test
    fun apkIsKeptOnceHandedToTheInstaller() {
        // The package installer reads the file through our FileProvider after the hand-off, so it
        // has to stay on disk until the hand-over is done.
        assertTrue(SelfUpdater.keepStagedApk(SelfUpdater.InstallOutcome.HANDED_TO_INSTALLER))
    }

    @Test
    fun onlyAHardFailureDeletesTheDownload() {
        assertFalse(SelfUpdater.keepStagedApk(SelfUpdater.InstallOutcome.FAILED))
    }
}
