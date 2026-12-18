package com.catsmoker.app.system

import com.catsmoker.app.R
import com.catsmoker.app.BuildConfig
import com.catsmoker.app.format.ignoreFailure

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.distribution.DistributionSupportAction
import com.catsmoker.app.application.navigation.AppNavHost
import com.catsmoker.app.application.navigation.NavigationRequests
import com.catsmoker.app.application.navigation.Routes
import com.catsmoker.app.application.privacy.DistributionPrivacyGate
import com.catsmoker.app.application.sharing.ProfileShareHandler
import com.catsmoker.app.application.startup.AppVersionTracker
import com.catsmoker.app.application.startup.ReleaseNotesEntry
import com.catsmoker.app.application.startup.ReleaseNotesRepository
import com.catsmoker.app.application.startup.StartupScreen
import com.catsmoker.app.ui.components.WhatsNewDialog
import com.catsmoker.app.ui.theme.CatsmokerTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Support-dialog prompt state, persisted in `app_prefs` next to `app_launch_count`.
 *
 * The dialog shows every 5th launch; from its second showing it offers a "Do not show
 * again" checkbox. Pure data + pure policy below so the rules stay unit-tested — the
 * Activity only reads/writes the prefs.
 */
internal data class SupportPromptState(
    val timesShown: Int = 0,
    val neverAskAgain: Boolean = false
)

internal fun shouldShowSupportDialog(
    launchCount: Int,
    state: SupportPromptState,
    isFirstRun: Boolean = false,
): Boolean =
    !isFirstRun && !state.neverAskAgain && launchCount > 0 && launchCount % 5 == 0

internal fun showNeverAskOption(state: SupportPromptState): Boolean =
    state.timesShown >= 1

internal fun onSupportDialogShown(state: SupportPromptState): SupportPromptState =
    state.copy(timesShown = state.timesShown + 1)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        // Android 15+ enforces edge-to-edge; older versions use our transparent window theme.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        // Request no title bar before super.onCreate
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        
        super.onCreate(savedInstanceState)
        
        incrementLaunchCount()

        // Profiles shared from another Catsmoker install (ACTION_SEND / ACTION_VIEW).
        handleProfileShareIntent(intent)
        handleNavigationIntent(intent)
        
        // Fix for icon and label in recent apps overview
        updateTaskDescription()
        
        val startDestination = if (isFirstRun()) Routes.PERMISSION else Routes.MAIN
        val isFreshLaunch = savedInstanceState == null
        
        setContent {
            AppearanceStore.init(applicationContext)
            val themeMode by AppearanceStore.themeMode.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                AppearanceStore.ThemeMode.DARK -> true
                AppearanceStore.ThemeMode.LIGHT -> false
                // System default and Dynamic — the phone's own dark/light setting wins.
                // Dynamic differs only in palette (wallpaper colors, API 31+), not in
                // which side of dark/light is picked.
                AppearanceStore.ThemeMode.SYSTEM,
                AppearanceStore.ThemeMode.DYNAMIC -> isSystemInDarkTheme()
            }
            CatsmokerTheme(
                darkTheme = darkTheme,
                dynamicColor = themeMode == AppearanceStore.ThemeMode.DYNAMIC
            ) {
                var showStartup by remember { mutableStateOf(isFreshLaunch) }
                var showSupportDialog by remember { mutableStateOf(shouldShowSupportDialog()) }
                // Prompt state read once: it decides whether this showing offers the
                // "Do not show again" checkbox (2nd showing on). The shown-count itself
                // is recorded by the LaunchedEffect below, once per actual display.
                val supportState = remember { supportPromptState() }
                var neverAskChecked by remember { mutableStateOf(false) }
                val closeSupportDialog: () -> Unit = {
                    if (neverAskChecked) setSupportNeverAsk()
                    showSupportDialog = false
                }

                // What's New dialog state — shown after app update, not on fresh install
                var showWhatsNewDialog by remember { mutableStateOf(false) }
                var whatsNewEntry by remember { mutableStateOf<ReleaseNotesEntry?>(null) }
                val closeWhatsNewDialog: () -> Unit = {
                    // Remember that this version was acknowledged so it won't show again.
                    AppVersionTracker.markVersionAcknowledged(
                        this@MainActivity,
                        BuildConfig.VERSION_CODE,
                        BuildConfig.VERSION_NAME
                    )
                    showWhatsNewDialog = false
                    whatsNewEntry = null
                }

                // Check for app update and load release notes on first launch. Because
                // checkForUpdate does not persist the new version, this runs again after
                // Activity recreation and re-shows the dialog until it is dismissed.
                LaunchedEffect(Unit) {
                    val previousVersion = AppVersionTracker.checkForUpdate(
                        this@MainActivity,
                        BuildConfig.VERSION_CODE,
                        BuildConfig.VERSION_NAME
                    )
                    if (previousVersion != null) {
                        // App was updated — load release notes for current version
                        val entry = ReleaseNotesRepository.getForVersion(
                            this@MainActivity,
                            BuildConfig.VERSION_NAME
                        )
                        if (entry != null && entry.hasContent) {
                            whatsNewEntry = entry
                            showWhatsNewDialog = true
                        } else {
                            // No displayable notes for this version: acknowledge it so the
                            // check does not re-run on every launch.
                            AppVersionTracker.markVersionAcknowledged(
                                this@MainActivity,
                                BuildConfig.VERSION_CODE,
                                BuildConfig.VERSION_NAME
                            )
                        }
                    }
                }

                // Hoisted above the dialog so Donate can navigate: the dialog lives outside
                // the NavHost, and creating a second controller here would split the back stack.
                val navController = rememberNavController()

                // Gate dialog presentation on the activity not stopping: once onStop/onDestroy
                // has begun, WindowManager may already be tearing down the window binder, and
                // presenting a dialog here triggers DeadObjectException in
                // dispatchAppVisibility (see F-03 in the audit report).
                val lifecycleOwner: LifecycleOwner = this@MainActivity
                var isFinishing by remember { mutableStateOf(false) }
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                            isFinishing = true
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                if (!showStartup && showWhatsNewDialog && !isFinishing && whatsNewEntry != null) {
                    WhatsNewDialog(entry = whatsNewEntry!!, onDismiss = closeWhatsNewDialog)
                } else if (!showStartup && showSupportDialog && !isFinishing) {
                    LaunchedEffect(Unit) { markSupportDialogShown() }
                    AlertDialog(
                        onDismissRequest = { closeSupportDialog() },
                        title = { Text(stringResource(R.string.sys_support_title), color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Column {
                                Text(
                                    stringResource(R.string.sys_support_text),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (showNeverAskOption(supportState)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .padding(top = 8.dp)
                                            .minimumInteractiveComponentSize()
                                            .toggleable(
                                                value = neverAskChecked,
                                                role = Role.Checkbox,
                                                onValueChange = { neverAskChecked = it }
                                            )
                                    ) {
                                        Checkbox(
                                            checked = neverAskChecked,
                                            onCheckedChange = null,
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        )
                                        Text(
                                            stringResource(R.string.sys_support_never),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = {
                                    if (DistributionSupportAction.open(this@MainActivity)) {
                                        closeSupportDialog()
                                    }
                                }) { Text(stringResource(R.string.sys_support_star), color = MaterialTheme.colorScheme.onSurface) }
                                TextButton(onClick = {
                                    closeSupportDialog()
                                    navController.navigate(Routes.DONATE)
                                }) { Text(stringResource(R.string.sys_support_donate), color = MaterialTheme.colorScheme.onSurface) }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { closeSupportDialog() }) {
                                Text(stringResource(R.string.sys_later), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LaunchedEffect(showStartup) {
                    if (!showStartup) {
                        // Refresh TaskDescription when UI is ready
                        updateTaskDescription()
                        delay(500.milliseconds)
                        (application as? CatsmokerApp)?.initDeferredTasks()
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (showStartup) {
                        StartupScreen(onFinished = { showStartup = false })
                    } else {
                        AppNavHost(navController = navController, startDestination = startDestination)
                        DistributionPrivacyGate()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleProfileShareIntent(intent)
        handleNavigationIntent(intent)
    }

    companion object {
        /** Raised by the overlay's "No metrics selected" pill; it owns no NavController. */
        const val ACTION_OPEN_OVERLAY_SETTINGS = "com.catsmoker.app.action.OPEN_OVERLAY_SETTINGS"
    }

    /**
     * Turns an overlay-pill tap into a section request for the NavHost.
     *
     * The overlay service owns no NavController, so it can only start this activity with an action;
     * the request is parked in [NavigationRequests] and consumed by the GAMING_TOOLS destination.
     */
    private fun handleNavigationIntent(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_OVERLAY_SETTINGS) return
        NavigationRequests.gamingSection.value = Routes.GAMING_SECTION_OVERLAYS
    }

    /**
     * Stashes an incoming device-profile share for the Profiles screen's preview.
     * Delegates to the variant [ProfileShareHandler]: real on full, no-op on
     * playstore (where the spoof implementation is absent).
     */
    private fun handleProfileShareIntent(intent: Intent?) {
        ProfileShareHandler.handleIntent(this, intent)
    }

    private fun updateTaskDescription() {
        // TaskDescription.Builder is API 33+; the constructor it replaced is deprecated, and on
        // API 27–32 the framework falls back to the activity label — the same app name set here —
        // so no description is needed below 33.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        ignoreFailure {
            setTaskDescription(
                ActivityManager.TaskDescription.Builder()
                    .setLabel(getString(R.string.app_name))
                    .build()
            )
        }
    }

    private fun isFirstRun(): Boolean {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        return prefs.getBoolean("is_first_run", true)
    }

    private fun incrementLaunchCount() {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        val count = prefs.getInt("app_launch_count", 0) + 1
        prefs.edit { putInt("app_launch_count", count) }
    }

    private fun shouldShowSupportDialog(): Boolean {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        val count = prefs.getInt("app_launch_count", 0)
        return shouldShowSupportDialog(count, supportPromptState(prefs), isFirstRun = isFirstRun())
    }

    private fun supportPromptState(
        prefs: SharedPreferences = getSharedPreferences("app_prefs", MODE_PRIVATE)
    ): SupportPromptState = SupportPromptState(
        timesShown = prefs.getInt("support_shown_count", 0),
        neverAskAgain = prefs.getBoolean("support_never_ask", false)
    )

    private fun markSupportDialogShown() {
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        val next = onSupportDialogShown(supportPromptState(prefs))
        prefs.edit { putInt("support_shown_count", next.timesShown) }
    }

    private fun setSupportNeverAsk() {
        getSharedPreferences("app_prefs", MODE_PRIVATE).edit { putBoolean("support_never_ask", true) }
    }
}
