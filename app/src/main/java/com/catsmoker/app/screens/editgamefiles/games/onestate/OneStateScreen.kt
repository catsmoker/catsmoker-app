package com.catsmoker.app.screens.editgamefiles.games.onestate

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.editgamefiles.editor.GameEditorLayout
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSafAccess
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard
import com.google.gson.JsonObject
import kotlinx.coroutines.launch
import com.catsmoker.app.ui.components.BlurredAlertDialog

/**
 * OneState RP graphics configuration editor.
 *
 * Opened two ways, from one body: embedded in File Engineering (`onBack == null`) and as a
 * standalone route. The editing surface is identical, so the only difference here is the
 * frame — [GameEditorLayout] owns the scroll only for the standalone route, because an
 * embedded editor scrolls with the File Engineering screen and must not nest a scrollable
 * inside it (that nesting is what Compose rejects as infinite height constraints).
 *
 * Controls: the two slots the game's "Frame rate limit" row draws (Slot 0 / Slot 1) as tappable
 * cards — the active one is the slot the presets point at, the selected one is where the next
 * write lands — four rate choices (30 / 60 / Uncapped 999 / Custom), an explicit write-channel
 * chooser (Root / Shizuku / SAF) for both Apply and Restore, and the outcome banner. There is no
 * graphics-API control: One State RP v1.5.0 ignores `graphicsApi`. See [OneStateConfigManager]
 * for the file semantics and [OneStateConfigEditor] for the measured numbers.
 */
@Composable
fun OneStateRoute(onBack: (() -> Unit)? = null, onOpenMemoryHooks: (() -> Unit)? = null) {
    val configManager: OneStateConfigManager = hiltViewModel()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val invalidFpsMessage = stringResource(R.string.onestate_invalid_fps)

    var selectedFpsIndex by remember { mutableIntStateOf(1) } // 60 FPS
    // Which slot the next Apply writes into. Synced to the slot the game currently reads, and
    // moved by tapping the other slot card.
    var editSlot by remember { mutableIntStateOf(OneStateConfigEditor.DEFAULT_SLOT) }
    var customFpsText by remember { mutableStateOf("") }
    var readState by remember { mutableStateOf<OneStateConfigManager.ConfigReadResult?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var lastMessage by remember { mutableStateOf<String?>(null) }
    var lastSucceeded by remember { mutableStateOf(true) }
    var fpsInputError by remember { mutableStateOf<String?>(null) }
    var showInfoDialog by remember { mutableStateOf(false) }
    // Which action the method chooser is answering, and which action a SAF folder pick continues.
    var methodChoiceFor by remember { mutableStateOf<MethodAction?>(null) }
    var pendingSafAction by remember { mutableStateOf<MethodAction?>(null) }

    val customFpsIndex = remember {
        OneStateConfigManager.FPS_OPTIONS.indexOfFirst { it.value < 0 }
    }
    val shizuku by configManager.shizukuAccess.collectAsStateWithLifecycle()

    // What the file holds right now: the slot rates and the slot the presets point at.
    val loadedSnapshot = (readState as? OneStateConfigManager.ConfigReadResult.Loaded)
        ?.let { OneStateConfigEditor.snapshot(it.config) }
    val activeSlot = loadedSnapshot?.selectedIndex

    // A fresh read lands on the slot the game is actually reading, so the first edit goes where
    // the in-game highlight already is. Tapping a card moves it afterwards.
    LaunchedEffect(activeSlot) {
        if (activeSlot != null && activeSlot in OneStateConfigEditor.SLOT_RANGE) editSlot = activeSlot
    }

    // Selecting a slot also picks up the rate that slot already holds, so applying without
    // touching the chips cannot silently overwrite a number the user did not look at.
    fun selectSlot(slot: Int) {
        editSlot = slot
        fpsInputError = null
        val rate = loadedSnapshot?.targetFrameRate?.getOrNull(slot) ?: return
        val optionIndex = OneStateConfigManager.FPS_OPTIONS.indexOfFirst { it.value == rate }
        if (optionIndex >= 0) {
            selectedFpsIndex = optionIndex
            customFpsText = ""
        } else {
            selectedFpsIndex = customFpsIndex
            customFpsText = rate.toString()
        }
    }

    // Reads the file again and republishes the outcome. Used on entry, on resume, on a grant,
    // and after a write. The result (not a boolean) is what lets the card say whether access
    // or the file itself is missing.
    suspend fun refreshConfig() {
        isLoading = true
        readState = configManager.readConfigWithPreferred()
        isLoading = false
    }

    LaunchedEffect(Unit) { refreshConfig() }

    // A grant made in the Shizuku app lands while this screen is open; reload when it does.
    LaunchedEffect(shizuku.canExecute) {
        if (shizuku.canExecute) refreshConfig()
    }

    // Returning from the Shizuku or root manager must not require re-entering the editor.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launch { refreshConfig() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun runApply(method: OneStateConfigManager.AccessMethod) {
        val option = OneStateConfigManager.FPS_OPTIONS.getOrNull(selectedFpsIndex)
        val targetFps = when {
            option == null -> null
            option.value > 0 -> option.value
            else -> customFpsText.trim().toIntOrNull()
                ?.takeIf { it in OneStateConfigEditor.FPS_RANGE }
        }
        if (targetFps == null) {
            fpsInputError = invalidFpsMessage
            return
        }
        fpsInputError = null
        scope.launch {
            isLoading = true
            val result = configManager.applyConfig(targetFps, editSlot, method)
            lastMessage = result.message
            lastSucceeded = result.success
            if (result.success) refreshConfig()
            isLoading = false
        }
    }

    fun runRestore(method: OneStateConfigManager.AccessMethod) {
        scope.launch {
            isLoading = true
            val result = configManager.restoreLatestBackup(method)
            lastMessage = result.message
            lastSucceeded = result.success
            if (result.success) refreshConfig()
            isLoading = false
        }
    }

    fun startWithMethod(action: MethodAction) {
        methodChoiceFor = null
        if (action == MethodAction.APPLY) {
            // Validate the typed rate before asking for a channel: a bad number must not read
            // as a channel problem.
            val option = OneStateConfigManager.FPS_OPTIONS.getOrNull(selectedFpsIndex)
            if (option != null && option.value < 0 &&
                customFpsText.trim().toIntOrNull()?.let { it in OneStateConfigEditor.FPS_RANGE } != true
            ) {
                fpsInputError = invalidFpsMessage
                return
            }
        }
        methodChoiceFor = action
    }

    // The SAF folder picker: the grant is what makes later SAF writes possible without a
    // privileged shell, so it is taken persistable and verified before use.
    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            configManager.setSafTreeUri(uri)
            val pending = pendingSafAction
            pendingSafAction = null
            scope.launch {
                refreshConfig()
                if (pending != null && configManager.safGrantAlive()) {
                    if (pending == MethodAction.APPLY) runApply(OneStateConfigManager.AccessMethod.SAF)
                    else runRestore(OneStateConfigManager.AccessMethod.SAF)
                }
            }
        } else {
            pendingSafAction = null
        }
    }

    fun chooseMethod(method: OneStateConfigManager.AccessMethod) {
        val action = methodChoiceFor ?: return
        methodChoiceFor = null
        if (method == OneStateConfigManager.AccessMethod.SAF && !configManager.safGrantAlive()) {
            // No live grant yet: ask for the folder once, then continue the same action.
            pendingSafAction = action
            safPicker.launch(PubgSafAccess.initialFolderUri(OneStateConfigManager.PACKAGE, Build.VERSION.SDK_INT))
            return
        }
        if (action == MethodAction.APPLY) runApply(method) else runRestore(method)
    }

    val body: @Composable ColumnScope.() -> Unit = {
        // Cross-link to the RAM side: this editor writes the on-disk rate ladder the game reads
        // (30/60 in the save file). The 120 FPS cap lift is a memory hook and lives in
        // Spoofing & Hooks, so the two are named together and never sold as one feature.
        if (onOpenMemoryHooks != null) {
            SectionCard {
                Text(
                    stringResource(R.string.onestate_hooks_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenMemoryHooks) {
                    Text(stringResource(R.string.onestate_hooks_open))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
        // 1. Read-back. The header carries the only caveat trigger on the page.
        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CardHeading(stringResource(R.string.onestate_current_config))
                IconButton(
                    onClick = { showInfoDialog = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = stringResource(R.string.onestate_info_action),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            val state = readState
            if (isLoading && state == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.onestate_reading_config),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                when (state) {
                    is OneStateConfigManager.ConfigReadResult.Loaded -> OneStateSlotCards(
                        config = state.config,
                        editSlot = editSlot,
                        onSelectSlot = { slot -> selectSlot(slot) },
                    )

                    is OneStateConfigManager.ConfigReadResult.PermissionRequired -> OneStatePrivilegeNotice(
                        reason = state.reason,
                        isLoading = isLoading,
                        onGrantShizuku = {
                            scope.launch {
                                isLoading = true
                                configManager.requestShizukuPermission()
                                refreshConfig()
                            }
                        },
                        onRetry = { scope.launch { refreshConfig() } }
                    )

                    OneStateConfigManager.ConfigReadResult.ConfigNotFound -> OneStateRetryNotice(
                        message = stringResource(R.string.onestate_config_not_found),
                        isLoading = isLoading,
                        onRetry = { scope.launch { refreshConfig() } }
                    )

                    is OneStateConfigManager.ConfigReadResult.Error -> OneStateRetryNotice(
                        message = stringResource(R.string.onestate_read_failed, state.detail),
                        isLoading = isLoading,
                        onRetry = { scope.launch { refreshConfig() } }
                    )

                    null -> Text(
                        stringResource(R.string.onestate_reading_config),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 2. FPS target: four choices, plus the validated custom field. The slot named under the
        // heading is the one the Apply button writes into.
        SectionCard {
            CardHeading(stringResource(R.string.onestate_fps_target))
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (editSlot == 0) R.string.onestate_metric_slot_zero
                    else R.string.onestate_metric_slot_one
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            ChipFlowRow {
                OneStateConfigManager.FPS_OPTIONS.forEachIndexed { index, option ->
                    FilterChip(
                        selected = selectedFpsIndex == index,
                        enabled = !isLoading,
                        onClick = {
                            selectedFpsIndex = index
                            if (option.value > 0) {
                                customFpsText = ""
                                fpsInputError = null
                            }
                        },
                        label = { Text(stringResource(option.labelRes)) }
                    )
                }
            }

            if (selectedFpsIndex == customFpsIndex) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customFpsText,
                    onValueChange = { customFpsText = it },
                    label = { Text(stringResource(R.string.onestate_fps_custom_label)) },
                    placeholder = { Text(stringResource(R.string.onestate_fps_example)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    isError = fpsInputError != null,
                    supportingText = {
                        if (fpsInputError != null) {
                            Text(
                                fpsInputError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // 3. Actions, with the outcome of the last one directly underneath.
        SectionCard {
            CardHeading(stringResource(R.string.onestate_actions))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { startWithMethod(MethodAction.APPLY) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = !isLoading && readState is OneStateConfigManager.ConfigReadResult.Loaded,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (isLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                stringResource(R.string.onestate_applying),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    } else {
                        Text(
                            stringResource(R.string.onestate_apply),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                OutlinedButton(
                    onClick = { startWithMethod(MethodAction.RESTORE) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    enabled = !isLoading && readState !is OneStateConfigManager.ConfigReadResult.PermissionRequired,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        stringResource(R.string.onestate_restore),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            lastMessage?.let { message -> OneStateStatusBanner(message, lastSucceeded) }
        }
    }

    if (showInfoDialog) {
        OneStateInfoDialog(onDismiss = { showInfoDialog = false })
    }

    methodChoiceFor?.let { action ->
        OneStateMethodDialog(
            action = action,
            onDismiss = { methodChoiceFor = null },
            onChoose = { method -> chooseMethod(method) },
        )
    }

    if (onBack == null) {
        GameEditorLayout(standalone = false, content = body)
    } else {
        ScreenScaffold(
            title = stringResource(R.string.onestate_editor_title),
            subtitle = stringResource(R.string.onestate_editor_subtitle),
            onBack = onBack,
        ) {
            GameEditorLayout(standalone = true, content = body)
        }
    }
}

/** Which of the two write actions the method chooser is currently answering. */
private enum class MethodAction { APPLY, RESTORE }

/**
 * The visual read-back: the two slots the game's "Frame rate limit" row draws, as tappable cards,
 * plus one pill per preset index. Built from [OneStateConfigEditor.snapshot] of the bytes on disk,
 * so nothing here restates what was requested.
 *
 * The card filled with the container colour is the slot the game is currently reading (the presets'
 * `targetFps` index); the card outlined in the primary colour is the slot the next write lands in.
 * A tap selects a slot for editing — the read-back never decides that on its own.
 */
@Composable
private fun OneStateSlotCards(
    config: JsonObject,
    editSlot: Int,
    onSelectSlot: (Int) -> Unit,
) {
    val snapshot = remember(config) { OneStateConfigEditor.snapshot(config) }
    val dash = "—"
    val activeSlot = snapshot.selectedIndex
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (slot in OneStateConfigEditor.SLOT_RANGE) {
                OneStateSlotCard(
                    label = stringResource(
                        if (slot == 0) R.string.onestate_metric_slot_zero
                        else R.string.onestate_metric_slot_one
                    ),
                    value = snapshot.targetFrameRate.getOrNull(slot)?.toString() ?: dash,
                    activeInGame = activeSlot == slot,
                    editing = editSlot == slot,
                    activeCaption = stringResource(R.string.onestate_slot_active),
                    onClick = { onSelectSlot(slot) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            text = stringResource(R.string.onestate_slot_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.onestate_metric_presets),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ChipFlowRow {
            snapshot.presetTargetFps.forEach { (name, index) ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = "$name $index",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * One slot card — the Nothing-OS style block the read-back is built from.
 *
 * [activeInGame] is a fact read from the file (the presets point at this slot), [editing] is the
 * user's pick for the next write. They are shown differently on purpose: a filled card is what the
 * game reads, an outlined card is what the next Apply changes.
 */
@Composable
private fun OneStateSlotCard(
    label: String,
    value: String,
    activeInGame: Boolean,
    editing: Boolean,
    activeCaption: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (activeInGame) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (activeInGame) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = contentColor,
        border = if (editing) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (activeInGame) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Reserved line so both cards keep the same height with or without the caption.
            Text(
                text = if (activeInGame) activeCaption else "",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (activeInGame) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/**
 * The explicit write-channel chooser. Every Apply and Restore goes through it: the editor never
 * picks a channel on its own, and never falls back to another one without saying so.
 */
@Composable
private fun OneStateMethodDialog(
    action: MethodAction,
    onDismiss: () -> Unit,
    onChoose: (OneStateConfigManager.AccessMethod) -> Unit,
) {
    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (action == MethodAction.APPLY) R.string.onestate_method_chooser_apply
                    else R.string.onestate_method_chooser_restore
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OneStateMethodButton(stringResource(R.string.gf_method_root)) {
                    onChoose(OneStateConfigManager.AccessMethod.ROOT)
                }
                OneStateMethodButton(stringResource(R.string.gf_method_shizuku)) {
                    onChoose(OneStateConfigManager.AccessMethod.SHIZUKU)
                }
                OneStateMethodButton(stringResource(R.string.gf_method_saf)) {
                    onChoose(OneStateConfigManager.AccessMethod.SAF)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.gf_cancel))
            }
        }
    )
}

@Composable
private fun OneStateMethodButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Says what is missing and offers only the action that can fix it.
 *
 * `Android/data` is unreadable without privilege, so "no access" and "no file" look identical
 * from the filesystem. Naming the missing grant here — and offering the grant itself when
 * Shizuku is running — is what keeps a refusal from reading as a broken game install.
 */
@Composable
private fun OneStatePrivilegeNotice(
    reason: OneStateConfigManager.PrivilegeReason,
    isLoading: Boolean,
    onGrantShizuku: () -> Unit,
    onRetry: () -> Unit,
) {
    val message = when (reason) {
        OneStateConfigManager.PrivilegeReason.SHIZUKU_NOT_GRANTED ->
            stringResource(R.string.core_perm_shizuku_not_granted)

        OneStateConfigManager.PrivilegeReason.SHIZUKU_NOT_RUNNING ->
            stringResource(R.string.core_perm_shizuku_not_running)

        OneStateConfigManager.PrivilegeReason.NO_PRIVILEGE ->
            stringResource(R.string.onestate_privilege_required)
    }
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        color = MaterialTheme.colorScheme.error
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reason == OneStateConfigManager.PrivilegeReason.SHIZUKU_NOT_GRANTED) {
            Button(
                onClick = onGrantShizuku,
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !isLoading
            ) {
                Text(stringResource(R.string.onestate_grant_shizuku))
            }
        }
        OutlinedButton(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = 48.dp),
            enabled = !isLoading,
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.onestate_retry))
        }
    }
}

/** A failure the user fixes outside CatSmoker: read it, then retry in place. */
@Composable
private fun OneStateRetryNotice(
    message: String,
    isLoading: Boolean,
    onRetry: () -> Unit,
) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))
    OutlinedButton(
        onClick = onRetry,
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = !isLoading,
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(stringResource(R.string.onestate_retry))
    }
}

/**
 * The things a user cannot discover from the page itself: what the game's own Frame rate limit row
 * does after the edit, that CatSmoker Gaming Mode (through the shared pacing helper) is what lifts
 * the 60 Hz display override, what the Uncapped value measured, and that the file's `graphicsApi`
 * is ignored by v1.5.0.
 */
@Composable
private fun OneStateInfoDialog(onDismiss: () -> Unit) {
    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.onestate_info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.onestate_info_in_game_ui))
                Text(stringResource(R.string.onestate_info_game_manager))
                Text(stringResource(R.string.onestate_info_uncapped))
                Text(stringResource(R.string.onestate_info_vkquality))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.info_close))
            }
        }
    )
}

/**
 * Result of the last Apply or Restore. Success and failure differ in colour, not only in words:
 * a failed write leaves the file as it was, which is the one thing a user must not misread.
 */
@Composable
private fun OneStateStatusBanner(message: String, succeeded: Boolean) {
    Spacer(Modifier.height(12.dp))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (succeeded) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        contentColor = if (succeeded) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onErrorContainer
        }
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}
