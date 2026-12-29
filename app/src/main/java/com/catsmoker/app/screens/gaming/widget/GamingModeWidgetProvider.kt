package com.catsmoker.app.screens.gaming.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The Gaming Mode home screen widget: one compact Boost button and nothing else.
 *
 * ## What it shows
 *
 * A single Canvas-painted button: the matte obsidian `BOOST` squircle when idle, the crimson-black
 * badge with a lit, blooming bolt when a session holds, a bare electric ring with a rotating arc
 * while a sweep runs, the amber `RESTORE` face for an interrupted record, and the muted padlock
 * `GRANT` face when Gaming Mode cannot be toggled. The colour, rim light, bloom and word change
 * with the state, and the card always fills the cell it was given.
 *
 * ## Why it re-renders on a resize
 *
 * The face is a bitmap painted at the widget's own bounds, so [onAppWidgetOptionsChanged] is not a
 * nicety: without it a 1x1 cell dragged out to 2x2 would keep showing art drawn for one cell, and
 * the caption would never appear. Every size from 1x1 to 4x4 is rendered from the same code at the
 * proportions the launcher just reported.
 *
 * ## Why it costs nothing while nobody touches it
 *
 * The widget declares `updatePeriodMillis="0"` — there is no periodic update to wake up for. It is
 * redrawn only when something actually happened: a tap on its button, or the engine publishing a
 * state transition (a collector on the engine's StateFlow, started the first time the provider
 * runs).
 *
 * ## What it refuses to fake
 *
 * When Gaming Mode cannot be toggled from the home screen — no root/Shizuku, or the terms are not
 * accepted yet — the tap opens the app instead of pretending to work. The decision lives in
 * [GamingWidgetRender], so the button's word and its behaviour can never disagree.
 *
 * That decision reads cached privilege, so both entry points re-verify it first: [onUpdate] through
 * [GamingWidgetRenderer.verifyAndRefresh] (so a freshly started process cannot draw a `Grant` over
 * a phone that has root), and a tap through [GamingWidgetRenderer.onGamingTap]. Without that, a
 * launcher-started process answered "no privilege" for a grant that was there all along.
 *
 * This provider only ever redraws: the button itself is handled by the non-exported
 * [GamingWidgetActionReceiver], because this receiver must be exported for the launcher.
 */
@AndroidEntryPoint
class GamingModeWidgetProvider : AppWidgetProvider() {

    @Inject lateinit var renderer: GamingWidgetRenderer
    @Inject lateinit var sync: GamingWidgetSync

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        sync.start()
        if (appWidgetIds.isEmpty()) return
        // Painted per id: each placed widget may sit at a different size on a different screen.
        val model = renderer.currentModel()
        appWidgetIds.forEach { id ->
            val options = runCatching { appWidgetManager.getAppWidgetOptions(id) }.getOrNull()
            appWidgetManager.updateAppWidget(id, renderer.buildViews(options, model))
        }
        // The draw above used whatever privilege this process already knew about; re-verify and
        // redraw once the real answer is in.
        renderer.verifyAndRefresh()
    }

    override fun onEnabled(context: Context) {
        sync.start()
        renderer.verifyAndRefresh()
    }

    /**
     * The launcher reports the new cell bounds here — on a drag-resize, and on the first layout
     * pass of a freshly placed widget. The face is drawn at those bounds, so this is where the
     * caption appears, the emblem is re-scaled and the bitmap is re-capped.
     */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        sync.start()
        renderer.refreshAfterResize(appWidgetId, newOptions)
    }

    /**
     * The last placement is gone: stop everything this widget keeps running.
     *
     * Both the engine collector and the turning arc are process-lifetime work started on the
     * widget's behalf, so they end here rather than being left for the next redraw that will never
     * come.
     */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        sync.stop()
        renderer.stopAnimation()
    }

    override fun onReceive(context: Context, intent: Intent) {
        // `super.onReceive` first, always: Hilt injects this receiver inside its own generated
        // `onReceive`, so reading an injected field above this line throws
        // UninitializedPropertyAccessException, kills the broadcast, and leaves the widget on its
        // static initial layout — no click handlers, and a tap that falls through to the
        // launcher's "open the app" behaviour.
        super.onReceive(context, intent)
        // Only the widget host's own actions may start the collector. This receiver is exported, so
        // an explicit broadcast from any installed app reaches here, and that must not be able to
        // start process-lifetime work for a widget that may not even be placed.
        if (intent.action?.startsWith(APPWIDGET_ACTION_PREFIX) == true) sync.start()
    }

    private companion object {
        const val APPWIDGET_ACTION_PREFIX = "android.appwidget."
    }
}
