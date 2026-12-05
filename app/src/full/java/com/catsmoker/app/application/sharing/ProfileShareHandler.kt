package com.catsmoker.app.application.sharing

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.catsmoker.app.screens.spoofing.components.SpoofProfileImportInbox
import com.catsmoker.app.screens.spoofing.components.SpoofProfileImportReader
import com.catsmoker.app.screens.spoofing.components.SpoofProfileSharing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-variant incoming device-profile share handler.
 *
 * Same FQN as the playstore no-op: [MainActivity] delegates ACTION_SEND /
 * ACTION_VIEW intents here without referencing spoof classes directly.
 *
 * Guarded by the `catsmoker-device-profile` marker so the broad SEND filter
 * never hijacks unrelated shares — anything else is ignored silently. Content
 * is capped well below the binder limit; the inbox holds the parsed result, never a Uri,
 * so a dead granting process cannot break the later import.
 */
object ProfileShareHandler {
    fun handleIntent(activity: ComponentActivity, intent: Intent?) {
        intent ?: return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_VIEW) return
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = when (action) {
                        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                            ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                                ?.let { readProfileUri(activity, it) }
                        else -> intent.data?.let { readProfileUri(activity, it) }
                    }
                    text?.takeIf {
                        it.length <= SpoofProfileImportReader.MAX_BYTES &&
                            SpoofProfileSharing.DOCUMENT_TYPE in it &&
                            it.toByteArray(Charsets.UTF_8).size <= SpoofProfileImportReader.MAX_BYTES
                    }?.let(SpoofProfileSharing::parseImportJson)
                }.getOrNull()
            }
            if (result != null) SpoofProfileImportInbox.offer(result)
        }
    }

    private fun readProfileUri(activity: ComponentActivity, uri: Uri): String? =
        activity.contentResolver.openInputStream(uri)?.use { stream ->
            SpoofProfileImportReader.readText(stream)
        }
}
