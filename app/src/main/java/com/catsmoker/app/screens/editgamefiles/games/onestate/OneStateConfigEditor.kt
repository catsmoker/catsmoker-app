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
 * So the write keeps the stock `30` in slot 0 and puts the target in slot 1:
 *
 * - `targetFps <= 30` → `[30, 60]` with every preset `targetFps = 0` (byte-identical to stock,
 *   and the row reads `30 | 60` with `30` selected);
 * - `targetFps > 30` → `[30, targetFps]` with every preset `targetFps = 1`, which makes the row
 *   read `30 | 120` with `120` selected (verified in-game). Writing `[N, N]` + index 0 instead
 *   shows the value twice and drops the 30 option.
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

    /** Stock slot 0: the game's own lower option, kept so the selector still has two entries. */
    private const val SLOT_ZERO_FPS = 30

    /** Stock slot 1, written when the requested target is 30 or below. */
    private const val STOCK_SLOT_ONE_FPS = 60

    /**
     * Applies [targetFps] to [config] in place.
     *
     * @throws IllegalArgumentException when the document has no `config.qualityCurves` object.
     */
    fun apply(config: JsonObject, targetFps: Int): JsonObject {
        val root = config.getAsJsonObject("config")
            ?: throw IllegalArgumentException("Missing config")
        val qualityCurves = root.getAsJsonObject("qualityCurves")
            ?: throw IllegalArgumentException("Missing qualityCurves")

        // Two slots only. Slot 0 stays at the stock 30 so the in-game row keeps its lower option;
        // a target of 30 or below simply restores the stock pair and selects slot 0.
        val elevated = targetFps > SLOT_ZERO_FPS
        val rates = intArrayOf(
            SLOT_ZERO_FPS,
            if (elevated) targetFps else STOCK_SLOT_ONE_FPS,
        )
        qualityCurves.add("targetFrameRate", gson.toJsonTree(rates).asJsonArray)

        // Presets hold an index into targetFrameRate, not a rate. Every preset points at the slot
        // that carries the requested rate, so whichever preset the player stored selects it.
        val selectedIndex = if (elevated) 1 else 0
        val presets = root.getAsJsonObject("presets")
        if (presets != null) {
            for (entry in presets.entrySet()) {
                val preset = entry.value
                if (preset is JsonObject) {
                    preset.addProperty("targetFps", selectedIndex)
                }
            }
        }

        return config
    }
}
