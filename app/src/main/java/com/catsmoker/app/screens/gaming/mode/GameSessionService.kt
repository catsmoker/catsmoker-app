package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.R

import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.apps.ForegroundWatcher
import com.catsmoker.app.platform.notifications.CatsmokerNotifications
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.system.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import org.json.JSONObject
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Watches the foreground app and starts Gaming Mode when a library game comes up, stopping
 * it when the game is left — the auto session.
 *
 * The shape mirrors [com.catsmoker.app.screens.gaming.apps.AutoForceStopService]:
 * same usage-events poll, same per-cycle privilege and usage-access checks named in the
 * notification, same single stop path. Two deliberate differences: the poll runs every 3 s
 * instead of 2 (game switches are slower than app switches, and the cheaper cadence is free
 * battery), and this service never touches other apps — it only drives the engine.
 *
 * Ownership rule: this service starts Gaming Mode only when the engine is Idle, and stops it
 * only while the package it recorded is the one the engine is running. A manual activation —
 * the engine busy with no recorded session — is left alone entirely, so leaving the game later
 * cannot revert the user's own mode. Gaming Mode also runs its own foreground service while
 * active, so a manual session shows two notifications by design (this one watching, that one
 * holding settings); an auto session shows this one, and the in-app engine keeps it alive
 * through the same process.
 */
@AndroidEntryPoint
class GameSessionService : Service() {

    @Inject
    lateinit var shellRunner: ShellRunner

    @Inject
    lateinit var gamingEngine: GamingEngine

    @Inject
    lateinit var sessionManager: GameSessionManager
    @Inject lateinit var automation: com.catsmoker.app.screens.gaming.automation.GameAutomation

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private var pollingJob: Job? = null

    /** Last text pushed to the notification, so an unchanged status is not re-posted. */
    private var lastStatus: String? = null

    companion object {
        private const val CHANNEL_ID = "game_session_channel"
        private const val NOTIF_ID = 106
        private const val POLL_INTERVAL_MS = 3000L
        private const val REQUEST_STOP = 0
        private val RESTORE_SUCCESS_CODES = setOf("restored", "nothing_to_restore")

        /** Delivered by the notification's Stop button and by [stop]; stopSelf() answers it. */
        const val ACTION_STOP = "com.catsmoker.app.action.STOP_GAME_SESSION"

        /** Sent when the switch must flip ON, i.e. the watch really started and passed its gate. */
        const val ACTION_SERVICE_STARTED = "com.catsmoker.app.action.GAME_SESSION_STARTED"

        /** Sent when the service ends from any path, so the switch reflects the service. */
        const val ACTION_SERVICE_STOPPED = "com.catsmoker.app.action.GAME_SESSION_STOPPED"

        /** @return false when the platform refused the foreground start, so the caller can say so. */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, GameSessionService::class.java))
            true
        } catch (_: Exception) {
            false
        }

        fun stop(context: Context): Boolean = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GameSessionService::class.java).setAction(ACTION_STOP)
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
            CatsmokerNotifications.attachOwner(this, "GameSession")
            foregroundReady = true
        } catch (_: Exception) {
            // Foreground start refused: there is no live watch, so report the stop rather than
            // leaving the card claiming the session monitor is armed.
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // onCreate already reported the stop and called stopSelf() when the foreground start was
        // refused; Android still delivers this call, so it must not start the loop or announce a
        // STARTED state for a service that is already going away.
        if (!foregroundReady) return START_NOT_STICKY
        // Consent, usage access and a privileged channel are all re-checked live here: without
        // any one of them this service can neither see the foreground app nor start Gaming Mode.
        if (!GamingAccessConsent.allows(this, GamingAccessConsent.USAGE) ||
            !hasUsageAccess() ||
            !shellRunner.hasPrivilege()
        ) {
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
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
        var lastEventTime = System.currentTimeMillis() - POLL_INTERVAL_MS

        while (true) {
            delay(POLL_INTERVAL_MS.milliseconds)
            // Re-checked every cycle: a revoked consent, a withdrawn usage grant or a dead
            // privileged channel ends the watch instead of letting it claim to be watching.
            if (!GamingAccessConsent.allows(this, GamingAccessConsent.USAGE) ||
                !hasUsageAccess() ||
                !shellRunner.hasPrivilege()
            ) {
                sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
                stopSelf()
                return
            }

            if (!sessionManager.isEnabled()) {
                postStatus(getString(R.string.gt_svc_session_off))
                continue
            }

            val now = System.currentTimeMillis()
            val current = queryLatestForegroundPackage(usageStatsManager, lastEventTime, now)
            lastEventTime = now

            // Whose session the engine is running decides what this tick may do. A session this
            // monitor started keeps the engine busy on purpose; the old "any non-idle engine is a
            // manual one" rule released the monitor's own record on the very next tick, so the
            // game it had just started for was re-labelled manual, logged as "watch released", and
            // never stopped when the game was left. Ownership is the recorded package, not the
            // engine being busy.
            when (
                GameSessionDecider.ownership(
                    engineBusy = gamingEngine.state.value !is GamingModeState.Idle,
                    recordedPkg = sessionManager.sessionActivePkg.value
                )
            ) {
                GameSessionDecider.Ownership.Manual -> {
                    postStatus(getString(R.string.gt_svc_session_manual))
                    continue
                }
                // The user turned the session off by hand; the record outlived the engine. Left
                // in place, the next manual activation would look like the monitor's own and be
                // reverted when its game is left.
                GameSessionDecider.Ownership.Stale -> sessionManager.releaseByUser()
                GameSessionDecider.Ownership.Self -> Unit
            }

            // With the stale record gone, "library game in the foreground, nothing recorded" is
            // the state that starts a session — so the game the user just switched the mode off
            // for would be switched back on every 3 s. The veto holds until they leave it.
            if (sessionManager.isUserStopped(current)) {
                postStatus(getString(R.string.gt_svc_session_watching))
                continue
            }

            when (val action = sessionManager.decide(current)) {
                is GameSessionDecider.Action.Start -> {
                    automation.prepareFromUi(action.pkg).await()
                    if (gamingEngine.state.value is GamingModeState.Active) {
                        sessionManager.commit(action)
                        postStatus(getString(R.string.gt_svc_session_active, action.pkg))
                    } else {
                        // No holder was committed; drop any tentative record without arming the
                        // user-stop veto so the next sighting can retry honestly.
                        sessionManager.release()
                        postStatus(getString(R.string.gt_svc_session_watching))
                    }
                }
                is GameSessionDecider.Action.Stop -> {
                    val response = automation.restoreFromUi().await()
                    val restored = automationResultCode(response) in RESTORE_SUCCESS_CODES ||
                        gamingEngine.state.value is GamingModeState.Idle
                    if (restored) sessionManager.commit(action)
                    val active = sessionManager.sessionActivePkg.value
                    postStatus(
                        if (active != null && gamingEngine.state.value !is GamingModeState.Idle)
                            getString(R.string.gt_svc_session_active, active)
                        else getString(R.string.gt_svc_session_watching)
                    )
                }
                is GameSessionDecider.Action.Switch -> {
                    val restoreResponse = automation.restoreFromUi().await()
                    val restoreCode = automationResultCode(restoreResponse)
                    if (restoreCode !in RESTORE_SUCCESS_CODES) {
                        if (gamingEngine.state.value is GamingModeState.Idle) sessionManager.release()
                        postStatus(getString(R.string.gt_svc_session_watching))
                        continue
                    }
                    automation.prepareFromUi(action.to).await()
                    if (gamingEngine.state.value is GamingModeState.Active) {
                        sessionManager.commit(action)
                        postStatus(getString(R.string.gt_svc_session_active, action.to))
                    } else {
                        // The old session was already restored; clear its holder without the
                        // false user-stop veto and let the next tick retry the new game.
                        if (gamingEngine.state.value is GamingModeState.Idle) sessionManager.release()
                        postStatus(getString(R.string.gt_svc_session_watching))
                    }
                }
                GameSessionDecider.Action.Noop -> {
                    val active = sessionManager.sessionActivePkg.value
                    postStatus(
                        if (active != null) getString(R.string.gt_svc_session_active, active)
                        else getString(R.string.gt_svc_session_watching)
                    )
                }
            }
        }
    }

    private fun automationResultCode(response: String): String =
        runCatching { JSONObject(response).optString("result") }.getOrDefault("")

    private fun hasUsageAccess(): Boolean = ForegroundWatcher.hasUsageAccess(this)

    private fun queryLatestForegroundPackage(
        usm: UsageStatsManager,
        begin: Long,
        end: Long
    ): String? = ForegroundWatcher.queryLatestForegroundPackage(this, usm, begin, end)

    private fun postStatus(text: String) {
        if (text == lastStatus) return
        lastStatus = text
        val nm = getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS withdrawn mid-session: the watch keeps its real state and the
            // UI still follows the STARTED/STOPPED broadcasts.
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        CatsmokerNotifications.ensureGroup(nm)
        nm.createNotificationChannel(
            CatsmokerNotifications.channel(CHANNEL_ID, getString(R.string.gt_svc_session_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String): android.app.Notification {
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val stop = android.app.PendingIntent.getForegroundService(
            this,
            REQUEST_STOP,
            Intent(this, GameSessionService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.gt_svc_session_title))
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
        CatsmokerNotifications.detachOwner(this, "GameSession")
        // Ending the watch must not strand a session: whatever this service started is
        // reverted through the engine, like switching the card off by hand. A fresh scope —
        // the revert must outlive the job cancelled below, or the cancel wins the race and
        // the settings stay held with nothing watching them.
        CoroutineScope(Dispatchers.IO).launch {
            if (sessionManager.sessionActivePkg.value != null) {
                automation.restoreFromUi().await()
                sessionManager.release()
            }
        }
        pollingJob?.cancel()
        job.cancel()
        sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
        super.onDestroy()
    }
}
