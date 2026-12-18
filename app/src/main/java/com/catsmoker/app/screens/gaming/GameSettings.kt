package com.catsmoker.app.screens.gaming

import com.catsmoker.app.screens.gaming.graphics.GameInterventions
import com.catsmoker.app.screens.gaming.graphics.ResolutionMode
import com.catsmoker.app.screens.gaming.mode.PointerSpeed
import org.json.JSONObject

/** Desired inputs, not a claim about the device. Resolution still needs its existing Apply step. */
data class GameSettings(
    val downscale: Float? = null,
    val pointerSpeed: Int? = null,
    /**
     * Which size the Resolution card asks for. Native is the panel's own size, Custom a percentage
     * of it, so "restore the device" and "scale to 100 %" stay different intentions.
     */
    val resolutionMode: ResolutionMode = ResolutionMode.Native,
    /** Scale on the Custom slider, in whole percent. Ignored in [ResolutionMode.Native]. */
    val resolutionPercent: Int = 100,
    /**
     * Legacy single-string form of the same choice, still written so a profile stays readable by a
     * build that only knows the old shape.
     */
    val resolutionId: String? = null,
    val width: String = "",
    val height: String = "",
    val dpi: String = "",
    val cachePreload: Boolean = false,
    val cacheBudgetMiB: Int = 32,
    val cacheDocuments: List<String> = emptyList(),
    /** Per-game media volume, 0-100. Null leaves the game at whatever the user set. */
    val appVolumePercent: Int? = null
) {
    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("downscale", downscale ?: JSONObject.NULL)
        put("pointerSpeed", pointerSpeed ?: JSONObject.NULL)
        put("resolutionMode", resolutionMode.name)
        put("resolutionPercent", resolutionPercent)
        put("resolutionId", resolutionId ?: JSONObject.NULL)
        put("width", width)
        put("height", height)
        put("dpi", dpi)
        put("cachePreload", cachePreload)
        put("cacheBudgetMiB", cacheBudgetMiB)
        put("cacheDocuments", org.json.JSONArray(cacheDocuments))
        put("appVolumePercent", appVolumePercent ?: JSONObject.NULL)
    }.toString()

    companion object {
        fun decode(raw: String?, fallback: GameSettings = GameSettings()): GameSettings {
            if (raw == null) return fallback
            return runCatching {
                val json = JSONObject(raw)
                require(json.getInt("version") == 1)
                GameSettings(
                    downscale = GameInterventions.sanitizeDownscale(
                        if (json.isNull("downscale")) null else json.getDouble("downscale").toFloat()
                    ),
                    pointerSpeed = PointerSpeed.sanitize(
                        if (json.isNull("pointerSpeed")) null else json.getInt("pointerSpeed")
                    ),
                    resolutionMode = decodeResolutionMode(json),
                    resolutionPercent = decodeResolutionPercent(json),
                    resolutionId = if (json.isNull("resolutionId")) null else json.getString("resolutionId"),
                    width = json.optString("width", "").take(16),
                    height = json.optString("height", "").take(16),
                    dpi = json.optString("dpi", "").take(16),
                    cachePreload = json.optBoolean("cachePreload", false),
                    cacheBudgetMiB = json.optInt("cacheBudgetMiB", 32).coerceIn(8, 64),
                    cacheDocuments = json.optJSONArray("cacheDocuments")?.let { array ->
                        (0 until minOf(array.length(), 8)).mapNotNull { index ->
                            array.optString(index).takeIf { it.startsWith("content://") && it.length <= 2048 }
                        }
                    }.orEmpty(),
                    appVolumePercent = if (json.isNull("appVolumePercent")) null
                    // Out of range means the stored value cannot be trusted at all. Clamping it
                    // would turn corruption into a real, audible setting (a 101 becomes 100 %).
                    else json.getInt("appVolumePercent").takeIf { it in 0..100 },
                )
            }.getOrDefault(fallback)
        }

        fun validPackage(pkg: String): Boolean =
            pkg.length <= 255 && Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").matches(pkg)

        /**
         * Mode, from the explicit field or - for a profile written before that field existed -
         * from the legacy `scale_<percent>` string.
         *
         * Anything unrecognised reads as [ResolutionMode.Native]: that is the state which asks for
         * nothing to be done to the panel, so a profile this build cannot understand can never make
         * it believe it should be scaling the display.
         */
        private fun decodeResolutionMode(json: JSONObject): ResolutionMode {
            val named = json.optString("resolutionMode", "")
            if (named.isNotEmpty()) {
                return runCatching { ResolutionMode.valueOf(named) }.getOrDefault(ResolutionMode.Native)
            }
            val legacy = legacyPercent(json) ?: return ResolutionMode.Native
            return if (legacy >= 100) ResolutionMode.Native else ResolutionMode.Custom
        }

        private fun decodeResolutionPercent(json: JSONObject): Int =
            json.optInt("resolutionPercent", legacyPercent(json) ?: 100).coerceIn(1, 100)

        /** The percentage out of the legacy `scale_<percent>` id, or null when there is not one. */
        private fun legacyPercent(json: JSONObject): Int? {
            if (json.isNull("resolutionId")) return null
            return json.optString("resolutionId").removePrefix("scale_").toIntOrNull()
        }
    }
}
