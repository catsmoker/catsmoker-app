package com.catsmoker.app.screens.gaming.widget

import com.catsmoker.app.screens.gaming.mode.GamingEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps the placed widgets in step with the engine without ever polling it.
 *
 * The engine already publishes every state transition on a `StateFlow`, so the widget follows that
 * flow: a collector that does nothing while nothing changes, started the first time the widget
 * provider runs (i.e. only when a widget is actually on a home screen). No timer, no AlarmManager,
 * no wakeup — the same "redraw when something happened" contract the provider follows for taps.
 */
@Singleton
class GamingWidgetSync @Inject constructor(
    private val gamingEngine: GamingEngine,
    private val renderer: GamingWidgetRenderer
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /**
     * Idempotent: the provider calls this from every entry point, only the first one collects.
     * Synchronised rather than a compare-and-set so a [stop] racing a [start] can never leave two
     * collectors running or none at all.
     */
    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            gamingEngine.state.collectLatest {
                renderer.refreshAll()
            }
        }
    }

    /**
     * Stops collecting once the last placed widget goes away, so an app that once had a widget on
     * a home screen keeps nothing alive for the rest of the process.
     */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }
}
