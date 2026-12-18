package com.catsmoker.app.screens.gaming.crosshair

import java.util.Base64
import org.json.JSONObject

/**
 * The shape a crosshair is drawn as when it is not an image.
 *
 * Every design here is described by numbers the user can change and is rendered from primitives on a
 * canvas — no design is a hidden asset, and no design carries behaviour. [Dot] with a gap of zero and
 * no lines is the single-pixel aiming point; the rest are the arrangements shooter games actually ask
 * for. Keeping this a closed enum rather than a list of primitives is deliberate: a style is
 * persisted, exported and imported as text, so "what can be drawn" has to be a value that can be
 * validated on the way back in.
 */
enum class CrosshairDesign { Dot, Cross, Circle, CrossDot, CircleDot, Chevron, Square, X, TripleDot }

/**
 * Purely decorative motion.
 *
 * None of these read anything: [Pulse] and [Breathing] are a sine of the frame clock, [Rainbow] is a
 * hue rotation of that same clock, and [Glow] is a blurred copy of the mark itself. Nothing here can
 * respond to a game, and a style without an effect renders exactly one frame and then stops.
 */
enum class CrosshairEffect { None, Pulse, Breathing, Rainbow, Glow }

/**
 * What is drawn over the game, as data.
 *
 * ## Why one model instead of "an image" and "a design"
 *
 * The three things a user can aim with — a bundled design, a design built in the editor, an imported
 * PNG — differ only in [assetId]. Everything else (colour, size, opacity, rotation, outline, effect)
 * applies to all three, so one model gives every control the same meaning everywhere, one persistence
 * format, and one renderer. Splitting them would have produced three near-identical setting screens.
 *
 * ## Why every field is a bounded number
 *
 * This object is round-tripped through SharedPreferences, per-game profiles and shareable codes, all
 * of which can be edited by whoever holds the device. [decode] therefore never trusts its input: it
 * reads named fields, clamps each into the range its control can produce, and falls back to the
 * default for anything unreadable. A corrupt style is a wrong-looking crosshair, never an exception
 * in the overlay service.
 *
 * @param assetId bundled design id (`scope12.png`) or imported image file name; null for a vector
 *   design drawn from [design] and its measurements.
 */
data class CrosshairStyle(
    val design: CrosshairDesign = CrosshairDesign.CrossDot,
    val assetId: String? = null,
    val primaryColor: Int = COLOR_WHITE,
    val secondaryColor: Int = COLOR_BLACK,
    val centerDotColor: Int? = null,
    val twoToneDot: Boolean = false,
    val size: Int = 48,
    val opacity: Int = 100,
    val rotation: Int = 0,
    val thickness: Int = 4,
    val gap: Int = 8,
    val outline: Boolean = false,
    val outlineColor: Int = COLOR_BLACK,
    val outlineThickness: Int = 1,
    val effect: CrosshairEffect = CrosshairEffect.None,
    val effectSpeed: Int = 50
) {

    /** True when the mark comes from a file rather than from [design]. */
    val isImage: Boolean get() = assetId != null

    /**
     * This style with [id] no longer selected, when it was the selected source.
     *
     * Used when an imported image is deleted. Only the source changes: an unknown image id must never
     * silently take the user's size, rotation, opacity or motion with it.
     */
    fun withoutAsset(id: String): CrosshairStyle =
        if (assetId == id) copy(assetId = CrosshairAssets.DEFAULT_ASSET) else this

    /** Clamps every field into the range its control can produce. */
    fun sanitized(): CrosshairStyle = copy(
        assetId = assetId?.takeIf { CrosshairAssets.isResolvable(it) },
        opacity = opacity.coerceIn(MIN_OPACITY, MAX_OPACITY),
        size = size.coerceIn(MIN_SIZE, MAX_SIZE),
        rotation = ((rotation % 360) + 360) % 360,
        thickness = thickness.coerceIn(MIN_THICKNESS, MAX_THICKNESS),
        gap = gap.coerceIn(MIN_GAP, MAX_GAP),
        outlineThickness = outlineThickness.coerceIn(MIN_OUTLINE, MAX_OUTLINE),
        effectSpeed = effectSpeed.coerceIn(MIN_SPEED, MAX_SPEED)
    )

    fun encode(): String = JSONObject().apply {
        put("v", VERSION)
        put("design", design.name)
        put("asset", assetId ?: JSONObject.NULL)
        put("primary", primaryColor)
        put("secondary", secondaryColor)
        put("dotColor", centerDotColor ?: JSONObject.NULL)
        put("twoTone", twoToneDot)
        put("size", size)
        put("opacity", opacity)
        put("rotation", rotation)
        put("thickness", thickness)
        put("gap", gap)
        put("outline", outline)
        put("outlineColor", outlineColor)
        put("outlineThickness", outlineThickness)
        put("effect", effect.name)
        put("speed", effectSpeed)
    }.toString()

    /**
     * A compact, human-transferable form of the appearance: `CH1.` then URL-safe Base64 of the same
     * JSON [encode] writes.
     *
     * The version letter is part of the code rather than only of the payload so a code from a future
     * build is rejected as unrecognised instead of being half-read by this one.
     */
    fun shareCode(): String =
        SHARE_PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(encode().toByteArray(Charsets.UTF_8))

    companion object {
        const val VERSION = 1
        const val SHARE_PREFIX = "CH1."

        const val COLOR_WHITE = 0xFFFFFFFF.toInt()
        const val COLOR_BLACK = 0xFF000000.toInt()

        const val MIN_SIZE = 8
        const val MAX_SIZE = 200
        const val MIN_OPACITY = 10
        const val MAX_OPACITY = 100
        const val MIN_THICKNESS = 1
        const val MAX_THICKNESS = 20
        const val MIN_GAP = 0
        const val MAX_GAP = 60
        const val MIN_OUTLINE = 0
        const val MAX_OUTLINE = 8
        const val MIN_SPEED = 10
        const val MAX_SPEED = 200

        /** Longest accepted share code; the encoded payload is far smaller, so this is a guard only. */
        private const val MAX_SHARE_CODE = 4_096

        fun decode(raw: String?, fallback: CrosshairStyle = CrosshairStyle()): CrosshairStyle {
            if (raw.isNullOrBlank()) return fallback
            return runCatching {
                val json = JSONObject(raw)
                require(json.getInt("v") == VERSION)
                CrosshairStyle(
                    design = designOf(json.optString("design")),
                    assetId = if (json.isNull("asset")) null else json.getString("asset"),
                    primaryColor = json.optInt("primary", COLOR_WHITE),
                    secondaryColor = json.optInt("secondary", COLOR_BLACK),
                    centerDotColor = if (json.isNull("dotColor")) null else json.getInt("dotColor"),
                    twoToneDot = json.optBoolean("twoTone", false),
                    size = json.optInt("size", 48),
                    opacity = json.optInt("opacity", 100),
                    rotation = json.optInt("rotation", 0),
                    thickness = json.optInt("thickness", 4),
                    gap = json.optInt("gap", 8),
                    outline = json.optBoolean("outline", false),
                    outlineColor = json.optInt("outlineColor", COLOR_BLACK),
                    outlineThickness = json.optInt("outlineThickness", 1),
                    effect = effectOf(json.optString("effect")),
                    effectSpeed = json.optInt("speed", 50)
                ).sanitized()
            }.getOrDefault(fallback)
        }

        /**
         * Reads a share code.
         *
         * Returns null rather than throwing for every rejection — wrong prefix, oversized input, bad
         * Base64, not JSON, unknown version — because the only thing a caller can do with a bad code
         * is tell the user it was not a crosshair code. The payload is parsed with the same
         * field-by-field decoder as stored settings, so a code cannot introduce anything this app
         * does not already draw: there is no field for a command, a URL or a file path.
         */
        fun decodeShareCode(code: String?): CrosshairStyle? {
            val trimmed = code?.trim().orEmpty()
            if (trimmed.length !in SHARE_PREFIX.length + 1..MAX_SHARE_CODE) return null
            if (!trimmed.startsWith(SHARE_PREFIX)) return null
            val payload = runCatching {
                String(
                    Base64.getUrlDecoder().decode(trimmed.removePrefix(SHARE_PREFIX)),
                    Charsets.UTF_8
                )
            }.getOrNull() ?: return null
            val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            if (json.optInt("v", -1) != VERSION) return null
            // A code describing the default look is still a valid code, so nothing filters on
            // whether the decoded value differs from the default here.
            return CrosshairStyle.decode(payload, fallback = CrosshairStyle())
        }

        private fun designOf(name: String): CrosshairDesign =
            CrosshairDesign.entries.firstOrNull { it.name == name } ?: CrosshairDesign.CrossDot

        private fun effectOf(name: String): CrosshairEffect =
            CrosshairEffect.entries.firstOrNull { it.name == name } ?: CrosshairEffect.None
    }
}

/** A saved vector design the user can recall from the editor. */
data class CrosshairDesignPreset(
    val id: String,
    val name: String,
    val style: CrosshairStyle
)

/**
 * The two-switch preset pair: a primary and a secondary look the user swaps between with one tap.
 *
 * Kept separate from [CrosshairStyle] because the pair is the thing that persists across a switch —
 * a single "active style" slot would erase the other one the moment the user tapped swap, which is
 * exactly what makes the feature useful.
 */
data class CrosshairPresets(
    val primary: CrosshairStyle = CrosshairStyle(),
    val secondary: CrosshairStyle = CrosshairStyle(),
    val secondaryActive: Boolean = false
) {
    val active: CrosshairStyle get() = if (secondaryActive) secondary else primary

    fun withActive(style: CrosshairStyle): CrosshairPresets =
        if (secondaryActive) copy(secondary = style) else copy(primary = style)

    fun swapped(): CrosshairPresets = copy(secondaryActive = !secondaryActive)

    /**
     * Both presets pointing away from a deleted image, everything else untouched.
     *
     * Deleting an imported file must not leave a preset naming it: the overlay would draw nothing and
     * the library would show an empty selection with no way to tell why. The repair replaces exactly
     * that reference with the bundled default and leaves the other preset, and every appearance
     * setting of both, as it was.
     */
    fun withoutAsset(id: String): CrosshairPresets = copy(
        primary = primary.withoutAsset(id),
        secondary = secondary.withoutAsset(id)
    )

    fun encode(): String = JSONObject().apply {
        put("v", 1)
        put("primary", primary.encode())
        put("secondary", secondary.encode())
        put("secondaryActive", secondaryActive)
    }.toString()

    companion object {
        fun decode(raw: String?): CrosshairPresets {
            val fallback = CrosshairPresets()
            if (raw.isNullOrBlank()) return fallback
            return runCatching {
                val json = JSONObject(raw)
                require(json.getInt("v") == 1)
                CrosshairPresets(
                    primary = CrosshairStyle.decode(json.optString("primary")),
                    secondary = CrosshairStyle.decode(json.optString("secondary")),
                    secondaryActive = json.optBoolean("secondaryActive", false)
                )
            }.getOrDefault(fallback)
        }
    }
}
