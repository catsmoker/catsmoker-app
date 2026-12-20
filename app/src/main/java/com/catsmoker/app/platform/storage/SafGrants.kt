package com.catsmoker.app.platform.storage

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Persisted SAF grants, checked against the OS's own record rather than the prefs string.
 *
 * A tree URI written to SharedPreferences is only a memory of a picker result: the grant can be
 * revoked from system settings, dropped by the provider, or never persisted in the first place
 * (some providers accept a pick but refuse persistable permissions). Every gate asks
 * [hasPersisted] before treating the stored URI as usable, and [takePersisted] confirms the grant
 * was really recorded before reporting success.
 */
object SafGrants {
    fun hasPersisted(context: Context, uri: Uri, requireWrite: Boolean = false): Boolean =
        try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && (!requireWrite || it.isWritePermission)
            }
        } catch (_: Exception) {
            false
        }

    fun takePersisted(context: Context, uri: Uri, requireWrite: Boolean = true): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (requireWrite) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        return try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            hasPersisted(context, uri, requireWrite)
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }
}
