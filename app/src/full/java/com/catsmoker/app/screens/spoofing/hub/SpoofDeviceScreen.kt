package com.catsmoker.app.screens.spoofing.hub

import com.catsmoker.app.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import com.catsmoker.app.ui.components.BlurredAlertDialog
import com.catsmoker.app.screens.spoofing.state.RootProvider
import com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel
import com.catsmoker.app.screens.spoofing.state.SpoofMethodConflict
import com.catsmoker.app.screens.spoofing.state.VectorActivation
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.QuickActionButton
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.NoticeTone
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.SectionLabel
import com.catsmoker.app.ui.components.liquidGlassFinish
import com.catsmoker.app.ui.theme.CatsmokerSpacing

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
        onDownloadMagisk = viewModel::installBundledMagiskZip,
        onOpenRootManager = viewModel::launchRootManager,
        onRequestRoot = viewModel::requestRoot,
        onRequestShizuku = viewModel::requestShizuku,
        onOpenShizuku = viewModel::openShizukuApp,
        onRetryPublish = viewModel::republishConfig,
        onRefresh = viewModel::refreshStatus,
        onBack = onBack
    )
}

@Composable
fun SpoofDeviceScreen(
    uiState: SpoofDeviceViewModel.UiState,
    onNavigate: (String) -> Unit,
    onDownloadMagisk: () -> Unit,
    onOpenRootManager: () -> Unit,
    /** Asks the su manager for root right from the status card. */
    onRequestRoot: () -> Unit = {},
    /** Requests the Shizuku grant, or opens Shizuku when the service is not running. */
    onRequestShizuku: () -> Unit = {},
    onOpenShizuku: () -> Unit = {},
    /** Re-runs the Settings.Global publish after a grant or a failed write. */
    onRetryPublish: () -> Unit = {},
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    // Pending Magisk generation behind the exclusivity confirm: building the
    // ZIP only starts after the user accepts the second method explicitly.
    var confirmGenerate by remember { mutableStateOf(false) }
    ScreenScaffold(
        title = stringResource(R.string.dash_spoof_title),
        subtitle = stringResource(R.string.spoof_home_subtitle),
        onBack = onBack
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)
        ) {
            // Above everything, because it qualifies everything below: this screen changes what
            // other apps are told about the device. It is Critical rather than a limitation — the
            // statement itself is the risk — and the second line names the access it needs so the
            // requirement is never discovered only after a toggle fails.
            FeaturePurposeNotice(R.string.notice_device_identity, NoticeTone.Critical)
            Spacer(modifier = Modifier.height(6.dp))
            FeaturePurposeNotice(R.string.notice_privileged, NoticeTone.Limitation)
            Spacer(modifier = Modifier.height(12.dp))
            // Status Card
            SectionCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(stringResource(R.string.spoof_home_status), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusIndicator(
                                active = uiState.isRooted,
                                unknown = !uiState.hasProbed
                            )
                            Text(stringResource(R.string.spoof_home_root), color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                        }
                        // "Root" alone does not say which manager granted it. The subtitle names
                        // the provider from a privileged probe, or says honestly that root
                        // answered without a recognizable provider.
                        Text(
                            text = rootProviderSubtitle(uiState),
                            modifier = Modifier.padding(start = 16.dp, top = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        // Shizuku does not make spoofing work, but it is the app's fallback
                        // shell for game tools. Naming it here keeps "no root" from reading
                        // as "nothing on this device is privileged".
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusIndicator(
                                active = uiState.shizukuGranted,
                                unknown = !uiState.hasProbed,
                                warn = uiState.shizukuRunning && !uiState.shizukuGranted
                            )
                            Text(
                                stringResource(R.string.spoof_home_shizuku),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp
                            )
                        }
                        Text(
                            text = when {
                                !uiState.hasProbed ->
                                    stringResource(R.string.spoof_status_checking)
                                uiState.shizukuGranted ->
                                    stringResource(R.string.spoof_home_shizuku_granted)
                                uiState.shizukuRunning ->
                                    stringResource(R.string.spoof_home_shizuku_not_granted)
                                else -> stringResource(R.string.spoof_home_shizuku_stopped)
                            },
                            modifier = Modifier.padding(start = 16.dp, top = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Before the first probe lands, "Unknown" would be an answer we do
                            // not have yet: say that the check is running instead.
                            val headline = if (!uiState.hasProbed) null
                            else VectorActivation.headline(uiState.xposedEvidence)
                            StatusIndicator(
                                active = headline == VectorActivation.Headline.ACTIVE,
                                unknown = headline == null || headline == VectorActivation.Headline.UNKNOWN,
                                warn = headline == VectorActivation.Headline.ENABLED_UNVERIFIED ||
                                    headline == VectorActivation.Headline.ACTIVE_DISABLED
                            )
                            Text(
                                stringResource(
                                    when (headline) {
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
                                ),
                                color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp
                            )
                        }
                        // What the headline above is built from: framework presence,
                        // manager-enabled state, scope contents, observed loads and
                        // observed spoofing are separate facts. "Enabled" alone never
                        // proves the module loaded (nor does a missing heartbeat prove
                        // it did not — see VectorActivation). Read-only evidence; our
                        // own package needs no scope entry for any of this.
                        if (uiState.hasProbed) {
                            XposedEvidenceLine(evidence = uiState.xposedEvidence)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        // The second spoofing method, stated as plainly as the first:
                        // installed/disabled/absent when the probe could answer,
                        // honestly unknown when it could not (no root to look).
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusIndicator(
                                active = uiState.magiskModuleStatus ==
                                    SpoofMethodConflict.MagiskModuleStatus.INSTALLED,
                                unknown = !uiState.hasProbed || uiState.magiskModuleStatus ==
                                    SpoofMethodConflict.MagiskModuleStatus.UNKNOWN
                            )
                            Text(
                                stringResource(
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
                                ),
                                color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp
                            )
                        }
                        if (uiState.hasProbed) {
                            Text(
                                text = stringResource(
                                    when (uiState.magiskModuleStatus) {
                                        SpoofMethodConflict.MagiskModuleStatus.INSTALLED ->
                                            R.string.spoof_method_magisk_installed_sub
                                        SpoofMethodConflict.MagiskModuleStatus.DISABLED ->
                                            R.string.spoof_method_magisk_disabled_sub
                                        SpoofMethodConflict.MagiskModuleStatus.ABSENT ->
                                            R.string.spoof_method_magisk_absent_sub
                                        SpoofMethodConflict.MagiskModuleStatus.UNKNOWN ->
                                            R.string.spoof_method_magisk_unknown_sub
                                    }
                                ),
                                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (uiState.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(onClick = onRefresh) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.logs_refresh),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            // The missing grants are not just reported: each one has its request button here,
            // so "no root" is not a dead end the user has to leave the screen to fix.
            if (uiState.hasProbed && (!uiState.isRooted || !uiState.shizukuGranted)) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!uiState.isRooted) {
                        CatsmokerOutlinedButton(onClick = onRequestRoot) {
                            Text(stringResource(R.string.gt_grant_root), fontSize = 12.sp)
                        }
                    }
                    if (!uiState.shizukuGranted) {
                        CatsmokerOutlinedButton(
                            onClick = { if (uiState.shizukuRunning) onRequestShizuku() else onOpenShizuku() }
                        ) {
                            Text(
                                stringResource(
                                    if (uiState.shizukuRunning) R.string.gt_grant_shizuku
                                    else R.string.gt_open_shizuku
                                ),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
            // Assignments that never reached Settings.Global are not active in any target app.
            // This state stays on screen until a publish actually lands.
            if (uiState.configPublishStatus == SpoofDeviceViewModel.ConfigPublishStatus.NO_PRIVILEGE ||
                uiState.configPublishStatus == SpoofDeviceViewModel.ConfigPublishStatus.FAILED
            ) {
                Spacer(modifier = Modifier.height(10.dp))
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
            if (uiState.isRefreshing) {
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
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
                Spacer(modifier = Modifier.height(CatsmokerSpacing.CardGap))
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

            Spacer(modifier = Modifier.height(CatsmokerSpacing.SectionGap))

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

            Spacer(modifier = Modifier.height(CatsmokerSpacing.CardGap))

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
                    title = stringResource(R.string.spoof_menu_diag),
                    subtitle = stringResource(R.string.spoof_menu_verify),
                    icon = Icons.Default.Troubleshoot,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(SpoofRoutes.SPOOF_DIAGNOSTICS) }
                )
            }

            Spacer(modifier = Modifier.height(CatsmokerSpacing.SectionGap))

            SectionLabel(stringResource(R.string.spoof_home_advanced))
            SectionCard {
                QuickActionButton(
                    title = stringResource(R.string.spoof_magisk_title),
                    subtitle = if (uiState.isGeneratingMagisk) stringResource(R.string.spoof_magisk_building) else stringResource(R.string.spoof_magisk_desc),
                    iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    iconContentColor = MaterialTheme.colorScheme.onSurface,
                    icon = { Icon(Icons.Default.FileDownload, null) },
                    onClick = {
                        // Unloaded store means the assignment lists are unknown,
                        // not empty — treat as potentially armed, never as clear.
                        if (
                            !uiState.storeLoaded ||
                            SpoofMethodConflict.needsGenerateConfirm(
                                moduleActive = uiState.moduleActive,
                                hasAssignments = uiState.assignments.isNotEmpty(),
                                hasLadders = uiState.rateAssignments.isNotEmpty()
                            )
                        ) {
                            confirmGenerate = true
                        } else {
                            onDownloadMagisk()
                        }
                    },
                    isFullWidth = true,
                    isLoading = uiState.isGeneratingMagisk
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                // Global rule: always show, gray when unsupported. Opening a root
                // manager without root can do nothing, so the tile stays visible
                // but disabled with the reason instead of disappearing.
                QuickActionButton(
                    title = stringResource(R.string.spoof_root_manager_title),
                    subtitle = if (uiState.isRooted) stringResource(R.string.spoof_root_manager_desc)
                    else stringResource(R.string.spoof_root_manager_need),
                    iconContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    iconContentColor = MaterialTheme.colorScheme.onSurface,
                    icon = { Icon(Icons.Default.Settings, null) },
                    onClick = onOpenRootManager,
                    isFullWidth = true,
                    enabled = uiState.isRooted,
                    modifier = Modifier.alpha(if (uiState.isRooted) 1f else 0.6f)
                )
            }
        }
    }
    // The exclusivity gate for the Magisk direction: Confirm starts the
    // generation the tap asked for; anything else drops it silently.
    if (confirmGenerate) {
        BlurredAlertDialog(
            onDismissRequest = { confirmGenerate = false },
            title = { Text(stringResource(R.string.spoof_method_confirm_generate_title)) },
            text = { Text(stringResource(R.string.spoof_method_confirm_generate_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmGenerate = false
                    onDownloadMagisk()
                }) { Text(stringResource(R.string.spoof_method_use_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmGenerate = false }) {
                    Text(stringResource(R.string.spoof_action_cancel))
                }
            }
        )
    }
}

@Composable
private fun SpoofMenuCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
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
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * Gray detail lines under the Xposed status row naming the evidence behind it.
 *
 * Framework presence, manager-enabled state, scope contents, observed loads and
 * observed spoofing are told apart here instead of collapsing into one dot: the
 * row above answers with the headline, these lines answer "how do you know, and
 * what is missing". Unknown stays unknown (no privilege to check reads as
 * unchecked, never as absent). Our own package being out of scope is the normal
 * state and gets no complaint line.
 */
@Composable
private fun XposedEvidenceLine(evidence: VectorActivation.Evidence) {
    val frameworkName = evidence.frameworkVersion?.let { "Vector $it" } ?: "Vector"
    val detail = when {
        // The manager row says disabled while a load is still provably observed: the
        // process started before the change and keeps the injected code until it dies.
        // Saying only "disabled" next to an ACTIVE headline was a contradiction.
        evidence.framework == VectorActivation.Framework.VECTOR &&
            evidence.loadedProof && evidence.moduleEnabled == false ->
            stringResource(R.string.spoof_home_xposed_disabled_but_loaded, frameworkName)
        // Proof without a readable framework (LSPosed has no CLI, or no root): the
        // observed load is real, and only the manager detail is missing. Saying
        // "nothing was verified" under an ACTIVE headline was false.
        evidence.loadedProof && evidence.framework != VectorActivation.Framework.VECTOR ->
            stringResource(R.string.spoof_home_xposed_loaded_nopriv)
        evidence.framework == VectorActivation.Framework.UNKNOWN ->
            stringResource(R.string.spoof_home_xposed_nopriv)
        evidence.framework == VectorActivation.Framework.ABSENT ->
            stringResource(R.string.spoof_home_xposed_nofw)
        else -> when (evidence.moduleEnabled) {
            true -> stringResource(R.string.spoof_home_xposed_active_detail, frameworkName)
            false -> stringResource(R.string.spoof_home_xposed_disabled_detail, frameworkName)
            null -> stringResource(R.string.spoof_home_xposed_unknown_detail, frameworkName)
        }
    }
    Text(
        text = detail,
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
        modifier = Modifier.padding(start = 16.dp, top = 2.dp)
    )
    // Second line: whether execution was observed at all. Individual target
    // package names and models stay on Diagnostics; this card answers status,
    // not per-app attribution.
    val observed: String? = when {
        // "Target loads" is reserved for actual target processes. The own heart-beat/load
        // is proof too, but calling it a target load was wrong on-device.
        evidence.loadedTargets.isNotEmpty() || evidence.logSpoofTargets.isNotEmpty() ->
            stringResource(R.string.spoof_home_xposed_loads_seen)
        evidence.heartbeatFresh || evidence.logOwnLoad ->
            stringResource(R.string.spoof_home_xposed_own_load_seen)
        evidence.framework == VectorActivation.Framework.VECTOR &&
            evidence.moduleEnabled == true ->
            stringResource(R.string.spoof_home_xposed_load_pending)
        else -> null
    }
    observed?.let {
        Text(
            text = it,
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            modifier = Modifier.padding(start = 16.dp, top = 2.dp)
        )
    }
    // Third line: the manager's scope, which used to be probed and then never shown.
    // Null means the scope could not be read — that stays silent rather than claiming
    // an empty scope. An empty set is a real, actionable state: the module is enabled
    // but no app is selected for it.
    val scope = evidence.scopePackages
    if (evidence.framework == VectorActivation.Framework.VECTOR && scope != null) {
        Text(
            text = if (scope.isEmpty()) {
                stringResource(R.string.spoof_home_xposed_scope_empty)
            } else {
                stringResource(R.string.spoof_home_xposed_scope_count, scope.size)
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            modifier = Modifier.padding(start = 16.dp, top = 2.dp)
        )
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

@Composable
fun StatusIndicator(active: Boolean, unknown: Boolean = false, warn: Boolean = false) {
    Box(
        modifier = Modifier.padding(end = 8.dp).size(8.dp).clip(RoundedCornerShape(4.dp))
            .background(
                when {
                    unknown -> Color.Gray
                    warn -> Color(0xFFFFB300)
                    active -> Color.Green
                    else -> Color.Red
                }
            )
    )
}
