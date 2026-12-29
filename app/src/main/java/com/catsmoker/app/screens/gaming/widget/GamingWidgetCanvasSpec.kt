package com.catsmoker.app.screens.gaming.widget

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The pure half of the Boost widget's Canvas renderer: how big a bitmap to draw, and whether that
 * size has room for a label.
 *
 * Everything here is arithmetic on numbers with no `Context`, `Bitmap` or `DisplayMetrics` in
 * sight, so the two decisions that used to be untestable — "does a 1x1 cell get text?" and "would a
 * 4x4 resize blow the Binder limit?" — are pinned by plain unit tests.
 */
object GamingWidgetCanvasSpec {

    /**
     * Hard ceiling on one rendered frame.
     *
     * A RemoteViews bitmap travels to the launcher through a Binder transaction, and Binder refuses
     * anything over 1 MB *for the whole transaction* — the bitmap plus the view tree around it.
     * That 1 MB is also shared by every transaction in flight, so a home screen redrawing several
     * placements at once splits it. 400 KB keeps a wide margin on both counts and is still far more
     * pixels than any home screen cell needs. Going over it does not fail softly:
     * `TransactionTooLargeException` in the host, or the launcher silently showing nothing.
     */
    const val MAX_BITMAP_BYTES: Int = 400 * 1024

    /** Bytes per pixel for `Bitmap.Config.ARGB_8888`. */
    const val BYTES_PER_PIXEL: Int = 4

    /**
     * No edge is worth more pixels than this. A 4x4 widget on a 3x density screen asks for ~1200 px
     * of art for a shape that is four rounded corners and a bolt; capping keeps the address space
     * small and the blur passes fast.
     */
    const val MAX_EDGE_PX: Int = 640

    /**
     * Below these bounds the widget is "compact": a 1x1 cell (or a 1x2 sliver) draws the emblem and
     * the bloom only. A word squeezed into 60 dp was the old design's worst look — two-letter
     * fragments and a clipped emblem — so compact simply has no word.
     */
    const val ROOMY_MIN_LONG_SIDE_DP: Int = 108
    const val ROOMY_MIN_SHORT_SIDE_DP: Int = 56

    /** Size to fall back to when the launcher reports nothing (options absent or all zero). */
    const val FALLBACK_DP: Int = 70

    /** A concrete pixel size for one rendered frame. */
    data class PixelSize(val width: Int, val height: Int) {
        /** Bytes this frame would take as `ARGB_8888`. */
        val byteCount: Int get() = width * height * BYTES_PER_PIXEL
    }

    /**
     * Whether the widget has room for a label under its emblem.
     *
     * Long side first because the horizontal case (2x1, 3x1) is the common "wide" widget, while the
     * short side guards the degenerate case: a full-width but two-row-tall sliver has plenty of
     * width and nowhere to put the word.
     */
    fun hasRoomForLabel(widthDp: Int, heightDp: Int): Boolean {
        val long = max(widthDp, heightDp)
        val short = min(widthDp, heightDp)
        if (short <= 0 || long <= 0) return false
        return long >= ROOMY_MIN_LONG_SIDE_DP && short >= ROOMY_MIN_SHORT_SIDE_DP
    }

    /**
     * The pixel size to render at, capped two ways.
     *
     * Scaling is proportional (the aspect ratio is what makes a 4x1 look like a pill rather than a
     * stretched circle), and the cap is applied to whichever bound bites first: the byte ceiling or
     * the edge ceiling. `floor` rather than `round` on the way down so a capped frame can never land
     * a byte over the ceiling that justified capping it.
     */
    fun pixelSize(
        widthDp: Int,
        heightDp: Int,
        density: Float,
        maxBytes: Int = MAX_BITMAP_BYTES,
        maxEdgePx: Int = MAX_EDGE_PX
    ): PixelSize {
        val safeDensity = if (density > 0f) density else 1f
        val rawWidth = (max(widthDp, 0) * safeDensity).toInt().coerceIn(1, 4096)
        val rawHeight = (max(heightDp, 0) * safeDensity).toInt().coerceIn(1, 4096)

        var scale = 1.0
        val edge = max(rawWidth, rawHeight)
        if (edge > maxEdgePx) scale = min(scale, maxEdgePx.toDouble() / edge)
        val bytes = rawWidth.toDouble() * rawHeight.toDouble() * BYTES_PER_PIXEL
        if (bytes > maxBytes) scale = min(scale, sqrt(maxBytes / bytes))

        if (scale >= 1.0) return PixelSize(rawWidth, rawHeight)
        val width = max(1, (rawWidth * scale).toInt())
        val height = max(1, (rawHeight * scale).toInt())
        return PixelSize(width, height)
    }

    /**
     * The size a widget id actually occupies, from the launcher's options.
     *
     * `OPTION_APPWIDGET_MIN_WIDTH` / `MIN_HEIGHT` are the bounds in the current orientation (the
     * `MAX_` pair is the landscape measurement of the same cell span, so using it would draw a
     * portrait widget at its landscape size). A launcher that reports nothing at all — some do
     * before the first layout pass — gets a sensible one-cell square instead of a zero-sized
     * bitmap.
     */
    fun boundsDp(minWidthDp: Int, minHeightDp: Int): Pair<Int, Int> {
        val width = if (minWidthDp > 0) minWidthDp else FALLBACK_DP
        val height = if (minHeightDp > 0) minHeightDp else FALLBACK_DP
        return width to height
    }

    /**
     * The size the widget is drawn at, preferring the host's own list of valid sizes.
     *
     * `OPTION_APPWIDGET_MIN_WIDTH` and `MIN_HEIGHT` are documented as the bounds *in the current
     * orientation*, but MIUI reports the portrait width and the landscape height side by side — so
     * a 237x337 dp placement was reported as `237x162`, and art drawn for that aspect was stretched
     * to twice its height once the host painted it.
     *
     * `OPTION_APPWIDGET_SIZES` (API 31+) carries the same information as (width, height) pairs, one
     * per cell span, so the correct pair can be picked out of it: in portrait the honest anchor is
     * the reported width, in landscape the reported height. When the list is absent — an older
     * host — the reported pair is the only thing there is and is used as-is, which is exactly what
     * a launcher that follows the documented contract intends.
     */
    fun currentBounds(
        minWidthDp: Int,
        minHeightDp: Int,
        sizes: List<Pair<Int, Int>>,
        portrait: Boolean
    ): Pair<Int, Int> {
        val valid = sizes.filter { it.first > 0 && it.second > 0 }
        if (valid.isEmpty()) return boundsDp(minWidthDp, minHeightDp)
        val anchor = if (portrait) minWidthDp else minHeightDp
        if (anchor <= 0) {
            return valid.maxByOrNull { it.first.toLong() * it.second.toLong() } ?: boundsDp(minWidthDp, minHeightDp)
        }
        val nearest = valid.minOf { distance(it, anchor, portrait) }
        // Ties are the same placement measured under two rotations; the larger one is the one to
        // paint, because a capped bitmap is only ever too small, never too big.
        return valid.filter { distance(it, anchor, portrait) == nearest }
            .maxByOrNull { it.first.toLong() * it.second.toLong() }
            ?: boundsDp(minWidthDp, minHeightDp)
    }

    private fun distance(size: Pair<Int, Int>, anchor: Int, portrait: Boolean): Int =
        kotlin.math.abs((if (portrait) size.first else size.second) - anchor)
}
