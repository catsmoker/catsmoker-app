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
 * 2. `targetFrameRate` becomes `[N, N]`, not `[N]`. The in-game chooser stores an index into
 *    that array in app-private storage; a single-element array would make the stored index 1
 *    read out of bounds on the next launch.
 */
internal object OneStateConfigEditor {

    private val gson = Gson()

    /**
     * Applies [targetFps] and [graphicsApi] to [config] in place.
     *
     * @throws IllegalArgumentException when the document has no `config.qualityCurves` object.
     */
    fun apply(config: JsonObject, targetFps: Int, graphicsApi: Int): JsonObject {
        val root = config.getAsJsonObject("config")
            ?: throw IllegalArgumentException("Missing config")
        val qualityCurves = root.getAsJsonObject("qualityCurves")
            ?: throw IllegalArgumentException("Missing qualityCurves")

        qualityCurves.add("targetFrameRate", gson.toJsonTree(intArrayOf(targetFps, targetFps)).asJsonArray)

        // Presets hold an index into targetFrameRate, not a rate. Both array elements are the
        // requested rate, so index 0 is safe regardless of which preset the player stored.
        val presets = root.getAsJsonObject("presets")
        if (presets != null) {
            for (entry in presets.entrySet()) {
                val preset = entry.value
                if (preset is JsonObject) {
                    preset.addProperty("targetFps", 0)
                }
            }
        }

        // Some builds omit `common`; create it rather than silently skipping the requested
        // graphicsApi while still reporting success.
        val common = root.getAsJsonObject("common") ?: JsonObject().also { root.add("common", it) }
        common.addProperty("graphicsApi", graphicsApi)

        // Some builds carry a per-preset graphicsApi that can override the common one.
        if (presets != null) {
            for (entry in presets.entrySet()) {
                val preset = entry.value
                if (preset is JsonObject && preset.has("graphicsApi")) {
                    preset.addProperty("graphicsApi", graphicsApi)
                }
            }
        }

        return config
    }
}
