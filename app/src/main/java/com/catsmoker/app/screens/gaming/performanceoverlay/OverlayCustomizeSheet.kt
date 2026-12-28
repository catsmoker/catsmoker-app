package com.catsmoker.app.screens.gaming.performanceoverlay

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import com.catsmoker.app.ui.components.BlurredModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.ui.components.BlurredAlertDialog

/**
 * The overlay editor: the one place the readout is customised.
 *
 * ## Why this exists
 *
 * Layout, appearance and graph controls used to sit inside the overlay card, under the metric
 * selector, so the card was a long scroll whose length was mostly settings — the same problem the
 * crosshair card had before its designer sheet. The card now answers "what does this show and how do
 * I change its shape", and everything that changes how it *looks* lives here, one tap away.
 *
 * ## Why tabs
 *
 * Four short tabs (layout, appearance, graphs, position) instead of one 1,500 px column, with the
 * tab row directly under the title. There was a pinned sample of the overlay above the tabs; it was
 * removed because it duplicated the overlay itself — which is the thing being customised, and which
 * updates the moment a control is touched.
 *
 * ## What this does not touch
 *
 * Nothing here starts, stops or restarts the overlay service, and nothing reaches the metrics engine.
 * A write stores the appearance and asks the running service to rebuild its text; the frame-rate
 * history, the position and the measurement providers are untouched, so customising the look never
 * costs a sample.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OverlayCustomizeSheet(
    onDismiss: () -> Unit,
    isRunning: Boolean,
    isMoveMode: Boolean,
    isMoved: Boolean,
    onSetMoveMode: (Boolean) -> Unit,
    onReset: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { OverlayAppearancePrefs(context) }
    // One copy of the appearance for the whole sheet, so two tabs can never disagree about what is
    // currently stored.
    var appearance by remember { mutableStateOf(prefs.read()) }
    var tab by rememberSaveable { mutableStateOf(OverlayCustomizeTab.Layout) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun write(next: OverlayAppearance) {
        appearance = next
        prefs.write(next)
        if (PerformanceOverlayService.isRunning) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PerformanceOverlayService::class.java)
                    .setAction(PerformanceOverlayService.ACTION_REFRESH_METRICS)
            )
        }
    }

    BlurredModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.gt_overlay_customize),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            // The tabs sit directly under the title: the preview that used to fill this space made
            // the sheet open with a sample of the overlay rather than with the controls, and every
            // change is visible in the overlay itself the moment it is made.
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OverlayCustomizeTab.entries.forEach { entry ->
                    val selected = tab == entry
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable { tab = entry },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            stringResource(entry.label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SHEET_BODY_HEIGHT)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp)
            ) {
                when (tab) {
                    OverlayCustomizeTab.Layout -> LayoutTab(appearance, ::write)
                    OverlayCustomizeTab.Appearance -> AppearanceTab(appearance, ::write)
                    OverlayCustomizeTab.Graphs -> GraphsTab(appearance, ::write)
                    OverlayCustomizeTab.Position -> PositionTab(
                        isRunning = isRunning,
                        isMoveMode = isMoveMode,
                        isMoved = isMoved,
                        onSetMoveMode = onSetMoveMode,
                        onReset = onReset
                    )
                }
            }
        }
    }
}

/** The four groups, labelled with the strings the card already used for them. */
private enum class OverlayCustomizeTab(@StringRes val label: Int) {
    Layout(R.string.gt_overlay_style_section),
    Appearance(R.string.gt_overlay_appearance),
    Graphs(R.string.gt_overlay_graphs),
    Position(R.string.gt_overlay_position)
}

/** Four layouts, one chip each, with the sentence that says what the chosen one does. */
@Composable
private fun LayoutTab(appearance: OverlayAppearance, onWrite: (OverlayAppearance) -> Unit) {
    Column {
        ChipFlowRow {
            OverlayStyle.entries.forEach { style ->
                FilterChip(
                    selected = appearance.style == style,
                    onClick = { onWrite(appearance.copy(style = style)) },
                    label = { Text(stringResource(style.labelRes), maxLines = 1) },
                    leadingIcon = if (appearance.style == style) {
                        { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(appearance.style.summaryRes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Text size, spacing, background, outline and the nine colours. */
@Composable
private fun AppearanceTab(appearance: OverlayAppearance, onWrite: (OverlayAppearance) -> Unit) {
    var editing by remember { mutableStateOf<PaletteSlot?>(null) }

    Column {
        OverlaySlider(
            label = stringResource(R.string.gt_overlay_font_size),
            value = appearance.fontSizeSp,
            range = OverlayAppearance.MIN_FONT_SP..OverlayAppearance.MAX_FONT_SP,
            format = { "${it.toInt()}" },
            onChange = { onWrite(appearance.copy(fontSizeSp = it)) }
        )
        OverlaySlider(
            label = stringResource(R.string.gt_overlay_row_spacing),
            value = appearance.rowSpacingDp,
            range = OverlayAppearance.MIN_ROW_SPACING_DP..OverlayAppearance.MAX_ROW_SPACING_DP,
            format = { "${it.toInt()}" },
            onChange = { onWrite(appearance.copy(rowSpacingDp = it)) }
        )
        OverlaySlider(
            label = stringResource(R.string.gt_overlay_bg_opacity),
            value = appearance.backgroundOpacity.toFloat(),
            range = 0f..100f,
            format = { "${it.toInt()}%" },
            // 0 is a legitimate setting: a fully transparent readout over the game.
            onChange = { onWrite(appearance.copy(backgroundOpacity = it.toInt())) }
        )
        SwitchRow(
            label = stringResource(R.string.gt_overlay_text_shadow),
            checked = appearance.textShadow,
            onChange = { onWrite(appearance.copy(textShadow = it)) }
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.gt_overlay_palette),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        ChipFlowRow {
            PaletteSlot.entries.forEach { slot ->
                PaletteChip(
                    label = stringResource(slot.labelRes),
                    color = slot.read(appearance.palette),
                    onClick = { editing = slot }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onWrite(OverlayAppearance()) }) {
                Text(stringResource(R.string.gt_overlay_reset_appearance))
            }
        }
    }

    editing?.let { slot ->
        PaletteDialog(
            slot = slot,
            current = slot.read(appearance.palette),
            onDismiss = { editing = null },
            onPick = { colour ->
                onWrite(appearance.copy(palette = slot.write(appearance.palette, colour)))
                editing = null
            }
        )
    }
}

/** The two history graphs, offered only where they can be drawn. */
@Composable
private fun GraphsTab(appearance: OverlayAppearance, onWrite: (OverlayAppearance) -> Unit) {
    Column {
        if (!appearance.supportsGraphs) {
            // Said rather than hidden: a control that vanishes with no explanation reads as a bug.
            Text(
                stringResource(R.string.gt_overlay_graphs_advanced_only),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }
        SwitchRow(
            label = stringResource(R.string.gt_overlay_graph_fps),
            checked = appearance.fpsGraph,
            onChange = { onWrite(appearance.copy(fpsGraph = it)) }
        )
        SwitchRow(
            label = stringResource(R.string.gt_overlay_graph_frametime),
            checked = appearance.frameTimeGraph,
            onChange = { onWrite(appearance.copy(frameTimeGraph = it)) }
        )
        OverlaySlider(
            label = stringResource(R.string.gt_overlay_graph_size),
            value = appearance.graphWidthDp,
            range = OverlayAppearance.MIN_GRAPH_WIDTH_DP..OverlayAppearance.MAX_GRAPH_WIDTH_DP,
            format = { "${it.toInt()}" },
            onChange = { onWrite(appearance.copy(graphWidthDp = it)) }
        )
        OverlaySlider(
            label = stringResource(R.string.gt_overlay_graph_seconds, appearance.graphSeconds),
            value = appearance.graphSeconds.toFloat(),
            range = OverlayAppearance.MIN_GRAPH_SECONDS.toFloat()..OverlayAppearance.MAX_GRAPH_SECONDS.toFloat(),
            format = { "${it.toInt()}" },
            onChange = { onWrite(appearance.copy(graphSeconds = it.toInt())) }
        )
    }
}

/**
 * Where the readout sits, and how to move it.
 *
 * Move mode turns the overlay into a draggable window that takes the game's taps, so this tab offers
 * the way in *and* out; the card keeps a Done button as well, because the sheet is closed while the
 * user is actually dragging.
 */
@Composable
private fun PositionTab(
    isRunning: Boolean,
    isMoveMode: Boolean,
    isMoved: Boolean,
    onSetMoveMode: (Boolean) -> Unit,
    onReset: () -> Unit
) {
    Column {
        Text(
            when {
                !isRunning -> stringResource(R.string.gt_overlay_off)
                isMoveMode -> stringResource(R.string.gt_overlay_move)
                isMoved -> stringResource(R.string.gt_overlay_moved_hint)
                else -> stringResource(R.string.gt_overlay_default_hint)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isMoveMode) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The label names the state it will move to, not the state it is in.
            if (isMoveMode) {
                CatsmokerButton(
                    onClick = { onSetMoveMode(false) },
                    modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
                ) {
                    Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.gt_overlay_done), maxLines = 1)
                }
            } else {
                CatsmokerOutlinedButton(
                    onClick = { onSetMoveMode(true) },
                    enabled = isRunning,
                    modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
                ) {
                    Icon(Icons.Default.OpenWith, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.gt_overlay_move_btn), maxLines = 1)
                }
            }
            // Offered whenever the readout sits off the default corner, including while the overlay
            // is off — the stored position outlives the overlay and would be reused at the next start.
            CatsmokerOutlinedButton(
                onClick = onReset,
                enabled = isMoved,
                modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
            ) {
                Icon(Icons.Default.FilterCenterFocus, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.gt_overlay_reset), maxLines = 1)
            }
        }
    }
}

/** A compact labelled slider: value on the right, track on its own line. */
@Composable
private fun OverlaySlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(
                format(value),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range.start..range.endInclusive,
            modifier = Modifier.height(24.dp)
        )
    }
}

/**
 * A labelled on/off control.
 *
 * The switch goes through [LabelledSwitch] so TalkBack hears which setting it belongs to; the row
 * around it is tappable as well, which is what makes a 32 dp row usable without aiming at the thumb.
 */
@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 2.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        LabelledSwitch(label = label, checked = checked, onCheckedChange = onChange)
    }
}

/** Which palette entry a colour chip edits. */
private enum class PaletteSlot(@StringRes val labelRes: Int) {
    Labels(R.string.gt_overlay_color_labels),
    Fps(R.string.gt_overlay_color_fps),
    Cpu(R.string.gt_overlay_color_cpu),
    Gpu(R.string.gt_overlay_color_gpu),
    Memory(R.string.gt_overlay_color_memory),
    Thermal(R.string.gt_overlay_color_thermal),
    App(R.string.gt_overlay_color_app),
    Unavailable(R.string.gt_overlay_color_unavailable),
    Graph(R.string.gt_overlay_color_graph);

    fun read(palette: OverlayPalette): Int = when (this) {
        Labels -> palette.label
        Fps -> palette.fps
        Cpu -> palette.cpu
        Gpu -> palette.gpu
        Memory -> palette.memory
        Thermal -> palette.thermal
        App -> palette.app
        Unavailable -> palette.unavailable
        Graph -> palette.graph
    }

    fun write(palette: OverlayPalette, colour: Int): OverlayPalette = when (this) {
        Labels -> palette.copy(label = colour)
        Fps -> palette.copy(fps = colour)
        Cpu -> palette.copy(cpu = colour)
        Gpu -> palette.copy(gpu = colour)
        Memory -> palette.copy(memory = colour)
        Thermal -> palette.copy(thermal = colour)
        App -> palette.copy(app = colour)
        Unavailable -> palette.copy(unavailable = colour)
        Graph -> palette.copy(graph = colour)
    }
}

/** A colour swatch with its category name: the name is the control's accessible label. */
@Composable
private fun PaletteChip(label: String, color: Int, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(color))
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/**
 * The colour choices, as a fixed swatch grid.
 *
 * A free colour wheel was not used on purpose: the overlay sits over unpredictable game imagery, so
 * the useful question is "which of these reads clearly here", and sixteen tested values answer it
 * without a picker that cannot be used mid-match.
 */
@Composable
private fun PaletteDialog(
    slot: PaletteSlot,
    current: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit
) {
    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(slot.labelRes)) },
        text = {
            Column {
                PALETTE_CHOICES.toList().chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { colour ->
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(colour))
                                    .border(
                                        width = if (colour == current) 2.dp else 1.dp,
                                        color = if (colour == current) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onPick(colour) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.gt_overlay_done)) }
        }
    )
}

/** Fixed, contrast-tested swatches: white, limes, ambers, cyans, a magenta and greys. */
private val PALETTE_CHOICES = intArrayOf(
    0xFFFFFFFF.toInt(), 0xFFB2FF59.toInt(), 0xFF69F0AE.toInt(), 0xFF64FFDA.toInt(),
    0xFFFFD54F.toInt(), 0xFFFFB74D.toInt(), 0xFFFF8A65.toInt(), 0xFFFFCC80.toInt(),
    0xFF80D8FF.toInt(), 0xFF82B1FF.toInt(), 0xFFEA80FC.toInt(), 0xFFFF80AB.toInt(),
    0xFFCFD8DC.toInt(), 0xFF9E9E9E.toInt(), 0xFF616161.toInt(), 0xFF000000.toInt()
)

/** One tab's worth of controls, tall enough that a phone never scrolls the tab row away. */
private val SHEET_BODY_HEIGHT = 340.dp

/** Tall enough for a 44 dp touch target at any font scale the system allows. */
private val BUTTON_HEIGHT = 44.dp
