package com.catsmoker.app.screens.gaming.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Runs the widget's one button.
 *
 * Deliberately its own **non-exported** receiver instead of another action on
 * [GamingModeWidgetProvider]. The provider has to be exported for the launcher to drive it, so an
 * action handled there would be reachable by any installed app — and "start Gaming Mode" is a
 * privileged system write. `PendingIntent` broadcasts are delivered under the identity of the app
 * that created them, so our own widget's taps still arrive, while a third-party broadcast cannot.
 *
 * A tap is handed to [GamingWidgetRenderer], which re-verifies root/Shizuku before it decides what
 * the tap means. The receiver does not wait for that: the renderer owns its own scope, so the
 * toggle survives this broadcast ending, and holding the broadcast open behind a `su` probe would
 * only risk a receiver timeout.
 */
@AndroidEntryPoint
class GamingWidgetActionReceiver : BroadcastReceiver() {

    @Inject lateinit var renderer: GamingWidgetRenderer
    @Inject lateinit var sync: GamingWidgetSync

    override fun onReceive(context: Context, intent: Intent) {
        // Hilt's bytecode transform injects this receiver before the body of this method runs
        // (the generated base `onReceive` is the first instruction), so [renderer] and [sync] are
        // real here — unlike a provider, which has to call `super.onReceive` itself.
        if (intent.action == ACTION_TOGGLE_GAMING) {
            sync.start()
            renderer.onGamingTap()
        }
    }

    companion object {
        const val ACTION_TOGGLE_GAMING = "com.catsmoker.app.action.WIDGET_TOGGLE_GAMING_MODE"
    }
}
