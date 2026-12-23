package com.catsmoker.app.screens.editgamefiles.games.pubg

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.catsmoker.app.R
import com.catsmoker.app.screens.editgamefiles.EditGameFilesViewModel
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.SquigglyProgressBar

/**
 * The PUBG save editor: one READ step, then frame-rate, render-quality, render-style and camera
 * chip rows cloned from the GRID editor's ladder rows. The chips stay disabled until a read has
 * succeeded — the editor edits values the file carries, it never assumes defaults — and the APPLY
 * writes through the same pull/backup/patch/push/read-back pipeline as everything else here.
 */
@Composable
internal fun PubgSaveEditorSection(
    uiState: EditGameFilesViewModel.UiState,
    onReadSave: () -> Unit,
    onSaveEditSelected: (String, Int?) -> Unit,
    onApplySaveEdits: () -> Unit,
    onExportSaveEdits: () -> Unit = {}
) {
    val read = uiState.saveRead

    SectionCard {
        Column {
            // The paragraph this card used to open with now lives in the info sheet next to the
            // title, so the card starts at its controls.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CardHeading(
                    stringResource(R.string.gf_save_editor),
                    Modifier.weight(1f)
                )
                InfoButton(
                    InfoTopics.pubgSaveEditor(
                        uiState.configFileLabel ?: stringResource(R.string.gf_save_fallback)
                    ),
                    compact = true
                )
            }
            // Same card for read + apply: the bar shows for either, the spinner only on the tapped button.
            val saveBusy = uiState.busyArea == EditGameFilesViewModel.BusyArea.SAVE_READ ||
                uiState.busyArea == EditGameFilesViewModel.BusyArea.SAVE_APPLY
            if (saveBusy) {
                Spacer(modifier = Modifier.height(8.dp))
                SquigglyProgressBar(progress = null, animate = true, modifier = Modifier.fillMaxWidth())
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (read == null) {
                CatsmokerButton(
                    onClick = onReadSave,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = uiState.busyArea == null,
                    isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.SAVE_READ,
                    loadingLabel = stringResource(R.string.gf_reading)
                ) {
                    Text(stringResource(R.string.gf_read_save))
                }
                return@Column
            }
            uiState.savePatchReport?.let { report ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.gf_last_apply, report),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            CardHeading(stringResource(R.string.gf_frame_rate))
            Spacer(modifier = Modifier.height(6.dp))
            val fpsEditable = PubgSaveSelection.fpsEditable(read)
            if (fpsEditable) {
                ChipFlowRow {
                    PubgSavePatcher.FPS_TIERS.forEach { tier ->
                        val selected = PubgSaveSelection.selectedFps(read, uiState.saveEdits) == tier.fps
                        FilterChip(
                            selected = selected,
                            enabled = !uiState.isLoading,
                            onClick = { onSaveEditSelected(PubgSavePatcher.FIELD_BATTLE_FPS, tier.fps) },
                            label = { Text("${tier.fps} FPS") }
                        )
                    }
                }
                // A stock v4.7.0 save is mismatched (Battle 8 / Lobby 7 / FPS Level 4), so the
                // chip above shows the Battle tier. Say what the file really holds underneath
                // only when the three fields disagree — that is the case where the reading is
                // not obvious from the selected chip.
                val values = PubgSaveSelection.fpsValues(read, uiState.saveEdits)
                if (values.mismatch) {
                    val readout = listOfNotNull(
                        values.battle?.let { "Battle $it" },
                        values.lobby?.let { "Lobby $it" },
                        values.level?.let { "Level $it" }
                    ).joinToString(" · ")
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.gf_file_holds, readout),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    stringResource(R.string.gf_save_field_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            CardHeading(stringResource(R.string.gf_render_quality))
            Spacer(modifier = Modifier.height(6.dp))
            val renderEditable = PubgSaveSelection.renderEditable(read)
            if (renderEditable) {
                ChipFlowRow {
                    PubgSavePatcher.RENDER_TIERS.forEach { tier ->
                        val selected =
                            PubgSaveSelection.selectedRender(read, uiState.saveEdits) == tier.value
                        FilterChip(
                            selected = selected,
                            enabled = !uiState.isLoading,
                            onClick = { onSaveEditSelected(PubgSavePatcher.FIELD_BATTLE_RENDER, tier.value) },
                            label = { Text(tier.label) }
                        )
                    }
                }
            } else {
                Text(
                    stringResource(R.string.gf_save_field_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            CardHeading(stringResource(R.string.gf_render_style))
            Spacer(modifier = Modifier.height(6.dp))
            if (PubgSaveSelection.styleEditable(read)) {
                ChipFlowRow {
                    PubgSavePatcher.STYLE_TIERS.forEach { tier ->
                        val selected =
                            PubgSaveSelection.selectedStyle(read, uiState.saveEdits) == tier.value
                        FilterChip(
                            selected = selected,
                            enabled = !uiState.isLoading,
                            onClick = { onSaveEditSelected(PubgSavePatcher.FIELD_BATTLE_STYLE, tier.value) },
                            label = { Text(tier.label) }
                        )
                    }
                }
            } else {
                Text(
                    stringResource(R.string.gf_save_field_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            CardHeading(stringResource(R.string.gf_camera_view))
            Spacer(modifier = Modifier.height(6.dp))
            // The old group rendered two chips that could never be clicked on saves lacking
            // one of the pair. Explain the omission instead of showing dead controls.
            if (PubgSaveSelection.viewEditable(read)) {
                ChipFlowRow {
                    PubgSavePatcher.VIEW_PRESETS.forEach { preset ->
                        val selected =
                            PubgSaveSelection.selectedView(read, uiState.saveEdits) == preset
                        FilterChip(
                            selected = selected,
                            enabled = !uiState.isLoading,
                            onClick = { onSaveEditSelected(PubgSavePatcher.FIELD_TP_VIEW, preset.tpView) },
                            label = { Text(preset.label) }
                        )
                    }
                }
            } else {
                Text(
                    stringResource(R.string.gf_save_field_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // The other graphics ints the audit of Active.sav / SettingConfig_Slot.sav (v4.7.0)
            // found next to the editable ones. Shown read-only on purpose: their in-game effect was
            // never verified on the reference device, so offering a switch for them would be a
            // control that claims something nobody measured.
            val observed = read.observedSummary()
            if (observed != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.gf_also_holds, observed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (uiState.saveEdits.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.gf_unsaved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 16.dp, bottom = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CatsmokerOutlinedButton(
                    onClick = onReadSave,
                    modifier = Modifier.weight(1f),
                    enabled = uiState.busyArea == null,
                    isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.SAVE_READ,
                    loadingLabel = stringResource(R.string.gf_reading)
                ) {
                    Text(stringResource(R.string.gf_reread))
                }
                CatsmokerButton(
                    onClick = onApplySaveEdits,
                    modifier = Modifier.weight(1f),
                    enabled = uiState.saveEdits.isNotEmpty() && uiState.busyArea == null,
                    isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.SAVE_APPLY,
                    loadingLabel = stringResource(R.string.gf_applying)
                ) {
                    Text(stringResource(R.string.gf_apply))
                }
            }
            // The same patched bytes APPLY would push, written to a document the user picks. It is
            // the only way to see a patched save on a device with no privileged channel, and it
            // never touches the game's own file.
            Spacer(modifier = Modifier.height(8.dp))
            CatsmokerOutlinedButton(
                onClick = onExportSaveEdits,
                modifier = Modifier.fillMaxWidth(),
                enabled = uiState.saveEdits.isNotEmpty() && uiState.busyArea == null,
                isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.EXPORT,
                loadingLabel = stringResource(R.string.gf_working)
            ) {
                Text(stringResource(R.string.gf_export_edited))
            }
        }
    }
}
