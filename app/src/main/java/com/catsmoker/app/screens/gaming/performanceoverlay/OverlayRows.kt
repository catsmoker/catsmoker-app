package com.catsmoker.app.screens.gaming.performanceoverlay

import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.model.MetricsState
import java.util.Locale

/**
 * One value inside a row.
 *
 * A row can carry several of these — `38%` and `800MHz` for the GPU, `25`, `33`, `50` and `ms` for a
 * frame-time triple — because the reference layout puts related readings on one line instead of
 * spending three lines on them. The unit is kept apart from the number so it can be drawn smaller,
 * which is what makes a dense technical block readable rather than shouty.
 */
data class OverlayCell(val value: String, val unit: String? = null, val available: Boolean = true)

/** One line of the overlay: a label, its cells, and what colour the values take. */
data class OverlayRow(
    val metric: OverlayMetric,
    val label: String,
    val cells: List<OverlayCell>,
    val color: Int,
    /**
     * Why this row has no value, when it has none.
     *
     * Kept out of [cells] on purpose: a sentence in a numeric column makes the whole overlay as wide
     * as the longest sentence, which is how a two-column readout turns into a 1500 px block. The
     * renderer prints this beside the *label*, where width is already accounted for.
     */
    val note: String? = null
) {
    /** The whole row as flat text — what the Compact style prints. */
    fun flat(): String {
        val body = if (cells.isEmpty()) {
            note.orEmpty()
        } else {
            cells.joinToString(" ") { cell ->
                if (cell.unit.isNullOrEmpty()) cell.value else "${cell.value} ${cell.unit}"
            }
        }
        return "$label: $body"
    }
}

/**
 * Turns the metrics state into rows, and nothing else.
 *
 * Pure and free of Android types so the rules that decide *what a row says* — including the awkward
 * cases, a value that is a triple, a unit shared by three numbers, a reading with no value at all —
 * are unit-tested instead of verified by staring at a phone. The renderer only measures and paints.
 */
object OverlayRows {

    /**
     * The rows this style shows, in the user's order, narrowed to [enabled].
     *
     * Styles narrow the set rather than reordering it: a user who switched to Minimal and selected
     * twelve metrics sees the three Minimal has room for, and switching back to Classic shows all
     * twelve again, because the selection was never touched.
     *
     * [enabled] is the user's own selection and is applied here rather than by the caller for one
     * reason: a metric with no reading yet still produces a row (with a note), so filtering after
     * the fact cannot tell "deselected" from "not measured" and let deselected rows back in. An
     * empty selection is not the same as an empty style — it draws [noRowsLabel] instead.
     */
    fun build(
        style: OverlayStyle,
        metrics: List<OverlayMetric>,
        state: MetricsState,
        appearance: OverlayAppearance,
        label: (OverlayMetric) -> String,
        reason: (MetricReadStatus) -> String,
        noRowsLabel: String,
        noTailLabel: String,
        collectingPattern: (Long, Long) -> String,
        enabled: Set<OverlayMetric> = OverlayMetric.entries.toSet()
    ): List<OverlayRow> {
        // The palette as it will actually be drawn: a colour the panel makes invisible is replaced by
        // its default here, so a row can never be measured and then rendered unreadable.
        val palette = appearance.palette.readableOn(appearance.backgroundColor, appearance.backgroundOpacity)
        val selected = metrics.filter { it in style.metrics && it in enabled }
        if (selected.isEmpty()) {
            return listOf(
                OverlayRow(
                    metric = OverlayMetric.Fps,
                    label = noRowsLabel,
                    cells = emptyList(),
                    color = palette.unavailable
                )
            )
        }
        return selected.map { metric ->
            rowOf(metric, state, appearance, palette, label(metric), reason, noTailLabel, collectingPattern)
        }
    }

    private fun rowOf(
        metric: OverlayMetric,
        state: MetricsState,
        appearance: OverlayAppearance,
        palette: OverlayPalette,
        label: String,
        reason: (MetricReadStatus) -> String,
        noTailLabel: String,
        collectingPattern: (Long, Long) -> String
    ): OverlayRow {
        val color = palette.colorFor(metric)
        if (metric == OverlayMetric.Low1) {
            return low1Row(metric, label, state, palette, reason, noTailLabel, collectingPattern)
        }
        val value = OverlayFormat.value(metric, state)
        val status = OverlayFormat.status(metric, state)
        if (value == null) {
            // A reading with no value says why, in the "unavailable" colour so it cannot be mistaken
            // for a measurement at a glance.
            return OverlayRow(
                metric = metric,
                label = label,
                cells = emptyList(),
                color = palette.unavailable,
                note = reason(status)
            )
        }
        val cells = cellsOf(value)
        return OverlayRow(metric, label, cells, color)
    }

    /**
     * The 1 % low is the one row that is legitimately *waiting* rather than missing.
     *
     * It needs a hundred frame durations, which is two to four seconds at a real frame rate. Saying
     * "collecting 45/100" tells the user the difference between a statistic still being accumulated
     * and one that cannot be produced at all — the old row said "collecting…" for both, forever.
     */
    private fun low1Row(
        metric: OverlayMetric,
        label: String,
        state: MetricsState,
        palette: OverlayPalette,
        reason: (MetricReadStatus) -> String,
        noTailLabel: String,
        collectingPattern: (Long, Long) -> String
    ): OverlayRow {
        val value = state.fps1PercentLow
        val status = OverlayFormat.status(metric, state)
        if (value != null) {
            return OverlayRow(
                metric = metric,
                label = label,
                cells = listOf(OverlayCell(value.toString())),
                color = palette.colorFor(metric)
            )
        }
        // Waiting is not the same as missing: the note says which, and how far along it is.
        val note = when {
            // The frame-rate provider is not answering at all: that reason is the honest one.
            status != MetricReadStatus.InsufficientSamples -> reason(status)
            // No provider on this device yields per-frame durations, so a tail cannot exist.
            !state.fpsTailAvailable -> noTailLabel
            else -> collectingPattern(state.fpsTailSamples, TAIL_FRAMES_REQUIRED)
        }
        return OverlayRow(
            metric = metric,
            label = label,
            cells = emptyList(),
            color = palette.unavailable,
            note = note
        )
    }

    /**
     * Splits a formatted reading into value/unit cells.
     *
     * `25/33/50 ms` becomes one cell with a shared unit; `1.2 / 1.2 GHz` becomes two number cells and
     * a unit on the last; `38% 800MHz` becomes two self-contained cells. The rule is deliberately
     * mechanical: the numbers come from [OverlayFormat], so there is one place that decides what a
     * reading looks like, and this only decides how it is laid out.
     */
    fun cellsOf(text: String): List<OverlayCell> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        // `4.4 / 5.4 GB` is a ratio, not two readings: the slash belongs to the number.
        // Collapsing the spacing around it keeps `4.4/5.4` as one numeric column with one unit,
        // which is both truer than two cells and narrower than three.
        val tokens = trimmed.replace(RATIO_SPACING, "/")
            .replace(UNIT_GLUE, " ")
            .split(' ')
            .filter { it.isNotBlank() && it != "/" }
        if (tokens.isEmpty()) return emptyList()
        val cells = mutableListOf<OverlayCell>()
        var pendingUnit: String? = null
        tokens.forEach { token ->
            val (number, unit) = splitUnit(token)
            when {
                number == null -> pendingUnit = unit ?: pendingUnit
                else -> {
                    cells += OverlayCell(number, unit)
                    if (unit != null) pendingUnit = null
                }
            }
        }
        // A trailing unit with no number of its own belongs to the cell before it.
        if (pendingUnit != null && cells.isNotEmpty() && cells.last().unit == null) {
            cells[cells.lastIndex] = cells.last().copy(unit = pendingUnit)
        }
        return cells
    }

/**
     * `38%` → `38` + `%`; `800MHz` → `800` + `MHz`; `1.8` → `1.8` + null; `GHz` → null + `GHz`.
     *
     * The last case is a unit standing on its own after a separator, which happens in
     * `1.2 / 1.2 GHz`: the unit belongs to the number before it, so it is reported without a value
     * and the caller attaches it to the previous cell.
     */
    private fun splitUnit(token: String): Pair<String?, String?> {
        TRAILING_UNIT.matchEntire(token)?.let { match ->
            return match.groupValues[1] to match.groupValues[2]
        }
        if (STANDALONE_UNIT.matches(token)) return null to token
        return token to null
    }

    /** The frame count a 1 % tail needs, matching `SurfaceFlingerFrameTimeParser.MIN_TAIL_FRAMES`. */
    const val TAIL_FRAMES_REQUIRED = 100L

    /** `120Hz` reads as one token but is two; the exceptions are the units Android prints glued. */
    private val UNIT_GLUE = Regex("""(?<=\d)(?=(?:MHz|GHz|Hz|W|GB|ms|fps)\b)""")

    /** ` / ` between two numbers is a ratio; the spacing around it is layout, not meaning. */
    private val RATIO_SPACING = Regex("""\s*/\s*""")
    // `/` is deliberately not in the unit class: a frame-time triple `25/33/50` must stay one number,
    // and with `/` allowed the pattern reads `50` as a unit of `25/33`.
    private val TRAILING_UNIT = Regex("""^([0-9]+(?:[.,][0-9]+)?(?:/[0-9]+)*)([A-Za-z%°][A-Za-z%°]*)$""")
    private val STANDALONE_UNIT = Regex("""^[A-Za-z%°]{1,6}$""")
}

/** The colour a metric's numbers take, honouring the user's palette. */
internal fun OverlayPalette.colorFor(metric: OverlayMetric): Int = when (metric) {
    OverlayMetric.Fps, OverlayMetric.Low1, OverlayMetric.FrameTime -> fps
    OverlayMetric.Hz -> app
    OverlayMetric.Cpu, OverlayMetric.CpuClocks -> cpu
    OverlayMetric.Gpu -> gpu
    OverlayMetric.Ram -> memory
    OverlayMetric.Temp, OverlayMetric.Thermal, OverlayMetric.Power -> thermal
}

/**
 * Which metrics each style can show.
 *
 * Minimal is a *screen footprint* decision, not a preference: three rows is the whole point of it.
 * The others show whatever the user selected.
 */
val OverlayStyle.metrics: List<OverlayMetric>
    get() = when (this) {
        OverlayStyle.Minimal -> listOf(OverlayMetric.Fps, OverlayMetric.Hz, OverlayMetric.FrameTime, OverlayMetric.Low1)
        else -> OverlayMetric.entries.toList()
    }

/** Locale-independent rendering of a percentage for a cell, used by the palette previews. */
internal fun formatPercent(value: Int): String = String.format(Locale.US, "%d%%", value)
