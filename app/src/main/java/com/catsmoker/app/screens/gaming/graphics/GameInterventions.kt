package com.catsmoker.app.screens.gaming.graphics

import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.mode.GameCommandParser
import com.catsmoker.app.screens.gaming.mode.SettingValue
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android 12+'s own per-game interventions, applied through the table the system itself consults.
 *
 * `device_config put game_overlay <pkg> mode=2,…fps=N:mode=3,…fps=N` is the same mechanism Android's
 * game frame-rate interventions documentation describes, and the one the reference project ships —
 * `reference/file-engineering/GenshinConfig-main/script/genshin.sh` puts it for Genshin Impact, and
 * its reverter `genshun.sh` takes it back out with `device_config delete`. Both halves are
 * reproduced here, format verbatim.
 *
 * This is *not* the same lever as the `cmd game mode` selection Gaming Mode already
 * sends: that command sets which mode the game is in *right now*, while `game_overlay` is the
 * per-package table GameManager reads to decide what each mode means. Setting both the PERFORMANCE
 * (mode 2) and STANDARD (mode 3) rows means the raised cap holds whichever mode the system picks —
 * the reference script does the same, and one row without the other would silently lose the cap as
 * soon as the device decides it is not in performance mode.
 *
 * ## The table alone is not the whole mechanism
 *
 * The table is consulted for the mode the game is *in*: a package sitting in `standard` ignores it.
 * Measured on a POCO X3 NFC (Android 15) with Genshin Impact 7.3.0: table stored with an
 * `fps=120` row for modes 2 and 3 while the game stayed in `standard` moved nothing —
 * `frameRateOverride` stayed 60 Hz and the open world delivered 40.5 fps; after `cmd game mode 2`
 * the same table was honoured (`frameRateOverride` 120 Hz, 50.3 fps average). So [apply] follows
 * the table write with putting the game into a mode that reads it and confirming that mode, and
 * falls back to `cmd game set --fps` (the custom entry, mode 4) when either half is refused —
 * that shape was measured to be honoured on the same phone as well.
 *
 * What this lever is **not**: it raises the rate the platform paces frames at and removes the
 * vsync quantisation loss, it does not raise a cap the game itself enforces. Genshin 7.3.0 keeps
 * requesting 60 Hz from its own settings screen whatever the platform offers, and its in-game FPS
 * list stays 24/30/45/60.
 *
 * Two honest limits, both stated rather than hidden:
 *
 * - **The value can be taken away mid-session.** `device_config` entries are server-syncable flags,
 *   and a flag push from the OEM can overwrite whatever this app wrote. That is one more reason the
 *   read-back after writing exists, and why deactivation is an explicit `delete` rather than "leave
 *   it, it will be gone eventually".
 * - **Restore is shaped by what was there before.** A package that already carried an intervention
 *   gets its old value put back; one that carried none gets a `delete`. Writing an assumed "unset"
 *   over a real prior value would be the same mistake as restoring an assumed setting — it replaces
 *   something the user (or another tool) had set deliberately.
 *
 * Every write is confirmed by reading the value back, and a device that refuses the command reports
 * the refusal in its own words rather than counting the request as done.
 */
@Singleton
class GameInterventions @Inject constructor(
    private val shellRunner: ShellRunner
) {
    /**
     * What the device actually holds for one package.
     *
     * `device_config get` prints the literal string `null` when a flag is not set, which is a real
     * answer and must not be confused with a read that failed. [Unreadable] is kept apart from
     * [Unset] for the same reason [com.catsmoker.app.screens.gaming.mode.SettingValue] keeps
     * `existed = false` apart from null: one is a reading, the other is the absence of one.
     */
    sealed interface OverlayValue {
        /** The table entry the device is holding, exactly as `device_config get` printed it. */
        data class Set(val value: String) : OverlayValue

        /** The device answered, and the package has no entry. */
        data object Unset : OverlayValue

        /** The device would not answer at all; [reason] is its own output. */
        data class Unreadable(val reason: String) : OverlayValue
    }

    /**
     * Whether an intervention landed.
     *
     * @param applied the read-back's verdict, never the command's exit code alone.
     * @param refusal the device's own words when it refused, or null when nothing was refused.
     */
    data class Outcome(val applied: Boolean, val refusal: String?)

    /** Reads the intervention a package currently has, or the reason it could not be read. */
    suspend fun readOverlay(pkg: String): OverlayValue = withContext(Dispatchers.IO) {
        val result = shellRunner.execSafeResult("device_config", "get", NAMESPACE, pkg)
        if (!result.isSuccess) {
            return@withContext OverlayValue.Unreadable(
                listOf(result.stdout, result.stderr).filter { it.isNotBlank() }.joinToString("\n")
                    .ifBlank { "device_config exited ${result.exitCode} and said nothing" }
            )
        }
        val raw = result.stdout.trim()
        // `null` and an empty line both mean "not set" — see SettingValue.fromCommandOutput, which
        // this mirrors rather than re-deriving, so the two channels can never disagree.
        val parsed = SettingValue.fromCommandOutput(raw)
        if (parsed.existed) OverlayValue.Set(parsed.value) else OverlayValue.Unset
    }

    /** Change only scale in the same table the caller recorded for restoration. */
    suspend fun applyScale(pkg: String, downscale: Float, previous: SettingValue): Outcome = withContext(Dispatchers.IO) {
        val wanted = scaleOnlyValue(downscale, previous.value.takeIf { previous.existed })
            ?: return@withContext Outcome(false, "Could not safely merge render scale into the prior game overlay")
        val write = shellRunner.execSafeResult("device_config", "put", NAMESPACE, pkg, wanted)
        val confirmed = write.isSuccess && (readOverlay(pkg) as? OverlayValue.Set)?.value == wanted
        Outcome(confirmed, if (confirmed) null else "Render-scale write was refused or not confirmed")
    }

    /**
     * Writes the intervention for [pkg] at [maxFps] frames a second, puts the game into a mode that
     * actually applies it, and confirms both by reading them back.
     *
     * The caller is expected to have captured the prior value first (Gaming Mode does, in its
     * snapshot, *before* anything is written) — this method only reports what happened, it does not
     * remember what was there.
     *
     * Order matters and is the point of this method: the table is written first, then the active
     * mode is checked and moved to `performance` when it would ignore the table, and only if either
     * half is refused does the `cmd game set --fps` custom entry get used instead. A table written
     * while the game stays in `standard` looks like a success in `device_config get` and changes
     * nothing on screen.
     *
     * @param downscale optional WindowManager backbuffer scale (0.3..0.9, official range).
     *   Null (the default) keeps the reference format byte-identical — no silent resolution
     *   change. Anything outside the range is sanitized to null by [sanitizeDownscale], so an
     *   invalid choice degrades to the FPS-only intervention rather than failing the whole write.
     */
    suspend fun apply(pkg: String, maxFps: Int, downscale: Float? = null): Outcome = withContext(Dispatchers.IO) {
        val table = applyOverlay(pkg, maxFps, downscale)
        if (table.applied && enterOverlayMode(pkg)) return@withContext Outcome(applied = true, refusal = null)
        // Either the table was refused, or the package would not move into a mode that reads it.
        // Some ROMs ship without the `game_overlay` device_config namespace, and some keep a game
        // in `standard` no matter what `cmd game mode` answers; `cmd game set` writes a custom
        // entry (mode 4) the device applies on its own, readable back through `list-configs`. It is
        // tried only after the reference-format path fails, and its own read-back decides.
        val custom = applyViaCmdGame(pkg, maxFps, downscale)
        if (custom?.applied == true) return@withContext Outcome(applied = true, refusal = null)
        val refusal = listOfNotNull(table.refusal, custom?.refusal).joinToString("; ").ifBlank {
            "the game stayed in a mode that ignores the intervention"
        }
        Outcome(applied = false, refusal = refusal)
    }

    /**
     * Makes sure the game is in a mode whose row the table carries (mode 2 / mode 3), and confirms
     * it through `list-modes`.
     *
     * A game already in `performance` or `battery` is left alone — those are the two rows
     * [overlayValue] writes. `standard` is the mode that ignores the table, so it is switched. A
     * ROM that does not offer `performance` is not forced (the caller's `cmd game set` fallback
     * covers that case), and a ROM whose `list-modes` cannot be read at all is accepted on the
     * mode command's own exit code, since there is no reading to confirm against.
     */
    private suspend fun enterOverlayMode(pkg: String): Boolean {
        val before = readModes(pkg)
        return when (GameCommandParser.planPacingActivation(before)) {
            // Already in a mode whose row the table carries — no mode command needed.
            GameCommandParser.PacingStep.OVERLAY_READY -> true
            GameCommandParser.PacingStep.SWITCH_TO_PERFORMANCE -> {
                val set = shellRunner.execSafeResult(
                    *GameCommandParser.performanceModeArgs(pkg).toTypedArray()
                )
                if (!set.isSuccess) return false
                // With no reading to confirm against, the mode command's own exit code is the
                // answer; otherwise the mode the device reports afterwards is.
                if (before == null) true
                else GameCommandParser.modeAppliesOverlay(readModes(pkg)?.current)
            }
        }
    }

    /** The game-manager mode answer for [pkg], or null when the device will not give one. */
    suspend fun readModes(pkg: String): GameCommandParser.Modes? {
        val result = shellRunner.execSafeResult("cmd", "game", "list-modes", pkg)
        if (!result.isSuccess) return null
        return GameCommandParser.parseModes(result.stdout)
    }

    /** The `device_config game_overlay` path — the reference-format write. */
    private suspend fun applyOverlay(pkg: String, maxFps: Int, downscale: Float?): Outcome {
        val wanted = overlayValue(maxFps, downscale)
        val write = shellRunner.execSafeResult("device_config", "put", NAMESPACE, pkg, wanted)
        if (!write.isSuccess) {
            return Outcome(
                applied = false,
                refusal = listOf(write.stdout, write.stderr).filter { it.isNotBlank() }
                    .joinToString("\n").ifBlank { "device_config exited ${write.exitCode} and said nothing" }
            )
        }
        // The exit code only says `device_config` ran. What the device now holds is the fact.
        return when (val readBack = readOverlay(pkg)) {
            is OverlayValue.Set -> Outcome(applied = readBack.value == wanted, refusal = null)
            is OverlayValue.Unset -> Outcome(applied = false, refusal = "device_config accepted the write but the flag did not stay set")
            is OverlayValue.Unreadable -> Outcome(applied = false, refusal = readBack.reason)
        }
    }

    /**
     * The `cmd game set` fallback: the panel's measured peak (never lower) plus the
     * user's sanitized downscale, confirmed by `cmd game list-configs`.
     *
     * Null when `cmd game` itself cannot answer — the caller then keeps the table
     * path's refusal rather than inventing a second one. Gaming Mode's deactivation
     * already sends `cmd game reset`, so a custom entry this path writes is cleared by
     * the existing revert; nothing extra is restored here.
     */
    private suspend fun applyViaCmdGame(pkg: String, maxFps: Int, downscale: Float?): Outcome? {
        val args = GameCommandParser.customInterventionArgs(pkg, maxFps, downscale)
        val write = shellRunner.execSafeResult(*args.toTypedArray())
        if (!write.isSuccess) {
            val refusal = listOf(write.stdout, write.stderr).filter { it.isNotBlank() }
                .joinToString("\n").ifBlank { "cmd game exited ${write.exitCode} and said nothing" }
            return Outcome(applied = false, refusal = refusal)
        }
        val readBack = readGameIntervention(pkg)
        val factor = sanitizeDownscale(downscale)
        val fpsOk = readBack?.fps == maxFps
        val scaleOk = factor == null || readBack?.scaling?.let { kotlin.math.abs(it - factor) < SCALE_TOLERANCE } == true
        return if (fpsOk && scaleOk) {
            Outcome(applied = true, refusal = null)
        } else {
            Outcome(
                applied = false,
                refusal = "cmd game accepted the request but list-configs did not show it"
            )
        }
    }

    /**
     * The current custom intervention as GameManager lists it, or null when the device
     * will not answer. Read-only; used for the fallback's read-back, never to guess.
     */
    suspend fun readGameIntervention(pkg: String): GameCommandParser.Intervention? {
        val result = shellRunner.execSafeResult("cmd", "game", "list-configs", pkg)
        if (!result.isSuccess) return null
        return GameCommandParser.parseIntervention(result.stdout)
    }

    /**
     * Puts the table back the way it was before Gaming Mode touched it.
     *
     * [previous] comes from the activation snapshot, so it is either the entry the device really
     * held or `existed = false` for "had none" — the same contract every other snapshot field
     * carries. A `null` previous never reaches here; Gaming Mode leaves the flag alone when it
     * could not read it, because touching what was not measured is how an assumed value ends up
     * written over a deliberate one.
     *
     * @return whether the table now holds what it held before, per a read-back.
     */
    suspend fun restore(pkg: String, previous: SettingValue): Boolean = withContext(Dispatchers.IO) {
        if (previous.existed) {
            val put = shellRunner.execSafeResult(
                "device_config", "put", NAMESPACE, pkg, previous.value
            )
            put.isSuccess && (readOverlay(pkg) as? OverlayValue.Set)?.value == previous.value
        } else {
            // The package had no entry, so removing ours is the restore — this is `genshun.sh`'s
            // own revert step.
            val delete = shellRunner.execSafeResult("device_config", "delete", NAMESPACE, pkg)
            delete.isSuccess && readOverlay(pkg) == OverlayValue.Unset
        }
    }

    companion object {
        /** Keep unknown fields and other modes intact; refuse an ambiguous table rather than replace it. */
        fun scaleOnlyValue(downscale: Float, previous: String? = null): String? {
            val factor = downscaleText(sanitizeDownscale(downscale) ?: return null)
            val scaleField = "downscaleFactor=$factor"
            val targetModes = listOf(2, 3)
            val seen = mutableSetOf<Int>()
            val rows = previous?.split(':').orEmpty().map { row ->
                val fields = row.split(',')
                if (fields.any { it.indexOf('=') <= 0 }) return null
                val keys = fields.map { it.substringBefore('=').trim() }
                if (keys.any { it.isEmpty() } || keys.size != keys.toSet().size) return null
                val mode = fields.getOrNull(keys.indexOf("mode"))
                    ?.substringAfter('=')?.trim()?.toIntOrNull() ?: return null
                if (!seen.add(mode)) return null
                if (mode !in targetModes) return@map row
                val scaleIndex = keys.indexOf("downscaleFactor")
                if (scaleIndex < 0) "$row,$scaleField"
                else fields.mapIndexed { i, field -> if (i == scaleIndex) scaleField else field }.joinToString(",")
            }
            return (rows + targetModes.filterNot(seen::contains).map { "mode=$it,$scaleField" }).joinToString(":")
        }
        /** The `device_config` namespace Android's game interventions live in. */
        private const val NAMESPACE = "game_overlay"

        /**
         * The intervention entry for [maxFps], in the reference script's exact format.
         *
         * One PERFORMANCE (mode 2) and one STANDARD (mode 3) row, joined by `:` — the format
         * `game_overlay` parses — with `downscaleFactor=false` so the intervention cannot silently
         * render the game at a lower resolution to buy the frame rate. Both rows are needed: a
         * device that reports itself out of performance mode consults the STANDARD row, and only
         * one row would mean the cap holds exactly until then.
         *
         */
        fun overlayValue(maxFps: Int): String =
            "mode=2,opengles=0,downscaleFactor=false,fps=$maxFps" +
                ":mode=3,opengles=0,downscaleFactor=false,fps=$maxFps"

        fun overlayValue(maxFps: Int, downscale: Float?): String {
            val factor = sanitizeDownscale(downscale) ?: return overlayValue(maxFps)
            val text = downscaleText(factor)
            return "mode=2,opengles=0,downscaleFactor=$text,fps=$maxFps" +
                ":mode=3,opengles=0,downscaleFactor=$text,fps=$maxFps"
        }

        /**
         * The scale the way both `game_overlay` and `cmd game --downscale` spell it:
         * two decimals, trailing zeros stripped ("0.85" stays, "0.80" prints "0.8").
         * Locale.US so no locale ever emits "0,85", which neither parser accepts.
         */
        fun downscaleText(factor: Float): String =
            String.format(Locale.US, "%.2f", factor).trimEnd('0').trimEnd('.')

        /**
         * Accepts only the official downscale range (AOSP `cmd game set --downscale`: 0.3..0.9).
         *
         * Anything else — null, NaN, infinite, out of range — returns null, meaning "no
         * downscale". Substituting a nearby valid scale would render at a resolution the user
         * did not choose, so the invalid choice degrades to the FPS-only entry instead.
         */
        fun sanitizeDownscale(downscale: Float?): Float? {
            if (downscale == null || !downscale.isFinite()) return null
            return if (downscale in MIN_DOWNSCALE..MAX_DOWNSCALE) downscale else null
        }

        /** Official downscale bounds shared by `device_config game_overlay` and `cmd game`. */
        const val MIN_DOWNSCALE = 0.3f

        /** Official downscale bounds shared by `device_config game_overlay` and `cmd game`. */
        const val MAX_DOWNSCALE = 0.9f

        /** Stored scales differing by less than this are the same choice. */
        private const val SCALE_TOLERANCE = 0.005f

        /** The opt-in choices the UI offers (0.9 is near-lossless, 0.7 the documented floor). */
        val DOWNSCALE_CHOICES = listOf(0.9f, 0.85f, 0.8f, 0.75f, 0.7f)
    }
}
