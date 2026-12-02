package com.catsmoker.app.integrations.ads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * How long to wait before trying a banner again, keyed on how many attempts have already
 * failed in this session. `null` means stop: the slot stays collapsed until the screen is
 * entered again.
 *
 * Short-then-long on purpose. A single no-fill is normal (the ad service had nothing for that
 * one request, the network blinked, the user was offline for a moment), so giving up after the
 * first failure — which is what the banner used to do — throws away the whole session. Retrying
 * a genuinely dead network every few seconds is worse than not retrying, hence the backoff and
 * the ceiling.
 */
internal fun bannerRetryDelayMillis(failures: Int): Long? = when (failures) {
    1 -> 30_000L
    2 -> 120_000L
    3 -> 600_000L
    else -> null
}

/**
 * Banner retry bookkeeping, shared by both ad variants so the AdMob and Start.io banners cannot
 * drift apart in how they treat a failure.
 *
 * Not `rememberSaveable`: the budget belongs to one visit to the screen. A user who leaves Home
 * and comes back gets the first attempt again rather than inheriting a session's exhausted retries.
 */
@Stable
internal class BannerRetryState {
    /** Bumped to recreate the ad view, which is what actually issues the next request. */
    var attempt by mutableIntStateOf(0)
        private set

    /** True while a retry is scheduled: the slot collapses meanwhile instead of holding a gap. */
    var pending by mutableStateOf(false)
        private set

    /** Consecutive failures; reset by a successful load. */
    var failures by mutableIntStateOf(0)
        private set

    /** True once the backoff is exhausted — nothing more happens this visit. */
    val gaveUp: Boolean get() = failures > 0 && !pending && bannerRetryDelayMillis(failures) == null

    fun onLoaded() {
        failures = 0
        pending = false
    }

    fun onFailed() {
        failures += 1
        pending = bannerRetryDelayMillis(failures) != null
    }

    internal fun retryNow() {
        if (!pending) return
        pending = false
        attempt += 1
    }
}

@Composable
internal fun rememberBannerRetry(): BannerRetryState {
    val state = remember { BannerRetryState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wait = if (state.pending) bannerRetryDelayMillis(state.failures) else null
    LaunchedEffect(lifecycle, wait) {
        if (wait == null) return@LaunchedEffect
        // A hidden screen should never start another ad request.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(wait)
            state.retryNow()
        }
    }
    return state
}
