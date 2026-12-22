package com.catsmoker.app.system

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.privacy.AnalyticsConsent
import com.catsmoker.app.integrations.ads.AdsInit
import com.catsmoker.app.platform.permissions.PermissionManager
import com.catsmoker.app.screens.gaming.mode.BootRecoveryReceiver
import com.catsmoker.app.screens.logs.CrashLogStore
import com.catsmoker.app.telemetry.MetricsEngine
import com.topjohnwu.superuser.Shell
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.catsmoker.app.format.ignoreFailure

/**
 * Also WorkManager's [Configuration.Provider]: the default initializer is removed in the manifest
 * (see there for why), so this is the only place WorkManager can learn how to construct
 * `@HiltWorker` workers. It deliberately constructs the [Configuration] lazily per read rather
 * than in onCreate — WorkManager may not be touched until the first scheduled-work enqueue, long
 * after startup, and the factory is field-injected by then either way.
 */
@HiltAndroidApp
class CatsmokerApp : Application(), Configuration.Provider {

    @Inject
    lateinit var permissionManager: PermissionManager

    @Inject
    lateinit var metricsEngine: dagger.Lazy<MetricsEngine>

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /**
     * The app-level live log buffer (System Logs screen observes it). Started once
     * here — not from the screen — so collection runs while the process lives,
     * foreground or background. A daemon reader thread, not a Service: it dies
     * with the process, which is exactly its required lifetime.
     */
    @Inject
    lateinit var appLogCollector: com.catsmoker.app.screens.logs.AppLogCollector

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun attachBaseContext(base: Context) {
        // Saved language applies to app-context resources too (services, notifications),
        // and primes the theme flow before any UI reads it.
        val wrapped = LocaleHelper.wrap(base)
        super.attachBaseContext(wrapped)
        AppearanceStore.init(wrapped)
    }

    override fun onCreate() {
        super.onCreate()

        // The privileged channels use libsu's stderr opt-in before the first root probe.
        Shell.enableLegacyStderrRedirection = true
        Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(30))
        permissionManager.start(this)

        applicationScope.launch(Dispatchers.Default) {
            // Trigger pre-warming of heavy dependencies while splash is showing
            try {
                metricsEngine.get()
            } catch (_: Exception) {}
        }

        // Live app-log collection starts with the process (own-UID logcat, no
        // privilege, nothing on disk). Off the main thread: first start blocks
        // ~200 ms on the reader's start grace.
        //
        // Everything below also does real work — a preferences-file delete and the
        // Firebase bootstrap — so it runs on the IO pool instead of stretching the
        // cold-start window before the first frame.
        applicationScope.launch(Dispatchers.IO) {
            ignoreFailure { appLogCollector.ensureStarted() }

            // Auto Force Stop no longer has a user keep list (2026-10-28). Delete the preference
            // file that stored it, so removed exceptions cannot survive an app update.
            ignoreFailure { deleteSharedPreferences("AutoForceStopPrefs") }

            // The automatic provider is removed. Only a saved choice after terms can enable it.
            ignoreFailure { AnalyticsConsent.sync(this@CatsmokerApp) }
        }

        // Crash chain (M228): persists uncaught exceptions (plus the current log tail)
        // for the next exported bug report. Always delegates to the previous handler.
        ignoreFailure {
            CrashLogStore.install(this) { appLogCollector.currentLogs }
        }

        applicationScope.launch(Dispatchers.IO) {
            BootRecoveryReceiver.enqueueIfNeeded(this@CatsmokerApp)
        }
    }

    /**
     * Initializes heavy SDKs and privilege checks. 
     * Should be called when the UI is already visible and the main thread is idle.
     */
    fun initDeferredTasks() {
        applicationScope.launch(Dispatchers.IO) {
            // Wait for system to settle slightly but much shorter
            delay(500.milliseconds)

            // Pre-warm Hilt dependencies in the background
            metricsEngine.get()

            // Variant ads bootstrap: Start.io on full, AdMob on playstore.
            AdsInit.init(this@CatsmokerApp)
        }
    }
}
