package com.catsmoker.app.screens.gaming.graphics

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.components.CommandInspector
import com.catsmoker.app.platform.display.DisplayMetricsProvider
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.screens.gaming.components.RequirementNotice
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import com.catsmoker.app.screens.gaming.graphics.ResolutionMode
import com.catsmoker.app.screens.gaming.mode.DownscaleRow
import com.catsmoker.app.screens.gaming.mode.PointerSpeedRow
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.CatsmokerSlider
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.theme.LogTerminalBackground
import com.catsmoker.app.ui.theme.logLineColor
import java.io.File
import kotlin.math.roundToInt

/**
 * Resolution picker, plus the two next-activation tuning rows that belong with it.
 *
 * Every fixed entry is a scaling of the panel's real resolution, computed by
 * `DisplayMetricsProvider` — the same reader spoof profiles use — so nothing here is a hardcoded
 * size that the display may not support. When the panel could not be read the picker says so
 * instead of offering entries derived from a guess.
 *
 * Render scale lowers the game's *internal* render resolution (`game_overlay`
 * downscaleFactor, per game, at the next Gaming Mode activation) while the override
 * above changes the device display itself — related in purpose, separate channels,
 * so they share this card as clearly labeled subsections rather than one control.
 * Touch speed only changes the pointer speed (`Settings.System.pointer_speed`,
 * same next-activation timing) and is labeled as such; it never touches resolution.
 */
@Composable
fun ResolutionChangerContent(
    native: DisplayMetricsProvider.Snapshot?,
    activeOverride: DisplayMetricsProvider.Snapshot?,
    resolutionStateVerified: Boolean,
    /** Native or Custom: the only two size modes the card offers. */
    mode: ResolutionMode,
    /** Current scale on the slider, in whole percent. */
    percent: Int,
    /** Lowest percentage this panel accepts; derived from `scaledBy`'s own limits. */
    minPercent: Int,
    width: String, height: String, dpi: String,
    validationError: String?,
    isApplying: Boolean,
    isRoot: Boolean,
    isShizuku: Boolean,
    /**
     * Whether the exact width/height/DPI fields accept typing.
     *
     * False in Native: the fields then show the panel's own numbers and cannot be edited into
     * something the mode no longer describes. Only Custom unlocks them.
     */
    editable: Boolean,
    log: List<String>,
    onModeSelected: (ResolutionMode) -> Unit,
    onPercentChange: (Int) -> Unit,
    /** Called once when the slider gesture ends, so the profile is written once per drag. */
    onPercentCommitted: () -> Unit,
    onWidthChange: (String) -> Unit, onHeightChange: (String) -> Unit, onDpiChange: (String) -> Unit,
    onApply: () -> Unit, onReset: () -> Unit,
    /** Render scale for the next Gaming Mode activation, or null for full resolution. */
    downscale: Float?,
    /** Chooses the render scale; takes effect on the next activation, never mid-session. */
    onDownscaleChange: (Float?) -> Unit,
    /** Touch speed for the next activation, or null for stock (untouched). */
    pointerSpeed: Int?,
    /** Chooses the touch speed; takes effect on the next activation, never mid-session. */
    onPointerSpeedChange: (Int?) -> Unit,
    /**
     * Whether the two tuning rows accept input. Locked while Gaming Mode is active or
     * busy, or without root/Shizuku — the same rule they always had.
     */
    tuningEnabled: Boolean,
    showGameTuning: Boolean = true,
) {
    val toolTitle = stringResource(R.string.gt_tool_screen_title)
    // The locked notice offers the grant instead of only naming it: `wm` needs one of the two
    // privileged channels, and the gate asks for exactly that.
    val requester = rememberRequirementRequester()
    // execResult prefers root and only falls back to Shizuku, so this names the channel that will
    // actually run `wm` rather than offering a choice the app does not honour.
    val channel = when {
        isRoot -> "Root"
        isShizuku -> "Shizuku"
        else -> null
    }
    // One reading of the fields feeds both the calculated-size line and the command preview, so the
    // number on screen is the number the inspector would run.
    val previewTarget = if (validationError == null) {
        val w = width.trim().toIntOrNull()
        val h = height.trim().toIntOrNull()
        val density = dpi.trim().toIntOrNull()
        if (w != null && h != null && density != null) {
            DisplayMetricsProvider.Snapshot(w, h, density, DisplayMetricsProvider.Source.SHELL_WM)
                .takeIf { it.isValid }
        } else null
    } else null
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = when {
                native == null || !native.isValid -> stringResource(R.string.gt_res_unknown_screen)
                activeOverride != null -> stringResource(R.string.gt_res_changed_to, activeOverride.label)
                resolutionStateVerified -> stringResource(R.string.gt_res_your_screen, native.label)
                else -> stringResource(R.string.gt_res_state_unverified)
            },
            fontSize = 12.sp,
            color = when {
                native == null || !native.isValid -> MaterialTheme.colorScheme.error
                activeOverride != null -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )

        Spacer(modifier = Modifier.height(12.dp))
        // Two modes, not six preset buttons. Native restores; Custom scales. Both are one tap, and
        // neither writes anything until Apply.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = mode == ResolutionMode.Native,
                onClick = { onModeSelected(ResolutionMode.Native) },
                enabled = native != null && native.isValid,
                label = { Text(stringResource(R.string.gt_res_mode_native), fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = mode == ResolutionMode.Custom,
                onClick = { onModeSelected(ResolutionMode.Custom) },
                enabled = native != null && native.isValid,
                label = { Text(stringResource(R.string.gt_res_mode_custom), fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
        }

        if (mode == ResolutionMode.Custom) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.gt_res_scale_label),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "$percent%",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            CatsmokerSlider(
                value = percent.toFloat(),
                // Every move updates the preview (the percentage and the calculated size); only
                // the end of the gesture writes the choice to the profile.
                onValueChange = { onPercentChange(it.roundToInt()) },
                onValueChangeFinished = onPercentCommitted,
                valueRange = minPercent.coerceAtMost(100).toFloat()..100f,
                modifier = Modifier.fillMaxWidth()
            )
            // The pixels behind the percentage, so nothing is applied unseen: the same numbers the
            // confirm dialog and the command preview use.
            Text(
                stringResource(R.string.gt_res_calculated, previewTarget?.label ?: "—"),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        // Exact numbers stay available but folded: the slider covers the common case, and these
        // fields are the way to land on a size the scale steps over.
        if (mode == ResolutionMode.Custom) {
            var exact by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { exact = !exact }, contentPadding = PaddingValues(0.dp)) {
                Text(
                    stringResource(
                        if (exact) R.string.gt_res_exact_hide else R.string.gt_res_exact
                    ),
                    fontSize = 12.sp
                )
            }
            if (exact) {
                // readOnly rather than enabled = false: the numbers stay legible so a value can be
                // inspected, but the keyboard never opens where the mode does not allow editing.
                // Numeric fields are capped: at desktop width an uncapped row turned a four-digit
                // number into a 1,100dp empty box.
                Row(modifier = Modifier.widthIn(max = 520.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = width, onValueChange = onWidthChange, label = { Text(stringResource(R.string.gt_res_width)) },
                        singleLine = true,
                        readOnly = !editable,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = validationError != null,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = height, onValueChange = onHeightChange, label = { Text(stringResource(R.string.gt_res_height)) },
                        singleLine = true,
                        readOnly = !editable,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = validationError != null,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = dpi, onValueChange = onDpiChange, label = { Text(stringResource(R.string.gt_res_dpi)) },
                    singleLine = true,
                    readOnly = !editable,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = validationError != null,
                    supportingText = validationError?.let { { Text(it, fontSize = 11.sp) } },
                    modifier = Modifier.widthIn(max = 260.dp).fillMaxWidth()
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        if (channel == null) {
            RequirementNoticeAction(
                text = stringResource(R.string.gt_res_need),
                actionLabel = stringResource(R.string.core_grant)
            ) {
                requester.request(
                    listOf(FeatureRequirement.RootOrShizuku),
                    toolTitle
                ) {}
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        // Tighter than the field row: an apply/reset pair reads as a cluster, not as one
        // banner with a link stranded at the far edge.
        Row(modifier = Modifier.widthIn(max = 360.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatsmokerButton(
                onClick = onApply,
                enabled = channel != null && validationError == null && !isApplying,
                modifier = Modifier.weight(1f)
            ) {
                if (isApplying) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.gt_res_apply))
                }
            }
            CatsmokerOutlinedButton(
                // Reset is the guaranteed way back to the panel's own size, whatever the mode
                // above says: it is the one action a user reaching for help presses.
                onClick = onReset,
                enabled = channel != null && !isApplying,
                modifier = Modifier.weight(0.6f)
            ) { Text(stringResource(R.string.gt_res_reset)) }
        }
        CommandInspector(
            detail = stringResource(R.string.gt_resolution_command_detail, channel ?: stringResource(R.string.gt_command_backend_unavailable)),
            groups = buildList {
                previewTarget?.let {
                    add(stringResource(R.string.gt_res_apply) to DisplayOverrideCommands.render(
                        DisplayOverrideCommands.apply(it), stopOnFailure = true))
                }
                add(stringResource(R.string.gt_res_reset) to DisplayOverrideCommands.render(
                    DisplayOverrideCommands.reset, stopOnFailure = false))
                add(stringResource(R.string.gt_command_readback) to DisplayOverrideCommands.render(
                    DisplayOverrideCommands.readback, stopOnFailure = false))
            }
        )
        // Next-activation tuning, kept with the resolution controls it relates to.
        // Render scale lowers the game's internal render resolution (the display
        // override above is untouched); touch speed only changes the pointer speed.
        // Both wait for the next Gaming Mode run and restore afterwards, so the rows
        // lock under the same rule Gaming Mode itself uses.
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(16.dp))
        if (showGameTuning) {
            DownscaleRow(
                current = downscale,
                enabled = tuningEnabled,
                onSelect = onDownscaleChange
            )
            Spacer(modifier = Modifier.height(6.dp))
            // Each tuning row states its own scope. They are staged for the next activation rather
            // than applied live, which is the fact the two rows are most often read wrongly about,
            // and it is why the notice sits with the row instead of the card header.
            FeaturePurposeNotice(R.string.notice_render_scale)
            Spacer(modifier = Modifier.height(16.dp))
            PointerSpeedRow(
                current = pointerSpeed,
                enabled = tuningEnabled,
                onSelect = onPointerSpeedChange
            )
            Spacer(modifier = Modifier.height(6.dp))
            FeaturePurposeNotice(R.string.notice_touch_speed)
        } else {
            Text(stringResource(R.string.gt_context_select_tuning), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (log.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            Box(modifier = Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(8.dp)).background(LogTerminalBackground).padding(8.dp)) {
                val scroll = rememberScrollState()
                LaunchedEffect(log.size) { scroll.scrollTo(scroll.maxValue) }
                Column(modifier = Modifier.verticalScroll(scroll)) {
                    log.forEach { line ->
                        Text(
                            text = line,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = logLineColor(line)
                        )
                    }
                }
            }
        }
    }
    RequirementDialog(requester = requester)
}
