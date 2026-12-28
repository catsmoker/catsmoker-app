package com.catsmoker.app.screens.gaming.apps

import com.catsmoker.app.R

import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.apps.ForegroundWatcher
import com.catsmoker.app.platform.notifications.CatsmokerNotifications
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.system.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Force-stops the app you just switched away from.
 *
 * There is no exception list: every app you leave is closed, which is what "Auto Force Stop"
 * means. The old tick-list of kept apps was removed on 2026-10-28.
 *
 * Four kinds of package are never touched, whatever the user does, because closing them would
 * break the phone rather than free memory: this app, the home screen / launcher, the keyboard
 * that is currently selected, and anything preinstalled in the system image.
 *
 * Two things have to be true for any of it to work, and neither is granted by installing the app:
 * - **Usage access** (`PACKAGE_USAGE_STATS`), or `queryEvents` returns an empty iterator forever and
 *   the service never learns which app you left.
 * - **Root or Shizuku**, or `am force-stop` is refused for any package but our own.
 *
 * Both are checked every cycle and named in the notification. The service used to say
 * "Monitoring background applications…" regardless, which read as working while it was doing nothing
 * at all — the single most misleading state this feature could be in.
 */
@AndroidEntryPoint
class AutoForceStopService : Service() {

    @Inject
    lateinit var shellRunner: ShellRunner

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private var pollingJob: Job? = null

    /** Last text pushed to the notification, so an unchanged status is not re-posted every 2 s. */
    private var lastStatus: String? = null

    companion object {
        private const val CHANNEL_ID = "auto_force_stop_channel"
        private const val NOTIF_ID = 4201
        private const val POLL_INTERVAL_MS = 2000L
        private const val REQUEST_STOP = 0

        /** Delivered by the notification's Stop button and by [stop]; stopSelf() answers it. */
        const val ACTION_STOP = "com.catsmoker.app.action.STOP_AUTO_FORCE_STOP"

        /** Sent when the switch must flip ON, i.e. the service actually started and passed its gate. */
        const val ACTION_SERVICE_STARTED = "com.catsmoker.app.action.AUTO_FORCE_STOP_STARTED"

        /** Sent when the service ends from any path, so the switch reflects the service, not the tap. */
        const val ACTION_SERVICE_STOPPED = "com.catsmoker.app.action.AUTO_FORCE_STOP_STOPPED"

        /** @return false when the platform refused the foreground start, so the caller can say so. */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AutoForceStopService::class.java)
            )
            true
        } catch (_: Exception) {
            false
        }

        fun stop(context: Context): Boolean = try {
            // Delivered as the service's own stop action rather than stopService(), so the
            // notification's Stop button and the in-app switch take the one code path.
            ContextCompat.startForegroundService(
                context,
                Intent(context, AutoForceStopService::class.java).setAction(ACTION_STOP)
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** False when the platform refused the foreground start, so onStartCommand must not run. */
    private var foregroundReady = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        try {
            startForeground(NOTIF_ID, buildNotification(getString(R.string.gt_svc_starting)))
            CatsmokerNotifications.attachOwner(this, "AutoForceStop")
            foregroundReady = true
        } catch (_: Exception) {
            // A refused or disallowed foreground start means there is no service to keep alive:
            // report the stop instead of leaving a zombie the switch still shows as running.
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // onCreate already reported the stop and called stopSelf() when the foreground start was
        // refused; Android still delivers this call, so it must not start the loop or announce a
        // STARTED state for a service that is already going away.
        if (!foregroundReady) return START_NOT_STICKY
        // Every requirement is re-checked live at each start: consent, the usage-access appop
        // and a privileged channel. A service started without them can do nothing at all, so it
        // stops and says so rather than sitting in the notification as a working monitor.
        if (!GamingAccessConsent.allows(this, GamingAccessConsent.USAGE) ||
            !hasUsageAccess() ||
            !shellRunner.hasPrivilege()
        ) {
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        // The notification's Stop action arrives as a fresh start of this already-foreground service,
        // so it must not restart the poll loop after onDestroy cancelled it.
        if (intent?.action == ACTION_STOP) {
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        sendBroadcast(Intent(ACTION_SERVICE_STARTED).setPackage(packageName))
        if (pollingJob?.isActive != true) {
            pollingJob = scope.launch { pollLoop() }
        }
        return START_STICKY
    }

    private suspend fun pollLoop() {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        var previousForegroundPackage: String? = null
        var lastEventTime = System.currentTimeMillis() - POLL_INTERVAL_MS
        var stoppedCount = 0
        // Per-package last-kill timestamps behind the kill cooldown: a rapid A→B→A switch
        // must not kill A twice within seconds for nothing.
        val lastKills = mutableMapOf<String, Long>()

        while (true) {
            delay(POLL_INTERVAL_MS.milliseconds)
            // Re-checked every cycle: consent can be revoked, the appop can be withdrawn and the
            // privileged channel can die while the service runs. Any of those ends the watch
            // honestly — the switch follows the STOPPED broadcast rather than claiming to protect.
            if (!GamingAccessConsent.allows(this, GamingAccessConsent.USAGE) ||
                !hasUsageAccess() ||
                !shellRunner.hasPrivilege()
            ) {
                sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
                stopSelf()
                return
            }

            val now = System.currentTimeMillis()
            val cutoff = now - KillCooldown.COOLDOWN_MS
            lastKills.entries.removeAll { it.value < cutoff }
            val current = queryLatestForegroundPackage(usageStatsManager, lastEventTime, now)
            lastEventTime = now

            if (current != null && current != previousForegroundPackage) {
                val left = previousForegroundPackage
                if (left != null && !isProtected(left) &&
                    KillCooldown.shouldKill(left, now, lastKills)
                ) {
                    // Counted from the shell's exit code, so the notification's tally is of apps the
                    // platform actually stopped rather than of commands sent — and the cooldown
                    // timestamp is banked only on a confirmed kill, never on an attempt.
                    val result = shellRunner.execSafeResult("am", "force-stop", left)
                    if (result.isSuccess) {
                        stoppedCount++
                        lastKills[left] = now
                    }
                }
                previousForegroundPackage = current
            }

            val closeAll = getString(R.string.gt_svc_afs_close_all)
            postStatus(
                if (stoppedCount == 0) getString(R.string.gt_svc_afs_none_yet, closeAll)
                else resources.getQuantityString(R.plurals.gt_svc_afs_closed, stoppedCount, closeAll, stoppedCount)
            )
        }
    }

    /**
     * Whether [packageName] must never be force-stopped.
     *
     * No user setting can override this. Closing any of these frees nothing worth having and
     * visibly breaks the device: killing the launcher drops the user to a black screen, killing
     * the active keyboard leaves them unable to type, and killing a system package can restart
     * system_server. Our own package is excluded too, or the service would stop itself the moment
     * the user left this screen.
     *
     * The launcher and keyboard are resolved live rather than hard-coded, so a third-party home screen
     * or keyboard is protected exactly like the stock one.
     */
    private fun isProtected(packageName: String): Boolean {
        if (packageName == this.packageName) return true
        if (packageName in launcherPackages()) return true
        if (packageName == currentInputMethodPackage()) return true
        return isSystemPackage(packageName)
    }

    /** Every package that can act as the home screen, so whichever one is in use is covered. */
    private fun launcherPackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return try {
            packageManager.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    /** The package owning the keyboard the user has selected, or null when it cannot be read. */
    private fun currentInputMethodPackage(): String? {
        val id = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        } catch (_: Exception) {
            null
        } ?: return null
        // The value is a ComponentName flattened as "pkg/.ServiceName".
        return id.substringBefore('/').takeIf { it.isNotBlank() }
    }

    private fun isSystemPackage(packageName: String): Boolean = try {
        val flags = packageManager.getApplicationInfo(packageName, 0).flags
        (flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    } catch (_: Exception) {
        // An unknown package is not something to experiment with force-stopping.
        true
    }

    /**
     * Whether the user has granted usage access to this app.
     *
     * `PACKAGE_USAGE_STATS` is an appop, not a runtime permission: `checkSelfPermission` always
     * reports it denied, so the op has to be read from [android.app.AppOpsManager] instead.
     */
    private fun hasUsageAccess(): Boolean = ForegroundWatcher.hasUsageAccess(this)

    private fun queryLatestForegroundPackage(usm: UsageStatsManager, begin: Long, end: Long): String? =
        ForegroundWatcher.queryLatestForegroundPackage(this, usm, begin, end)

    private fun postStatus(text: String) {
        if (text == lastStatus) return
        lastStatus = text
        val nm = getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS withdrawn mid-session: the status cannot be shown, but the
            // service keeps its real state and the UI learns it from the broadcasts.
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        CatsmokerNotifications.ensureGroup(nm)
        nm.createNotificationChannel(
            CatsmokerNotifications.channel(CHANNEL_ID, getString(R.string.gt_svc_afs_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String): android.app.Notification {
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE
        )
        // One stop path for the in-app switch and the notification: both deliver ACTION_STOP, which
        // stopSelf() answers with onDestroy cancelling the poll loop. getForegroundService rather
        // than getService, because from API 26 a service started from a notification action must
        // call startForeground promptly — onCreate already does.
        val stop = android.app.PendingIntent.getForegroundService(
            this,
            REQUEST_STOP,
            Intent(this, AutoForceStopService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.gt_svc_afs_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_stat_name)
            .setOngoing(true)
            .setGroup(CatsmokerNotifications.GROUP_KEY)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_action_name, getString(R.string.notification_stop), stop)
            .build()
    }

    override fun onDestroy() {
        CatsmokerNotifications.detachOwner(this, "AutoForceStop")
        pollingJob?.cancel()
        job.cancel()
        // The in-app switch sets its state from its own tap, so stopping from the notification must
        // be reported here or the card keeps claiming the feature is on. Same shape as the
        // crosshair's STOPPED broadcast, which exists for the same reason.
        sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
        super.onDestroy()
    }
}
