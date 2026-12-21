package com.catsmoker.app.screens.permissions

import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AccessStatus

/**
 * What one optional gaming-access row shows, derived from live state only.
 *
 * The three rows are different mechanisms, which is why one rule set serves all of them:
 * - **Installed apps** ([GamingAccessConsent.INVENTORY]) needs no Android grant at all — the
 *   CatSmoker opt-in *is* the access.
 * - **Foreground app** ([GamingAccessConsent.USAGE]) and **Do Not Disturb during games**
 *   ([GamingAccessConsent.NOTIFICATIONS]) need both: the CatSmoker opt-in and the Android grant
 *   the opt-in points at (usage-access appop, notification-policy access).
 *
 * The screen used to hold a draft checkbox that could read ON while Android had never granted
 * anything. Now every state below is a function of the stored opt-in and the live OS status, so a
 * switch cannot show ON for a permission the system has not granted.
 */
internal enum class GamingAccessStatus {
    /** Off in CatSmoker and not granted by Android. */
    NOT_GRANTED,

    /** Opted in, but Android has not granted the access the opt-in needs. */
    AWAITING_ANDROID,

    /** Off in CatSmoker while Android still allows it — said plainly, not hidden. */
    DISABLED_IN_APP,

    VERIFYING,
    DISCONNECTED,
    UNAVAILABLE,
    UNSUPPORTED,
    GRANTED;

    companion object {
        fun of(key: String, consent: Boolean, android: AccessStatus = AccessStatus.GRANTED): GamingAccessStatus {
            if (GamingAccessRules.requiresAndroidGrant(key)) {
                when (android) {
                    AccessStatus.VERIFYING -> return VERIFYING
                    AccessStatus.DISCONNECTED -> return DISCONNECTED
                    AccessStatus.UNAVAILABLE -> return UNAVAILABLE
                    AccessStatus.UNSUPPORTED -> return UNSUPPORTED
                    AccessStatus.DENIED, AccessStatus.GRANTED -> Unit
                }
            }
            val androidOk = GamingAccessRules.androidGranted(key, android)
            return when {
                consent && androidOk -> GRANTED
                consent && !androidOk -> AWAITING_ANDROID
                !consent && androidOk && GamingAccessRules.requiresAndroidGrant(key) -> DISABLED_IN_APP
                else -> NOT_GRANTED
            }
        }
    }
}

/**
 * The direct-toggle rules, as pure functions so the "never fake ON" promise is unit-tested.
 *
 * Toggling a switch ON is the request: inventory is stored at once, while usage and Do Not Disturb
 * open their Android screen and only become ON once the OS actually reports the grant.
 */
internal object GamingAccessRules {

    /** Installed apps needs only the CatSmoker opt-in; the other two point at an Android grant. */
    fun requiresAndroidGrant(key: String): Boolean = key != GamingAccessConsent.INVENTORY

    /** Whether Android currently grants what this row needs. */
    fun androidGranted(key: String, android: AccessStatus): Boolean =
        !requiresAndroidGrant(key) || android == AccessStatus.GRANTED

    /**
     * The switch's checked state: the opt-in AND (for usage/DND) the live OS grant.
     * This is what makes it impossible for a row to read ON while Android says no.
     */
    fun isEffectivelyEnabled(key: String, consent: Boolean, android: AccessStatus): Boolean =
        consent && androidGranted(key, android)

    /**
     * The consent to persist right after a toggle-ON gesture.
     *
     * Inventory is granted by the gesture itself. Usage and DND are not: their consent is saved
     * only after the user returns from Android settings with the grant in place.
     */
    fun consentAfterToggleOn(key: String, android: AccessStatus): Boolean =
        !requiresAndroidGrant(key) || android == AccessStatus.GRANTED

    /** The consent to persist when the user comes back from the Android settings screen. */
    fun consentAfterSystemReturn(key: String, android: AccessStatus): Boolean =
        android == AccessStatus.GRANTED

    /**
     * The consent to persist when the flow finishes.
     *
     * A requested row is saved only when Android actually grants it, so finishing the flow (or
     * reopening Settings and pressing Finish) can never write "allowed" for a permission the user
     * never gave.
     */
    fun consentOnFinish(key: String, requested: Boolean, android: AccessStatus): Boolean =
        requested && (!requiresAndroidGrant(key) || android == AccessStatus.GRANTED)

    /** Toggling OFF always revokes the CatSmoker opt-in immediately. */
    fun consentAfterToggleOff(): Boolean = false
}
