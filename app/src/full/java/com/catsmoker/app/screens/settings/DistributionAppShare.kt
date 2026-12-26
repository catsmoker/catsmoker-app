package com.catsmoker.app.screens.settings

import android.content.Context

/**
 * Full (GitHub) build: "Share App" shares the installed APK file ([AppApkSharer]).
 *
 * Same-FQN seam as the playstore adapter, which shares the Play listing URL instead. The
 * APK-file sharing implementation itself is full-only and not compiled into the Play build.
 */
internal object DistributionAppShare {
    suspend fun share(context: Context, chooserTitle: String): ApkShareOutcome =
        AppApkSharer.share(context, chooserTitle)
}
