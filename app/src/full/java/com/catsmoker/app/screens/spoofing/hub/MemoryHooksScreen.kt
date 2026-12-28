package com.catsmoker.app.screens.spoofing.hub

import com.catsmoker.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.catsmoker.app.ui.components.BlurredAlertDialog
import com.catsmoker.app.screens.spoofing.hooks.MemoryHooks
import com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard

/**
 * Dedicated Engine & Memory Hooks screen: universal engine hooks.
 *
 * Every switch is OFF until the user turns it on, and only the switch flips a hook — the row
 * itself is not clickable, so a scroll or a tap on the description cannot switch a hook on.
 */
@Composable
fun MemoryHooksRoute(
    uiState: SpoofDeviceViewModel.UiState,
    onToggleUnityFps: (Boolean) -> Unit,
    onSelectUnityFpsTarget: (Int) -> Unit,
    onToggleUnrealHook: (Boolean) -> Unit,
    onBack: () -> Unit
) {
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
        }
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
 * The Unreal Tencent GPM/PerfSight tier-unlock card. One switch and an info button.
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
