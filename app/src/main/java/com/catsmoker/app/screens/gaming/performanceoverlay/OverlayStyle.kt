package com.catsmoker.app.screens.gaming.performanceoverlay

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.catsmoker.app.R

/**
 * How the readout is presented.
 *
 * ## Why a style switch and not a redesign in place
 *
 * The old readout — one `Label: value` line per metric, each line its own `TextView` — is what a user
 * already has configured, positioned and possibly photographed for a guide. Replacing it outright
 * would change every existing overlay on update. So the old look survives as [Compact] and becomes
 * one option among four; nothing stored changes meaning, and switching style keeps the metric
 * selection, the position and the appearance settings because all of those live outside the style.
 *
 * ## The styles, and what each is for
 *
 * - [Minimal] — three lines for someone who wants a frame counter and nothing else.
 * - [Compact] — the previous readout, unchanged: `FPS: 60`, one metric per line, coloured values.
 * - [ClassicOsd] — a technical, column-aligned table in monospace, with small units and no visible
 *   borders: the MSI Afterburner / RTSS *idea* (dense, technical, transparent) implemented with
 *   CatSmoker's own layout and metrics.
 * - [AdvancedOsd] — [ClassicOsd] plus history graphs.
 *
 * Declaration order is the order the selector shows them, with the recommendation first among the
 * technical styles.
 */
enum class OverlayStyle(@StringRes val labelRes: Int, @StringRes val summaryRes: Int) {
    Minimal(R.string.gt_overlay_style_minimal, R.string.gt_overlay_style_minimal_sub),
    Compact(R.string.gt_overlay_style_compact, R.string.gt_overlay_style_compact_sub),
    ClassicOsd(R.string.gt_overlay_style_classic, R.string.gt_overlay_style_classic_sub),
    AdvancedOsd(R.string.gt_overlay_style_advanced, R.string.gt_overlay_style_advanced_sub);

    /** True for the column-aligned technical layouts, which share drawing rules. */
    val isOsd: Boolean get() = this == ClassicOsd || this == AdvancedOsd

    /** True when history graphs are part of this style at all. */
    val supportsGraphs: Boolean get() = this == AdvancedOsd

    companion object {
        /**
         * The style a fresh install gets.
         *
         * Compact, not the new OSD: an installed user must not have their overlay change shape on
         * update, and a brand-new user gets the layout the rest of the app documents. The OSD styles
         * are one tap away in the selector and are described there.
         */
        val DEFAULT = Compact

        fun fromName(name: String?): OverlayStyle = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * Colours for the OSD styles, with the defaults the reference look implies.
 *
 * Labels are white, frame statistics lime, CPU/GPU/memory orange, application information cyan and
 * unavailable readings muted grey. Every one is user-editable: a lime-on-lime scene or a bright
 * daylight game needs different choices, and the single-colour-per-metric scheme the old readout used
 * had no way to answer that.
 *
 * Red is deliberately absent as a default: this overlay has no threshold model, and colouring a
 * number red would assert a judgement about the hardware that the measurement alone does not support.
 */
data class OverlayPalette(
    val label: Int = LABEL,
    val fps: Int = FPS,
    val gpu: Int = COMPUTE,
    val cpu: Int = COMPUTE,
    val memory: Int = COMPUTE,
    val thermal: Int = THERMAL,
    val app: Int = APP,
    val unavailable: Int = UNAVAILABLE,
    val graph: Int = FPS
) {
    /**
     * The palette as it must be *drawn* on [background] at [opacityPercent].
     *
     * A stored colour can be invisible: the palette offers black, the background can be black, and
     * the result is a frame-rate row that is measured, drawn and unreadable — indistinguishable
     * from a metric that stopped working. On the lab phone this had three rows (`FPS`, `1 % Low`,
     * `Frame time`, all the frame-statistics colour) rendered in `#000000` on an opaque `#000000`
     * panel while the engine was reporting `fps=40 status=Ok` every three seconds.
     *
     * Any colour that cannot be told apart from what is behind it is replaced *for drawing* by
     * that slot's default; the stored value is left alone, so nothing the user chose is lost.
     */
    fun readableOn(background: Int, opacityPercent: Int): OverlayPalette {
        // A transparent background is the game, and no contrast can be computed against that.
        if (opacityPercent < MIN_OPAQUE_PERCENT) return this
        fun fix(colour: Int, fallback: Int): Int =
            if (contrast(colour, background) >= MIN_CONTRAST) colour else fallback
        return OverlayPalette(
            label = fix(label, LABEL),
            fps = fix(fps, FPS),
            gpu = fix(gpu, COMPUTE),
            cpu = fix(cpu, COMPUTE),
            memory = fix(memory, COMPUTE),
            thermal = fix(thermal, THERMAL),
            app = fix(app, APP),
            unavailable = fix(unavailable, UNAVAILABLE),
            graph = fix(graph, FPS)
        )
    }

    fun encode(): String = listOf(label, fps, gpu, cpu, memory, thermal, app, unavailable, graph)
        .joinToString(",") { it.toString() }

    companion object {
        val LABEL = 0xFFFFFFFF.toInt()
        val FPS = 0xFFB2FF59.toInt()
        val COMPUTE = 0xFFFFB74D.toInt()
        val THERMAL = 0xFFFFCC80.toInt()
        val APP = 0xFF80D8FF.toInt()
        val UNAVAILABLE = 0xFF9E9E9E.toInt()

        val DEFAULT = OverlayPalette()

        fun decode(raw: String?): OverlayPalette {
            val parts = raw?.split(',')?.mapNotNull { it.toIntOrNull() } ?: return DEFAULT
            if (parts.size != 9) return DEFAULT
            return OverlayPalette(
                label = parts[0], fps = parts[1], gpu = parts[2], cpu = parts[3], memory = parts[4],
                thermal = parts[5], app = parts[6], unavailable = parts[7], graph = parts[8]
            )
        }

        /** Below this the text is barely there whatever the background is. */
        const val MIN_TEXT_ALPHA = 40

        /** A panel more transparent than this is showing the game, not a colour to compare against. */
        const val MIN_OPAQUE_PERCENT = 20

        /**
         * The floor for a value the user has to read at a glance.
         *
         * Deliberately below the 4.5:1 prose threshold: this is a monospace readout over a game, the
         * unit is smaller than the value, and the point is only to reject combinations that are
         * invisible rather than to enforce typographic contrast.
         */
        const val MIN_CONTRAST = 1.8

        /**
         * WCAG-style contrast between two colours, as a ratio.
         *
         * The opacity of the text is part of the question: a colour with no alpha is as invisible as
         * one that matches the background.
         */
        fun contrast(text: Int, background: Int): Double {
            val textAlpha = (text ushr 24) and 0xFF
            if (textAlpha < MIN_TEXT_ALPHA) return 1.0
            val a = luminance(text)
            val b = luminance(background)
            val lighter = maxOf(a, b)
            val darker = minOf(a, b)
            return (lighter + 0.05) / (darker + 0.05)
        }

        private fun luminance(colour: Int): Double {
            fun channel(shift: Int): Double {
                val value = ((colour shr shift) and 0xFF) / 255.0
                return if (value <= 0.03928) value / 12.92
                else Math.pow((value + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }

        /** The colour a metric's value takes, before any user override. */
        fun defaultFor(metric: OverlayMetric): Int = when (metric.group) {
            OverlayMetricGroup.Performance -> FPS
            OverlayMetricGroup.Cpu -> COMPUTE
            OverlayMetricGroup.Gpu -> COMPUTE
            OverlayMetricGroup.Memory -> COMPUTE
            OverlayMetricGroup.Thermal -> THERMAL
        }
    }
}

/**
 * Everything about how the overlay looks, in one place and behind one write.
 *
 * Kept apart from [OverlayMetricPrefs] (which rows) and from the position store (where): changing a
 * font must not touch either, and the service reads all three when it draws.
 */
data class OverlayAppearance(
    val style: OverlayStyle = OverlayStyle.DEFAULT,
    /** Text size in sp for the main readout. */
    val fontSizeSp: Float = 12f,
    /** Extra space between rows, in dp. */
    val rowSpacingDp: Float = 2f,
    /** Background opacity, 0-100 %. 0 is fully transparent. */
    val backgroundOpacity: Int = 45,
    /** Background colour, applied at [backgroundOpacity]. */
    val backgroundColor: Int = 0xFF000000.toInt(),
    /** A 1 px dark outline that keeps text readable over a bright scene. */
    val textShadow: Boolean = true,
    val palette: OverlayPalette = OverlayPalette.DEFAULT,
    val fpsGraph: Boolean = true,
    val frameTimeGraph: Boolean = true,
    val graphWidthDp: Float = 120f,
    val graphHeightDp: Float = 34f,
    /** How much history a graph shows, in seconds. */
    val graphSeconds: Int = 30
) {
    /** True when this style draws history graphs at all. */
    val supportsGraphs: Boolean get() = style.supportsGraphs

    companion object {
        const val MIN_FONT_SP = 9f
        const val MAX_FONT_SP = 22f
        const val MIN_ROW_SPACING_DP = 0f
        const val MAX_ROW_SPACING_DP = 12f
        const val MIN_GRAPH_WIDTH_DP = 60f
        const val MAX_GRAPH_WIDTH_DP = 260f
        const val MIN_GRAPH_HEIGHT_DP = 18f
        const val MAX_GRAPH_HEIGHT_DP = 90f
        const val MIN_GRAPH_SECONDS = 5
        const val MAX_GRAPH_SECONDS = 120
    }
}

/**
 * Persistence for [OverlayAppearance].
 *
 * One stored key per property rather than a serialized blob: a future field can be added without a
 * migration, and a value written by a newer build is ignored by an older one instead of making the
 * whole appearance unreadable. Every getter falls back to its default, so a partially-written set is
 * still a valid appearance.
 */
class OverlayAppearancePrefs(context: Context) {

    private val prefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)

    fun read(): OverlayAppearance {
        val defaults = OverlayAppearance()
        return OverlayAppearance(
            style = OverlayStyle.fromName(prefs.getString(KEY_STYLE, null)),
            fontSizeSp = prefs.getFloat(KEY_FONT, defaults.fontSizeSp)
                .coerceIn(OverlayAppearance.MIN_FONT_SP, OverlayAppearance.MAX_FONT_SP),
            rowSpacingDp = prefs.getFloat(KEY_SPACING, defaults.rowSpacingDp)
                .coerceIn(OverlayAppearance.MIN_ROW_SPACING_DP, OverlayAppearance.MAX_ROW_SPACING_DP),
            backgroundOpacity = prefs.getInt(KEY_OPACITY, defaults.backgroundOpacity).coerceIn(0, 100),
            backgroundColor = prefs.getInt(KEY_BG_COLOR, defaults.backgroundColor),
            textShadow = prefs.getBoolean(KEY_SHADOW, defaults.textShadow),
            palette = OverlayPalette.decode(prefs.getString(KEY_PALETTE, null)),
            fpsGraph = prefs.getBoolean(KEY_FPS_GRAPH, defaults.fpsGraph),
            frameTimeGraph = prefs.getBoolean(KEY_FT_GRAPH, defaults.frameTimeGraph),
            graphWidthDp = prefs.getFloat(KEY_GRAPH_W, defaults.graphWidthDp)
                .coerceIn(OverlayAppearance.MIN_GRAPH_WIDTH_DP, OverlayAppearance.MAX_GRAPH_WIDTH_DP),
            graphHeightDp = prefs.getFloat(KEY_GRAPH_H, defaults.graphHeightDp)
                .coerceIn(OverlayAppearance.MIN_GRAPH_HEIGHT_DP, OverlayAppearance.MAX_GRAPH_HEIGHT_DP),
            graphSeconds = prefs.getInt(KEY_GRAPH_S, defaults.graphSeconds)
                .coerceIn(OverlayAppearance.MIN_GRAPH_SECONDS, OverlayAppearance.MAX_GRAPH_SECONDS)
        )
    }

    fun write(appearance: OverlayAppearance) {
        prefs.edit {
            putString(KEY_STYLE, appearance.style.name)
            putFloat(KEY_FONT, appearance.fontSizeSp)
            putFloat(KEY_SPACING, appearance.rowSpacingDp)
            putInt(KEY_OPACITY, appearance.backgroundOpacity)
            putInt(KEY_BG_COLOR, appearance.backgroundColor)
            putBoolean(KEY_SHADOW, appearance.textShadow)
            putString(KEY_PALETTE, appearance.palette.encode())
            putBoolean(KEY_FPS_GRAPH, appearance.fpsGraph)
            putBoolean(KEY_FT_GRAPH, appearance.frameTimeGraph)
            putFloat(KEY_GRAPH_W, appearance.graphWidthDp)
            putFloat(KEY_GRAPH_H, appearance.graphHeightDp)
            putInt(KEY_GRAPH_S, appearance.graphSeconds)
        }
    }

    /** Back to the defaults, including the palette. */
    fun reset() = write(OverlayAppearance())

    private companion object {
        // Prefixed `overlay_osd_` so nothing here can collide with a key an earlier build wrote.
        const val KEY_STYLE = "overlay_osd_style"
        const val KEY_FONT = "overlay_osd_font_sp"
        const val KEY_SPACING = "overlay_osd_row_spacing_dp"
        const val KEY_OPACITY = "overlay_osd_bg_opacity"
        const val KEY_BG_COLOR = "overlay_osd_bg_color"
        const val KEY_SHADOW = "overlay_osd_text_shadow"
        const val KEY_PALETTE = "overlay_osd_palette"
        const val KEY_FPS_GRAPH = "overlay_osd_graph_fps"
        const val KEY_FT_GRAPH = "overlay_osd_graph_frametime"
        const val KEY_GRAPH_W = "overlay_osd_graph_width_dp"
        const val KEY_GRAPH_H = "overlay_osd_graph_height_dp"
        const val KEY_GRAPH_S = "overlay_osd_graph_seconds"
    }
}
