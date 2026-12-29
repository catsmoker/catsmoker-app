package com.catsmoker.app.integrations.ads

import android.view.View
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener

/**
 * Full-variant banner (Start.io).
 *
 * Same FQN/signature as the playstore variant's [AdBanner] (AdMob): shared
 * screens call `AdBanner()` once and each variant links its own SDK body. The
 * [AdPlacement] is accepted but unused — Start.io has no per-unit reporting, so
 * every slot draws on the one app ID.
 */
@Composable
fun AdBanner(
    modifier: Modifier = Modifier,
    placement: AdPlacement = AdPlacement.HOME_PORTRAIT
) {
    if (LocalInspectionMode.current) return

    // Container size, not the configuration screen width: on foldables and in multi-window
    // the activity window is narrower than the screen, and the configuration value goes stale.
    val containerWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val bannerHeightDp = if (containerWidth.value >= 600) 90 else 50

    // The slot is reserved up front so a successful ad never shifts content, and it collapses
    // while an ad is missing (blocking DNS, offline, no fill) so the gap does not hang around.
    // A failure is retried with backoff instead of ending the session: see BannerRetryState.
    val retry = rememberBannerRetry()
    if (retry.gaveUp) return
    if (retry.pending) return

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val width = maxWidth.value.toInt()

        // Use key to recreate the banner if width or height changes
        key(width, bannerHeightDp, retry.attempt) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bannerHeightDp.dp),
                factory = { context ->
                    val listener = object : BannerListener {
                        override fun onReceiveAd(view: View?) = retry.onLoaded()
                        override fun onFailedToReceiveAd(view: View?) = retry.onFailed()
                        override fun onImpression(view: View?) {}
                        override fun onClick(view: View?) {}
                    }
                    // Start.io 6.0.0 dropped the Banner(Context, BannerListener) constructor; the
                    // listener is now attached with setBannerListener before the load.
                    Banner(context).apply {
                        setBannerListener(listener)
                        loadAd(width, bannerHeightDp)
                    }
                }
            )
        }
    }
}
