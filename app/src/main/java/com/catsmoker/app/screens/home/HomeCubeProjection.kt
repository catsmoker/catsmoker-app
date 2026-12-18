package com.catsmoker.app.screens.home

import kotlin.math.cos
import kotlin.math.sin

/**
 * Perspective projection for the Home live surface's wireframe cube.
 *
 * Kept as plain Kotlin with pre-allocated output arrays: it runs once per drawn frame, and at
 * 120 Hz a single `Offset`/`List` allocation per vertex would be steady garbage churn on the
 * RenderThread. Nothing here touches Compose, so the rotation can be unit-tested as pure math.
 *
 * Angles come from [HomeLiveFrameMeter.phase] — clamped draw time, not a wall clock — so the cube
 * slows down with a hitched frame clock exactly like the readout claims, and a paused surface
 * freezes it because no frame is requested at all.
 */
internal class HomeCubeProjection(
    private val cameraDistance: Float = 4.0f,
    /**
     * Worst-case |x| after rotation is √2 · d/(d−√3) ≈ 2.49 at d = 4, so dividing by 2.6 keeps
     * every corner inside the circle while leaving the cube large enough to read. A per-frame
     * fit-to-bounds would instead pulse the cube's size as it turns.
     */
    private val extentNormalizer: Float = 2.6f
) {
    /** Projected coordinates in pixels, centred on the stage. */
    val screenX = FloatArray(VertexCount)
    val screenY = FloatArray(VertexCount)

    /** View-space depth per corner; the camera looks down −Z, so larger is farther away. */
    val depth = FloatArray(VertexCount)

    /**
     * Projects all eight corners for [phase] (wrapping, so any Double is accepted) into a square
     * of [radiusPx] around ([centreX], [centreY]).
     */
    fun project(phase: Double, centreX: Float, centreY: Float, radiusPx: Float) {
        val turn = ((phase % 1.0) + 1.0) % 1.0
        val angleY = (turn * TwoPi).toFloat()
        // Pitch must be exactly 1-periodic in `turn`. The old `turn * 2π * 0.28` was a fractional
        // multiple of the yaw, so every wrap jumped the tilt by 2π·0.28 ≈ 1.76 rad and read as a
        // restart. A full sine of the same period is C∞ at the seam — value and first derivative
        // both match — and tilts the cube up and down twice per turn, which is what makes the
        // depth read without any shading.
        val angleX = BaseTilt + TiltAmplitude * sin(turn * TwoPi).toFloat()
        val cosY = cos(angleY)
        val sinY = sin(angleY)
        val cosX = cos(angleX)
        val sinX = sin(angleX)
        val scale = radiusPx / extentNormalizer

        for (vertex in 0 until VertexCount) {
            val x0 = UnitVertices[vertex * 3]
            val y0 = UnitVertices[vertex * 3 + 1]
            val z0 = UnitVertices[vertex * 3 + 2]

            val x1 = x0 * cosY + z0 * sinY
            val z1 = z0 * cosY - x0 * sinY
            val y1 = y0 * cosX - z1 * sinX
            val z2 = y0 * sinX + z1 * cosX

            val perspective = cameraDistance / (cameraDistance + z2)
            depth[vertex] = z2
            screenX[vertex] = centreX + x1 * perspective * scale
            screenY[vertex] = centreY + y1 * perspective * scale
        }
    }

    companion object {
        const val VertexCount = 8
        const val EdgeCount = 12

        /** Twelve edges as pairs of vertex indices: four near, four far, four connecting. */
        val Edges = intArrayOf(
            0, 1, 1, 2, 2, 3, 3, 0,
            4, 5, 5, 6, 6, 7, 7, 4,
            0, 4, 1, 5, 2, 6, 3, 7
        )

        private const val TwoPi = 6.283185307179586
        private const val BaseTilt = 0.62f
        /** Radians of pitch either side of [BaseTilt]; one full sine per turn keeps the wrap exact. */
        private const val TiltAmplitude = 0.55f

        /** Unit cube, flat xyz triples, counter-clockwise from the near-bottom-left corner. */
        private val UnitVertices = floatArrayOf(
            -1f, -1f, -1f,
            1f, -1f, -1f,
            1f, 1f, -1f,
            -1f, 1f, -1f,
            -1f, -1f, 1f,
            1f, -1f, 1f,
            1f, 1f, 1f,
            -1f, 1f, 1f
        )
    }
}
