package com.catsmoker.app.screens.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Display
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.ui.theme.NothingRed

/**
 * The live surface's published state, shared by the telemetry card's FPS slot and the cube stage.
 *
 * [phase] is read from a draw scope on purpose: it changes every frame, and reading it there
 * invalidates only the drawing instead of recomposing the card sixty to a hundred and twenty times
 * a second. The FPS/interval pair is state, so it recomposes — but only when a rounded reading
 * changed. The chart's history is not kept here: `HomeChartTimeline` owns the timestamped rows.
 */
@Stable
class HomeLiveSurfaceState(
    val isRunning: Boolean,
    val uiFps: Int?,
    val frameTimeMs: Double?,
    private val phaseProvider: () -> Double,
    val onToggleRunning: () -> Unit
) {
    /** Call inside a draw scope; the returned progress advances once per drawn frame. */
    fun phase(): Double = phaseProvider()
}

/**
 * Drives the Home live surface from the real frame clock.
 *
 * `withFrameNanos` requests the next frame only after the previous one was drawn, so a paused or
 * backgrounded surface stops asking for frames entirely — there is no `delay(16)` timer to keep
 * burning battery. `repeatOnLifecycle(STARTED)` pauses with the visible lifecycle (backgrounding,
 * another destination in front) and `rememberSaveable` keeps the user's Pause choice across a
 * rotation.
 */
@Composable
fun rememberHomeLiveSurfaceState(): HomeLiveSurfaceState {
    val meter = remember { HomeLiveFrameMeter() }
    var isRunning by rememberSaveable { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf(LiveFrameSnapshot.Empty) }
    // Read from the cube's draw scope so each frame invalidates drawing, not composition.
    val frameTick = remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(isRunning, lifecycleOwner) {
        meter.reset()
        snapshot = LiveFrameSnapshot.Empty
        if (!isRunning) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withFrameNanos { frameTimeNanos ->
                    val next = meter.onFrame(frameTimeNanos)
                    frameTick.longValue = frameTimeNanos
                    if (next != snapshot) snapshot = next
                }
            }
        }
    }

    return remember(isRunning, snapshot) {
        HomeLiveSurfaceState(
            isRunning = isRunning,
            uiFps = snapshot.uiFps,
            frameTimeMs = snapshot.frameTimeMs,
            phaseProvider = {
                // Reading the tick inside the draw scope registers the per-frame dependency.
                frameTick.longValue
                meter.phase
            },
            onToggleRunning = { isRunning = !isRunning }
        )
    }
}

/**
 * Home's own rendering surface: a wireframe cube turning on its own measured clock, plus the
 * honest reading behind it.
 *
 * The cube is the measurement made visible. Its rotation is driven by the same clamped frame
 * deltas the FPS number is computed from, so a smooth run turns evenly, a hitched run visibly
 * stutters, and a frame that was never drawn cannot move it. Nothing is pre-rendered and nothing
 * is smoothed, so what the eye sees is what the meter counted.
 *
 * @param displayRefreshHz the panel's hardware refresh rate from `MetricsState`, shown as `Hz`
 *   and never as `FPS`; `null` leaves the unit out rather than guessing a rate.
 */
@Composable
fun HomeLiveSurfaceStrip(
    reading: HomeLiveSurfaceState,
    modifier: Modifier = Modifier,
    displayRefreshHz: Float? = null
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)

    // While the surface runs the window asks for the panel's peak mode; the vote is removed again
    // the moment it is paused or Home stops being STARTED.
    PeakRefreshRateVote(active = reading.isRunning && rememberStartedState())

    // The numbers-and-units tail is Latin and always reads left to right, so it is isolated from
    // the surrounding right-to-left sentence: without the marks Arabic and Persian reorder
    // "8.3 ms · 120 Hz" into "120 Hz 8.3 · ms".
    val ltr: (String?) -> String? = { value -> value?.let { "\u2066$it\u2069" } }
    val readout = when {
        !reading.isRunning -> listOfNotNull(
            stringResource(R.string.dash_live_paused),
            ltr(HomeLiveReadingFormat.refresh(displayRefreshHz))
        ).joinToString(" · ")
        else -> reading.frameTimeMs?.let { frameTimeMs ->
            listOf(
                stringResource(R.string.dash_live_surface),
                ltr(HomeLiveReadingFormat.frameMetrics(frameTimeMs, displayRefreshHz))
            ).joinToString(" · ")
        } ?: stringResource(R.string.core_compact_loading)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(colors.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
            .padding(start = 5.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HomeCubeStage(
            reading = reading,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = readout,
            // `tnum` keeps every digit the same width, so a 1↔8 change in "8.3 ms" cannot push
            // the following text sideways twice a second.
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = if (reading.isRunning) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = reading.onToggleRunning,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = if (reading.isRunning) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(
                    if (reading.isRunning) R.string.dash_live_pause else R.string.dash_live_play
                ),
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * The cube stage: a dark instrument square with the wireframe cube inside it.
 *
 * A single Canvas draws the shell, then the twelve edges in one pass. Each edge's average depth
 * drives a continuous blend from Nothing red (nearest) to faint white (farthest) and from a 1.4 dp
 * to a 1 dp stroke, which is what makes the depth read without any shading — and without the
 * colour flash a hard near/far threshold produced as an edge crossed the cube's middle. The
 * projection writes into arrays allocated once per stage, and `Offset` is an inline value class,
 * so a 120 Hz cube allocates nothing per frame.
 */
@Composable
private fun HomeCubeStage(reading: HomeLiveSurfaceState, modifier: Modifier = Modifier) {
    val projection = remember { HomeCubeProjection() }
    val paused = !reading.isRunning

    Canvas(modifier = modifier) {
        val corner = CornerRadius(11.dp.toPx())
        drawRoundRect(color = Color(0xFF0B0B0C), cornerRadius = corner)
        drawRoundRect(
            color = NothingRed.copy(alpha = if (paused) 0.18f else 0.32f),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx())
        )

        val centre = size.minDimension / 2f
        // The only per-frame read of the clock; it invalidates this drawing, not composition.
        projection.project(
            phase = reading.phase(),
            centreX = centre,
            centreY = centre,
            radiusPx = centre * 0.92f
        )

        val nearColor = NothingRed.copy(alpha = if (paused) 0.35f else 0.95f)
        val farColor = Color.White.copy(alpha = if (paused) 0.10f else 0.20f)
        val nearStroke = 1.4.dp.toPx()
        val farStroke = 1.dp.toPx()

        // One pass, one continuous blend. The previous version drew two passes split by a hard
        // `depth > 0` test, so an edge snapped from red to white in a single frame as it crossed
        // the middle of the cube — a flash that read as a glitch rather than as depth. Depth now
        // maps to a 0..1 factor over the cube's own extent, and colour, alpha and stroke width
        // all slide along it, so edges fade through the turn instead of switching.
        var edge = 0
        while (edge < HomeCubeProjection.Edges.size) {
            val start = HomeCubeProjection.Edges[edge]
            val end = HomeCubeProjection.Edges[edge + 1]
            val averageDepth = (projection.depth[start] + projection.depth[end]) * 0.5f
            val farness = ((averageDepth + 1.6f) / 3.2f).coerceIn(0f, 1f)
            drawLine(
                color = lerp(nearColor, farColor, farness),
                start = Offset(projection.screenX[start], projection.screenY[start]),
                end = Offset(projection.screenX[end], projection.screenY[end]),
                strokeWidth = nearStroke + (farStroke - nearStroke) * farness
            )
            edge += 2
        }
    }
}

/**
 * Asks the window for the panel's highest refresh mode while the cube is turning.
 *
 * CatSmoker does not otherwise vote on refresh rate, and this HyperOS build maps an unpinned
 * "Normal" layer to 60 Hz unless the user's force-peak setting is on. The surface is a pacing
 * instrument, so while it runs it should be shown on the display's best mode; the previous
 * attributes are restored on pause, dispose and backgrounding, leaving the rest of the app
 * exactly as it was.
 */
@Composable
private fun PeakRefreshRateVote(active: Boolean) {
    if (LocalInspectionMode.current) return
    val context = LocalContext.current
    DisposableEffect(active, context) {
        val window = context.findActivity()?.window
        if (!active || window == null) {
            onDispose { }
        } else {
            val previousRate = window.attributes.preferredRefreshRate
            val previousModeId = window.attributes.preferredDisplayModeId
            context.findActivity()?.let { activity ->
                peakDisplayMode(activity)?.let { peak ->
                    window.attributes = window.attributes.apply {
                        preferredRefreshRate = peak.refreshRate
                        preferredDisplayModeId = peak.modeId
                    }
                }
            }
            onDispose {
                window.attributes = window.attributes.apply {
                    preferredRefreshRate = previousRate
                    preferredDisplayModeId = previousModeId
                }
            }
        }
    }
}

@Composable
private fun rememberStartedState(): Boolean {
    val owner = LocalLifecycleOwner.current
    var started by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            started = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return started
}

@Suppress("DEPRECATION")
private fun peakDisplayMode(activity: Activity): Display.Mode? =
    activity.windowManager.defaultDisplay
        ?.supportedModes
        ?.maxByOrNull { it.refreshRate }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
