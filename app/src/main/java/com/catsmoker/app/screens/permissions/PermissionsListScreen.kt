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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
 * Onboarding renders one half per step ([PermissionViewModel.UiState.checklistPart]) because the
 * eleven capabilities cannot fit one screen and no step may scroll. Settings re-enters the same
 * checklist as a two-page wizard: the page's name is the screen title with a "1 / 2" counter, the
 * first page offers Next, the second offers Back and Finish, and the top-left arrow leaves for
 * Settings. Switching pages slides horizontally; nothing is hidden behind a tab row or a
 * switcher, so the action at the bottom always names where the thumb is going next.
 *
 * Both entry points share the same rows, gates and live statuses. The only flavor difference lives
 * in the Storage row (`!modernStorage || VariantCapabilities.HAS_ALL_FILES_ACCESS`).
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
    onAccessChange: (String, Boolean) -> Unit = { _, _ -> },
    onConfirmAccessRequest: (String) -> Unit = {},
    /** First permission page's Continue; the choices stay drafts until [onDone]. */
    onContinue: () -> Unit = {},
    onBack: () -> Unit = {},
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

    val essential = listOf(
        PermissionSpec(
            titleRes = R.string.core_perm_root_title,
            subtitleRes = R.string.core_perm_root_sub,
            status = root,
            actionable = root == AccessStatus.DENIED || root == AccessStatus.DISCONNECTED,
            extraRes = if (root == AccessStatus.UNAVAILABLE) R.string.core_perm_root_unavailable else null,
            icon = Icons.Default.Terminal,
            onClick = onRequestRoot
        ),
        PermissionSpec(
            titleRes = R.string.core_perm_shizuku_title,
            subtitleRes = R.string.core_perm_shizuku_sub,
            status = shizuku,
            extraRes = when (shizuku) {
                AccessStatus.DENIED -> R.string.core_perm_shizuku_not_granted
                AccessStatus.DISCONNECTED, AccessStatus.UNAVAILABLE -> R.string.core_perm_shizuku_not_running
                else -> null
            },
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
                    openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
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
            onClick = {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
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

    // Settings and onboarding share both halves. Onboarding asks one half per step; a Settings
    // revisit walks the same two halves as pages, and the page name is the screen title.
    var settingsPart by rememberSaveable { mutableStateOf(PermissionPart.ACCESS) }
    val part = if (uiState.isOnboarding) uiState.checklistPart else settingsPart
    val stepIndex = if (part == PermissionPart.ACCESS) {
        OnboardingState.Step.PERMISSIONS_ACCESS.ordinal
    } else {
        OnboardingState.Step.PERMISSIONS_SYSTEM.ordinal
    }

    // A Settings revisit treats the two halves as a wizard page stack: back on page two steps to
    // page one, and page one hands back to Settings. Onboarding has its own ordered Back arrow.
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
        // No subtitle: the rows below already say, per line, what is granted, and the section
        // headers name the group the user is looking at.
        subtitle = "",
        showProgress = uiState.isOnboarding,
        // Both entry points offer a way back: onboarding returns to its previous step, Settings
        // returns to the Settings list from page one and to page one from page two.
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
                    // Optional and essential access come first; the flow finishes on the next
                    // page, and nothing is committed before its footer.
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
                // Settings: one primary action per page, always in the thumb zone. Page one moves
                // forward; page two offers the way back next to the finish, and nothing else.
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
        // Deliberately no scroll container: each page is measured to fit one screen, and the
        // adaptive heights inside each checklist spend the spare height on the cards instead of
        // leaving a dead band between the content and the footer.
        Column(modifier = Modifier.fillMaxSize()) {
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
                        choices = uiState.choices,
                        access = access,
                        essential = essential,
                        onAccessChange = onAccessChange,
                        onConfirmAccessRequest = onConfirmAccessRequest,
                        openSettings = { openSettings(it) }
                    )
                    PermissionPart.SYSTEM -> SystemChecklist(system = system, additional = additional)
                }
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
 * Page one: the three optional consents plus the two privilege doors.
 *
 * The consents are one card of three icon rows; each row states the access in effect now rather
 * than promising what the switch would do. Essential follows because root and Shizuku decide
 * every privileged reading the second page relies on.
 *
 * Rows and tiles take a share of the spare height on tall phones, and the block is centred in the
 * body, so the page reads as roomy instead of parking under the title. Compact phones keep the
 * base measurements, which still fit a 640 dp viewport without clipping.
 */
@Composable
private fun AccessChecklist(
    choices: OnboardingState,
    access: AndroidAccess,
    essential: List<PermissionSpec>,
    onAccessChange: (String, Boolean) -> Unit,
    onConfirmAccessRequest: (String) -> Unit,
    openSettings: (Intent) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val slack = (maxHeight - 396.dp).coerceAtLeast(0.dp)
        val rowMinHeight = (64.dp + slack * 0.12f).coerceIn(64.dp, 100.dp)
        val tileHeight = (104.dp + slack * 0.12f).coerceIn(104.dp, 140.dp)
        val sectionGap = (10.dp + slack * 0.06f).coerceIn(10.dp, 28.dp)
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(sectionGap, Alignment.CenterVertically),
        ) {
            PermissionGroup(index = "01", label = stringResource(R.string.policy_access_title)) {
                Text(
                    text = stringResource(R.string.onb_access_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                // One card of three rows, not three cards: each consent is a state and a switch,
                // and the Android request sits on the row instead of in a button band of its own.
                GamingAccessCard {
                    GamingAccessRow(
                        icon = Icons.Default.Apps,
                        titleRes = R.string.onb_inventory_title,
                        explanationRes = R.string.policy_inventory,
                        selected = choices.inventory,
                        onChange = { onAccessChange(GamingAccessConsent.INVENTORY, it) },
                        status = GamingAccessStatus.of(
                            selected = choices.inventory,
                            confirmed = access.inventoryConsent,
                        ),
                        minHeight = rowMinHeight,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    GamingAccessRow(
                        icon = Icons.Default.Visibility,
                        titleRes = R.string.onb_usage_title,
                        explanationRes = R.string.policy_usage,
                        selected = choices.usage,
                        onChange = { onAccessChange(GamingAccessConsent.USAGE, it) },
                        status = GamingAccessStatus.of(
                            selected = choices.usage,
                            confirmed = access.usageConsent,
                            android = access[AppPermission.USAGE],
                        ),
                        onRequest = {
                            onConfirmAccessRequest(GamingAccessConsent.USAGE)
                            openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        },
                        minHeight = rowMinHeight,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    GamingAccessRow(
                        icon = Icons.Default.DoNotDisturbOn,
                        titleRes = R.string.onb_notifications_title,
                        explanationRes = R.string.policy_notifications,
                        selected = choices.notifications,
                        onChange = { onAccessChange(GamingAccessConsent.NOTIFICATIONS, it) },
                        status = GamingAccessStatus.of(
                            selected = choices.notifications,
                            confirmed = access.notificationConsent,
                            android = access[AppPermission.DO_NOT_DISTURB],
                        ),
                        onRequest = {
                            onConfirmAccessRequest(GamingAccessConsent.NOTIFICATIONS)
                            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        },
                        minHeight = rowMinHeight,
                    )
                }
            }
            PermissionGroup(index = "02", label = stringResource(R.string.onb_perm_group_essential)) {
                Text(
                    text = stringResource(R.string.onb_essential_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                PermissionGrid(specs = essential, tileHeight = tileHeight)
            }
        }
    }
}

/**
 * Page two: the system grants and the optional app permissions.
 *
 * The two groups sit side by side as single-file stacks: three card heights instead of four, and
 * the labels stay apart so "System" and "Additional" keep their meaning. The cards themselves grow
 * into the spare height (clamped at both ends) so they fill the body instead of stopping in its
 * top third; on a compact phone the 108 dp floor still fits without clipping.
 */
@Composable
private fun SystemChecklist(system: List<PermissionSpec>, additional: List<PermissionSpec>) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val slack = (maxHeight - 406.dp).coerceAtLeast(0.dp)
        val tileGap = (8.dp + slack * 0.05f).coerceIn(8.dp, 20.dp)
        val tileHeight = ((maxHeight - 40.dp - tileGap * 2) / 3).coerceIn(108.dp, 168.dp)
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                PermissionGroup(index = "01", label = stringResource(R.string.onb_perm_group_system)) {
                    Text(
                        text = stringResource(R.string.onb_system_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    PermissionGrid(
                        specs = system,
                        tileHeight = tileHeight,
                        columns = 1,
                        spacing = tileGap
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                PermissionGroup(index = "02", label = stringResource(R.string.onb_perm_group_additional)) {
                    Text(
                        text = stringResource(R.string.onb_additional_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    PermissionGrid(
                        specs = additional,
                        tileHeight = tileHeight,
                        columns = 1,
                        spacing = tileGap
                    )
                }
            }
        }
    }
}

/** Which two-page name belongs to each half. */
private val PermissionPart.titleRes: Int
    get() = if (this == PermissionPart.ACCESS) R.string.onb_tab_access else R.string.onb_tab_system

/**
 * The card that holds the three optional consents.
 *
 * One bordered surface of three rows, each with its own icon badge and switch, so the choices read
 * as one decision block rather than three unrelated tiles.
 */
@Composable
private fun GamingAccessCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        // The last row's request pill would otherwise sit a couple of dp above the border.
        Column(modifier = Modifier.padding(vertical = 4.dp), content = content)
    }
}

/**
 * One consent: the switch edits the choice, the pill states the access in effect now.
 *
 * The Android request lives on the row rather than in a band below it. It is only offered while the
 * state is ANDROID_REQUIRED, which is exactly when the switch alone cannot deliver the feature.
 */
@Composable
private fun GamingAccessRow(
    icon: ImageVector,
    @StringRes titleRes: Int,
    @StringRes explanationRes: Int,
    selected: Boolean,
    onChange: (Boolean) -> Unit,
    status: GamingAccessStatus,
    onRequest: (() -> Unit)? = null,
    /** Grows with the page's spare height so the consent card does not sit in a short band. */
    minHeight: Dp = 64.dp,
) {
    val granted = status == GamingAccessStatus.GRANTED
    val statusRes = when (status) {
        GamingAccessStatus.GRANTED -> R.string.onb_perm_granted
        GamingAccessStatus.NOT_GRANTED -> R.string.onb_perm_not_granted
        GamingAccessStatus.ANDROID_REQUIRED -> R.string.onb_android_not_granted
        GamingAccessStatus.PENDING_SAVE -> R.string.onb_access_pending_save
        GamingAccessStatus.VERIFYING -> AccessStatus.VERIFYING.labelRes
        GamingAccessStatus.DISCONNECTED -> AccessStatus.DISCONNECTED.labelRes
        GamingAccessStatus.UNAVAILABLE -> AccessStatus.UNAVAILABLE.labelRes
        GamingAccessStatus.UNSUPPORTED -> AccessStatus.UNSUPPORTED.labelRes
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .toggleable(value = selected, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionBadge(icon = icon, granted = granted, active = selected, size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(titleRes),
                fontSize = 13.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(
                    text = stringResource(statusRes),
                    color = gamingStatusColor(status)
                )
                if (status == GamingAccessStatus.ANDROID_REQUIRED && onRequest != null) {
                    // The only control on the row that leaves the app: a filled tonal pill, so it
                    // does not read as another status label.
                    TextButton(
                        onClick = onRequest,
                        modifier = Modifier.heightIn(min = 32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text(
                            stringResource(R.string.onb_allow_open_settings),
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        InfoButton(
            topic = InfoTopic(
                name = InfoText.Res(titleRes),
                sections = listOf(InfoSection(
                    title = InfoText.Res(R.string.sys_info_what_title),
                    paragraphs = buildList {
                        add(InfoText.Res(explanationRes))
                        if (onRequest == null) add(InfoText.Res(R.string.onb_inventory_visibility))
                        add(InfoText.Res(R.string.policy_access_intro))
                        add(InfoText.Res(R.string.core_perm_restricted_hint))
                    },
                )),
            ),
            compact = true,
        )
        Switch(checked = selected, onCheckedChange = null)
    }
}

@Composable
private fun gamingStatusColor(status: GamingAccessStatus): Color = when (status) {
    GamingAccessStatus.GRANTED -> PermissionGrantedGreen
    GamingAccessStatus.ANDROID_REQUIRED, GamingAccessStatus.PENDING_SAVE ->
        MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * One permission as a card: icon badge, name, and a status pill; the explanation stays behind the
 * info control. The whole card is the grant/open-settings target while an action exists; once
 * granted it becomes a status card and only the info button stays interactive.
 */
internal class PermissionSpec(
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val status: AccessStatus,
    val actionable: Boolean = status == AccessStatus.DENIED,
    @StringRes val extraRes: Int? = null,
    val icon: ImageVector,
    val onClick: () -> Unit
) {
    val granted: Boolean get() = status.isGranted
}

@Composable
internal fun PermissionGroup(
    index: String,
    label: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        OnboardingSectionHeader(index = index, label = label)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
internal fun PermissionGrid(
    specs: List<PermissionSpec>,
    tileHeight: Dp,
    columns: Int = 2,
    spacing: Dp = 4.dp
) {
    Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
        specs.chunked(columns).forEach { row ->
            if (row.size == 1) {
                PermissionTile(
                    spec = row.first(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(tileHeight)
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { spec ->
                        PermissionTile(
                            spec = spec,
                            modifier = Modifier
                                .weight(1f)
                                .height(tileHeight)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PermissionTile(spec: PermissionSpec, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    val container by animateColorAsState(
        targetValue = when {
            spec.granted -> PermissionGrantedGreen.copy(alpha = 0.10f)
            spec.actionable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
        },
        label = "permissionTileContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            // Green, not the accent: the accent is this screen's "act on me" colour, and a
            // granted tile wearing it read as an error while its own pill said Granted.
            spec.granted -> PermissionGrantedGreen.copy(alpha = 0.55f)
            spec.actionable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        label = "permissionTileBorder"
    )
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(shape)
            .background(container)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .clickable(
                enabled = spec.actionable,
                role = Role.Button,
                onClick = spec.onClick
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PermissionBadge(
                icon = spec.icon,
                granted = spec.granted,
                active = spec.actionable,
                size = 30.dp
            )
            Spacer(Modifier.weight(1f))
            PermissionInfoButton(spec)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(spec.titleRes),
            fontSize = 13.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (spec.granted || spec.actionable) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Spacer(Modifier.height(5.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusPill(
                text = stringResource(spec.status.labelRes),
                color = permissionStatusColor(spec),
                icon = if (spec.granted) Icons.Default.Check else null
            )
            if (spec.actionable) {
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
}

/**
 * Squircle icon badge. The tint follows the card state, so a granted row is green and an actionable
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

/** Compact state badge: the words plus, where it helps, one glyph. */
@Composable
private fun StatusPill(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = text,
            fontSize = 10.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun permissionStatusColor(spec: PermissionSpec): Color = when {
    spec.granted -> PermissionGrantedGreen
    spec.actionable -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
}

/** One tap opens the shared info sheet; the explanation is never printed in the card. */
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
    InfoButton(topic = topic, compact = true)
}

/** Material green that stays legible as a dot/check on both the paper and charcoal schemes. */
internal val PermissionGrantedGreen = Color(0xFF43A047)
