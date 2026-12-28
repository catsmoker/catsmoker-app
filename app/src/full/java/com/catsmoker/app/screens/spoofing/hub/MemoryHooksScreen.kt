package com.catsmoker.app.screens.spoofing.hub

import com.catsmoker.app.R

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.catsmoker.app.application.navigation.Routes
import com.catsmoker.app.ui.components.BlurredAlertDialog
import com.catsmoker.app.platform.apps.GameEngine
import com.catsmoker.app.screens.editgamefiles.model.GameType
import com.catsmoker.app.screens.spoofing.hooks.MemoryHooks
import com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard

/**
 * Dedicated Engine & Memory Hooks screen: one switch per runtime hook.
 *
 * Every switch is OFF until the user turns it on, and only the switch flips a hook — the row
 * itself is not clickable, so a scroll or a tap on the description cannot switch a hook on.
 * Each row shows the game's real launcher icon (falling back to a generic pad when the game is
 * not installed) and a "Game Tools & Info" button that opens the detail dialog.
 *
 * Above the per-game rows sits the **Universal Engine Tools** section: hooks that apply to any
 * game the module is loaded into, so the user does not have to wait for a per-game patch.
 */
@Composable
fun MemoryHooksRoute(
    uiState: SpoofDeviceViewModel.UiState,
    onToggleHook: (MemoryHooks.Hook, Boolean) -> Unit,
    onToggleUnityFps: (Boolean) -> Unit,
    onSelectUnityFpsTarget: (Int) -> Unit,
    onToggleUnrealHook: (Boolean) -> Unit,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit
) {
    var infoHook by remember { mutableStateOf<MemoryHooks.Hook?>(null) }
    var showUnityInfo by remember { mutableStateOf(false) }
    var showUnrealInfo by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = stringResource(R.string.spoof_section_memory_hooks),
        subtitle = stringResource(R.string.spoof_hooks_requires_xposed),
        onBack = onBack
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
        ) {
            SectionHeader(stringResource(R.string.spoof_unity_section_title))
            SectionCard(contentPadding = 12.dp) {
                UniversalUnityFpsCard(
                    checked = uiState.unityFpsEnabled,
                    targetFps = uiState.unityFpsTarget,
                    onCheckedChange = onToggleUnityFps,
                    onTargetChange = onSelectUnityFpsTarget,
                    onInfo = { showUnityInfo = true }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                UniversalUnrealCard(
                    checked = uiState.unrealHookEnabled,
                    onCheckedChange = onToggleUnrealHook,
                    onInfo = { showUnrealInfo = true }
                )
            }
            SectionHeader(stringResource(R.string.spoof_hook_games_section_title))
            SectionCard(contentPadding = 12.dp) {
                MemoryHookRow(
                    hook = MemoryHooks.Hook.MONSTER_HUNTER_GPM,
                    engine = GameEngine.UNREAL,
                    title = stringResource(R.string.spoof_hook_mh_title),
                    subtitle = stringResource(R.string.spoof_hook_mh_desc),
                    checked = uiState.hookToggles[MemoryHooks.Hook.MONSTER_HUNTER_GPM] == true,
                    onCheckedChange = { onToggleHook(MemoryHooks.Hook.MONSTER_HUNTER_GPM, it) },
                    onInfo = { infoHook = MemoryHooks.Hook.MONSTER_HUNTER_GPM }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MemoryHookRow(
                    hook = MemoryHooks.Hook.ONE_STATE_UNITY_FPS,
                    engine = GameEngine.UNITY,
                    title = stringResource(R.string.spoof_hook_onestate_title),
                    subtitle = stringResource(R.string.spoof_hook_onestate_desc),
                    checked = uiState.hookToggles[MemoryHooks.Hook.ONE_STATE_UNITY_FPS] == true,
                    onCheckedChange = { onToggleHook(MemoryHooks.Hook.ONE_STATE_UNITY_FPS, it) },
                    onInfo = { infoHook = MemoryHooks.Hook.ONE_STATE_UNITY_FPS }
                )
            }
        }
    }

    // Extended context plus the cross-link into File Engineering for the one game that has a disk
    // editor. The link carries the game (`Routes.editGameFiles("ONESTATE")`) so it opens that
    // game's editor straight away — landing on the picker list would make the user hunt for the
    // game they came from. Monster Hunter Outlanders is hook-only: it has no disk editor, so its
    // dialog has nothing to cross-link to.
    infoHook?.let { hook ->
        val fileEngineeringRoute = when (hook) {
            MemoryHooks.Hook.ONE_STATE_UNITY_FPS -> Routes.editGameFiles(GameType.ONESTATE.name)
            MemoryHooks.Hook.MONSTER_HUNTER_GPM -> null
        }
        BlurredAlertDialog(
            onDismissRequest = { infoHook = null },
            title = {
                Text(
                    stringResource(
                        if (hook == MemoryHooks.Hook.ONE_STATE_UNITY_FPS) R.string.spoof_hook_onestate_title
                        else R.string.spoof_hook_mh_title
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (hook == MemoryHooks.Hook.ONE_STATE_UNITY_FPS) R.string.spoof_hook_onestate_note
                        else R.string.spoof_hook_mh_info
                    )
                )
            },
            // Only a hook whose game has a File Engineering editor offers the cross-link; the
            // others drop the button instead of navigating to an empty screen.
            confirmButton = {
                if (fileEngineeringRoute != null) {
                    TextButton(onClick = {
                        infoHook = null
                        onNavigate(fileEngineeringRoute)
                    }) {
                        Text(stringResource(R.string.spoof_hook_open_file_engineering))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { infoHook = null }) {
                    Text(stringResource(R.string.spoof_action_dismiss))
                }
            }
        )
    }

    // Explains what the switch actually changes inside the game's process: the engine's own
    // targetFrameRate, raise-only, and why the panel sets the ceiling.
    if (showUnityInfo) {
        BlurredAlertDialog(
            onDismissRequest = { showUnityInfo = false },
            title = { Text(stringResource(R.string.spoof_unity_fps_title)) },
            text = { Text(stringResource(R.string.spoof_unity_fps_info)) },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showUnityInfo = false }) {
                    Text(stringResource(R.string.spoof_action_dismiss))
                }
            }
        )
    }

    // How Unreal resolves a device tier, and why the stock answer lands on a locked fallback.
    if (showUnrealInfo) {
        BlurredAlertDialog(
            onDismissRequest = { showUnrealInfo = false },
            title = { Text(stringResource(R.string.spoof_unreal_title)) },
            text = { Text(stringResource(R.string.spoof_unreal_info)) },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showUnrealInfo = false }) {
                    Text(stringResource(R.string.spoof_action_dismiss))
                }
            }
        )
    }
}

/** Small label that separates one group of hooks from the next. */
@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 6.dp)
    )
}

/**
 * The Universal Unity FPS uncap card: engine-wide, so it has no game icon of its own.
 *
 * The cap selector is only shown while the switch is on — a rate chosen for a hook that is off
 * is a setting the user cannot see the effect of, and the switch alone is the consent.
 */
@Composable
private fun UniversalUnityFpsCard(
    checked: Boolean,
    targetFps: Int,
    onCheckedChange: (Boolean) -> Unit,
    onTargetChange: (Int) -> Unit,
    onInfo: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.SportsEsports,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    stringResource(R.string.spoof_unity_fps_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    stringResource(R.string.spoof_unity_fps_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalIconButton(onClick = onInfo, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = stringResource(R.string.spoof_hook_info_desc),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
        if (checked) {
            val options = MemoryHooks.UNITY_FPS_TARGETS
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
            ) {
                options.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = targetFps == option,
                        onClick = { onTargetChange(option) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        label = {
                            Text(
                                text = unityFpsLabel(option),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    )
                }
            }
        }
    }
}

/** `90 FPS`, `120 FPS`, `Unlimited` — the three values the hook accepts. */
@Composable
private fun unityFpsLabel(targetFps: Int): String = when (targetFps) {
    MemoryHooks.UNITY_FPS_UNLIMITED -> stringResource(R.string.spoof_unity_fps_unlimited)
    else -> stringResource(R.string.spoof_unity_fps_rate, targetFps)
}

/**
 * The Unreal Tencent GPM/PerfSight tier-unlock card. One switch and an info button: the tier the
 * hook forces is a constant, so there is nothing to configure besides on/off.
 */
@Composable
private fun UniversalUnrealCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onInfo: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Bolt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                stringResource(R.string.spoof_unreal_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                stringResource(R.string.spoof_unreal_desc),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FilledTonalIconButton(onClick = onInfo, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Default.Info,
                contentDescription = stringResource(R.string.spoof_hook_info_desc),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Coloured engine chip: Unity on the tertiary pair, Unreal on the secondary pair. */
@Composable
private fun EngineBadge(engine: GameEngine) {
    val container = when (engine) {
        GameEngine.UNITY -> MaterialTheme.colorScheme.tertiaryContainer
        GameEngine.UNREAL -> MaterialTheme.colorScheme.secondaryContainer
    }
    val content = when (engine) {
        GameEngine.UNITY -> MaterialTheme.colorScheme.onTertiaryContainer
        GameEngine.UNREAL -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(container)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = stringResource(
                if (engine == GameEngine.UNITY) R.string.spoof_hook_badge_unity
                else R.string.spoof_hook_badge_unreal
            ),
            style = MaterialTheme.typography.labelSmall,
            color = content
        )
    }
}

/**
 * One Engine & Memory Hook row: the game's icon, title + engine badge + short subtitle, an action
 * button that opens the tools/info dialog, and the Material switch.
 *
 * The row itself is not clickable on purpose — the switch is the only affordance that changes
 * state, so a scroll or a stray tap on the description cannot flip a hook on.
 */
@Composable
private fun MemoryHookRow(
    hook: MemoryHooks.Hook,
    engine: GameEngine,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onInfo: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GameAppIcon(packageName = hook.packageName)
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            EngineBadge(engine = engine)
        }
        FilledTonalIconButton(onClick = onInfo, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Default.Tune,
                contentDescription = stringResource(R.string.spoof_hook_info_action),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * The target game's real launcher icon, clipped to a rounded square. Falls back to a generic
 * gamepad when the game is not installed (or the package manager cannot answer).
 */
@Composable
private fun GameAppIcon(packageName: String) {
    val context = LocalContext.current
    val bitmap = remember(packageName) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName).toBitmap().asImageBitmap()
        }.getOrNull()
    }
    val shape = RoundedCornerShape(10.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(shape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.SportsEsports,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
