package com.catsmoker.app.screens.gaming.mode

import android.content.SharedPreferences

/** Recovery callers need the disk-write result before changing system state. */
internal inline fun SharedPreferences.commitRecoveryRecord(
    update: SharedPreferences.Editor.() -> Unit
): Boolean {
    val editor = edit()
    editor.update()
    return editor.commit()
}
