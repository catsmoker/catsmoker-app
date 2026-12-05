package com.catsmoker.app.screens.editgamefiles.games.starrail

import androidx.annotation.StringRes
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.screens.editgamefiles.editor.rememberEditorTab
import com.catsmoker.app.screens.editgamefiles.editor.EditorTabSpec
import com.catsmoker.app.R
import com.catsmoker.app.screens.editgamefiles.editor.DeployActions
import com.catsmoker.app.screens.editgamefiles.editor.DeployView
import com.catsmoker.app.screens.editgamefiles.editor.GameEditorLayout
import com.catsmoker.app.screens.editgamefiles.editor.GameEditorSection
import com.catsmoker.app.screens.editgamefiles.editor.HostedDeploy

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.screens.gaming.components.CollapsibleExplainer
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.theme.CatsmokerTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import com.catsmoker.app.ui.components.CatsmokerSlider

/**
 * Honkai: Star Rail graphics editor. Root-only by mechanism — the game's settings live inside
 * its private storage — so the screen renders three visibly different states: loading, a
 * failure card that names the stage (and explains the root requirement when that is the
 * stage), and the editor itself. Cloned from the Edit Game Files screen's shape rather than
 * drawn from blank, per this codebase's convention that a new screen starts from the closest
 * existing one.
 *
 * Hosted two ways: as a destination of its own (non-null [onBack], the header and back arrow
 * are this route's own), or embedded inside File Engineering's game selector (null — no
 * second header below that screen's, whose back arrow is the way out).
 *
 * Card rhythm is the host's: cards carry no vertical padding of their own and the content
 * column spaces its children 12 dp apart, so an embedded editor reads as more sections of
 * the File Engineering screen rather than a different screen pasted below the selector —
 * the per-card `vertical = 8.dp` padding used to read exactly that way. Action buttons are
 * uppercase to match the host's APPLY PROFILE / RESTORE BACKUP idiom.
 */
@Composable
fun HsrGraphicsRoute(onBack: (() -> Unit)? = null) {
    val viewModel: HsrGraphicsViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(viewModel, onBack == null) {
        if (onBack == null) viewModel.onShowEditorAnyway()
        if (!viewModel.uiState.value.loading) viewModel.refresh()
    }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is HsrGraphicsViewModel.HsrEvent.Toast ->
                    Toast.makeText(context, event.message, if (event.isLong) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
        }
    }

    HsrGraphicsScreen(
        uiState = uiState,
        onUpdate = viewModel::updateSettings,
        onUpdatePrefs = viewModel::updatePrefs,
        onApplyPending = viewModel::onApplyPending,
        onRestoreBackup = viewModel::onRestoreBackup,
        onRefresh = viewModel::refresh,
        onUndoSettings = viewModel::undoSettings,
        onRedoSettings = viewModel::redoSettings,
        onUndoPrefs = viewModel::undoPrefs,
        onRedoPrefs = viewModel::redoPrefs,
        onApplyPreset = viewModel::applyGraphicsPreset,
        onShowAnyway = viewModel::onShowEditorAnyway,
        onBack = onBack
    )
}

/**
 * Where a Star Rail preference lives. DISPLAY is the tuning surface (frame rate, render scale and
 * the resolution decoupling), QUALITY the ladder and its presets, PREFS the QoL keys the editor
 * also writes. The flat file format keeps no tabs: it carries a quality tier and a resolution.
 */
private enum class HsrEditorTab(@StringRes val label: Int, val icon: ImageVector) {
    DISPLAY(R.string.gf_tab_display, Icons.Default.Monitor),
    QUALITY(R.string.gf_tab_quality, Icons.Default.Star),
    PREFS(R.string.gf_tab_prefs, Icons.Default.Tune)
}

@Composable
private fun hsrEditorTabs(): List<EditorTabSpec> = HsrEditorTab.entries.map {
    EditorTabSpec(it.name, stringResource(it.label), it.icon)
}

@Composable
fun HsrGraphicsScreen(
    uiState: HsrGraphicsUiState,
    onUpdate: ((HsrGraphicsSettings) -> HsrGraphicsSettings) -> Unit,
    onUpdatePrefs: ((HsrGamePreferences) -> HsrGamePreferences) -> Unit,
    /** Writes every pending working copy in order; this is what the pinned bar calls. */
    onApplyPending: () -> Unit,
    onRestoreBackup: () -> Unit,
    onRefresh: () -> Unit,
    onUndoSettings: () -> Unit,
    onRedoSettings: () -> Unit,
    onUndoPrefs: () -> Unit,
    onRedoPrefs: () -> Unit,
    onApplyPreset: (Int) -> Unit,
    onShowAnyway: () -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    // Restoring replaces the live file with the newest backup, which discards any unsaved edits
    // in either working copy. Ask first instead of letting a mis-tap throw them away silently.
    var showRestoreConfirm by remember { mutableStateOf(false) }

    val content: @Composable () -> Unit = {
        GameEditorLayout(standalone = onBack != null) {
            // The install gate, mirroring the File Engineering screen's own pattern: a
            // confirmed-missing install shows the GAME NOT FOUND failure card with a small
            // secondary "Show anyway" button, and tapping it reveals the existing editor
            // below the card (the ViewModel seeds the working copy with defaults — see
            // onShowEditorAnyway). Other failure stages keep their card with no button, and
            // installed games render the editor exactly as before. Missing is the probe's
            // answer, not the stage: a root-less device reports NO_ROOT for a game that is
            // not there.
            val missingInstall = uiState.gameMissing
            when {
                uiState.loading -> Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }

                uiState.loadFailure != null && onBack != null && (!missingInstall || !uiState.showEditorAnyway) ->
                    HsrLoadFailureCard(
                        uiState.loadFailure,
                        onRefresh,
                        onShowAnyway = if (missingInstall) onShowAnyway else null
                    )

                uiState.settings != null -> {
                    val settings = uiState.settings
                    // Flat format (live HSR ≥4.x): only the sibling subset below is
                    // editable — quality tier + resolution — and applies never invent
                    // the blob. Everything JSON-backed hides instead of writing keys
                    // the game never had.
                    val flat = uiState.flatFormat

                    if (uiState.loadFailure != null && (!missingInstall || onBack != null)) {
                        HsrLoadFailureCard(uiState.loadFailure, onRefresh, onShowAnyway = null)
                    }

                    // Three groups instead of one six-swipe form. The write lives in the pinned
                    // bar, so a preference changed here stays one tap from being applied. The flat
                    // file format keeps no row: it carries a quality tier and a resolution only.
                    val hsrTab = rememberEditorTab(
                        hsrEditorTabs(),
                        HsrEditorTab.DISPLAY.name
                    )
                    if (!flat) hsrTab.row()

                    if (!flat && hsrTab.selected == HsrEditorTab.DISPLAY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_frame_rate))
                        Spacer(modifier = Modifier.height(8.dp))
                        ChipFlowRow {
                            // One option only: the game's highest. Lower choices would write a
                            // new FPS ceiling, which the no-cap rule forbids.
                            FilterChip(
                                selected = settings.fps == HsrGraphicsSettings.MAX_FPS,
                                onClick = {
                                    onUpdate {
                                        it.copy(fps = HsrGraphicsSettings.MAX_FPS, graphicsQuality = 0)
                                    }
                                },
                                label = { Text("${HsrGraphicsSettings.MAX_FPS} FPS") }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.gf_hsr_fps_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    }


                    if (flat || hsrTab.selected == HsrEditorTab.DISPLAY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_render_scale_sync))
                        Spacer(modifier = Modifier.height(12.dp))

                        if (!flat) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.gf_hsr_render_scale), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                            Text("%.2fx".format(settings.renderScale), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                        CatsmokerSlider(
                            value = settings.renderScale.toFloat(),
                            onValueChange = { raw ->
                                onUpdate { it.copy(renderScale = (raw * 100).roundToInt() / 100.0) }
                            },
                            valueRange = 0.5f..2.0f,
                            steps = 29
                        )
                        Text(
                            stringResource(R.string.gf_hsr_render_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.gf_hsr_vsync), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(stringResource(R.string.gf_hsr_vsync_caption), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LabelledSwitch(
                                label = stringResource(R.string.gf_hsr_vsync),
                                checked = settings.enableVSync,
                                onCheckedChange = { checked -> onUpdate { it.copy(enableVSync = checked) } }
                            )
                        }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.gf_hsr_pso), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(stringResource(R.string.gf_hsr_pso_caption), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LabelledSwitch(
                                label = stringResource(R.string.gf_hsr_pso),
                                checked = settings.enablePsoShaderWarmup,
                                onCheckedChange = { checked -> onUpdate { it.copy(enablePsoShaderWarmup = checked) } }
                            )
                        }
                    }
                    }


                    if (!flat && hsrTab.selected == HsrEditorTab.QUALITY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_quality))
                        Spacer(modifier = Modifier.height(4.dp))
                        QualitySlider(stringResource(R.string.gf_hsr_q_resolution), settings.resolutionQuality, qualityNameFor(settings.resolutionQuality)) { v -> onUpdate { it.copy(resolutionQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_shadow), settings.shadowQuality, qualityNameFor(settings.shadowQuality)) { v -> onUpdate { it.copy(shadowQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_light), settings.lightQuality, qualityNameFor(settings.lightQuality)) { v -> onUpdate { it.copy(lightQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_character), settings.characterQuality, qualityNameFor(settings.characterQuality)) { v -> onUpdate { it.copy(characterQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_environment), settings.envDetailQuality, qualityNameFor(settings.envDetailQuality)) { v -> onUpdate { it.copy(envDetailQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_reflection), settings.reflectionQuality, qualityNameFor(settings.reflectionQuality)) { v -> onUpdate { it.copy(reflectionQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_sfx), settings.sfxQuality, sfxQualityNameFor(settings.sfxQuality)) { v -> onUpdate { it.copy(sfxQuality = v) } }
                        QualitySlider(stringResource(R.string.gf_hsr_q_bloom), settings.bloomQuality, qualityNameFor(settings.bloomQuality)) { v -> onUpdate { it.copy(bloomQuality = v) } }
                        Text(
                            stringResource(R.string.gf_hsr_sfx_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    }

                    // Flat format's only quality control: the sibling tier int itself
                    // (0–5, same names as the JSON scale). Resolution presets below stay.
                    if (flat) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_quality))
                        Spacer(modifier = Modifier.height(4.dp))
                        QualitySlider(stringResource(R.string.gf_hsr_q_tier), settings.graphicsQuality, qualityNameFor(settings.graphicsQuality)) { v -> onUpdate { it.copy(graphicsQuality = v) } }
                    }
                    }

                    // One-tap starting points from the community reference (Low…Max): a single
                    // undo step, and every slider below stays adjustable afterwards.
                    // JSON-backed tiers — hidden in flat format, where tiers have no meaning.
                    if (!flat && hsrTab.selected == HsrEditorTab.QUALITY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_hsr_preset_title))
                        Spacer(modifier = Modifier.height(8.dp))
                        ChipFlowRow {
                            HsrGraphicsSettings.GRAPHICS_PRESET_NAMES.forEachIndexed { level, name ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onApplyPreset(level) },
                                    label = { Text(name) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.gf_hsr_preset_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    }


                    // JSON-backed toggles — hidden in flat format with the rest.
                    if (!flat && hsrTab.selected == HsrEditorTab.QUALITY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_hidden_upscaling))
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.gf_hsr_hidden_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.gf_hsr_metalfx), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(stringResource(R.string.gf_hsr_metalfx_caption), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LabelledSwitch(
                                label = stringResource(R.string.gf_hsr_metalfx),
                                checked = settings.enableMetalFXSU,
                                onCheckedChange = { checked -> onUpdate { it.copy(enableMetalFXSU = checked) } }
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.gf_hsr_halfres), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(stringResource(R.string.gf_hsr_halfres_caption), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LabelledSwitch(
                                label = stringResource(R.string.gf_hsr_halfres),
                                checked = settings.enableHalfResTransparent,
                                onCheckedChange = { checked -> onUpdate { it.copy(enableHalfResTransparent = checked) } }
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.gf_hsr_dlss), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(dlssNameFor(settings.dlssQuality), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                            CatsmokerSlider(
                                value = settings.dlssQuality.toFloat(),
                                onValueChange = { raw -> onUpdate { it.copy(dlssQuality = raw.roundToInt()) } },
                                valueRange = 0f..4f,
                                steps = 3
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.gf_hsr_self_shadow), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(selfShadowNameFor(settings.enableSelfShadow), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                            CatsmokerSlider(
                                value = settings.enableSelfShadow.toFloat(),
                                onValueChange = { raw -> onUpdate { it.copy(enableSelfShadow = raw.roundToInt()) } },
                                valueRange = 0f..2f,
                                steps = 1
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.gf_hsr_particle), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                Text(particleTrailNameFor(settings.particleTrailSmoothness), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        CatsmokerSlider(
                            value = settings.particleTrailSmoothness.toFloat(),
                            onValueChange = { raw -> onUpdate { it.copy(particleTrailSmoothness = raw.roundToInt()) } },
                            valueRange = 0f..3f,
                            steps = 2
                        )
                        }
                    }
                    }


                    if (!flat && hsrTab.selected == HsrEditorTab.QUALITY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_anti_aliasing))
                        Spacer(modifier = Modifier.height(8.dp))
                        ChipFlowRow {
                            listOf(0 to stringResource(R.string.gf_off), 1 to "TAA", 2 to "FXAA").forEach { (mode, name) ->
                                FilterChip(
                                    selected = settings.aaMode == mode,
                                    onClick = { onUpdate { it.copy(aaMode = mode) } },
                                    label = { Text(name) }
                                )
                            }
                        }
                    }
                    }


                    if (flat || hsrTab.selected == HsrEditorTab.DISPLAY.name) {
                    SectionCard {
                        CardHeading(stringResource(R.string.gf_res_decoupling))
                        Spacer(modifier = Modifier.height(8.dp))
                        // Five presets in a fixed Row used to clip the last one on narrow
                        // screens, which read as an unexplained mystery control. Wrap instead.
                        ChipFlowRow {
                            listOf("360p", "720p", "1080p", "1440p", "4K").forEach { preset ->
                                FilterChip(
                                    selected = settings.resolutionPreset() == preset,
                                    onClick = {
                                        val dims = HsrGraphicsSettings.resolutionFor(preset)
                                        if (dims != null) {
                                            onUpdate { it.copy(screenWidth = dims.first, screenHeight = dims.second) }
                                        }
                                    },
                                    label = { Text(preset) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.gf_hsr_res_presets_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.gf_hsr_current_res, settings.screenWidth, settings.screenHeight),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    }

                    // Apply, pending state and undo/redo live in the pinned DeployBar once this
                    // editor is embedded (see editor/DeployBar.kt): the card used to sit ~40% of
                    // the way down a 5-swipe form, so a chip changed near the top had to be
                    // scrolled past a whole preferences section before it could be written.
                    // Standalone, the same block still draws inline.
                    // One bar for two working copies. The bar's undo follows the copy the user
                    // touched last (see HsrEditArea) and falls back to the other one when that
                    // copy has nothing left, so a single undo step is never unreachable.
                    val undoPrefs = if (uiState.lastEdited == HsrEditArea.PREFS) {
                        uiState.canUndoPrefs
                    } else {
                        uiState.canUndoPrefs && !uiState.canUndoSettings
                    }
                    val redoPrefs = if (uiState.lastEdited == HsrEditArea.PREFS) {
                        uiState.canRedoPrefs
                    } else {
                        uiState.canRedoPrefs && !uiState.canRedoSettings
                    }
                    HostedDeploy(
                        view = DeployView(
                            applyLabel = stringResource(R.string.gf_apply_to_game),
                            dirty = uiState.settingsDirty || uiState.prefsDirty,
                            busy = uiState.applying || uiState.applyingPrefs,
                            pendingCount = uiState.pendingSettingsCount + uiState.pendingPrefsCount,
                            canUndo = uiState.canUndoSettings || uiState.canUndoPrefs,
                            canRedo = uiState.canRedoSettings || uiState.canRedoPrefs
                        ),
                        actions = DeployActions(
                            apply = onApplyPending,
                            undo = if (undoPrefs) onUndoPrefs else onUndoSettings,
                            redo = if (redoPrefs) onRedoPrefs else onRedoSettings
                        ),
                        inline = {
                            GameEditorSection(stringResource(R.string.gf_deploy)) {
                                CatsmokerButton(
                                    onClick = onApplyPending,
                                    modifier = Modifier.fillMaxWidth(),
                                    // Nothing pending means the only effect of Apply would be
                                    // force-stopping the game to rewrite identical bytes.
                                    enabled = uiState.loadFailure == null &&
                                        !uiState.applying && !uiState.applyingPrefs &&
                                        (uiState.settingsDirty || uiState.prefsDirty),
                                    isLoading = uiState.applying || uiState.applyingPrefs,
                                    loadingLabel = stringResource(R.string.gf_applying)
                                ) {
                                    Text(stringResource(R.string.gf_apply_to_game))
                                }
                                if (!uiState.settingsDirty && !uiState.prefsDirty &&
                                    !uiState.applying && !uiState.applyingPrefs) {
                                    Text(
                                        stringResource(R.string.gf_no_pending_changes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                UndoRedoRow(
                                    canUndo = uiState.canUndoSettings,
                                    canRedo = uiState.canRedoSettings,
                                    dirty = uiState.settingsDirty,
                                    pendingCount = uiState.pendingSettingsCount,
                                    applying = uiState.applying,
                                    onUndo = onUndoSettings,
                                    onRedo = onRedoSettings
                                )
                            }
                        }
                    )

                    // The external-change warning stays in the flow: it is a fact about the file,
                    // not part of the widget that writes it.
                    if (uiState.settingsExternalChanged || uiState.prefsExternalChanged) {
                        Text(
                            stringResource(R.string.gf_hsr_external_changed),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFB74D)
                        )
                    }

                    // Restore keeps its own card: it is the way back from a write, not another way
                    // to write, so it must not move into the bar with the apply button.
                    if (uiState.hasBackup) {
                        GameEditorSection(stringResource(R.string.gf_restore_backup)) {
                            CatsmokerOutlinedButton(
                                onClick = {
                                    if (uiState.settingsDirty || uiState.prefsDirty) {
                                        showRestoreConfirm = true
                                    } else {
                                        onRestoreBackup()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !uiState.applying
                            ) {
                                Text(stringResource(R.string.gf_restore_last_backup))
                            }
                            Text(
                                stringResource(R.string.gf_restore_backup_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // QoL preferences live in keys this flat file never had — writing them
                    // would invent entries, so the whole section stays blob-mode-only.
                    if (!flat && hsrTab.selected == HsrEditorTab.PREFS.name) {
                    uiState.gamePrefs?.let { prefs ->

                        SectionCard {
                            CardHeading(stringResource(R.string.gf_game_prefs))
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.gf_hsr_prefs_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            LanguageDropdown(
                                label = stringResource(R.string.gf_hsr_text_lang),
                                options = HsrGamePreferences.TEXT_LANGUAGES,
                                selected = prefs.textLanguage,
                                onSelect = { code -> onUpdatePrefs { it.copy(textLanguage = code) } }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LanguageDropdown(
                                label = stringResource(R.string.gf_hsr_voice_lang),
                                options = HsrGamePreferences.AUDIO_LANGUAGES,
                                selected = prefs.audioLanguage,
                                onSelect = { code -> onUpdatePrefs { it.copy(audioLanguage = code) } }
                            )

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.gf_hsr_autobattle), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                    Text(
                                        if (prefs.autoBattleOpen != null) stringResource(R.string.gf_hsr_autobattle_known)
                                        else stringResource(R.string.gf_hsr_autobattle_missing),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LabelledSwitch(
                                    label = stringResource(R.string.gf_hsr_autobattle),
                                    checked = prefs.autoBattleOpen == 1,
                                    enabled = prefs.autoBattleOpen != null,
                                    onCheckedChange = { checked -> onUpdatePrefs { it.copy(autoBattleOpen = if (checked) 1 else 0) } }
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.gf_hsr_speedup), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                    Text(
                                        if (prefs.speedUpOpen != null) stringResource(R.string.gf_hsr_speedup_known)
                                        else stringResource(R.string.gf_hsr_speedup_missing),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LabelledSwitch(
                                    label = stringResource(R.string.gf_hsr_speedup),
                                    checked = prefs.speedUpOpen == 1,
                                    enabled = prefs.speedUpOpen != null,
                                    onCheckedChange = { checked -> onUpdatePrefs { it.copy(speedUpOpen = if (checked) 1 else 0) } }
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            if (prefs.videoBlacklist.isNotEmpty()) {
                                CollapsibleExplainer(
                                    title = stringResource(R.string.gf_hsr_skipped_scenes, prefs.videoBlacklist.size),
                                    lines = prefs.videoBlacklist
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            if (prefs.audioBlacklist.isNotEmpty()) {
                                CollapsibleExplainer(
                                    title = stringResource(R.string.gf_hsr_skipped_voice, prefs.audioBlacklist.size),
                                    lines = prefs.audioBlacklist
                                )
                            }

                            uiState.lastPrefsApply?.let { report ->
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(stringResource(R.string.gf_last_apply, report), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }

                        // No second APPLY and no second undo row: the pinned bar writes both
                        // working copies in order and its undo follows whichever copy was edited
                        // last. A page with two apply buttons made the user decide which of their
                        // own pending edits was allowed to land first.
                    }
                    }
                }

                // Defensive: override active but no working copy (seeding is the ViewModel's
                // job and always runs first) — keep the indicator rather than showing nothing.
                uiState.loadFailure != null ->
                    HsrLoadFailureCard(uiState.loadFailure, onRefresh, onShowAnyway = null)
            }
        }
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text(stringResource(R.string.gf_restore_confirm_title)) },
            text = { Text(stringResource(R.string.gf_restore_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        onRestoreBackup()
                    }
                ) { Text(stringResource(R.string.gf_restore_last_backup)) }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) {
                    Text(stringResource(R.string.gf_cancel))
                }
            }
        )
    }

    if (onBack == null) {
        content()
    } else {
        ScreenScaffold(
            title = stringResource(R.string.gf_hsr_standalone_title),
            subtitle = uiState.packageLabel ?: "Honkai: Star Rail",
            onBack = onBack
        ) {
            content()
        }
    }
}

/**
 * Undo/redo buttons plus the dirty line for one working copy.
 *
 * The actions are no-ops when their stack is empty, so the buttons disable on the same
 * condition rather than running an edit that edits nothing. The dirty line reports whether
 * Apply would write anything the device does not already hold, with the pending-change
 * count behind the dots.
 */
@Composable
private fun UndoRedoRow(
    canUndo: Boolean,
    canRedo: Boolean,
    dirty: Boolean,
    pendingCount: Int = 0,
    applying: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CatsmokerOutlinedButton(
            onClick = onUndo,
            modifier = Modifier.weight(1f),
            enabled = canUndo && !applying
        ) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(R.string.gf_undo), fontSize = 12.sp)
        }
        CatsmokerOutlinedButton(
            onClick = onRedo,
            modifier = Modifier.weight(1f),
            enabled = canRedo && !applying
        ) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(R.string.gf_redo), fontSize = 12.sp)
        }
    }
    if (dirty) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.gf_unsaved),
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFFFB74D)
        )
        if (pendingCount > 0) {
            Text(
                text = pluralStringResource(R.plurals.gf_hsr_pending_count, pendingCount, pendingCount),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFFFB74D)
            )
        }
    }
}

@Composable
private fun HsrLoadFailureCard(
    failure: HsrReadResult.Failure,
    onRefresh: () -> Unit,
    onShowAnyway: (() -> Unit)? = null
) {
    // Host-styled failure surface: the File Engineering screen's GAME NOT FOUND card is a
    // SectionCard with a CardHeading (error red for a missing game, primary otherwise),
    // so a load failure here reads as the same kind of thing, not a different component.
    // The small secondary "Show anyway" button is offered only when the caller passes it —
    // callers do so solely for a confirmed-missing install, so other stages keep no button.
    SectionCard {
        Column {
            when (failure.stage) {
                HsrReadResult.Stage.NO_ROOT -> {
                    CardHeading(stringResource(R.string.gf_hsr_root_title))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_hsr_root_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
                HsrReadResult.Stage.GAME_NOT_INSTALLED -> {
                    CardHeading(
                        text = stringResource(R.string.gf_game_not_found),
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_hsr_missing_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
                HsrReadResult.Stage.PREFS_NOT_FOUND -> {
                    CardHeading(stringResource(R.string.gf_hsr_settings_title))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_hsr_settings_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
                HsrReadResult.Stage.READ_FAILED -> {
                    CardHeading(stringResource(R.string.gf_could_not_read_title))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_read_failed_detail, failure.detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
                HsrReadResult.Stage.PARSE_FAILED -> {
                    CardHeading(stringResource(R.string.gf_hsr_format_title))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_hsr_format_body, failure.detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            CatsmokerOutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.gf_retry))
            }
            if (onShowAnyway != null) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = onShowAnyway,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(stringResource(R.string.gf_show_anyway))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageDropdown(
    label: String,
    options: Map<Int, String>,
    selected: Int,
    onSelect: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = options[selected] ?: stringResource(R.string.gf_hsr_unknown_lang),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (code, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        onSelect(code)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}

@Composable
private fun QualitySlider(
    label: String,
    value: Int,
    valueText: String,
    onValueChange: (Int) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
            Text(valueText, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        CatsmokerSlider(
            value = value.toFloat(),
            onValueChange = { raw -> onValueChange(raw.roundToInt()) },
            valueRange = 0f..5f,
            steps = 4
        )
    }
}

/** Localized names for the 0–5 quality steps. Mirrors [HsrGraphicsSettings.qualityName]. */
@Composable
private fun qualityNameFor(quality: Int): String = when (quality) {
    0 -> stringResource(R.string.gf_hsr_q_very_low)
    1 -> stringResource(R.string.gf_hsr_q_low)
    2 -> stringResource(R.string.gf_hsr_q_medium)
    3 -> stringResource(R.string.gf_hsr_q_high)
    4 -> stringResource(R.string.gf_hsr_q_very_high)
    5 -> stringResource(R.string.gf_hsr_q_ultra)
    else -> stringResource(R.string.gf_hsr_q_unknown)
}

/** Localized names for SFX's shifted scale. Mirrors [HsrGraphicsSettings.sfxQualityName]. */
@Composable
private fun sfxQualityNameFor(quality: Int): String = when (quality) {
    0 -> stringResource(R.string.gf_hsr_sfx_invalid)
    1 -> stringResource(R.string.gf_hsr_q_very_low)
    2 -> stringResource(R.string.gf_hsr_q_low)
    3 -> stringResource(R.string.gf_hsr_q_medium)
    4 -> stringResource(R.string.gf_hsr_q_high)
    5 -> stringResource(R.string.gf_hsr_q_very_high)
    else -> stringResource(R.string.gf_hsr_q_unknown)
}

/** Localized DLSS tier names. Mirrors [HsrGraphicsSettings.dlssName]. */
@Composable
private fun dlssNameFor(quality: Int): String = when (quality) {
    0 -> stringResource(R.string.gf_off)
    1 -> stringResource(R.string.gf_hsr_dlss_quality)
    2 -> stringResource(R.string.gf_hsr_dlss_balanced)
    3 -> stringResource(R.string.gf_hsr_dlss_performance)
    4 -> stringResource(R.string.gf_hsr_dlss_ultra)
    else -> stringResource(R.string.gf_off)
}

/** Localized Self Shadow level names. Mirrors [HsrGraphicsSettings.selfShadowName]. */
@Composable
private fun selfShadowNameFor(level: Int): String = when (level) {
    0 -> stringResource(R.string.gf_off)
    1 -> stringResource(R.string.gf_hsr_q_low)
    2 -> stringResource(R.string.gf_hsr_q_high)
    else -> stringResource(R.string.gf_off)
}

/** Localized particle-trail level names. Mirrors [HsrGraphicsSettings.particleTrailName]. */
@Composable
private fun particleTrailNameFor(level: Int): String = when (level) {
    0 -> stringResource(R.string.gf_off)
    1 -> stringResource(R.string.gf_hsr_q_low)
    2 -> stringResource(R.string.gf_hsr_q_medium)
    3 -> stringResource(R.string.gf_hsr_q_high)
    else -> stringResource(R.string.gf_off)
}

@Preview(showBackground = true)
@Composable
private fun HsrGraphicsScreenPreview() {
    CatsmokerTheme {
        HsrGraphicsScreen(
            uiState = HsrGraphicsUiState(
                settings = HsrGraphicsSettings(),
                gamePrefs = HsrGamePreferences(),
                packageName = "com.HoYoverse.hkrpgoversea",
                packageLabel = "Global/SEA",
                prefsPath = "/data_mirror/data_ce/null/0/com.HoYoverse.hkrpgoversea/shared_prefs/com.HoYoverse.hkrpgoversea.v2.playerprefs.xml",
                hasBackup = true
            ),
            onUpdate = {},
            onUpdatePrefs = {},
            onApplyPending = {},
            onRestoreBackup = {},
            onRefresh = {},
            onUndoSettings = {},
            onRedoSettings = {},
            onUndoPrefs = {},
            onRedoPrefs = {},
            onApplyPreset = {},
            onBack = {}
        )
    }
}
