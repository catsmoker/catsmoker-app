package com.catsmoker.app.application.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController

/**
 * Play Store build: no Donate destination.
 *
 * External payment links are a full-only distribution feature; the Play build neither shows the
 * About row nor registers the route. Same-FQN no-op so the shared [AppNavHost] links.
 */
fun NavGraphBuilder.donateGraph(navController: NavHostController) {
    // Intentionally empty on Play.
}
