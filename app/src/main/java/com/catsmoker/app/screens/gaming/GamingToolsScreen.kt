package com.catsmoker.app.screens.gaming

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.integrations.ads.GamingToolsBanner
import com.catsmoker.app.application.distribution.VariantCapabilities
import com.catsmoker.app.screens.gaming.GamingToolsViewModel
import com.catsmoker.app.screens.gaming.apps.AutoForceStopUsageNotice
import com.catsmoker.app.screens.gaming.cleaning.CleaningContent
import com.catsmoker.app.screens.gaming.cleaning.CleaningFeature
import com.catsmoker.app.screens.gaming.compilation.AppBoosterContent
import com.catsmoker.app.screens.gaming.compilation.BoosterRun
import com.catsmoker.app.screens.gaming.compilation.BoosterState
import com.catsmoker.app.screens.gaming.compilation.CompileScope
import com.catsmoker.app.screens.gaming.components.AppPickerDialog
import com.catsmoker.app.screens.gaming.components.ExpandableToolCard
import com.catsmoker.app.screens.gaming.components.FeatureToggleCard
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.screens.gaming.components.backgroundDataInfo
import com.catsmoker.app.screens.gaming.components.backgroundNetworkIcon
import com.catsmoker.app.screens.gaming.crosshair.CrosshairCardContent
import com.catsmoker.app.screens.gaming.crosshair.CrosshairDesignerSheet
import com.catsmoker.app.screens.gaming.crosshair.CrosshairStyleViewModel
import com.catsmoker.app.screens.gaming.display.DisplayCard
import com.catsmoker.app.screens.gaming.graphics.AngleDriverOptions
import com.catsmoker.app.screens.gaming.graphics.AnimationScaleKind
import com.catsmoker.app.screens.gaming.graphics.DeveloperOptionsContent
import com.catsmoker.app.screens.gaming.graphics.GameDeveloperOptions
import com.catsmoker.app.screens.gaming.graphics.HwuiRendererCard
import com.catsmoker.app.screens.gaming.graphics.ResolutionChangerContent
import com.catsmoker.app.screens.gaming.graphics.ResolutionMode
import com.catsmoker.app.screens.gaming.audio.GamingAudioControls
import com.catsmoker.app.screens.gaming.audio.AudioBoostController

import com.catsmoker.app.screens.gaming.mode.FixedPerformanceModeCard
import com.catsmoker.app.screens.gaming.mode.GamingModeCard
import com.catsmoker.app.screens.gaming.mode.GamingModeRecovery
import com.catsmoker.app.screens.gaming.mode.GamingModeReport
import com.catsmoker.app.screens.gaming.mode.GamingModeState
import com.catsmoker.app.screens.gaming.mode.SuspensionRescueDialog
import com.catsmoker.app.screens.gaming.network.BackgroundDataContent
import com.catsmoker.app.screens.gaming.network.DnsContent
import com.catsmoker.app.screens.gaming.network.DnsFeature
import com.catsmoker.app.screens.gaming.performanceoverlay.OverlayCardContent
import com.catsmoker.app.screens.gaming.performanceoverlay.OverlayCustomizeSheet
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.platform.permissions.RequirementRules
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import com.catsmoker.app.ui.components.NoticeTone
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionLabel
import com.catsmoker.app.ui.components.SectionRail
import com.catsmoker.app.ui.components.SectionTab
import com.catsmoker.app.ui.components.SectionTabRow
import com.catsmoker.app.ui.theme.CatsmokerSpacing
import com.catsmoker.app.ui.theme.CatsmokerTheme
import java.io.File
import com.catsmoker.app.ui.components.BlurredAlertDialog
import kotlinx.coroutines.launch

/**
 * Columns in "Your Games".
 *
 * The library itself is no longer drawn here: it moved into [GamingProfileSelector] and its
 * modal sheet, so a large collection cannot push the optimization cards below the fold and the
 * profile being edited stays visible from every section.
 */

/**
 * The workspace's six peer views.
 *
 * Each carries a one-word tab label rather than its full heading. The long headings
 * ("GRAPHICS & DISPLAY", "NETWORK & QUIET") are section titles inside the content pane; as tab
 * captions they forced a 2274 dp chip strip into a 954 dp row, so the switcher clipped its own
 * navigation. `name` is the saved-state key and stays stable across label changes.
 */
private enum class GamingSection(@StringRes val tabLabel: Int, val icon: ImageVector) {
    PROFILE(R.string.gt_tab_profile, Icons.Default.Tune),
    GRAPHICS(R.string.gt_tab_display, Icons.Default.Monitor),
    PERFORMANCE(R.string.gt_tab_speed, Icons.Default.Speed),
    AUDIO(R.string.gt_tab_audio, Icons.Default.VolumeUp),
    OVERLAYS(R.string.gt_tab_overlays, Icons.Default.Layers),
    NETWORK(R.string.gt_tab_network, Icons.Default.Wifi),
    MAINTENANCE(R.string.gt_tab_cleanup, Icons.Default.CleaningServices)
}
/** The image types the crosshair importer validates; anything else is refused before it is read. */
private val IMPORT_MIME_TYPES = arrayOf("image/png", "image/jpeg", "image/webp")

@Composable
fun GamingToolsRoute(
    onBack: () -> Unit,
    onOpenCrosshairLibrary: () -> Unit,
    initialSectionId: String? = null
) {
    val viewModel: GamingToolsViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val suspensionRescue by viewModel.suspensionRescue.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // One gate for every tool on this surface: each action asks the live OS state first and,
    // when something is missing, shows the actionable requirement dialog instead of running.
    val requester = rememberRequirementRequester()
    val storageRequirement: FeatureRequirement =
        when (RequirementRules.storageRequirement(Build.VERSION.SDK_INT, VariantCapabilities.HAS_ALL_FILES_ACCESS)) {
            AppPermission.ALL_FILES -> FeatureRequirement.Android(AppPermission.ALL_FILES)
            AppPermission.LEGACY_STORAGE -> FeatureRequirement.Android(AppPermission.LEGACY_STORAGE)
            // Neither storage channel exists on this device/flavor: report the modern requirement
            // as unsupported, which lets the AnyOf below fall back to the privileged channel.
            else -> FeatureRequirement.Android(AppPermission.ALL_FILES)
        }
    // The cleaner works through either channel, so the gate is satisfied by any one of them.
    val cleanerRequirements = listOf(
        FeatureRequirement.AnyOf(listOf(storageRequirement, FeatureRequirement.RootOrShizuku))
    )
    val privilegedRequirements = listOf(FeatureRequirement.RootOrShizuku)
    // App inventory is a separate opt-in from privilege: the sweep needs both.
    val boosterRequirements = listOf(
        FeatureRequirement.RootOrShizuku,
        FeatureRequirement.Consent(GamingAccessConsent.INVENTORY)
    )
    val secureSettingsRequirements = listOf(FeatureRequirement.RootOrShizukuOrWriteSecureSettings)
    // Configuration-aware: the dialog's title follows the current language, not the one captured
    // when the composition first read LocalContext.
    val resources = androidx.compose.ui.platform.LocalResources.current
    val gated: (List<FeatureRequirement>, Int, () -> Unit) -> Unit = remember(requester, resources) {
        { reqs, titleRes, action -> requester.request(reqs, resources.getString(titleRes), action) }
    }
    // The Glyph strip mirrors the loading bar on this screen. Once the screen is no longer
    // visible there is nothing left to mirror, so the LEDs are dropped rather than left running
    // behind the game the user just switched to. A service connection must never outlive the
    // surface it belongs to.
    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onHostStopped()
        }
        if (owner != null) owner.lifecycle.addObserver(observer)
        onDispose {
            if (owner != null) owner.lifecycle.removeObserver(observer)
            viewModel.onHostStopped()
        }
    }
    // Re-read live privilege, overlay/service state and system settings whenever the screen comes
    // back (e.g. from a permission or Developer Options screen), never trusting the old snapshot.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPrivilegeState()
                viewModel.syncState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val gamingState by viewModel.gamingState.collectAsStateWithLifecycle()
    val gamingReport by viewModel.gamingReport.collectAsStateWithLifecycle()
    val gamingRecovery by viewModel.gamingRecovery.collectAsStateWithLifecycle()
    val isGamingSessionOpen by viewModel.isGamingSessionOpen.collectAsStateWithLifecycle()
    val suspendedPackages by viewModel.suspendedPackages.collectAsStateWithLifecycle()
    val isFixedPerformanceMode by viewModel.isFixedPerformanceMode.collectAsStateWithLifecycle()
    val boosterLog by viewModel.boosterLog.collectAsStateWithLifecycle()
    val boosterState by viewModel.boosterState.collectAsStateWithLifecycle()
    val boosterHistory by viewModel.boosterHistory.collectAsStateWithLifecycle()
    val animationScales by viewModel.animationScales.collectAsStateWithLifecycle()
    val alwaysFinishActivities by viewModel.alwaysFinishActivities.collectAsStateWithLifecycle()
    val backgroundProcessLimit by viewModel.backgroundProcessLimit.collectAsStateWithLifecycle()
    val gameDevOptions by viewModel.gameDevOptions.collectAsStateWithLifecycle()
    val interventionDownscale by viewModel.interventionDownscale.collectAsStateWithLifecycle()
    val pointerSpeedChoice by viewModel.pointerSpeedChoice.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.toasts.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    GamingToolsScreen(
        uiState = uiState,
        audioBoostController = viewModel.audioEffects,
        initialSectionId = initialSectionId,
        gamingState = gamingState,
        gamingReport = gamingReport,
        gamingRecovery = gamingRecovery,
        isGamingSessionOpen = isGamingSessionOpen,
        suspendedPackages = suspendedPackages,
        isFixedPerformanceMode = isFixedPerformanceMode,
        boosterLog = boosterLog,
        boosterState = boosterState,
        boosterHistory = boosterHistory,
        animationScales = animationScales,
        alwaysFinishActivities = alwaysFinishActivities,
        backgroundProcessLimit = backgroundProcessLimit,
        gameDevOptions = gameDevOptions,
        interventionDownscale = interventionDownscale,
        pointerSpeedChoice = pointerSpeedChoice,
        onToggleOverlay = { enable ->
            if (enable) {
                gated(listOf(FeatureRequirement.Android(AppPermission.OVERLAY)), R.string.gt_tool_fps_title) {
                    viewModel.toggleOverlay(true)
                }
            } else {
                viewModel.toggleOverlay(false)
            }
        },
        onSetOverlayMoveMode = { enable ->
            // Entering move mode draws a draggable window on top of other apps, so it needs the
            // same live overlay grant the toggle does — a revoked grant must not silently no-op.
            if (enable) {
                gated(listOf(FeatureRequirement.Android(AppPermission.OVERLAY)), R.string.gt_tool_fps_title) {
                    viewModel.setOverlayMoveMode(true)
                }
            } else {
                viewModel.setOverlayMoveMode(false)
            }
        },
        onResetOverlayPosition = viewModel::resetOverlayPosition,
        onToggleCrosshair = { enable ->
            if (enable) {
                gated(listOf(FeatureRequirement.Android(AppPermission.OVERLAY)), R.string.gt_tool_crosshair_title) {
                    viewModel.toggleCrosshair(true)
                }
            } else {
                viewModel.toggleCrosshair(false)
            }
        },
        onOpenCrosshairLibrary = onOpenCrosshairLibrary,
        onSetCrosshairMoveMode = { enable ->
            if (enable) {
                gated(listOf(FeatureRequirement.Android(AppPermission.OVERLAY)), R.string.gt_tool_crosshair_title) {
                    viewModel.setCrosshairMoveMode(true)
                }
            } else {
                viewModel.setCrosshairMoveMode(false)
            }
        },
        onRecentreCrosshair = viewModel::recentreCrosshair,
        onSetBackgroundDataRestriction = { enable ->
            if (enable) {
                gated(privilegedRequirements, R.string.gt_tool_net_title) {
                    viewModel.setBackgroundDataRestriction(true)
                }
            } else {
                viewModel.setBackgroundDataRestriction(false)
            }
        },
        onToggleDnd = { enable ->
            if (enable) {
                gated(listOf(FeatureRequirement.Android(AppPermission.DO_NOT_DISTURB)), R.string.gt_tool_dnd_title) {
                    viewModel.toggleDnd(true)
                }
            } else {
                viewModel.toggleDnd(false)
            }
        },
        onPerformMaintenance = { categories ->
            gated(cleanerRequirements, R.string.gt_tool_cleaner_title) {
                viewModel.onPerformMaintenance(categories)
            }
        },
        onScanJunk = {
            gated(cleanerRequirements, R.string.gt_tool_cleaner_title) {
                viewModel.scanForJunk()
            }
        },
        onRequestPrivilege = {
            gated(privilegedRequirements, R.string.gt_tool_cleaner_title) {}
        },
        gate = gated,
        onSetCleanSchedule = { enabled ->
            if (enabled) {
                gated(cleanerRequirements, R.string.gt_tool_cleaner_title) {
                    viewModel.setCleanSchedule(true)
                }
            } else {
                viewModel.setCleanSchedule(false)
            }
        },
        onSetCleanInterval = viewModel::setCleanInterval,
        onAddCleanerKeepEntry = viewModel::addCleanerKeepEntry,
        onRemoveCleanerKeepEntry = viewModel::removeCleanerKeepEntry,
        onAddCleanerCleanPattern = viewModel::addCleanerCleanPattern,
        onRemoveCleanerCleanPattern = viewModel::removeCleanerCleanPattern,
        onGrantStorageAccess = {
            // AnyOf, not storage-only: on a build with no all-files mechanism the same button
            // offers the privileged channel instead of a requirement that cannot be satisfied.
            gated(cleanerRequirements, R.string.gt_tool_cleaner_title) {
                viewModel.scanForJunk()
            }
        },
        onActivateGamingMode = {
            // Priv/core only: the app-list opt-in gates the freeze sweep inside the engine, and the
            // report names it as a skipped tweak. Requiring it here would refuse Gaming Mode to
            // every user who declined the inventory.
            gated(privilegedRequirements, R.string.gt_gm_title) {
                viewModel.activateGamingMode()
            }
        },
        onDeactivateGamingMode = viewModel::deactivateGamingMode,
        onForceClearGamingMode = viewModel::forceClearGamingMode,
        onRestoreGamingApps = viewModel::restoreSuspendedApps,
        onOpenSuspensionRescue = viewModel::openSuspensionRescue,
        onBoostRam = {
            gated(privilegedRequirements, R.string.gt_tool_cleaner_title) {
                viewModel.boostRam()
            }
        },
        onTrimStorage = {
            gated(privilegedRequirements, R.string.gt_tool_cleaner_title) {
                viewModel.trimStorage()
            }
        },
        onRunBooster = { force ->
            gated(boosterRequirements, R.string.gt_tool_booster_title) {
                viewModel.runBooster(force)
            }
        },
        onStopBooster = viewModel::stopBooster,
        onSetDexoptSchedule = { enabled ->
            if (enabled) {
                gated(boosterRequirements, R.string.gt_tool_booster_title) {
                    viewModel.setDexoptSchedule(true)
                }
            } else {
                viewModel.setDexoptSchedule(false)
            }
        },
        onSetDexoptInterval = viewModel::setDexoptInterval,
        onToggleFixedPerformance = { enabled ->
            if (enabled) {
                gated(privilegedRequirements, R.string.gt_tool_devopts_title) {
                    viewModel.toggleFixedPerformance(true)
                }
            } else {
                viewModel.toggleFixedPerformance(false)
            }
        },
        onSetInterventionDownscale = viewModel::setInterventionDownscale,
        onSetPointerSpeedChoice = viewModel::setPointerSpeedChoice,
        onBoostChange = viewModel::onBoostChange,
        onSetAnimationScale = { scale, value ->
            gated(secureSettingsRequirements, R.string.gt_tool_devopts_title) {
                viewModel.setAnimationScale(scale, value)
            }
        },
        onToggleAlwaysFinish = { enabled ->
            gated(secureSettingsRequirements, R.string.gt_tool_devopts_title) {
                viewModel.toggleAlwaysFinish(enabled)
            }
        },
        onToggleBackgroundLimit = { enabled ->
            gated(secureSettingsRequirements, R.string.gt_tool_devopts_title) {
                viewModel.toggleBackgroundLimit(enabled)
            }
        },
        onSetForcePeakRefreshRate = { enabled ->
            // RefreshRateController writes through root/Shizuku OR a granted WRITE_SETTINGS, so
            // gating on privilege alone blocked a device that could actually make the change.
            gated(listOf(FeatureRequirement.RootOrShizukuOrWriteSettings), R.string.gt_tool_devopts_title) {
                viewModel.setForcePeakRefreshRate(enabled)
            }
        },
        onSetGameDefaultFrameRateDisabled = { enabled ->
            gated(privilegedRequirements, R.string.gt_tool_devopts_title) {
                viewModel.setGameDefaultFrameRateDisabled(enabled)
            }
        },
        onSelectAnglePackage = viewModel::selectAnglePackage,
        onSetAngleDriver = { driver ->
            gated(privilegedRequirements, R.string.gt_tool_devopts_title) {
                viewModel.setAngleDriver(driver)
            }
        },
        onOpenDeveloperOptions = {
            gated(listOf(FeatureRequirement.Android(AppPermission.DEVELOPER_OPTIONS)), R.string.gt_tool_devopts_title) {
                // ACTION_APPLICATION_DEVELOPMENT_SETTINGS is the Developer options screen itself. On
                // a device where it has never been unlocked the Activity does not exist, so the
                // fallback is the top-level Settings app — from which the user can reach it.
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                } catch (_: Exception) {
                    try {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, R.string.gt_dialog_no_dev_options, Toast.LENGTH_LONG).show()
                    }
                }
            }
        },
        onRefreshDns = viewModel::refreshDnsStatus,
        onRefreshBackgroundData = viewModel::refreshBackgroundDataStatus,
        onApplyDnsProvider = { provider ->
            gated(secureSettingsRequirements, R.string.gt_tool_net_title) {
                viewModel.applyDnsProvider(provider)
            }
        },
        onSetDnsAutomatic = {
            gated(secureSettingsRequirements, R.string.gt_tool_net_title) {
                viewModel.setDnsAutomatic()
            }
        },
        onDisableDns = {
            gated(secureSettingsRequirements, R.string.gt_tool_net_title) {
                viewModel.disableDns()
            }
        },
        onMeasureDnsPing = viewModel::measureDnsPing,
        onLaunchGame = viewModel::launchGame,
        onSelectGame = viewModel::toggleGameSelection,
        onGlobalSelection = { viewModel.selectGame(null) },
        onOptimizeGame = { pkg ->
            gated(privilegedRequirements, R.string.gt_tool_booster_title) {
                viewModel.optimizeGame(pkg)
            }
        },
        onCompileScopeChange = viewModel::onCompileScopeChange,
        onRemoveGame = viewModel::removeGameFromLibrary,
        onAddGameClicked = viewModel::onAddGameClicked,
        onToggleAutoForceStop = { enabled ->
            if (enabled) {
                gated(
                    listOf(
                        FeatureRequirement.RootOrShizuku,
                        FeatureRequirement.Android(AppPermission.USAGE),
                        FeatureRequirement.Consent(com.catsmoker.app.application.privacy.GamingAccessConsent.USAGE)
                    ),
                    R.string.gt_tool_afs_title
                ) {
                    viewModel.toggleAutoForceStop(true)
                }
            } else {
                viewModel.toggleAutoForceStop(false)
            }
        },
        onShowSuspendPicker = viewModel::showSuspendPicker,
        onRemoveExtraSuspendPackage = viewModel::removeExtraSuspendPackage,
        onShowSuspendExemptPicker = viewModel::showSuspendExemptPicker,
        onRemoveSuspendExemptPackage = viewModel::removeSuspendExemptPackage,
        onToggleGameSession = { enabled ->
            if (enabled) {
                gated(
                    listOf(
                        FeatureRequirement.RootOrShizuku,
                        FeatureRequirement.Android(AppPermission.USAGE),
                        FeatureRequirement.Consent(com.catsmoker.app.application.privacy.GamingAccessConsent.USAGE)
                    ),
                    R.string.gt_gm_title
                ) {
                    viewModel.toggleGameSession(true)
                }
            } else {
                viewModel.toggleGameSession(false)
            }
        },
        onToggleGamingModeAdvanced = viewModel::toggleGamingModeAdvanced,
        
        onResWidthChange = viewModel::onResWidthChange,
        onResHeightChange = viewModel::onResHeightChange,
        onResDpiChange = viewModel::onResDpiChange,
        onResolutionModeSelected = viewModel::onResolutionModeSelected,
        onResolutionPercentChange = viewModel::onResolutionPercentChange,
        onResolutionPercentCommitted = viewModel::onResolutionPercentCommitted,
        onApplyResolution = {
            gated(listOf(FeatureRequirement.RootOrShizuku), R.string.gt_tool_screen_title) {
                viewModel.applyResolutionChanges()
            }
        },
        onResetResolution = {
            gated(listOf(FeatureRequirement.RootOrShizuku), R.string.gt_tool_screen_title) {
                viewModel.resetResolutionChanges()
            }
        },
        onBack = onBack,
        onSync = {
            viewModel.refreshPrivilegeState()
            viewModel.syncState()
            viewModel.syncGames()
        }
    )
    RequirementDialog(requester = requester)
    if (uiState.isPickingGame) {
        AppPickerDialog(
            apps = uiState.allApps,
            onDismiss = viewModel::dismissGamePicker,
            onAppSelected = viewModel::addGameToLibrary,
            titleRes = R.string.gt_picker_add_game
        )
    }
    if (uiState.isPickingSuspendPackage) {
        AppPickerDialog(
            apps = uiState.allApps,
            onDismiss = viewModel::dismissSuspendPicker,
            onAppSelected = viewModel::toggleExtraSuspendPackage,
            titleRes = R.string.gt_picker_add_freeze
        )
    }
    if (uiState.isPickingSuspendExemptPackage) {
        AppPickerDialog(
            // Unlike the freeze picker (user-installed apps only), this one lists the sweep's
            // full reach: curated preinstalled apps may need keeping too, and a list that hides
            // them would leave exactly the reported YouTube-in-the-library case unsolved.
            apps = uiState.suspendExemptCandidateApps,
            onDismiss = viewModel::dismissSuspendExemptPicker,
            onAppSelected = viewModel::toggleSuspendExemptPackage,
            titleRes = R.string.gt_picker_add_keep
        )
    }
    suspensionRescue?.let { state ->
        SuspensionRescueDialog(
            state = state,
            onDismiss = viewModel::closeSuspensionRescue,
            onRestore = viewModel::restoreSelectedSuspensions
        )
    }
    if (uiState.showAggressiveCleanWarning) {
        BlurredAlertDialog(
            onDismissRequest = viewModel::dismissAggressiveCleanWarning,
            title = { Text(stringResource(R.string.gt_dialog_aggressive_title)) },
            text = { Text(stringResource(R.string.gt_dialog_aggressive_text)) },
            confirmButton = { TextButton(onClick = viewModel::confirmAggressiveClean) { Text(stringResource(R.string.gt_dialog_clean)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissAggressiveCleanWarning) { Text(stringResource(R.string.gt_dialog_cancel)) } }
        )
    }
    
    // The ViewModel decides when a target needs confirming and supplies the concrete reason — an
    // aspect ratio the panel does not have, a size above native, or an unreadable panel — so the
    // dialog states the actual hazard rather than a generic "are you sure".
    uiState.resWarning?.let { warning ->
        BlurredAlertDialog(
            onDismissRequest = viewModel::dismissResWarning,
            title = { Text(stringResource(R.string.gt_dialog_res_title)) },
            text = { Text(warning) },
            confirmButton = { TextButton(onClick = viewModel::confirmResWarning) { Text(stringResource(R.string.gt_dialog_apply)) } },
            dismissButton = { TextButton(onClick = viewModel::dismissResWarning) { Text(stringResource(R.string.gt_dialog_cancel)) } }
        )
    }
}
@Composable
fun GamingToolsScreen(
    uiState: GamingToolsViewModel.UiState,
    /**
     * The process-scoped 10-band EQ/boost owner. Defaulted so previews and callers that do not
     * show the audio card stay source-compatible; the route always passes the real instance.
     */
    audioBoostController: AudioBoostController? = null,
    /**
     * Section to reveal on first composition, from a deep link or the overlay's placeholder pill;
     * null keeps the screen's own default.
     */
    initialSectionId: String? = null,
    gamingState: GamingModeState,
    gamingReport: GamingModeReport,
    gamingRecovery: GamingModeRecovery,
    isGamingSessionOpen: Boolean,
    suspendedPackages: Set<String>,
    isFixedPerformanceMode: Boolean,
    boosterLog: List<String>,
    boosterState: BoosterState,
    boosterHistory: List<BoosterRun>,
    animationScales: Triple<Float, Float, Float>,
    alwaysFinishActivities: Boolean,
    backgroundProcessLimit: Boolean,
    gameDevOptions: GameDeveloperOptions.State,
    /** Render scale for the next Gaming Mode activation, or null for full resolution. */
    interventionDownscale: Float?,
    /** Touch speed for the next activation, or null for stock (untouched). */
    pointerSpeedChoice: Int?,
    onToggleOverlay: (Boolean) -> Unit,
    onSetOverlayMoveMode: (Boolean) -> Unit,
    onResetOverlayPosition: () -> Unit,
    onToggleCrosshair: (Boolean) -> Unit,
    onOpenCrosshairLibrary: () -> Unit,
    onSetCrosshairMoveMode: (Boolean) -> Unit,
    onRecentreCrosshair: () -> Unit,
    onSetBackgroundDataRestriction: (Boolean) -> Unit,
    onToggleDnd: (Boolean) -> Unit,
    onPerformMaintenance: (List<CleaningFeature.Category>) -> Unit,
    onScanJunk: () -> Unit,
    onSetCleanSchedule: (Boolean) -> Unit,
    /** Retunes the interval of the recurring sweep (hours, one of CleanerScheduleStore.INTERVAL_CHOICES). */
    onSetCleanInterval: (Int) -> Unit,
    onAddCleanerKeepEntry: (String) -> Unit,
    onRemoveCleanerKeepEntry: (String) -> Unit,
    onAddCleanerCleanPattern: (String) -> Unit,
    onRemoveCleanerCleanPattern: (String) -> Unit,
    onGrantStorageAccess: () -> Unit,
    /** Asks for the Root/Shizuku channel the cleaner needs to reach `Android/data`. */
    onRequestPrivilege: () -> Unit,
    /**
     * The one live requirement gate for this surface. Every action routes through it: when a
     * requirement is missing the dialog offers its own grant button, and the action only runs
     * once the OS reports the requirement satisfied. Defaulted for previews.
     */
    gate: (List<FeatureRequirement>, Int, () -> Unit) -> Unit = { _, _, action -> action() },
    onActivateGamingMode: () -> Unit,
    onDeactivateGamingMode: () -> Unit,
    /** Closes an interrupted session even when one value cannot be put back. */
    onForceClearGamingMode: () -> Unit,
    onRestoreGamingApps: () -> Unit,
    onOpenSuspensionRescue: () -> Unit,
    onBoostRam: () -> Unit,
    onTrimStorage: () -> Unit,
    /** Starts an App Compile sweep over the selected scope; the flag is the card's "force" box. */
    onRunBooster: (Boolean) -> Unit,
    onStopBooster: () -> Unit,
    /** Enrolls or removes the recurring dexopt sweep in WorkManager. */
    onSetDexoptSchedule: (Boolean) -> Unit,
    /** Retunes the interval of the recurring sweep (hours, one of DexoptScheduleStore.INTERVAL_CHOICES). */
    onSetDexoptInterval: (Int) -> Unit,
    onBoostChange: (Int) -> Unit,
    onSetAnimationScale: (AnimationScaleKind, Float) -> Unit,
    onToggleAlwaysFinish: (Boolean) -> Unit,
    onToggleBackgroundLimit: (Boolean) -> Unit,
    onSetForcePeakRefreshRate: (Boolean) -> Unit,
    onSetGameDefaultFrameRateDisabled: (Boolean) -> Unit,
    onSelectAnglePackage: (String?) -> Unit,
    onSetAngleDriver: (AngleDriverOptions.Driver) -> Unit,
    /** Opens Android's Developer options screen for the switches this app cannot reach itself. */
    onOpenDeveloperOptions: () -> Unit,
    onRefreshDns: () -> Unit,
    /** Re-reads the Data Saver / app-block state after a privilege grant. */
    onRefreshBackgroundData: () -> Unit = {},
    onApplyDnsProvider: (DnsFeature.Provider) -> Unit,
    onSetDnsAutomatic: () -> Unit,
    onDisableDns: () -> Unit,
    onMeasureDnsPing: () -> Unit,
    onToggleFixedPerformance: (Boolean) -> Unit,
    /** Chooses the render scale (or null for full resolution) for the next activation. */
    onSetInterventionDownscale: (Float?) -> Unit,
    /** Chooses the touch speed (or null for stock) for the next activation. */
    onSetPointerSpeedChoice: (Int?) -> Unit,
    onLaunchGame: (String) -> Unit,
    onSelectGame: (String) -> Unit = {},
    onGlobalSelection: () -> Unit = {},
    onRemoveGame: (String) -> Unit,
    onOptimizeGame: (String) -> Unit,
    /** Switches which set the App Compile card would cover. Selects only; it starts nothing. */
    onCompileScopeChange: (CompileScope) -> Unit,
    onAddGameClicked: () -> Unit,
    onToggleAutoForceStop: (Boolean) -> Unit,
    onShowSuspendPicker: () -> Unit,
    onRemoveExtraSuspendPackage: (String) -> Unit,
    onShowSuspendExemptPicker: () -> Unit,
    onRemoveSuspendExemptPackage: (String) -> Unit,
    onToggleGameSession: (Boolean) -> Unit,
    /** Opens or closes the Gaming Mode card's Advanced group (both app pickers). */
    onToggleGamingModeAdvanced: () -> Unit,
    
    onResWidthChange: (String) -> Unit,
    onResHeightChange: (String) -> Unit,
    onResDpiChange: (String) -> Unit,
    onResolutionModeSelected: (ResolutionMode) -> Unit,
    onResolutionPercentChange: (Int) -> Unit,
    onResolutionPercentCommitted: () -> Unit,
    onApplyResolution: () -> Unit,
    onResetResolution: () -> Unit,
    onBack: () -> Unit,
    onSync: () -> Unit,
) {
    // Recomputed here so the content can gate its own inline notices without threading the list.
    val privilegedRequirements = listOf(FeatureRequirement.RootOrShizuku)
    val storageRequirementExists =
        RequirementRules.storageRequirement(
            Build.VERSION.SDK_INT,
            VariantCapabilities.HAS_ALL_FILES_ACCESS
        ) != null
    val isActive = gamingState is GamingModeState.Active
    val isBusy = gamingState is GamingModeState.Enabling ||
        gamingState is GamingModeState.Disabling ||
        gamingState is GamingModeState.Checking
    LaunchedEffect(Unit) { onSync() }
    val hasPrivilege = uiState.isRooted || uiState.isShizukuActive
    val selectedGame = remember(uiState.games, uiState.selectedGamePkg) {
        uiState.games.firstOrNull { it.packageName == uiState.selectedGamePkg }
    }
    val compileTargets = remember(uiState.games, uiState.selectedGamePkg) { uiState.compileTargets }
    // The workspace's sections are a pager, so a horizontal swipe changes section the way a tap
    // on the tab strip does. The pager is the one source of truth for "which section is open":
    // the strip and the wide-window rail read their highlight back from it and write to it with
    // `animateScrollToPage`, so a tap, a swipe, a tool-search hit and a deep link all end in the
    // same state. `rememberPagerState` is saveable, so a rotation or process restore keeps the
    // section the user was on instead of dropping back to Profile.
    val sectionPagerState = rememberPagerState(
        initialPage = remember(initialSectionId) {
            GamingSection.entries.indexOfFirst { it.name == initialSectionId }.coerceAtLeast(0)
        },
        pageCount = { GamingSection.entries.size }
    )
    val sectionScope = rememberCoroutineScope()
    val goToSection: (Int) -> Unit = { index ->
        if (index in GamingSection.entries.indices) {
            sectionScope.launch { sectionPagerState.animateScrollToPage(index) }
        }
    }
    // A page that scrolls out of the viewport is disposed, so each section's scroll offset is
    // kept here by section name and restored when the user swipes back to it.
    val sectionStates = rememberSaveableStateHolder()
    // The collection is a sheet, opened by an explicit tap on the profile selector. Its own
    // search and popup state live with it, so dismissing the sheet resets them.
    var showGamePicker by rememberSaveable { mutableStateOf(false) }
    var showAutomation by rememberSaveable { mutableStateOf(false) }
    var showToolSearch by rememberSaveable { mutableStateOf(false) }
    // One style view model for this screen: the card, the designer sheet and the import launcher all
    // edit the same persisted style, and two instances would show two different previews of it.
    val crosshairStyleViewModel: CrosshairStyleViewModel = hiltViewModel()
    var showCrosshairDesigner by rememberSaveable { mutableStateOf(false) }
    // The overlay's layout, appearance, graphs and position all live in one sheet, the way the
    // crosshair's customisation lives in its designer.
    var showOverlayCustomize by rememberSaveable { mutableStateOf(false) }
    // OpenDocument rather than GetContent: it hands back a URI this app can read once, with no broad
    // storage permission, and the picker is filtered to the three image types the importer accepts.
    val crosshairImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) crosshairStyleViewModel.importImage(uri)
    }
    if (showAutomation) {
        com.catsmoker.app.screens.gaming.automation.AutomationDialog(
            selectedGame = selectedGame,
            canApply = hasPrivilege && !isBusy && !isActive && !isGamingSessionOpen && !gamingRecovery.isNeeded,
            batteryExempt = uiState.batteryExempt,
            backendLabel = when {
                uiState.isRooted -> stringResource(R.string.gt_command_backend_uid, "Root", 0)
                uiState.isShizukuActive && uiState.authorizedShizukuUid != null ->
                    stringResource(R.string.gt_command_backend_uid, "Shizuku", uiState.authorizedShizukuUid)
                uiState.authorizedShizukuUid != null -> stringResource(R.string.gt_automation_backend_unverified, uiState.authorizedShizukuUid)
                else -> stringResource(R.string.gt_command_backend_unavailable)
            },
            onApply = onActivateGamingMode,
            onDismiss = { showAutomation = false }
        )
    }
    if (showOverlayCustomize) {
        OverlayCustomizeSheet(
            onDismiss = { showOverlayCustomize = false },
            isRunning = uiState.isOverlayRunning,
            isMoveMode = uiState.isOverlayMoveMode,
            isMoved = uiState.isOverlayMoved,
            onSetMoveMode = onSetOverlayMoveMode,
            onReset = onResetOverlayPosition
        )
    }
    if (showCrosshairDesigner) {
        CrosshairDesignerSheet(
            onDismiss = { showCrosshairDesigner = false },
            isRunning = uiState.isCrosshairRunning,
            isMoveMode = uiState.isCrosshairMoveMode,
            isOffCentre = uiState.isCrosshairOffCentre,
            onSetMoveMode = onSetCrosshairMoveMode,
            onRecentre = onRecentreCrosshair,
            viewModel = crosshairStyleViewModel
        )
    }
    ScreenScaffold(
        title = stringResource(R.string.Gaming_tools_title),
        onBack = onBack,
        trailingContent = {
            // Recognition over recall: six sections is past the point where a user can guess
            // which one holds "refresh rate", and the header has the space for the answer.
            IconButton(
                onClick = { showToolSearch = true },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = stringResource(R.string.gt_search_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            com.catsmoker.app.screens.gaming.automation.AutomationEntry(onClick = { showAutomation = true })
        }
    ) {
        if (showToolSearch) {
            com.catsmoker.app.screens.gaming.components.ToolSearchDialog(
                onDismiss = { showToolSearch = false },
                onOpenSection = { id ->
                    // A search hit names a section rather than an index; animating there reads as
                    // navigation and keeps the tab strip in step with the page that lands.
                    goToSection(GamingSection.entries.indexOfFirst { it.name == id })
                }
            )
        }
        val profile: @Composable ColumnScope.(Boolean, Boolean) -> Unit = { wide, twoColumn ->
            // The caption wraps to two lines on a 411 dp phone, where it used to land flush
            // against the GAMING MODE label below it — the two lines of dot-matrix text read as
            // one crowded block. LabelGap separates a heading from the block it introduces, so
            // the caption takes it as bottom padding.
            Text(stringResource(R.string.gt_context_device_controls),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = CatsmokerSpacing.LabelGap))
            // No group heading here: GamingModeCard draws "GAMING MODE" as its own eyebrow
            // 20 dp lower, so a SectionLabel saying the same thing was pure duplication above a
            // card that already names itself. The long caption below still describes the group.
            val gamingModeCard: @Composable () -> Unit = {
                GamingModeCard(
                    gamingState = gamingState,
                    report = gamingReport,
                    // Every optimization behind this switch is a `settings put`, a `cmd`, or `pm suspend`,
                    // and Android refuses all of them to an ordinary app. With neither channel the button
                    // used to be live and the activation simply failed — so it is disabled instead, and
                    // becomes live on its own as soon as root or Shizuku is granted, because `onSync`
                    // re-reads both every time this screen is shown.
                    canActivate = hasPrivilege,
                    isActive = isActive,
                    isBusy = isBusy,
                    isSessionOpen = isGamingSessionOpen,
                    recovery = gamingRecovery,
                    isRestoringApps = uiState.isRestoringApps,
                    restoreResult = uiState.restoreResult,
                    onRestoreApps = onRestoreGamingApps,
                    onOpenSuspensionRescue = onOpenSuspensionRescue,
                    onActivate = onActivateGamingMode,
                    onDeactivate = onDeactivateGamingMode,
                    onForceClearSession = onForceClearGamingMode,
                    // The locked button's tap: the gate is re-evaluated live, and when the channel
                    // is in fact available it runs the activation instead of an empty action — the
                    // old empty lambda made a satisfied gate a silent no-op.
                    onRequestPrivilege = {
                        gate(privilegedRequirements, R.string.gt_gm_title) { onActivateGamingMode() }
                    },
                    // The report names a skipped DND tweak; its grant sits beside that summary.
                    dndNeedsGrant = gamingReport.unavailable.any {
                        it is com.catsmoker.app.screens.gaming.mode.GamingModeNotice.Res &&
                            (it.resId == R.string.gt_eng_un_dnd_perm ||
                                it.resId == R.string.gt_eng_un_dnd_consent)
                    },
                    onRequestDndAccess = {
                        gate(
                            listOf(
                                FeatureRequirement.Android(AppPermission.DO_NOT_DISTURB),
                                FeatureRequirement.Consent(GamingAccessConsent.NOTIFICATIONS)
                            ),
                            R.string.gt_tool_dnd_title
                        ) {}
                    },
                    sessionActive = uiState.isGameSessionActive,
                    sessionEnabled = uiState.games.isNotEmpty(),
                    onToggleSession = onToggleGameSession,
                    // The keep list travels with the engine it modifies: the next activation (manual
                    // or automatic) reads this same store.
                    keptPackages = uiState.suspendExemptPackages,
                    keepCandidateApps = uiState.suspendExemptCandidateApps,
                    onAddKeptApp = onShowSuspendExemptPicker,
                    onRemoveKeptApp = onRemoveSuspendExemptPackage,
                    // The extra freeze list is the same sweep's second input; it moved here from
                    // Background Apps so both lists and the frozen state live on one surface.
                    extraSuspendPackages = uiState.extraSuspendPackages,
                    suspendedPackages = suspendedPackages,
                    suspendCandidateApps = uiState.allApps,
                    onAddExtraSuspend = onShowSuspendPicker,
                    onRemoveExtraSuspend = onRemoveExtraSuspendPackage,
                    // Both pickers live behind one fold now; where the fold is open is a remembered
                    // preference, not a second copy of either package list.
                    advancedExpanded = uiState.isGamingModeAdvancedExpanded,
                    onToggleAdvanced = onToggleGamingModeAdvanced
                )
            }
            val fixedPerformanceCard: @Composable () -> Unit = {
                FixedPerformanceModeCard(
                    enabled = isFixedPerformanceMode,
                    onToggle = onToggleFixedPerformance,
                    isGamingModeActive = isActive
                )
            }
            val cacheCard: @Composable () -> Unit = {
                com.catsmoker.app.screens.gaming.cache.GameCacheControls(
                    uiState.selectedGamePkg,
                    selectedGame?.appName
                )
            }
            if (twoColumn) {
                // The desktop read was one 2,300px card row: title at the far left, its toggle
                // at the far right, nothing between. Two columns keep each row at a normal
                // reading width; Gaming Mode takes the larger share because the freeze lists
                // and pickers expand inside it.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        Modifier.weight(1.15f),
                        verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                    ) {
                        gamingModeCard()
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                    ) {
                        fixedPerformanceCard()
                        cacheCard()
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                    gamingModeCard()
                    fixedPerformanceCard()
                    cacheCard()
                }
            }
        }
        val performance: @Composable (Boolean) -> Unit = { wide ->
            val boosterCard: @Composable () -> Unit = {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_booster_title),
                    subtitle = stringResource(R.string.gt_tool_booster_sub),
                    icon = Icons.Default.RocketLaunch,
                    // Open instead of locked: the card's actions gate themselves through the
                    // requirement dialog, so a tap on Start or the schedule switch offers the
                    // grant instead of the card refusing to open at all.
                    info = InfoTopics.appBooster,
                    notice = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeaturePurposeNotice(R.string.notice_app_compile, NoticeTone.Limitation)
                            if (!hasPrivilege) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_tool_booster_need),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) { gate(privilegedRequirements, R.string.gt_tool_booster_title) {} }
                            }
                            if (!uiState.inventoryConsent) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.onb_inventory_visibility),
                                    actionLabel = stringResource(R.string.gt_grant_consent)
                                ) {
                                    gate(
                                        listOf(FeatureRequirement.Consent(GamingAccessConsent.INVENTORY)),
                                        R.string.gt_tool_booster_title
                                    ) {}
                                }
                            }
                        }
                    }
                ) {
                    AppBoosterContent(
                        state = boosterState,
                        log = boosterLog,
                        history = boosterHistory,
                        targets = compileTargets,
                        scope = uiState.compileScope,
                        // The card names the profile's own game for the This Game scope, so
                        // "this game" is never a label pointing at nothing.
                        selectedGameName = selectedGame?.appName,
                        onScopeChange = onCompileScopeChange,
                        scheduleEnabled = uiState.dexoptScheduleEnabled,
                        scheduleIntervalHours = uiState.dexoptIntervalHours,
                        scheduleNextRunAt = uiState.dexoptNextRunAt,
                        onScheduleEnabledChange = onSetDexoptSchedule,
                        onScheduleIntervalChange = onSetDexoptInterval,
                        onRun = onRunBooster,
                        onStop = onStopBooster,
                        scheduleNeedsPermission = uiState.dexoptScheduleEnabled &&
                            !(hasPrivilege && uiState.inventoryConsent)
                    )
                }
            }
            // One card for everything that lives in Android's own Developer Options. These used to
            // be scattered across three sections, which made them look like separate features
            // rather than the one screen's worth of switches they actually are.
            val developerOptionsCard: @Composable () -> Unit = {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_devopts_title),
                    subtitle = stringResource(R.string.gt_tool_devopts_sub),
                    icon = Icons.Default.DeveloperMode
                ) {
                    Text(stringResource(R.string.gt_context_developer),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DeveloperOptionsContent(
                        animationScales = animationScales,
                        canWriteGlobalSettings = uiState.canWriteGlobalSettings,
                        alwaysFinishActivities = alwaysFinishActivities,
                        backgroundProcessLimit = backgroundProcessLimit,
                        hasPrivilege = hasPrivilege,
                        gameDevOptions = gameDevOptions,
                        onSetAnimationScale = onSetAnimationScale,
                        onToggleAlwaysFinish = onToggleAlwaysFinish,
                        onToggleBackgroundLimit = onToggleBackgroundLimit,
                        onSetForcePeakRefreshRate = onSetForcePeakRefreshRate,
                        onSetGameDefaultFrameRateDisabled = onSetGameDefaultFrameRateDisabled,
                        games = uiState.games,
                        anglePkg = uiState.anglePkg,
                        angleDriver = uiState.angleDriver,
                        isChangingAngleDriver = uiState.isChangingAngleDriver,
                        onSelectAnglePackage = onSelectAnglePackage,
                        onSetAngleDriver = onSetAngleDriver,
                        onOpenDeveloperOptions = onOpenDeveloperOptions
                    )
                }
            }
            if (wide) {
                // Two columns as soon as the window is wide: the desktop complaint was one narrow
                // strip of full-width cards with the space beside it doing nothing.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                        boosterCard()
                        developerOptionsCard()
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                    boosterCard()
                    developerOptionsCard()
                }
            }
        }
        // Audio is its own section because both of its cards address the same thing — what the
        // device puts out — and neither is a performance knob: the app volume row is per-game
        // bookkeeping and the boost row is a next-activation preference.
        val audio: @Composable () -> Unit = {
            GamingAudioControls(
                pkg = uiState.selectedGamePkg,
                boostLevel = uiState.boostLevel,
                audioOutput = uiState.audioOutput,
                // Null = not attempted yet; true = DynamicsProcessing attached with hasControl;
                // false = effect constructor or enable refused — slider would be a lie.
                boostSupported = uiState.boostSupported,
                onBoostChange = onBoostChange,
                boostController = audioBoostController
            )
        }
        val graphics: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_screen_title),
                    subtitle = stringResource(R.string.gt_tool_screen_sub),
                    icon = Icons.Default.AspectRatio,
                    info = InfoTopics.resolution(source = uiState.nativeResolution?.let { uiState.resolutionSource } ?: stringResource(R.string.gt_res_safe_source_phone)),
                    // The card holds both the display override and the next-activation tuning, and
                    // each has its own scope notice, so the header carries the display one.
                    notice = { FeaturePurposeNotice(R.string.notice_resolution) }
                ) {
                    Text(stringResource(if (uiState.selectedGamePkg == null) R.string.gt_context_resolution_global
                        else R.string.gt_context_resolution_game),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ResolutionChangerContent(
                        native = uiState.nativeResolution,
                        activeOverride = uiState.activeOverride,
                        resolutionStateVerified = uiState.resolutionStateVerified,
                        mode = uiState.resolutionMode,
                        percent = uiState.resolutionPercent,
                        minPercent = uiState.resolutionMinPercent,
                        width = uiState.widthInput, height = uiState.heightInput, dpi = uiState.dpiInput,
                        // Only Custom unlocks the fields; Native shows the panel's own numbers.
                        editable = uiState.resolutionEditable,
                        validationError = uiState.resValidationError,
                        isApplying = uiState.isApplyingResolution,
                        isRoot = uiState.isRooted, isShizuku = uiState.isShizukuActive,
                        log = uiState.resLog,
                        onModeSelected = onResolutionModeSelected,
                        onPercentChange = onResolutionPercentChange,
                        onPercentCommitted = onResolutionPercentCommitted,
                        onWidthChange = onResWidthChange, onHeightChange = onResHeightChange, onDpiChange = onResDpiChange,
                        onApply = onApplyResolution, onReset = onResetResolution,
                        downscale = interventionDownscale,
                        onDownscaleChange = onSetInterventionDownscale,
                        pointerSpeed = pointerSpeedChoice,
                        onPointerSpeedChange = onSetPointerSpeedChoice,
                        tuningEnabled = hasPrivilege && !isBusy && !isActive,
                        showGameTuning = uiState.selectedGamePkg != null
                    )
                }
                // `debug.hwui.renderer` is a device-wide Android UI property (Skia OpenGL vs Skia
                // Vulkan), not a game's 3D driver, so it sits with the display controls. The
                // card carries its own root/Shizuku gate, recovery record and edition lock.
                HwuiRendererCard(
                    hasPrivilege = hasPrivilege,
                    onRequestPrivilege = { gate(privilegedRequirements, R.string.gt_hwui_title) {} }
                )
                // Refresh rate sits with the other screen-level controls: it is a display
                // property, not a property of the selected game's files.
                DisplayCard()
            }
        }
        val overlays: @Composable (Boolean) -> Unit = { twoColumn ->
            val overlayCard: @Composable () -> Unit = {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_fps_title),
                    subtitle = stringResource(R.string.gt_tool_fps_sub),
                    icon = Icons.Default.BarChart,
                    isToggleable = true,
                    isToggled = uiState.isOverlayRunning,
                    onToggleChange = onToggleOverlay,
                    forceExpand = uiState.isOverlayRunning,
                    notice = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeaturePurposeNotice(R.string.notice_fps_overlay)
                            // FPS and GPU rows are filled through a privileged read; without a
                            // channel the readout still draws, so say which rows stay empty and
                            // offer the grant rather than leaving a silently blank graph.
                            if (!hasPrivilege) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_needs_root_shizuku_change),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) { gate(privilegedRequirements, R.string.gt_tool_fps_title) {} }
                            }
                            if (uiState.notificationsDenied) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_notif_advisory),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) {
                                    gate(
                                        listOf(FeatureRequirement.Android(AppPermission.NOTIFICATIONS)),
                                        R.string.gt_tool_fps_title
                                    ) {}
                                }
                            }
                        }
                    }
                ) {
                    OverlayCardContent(
                        isRunning = uiState.isOverlayRunning,
                        isMoveMode = uiState.isOverlayMoveMode,
                        // Read from the live privilege snapshot, so a Shizuku grant made while this
                        // screen is open re-labels the frame-rate rows without a restart.
                        environment = com.catsmoker.app.screens.gaming.performanceoverlay.MetricEnvironment(
                            sdkInt = Build.VERSION.SDK_INT,
                            hasPrivilege = uiState.isRooted || uiState.isShizukuActive
                        ),
                        onSetMoveMode = onSetOverlayMoveMode,
                        onOpenCustomize = { showOverlayCustomize = true }
                    )
                }
            }
            val crosshairCard: @Composable () -> Unit = {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_crosshair_title),
                    subtitle = stringResource(R.string.gt_tool_crosshair_sub),
                    icon = Icons.Default.AddCircleOutline,
                    isToggleable = true,
                    isToggled = uiState.isCrosshairRunning,
                    onToggleChange = onToggleCrosshair,
                    forceExpand = uiState.isCrosshairRunning,
                    // Limitation, not a warning: the mark is static and the rules belong to the
                    // game, so the sentence has to say both without implying either is settled here.
                    notice = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeaturePurposeNotice(R.string.notice_crosshair, NoticeTone.Limitation)
                            if (uiState.notificationsDenied) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_notif_advisory),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) {
                                    gate(
                                        listOf(FeatureRequirement.Android(AppPermission.NOTIFICATIONS)),
                                        R.string.gt_tool_crosshair_title
                                    ) {}
                                }
                            }
                        }
                    }
                ) {
                    CrosshairCardContent(
                        isRunning = uiState.isCrosshairRunning,
                        isMoveMode = uiState.isCrosshairMoveMode,
                        isOffCentre = uiState.isCrosshairOffCentre,
                        onSetMoveMode = onSetCrosshairMoveMode,
                        onOpenLibrary = onOpenCrosshairLibrary,
                        onOpenDesigner = { showCrosshairDesigner = true },
                        onImportClick = { crosshairImport.launch(IMPORT_MIME_TYPES) },
                        viewModel = crosshairStyleViewModel
                    )
                }
            }
            if (twoColumn) {
                // Both overlays are independent toggles with their own controls; side by side
                // they stop being two 2,300px strips with their toggles at the far right.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) { overlayCard() }
                    Column(Modifier.weight(1f)) { crosshairCard() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                    overlayCard()
                    crosshairCard()
                }
            }
        }
        val network: @Composable (Boolean) -> Unit = { twoColumn ->
            val dndCard: @Composable () -> Unit = {
                val legacySession = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    (isGamingSessionOpen || isBusy)
                FeatureToggleCard(
                    title = stringResource(R.string.gt_tool_dnd_title),
                    subtitle = stringResource(when {
                        legacySession -> R.string.gt_focus_session_busy
                        uiState.isDndEnabled == null -> R.string.gt_focus_status_unknown
                        else -> R.string.gt_tool_dnd_sub
                    }),
                    icon = Icons.Default.NotificationsOff,
                    checked = uiState.isDndEnabled == true,
                    enabled = !uiState.isChangingDnd && !legacySession,
                    onCheckedChange = onToggleDnd
                )
            }
            val networkGroup: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                dndCard()
                // Two independent ways to stop other apps using the network, and the card carries no
                // toggle of its own: each switch lives in the body with its own state and its own
                // requirement, because they are different mechanisms and either, both, or neither is a
                // valid choice. The card title used to imply one method with one switch.
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_net_title),
                    subtitle = stringResource(R.string.gt_tool_net_sub),
                    icon = backgroundNetworkIcon(),
                    info = backgroundDataInfo()
                ) {
                    BackgroundDataContent(
                        status = uiState.backgroundDataStatus,
                        engaged = uiState.backgroundDataEngaged,
                        isChanging = uiState.isChangingBackgroundData,
                        hasPrivilege = hasPrivilege,
                        games = uiState.games,
                        onSetDataSaver = onSetBackgroundDataRestriction,
                        onRefresh = onRefreshBackgroundData
                    )
                }
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_dns_title),
                    subtitle = stringResource(R.string.gt_tool_dns_sub),
                    icon = Icons.Default.Dns,
                    info = InfoTopics.dns(
                        provider = uiState.dnsStatus?.let { status ->
                            if (status.mode == DnsFeature.Mode.PROVIDER) {
                                DnsFeature.PROVIDERS.firstOrNull { it.hostname == status.hostname }
                            } else {
                                null
                            }
                        }
                    )
                ) {
                    DnsContent(
                        status = uiState.dnsStatus,
                        isChanging = uiState.isChangingDns,
                        onRefresh = onRefreshDns,
                        onApplyProvider = onApplyDnsProvider,
                        onSetAutomatic = onSetDnsAutomatic,
                        onDisable = onDisableDns,
                        pingMs = uiState.dnsPingMs,
                        isMeasuringPing = uiState.isMeasuringDnsPing,
                        onMeasurePing = onMeasureDnsPing
                    )
                }
            }
            }
            val backgroundAppsGroup: @Composable () -> Unit = {
                SectionLabel(stringResource(R.string.gt_section_bg_apps))
                Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_afs_title),
                    subtitle = stringResource(R.string.gt_tool_afs_sub),
                    icon = Icons.Default.Security,
                    isToggleable = true,
                    isToggled = uiState.isAutoForceStopActive,
                    onToggleChange = onToggleAutoForceStop,
                    info = InfoTopics.autoForceStop,
                    notice = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AutoForceStopUsageNotice(uiState.usageAccess)
                            if (uiState.notificationsDenied) {
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_notif_advisory),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) {
                                    gate(
                                        listOf(FeatureRequirement.Android(AppPermission.NOTIFICATIONS)),
                                        R.string.gt_tool_afs_title
                                    ) {}
                                }
                            }
                            if (!hasPrivilege) {
                                // The switch stays tappable so its gate can ask for Root/Shizuku.
                                RequirementNoticeAction(
                                    text = stringResource(R.string.gt_tool_afs_need),
                                    actionLabel = stringResource(R.string.core_grant)
                                ) { gate(privilegedRequirements, R.string.gt_tool_afs_title) {} }
                            }
                        }
                    },
                    // No body of its own: the Q&A moved to the info sheet and the remaining
                    // Usage-access warning stays visible above the fold.
                    expandable = false
                )
                // The extra suspend list moved into the Gaming Mode card: it is the same suspend
                // sweep's second input, not a Background Apps feature. Keeping it here as well
                // meant two surfaces could edit one list and only one of them showed whether a
                // package was actually frozen.
                    // The keep list moved into the Gaming Mode card: it is the suspend sweep's
                    // exception list, not a second Background Apps feature. Its ViewModel wiring
                    // and store stay unchanged; the screen only hosts the picker dialog.
                }
            }
            if (twoColumn) {
                // Network settings and the Background Apps switch are separate mechanisms but
                // short lists; side by side neither reads as an empty full-width strip.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.SectionGap),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        Modifier.weight(1.25f),
                        verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                    ) {
                        networkGroup()
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
                    ) {
                        backgroundAppsGroup()
                    }
                }
            } else {
                networkGroup()
                Spacer(modifier = Modifier.height(CatsmokerSpacing.SectionGap))
                backgroundAppsGroup()
            }
        }
        val maintenance: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)) {
                ExpandableToolCard(
                    title = stringResource(R.string.gt_tool_cleaner_title),
                    subtitle = stringResource(R.string.gt_tool_cleaner_sub),
                    icon = Icons.Default.DeleteSweep,
                    info = InfoTopics.cleaning,
                    notice = { FeaturePurposeNotice(R.string.notice_cleaner, NoticeTone.Limitation) }
                ) {
                    CleaningContent(
                        isRooted = uiState.isRooted,
                        isShizukuActive = uiState.isShizukuActive,
                        cleanResult = uiState.cleanResult,
                        report = uiState.scanReport,
                        isScanning = uiState.isScanningJunk,
                        isCleaning = uiState.isCleaningJunk,
                        keepEntries = uiState.cleanerKeepEntries,
                        cleanPatterns = uiState.cleanerCleanPatterns,
                        onAddKeepEntry = onAddCleanerKeepEntry,
                        onRemoveKeepEntry = onRemoveCleanerKeepEntry,
                        onAddCleanPattern = onAddCleanerCleanPattern,
                        onRemoveCleanPattern = onRemoveCleanerCleanPattern,
                        onScan = onScanJunk,
                        onPerform = onPerformMaintenance,
                        onGrantStorageAccess = onGrantStorageAccess,
                        storageGranted = uiState.storageGranted,
                        storageGrantAvailable = storageRequirementExists,
                        onRequestPrivilege = onRequestPrivilege,
                        scheduleEnabled = uiState.cleanScheduleEnabled,
                        scheduleIntervalHours = uiState.cleanIntervalHours,
                        scheduleNextRunAt = uiState.cleanNextRunAt,
                        onScheduleEnabledChange = onSetCleanSchedule,
                        onScheduleIntervalChange = onSetCleanInterval,
                        scheduleNeedsPermission = uiState.cleanScheduleEnabled &&
                            !uiState.storageGranted && !hasPrivilege,
                        isBoostingRam = uiState.isBoostingRam,
                        ramResult = uiState.ramResult,
                        onBoostRam = onBoostRam,
                        isTrimmingStorage = uiState.isTrimmingStorage,
                        trimResult = uiState.storageTrimResult,
                        canTrim = hasPrivilege,
                        onTrimStorage = onTrimStorage
                    )
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 792.dp // 840 dp window minus ScreenScaffold's horizontal padding
            // Two cards side by side needs more room than the library pane does: at 792dp the
            // main pane is ~460dp, where two cards would be narrower than a phone tile.
            val twoColumn = maxWidth >= 1200.dp
            // On short phone windows the context and tabs take up much of the grid's height.
            // Use a side rail when there is room for it without squeezing the library pane.
            val compactSectionRail = !wide && maxWidth >= 600.dp && maxHeight < 360.dp
            val sectionRail = compactSectionRail || maxWidth >= 1180.dp
            val tabs = GamingSection.entries.map {
                SectionTab(id = it.name, label = stringResource(it.tabLabel), icon = it.icon)
            }
            val selectSection: (SectionTab) -> Unit = { picked ->
                goToSection(GamingSection.entries.indexOfFirst { it.name == picked.id })
            }
            val contextBar: @Composable () -> Unit = {
                GamingProfileSelector(
                    game = selectedGame,
                    packageName = uiState.selectedGamePkg,
                    help = InfoTopics.profile,
                    onOpen = { showGamePicker = true }
                )
            }
            if (showGamePicker) {
                GamePickerSheet(
                    games = uiState.games,
                    selectedPkg = uiState.selectedGamePkg,
                    optimizingPkg = uiState.optimizingGamePkg,
                    // Selecting a profile is context only: it never launches, compiles or
                    // activates anything, so the sheet cannot start a game by being tapped.
                    onSelect = { pkg ->
                        if (pkg == null) onGlobalSelection() else onSelectGame(pkg)
                    },
                    onAddGame = onAddGameClicked,
                    onLaunchGame = onLaunchGame,
                    onRemoveGame = onRemoveGame,
                    onOptimizeGame = onOptimizeGame,
                    onDismiss = { showGamePicker = false }
                )
            }
            // Keep each section's scroll position independently of the library and navigation.
            val sectionPages: @Composable (Modifier) -> Unit = { bodyModifier ->
                HorizontalPager(
                    state = sectionPagerState,
                    modifier = bodyModifier,
                    // Only the page on screen (plus the one being dragged into view) composes.
                    // Several tabs kick off privileged reads when they first appear, so a
                    // neighbour must not be composed merely because it sits next to the current
                    // section, nor kept alive after the user swipes away from it.
                    beyondViewportPageCount = 0,
                    // Stable keys: a page is identified by its section name, the same value the
                    // saved scroll state and the tab strip use, so reordering the enum cannot
                    // hand one section's scroll offset to another.
                    key = { index -> GamingSection.entries[index].name }
                ) { index ->
                    val pageSection = GamingSection.entries[index]
                    sectionStates.SaveableStateProvider(pageSection.name) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(top = if (compactSectionRail) 0.dp else 8.dp, bottom = 24.dp)
                        ) {
                            when (pageSection) {
                                GamingSection.PROFILE -> profile(wide, twoColumn)
                                GamingSection.GRAPHICS -> graphics()
                                GamingSection.PERFORMANCE -> performance(wide)
                                GamingSection.AUDIO -> audio()
                                GamingSection.OVERLAYS -> overlays(twoColumn)
                                GamingSection.NETWORK -> network(twoColumn)
                                GamingSection.MAINTENANCE -> maintenance()
                            }
                            // One banner slot for every tab, drawn last so it always sits under the
                            // section's own cards and scrolls with them: the place it had on Profile
                            // alone. Keeping it here (rather than in seven lambdas) is what makes the
                            // placement, spacing and visibility rule identical on all of them.
                            // While Gaming Mode is changing state or an overlay/crosshair is live the
                            // screen is reporting on something running, so the banner stays away.
                            if (!isBusy && !isActive && !isGamingSessionOpen &&
                                !uiState.isOverlayRunning && !uiState.isCrosshairRunning &&
                                uiState.optimizingGamePkg == null
                            ) {
                                GamingToolsBanner(modifier = Modifier.padding(top = CatsmokerSpacing.SectionGap))
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // Drawn once, above whichever switcher this window gets, so the profile it names
                    // cannot scroll away from the section it introduces.
                    contextBar()
                    if (sectionRail) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            SectionRailForPager(
                                tabs = tabs,
                                pagerState = sectionPagerState,
                                onGoToSection = selectSection,
                                modifier = Modifier.verticalScroll(rememberScrollState())
                                    .padding(top = 8.dp)
                            )
                            VerticalDivider(Modifier.padding(horizontal = 12.dp).fillMaxHeight())
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                sectionPages(Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        SectionTabRowForPager(
                            tabs = tabs,
                            pagerState = sectionPagerState,
                            onGoToSection = selectSection
                        )
                        // fillMaxWidth is stated rather than assumed: the pager is the scrolling
                        // container, and a pager measured at its content's width would put the
                        // next section a finger-width away instead of off-screen.
                        sectionPages(
                            Modifier.weight(1f).fillMaxWidth().padding(top = if (wide) 8.dp else 0.dp)
                        )
                    }
                }
            }
        }
    }
}
/**
 * The phone tab strip, kept in step with the pager in both directions.
 *
 * The page currently on screen is read here rather than in the workspace's own body:
 * `PagerState.currentPage` changes part-way through every drag and every settle animation, so
 * reading it one scope up would re-run the whole workspace body — all seven content lambdas —
 * on each of those frames. Selecting a tab animates the pager instead of re-keying the content,
 * so the outgoing section slides out under the strip that now points at its neighbour.
 *
 * The selected id is derived from the same list the strip is drawn from, so a tab highlight can
 * never name a section that is not on screen.
 */
@Composable
private fun SectionTabRowForPager(
    tabs: List<SectionTab>,
    pagerState: PagerState,
    onGoToSection: (SectionTab) -> Unit
) {
    SectionTabRow(
        sections = tabs,
        selectedId = tabs.getOrNull(pagerState.currentPage)?.id.orEmpty(),
        onSelect = onGoToSection
    )
}

/**
 * The wide-window counterpart of [SectionTabRowForPager]: the same one-way read of the pager and
 * the same contract for the caller — one source of truth, no second copy of the selection.
 */
@Composable
private fun SectionRailForPager(
    tabs: List<SectionTab>,
    pagerState: PagerState,
    onGoToSection: (SectionTab) -> Unit,
    modifier: Modifier = Modifier
) {
    SectionRail(
        sections = tabs,
        selectedId = tabs.getOrNull(pagerState.currentPage)?.id.orEmpty(),
        onSelect = onGoToSection,
        modifier = modifier
    )
}

@Composable
fun GamingToolsPreview() {
    CatsmokerTheme {
        GamingToolsScreen(
            uiState = GamingToolsViewModel.UiState(
                isRooted = true,
                isShizukuActive = true,
                games = emptyList()
            ),
            gamingState = GamingModeState.Idle,
            gamingReport = GamingModeReport(),
            gamingRecovery = GamingModeRecovery(),
            isGamingSessionOpen = false,
            suspendedPackages = emptySet(),
            isFixedPerformanceMode = false,
            boosterLog = listOf("System optimized", "Cache cleared"),
            boosterState = BoosterState(),
            boosterHistory = emptyList(),
            animationScales = Triple(1f, 1f, 1f),
            alwaysFinishActivities = false,
            backgroundProcessLimit = false,
            gameDevOptions = GameDeveloperOptions.State(),
            interventionDownscale = null,
            pointerSpeedChoice = null,
            onToggleOverlay = {},
            onSetOverlayMoveMode = {},
            onResetOverlayPosition = {},
            onToggleCrosshair = {},
            onOpenCrosshairLibrary = {},
            onSetCrosshairMoveMode = {},
            onRecentreCrosshair = {},
            onSetBackgroundDataRestriction = {},
            onToggleDnd = {},
            onPerformMaintenance = {},
            onScanJunk = {},
            onSetCleanSchedule = {},
            onSetCleanInterval = {},
            onAddCleanerKeepEntry = {},
            onRemoveCleanerKeepEntry = {},
            onAddCleanerCleanPattern = {},
            onRemoveCleanerCleanPattern = {},
            onGrantStorageAccess = {},
            onRequestPrivilege = {},
            onActivateGamingMode = {},
            onDeactivateGamingMode = {},
            onForceClearGamingMode = {},
            onRestoreGamingApps = {},
            onOpenSuspensionRescue = {},
            onBoostRam = {},
            onTrimStorage = {},
            onRunBooster = {},
            onStopBooster = {},
            onSetDexoptSchedule = {},
            onSetDexoptInterval = {},
            onToggleFixedPerformance = {},
            onSetInterventionDownscale = {},
            onSetPointerSpeedChoice = {},
            onBoostChange = {},
            onSetAnimationScale = { _, _ -> },
            onToggleAlwaysFinish = {},
            onToggleBackgroundLimit = {},
            onSetForcePeakRefreshRate = {},
            onSetGameDefaultFrameRateDisabled = {},
            onSelectAnglePackage = {},
            onSetAngleDriver = {},
            onOpenDeveloperOptions = {},
            onRefreshDns = {},
            onRefreshBackgroundData = {},
            onApplyDnsProvider = {},
            onSetDnsAutomatic = {},
            onDisableDns = {},
            onMeasureDnsPing = {},
            onLaunchGame = {},
            onOptimizeGame = {},
            onCompileScopeChange = {},
            onRemoveGame = {},
            onAddGameClicked = {},
            onToggleAutoForceStop = {},
            onShowSuspendPicker = {},
            onRemoveExtraSuspendPackage = {},
            onShowSuspendExemptPicker = {},
            onRemoveSuspendExemptPackage = {},
            onToggleGameSession = {},
            onToggleGamingModeAdvanced = {},
            onResWidthChange = {},
            onResHeightChange = {},
            onResDpiChange = {},
            onResolutionModeSelected = {},
            onResolutionPercentChange = {},
            onResolutionPercentCommitted = {},
            onApplyResolution = {},
            onResetResolution = {},
            onBack = {},
            onSync = {}
        )
    }
}
