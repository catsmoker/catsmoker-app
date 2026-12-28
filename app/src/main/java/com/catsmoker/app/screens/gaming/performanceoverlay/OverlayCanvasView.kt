package com.catsmoker.app.screens.gaming.performanceoverlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View

/**
 * The whole readout as one canvas.
 *
 * ## Why one view and one draw call
 *
 * The previous readout was one `TextView` per metric: eleven views, eleven measure passes and eleven
 * `setText` calls on every state emission, and no way to align a column because each line was its own
 * layout. A single canvas draws the same information in one pass, aligns numbers by construction, and
 * makes a technical table possible at all.
 *
 * ## What it does not do
 *
 * It never samples anything. Rows arrive already formatted by [OverlayRows] and the graph series are
 * ring buffers owned by the service, so the drawing rate is independent of the telemetry rate and a
 * hidden overlay costs nothing beyond the state emission it was already receiving.
 *
 * ## Typography
 *
 * Monospace by policy: every digit is the same width, so a rate going from 9 to 100 does not shove the
 * column next to it sideways. That is the requirement — numbers must not move the layout — and it is
 * the same reason the reference layout is monospaced.
 */
class OverlayCanvasView(context: Context) : View(context) {

    /** What the overlay currently looks like. Assigning re-measures the window. */
    var appearance: OverlayAppearance = OverlayAppearance()
        set(value) {
            if (field == value) return
            field = value
            applyTypography()
            layoutDirty = true
            requestLayout()
            invalidate()
        }

    /** The rows to draw, already resolved and localised. */
    var rows: List<OverlayRow> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            layoutDirty = true
            requestLayout()
            invalidate()
        }

    /**
     * The widest the window may be, from the display size.
     *
     * A `WRAP_CONTENT` overlay has no other limit: one long reason ("unsupported on this device")
     * pushed the readout past the right edge of the screen and clipped the units off the end of
     * every row. Past this width the note is ellipsised — the value columns, which are the
     * measurement, are never cut.
     */
    var maxWidthPx: Int = Int.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            layoutDirty = true
            requestLayout()
            invalidate()
        }

    /**
     * The user's own metric selection.
     *
     * A graph is a view of a metric, so leaving FPS switched off while its graph keeps drawing is the
     * same bug as leaving the row on screen. The two gates below are the only places that consult it.
     */
    var enabledMetrics: Set<OverlayMetric> = OverlayMetric.entries.toSet()
        set(value) {
            if (field == value) return
            field = value
            layoutDirty = true
            requestLayout()
            invalidate()
        }

    private val fpsGraphVisible: Boolean
        get() = appearance.supportsGraphs && appearance.fpsGraph && OverlayMetric.Fps in enabledMetrics

    private val frameTimeGraphVisible: Boolean
        get() = appearance.supportsGraphs && appearance.frameTimeGraph && OverlayMetric.FrameTime in enabledMetrics

    /** FPS history, oldest first. Only read by the Advanced style. */
    var fpsSeries: FloatArray = FloatArray(0)
        set(value) {
            field = value
            if (appearance.supportsGraphs) invalidate()
        }

    /** Frame-time history in milliseconds, oldest first. */
    var frameTimeSeries: FloatArray = FloatArray(0)
        set(value) {
            field = value
            if (appearance.supportsGraphs) invalidate()
        }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val graphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val graphBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val graphRect = RectF()
    private val graphPath = Path()

    private var padPx = 0f
    private var rowHeightPx = 0f
    private var columnGapPx = 0f
    private var labelWidthPx = 0f
    private var columnWidths = floatArrayOf()

    /** Room left for a row's note, in px; unbounded until a width ceiling forces a trim. */
    private var noteBudgetPx = Float.MAX_VALUE

    /**
     * Where each cell is drawn: `[valueX, unitX]` per cell, in row order.
     *
     * The positions are computed once, in [measureOsd], and drawn verbatim. Recomputing them in
     * `drawOsd` from the column widths was a second implementation of the same arithmetic, and the
     * two disagreed the moment a row's cells differed from the ones the widths were measured from —
     * the second value of a two-value row ("800 MHz", "1.8/1.8 GHz") then ran past the window edge
     * and lost its unit. One computation, one place.
     */
    private var cellPositions: List<FloatArray> = emptyList()

    /**
     * Called when the content needs a different window size than the view currently has.
     *
     * A `WRAP_CONTENT` overlay window is not re-measured when its child asks for a new size, so the
     * service has to ask the window manager to lay it out again — the view cannot do that itself. This
     * is what makes the background follow its content instead of keeping the width of the first
     * measurement.
     */
    var onLayoutInvalidated: (() -> Unit)? = null

    /** How far a reason may extend a stacked row, in px. */
    private var stackedNoteBudgetPx = Float.MAX_VALUE

    /** True while [rows] or [appearance] have changed since the last measurement. */
    private var layoutDirty = true

    /** The size the content needs, as of the last [ensureLayout]. */
    private var contentWidthPx = 0
    private var contentHeightPx = 0

    /** The size this view has already asked the window manager for, so one growth asks once. */
    private var requestedSize = -1L

    /**
     * The palette as drawn: the stored colours, minus any that the panel makes invisible.
     *
     * Rows already carry their own corrected colours; this covers what the view draws itself — labels,
     * the dimmed reason beside them and the graph line.
     */
    private val drawingPalette: OverlayPalette
        get() = appearance.palette.readableOn(appearance.backgroundColor, appearance.backgroundOpacity)

    init {
        applyTypography()
    }

    private fun applyTypography() {
        val sp = appearance.fontSizeSp
        textPaint.textSize = dp(sp)
        // Units at three-quarters size: smaller enough to recede, large enough to read on a phone.
        unitPaint.textSize = dp(sp * 0.78f)
        padPx = dp(if (appearance.style.isOsd) 4f else 6f)
        rowHeightPx = textPaint.textSize * LINE_HEIGHT + dp(appearance.rowSpacingDp)
        columnGapPx = dp(8f)
        if (appearance.textShadow) {
            val radius = dp(1.5f)
            textPaint.setShadowLayer(radius, 0f, 0f, 0xC0000000.toInt())
            unitPaint.setShadowLayer(radius, 0f, 0f, 0xC0000000.toInt())
        } else {
            textPaint.clearShadowLayer()
            unitPaint.clearShadowLayer()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        ensureLayout()
        setMeasuredDimension(contentWidthPx, contentHeightPx)
    }

    /**
     * Recomputes the content layout if anything it depends on has changed.
     *
     * Both `onMeasure` and `onDraw` call this, so the geometry the text is drawn with is always the
     * geometry the window was sized from. They used to compute it separately, and a row that gained
     * its value between two measurements was drawn with the previous layout — the FPS, 1 % low and
     * frame-time rows showed a label and no number.
     */
    private fun ensureLayout() {
        if (!layoutDirty) return
        val content = if (appearance.style.isOsd) measureOsd() else measureStacked()
        contentWidthPx = (content.first + padPx * 2).toInt()
        contentHeightPx = (content.second + padPx * 2).toInt()
        layoutDirty = false
    }

    private fun measureStacked(): Pair<Float, Float> {
        // The measurements set the width; a reason beside a missing one may extend it by at most a
        // third. Letting the longest sentence decide made a panel wider than every number in it — the
        // "Thermal unsupported on this device" row was setting the width of nine rows of figures.
        var valueWidth = 0f
        var labelWidth = 0f
        rows.forEach { row ->
            if (row.cells.isNotEmpty()) {
                valueWidth = maxOf(valueWidth, textPaint.measureText(row.flat()))
            } else {
                labelWidth = maxOf(labelWidth, textPaint.measureText(row.label))
            }
        }
        // A reason may use the width the figures already need, and no more: the panel then ends at
        // the widest measurement, with nothing empty to its right.
        stackedNoteBudgetPx = maxOf(valueWidth, labelWidth)
        val withNote = rows.filter { it.cells.isEmpty() && it.note != null }
            .maxOfOrNull { textPaint.measureText(it.label) + stackedNoteBudgetPx } ?: 0f
        val width = maxOf(valueWidth, labelWidth + if (withNote > 0f) stackedNoteBudgetPx else 0f, withNote)
        return width + dp(2f) to rows.size * rowHeightPx
    }

    /** OSD layout: a fixed label column, then one column per cell, measured once per row change. */
    private fun measureOsd(): Pair<Float, Float> {
        val labelOnly = rows.maxOfOrNull { textPaint.measureText(it.label) } ?: 0f
        val withNotes = rows.maxOfOrNull { row ->
            // A note is drawn in the label band, so it has to fit there too.
            textPaint.measureText(row.label) + (row.note?.let { unitPaint.measureText(" $it") } ?: 0f)
        } ?: 0f
        labelWidthPx = withNotes
        val cellCount = rows.maxOfOrNull { it.cells.size } ?: 0
        columnWidths = FloatArray(cellCount)
        rows.forEach { row ->
            row.cells.forEachIndexed { index, cell ->
                val width = cellWidth(cell)
                if (width > columnWidths[index]) columnWidths[index] = width
            }
        }
        val cellsWidth = columnWidths.sum() + columnGapPx * maxOf(0, cellCount - 1)
        val gap = if (cellCount > 0) columnGapPx else 0f
        val textWidth = labelWidthPx + gap + cellsWidth
        val noteCeiling = maxWidthPx.let { if (it == Int.MAX_VALUE) Float.MAX_VALUE else it * MAX_NOTE_FRACTION }
        if ((textWidth > maxWidthPx || labelWidthPx - labelOnly > noteCeiling) && labelWidthPx > labelOnly) {
            // The notes are the only part that can be shortened without losing a measurement.
            labelWidthPx = labelOnly
            // A reason may take at most a third of the window: it is an explanation beside the
            // measurements, not the content of the overlay.
            noteBudgetPx = minOf(
                (maxWidthPx - labelWidthPx - gap - cellsWidth),
                maxWidthPx * MAX_NOTE_FRACTION
            ).coerceAtLeast(0f)
        } else {
            noteBudgetPx = Float.MAX_VALUE
        }
        // The cell positions, computed once from the column widths and the row's own cells. The
        // width is then whatever the widest of these actually needs, so a drawn value can never be
        // wider than the window that holds it.
        var drawnWidth = 0f
        cellPositions = rows.map { row ->
            val positions = FloatArray(row.cells.size * 2)
            var x = padPx + labelWidthPx + gap
            row.cells.forEachIndexed { index, cell ->
                val width = columnWidths.getOrElse(index) { cellWidth(cell) }
                val unitWidth = cell.unit?.let { unitPaint.measureText(it) } ?: 0f
                val gapPx = if (cell.unit == null) 0f else dp(2f)
                positions[index * 2] = x + width - unitWidth - gapPx - textPaint.measureText(cell.value)
                positions[index * 2 + 1] = x + width - unitWidth
                x += width + columnGapPx
                // The cell's own right edge: the window has to be at least this wide.
                if (x - columnGapPx > drawnWidth) drawnWidth = x - columnGapPx
            }
            positions
        }
        // The graph sets a floor on the width: a graph narrower than its own setting would silently
        // ignore the user's choice. The 8 dp margin keeps the last column inside the panel: values
        // flush to the boundary read as clipped even when every glyph is drawn.
        val graphWidth = if (fpsGraphVisible || frameTimeGraphVisible) {
            dp(appearance.graphWidthDp)
        } else {
            0f
        }
        return maxOf(textWidth, drawnWidth + dp(8f), graphWidth) to
            (rows.size * rowHeightPx + graphBlockHeight())
    }

    override fun onDraw(canvas: Canvas) {
        ensureLayout()
        // The content outgrew (or shrank below) the window: ask for one real relayout rather than
        // drawing outside it. Once per distinct size — a value going 99 -> 100 must not resize
        // anything, and the columns are wide enough that it does not change the size at all.
        val size = (contentWidthPx.toLong() shl 32) or (contentHeightPx.toLong() and 0xFFFFFFFFL)
        if ((contentWidthPx != width || contentHeightPx != height) && size != requestedSize) {
            requestedSize = size
            onLayoutInvalidated?.invoke()
        }
        drawBackground(canvas)
        if (appearance.style.isOsd) drawOsd(canvas) else drawStacked(canvas)
        if (appearance.supportsGraphs) drawGraphs(canvas)
    }

    private fun drawBackground(canvas: Canvas) {
        val opacity = appearance.backgroundOpacity
        if (opacity <= 0) return
        backgroundPaint.color = appearance.backgroundColor
        backgroundPaint.alpha = opacity * 255 / 100
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)
    }

    private fun drawStacked(canvas: Canvas) {
        val baseline = padPx - textPaint.fontMetrics.top
        rows.forEachIndexed { index, row ->
            val y = baseline + index * rowHeightPx
            if (row.cells.isEmpty()) {
                // No measurement: the label plus the reason it is missing. A bare "Thermal" with
                // nothing after it reads as a value that failed to draw.
                textPaint.color = drawingPalette.label
                canvas.drawText(row.label, padPx, y, textPaint)
                row.note?.let { note ->
                    unitPaint.color = drawingPalette.unavailable
                    canvas.drawText(
                        ellipsise(" $note", stackedNoteBudgetPx),
                        padPx + textPaint.measureText(row.label),
                        y,
                        unitPaint
                    )
                }
            } else {
                // "Label: value" — the shape the overlay had before this redesign, kept for Compact.
                textPaint.color = drawingPalette.label
                val text = row.flat()
                val colon = text.indexOf(':')
                val head = if (colon >= 0) text.substring(0, colon + 1) else ""
                canvas.drawText(head, padPx, y, textPaint)
                textPaint.color = row.color
                canvas.drawText(text.substring(head.length), padPx + textPaint.measureText(head), y, textPaint)
            }
        }
    }

    private fun drawOsd(canvas: Canvas) {
        val baseline = padPx - textPaint.fontMetrics.top
        rows.forEachIndexed { index, row ->
            val y = baseline + index * rowHeightPx
            textPaint.color = drawingPalette.label
            canvas.drawText(row.label, padPx, y, textPaint)
            row.note?.let { note ->
                // The reason sits in the label area at unit size: present, but never as wide as a
                // value column and never mistaken for one.
                unitPaint.color = row.color
                val labelEnd = padPx + textPaint.measureText(row.label)
                canvas.drawText(ellipsise(" $note", noteBudgetPx), labelEnd, y, unitPaint)
            }
            val positions = cellPositions.getOrNull(index) ?: FloatArray(0)
            row.cells.forEachIndexed { cellIndex, cell ->
                val valueX = positions.getOrElse(cellIndex * 2) { padPx }
                val unitX = positions.getOrElse(cellIndex * 2 + 1) { valueX }
                textPaint.color = row.color
                canvas.drawText(cell.value, valueX, y, textPaint)
                cell.unit?.let { unit ->
                    unitPaint.color = row.color
                    canvas.drawText(unit, unitX, y, unitPaint)
                }
            }
        }
    }

    private fun drawGraphs(canvas: Canvas) {
        val widthPx = dp(appearance.graphWidthDp)
        val heightPx = dp(appearance.graphHeightDp)
        var top = padPx + rows.size * rowHeightPx
        val left = padPx
        if (fpsGraphVisible && fpsSeries.size > 1) {
            graphRect.set(left, top, left + widthPx, top + heightPx)
            drawGraph(canvas, fpsSeries, graphRect, scaleFor(fpsSeries, minimum = 30f, step = 30f))
            top += heightPx + dp(4f)
        }
        if (frameTimeGraphVisible && frameTimeSeries.size > 1) {
            graphRect.set(left, top, left + widthPx, top + heightPx)
            // Frame time is inverted on screen: a *higher* millisecond value is worse, and the shape
            // should show a spike when the pacing breaks, exactly as the reference does.
            drawGraph(
                canvas,
                frameTimeSeries,
                graphRect,
                scaleFor(frameTimeSeries, minimum = 16.7f, step = 16.7f),
                invert = false
            )
        }
    }

    private fun drawGraph(canvas: Canvas, series: FloatArray, rect: RectF, scale: Float, invert: Boolean = false) {
        graphBackground.color = 0x66000000
        canvas.drawRect(rect, graphBackground)
        if (series.size < 2) return
        graphPath.reset()
        val stepX = rect.width() / (series.size - 1)
        series.forEachIndexed { index, value ->
            val ratio = (value / scale).coerceIn(0f, 1f)
            val y = if (invert) rect.top + ratio * rect.height() else rect.bottom - ratio * rect.height()
            val x = rect.left + index * stepX
            if (index == 0) graphPath.moveTo(x, y) else graphPath.lineTo(x, y)
        }
        graphPaint.color = drawingPalette.graph
        canvas.drawPath(graphPath, graphPaint)
    }

    /** A round upper bound for a series so the shape does not rescale on every sample. */
    private fun scaleFor(series: FloatArray, minimum: Float, step: Float): Float {
        val peak = series.maxOrNull() ?: minimum
        val rounded = kotlin.math.ceil(maxOf(peak, minimum) / step) * step
        return if (rounded <= 0f) minimum else rounded
    }

    private fun graphBlockHeight(): Float {
        if (!appearance.supportsGraphs) return 0f
        var total = 0f
        val heightPx = dp(appearance.graphHeightDp)
        if (fpsGraphVisible) total += heightPx + dp(4f)
        if (frameTimeGraphVisible) total += heightPx
        return if (total > 0f) total + dp(4f) else 0f
    }

    /** Trims text to [budget] px, marking the cut. A note is the only thing ever shortened. */
    private fun ellipsise(text: String, budget: Float): String {
        val capped = if (text.length > MAX_NOTE_CHARS) {
            text.take(MAX_NOTE_CHARS) + "…"
        } else {
            text
        }
        if (budget == Float.MAX_VALUE || unitPaint.measureText(capped) <= budget) return capped
        val text = capped
        val ellipsis = "\u2026"
        var end = text.length
        while (end > 0 && unitPaint.measureText(text.substring(0, end) + ellipsis) > budget) {
            end--
        }
        return if (end <= 0) "" else text.substring(0, end).trimEnd() + ellipsis
    }

    private fun cellWidth(cell: OverlayCell): Float {
        val unitWidth = cell.unit?.let { unitPaint.measureText(it) + dp(2f) } ?: 0f
        return textPaint.measureText(cell.value) + unitWidth
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private companion object {
        /** Line height as a multiple of the text size: 1.0 would touch, 1.4 wastes a row. */
        const val LINE_HEIGHT = 1.18f

        /** The most of the window's width a row's note may occupy. */
        const val MAX_NOTE_FRACTION = 0.34f

        /**
         * A note is a status, not a sentence.
         *
         * The longest one this app produces is "unsupported on this device" (26 characters). The cap
         * keeps a longer, localised message from setting the width of the whole panel.
         */
        const val MAX_NOTE_CHARS = 28
    }
}

/** The overlay never needs a hardware layer beyond the window itself; keep drawing off the UI thread. */
@SuppressLint("ViewConstructor")
internal fun overlayCanvas(context: Context, appearance: OverlayAppearance): OverlayCanvasView =
    OverlayCanvasView(context).apply {
        this.appearance = appearance
        setWillNotDraw(false)
        setBackgroundColor(Color.TRANSPARENT)
    }
