package com.catsmoker.app.screens.gaming.crosshair

/**
 * Where the floating toolbox is allowed to sit, split out of the service so the arithmetic is
 * unit-tested rather than verified by dragging a window around a phone.
 *
 * The toolbox is a `TOP or START` overlay window, so its params are pixels from the display's
 * top-left corner. Three things narrow the legal range, and each of them is a way the toolbox can
 * otherwise become unreachable:
 *
 *  - **system bars and cutouts.** A window over the status bar can be dragged under a notch, and one
 *    over the navigation bar has its lower half under a gesture area the user cannot press through.
 *    The insets are subtracted rather than assumed, so a device with no notch loses nothing.
 *  - **the view's own size.** The right/bottom limit is `display - view - margin`; a window larger
 *    than the panel gets zero travel instead of a negative range.
 *  - **a saved position from another configuration.** A position saved in landscape can be past the
 *    right edge in portrait, which is exactly the state this clamps back.
 *
 * A margin is kept on every side so the toolbox never ends up flush against the physical edge,
 * where a rounded corner or a cutout could clip it down to nothing pressable.
 */
internal object ToolboxPlacement {

    /**
     * The panel, minus whatever the system has reserved on each edge.
     *
     * @param widthPixels the display's own width, including the areas the insets describe.
     * @param insetLeft/insetTop/insetRight/insetBottom reserved strips in pixels; 0 when the platform
     *   could not be asked (pre-API-30, or a context the window metrics call refuses).
     */
    data class SafeArea(
        val widthPixels: Int,
        val heightPixels: Int,
        val insetLeft: Int = 0,
        val insetTop: Int = 0,
        val insetRight: Int = 0,
        val insetBottom: Int = 0
    ) {
        val isUsable: Boolean get() = widthPixels > 0 && heightPixels > 0
    }

    /** The travel range of the window's top-left corner, with the margin already applied. */
    data class Bounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int) {

        /** Folds a position into the range, answering it untouched when it already fits. */
        fun clamp(x: Int, y: Int): Pair<Int, Int> = x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
    }

    /**
     * The legal range for a [viewWidth]x[viewHeight] toolbox on [area].
     *
     * The minimum is the inset plus the margin, so the toolbox starts inside the usable area rather
     * than at the raw display corner. The maximum never falls below the minimum: a window that fills
     * the panel pins to the start edge instead of producing an inverted range whose `coerceIn` would
     * throw.
     */
    fun bounds(area: SafeArea, viewWidth: Int, viewHeight: Int, marginPx: Int): Bounds {
        val minX = area.insetLeft + marginPx
        val minY = area.insetTop + marginPx
        return Bounds(
            minX = minX,
            maxX = (area.widthPixels - area.insetRight - viewWidth - marginPx).coerceAtLeast(minX),
            minY = minY,
            maxY = (area.heightPixels - area.insetBottom - viewHeight - marginPx).coerceAtLeast(minY)
        )
    }
}
