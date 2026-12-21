package com.catsmoker.app.screens.permissions

import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AccessStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The direct-toggle rules for the three optional gaming-access rows.
 *
 * The promise these tests hold: a switch can never read ON for a usage/DND permission Android has
 * not granted, turning a row OFF revokes the opt-in at once, and finishing the flow can never
 * store consent for a permission the user did not get.
 */
class GamingAccessRulesTest {

    @Test
    fun usageAndDndNeverAppearEnabledWhileAndroidIsDenied() {
        for (key in listOf(GamingAccessConsent.USAGE, GamingAccessConsent.NOTIFICATIONS)) {
            assertFalse(
                "consent must not read ON while Android is DENIED",
                GamingAccessRules.isEffectivelyEnabled(key, consent = true, android = AccessStatus.DENIED)
            )
            assertEquals(
                GamingAccessStatus.AWAITING_ANDROID,
                GamingAccessStatus.of(key, consent = true, android = AccessStatus.DENIED)
            )
        }
    }

    @Test
    fun usageAndDndAreEnabledOnlyWithBothConsentAndTheOsGrant() {
        for (key in listOf(GamingAccessConsent.USAGE, GamingAccessConsent.NOTIFICATIONS)) {
            assertTrue(
                GamingAccessRules.isEffectivelyEnabled(key, consent = true, android = AccessStatus.GRANTED)
            )
            assertEquals(
                GamingAccessStatus.GRANTED,
                GamingAccessStatus.of(key, consent = true, android = AccessStatus.GRANTED)
            )
            // The OS grant alone is not enough: without the opt-in the row is off.
            assertFalse(
                GamingAccessRules.isEffectivelyEnabled(key, consent = false, android = AccessStatus.GRANTED)
            )
        }
    }

    @Test
    fun togglingUsageOrDndOnDoesNotPersistConsentBeforeTheGrant() {
        for (key in listOf(GamingAccessConsent.USAGE, GamingAccessConsent.NOTIFICATIONS)) {
            assertFalse(GamingAccessRules.consentAfterToggleOn(key, AccessStatus.DENIED))
            assertTrue(GamingAccessRules.consentAfterToggleOn(key, AccessStatus.GRANTED))
        }
    }

    @Test
    fun installedAppsToggleOnStoresItsConsentImmediately() {
        // No Android grant sits behind the inventory opt-in, so the gesture is the whole grant.
        assertTrue(GamingAccessRules.consentAfterToggleOn(GamingAccessConsent.INVENTORY, AccessStatus.DENIED))
        assertTrue(
            GamingAccessRules.isEffectivelyEnabled(
                GamingAccessConsent.INVENTORY, consent = true, android = AccessStatus.DENIED
            )
        )
    }

    @Test
    fun returningFromSettingsStoresConsentOnlyWhenTheGrantIsThere() {
        for (key in listOf(GamingAccessConsent.USAGE, GamingAccessConsent.NOTIFICATIONS)) {
            assertTrue(GamingAccessRules.consentAfterSystemReturn(key, AccessStatus.GRANTED))
            assertFalse(GamingAccessRules.consentAfterSystemReturn(key, AccessStatus.DENIED))
            assertFalse(GamingAccessRules.consentAfterSystemReturn(key, AccessStatus.VERIFYING))
        }
    }

    @Test
    fun togglingOffRevokesConsent() {
        assertFalse(GamingAccessRules.consentAfterToggleOff())
    }

    @Test
    fun turningOffWhileAndroidStillAllowsItIsReportedHonestly() {
        // Consent withdrawn in CatSmoker, Android access still granted: say so instead of
        // pretending the OS revoked it.
        assertEquals(
            GamingAccessStatus.DISABLED_IN_APP,
            GamingAccessStatus.of(GamingAccessConsent.USAGE, consent = false, android = AccessStatus.GRANTED)
        )
        assertEquals(
            GamingAccessStatus.NOT_GRANTED,
            GamingAccessStatus.of(GamingAccessConsent.USAGE, consent = false, android = AccessStatus.DENIED)
        )
    }

    @Test
    fun verifyingIsNeitherGrantedNorDenied() {
        assertEquals(
            GamingAccessStatus.VERIFYING,
            GamingAccessStatus.of(GamingAccessConsent.USAGE, consent = true, android = AccessStatus.VERIFYING)
        )
        assertEquals(
            GamingAccessStatus.UNAVAILABLE,
            GamingAccessStatus.of(
                GamingAccessConsent.NOTIFICATIONS, consent = true, android = AccessStatus.UNAVAILABLE
            )
        )
        assertEquals(
            GamingAccessStatus.UNSUPPORTED,
            GamingAccessStatus.of(GamingAccessConsent.USAGE, consent = true, android = AccessStatus.UNSUPPORTED)
        )
        assertEquals(
            GamingAccessStatus.DISCONNECTED,
            GamingAccessStatus.of(GamingAccessConsent.USAGE, consent = true, android = AccessStatus.DISCONNECTED)
        )
    }

    @Test
    fun finishingNeverSavesConsentForAnUngrantedPermission() {
        assertTrue(GamingAccessRules.consentOnFinish(GamingAccessConsent.INVENTORY, true, AccessStatus.DENIED))
        assertFalse(GamingAccessRules.consentOnFinish(GamingAccessConsent.INVENTORY, false, AccessStatus.GRANTED))
        assertFalse(GamingAccessRules.consentOnFinish(GamingAccessConsent.USAGE, true, AccessStatus.DENIED))
        assertTrue(GamingAccessRules.consentOnFinish(GamingAccessConsent.USAGE, true, AccessStatus.GRANTED))
        assertFalse(GamingAccessRules.consentOnFinish(GamingAccessConsent.USAGE, false, AccessStatus.GRANTED))
        assertFalse(
            GamingAccessRules.consentOnFinish(GamingAccessConsent.NOTIFICATIONS, true, AccessStatus.VERIFYING)
        )
    }
}
