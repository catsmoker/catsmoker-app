package com.catsmoker.app.ui.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.catsmoker.app.R
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.platform.permissions.RequirementFixType
import com.catsmoker.app.platform.permissions.RequirementGate
import com.catsmoker.app.platform.permissions.RequirementItem
import com.catsmoker.app.platform.permissions.RequirementReport
import com.catsmoker.app.platform.shell.ShellRunner
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RequirementEntryPoint {
    fun requirementGate(): RequirementGate
    fun shellRunner(): ShellRunner
}

@Composable
fun rememberRequirementRequester(): RequirementRequester {
    val appContext = LocalContext.current.applicationContext
    val entry = remember(appContext) {
        EntryPointAccessors.fromApplication(appContext, RequirementEntryPoint::class.java)
    }
    return rememberRequirementRequester(entry.requirementGate(), entry.shellRunner())
}

class RequirementRequester(
    private val requirementGate: RequirementGate,
    private val shellRunner: ShellRunner,
    private val scope: CoroutineScope
) {
    var activeReport by mutableStateOf<RequirementReport?>(null)
        private set
    var activeToolName by mutableStateOf<String>("")
        private set

    /**
     * Why the last explicit request was refused (root prompt denied, Shizuku grant refused), as a
     * string resource. Null when nothing has been refused. The dialog shows it so a refused grant
     * is stated instead of looking like an unresponsive button.
     */
    var refusalRes by mutableStateOf<Int?>(null)
        private set

    private var pendingAction: (() -> Unit)? = null
    private var pendingRequirements: List<FeatureRequirement> = emptyList()

    /** True while a tool is waiting on this dialog, so passive resume hooks can stay cheap. */
    val isPending: Boolean get() = pendingRequirements.isNotEmpty() && pendingAction != null

    fun request(
        requirements: List<FeatureRequirement>,
        toolName: String,
        onSatisfied: () -> Unit
    ) {
        val report = requirementGate.evaluate(requirements)
        if (report.isSatisfied) {
            onSatisfied()
            return
        }
        pendingAction = onSatisfied
        pendingRequirements = requirements
        activeToolName = toolName
        activeReport = report
        refusalRes = null
        // The cached root/Shizuku snapshot can be older than the device (a cold start, a grant
        // made in another app). Re-probe once before leaving the user on a dialog that may be a
        // false warning: if the channel answers, this closes itself and runs the action.
        if (report.missing.any { it.requirement.involvesPrivilegeChannel() }) {
            scope.launch {
                shellRunner.refreshRootPermission().await()
                shellRunner.refreshShizukuPermission()
                reevaluate()
            }
        }
    }

    private fun FeatureRequirement.involvesPrivilegeChannel(): Boolean = when (this) {
        FeatureRequirement.Root,
        FeatureRequirement.Shizuku,
        FeatureRequirement.RootOrShizuku,
        FeatureRequirement.RootOrShizukuOrWriteSecureSettings,
        FeatureRequirement.RootOrShizukuOrWriteSettings -> true
        // An AnyOf group is expanded by the gate into its alternatives, so the alternatives carry
        // the flag themselves; a nested AnyOf still counts.
        is FeatureRequirement.AnyOf -> true
        else -> false
    }

    /**
     * Re-reads the live OS state and either updates the dialog or runs the parked action.
     *
     * No PermissionManager refresh is triggered here: every probe inside [RequirementGate.evaluate]
     * already reads the OS directly, and asking for a broadcast refresh on each call both duplicated
     * the work and made this method unsafe to call from a flow collector.
     */
    fun reevaluate() {
        val reqs = pendingRequirements
        if (reqs.isEmpty() || pendingAction == null) return
        val report = requirementGate.evaluate(reqs)
        if (report.isSatisfied) {
            val action = pendingAction
            dismiss()
            action?.invoke()
        } else {
            activeReport = report
        }
    }

    fun dismiss() {
        activeReport = null
        pendingAction = null
        pendingRequirements = emptyList()
        activeToolName = ""
        refusalRes = null
    }

    fun requestRoot() {
        refusalRes = null
        scope.launch {
            // A denied su prompt is a refusal the user must be told about; without this the
            // button looked like it did nothing at all.
            if (!shellRunner.requestRootPermission()) refusalRes = R.string.core_perm_root_denied
            reevaluate()
        }
    }

    fun requestShizuku() {
        refusalRes = null
        scope.launch {
            if (!shellRunner.requestShizukuPermission()) {
                refusalRes = R.string.core_perm_shizuku_not_granted
            }
            reevaluate()
        }
    }
}

@Composable
fun rememberRequirementRequester(
    requirementGate: RequirementGate,
    shellRunner: ShellRunner
): RequirementRequester {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val requester = remember(requirementGate, shellRunner, scope) {
        RequirementRequester(requirementGate, shellRunner, scope)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            // Only a pending dialog has anything to decide, and only then is a re-probe worth it:
            // PermissionManager already refreshes on every activity resume, and every caller of
            // rememberRequirementRequester() would otherwise add its own concurrent root probe
            // (a foreground screen has several).
            if (event == Lifecycle.Event.ON_RESUME && requester.isPending) {
                scope.launch {
                    // Wait for the root re-probe before deciding, so a grant made in Settings — or
                    // a revocation — is seen before the pending action is run or kept alive.
                    shellRunner.refreshRootPermission().await()
                    requester.reevaluate()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return requester
}

@Composable
fun RequirementDialog(
    requester: RequirementRequester,
    onSafPickNeeded: ((String) -> Unit)? = null
) {
    val report = requester.activeReport ?: return
    val context = LocalContext.current

    val singlePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        requester.reevaluate()
    }

    val multiPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        requester.reevaluate()
    }

    AlertDialog(
        onDismissRequest = { requester.dismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = stringResource(R.string.gt_req_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.gt_req_dialog_subtitle, requester.activeToolName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                requester.refusalRes?.let { messageRes ->
                    Text(
                        text = stringResource(messageRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // A group of alternatives is satisfied by any one of them, so say that once
                // instead of making the user think every card has to be granted.
                if (report.missing.any { it.isAlternative }) {
                    Text(
                        text = stringResource(R.string.gt_req_any_of_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                report.missing.forEach { item ->
                    RequirementItemCard(
                        item = item,
                        onRequestRuntime = { perms ->
                            if (perms.size == 1) singlePermLauncher.launch(perms.first())
                            else multiPermLauncher.launch(perms)
                        },
                        onOpenSettings = { intent ->
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, R.string.onb_settings_unavailable, Toast.LENGTH_LONG).show()
                            }
                        },
                        onOptInConsent = { key ->
                            GamingAccessConsent.setAllowed(context, key, true)
                            requester.reevaluate()
                        },
                        onRequestRoot = { requester.requestRoot() },
                        onRequestShizuku = { requester.requestShizuku() },
                        onOpenShizukuApp = {
                            val launchIntent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            if (launchIntent != null) {
                                try { context.startActivity(launchIntent) } catch (_: Exception) {}
                            }
                        },
                        onSafPick = { uri -> onSafPickNeeded?.invoke(uri) }
                    )
                }

                // Requirements the installed flavor/device cannot satisfy are shown too, so a
                // blocked action explains itself instead of presenting an empty dialog.
                report.unsupported.forEach { item ->
                    RequirementItemCard(
                        item = item,
                        onRequestRuntime = {},
                        onOpenSettings = {},
                        onOptInConsent = {},
                        onRequestRoot = {},
                        onRequestShizuku = {},
                        onOpenShizukuApp = {},
                        onSafPick = {}
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { requester.dismiss() }) {
                Text(stringResource(R.string.info_close))
            }
        }
    )
}

@Composable
private fun RequirementItemCard(
    item: RequirementItem,
    onRequestRuntime: (Array<String>) -> Unit,
    onOpenSettings: (Intent) -> Unit,
    onOptInConsent: (String) -> Unit,
    onRequestRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizukuApp: () -> Unit,
    onSafPick: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant.copy(alpha = 0.5f))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(item.titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface
            )
            Text(
                text = stringResource(item.status.labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = when (item.status) {
                    AccessStatus.GRANTED -> colors.primary
                    AccessStatus.VERIFYING -> colors.tertiary
                    else -> colors.error
                }
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(item.descriptionRes),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )

        item.fixType?.let { fix ->
            Spacer(modifier = Modifier.height(8.dp))
            when (fix) {
                RequirementFixType.RUNTIME_PERMISSION -> {
                    item.runtimePermissions?.let { perms ->
                        CatsmokerButton(
                            onClick = { onRequestRuntime(perms) },
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        ) {
                            Text(stringResource(R.string.core_grant), fontSize = 12.sp)
                        }
                    }
                }
                RequirementFixType.SETTINGS_INTENT, RequirementFixType.VPN_PREPARE -> {
                    item.settingsIntent?.let { intent ->
                        CatsmokerButton(
                            onClick = { onOpenSettings(intent) },
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        ) {
                            Text(stringResource(R.string.onb_allow_open_settings), fontSize = 12.sp)
                        }
                    }
                }
                RequirementFixType.CONSENT_OPT_IN -> {
                    item.consentKey?.let { key ->
                        CatsmokerButton(
                            onClick = { onOptInConsent(key) },
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        ) {
                            Text(stringResource(R.string.gt_grant_consent), fontSize = 12.sp)
                        }
                    }
                }
                RequirementFixType.REQUEST_ROOT -> {
                    CatsmokerButton(
                        onClick = onRequestRoot,
                        modifier = Modifier.fillMaxWidth().height(36.dp)
                    ) {
                        Text(stringResource(R.string.gt_grant_root), fontSize = 12.sp)
                    }
                }
                RequirementFixType.REQUEST_SHIZUKU -> {
                    CatsmokerButton(
                        onClick = onRequestShizuku,
                        modifier = Modifier.fillMaxWidth().height(36.dp)
                    ) {
                        Text(stringResource(R.string.gt_grant_shizuku), fontSize = 12.sp)
                    }
                }
                RequirementFixType.OPEN_SHIZUKU_APP -> {
                    CatsmokerButton(
                        onClick = onOpenShizukuApp,
                        modifier = Modifier.fillMaxWidth().height(36.dp)
                    ) {
                        Text(stringResource(R.string.gt_open_shizuku), fontSize = 12.sp)
                    }
                }
                RequirementFixType.WRITE_SECURE_SETTINGS_HINT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CatsmokerOutlinedButton(
                                onClick = onRequestRoot,
                                modifier = Modifier.weight(1f).height(36.dp)
                            ) {
                                Text(stringResource(R.string.gt_label_root), fontSize = 11.sp)
                            }
                            CatsmokerOutlinedButton(
                                onClick = onRequestShizuku,
                                modifier = Modifier.weight(1f).height(36.dp)
                            ) {
                                Text(stringResource(R.string.gt_label_shizuku), fontSize = 11.sp)
                            }
                        }
                        SelectionContainer {
                            Text(
                                text = stringResource(R.string.gt_adb_hint_cmd),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surface)
                                    .padding(8.dp)
                            )
                        }
                    }
                }
                RequirementFixType.SAF_REPICK -> {
                    item.safUri?.let { uri ->
                        CatsmokerButton(
                            onClick = { onSafPick(uri) },
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        ) {
                            Text(stringResource(R.string.core_grant), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
