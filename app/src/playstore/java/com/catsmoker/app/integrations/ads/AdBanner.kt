package com.catsmoker.app.integrations.ads

import com.catsmoker.app.BuildConfig

import android.util.Log
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

/**
 * Play Store-variant banner (AdMob).
 *
 * Same FQN/signature as the full variant's [AdBanner] (Start.io): shared screens call `AdBanner()`
 * once and each variant links its own SDK body. The [AdPlacement] picks the AdMob unit for the
 * slot, so impressions, eCPM and match rate stay separable per placement in the AdMob console.
 *
 * The slot is reserved at the banner's own height and kept whether or not an ad arrives: a
 * successful ad must not shift the content down, and a no-fill (offline, blocked DNS, empty
 * inventory) must not hand the height back to the rows above, whose buttons would stretch to fill
 * it and resize again when a retry succeeds. An empty band is the intended outcome. Callers
 * additionally gate on `ads_enabled`, which drops the slot entirely.
 *
 * A failed request is retried with backoff ([BannerRetryState]): one unlucky no-fill used to hide
 * the banner for the rest of the session, which on a new app is the normal reply rather than an
 * exceptional one.
 *
 * A throwing SDK call degrades to the same collapse: the [AdView] factory is guarded so an SDK-side
 * failure (bad WebView, R8-shrunk SDK types, missing application ID) hides the slot instead of
 * crashing the host activity — the banner must never take the app down.
 */
@Composable
fun AdBanner(
    modifier: Modifier = Modifier,
    placement: AdPlacement = AdPlacement.HOME_PORTRAIT
) {
    AdBannerForUnit(adUnitId = placement.adUnitId(), modifier = modifier)
}

@Composable
internal fun AdBannerForUnit(
    adUnitId: String,
    modifier: Modifier = Modifier,
    inline: Boolean = false
) {
    if (LocalInspectionMode.current) return
    val consentReady by AdConsentManager.canLoad.collectAsStateWithLifecycle()
    if (!consentReady) return

    if (adUnitId.isEmpty()) return

    val retry = rememberBannerRetry()
    val context = LocalContext.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthDp = maxWidth.value.toInt()
        if (widthDp <= 0) return@BoxWithConstraints
        val adSize = try {
            if (inline) AdSize.getInlineAdaptiveBannerAdSize(widthDp, INLINE_BANNER_MAX_HEIGHT_DP)
            else AdSize.getLargeAnchoredAdaptiveBannerAdSize(context, widthDp)
        } catch (_: Exception) {
            null
        }

        // The adaptive height when the SDK can compute one for this width, the standard 50dp band
        // otherwise, so the slot is the same size before, during and after a request.
        val slotHeightDp =
            if (inline) INLINE_BANNER_MAX_HEIGHT_DP
            else adSize?.height ?: STANDARD_BANNER_HEIGHT_DP

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(slotHeightDp.dp)
        ) {
            // Nothing is drawn while a retry waits or once the budget is gone; the band stays.
            if (adSize != null && !retry.gaveUp && !retry.pending) {
                key(widthDp, adUnitId, retry.attempt) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(slotHeightDp.dp),
                        factory = { ctx ->
                            try {
                                AdView(ctx).apply {
                                    setAdSize(adSize)
                                    setAdUnitId(adUnitId)
                                    adListener = object : AdListener() {
                                        override fun onAdLoaded() {
                                            // Without this line "an ad arrived" is
                                            // indistinguishable from "no request was made" in
                                            // logcat, which is what made the no-fill
                                            // investigation slow.
                                            Log.d(TAG, "banner loaded")
                                            retry.onLoaded()
                                        }

                                        override fun onAdFailedToLoad(error: LoadAdError) {
                                            // The SDK logs only the numeric code, and "3" is the
                                            // same symptom for an unverified app, a unit that
                                            // belongs to a different AdMob app and an honest
                                            // no-fill. The domain and message are what tell those
                                            // apart in a bug report.
                                            Log.d(
                                                TAG,
                                                "banner failed: code=${error.code} " +
                                                    "domain=${error.domain} " +
                                                    "message=${error.message} responseId=" +
                                                    error.responseInfo?.responseId
                                            )
                                            retry.onFailed()
                                        }
                                    }
                                    Log.d(
                                        TAG,
                                        "loading unit=$adUnitId size=${adSize.width}x${adSize.height}"
                                    )
                                    loadAd(AdRequest.Builder().build())
                                }
                            } catch (_: Exception) {
                                // SDK blew up while building the view: no ad, band stays.
                                retry.onFailed()
                                View(ctx)
                            }
                        },
                        onRelease = { (it as? AdView)?.destroy() }
                    )
                }
            }
        }
    }
}

/**
 * The single table from placement to AdMob unit. Every banner in this variant — Home, Gaming Tools,
 * About — resolves its unit here, so adding a placement is one case and no call site picks an ID.
 *
 * A Home placement whose key is unset in `local.properties` inherits [BuildConfig.ADMOB_BANNER_ID]
 * in Gradle rather than at runtime: the fallback keeps an existing config valid, and a placement
 * that earns differently gets its own unit by adding the key, not by editing this file.
 */
internal fun AdPlacement.adUnitId(): String = when (this) {
    AdPlacement.HOME_PORTRAIT -> BuildConfig.ADMOB_HOME_PORTRAIT_BANNER_ID
    AdPlacement.HOME_EXPANDED -> BuildConfig.ADMOB_HOME_EXPANDED_BANNER_ID
    AdPlacement.HOME_LANDSCAPE -> BuildConfig.ADMOB_HOME_LANDSCAPE_BANNER_ID
    AdPlacement.GAMING_TOOLS -> BuildConfig.ADMOB_GAMING_TOOLS_BANNER_ID
    AdPlacement.ABOUT -> BuildConfig.ADMOB_ABOUT_BANNER_ID
    // Full-only screen: no Play build renders this slot, so the default unit is enough.
    AdPlacement.SPOOF_DEVICE -> BuildConfig.ADMOB_BANNER_ID
}

private const val TAG = "AdBanner"
private const val INLINE_BANNER_MAX_HEIGHT_DP = 90

/** The standard 320x50 band, used when the adaptive size cannot be computed for this width. */
private const val STANDARD_BANNER_HEIGHT_DP = 50
