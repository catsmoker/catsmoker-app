package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.screens.gaming.graphics.GameInterventions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `cmd game` shapes and the two decisions the pacing intervention makes: whether the game has
 * to be moved out of `standard` before the overlay table does anything, and what the revert has to
 * send to leave no custom entry behind.
 */
class GameCommandParserTest {

    private val pkg = "com.miHoYo.GenshinImpact"

    // ------------------------------------------------------------------ parsing

    @Test
    fun `list-modes answer is read as current and available modes`() {
        val modes = GameCommandParser.parseModes(
            "com.miHoYo.GenshinImpact current mode: standard, available game modes: [standard,custom]"
        )
        assertEquals("standard", modes?.current)
        assertEquals(listOf("standard", "custom"), modes?.available)
        assertTrue(modes!!.offers("standard"))
        assertFalse(modes.offers("performance"))
    }

    @Test
    fun `list-configs answer reports the custom entry the set command wrote`() {
        val out = "com.miHoYo.GenshinImpact interventions: \n" +
            "[Name:com.miHoYo.GenshinImpact Modes: " +
            "{4=[Game Mode:4,Scaling:-1.0,Use Angle:false,Fps:120,Loading Boost Duration:-1]}]"
        val intervention = GameCommandParser.parseIntervention(out)
        assertEquals(GameCommandParser.CUSTOM_MODE, intervention?.gameMode)
        assertEquals(120, intervention?.fps)
    }

    @Test
    fun `no intervention found is an empty reading, not an error`() {
        val out = "com.miHoYo.GenshinImpact interventions: \n No intervention found for package $pkg"
        assertTrue(GameCommandParser.parseInterventions(out).isEmpty())
    }

    // ------------------------------------------------------- activation planning

    @Test
    fun `a game left in standard is moved to performance so the overlay is not ignored`() {
        // The measured no-op on a POCO X3 NFC: table stored, mode standard → nothing changed.
        val standard = GameCommandParser.Modes(current = "standard", available = listOf("standard", "custom"))
        assertEquals(GameCommandParser.PacingStep.SWITCH_TO_PERFORMANCE, GameCommandParser.planPacingActivation(standard))
        // …and the command that does it is the mode subcommand, never `set --mode`.
        assertEquals(
            listOf("cmd", "game", "mode", "performance", pkg),
            GameCommandParser.performanceModeArgs(pkg)
        )
    }

    @Test
    fun `a game already in a mode the table covers needs no mode command`() {
        val performance = GameCommandParser.Modes(current = "performance", available = listOf("standard", "performance"))
        val battery = GameCommandParser.Modes(current = "battery", available = listOf("standard", "battery"))
        assertEquals(GameCommandParser.PacingStep.OVERLAY_READY, GameCommandParser.planPacingActivation(performance))
        assertEquals(GameCommandParser.PacingStep.OVERLAY_READY, GameCommandParser.planPacingActivation(battery))
    }

    @Test
    fun `a rom that does not list performance yet is still switched - the POCO only lists it afterwards`() {
        // Measured: before any intervention the POCO X3 NFC reports [standard, custom] and still
        // accepts `cmd game mode 2`, after which it lists performance/battery/custom. The available
        // list is therefore not a gate; the read-back after the command is.
        val poco = GameCommandParser.Modes(current = "standard", available = listOf("standard", "custom"))
        assertEquals(GameCommandParser.PacingStep.SWITCH_TO_PERFORMANCE, GameCommandParser.planPacingActivation(poco))
        val onlyStandard = GameCommandParser.Modes(current = "standard", available = listOf("standard"))
        assertEquals(GameCommandParser.PacingStep.SWITCH_TO_PERFORMANCE, GameCommandParser.planPacingActivation(onlyStandard))
    }

    @Test
    fun `an unreadable list-modes still tries the mode switch`() {
        assertEquals(GameCommandParser.PacingStep.SWITCH_TO_PERFORMANCE, GameCommandParser.planPacingActivation(null))
    }

    @Test
    fun `only the modes the table writes rows for count as applying it`() {
        assertTrue(GameCommandParser.modeAppliesOverlay("performance"))
        assertTrue(GameCommandParser.modeAppliesOverlay("BATTERY"))
        assertFalse(GameCommandParser.modeAppliesOverlay("standard"))
        assertFalse(GameCommandParser.modeAppliesOverlay("custom"))
        assertFalse(GameCommandParser.modeAppliesOverlay(null))
    }

    // ---------------------------------------------------------- overlay contents

    @Test
    fun `the written overlay carries the panel peak for both table rows`() {
        assertEquals(
            "mode=2,opengles=0,downscaleFactor=false,fps=120:mode=3,opengles=0,downscaleFactor=false,fps=120",
            GameInterventions.overlayValue(120)
        )
        // A 90 Hz panel is never promised 120.
        assertEquals(
            "mode=2,opengles=0,downscaleFactor=false,fps=90:mode=3,opengles=0,downscaleFactor=false,fps=90",
            GameInterventions.overlayValue(90)
        )
    }

    @Test
    fun `an opted-in render scale is folded into the same entry`() {
        assertEquals(
            "mode=2,opengles=0,downscaleFactor=0.8,fps=120:mode=3,opengles=0,downscaleFactor=0.8,fps=120",
            GameInterventions.overlayValue(120, 0.8f)
        )
        // Out of the official range degrades to the FPS-only entry, never to a made-up scale.
        assertEquals(GameInterventions.overlayValue(120), GameInterventions.overlayValue(120, 0.2f))
        assertEquals(GameInterventions.overlayValue(120), GameInterventions.overlayValue(120, Float.NaN))
    }

    // ------------------------------------------------------------ restore planner

    @Test
    fun `restore clears the custom entry and then puts the prior mode back`() {
        val plan = GameCommandParser.planGameManagerRestore(
            pkg = pkg,
            previousMode = "standard",
            priorCustomFps = null,
            priorCustomScaling = null
        )
        // `cmd game reset` is what actually removes a `cmd game set` custom row; a mode switch
        // alone leaves it behind.
        assertEquals(listOf("cmd", "game", "reset", pkg), plan.clear)
        assertEquals(listOf("cmd", "game", "mode", "standard", pkg), plan.mode)
        assertFalse(plan.restoresPriorCustom)
    }

    @Test
    fun `a prior custom entry is re-issued instead of wiped`() {
        val plan = GameCommandParser.planGameManagerRestore(
            pkg = pkg,
            previousMode = "custom",
            priorCustomFps = 90,
            priorCustomScaling = 0.8f
        )
        assertEquals(
            listOf("cmd", "game", "set", "--fps", "90", "--downscale", "0.8", pkg),
            plan.clear
        )
        assertEquals(listOf("cmd", "game", "mode", "custom", pkg), plan.mode)
        assertTrue(plan.restoresPriorCustom)
    }

    @Test
    fun `a prior custom entry without scaling is restored without the downscale flag`() {
        val plan = GameCommandParser.planGameManagerRestore(pkg, "custom", priorCustomFps = 60)
        assertEquals(listOf("cmd", "game", "set", "--fps", "60", pkg), plan.clear)
    }

    @Test
    fun `the custom set command is the documented shape and carries no mode flag`() {
        assertEquals(
            listOf("cmd", "game", "set", "--fps", "120", pkg),
            GameCommandParser.customInterventionArgs(pkg, 120, null)
        )
        assertEquals(
            listOf("cmd", "game", "set", "--fps", "120", "--downscale", "0.85", pkg),
            GameCommandParser.customInterventionArgs(pkg, 120, 0.85f)
        )
        // An invalid scale is dropped, not clamped to a resolution the user did not choose.
        assertEquals(
            listOf("cmd", "game", "set", "--fps", "120", pkg),
            GameCommandParser.customInterventionArgs(pkg, 120, 0.1f)
        )
    }
}
