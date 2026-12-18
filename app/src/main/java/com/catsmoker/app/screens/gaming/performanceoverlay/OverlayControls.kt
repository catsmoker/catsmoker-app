package com.catsmoker.app.screens.gaming.performanceoverlay

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.ChipFlowRow

/**
 * The performance readout's card: what it shows, and the one way into how it looks.
 *
 * ## Why the card is this short
 *
 * It used to hold the metric selector *and* the layout chips, appearance sliders, palette and graph
 * controls — a scroll whose length was mostly settings, with the same problem the crosshair card had
 * before its designer sheet. Everything that changes how the readout looks now lives in
 * [OverlayCustomizeSheet]; the card keeps the two things a user comes here for: which rows are on,
 * and the entry that customises the rest. The current layout is still named on the card, so "what am
 * I showing?" is answered without opening anything.
 *
 * ## Why move mode still puts a button here
 *
 * While move mode is on the overlay takes the game's taps, so the way out has to be on the card the
 * user just came from — the same rule the crosshair card follows. With move mode off this row is not
 * drawn at all.
 *
 * @param environment the device facts the metric selector needs to say which rows it can fill; the
 *   caller passes its own privilege snapshot so the labels follow a Shizuku grant without a restart.
 */
@Composable
fun OverlayCardContent(
    isRunning: Boolean,
    isMoveMode: Boolean,
    environment: MetricEnvironment,
    onSetMoveMode: (Boolean) -> Unit,
    onOpenCustomize: () -> Unit
) {
    val context = LocalContext.current
    // Read on each composition rather than remembered: the editor writes this store, and a cached
    // copy would leave the card naming the layout the user just replaced.
    val style = OverlayAppearancePrefs(context).read().style

    Column {
        OverlayMetricSelector(environment)

        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.gt_overlay_style_section),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                stringResource(style.labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(8.dp))
        // Neutral surface, not accent: this is an entry point among the card's controls, not the
        // card's primary action — the switch in the header already owns that weight. A bare outline
        // was tried first and read as disabled on the card's white surface, so the button carries the
        // same neutral fill the app's chips use.
        CatsmokerOutlinedButton(
            onClick = onOpenCustomize,
            modifier = Modifier.fillMaxWidth().height(BUTTON_HEIGHT),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Icon(Icons.Default.Tune, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.gt_overlay_customize),
                maxLines = 1,
                softWrap = false
            )
        }

        if (isMoveMode) {
            Spacer(Modifier.height(10.dp))
            CatsmokerButton(
                onClick = { onSetMoveMode(false) },
                modifier = Modifier.fillMaxWidth().height(BUTTON_HEIGHT)
            ) {
                Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.gt_overlay_done), maxLines = 1)
            }
        } else if (isRunning) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.gt_overlay_customize_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Which rows the readout shows, as five short chip groups instead of eleven full-width switches.
 *
 * The old list was one 40 dp row per metric — 440 dp of scrolling for a five-line overlay — with
 * every row equally loud whether or not it could be measured. This keeps all eleven metrics (a
 * missing row is indistinguishable from a feature that does not exist) but packs them into flow-
 * wrapping chips, one block per family, each block headed by how many of its rows are on. Two taps
 * at the top set the whole thing: the defaults, everything, or nothing.
 *
 * A row the device cannot measure stays visible and stays *selectable* — turning it on is a
 * preference, not an action — but its chip is dimmed and carries the reason inline, so "needs
 * root/Shizuku" and "this Android version has no such API" never look alike. Toggling sends the
 * service a refresh, which rebuilds only the text lines — the window, its position and the running
 * metrics engine are untouched.
 */
@Composable
private fun OverlayMetricSelector(environment: MetricEnvironment) {
    val context = LocalContext.current
    val prefs = remember { OverlayMetricPrefs(context) }
    var enabled by remember { mutableStateOf(prefs.enabled()) }

    fun apply(selection: Set<OverlayMetric>) {
        prefs.setEnabled(selection)
        enabled = selection
        // The overlay may not be running; in that case the next start reads the same store and the
        // intent is simply not delivered to a service that is absent.
        if (PerformanceOverlayService.isRunning) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PerformanceOverlayService::class.java)
                    .setAction(PerformanceOverlayService.ACTION_REFRESH_METRICS)
            )
        }
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.gt_overlay_metrics),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                stringResource(R.string.gt_overlay_selected_count, enabled.size, OverlayMetric.entries.size),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(8.dp))
        // Wrapping, like the metric chips: three labels plus a wide system font scale do not fit on
        // one phone row, and a clipped "Essential" is worse than a second line.
        ChipFlowRow {
            OverlayMetricPreset.entries.forEach { preset ->
                MetricPresetChip(
                    label = stringResource(preset.labelRes),
                    selected = preset.selection == enabled,
                    onClick = { apply(preset.selection) }
                )
            }
        }

        OverlayMetricGroup.populated.forEach { group ->
            Spacer(modifier = Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(group.labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(
                        R.string.gt_overlay_group_count,
                        group.metrics.count { it in enabled },
                        group.metrics.size
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            ChipFlowRow {
                group.metrics.forEach { metric ->
                    MetricChip(
                        metric = metric,
                        checked = metric in enabled,
                        availability = metric.availability(environment),
                        onCheckedChange = { on -> apply(if (on) enabled + metric else enabled - metric) }
                    )
                }
            }
        }
    }
}

/** One metric as a toggleable chip: label, tick, and the reason when it cannot be measured. */
@Composable
private fun MetricChip(
    metric: OverlayMetric,
    checked: Boolean,
    availability: MetricAvailability,
    onCheckedChange: (Boolean) -> Unit
) {
    val label = stringResource(metric.labelRes)
    val reason = availability.reasonRes?.let { stringResource(it) }
    FilterChip(
        selected = checked,
        onClick = { onCheckedChange(!checked) },
        label = {
            Column {
                Text(label, maxLines = 1)
                // The reason sits inside the chip so it travels with the control it explains: on its
                // own it would flow to a separate line in the wrapping row and lose its subject.
                if (reason != null) {
                    Text(reason, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        // The reason is part of the chip's accessible name, not only of its look: a dimmed chip with
        // no spoken explanation is the same trap as a hidden row.
        modifier = Modifier.semantics {
            contentDescription = if (reason != null) "$label — $reason" else label
        },
        leadingIcon = if (checked) {
            { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
        } else {
            null
        },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = if (reason == null) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            iconColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

/** A preset chip: filled when it describes exactly the current selection. */
@Composable
private fun MetricPresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Tall enough for a 44 dp touch target at any font scale the system allows. */
private val BUTTON_HEIGHT = 44.dp
