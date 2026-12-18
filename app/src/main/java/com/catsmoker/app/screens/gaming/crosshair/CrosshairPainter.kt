package com.catsmoker.app.screens.gaming.crosshair

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.withSave
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws a [CrosshairStyle] onto a canvas. One implementation, used by the gallery preview, the
 * designer's live preview and the overlay window itself.
 *
 * ## Why a painter instead of three render paths
 *
 * A crosshair looks wrong the moment the preview and the overlay disagree, and the usual cause is two
 * copies of the same drawing code drifting. Everything here is expressed in a unit box: the caller
 * says how many pixels the mark should occupy and the painter scales into it, so a 40 dp preview tile
 * and a 200 px overlay mark are the same geometry at different sizes.
 *
 * ## Cost
 *
 * A static style draws once and never asks for another frame. Only [CrosshairEffect.Pulse],
 * [CrosshairEffect.Breathing], [CrosshairEffect.Rainbow] and [CrosshairEffect.Glow] read the phase
 * argument, and the overlay only schedules frames while one of them is selected. All [Paint] objects
 * are reused between frames; a glow blur filter is allocated only for styles that ask for one.
 */
/**
 * Where a bitmap goes inside the mark's square box.
 *
 * Split out of the painter because it is the one part of image drawing that can be wrong in a way no
 * screenshot review catches: stretching is invisible on a square source and obvious on a badge, and
 * a fit that ignores the centre shifts a mark off the aim point. Pure float math, unit-tested.
 */
internal object ImageFit {

    /**
     * The destination rect as `[left, top, right, bottom]`: the largest copy of a
     * [sourceWidth]x[sourceHeight] image that fits inside the box, centred, with its aspect ratio kept.
     *
     * A degenerate source (no pixels) is answered with the box itself rather than with a zero rect, so
     * an unreadable bitmap cannot silently draw nothing.
     */
    fun inside(
        sourceWidth: Float,
        sourceHeight: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): FloatArray {
        val boxWidth = right - left
        val boxHeight = bottom - top
        if (sourceWidth <= 0f || sourceHeight <= 0f || boxWidth <= 0f || boxHeight <= 0f) {
            return floatArrayOf(left, top, right, bottom)
        }
        val scale = minOf(boxWidth / sourceWidth, boxHeight / sourceHeight)
        val width = sourceWidth * scale
        val height = sourceHeight * scale
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        return floatArrayOf(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
    }
}

internal class CrosshairPainter {

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var glowFilter: BlurMaskFilter? = null
    private var glowRadius = 0f

    private val box = RectF()

    /** Reused destination rect for an image, so drawing never allocates per frame. */
    private val imageBox = RectF()

    /**
     * Draws [style] centred in a [sizePx] square with its top-left at the canvas origin.
     *
     * @param phase 0..1 of the current animation cycle; ignored by static styles.
     * @param bitmap the decoded image when [CrosshairStyle.isImage], otherwise null.
     */
    fun draw(canvas: Canvas, style: CrosshairStyle, sizePx: Float, phase: Float, bitmap: Bitmap?) {
        if (sizePx <= 0f) return
        val animated = style.effect
        val motion = when (animated) {
            CrosshairEffect.Pulse -> 1f + 0.12f * sin(phase * TWO_PI).toFloat()
            CrosshairEffect.Breathing -> 1f
            else -> 1f
        }
        val fade = if (animated == CrosshairEffect.Breathing) {
            0.55f + 0.45f * ((sin(phase * TWO_PI - HALF_PI) + 1f) / 2f).toFloat()
        } else {
            1f
        }
        val baseAlpha = (style.opacity / 100f) * fade
        val primary = withAlpha(style.primaryColor, baseAlpha)

        val markedSize = sizePx * motion
        val left = (sizePx - markedSize) / 2f
        box.set(left, left, left + markedSize, left + markedSize)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        canvas.withSave {
            if (style.rotation != 0) rotate(style.rotation.toFloat(), cx, cy)

            if (bitmap != null) {
                drawImage(canvas, style, bitmap, box, baseAlpha, primary, phase)
            } else {
                drawVector(canvas, style, box, baseAlpha, primary, phase)
            }
        }
    }

    private fun drawImage(
        canvas: Canvas,
        style: CrosshairStyle,
        bitmap: Bitmap,
        box: RectF,
        baseAlpha: Float,
        primary: Int,
        phase: Float
    ) {
        // Fit, never stretch. The box is square (the mark's size) and an imported image is whatever
        // shape it is, so drawing it straight into the box turned a badge or a logo into a distorted
        // square. Fitting inside the box keeps the aspect ratio, which is also what "size" then
        // means for an image: the longest edge.
        val target = imageBox
        val fitted = ImageFit.inside(
            sourceWidth = bitmap.width.toFloat(),
            sourceHeight = bitmap.height.toFloat(),
            left = box.left,
            top = box.top,
            right = box.right,
            bottom = box.bottom
        )
        target.set(fitted[0], fitted[1], fitted[2], fitted[3])
        if (style.effect == CrosshairEffect.Glow) {
            imagePaint.alpha = (baseAlpha * 130).toInt()
            imagePaint.colorFilter = android.graphics.PorterDuffColorFilter(primary, android.graphics.PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(
                bitmap, null, target,
                imagePaint.apply { maskFilter = blurFilter(target.width() * 0.06f) }
            )
            imagePaint.maskFilter = null
            imagePaint.colorFilter = null
        }
        imagePaint.maskFilter = null
        imagePaint.colorFilter = if (style.effect == CrosshairEffect.Rainbow) {
            android.graphics.PorterDuffColorFilter(rainbow(phase), android.graphics.PorterDuff.Mode.SRC_IN)
        } else {
            null
        }
        imagePaint.alpha = (baseAlpha * 255).toInt()
        canvas.drawBitmap(bitmap, null, target, imagePaint)
        imagePaint.colorFilter = null
    }

    private fun drawVector(
        canvas: Canvas,
        style: CrosshairStyle,
        box: RectF,
        baseAlpha: Float,
        primary: Int,
        phase: Float
    ) {
        val color = if (style.effect == CrosshairEffect.Rainbow) withAlpha(rainbow(phase), baseAlpha) else primary
        val unit = box.width()

        if (style.effect == CrosshairEffect.Glow) {
            fill.color = withAlpha(color, 0.45f * baseAlpha)
            fill.maskFilter = blurFilter(unit * 0.06f)
            drawMark(canvas, style, box, fill, style.thickness + 2f)
            fill.maskFilter = null
        }

        if (style.outline && style.outlineThickness > 0) {
            stroke.color = withAlpha(style.outlineColor, baseAlpha)
            stroke.strokeWidth = style.thickness + style.outlineThickness * 2f
            drawMark(canvas, style, box, stroke, stroke.strokeWidth)
        }

        stroke.color = color
        stroke.strokeWidth = style.thickness.toFloat()
        drawMark(canvas, style, box, stroke, stroke.strokeWidth)

        val dot = style.centerDotColor ?: color
        if (style.twoToneDot && style.centerDotColor != null) {
            drawDot(canvas, style, box, withAlpha(style.primaryColor, baseAlpha), style.secondaryColor)
        } else {
            drawDot(canvas, style, box, withAlpha(dot, baseAlpha), dot)
        }
    }

    /** The design itself, drawn with [paint] at [width] so the outline pass can be thicker. */
    private fun drawMark(canvas: Canvas, style: CrosshairStyle, box: RectF, paint: Paint, width: Float) {
        val cx = box.centerX()
        val cy = box.centerY()
        val half = box.width() / 2f
        val gap = style.gap * (box.width() / (style.size.coerceAtLeast(1) * 1f)).coerceIn(0.4f, 3f) / 2f
        val inner = max(gap, width / 2f)

        when (style.design) {
            CrosshairDesign.Dot -> {
                fill.color = paint.color
                fill.maskFilter = paint.maskFilter
                canvas.drawCircle(cx, cy, max(width * 0.9f, half * 0.12f), fill)
                fill.maskFilter = null
            }

            CrosshairDesign.Cross -> {
                line(canvas, cx, cy - half, cx, cy - inner, paint)
                line(canvas, cx, cy + inner, cx, cy + half, paint)
                line(canvas, cx - half, cy, cx - inner, cy, paint)
                line(canvas, cx + inner, cy, cx + half, cy, paint)
            }

            CrosshairDesign.CrossDot -> {
                line(canvas, cx, cy - half, cx, cy - inner, paint)
                line(canvas, cx, cy + inner, cx, cy + half, paint)
                line(canvas, cx - half, cy, cx - inner, cy, paint)
                line(canvas, cx + inner, cy, cx + half, cy, paint)
                dot(canvas, cx, cy, max(width * 0.9f, half * 0.10f), paint.color)
            }

            CrosshairDesign.Circle -> canvas.drawCircle(cx, cy, half - width / 2f, paint)

            CrosshairDesign.CircleDot -> {
                canvas.drawCircle(cx, cy, half - width / 2f, paint)
                dot(canvas, cx, cy, max(width * 0.9f, half * 0.10f), paint.color)
            }

            CrosshairDesign.Chevron -> {
                line(canvas, cx - half * 0.6f, cy - half * 0.8f, cx + half * 0.5f, cy, paint)
                line(canvas, cx + half * 0.5f, cy, cx - half * 0.6f, cy + half * 0.8f, paint)
            }

            CrosshairDesign.Square -> {
                val inset = half * 0.1f + width / 2f
                canvas.drawRect(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset, paint)
            }

            CrosshairDesign.X -> {
                line(canvas, cx - half * 0.7f, cy - half * 0.7f, cx - inner * 0.7f, cy - inner * 0.7f, paint)
                line(canvas, cx + inner * 0.7f, cy + inner * 0.7f, cx + half * 0.7f, cy + half * 0.7f, paint)
                line(canvas, cx + half * 0.7f, cy - half * 0.7f, cx + inner * 0.7f, cy - inner * 0.7f, paint)
                line(canvas, cx - inner * 0.7f, cy + inner * 0.7f, cx - half * 0.7f, cy + half * 0.7f, paint)
            }

            CrosshairDesign.TripleDot -> {
                val r = max(width * 0.8f, half * 0.09f)
                dot(canvas, cx - half * 0.55f, cy, r, paint.color)
                dot(canvas, cx, cy, r, paint.color)
                dot(canvas, cx + half * 0.55f, cy, r, paint.color)
            }
        }
    }

    private fun drawDot(canvas: Canvas, style: CrosshairStyle, box: RectF, outer: Int, inner: Int) {
        val radius = max(style.thickness * 0.9f, box.width() * 0.05f)
        dot(canvas, box.centerX(), box.centerY(), radius, outer)
        if (style.twoToneDot) dot(canvas, box.centerX(), box.centerY(), radius * 0.55f, inner)
    }

    private fun dot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        fill.color = color
        fill.maskFilter = null
        canvas.drawCircle(x, y, radius, fill)
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint) {
        canvas.drawLine(x1, y1, x2, y2, paint)
    }

    private fun blurFilter(radius: Float): BlurMaskFilter {
        val cached = glowFilter
        // BlurMaskFilter is immutable, so a different radius needs a new instance. Reused otherwise:
        // allocating one per frame is the most expensive thing a glow effect could do.
        if (cached != null && radius == glowRadius) return cached
        return BlurMaskFilter(radius.coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
            .also {
                glowFilter = it
                glowRadius = radius
            }
    }

    private fun rainbow(phase: Float): Int =
        Color.HSVToColor(floatArrayOf((phase * 360f) % 360f, 0.85f, 1f))

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (Color.alpha(color) * alphaFraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private companion object {
        const val TWO_PI = (Math.PI * 2).toFloat()
        const val HALF_PI = (Math.PI / 2).toFloat()
    }
}
