package com.catsmoker.app.screens.spoofing.appassignment

import com.catsmoker.app.R

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.platform.apps.GameEngine
import com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel
import com.catsmoker.app.screens.spoofing.state.SpoofMethodConflict
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.screens.spoofing.components.SpoofInventoryGateCard
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.theme.CatsmokerSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.catsmoker.app.ui.components.BlurredAlertDialog

/**
 * The one app list: profile assignment and `Ignore` on the same row.
 *
 * Ignoring used to live on its own screen, which meant picking an app twice to answer two
 * questions about it. Both switches now sit on the row — tapping the row opens the profile picker,
 * the `Ignore` switch is its own tap target — and both go through the same store mutation, so
 * `Settings.Global` and the Xposed config stay in sync whichever one the user reached for.
 *
 * The storage side keeps the historical `safe_mode.packages` key, so an app ignored before this
 * label change is still ignored.
 */
@Composable
fun AppAssignmentScreen(
    uiState: SpoofDeviceViewModel.UiState,
    onLoadApps: () -> Unit,
    onAssignProfile: (String, String?) -> Unit,
    onToggleSafeMode: (String, Boolean) -> Unit,
    onForceStop: suspend (String) -> Boolean,
    onOpenXposedManager: () -> Unit,
    onBack: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AppFilter.ALL) }
    var selectedApp by remember { mutableStateOf<SpoofDeviceViewModel.AppEntry?>(null) }
    // An assignment held for exclusivity confirmation: non-null only between
    // the picker's Assign tap and the confirm dialog's verdict.
    var pendingAssign by remember { mutableStateOf<PendingAssign?>(null) }
    // The same holding state is reused when the module is inactive: the warning
    // offers "Assign anyway", so the tap has to survive until that verdict.
    var pendingXposedAssign by remember { mutableStateOf<PendingAssign?>(null) }

    LaunchedEffect(Unit) {
        onLoadApps()
    }

    val safePackages = uiState.safeModePackages
    val filteredApps = remember(uiState.apps, searchQuery, filter, safePackages) {
        uiState.apps.asSequence()
            .filter {
                it.label.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
            }
            .filter { app ->
                when (filter) {
                    AppFilter.ALL -> true
                    AppFilter.GAMES -> app.isGame
                    AppFilter.IGNORED -> app.packageName in safePackages
                }
            }
            // Games stay pinned to the top; everything else is alphabetical.
            .sortedWith(
                compareByDescending<SpoofDeviceViewModel.AppEntry> { it.isGame }
                    .thenBy { it.label.lowercase() }
            )
            .toList()
    }

    ScreenScaffold(
        title = stringResource(R.string.spoof_apps_title),
        subtitle = stringResource(R.string.spoof_apps_subtitle),
        onBack = onBack
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SectionCard {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text(stringResource(R.string.spoof_search_apps)) },
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(Icons.Default.Search, null) }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppFilterChip(
                        label = stringResource(R.string.spoof_filter_all),
                        selected = filter == AppFilter.ALL,
                        onClick = { filter = AppFilter.ALL }
                    )
                    AppFilterChip(
                        label = stringResource(R.string.spoof_filter_games),
                        selected = filter == AppFilter.GAMES,
                        onClick = { filter = AppFilter.GAMES }
                    )
                    AppFilterChip(
                        label = stringResource(R.string.spoof_ignore),
                        selected = filter == AppFilter.IGNORED,
                        onClick = { filter = AppFilter.IGNORED }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (!uiState.inventoryConsent) {
                // Nothing to assign without the app list: say so and offer the opt-in in place,
                // rather than an empty list that looks like a phone with no apps.
                SpoofInventoryGateCard(onGranted = { onLoadApps() })
            } else if (uiState.isLoadingApps) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        AppItem(
                            app = app,
                            isIgnored = app.packageName in safePackages,
                            onClick = { selectedApp = app },
                            onToggleIgnore = { enabled -> onToggleSafeMode(app.packageName, enabled) },
                            onForceStop = { onForceStop(app.packageName) }
                        )
                    }
                }
            }
        }
    }

    selectedApp?.let { app ->
        AssignProfileDialog(
            app = app,
            uiState = uiState,
            onAssignProfile = { profileId ->
                // Spoofing only takes effect in target apps when the Xposed module is
                // active (loaded into those processes). Hold the assignment behind a
                // warning so the user isn't left wondering why nothing changed (see
                // F-02 in the audit report), then commit it if they choose to go on.
                // The Magisk-module exclusivity confirm is orthogonal and still
                // applies when the module is active.
                if (!uiState.moduleActive) {
                    pendingXposedAssign = PendingAssign(app.packageName, profileId)
                } else if (
                    SpoofMethodConflict.needsAssignConfirm(
                        profileId = profileId,
                        magisk = uiState.magiskModuleStatus
                    )
                ) {
                    pendingAssign = PendingAssign(app.packageName, profileId)
                } else {
                    onAssignProfile(app.packageName, profileId)
                    selectedApp = null
                }
            },
            onDismiss = { selectedApp = null }
        )
    }
    // Confirming commits the pending assignment; anything else drops it and
    // closes the picker too, so no half-chosen state lingers.
    pendingAssign?.let { pending ->
        BlurredAlertDialog(
            onDismissRequest = {
                pendingAssign = null
                selectedApp = null
            },
            title = { Text(stringResource(R.string.spoof_method_confirm_assign_title)) },
            text = { Text(stringResource(R.string.spoof_method_confirm_assign_body)) },
            confirmButton = {
                TextButton(onClick = {
                    onAssignProfile(pending.packageName, pending.profileId)
                    pendingAssign = null
                    selectedApp = null
                }) { Text(stringResource(R.string.spoof_method_use_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingAssign = null
                    selectedApp = null
                }) { Text(stringResource(R.string.spoof_action_cancel)) }
            }
        )
    }
    // Warning: Xposed module not active — spoofing will not take effect until enabled.
    // "Assign anyway" commits what the picker already held; "Open Manager" launches the
    // Xposed manager and drops the pending assignment (the user asked to fix the cause
    // first, so nothing is written behind their back).
    pendingXposedAssign?.let { pending ->
        BlurredAlertDialog(
            onDismissRequest = {
                pendingXposedAssign = null
                selectedApp = null
            },
            title = { Text(stringResource(R.string.spoof_xposed_inactive_title)) },
            text = { Text(stringResource(R.string.spoof_xposed_inactive_body)) },
            confirmButton = {
                TextButton(onClick = {
                    onAssignProfile(pending.packageName, pending.profileId)
                    pendingXposedAssign = null
                    selectedApp = null
                }) {
                    Text(stringResource(R.string.spoof_action_assign_anyway))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingXposedAssign = null
                        selectedApp = null
                        onOpenXposedManager()
                    }) {
                        Text(stringResource(R.string.spoof_action_open_manager))
                    }
                    TextButton(onClick = {
                        pendingXposedAssign = null
                        selectedApp = null
                    }) {
                        Text(stringResource(R.string.spoof_action_dismiss))
                    }
                }
            }
        )
    }
}

/**
 * An assignment waiting on the method-exclusivity confirm: null means nothing
 * is pending. Kept outside the ViewModel because it is pure UI transit —
 * process death drops an unconfirmed tap rather than committing it later.
 */
private data class PendingAssign(val packageName: String, val profileId: String?)

/** Which slice of the list the chips narrow it to. Purely presentational. */
private enum class AppFilter { ALL, GAMES, IGNORED }

/**
 * The per-app assignment dialog answers exactly one question: which spoofing
 * PROFILE should this app use. A direct single-choice list with an explicit
 * Assign confirmation — no nested pickers, no tier controls.
 *
 * A package may still carry a frame-rate ladder built by an older version (see
 * `SpoofRepository.rateAssignments`): such a ladder keeps resolving through the
 * normal publish path and is named as the current state, but this dialog neither
 * builds nor edits ladders — assigning a profile here replaces the ladder, and
 * clearing the assignment leaves the ladder alone.
 */
@Composable
private fun AssignProfileDialog(
    app: SpoofDeviceViewModel.AppEntry,
    uiState: SpoofDeviceViewModel.UiState,
    onAssignProfile: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val hasLadder = uiState.rateAssignments[app.packageName].orEmpty().isNotEmpty()
    val currentId = uiState.assignments[app.packageName]

    var selectedId by remember(app.packageName) { mutableStateOf(currentId) }

    val currentLabel = when {
        hasLadder -> stringResource(R.string.spoof_ladder_label)
        currentId != null -> uiState.profiles.firstOrNull { it.id == currentId }?.name
        else -> null
    }

    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spoof_assign_title, app.label)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        R.string.spoof_assign_current,
                        currentLabel ?: stringResource(R.string.spoof_assign_none)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                // Direct profile choice: tapping a row selects, Assign commits.
                ProfileRadioRow(
                    selected = selectedId == null,
                    label = stringResource(R.string.spoof_assign_none),
                    onSelect = { selectedId = null }
                )
                uiState.profiles.forEach { profile ->
                    ProfileRadioRow(
                        selected = selectedId == profile.id,
                        label = profile.name,
                        onSelect = { selectedId = profile.id }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onAssignProfile(selectedId)
            }) { Text(stringResource(R.string.spoof_action_assign)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.spoof_action_cancel)) }
        }
    )
}

@Composable
private fun ProfileRadioRow(selected: Boolean, label: String, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onSelect() }.padding(vertical = 4.dp)
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AppFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp) }
    )
}

/**
 * Per-app row: one tap on the row assigns the spoof profile, one tap on the `Ignore` switch skips
 * this app entirely — no spoofing, no memory hooks.
 *
 * The row answers both questions without a second screen: the assigned profile is named under the
 * package and an engine badge appears when the row is a game the scanner recognised. An ignored
 * row reads as switched off — the icon goes grayscale at reduced opacity and the text dims — while
 * the `Ignore` switch itself stays at full contrast, so it is obvious the row can be turned back on
 * from the same tap target that turned it off.
 */
@Composable
fun AppItem(
    app: SpoofDeviceViewModel.AppEntry,
    isIgnored: Boolean,
    onClick: () -> Unit,
    onToggleIgnore: (Boolean) -> Unit,
    onForceStop: suspend (String) -> Boolean
) {
    // One constant pair for the whole deactivated treatment, so the icon and both text lines dim
    // by the same amount instead of three near-misses that read as a rendering bug. 0.6 rather
    // than something deeper: the text still has to clear a readable contrast on its own card.
    val contentAlpha = if (isIgnored) 0.6f else 1f
    // The dimming is invisible to a screen reader, so the ignored state is spoken on the row
    // itself — the switch below already announces checked/unchecked for the control, this is what
    // says the whole app row is switched off.
    val ignoreState = stringResource(R.string.spoof_ignore)
    SectionCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { if (isIgnored) stateDescription = ignoreState }
            .clickable { onClick() }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                bitmap = app.icon.asImageBitmap(),
                contentDescription = null,
                colorFilter = if (isIgnored) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                } else {
                    null
                },
                modifier = Modifier
                    .size(40.dp)
                    .alpha(contentAlpha)
            )
            Column(modifier = Modifier.weight(1f).alpha(contentAlpha)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        app.label,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.engine != null) EngineBadge(app.engine)
                }
                Text(
                    app.packageName,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                app.assignedProfileName?.let { profileLabel ->
                    Text(
                        profileLabel,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IgnoreSwitch(isIgnored = isIgnored, onToggleIgnore = onToggleIgnore)
            ForceStopButton(
                packageName = app.packageName,
                appLabel = app.label,
                onForceStop = onForceStop
            )
        }
    }
}

/**
 * `Unity` / `Unreal` badge for a game row. The engine names are brand names, so they carry the
 * translatable="false" string resources rather than a per-locale copy.
 */
@Composable
private fun EngineBadge(engine: GameEngine) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(
            text = stringResource(
                when (engine) {
                    GameEngine.UNITY -> R.string.spoof_engine_unity
                    GameEngine.UNREAL -> R.string.spoof_engine_unreal
                }
            ),
            fontSize = 10.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
        )
    }
}

/**
 * The compact `Ignore` switch on a row.
 *
 * One tap target and no wrapper: the switch itself toggles, at its full Material size so the touch
 * and focus area stays above the 48 dp minimum. Nothing here is dimmed — an ignored row is dimmed
 * *around* this switch, which stays at full contrast so the way back is never in doubt. The label
 * beneath it is a caption, not a second target; the row around it opens the profile picker.
 */
@Composable
private fun IgnoreSwitch(isIgnored: Boolean, onToggleIgnore: (Boolean) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Switch(
            checked = isIgnored,
            onCheckedChange = onToggleIgnore,
            // Material's defaults, which the rest of the app's switches use: the checked track is
            // the brand red. The old hand-picked `tertiary` track was #1E1E1E in dark mode, so an
            // ON switch looked exactly like an OFF one. No `scale` either: scaling the control
            // shrinks its touch and focus target below the 48 dp minimum, and with the row's
            // redundant click wrapper gone the switch is the one tap target left.
        )
        Text(
            text = stringResource(R.string.spoof_ignore),
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Force-stop action for one app row.
 *
 * Shows a spinner while `am force-stop` actually runs, then the real outcome: a check on
 * success or a cross on failure (each for 1.2 s), with the matching toast from
 * [SpoofDeviceViewModel.forceStopApp]. Needs root or Shizuku — from an unprivileged shell
 * Android refuses to stop another app, and that refusal is what the cross reports.
 */
@Composable
private fun ForceStopButton(
    packageName: String,
    appLabel: String,
    onForceStop: suspend (String) -> Boolean
) {
    // Keyed by package: the list is filtered by the search box, and an unkeyed remember
    // would leave a checkmark attached to whichever app lands on the same index.
    var state by remember(packageName) { mutableStateOf<ForceStopState>(ForceStopState.Idle) }
    var confirming by remember(packageName) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val isLoading = state == ForceStopState.Loading
    val showCheck = state == ForceStopState.Success
    val showError = state == ForceStopState.Error

    val containerColor = when {
        showError -> MaterialTheme.colorScheme.errorContainer
        showCheck -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = when {
        showError -> MaterialTheme.colorScheme.onErrorContainer
        showCheck -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    IconButton(
        onClick = { if (!isLoading) confirming = true },
        enabled = !isLoading,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            // Keep this row's colours while busy instead of the default faded pair.
            disabledContainerColor = containerColor,
            disabledContentColor = contentColor
        )
    ) {
        when {
            isLoading -> CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.5.dp,
                color = contentColor
            )
            showCheck -> Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = stringResource(R.string.spoof_toast_force_stopped, appLabel),
                tint = contentColor
            )
            showError -> Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.spoof_action_force_stop),
                tint = contentColor
            )
            else -> Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = stringResource(R.string.spoof_action_force_stop),
                tint = contentColor
            )
        }
    }

    if (confirming) {
        BlurredAlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.spoof_force_stop_confirm_title, appLabel)) },
            text = { Text(stringResource(R.string.spoof_force_stop_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    state = ForceStopState.Loading
                    scope.launch {
                        state = if (onForceStop(packageName)) ForceStopState.Success else ForceStopState.Error
                        delay(1200)
                        state = ForceStopState.Idle
                    }
                }) { Text(stringResource(R.string.spoof_action_force_stop)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.spoof_action_cancel))
                }
            }
        )
    }
}

private sealed class ForceStopState {
    object Idle : ForceStopState()
    object Loading : ForceStopState()
    object Success : ForceStopState()
    object Error : ForceStopState()
}
