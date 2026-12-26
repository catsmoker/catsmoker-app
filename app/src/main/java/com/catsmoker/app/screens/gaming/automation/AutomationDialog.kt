package com.catsmoker.app.screens.gaming.automation

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.GameInfo
import com.catsmoker.app.screens.gaming.GameSettings
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.gamingOperationLabel
import com.catsmoker.app.ui.components.BlurredAlertDialog
import com.catsmoker.app.ui.components.BlurredDialog
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.NoticeTone
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AutomationControlsEntryPoint {
    fun access(): AutomationAccess
    fun automation(): GameAutomation
}

@Composable
private fun automationControls(): AutomationControlsEntryPoint {
    val context = LocalContext.current
    return remember { EntryPointAccessors.fromApplication(context.applicationContext, AutomationControlsEntryPoint::class.java) }
}

@Composable
fun AutomationEntry(onClick: () -> Unit) {
    val enabled = if (LocalInspectionMode.current) false else {
        val value by automationControls().access().enabled.collectAsStateWithLifecycle()
        value
    }
    val status = stringResource(if (enabled) R.string.gt_automation_on else R.string.gt_automation_off)
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = status },
        contentPadding = PaddingValues(horizontal = 8.dp)
    ) {
        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.gt_automation), style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * The automation setup surface, in three levels.
 *
 * Level 1 is everything a routine request needs: which game this applies to, the on/off switch and
 * what the last request did. Level 2 is the advance configuration — key, battery exemption and the
 * raw execution payload — closed by default, because it is set once and only reopened when a
 * request fails. Level 3 is explanation: the dialog's own info control answers "what is this" and
 * "what are the limits", and the connect section's control answers "how do I wire up this app",
 * including the exact fields to send.
 *
 * The three paragraphs that used to sit between the switch and the result (key safety, background
 * starts, the integration instructions) and the inline template are what made this dialog scroll on
 * a phone. None of them were controls, so none of them are in the layout any more. The switches,
 * buttons, confirmation dialogs, clipboard writes and shortcut pinning behaviour are unchanged.
 */
@Composable
fun AutomationDialog(
    selectedGame: GameInfo?,
    canApply: Boolean,
    backendLabel: String,
    batteryExempt: Boolean,
    onApply: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val controls = automationControls()
    val access = controls.access()
    val enabled by access.enabled.collectAsStateWithLifecycle()
    val automation = controls.automation()
    val status by automation.status.collectAsStateWithLifecycle()
    val delivery by automation.delivery.collectAsStateWithLifecycle()
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var integration by rememberSaveable { mutableIntStateOf(0) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var payloadOpen by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Transient outcomes used to print a line inside the dialog, which pushed the controls down for
    // a message that disappears by itself. A toast says the same thing and costs no layout.
    val note: (Int) -> Unit = { message ->
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val packageName = selectedGame?.packageName
    val result = remember(status) { JSONObject(status) }
    val receipt = remember(delivery) { JSONObject(delivery) }
    val error = result.optString("error").takeIf { it.isNotBlank() && it != "null" }

    BlurredDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // ---------------------------------------------------------------- level 1: header
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.gt_automation),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge
                    )
                    InfoButton(InfoTopics.automation, compact = true)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.gt_automation_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                // Stays at the top of the dialog, above the switch, because the two things people
                // get wrong about this panel are that it talks to a server and that it outranks the
                // game's own rules. Neither is true.
                FeaturePurposeNotice(R.string.notice_automation, NoticeTone.Limitation)

                // ------------------------------------------------------- level 1: target and switch
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            selectedGame?.appName ?: stringResource(R.string.gt_context_select_game),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Package and backend on one line: two separate small lines said the same
                        // thing about the same row and cost a full line each.
                        Text(
                            listOfNotNull(packageName, backendLabel.takeIf { it.isNotBlank() })
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        enabled = canApply && selectedGame != null,
                        onClick = onApply
                    ) { Text(stringResource(R.string.gt_workspace_apply)) }
                }

                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = enabled,
                        role = Role.Switch,
                        onValueChange = { if (it) access.enable() else confirm = "revoke" }
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(if (enabled) R.string.gt_automation_on else R.string.gt_automation_off),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            stringResource(R.string.gt_automation_activation_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = enabled, onCheckedChange = null)
                }

                // ------------------------------------------------------------- level 1: last result
                // Two weighted halves rather than "label takes the rest": a long outcome such as
                // "No recent operation for this context" used to run flush to the dialog edge and
                // squeeze its own label to nothing. Now both get room and the value wraps.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.gt_automation_last_result),
                        Modifier.weight(0.42f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(gamingOperationLabel(result.optString("result"))),
                        Modifier.weight(0.58f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.End
                    )
                }
                if (receipt.optString("result") != "idle") {
                    Text(
                        stringResource(
                            R.string.gt_automation_last_delivery,
                            stringResource(gamingOperationLabel(receipt.optString("result")))
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // A refusal is the one thing that must never be collapsed away.
                error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // ---------------------------------------------- level 2: advanced, closed by default
                AutomationAdvancedHeader(
                    expanded = advancedOpen,
                    onToggle = { advancedOpen = !advancedOpen }
                )
                AnimatedVisibility(
                    visible = advancedOpen,
                    enter = expandVertically(tween(AdvancedFold.DURATION_MS)) +
                        fadeIn(tween(AdvancedFold.DURATION_MS)),
                    exit = shrinkVertically(tween(AdvancedFold.DURATION_MS)) +
                        fadeOut(tween(AdvancedFold.DURATION_MS))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (enabled) {
                            Text(
                                stringResource(R.string.gt_automation_key),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = {
                                    val clip = ClipData.newPlainText(
                                        "CatSmoker automation",
                                        access.token().orEmpty()
                                    )
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        clip.description.extras = PersistableBundle().apply {
                                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                        }
                                    }
                                    context.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(clip)
                                    note(R.string.gt_automation_copied)
                                }) { Text(stringResource(R.string.gt_automation_copy)) }
                                TextButton(onClick = { confirm = "regenerate" }) {
                                    Text(stringResource(R.string.gt_automation_regenerate))
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(
                                        if (batteryExempt) R.string.gt_automation_unattended_ready
                                        else R.string.gt_automation_unattended_restricted
                                    ),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        )
                                    }.onFailure { note(R.string.gt_automation_settings_unavailable) }
                                }) { Text(stringResource(R.string.gt_automation_battery_settings)) }
                            }
                        }
                        TextButton(onClick = { payloadOpen = !payloadOpen }) {
                            Text(
                                stringResource(
                                    if (payloadOpen) R.string.gt_advanced_hide
                                    else R.string.gt_automation_details
                                )
                            )
                        }
                        if (payloadOpen) {
                            SelectionContainer {
                                Text(
                                    JSONObject().put("last", result).put("lastDelivery", receipt)
                                        .toString(2),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }

                // --------------------------------------------- level 1 action / level 3 explanation
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.gt_automation_integrations),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (enabled) {
                        InfoButton(
                            InfoTopics.automationConnect(
                                integration,
                                packageName?.takeIf { GameSettings.validPackage(it) }
                            ),
                            compact = true
                        )
                    }
                }
                if (!enabled) {
                    // Nothing to connect while requests would be refused; one line says why.
                    Text(
                        stringResource(R.string.gt_automation_connect_off),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    IntegrationPicker(selected = integration, onSelect = { integration = it })
                    when {
                        integration == 3 -> FilledTonalButton(
                            enabled = selectedGame != null,
                            onClick = {
                                val game = selectedGame ?: return@FilledTonalButton
                                val token = access.token() ?: return@FilledTonalButton
                                scope.launch {
                                    val requested = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val manager = context.getSystemService(ShortcutManager::class.java)
                                            if (!manager.isRequestPinShortcutSupported) return@runCatching false
                                            val intent = Intent(context, GameAutomationActivity::class.java).apply {
                                                action = AutomationProtocol.ACTION
                                                putExtra("operation", "APPLY_AND_LAUNCH")
                                                putExtra("game", game.packageName)
                                                putExtra("token", token)
                                            }
                                            val id = "gaming:${game.packageName}"
                                            manager.enableShortcuts(listOf(id))
                                            manager.requestPinShortcut(
                                                ShortcutInfo.Builder(context, id)
                                                    .setShortLabel(game.appName.take(40))
                                                    .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                                                    .setIntent(intent).build(),
                                                null
                                            )
                                        }.getOrDefault(false)
                                    }
                                    note(
                                        if (requested) R.string.gt_automation_shortcut_requested
                                        else R.string.gt_automation_shortcut_unavailable
                                    )
                                }
                            }
                        ) { Text(stringResource(R.string.gt_automation_shortcut)) }

                        selectedGame != null -> FilledTonalButton(onClick = {
                            val example = automationExample(integration, selectedGame.packageName)
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(
                                    ClipData.newPlainText(
                                        "CatSmoker automation template",
                                        if (integration == 2) example.substringBefore('\n') else example
                                    )
                                )
                            note(R.string.gt_automation_copied_template)
                        }) {
                            Text(
                                stringResource(
                                    if (integration == 2) R.string.gt_automation_copy_adb
                                    else R.string.gt_automation_copy_intent
                                )
                            )
                        }

                        else -> Text(
                            stringResource(R.string.gt_context_select_game),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    confirm?.let { action ->
        BlurredAlertDialog(
            onDismissRequest = { confirm = null },
            title = {
                Text(
                    stringResource(
                        if (action == "regenerate") R.string.gt_automation_regenerate
                        else R.string.gt_automation_revoke
                    )
                )
            },
            text = { Text(stringResource(R.string.gt_automation_invalidate_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    val regenerate = action == "regenerate"
                    access.revoke()
                    if (regenerate) access.enable()
                    confirm = null
                }) { Text(stringResource(R.string.gt_automation_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) {
                    Text(stringResource(R.string.gt_keep_access))
                }
            }
        )
    }
}

/** Fold timing and chevron geometry for the advanced group, kept pure so it is testable. */
internal object AdvancedFold {
    const val DURATION_MS = 200
    fun chevronDegrees(expanded: Boolean): Float = if (expanded) 180f else 0f
    fun toggle(expanded: Boolean): Boolean = !expanded
}

/**
 * The collapsed "Advanced" header.
 *
 * Same language as the Gaming Mode card's advanced group — tinted bar, chevron, the whole row as the
 * tap target — so the app has one way of saying "more settings live here". The label names the
 * action, so TalkBack announces "Expand advanced settings" while closed.
 */
@Composable
private fun AutomationAdvancedHeader(expanded: Boolean, onToggle: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val actionLabel = stringResource(
        if (expanded) R.string.gt_advanced_collapse else R.string.gt_advanced_expand
    )
    val rotation by animateFloatAsState(
        targetValue = AdvancedFold.chevronDegrees(expanded),
        animationSpec = tween(AdvancedFold.DURATION_MS),
        label = "automationAdvancedChevron"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(accent.copy(alpha = 0.08f))
            .clickable(onClickLabel = actionLabel, role = Role.Button, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.gt_advanced_title),
                fontSize = 12.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = accent
            )
            Text(
                stringResource(R.string.gt_automation_advanced_sub),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            Icons.Default.ExpandMore,
            contentDescription = actionLabel,
            tint = accent,
            modifier = Modifier.size(18.dp).rotate(rotation)
        )
    }
}

/**
 * The four integration targets as one mutually exclusive row.
 *
 * Chips rather than a dropdown: the choice decides which single action button appears below it, and
 * a dropdown would add a tap to a two-tap section for four short, equally likely options. Equal
 * weights keep them on one line instead of wrapping the last one onto a second row, and each label
 * truncates rather than reflowing at a large font scale.
 */
@Composable
private fun IntegrationPicker(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf(
        "Tasker" to 0,
        "MacroDroid" to 1,
        "ADB" to 2,
        stringResource(R.string.gt_automation_shortcuts) to 3
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        labels.forEach { (label, index) ->
            FilterChip(
                selected = selected == index,
                onClick = { onSelect(index) },
                label = {
                    Text(
                        label,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Examples never interpolate the secret; copying a key is a separate, explicit sensitive action.
 *
 * [pkg] is nullable because the dialog and its info sheet can be reached with no game profile
 * selected. The placeholder stands in for the package then, so the example still shows the shape of
 * a request instead of refusing to render.
 */
internal fun automationExample(integration: Int, pkg: String?): String {
    val game = pkg?.takeIf { GameSettings.validPackage(it) } ?: EXAMPLE_PACKAGE
    val receiver = AutomationProtocol.RECEIVER
    val target = AutomationProtocol.APP_PACKAGE
    return if (integration == 2) {
        val prefix = "adb shell am broadcast --user current -n $target/$receiver -a ${AutomationProtocol.ACTION} --es token TOKEN"
        "$prefix --es operation APPLY_SAVED --es game $game\n\n" +
            "$prefix --es operation QUERY_STATUS\n\n" +
            "$prefix --es operation RESTORE"
    } else {
        "Action: ${AutomationProtocol.ACTION}\nPackage: $target\nClass: $receiver\nTarget: Broadcast Receiver\n" +
            "\nString extras:\ntoken: TOKEN\noperation: APPLY_SAVED\ngame: $game"
    }
}

/**
 * Stands in for the package when no game profile is selected.
 *
 * A reserved documentation address, deliberately not a real package: an example that named a real
 * game would read as a claim that the request was meant for it.
 */
private const val EXAMPLE_PACKAGE = "com.example.game"
