package com.catsmoker.app.screens.editgamefiles.games.onestate

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [OneStateConfigEditor.apply] to the two-slot `targetFrameRate` table that One State RP
 * v1.5.0's own Settings → Graphics "Frame rate limit" row reads: the edited slot takes the
 * requested rate, the other slot keeps its own number, and every preset's `targetFps` index points
 * at the edited slot.
 *
 * Verified in-game on the reference POCO: `[30, 120]` + `targetFps = 1` renders `30 | 120` with
 * `120` selected; `[120, 120]` + `0` rendered the value twice and lost the 30 option, and a
 * three-entry array was truncated to its first two slots by the UI. Both slots are editable from
 * the card row, so both are pinned here.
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

    private fun stock(): JsonObject = JsonParser.parseString(stockConfig()).asJsonObject

    private fun applied(targetFps: Int, slotIndex: Int = OneStateConfigEditor.DEFAULT_SLOT): JsonObject =
        OneStateConfigEditor.apply(stock(), targetFps, slotIndex)

    private fun rates(root: JsonObject): List<Int> {
        val array = root.getAsJsonObject("config")
            .getAsJsonObject("qualityCurves")
            .getAsJsonArray("targetFrameRate")
        return (0 until array.size()).map { array[it].asInt }
    }

    private fun presetIndexes(root: JsonObject): Map<String, Int> {
        val presets = root.getAsJsonObject("config").getAsJsonObject("presets")
        return presets.entrySet().associate { (name, preset) ->
            name to preset.asJsonObject.get("targetFps").asInt
        }
    }

    @Test
    fun `slot 1 edit writes the rate into slot 1 and points every preset at slot 1`() {
        val root = applied(120, slotIndex = 1)

        assertEquals(listOf(30, 120), rates(root))
        assertEquals(
            mapOf("High" to 1, "Medium" to 1, "Minimal" to 1, "Ultra" to 1),
            presetIndexes(root),
        )
    }

    @Test
    fun `slot 0 edit writes the rate into slot 0 and points every preset at slot 0`() {
        val root = applied(120, slotIndex = 0)

        assertEquals(listOf(120, 60), rates(root))
        assertEquals(
            mapOf("High" to 0, "Medium" to 0, "Minimal" to 0, "Ultra" to 0),
            presetIndexes(root),
        )
    }

    @Test
    fun `both slots always stay a two-element array`() {
        for (slot in OneStateConfigEditor.SLOT_RANGE) {
            for (fps in listOf(30, 60, 72, 120, OneStateConfigEditor.UNCAPPED_FPS)) {
                val root = applied(fps, slot)
                val table = rates(root)
                assertEquals("slot $slot fps $fps", 2, table.size)
                assertEquals("slot $slot fps $fps", fps, table[slot])
                assertEquals("slot $slot fps $fps", setOf(slot), presetIndexes(root).values.toSet())
            }
        }
    }

    @Test
    fun `editing one slot keeps the number the other slot already held`() {
        // Slot 1 raised to 120, then slot 0 raised to 90: both edits must survive each other.
        val first = applied(120, slotIndex = 1)
        val second = OneStateConfigEditor.apply(first, 90, slotIndex = 0)
        assertEquals(listOf(90, 120), rates(second))
        assertEquals(setOf(0), presetIndexes(second).values.toSet())

        // ...and editing slot 1 again keeps the 90 that was written into slot 0.
        val third = OneStateConfigEditor.apply(second, 240, slotIndex = 1)
        assertEquals(listOf(90, 240), rates(third))
        assertEquals(setOf(1), presetIndexes(third).values.toSet())
    }

    @Test
    fun `30 fps in slot 0 and 60 fps in slot 1 restore the stock pair`() {
        val slotZero = applied(30, slotIndex = 0)
        assertEquals(listOf(30, 60), rates(slotZero))
        assertEquals(setOf(0), presetIndexes(slotZero).values.toSet())

        val slotOne = applied(60, slotIndex = 1)
        assertEquals(listOf(30, 60), rates(slotOne))
        assertEquals(setOf(1), presetIndexes(slotOne).values.toSet())
    }

    @Test
    fun `uncapped 999 lands in whichever slot is edited`() {
        assertEquals(999, OneStateConfigEditor.UNCAPPED_FPS)

        val slotZero = applied(OneStateConfigEditor.UNCAPPED_FPS, slotIndex = 0)
        assertEquals(listOf(999, 60), rates(slotZero))
        assertEquals(setOf(0), presetIndexes(slotZero).values.toSet())

        val slotOne = applied(OneStateConfigEditor.UNCAPPED_FPS, slotIndex = 1)
        assertEquals(listOf(30, 999), rates(slotOne))
        assertEquals(setOf(1), presetIndexes(slotOne).values.toSet())
    }

    @Test
    fun `a rate or slot outside the offered range is refused instead of written`() {
        for (bad in listOf(-1, 0, 29, 1000, Int.MAX_VALUE)) {
            val rejected = runCatching { applied(bad) }.isFailure
            assertTrue("targetFps $bad must be refused", rejected)
        }
        for (badSlot in listOf(-1, 2, 3, Int.MAX_VALUE)) {
            val rejected = runCatching { applied(120, badSlot) }.isFailure
            assertTrue("slot $badSlot must be refused", rejected)
        }
        assertEquals(30, OneStateConfigEditor.MIN_FPS)
        assertEquals(999, OneStateConfigEditor.MAX_FPS)
        assertEquals(30..999, OneStateConfigEditor.FPS_RANGE)
        assertEquals(2, OneStateConfigEditor.SLOT_COUNT)
        assertEquals(0..1, OneStateConfigEditor.SLOT_RANGE)
        assertEquals(1, OneStateConfigEditor.DEFAULT_SLOT)
    }

    @Test
    fun `uncapped 999 writes 999 to json and paces at most at the panel peak`() {
        // The file keeps the full engine number; the pacing hint is clamped to the panel.
        val root = applied(999, slotIndex = 1)
        assertEquals(listOf(30, 999), rates(root))
        assertEquals(999, OneStateConfigEditor.snapshot(root).selectedRate)

        assertEquals(120, OneStateConfigEditor.pacingHz(999, 120))
        assertEquals(144, OneStateConfigEditor.pacingHz(999, 144))
        assertNull(OneStateConfigEditor.pacingHz(30, 120))
        assertNull(OneStateConfigEditor.pacingHz(60, 120))
        assertNull(OneStateConfigEditor.pacingHz(999, 60))
        assertNull(OneStateConfigEditor.pacingHz(120, 0))
        assertEquals(90, OneStateConfigEditor.pacingHz(90, 120))
    }

    @Test
    fun `snapshot reads the values actually on disk`() {
        val snapshot = OneStateConfigEditor.snapshot(applied(999, slotIndex = 1))

        assertEquals(listOf(30, 999), snapshot.targetFrameRate)
        assertEquals(1, snapshot.selectedIndex)
        assertEquals(999, snapshot.selectedRate)
        assertEquals(setOf("High", "Medium", "Minimal", "Ultra"), snapshot.presetTargetFps.keys)
        assertEquals(0, snapshot.graphicsApi)
    }

    @Test
    fun `snapshot reports the active slot a slot 0 edit wrote`() {
        val snapshot = OneStateConfigEditor.snapshot(applied(90, slotIndex = 0))

        assertEquals(listOf(90, 60), snapshot.targetFrameRate)
        assertEquals(0, snapshot.selectedIndex)
        assertEquals(90, snapshot.selectedRate)
    }

    @Test
    fun `snapshot reports a missing table instead of inventing one`() {
        val snapshot = OneStateConfigEditor.snapshot(JsonParser.parseString("{}").asJsonObject)

        assertTrue(snapshot.targetFrameRate.isEmpty())
        assertNull(snapshot.selectedIndex)
        assertNull(snapshot.selectedRate)
        assertTrue(snapshot.presetTargetFps.isEmpty())
    }

    @Test
    fun `graphicsApi and untouched fields survive every value and both slots`() {
        val stock = stock()
        for (slot in OneStateConfigEditor.SLOT_RANGE) {
            val root = applied(120, slot)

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
}
