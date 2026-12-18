package com.catsmoker.app.screens.gaming.cleaning

import java.io.File

/**
 * The Full edition's storage boundary for the cleaner.
 *
 * The sideload edition owns the privileged path deliberately: `Android/data` and `Android/obb` are
 * where games keep the caches and leftover ad SDK folders worth reclaiming, and neither is reachable
 * from a normal app's file APIs on Android 11+. Everything here reports the capability as present;
 * the scan still needs root or Shizuku to use it, and says so when neither is available.
 *
 * Kept as a same-FQN pair with `src/playstore/…/CleanerEdition`.
 */
object CleanerEdition {

    /** True: the Full edition may sweep other apps' private storage through the privileged shell. */
    val supportsProtectedStorage: Boolean = true

    /**
     * True for every path.
     *
     * The Full edition does not narrow the walk: whether a given path can actually be read is
     * decided by the privileged channel at scan time, and a path it cannot reach is reported as a
     * limitation rather than silently excluded here.
     */
    fun canScan(rootPath: String, file: File): Boolean = true

    /** False for every path: nothing is out of bounds for this edition's delete pass. */
    fun isProtectedPath(path: String): Boolean = false
}
