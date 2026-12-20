package com.catsmoker.app.platform.permissions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grouping rules for the requirement gate.
 *
 * The gate must never claim an action is allowed while any required item is missing, must never
 * treat an unsupported requirement as a missing grant (there would be no button that could ever
 * satisfy it), and must let an "any one of these" group pass on the first granted alternative.
 */
class RequirementClassifierTest {

    private fun item(
        requirement: FeatureRequirement,
        status: AccessStatus,
        fixType: RequirementFixType? = null
    ) = RequirementItem(
        requirement = requirement,
        status = status,
        titleRes = 1,
        descriptionRes = 2,
        fixType = fixType
    )

    @Test
    fun consentAndOsGrantAreBothRequired() {
        val consent = FeatureRequirement.Consent("usage")
        val permission = FeatureRequirement.Android(AppPermission.USAGE)

        // The OS grant alone is not enough: the explicit opt-in is a separate requirement.
        val withoutConsent = RequirementClassifier.classify(listOf(consent, permission)) { req ->
            when (req) {
                consent -> item(req, AccessStatus.DENIED, RequirementFixType.CONSENT_OPT_IN)
                else -> item(req, AccessStatus.GRANTED)
            }
        }
        assertFalse(withoutConsent.isSatisfied)
        assertEquals(1, withoutConsent.missing.size)
        assertEquals(consent, withoutConsent.missing.single().requirement)
        assertEquals(RequirementFixType.CONSENT_OPT_IN, withoutConsent.missing.single().fixType)

        // The consent alone is not enough either.
        val withoutGrant = RequirementClassifier.classify(listOf(consent, permission)) { req ->
            when (req) {
                permission -> item(req, AccessStatus.DENIED, RequirementFixType.SETTINGS_INTENT)
                else -> item(req, AccessStatus.GRANTED)
            }
        }
        assertFalse(withoutGrant.isSatisfied)
        assertEquals(permission, withoutGrant.missing.single().requirement)

        // Only both together satisfy the gate.
        val both = RequirementClassifier.classify(listOf(consent, permission)) { req ->
            item(req, AccessStatus.GRANTED)
        }
        assertTrue(both.isSatisfied)
        assertEquals(2, both.satisfied.size)
    }

    @Test
    fun verifyingIsMissingAndNeverCountedAsGranted() {
        val permission = FeatureRequirement.Android(AppPermission.NOTIFICATIONS)
        val report = RequirementClassifier.classify(listOf(permission)) { req ->
            item(req, AccessStatus.VERIFYING)
        }
        assertFalse(report.isSatisfied)
        assertTrue(report.satisfied.isEmpty())
        assertEquals(AccessStatus.VERIFYING, report.missing.single().status)
        // VERIFYING is not "unsupported" either: it will resolve, so it must not be shown as a
        // dead requirement with no fix.
        assertTrue(report.unsupported.isEmpty())
    }

    @Test
    fun unsupportedIsReportedSeparatelyAndNeverBlocksWithAFakeFix() {
        val bluetooth = FeatureRequirement.Android(AppPermission.BLUETOOTH)
        val report = RequirementClassifier.classify(listOf(bluetooth)) { req ->
            item(req, AccessStatus.UNSUPPORTED)
        }
        assertFalse(report.isSatisfied)
        assertTrue(report.missing.isEmpty())
        assertEquals(1, report.unsupported.size)
        // No fix type: the dialog must not offer a button for a permission this OS does not have.
        assertEquals(null, report.unsupported.single().fixType)
    }

    @Test
    fun anyOfIsSatisfiedByTheFirstGrantedAlternative() {
        val storage = FeatureRequirement.Android(AppPermission.ALL_FILES)
        val privilege = FeatureRequirement.RootOrShizuku
        val anyOf = FeatureRequirement.AnyOf(listOf(storage, privilege))

        val viaPrivilege = RequirementClassifier.classify(listOf(anyOf)) { req ->
            when (req) {
                storage -> item(req, AccessStatus.DENIED)
                else -> item(req, AccessStatus.GRANTED)
            }
        }
        assertTrue(viaPrivilege.isSatisfied)
        assertEquals(1, viaPrivilege.satisfied.size)

        val viaStorage = RequirementClassifier.classify(listOf(anyOf)) { req ->
            when (req) {
                storage -> item(req, AccessStatus.GRANTED)
                else -> item(req, AccessStatus.DENIED)
            }
        }
        assertTrue(viaStorage.isSatisfied)
    }

    @Test
    fun anyOfListsEveryReachableAlternativeWhenNoneIsGranted() {
        val storage = FeatureRequirement.Android(AppPermission.ALL_FILES)
        val privilege = FeatureRequirement.RootOrShizuku
        val anyOf = FeatureRequirement.AnyOf(listOf(storage, privilege))

        val report = RequirementClassifier.classify(listOf(anyOf)) { req ->
            when (req) {
                storage -> item(req, AccessStatus.DENIED, RequirementFixType.SETTINGS_INTENT)
                else -> item(req, AccessStatus.DENIED, RequirementFixType.REQUEST_ROOT)
            }
        }
        assertFalse(report.isSatisfied)
        assertEquals(2, report.missing.size)
        assertTrue(report.missing.all { it.isAlternative })
        assertEquals(
            setOf(RequirementFixType.SETTINGS_INTENT, RequirementFixType.REQUEST_ROOT),
            report.missing.mapNotNull { it.fixType }.toSet()
        )
    }

    @Test
    fun anyOfCollapsesToUnsupportedWhenNoAlternativeExistsOnThisDevice() {
        val storage = FeatureRequirement.Android(AppPermission.ALL_FILES)
        val privilege = FeatureRequirement.RootOrShizuku
        val anyOf = FeatureRequirement.AnyOf(listOf(storage, privilege))

        // Play+API 30 scenario: storage cannot be granted at all, and there is no privileged
        // channel to fall back to.
        val report = RequirementClassifier.classify(listOf(anyOf)) { req ->
            when (req) {
                storage -> item(req, AccessStatus.UNSUPPORTED)
                else -> item(req, AccessStatus.DENIED)
            }
        }
        assertFalse(report.isSatisfied)
        // The reachable alternative (privilege) is what the user can actually act on.
        assertEquals(privilege, report.missing.single().requirement)
        assertTrue(report.missing.single().isAlternative)

        val allUnsupported = RequirementClassifier.classify(listOf(anyOf)) { req ->
            item(req, AccessStatus.UNSUPPORTED)
        }
        assertFalse(allUnsupported.isSatisfied)
        assertTrue(allUnsupported.missing.isEmpty())
        assertEquals(1, allUnsupported.unsupported.size)
    }

    @Test
    fun aSingleMissingRequirementBlocksTheWholeGate() {
        val requirements = listOf(
            FeatureRequirement.RootOrShizuku,
            FeatureRequirement.Consent("inventory"),
            FeatureRequirement.Android(AppPermission.USAGE)
        )
        val report = RequirementClassifier.classify(requirements) { req ->
            when (req) {
                is FeatureRequirement.Android -> item(req, AccessStatus.GRANTED)
                else -> item(req, AccessStatus.GRANTED)
            }
        }
        assertTrue(report.isSatisfied)

        val blocked = RequirementClassifier.classify(requirements) { req ->
            when (req) {
                is FeatureRequirement.Android -> item(req, AccessStatus.DENIED)
                else -> item(req, AccessStatus.GRANTED)
            }
        }
        assertFalse(blocked.isSatisfied)
        assertEquals(1, blocked.missing.size)
    }
}
