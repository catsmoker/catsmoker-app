package com.catsmoker.app.platform.permissions

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.app.Application
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.platform.storage.StorageAccess
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.catsmoker.app.format.ignoreFailure

enum class AppPermission {
    NOTIFICATIONS, RECORD_AUDIO, BLUETOOTH, LEGACY_STORAGE, ALL_FILES, BATTERY_EXEMPTION,
    OVERLAY, USAGE, DO_NOT_DISTURB, WRITE_SETTINGS, WRITE_SECURE_SETTINGS,
    DEVELOPER_OPTIONS
}

data class AndroidAccess(
    private val permissions: Map<AppPermission, AccessStatus> = emptyMap(),
    val usageConsent: Boolean = false,
    val notificationConsent: Boolean = false,
    val inventoryConsent: Boolean = false
) {
    operator fun get(permission: AppPermission): AccessStatus =
        permissions[permission] ?: AccessStatus.VERIFYING

    val canMonitorGames: Boolean get() = usageConsent && this[AppPermission.USAGE].isGranted

    internal fun withStatus(permission: AppPermission, status: AccessStatus): AndroidAccess =
        copy(permissions = permissions + (permission to status))
}

/**
 * Process-wide Android access. Callbacks are invalidation signals; the OS, rather than an
 * activity result or a previously displayed value, decides whether access is available.
 */
@Singleton
class PermissionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shellRunner: ShellRunner
) : Application.ActivityLifecycleCallbacks {
    private val lock = Any()
    private val pendingLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val pending = mutableSetOf<AppPermission>()
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val consentPrefs = context.getSharedPreferences(GamingAccessConsent.PREFS, Context.MODE_PRIVATE)
    private val _android = MutableStateFlow(AndroidAccess())
    val android = _android.asStateFlow()
    val root = shellRunner.rootAccessStatus
    val shizuku = shellRunner.shizukuAccessState

    private val _foreground = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val foreground = _foreground.asSharedFlow()

    private val observedOps = buildMap {
        put(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, AppPermission.OVERLAY)
        put(AppOpsManager.OPSTR_GET_USAGE_STATS, AppPermission.USAGE)
        put(AppOpsManager.OPSTR_WRITE_SETTINGS, AppPermission.WRITE_SETTINGS)
        put(AppOpsManager.OPSTR_RECORD_AUDIO, AppPermission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            put(AppOpsManager.OPSTR_READ_EXTERNAL_STORAGE, AppPermission.LEGACY_STORAGE)
            put(AppOpsManager.OPSTR_WRITE_EXTERNAL_STORAGE, AppPermission.LEGACY_STORAGE)
        }
        StorageAccess.modernAccessOp?.let { put(it, AppPermission.ALL_FILES) }
    }
    private val opListener = AppOpsManager.OnOpChangedListener { op, pkg ->
        if (pkg == context.packageName) observedOps[op]?.let { refresh(it) }
    }
    private val consentListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        synchronized(lock) { _android.value = withConsent(_android.value) }
    }

    // CatsmokerApp starts this singleton once, before any activity is resumed.
    fun start(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
        observedOps.keys.forEach { op ->
            // Some OEMs reject watching particular operations. Resume and check() still read them.
            ignoreFailure { appOps?.startWatchingMode(op, context.packageName, opListener) }
        }
        consentPrefs.registerOnSharedPreferenceChangeListener(consentListener)
        val filter = IntentFilter(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            filter.addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED ->
                        refresh(AppPermission.DO_NOT_DISTURB)
                    NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED -> refresh(AppPermission.NOTIFICATIONS)
                }
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh(AppPermission.DEVELOPER_OPTIONS)
            }
        )
        scope.launch {
            for (request in refreshRequests) {
                val permissions = synchronized(pendingLock) {
                    pending.toList().also { pending.clear() }
                }
                synchronized(lock) {
                    var result = _android.value
                    for (permission in permissions) result = result.withStatus(permission, probe(permission))
                    _android.value = withConsent(result)
                }
            }
        }
        refresh()
        shellRunner.refreshRootPermission()
    }

    fun refresh(vararg permissions: AppPermission) {
        synchronized(pendingLock) {
            if (permissions.isEmpty()) pending.addAll(AppPermission.entries)
            else pending.addAll(permissions)
        }
        refreshRequests.trySend(Unit)
    }

    /**
     * Re-probes both privileged channels and every Android grant in one go. Used on foreground
     * return and by screens whose "sync" action means "ask the device again".
     */
    fun refreshPrivileges() {
        shellRunner.refreshRootPermission()
        shellRunner.refreshShizukuPermission()
        refresh()
    }

    /** Recheck at a protected operation and publish the result to every observer. */
    fun check(permission: AppPermission): Boolean = checkStatus(permission).isGranted

    /** Live probe that publishes and returns the full status, including UNSUPPORTED/VERIFYING. */
    fun checkStatus(permission: AppPermission): AccessStatus = synchronized(lock) {
        val status = probe(permission)
        _android.value = _android.value.withStatus(permission, status)
        status
    }

    private fun withConsent(access: AndroidAccess) = access.copy(
        usageConsent = GamingAccessConsent.allows(context, GamingAccessConsent.USAGE),
        notificationConsent = GamingAccessConsent.allows(context, GamingAccessConsent.NOTIFICATIONS),
        inventoryConsent = GamingAccessConsent.allows(context, GamingAccessConsent.INVENTORY)
    )

    /** Live storage capability matching the tools gate: all-files on R+ where compiled, legacy before. */
    fun hasStorageGrant(): Boolean {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && StorageAccess.modernAccessOp != null
        val permission = if (modern) AppPermission.ALL_FILES else AppPermission.LEGACY_STORAGE
        return checkStatus(permission).isGranted
    }

    /**
     * Whether the cleaner has any channel it can work through: a live storage grant, or a
     * privileged shell that can read `Android/data` directly.
     *
     * The two are alternatives, not a pair — the Play build has no all-files grant at all and
     * relies on the shell, while a stock full build can work with the grant alone. Requiring the
     * storage grant on its own would disarm a working schedule on the Play distribution.
     */
    fun hasFileAccessChannel(): Boolean = hasStorageGrant() || shellRunner.hasPrivilege()

    private fun runtime(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun probe(permission: AppPermission): AccessStatus {
        return try {
            val granted = when (permission) {
            AppPermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
            AppPermission.RECORD_AUDIO -> runtime(Manifest.permission.RECORD_AUDIO)
            AppPermission.BLUETOOTH -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runtime(Manifest.permission.BLUETOOTH_CONNECT)
            } else return AccessStatus.UNSUPPORTED
            AppPermission.LEGACY_STORAGE -> if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                runtime(Manifest.permission.READ_EXTERNAL_STORAGE) &&
                    runtime(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else return AccessStatus.UNSUPPORTED
            AppPermission.ALL_FILES -> if (StorageAccess.modernAccessOp != null) {
                StorageAccess.hasModernAccess()
            } else return AccessStatus.UNSUPPORTED
            AppPermission.BATTERY_EXEMPTION -> context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) ?: return AccessStatus.UNAVAILABLE
            AppPermission.OVERLAY -> Settings.canDrawOverlays(context)
            AppPermission.USAGE -> appOps?.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )?.let { it == AppOpsManager.MODE_ALLOWED } ?: return AccessStatus.UNAVAILABLE
            AppPermission.DO_NOT_DISTURB -> notifications?.isNotificationPolicyAccessGranted
                ?: return AccessStatus.UNAVAILABLE
            AppPermission.WRITE_SETTINGS -> Settings.System.canWrite(context)
            AppPermission.WRITE_SECURE_SETTINGS -> runtime(Manifest.permission.WRITE_SECURE_SETTINGS)
            AppPermission.DEVELOPER_OPTIONS -> Settings.Global.getInt(
                context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0
            ) != 0
            }
            if (granted) AccessStatus.GRANTED else AccessStatus.DENIED
        } catch (_: Exception) {
            AccessStatus.UNAVAILABLE
        }
    }

    override fun onActivityResumed(activity: Activity) {
        refreshPrivileges()
        _foreground.tryEmit(Unit)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

}
