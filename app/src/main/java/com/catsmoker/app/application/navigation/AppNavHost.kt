package com.catsmoker.app.application.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.navArgument
import com.catsmoker.app.screens.about.AboutRoute
import com.catsmoker.app.screens.editgamefiles.EditGameFilesRoute
import com.catsmoker.app.screens.gaming.GamingToolsRoute
import com.catsmoker.app.screens.gaming.crosshair.CrosshairLibraryRoute
import com.catsmoker.app.screens.home.HomeRoute
import com.catsmoker.app.screens.legal.LicensesRoute
import com.catsmoker.app.screens.legal.PrivacyPolicyRoute
import com.catsmoker.app.screens.legal.TermsRoute
import com.catsmoker.app.screens.logs.LogsRoute
import com.catsmoker.app.screens.permissions.PermissionRoute
import com.catsmoker.app.screens.settings.SettingsRoute
import com.catsmoker.app.screens.settings.language.LanguageRoute

/**
 * The app's single navigation graph.
 *
 * [restoreRoute] is the one-shot marker a language restart carries ([Routes.LANGUAGE] when the
 * change came from `Settings → Language`). It is applied *before* the host draws its first frame:
 * the graph is built and seeded with `Main → Settings → Language`, so the relaunch lands straight
 * on the language list — with a back stack that pops to Settings and then to the dashboard — and
 * never flashes the dashboard on the way. Normal cold starts and rotations pass null and keep the
 * plain [startDestination].
 */
@Composable
fun AppNavHost(
    navController: NavHostController,
    startDestination: String,
    restoreRoute: String? = null,
) {
    // The overlay service owns no controller, so its pill starts the activity and parks the section
    // request here. Cleared on read: a rotation must not re-open the section.
    LaunchedEffect(Unit) {
        NavigationRequests.gamingSection.collect { section ->
            if (section == null) return@collect
            NavigationRequests.gamingSection.value = null
            navController.navigate(Routes.gamingTools(section)) { launchSingleTop = true }
        }
    }

    val graph = remember(navController, startDestination) {
        navController.createGraph(startDestination = startDestination) {
            composable(Routes.MAIN) {
                HomeRoute(onNavigate = { navController.navigate(it) })
            }
            composable(Routes.PERMISSION) {
                PermissionRoute(
                    onDone = {
                        // Settings pushes this destination on top of its back stack and expects
                        // Finish to return there. Onboarding owns it as the start destination, so
                        // the pop finds nothing and the flow lands on the main screen instead.
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.MAIN) {
                                popUpTo(Routes.PERMISSION) { inclusive = true }
                            }
                        }
                    }
                )
            }
            composable(
                route = "${Routes.GAMING_TOOLS}?section={section}",
                arguments = listOf(
                    navArgument("section") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                GamingToolsRoute(
                    onBack = { navController.popBackStack() },
                    onOpenCrosshairLibrary = { navController.navigate(Routes.CROSSHAIR_LIBRARY) },
                    initialSectionId = entry.arguments?.getString("section")
                )
            }
            // The gallery owns its own style view model: it reads and writes the same persisted
            // style as the card, and nothing is passed across the navigation boundary.
            composable(Routes.CROSSHAIR_LIBRARY) {
                CrosshairLibraryRoute(onBack = { navController.popBackStack() })
            }
            composable(
                route = "${Routes.EDIT_GAME_FILES}?game={game}",
                arguments = listOf(
                    navArgument("game") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) {
                // Empty route on Play: the cross-link to the Engine & Memory Hooks switches is
                // hidden there instead of navigating into a destination that does not exist.
                val hooksRoute = memoryHooksRoute()
                EditGameFilesRoute(
                    onBack = { navController.popBackStack() },
                    onOpenMemoryHooks = if (hooksRoute.isNotEmpty()) {
                        { navController.navigate(hooksRoute) }
                    } else null
                )
            }
            // Variant destinations: full links the spoof graph, playstore links an empty
            // block with the same FQN — src/main never imports spoof classes directly.
            spoofGraph(navController)
            // Donate is full-only (external payment links); the Play graph omits it.
            donateGraph(navController)
            composable(Routes.ABOUT) {
                AboutRoute(
                    onBack = { navController.popBackStack() },
                    onDonate = { navController.navigate(Routes.DONATE) },
                    onPrivacy = { navController.navigate(Routes.PRIVACY) },
                    onTerms = { navController.navigate(Routes.TERMS) },
                    onOpenLicenses = { navController.navigate(Routes.LICENSES) }
                )
            }
            composable(Routes.LICENSES) {
                LicensesRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.PRIVACY) {
                PrivacyPolicyRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.TERMS) {
                TermsRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsRoute(
                    onBack = { navController.popBackStack() },
                    onOpenPermissions = { navController.navigate(Routes.PERMISSION) },
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                    onOpenDonate = { navController.navigate(Routes.DONATE) },
                    onOpenAbout = { navController.navigate(Routes.ABOUT) },
                    onOpenLanguage = { navController.navigate(Routes.LANGUAGE) }
                )
            }
            composable(Routes.LANGUAGE) {
                LanguageRoute(onBack = { navController.popBackStack() })
            }
            composable(Routes.LOGS) {
                LogsRoute(onBack = { navController.popBackStack() })
            }
        }
    }

    // Seeds the restored back stack before the host composes its first destination. Setting the
    // store/lifecycle owner here is what NavHost would do a frame later (both setters are
    // idempotent, so its own call is a no-op), and `setGraph` on a graph instance it then sets
    // again does not rebuild the stack — see NavControllerImpl.setGraph's same-instance branch.
    val viewModelStoreOwner = LocalViewModelStoreOwner.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Returns the controller only because `remember` must not return Unit (lint's
    // RememberReturnType); the returned value is intentionally unused — the seeding is the whole
    // effect, run once per controller/graph/route before NavHost composes its first destination.
    remember(navController, graph, restoreRoute) {
        if (restoreRoute != null) {
            viewModelStoreOwner?.let { navController.setViewModelStore(it.viewModelStore) }
            navController.setLifecycleOwner(lifecycleOwner)
            navController.setGraph(graph, null)
            when (restoreRoute) {
                Routes.LANGUAGE -> {
                    navController.navigate(Routes.SETTINGS)
                    navController.navigate(Routes.LANGUAGE)
                }
                else -> navController.navigate(restoreRoute) {
                    popUpTo(Routes.MAIN)
                }
            }
        }
        navController
    }

    NavHost(
        navController = navController,
        graph = graph,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None }
    )
}
