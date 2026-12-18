package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.withTranslation
import kotlin.math.roundToInt

/**
 * The mark itself, as a view the overlay window attaches.
 *
 * ## Frames only when something moves
 *
 * A static crosshair draws once. The frame callback is posted only while a motion effect is selected
 * *and* the view is attached, and every path out — effect off, style swapped to a static one, window
 * removed, service stopped — cancels it. This is the difference between an overlay that costs one
 * `invalidate()` per activation and one that quietly runs at 60 fps for a crosshair that never changes.
 *
 * ## Reduced motion
 *
 * When the system's animator duration scale is 0, animations are not started at all and the mark is
 * drawn at a fixed phase: a user who has asked the OS to stop motion has asked this overlay too. The
 * setting is read on attach rather than once per frame.
 */
internal class CrosshairOverlayView(context: Context) : View(context) {

    private val painter = CrosshairPainter()

    private var style = CrosshairStyle()
    private var bitmap: Bitmap? = null
    private var animating = false
    private var startNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animating) return
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun apply(style: CrosshairStyle, bitmap: Bitmap?) {
        this.style = style.sanitized()
        this.bitmap = bitmap
        animating = isAnimated(this.style) && animationsAllowed()
        if (animating) startNanos = SystemClock.elapsedRealtimeNanos() else stopFrames()
        requestLayout()
        invalidate()
        if (animating) startFrames()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animating = isAnimated(style) && animationsAllowed()
        if (animating) {
            startNanos = SystemClock.elapsedRealtimeNanos()
            startFrames()
        }
    }

    override fun onDetachedFromWindow() {
        stopFrames()
        super.onDetachedFromWindow()
    }

    private fun startFrames() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopFrames() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mark = (style.size * resources.displayMetrics.density).roundToInt()
        // The glow pass draws outside the mark's box, so the view is larger than the mark; sizing it
        // to the mark alone would clip the effect the user selected.
        val slack = (mark * GLOW_SLACK).roundToInt()
        val side = mark + slack * 2
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        val mark = (style.size * resources.displayMetrics.density).roundToInt().toFloat()
        val slack = mark * GLOW_SLACK
        val phase = if (animating && isAnimated(style)) {
            val period = periodMillis(style.effectSpeed) * 1_000_000L
            ((SystemClock.elapsedRealtimeNanos() - startNanos) % period).toFloat() / period
        } else {
            STATIC_PHASE
        }
        canvas.withTranslation(slack, slack) {
            painter.draw(this, style, mark, phase, bitmap)
        }
    }

    private fun animationsAllowed(): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f
    }.getOrDefault(true)

    private companion object {
        const val GLOW_SLACK = 0.12f

        /** A quarter cycle, so a paused animation still shows the mark at full strength. */
        const val STATIC_PHASE = 0.25f

        fun isAnimated(style: CrosshairStyle): Boolean = style.effect != CrosshairEffect.None

        /** One cycle at 50 % speed is two seconds, which reads as slow rather than broken. */
        fun periodMillis(speedPercent: Int): Long =
            (4_000L - speedPercent.coerceIn(10, 200) * 20L).coerceIn(1_500L, 3_800L)
    }
}
