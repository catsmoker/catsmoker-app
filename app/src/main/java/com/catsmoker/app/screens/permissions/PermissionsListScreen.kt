package com.catsmoker.app.screens.permissions

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.catsmoker.app.R
import com.catsmoker.app.application.distribution.VariantCapabilities
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AndroidAccess
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.storage.StorageAccess
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.InfoSection
import com.catsmoker.app.ui.components.InfoText
import com.catsmoker.app.ui.components.InfoTopic
import com.catsmoker.app.ui.components.labelRes

/**
 * The permission checklist, in the two halves this app has always grouped it by.
 *
 * Onboarding renders one half per step ([PermissionViewModel.UiState.checklistPart]); Settings
 * re-enters the same checklist as a two-page wizard. Both entry points share the same rows, gates
 * and live statuses; the only flavor difference lives in the Storage row
 * (`!modernStorage || VariantCapabilities.HAS_ALL_FILES_ACCESS`).
 *
 * Layout: full-width rows instead of the two narrow tile columns the screen used to draw. Each row
 * is icon badge, name, one-line effect, a colour-coded status pill and an info control, with the
 * row itself as the grant target. Neither page scrolls: the body is measured and its rows share
 * the height that is left, dropping the group captions and then the descriptions as the viewport
 * tightens (see [ChecklistMetrics]). A wide window folds the rows into two columns, and the footer
 * stays pinned in the thumb zone.
 */
@Composable
fun PermissionsListScreen(
    uiState: PermissionViewModel.UiState,
    access: AndroidAccess,
    root: AccessStatus,
    shizuku: AccessStatus,
    onPermissionResult: (AppPermission) -> Unit,
    onRequestRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onDone: () -> Unit,
    /** The switch is the request; the answer comes back through the live state. */
    onGamingAccessToggle: (String, Boolean) -> Unit = { _, _ -> },
    /** First permission page's Continue; nothing is committed before its footer. */
    onContinue: () -> Unit = {},
    onBack: () -> Unit = {},
    /** Detected root manager (Magisk / KernelSU / APatch), when one is installed. */
    rootManagerLabel: String? = null,
) {
    val context = LocalContext.current
    fun openSettings(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, R.string.onb_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onPermissionResult(AppPermission.NOTIFICATIONS) }

    val storageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { onPermissionResult(AppPermission.LEGACY_STORAGE) }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onPermissionResult(AppPermission.RECORD_AUDIO) }

    val bluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onPermissionResult(AppPermission.BLUETOOTH) }

    val modernStorage = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    // Localised once, here: the rows are plain data from this point on.
    val rootProvider = rootManagerLabel?.let { stringResource(R.string.core_root_provider, it) }
    val rootStatus = stringResource(rootStatusLabelRes(root))
    val shizukuStatus = stringResource(shizukuStatusLabelRes(shizuku))

    val essential = listOf(
        PermissionSpec(
            titleRes = R.string.core_perm_root_title,
            subtitleRes = R.string.core_perm_root_sub,
            status = root,
            statusLabel = rootStatus,
            detail = rootProvider,
            // A grant is terminal: the row turns into a status row (no action cue, no chevron).
            actionable = !root.isGranted &&
                root != AccessStatus.VERIFYING && root != AccessStatus.UNSUPPORTED,
            extraRes = if (root == AccessStatus.UNAVAILABLE) R.string.core_perm_root_unavailable else null,
            icon = Icons.Default.Terminal,
            onClick = onRequestRoot
        ),
        PermissionSpec(
            titleRes = R.string.core_perm_shizuku_title,
            subtitleRes = R.string.core_perm_shizuku_sub,
            status = shizuku,
            statusLabel = shizukuStatus,
            actionable = !shizuku.isGranted &&
                shizuku != AccessStatus.VERIFYING && shizuku != AccessStatus.UNSUPPORTED,
            icon = Icons.Default.Security,
            onClick = onRequestShizuku
        )
    )

    val system = buildList {
        if (!modernStorage || VariantCapabilities.HAS_ALL_FILES_ACCESS) {
            add(
                PermissionSpec(
                    titleRes = R.string.core_perm_storage_title,
                    subtitleRes = R.string.core_perm_storage_sub,
                    status = access[if (modernStorage) AppPermission.ALL_FILES else AppPermission.LEGACY_STORAGE],
                    icon = Icons.Default.Storage,
                    onClick = {
                        if (modernStorage) {
                            StorageAccess.settingsIntent(context)?.let(::openSettings)
                        } else {
                            storageLauncher.launch(arrayOf(
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            ))
                        }
                    }
                )
            )
        }
        add(
            PermissionSpec(
                titleRes = R.string.core_perm_battery_title,
                subtitleRes = R.string.core_perm_battery_sub,
                status = access[AppPermission.BATTERY_EXEMPTION],
                icon = Icons.Default.BatterySaver,
                onClick = {
                    // The general battery-optimisation list is the Play-safe entry; when an OEM
                    // build has no such screen the app-details page is always reachable.
                    val general = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    try {
                        context.startActivity(general)
                    } catch (_: Exception) {
                        openSettings(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                "package:${context.packageName}".toUri()
                            )
                        )
                    }
                }
            )
        )
        add(
            PermissionSpec(
                titleRes = R.string.core_perm_overlay_title,
                subtitleRes = R.string.core_perm_overlay_sub,
                status = access[AppPermission.OVERLAY],
                extraRes = if (access[AppPermission.OVERLAY].isGranted) null else R.string.core_perm_restricted_hint,
                icon = Icons.Default.Layers,
                onClick = {
                    openSettings(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            "package:${context.packageName}".toUri()
                        )
                    )
                }
            )
        )
    }

    val additional = listOf(
        PermissionSpec(
            titleRes = R.string.core_perm_notif_title,
            subtitleRes = R.string.core_perm_notif_sub,
            status = access[AppPermission.NOTIFICATIONS],
            icon = Icons.Default.Notifications,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }
        ),
        PermissionSpec(
            titleRes = R.string.core_perm_mic_title,
            subtitleRes = R.string.core_perm_mic_sub,
            status = access[AppPermission.RECORD_AUDIO],
            icon = Icons.Default.Mic,
            onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        ),
        PermissionSpec(
            titleRes = R.string.core_perm_bt_title,
            subtitleRes = R.string.core_perm_bt_sub,
            status = access[AppPermission.BLUETOOTH],
            extraRes = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) R.string.core_perm_need_12 else null,
            icon = Icons.Default.Bluetooth,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    bluetoothLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }
        )
    )

    var settingsPart by rememberSaveable { mutableStateOf(PermissionPart.ACCESS) }
    val part = if (uiState.isOnboarding) uiState.checklistPart else settingsPart
    val stepIndex = if (part == PermissionPart.ACCESS) {
        OnboardingState.Step.PERMISSIONS_ACCESS.ordinal
    } else {
        OnboardingState.Step.PERMISSIONS_SYSTEM.ordinal
    }

    val pageBack: () -> Unit = {
        if (!uiState.isOnboarding && part == PermissionPart.SYSTEM) {
            settingsPart = PermissionPart.ACCESS
        } else {
            onBack()
        }
    }
    BackHandler(enabled = !uiState.isOnboarding && part == PermissionPart.SYSTEM) {
        settingsPart = PermissionPart.ACCESS
    }

    OnboardingScaffold(
        step = stepIndex,
        onBack = pageBack,
        title = if (uiState.isOnboarding) {
            stringResource(R.string.core_permissions_title)
        } else {
            stringResource(part.titleRes)
        },
        subtitle = "",
        showProgress = uiState.isOnboarding,
        showBack = true,
        dense = true,
        hideSubtitleWhenCompact = true,
        trailing = if (uiState.isOnboarding) {
            null
        } else {
            { PageCounter(page = part.ordinal + 1, total = PermissionPart.entries.size) }
        },
        footer = {
            if (uiState.isOnboarding) {
                if (part == PermissionPart.ACCESS) {
                    OnboardingFooterButton(
                        label = stringResource(R.string.sys_continue),
                        onClick = onContinue
                    )
                } else {
                    OnboardingFooterButton(
                        label = stringResource(R.string.onb_save_access_finish),
                        onClick = onDone
                    )
                }
            } else {
                if (part == PermissionPart.ACCESS) {
                    CatsmokerButton(
                        onClick = { settingsPart = PermissionPart.SYSTEM },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.onb_next),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CatsmokerOutlinedButton(
                            onClick = { settingsPart = PermissionPart.ACCESS },
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.core_back),
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                        CatsmokerButton(
                            onClick = onDone,
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.onb_finish),
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }
            }
        }
    ) { _ ->
        AnimatedContent(
            targetState = part,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val forward = targetState == PermissionPart.SYSTEM
                (slideInHorizontally(animationSpec = tween(240)) { width ->
                    if (forward) width else -width
                } + fadeIn(animationSpec = tween(200))) togetherWith
                    (slideOutHorizontally(animationSpec = tween(240)) { width ->
                        if (forward) -width else width
                    } + fadeOut(animationSpec = tween(160)))
            },
            label = "permissionPage"
        ) { page ->
            when (page) {
                PermissionPart.ACCESS -> AccessChecklist(
                    access = access,
                    essential = essential,
                    onGamingAccessToggle = onGamingAccessToggle,
                    openSettings = { openSettings(it) }
                )
                PermissionPart.SYSTEM -> SystemChecklist(system = system, additional = additional)
            }
        }
    }
}

/** "1 / 2" in a quiet chip beside the page title; the page name already says which half it is. */
@Composable
private fun PageCounter(page: Int, total: Int) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = "$page / $total",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * How one permission page fits its height — the pages never scroll.
 *
 * Rows are sized from the body height instead: fixed chrome (section headers, gaps) is subtracted
 * and every row takes an equal share of what is left. Tiers decide what fits:
 * - `rowHeight >= 68 dp`: title, one description line and status pill (rows with a detected root
 *   manager show that line from `67 dp` and keep the description for `83 dp` and above);
 * - `52..67 dp`: title and pill;
 * - `48..51 dp`: dense — smaller badge and type, title and pill only.
 * Text is single-line with an ellipsis in every tier, so a longer translation can never spill out
 * of its row, and the rows keep a >= 48 dp touch target.
 *
 * [scriptScale] is how much taller than Latin the active script's glyphs actually lay out. The
 * bundled Arabic/Persian, Devanagari and Thai faces need up to ~30 % more line height at the same
 * point size, so thresholds and caps scale with it — otherwise a row that holds title + description
 * + status pill in English loses the bottom of its pill in Arabic. Rows are `heightIn(min = …)`
 * rather than fixed-height, so a taller line can never be clipped even below the estimate.
 */
internal class ChecklistMetrics(
    val wide: Boolean,
    val rowHeight: Dp,
    val showSummaries: Boolean,
    val dense: Boolean,
    val rowGap: Dp,
    val sectionGap: Dp,
    val groupGap: Dp,
    val scriptScale: Float = 1f,
)

/**
 * Measures the body once and hands the page its metrics. No scroll container: the page is
 * measured to fit the viewport, the way the other onboarding steps are.
 */
@Composable
private fun ChecklistFit(
    narrowRows: Int,
    wideRows: Int,
    body: @Composable ColumnScope.(ChecklistMetrics) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val rows = (if (wide) wideRows else narrowRows).coerceAtLeast(1)
        val groups = 2
        val short = maxHeight < 440.dp
        val headerHeight = 20.dp
        val rowGap = if (short) 4.dp else 7.dp
        val sectionGap = if (short) 3.dp else 6.dp
        val groupGap = if (short) 8.dp else 14.dp
        // Headers, the gap under each header, the gap between the two groups, the gaps between
        // rows and the gaming card's own padding/dividers are fixed; rows take the rest.
        val chrome = headerHeight * groups + sectionGap * groups +
            groupGap * (groups - 1) + rowGap * (rows - groups) + 12.dp
        // How much taller this locale's glyphs lay out than the Latin reference the tier
        // thresholds were tuned for. MaterialTheme's display styles carry the per-script leading
        // (see catsmokerTypography): 24/16 = 1.5 for Latin, 1.77 for Arabic/Persian.
        val scriptScale = run {
            val title = MaterialTheme.typography.titleMedium
            if (title.fontSize.value <= 0f) 1f
            else ((title.lineHeight.value / title.fontSize.value) / 1.5f).coerceIn(1f, 1.45f)
        }
        val summaryBudget = 46.dp
        val withoutSummaries = (maxHeight - chrome) / rows
        val showSummaries = withoutSummaries >= 74.dp * scriptScale
        val available = maxHeight - chrome - if (showSummaries) summaryBudget else 0.dp
        val rowHeight = (available / rows).coerceIn(48.dp, 96.dp * scriptScale)
        val metrics = ChecklistMetrics(
            wide = wide,
            rowHeight = rowHeight,
            showSummaries = showSummaries,
            dense = rowHeight < 52.dp,
            rowGap = rowGap,
            sectionGap = sectionGap,
            groupGap = groupGap,
            scriptScale = scriptScale
        )
        Column(
            // Safety valve: rows are heightIn(min), so a script that lays out taller than even
            // the scaled estimate grows its row instead of clipping it — and this page scrolls
            // rather than losing the last row off the bottom of the screen.
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(groupGap)
        ) {
            body(metrics)
        }
    }
}

/** The one-line group caption, shown only while the rows below still have room for it. */
@Composable
private fun GroupSummary(@StringRes textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * Page one: the three optional gaming-access switches plus the two privilege doors.
 *
 * The three switches are the requests now: installed apps stores its opt-in on the spot, while
 * foreground app and Do Not Disturb open their Android screen and only turn on once the OS reports
 * the grant. Their checked state is derived from live consent AND live OS status, so a row can
 * never read ON for a permission Android has not given.
 */
@Composable
private fun AccessChecklist(
    access: AndroidAccess,
    essential: List<PermissionSpec>,
    onGamingAccessToggle: (String, Boolean) -> Unit,
    openSettings: (Intent) -> Unit,
) {
    val usageStatus = access[AppPermission.USAGE]
    val dndStatus = access[AppPermission.DO_NOT_DISTURB]
    val inventoryOn = GamingAccessRules.isEffectivelyEnabled(
        GamingAccessConsent.INVENTORY, access.inventoryConsent, AccessStatus.GRANTED
    )
    val usageOn = GamingAccessRules.isEffectivelyEnabled(
        GamingAccessConsent.USAGE, access.usageConsent, usageStatus
    )
    val dndOn = GamingAccessRules.isEffectivelyEnabled(
        GamingAccessConsent.NOTIFICATIONS, access.notificationConsent, dndStatus
    )

    // Narrow: 3 gaming rows + 2 privilege rows = 5. Wide: the two privilege rows share one line.
    ChecklistFit(narrowRows = 5, wideRows = 4) { metrics ->
        ChecklistGroup(
            index = "01",
            label = stringResource(R.string.policy_access_title),
            metrics = metrics
        ) {
            if (metrics.showSummaries) GroupSummary(R.string.onb_access_summary)
            GamingAccessCard(dense = metrics.dense) {
                GamingAccessRow(
                    icon = Icons.Default.Apps,
                    titleRes = R.string.onb_inventory_title,
                    explanationRes = R.string.policy_inventory,
                    checked = inventoryOn,
                    status = GamingAccessStatus.of(
                        GamingAccessConsent.INVENTORY, access.inventoryConsent
                    ),
                    onToggle = { onGamingAccessToggle(GamingAccessConsent.INVENTORY, it) },
                    metrics = metrics,
                    consentOnly = true
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                GamingAccessRow(
                    icon = Icons.Default.Visibility,
                    titleRes = R.string.onb_usage_title,
                    explanationRes = R.string.policy_usage,
                    checked = usageOn,
                    status = GamingAccessStatus.of(
                        GamingAccessConsent.USAGE, access.usageConsent, usageStatus
                    ),
                    onToggle = { enabled ->
                        onGamingAccessToggle(GamingAccessConsent.USAGE, enabled)
                        // Turning the switch ON is the request: go straight to Android's screen.
                        if (enabled && !usageStatus.isGranted) {
                            openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }
                    },
                    metrics = metrics
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                GamingAccessRow(
                    icon = Icons.Default.DoNotDisturbOn,
                    titleRes = R.string.onb_notifications_title,
                    explanationRes = R.string.policy_notifications,
                    checked = dndOn,
                    status = GamingAccessStatus.of(
                        GamingAccessConsent.NOTIFICATIONS, access.notificationConsent, dndStatus
                    ),
                    onToggle = { enabled ->
                        onGamingAccessToggle(GamingAccessConsent.NOTIFICATIONS, enabled)
                        if (enabled && !dndStatus.isGranted) {
                            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        }
                    },
                    metrics = metrics
                )
            }
        }
        ChecklistGroup(
            index = "02",
            label = stringResource(R.string.onb_perm_group_essential),
            metrics = metrics
        ) {
            if (metrics.showSummaries) GroupSummary(R.string.onb_essential_summary)
            PermissionRows(specs = essential, metrics = metrics)
        }
    }
}

/** Page two: the system grants and the optional app permissions. */
@Composable
private fun SystemChecklist(system: List<PermissionSpec>, additional: List<PermissionSpec>) {
    // Narrow: 3 + 3 rows. Wide: each group collapses to two lines.
    ChecklistFit(narrowRows = 6, wideRows = 4) { metrics ->
        ChecklistGroup(
            index = "01",
            label = stringResource(R.string.onb_perm_group_system),
            metrics = metrics
        ) {
            if (metrics.showSummaries) GroupSummary(R.string.onb_system_summary)
            PermissionRows(specs = system, metrics = metrics)
        }
        ChecklistGroup(
            index = "02",
            label = stringResource(R.string.onb_perm_group_additional),
            metrics = metrics
        ) {
            if (metrics.showSummaries) GroupSummary(R.string.onb_additional_summary)
            PermissionRows(specs = additional, metrics = metrics)
        }
    }
}

@Composable
private fun ChecklistGroup(
    index: String,
    label: String,
    metrics: ChecklistMetrics,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)) {
        OnboardingSectionHeader(index = index, label = label)
        content()
    }
}

/** Which two-page name belongs to each half. */
private val PermissionPart.titleRes: Int
    get() = if (this == PermissionPart.ACCESS) R.string.onb_tab_access else R.string.onb_tab_system

/**
 * The card that holds the three optional gaming-access switches.
 *
 * One bordered surface of three rows, each with its own icon badge and switch, so the choices read
 * as one decision block rather than three unrelated tiles.
 */
@Composable
private fun GamingAccessCard(dense: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(vertical = if (dense) 0.dp else 4.dp),
            content = content
        )
    }
}

/**
 * One gaming-access row: the switch *is* the request, and the pill states what is in effect now.
 *
 * There is no separate Allow/Open-settings button any more — flipping the switch on does both
 * jobs, and the status explains what is still missing. The row takes its height from the page
 * metrics, so three of them plus the privilege rows fit one screen without scrolling.
 */
@Composable
private fun GamingAccessRow(
    icon: ImageVector,
    @StringRes titleRes: Int,
    @StringRes explanationRes: Int,
    checked: Boolean,
    status: GamingAccessStatus,
    onToggle: (Boolean) -> Unit,
    metrics: ChecklistMetrics,
    /** True for the consent-only row (installed apps), which has no Android screen behind it. */
    consentOnly: Boolean = false,
) {
    val granted = status == GamingAccessStatus.GRANTED
    val statusRes = when (status) {
        GamingAccessStatus.GRANTED -> R.string.onb_perm_granted
        GamingAccessStatus.NOT_GRANTED -> R.string.onb_perm_not_granted
        GamingAccessStatus.AWAITING_ANDROID -> R.string.onb_access_awaiting_android
        GamingAccessStatus.DISABLED_IN_APP -> R.string.onb_access_disabled_in_app
        GamingAccessStatus.VERIFYING -> R.string.onb_perm_verifying
        GamingAccessStatus.DISCONNECTED -> R.string.onb_perm_disconnected
        GamingAccessStatus.UNAVAILABLE -> R.string.onb_perm_unavailable
        GamingAccessStatus.UNSUPPORTED -> R.string.onb_perm_unsupported
    }
    val dense = metrics.dense
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.rowHeight)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onToggle)
            .padding(horizontal = 12.dp, vertical = if (dense) 2.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionBadge(
            icon = icon,
            granted = granted,
            active = checked,
            size = if (dense) 26.dp else 32.dp
        )
        Spacer(Modifier.width(if (dense) 8.dp else 12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                stringResource(titleRes),
                fontSize = if (dense) 13.sp else 14.sp,
                lineHeight = if (dense) 15.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(if (dense) 2.dp else 4.dp))
            StatusPill(
                text = stringResource(statusRes),
                color = gamingStatusColor(status),
                spinner = status == GamingAccessStatus.VERIFYING,
                // "Not granted — finish in Android settings" is a sentence in every shipped
                // language; the pill wraps to two lines rather than truncating it mid-word.
                maxLines = if (dense) 1 else 2,
            )
        }
        InfoButton(
            topic = InfoTopic(
                name = InfoText.Res(titleRes),
                sections = listOf(InfoSection(
                    title = InfoText.Res(R.string.sys_info_what_title),
                    paragraphs = buildList {
                        add(InfoText.Res(explanationRes))
                        if (consentOnly) add(InfoText.Res(R.string.onb_inventory_visibility))
                        add(InfoText.Res(R.string.policy_access_intro))
                        add(InfoText.Res(R.string.core_perm_restricted_hint))
                    },
                )),
            )
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun gamingStatusColor(status: GamingAccessStatus): Color = when (status) {
    GamingAccessStatus.GRANTED -> PermissionGrantedGreen
    GamingAccessStatus.AWAITING_ANDROID -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * One permission as a full-width row.
 *
 * Icon badge, name, one-line effect, colour-coded status pill and the info control. The whole row
 * is the grant/open-settings target while an action exists; once granted it becomes a status row
 * and only the info button stays interactive.
 */
internal class PermissionSpec(
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val status: AccessStatus,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val actionable: Boolean = status == AccessStatus.DENIED,
    @StringRes val extraRes: Int? = null,
    /** Already-resolved status words for the rows whose status needs more than [status]. */
    val statusLabel: String? = null,
    /** One extra line under the status (the detected root manager, for instance). */
    val detail: String? = null
) {
    val granted: Boolean get() = status.isGranted
}

/** Rows in one column, or two on a wide window; each line takes the page's row height. */
@Composable
internal fun PermissionRows(specs: List<PermissionSpec>, metrics: ChecklistMetrics) {
    if (!metrics.wide) {
        Column(verticalArrangement = Arrangement.spacedBy(metrics.rowGap)) {
            specs.forEach { PermissionRow(spec = it, metrics = metrics) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(metrics.rowGap)) {
            specs.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { spec ->
                        PermissionRow(spec = spec, metrics = metrics, modifier = Modifier.weight(1f))
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun PermissionRow(
    spec: PermissionSpec,
    metrics: ChecklistMetrics,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    val dense = metrics.dense
    val container by animateColorAsState(
        targetValue = when {
            spec.granted -> PermissionGrantedGreen.copy(alpha = 0.08f)
            spec.actionable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        },
        label = "permissionRowContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            // Green, not the accent: the accent is this screen's "act on me" colour, and a
            // granted row wearing it read as an error while its own pill said Granted.
            spec.granted -> PermissionGrantedGreen.copy(alpha = 0.45f)
            spec.actionable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        label = "permissionRowBorder"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = metrics.rowHeight)
            .clip(shape)
            .background(container)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .clickable(enabled = spec.actionable, role = Role.Button, onClick = spec.onClick)
            .padding(
                start = 12.dp,
                end = 4.dp,
                top = if (dense) 2.dp else 6.dp,
                bottom = if (dense) 2.dp else 6.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PermissionBadge(
            icon = spec.icon,
            granted = spec.granted,
            active = spec.actionable,
            size = if (dense) 26.dp else 32.dp
        )
        Spacer(Modifier.width(if (dense) 8.dp else 12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = stringResource(spec.titleRes),
                fontSize = if (dense) 13.sp else 14.sp,
                lineHeight = if (dense) 15.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (spec.granted || spec.actionable) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // The description slot, sized to the tier. A row that names the detected root manager
            // shows that line from 67 dp (it is the more specific fact) and only reaches the
            // generic description at 83 dp, when there is room for both.
            val detail = spec.detail
            val showDetail = detail != null && !dense && metrics.rowHeight >= 67.dp * metrics.scriptScale
            val showSubtitle = !dense && metrics.rowHeight >=
                (if (detail != null) 83.dp else 68.dp) * metrics.scriptScale
            if (showSubtitle) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(spec.subtitleRes),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showDetail) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail.orEmpty(),
                    fontSize = if (showSubtitle) 10.sp else 11.sp,
                    lineHeight = if (showSubtitle) 13.sp else 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(if (dense) 2.dp else 4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // The pill yields width to the action cue instead of pushing it out of the row:
                // a long translated status (Arabic/Persian) ellipsizes, the cue stays legible.
                StatusPill(
                    text = spec.statusLabel ?: stringResource(spec.status.labelRes),
                    color = permissionStatusColor(spec),
                    icon = if (spec.granted) Icons.Default.Check else null,
                    spinner = spec.status == AccessStatus.VERIFYING,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // The action cue and the status pill are mutually exclusive: a granted
                // permission must never read "Grant" next to "Granted".
                if (spec.actionable && !spec.granted && spec.status != AccessStatus.UNSUPPORTED && !dense) {
                    Text(
                        text = stringResource(R.string.core_grant),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        PermissionInfoButton(spec)
        if (spec.actionable) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Squircle icon badge. The tint follows the row state, so a granted row is green and an actionable
 * one wears the accent before a single word of status is read.
 */
@Composable
private fun PermissionBadge(
    icon: ImageVector,
    granted: Boolean,
    active: Boolean,
    size: Dp
) {
    val container by animateColorAsState(
        targetValue = when {
            granted -> PermissionGrantedGreen.copy(alpha = 0.16f)
            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)
        },
        label = "permissionBadgeContainer"
    )
    val tint by animateColorAsState(
        targetValue = when {
            granted -> PermissionGrantedGreen
            active -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "permissionBadgeTint"
    )
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.32f))
            .background(container),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/** Compact state badge: the words plus, where it helps, one glyph or a spinner. */
@Composable
private fun StatusPill(
    text: String,
    color: Color,
    icon: ImageVector? = null,
    spinner: Boolean = false,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (spinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.5.dp,
                color = color
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = maxLines,
            softWrap = maxLines > 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun permissionStatusColor(spec: PermissionSpec): Color = when {
    spec.granted -> PermissionGrantedGreen
    spec.actionable -> MaterialTheme.colorScheme.primary
    spec.status == AccessStatus.DISCONNECTED || spec.status == AccessStatus.UNAVAILABLE ->
        AccessWarnAmber
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** One tap opens the shared info sheet; the explanation is never printed in the row. */
@Composable
internal fun PermissionInfoButton(spec: PermissionSpec) {
    val topic = InfoTopic(
        name = InfoText.Res(spec.titleRes),
        sections = listOf(
            InfoSection(
                title = InfoText.Res(R.string.sys_info_what_title),
                paragraphs = buildList {
                    add(InfoText.Res(spec.subtitleRes))
                    spec.extraRes?.let { add(InfoText.Res(it)) }
                }
            )
        )
    )
    InfoButton(topic = topic)
}

/** Material green that stays legible as a dot/check on both the paper and charcoal schemes. */
internal val PermissionGrantedGreen = Color(0xFF43A047)

/** Amber for the "present but not connected / unavailable" states: a warning, not an error. */
internal val AccessWarnAmber = Color(0xFFF57C00)

@StringRes
private fun rootStatusLabelRes(status: AccessStatus): Int = when (status) {
    AccessStatus.GRANTED -> R.string.onb_perm_granted
    AccessStatus.DENIED -> R.string.core_root_state_denied
    AccessStatus.DISCONNECTED -> R.string.core_root_state_disconnected
    AccessStatus.UNAVAILABLE -> R.string.core_root_state_unavailable
    AccessStatus.VERIFYING -> R.string.onb_perm_verifying
    AccessStatus.UNSUPPORTED -> R.string.onb_perm_unsupported
}

@StringRes
private fun shizukuStatusLabelRes(status: AccessStatus): Int = when (status) {
    AccessStatus.GRANTED -> R.string.onb_perm_granted
    AccessStatus.DENIED -> R.string.core_shizuku_state_denied
    AccessStatus.DISCONNECTED -> R.string.core_shizuku_state_stopped
    AccessStatus.UNAVAILABLE -> R.string.core_shizuku_state_unavailable
    AccessStatus.VERIFYING -> R.string.onb_perm_verifying
    AccessStatus.UNSUPPORTED -> R.string.onb_perm_unsupported
}
