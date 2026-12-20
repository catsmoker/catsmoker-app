package com.catsmoker.app.screens.editgamefiles

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.catsmoker.app.screens.editgamefiles.editor.DeployBar
import com.catsmoker.app.screens.editgamefiles.editor.DeployHost
import com.catsmoker.app.screens.editgamefiles.editor.LocalDeployHost
import com.catsmoker.app.screens.editgamefiles.games.grid.GridRoute
import com.catsmoker.app.screens.editgamefiles.games.onestate.OneStateRoute
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgExportPlan
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSavePatcher
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUserCustom
import com.catsmoker.app.screens.editgamefiles.games.roblox.RobloxRoute
import com.catsmoker.app.screens.editgamefiles.games.starrail.HsrGraphicsRoute
import com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaConfigRoute
import com.catsmoker.app.screens.editgamefiles.model.GameType
import com.catsmoker.app.screens.editgamefiles.storage.ConfigBackupStore
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.NoticeTone
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.theme.CatsmokerTheme
import kotlinx.coroutines.flow.collectLatest

@Composable
fun EditGameFilesRoute(onBack: () -> Unit) {
    val viewModel: EditGameFilesViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val zarchiverCopied = stringResource(R.string.gf_zarchiver_copied)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.onCustomFilePicked(it) }
    }
    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.onSafPicked(it) }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.onCustomFolderPicked(it) }
    }
    // Stay registered even when an install probe temporarily hides the selected editor.
    val scopedPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        viewModel.completeScopedDocumentPick(it)
    }
    // Detached export: the system picker owns the destination and asks before overwriting, so
    // the app never has to guess whether a name is free.
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PubgExportPlan.MIME_TYPE)
    ) { uri ->
        viewModel.onExportDocumentPicked(uri)
    }
    // Install state is probed when the view model is built, but the user installs and
    // uninstalls games while this screen sits open. Re-probing on every resume keeps the
    // dots honest without a refresh button the user must think about (PermissionScreen's
    // observer, same reason it re-checks its grants there).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.probeInstallStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is EditGameFilesViewModel.EditEvent.Toast -> Toast.makeText(context, event.message, if (event.isLong) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                EditGameFilesViewModel.EditEvent.LaunchFilePicker -> filePicker.launch("*/*")
                EditGameFilesViewModel.EditEvent.LaunchSafPicker -> safPicker.launch(null)
                is EditGameFilesViewModel.EditEvent.LaunchFolderPicker -> folderPicker.launch(event.initialUri)
                is EditGameFilesViewModel.EditEvent.LaunchExportDocument -> exportPicker.launch(event.suggestedName)
                EditGameFilesViewModel.EditEvent.ShowZArchiverDialog -> {
                    Toast.makeText(context, zarchiverCopied, Toast.LENGTH_LONG).show()
                    viewModel.launchZArchiver()
                }
                EditGameFilesViewModel.EditEvent.OpenShizukuApp -> {
                    val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (launch != null) {
                        try {
                            context.startActivity(launch)
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.onb_settings_unavailable, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }
    EditGameFilesScreen(
        uiState = uiState,
        onGameSelected = viewModel::onGameSelected,
        onProfileSelected = viewModel::onProfileSelected,
        onGeneratorOptionsChanged = viewModel::onGeneratorOptionsChanged,
        onUserSettingsOptionsChanged = viewModel::onUserSettingsOptionsChanged,
        onApplyProfile = viewModel::onApplyProfile,
        onPreviewProfile = viewModel::onPreviewProfile,
        onExportProfile = viewModel::onExportProfile,
        onConfirmReplace = viewModel::onConfirmReplace,
        onDismissReplaceConfirm = viewModel::dismissReplaceConfirm,
        onMethodSelected = viewModel::onMethodSelected,
        onDismissChooser = viewModel::dismissMethodChooser,
        onResetSave = viewModel::onResetSave,
        onResetMethodSelected = viewModel::onResetMethodSelected,
        onDismissResetChooser = viewModel::dismissResetChooser,
        onRestoreBackup = viewModel::onRestoreBackup,
        onDismissBackupDialog = viewModel::dismissBackupDialog,
        onBackupChosen = viewModel::onBackupChosen,
        onDismissRestoreChooser = viewModel::dismissRestoreChooser,
        onRestoreMethodSelected = viewModel::onRestoreMethodSelected,
        onDeleteBackup = viewModel::onDeleteBackup,
        onSelectFile = viewModel::onSelectFile,
        onUploadFile = viewModel::onUploadFile,
        onUploadTargetSelected = viewModel::onUploadTargetSelected,
        onClearSelection = viewModel::onClearSelection,
        onReadSave = viewModel::onReadSave,
        onSaveEditSelected = viewModel::onSaveEditSelected,
        onApplySaveEdits = viewModel::onApplySaveEdits,
        onExportSaveEdits = viewModel::onExportEditedSave,
        onRecheckInstalls = viewModel::probeInstallStates,
        onOpenStore = viewModel::openPlayStore,
        onLaunchGame = viewModel::onLaunchGame,
        onShowAnyway = viewModel::onShowEditorAnyway,
        onPickScopedDocument = { game, fileIndex ->
            if (viewModel.beginScopedDocumentPick(game, fileIndex)) scopedPicker.launch(arrayOf("*/*"))
        },
        onScopedDocumentHandled = viewModel::onScopedDocumentHandled,
        onBack = onBack
    )
}
/** Widest the editor column draws before it stops being a reading width. */
private val EditorMaxWidth = 1040.dp

@Composable
fun EditGameFilesScreen(
    uiState: EditGameFilesViewModel.UiState,
    onGameSelected: (GameType) -> Unit,
    onProfileSelected: (Int) -> Unit,
    onGeneratorOptionsChanged: (PubgUserCustom.GeneratorOptions) -> Unit = {},
    onUserSettingsOptionsChanged: (Int, Int) -> Unit = { _, _ -> },
    onApplyProfile: () -> Unit,
    onPreviewProfile: () -> Unit,
    onExportProfile: () -> Unit,
    onConfirmReplace: () -> Unit,
    onDismissReplaceConfirm: () -> Unit,
    onMethodSelected: (Int) -> Unit,
    onDismissChooser: () -> Unit,
    onResetSave: () -> Unit,
    onResetMethodSelected: (Int) -> Unit,
    onDismissResetChooser: () -> Unit,
    onRestoreBackup: () -> Unit,
    onDismissBackupDialog: () -> Unit,
    onBackupChosen: (ConfigBackupStore.Entry) -> Unit,
    onDismissRestoreChooser: () -> Unit,
    onRestoreMethodSelected: (Int) -> Unit,
    onDeleteBackup: (ConfigBackupStore.Entry) -> Unit,
    onSelectFile: () -> Unit,
    onUploadFile: () -> Unit,
    onUploadTargetSelected: (Int) -> Unit = {},
    onClearSelection: () -> Unit,
    onReadSave: () -> Unit = {},
    onSaveEditSelected: (String, Int?) -> Unit = { _, _ -> },
    onApplySaveEdits: () -> Unit = {},
    onExportSaveEdits: () -> Unit = {},
    onRecheckInstalls: () -> Unit = {},
    onOpenStore: (String) -> Unit = {},
    onLaunchGame: () -> Unit,
    onShowAnyway: () -> Unit = {},
    onPickScopedDocument: (GameType, Int) -> Unit = { _, _ -> },
    onScopedDocumentHandled: (EditGameFilesViewModel.ScopedDocument) -> Unit = {},
    onBack: () -> Unit
) {
    // The seam the per-game editors publish their deploy state into: the bar lives here, outside
    // the scroll container, while the state it shows belongs to the editor's own ViewModel.
    val deployHost = remember { DeployHost() }
    ScreenScaffold(
        title = stringResource(R.string.dash_edit_files_title),
        subtitle = stringResource(R.string.gf_edit_files_subtitle),
        onBack = onBack
    ) {
        CompositionLocalProvider(LocalDeployHost provides deployHost) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // Wide windows get the same library rail Gaming Tools uses: the game list is a
            // permanent column instead of a modal that hides the screen, and the workspace
            // beside it stops being a phone strip in the middle of a desktop window.
            val wide = maxWidth >= 792.dp
            @Composable
            fun body(modifier: Modifier, showTrigger: Boolean) {
            // Content scrolls; the deploy bar does not. Keeping them in separate columns is what
            // makes the primary write reachable from any scroll position.
            Column(modifier = modifier.fillMaxSize()) {
            // The scroll owner is also the one that can honour "back to the top" when an editor
            // switches tab, so it publishes that through LocalEditorScrollToTop.
            val editorScroll = rememberScrollState()
            val editorScope = rememberCoroutineScope()
            androidx.compose.runtime.CompositionLocalProvider(
                com.catsmoker.app.screens.editgamefiles.editor.LocalEditorScrollToTop provides {
                    editorScope.launch { editorScroll.animateScrollTo(0) }
                }
            ) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(editorScroll).padding(bottom = 24.dp)
            ) {
            // The warning as one line, not a card: it must be seen, but it does not need a
            // whole surface plus 24dp of spacing above the picker to say two sentences. It is drawn
            // through the shared notice so the severity colour is decided in one place.
            Column(modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) {
                FeaturePurposeNotice(R.string.gf_edit_files_warning, NoticeTone.Critical)
                Spacer(modifier = Modifier.height(6.dp))
                // The line above states the risk. This one states the boundary the risk does not
                // cover: whose file it is and whose rules apply to changing it.
                FeaturePurposeNotice(R.string.notice_game_config, NoticeTone.Limitation)
            }
            SectionCard {
                Column {
                    CardHeading(stringResource(R.string.gf_game_section))
                    Spacer(modifier = Modifier.height(10.dp))
                    GameSelector(
                        selectedGame = uiState.selectedGame,
                        installedGames = uiState.installedGames,
                        onGameSelected = onGameSelected,
                        onLaunchGame = onLaunchGame,
                        isLoading = uiState.isLoading,
                        showTrigger = showTrigger
                    )
                }
            }
            // The host owns install gating for every implementation, including future entries.
            if (uiState.selectedGame != GameType.NONE) {
                Spacer(modifier = Modifier.height(12.dp))
                val definition = fileEngineeringGames.getValue(uiState.selectedGame)
                val gameMissing = uiState.installedGames[uiState.selectedGame] == false
                if (uiState.checkingInstalls) {
                    Text(stringResource(R.string.fe_checking_installation))
                } else if (!showFileEngineeringTools(uiState.selectedGame,
                        uiState.installedGames[uiState.selectedGame], uiState.showEditorAnyway)) {
                    GameNotFoundCard(
                        gameName = uiState.selectedGame.displayName,
                        packageName = definition.storePackage,
                        onRecheck = onRecheckInstalls,
                        onOpenStore = onOpenStore,
                        onShowAnyway = onShowAnyway
                    )
                } else {
                    if (gameMissing) {
                        GameNotFoundCard(
                            gameName = uiState.selectedGame.displayName,
                            packageName = definition.storePackage,
                            onRecheck = onRecheckInstalls,
                            onOpenStore = onOpenStore,
                            // No override button here: we are already past it, so it would be a
                            // button that does nothing visible. The compact form keeps the fact
                            // and both recovery actions next to the editor it unlocks.
                            onShowAnyway = null,
                            compact = uiState.showEditorAnyway
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    when (definition.implementation) {
                    FileEngineeringImplementation.STAR_RAIL -> HsrGraphicsEmbedded()
                    FileEngineeringImplementation.WUTHERING_WAVES -> WuwaConfigEmbedded()
                    FileEngineeringImplementation.GRID_AUTOSPORT -> GridEmbedded()
                    FileEngineeringImplementation.ONESTATE -> OneStateEmbedded()
                    FileEngineeringImplementation.ROBLOX_TEST -> RobloxRoute()
                    FileEngineeringImplementation.SCOPED_CONFIG ->
                        com.catsmoker.app.screens.editgamefiles.editor.AdditionalConfigRoute(
                            game = uiState.selectedGame,
                            document = uiState.scopedDocument,
                            onPickDocument = { onPickScopedDocument(uiState.selectedGame, it) },
                            onDocumentHandled = onScopedDocumentHandled
                        )
                    FileEngineeringImplementation.PROFILE -> ProfileGameEditor(
                        uiState = uiState,
                        onProfileSelected = onProfileSelected,
                        onGeneratorOptionsChanged = onGeneratorOptionsChanged,
                        onUserSettingsOptionsChanged = onUserSettingsOptionsChanged,
                        onApplyProfile = onApplyProfile,
                        onPreviewProfile = onPreviewProfile,
                        onExportProfile = onExportProfile,
                        onResetSave = onResetSave,
                        onRestoreBackup = onRestoreBackup,
                        onSelectFile = onSelectFile,
                        onUploadFile = onUploadFile,
                        onUploadTargetSelected = onUploadTargetSelected,
                        onClearSelection = onClearSelection,
                        onReadSave = onReadSave,
                        onSaveEditSelected = onSaveEditSelected,
                        onApplySaveEdits = onApplySaveEdits,
                        onExportSaveEdits = onExportSaveEdits
                    )
                    }
                }
            }
            }
            }
            DeployBar(deployHost)
            }
            }
            if (!wide) {
                body(Modifier, true)
            } else {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier.width(278.dp).fillMaxHeight()
                            .verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
                    ) {
                        GameLibraryRail(
                            selectedGame = uiState.selectedGame,
                            installedGames = uiState.installedGames,
                            onGameSelected = onGameSelected
                        )
                    }
                    VerticalDivider(Modifier.fillMaxHeight())
                    // The editor column is capped and left-aligned against the rail: a
                    // `SectionCard` spans its parent, so at 1920 dp the same cards Home used to
                    // stretch were ~1590 dp wide here, with every label at the far end of a
                    // mostly empty surface. Capped, the rail stays where the eye learned it and
                    // the form keeps a reading width it was designed at.
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        body(
                            Modifier.widthIn(max = EditorMaxWidth).fillMaxHeight(),
                            false
                        )
                    }
                }
            }
        }
        }
    }
    if (uiState.showMethodChooser) {
        AlertDialog(
            onDismissRequest = onDismissChooser,
            title = { Text(stringResource(R.string.gf_choose_method_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.gf_choose_method_body),
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    MethodOption(stringResource(R.string.gf_method_root), Icons.Default.Terminal) {
                        onMethodSelected(0)
                    }
                    MethodOption(stringResource(R.string.gf_method_shizuku), Icons.Default.Security) {
                        onMethodSelected(1)
                    }
                    MethodOption(stringResource(R.string.gf_method_saf), Icons.Default.FolderOpen) {
                        onMethodSelected(2)
                    }
                    // Hidden when the push must read the file first: a manual copy cannot patch
                    // the save's values or keep the game's own [BackUp DeviceProfile] section.
                    if (!uiState.selectedProfileNeedsExistingFile) {
                        MethodOption(
                            stringResource(R.string.gf_method_zarchiver),
                            Icons.AutoMirrored.Filled.OpenInNew
                        ) { onMethodSelected(3) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissChooser) { Text(stringResource(R.string.gf_cancel)) }
            }
        )
    }
    if (uiState.showReplaceConfirm) {
        val preview = uiState.profilePreview
        AlertDialog(
            onDismissRequest = onDismissReplaceConfirm,
            icon = {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text(stringResource(R.string.gf_replace_title)) },
            text = {
                // The counts come from the preview the user can see behind the dialog; a write
                // that removes settings is the one case where APPLY asks before it proceeds.
                Text(
                    stringResource(
                        R.string.gf_replace_body,
                        preview?.removedEntries ?: 0,
                        preview?.currentEntries ?: 0
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmReplace) {
                    Text(
                        stringResource(R.string.gf_replace_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissReplaceConfirm) {
                    Text(stringResource(R.string.gf_cancel))
                }
            }
        )
    }
    if (uiState.showResetChooser) {
        AlertDialog(
            onDismissRequest = onDismissResetChooser,
            title = { Text(stringResource(R.string.gf_reset_save_title)) },
            text = { Text(stringResource(R.string.gf_reset_save_body, uiState.configFileLabel ?: stringResource(R.string.gf_the_save_file))) },
            confirmButton = {
                Column {
                    TextButton(onClick = { onResetMethodSelected(0) }) { Text(stringResource(R.string.gf_method_root)) }
                    TextButton(onClick = { onResetMethodSelected(1) }) { Text(stringResource(R.string.gf_method_shizuku)) }
                    TextButton(onClick = { onResetMethodSelected(2) }) { Text(stringResource(R.string.gf_method_saf)) }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissResetChooser) { Text(stringResource(R.string.gf_cancel)) }
            }
        )
    }
    if (uiState.showBackupDialog) {
        AlertDialog(
            onDismissRequest = onDismissBackupDialog,
            title = { Text(stringResource(R.string.gf_restore_backup_title)) },
            text = {
                // Newest first — the top row is the state immediately before the last overwrite,
                // which is the one "undo" means. Scrolls: the list grows with every write and
                // can exceed the dialog body in landscape.
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    uiState.backups.forEach { backup ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onBackupChosen(backup) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(backup.formattedTimestamp(), color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    backup.formattedSize(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteBackup(backup) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.gf_delete_backup_desc),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismissBackupDialog) { Text(stringResource(R.string.gf_cancel)) }
            }
        )
    }
    if (uiState.showRestoreChooser) {
        AlertDialog(
            onDismissRequest = onDismissRestoreChooser,
            title = { Text(stringResource(R.string.gf_restore_via_title)) },
            text = { Text(stringResource(R.string.gf_restore_via_body)) },
            confirmButton = {
                Column {
                    TextButton(onClick = { onRestoreMethodSelected(0) }) { Text(stringResource(R.string.gf_method_root)) }
                    // Root-only games (New State) offer just the root path — the other two
                    // channels cannot reach a private data file, and listing them would be a
                    // promise they cannot keep.
                    if (!uiState.rootOnlyIni) {
                        TextButton(onClick = { onRestoreMethodSelected(1) }) { Text(stringResource(R.string.gf_method_shizuku)) }
                        TextButton(onClick = { onRestoreMethodSelected(2) }) { Text(stringResource(R.string.gf_method_saf)) }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRestoreChooser) { Text(stringResource(R.string.gf_cancel)) }
            }
        )
    }
}

@Composable
private fun MethodOption(label: String, icon: ImageVector, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
fun EditGameFilesPreview() {
    CatsmokerTheme {
        EditGameFilesScreen(
            uiState = EditGameFilesViewModel.UiState(
                selectedGame = GameType.PUBG_GLOBAL,
                installedGames = mapOf(GameType.PUBG_GLOBAL to true),
                profileLabelResIds = listOf(R.string.gf_profile_unlock_120, R.string.gf_profile_tablet),
                configFileLabel = "Active.sav",
                canReset = true,
                selectedFileName = "Active.sav",
                canUploadCustom = true,
                canPatchSave = true,
                saveRead = PubgSavePatcher.ReadResult(
                    fields = mapOf(
                        PubgSavePatcher.FIELD_BATTLE_FPS to PubgSavePatcher.FieldOutcome.Value(6),
                        PubgSavePatcher.FIELD_LOBBY_FPS to PubgSavePatcher.FieldOutcome.Value(6),
                        PubgSavePatcher.FIELD_FPS_LEVEL to PubgSavePatcher.FieldOutcome.Value(6),
                        PubgSavePatcher.FIELD_BATTLE_RENDER to PubgSavePatcher.FieldOutcome.Value(1),
                        PubgSavePatcher.FIELD_LOBBY_RENDER to PubgSavePatcher.FieldOutcome.Value(1)
                    ),
                    sizeBytes = 7693,
                    isGvas = true
                ),
                savePatchReport = null
            ),
            onGameSelected = {},
            onProfileSelected = {},
            onApplyProfile = {},
            onPreviewProfile = {},
            onExportProfile = {},
            onConfirmReplace = {},
            onDismissReplaceConfirm = {},
            onMethodSelected = {},
            onDismissChooser = {},
            onResetSave = {},
            onResetMethodSelected = {},
            onDismissResetChooser = {},
            onRestoreBackup = {},
            onDismissBackupDialog = {},
            onBackupChosen = {},
            onDismissRestoreChooser = {},
            onRestoreMethodSelected = {},
            onDeleteBackup = {},
            onSelectFile = {},
            onUploadFile = {},
            onClearSelection = {},
            onReadSave = {},
            onSaveEditSelected = { _, _ -> },
            onApplySaveEdits = {},
            onExportSaveEdits = {},
            onRecheckInstalls = {},
            onOpenStore = {},
            onLaunchGame = {},
            onBack = {}
        )
    }
}
/**
 * The three editor Routes, hosted inside File Engineering instead of reached as screens of
 * their own — one screen per job was the structure the user pushed back on ("too many
 * screens"). Each wrapper is the feature's own Route with `onBack = null`, so the editor
 * renders its content without a second header/back-arrow below this screen's header; every
 * other behaviour (its view model, its event toasts, its pickers) is exactly what the old
 * dedicated screen ran, unchanged.
 *
 * These live in this file rather than the editor packages because the hosting choice is the
 * File Engineering screen's own decision — the editor features stay agnostic about where they
 * are embedded.
 */
/** Honkai: Star Rail's editor, embedded in File Engineering. */
@Composable
internal fun HsrGraphicsEmbedded() {
    HsrGraphicsRoute(onBack = null)
}
/** Wuthering Waves' config generator, embedded in File Engineering. */
@Composable
internal fun WuwaConfigEmbedded() {
    WuwaConfigRoute(onBack = null)
}
/** GRID Autosport's editor, embedded in File Engineering. */
@Composable
internal fun GridEmbedded() {
    GridRoute(onBack = null)
}
/** OneState RP graphics configuration editor, embedded in File Engineering. */
@Composable
internal fun OneStateEmbedded() {
    OneStateRoute(onBack = null)
}
