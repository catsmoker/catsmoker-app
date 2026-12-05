package com.catsmoker.app.screens.gaming.mode

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.NotificationManager.INTERRUPTION_FILTER_NONE
import android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.service.notification.Condition
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import com.catsmoker.app.R
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.system.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns only the DND change made by a Gaming Mode session. */
internal class GamingDoNotDisturb(
    private val context: Context,
    private val prefs: SharedPreferences,
) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val conditionId = "condition://${context.packageName}/gaming-session".toUri()

    fun isAllowed() = GamingAccessConsent.allows(context, GamingAccessConsent.NOTIFICATIONS)

    enum class Result { SKIPPED, ACTIVE, DENIED, FAILED }

    suspend fun engage(): Result {
        if (!isAllowed()) return Result.SKIPPED
        val nm = notifications ?: return Result.FAILED
        val applied = try {
            if (!nm.isNotificationPolicyAccessGranted) return Result.DENIED
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                engageRule(nm)
            } else legacyDndLock.withLock {
                val before = nm.currentInterruptionFilter
                if (before == INTERRUPTION_FILTER_NONE) return Result.ACTIVE
                if (before == INTERRUPTION_FILTER_UNKNOWN || !saveRestoreRecord(before)) {
                    return Result.FAILED
                }
                nm.setInterruptionFilter(INTERRUPTION_FILTER_NONE)
                await { nm.currentInterruptionFilter == INTERRUPTION_FILTER_NONE }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return Result.DENIED
        } catch (_: RuntimeException) {
            false
        }
        return if (applied) Result.ACTIVE else Result.FAILED
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private suspend fun engageRule(nm: NotificationManager): Boolean {
        // Record before creating the rule. Its condition URI identifies it even if we die before
        // addAutomaticZenRule returns. The standalone Focus Mode switch owns a different rule.
        if (!saveRestoreRecord(INTERRUPTION_FILTER_UNKNOWN)) return false
        val name = context.getString(R.string.gt_gm_title)
        val rule = AutomaticZenRule.Builder(name, conditionId)
            .setConfigurationActivity(ComponentName(context, MainActivity::class.java))
            .setInterruptionFilter(INTERRUPTION_FILTER_NONE)
            .setEnabled(true)
            .build()
        val id = nm.addAutomaticZenRule(rule)
        nm.setAutomaticZenRuleState(id, Condition(conditionId, name, Condition.STATE_TRUE, Condition.SOURCE_CONTEXT))
        return await { nm.getAutomaticZenRuleState(id) == Condition.STATE_TRUE }
    }

    suspend fun restore(previousReleaseFilter: Int?): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            legacyDndLock.withLock { restoreRecorded(previousReleaseFilter) }
        } else {
            restoreRecorded(previousReleaseFilter)
        }

    private suspend fun restoreRecorded(previousReleaseFilter: Int?): Boolean {
        val recorded = prefs.contains(RESTORE_KEY)
        val before = if (recorded) prefs.getInt(RESTORE_KEY, INTERRUPTION_FILTER_UNKNOWN)
            else previousReleaseFilter ?: return true
        val nm = notifications ?: return false
        return try {
            val restored = if (recorded && before == INTERRUPTION_FILTER_UNKNOWN) {
                if (!nm.isNotificationPolicyAccessGranted) return false
                val rules = nm.automaticZenRules.filterValues { it.conditionId == conditionId }
                rules.keys.forEach { nm.removeAutomaticZenRule(it) }
                nm.automaticZenRules.values.none { it.conditionId == conditionId }
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                restoreFilter(nm, before)
            } else if (!recorded) {
                restoreLegacyRule(nm)
            } else {
                // The recorded global filter belongs to the pre-upgrade OS.
                true
            }
            restored && (!recorded || prefs.commitRecoveryRecord { remove(RESTORE_KEY) })
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun restoreLegacyRule(nm: NotificationManager): Boolean {
        if (!nm.isNotificationPolicyAccessGranted) return false
        // Older releases used the implicit rule on AOSP builds with Modes enabled.
        // If the old OS used global DND instead, leave the manual/user state untouched.
        val id = "implicit_${context.packageName}"
        if (nm.getAutomaticZenRule(id)?.interruptionFilter != INTERRUPTION_FILTER_NONE) return true
        return nm.removeAutomaticZenRule(id) || nm.getAutomaticZenRule(id) == null
    }

    private suspend fun restoreFilter(nm: NotificationManager, before: Int): Boolean {
        if (before == INTERRUPTION_FILTER_UNKNOWN) return true
        // On older Android the setter changes the global filter. Leave a different filter the
        // user selected during the session in place.
        if (nm.currentInterruptionFilter != INTERRUPTION_FILTER_NONE) return true
        if (!nm.isNotificationPolicyAccessGranted) return false
        if (before == INTERRUPTION_FILTER_NONE) return true
        nm.setInterruptionFilter(before)
        return await { nm.currentInterruptionFilter == before }
    }

    private fun saveRestoreRecord(filter: Int): Boolean =
        prefs.commitRecoveryRecord { putInt(RESTORE_KEY, filter) }

    // Android applies a filter change asynchronously; verify before reporting it as applied.
    private suspend fun await(check: () -> Boolean): Boolean {
        repeat(6) {
            if (check()) return true
            delay(50)
        }
        return check()
    }

    companion object {
        internal val legacyDndLock = Mutex()
        private const val RESTORE_KEY = "session_dnd_restore_filter"

        internal fun hasLegacyRestoreRecord(prefs: SharedPreferences): Boolean = prefs.contains(RESTORE_KEY)
    }
}
