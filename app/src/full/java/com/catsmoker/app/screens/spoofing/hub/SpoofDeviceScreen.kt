package com.catsmoker.app.screens.spoofing.hub

import com.catsmoker.app.R

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.provider.DocumentsContract
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.application.navigation.SpoofRoutes
import com.catsmoker.app.integrations.ads.SpoofBanner
import com.catsmoker.app.screens.spoofing.state.RootProvider
import com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel
import com.catsmoker.app.screens.spoofing.state.SpoofMethodConflict
import com.catsmoker.app.screens.spoofing.state.VectorActivation
import com.catsmoker.app.screens.spoofing.tools.MagiskModuleBuilder
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.QuickActionButton
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.SectionLabel
import com.catsmoker.app.ui.components.liquidGlassFinish
import com.catsmoker.app.ui.theme.CatsmokerSpacing
import com.catsmoker.app.ui.components.BlurredAlertDialog

@Composable
fun SpoofRoute(
    onNavigate: (String) -> Unit,
    onBack: () -> Unit
) {
    val viewModel: SpoofDeviceViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.toasts.collect { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Root, the Magisk module and the framework scope can all change while this screen is
    // in the background (the user is sent to the root manager from here). The first
    // ON_RESUME would duplicate the ViewModel's init probe, so it is skipped; later
    // resumes re-read the device silently. Without this, a newly granted root or a
    // newly installed module kept reading as absent until the app was restarted.
    val lifecycleOwner = LocalLifecycleOwner.current
    var seenFirstResume by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (seenFirstResume) viewModel.refreshStatus(silent = true) else seenFirstResume = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SpoofDeviceScreen(
        uiState = uiState,
        onNavigate = onNavigate,
        onGenerateMagisk = viewModel::generateMagiskModule,
        onOpenRootManager = viewModel::launchRootManager,
        onOpenXposedManager = viewModel::launchXposedManager,
        onRequestRoot = viewModel::requestRoot,
        onRequestShizuku = viewModel::requestShizuku,
        onOpenShizuku = viewModel::openShizukuApp,
        onRetryPublish = viewModel::republishConfig,
        onRestartApp = viewModel::restartApp,
        onRefresh = viewModel::refreshStatus,
        onBack = onBack
    )
}

@Composable
fun SpoofDeviceScreen(
    uiState: SpoofDeviceViewModel.UiState,
    onNavigate: (String) -> Unit,
    /** Builds the selected profile's module and writes it to the picker's destination Uri. */
    onGenerateMagisk: (profileId: String, destination: Uri) -> Unit,
    onOpenRootManager: () -> Unit,
    /**
     * Opens the installed Xposed manager (Vector / LSPosed / EdXposed). Spoofing is scoped in the
     * framework manager, never the root manager, so the block dialog offers this action instead.
     */
    onOpenXposedManager: () -> Unit,
    /** Asks the su manager for root right from the status card. */
    onRequestRoot: () -> Unit = {},
    /** Requests the Shizuku grant, or opens Shizuku when the service is not running. */
    onRequestShizuku: () -> Unit = {},
    onOpenShizuku: () -> Unit = {},
    /** Re-runs the Settings.Global publish after a grant or a failed write. */
    onRetryPublish: () -> Unit = {},
    /** Relaunches the app in a fresh process so newly enabled Xposed hooks attach. */
    onRestartApp: () -> Unit = {},
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    // Generator dialogs: an active Xposed integration blocks generation outright; otherwise
    // the user picks which profile the module carries, then chooses the destination folder.
    var showXposedConflict by remember { mutableStateOf(false) }
    var showProfilePicker by remember { mutableStateOf(false) }
    var selectedProfileId by remember { mutableStateOf<String?>(null) }
    var pendingProfileId by remember { mutableStateOf<String?>(null) }
    var pendingFileName by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // Fallback file picker for document providers that reject creating a file inside a picked tree.
    val createDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val profileId = pendingProfileId
        pendingProfileId = null
        pendingFileName = null
        if (uri != null && profileId != null) {
            onGenerateMagisk(profileId, uri)
        }
    }
    // Explicit directory picker: the user chooses where the module ZIP goes and the file is
    // created there with the suggested `catsmoker-spoof-<profile>.zip` name.
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val profileId = pendingProfileId
        val fileName = pendingFileName
        if (treeUri == null || profileId == null || fileName == null) {
            pendingProfileId = null
            pendingFileName = null
            return@rememberLauncherForActivityResult
        }
        val documentUri = runCatching {
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            DocumentsContract.createDocument(
                context.contentResolver,
                parent,
                "application/zip",
                fileName
            )
        }.getOrNull()
        if (documentUri != null) {
            pendingProfileId = null
            pendingFileName = null
            onGenerateMagisk(profileId, documentUri)
        } else {
            // Some document providers do not support creating files inside a picked tree —
            // fall back to the system CreateDocument picker with the same suggested name.
            createDocumentLauncher.launch(fileName)
        }
    }
    // The one verdict the Environment Status card shows. The generator gate reads the same
    // property off the same state, so the two can never disagree about whether Xposed is active.
    val xposedActive = uiState.isXposedActive
    val xposedRestartRequired = uiState.xposedEvidence.restartRequiredToApply
    // The collapsible bottom section starts collapsed: neither advanced tool is part of the
    // ordinary spoofing flow.
    var advancedExpanded by remember { mutableStateOf(false) }
    ScreenScaffold(
        title = stringResource(R.string.dash_spoof_title),
        subtitle = stringResource(R.string.spoof_home_subtitle),
        onBack = onBack
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Status Card — four title-only rows. State is carried by the icon tint, and the
            // provider/evidence detail moved into the icons' content descriptions, so the card
            // stays legible at a glance instead of spending four subtitles on it.
            SectionCard(contentPadding = 12.dp) {
                // Header: the refresh control sits on the label line, so it costs no extra row.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.spoof_home_status),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (uiState.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(onClick = onRefresh, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.logs_refresh),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                // Missing grants are fixed from the row that reports them — no separate action bar
                // under the card, which used to push the rest of the screen down.
                StatusTitleRow(
                    icon = Icons.Default.Terminal,
                    title = stringResource(R.string.spoof_home_root),
                    state = statusState(
                        active = uiState.isRooted,
                        unknown = !uiState.hasProbed
                    ),
                    description = rootProviderSubtitle(uiState),
                    action = {
                        if (uiState.hasProbed && !uiState.isRooted) {
                            CompactRowAction(
                                label = stringResource(R.string.gt_grant_root),
                                onClick = onRequestRoot
                            )
                        } else {
                            IconButton(
                                onClick = onOpenRootManager,
                                enabled = uiState.isRooted,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription = stringResource(R.string.spoof_root_manager_title),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                )
                StatusTitleRow(
                    icon = Icons.Default.Shield,
                    title = stringResource(R.string.spoof_home_shizuku),
                    state = statusState(
                        active = uiState.shizukuGranted,
                        unknown = !uiState.hasProbed,
                        warn = uiState.shizukuRunning && !uiState.shizukuGranted
                    ),
                    description = stringResource(
                        when {
                            !uiState.hasProbed -> R.string.spoof_status_checking
                            uiState.shizukuGranted -> R.string.spoof_home_shizuku_granted
                            uiState.shizukuRunning -> R.string.spoof_home_shizuku_not_granted
                            else -> R.string.spoof_home_shizuku_stopped
                        }
                    ),
                    action = {
                        if (uiState.hasProbed && !uiState.shizukuGranted) {
                            CompactRowAction(
                                label = stringResource(
                                    if (uiState.shizukuRunning) R.string.gt_grant_shizuku
                                    else R.string.gt_open_shizuku
                                ),
                                onClick = {
                                    if (uiState.shizukuRunning) onRequestShizuku() else onOpenShizuku()
                                }
                            )
                        }
                    }
                )
                val xposedHeadline = if (!uiState.hasProbed) null
                else VectorActivation.headline(uiState.xposedEvidence)
                StatusTitleRow(
                    icon = Icons.Default.Extension,
                    title = stringResource(R.string.spoof_home_xposed),
                    state = statusState(
                        active = xposedHeadline == VectorActivation.Headline.ACTIVE,
                        unknown = xposedHeadline == null ||
                            xposedHeadline == VectorActivation.Headline.UNKNOWN,
                        warn = xposedHeadline == VectorActivation.Headline.ENABLED_UNVERIFIED ||
                            xposedHeadline == VectorActivation.Headline.ACTIVE_DISABLED
                    ),
                    description = if (xposedRestartRequired) {
                        stringResource(R.string.spoof_home_xposed_restart_required)
                    } else {
                        stringResource(
                            when (xposedHeadline) {
                                null -> R.string.spoof_status_checking
                                VectorActivation.Headline.ACTIVE -> R.string.spoof_home_xposed_on
                                VectorActivation.Headline.ACTIVE_DISABLED ->
                                    R.string.spoof_home_xposed_loaded_disabled
                                VectorActivation.Headline.ENABLED_UNVERIFIED ->
                                    R.string.spoof_home_xposed_unverified
                                VectorActivation.Headline.DISABLED ->
                                    R.string.spoof_home_xposed_disabled
                                VectorActivation.Headline.FRAMEWORK_ABSENT ->
                                    R.string.spoof_home_xposed_absent
                                VectorActivation.Headline.UNKNOWN ->
                                    R.string.spoof_home_xposed_unknown
                            }
                        )
                    }
                )
                StatusTitleRow(
                    icon = Icons.Default.Inventory2,
                    title = stringResource(R.string.spoof_home_module),
                    state = statusState(
                        active = uiState.magiskModuleStatus ==
                            SpoofMethodConflict.MagiskModuleStatus.INSTALLED,
                        unknown = !uiState.hasProbed || uiState.magiskModuleStatus ==
                            SpoofMethodConflict.MagiskModuleStatus.UNKNOWN
                    ),
                    description = stringResource(
                        when {
                            !uiState.hasProbed -> R.string.spoof_status_checking
                            uiState.magiskModuleStatus ==
                                SpoofMethodConflict.MagiskModuleStatus.INSTALLED ->
                                R.string.spoof_method_magisk_installed
                            uiState.magiskModuleStatus ==
                                SpoofMethodConflict.MagiskModuleStatus.DISABLED ->
                                R.string.spoof_method_magisk_disabled
                            uiState.magiskModuleStatus ==
                                SpoofMethodConflict.MagiskModuleStatus.ABSENT ->
                                R.string.spoof_method_magisk_absent
                            else -> R.string.spoof_method_magisk_unknown
                        }
                    )
                )
            }
            // Assignments that never reached Settings.Global are not active in any target app.
            // This state stays on screen until a publish actually lands.
            if (uiState.configPublishStatus == SpoofDeviceViewModel.ConfigPublishStatus.NO_PRIVILEGE ||
                uiState.configPublishStatus == SpoofDeviceViewModel.ConfigPublishStatus.FAILED
            ) {
                RequirementNoticeAction(
                    text = stringResource(R.string.gt_spoof_publish_failed),
                    actionLabel = stringResource(R.string.core_grant),
                    onAction = {
                        // With a channel held the only fix is to write again; without one the
                        // grant is the missing piece.
                        if (uiState.isRooted || uiState.shizukuGranted) onRetryPublish() else onRequestRoot()
                    }
                )
            }
            if (xposedRestartRequired) {
                RequirementNoticeAction(
                    text = stringResource(R.string.spoof_home_xposed_restart_required),
                    actionLabel = stringResource(R.string.spoof_action_restart_app),
                    onAction = onRestartApp
                )
            }
            // Both methods armed at once rewrite the same identity through
            // different channels. The app deactivates only its own Vector row
            // automatically when the manager-enabled state is readable; this
            // banner remains while a conflict is visible, including the case
            // where that supported change could not be verified.
            if (
                SpoofMethodConflict.isConflict(
                    vectorModuleEnabled = uiState.xposedEvidence.moduleEnabled,
                    xposedLoaded = uiState.moduleActive,
                    magisk = uiState.magiskModuleStatus
                )
            ) {
                SectionCard {
                    Text(
                        stringResource(R.string.spoof_method_conflict_title),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.spoof_method_conflict_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.conflictResolutionFailed) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.spoof_method_conflict_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(onClick = onRefresh, enabled = !uiState.isRefreshing) {
                            Text(stringResource(R.string.spoof_method_conflict_retry))
                        }
                    }
                }
            }


            SectionLabel(stringResource(R.string.spoof_home_management))
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
            ) {
                SpoofMenuCard(
                    title = stringResource(R.string.spoof_menu_profiles),
                    subtitle = pluralStringResource(R.plurals.spoof_menu_identities, uiState.profiles.size, uiState.profiles.size),
                    icon = Icons.Default.AccountBox,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(SpoofRoutes.SPOOF_PROFILES) }
                )
                SpoofMenuCard(
                    title = stringResource(R.string.spoof_menu_apps),
                    // The count is packages with an assignment, not packages with a proven
                    // hook: nothing here observes per-package execution, so the label says
                    // "assigned" rather than claiming each one is hooked.
                    subtitle = stringResource(R.string.spoof_menu_hooked, (uiState.assignments.keys + uiState.rateAssignments.keys).size),
                    icon = Icons.Default.Apps,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(SpoofRoutes.SPOOF_APPS) }
                )
            }


            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
            ) {
                SpoofMenuCard(
                    title = stringResource(R.string.spoof_menu_safe),
                    // The card opens both lists now; the count is their union, so an app in
                    // both is one row, not two.
                    subtitle = stringResource(
                        R.string.spoof_menu_apps_count,
                        (uiState.safeModePackages + uiState.versionBypassPackages).size
                    ),
                    icon = Icons.Default.Security,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(SpoofRoutes.SPOOF_SAFE_MODE) }
                )
                SpoofMenuCard(
                    title = stringResource(R.string.spoof_menu_hooks),
                    subtitle = stringResource(
                        R.string.spoof_menu_hooks_active,
                        uiState.hookToggles.count { it.value }
                    ),
                    badge = stringResource(R.string.spoof_hooks_requires_xposed),
                    icon = Icons.Default.Bolt,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(SpoofRoutes.SPOOF_MEMORY_HOOKS) }
                )
            }



            // Collapsed by default: neither tool is part of the ordinary spoofing flow.
            SectionCard(contentPadding = 12.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.spoof_home_advanced),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (advancedExpanded) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                    ) {
                        QuickActionButton(
                            title = stringResource(R.string.spoof_menu_diag),
                            subtitle = stringResource(R.string.spoof_menu_verify),
                            iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            iconContentColor = MaterialTheme.colorScheme.onSurface,
                            icon = { Icon(Icons.Default.Troubleshoot, null) },
                            onClick = { onNavigate(SpoofRoutes.SPOOF_DIAGNOSTICS) },
                            isFullWidth = true,
                            contentPadding = 10.dp,
                            iconSize = 28.dp,
                            gridTitleGap = 6.dp,
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionButton(
                            title = stringResource(R.string.spoof_magisk_title),
                            subtitle = if (uiState.isGeneratingMagisk) stringResource(R.string.spoof_magisk_building) else stringResource(R.string.spoof_magisk_desc),
                            iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            iconContentColor = MaterialTheme.colorScheme.onSurface,
                            icon = { Icon(Icons.Default.FileDownload, null) },
                            onClick = {
                                // Hard gate: nothing in the generator opens while Xposed is active —
                                // the same state the status card renders above.
                                if (xposedActive) {
                                    showXposedConflict = true
                                } else {
                                    selectedProfileId = uiState.profiles.firstOrNull()?.id
                                    showProfilePicker = true
                                }
                            },
                            isFullWidth = true,
                            isLoading = uiState.isGeneratingMagisk,
                            contentPadding = 10.dp,
                            iconSize = 28.dp,
                            gridTitleGap = 6.dp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        // Pinned below the scroll region: the cards scroll, the banner never leaves the bottom.
        SpoofBanner(modifier = Modifier.padding(top = 4.dp))
    }
    // Hard safety stop: Xposed and the Magisk module rewrite the same identity through
    // different channels, so generation is refused until Xposed is disabled for CatSmoker.
    // Nothing opens the generator or the save picker while Xposed is active — this dialog is
    // the whole answer, with the two actions that can follow it.
    if (showXposedConflict) {
        BlurredAlertDialog(
            onDismissRequest = { showXposedConflict = false },
            icon = {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            titleContentColor = MaterialTheme.colorScheme.error,
            title = { Text(stringResource(R.string.spoof_magisk_xposed_blocked_title)) },
            text = { Text(stringResource(R.string.spoof_magisk_xposed_blocked_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showXposedConflict = false
                    // The module is enabled/scoped in the Xposed manager, not the root manager:
                    // sending the user to Magisk left them with a dialog that could never be
                    // resolved from where it pointed.
                    onOpenXposedManager()
                }) {
                    Text(stringResource(R.string.spoof_magisk_xposed_open_manager))
                }
            },
            dismissButton = {
                TextButton(onClick = { showXposedConflict = false }) {
                    Text(stringResource(R.string.spoof_action_dismiss))
                }
            }
        )
    }
    // Profile choice for the generated module: all stored profiles (Default + user profiles),
    // with the single-method warning kept in front of the list.
    if (showProfilePicker) {
        var profileQuery by remember { mutableStateOf("") }
        val matches = remember(uiState.profiles, profileQuery) {
            val needle = profileQuery.trim()
            if (needle.isEmpty()) uiState.profiles
            else uiState.profiles.filter { it.name.contains(needle, ignoreCase = true) }
        }
        BlurredAlertDialog(
            onDismissRequest = { showProfilePicker = false },
            title = { Text(stringResource(R.string.spoof_magisk_select_title)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ) {
                        Text(
                            stringResource(R.string.spoof_magisk_select_notice),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    // Filter first: a device can hold dozens of profiles and the list is
                    // capped to a fixed height, so typing beats scrolling.
                    OutlinedTextField(
                        value = profileQuery,
                        onValueChange = { profileQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                        placeholder = {
                            Text(
                                stringResource(R.string.spoof_magisk_select_search),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val effectiveSelectedId =
                        selectedProfileId ?: uiState.profiles.firstOrNull()?.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        matches.forEach { profile ->
                            MagiskProfileRadioRow(
                                selected = effectiveSelectedId == profile.id,
                                label = profile.name,
                                onSelect = { selectedProfileId = profile.id }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val effectiveSelectedId =
                    selectedProfileId ?: uiState.profiles.firstOrNull()?.id
                val selected = uiState.profiles.firstOrNull { it.id == effectiveSelectedId }
                TextButton(
                    enabled = selected != null && !uiState.isGeneratingMagisk,
                    onClick = {
                        val profile = selected ?: return@TextButton
                        pendingProfileId = profile.id
                        pendingFileName = MagiskModuleBuilder.suggestedFileName(profile.name)
                        selectedProfileId = profile.id
                        showProfilePicker = false
                        folderPicker.launch(null)
                    }
                ) {
                    Text(stringResource(R.string.spoof_magisk_generate_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showProfilePicker = false }) {
                    Text(stringResource(R.string.spoof_action_cancel))
                }
            }
        )
    }
}

@Composable
private fun MagiskProfileRadioRow(
    selected: Boolean,
    label: String,
    onSelect: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .padding(vertical = 4.dp)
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

/** Compact text action that fits on a status row (Grant Root / Grant Shizuku / Open Shizuku). */
@Composable
private fun CompactRowAction(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(28.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SpoofMenuCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** Small pill above the title, e.g. a requirement badge. Null hides it. */
    badge: String? = null,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxHeight().semantics { role = Role.Button },
        shape = shape,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassFinish(shape, reflectionColor = colors.onSurface)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(36.dp).background(colors.surfaceVariant, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (badge != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.surfaceVariant,
                        contentColor = colors.onSurfaceVariant
                    ) {
                        Text(
                            badge,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Names the active root provider without turning a package presence into a claim.
 * Unrooted, rooted-without-a-known-provider, and multiple providers are three distinct
 * answers; none of them is silently replaced by "Magisk".
 */
@Composable
private fun rootProviderSubtitle(uiState: SpoofDeviceViewModel.UiState): String {
    if (!uiState.hasProbed) return stringResource(R.string.spoof_status_checking)
    if (!uiState.isRooted) return stringResource(R.string.spoof_root_provider_none)
    val providers = uiState.rootProviders
    return when {
        providers.isEmpty() -> stringResource(R.string.spoof_root_provider_unknown)
        providers.size > 1 -> stringResource(
            R.string.spoof_root_provider_multiple,
            providers.map { providerName(it) }.sorted().joinToString(", ")
        )
        else -> when (providers.first()) {
            RootProvider.MAGISK -> stringResource(R.string.spoof_root_provider_magisk)
            RootProvider.KERNELSU -> stringResource(R.string.spoof_root_provider_kernelsu)
            RootProvider.APATCH -> stringResource(R.string.spoof_root_provider_apatch)
        }
    }
}

@Composable
private fun providerName(provider: RootProvider): String = stringResource(
    when (provider) {
        RootProvider.MAGISK -> R.string.spoof_root_name_magisk
        RootProvider.KERNELSU -> R.string.spoof_root_name_kernelsu
        RootProvider.APATCH -> R.string.spoof_root_name_apatch
    }
)

/** Tri-state a status row paints its icon with; [statusColor] turns it into a colour. */
private enum class RowState { ACTIVE, WARNING, UNKNOWN, MISSING }

private fun statusState(active: Boolean, unknown: Boolean = false, warn: Boolean = false): RowState =
    when {
        unknown -> RowState.UNKNOWN
        warn -> RowState.WARNING
        active -> RowState.ACTIVE
        else -> RowState.MISSING
    }

/** Green active, amber warning, gray unknown, red missing. */
private fun statusColor(state: RowState): Color = when (state) {
    RowState.ACTIVE -> Color(0xFF4CAF50)
    RowState.WARNING -> Color(0xFFFFB300)
    RowState.UNKNOWN -> Color.Gray
    RowState.MISSING -> Color(0xFFE53935)
}

/**
 * One headline row inside the status card: a tinted icon, the title, and an optional trailing
 * action. [description] carries the state detail for assistive tech instead of drawing a subtitle
 * line under every row.
 */
@Composable
private fun StatusTitleRow(
    icon: ImageVector,
    title: String,
    state: RowState,
    description: String,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = statusColor(state),
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        if (action != null) action()
    }
}
