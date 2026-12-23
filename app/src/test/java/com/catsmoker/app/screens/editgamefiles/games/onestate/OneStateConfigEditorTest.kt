package com.catsmoker.app.screens.editgamefiles.games.onestate

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [OneStateConfigEditor.apply] to the two-slot `targetFrameRate` table that One State RP
 * v1.5.0's own Settings → Graphics "Frame rate limit" row reads: slot 0 stays at the stock 30 and
 * slot 1 carries the requested rate, with every preset's `targetFps` pointing at the filled slot.
 *
 * Verified in-game on the reference POCO: `[30, 120]` + `targetFps = 1` renders `30 | 120` with
 * `120` selected; `[120, 120]` + `0` rendered the value twice and lost the 30 option, and a
 * three-entry array was truncated to its first two slots by the UI.
 */
class OneStateConfigEditorTest {

    private fun stockConfig(): String = """
        {
          "clientVersion": "1.5.0",
          "configVersion": 2,
          "matchingVersion": 29,
          "fingerprintHash": "74ef9e4e",
          "resolution": { "recommendedPreset": "Minimal", "matchedBy": "model", "overrides": {}, "constraints": {} },
          "config": {
            "common": { "adaptiveGraphics": false, "graphicsApi": 0, "graphicsApiVersion": 0 },
            "qualityCurves": { "targetFrameRate": [30, 60], "renderDistance": { "min": 200, "max": 1500 } },
            "presets": {
              "High": { "targetFps": 0, "shadowPreset": 2, "graphicsApi": 0, "graphicsApiVersion": 0, "renderScale": 2 },
              "Medium": { "targetFps": 0, "shadowPreset": 1, "graphicsApi": 0, "graphicsApiVersion": 0, "renderScale": 1 },
              "Minimal": { "targetFps": 0, "shadowPreset": 0, "graphicsApi": 0, "graphicsApiVersion": 0, "renderScale": 0 },
              "Ultra": { "targetFps": 1, "shadowPreset": 3, "graphicsApi": 0, "graphicsApiVersion": 0, "renderScale": 3 }
            },
            "adaptive": {
              "sampling": { "windowSec": 1.0 },
              "byRecommendedPreset": {
                "High": { "targetFps": 30, "floors": {} },
                "Medium": { "targetFps": 30, "floors": {} },
                "Minimal": { "targetFps": 30, "floors": {} },
                "Ultra": { "targetFps": 60, "floors": {} }
              }
            }
          }
        }
    """.trimIndent()

    private fun applied(targetFps: Int) =
        OneStateConfigEditor.apply(JsonParser.parseString(stockConfig()).asJsonObject, targetFps)

    private fun rates(root: com.google.gson.JsonObject): List<Int> {
        val array = root.getAsJsonObject("config")
            .getAsJsonObject("qualityCurves")
            .getAsJsonArray("targetFrameRate")
        return (0 until array.size()).map { array[it].asInt }
    }

    private fun presetIndexes(root: com.google.gson.JsonObject): Map<String, Int> {
        val presets = root.getAsJsonObject("config").getAsJsonObject("presets")
        return presets.entrySet().associate { (name, preset) ->
            name to preset.asJsonObject.get("targetFps").asInt
        }
    }

    @Test
    fun `120 fps writes the two-slot table and selects slot 1 everywhere`() {
        val root = applied(120)

        assertEquals(listOf(30, 120), rates(root))
        assertEquals(
            mapOf("High" to 1, "Medium" to 1, "Minimal" to 1, "Ultra" to 1),
            presetIndexes(root),
        )
    }

    @Test
    fun `60 and 90 fps keep slot 0 at 30 and select slot 1`() {
        assertEquals(listOf(30, 60), rates(applied(60)))
        assertEquals(setOf(1), presetIndexes(applied(60)).values.toSet())
        assertEquals(listOf(30, 90), rates(applied(90)))
        assertEquals(setOf(1), presetIndexes(applied(90)).values.toSet())
    }

    @Test
    fun `30 fps restores the stock pair and selects slot 0`() {
        val root = applied(30)

        assertEquals(listOf(30, 60), rates(root))
        assertEquals(
            mapOf("High" to 0, "Medium" to 0, "Minimal" to 0, "Ultra" to 0),
            presetIndexes(root),
        )
    }

    @Test
    fun `graphicsApi and untouched fields survive every value`() {
        val stock = JsonParser.parseString(stockConfig()).asJsonObject
        val root = applied(120)

        val stockCommon = stock.getAsJsonObject("config").getAsJsonObject("common")
        val common = root.getAsJsonObject("config").getAsJsonObject("common")
        assertEquals(0, common.get("graphicsApi").asInt)
        assertEquals(0, common.get("graphicsApiVersion").asInt)
        assertEquals(stockCommon, common)

        val presets = root.getAsJsonObject("config").getAsJsonObject("presets")
        for ((_, preset) in presets.entrySet()) {
            val obj = preset.asJsonObject
            assertEquals(0, obj.get("graphicsApi").asInt)
            assertEquals(0, obj.get("graphicsApiVersion").asInt)
            assertTrue(obj.has("shadowPreset"))
            assertTrue(obj.has("renderScale"))
        }

        // Delivered chrome and the adaptive table (absolute rates, not indexes) are untouched.
        assertEquals("74ef9e4e", root.get("fingerprintHash").asString)
        assertEquals(stock.get("resolution"), root.get("resolution"))
        assertEquals(
            stock.getAsJsonObject("config").getAsJsonObject("adaptive"),
            root.getAsJsonObject("config").getAsJsonObject("adaptive"),
        )
        assertEquals(
            stock.getAsJsonObject("config").getAsJsonObject("qualityCurves").get("renderDistance"),
            root.getAsJsonObject("config").getAsJsonObject("qualityCurves").get("renderDistance"),
        )
    }
}
