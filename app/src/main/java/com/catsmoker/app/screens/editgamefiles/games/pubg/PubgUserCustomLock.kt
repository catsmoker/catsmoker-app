package com.catsmoker.app.screens.editgamefiles.games.pubg

/**
 * The permission lock that keeps PUBG 4.7.0 from rewriting the `UserCustom.ini` FPS ceiling.
 *
 * Measured on the reference POCO X3 NFC (Android 15, FUSE/storage sandbox): PUBG rewrites
 * `UserCustom.ini` at Lobby exactly like `Active.sav`. A `chmod 0440` issued through `/sdcard`
 * or `/storage/emulated/0` is a silent no-op — the shell exits 0 but the mode stays `0660`. The
 * only mode change FUSE honours is on the lower `/data/media/0/...` path under root, after which
 * the `/sdcard` view reports `0440` and PUBG leaves the file untouched across a full launch to
 * Lobby (its `r.PUBGDeviceFPSVerySmooth=120` survived; `Active.sav` is still rewritten by the
 * game, so the `cmd game` override remains the part that lifts the display above 60 Hz).
 *
 * Because the lock is only real through root on the media path, callers treat it as best-effort
 * and never present a Shizuku/shell `chmod` as having locked anything. Every later write or
 * restore must clear the lock back to [MODE_UNLOCKED] first and re-apply it after a successful
 * high-tier write, otherwise the next push hits a read-only destination.
 */
internal object PubgUserCustomLock {

    /** Same threshold as the GameManager lift: below 90 the game keeps its own 60 Hz ceiling. */
    const val LIFT_FROM_FPS = PubgGameManagerFps.LIFT_FROM_FPS

    /** Owner-read-only mode; PUBG can read its ini but cannot rewrite it. */
    const val MODE_LOCKED = "440"

    /** The mode the game itself creates the file with — owner and group read/write. */
    const val MODE_UNLOCKED = "660"

    private const val EMULATED_ROOT = "/storage/emulated/0/"
    private const val SDCARD_ROOT = "/sdcard/"
    private const val MEDIA_ROOT = "/data/media/0/"

    /** Only tiers at or above 90 FPS need the lock; 60 and below are what the game writes itself. */
    fun shouldLock(fps: Int): Boolean = fps >= LIFT_FROM_FPS

    /** The mode string to `chmod` for a write at [fps]. */
    fun modeFor(fps: Int): String = if (shouldLock(fps)) MODE_LOCKED else MODE_UNLOCKED

    /**
     * Maps an external-storage path to the lower `/data/media/0` path FUSE actually honours
     * `chmod` on, or null when the path is not under shared storage.
     */
    fun mediaPath(path: String): String? = when {
        path.startsWith(EMULATED_ROOT) -> MEDIA_ROOT + path.removePrefix(EMULATED_ROOT)
        path.startsWith(SDCARD_ROOT) -> MEDIA_ROOT + path.removePrefix(SDCARD_ROOT)
        else -> null
    }

    /** True when `stat -c %a` reported [mode], tolerating a leading zero (`0440`) or `\r`. */
    fun reportsMode(reported: String, mode: String): Boolean =
        reported.trim().trimStart('0') == mode.trimStart('0')
}
