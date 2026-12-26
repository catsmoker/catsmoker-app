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
import android.os.SystemClock
import android.util.Log
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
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
import com.catsmoker.app.ui.components.BlurredDialog
import com.catsmoker.app.ui.components.PopupBlurHost
import com.catsmoker.app.ui.components.WhatsNewDialog
import com.catsmoker.app.ui.theme.CatsmokerTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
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

        // Our own language-switch restart: not a real launch. It must not bump the launch
        // counter, must not prompt, and must not replay the startup screen — the process is
        // alive and the user expects to be back where they were, in the new language.
        val fromLanguageRestart = LocaleHelper.isLanguageRestart(intent)
        val freshLaunch = savedInstanceState == null
        if (freshLaunch && shouldCountLaunch(fromLanguageRestart)) {
            incrementLaunchCount()
        }

        // One-shot: read and consume before anything else can observe the intent.
        val restoreRoute = if (freshLaunch) LocaleHelper.consumeRestoreRoute(intent) else null

        // Profiles shared from another Catsmoker install (ACTION_SEND / ACTION_VIEW).
        handleProfileShareIntent(intent)
        handleNavigationIntent(intent)

        // Fix for icon and label in recent apps overview
        updateTaskDescription()

        val firstRun = isFirstRun()
        val startDestination = if (firstRun) Routes.PERMISSION else Routes.MAIN
        val launchStartedAt = SystemClock.uptimeMillis()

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
                // Skipped on a language restart: the relaunch is meant to feel instant.
                var showStartup by remember { mutableStateOf(freshLaunch && !fromLanguageRestart) }
                var showSupportDialog by remember {
                    mutableStateOf(
                        if (restoreRoute != null) {
                            false
                        } else {
                            shouldShowSupportDialog(
                                launchCount = launchCount(),
                                state = supportPromptState(),
                                isFirstRun = firstRun,
                                isLanguageRestart = fromLanguageRestart,
                            )
                        }
                    )
                }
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
                    // A language restart is not a new version launch: never stack a dialog on it.
                    if (fromLanguageRestart) return@LaunchedEffect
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

                PopupBlurHost(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        if (showStartup) {
                            StartupScreen(onFinished = { showStartup = false })
                        } else {
                            AppNavHost(
                                navController = navController,
                                startDestination = startDestination,
                                restoreRoute = restoreRoute,
                            )
                            DistributionPrivacyGate()
                        }
                    }

                    if (!showStartup && showWhatsNewDialog && !isFinishing && whatsNewEntry != null) {
                        WhatsNewDialog(entry = whatsNewEntry!!, onDismiss = closeWhatsNewDialog)
                    } else if (!showStartup && showSupportDialog && !isFinishing) {
                        LaunchedEffect(Unit) { markSupportDialogShown(launchCount()) }
                        SupportDeveloperDialog(
                            neverAskChecked = neverAskChecked,
                            showNeverAsk = showNeverAskOption(supportPromptState()),
                            onNeverAskChange = { neverAskChecked = it },
                            onStar = {
                                if (DistributionSupportAction.open(this@MainActivity)) {
                                    closeSupportDialog()
                                }
                            },
                            onDonate = {
                                closeSupportDialog()
                                navController.navigate(Routes.DONATE)
                            },
                            onDismiss = { closeSupportDialog() },
                        )
                    }
                }

                LaunchedEffect(showStartup) {
                    if (!showStartup) {
                        // Refresh TaskDescription when UI is ready
                        updateTaskDescription()
                        if (BuildConfig.DEBUG) {
                            // Launch diagnostics: time from onCreate to the dashboard being live.
                            Log.d(
                                TAG,
                                "time_to_dashboard_ms=" +
                                    (SystemClock.uptimeMillis() - launchStartedAt) +
                                    (if (fromLanguageRestart) " (language restart)" else "")
                            )
                        }
                        delay(500.milliseconds)
                        (application as? CatsmokerApp)?.initDeferredTasks()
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
        private const val TAG = "CatSmokerLaunch"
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

    private fun prefs(): SharedPreferences = getSharedPreferences("app_prefs", MODE_PRIVATE)

    private fun isFirstRun(): Boolean = prefs().getBoolean("is_first_run", true)

    private fun launchCount(): Int = prefs().getInt("app_launch_count", 0)

    private fun incrementLaunchCount() {
        val prefs = prefs()
        prefs.edit { putInt("app_launch_count", prefs.getInt("app_launch_count", 0) + 1) }
    }

    private fun supportPromptState(prefs: SharedPreferences = prefs()): SupportPromptState =
        SupportPromptState(
            timesShown = prefs.getInt("support_shown_count", 0),
            neverAskAgain = prefs.getBoolean("support_never_ask", false),
            lastShownLaunch = prefs.getInt("support_last_shown_launch", 0),
        )

    private fun markSupportDialogShown(launchCount: Int) {
        val prefs = prefs()
        val next = onSupportDialogShown(supportPromptState(prefs), launchCount)
        prefs.edit {
            putInt("support_shown_count", next.timesShown)
            putInt("support_last_shown_launch", next.lastShownLaunch)
        }
    }

    private fun setSupportNeverAsk() {
        prefs().edit { putBoolean("support_never_ask", true) }
    }
}

/**
 * "Support the Developer" prompt in the app's Material 3 + Nothing OS language: a squircle icon
 * badge, one readable title/body block, an explicit "Do not show again" opt-out on every
 * showing, a primary support action and a quiet Later.
 */
@Composable
private fun SupportDeveloperDialog(
    neverAskChecked: Boolean,
    showNeverAsk: Boolean,
    onNeverAskChange: (Boolean) -> Unit,
    onStar: () -> Unit,
    onDonate: () -> Unit,
    onDismiss: () -> Unit,
) {
    BlurredDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.sys_support_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.sys_support_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (showNeverAsk) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .toggleable(
                                value = neverAskChecked,
                                role = Role.Checkbox,
                                onValueChange = onNeverAskChange,
                            ),
                    ) {
                        Checkbox(checked = neverAskChecked, onCheckedChange = null)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = stringResource(R.string.sys_support_never),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = onDonate,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.sys_support_donate),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = onStar,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.sys_support_star),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.sys_later),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
