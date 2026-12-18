package com.catsmoker.app.screens.gaming.mode

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.filled.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.compose.ui.layout.ContentScale
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.catsmoker.app.R
import java.io.File
import com.catsmoker.app.screens.gaming.audio.AudioBoostController
import com.catsmoker.app.screens.gaming.audio.EqPreset
import com.catsmoker.app.ui.components.CatsmokerSlider
import kotlin.math.roundToInt
import kotlin.math.log10

/**
 * Volume Boost controls: level slider, the decibel figure the effect is configured with, and
 * the output the boost is actually reaching.
 *
 * [attached] is [com.catsmoker.app.screens.gaming.audio.AudioBoostController.effectsAttached]:
 * true means the framework attached the effect and it reports control, false is evidence the
 * attach was refused, null means nothing has run yet. The "Active" chip is shown only on true —
 * a chip on a refused attach would be the exact lie this screen exists to avoid.
 */
@Composable
fun BoostContent(
    level: Int,
    outputDevice: String?,
    attached: Boolean?,
    onLevelChange: (Int) -> Unit,
    boostController: AudioBoostController? = null
) {
    // Local drag state: committing on every pixel would rebuild the audio effect chain and
    // write SharedPreferences dozens of times per gesture.
    var draft by remember(level) { mutableFloatStateOf(level.toFloat()) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The decibel figure comes from the same pure curve the effect write uses, so the
            // readout cannot drift from what is configured.
            Text(
                stringResource(
                    R.string.gt_boost_db,
                    AudioBoostController.boostGainDb(draft.toInt())
                ),
                color = MaterialTheme.colorScheme.primary
            )
            if (attached == true && draft > 0f) {
                Text(
                    stringResource(R.string.gt_boost_active),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        CatsmokerSlider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = { onLevelChange(draft.toInt()) },
            valueRange = 0f..100f
        )
        if (attached == false) {
            Text(
                stringResource(R.string.gt_boost_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        // Clipping is a fact about the gain, not about the device: warn while the finger is
        // still on the slider, above the level where the limiter starts working audibly.
        if (AudioBoostController.clippingRisk(draft.toInt())) {
            Text(
                stringResource(R.string.gt_boost_clip),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        // Read from the audio system, not guessed, so it names whatever is actually playing.
        if (outputDevice != null) {
            Text(
                stringResource(R.string.gt_boost_output, outputDevice),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 10-band EQ section
        if (boostController != null) {
            EqContent(boostController)
        }
    }
}

/**
 * 10-band ISO EQ controls with presets and per-band sliders.
 * Persists per-output-device profile (bt:<mac>, wired, usb, speaker).
 *
 * Collapsed by default; the Show/Hide header toggle is the single authority for expanding
 * the band sliders. The Custom preset does not force expansion, and dragging a band cannot
 * open the section — the user controls when they see the full EQ.
 * Shows a sleek mini frequency-response curve when collapsed.
 */
@Composable
private fun EqContent(boostController: AudioBoostController) {
    val eqPreset by boostController.eqPreset.collectAsStateWithLifecycle()
    val eqGains by boostController.eqGains.collectAsStateWithLifecycle()

    var showAdvanced by remember { mutableStateOf(false) }

    val expanded = showAdvanced
    // "Active" means the curve is not flat; the card subtitle uses the same gains.
    val eqActive = eqGains.any { it != 0 }

    val bandRowLabel = stringResource(
        if (expanded) R.string.gt_eq_hide_bands else R.string.gt_eq_show_bands
    )
    val chevronAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "eqHeaderChevron"
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Header row: one title, the EQ active badge when the curve is not flat, and a
        // standalone chevron. The output device is already named in the "Playing through"
        // line above the deck, so it is not repeated here. The whole row toggles the sliders;
        // Show/Hide is only the accessibility action label, never visible text in the title.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 4.dp)
                .minimumInteractiveComponentSize()
                .semantics { contentDescription = bandRowLabel },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.gt_eq_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
            if (eqActive) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                ) {
                    Text(
                        stringResource(R.string.gt_eq_active),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer { rotationZ = chevronAngle }
            )
        }

        // Preset selector: the four named presets in one row, never wrapping. Custom is not a
        // chip — moving any band switches to it — and there is no separate reset button.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EqPreset.entries.filter { it != EqPreset.Custom }.forEach { preset ->
                FilterChip(
                    selected = eqPreset == preset,
                    onClick = { boostController.setEqPreset(preset) },
                    label = {
                        Text(
                            preset.displayName,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                )
            }
        }

        // Mini frequency-response curve when collapsed
        AnimatedVisibility(
            visible = !expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            EqMiniCurve(gains = eqGains)
        }

        // 10-band EQ deck (shown when expanded): one row of vertical bands, like a hardware EQ.
        // Ten stacked horizontal sliders were ~1100 dp of scrolling for the same ten values.
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .height(164.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in 0 until AudioBoostController.EQ_BAND_COUNT) {
                    EqBandSlider(
                        bandIndex = i,
                        label = AudioBoostController.eqBandShortLabel(i),
                        gainDb = eqGains[i] / 100f, // stored as centi-dB
                        onGainChange = { gain ->
                            boostController.setEqBand(i, (gain * 100).roundToInt())
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/** Simple point for curve drawing. */
private data class Point(val x: Float, val y: Float)

/**
 * Sleek mini frequency-response curve shown when EQ bands are collapsed.
 * Draws a smooth path through the 10 band gains.
 */
@Composable
private fun EqMiniCurve(gains: IntArray) {
    val frequencies = AudioBoostController.EQ_CENTER_FREQUENCIES
    val minDb = AudioBoostController.MIN_EQ_DB.toFloat()
    val maxDb = AudioBoostController.MAX_EQ_DB.toFloat()

    // Hoisted colors: Material reads are composable-only, the Canvas draw scope is not.
    val curveColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    val tickColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum", fontSize = 8.sp)

    // Calculate points for the curve (x = log frequency, y = normalized gain 0..1)
    val points = frequencies.mapIndexed { i, freq ->
        val gainDb = gains[i] / 100f
        val x = (log10(freq.toDouble()) - log10(frequencies.first().toDouble())) /
                (log10(frequencies.last().toDouble()) - log10(frequencies.first().toDouble()))
        val y = (gainDb - minDb) / (maxDb - minDb)
        Point(x.toFloat(), y)
    }.toList()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
        ) {
            val width = size.width
            val height = size.height
            val centerY = height / 2f
            val scaleY = (height * 0.8f) / (maxDb - minDb)

            // Zero dB reference line
            drawLine(
                color = gridColor,
                start = androidx.compose.ui.geometry.Offset(0f, centerY),
                end = androidx.compose.ui.geometry.Offset(width, centerY),
                strokeWidth = 1.dp.toPx()
            )

            // Frequency tick marks (subtle)
            frequencies.forEachIndexed { i, freq ->
                val x = points[i].x * width
                drawLine(
                    color = tickColor,
                    start = androidx.compose.ui.geometry.Offset(x, centerY - 4.dp.toPx()),
                    end = androidx.compose.ui.geometry.Offset(x, centerY + 4.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Gain curve - smooth path through points
            if (points.size >= 2) {
                val path = androidx.compose.ui.graphics.Path()
                path.moveTo(points[0].x * width, centerY - points[0].y * scaleY * (maxDb - minDb))

                for (i in 1 until points.size) {
                    val prevX = points[i - 1].x * width
                    val prevY = centerY - points[i - 1].y * scaleY * (maxDb - minDb)
                    val currX = points[i].x * width
                    val currY = centerY - points[i].y * scaleY * (maxDb - minDb)

                    // Quadratic bezier for smooth curve
                    val ctrlX = (prevX + currX) / 2f
                    path.quadraticTo(ctrlX, prevY, currX, currY)
                }

                drawPath(
                    path = path,
                    color = curveColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Draw points on the curve
                points.forEach { pt ->
                    val px = pt.x * width
                    val py = centerY - pt.y * scaleY * (maxDb - minDb)
                    drawCircle(
                        color = curveColor,
                        center = androidx.compose.ui.geometry.Offset(px, py),
                        radius = 3.dp.toPx()
                    )
                }
            }
        }

        // Frequency labels sit below the plot, never over the curve (tnum)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            frequencies.forEach { freq ->
                Text(
                    if (freq >= 1000) "${freq / 1000}k" else "${freq}",
                    style = labelStyle,
                    color = labelColor
                )
            }
        }
    }
}

/**
 * One band of the EQ deck: dB readout on top, vertical slider, centre frequency underneath.
 *
 * The band is drawn and dragged vertically in screen space by [VerticalBandSlider] rather than
 * rotating a horizontal [CatsmokerSlider] with `graphicsLayer`. A rotated Material slider still
 * reads pointer x against its unrotated bounds on the device, so a vertical drag stayed at the
 * band's centre x and snapped the gain to 0 dB; the match has to map y to dB directly.
 */
@Composable
private fun EqBandSlider(
    bandIndex: Int,
    label: String,
    gainDb: Float,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    // Local drag state, committed once when the finger lifts: writing the controller on every
    // pixel would rebuild the DynamicsProcessing chain dozens of times per gesture. The sync
    // effect is keyed on the *incoming* gain, so a preset tap (or a profile load) moves the
    // thumb immediately instead of waiting for the next drag; the old effect was keyed on the
    // local draft and never re-ran, which is why preset chips appeared to do nothing.
    var isDragging by remember { mutableStateOf(false) }
    var localGain by remember { mutableFloatStateOf(gainDb) }
    LaunchedEffect(gainDb) {
        if (!isDragging) localGain = gainDb
    }

    val minDb = AudioBoostController.MIN_EQ_DB.toFloat()
    val maxDb = AudioBoostController.MAX_EQ_DB.toFloat()

    val valueStyle = MaterialTheme.typography.labelSmall.copy(
        fontFeatureSettings = "tnum",
        fontSize = 9.sp
    )
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
    val valueColor = if (localGain == 0f) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.primary
    }
    // The deck column is only a few characters wide, so the band reads out its short label while
    // the spoken description keeps the full frequency and the one-decimal gain.
    val spokenBand = AudioBoostController.EQ_CENTER_FREQUENCIES.getOrNull(bandIndex)
        ?.let { stringResource(R.string.gt_eq_center_freq, it) }
        ?: label
    val spokenGain = stringResource(R.string.gt_eq_gain_db, localGain)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .semantics(mergeDescendants = true) {
                contentDescription = "$spokenBand, $spokenGain"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = if (localGain > 0f) "+${localGain.roundToInt()}" else "${localGain.roundToInt()}",
            style = valueStyle,
            color = valueColor,
            maxLines = 1
        )
        VerticalBandSlider(
            value = localGain,
            valueRange = minDb..maxDb,
            onValueChange = {
                isDragging = true
                localGain = it
            },
            onValueChangeFinished = {
                isDragging = false
                onGainChange(localGain)
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
        Text(
            text = label,
            style = labelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            maxLines = 1
        )
    }
}

/**
 * Vertical Material-style slider with its own gesture math: touch y maps linearly from the top
 * (max gain) to the bottom (min gain), and the pointer is consumed so the surrounding scroll
 * column cannot steal a band drag mid-gesture.
 *
 * This is a separate control instead of a rotated [CatsmokerSlider] because `graphicsLayer`
 * rotation does not rotate Material's pointer x, which made every vertical drag land on the
 * horizontal centre (0 dB).
 */
@Composable
private fun VerticalBandSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val minValue = valueRange.start
    val maxValue = valueRange.endInclusive

    Box(
        modifier = modifier
            .pointerInput(minValue, maxValue) {
                val pad = 10.dp.toPx()
                fun valueAt(y: Float): Float {
                    val usable = (size.height - 2f * pad).coerceAtLeast(1f)
                    val fraction = (1f - ((y - pad) / usable)).coerceIn(0f, 1f)
                    return minValue + fraction * (maxValue - minValue)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    currentOnValueChange(valueAt(down.position.y))
                    down.consume()
                    var pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    while (pointer != null && pointer.pressed) {
                        currentOnValueChange(valueAt(pointer.position.y))
                        pointer.consume()
                        pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    }
                    currentOnValueChangeFinished()
                }
            }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange)
                setProgress { target ->
                    currentOnValueChange(target.coerceIn(minValue, maxValue))
                    currentOnValueChangeFinished()
                    true
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 10.dp.toPx()
            val trackWidth = 4.dp.toPx()
            val thumbRadius = 9.dp.toPx()
            val centerX = size.width / 2f
            val top = pad
            val bottom = size.height - pad
            val fraction = ((value - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
            val centerY = bottom - fraction * (bottom - top)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(centerX - trackWidth / 2f, top),
                size = Size(trackWidth, bottom - top),
                cornerRadius = CornerRadius(trackWidth / 2f)
            )
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(centerX - trackWidth / 2f, centerY),
                size = Size(trackWidth, bottom - centerY),
                cornerRadius = CornerRadius(trackWidth / 2f)
            )
            drawCircle(
                color = activeColor,
                radius = thumbRadius,
                center = Offset(centerX, centerY)
            )
        }
    }
}

private val EqPreset.displayName: String
    get() = when (this) {
        EqPreset.Flat -> "Flat"
        EqPreset.Gaming -> "Gaming"
        EqPreset.Bass -> "Bass"
        EqPreset.Vocal -> "Vocal"
        EqPreset.Custom -> "Custom"
    }