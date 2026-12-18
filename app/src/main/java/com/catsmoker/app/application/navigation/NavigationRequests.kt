package com.catsmoker.app.application.navigation

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Cross-process-free navigation requests raised outside the composition.
 *
 * The Performance Overlay is a service with no NavController: its "No metrics selected" pill can
 * only start the activity, and the action has to survive the trip. An intent extra carries the
 * request into [com.catsmoker.app.system.MainActivity]; this holder carries it from there into the
 * NavHost, which is the only place that owns a controller.
 */
object NavigationRequests {
    /** A Gaming Tools section id to reveal; consumed and cleared by the NavHost. */
    val gamingSection = MutableStateFlow<String?>(null)
}
