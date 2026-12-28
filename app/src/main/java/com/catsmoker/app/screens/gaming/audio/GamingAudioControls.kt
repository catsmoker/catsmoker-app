package com.catsmoker.app.screens.gaming.audio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.platform.apps.AppDisplayName
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.screens.gaming.components.ExpandableToolCard
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import com.catsmoker.app.screens.gaming.mode.BoostContent
import com.catsmoker.app.screens.gaming.audio.AudioBoostController
import com.catsmoker.app.ui.components.CatsmokerSlider
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.ui.theme.CatsmokerSpacing
import androidx.compose.foundation.Image
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.roundToInt

@Composable
internal fun GamingAudioControls(
    pkg: String?,
    boostLevel: Int,
    audioOutput: String?,
    boostSupported: Boolean?,
    onBoostChange: (Int) -> Unit,
    boostController: AudioBoostController? = null
) {
    val viewModel: GamingAudioViewModel = hiltViewModel()
    val operation by viewModel.state.collectAsStateWithLifecycle()
    val supportsAppVolume by viewModel.supportsAppVolume.collectAsStateWithLifecycle()
    val mixer by viewModel.mixer.collectAsStateWithLifecycle()
    val bluetooth by viewModel.bluetooth.collectAsStateWithLifecycle()
    // Collected, not sampled: a grant or a loss while this card is open re-enables or locks the
    // sliders, routing and codec rows on its own.
    val hasPrivilege by viewModel.hasPrivilege.collectAsStateWithLifecycle()
    // One gate for the card's privilege requirement: the locked notes are tappable and open the
    // real Root/Shizuku request instead of only naming what is missing.
    val requester = rememberRequirementRequester()
    val mixerTitle = stringResource(R.string.gt_audio_mixer)
    val requestPrivilege: () -> Unit = {
        requester.request(listOf(FeatureRequirement.RootOrShizuku), mixerTitle) {}
    }
    val appVolumeOperation = operation?.takeIf { it.packageName == pkg }
    val appVolumeBusy = appVolumeOperation?.busy == true
    val probe = pkg to hasPrivilege
    var lastProbe by remember { mutableStateOf<Pair<String?, Boolean>?>(null) }
    LaunchedEffect(probe, appVolumeBusy) {
        if (!appVolumeBusy && lastProbe != probe) {
            lastProbe = probe
            if (pkg != null) viewModel.read(pkg)
        }
    }
    // Returning from system settings or a permission prompt must re-read the live hardware
    // state (Bluetooth grant, output devices, active players) instead of showing the old snapshot.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBluetooth()
                viewModel.refreshRouteTargets()
                viewModel.refreshPlayers()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
        ExpandableToolCard(
            title = stringResource(R.string.gt_audio_mixer),
            // The output device already appears in Bluetooth device and "Playing through";
            // the mixer subtitle describes the card instead of repeating the device name.
            subtitle = stringResource(R.string.gt_audio_mixer_subtitle),
            icon = Icons.Filled.Settings
        ) {
            MixerContent(
                mixer = mixer,
                selectedPackage = pkg,
                appVolume = appVolumeOperation?.volume,
                appVolumeBusy = appVolumeBusy,
                supportsAppVolume = supportsAppVolume,
                hasPrivilege = hasPrivilege,
                onRequestPrivilege = requestPrivilege,
                onRetry = viewModel::retry,
                onGainChange = viewModel::setPlayerGain,
                onReadAppVolume = { packageName ->
                    viewModel.refreshPlayers()
                    viewModel.read(packageName)
                },
                onApplyAppVolume = viewModel::apply,
                onSaveAppVolume = viewModel::save,
                onSelectRouteTarget = viewModel::selectRouteTarget,
                onToggleRoutePackage = viewModel::toggleRoutePackage,
                onApplyRoute = viewModel::applyRoute,
                onClearRoute = viewModel::clearRoute,
                onRestoreVolume = viewModel::restore
            )
        }
        BluetoothDeviceCard(
            bluetooth = bluetooth,
            hasPrivilege = hasPrivilege,
            onRequestPrivilege = requestPrivilege,
            onSwitch = viewModel::switchBluetoothCodec,
            onRefresh = viewModel::refreshBluetooth
        )
        // The "EQ active" badge belongs to the Band EQ header inside the card only once;
        // the card subtitle stays the plain Volume Boost description.
        ExpandableToolCard(
            title = stringResource(R.string.gt_tool_sound_title),
            subtitle = stringResource(R.string.gt_tool_sound_sub),
            icon = Icons.Filled.Equalizer,
            info = InfoTopics.boost
        ) {
            BoostContent(boostLevel, audioOutput, boostSupported, onBoostChange, boostController)
        }
    }
    RequirementDialog(requester = requester)
}

@Composable
private fun MixerContent(
    mixer: MixerState,
    selectedPackage: String?,
    appVolume: AppVolumeState?,
    appVolumeBusy: Boolean,
    supportsAppVolume: Boolean?,
    hasPrivilege: Boolean,
    onRequestPrivilege: () -> Unit,
    onRetry: suspend () -> Boolean,
    onGainChange: (Int, Float) -> Unit,
    onReadAppVolume: (String) -> Unit,
    onApplyAppVolume: (String, Int) -> Unit,
    onSaveAppVolume: (String, Int?) -> Unit,
    onSelectRouteTarget: (String?) -> Unit,
    onToggleRoutePackage: (String) -> Unit,
    onApplyRoute: () -> Unit,
    onClearRoute: () -> Unit,
    onRestoreVolume: (String) -> Unit
) {
    val capability = mixer.capability
    val tnumStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppVolumeProfileControls(
            packageName = selectedPackage,
            hasActivePlayer = mixer.players.any { it.packageName == selectedPackage },
            state = appVolume,
            busy = appVolumeBusy,
            supportsAppVolume = supportsAppVolume,
            hasPrivilege = hasPrivilege,
            onRequestPrivilege = onRequestPrivilege,
            onRefresh = onReadAppVolume,
            onApply = onApplyAppVolume,
            onSave = onSaveAppVolume
        )
        if (mixer.playerError) {
            Text(
                stringResource(R.string.gt_audio_mixer_read_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (mixer.gainError) {
            Text(
                stringResource(R.string.gt_audio_mixer_write_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (capability != null && !capability.isOperational) {
            Text(
                stringResource(R.string.gt_audio_mixer_state, capability.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { onRetry() }.onFailure {
                                android.util.Log.w("GamingAudioControls", "Audio backend retry failed", it)
                            }
                        }
                    },
                    enabled = !mixer.busy
                ) {
                    Text(stringResource(R.string.gt_audio_retry))
                }
            }

        } else if (mixer.players.isEmpty()) {
            if (!mixer.playerError) {
                Text(stringResource(R.string.gt_audio_mixer_idle), style = MaterialTheme.typography.bodySmall)
            }
        } else {
            mixer.players.forEach { player ->
                PlayerRow(
                    player = player,
                    gain = mixer.gains[player.piid] ?: 1.0f,
                    busy = mixer.busy,
                    onGainChange = onGainChange,
                    onRestoreVolume = onRestoreVolume,
                    tnumStyle = tnumStyle
                )
            }
        }
        // Compact routing row - Apply/Clear as action bar
        SplitRoutingSection(
            mixer = mixer,
            onSelectTarget = onSelectRouteTarget,
            onTogglePackage = onToggleRoutePackage,
            onApply = onApplyRoute,
            onClear = onClearRoute
        )
    }
}

@Composable
private fun AppVolumeProfileControls(
    packageName: String?,
    hasActivePlayer: Boolean,
    state: AppVolumeState?,
    busy: Boolean,
    supportsAppVolume: Boolean?,
    hasPrivilege: Boolean,
    onRequestPrivilege: () -> Unit,
    onRefresh: (String) -> Unit,
    onApply: (String, Int) -> Unit,
    onSave: (String, Int?) -> Unit
) {
    val initial = state?.saved ?: state?.reply?.volume ?: 100
    var draft by rememberSaveable(packageName, state?.saved, state?.reply?.volume) {
        mutableFloatStateOf(initial.toFloat())
    }
    val selected = draft.roundToInt().coerceIn(0, 100)
    val enabled = packageName != null && hasPrivilege && supportsAppVolume != false && !busy
    val canApply = enabled && hasActivePlayer
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            packageName == null -> Text(stringResource(R.string.gt_audio_select_app), style = MaterialTheme.typography.bodySmall)
            supportsAppVolume == false -> Text(stringResource(R.string.gt_audio_unsupported), style = MaterialTheme.typography.bodySmall)
            !hasPrivilege -> RequirementNoticeAction(
                text = stringResource(R.string.gt_audio_needs_privilege),
                actionLabel = stringResource(R.string.core_grant),
                onAction = onRequestPrivilege
            )
            !hasActivePlayer -> Text(stringResource(R.string.gt_audio_no_active_player), style = MaterialTheme.typography.bodySmall)
            state == null -> Text(stringResource(R.string.gt_audio_reading), style = MaterialTheme.typography.bodySmall)
        }
        state?.saved?.let { saved ->
            Text(stringResource(R.string.gt_audio_saved_volume, saved), style = MaterialTheme.typography.bodySmall)
        }
        if (hasActivePlayer) {
            state?.reply?.volume?.let { volume ->
                Text(stringResource(R.string.gt_audio_observed_volume, volume), style = MaterialTheme.typography.bodySmall)
            }
        }
        state?.let { appVolume ->
            val statusText = when (appVolume.reply.status) {
                AppVolumeStatus.READ -> null
                AppVolumeStatus.VERIFIED -> stringResource(R.string.gt_audio_verified)
                AppVolumeStatus.CHANGED -> stringResource(R.string.gt_audio_changed)
                AppVolumeStatus.UNKNOWN -> stringResource(R.string.gt_audio_gain_unknown)
                AppVolumeStatus.UNSUPPORTED -> stringResource(R.string.gt_audio_unsupported)
                AppVolumeStatus.UNAVAILABLE -> stringResource(R.string.gt_audio_unavailable)
                AppVolumeStatus.DENIED -> stringResource(R.string.gt_audio_denied)
                AppVolumeStatus.INVALID_TARGET -> stringResource(R.string.gt_audio_invalid_target)
                AppVolumeStatus.FAILED -> stringResource(R.string.gt_audio_failed)
            }
            statusText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(stringResource(R.string.gt_audio_selected_volume, selected), style = MaterialTheme.typography.labelMedium)
        CatsmokerSlider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = {},
            valueRange = 0f..100f,
            enabled = enabled,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = { packageName?.let(onRefresh) },
                enabled = packageName != null && hasPrivilege && !busy
            ) {
                Text(stringResource(R.string.gt_audio_refresh))
            }
            Button(
                onClick = { packageName?.let { onApply(it, selected) } },
                enabled = canApply
            ) {
                Text(stringResource(R.string.gt_audio_apply))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = { packageName?.let { onSave(it, selected) } },
                enabled = enabled
            ) {
                Text(stringResource(R.string.gt_audio_save))
            }
            TextButton(
                onClick = { packageName?.let { onSave(it, null) } },
                enabled = packageName != null && state?.saved != null && hasPrivilege && !busy
            ) {
                Text(stringResource(R.string.gt_audio_clear_saved))
            }
        }
    }
}

/**
 * Per-app split routing: one target, one set of apps.
 *
 * The privileged side holds a single AudioPolicy at a time, so this is deliberately not a matrix
 * of app-to-device rows — a second registration replaces the first, and a UI that offered two
 * would show one of them as active while the engine had already dropped it.
 */
@Composable
private fun SplitRoutingSection(
    mixer: MixerState,
    onSelectTarget: (String?) -> Unit,
    onTogglePackage: (String) -> Unit,
    onApply: () -> Unit,
    onClear: () -> Unit
) {
    if (mixer.routeTargets.isEmpty() && mixer.activeRoute == null) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Section title (required by UI source guard)
        Text(
            stringResource(R.string.gt_audio_route_title),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Active route pill (compact)
        mixer.activeRoute?.let { active ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (active.targetKey.startsWith("speaker")) Icons.Filled.SpeakerGroup else Icons.Filled.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        stringResource(R.string.gt_audio_route_active, active.packages.size, active.targetLabel),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                TextButton(
                    onClick = onClear,
                    enabled = !mixer.routeBusy
                ) {
                    Text(stringResource(R.string.gt_audio_route_clear))
                }
            }
        }

        if (mixer.routeTargets.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                mixer.routeTargets.forEach { target ->
                    FilterChip(
                        selected = mixer.pendingRouteKey == target.key,
                        onClick = { onSelectTarget(if (mixer.pendingRouteKey == target.key) null else target.key) },
                        enabled = !mixer.routeBusy,
                        label = { 
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (target.wireType == AudioRouteTargets.WIRE_SPEAKER) Icons.Filled.SpeakerGroup else Icons.Filled.Headphones,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(target.label)
                            }
                        }
                    )
                }
            }
        }

        if (mixer.pendingRouteKey != null) {
            if (mixer.players.isEmpty()) {
                Text(stringResource(R.string.gt_audio_route_needs_players), style = MaterialTheme.typography.bodySmall)
            } else {
                // Compact app selector with inline Apply
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    mixer.players.distinctBy { it.packageName }.forEach { player ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = player.packageName in mixer.pendingRoutePackages,
                                    onCheckedChange = { onTogglePackage(player.packageName) },
                                    enabled = !mixer.routeBusy
                                )
                                Text(
                                    rememberAppName(player.packageName, player.trackName),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (player.packageName in mixer.pendingRoutePackages) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    // Apply button as compact action bar
                    Button(
                        onClick = onApply,
                        enabled = !mixer.routeBusy && mixer.pendingRoutePackages.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text(stringResource(R.string.gt_audio_route_apply))
                    }
                }
            }
        }

        if (mixer.routeError) {
            Text(
                stringResource(R.string.gt_audio_route_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun PlayerRow(
    player: AudioPlayerRef,
    gain: Float,
    busy: Boolean,
    onGainChange: (Int, Float) -> Unit,
    onRestoreVolume: (String) -> Unit,
    tnumStyle: androidx.compose.ui.text.TextStyle
) {
    var draft by rememberSaveable(player.piid, gain) { mutableFloatStateOf(gain * 100f) }
    val selected = draft.roundToInt()
    val context = LocalContext.current
    // Never a package name: the row title is resolved through the app label, then the
    // common-app dictionary, then the readable last package segment.
    val appName = rememberAppName(player.packageName, player.trackName)
    // Resolve the real app icon from the package name
    val appIcon = remember(player.packageName) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(player.packageName)
            drawable.toBitmap()
        }.getOrNull()
    }
    
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Line 1: App icon (32dp) + name + "Playing" dot + tnum % + Mute
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // App icon (32dp) - resolved via PackageManager
                Box(
                    modifier = Modifier.size(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (appIcon != null) {
                        Image(
                            bitmap = appIcon.asImageBitmap(),
                            contentDescription = appName,
                            modifier = Modifier.size(32.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PlayCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            appName,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        // Playing dot
                        Box(
                            modifier = Modifier.size(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text(
                        stringResource(R.string.gt_audio_mixer_uid, player.uid),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // tnum gain readout + compact mute
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        stringResource(R.string.gt_audio_mixer_gain, selected),
                        style = tnumStyle,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = if (selected == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            // Line 2: Full-width tight slider
            CatsmokerSlider(
                value = draft,
                onValueChange = { draft = it },
                onValueChangeFinished = { onGainChange(player.piid, draft / 100f) },
                valueRange = 0f..100f,
                enabled = !busy,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            // Lines 3-4 removed: focus toggle deleted (MODE_IGNORED obsolete on Android 15+)
            // Line 4: Restore button (compact, single line)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { onRestoreVolume(player.packageName) },
                    enabled = !busy
                ) {
                    Text(
                        stringResource(R.string.gt_audio_restore),
                        maxLines = 1,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

/**
 * The name to render for a playing app: never the package identifier.
 *
 * [AppDisplayName.resolve] runs the stages — reported track name when it reads as a name,
 * the panel's own `PackageManager` label, the dictionary of common apps, and finally the
 * last package segment. The label lookup is remembered per package because it is a binder
 * call and the mixer recomposes on every slider frame.
 */
@Composable
private fun rememberAppName(packageName: String, trackName: String?): String {
    val context = LocalContext.current
    val installedLabel = remember(packageName) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrNull()
    }
    return remember(packageName, trackName, installedLabel) {
        AppDisplayName.resolve(packageName, trackName, installedLabel)
    }
}