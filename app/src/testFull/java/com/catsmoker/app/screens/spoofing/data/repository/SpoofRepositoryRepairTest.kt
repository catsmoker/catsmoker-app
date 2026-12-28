package com.catsmoker.app.screens.spoofing.data.repository

import com.catsmoker.app.screens.spoofing.data.model.DeviceProfile
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoofRepositoryRepairTest {

    private val gson = Gson()

    @Test
    fun nullAssignmentsAndGlobalPropertiesHealToEmptyMaps() {
        val json = """
            {
              "version": 4,
              "profiles": [{
                "id": "p1",
                "name": "Default Profile",
                "profile": {"brand": "Google", "model": "GM45K"}
              }],
              "assignments": null,
              "globalProperties": null,
              "rateAssignments": null,
              "userPresets": null
            }
        """.trimIndent()
        val parsed = gson.fromJson(json, SpoofRepository.StoreData::class.java)
        val healed = SpoofRepository.repaired(parsed)

        assertTrue(healed.assignments.isEmpty())
        assertTrue(healed.globalProperties.isEmpty())
        assertTrue(healed.rateAssignments.isEmpty())
        assertEquals("p1", healed.profiles.single().id)
    }

    @Test
    fun invalidProfilesAreDroppedAndDefaultIsGuaranteed() {
        val json = """
            {
              "version": 4,
              "profiles": [
                {"id": "", "name": "bad", "profile": {"brand": "x", "model": "y"}},
                {"id": "good", "name": "Keep", "profile": null}
              ],
              "assignments": {},
              "globalProperties": {},
              "rateAssignments": {},
              "userPresets": []
            }
        """.trimIndent()
        val parsed = gson.fromJson(json, SpoofRepository.StoreData::class.java)
        val healed = SpoofRepository.repaired(parsed)

        assertFalse(healed.profiles.any { it.id.isBlank() })
        assertTrue(healed.profiles.any { it.name == SpoofRepository.DEFAULT_PROFILE_NAME })
        assertNotNull(healed.profiles.firstOrNull { it.name == SpoofRepository.DEFAULT_PROFILE_NAME }?.profile)
    }

    @Test
    fun missingDeviceProfileFieldsAreHealedBeforeRenderAndPresetRoundTrip() {
        val json = """
            {
              "version": 4,
              "profiles": [
                {"id": "p1", "name": "P", "profile": {}}
              ],
              "assignments": {"com.game": "p1"},
              "globalProperties": {},
              "rateAssignments": {},
              "userPresets": [
                {"id": "u1", "name": "Preset", "profile": {}, "imported": true}
              ]
            }
        """.trimIndent()
        val parsed = gson.fromJson(json, SpoofRepository.StoreData::class.java)
        val healed = SpoofRepository.repaired(parsed)

        val profile = healed.profiles.single { it.id == "p1" }.profile
        assertEquals("Unknown device", profile.model)
        assertTrue(profile.buildFingerprint.isNotBlank())
        assertEquals(emptySet<String>(), profile.disabledFields)
        val rendered = ProfileRenderer.render(profile, emptyMap())
        assertTrue(rendered.contains("ro.product.model=Unknown device"))

        val preset = healed.userPresets.single { it.id == "u1" }
        assertEquals("Preset", preset.name)
        assertTrue(preset.imported)
        assertEquals("Unknown device", preset.profile.model)

        val roundTrip = SpoofRepository.repaired(
            gson.fromJson(gson.toJson(healed), SpoofRepository.StoreData::class.java)
        )
        assertEquals("Preset", roundTrip.userPresets.single { it.id == "u1" }.name)
        assertTrue(roundTrip.userPresets.single { it.id == "u1" }.imported)
    }

    @Test
    fun blankAssignmentKeysAndNullValuesAreDropped() {
        val parsed = SpoofRepository.StoreData(
            version = 4,
            profiles = listOf(
                SpoofRepository.ProfileEntry(
                    id = "p1",
                    name = "Default Profile",
                    profile = DeviceProfile(brand = "Google", model = "GM45K")
                )
            ),
            assignments = mapOf("com.ok" to "p1", " " to "p1"),
            globalProperties = mapOf("ro.product.model" to "GM45K", " " to "ignored")
        )
        val healed = SpoofRepository.repaired(parsed)

        assertEquals(setOf("com.ok"), healed.assignments.keys)
        assertEquals(setOf("ro.product.model"), healed.globalProperties.keys)
    }
}
