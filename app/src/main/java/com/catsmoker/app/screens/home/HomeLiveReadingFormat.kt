package com.catsmoker.app.screens.home

import java.util.Locale

/**
 * Formats the live surface's reading with units that mean exactly what they say.
 *
 * The surface owns no FPS number: the card's top slot already prints the measured rate exactly
 * once, labelled `FPS`. What is unique to this strip is the *interval* behind that rate (`ms`)
 * and the panel's hardware refresh rate (`Hz`, from `MetricsState`). Printing `FPS` again here
 * was a duplicate reading, and printing the measured rate as `Hz` (as the original lane did)
 * claimed a panel capability the measurement never observed.
 *
 * The panel reading is optional and printed only when the engine has one — a missing rate is
 * omitted, never invented.
 */
internal object HomeLiveReadingFormat {

    /** `"8.4 ms"`, plus `" · 120 Hz"` when the panel rate is known. Never contains `FPS`. */
    fun frameMetrics(frameTimeMs: Double?, displayRefreshHz: Float?): String {
        val interval = "${frameTime(frameTimeMs)} ms"
        val refresh = refresh(displayRefreshHz) ?: return interval
        return "$interval · $refresh"
    }

    fun frameTime(frameTimeMs: Double?): String =
        if (frameTimeMs == null) "—" else String.format(Locale.US, "%.1f", frameTimeMs)

    /**
     * `"120 Hz"` for a real panel rate, `null` otherwise. `displayRefreshHz` arrives from
     * `Display.getRefreshRate()`, so `120.00001` must print as `120` and zero/negative means the
     * engine has no reading — not a panel refreshing at nothing.
     */
    fun refresh(displayRefreshHz: Float?): String? =
        if (displayRefreshHz == null || displayRefreshHz <= 0f) {
            null
        } else {
            "${String.format(Locale.US, "%.0f", displayRefreshHz)} Hz"
        }
}
