package com.catsmoker.app.screens.editgamefiles.games.wutheringwaves

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [WuwaCvarRetune.adjustProfile] against the reference's own thresholds and bounds, and
 * keeps its type locked to [WuwaConfigGenerator.PresetProfile] — the profile object the
 * generator's `generateWithCorePaths` consumes — so a rename or a field move on either side
 * fails here instead of silently dropping the deploy-feedback retune out of the File
 * Engineering engine.
 */
class WuwaCvarRetuneTest {

    private val balanced = WuwaConfigGenerator.PRESETS.getValue("balanced")
    private val high = WuwaConfigGenerator.PRESETS.getValue("high")
    private val endurance = WuwaConfigGenerator.PRESETS.getValue("endurance")

    private fun delta(fps: Float?, thermal: Int?, oom: Int?, drop: Int?) =
        WuwaCvarRetune.DeployComparison(fps, thermal, oom, drop)

    @Test
    fun `deltas inside the stable band leave the profile untouched`() {
        val current = balanced
        val result: WuwaConfigGenerator.PresetProfile =
            WuwaCvarRetune.adjustProfile(current, delta(3f, 1, 0, 2))
        assertSame(current, result)
    }

    @Test
    fun `an all-null comparison is no proven change, not a zero reading`() {
        val result = WuwaCvarRetune.adjustProfile(balanced, delta(null, null, null, null))
        assertSame(balanced, result)
    }

    @Test
    fun `an OOM delta takes the reference escape hatch`() {
        val result = WuwaCvarRetune.adjustProfile(high, delta(0f, 0, 1, 0))
        assertEquals(
            WuwaConfigGenerator.PresetProfile(
                50, 0, 256, 0, 3, 0.3, 0.3, 0.4, 0, 5, 1500,
            ),
            result
        )
    }

    @Test
    fun `degradation scales screen and re-derives shadowRes from the new shadow rank`() {
        // high: screen 100, shadow 4, shadowRes 2048, ssr 2, mipbias 0, detail 5, grasscull 20000
        val result = WuwaCvarRetune.adjustProfile(high, delta(-7f, 0, 0, 0))
        assertEquals(75, result.screen)          // 100 * 0.75, inside the 50..100 clamp
        assertEquals(2, result.shadow)           // 4 - 2
        assertEquals(256, result.shadowRes)      // shadow 2 -> 256
        assertEquals(1, result.ssr)              // 2 - 1
        assertEquals(1, result.mipbias)          // 0 + 1, clamped to 3
        assertEquals(4, result.detail)           // 5 - 1
        assertEquals(1.2, result.vd, 1e-9)       // 2.0 * 0.6
        assertEquals(1.5, result.flod, 1e-9)     // 2.5 * 0.6
        assertEquals(0, result.lod_bias)         // detail is not 0: untouched
        assertEquals(20000, result.grasscull)    // detail is not 0: untouched
    }

    @Test
    fun `degradation to zero detail applies the detail-0 lod bias and grass floor`() {
        // endurance: screen 70, shadow 0, shadowRes 128, ssr 0, mipbias 3, detail 1, lod_bias 4, grasscull 2500
        val result = WuwaCvarRetune.adjustProfile(endurance, delta(0f, 3, 0, 0))
        assertEquals(52, result.screen)          // 70 * 0.75
        assertEquals(0, result.shadow)           // clamped at 0
        assertEquals(128, result.shadowRes)      // shadow 0 -> 128
        assertEquals(0, result.detail)           // 1 - 1
        assertEquals(3, result.lod_bias)         // detail 0 -> 3
        assertEquals(4500, result.grasscull)     // detail 0 -> 4500
    }

    @Test
    fun `improvement steps screen and qualities within the reference caps`() {
        // balanced: screen 80, shadow 2, shadowRes 1024, ssr 1, detail 4, grasscull 15000
        val result = WuwaCvarRetune.adjustProfile(balanced, delta(8f, 0, 0, 0))
        assertEquals(92, result.screen)          // 80 * 1.15
        assertEquals(3, result.shadow)           // 2 + 1
        assertEquals(1024, result.shadowRes)     // shadow 3 -> 1024
        assertEquals(2, result.ssr)              // 1 + 1
        assertEquals(2, result.detail)           // clamped at the reference's detail cap 2
        assertEquals(30000, result.grasscull)    // detail 2 with grasscull < 20000 -> 30000
    }

    @Test
    fun `a negative frame delta with a clean thermal and drop count still degrades`() {
        val result = WuwaCvarRetune.adjustProfile(balanced, delta(-6f, 0, 0, 0))
        assertNotEquals(balanced, result)
    }

    @Test
    fun `extension fields ride along untouched through the retune copy`() {
        val result = WuwaCvarRetune.adjustProfile(high, delta(-7f, 0, 0, 0))
        assertEquals(high.characterDetail, result.characterDetail)
        assertEquals(high.postProcess, result.postProcess)
        assertEquals(high.staticLighting, result.staticLighting)
        assertEquals(high.cutsceneQuality, result.cutsceneQuality)
    }

    @Test
    fun `a retuned profile still drives the generator`() {
        val retuned = WuwaCvarRetune.adjustProfile(high, delta(-7f, 0, 0, 0))
        val configs = WuwaConfigGenerator.generateWithCorePaths(
            retuned,
            "high",
            WuwaConfigGenerator.Options(),
            WuwaConfigGenerator.DeviceInfo(),
            WuwaConfigGenerator.DEFAULT_CORE_SYSTEM
        )
        assertTrue(configs.engine.contains("[SystemSettings]"))
        assertTrue(configs.deviceProfiles.isNotBlank())
        assertTrue(configs.gameUserSettings.isNotBlank())
    }
}
