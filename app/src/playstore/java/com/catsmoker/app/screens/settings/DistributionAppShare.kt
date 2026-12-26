package com.catsmoker.app.screens.settings

import android.content.Context
import android.content.Intent
import android.util.Log
import com.catsmoker.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Play Store build: "Share App" shares the Google Play listing URL, never an APK file.
 *
 * Same-FQN seam as the full adapter. This build is distributed through Google Play, so the
 * Play listing is the installable place to send people to; the APK-file sharing code
 * ([AppApkSharer]) is full-only and not compiled here.
 */
internal object DistributionAppShare {
    private const val TAG = "DistributionAppShare"

    suspend fun share(context: Context, chooserTitle: String): ApkShareOutcome {
        val listing = "https://play.google.com/store/apps/details?id=${BuildConfig.APPLICATION_ID}"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, listing)
            putExtra(Intent.EXTRA_SUBJECT, chooserTitle)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return withContext(Dispatchers.Main) {
            runCatching {
                context.startActivity(
                    Intent.createChooser(send, chooserTitle).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.fold(
                onSuccess = { ApkShareOutcome.Shared(splitApks = false) },
                onFailure = { e ->
                    Log.w(TAG, "No app to share the Play listing with", e)
                    ApkShareOutcome.Failed
                }
            )
        }
    }
}
