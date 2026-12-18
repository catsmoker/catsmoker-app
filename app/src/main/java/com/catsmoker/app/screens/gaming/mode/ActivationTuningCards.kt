package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.screens.gaming.graphics.GameInterventions
import com.catsmoker.app.screens.gaming.mode.PointerSpeed
import com.catsmoker.app.ui.components.CatsmokerSlider
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Next-activation tuning rows, shown as labeled subsections of the Resolution card.
 *
 * Render scale lowers the game's *internal* render resolution (`game_overlay`
 * downscaleFactor); touch speed only changes the pointer speed
 * (`Settings.System.pointer_speed`). Same state, same callbacks and same lock rule
 * as when they lived in [GamingModeCard]: the choice waits for the next activation
 * and never applies mid-session, so the controls lock while Gaming Mode is active or
 * busy, or without root/Shizuku.
 *
 * ## Why these are sliders
 *
 * Each row used to be seven buttons wrapped onto two lines — five values plus Off for the
 * render scale, six steps plus Stock for the touch speed. Two rows of chips is more vertical
 * space than the rest of the card put together, and it makes the reader scan for the value they
 * already know they want. A slider shows the whole range, the current value and the effect of one
 * drag, in two lines instead of four.
 */

/**
 * Render-scale picker for the next Gaming Mode activation: full resolution plus the official
 * downscale steps (0.9 near-lossless down to the 0.7 floor the platform docs recommend).
 *
 * A stored scale that is not one of the offered steps is kept as it is rather than snapped — the
 * readout would otherwise misreport what the next activation will write.
 */
@Composable
internal fun DownscaleRow(
    current: Float?,
    enabled: Boolean,
    onSelect: (Float?) -> Unit
) {
    val steps = GameInterventions.DOWNSCALE_CHOICES.sorted()
    val lowest = steps.firstOrNull() ?: 0.7f
    // The value the slider holds while the feature is off. Kept so turning it back on returns to
    // the scale that was chosen, rather than resetting to a default the user did not pick.
    var remembered by rememberSaveable { mutableFloatStateOf(steps.lastOrNull() ?: 0.9f) }
    val on = current != null
    val shown = (current ?: remembered).coerceIn(lowest, 1f)
    // Drag state, committed on release. Writing the profile and (previously) posting a toast on
    // every `onValueChange` meant a gesture produced dozens of stored values and a queue of
    // messages repeating a number the row already shows.
    var draft by remember(shown, enabled) { mutableFloatStateOf(shown) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.gt_downscale_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            // Off / On, as a pair of chips rather than a switch: it sits beside the value it governs
            // and reads as the same kind of control as the modes above it.
            FilterChip(
                selected = !on,
                onClick = { onSelect(null) },
                enabled = enabled,
                label = { Text(stringResource(R.string.gt_downscale_off), fontSize = 11.sp) }
            )
            Spacer(modifier = Modifier.width(6.dp))
            FilterChip(
                selected = on,
                onClick = {
                    val target = remembered.coerceIn(lowest, 1f)
                    onSelect(target)
                },
                enabled = enabled,
                label = { Text(stringResource(R.string.gt_downscale_on), fontSize = 11.sp) }
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.gt_downscale_sub),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            // Only shown while the feature is on: the Off chip already says "off", and repeating it
            // beside the description was the sort of duplicate the sliders exist to remove.
            if (on) {
                Text(
                    text = formatDownscale(snapDownscale(draft, steps) ?: shown),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        // Disabled while off: a scale nobody is using is not a setting, and the Off chip above is
        // how it is turned back on.
        CatsmokerSlider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = {
                val snapped = snapDownscale(draft, steps) ?: steps.last()
                remembered = snapped
                // One commit per gesture, and only when the value actually moved.
                if (kotlin.math.abs(snapped - shown) > 0.0005f) onSelect(snapped)
            },
            valueRange = lowest..1f,
            enabled = enabled && on,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = formatDownscale(lowest),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.gt_downscale_full),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val active = current
        if (active != null && steps.none { kotlin.math.abs(it - active) < 0.005f }) {
            // A stored value the offered steps cannot express is still what the next activation
            // writes; the readout above must not snap it to something else.
            Text(
                text = stringResource(R.string.gt_downscale_stored, formatDownscale(active)),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Snaps a slider position onto the supported steps.
 *
 * The top of the rail is the shallowest supported step, not "off" — turning the feature off is the
 * Off chip, so the rail never silently disables it mid-drag.
 */
internal fun snapDownscale(value: Float, steps: List<Float>): Float? {
    if (steps.isEmpty()) return null
    return steps.minByOrNull { kotlin.math.abs(it - value) }
}

/** `0.85x` — the same spelling the intervention entry carries. */
internal fun formatDownscale(value: Float): String =
    String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.') + "x"

/** `+2`, `-3` — the sign always shows, so slower and faster never look alike. */
internal fun formatPointerSpeed(speed: Int): String =
    if (speed > 0) "+$speed" else "$speed"

/**
 * Touch-speed picker for the next Gaming Mode activation: stock (untouched) plus symmetric steps
 * each way. Stock is the default because "don't touch it" already is stock.
 *
 * The slider centres on stock. Negative is slower, positive faster, and stock is the middle of the
 * rail — the same orientation as the platform's own pointer-speed setting, so a drag to the left
 * never speeds the pointer up.
 */
@Composable
internal fun PointerSpeedRow(
    current: Int?,
    enabled: Boolean,
    onSelect: (Int?) -> Unit
) {
    val choices = PointerSpeed.CHOICES
    val lowest = choices.min()
    val highest = choices.max()
    var showAll by rememberSaveable { mutableStateOf(false) }
    val stored = current
    // A stored value outside the offered steps is shown and kept, but the rail still spans the
    // offered range, so the thumb position always means a value the user can reproduce.
    val shown = (stored ?: 0).coerceIn(lowest, highest)
    // Same draft/commit split as the render scale above.
    var draft by remember(shown, enabled) { mutableFloatStateOf(shown.toFloat()) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.gt_pointer_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = snapPointerSpeed(draft, choices)?.let { formatPointerSpeed(it) }
                    ?: stringResource(R.string.gt_pointer_stock),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = if (stored == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.gt_pointer_sub),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CatsmokerSlider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = {
                val snapped = snapPointerSpeed(draft, choices)
                if (snapped != stored) onSelect(snapped)
            },
            valueRange = lowest.toFloat()..highest.toFloat(),
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = formatPointerSpeed(lowest) + " " + stringResource(R.string.gt_pointer_slower),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.gt_pointer_faster) + " " + formatPointerSpeed(highest),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { onSelect(null) },
                enabled = enabled && stored != null,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) {
                Text(stringResource(R.string.gt_pointer_back_to_stock), fontSize = 11.sp)
            }
            if (stored != null && !choices.contains(stored)) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.gt_pointer_stored, formatPointerSpeed(stored)),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.weight(1f))
            // Every value the platform accepts, for the cases the six offered steps skip.
            TextButton(
                onClick = { showAll = !showAll },
                enabled = enabled,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) {
                Text(
                    stringResource(
                        if (showAll) R.string.gt_pointer_fewer else R.string.gt_pointer_all
                    ),
                    fontSize = 11.sp
                )
            }
        }
        if (showAll) {
            // -7..+7 is `Settings.System.pointer_speed`'s documented range; 0 is stock.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (-7..7).filter { it != 0 }.forEach { value ->
                    FilterChip(
                        selected = stored == value,
                        onClick = { onSelect(value) },
                        enabled = enabled,
                        label = { Text(formatPointerSpeed(value), fontSize = 10.sp) }
                    )
                }
            }
        }
    }
}

/** Snaps a slider position onto the nearest offered step, or onto stock at 0. */
internal fun snapPointerSpeed(value: Float, choices: List<Int>): Int? {
    val rounded = value.roundToInt()
    if (rounded == 0) return null
    return choices.minByOrNull { kotlin.math.abs(it - rounded) }
}
