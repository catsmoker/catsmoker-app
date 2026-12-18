package com.catsmoker.app.screens.gaming.graphics

/**
 * Which size the resolution card is asking for.
 *
 * Two modes, not six percentage presets. The presets were the same choice spelled out as buttons:
 * every one of them was a scaling of the panel's own size, so the picker offered five ways to say
 * "smaller" and made the user hunt for the right one. A slider says the same thing continuously,
 * and [Native] is its own explicit mode because "back to the panel's own size" is a different
 * intention from "scale to 100 %" — it is the one that also restores the device.
 */
enum class ResolutionMode {
    /** The panel's own size and density. Applying it from here restores the device. */
    Native,

    /** A percentage of the panel's size, chosen on the slider. */
    Custom
}
