package com.catsmoker.app.screens.gaming.automation

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.catsmoker.app.format.ignoreFailure

@Singleton
class AutomationAccess @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("game_automation_access", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(token() != null)
    val enabled = _enabled.asStateFlow()
    fun token(): String? = prefs.getString("token", null)
    fun accepts(token: String?): Boolean = AutomationProtocol.authorized(token(), token)
    fun enable() {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        // commit(), not apply(): the switch reads ON the moment this returns, so the token has to be
        // on disk by then. An async apply() can be dropped with the process, which left the panel
        // showing "Automation enabled" over a key that was never written to
        // game_automation_access.xml — and the next process start correctly said disabled again.
        val written = prefs.edit().apply { putString("token", token) }.commit()
        _enabled.value = written
        Log.i(TAG, "automation token ${if (written) "written" else "NOT written"} (${token.length} chars)")
    }
    fun revoke() {
        val cleared = prefs.edit().apply { remove("token") }.commit()
        _enabled.value = false
        Log.i(TAG, "automation token revoked (commit=$cleared)")
        GameAutomationReceiver.cancelContinuation(context)
        // Token removal remains effective even if an OEM launcher rejects shortcut maintenance.
        ignoreFailure {
            val shortcuts = context.getSystemService(android.content.pm.ShortcutManager::class.java)
            shortcuts.disableShortcuts(shortcuts.pinnedShortcuts.map { it.id }.filter { it.startsWith("gaming:") })
        }
    }

    private companion object {
        const val TAG = "AutomationAccess"
    }
}
