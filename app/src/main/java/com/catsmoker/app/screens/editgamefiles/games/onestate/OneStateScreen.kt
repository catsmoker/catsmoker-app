package com.catsmoker.app.screens.editgamefiles.games.onestate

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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.editgamefiles.editor.GameEditorLayout
import com.catsmoker.app.ui.components.CardHeading
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard
import com.google.gson.JsonObject
import kotlinx.coroutines.launch

/**
 * OneState RP graphics configuration editor.
 *
 * Opened two ways, from one body: embedded in File Engineering (`onBack == null`) and as a
 * standalone route. The editing surface is identical, so the only difference here is the
 * frame — [GameEditorLayout] owns the scroll only for the standalone route, because an
 * embedded editor scrolls with the File Engineering screen and must not nest a scrollable
 * inside it (that nesting is what Compose rejects as infinite height constraints).
 *
 * This is deliberately one page: the file has exactly four levers (FPS target, graphics API,
 * apply, restore), and a tab row made two of them a second tap away while hiding the read-back
 * that proves what is on disk. The caveats that used to sit in their own cards live behind the
 * info control in the read-back header, so nothing is lost and nothing pads the page.
 *
 * Controls: FPS target (30/60/90/120/144/Custom), Graphics API (GLES/Vulkan), the parsed
 * current config, and Apply / Restore. See [OneStateConfigManager] for the file semantics.
 */
@Composable
fun OneStateRoute(onBack: (() -> Unit)? = null) {
    val configManager: OneStateConfigManager = hiltViewModel()
    val scope = rememberCoroutineScope()
    val invalidFpsMessage = stringResource(R.string.onestate_invalid_fps)

    var selectedFpsIndex by remember { mutableIntStateOf(1) } // 60
    var selectedApiIndex by remember { mutableIntStateOf(0) } // GLES
    var customFpsText by remember { mutableStateOf("") }
    var readState by remember { mutableStateOf<OneStateConfigManager.ConfigReadResult?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var lastMessage by remember { mutableStateOf<String?>(null) }
    var lastSucceeded by remember { mutableStateOf(true) }
    var fpsInputError by remember { mutableStateOf<String?>(null) }
    var showInfoDialog by remember { mutableStateOf(false) }

    val customFpsIndex = remember {
        OneStateConfigManager.FPS_OPTIONS.indexOfFirst { it.value < 0 }
    }
    val shizuku by configManager.shizukuAccess.collectAsStateWithLifecycle()

    // Reads the file again and republishes the outcome. Used on entry, on resume, on a grant,
    // and after a write. The result (not a boolean) is what lets the card say whether access
    // or the file itself is missing.
    suspend fun refreshConfig() {
        isLoading = true
        readState = configManager.readConfig()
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

    val onApply: () -> Unit = {
        val option = OneStateConfigManager.FPS_OPTIONS.getOrNull(selectedFpsIndex)
        val targetFps = when {
            option == null -> null
            option.value > 0 -> option.value
            else -> customFpsText.trim().toIntOrNull()?.takeIf { it in 15..240 }
        }
        if (targetFps == null) {
            fpsInputError = invalidFpsMessage
        } else {
            fpsInputError = null
            val api = OneStateConfigManager.API_OPTIONS.getOrNull(selectedApiIndex)?.value ?: 0
            scope.launch {
                isLoading = true
                val result = configManager.applyConfig(targetFps, api)
                lastMessage = result.message
                lastSucceeded = result.success
                if (result.success) refreshConfig()
                isLoading = false
            }
        }
    }

    val onRestore: () -> Unit = {
        scope.launch {
            isLoading = true
            val result = configManager.restoreLatestBackup()
            lastMessage = result.message
            lastSucceeded = result.success
            if (result.success) refreshConfig()
            isLoading = false
        }
    }

    val body: @Composable ColumnScope.() -> Unit = {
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
                    is OneStateConfigManager.ConfigReadResult.Loaded -> Text(
                        text = formatCurrentConfig(state.config),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

        // 2. FPS target.
        SectionCard {
            CardHeading(stringResource(R.string.onestate_fps_target))
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OneStateConfigManager.FPS_OPTIONS.forEachIndexed { index, option ->
                    val selected = selectedFpsIndex == index
                    OutlinedButton(
                        onClick = {
                            selectedFpsIndex = index
                            if (option.value > 0) {
                                customFpsText = ""
                                fpsInputError = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            contentColor = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    ) {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }

                if (selectedFpsIndex == customFpsIndex) {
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
        }

        Spacer(Modifier.height(8.dp))

        // 3. Graphics API. The VkQuality caveat is in the info dialog, not under the chips.
        SectionCard {
            CardHeading(stringResource(R.string.onestate_graphics_api))
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OneStateConfigManager.API_OPTIONS.forEachIndexed { index, option ->
                    val selected = selectedApiIndex == index
                    OutlinedButton(
                        onClick = { selectedApiIndex = index },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            contentColor = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                option.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                            if (selected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 4. Actions, with the outcome of the last one directly underneath.
        SectionCard {
            CardHeading(stringResource(R.string.onestate_actions))
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onApply,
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
                    onClick = onRestore,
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
 * The three things a user cannot discover from the page itself: what the game's own menu will
 * still say, what lifts the 60 Hz system clamp, and which renderer the game may force regardless
 * of the choice above. Kept in a dialog because they explain the controls rather than configure
 * them, and because a card that never changes is noise on every visit.
 */
@Composable
private fun OneStateInfoDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.onestate_info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.onestate_info_in_game_ui))
                Text(stringResource(R.string.onestate_info_game_manager))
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

/**
 * Renders the values this editor actually writes, so the read-back proves what is on disk
 * rather than restating what was just requested.
 */
private fun formatCurrentConfig(config: JsonObject): String {
    val sb = StringBuilder()
    val root = config.getAsJsonObject("config")
    val targetFrameRate = root?.getAsJsonObject("qualityCurves")?.getAsJsonArray("targetFrameRate")
    if (targetFrameRate != null) {
        sb.append("targetFrameRate: [")
        for (i in 0 until targetFrameRate.size()) {
            if (i > 0) sb.append(", ")
            sb.append(targetFrameRate[i].asInt)
        }
        sb.append("]\n")
    }
    val graphicsApi = root?.getAsJsonObject("common")?.get("graphicsApi")?.asInt ?: 0
    sb.append("graphicsApi: ").append(if (graphicsApi == 1) "Vulkan" else "GLES").append("\n")
    val presets = root?.getAsJsonObject("presets")
    if (presets != null) {
        sb.append("presets targetFps: ")
        var first = true
        for (entry in presets.entrySet()) {
            if (!first) sb.append(", ")
            first = false
            val tfps = (entry.value as? JsonObject)?.get("targetFps")?.asInt ?: -1
            sb.append(entry.key).append('=').append(tfps)
        }
    }
    return sb.toString()
}
