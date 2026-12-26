package com.catsmoker.app.screens.settings

/**
 * What a "Share App" attempt did, so the screen reports exactly one message.
 *
 * Shared by both distribution adapters: the full build shares the installed APK file
 * ([AppApkSharer], full-only) while the Play build shares the Google Play listing URL
 * ([DistributionAppShare], playstore-only).
 */
internal sealed interface ApkShareOutcome {

    /**
     * The chooser was opened. [splitApks] is true when the installed build is split (an App
     * Bundle or per-ABI install): the shared file is the base APK only, so it may not
     * install on its own — the caller says so instead of letting the receiver find out.
     * The Play build always passes false: it shares a link, not a file.
     */
    data class Shared(val splitApks: Boolean) : ApkShareOutcome

    /** Copy, FileProvider lookup or `startActivity` failed; nothing was shared. */
    data object Failed : ApkShareOutcome
}
