package com.catsmoker.app.screens.editgamefiles.games.pubg



/**
 * Pure presentation/selection rules for the PUBG save editor.
 *
 * The screen used to select chips from the pending-edit map alone, so a freshly read save
 * showed nothing selected even though the game had values for every field. This object keeps
 * the three states separate: the file's saved values, the user's pending changes, and what a
 * chip should show (the pending value when one exists, otherwise the saved value). It also
 * keeps a selection that equals the saved value out of the edit map, so "Apply" cannot light
 * up for a no-op and the unsaved-changes line only appears for a real difference.
 */
object PubgSaveSelection {

    private val FPS_FIELDS = setOf(
        PubgSavePatcher.FIELD_BATTLE_FPS,
        PubgSavePatcher.FIELD_LOBBY_FPS,
        PubgSavePatcher.FIELD_FPS_LEVEL
    )

    private val RENDER_FIELDS = setOf(
        PubgSavePatcher.FIELD_BATTLE_RENDER,
        PubgSavePatcher.FIELD_LOBBY_RENDER
    )

    private val STYLE_FIELDS = setOf(
        PubgSavePatcher.FIELD_BATTLE_STYLE,
        PubgSavePatcher.FIELD_LOBBY_STYLE
    )

    private val VIEW_FIELDS = PubgSavePatcher.VIEW_FIELDS.toSet()

    /** The value the editor should display: the pending edit first, else the file's own. */
    fun effectiveValue(
        read: PubgSavePatcher.ReadResult?,
        edits: Map<String, Int>,
        name: String
    ): Int? = edits[name] ?: savedValue(read, name)

    fun savedValue(read: PubgSavePatcher.ReadResult?, name: String): Int? =
        (read?.fields?.get(name) as? PubgSavePatcher.FieldOutcome.Value)?.value

    fun supports(read: PubgSavePatcher.ReadResult?, fields: Set<String>): Boolean =
        read != null && read.isGvas && fields.all {
            read.fields[it] is PubgSavePatcher.FieldOutcome.Value
        }

    val fpsFields: Set<String> get() = FPS_FIELDS
    val renderFields: Set<String> get() = RENDER_FIELDS
    val styleFields: Set<String> get() = STYLE_FIELDS
    val viewFields: Set<String> get() = VIEW_FIELDS

    fun fpsEditable(read: PubgSavePatcher.ReadResult?): Boolean = supports(read, FPS_FIELDS)

    fun renderEditable(read: PubgSavePatcher.ReadResult?): Boolean = supports(read, RENDER_FIELDS)

    fun styleEditable(read: PubgSavePatcher.ReadResult?): Boolean = supports(read, STYLE_FIELDS)

    fun viewEditable(read: PubgSavePatcher.ReadResult?): Boolean = supports(read, VIEW_FIELDS)

    /**
     * The three FPS ints a save carries, read as they are.
     *
     * A stock v4.7.0 save is **not** a uniform tier: measured on the reference POCO, Active.sav
     * and SettingConfig_Slot.sav both hold `BattleFPS 8`, `LobbyFPS 7`, `FPSLevel 4`. Requiring
     * all three to equal one tier left every chip unselected on a fresh read, which is what this
     * data class exists to prevent.
     */
    data class FpsValues(val battle: Int?, val lobby: Int?, val level: Int?) {
        /** True when the three fields do not all carry the same value. */
        val mismatch: Boolean
            get() = lobby != null && level != null &&
                !(battle == lobby && battle == level)
    }

    fun fpsValues(read: PubgSavePatcher.ReadResult?, edits: Map<String, Int>): FpsValues = FpsValues(
        battle = effectiveValue(read, edits, PubgSavePatcher.FIELD_BATTLE_FPS),
        lobby = effectiveValue(read, edits, PubgSavePatcher.FIELD_LOBBY_FPS),
        level = effectiveValue(read, edits, PubgSavePatcher.FIELD_FPS_LEVEL),
    )

    /** The tier a raw field value means (`6 → 60`, `7 → 90`, `8 → 120`), or null when unknown. */
    fun fpsForValue(value: Int?): Int? =
        PubgSavePatcher.FPS_TIERS.firstOrNull { it.battleFps == value }?.fps

    /**
     * Which frame-rate chip is highlighted: the tier the save's Battle FPS value names, falling
     * back to the FPS Level when the battle field is missing.
     *
     * The battle value is the one the in-match FPS is read from, and on the measured stock save it
     * is `8` (120) while Lobby is `7` and FPS Level is `4` — the old all-three-must-match rule
     * highlighted nothing there.
     */
    fun selectedFps(
        read: PubgSavePatcher.ReadResult?,
        edits: Map<String, Int>
    ): Int? = fpsForValue(effectiveValue(read, edits, PubgSavePatcher.FIELD_BATTLE_FPS))
        ?: fpsForValue(effectiveValue(read, edits, PubgSavePatcher.FIELD_FPS_LEVEL))

    fun selectedRender(
        read: PubgSavePatcher.ReadResult?,
        edits: Map<String, Int>
    ): Int? = PubgSavePatcher.RENDER_TIERS.firstOrNull { tier ->
        effectiveValue(read, edits, PubgSavePatcher.FIELD_BATTLE_RENDER) == tier.value &&
            effectiveValue(read, edits, PubgSavePatcher.FIELD_LOBBY_RENDER) == tier.value
    }?.value

    fun selectedView(
        read: PubgSavePatcher.ReadResult?,
        edits: Map<String, Int>
    ): PubgSavePatcher.ViewPreset? = PubgSavePatcher.VIEW_PRESETS.firstOrNull { preset ->
        effectiveValue(read, edits, PubgSavePatcher.FIELD_TP_VIEW) == preset.tpView &&
            effectiveValue(read, edits, PubgSavePatcher.FIELD_FP_VIEW) == preset.fpView
    }

    fun selectedStyle(
        read: PubgSavePatcher.ReadResult?,
        edits: Map<String, Int>
    ): Int? = PubgSavePatcher.STYLE_TIERS.firstOrNull { tier ->
        effectiveValue(read, edits, PubgSavePatcher.FIELD_BATTLE_STYLE) == tier.value &&
            effectiveValue(read, edits, PubgSavePatcher.FIELD_LOBBY_STYLE) == tier.value
    }?.value

    /**
     * Tapping a frame-rate chip.
     *
     * It clears only when the file already carries that whole tier (all three ints equal it). On a
     * mismatched save —— the measured stock `8 / 7 / 4` — tapping the highlighted `120 FPS` chip
     * must *write* the tier (`8 / 8 / 8`) rather than toggle an empty edit away.
     */
    fun toggleFps(
        read: PubgSavePatcher.ReadResult?,
        current: Map<String, Int>,
        fps: Int
    ): Map<String, Int> {
        val desired = PubgSavePatcher.fpsEdits(fps)
        val alreadyExact = desired.isNotEmpty() && desired.all { (name, value) ->
            effectiveValue(read, current, name) == value
        }
        if (alreadyExact) return current - FPS_FIELDS
        return applySet(current, FPS_FIELDS, desired, read)
    }

    fun toggleRender(
        read: PubgSavePatcher.ReadResult?,
        current: Map<String, Int>,
        value: Int
    ): Map<String, Int> {
        if (selectedRender(read, current) == value) return current - RENDER_FIELDS
        return applySet(current, RENDER_FIELDS, PubgSavePatcher.renderEdits(value), read)
    }

    fun toggleView(
        read: PubgSavePatcher.ReadResult?,
        current: Map<String, Int>,
        preset: PubgSavePatcher.ViewPreset
    ): Map<String, Int> {
        if (selectedView(read, current) == preset) return current - VIEW_FIELDS
        return applySet(
            current,
            VIEW_FIELDS,
            PubgSavePatcher.viewEdits(preset.tpView, preset.fpView),
            read
        )
    }

    fun toggleStyle(
        read: PubgSavePatcher.ReadResult?,
        current: Map<String, Int>,
        value: Int
    ): Map<String, Int> {
        if (selectedStyle(read, current) == value) return current - STYLE_FIELDS
        return applySet(current, STYLE_FIELDS, PubgSavePatcher.styleEdits(value), read)
    }

    /** Clearing one anchor clears its paired fields, so no half-set ever survives. */
    fun clear(current: Map<String, Int>, name: String): Map<String, Int> {
        val paired = when (name) {
            PubgSavePatcher.FIELD_BATTLE_FPS -> FPS_FIELDS
            PubgSavePatcher.FIELD_BATTLE_RENDER -> RENDER_FIELDS
            PubgSavePatcher.FIELD_BATTLE_STYLE -> STYLE_FIELDS
            PubgSavePatcher.FIELD_TP_VIEW -> VIEW_FIELDS
            else -> setOf(name)
        }
        return current - paired
    }

    private fun applySet(
        current: Map<String, Int>,
        fields: Set<String>,
        desired: Map<String, Int>,
        read: PubgSavePatcher.ReadResult?
    ): Map<String, Int> {
        if (desired.isEmpty()) return current
        val next = (current - fields).toMutableMap()
        // Keep only genuine differences from the file. When a field has no saved value the
        // edit stays pending so Apply will report the patch refusal instead of silently
        // pretending the value is already there.
        desired.forEach { (name, value) ->
            if (savedValue(read, name) != value) next[name] = value
        }
        return next
    }
}
