package com.catsmoker.app.application.startup

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Tracks the previously launched app version to detect updates.
 * Uses SharedPreferences for persistence.
 */
object AppVersionTracker {

    private const val PREFS_NAME = "app_prefs"
    private const val KEY_LAST_VERSION_CODE = "last_version_code"
    private const val KEY_LAST_VERSION_NAME = "last_version_name"
    private const val KEY_FIRST_RUN_COMPLETED = "first_run_completed"

    /**
     * Checks if this is the first run after an update (not a fresh install).
     * Returns the previous version name if an update was detected, null otherwise.
     *
     * The new version is deliberately NOT recorded here: it is recorded only by
     * [markVersionAcknowledged] after the user closes What's New. That keeps the check
     * idempotent across Activity recreation (rotation/process death) until the dialog is
     * actually dismissed, instead of losing it on the first recomposition.
     */
    fun checkForUpdate(context: Context, currentVersionCode: Int, currentVersionName: String): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val storedCode = prefs.getInt(KEY_LAST_VERSION_CODE, -1)
        val storedName = prefs.getString(KEY_LAST_VERSION_NAME, null)
        val firstRunCompleted = prefs.getBoolean(KEY_FIRST_RUN_COMPLETED, false)

        if (!firstRunCompleted) {
            if (storedCode == -1 && storedName == null) {
                // Fresh install: remember the baseline and never show What's New for it.
                prefs.edit {
                    putBoolean(KEY_FIRST_RUN_COMPLETED, true)
                    putInt(KEY_LAST_VERSION_CODE, currentVersionCode)
                    putString(KEY_LAST_VERSION_NAME, currentVersionName)
                }
                return null
            }
            // Pre-existing install from before the marker existed: complete the marker
            // without overwriting the stored baseline, then classify it as an update below.
            prefs.edit { putBoolean(KEY_FIRST_RUN_COMPLETED, true) }
        }

        // Missing/corrupt baseline after first-run completion: treat as a fresh baseline.
        if (storedCode == -1 && storedName == null) {
            prefs.edit {
                putInt(KEY_LAST_VERSION_CODE, currentVersionCode)
                putString(KEY_LAST_VERSION_NAME, currentVersionName)
            }
            return null
        }

        // If version code differs, it's an update. Leave the stored baseline at the previous
        // version until the dialog is acknowledged so recreation checks the update again.
        if (storedCode != currentVersionCode) {
            return storedName ?: ""
        }

        return null
    }

    /**
     * Marks the current version as acknowledged (for What's New dialog).
     * Called when the dialog is dismissed, or immediately when the update has no notes to show.
     */
    fun markVersionAcknowledged(context: Context, currentVersionCode: Int, currentVersionName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_FIRST_RUN_COMPLETED, true)
            putInt(KEY_LAST_VERSION_CODE, currentVersionCode)
            putString(KEY_LAST_VERSION_NAME, currentVersionName)
        }
    }

    /**
     * Resets the tracker (for testing).
     */
    fun reset(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            remove(KEY_LAST_VERSION_CODE)
            remove(KEY_LAST_VERSION_NAME)
            remove(KEY_FIRST_RUN_COMPLETED)
        }
    }
}
