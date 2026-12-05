package com.catsmoker.app.integrations.ads

import com.catsmoker.app.BuildConfig

import android.app.Application
import com.startapp.sdk.adsbase.StartAppSDK

/**
 * Full-variant ads bootstrap (Start.io).
 *
 * Same FQN as the playstore variant's [AdsInit]; [CatsmokerApp] calls this
 * without knowing which SDK is on the classpath.
 */
object AdsInit {
    fun init(app: Application) {
        val appId = BuildConfig.STARTIO_APP_ID
        if (appId.isNotEmpty()) {
            // Return ads build a WebView before the user asked for any ad. They are disabled by
            // the manifest flag (com.startapp.sdk.RETURN_ADS_ENABLED); the SDK's runtime switches
            // are deprecated. The ads setting only controls banners the app places itself.
            StartAppSDK.init(app, appId)

            // Demo ID: 205489527
            if (appId == "205489527") {
                StartAppSDK.setTestAdsEnabled(true)
            }
        }
    }
}
