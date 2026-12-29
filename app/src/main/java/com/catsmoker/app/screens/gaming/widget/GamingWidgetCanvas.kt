package com.catsmoker.app.screens.gaming.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Draws the whole Boost widget face on a [Canvas] into one `ARGB_8888` bitmap.
 *
 * ## Why a bitmap instead of drawable XML
 *
 * A RemoteViews card is a handful of shapes and colours, so it cannot carry a glow: there is no
 * blur in `layer-list`, no radial falloff, and the "neon" the old border drawables imitated was
 * really just a wider semi-transparent stroke. On a Canvas the bloom is real — a radial gradient
 * under the emblem plus two `BlurMaskFilter` passes over the emblem itself — and the card can be
 * painted at whatever proportions the launcher just gave it.
 *
 * ## One shape, every size
 *
 * The body is a superellipse (`|x/a|^n + |y/b|^n = 1`) built from the *actual* bitmap bounds, so a
 * 1x1 cell is a squircle, a 2x1 is a wide pill and a 2x2 is a full card — the same continuous
 * corner grammar, never a jagged outline and never a tiny square centred in a large empty cell.
 * The state changes the light, not the geometry: the outline stays clean in every face.
 *
 * Nothing here is a stock asset: the emblem, the micro dot-matrix face and the 5x7 silkscreen
 * lettering are all drawn from primitives in this file, so the widget cannot be mistaken for any
 * other app's card.
 */
@Singleton
class GamingWidgetCanvas @Inject constructor() {

    /**
     * Renders one frame.
     *
     * @param roomy true when [GamingWidgetCanvasSpec.hasRoomForLabel] says the cell is big enough
     *   for the word; a compact cell gets the emblem and its bloom only.
     */
    fun render(
        model: GamingWidgetModel,
        size: GamingWidgetCanvasSpec.PixelSize,
        roomy: Boolean,
        density: Float
    ): Bitmap {
        val look = lookFor(model.status)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val border = max(MIN_BORDER_PX, BORDER_DP * (if (density > 0f) density else 1f))
        val frame = Frame(size.width.toFloat(), size.height.toFloat(), border)
        val body = superellipse(frame)

        canvas.drawPath(body, fillPaint(look, frame))
        drawShade(canvas, body, look, frame)
        drawDotMatrix(canvas, body, look, frame)

        val word = if (roomy && model.showEmblem) caption(model.status) else ""
        // Everything inside the card is clipped to it: the bloom belongs to the emblem, and a
        // glow that reaches the edge is the one thing this face must never show.
        canvas.save()
        canvas.clipPath(body)
        when {
            model.showEmblem && word.isNotEmpty() -> drawFace(canvas, look, frame, word)
            model.showEmblem -> drawEmblemAlone(canvas, look, frame)
            // No emblem means the arc spinner is the only thing in the middle: leave the card bare.
            else -> Unit
        }
        canvas.restore()

        // The edge is drawn last, so nothing — no bloom, no lettering — can soften it.
        drawRim(canvas, body, look, frame)
        return bitmap
    }

    /**
     * The card's geometry, derived once from the bitmap's own bounds.
     *
     * Everything below (the outline, the safe text box, the emblem box) is expressed off these, so
     * there is exactly one place a margin is defined and no state can drift out of the card.
     */
    private class Frame(width: Float, height: Float, val borderPx: Float) {
        val w = width
        val h = height
        val short = min(width, height)
        val long = max(width, height)

        /**
         * The one margin. Pulled in by a corner-proportional fraction, but never less than the
         * border needs: the hairline is stroked on the outline, so half of it falls outside and
         * would be cut by the bitmap edge if the outline touched it.
         */
        val inset = max(short * BODY_INSET_FRACTION, borderPx * 0.9f + 1f)
        val halfWidth = (w - inset * 2f) / 2f
        val halfHeight = (h - inset * 2f) / 2f
        val aspect = w / h

        /** Whether the word sits beside the emblem instead of under it. */
        val wide = aspect >= WIDE_ASPECT
    }

    // ---------------------------------------------------------------------------------------
    // Shape
    // ---------------------------------------------------------------------------------------

    /**
     * The body outline: a superellipse through [Frame]'s bounds.
     *
     * At `n = 4.2` the corner is a squircle rather than a circular fillet, which is the difference
     * between "a rounded rectangle" and a piece of hardware. It is sampled as a polyline with
     * enough steps that the facets are far below one pixel at every size the widget supports.
     */
    private fun superellipse(frame: Frame): Path {
        val path = Path()
        val cx = frame.w / 2f
        val cy = frame.h / 2f
        val a = frame.halfWidth
        val b = frame.halfHeight
        val exponent = 2.0 / SUPERELLIPSE_N
        for (i in 0 until OUTLINE_STEPS) {
            val t = i * (2.0 * PI / OUTLINE_STEPS)
            val c = cos(t)
            val s = sin(t)
            val x = cx + a * signedPower(c, exponent)
            val y = cy + b * signedPower(s, exponent)
            if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
        }
        path.close()
        return path
    }

    /** `sign(v) * |v|^p`, the odd-symmetric power the superellipse is parameterised by. */
    private fun signedPower(v: Double, p: Double): Double {
        val magnitude = abs(v).pow(p)
        return if (v < 0) -magnitude else magnitude
    }

    /**
     * The half-width of the body at [dy] from its centre line.
     *
     * This is the superellipse solved for x, and it is what keeps a caption inside the rim: the
     * card narrows towards its top and bottom edges, so the widest word that fits is decided by
     * where the word sits rather than by the bitmap's width.
     */
    private fun halfWidthAt(frame: Frame, dy: Float): Float {
        val t = (abs(dy) / frame.halfHeight).coerceIn(0f, 0.999f).toDouble()
        val factor = (1.0 - t.pow(SUPERELLIPSE_N)).pow(1.0 / SUPERELLIPSE_N)
        return (frame.halfWidth * factor).toFloat()
    }

    private fun fillPaint(look: Look, frame: Frame) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = LinearGradient(
            0f, 0f, 0f, frame.h,
            intArrayOf(look.fillTop, look.fillMid, look.fillBottom),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    /**
     * Two passes that make a flat fill read as a milled panel: a top sheen just under the rim, and
     * a shade at the bottom so the face looks recessed into the card rather than printed on it.
     */
    private fun drawShade(canvas: Canvas, body: Path, look: Look, frame: Frame) {
        canvas.save()
        canvas.clipPath(body)
        if (look.sheenAlpha > 0) {
            canvas.drawRect(
                0f, 0f, frame.w, frame.h * 0.55f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, 0f, 0f, frame.h * 0.55f,
                        withAlpha(look.sheen, look.sheenAlpha),
                        withAlpha(look.sheen, 0),
                        Shader.TileMode.CLAMP
                    )
                }
            )
        }
        if (look.shadeAlpha > 0) {
            canvas.drawRect(
                0f, frame.h * 0.5f, frame.w, frame.h,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, frame.h * 0.5f, 0f, frame.h,
                        withAlpha(SHADE, 0),
                        withAlpha(SHADE, look.shadeAlpha),
                        Shader.TileMode.CLAMP
                    )
                }
            )
        }
        canvas.restore()
    }

    /**
     * The rim: one unblurred hairline, and nothing behind it.
     *
     * An earlier version put a blurred pass under this stroke to make the state read as lit metal.
     * On a home screen that halo is not a glow but a smudge — it pushed colour past the card's own
     * edge, and on the crimson face it looked like the widget had leaked onto the wallpaper. The
     * edge of a milled panel is a sharp line, so the state is carried by the hairline's colour and
     * the emblem's light inside the card, never by anything outside it.
     */
    private fun drawRim(canvas: Canvas, body: Path, look: Look, frame: Frame) {
        canvas.drawPath(body, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = frame.borderPx
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = look.rim
        })
    }

    /**
     * Micro dot-matrix texture inside the body.
     *
     * Clipped to the shape so it never leaks past the rim, and kept at a very low alpha: the point
     * is the grain you notice on a hardware panel up close, not a pattern that fights the emblem at
     * arm's length.
     */
    private fun drawDotMatrix(canvas: Canvas, body: Path, look: Look, frame: Frame) {
        val spacing = max(5f, frame.short * 0.075f)
        val radius = max(0.8f, spacing * 0.11f)
        val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(look.texture, look.textureAlpha)
        }
        canvas.save()
        canvas.clipPath(body)
        var y = spacing * 0.5f
        var row = 0
        while (y < frame.h) {
            var x = spacing * (if (row % 2 == 0) 0.5f else 1f)
            while (x < frame.w) {
                canvas.drawCircle(x, y, radius, dots)
                x += spacing
            }
            y += spacing
            row++
        }
        canvas.restore()
    }

    // ---------------------------------------------------------------------------------------
    // Emblem and word
    // ---------------------------------------------------------------------------------------

    /** The emblem with its word: stacked on a square cell, side by side on a wide one. */
    private fun drawFace(canvas: Canvas, look: Look, frame: Frame, word: String) {
        if (frame.wide) drawWideFace(canvas, look, frame, word) else drawStackedFace(canvas, look, frame, word)
    }

    /** Emblem above the word, the pair centred vertically in the card. */
    private fun drawStackedFace(canvas: Canvas, look: Look, frame: Frame, word: String) {
        val glyphs = word.map { glyph(it) }
        val columns = columns(word)
        val emblem = frame.short * EMBLEM_FRACTION
        val visualEmblem = emblem * EMBLEM_VISUAL
        val gap = frame.short * STACK_GAP_FRACTION

        // The word's own height is what decides where the group sits, so the size is settled
        // first, then the band it occupies, then — once — the width the card allows there.
        var cell = frame.short * CAPTION_STACK_FRACTION / GLYPH_HEIGHT
        repeat(2) {
            val textHeight = GLYPH_HEIGHT * cell
            val top = (frame.h - (visualEmblem + gap + textHeight)) / 2f
            val textCy = top + visualEmblem + gap + textHeight / 2f
            cell = min(cell, safeCell(frame, columns, abs(textCy - frame.h / 2f) + textHeight / 2f))
        }
        val textHeight = GLYPH_HEIGHT * cell
        val top = (frame.h - (visualEmblem + gap + textHeight)) / 2f
        drawEmblem(canvas, look, frame.w / 2f, top + visualEmblem / 2f, emblem)
        drawCaption(
            canvas, look, glyphs, frame.w / 2f,
            top + visualEmblem + gap + textHeight / 2f, cell
        )
    }

    /** Emblem left, word right, both centred as one group — the natural reading of a wide pill. */
    private fun drawWideFace(canvas: Canvas, look: Look, frame: Frame, word: String) {
        val glyphs = word.map { glyph(it) }
        val columns = columns(word)
        val emblem = frame.short * EMBLEM_FRACTION
        val visualEmblem = emblem * EMBLEM_VISUAL
        val gap = frame.short * ROW_GAP_FRACTION

        // The word gets what is left of the card once the emblem and both margins are paid for,
        // capped again by the superellipse at the vertical band it is actually drawn in.
        val pad = frame.short * CONTENT_PAD_FRACTION
        val allowance = frame.w - 2f * (frame.inset + pad) - visualEmblem - gap
        val byHeight = frame.short * CAPTION_ROW_FRACTION / GLYPH_HEIGHT
        var cell = min(allowance / columns, byHeight).coerceAtLeast(1f)
        val textHeight = GLYPH_HEIGHT * cell
        cell = min(cell, safeCell(frame, columns, textHeight / 2f))
        val textWidth = columns * cell
        val left = (frame.w - (visualEmblem + gap + textWidth)) / 2f
        drawEmblem(canvas, look, left + visualEmblem / 2f, frame.h / 2f, emblem)
        drawCaption(canvas, look, glyphs, left + visualEmblem + gap + textWidth / 2f, frame.h / 2f, cell)
    }

    /** Columns of dots one word needs, with a one-cell space between letters. */
    private fun columns(word: String): Int = word.length * (GLYPH_WIDTH + 1) - 1

    /** A compact cell: the emblem alone, centred and at its largest. */
    private fun drawEmblemAlone(canvas: Canvas, look: Look, frame: Frame) {
        drawEmblem(
            canvas, look, frame.w / 2f, frame.h / 2f,
            frame.short * if (frame.wide) EMBLEM_FRACTION else EMBLEM_SOLO_FRACTION
        )
    }

    /**
     * The largest glyph cell that still keeps a word of [columns] inside the rim at [bandDy].
     *
     * [bandDy] is how far the word's outer edge sits from the card's centre line: the body narrows
     * there, so that height — not the bitmap width — is what decides the ceiling.
     */
    private fun safeCell(frame: Frame, columns: Int, bandDy: Float): Float {
        val pad = frame.short * CONTENT_PAD_FRACTION
        val allowed = 2f * (halfWidthAt(frame, bandDy) - pad)
        if (allowed <= 0f) return 1f
        return (allowed / columns).coerceAtLeast(1f)
    }

    /**
     * The optical bloom: one radial falloff centred on the emblem, then two blurred copies of the
     * emblem path (a wide soft pass and a tight hot pass). Two passes rather than one is what makes
     * the glow fall off the way light does instead of looking like a single airbrushed halo.
     */
    private fun drawEmblem(canvas: Canvas, look: Look, cx: Float, cy: Float, size: Float) {
        drawBloom(canvas, look, cx, cy, size * 1.55f)
        val path = emblemPath(look.emblem, cx, cy, size)
        if (look.bloomAlpha > 0) {
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = withAlpha(look.bloom, (look.bloomAlpha * 1.35f).toInt().coerceAtMost(255))
                maskFilter = BlurMaskFilter(size * 0.19f, BlurMaskFilter.Blur.NORMAL)
            })
        }
        canvas.drawPath(path, emblemPaint(look, cx, cy, size))
    }

    /**
     * A soft radial halo behind the emblem.
     *
     * Drawn as a radial gradient rather than a blurred disc so the falloff is exactly the one
     * wanted (a blurred disc keeps a hard shoulder in the middle of its ramp).
     */
    private fun drawBloom(canvas: Canvas, look: Look, cx: Float, cy: Float, radius: Float) {
        if (look.bloomAlpha <= 0) return
        canvas.drawCircle(cx, cy, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    withAlpha(look.bloom, look.bloomAlpha),
                    withAlpha(look.bloom, look.bloomAlpha / 3),
                    withAlpha(look.bloom, 0)
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        })
    }

    /** The emblem's fill: a vertical ramp so a metal bolt has a lit tip rather than one flat grey. */
    private fun emblemPaint(look: Look, cx: Float, cy: Float, size: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            if (look.emblemTip == look.emblemTint) {
                color = look.emblemTint
            } else {
                shader = LinearGradient(
                    cx, cy - size * 0.5f, cx, cy + size * 0.5f,
                    look.emblemTint, look.emblemTip,
                    Shader.TileMode.CLAMP
                )
            }
        }

    /**
     * The one path primitive every emblem is built from, in a 48-unit box centred on the widget.
     *
     * The bolt is a hexagonal lightning core; the restore mark is an open ring with an arrowhead;
     * the padlock is a body plus a shackle arc. All three scale from the same box so the emblem
     * never changes weight between states.
     */
    private fun emblemPath(kind: Emblem, cx: Float, cy: Float, size: Float): Path {
        val k = size / 48f
        val path = Path()
        when (kind) {
            Emblem.BOLT -> {
                path.moveTo(cx + 6f * k, cy - 22f * k)
                path.lineTo(cx - 13f * k, cy + 3f * k)
                path.lineTo(cx - 2.8f * k, cy + 3f * k)
                path.lineTo(cx - 7f * k, cy + 21f * k)
                path.lineTo(cx + 12f * k, cy - 4.5f * k)
                path.lineTo(cx + 1.4f * k, cy - 4.5f * k)
                path.close()
            }
            Emblem.RESTORE -> {
                val oval = RectF(cx - 15f * k, cy - 15f * k, cx + 15f * k, cy + 15f * k)
                path.arcTo(oval, -62f, 286f, true)
                val tipX = cx + 11.5f * k
                val tipY = cy - 12.5f * k
                val arrow = Path()
                arrow.moveTo(tipX - 1f * k, tipY - 9f * k)
                arrow.lineTo(tipX + 9f * k, tipY + 1f * k)
                arrow.lineTo(tipX - 9f * k, tipY + 3f * k)
                arrow.close()
                path.op(arrow, Path.Op.UNION)
            }
            Emblem.LOCK -> {
                val body = Path()
                body.addRoundRect(
                    RectF(cx - 15f * k, cy - 4f * k, cx + 15f * k, cy + 20f * k),
                    4f * k, 4f * k, Path.Direction.CW
                )
                val shackle = RectF(cx - 9.5f * k, cy - 21f * k, cx + 9.5f * k, cy + 2f * k)
                val arc = Path()
                arc.arcTo(shackle, 180f, 180f, true)
                path.addPath(body)
                path.op(body, Path.Op.UNION)
                path.op(arc, Path.Op.UNION)
                // The keyhole is the one negative shape: a dot and a stem punched out of the body.
                val hole = Path()
                hole.addCircle(cx, cy + 6f * k, 3.4f * k, Path.Direction.CW)
                hole.addRect(cx - 1.6f * k, cy + 6f * k, cx + 1.6f * k, cy + 15f * k, Path.Direction.CW)
                path.op(hole, Path.Op.DIFFERENCE)
            }
        }
        return path
    }

    // ---------------------------------------------------------------------------------------
    // Lettering
    // ---------------------------------------------------------------------------------------

    /** The hardware word for a state. Not localised: it is the panel's own silkscreen. */
    private fun caption(status: GamingWidgetStatus): String = when (status) {
        GamingWidgetStatus.IDLE -> "BOOST"
        GamingWidgetStatus.ACTIVE -> "ACTIVE"
        GamingWidgetStatus.INTERRUPTED -> "RESTORE"
        GamingWidgetStatus.NEEDS_ACCESS -> "GRANT"
        GamingWidgetStatus.WORKING -> ""
    }

    /**
     * Draws the word in the dot-matrix face.
     *
     * A 5x7 cell grid, one cell per dot: no font file, no Roboto, and the letterforms are the same
     * hardware grammar as the texture behind them. Cells are rounded squares rather than circles so
     * the glyphs stay crisp at a 6 px cell.
     */
    private fun drawCaption(
        canvas: Canvas,
        look: Look,
        glyphs: List<List<String>>,
        cx: Float,
        centerY: Float,
        cell: Float
    ) {
        val totalWidth = (glyphs.size * (GLYPH_WIDTH + 1) - 1) * cell
        val totalHeight = GLYPH_HEIGHT * cell
        val left = cx - totalWidth / 2f
        val top = centerY - totalHeight / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = look.labelTint
        }
        glyphs.forEachIndexed { index, rows ->
            val originX = left + index * (GLYPH_WIDTH + 1) * cell
            rows.forEachIndexed { row, pattern ->
                pattern.forEachIndexed { column, on ->
                    if (on != '#') return@forEachIndexed
                    val x = originX + column * cell
                    val y = top + row * cell
                    canvas.drawRoundRect(
                        RectF(x, y, x + cell * 0.86f, y + cell * 0.86f),
                        cell * 0.22f, cell * 0.22f, paint
                    )
                }
            }
        }
    }

    private fun glyph(letter: Char): List<String> = GLYPHS[letter] ?: SPACE_GLYPH

    // ---------------------------------------------------------------------------------------
    // Palette
    // ---------------------------------------------------------------------------------------

    private enum class Emblem { BOLT, RESTORE, LOCK }

    /**
     * One state's whole visual identity. Kept as one record so a state can never be half-applied —
     * a lit ring with a matte emblem was the kind of mismatch that made the old states blur into
     * each other.
     */
    private data class Look(
        val fillTop: Int,
        val fillMid: Int,
        val fillBottom: Int,
        val sheen: Int,
        val sheenAlpha: Int,
        val shadeAlpha: Int,
        val rim: Int,
        val texture: Int,
        val textureAlpha: Int,
        val bloom: Int,
        val bloomAlpha: Int,
        val emblem: Emblem,
        val emblemTint: Int,
        val emblemTip: Int,
        val labelTint: Int
    )

    private fun lookFor(status: GamingWidgetStatus): Look = when (status) {
        // Deep matte obsidian: a silver bolt with a faint ember tip, and a hairline rim that sits
        // just brighter than the panel. It waits.
        GamingWidgetStatus.IDLE -> Look(
            fillTop = 0xFF16181F.toInt(),
            fillMid = 0xFF111318.toInt(),
            fillBottom = 0xFF0B0C10.toInt(),
            sheen = 0xFFFFFFFF.toInt(),
            sheenAlpha = 20,
            shadeAlpha = 70,
            // A titanium hairline: bright enough to draw the edge, dark enough to stay matte.
            rim = 0xFF2A2D38.toInt(),
            texture = 0xFFDCE8FA.toInt(),
            textureAlpha = 12,
            bloom = 0xFFB9CCE8.toInt(),
            bloomAlpha = 16,
            emblem = Emblem.BOLT,
            emblemTint = 0xFFE4EDF8.toInt(),
            emblemTip = 0xFFFFC7A2.toInt(),
            labelTint = 0xFFE9EEF6.toInt()
        )

        // The session: a crimson-black surface, a luminous rim, and the bolt actually lit — real
        // radial bloom behind a white-hot emblem, and the word in pure white.
        GamingWidgetStatus.ACTIVE -> Look(
            fillTop = 0xFF2B070E.toInt(),
            fillMid = 0xFF1C0509.toInt(),
            fillBottom = 0xFF120407.toInt(),
            sheen = 0xFFFF8A96.toInt(),
            sheenAlpha = 26,
            shadeAlpha = 40,
            // Crisp crimson, fully opaque: the edge itself is the lit part.
            rim = 0xFFFF2E43.toInt(),
            texture = 0xFFFF9AA6.toInt(),
            textureAlpha = 20,
            bloom = 0xFFFF2A34.toInt(),
            bloomAlpha = 165,
            emblem = Emblem.BOLT,
            emblemTint = 0xFFFFFFFF.toInt(),
            emblemTip = 0xFFFFD9C8.toInt(),
            labelTint = 0xFFFFFFFF.toInt()
        )

        // A sweep is running: the rim goes electric white and the face empties out, because the
        // rotating arc is what sits in the middle of it.
        GamingWidgetStatus.WORKING -> Look(
            fillTop = 0xFF14171D.toInt(),
            fillMid = 0xFF101318.toInt(),
            fillBottom = 0xFF0A0C10.toInt(),
            sheen = 0xFFFFFFFF.toInt(),
            sheenAlpha = 16,
            shadeAlpha = 60,
            rim = 0xFFB8D8FF.toInt(),
            texture = 0xFFDCE8FA.toInt(),
            textureAlpha = 8,
            bloom = 0xFFB8D8FF.toInt(),
            bloomAlpha = 0,
            emblem = Emblem.BOLT,
            emblemTint = 0xFFB8D8FF.toInt(),
            emblemTip = 0xFFB8D8FF.toInt(),
            labelTint = 0xFFB8D8FF.toInt()
        )

        // An interrupted record: amber, and the tappable control is a revert.
        GamingWidgetStatus.INTERRUPTED -> Look(
            fillTop = 0xFF2E1F06.toInt(),
            fillMid = 0xFF1E1404.toInt(),
            fillBottom = 0xFF120C03.toInt(),
            sheen = 0xFFFFD79A.toInt(),
            sheenAlpha = 22,
            shadeAlpha = 50,
            rim = 0xFFFFB020.toInt(),
            texture = 0xFFFFD79A.toInt(),
            textureAlpha = 16,
            bloom = 0xFFFFA81E.toInt(),
            bloomAlpha = 92,
            emblem = Emblem.RESTORE,
            emblemTint = 0xFFFFD9A0.toInt(),
            emblemTip = 0xFFFFA23C.toInt(),
            labelTint = 0xFFFFD18A.toInt()
        )

        // No access: deliberately the dullest surface in the set. It is a door, not a switch.
        GamingWidgetStatus.NEEDS_ACCESS -> Look(
            fillTop = 0xFF191A1E.toInt(),
            fillMid = 0xFF121316.toInt(),
            fillBottom = 0xFF0A0B0D.toInt(),
            sheen = 0xFFFFFFFF.toInt(),
            sheenAlpha = 14,
            shadeAlpha = 70,
            rim = 0xFF3C4250.toInt(),
            texture = 0xFFC9CDD4.toInt(),
            textureAlpha = 10,
            bloom = 0xFFFFFFFF.toInt(),
            bloomAlpha = 0,
            emblem = Emblem.LOCK,
            emblemTint = 0xFF9AA2AE.toInt(),
            emblemTip = 0xFF9AA2AE.toInt(),
            labelTint = 0xFF98A0AC.toInt()
        )
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private companion object {
        const val GLYPH_WIDTH = 5
        const val GLYPH_HEIGHT = 7

        /** Superellipse exponent: 2 is an ellipse, ~4.2 is the squircle a hardware panel uses. */
        const val SUPERELLIPSE_N = 4.2

        /** Enough steps that a facet is far below a pixel at the largest size rendered. */
        const val OUTLINE_STEPS = 200

        /**
         * The only margin on the card, and now a hairline's worth: with the halo gone there is
         * nothing to leave room for but the stroke itself (see [Frame.inset]). Anything larger
         * reads as a small button floating in an empty cell rather than a control that fills the
         * space the user gave it.
         */
        const val BODY_INSET_FRACTION = 0.012f

        /** Text never comes closer to the rim than this fraction of the short side. */
        const val CONTENT_PAD_FRACTION = 0.075f

        /** Above this width/height ratio the word sits beside the emblem, not under it. */
        const val WIDE_ASPECT = 1.30f

        const val EMBLEM_FRACTION = 0.50f
        const val EMBLEM_SOLO_FRACTION = 0.52f

        /** The emblem path spans this much of its own box (`±22` of a 48-unit box). */
        const val EMBLEM_VISUAL = 0.90f

        const val STACK_GAP_FRACTION = 0.085f
        const val ROW_GAP_FRACTION = 0.13f

        /** Caption height budget, as a fraction of the short side, per layout. */
        const val CAPTION_STACK_FRACTION = 0.135f
        const val CAPTION_ROW_FRACTION = 0.22f

        const val SHADE = 0xFF000000.toInt()

        /**
         * The border: a crisp hairline in dp rather than a fraction of the card, so a 4x4 widget
         * does not end up with a stripe four times the width of a 1x1's. Never below
         * [MIN_BORDER_PX], because a sub-pixel line at 1x density would vanish.
         */
        const val BORDER_DP = 1.25f
        const val MIN_BORDER_PX = 1.5f

        val SPACE_GLYPH: List<String> = List(GLYPH_HEIGHT) { "....." }

        /** 5x7 dot-matrix uppercase, hand-set for the five words this widget can say. */
        val GLYPHS: Map<Char, List<String>> = mapOf(
            'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
            'B' to listOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
            'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
            'E' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
            'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."),
            'I' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "#####"),
            'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
            'N' to listOf("#...#", "##..#", "##..#", "#.#.#", "#..##", "#..##", "#...#"),
            'O' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
            'R' to listOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
            'S' to listOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
            'T' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
            'V' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
            'W' to listOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#")
        )
    }
}
