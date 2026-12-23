package com.catsmoker.app.screens.editgamefiles

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.editgamefiles.EditGameFilesViewModel
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.editgamefiles.editor.GameEditorLayout
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgProfilePreview
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSaveEditorSection
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserCustom
import com.catsmoker.app.screens.editgamefiles.model.GameType
import com.catsmoker.app.screens.editgamefiles.storage.PUBG_VARIANTS
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.SquigglyProgressBar
import kotlinx.coroutines.flow.collectLatest

/**
 * The profile-game editor: PROFILE card, CUSTOM FILE UPLOAD card (PUBG only), and the
 * inline SAVE editor (verified GVAS layout only). One implementation shared by the
 * installed path and the "Show anyway" path — the screen never keeps two copies of these
 * sections, so a fix to any of them applies to both.
 */
@Composable
internal fun ProfileGameEditor(
    uiState: EditGameFilesViewModel.UiState,
    onProfileSelected: (Int) -> Unit,
    onGeneratorOptionsChanged: (PubgUserCustom.GeneratorOptions) -> Unit = {},
    onUserSettingsOptionsChanged: (Int, Int) -> Unit = { _, _ -> },
    onApplyProfile: () -> Unit,
    onPreviewProfile: () -> Unit = {},
    onExportProfile: () -> Unit = {},
    onResetSave: () -> Unit,
    onRestoreBackup: () -> Unit,
    onSelectFile: () -> Unit,
    onUploadFile: () -> Unit,
    onUploadTargetSelected: (Int) -> Unit = {},
    onClearSelection: () -> Unit,
    onReadSave: () -> Unit,
    onSaveEditSelected: (String, Int?) -> Unit,
    onApplySaveEdits: () -> Unit,
    onExportSaveEdits: () -> Unit = {}
) {
    val isPubg = uiState.selectedGame in PUBG_VARIANTS
    // PUBG's secondary actions are collapsed by default; the choice survives a rotation.
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    GameEditorLayout {
        SectionCard {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CardHeading(stringResource(R.string.gf_profile_section), Modifier.weight(1f))
                    // PUBG's card is one tap per option: what each option writes, and what the
                    // game rewrote in the measured run, lives behind this control instead of on
                    // the card.
                    if (isPubg) InfoButton(InfoTopics.pubgProfiles, compact = true)
                }
                // Only this card's own jobs light the bar: push / reset / restore /
                // backup-delete. Other cards stay dark while their buttons disable.
                val profileBusy = uiState.busyArea == EditGameFilesViewModel.BusyArea.PROFILE_PUSH ||
                    uiState.busyArea == EditGameFilesViewModel.BusyArea.RESET ||
                    uiState.busyArea == EditGameFilesViewModel.BusyArea.RESTORE ||
                    uiState.busyArea == EditGameFilesViewModel.BusyArea.BACKUP_DELETE
                if (profileBusy) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SquigglyProgressBar(progress = null, animate = true, modifier = Modifier.fillMaxWidth())
                }
                Spacer(modifier = Modifier.height(10.dp))
                // Per-game label IDs from the view model — PUBG has three profiles, Genshin
                // one, New State one — resolved here (not in the ViewModel) so they follow the
                // current language.
                if (isPubg) {
                    // One tap per option, no filenames and no radio chrome: the four profiles are
                    // mutually exclusive, so one chip row is the whole control.
                    ChipFlowRow {
                        uiState.profileLabelResIds.forEachIndexed { index, labelResId ->
                            FilterChip(
                                selected = uiState.selectedProfile == index,
                                onClick = { onProfileSelected(index) },
                                enabled = !uiState.isLoading,
                                label = { Text(stringResource(labelResId)) }
                            )
                        }
                    }
                } else {
                    uiState.profileLabelResIds.forEachIndexed { index, labelResId ->
                        val descriptionRes = uiState.profileDescriptionResIds.getOrNull(index)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onProfileSelected(index) }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = uiState.selectedProfile == index, onClick = { onProfileSelected(index) })
                                Text(stringResource(labelResId), color = MaterialTheme.colorScheme.onSurface)
                            }
                            // What the profile really writes and what it cannot do — shown on the
                            // card rather than implied by the label (Genshin's hardware profile
                            // stays on OpenGL ES / a 60 FPS client cap on Adreno 6xx phones).
                            if (descriptionRes != null) {
                                Text(
                                    text = stringResource(descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 44.dp, end = 4.dp, bottom = 8.dp)
                                )
                            }
                        }
                    }
                }
                // A root-only game (New State) carries the fact inside this actionable card
                // rather than a card of its own: APPLY writes through root and nothing else
                // can reach the file.
                if (uiState.rootOnlyIni) {
                    Text(
                        stringResource(R.string.gf_newstate_need_root),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                CatsmokerButton(
                    onClick = onApplyProfile,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = uiState.busyArea == null,
                    isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.PROFILE_PUSH,
                    loadingLabel = stringResource(R.string.gf_working)
                ) {
                    Text(stringResource(R.string.gf_apply_profile))
                }
                if (isPubg) {
                    // The primary job stays one tap: pick an option, press APPLY. Export, reset and
                    // restore are secondary and sit one tap deeper, so the card no longer reads as
                    // six equally weighted buttons. A busy area forces the group open, because a
                    // running restore or export must stay visible where it was started.
                    val forcedOpen = uiState.busyArea == EditGameFilesViewModel.BusyArea.RESTORE ||
                        uiState.busyArea == EditGameFilesViewModel.BusyArea.BACKUP_DELETE ||
                        uiState.busyArea == EditGameFilesViewModel.BusyArea.RESET ||
                        uiState.busyArea == EditGameFilesViewModel.BusyArea.EXPORT
                    val open = moreOpen || forcedOpen
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { moreOpen = !moreOpen }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.gf_more_actions),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (open) {
                        ExportProfileButton(uiState, onExportProfile)
                        if (uiState.canReset && uiState.configFileLabel != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            ResetFileButton(uiState, onResetSave, uppercaseLabel = false)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        RestoreBackupButton(uiState, onRestoreBackup)
                    }
                } else {
                    // Games with a resettable file only (config's resetFilePath): deleting it lets
                    // the game regenerate from defaults — the revert for every push above.
                    if (uiState.canReset && uiState.configFileLabel != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ResetFileButton(uiState, onResetSave, uppercaseLabel = true)
                    }
                    // Every overwrite above takes a timestamped backup first; this is the way
                    // back to any of them. Available for every game, unlike the reset.
                    Spacer(modifier = Modifier.height(8.dp))
                    RestoreBackupButton(uiState, onRestoreBackup)
                }

            }
        }

        // The generated UserCustom.ini profile is built from the open-source cl-gfx template at
        // push time, so its contents are the user's choice rather than a bundled file. Shown for
        // that profile only: the save profiles patch named ints and have no template to choose.
        if (uiState.showGeneratorOptions) {
            val options = uiState.generatorOptions
            val chipsEnabled = uiState.busyArea == null
            SectionCard {
                Column {
                    CardHeading(stringResource(R.string.gf_gen_section))
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.gf_gen_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    GeneratorChoiceRow(
                        R.string.gf_gen_preset,
                        if (uiState.selectedGame == GameType.PUBG_LITE) GEN_PRESET_LITE else GEN_PRESET,
                        options.preset,
                        chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(preset = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_resolution, GEN_RESOLUTION, options.resolution, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(resolution = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_fps, GEN_FPS, options.fps, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(fps = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_aa, GEN_AA, options.aa, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(aa = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_style, GEN_STYLE, options.style, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(style = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_rendering, GEN_RENDERING, options.rendering, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(rendering = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_shadows, GEN_SHADOWS, options.shadows, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(shadows = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_shadow_distance, GEN_SHADOW_DISTANCE, options.shadowDistance, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(shadowDistance = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_moving_shadows, GEN_MOVING_SHADOWS, options.movingShadows, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(movingShadows = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_particles, GEN_LEVEL, options.particle, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(particle = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_spawn, GEN_LEVEL, options.spawn, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(spawn = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_mesh, GEN_LEVEL, options.mesh, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(mesh = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_foliage, GEN_LEVEL, options.foliage, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(foliage = it)) }
                    GeneratorChoiceRow(
                        R.string.gf_gen_color, GEN_COLOR, options.color, chipsEnabled
                    ) { onGeneratorOptionsChanged(options.copy(color = it)) }
                }
            }
        }

        // The generated UserSettings.ini profile: two dropdowns, matching the upstream cl-gfx
        // SOUND/WATER spinners. Shown for that profile only — it writes a different file from
        // the UserCustom generator above, so the two option sets never appear together.
        if (uiState.showUserSettingsOptions) {
            val chipsEnabled = uiState.busyArea == null
            SectionCard {
                Column {
                    CardHeading(stringResource(R.string.gf_settings_section))
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.gf_settings_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    GeneratorChoiceRow(
                        R.string.gf_settings_sound,
                        GEN_SOUND,
                        uiState.userSettingsSound,
                        chipsEnabled
                    ) { onUserSettingsOptionsChanged(it, uiState.userSettingsWater) }
                    GeneratorChoiceRow(
                        R.string.gf_settings_water,
                        GEN_WATER,
                        uiState.userSettingsWater,
                        chipsEnabled
                    ) { onUserSettingsOptionsChanged(uiState.userSettingsSound, it) }
                }
            }
        }

        if (uiState.canUploadCustom) {
            SectionCard {
                Column {
                    CardHeading(stringResource(R.string.gf_custom_upload))
                    if (uiState.busyArea == EditGameFilesViewModel.BusyArea.CUSTOM_UPLOAD) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SquigglyProgressBar(progress = null, animate = true, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.gf_custom_file_type),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    ChipFlowRow {
                        uiState.uploadTargets.forEachIndexed { index, target ->
                            FilterChip(
                                selected = uiState.selectedUploadTarget == index,
                                onClick = { onUploadTargetSelected(index) },
                                enabled = !uiState.isLoading,
                                label = { Text(stringResource(target.labelRes)) }
                            )
                        }
                    }
                    uiState.uploadDestination?.let { destination ->
                        Spacer(modifier = Modifier.height(2.dp))
                        // One line, ellipsized: the full /storage/... tree ran to three wrapped
                        // lines and pushed both buttons below the fold for a path the reader only
                        // needs to recognise, not read.
                        Text(
                            // The isolate marks keep the Latin path one unit inside an RTL
                            // sentence, so "الوجهة: %1$s" does not reorder its slashes and colons.
                            stringResource(R.string.gf_custom_destination, "\u2066$destination\u2069"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            uiState.selectedFileName?.let { name ->
                                stringResource(R.string.selected_item, name)
                            } ?: stringResource(R.string.selected_item_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CatsmokerOutlinedButton(
                            onClick = onSelectFile,
                            modifier = Modifier.weight(1f),
                            enabled = !uiState.isLoading
                        ) { Text(stringResource(R.string.gf_select)) }
                        CatsmokerButton(
                            onClick = onUploadFile,
                            modifier = Modifier.weight(1f),
                            enabled = !uiState.isLoading && uiState.selectedFileName != null,
                            isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.CUSTOM_UPLOAD,
                            loadingLabel = stringResource(R.string.gf_working)
                        ) {
                            Text(stringResource(R.string.gf_upload))
                        }
                    }
                    if (uiState.selectedFileName != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(
                            onClick = onClearSelection,
                            modifier = Modifier.align(Alignment.End),
                            enabled = !uiState.isLoading
                        ) {
                            Text(stringResource(R.string.gf_clear_selection))
                        }
                    }
                }
            }
        }

        // The inline save editor: read-modify-write of the ints the game's own save
        // carries — the closed-source references' core mechanism, without replacing
        // the file. Only for the game whose layout is verified ([canPatchSave]).
        if (uiState.canPatchSave) {
            PubgSaveEditorSection(
                uiState = uiState,
                onReadSave = onReadSave,
                onSaveEditSelected = onSaveEditSelected,
                onApplySaveEdits = onApplySaveEdits,
                onExportSaveEdits = onExportSaveEdits
            )
        }
    }
}

/** Upstream cl-gfx spinner labels, in the same order as [PubgUserCustom.GeneratorOptions]. */
private val GEN_PRESET = listOf(
    R.string.gf_gen_smooth, R.string.gf_gen_balanced, R.string.gf_gen_hd,
    R.string.gf_gen_hdr, R.string.gf_gen_ultra
)
private val GEN_PRESET_LITE = listOf(
    R.string.gf_gen_smooth, R.string.gf_gen_balanced, R.string.gf_gen_hd
)
private val GEN_RESOLUTION = listOf(
    R.string.gf_gen_res_default, R.string.gf_gen_res_768x432, R.string.gf_gen_res_960x540,
    R.string.gf_gen_res_1024x576, R.string.gf_gen_res_1152x648, R.string.gf_gen_res_1280,
    R.string.gf_gen_res_1366x768, R.string.gf_gen_res_1440, R.string.gf_gen_res_1600x900,
    R.string.gf_gen_res_1920x1080, R.string.gf_gen_res_2160x1080, R.string.gf_gen_res_2560x1440
)
private val GEN_FPS = listOf(
    R.string.gf_gen_fps_30, R.string.gf_gen_fps_40, R.string.gf_gen_fps_60,
    R.string.gf_gen_fps_90, R.string.gf_gen_fps_120
)
private val GEN_AA = listOf(
    R.string.gf_gen_disable, R.string.gf_gen_aa_2x, R.string.gf_gen_aa_4x
)
private val GEN_STYLE = listOf(
    R.string.gf_gen_classic, R.string.gf_gen_colorful, R.string.gf_gen_realistic,
    R.string.gf_gen_soft, R.string.gf_gen_movie
)
private val GEN_RENDERING = listOf(
    R.string.gf_gen_low, R.string.gf_gen_medium, R.string.gf_gen_high
)
private val GEN_SHADOWS = listOf(
    R.string.gf_gen_disable, R.string.gf_gen_low, R.string.gf_gen_medium,
    R.string.gf_gen_high, R.string.gf_gen_ultra, R.string.gf_gen_extreme
)
private val GEN_SHADOW_DISTANCE = listOf(
    R.string.gf_gen_low, R.string.gf_gen_medium, R.string.gf_gen_high,
    R.string.gf_gen_ultra, R.string.gf_gen_extreme
)
private val GEN_MOVING_SHADOWS = listOf(
    R.string.gf_gen_disable, R.string.gf_gen_enable
)
private val GEN_LEVEL = listOf(
    R.string.gf_gen_default, R.string.gf_gen_low, R.string.gf_gen_medium, R.string.gf_gen_high
)
private val GEN_COLOR = listOf(
    R.string.gf_gen_default, R.string.gf_gen_color_32, R.string.gf_gen_color_64
)

/**
 * `UserSettings.ini`'s two spinners. The positions are the upstream cl-gfx ones, whose
 * `Ultra` sound setting collapses onto `High` because the game exposes three values
 * ([com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserSettings.soundQualityCvar]).
 */
private val GEN_SOUND = listOf(
    R.string.gf_gen_default, R.string.gf_gen_low, R.string.gf_gen_high, R.string.gf_gen_ultra
)
private val GEN_WATER = listOf(
    R.string.gf_gen_disable, R.string.gf_gen_enable
)

/**
 * One generator spinner: the upstream label, then every position as a chip. The chip index *is*
 * the [PubgUserCustom.GeneratorOptions] value, so the UI can never disagree with the encoder
 * about what a position means.
 */
@Composable
private fun GeneratorChoiceRow(
    @StringRes labelRes: Int,
    choices: List<Int>,
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {
    Column(modifier = Modifier.padding(top = 10.dp)) {
        Text(
            stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        ChipFlowRow {
            choices.forEachIndexed { index, choiceRes ->
                FilterChip(
                    selected = selected == index,
                    onClick = { onSelect(index) },
                    enabled = enabled,
                    label = { Text(stringResource(choiceRes)) }
                )
            }
        }
    }
}

/**
 * The GAME NOT FOUND card, shown in place of every working section when the probe confirms
 * the game's package is absent. Names the exact package the probe checked (a one-size-fits-all
 * "no PUBG-family package" line once claimed this under Genshin, which never looks at a PUBG
 * package), re-checks on tap for the just-installed case, and offers the store listing.
 * The small secondary "Show anyway" [TextButton] (offered only when [onShowAnyway] is
 * non-null, i.e. the editor is still hidden) reveals the profile editor below this card
 * without pretending the game is installed — the card stays visible either way.
 */
@Composable
internal fun GameNotFoundCard(
    gameName: String,
    packageName: String?,
    onRecheck: () -> Unit,
    onOpenStore: (String) -> Unit,
    onShowAnyway: (() -> Unit)? = null,
    /**
     * True once the user has forced the editor open with SHOW ANYWAY.
     *
     * The full card exists to explain a situation and offer a way out of it. After the override
     * both jobs are done, yet the card stayed at full size above the editor it had just
     * unlocked: measured at 532 px on a 411 dp phone, a third of one swipe, repeating a fact the
     * user had already acted on. The compact form keeps the fact and both actions in two rows.
     */
    compact: Boolean = false
) {
    val isPubg = packageName != null && packageName in PUBG_PACKAGES.values
    if (compact) {
        SectionCard(contentPadding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.gf_game_not_installed, gameName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    if (packageName != null) {
                        Text(
                            // Trimmed rather than reformatted: the separating dash is part of the
                            // translated string and re-cutting it would mean a new resource in
                            // every locale for a punctuation choice.
                            text = stringResource(R.string.gf_package_not_found, packageName).trim(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            // Aligned with the text block above it (16 dp glyph + 8 dp gap), not with the card's
            // edge: two left edges in one card read as a mistake.
            Row(
                modifier = Modifier.padding(start = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = onRecheck) { Text(stringResource(R.string.gf_recheck)) }
                if (packageName != null) {
                    TextButton(onClick = { onOpenStore(packageName) }) {
                        Text(stringResource(R.string.gf_open_play_store), maxLines = if (isPubg) Int.MAX_VALUE else 1)
                    }
                }
            }
        }
        return
    }
    SectionCard {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPubg) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
                CardHeading(
                    text = stringResource(R.string.gf_game_not_found),
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                stringResource(R.string.gf_game_not_installed, gameName) +
                    (if (packageName != null) stringResource(R.string.gf_package_not_found, packageName) else "") +
                    stringResource(R.string.gf_install_run_once),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CatsmokerOutlinedButton(onClick = onRecheck, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.gf_recheck))
                }
                if (packageName != null) {
                    // The store label is longer than RE-CHECK and used to wrap to two lines in an
                    // equal-weight row, leaving the two buttons at different heights.
                    CatsmokerButton(
                        onClick = { onOpenStore(packageName) },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Text(stringResource(R.string.gf_open_play_store), maxLines = if (isPubg) Int.MAX_VALUE else 1)
                    }
                }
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

/**
 * The secondary profile actions, extracted so the PUBG card can place them behind its
 * "More actions" disclosure and every other profile game can keep them inline — one
 * implementation, two placements.
 */
@Composable
private fun ExportProfileButton(
    uiState: EditGameFilesViewModel.UiState,
    onExportProfile: () -> Unit
) {
    // The same bytes APPLY would write, handed to a document the user picks. The game's file is
    // never touched, so this is the honest way to inspect a profile on a device with no
    // privileged channel.
    CatsmokerOutlinedButton(
        onClick = onExportProfile,
        modifier = Modifier.fillMaxWidth(),
        enabled = uiState.busyArea == null,
        isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.EXPORT,
        loadingLabel = stringResource(R.string.gf_working)
    ) {
        Text(stringResource(R.string.gf_export_file))
    }
}

/** Deleting the game's resettable file — the revert for every push above. */
@Composable
private fun ResetFileButton(
    uiState: EditGameFilesViewModel.UiState,
    onResetSave: () -> Unit,
    uppercaseLabel: Boolean
) {
    val label = uiState.configFileLabel ?: return
    CatsmokerOutlinedButton(
        onClick = onResetSave,
        modifier = Modifier.fillMaxWidth(),
        enabled = uiState.busyArea == null,
        isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.RESET,
        loadingLabel = stringResource(R.string.gf_working),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
    ) {
        Text(stringResource(R.string.gf_reset_file, label).let { if (uppercaseLabel) it.uppercase() else it })
    }
}

/** Back to any timestamped backup — available for every game, unlike the reset. */
@Composable
private fun RestoreBackupButton(
    uiState: EditGameFilesViewModel.UiState,
    onRestoreBackup: () -> Unit
) {
    CatsmokerOutlinedButton(
        onClick = onRestoreBackup,
        modifier = Modifier.fillMaxWidth(),
        enabled = uiState.busyArea == null,
        isLoading = uiState.busyArea == EditGameFilesViewModel.BusyArea.RESTORE ||
            uiState.busyArea == EditGameFilesViewModel.BusyArea.BACKUP_DELETE,
        loadingLabel = stringResource(R.string.gf_working)
    ) {
        Text(stringResource(R.string.gf_restore_backup))
    }
}
