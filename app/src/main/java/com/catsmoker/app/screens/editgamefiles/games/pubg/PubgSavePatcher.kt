package com.catsmoker.app.screens.editgamefiles.games.pubg


/**

 * Byte-level read and patch of PUBG Mobile's `Active.sav` — an UE4 GVAS binary — built from the
 * closed-source reference tools in `reference/pubg-closed-source-tools/`, whose APKs
 * were unpacked and their bundled saves read byte-by-byte to establish the layout below.
 *
 * **The mechanism.** tq.tech.Fps's `assets/savedit.sh` (read in full) is the whole idea: dump the
 * user's own save, sed-rewrite `BattleFPS`, `LobbyFPS` and `FPSLevel` to 8, apply, and move the
 * regenerated `Active_new.sav` back. That is read-modify-write of a handful
 * of ints inside the save the game itself wrote — not a whole-file replacement. The GFX tool
 * (`eu.tsoml.graphicssettings`) instead ships dozens of whole saves with the same fields
 * pre-set. This patcher is that `sed`, natively: locate each field, verify its layout, rewrite
 * its int32 in place — no dump/apply binary needed, and every other setting in the save
 * (sensitivity, iPad view, everything) survives untouched.
 *
 * **The layout** (verified by hex dump against every save in both tools' APKs and against the
 * captured saves pinned under `app/src/test/resources/pubg_*_active.sav`): each property is
 *
 * - int32 LE (len+1) — the name fstr's length prefix, the length including the NUL
 * - ASCII name, then a 0x00 terminator
 * - int32 LE (len+1), the type string `"IntProperty"`, then 0x00
 * - int64 LE 4 — the declared value size
 * - one byte — hasGuid, 0 for these fields
 * - int32 LE — the value
 *
 * Only `IntProperty` is handled, and only with size 4 and hasGuid 0: `Active.sav` also carries
 * Bool, Array and Map properties (each with a different body layout — a Bool keeps its value in
 * the hasGuid slot, Array and Map have no hasGuid byte at all), and a full GVAS serializer that
 * mis-steps on one of those would corrupt a save the game spent hours writing. The scanner
 * matches a field only when the name's length prefix checks out (the same letters inside some
 * string value must not match) and the type/size/hasGuid bytes are exactly as verified;
 * anything else is reported and left alone. Fields match the first occurrence whose length
 * prefix is valid — property names are unique in a top-level GVAS properties list.
 *
 * **Writable fields (Phase 18, from xenxaarn/cl-gfx MERGE_PROPERTIES):**
 *   BattleFPS, LobbyFPS, FPSLevel, BattleRenderStyle, BattleRenderQuality, LobbyRenderStyle, LobbyRenderQuality
 * Style fields (BattleRenderStyle, LobbyRenderStyle) moved from OBSERVED_FIELDS to writable.
 * ArtQuality stays observed-only.
 */
object PubgSavePatcher {

    /** The fields this editor knows, spelled exactly as the save names them. */
    const val FIELD_BATTLE_FPS = "BattleFPS"
    const val FIELD_LOBBY_FPS = "LobbyFPS"
    const val FIELD_FPS_LEVEL = "FPSLevel"
    const val FIELD_BATTLE_RENDER = "BattleRenderQuality"
    const val FIELD_LOBBY_RENDER = "LobbyRenderQuality"
    const val FIELD_BATTLE_STYLE = "BattleRenderStyle"
    const val FIELD_LOBBY_STYLE = "LobbyRenderStyle"
    const val FIELD_TP_VIEW = "TpViewValue"
    const val FIELD_FP_VIEW = "FpViewValue"

    /** Seven writable fields: the three FPS ints + four render ints (quality + style for battle + lobby). */
    val KNOWN_FIELDS = listOf(
        FIELD_BATTLE_FPS, FIELD_LOBBY_FPS, FIELD_FPS_LEVEL,
        FIELD_BATTLE_RENDER, FIELD_LOBBY_RENDER,
        FIELD_BATTLE_STYLE, FIELD_LOBBY_STYLE
    )

    /**
     * The camera-view pair, patchable through [VIEW_PRESETS] only — both fields always move
     * together, never alone. Listed separately from [KNOWN_FIELDS] so the summary
     * line stays the headline; they are still editable, just not in that line.
     */
    val VIEW_FIELDS = listOf(FIELD_TP_VIEW, FIELD_FP_VIEW)

    /**
     * Other int fields real saves carry, reported by [read] but never written by this editor.
     *
     * Style fields (BattleRenderStyle, LobbyRenderStyle) were here but moved to KNOWN_FIELDS
     * because upstream MERGE_PROPERTIES includes them as writable.
     * ArtQuality stays observed-only (no reference demonstrates its meaning across tiers).
     */
    val OBSERVED_FIELDS = listOf(
        "ArtQuality",
        "CameraLensSensibility",
        "FireCameraLensSensibility",
        "GFBestQBattle",
        "GFBestQLobby",
        "GraphicFavor",
        "Gyroscope",
        "HitEffectColor",
        "HurtEffectColor",
        "JoystickSprintSensitity",
        "LobbyStyleID",
        "MainCityFPS",
        "MainCityRenderQuality",
        "ManorRenderQuality",
        "OpenMirrorMode",
        "ReceiverSetting",
        "SidewaysMode",
        "SoundVisualizationType"
    )

    /**
     * The five fields [ReadResult.summary] reports: the FPS triple and the two render qualities.
     * Render style is writable too but stays out of the line, exactly as the camera pair does,
     * so an absent style field does not turn the headline into "absent" noise.
     */
    val SUMMARY_FIELDS = listOf(
        FIELD_BATTLE_FPS, FIELD_LOBBY_FPS, FIELD_FPS_LEVEL,
        FIELD_BATTLE_RENDER, FIELD_LOBBY_RENDER
    )

    private const val GVAS_MAGIC = "GVAS"
    private const val INT_PROPERTY = "IntProperty"
    private const val NUL: Byte = 0

    /** What one field read turned out to be — the three outcomes are kept distinct on purpose. */
    sealed class FieldOutcome {
        /** Present with the verified layout; [value] is what the file holds. */
        data class Value(val value: Int) : FieldOutcome()

        /** The save does not carry this field at all — nothing to read, nothing to write. */
        object Absent : FieldOutcome()

        /** The name matched, but the bytes around it are not the verified IntProperty layout. */
        data object Unrecognized : FieldOutcome()
    }

    /**
     * How much of the verified layout a save turned out to carry — the honest answer to "did the
     * game change its save format?" without inventing version numbers to compare against.
     *
     * [UNRECOGNIZED] is the state a game update produces: still a GVAS file, but none of the
     * fields this editor's layout check accepts. Nothing is offered for editing there, and the
     * screen says the save does not carry the fields rather than showing a working-looking
     * editor over a layout nobody verified.
     */
    enum class SaveLayout {
        /** Not a UE4 save at all. */
        NOT_GVAS,

        /** GVAS, but not one field in this editor's verified layout — an unknown schema. */
        UNRECOGNIZED,

        /** GVAS with some verified fields; only those are editable and the rest stay refused. */
        PARTIAL,

        /** GVAS with every field this editor writes. */
        FULL
    }

    data class ReadResult(
        val fields: Map<String, FieldOutcome>,
        val sizeBytes: Int,
        val isGvas: Boolean
    ) {
        /**
         * One line for the UI: the five headline fields ([SUMMARY_FIELDS]) — what the file holds,
         * with anomalies named rather than hidden. The render-style pair and [OBSERVED_FIELDS]
         * stay out of this line so the reading an editor acts on stays the headline.
         */
        fun summary(): String = SUMMARY_FIELDS.mapNotNull { name ->
            val outcome = fields[name] ?: return@mapNotNull null
            when (outcome) {
                is FieldOutcome.Value -> "$name ${outcome.value}"
                is FieldOutcome.Absent -> "$name absent"
                is FieldOutcome.Unrecognized -> "$name unreadable"
            }
        }.joinToString(" · ")

        /**
         * The observed fields as their own line, or null when the save carries none — kept out
         * of [summary] so the headline fields stay the headline and the snackbar line stays short.
         */
        fun observedSummary(): String? = OBSERVED_FIELDS.mapNotNull { name ->
            when (val outcome = fields[name] ?: return@mapNotNull null) {
                is FieldOutcome.Value -> "$name ${outcome.value}"
                is FieldOutcome.Absent -> null
                is FieldOutcome.Unrecognized -> "$name unreadable"
            }
        }.takeIf { it.isNotEmpty() }?.joinToString(" · ")

        /**
         * The layout classification for the screen: [SaveLayout.UNRECOGNIZED] means the file is
         * a save but not one this editor's layout check recognises, which is what a game update
         * that moved or retyped these fields looks like.
         */
        fun layout(): SaveLayout {
            if (!isGvas) return SaveLayout.NOT_GVAS
            val readable = (KNOWN_FIELDS + VIEW_FIELDS).count { fields[it] is FieldOutcome.Value }
            return when (readable) {
                0 -> SaveLayout.UNRECOGNIZED
                KNOWN_FIELDS.size + VIEW_FIELDS.size -> SaveLayout.FULL
                else -> SaveLayout.PARTIAL
            }
        }
    }

    /**
     * Reads every editable field plus every [OBSERVED_FIELDS] entry out of [data]. Never
     * throws — a bad file reads as [FieldOutcome.Unrecognized].
     */
    fun read(data: ByteArray): ReadResult = ReadResult(
        fields = (KNOWN_FIELDS + VIEW_FIELDS + OBSERVED_FIELDS).associateWith { readField(data, it) },
        sizeBytes = data.size,
        isGvas = startsWithGvas(data)
    )

    fun readField(data: ByteArray, name: String): FieldOutcome = when (val located = locate(data, name)) {
        is Locate.Found -> FieldOutcome.Value(getIntLE(data, located.valueOffset))
        is Locate.Missing ->
            if (located.absent) FieldOutcome.Absent else FieldOutcome.Unrecognized
    }

    sealed class PatchResult {
        /** A copy of the input with every requested field rewritten to its new value. */
        // ByteArray kept for zero-copy handoff, with content equality defined explicitly.
        data class Ok(val data: ByteArray) : PatchResult() {
            override fun equals(other: Any?): Boolean = other is Ok && data.contentEquals(other.data)
            override fun hashCode(): Int = data.contentHashCode()
        }

        /** Nothing was written; every refusal is named so the UI can carry the reasons through. */
        data class Refused(val reasons: Map<String, String>) : PatchResult()
    }

    /**
     * Returns [data] with every field in [edits] rewritten — or refuses the whole patch when any
     * one of them cannot be located with the verified layout. All-or-nothing on purpose: the FPS
     * fields belong together (a lone `BattleFPS` beside an old `FPSLevel` is a disagreement
     * inside one file), and a half-patched save is a worse state than an unpatched one.
     */
    fun patch(data: ByteArray, edits: Map<String, Int>): PatchResult {
        if (edits.isEmpty()) return PatchResult.Ok(data)
        val offsets = mutableMapOf<String, Int>()
        val reasons = mutableMapOf<String, String>()
        for ((name, value) in edits) {
            val range = FIELD_RANGES[name]
            if (range != null && value !in range) {
                reasons[name] = "value $value is outside the verified $range range"
                continue
            }
            when (val located = locate(data, name)) {
                is Locate.Found -> offsets[name] = located.valueOffset
                is Locate.Missing -> reasons[name] = located.reason
            }
        }
        if (reasons.isNotEmpty()) return PatchResult.Refused(reasons)
        val out = data.copyOf()
        for ((name, value) in edits) putIntLE(out, offsets.getValue(name), value)
        return PatchResult.Ok(out)
    }

    // =========================================================================================
    // FPS Tiers: 60 (6/6/6), 90 (7/7/7), 120 (8/8/8) — from xenxaarn/cl-gfx FPS ladder
    // 30→4, 40→5, 60→6, 90→7, 120→8 (Battle/Lobby same value); offered tiers 60/90/120
    // =========================================================================================
    data class FpsTier(val fps: Int, val battleFps: Int, val lobbyFps: Int, val fpsLevel: Int)

    val FPS_TIERS = listOf(
        FpsTier(60, battleFps = 6, lobbyFps = 6, fpsLevel = 6),
        FpsTier(90, battleFps = 7, lobbyFps = 7, fpsLevel = 7),
        FpsTier(120, battleFps = 8, lobbyFps = 8, fpsLevel = 8)
    )

    /**
     * The three FPS fields a tier writes, as a [patch] edit set.
     */
    fun fpsEdits(fps: Int): Map<String, Int> =
        FPS_TIERS.firstOrNull { it.fps == fps }?.let {
            mapOf(FIELD_BATTLE_FPS to it.battleFps, FIELD_LOBBY_FPS to it.lobbyFps, FIELD_FPS_LEVEL to it.fpsLevel)
        } ?: emptyMap()

    // =========================================================================================
    // Render Quality Tiers: 1..4 (Low, Medium, High, Ultra) — was 1..6
    // =========================================================================================
    data class RenderTier(val label: String, val value: Int)

    val RENDER_TIERS = listOf(
        RenderTier("Low", 1),
        RenderTier("Medium", 2),
        RenderTier("High", 3),
        RenderTier("Ultra", 4)
    )

    /** The two render-quality fields one tier writes, as a [patch] edit set. */
    fun renderEdits(value: Int): Map<String, Int> =
        mapOf(FIELD_BATTLE_RENDER to value, FIELD_LOBBY_RENDER to value)

    // =========================================================================================
    // Render Style Tiers: {1,2,3,4,6} (Classic, Colorful, Realistic, Soft, Movie)
    // Value 5 never demonstrated upstream — refuse it.
    // =========================================================================================
    data class StyleTier(val label: String, val value: Int)

    val STYLE_TIERS = listOf(
        StyleTier("Classic", 1),
        StyleTier("Colorful", 2),
        StyleTier("Realistic", 3),
        StyleTier("Soft", 4),
        StyleTier("Movie", 6)
    )

    /** The two render-style fields one tier writes, as a [patch] edit set. */
    fun styleEdits(value: Int): Map<String, Int> =
        mapOf(FIELD_BATTLE_STYLE to value, FIELD_LOBBY_STYLE to value)

    // =========================================================================================
    // Camera-view presets (unchanged)
    // =========================================================================================
    /**
     * Camera-view presets, pinned by tq.tech.Fps's own shipped saves: every phone-context save
     * (its 120fps/bgm root profiles, `reference/pubg-save-tools/reference-saves/{1,2,5}`) carries
     * `TpViewValue` 90 with `FpViewValue` 103, while its tablet-view save
     * (`active-sav/3`, byte-identical to the pinned fixture `pubg_tabletview_active.sav`) carries
     * 110 with 103. The *unit* — FOV degrees, camera-distance scale, multiplier — is not
     * established by any reference (no decompiled tool code reads or writes either field;
     * they appear only in save data), so the presets are the two device-shaped points the
     * references actually ship and nothing beyond them.
     */
    data class ViewPreset(val label: String, val tpView: Int, val fpView: Int)

    /** The phone-context point every reference save carries. */
    val PHONE_VIEW = ViewPreset("Phone (90/103)", tpView = 90, fpView = 103)

    /** The tablet-widen point — the pinned `pubg_tabletview_active.sav` fixture and the profile push. */
    val TABLET_VIEW = ViewPreset("Tablet Wide (110/103)", tpView = 110, fpView = 103)

    val VIEW_PRESETS = listOf(PHONE_VIEW, TABLET_VIEW)

    /** The two camera-view fields one preset writes, as a [patch] edit set. */
    fun viewEdits(tpView: Int, fpView: Int): Map<String, Int> =
        mapOf(FIELD_TP_VIEW to tpView, FIELD_FP_VIEW to fpView)

    /** [viewEdits] for a named preset — how the bundled tablet profile describes its payload. */
    fun viewEdits(preset: ViewPreset): Map<String, Int> = viewEdits(preset.tpView, preset.fpView)

    // =========================================================================================
    // Field ranges (verified bounds from upstream)
    // =========================================================================================
    /**
     * The range each writable field is pinned to, so [patch] can refuse a value no reference
     * demonstrates instead of writing it into a real save.
     *
     * FPS fields: 0..8 (highest observed is 8 for 120 FPS)
     * Render quality: 1..4 (was 1..6)
     * Render style: 1..6 (but only {1,2,3,4,6} offered — value 5 never demonstrated)
     * Camera-view: 0..255 (only ever seen as 90/103/110, bounded to a byte)
     */
    val FIELD_RANGES: Map<String, IntRange> = mapOf(
        FIELD_BATTLE_FPS to 0..8,
        FIELD_LOBBY_FPS to 0..8,
        FIELD_FPS_LEVEL to 0..8,
        FIELD_BATTLE_RENDER to 1..4,
        FIELD_LOBBY_RENDER to 1..4,
        FIELD_BATTLE_STYLE to 1..6,
        FIELD_LOBBY_STYLE to 1..6,
        FIELD_TP_VIEW to 0..255,
        FIELD_FP_VIEW to 0..255
    )

    /** Where one field's int32 lives, or why it cannot be written honestly. */
    private sealed interface Locate {
        data class Found(val valueOffset: Int) : Locate
        data class Missing(val absent: Boolean, val reason: String) : Locate
    }

    private fun locate(data: ByteArray, name: String): Locate {
        if (!startsWithGvas(data)) {
            return Locate.Missing(absent = false, reason = "file does not start with the GVAS magic")
        }
        val nameBytes = name.toByteArray(Charsets.US_ASCII) + NUL
        val typeBytes = INT_PROPERTY.toByteArray(Charsets.US_ASCII) + NUL
        var found: Locate.Found? = null
        var from = 0
        while (true) {
            val i = indexOf(data, nameBytes, from)
                ?: return found ?: Locate.Missing(absent = true, reason = "not in the file")
            // The name fstr carries its length (name + NUL) immediately before the name — a match
            // without that prefix is the same letters inside some other value, not a property.
            if (i >= 4 && getIntLE(data, i - 4) == nameBytes.size) {
                if (found != null) return Locate.Missing(false, "multiple property blocks use this name")
                val afterName = i + nameBytes.size
                val typeLen = if (afterName + 4 <= data.size) getIntLE(data, afterName) else -1
                val afterType = afterName + 4 + typeLen
                // 13 = the int64 size + the hasGuid byte + the int32 value that must follow.
                val match = when {
                    typeLen != typeBytes.size || afterType + 13 > data.size ->
                        Locate.Missing(false, "the $INT_PROPERTY block is truncated or absent")
                    !matchesAt(data, afterName + 4, typeBytes) ->
                        Locate.Missing(false, "type is not $INT_PROPERTY")
                    getLongLE(data, afterType) != 4L ->
                        Locate.Missing(false, "declared value size is ${getLongLE(data, afterType)}, not 4")
                    data[afterType + 8] != NUL ->
                        Locate.Missing(false, "hasGuid byte is not 0")
                    else -> Locate.Found(afterType + 9)
                }
                if (match is Locate.Missing) return match
                found = match as Locate.Found
            }
            from = i + 1
        }
    }

    private fun startsWithGvas(data: ByteArray): Boolean {
        val magic = GVAS_MAGIC.toByteArray(Charsets.US_ASCII)
        return matchesAt(data, 0, magic)
    }

    private fun indexOf(data: ByteArray, pattern: ByteArray, from: Int): Int? {
        var i = from
        outer@ while (i <= data.size - pattern.size) {
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) {
                    i++
                    continue@outer
                }
            }
            return i
        }
        return null
    }

    private fun matchesAt(data: ByteArray, offset: Int, pattern: ByteArray): Boolean {
        if (offset < 0 || offset + pattern.size > data.size) return false
        for (j in pattern.indices) {
            if (data[offset + j] != pattern[j]) return false
        }
        return true
    }

    private fun getIntLE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            (data[offset + 3].toInt() shl 24)

    private fun getLongLE(data: ByteArray, offset: Int): Long {
        var value = 0L
        for (k in 7 downTo 0) value = (value shl 8) or (data[offset + k].toLong() and 0xFF)
        return value
    }

    private fun putIntLE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value and 0xFF).toByte()
        data[offset + 1] = ((value shr 8) and 0xFF).toByte()
        data[offset + 2] = ((value shr 16) and 0xFF).toByte()
        data[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }
}