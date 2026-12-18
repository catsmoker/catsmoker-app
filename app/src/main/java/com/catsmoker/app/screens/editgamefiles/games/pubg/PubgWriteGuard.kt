package com.catsmoker.app.screens.editgamefiles.games.pubg

import java.security.MessageDigest
import java.util.Locale

/**
 * Ties a measured preview to the exact bytes it was measured against.
 *
 * A preview is generated from the file the device held at that moment, but the write happens
 * after the user has read the counts and picked a delivery channel. In between, the game itself
 * can rewrite the file: PUBG writes `Active.sav` when a match ends and `UserCustom.ini` when the
 * player changes a setting. A push then lands a plan computed for one file onto a different one -
 * the counts said 23 removed, the file now has 60 entries, and nobody confirmed that.
 *
 * The fingerprint is a size plus a SHA-256 of the whole file, taken at preview time and re-taken
 * immediately before the write. The two delivery paths that re-read the target themselves (root /
 * Shizuku, and SAF) both check it, so no channel can apply a plan against bytes the preview never
 * saw. A mismatch aborts, re-reads, re-measures and asks again.
 *
 * Nothing here decides *what* to write: [ProfilePushPlan] still owns that. This only answers
 * "is the file I am about to overwrite still the file I described?".
 */
object PubgWriteGuard {

    /** Content identity of one file, independent of where it lives. */
    data class Fingerprint(val size: Int, val sha256: String)

    /**
     * A preview's claim about a target: this package's file of this name held these bytes.
     *
     * The name, not the path, is what a delivery channel can prove: root and Shizuku reach the
     * absolute path, SAF reaches whatever folder the user picked, and both end at the same file
     * name. Comparing names lets both channels use one rule.
     */
    data class Guard(
        val packageName: String,
        val targetName: String,
        val fingerprint: Fingerprint
    )

    fun of(bytes: ByteArray): Fingerprint {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Fingerprint(
            size = bytes.size,
            sha256 = digest.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
        )
    }

    /** The guard a preview of [source] would leave behind; null when there was no file to measure. */
    fun guardOf(packageName: String, targetName: String, source: ByteArray?): Guard? =
        source?.takeIf { it.isNotEmpty() }?.let { Guard(packageName, targetName, of(it)) }

    /**
     * True when the file about to be written is not the file the preview measured.
     *
     * Unknown inputs are not stale: no preview, no channel answer, or a guard for another target
     * leaves the existing behaviour (the write path refuses or proceeds on its own rules) intact
     * rather than inventing a mismatch it cannot prove.
     */
    fun isStale(
        guard: Guard?,
        packageName: String,
        targetName: String,
        current: ByteArray?
    ): Boolean {
        if (guard == null || current == null || current.isEmpty()) return false
        if (guard.packageName != packageName || guard.targetName != targetName) return false
        return guard.fingerprint != of(current)
    }
}
