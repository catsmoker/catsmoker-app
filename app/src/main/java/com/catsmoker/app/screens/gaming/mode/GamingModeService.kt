package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.R

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.catsmoker.app.platform.notifications.CatsmokerNotifications
import com.catsmoker.app.system.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.catsmoker.app.screens.gaming.automation.AutomationProtocol
import com.catsmoker.app.screens.gaming.automation.GameAutomation

@AndroidEntryPoint
class GamingModeService : Service() {

    @Inject
    lateinit var engineProvider: dagger.Lazy<GamingEngine>
    private val gamingEngine: GamingEngine get() = engineProvider.get()
    @Inject lateinit var automation: dagger.Lazy<GameAutomation>

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var requests = 0
    private var latestStartId = 0
    /** Why [startForeground] was refused in [onCreate], so the request can name it. */
    private var foregroundRefusal: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val notification = buildNotification()

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (refused: IllegalStateException) {
            // onStartCommand still receives the request so the refusal can be correlated.
            Log.w(TAG, "startForeground refused (IllegalStateException): ${refused.message}")
            foregroundRefusal = refused.message
            return
        } catch (refused: SecurityException) {
            Log.w(TAG, "startForeground refused (SecurityException): ${refused.message}")
            foregroundRefusal = refused.message
            return
        }
        CatsmokerNotifications.attachOwner(this, "GamingMode")
        isRunning = true
        Log.i(TAG, "foreground holder created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (!isRunning) {
            val runner = automation.get()
            val request = intent?.let(runner::parse)
            if (request != null) runner.recordDelivery(request, "foreground_required")
            else if (action == ACTION_PREPARE) runner.record("foreground_required")
            Log.w(TAG, "$action arrived with no foreground holder; dropped after reporting foreground_required")
            // The holder refused to start (battery restriction, FGS restriction): say so on the
            // card instead of leaving the user with a tap that did nothing.
            if (action == ACTION_PREPARE) {
                gamingEngine.reportRefusal(
                    getString(R.string.gt_vm_service_start_failed, foregroundRefusal ?: "foreground")
                )
            }
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        latestStartId = startId
        if (action == AutomationProtocol.ACTION) {
            // Non-exported service; nevertheless re-check consent/token after queued delivery.
            if (automation.get().parse(intent) == null) {
                Log.w(TAG, "automation request rejected (token/consent/parse)")
                stopIfIdle(startId)
            } else {
                requests++
                serviceScope.launch {
                    try { automation.get().execute(intent).await() } finally {
                        requests--
                        stopIfIdle(latestStartId)
                    }
                }
            }
            return START_NOT_STICKY
        }
        if (action == ACTION_PREPARE) {
            val pkg = intent.getStringExtra(EXTRA_GAME)
            val unavailable = pkg?.let { automation.get().gameUnavailableReason(it) }
            if (unavailable != null) {
                // The refusal used to be silent: the holder stopped itself in the same tick and the
                // screen kept showing the previous outcome. Name the failed predicate in the log, the
                // status row and the card so "nothing happened" is never the only answer.
                Log.w(TAG, "prepare refused for $pkg: $unavailable")
                automation.get().record("game_unavailable")
                gamingEngine.reportRefusal(
                    getString(
                        if (unavailable == "terms_not_accepted") R.string.gt_gm_agreement_needed
                        else R.string.policy_access_needed
                    )
                )
                stopIfIdle(startId)
            } else {
                requests++
                Log.i(TAG, "prepare requested for $pkg")
                serviceScope.launch {
                    try {
                        // In-app button path: the tap authorizes the activation, and the inventory
                        // opt-in only gates the sweep inside the engine — requiring it here was a
                        // silent refusal for anyone who declined it.
                        val result = automation.get()
                            .prepareFromUi(pkg, requireInventoryConsent = false)
                            .await()
                        Log.i(TAG, "prepare finished for $pkg: $result")
                    } finally {
                        requests--
                        stopIfIdle(latestStartId)
                    }
                }
            }
            return START_NOT_STICKY
        }
        if (action == ACTION_STOP) {
            // Reverts the system settings before releasing the service, exactly as the in-app switch
            // (deactivateGamingMode) and onTaskRemoved do. This path used to call stopSelf() alone,
            // which ended the service while leaving animation scales, DND, and the rest of the
            // snapshot applied — a stop that did not undo anything it was stopping.
            serviceScope.launch {
                automation.get().restoreFromUi().await()
                if (!gamingEngine.sessionOpen.value) stopSelf()
            }
            return START_NOT_STICKY
        }
        // The foreground notification covers preparation as well as the active session, so a start
        // with no action is the holder itself: keep running until the session or the user ends it.
        Log.i(TAG, "holding the foreground notification for the active session")
        return START_NOT_STICKY
    }

    /**
     * Ends the holder only when nothing owns it any more.
     *
     * A finished request is not enough: an activation still in flight (Enabling) or one that just
     * succeeded (sessionOpen) has to keep the process — and its notification — alive. Checking the
     * request count alone stopped the service in the same tick as the request that started it.
     */
    private fun stopIfIdle(startId: Int) {
        val state = gamingEngine.state.value
        val engineBusy = gamingEngine.sessionOpen.value ||
            state is GamingModeState.Enabling ||
            state is GamingModeState.Disabling ||
            state is GamingModeState.Checking
        if (requests > 0 || engineBusy) {
            Log.i(TAG, "holder stays: requests=$requests state=${state.javaClass.simpleName} " +
                "sessionOpen=${gamingEngine.sessionOpen.value}")
            return
        }
        Log.i(TAG, "holder stopping: no request, no open session")
        stopSelfResult(startId)
    }

    override fun onDestroy() {
        isRunning = false
        CatsmokerNotifications.detachOwner(this, "GamingMode")
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Ensure system settings are restored if the app is swiped from recents
        serviceScope.launch {
            automation.get().restoreFromUi().await()
            if (!gamingEngine.sessionOpen.value) stopSelf()
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        CatsmokerNotifications.ensureGroup(nm)
        val channel = CatsmokerNotifications.channel(CHANNEL_ID, getString(R.string.gt_svc_gm_channel), NotificationManager.IMPORTANCE_LOW)
        channel.description = getString(R.string.gt_svc_gm_channel_desc)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val tapIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(this, 0, tapIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // The same ACTION_STOP the service already handled, now reachable from the shade. It restores
        // the snapshot before stopping, so this button is equivalent to turning the switch off in-app.
        // getForegroundService, not getService: from API 26 a service started from a notification
        // action must call startForeground, which onCreate does on entry.
        val stop = PendingIntent.getForegroundService(
            this,
            REQUEST_STOP,
            Intent(this, GamingModeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.gt_svc_gm_title))
            .setContentText(getString(R.string.gt_svc_gm_text))
            .setSmallIcon(R.drawable.ic_stat_name)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setGroup(CatsmokerNotifications.GROUP_KEY)
            .setContentIntent(pi)
            .addAction(R.drawable.ic_action_name, getString(R.string.notification_stop), stop)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "gaming_mode_channel"
        const val NOTIFICATION_ID = 102
        const val ACTION_STOP = "com.catsmoker.app.ACTION_STOP_GAMING_MODE"
        const val ACTION_PREPARE = "com.catsmoker.app.PREPARE_SELECTED_GAME"
        const val EXTRA_GAME = "game"
        private const val TAG = "GamingModeService"
        @Volatile var isRunning: Boolean = false
            private set
        private const val REQUEST_STOP = 0
    }
}
