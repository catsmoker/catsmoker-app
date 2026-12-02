package com.catsmoker.app.platform.storage

import android.content.Context
import android.content.Intent

/** No all-files permission query or settings route is compiled into Play. */
object StorageAccess {
    val modernAccessOp: String? get() = null

    fun hasModernAccess(): Boolean = false
    fun settingsIntent(context: Context): Intent? = null
}
