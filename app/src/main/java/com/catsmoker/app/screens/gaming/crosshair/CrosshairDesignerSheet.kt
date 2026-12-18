package com.catsmoker.app.screens.gaming.crosshair

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.CatsmokerSlider
import com.catsmoker.app.ui.components.ChipFlowRow
import kotlin.math.roundToInt

/**
 * The crosshair editor: the one place a mark is customised.
 *
 * ## Why tabs rather than one long sheet
 *
 * There are now five groups of controls (shape and measurements, colours, motion, position, saved
 * designs). Stacked in one column they were a 2,000 px scroll inside a bottom sheet, which is the
 * same problem the main card had. Four short tabs with a preview that never scrolls away keep every
 * control one tap from the preview that shows its effect.
 *
 * ## Why the preview is pinned
 *
 * The preview sits above the tabs and outside their scroll container. A slider whose result is
 * scrolled out of view is indistinguishable from a slider that does nothing, and that is the failure
 * mode of every compact editor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CrosshairDesignerSheet(
    onDismiss: () -> Unit,
    isRunning: Boolean = false,
    isMoveMode: Boolean = false,
    isOffCentre: Boolean = false,
    onSetMoveMode: (Boolean) -> Unit = {},
    onRecentre: () -> Unit = {},
    viewModel: CrosshairStyleViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val style = state.style
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by rememberSaveable { mutableStateOf(DesignerTab.Appearance) }
    val defaultDesignName = stringResource(R.string.gt_crosshair_design_default_name)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.gt_crosshair_designer),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            // The preset switcher, across the full width. This header used to lead with an 84 dp
            // dark tile holding a live preview of the mark; the mark is what the sheet's controls
            // edit and what the overlay draws, so the tile was a third rendering of the same thing —
            // and at that size a thin white mark on a near-black tile read as an empty black square.
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.gt_crosshair_preset_title),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                PresetChip(
                    label = stringResource(R.string.gt_crosshair_preset_a),
                    selected = !state.secondaryActive,
                    onClick = { viewModel.switchPreset(secondary = false) }
                )
                Spacer(Modifier.width(8.dp))
                PresetChip(
                    label = stringResource(R.string.gt_crosshair_preset_b),
                    selected = state.secondaryActive,
                    onClick = { viewModel.switchPreset(secondary = true) }
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.gt_crosshair_preset_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                DesignerTab.entries.forEach { entry ->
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
                    DesignerTab.Appearance -> AppearanceTab(style, viewModel)
                    DesignerTab.Motion -> MotionTab(style, viewModel)
                    DesignerTab.Position -> PositionTab(
                        style = style,
                        viewModel = viewModel,
                        isRunning = isRunning,
                        isMoveMode = isMoveMode,
                        isOffCentre = isOffCentre,
                        onSetMoveMode = onSetMoveMode,
                        onRecentre = onRecentre
                    )
                    DesignerTab.Saved -> SavedTab(
                        state = state,
                        style = style,
                        viewModel = viewModel,
                        defaultDesignName = defaultDesignName
                    )
                }
            }
        }
    }
}

private enum class DesignerTab(val label: Int) {
    Appearance(R.string.gt_crosshair_tab_appearance),
    Motion(R.string.gt_crosshair_tab_motion),
    Position(R.string.gt_crosshair_tab_position),
    Saved(R.string.gt_crosshair_tab_saved)
}

/**
 * Shape, measurements, colours and outline — everything that changes what the mark looks like.
 *
 * ## The source is not an appearance property
 *
 * [CrosshairStyle.assetId] says *which* image is drawn; every other field says how it is drawn. The
 * editor used to conflate the two: the size, thickness and gap sliders each wrote `assetId = null`, so
 * nudging the size of an imported PNG silently replaced it with the built-in generated shape. That is
 * the bug this tab is built around — no appearance control writes [CrosshairStyle.assetId], and only
 * an explicit choice of a different source (a shape chip, a Library tile, an import) may change it.
 *
 * ## Why some controls are not shown for images
 *
 * A raster mark has no line thickness and no centre gap, and this painter applies no outline or tint
 * to a bitmap. Showing those controls for an image would be worse than hiding them: they would move
 * and do nothing, which reads as a broken editor. They are hidden while an image is selected, and the
 * shape section says what picking a shape does instead.
 */
@Composable
private fun AppearanceTab(style: CrosshairStyle, viewModel: CrosshairStyleViewModel) {
    Column {
        SourceRow(style)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.gt_crosshair_shape),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        ChipFlowRow {
            CrosshairDesign.entries.forEach { design ->
                FilterChip(
                    selected = !style.isImage && style.design == design,
                    onClick = { viewModel.selectDesign(design) },
                    label = { Text(stringResource(design.label())) }
                )
            }
        }

        if (style.isImage) {
            Text(
                stringResource(R.string.gt_crosshair_generated_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DesignerSlider(
            label = stringResource(R.string.gt_crosshair_size),
            value = style.size,
            range = CrosshairStyle.MIN_SIZE..CrosshairStyle.MAX_SIZE,
            onChange = { viewModel.update(style.copy(size = it), live = false) },
            onCommit = viewModel::commit
        )
        if (!style.isImage) {
            DesignerSlider(
                label = stringResource(R.string.gt_crosshair_thickness),
                value = style.thickness,
                range = CrosshairStyle.MIN_THICKNESS..CrosshairStyle.MAX_THICKNESS,
                onChange = { viewModel.update(style.copy(thickness = it), live = false) },
                onCommit = viewModel::commit
            )
            DesignerSlider(
                label = stringResource(R.string.gt_crosshair_gap),
                value = style.gap,
                range = CrosshairStyle.MIN_GAP..CrosshairStyle.MAX_GAP,
                onChange = { viewModel.update(style.copy(gap = it), live = false) },
                onCommit = viewModel::commit
            )
        }
        DesignerSlider(
            label = stringResource(R.string.gt_crosshair_rotation),
            value = style.rotation,
            range = 0..359,
            onChange = { viewModel.update(style.copy(rotation = it), live = false) },
            onCommit = viewModel::commit
        )
        DesignerSlider(
            label = stringResource(R.string.gt_crosshair_opacity),
            value = style.opacity,
            range = CrosshairStyle.MIN_OPACITY..CrosshairStyle.MAX_OPACITY,
            onChange = { viewModel.update(style.copy(opacity = it), live = false) },
            onCommit = viewModel::commit
        )

        if (style.isImage) {
            // A bitmap keeps its own colours, and the controls that would have no effect on it are
            // not drawn at all.
            Text(
                stringResource(R.string.gt_crosshair_image_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Spacer(Modifier.height(10.dp))
            ColorRow(
                label = stringResource(R.string.gt_crosshair_color_primary),
                selected = style.primaryColor,
                onSelect = { viewModel.update(style.copy(primaryColor = it ?: style.primaryColor)) }
            )
            ColorRow(
                label = stringResource(R.string.gt_crosshair_color_secondary),
                selected = style.secondaryColor,
                onSelect = { viewModel.update(style.copy(secondaryColor = it ?: style.secondaryColor)) }
            )
            ColorRow(
                label = stringResource(R.string.gt_crosshair_color_dot),
                selected = style.centerDotColor,
                onSelect = {
                    viewModel.update(
                        style.copy(centerDotColor = it, twoToneDot = if (it == null) false else style.twoToneDot)
                    )
                }
            )
            if (style.centerDotColor != null) {
                ToggleRow(
                    label = stringResource(R.string.gt_crosshair_two_tone),
                    checked = style.twoToneDot,
                    onChange = { viewModel.update(style.copy(twoToneDot = it)) }
                )
            }
            ToggleRow(
                label = stringResource(R.string.gt_crosshair_outline),
                checked = style.outline,
                onChange = { viewModel.update(style.copy(outline = it)) }
            )
            if (style.outline) {
                ColorRow(
                    label = stringResource(R.string.gt_crosshair_outline_color),
                    selected = style.outlineColor,
                    onSelect = { viewModel.update(style.copy(outlineColor = it ?: style.outlineColor)) }
                )
                DesignerSlider(
                    label = stringResource(R.string.gt_crosshair_outline_thickness),
                    value = style.outlineThickness,
                    range = CrosshairStyle.MIN_OUTLINE..CrosshairStyle.MAX_OUTLINE,
                    onChange = { viewModel.update(style.copy(outlineThickness = it), live = false) },
                    onCommit = viewModel::commit
                )
            }
        }
    }
}

/**
 * Which source the editor is editing: a bundled library image, an imported image, or a generated
 * shape.
 *
 * A label rather than a control: changing the source is the Library's or the shape chips' job. This
 * answers "what am I about to modify?", which is the question the editor could not answer while a
 * size slider was quietly swapping the image out.
 */
@Composable
private fun SourceRow(style: CrosshairStyle) {
    val label = when {
        style.assetId == null -> stringResource(R.string.gt_crosshair_source_generated)
        CrosshairAssets.isImported(style.assetId) -> stringResource(R.string.gt_crosshair_source_imported)
        else -> stringResource(R.string.gt_crosshair_source_library)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.gt_crosshair_source),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun MotionTab(style: CrosshairStyle, viewModel: CrosshairStyleViewModel) {
    Column {
        ChipFlowRow {
            CrosshairEffect.entries.forEach { effect ->
                FilterChip(
                    selected = style.effect == effect,
                    onClick = { viewModel.update(style.copy(effect = effect)) },
                    label = { Text(stringResource(effect.label())) }
                )
            }
        }
        if (style.effect != CrosshairEffect.None) {
            DesignerSlider(
                label = stringResource(R.string.gt_crosshair_effect_speed),
                value = style.effectSpeed,
                range = CrosshairStyle.MIN_SPEED..CrosshairStyle.MAX_SPEED,
                onChange = { viewModel.update(style.copy(effectSpeed = it), live = false) },
                onCommit = viewModel::commit
            )
        }
        Text(
            stringResource(R.string.gt_crosshair_motion_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Position: drag while the overlay is up, or nudge by an exact step. */
@Composable
private fun PositionTab(
    style: CrosshairStyle,
    viewModel: CrosshairStyleViewModel,
    isRunning: Boolean,
    isMoveMode: Boolean,
    isOffCentre: Boolean,
    onSetMoveMode: (Boolean) -> Unit,
    onRecentre: () -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(4) }
    Column {
        Text(
            when {
                !isRunning -> stringResource(R.string.gt_crosshair_off)
                isMoveMode -> stringResource(R.string.gt_crosshair_move)
                isOffCentre -> stringResource(R.string.gt_crosshair_recenter_hint)
                else -> stringResource(R.string.gt_crosshair_centred)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isMoveMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isMoveMode) {
                CatsmokerButton(
                    onClick = { onSetMoveMode(false) },
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.gt_crosshair_done), maxLines = 1)
                }
            } else {
                CatsmokerOutlinedButton(
                    onClick = { onSetMoveMode(true) },
                    enabled = isRunning,
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    Icon(Icons.Default.OpenWith, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.gt_crosshair_move_btn), maxLines = 1)
                }
            }
            CatsmokerOutlinedButton(
                onClick = onRecentre,
                enabled = isOffCentre,
                modifier = Modifier.weight(1f).height(44.dp)
            ) {
                Icon(Icons.Default.FilterCenterFocus, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.gt_crosshair_centre), maxLines = 1)
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.gt_crosshair_nudge_step),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            listOf(1, 4, 12).forEach { option ->
                FilterChip(
                    selected = step == option,
                    onClick = { step = option },
                    label = { Text("$option") },
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NudgeButton(Icons.Default.ArrowBack, R.string.gt_crosshair_nudge_left) {
                viewModel.nudge(-step, 0)
            }
            NudgeButton(Icons.Default.ArrowUpward, R.string.gt_crosshair_nudge_up) {
                viewModel.nudge(0, -step)
            }
            NudgeButton(Icons.Default.ArrowDownward, R.string.gt_crosshair_nudge_down) {
                viewModel.nudge(0, step)
            }
            NudgeButton(Icons.Default.ArrowForward, R.string.gt_crosshair_nudge_right) {
                viewModel.nudge(step, 0)
            }
        }
    }
}

@Composable
private fun NudgeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: Int,
    onClick: () -> Unit
) {
    OutlinedIconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Icon(icon, stringResource(description), modifier = Modifier.size(20.dp))
    }
}

/** Saved designs plus the share/import of a style code. */
@Composable
private fun SavedTab(
    state: CrosshairStyleViewModel.UiState,
    style: CrosshairStyle,
    viewModel: CrosshairStyleViewModel,
    defaultDesignName: String
) {
    var saveName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(CodeDialog.None) }
    var imageToDelete by remember { mutableStateOf<String?>(null) }

    Column {
        if (state.deleteError) {
            Text(
                stringResource(R.string.gt_crosshair_delete_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clickable { viewModel.dismissDeleteError() }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatsmokerOutlinedButton(
                onClick = {
                    // Resets the appearance, not the source: an imported image stays selected and only
                    // its measurements/colours go back to the defaults.
                    viewModel.update(
                        style.copy(
                            design = CrosshairDesign.CrossDot,
                            size = 48,
                            thickness = 4,
                            gap = 8,
                            rotation = 0,
                            outline = false,
                            outlineThickness = 1,
                            opacity = 100,
                            effect = CrosshairEffect.None
                        )
                    )
                },
                modifier = Modifier.weight(1f).height(44.dp)
            ) { Text(stringResource(R.string.gt_crosshair_designer_reset), maxLines = 1) }
            CatsmokerButton(
                onClick = { saving = true },
                modifier = Modifier.weight(1f).height(44.dp)
            ) { Text(stringResource(R.string.gt_crosshair_designer_save), maxLines = 1) }
        }

        if (saving) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = saveName,
                onValueChange = { saveName = it.take(32) },
                label = { Text(stringResource(R.string.gt_crosshair_design_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            CatsmokerButton(
                onClick = {
                    viewModel.saveDesign(saveName.ifBlank { defaultDesignName })
                    saving = false
                    saveName = ""
                },
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) { Text(stringResource(R.string.gt_crosshair_designer_save)) }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { dialog = CodeDialog.Export }) {
                Text(stringResource(R.string.gt_crosshair_share))
            }
            TextButton(onClick = { dialog = CodeDialog.Import }) {
                Text(stringResource(R.string.gt_crosshair_share_paste))
            }
        }

        if (state.imported.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.gt_crosshair_my_images),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            state.imported.forEach { id ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(GalleryBackdrop)
                            .padding(4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CrosshairPreview(
                            style = CrosshairStyle(assetId = id),
                            modifier = Modifier.fillMaxWidth(),
                            animated = false
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        id,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { viewModel.select(id) }) {
                        Text(stringResource(R.string.gt_crosshair_use))
                    }
                    TextButton(onClick = { imageToDelete = id }) {
                        Text(stringResource(R.string.gt_crosshair_delete))
                    }
                }
            }
        }

        if (state.designs.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.gt_crosshair_my_designs),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            state.designs.forEach { preset ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(GalleryBackdrop)
                            .padding(4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CrosshairPreview(style = preset.style, modifier = Modifier.fillMaxWidth(), animated = false)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        preset.name.ifBlank { defaultDesignName },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { viewModel.loadDesign(preset) }) {
                        Text(stringResource(R.string.gt_crosshair_use))
                    }
                    TextButton(onClick = { viewModel.deleteDesign(preset.id) }) {
                        Text(stringResource(R.string.gt_crosshair_delete))
                    }
                }
            }
        }
    }

    when (dialog) {
        CodeDialog.None -> Unit
        CodeDialog.Export -> CrosshairCodeDialog(
            title = stringResource(R.string.gt_crosshair_share_title),
            code = viewModel.shareCode(),
            onDismiss = { dialog = CodeDialog.None }
        )
        CodeDialog.Import -> CrosshairCodeImportDialog(
            onApply = { code -> viewModel.applyCode(code) },
            onDismiss = { dialog = CodeDialog.None }
        )
    }

    imageToDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { imageToDelete = null },
            title = { Text(stringResource(R.string.gt_crosshair_delete)) },
            text = { Text(stringResource(R.string.gt_crosshair_delete_import_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteImport(id)
                    imageToDelete = null
                }) { Text(stringResource(R.string.gt_crosshair_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { imageToDelete = null }) {
                    Text(stringResource(R.string.sys_cancel))
                }
            }
        )
    }
}

private enum class CodeDialog { None, Export, Import }

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        LabelledSwitch(label = label, checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun DesignerSlider(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    onCommit: () -> Unit
) {
    Column(Modifier.padding(vertical = 1.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text("$value", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
        CatsmokerSlider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            onValueChangeFinished = onCommit,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * A row of colour swatches.
 *
 * Presets rather than a picker: a crosshair colour has to read against a game's own palette, and
 * eight high-contrast options cover that with one tap. [onSelect] receives null for the dot row's
 * "follow the mark" swatch.
 */
@Composable
private fun ColorRow(label: String, selected: Int?, onSelect: (Int?) -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        ChipFlowRow {
            if (selected != null) {
                val followLabel = stringResource(R.string.gt_crosshair_color_follow)
                Swatch(color = MaterialTheme.colorScheme.surfaceVariant, selected = false, label = followLabel) {
                    onSelect(null)
                }
            }
            PRESET_COLORS.forEach { color ->
                Swatch(color = Color(color), selected = selected == color, label = null) { onSelect(color) }
            }
        }
    }
}

@Composable
private fun Swatch(color: Color, selected: Boolean, label: String?, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(color)
            .border(if (selected) 3.dp else 1.dp, ring, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label ?: "" }
    )
}

internal fun CrosshairDesign.label(): Int = when (this) {
    CrosshairDesign.Dot -> R.string.gt_crosshair_design_dot
    CrosshairDesign.Cross -> R.string.gt_crosshair_design_cross
    CrosshairDesign.Circle -> R.string.gt_crosshair_design_circle
    CrosshairDesign.CrossDot -> R.string.gt_crosshair_design_cross_dot
    CrosshairDesign.CircleDot -> R.string.gt_crosshair_design_circle_dot
    CrosshairDesign.Chevron -> R.string.gt_crosshair_design_chevron
    CrosshairDesign.Square -> R.string.gt_crosshair_design_square
    CrosshairDesign.X -> R.string.gt_crosshair_design_x
    CrosshairDesign.TripleDot -> R.string.gt_crosshair_design_triple_dot
}

internal fun CrosshairEffect.label(): Int = when (this) {
    CrosshairEffect.None -> R.string.gt_crosshair_effect_none
    CrosshairEffect.Pulse -> R.string.gt_crosshair_effect_pulse
    CrosshairEffect.Breathing -> R.string.gt_crosshair_effect_breathing
    CrosshairEffect.Rainbow -> R.string.gt_crosshair_effect_rainbow
    CrosshairEffect.Glow -> R.string.gt_crosshair_effect_glow
}

/** Shows a style code with a copy action. */
@Composable
internal fun CrosshairCodeDialog(title: String, code: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    stringResource(R.string.gt_crosshair_share_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    code,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(code))
                onDismiss()
            }) { Text(stringResource(R.string.donate_copy)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.sys_cancel)) }
        }
    )
}

/**
 * Accepts a style code.
 *
 * [onApply] returns false for anything that is not a code this build understands, and the dialog says
 * so rather than silently doing nothing. Nothing is applied until the user confirms, so a pasted code
 * is shown as text first.
 */
@Composable
internal fun CrosshairCodeImportDialog(onApply: (String) -> Boolean, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gt_crosshair_share_paste)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(4096); failed = false },
                    label = { Text(stringResource(R.string.gt_crosshair_share_code)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (failed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gt_crosshair_share_invalid),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (onApply(text)) onDismiss() else failed = true },
                enabled = text.isNotBlank()
            ) { Text(stringResource(R.string.gt_crosshair_use)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.sys_cancel)) }
        }
    )
}

/** Eight high-contrast options, all readable over a dark and a light scene. */
private val PRESET_COLORS = intArrayOf(
    0xFFFFFFFF.toInt(),
    0xFF000000.toInt(),
    0xFFFF3B30.toInt(),
    0xFF34C759.toInt(),
    0xFF0A84FF.toInt(),
    0xFFFFD60A.toInt(),
    0xFFFF2D95.toInt(),
    0xFF00E5FF.toInt()
)

/** Fixed body height so switching tabs does not resize the sheet under the user's finger. */
private val SHEET_BODY_HEIGHT = 360.dp
