package com.catsmoker.app.screens.gaming.mode

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.NotificationManager.INTERRUPTION_FILTER_ALL
import android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
import android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.service.notification.Condition
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import com.catsmoker.app.R
import com.catsmoker.app.system.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock

/** The standalone switch never reads or deletes the Gaming Mode session's rule. */
internal class StandaloneFocusMode(private val context: Context, private val prefs: SharedPreferences) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val conditionId = "condition://${context.packageName}/standalone-focus".toUri()

    fun hasAccess(): Boolean = notifications?.isNotificationPolicyAccessGranted == true

    fun active(): Boolean? = runCatching {
        val nm = notifications ?: return null
        if (!hasAccess()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val rules = nm.automaticZenRules.filterValues { it.conditionId == conditionId }
            val states = rules.filterValues { it.isEnabled }.keys.map(nm::getAutomaticZenRuleState)
            when {
                Condition.STATE_TRUE in states -> true
                states.any { it != Condition.STATE_FALSE } -> null
                else -> false
            }
        } else {
            val filter = nm.currentInterruptionFilter
            if (filter == INTERRUPTION_FILTER_UNKNOWN) null
            else prefs.contains(RESTORE_KEY) && filter == INTERRUPTION_FILTER_PRIORITY
        }
    }.getOrNull()

    suspend fun setEnabled(enabled: Boolean): Boolean {
        val nm = notifications ?: return false
        return try {
            if (!hasAccess()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                changeRule(nm, enabled)
                await {
                    if (enabled) active() == true
                    else hasAccess() && nm.automaticZenRules.values.none { it.conditionId == conditionId }
                }
            } else GamingDoNotDisturb.legacyDndLock.withLock {
                if (GamingDoNotDisturb.hasLegacyRestoreRecord(prefs)) return false
                if (!hasAccess()) return false
                changeLegacyFilter(nm, enabled)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun changeRule(nm: NotificationManager, enabled: Boolean) {
        val rules = nm.automaticZenRules.filterValues { it.conditionId == conditionId }
        if (!enabled) {
            rules.keys.forEach { nm.removeAutomaticZenRule(it) }
            return
        }
        if (active() == true) return
        rules.keys.forEach { nm.removeAutomaticZenRule(it) }
        val name = context.getString(R.string.gt_tool_dnd_title)
        val rule = AutomaticZenRule.Builder(name, conditionId)
            .setConfigurationActivity(ComponentName(context, MainActivity::class.java))
            .setInterruptionFilter(INTERRUPTION_FILTER_PRIORITY)
            .setEnabled(true)
            .build()
        val id = nm.addAutomaticZenRule(rule)
        nm.setAutomaticZenRuleState(id, Condition(conditionId, name, Condition.STATE_TRUE, Condition.SOURCE_CONTEXT))
    }

    private suspend fun changeLegacyFilter(nm: NotificationManager, enabled: Boolean): Boolean {
        val current = nm.currentInterruptionFilter
        if (current == INTERRUPTION_FILTER_UNKNOWN) return false
        if (enabled) {
            if (active() == true) return true
            // Older Android exposes only a global filter; don't take over existing user DND.
            if (current != INTERRUPTION_FILTER_ALL) return false
            if (!prefs.commitRecoveryRecord { putInt(RESTORE_KEY, current) }) return false
            nm.setInterruptionFilter(INTERRUPTION_FILTER_PRIORITY)
            return await { active() == true }
        }
        if (!prefs.contains(RESTORE_KEY)) return true
        val previous = prefs.getInt(RESTORE_KEY, INTERRUPTION_FILTER_ALL)
        if (current == INTERRUPTION_FILTER_PRIORITY) {
            nm.setInterruptionFilter(previous)
            if (!await { nm.currentInterruptionFilter == previous }) return false
        }
        return prefs.commitRecoveryRecord { remove(RESTORE_KEY) }
    }

    private suspend fun await(check: () -> Boolean): Boolean {
        repeat(6) {
            if (check()) return true
            delay(50)
        }
        return check()
    }

    private companion object {
        const val RESTORE_KEY = "standalone_focus_restore_filter"
    }
}
