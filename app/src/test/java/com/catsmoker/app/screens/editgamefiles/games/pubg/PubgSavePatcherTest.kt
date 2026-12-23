package com.catsmoker.app.screens.editgamefiles.games.pubg

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the PUBG save editor to what a real v4.7.0 save holds and what the editor shows for it.
 *
 * The regression this guards: a stock `Active.sav` on the reference POCO carries
 * `BattleFPS 8`, `LobbyFPS 7`, `FPSLevel 4` — not a uniform tier. The editor used to require all
 * three to equal one tier, so a freshly read save highlighted no Frame Rate chip at all.
 */
class PubgSavePatcherTest {

    private fun intLE(value: Int) = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )

    private fun longLE(value: Long) = ByteArray(8) { i -> ((value shr (8 * i)) and 0xFF).toByte() }

    /** One GVAS IntProperty with the verified layout: len+name, len+type, size 4, hasGuid 0, value. */
    private fun intProperty(name: String, value: Int): ByteArray {
        val nameBytes = name.toByteArray(Charsets.US_ASCII) + 0
        val typeBytes = "IntProperty".toByteArray(Charsets.US_ASCII) + 0
        val out = ByteArrayOutputStream()
        out.write(intLE(nameBytes.size))
        out.write(nameBytes)
        out.write(intLE(typeBytes.size))
        out.write(typeBytes)
        out.write(longLE(4L))
        out.write(0)
        out.write(intLE(value))
        return out.toByteArray()
    }

    /** A synthetic save carrying every field the editor reads and writes. */
    private fun save(battle: Int, lobby: Int, level: Int): ByteArray {
        val fields = listOf(
            "BattleFPS" to battle,
            "LobbyFPS" to lobby,
            "FPSLevel" to level,
            "BattleRenderQuality" to 1,
            "LobbyRenderQuality" to 1,
            "BattleRenderStyle" to 2,
            "LobbyRenderStyle" to 2,
            "TpViewValue" to 90,
            "FpViewValue" to 103,
            "MainCityFPS" to 5,
            "MainCityRenderQuality" to 2,
            "ManorRenderQuality" to 2,
            "GraphicFavor" to 4,
        )
        val out = ByteArrayOutputStream()
        out.write("GVAS".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(2, 0, 0, 0))
        fields.forEach { (name, value) -> out.write(intProperty(name, value)) }
        return out.toByteArray()
    }

    private fun stockSave() = save(battle = 8, lobby = 7, level = 4)

    @Test
    fun `stock save reads the measured mismatched values`() {
        val read = PubgSavePatcher.read(stockSave())

        assertEquals(PubgSavePatcher.FieldOutcome.Value(8), read.fields["BattleFPS"])
        assertEquals(PubgSavePatcher.FieldOutcome.Value(7), read.fields["LobbyFPS"])
        assertEquals(PubgSavePatcher.FieldOutcome.Value(4), read.fields["FPSLevel"])
        assertEquals(PubgSavePatcher.SaveLayout.FULL, read.layout())
    }

    @Test
    fun `mismatched stock save still pre-selects a frame rate chip`() {
        val read = PubgSavePatcher.read(stockSave())

        // The bug: this returned null, so no chip was highlighted after READ.
        assertEquals(120, PubgSaveSelection.selectedFps(read, emptyMap()))
        val values = PubgSaveSelection.fpsValues(read, emptyMap())
        assertEquals(8, values.battle)
        assertEquals(7, values.lobby)
        assertEquals(4, values.level)
        assertTrue(values.mismatch)
    }

    @Test
    fun `a uniform save is not reported as mismatched`() {
        val read = PubgSavePatcher.read(save(battle = 8, lobby = 8, level = 8))

        assertEquals(120, PubgSaveSelection.selectedFps(read, emptyMap()))
        assertFalse(PubgSaveSelection.fpsValues(read, emptyMap()).mismatch)
    }

    @Test
    fun `tapping the highlighted chip on a mismatched save writes the whole tier`() {
        val read = PubgSavePatcher.read(stockSave())
        val edits = PubgSaveSelection.toggleFps(read, emptyMap(), 120)

        // BattleFPS is already 8, so only the two fields that disagree are pending.
        assertEquals(mapOf("LobbyFPS" to 8, "FPSLevel" to 8), edits)
        assertEquals(120, PubgSaveSelection.selectedFps(read, edits))
        assertFalse(PubgSaveSelection.fpsValues(read, edits).mismatch)
    }

    @Test
    fun `tapping the chip of a uniform tier clears the pending edit`() {
        val read = PubgSavePatcher.read(save(battle = 8, lobby = 8, level = 8))

        assertTrue(PubgSaveSelection.toggleFps(read, emptyMap(), 120).isEmpty())
    }

    @Test
    fun `patch writes the tier and the read-back agrees`() {
        val original = stockSave()
        val edits = PubgSaveSelection.toggleFps(PubgSavePatcher.read(original), emptyMap(), 120)
        val patched = PubgSavePatcher.patch(original, edits)

        assertTrue(patched is PubgSavePatcher.PatchResult.Ok)
        val bytes = (patched as PubgSavePatcher.PatchResult.Ok).data
        val readBack = PubgSavePatcher.read(bytes)
        assertEquals(PubgSavePatcher.FieldOutcome.Value(8), readBack.fields["BattleFPS"])
        assertEquals(PubgSavePatcher.FieldOutcome.Value(8), readBack.fields["LobbyFPS"])
        assertEquals(PubgSavePatcher.FieldOutcome.Value(8), readBack.fields["FPSLevel"])
        // Nothing outside the FPS triple moved.
        assertEquals(PubgSavePatcher.FieldOutcome.Value(5), readBack.fields["MainCityFPS"])
        assertEquals(PubgSavePatcher.FieldOutcome.Value(4), readBack.fields["GraphicFavor"])
    }

    @Test
    fun `observed summary lists the audited extra graphics fields`() {
        val read = PubgSavePatcher.read(stockSave())
        val observed = read.observedSummary()

        assertNotNull(observed)
        assertTrue(observed!!.contains("MainCityFPS 5"))
        assertTrue(observed.contains("MainCityRenderQuality 2"))
        assertTrue(observed.contains("ManorRenderQuality 2"))
        assertTrue(observed.contains("GraphicFavor 4"))
    }
}
