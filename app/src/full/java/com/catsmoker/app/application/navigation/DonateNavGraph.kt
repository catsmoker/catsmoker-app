package com.catsmoker.app.application.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.catsmoker.app.screens.donate.DonateRoute

/**
 * Full (GitHub) build: the Donate destination lives in the shared graph.
 *
 * Same-FQN extension as the playstore no-op so [AppNavHost] links the destination without
 * importing [DonateRoute] from shared code.
 */
fun NavGraphBuilder.donateGraph(navController: NavHostController) {
    composable(Routes.DONATE) {
        DonateRoute(onBack = { navController.popBackStack() })
    }
}
