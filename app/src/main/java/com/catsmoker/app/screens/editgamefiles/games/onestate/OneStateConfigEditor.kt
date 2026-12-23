package com.catsmoker.app.screens.editgamefiles.games.onestate

import com.google.gson.Gson
import com.google.gson.JsonObject

/**
 * The pure part of a OneState RP graphics write: given the parsed file, produce the edited
 * file. Kept apart from [OneStateConfigManager] so the mutation can be tested without a
 * device, a shell channel, or a backup store.
 *
 * Two properties matter and are easy to get wrong:
 *
 * 1. Every field not named here survives untouched — the file is server-delivered and carries
 *    `fingerprintHash`, `resolution`, `featureFlags`, `adaptive`, the other `qualityCurves`
 *    arrays and per-preset tuning this editor has no business rewriting. The transform mutates
 *    the object it is given rather than rebuilding it, so nothing can be dropped by omission.
 * 2. `qualityCurves.targetFrameRate` is read as a **two-slot table**, not a free list. Measured
 *    on the reference POCO with v1.5.0: the in-game Settings → Graphics "Frame rate limit" row
 *    draws one option per array slot (slot 0 = `targetFrameRate[0]`, slot 1 = `[1]`) and
 *    highlights the slot named by the current preset's `targetFps` index. Entries past index 1
 *    are ignored, and an out-of-range index highlights nothing.
 *
 * The user therefore picks the slot ([slotIndex]) the new rate is written into, and the write
 * touches that slot only:
 *
 * - `slotIndex = 1` (the default, and the stock `60` slot) → `[30, targetFps]` with every preset
 *   `targetFps = 1`, so the row reads `30 | 120` with `120` selected (verified in-game);
 * - `slotIndex = 0` (the stock `30` slot) → `[targetFps, 60]` with every preset `targetFps = 0`,
 *   so the row reads `120 | 60` with `120` selected;
 * - writing `[N, N]` + index 0 shows the value twice and drops the 30 option, so the other slot's
 *   existing number is always preserved.
 *
 * `adaptive.byRecommendedPreset.*.targetFps` holds absolute rates (30 / 60) for the adaptive
 * system, not indexes into this table, and adaptive graphics is off in every preset, so it is
 * left exactly as delivered.
 *
 * `common.graphicsApi` and the per-preset `graphicsApi` are deliberately **not** written. One
 * State RP v1.5.0's Unity player always starts on OpenGL ES — measured on the reference POCO
 * with `graphicsApi: 1` in the file: the GLES extension dump was unchanged and `dumpsys gpu`
 * reported `cpuVulkanInUse = 0` — so flipping it changed nothing on the device while reading
 * like a Vulkan switch.
 */
internal object OneStateConfigEditor {

    private val gson = Gson()

    /** Stock slot 0: written only when the file carries no usable slot 0 entry to preserve. */
    private const val SLOT_ZERO_FPS = 30

    /** Stock slot 1: written only when the file carries no usable slot 1 entry to preserve. */
    private const val STOCK_SLOT_ONE_FPS = 60

    /** How many slots the in-game "Frame rate limit" row draws: index 0 and index 1 only. */
    const val SLOT_COUNT = 2

    /** The slots this editor can write. */
    val SLOT_RANGE = 0 until SLOT_COUNT

    /** Slot 1 carries the stock 60, so it is where an elevated rate lands when none is chosen. */
    const val DEFAULT_SLOT = 1

    /**
     * The "Uncapped" option. Measured on the reference POCO with v1.5.0: `[30, 999]` survives a
     * launch byte-for-byte and the engine stops capping the main menu at 60 (62.5 FPS at 60 Hz).
     *
     * The value the game itself rejects is `-1`: `[30, -1]` also survives the launch, but the
     * engine clamps to the lowest slot — the main menu then measures exactly 30.3 FPS with and
     * without a 120 Hz display override. So the editor never writes a negative rate.
     */
    const val UNCAPPED_FPS = 999

    /** Lowest rate this editor writes. */
    const val MIN_FPS = 30

    /** Highest rate this editor writes (the Uncapped value). */
    const val MAX_FPS = UNCAPPED_FPS

    /** Values this editor accepts, in one place so UI validation and [apply] cannot disagree. */
    val FPS_RANGE = MIN_FPS..MAX_FPS

    /** The panel rate below which no display pacing is engaged (60 Hz panels keep their vote). */
    const val PACING_FLOOR_HZ = 60

    /**
     * The Hz hint to hand to the display-pacing helper for an engine cap of [targetFps] on a
     * panel that peaks at [panelPeakHz], or null when pacing must not be engaged at all.
     *
     * The engine cap and the display rate are different quantities: `Uncapped (999)` is a file
     * value that makes the game stop capping itself, not a refresh rate. Pacing is therefore
     * clamped to what the panel really presents (`min(targetFps, panelPeakHz)`), and only
     * engaged when both sides are above 60 Hz — measured on the reference POCO, the 120 Hz panel
     * with `[30, 120]` paces at 120 Hz (71.7 FPS main menu) while the same file at 60 Hz stays
     * at 62.4 FPS.
     */
    fun pacingHz(targetFps: Int, panelPeakHz: Int): Int? =
        if (targetFps > PACING_FLOOR_HZ && panelPeakHz > PACING_FLOOR_HZ) {
            minOf(targetFps, panelPeakHz)
        } else {
            null
        }

    /**
     * What the file actually holds, read back so the screen can render the real numbers instead
     * of restating what was requested.
     */
    data class Snapshot(
        val targetFrameRate: List<Int>,
        val selectedIndex: Int?,
        val selectedRate: Int?,
        val presetTargetFps: Map<String, Int>,
        val graphicsApi: Int,
    )

    /** Reads the values this editor writes out of [config]; never throws on a malformed file. */
    fun snapshot(config: JsonObject): Snapshot {
        val root = config.getAsJsonObject("config")
        val rates = if (root != null) readRates(root) else emptyList()
        val presets = LinkedHashMap<String, Int>()
        root?.getAsJsonObject("presets")?.let { obj ->
            for (entry in obj.entrySet()) {
                val value = (entry.value as? JsonObject)?.get("targetFps")?.let {
                    runCatching { it.asInt }.getOrNull()
                }
                if (value != null) presets[entry.key] = value
            }
        }
        // The screen's current preset index is the first preset's — every preset this editor
        // writes points at the same slot, so one reading covers them all. That index is also the
        // slot the game currently reads, which is what the slot cards highlight.
        val index = presets.values.firstOrNull()
        val rate = index?.let { rates.getOrNull(it) }
        val api = runCatching {
            root?.getAsJsonObject("common")?.get("graphicsApi")?.asInt ?: 0
        }.getOrDefault(0)
        return Snapshot(
            targetFrameRate = rates,
            selectedIndex = index,
            selectedRate = rate,
            presetTargetFps = presets,
            graphicsApi = api,
        )
    }

    /**
     * Applies [targetFps] to slot [slotIndex] of [config], in place.
     *
     * The table stays a two-element array: the other slot keeps whatever number the file already
     * held (or its stock value when the array was missing an entry), so editing slot 0 never
     * destroys slot 1 and the in-game row keeps both options. Every preset's `targetFps` index is
     * then pointed at [slotIndex], because that index is what the game highlights and reads.
     *
     * @throws IllegalArgumentException when the document has no `config.qualityCurves` object,
     *   when [targetFps] is outside [FPS_RANGE], or when [slotIndex] is not 0 or 1.
     */
    fun apply(config: JsonObject, targetFps: Int, slotIndex: Int = DEFAULT_SLOT): JsonObject {
        require(targetFps in FPS_RANGE) { "targetFps $targetFps is outside $FPS_RANGE" }
        require(slotIndex in SLOT_RANGE) { "slot $slotIndex is outside $SLOT_RANGE" }
        val root = config.getAsJsonObject("config")
            ?: throw IllegalArgumentException("Missing config")
        val qualityCurves = root.getAsJsonObject("qualityCurves")
            ?: throw IllegalArgumentException("Missing qualityCurves")

        // Two slots only: the edited slot takes the new rate, the other one keeps its own number
        // (stock 30 / 60 when the file carried no usable entry to preserve).
        val existing = readRates(root)
        val rates = intArrayOf(
            existing.getOrNull(0) ?: SLOT_ZERO_FPS,
            existing.getOrNull(1) ?: STOCK_SLOT_ONE_FPS,
        )
        rates[slotIndex] = targetFps
        qualityCurves.add("targetFrameRate", gson.toJsonTree(rates).asJsonArray)

        // Presets hold an index into targetFrameRate, not a rate. Every preset points at the slot
        // that carries the edited rate, so whichever preset the player stored selects it.
        val presets = root.getAsJsonObject("presets")
        if (presets != null) {
            for (entry in presets.entrySet()) {
                val preset = entry.value
                if (preset is JsonObject) {
                    preset.addProperty("targetFps", slotIndex)
                }
            }
        }

        return config
    }

    /** The `qualityCurves.targetFrameRate` numbers currently in [configRoot], in slot order. */
    private fun readRates(configRoot: JsonObject): List<Int> {
        val rates = mutableListOf<Int>()
        val array = configRoot
            .getAsJsonObject("qualityCurves")
            ?.getAsJsonArray("targetFrameRate")
            ?: return rates
        for (i in 0 until array.size()) {
            val value = runCatching { array[i].asInt }.getOrNull()
            if (value != null) rates += value
        }
        return rates
    }
}
