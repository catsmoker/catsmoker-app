package com.catsmoker.app

import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaBenchmarkTuner
import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaCommunityPack
import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaCommunityPackStore
import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaConfigGenerator
import com.catsmoker.app.screens.gaming.compilation.BoosterRun
import com.google.gson.Gson
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full and Play builds both persist these models with Gson. Keep round-trip tests on the exact
 * POJO shape (including unknown future fields) so an R8/proguard or field rename regression is
 * caught outside a real device install.
 */
class PersistedGsonModelsTest {

    private val gson = Gson()

    @Test
    fun wuwaOptionsRoundTripKeepsValuesAndIgnoresUnknownFields() {
        val original = WuwaConfigGenerator.Options(
            unlock120 = true,
            vulkan = true,
            mode = WuwaConfigGenerator.GameMode.ToA,
            cvarOverrides = mapOf("r.Shadow.MaxResolution" to "2048")
        )
        val tree = gson.toJsonTree(original).asJsonObject
        tree.addProperty("futureOption", true)
        val parsed = gson.fromJson(tree, WuwaConfigGenerator.Options::class.java)

        assertEquals(original, parsed)
    }

    @Test
    fun tunerStateRoundTripKeepsNestedOptionsAndResults() {
        val original = WuwaBenchmarkTuner.TunerState(
            stage = WuwaBenchmarkTuner.TunerStage.WAITING_FOR_PLAY,
            round = 2,
            preset = "competitive",
            options = WuwaConfigGenerator.Options(unlock120 = true),
            results = listOf(
                WuwaBenchmarkTuner.RoundResult(
                    round = 1,
                    preset = "balanced",
                    avgFps = 59.8f,
                    minFps = 42.1f,
                    stabilityPct = 91.0f
                )
            ),
            finalPreset = null,
            error = null
        )
        val tree = gson.toJsonTree(original).asJsonObject
        tree.addProperty("futureTunerField", "ignored")
        val parsed = gson.fromJson(tree, WuwaBenchmarkTuner.TunerState::class.java)

        assertEquals(original, parsed)

        val partialFile = File.createTempFile("tuner-legacy-", ".json")
        try {
            partialFile.writeText("""{"round":3,"options":{}}""")
            val loaded = WuwaBenchmarkTuner.loadState(partialFile)
            assertEquals(WuwaBenchmarkTuner.TunerStage.IDLE, loaded?.stage)
            assertEquals("balanced", loaded?.preset)
            assertEquals(WuwaConfigGenerator.GameMode.Overworld, loaded?.options?.mode)
            assertTrue(loaded?.options?.cvarOverrides?.isEmpty() == true)
        } finally {
            partialFile.delete()
        }
    }

    @Test
    fun storedPackRoundTripKeepsVariantMapsAndAllowsMissingOptionalFields() {
        val original = WuwaCommunityPackStore.StoredPack(
            id = "pack-1",
            name = "Community",
            importedAt = 1234L,
            readmes = mapOf("README.md" to "notes"),
            variants = listOf(
                WuwaCommunityPack.Variant(
                    name = "balanced",
                    files = mapOf("Engine.ini" to "[SystemSettings]"),
                    forbidden = emptyMap()
                )
            ),
            unknownFiles = listOf("extra.txt")
        )
        val tree = gson.toJsonTree(original).asJsonObject
        tree.addProperty("futurePackField", 7)
        val parsed = gson.fromJson(tree, WuwaCommunityPackStore.StoredPack::class.java)

        assertEquals(original, parsed)

        // Old pack JSON before unknownFiles/readmes/variants existed still loads through the store
        // with its missing collections normalized instead of leaking null into readers.
        val legacyFile = File.createTempFile("wuwa-pack-legacy-", ".json")
        try {
            legacyFile.writeText(
                """[{"id":"old","name":"Old","importedAt":1,"readmes":{},"variants":[]}]"""
            )
            val legacy = WuwaCommunityPackStore(legacyFile).getAllPacks().single()
            assertEquals("old", legacy.id)
            assertTrue(legacy.unknownFiles.isEmpty())
        } finally {
            legacyFile.delete()
        }
    }

    @Test
    fun boosterRunRoundTripIgnoresUnknownFieldsAndKeepsMissingNullableState() {
        val original = BoosterRun(
            startedAt = 100L,
            durationMs = 250L,
            mode = "speed-profile",
            optimized = 3,
            skipped = 2,
            failed = 0,
            outcome = "completed"
        )
        val tree = gson.toJsonTree(original).asJsonObject
        tree.addProperty("futureBoosterField", false)
        val parsed = gson.fromJson(tree, BoosterRun::class.java)

        assertEquals(original, parsed)

        val partial = gson.fromJson("""{"startedAt":5,"outcome":"failed"}""", BoosterRun::class.java)
        assertEquals(5L, partial.startedAt)
        assertEquals("failed", partial.outcome)
        assertEquals(0, partial.optimized)
    }
}
