package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.screens.gaming.graphics.GameInterventions

/**
 * The device GameManager CLI (`cmd game`) as Android actually spells it.
 *
 * This class exists because of a real failure: the engine used to send `set` with
 * `--mode performance --fps N` — for two years — and that shape throws
 * `NumberFormatException: For input string: "performance"` on Android 13 (POCO X3 NFC,
 * 2026-10-19, cross-checked while auditing `reference/gamingtools/TMPAD`). `set` parses
 * its flags as an *intervention config*, not a mode; mode selection is its own
 * `cmd game mode` subcommand, and the available modes are the device's answer through
 * `cmd game list-modes`.
 *
 * Everything here is pure: the caller owns the shell. The commands built are the
 * device's own documented subcommands, no `--mode` on `set`.
 *
 * Reference: `reference/gamingtools/TMPAD` (Android 13+, read at dex-string level)
 * carried both the mode/config split and `list-configs`/`list-modes`; this file keeps
 * that split and drops the per-app FPS values below the panel peak its own verdict
 * flags as do-not-copy.
 */
object GameCommandParser {

    /** `cmd game list-modes` answer. */
    data class Modes(
        val current: String,
        val available: List<String>
    ) {
        fun offers(mode: String): Boolean = available.any { it.equals(mode, ignoreCase = true) }
    }

    /**
     * One `[Game Mode:N,…]` block from `cmd game list-configs`.
     *
     * `fps` and `scaling` are nullable on purpose: an entry that carries no value is
     * "not set", and substituting a default would fake a capability the device never
     * reported (the same rule the metrics engine lives by).
     */
    data class Intervention(
        val gameMode: Int,
        val fps: Int?,
        val scaling: Float?
    )

    /** `custom` is GameManager's mode 4 — the row `cmd game set` writes. */
    const val CUSTOM_MODE = 4

    /** What the pacing activation must send next; see [planPacingActivation]. */
    enum class PacingStep {
        /** The game is already in a mode whose overlay row applies: nothing to switch. */
        OVERLAY_READY,

        /** Move the game into `performance` and confirm it — leaving `standard` would ignore the table. */
        SWITCH_TO_PERFORMANCE
    }

    /** The ordered commands that put the game-manager state back; see [planGameManagerRestore]. */
    data class RestoreCommands(
        /** Sent first: clears our custom entry, or re-issues the user's own one. */
        val clear: List<String>,
        /** Sent last: puts the mode the package had before activation back. */
        val mode: List<String>,
        /** True when [clear] re-issues a prior custom entry rather than resetting. */
        val restoresPriorCustom: Boolean
    )

    private val CURRENT = Regex("""current mode:\s*([A-Za-z0-9_]+)""", RegexOption.IGNORE_CASE)
    private val AVAILABLE = Regex("""available game modes:\s*\[([^]]*)]""", RegexOption.IGNORE_CASE)
    private val MODE_BLOCK = Regex("""\[Game Mode:(\d+)([^]]*)]""")
    private val FPS = Regex("""Fps:(\d+)""")
    private val SCALING = Regex("""Scaling:([0-9.]+)""")
    private val NO_INTERVENTION = Regex("""No intervention found""", RegexOption.IGNORE_CASE)

    /**
     * Parses `cmd game list-modes <pkg>`, or null when the output is not the shape the
     * CLI prints (wrong ROM, wrong package, an error). Null means "could not read the
     * device's answer", never "not supported".
     */
    fun parseModes(output: String): Modes? {
        val current = CURRENT.find(output)?.groupValues?.get(1)?.lowercase() ?: return null
        val available = AVAILABLE.find(output)?.groupValues?.get(1)
            ?.split(',')
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            ?: return null
        return Modes(current = current, available = available)
    }

    /**
     * Parses every `[Game Mode:N,…]` block from `cmd game list-configs <pkg>`.
     *
     * A device with no entry answers "No intervention found" — a real reading, returned
     * as an empty list, not an error.
     */
    fun parseInterventions(output: String): List<Intervention> {
        if (NO_INTERVENTION.containsMatchIn(output)) return emptyList()
        return MODE_BLOCK.findAll(output).mapNotNull { match ->
            val mode = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val body = match.groupValues[2]
            Intervention(
                gameMode = mode,
                fps = FPS.find(body)?.groupValues?.get(1)?.toIntOrNull(),
                scaling = SCALING.find(body)?.groupValues?.get(1)?.toFloatOrNull()
            )
        }.toList()
    }

    /**
     * The block the `cmd game set` fallback writes, if present; otherwise the first
     * block the device reports. Null when there is no entry at all.
     */
    fun parseIntervention(output: String): Intervention? {
        val interventions = parseInterventions(output)
        return interventions.firstOrNull { it.gameMode == CUSTOM_MODE }
            ?: interventions.firstOrNull()
    }

    /**
     * Which modes the `game_overlay` table written by
     * [com.catsmoker.app.screens.gaming.graphics.GameInterventions] actually carries rows for:
     * PERFORMANCE (2) and BATTERY (3).
     *
     * `standard` is deliberately absent. Measured on a POCO X3 NFC (Android 15, Genshin Impact
     * 7.3.0): the table stored with `fps=120` for modes 2 and 3 changes nothing while the game sits
     * in `standard` — `frameRateOverride` stayed 60 Hz and the open world delivered 40.5 fps — and
     * took effect only once the game was moved into `performance`.
     */
    private val OVERLAY_MODES = setOf("performance", "battery")

    /** Whether the overlay table's rows cover [mode]. */
    fun modeAppliesOverlay(mode: String?): Boolean =
        mode != null && mode.lowercase() in OVERLAY_MODES

    /** `cmd game mode <mode> <pkg>` — the mode subcommand, never `set --mode`. */
    fun modeArgs(pkg: String, mode: String): List<String> = listOf("cmd", "game", "mode", mode, pkg)

    /** `cmd game mode performance <pkg>` — the mode subcommand, never `set --mode`. */
    fun performanceModeArgs(pkg: String): List<String> = modeArgs(pkg, "performance")

    /** `cmd game reset <pkg>` — clears a custom (`cmd game set`) entry and the mode override. */
    fun resetArgs(pkg: String): List<String> = listOf("cmd", "game", "reset", pkg)

    /**
     * What the pacing activation must do next, from the device's own `cmd game list-modes`
     * answer.
     *
     * Pure so the decision is unit-tested rather than only observable on a device:
     * - a game already in a mode the table covers needs no mode command at all;
     * - `standard` (or anything else outside the table) must be switched to `performance` —
     *   writing the table and leaving the game in `standard` is the exact no-op this avoids;
     * - an unreadable answer still tries the mode command: there is no reading to contradict it,
     *   and its own read-back decides afterwards.
     *
     * `available game modes` is deliberately **not** a gate. A POCO X3 NFC reports
     * `[standard, custom]` before any intervention and still accepts `cmd game mode 2`, only then
     * listing performance/battery/custom. Refusing to try because `performance` was not listed yet
     * would have sent every such ROM down the `cmd game set` path for no reason.
     */
    fun planPacingActivation(modes: Modes?): PacingStep =
        if (modes != null && modeAppliesOverlay(modes.current)) {
            PacingStep.OVERLAY_READY
        } else {
            PacingStep.SWITCH_TO_PERFORMANCE
        }

    /**
     * The commands that undo what activation did to the game-manager state, in order.
     *
     * The custom entry comes first because a mode switch does not undo `cmd game set`: measured
     * on a POCO X3 NFC (Android 15), `cmd game reset <pkg>` clears the custom mode-4 row and
     * returns the mode to `standard`. When the package carried its own custom entry before
     * activation that entry is re-issued instead of wiped, and the prior mode is restored last so
     * the reset cannot overwrite it.
     */
    fun planGameManagerRestore(
        pkg: String,
        previousMode: String,
        priorCustomFps: Int?,
        priorCustomScaling: Float? = null,
    ): RestoreCommands = RestoreCommands(
        clear = if (priorCustomFps != null) {
            customInterventionArgs(pkg, priorCustomFps, priorCustomScaling)
        } else {
            resetArgs(pkg)
        },
        mode = modeArgs(pkg, previousMode),
        restoresPriorCustom = priorCustomFps != null,
    )

    /**
     * The `cmd game set` fallback used only when the `device_config game_overlay`
     * table refuses the write. Carries the panel's peak (never a lower value) and the
     * user's sanitized downscale, so the fallback can never introduce a ceiling the
     * table path would not have set.
     */
    fun customInterventionArgs(pkg: String, maxFps: Int, downscale: Float?): List<String> {
        val factor = GameInterventions.sanitizeDownscale(downscale)
        return buildList {
            add("cmd")
            add("game")
            add("set")
            add("--fps")
            add(maxFps.toString())
            if (factor != null) {
                add("--downscale")
                add(GameInterventions.downscaleText(factor))
            }
            add(pkg)
        }
    }
}
