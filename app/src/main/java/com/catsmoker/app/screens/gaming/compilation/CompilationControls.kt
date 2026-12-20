package com.catsmoker.app.screens.gaming.compilation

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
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
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.compilation.BoosterOutcome
import com.catsmoker.app.screens.gaming.compilation.BoosterRun
import com.catsmoker.app.screens.gaming.compilation.BoosterState
import com.catsmoker.app.screens.gaming.compilation.DexoptScheduleStore
import com.catsmoker.app.screens.gaming.components.CollapsibleExplainer
import com.catsmoker.app.screens.gaming.components.RequirementNotice
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.formatScheduleTime
import com.catsmoker.app.screens.gaming.components.intervalLabel
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.SquigglyProgressBar
import com.catsmoker.app.ui.components.buttonColors
import com.catsmoker.app.ui.theme.LogTerminalBackground
import com.catsmoker.app.ui.theme.logLineColor
import java.io.File

/**
 * The ART compilation card.
 *
 * ## Why there is only one profile now
 *
 * This card used to offer `speed-profile`, `speed` and `everything` as three buttons with no
 * explanation of any of them. Only one has a defensible reason to exist here:
 *
 * - `speed-profile` compiles just the methods ART has already recorded as hot in that app's local
 *   profile. It is what the platform runs by itself, on idle, every night. Choosing it manually
 *   mostly re-does work already done, and on an app you have never opened there is no profile to
 *   compile from, so it does almost nothing.
 * - `speed` compiles every method ahead of time, so nothing has to be JIT-compiled while the app is
 *   running. That removes the compile pauses that show up as stutter in the first minutes of play and
 *   after loading screens. It is the one mode with a real gaming rationale, and it is also the mode
 *   the reference project uses — `cmd package compile -m speed -f <pkg>` — as its only mode.
 * - `everything` compiles every method *including* ones ART deliberately excludes as never-executed
 *   debug and error paths. It takes substantially longer and produces a much larger odex for no
 *   in-game benefit, because those methods do not run.
 *
 * So the picker is gone and the sweep is fixed at `speed`. The force checkbox stays: without `-f` the
 * platform skips any app already in the requested filter, so a second run would report success and
 * compile nothing.
 *
 * Everything shown here comes from [BoosterState], which the engine only advances when a command
 * actually ran and answered: the status line, the counts and the bar all describe the real sweep,
 * and a run that could not start says why instead of showing an empty progress bar.
 */
@Composable
fun AppBoosterContent(
    state: BoosterState,
    log: List<String>,
    history: List<BoosterRun>,
    /** The three scopes resolved against the current workspace, keyed by scope. */
    targets: Map<CompileScope, CompileTarget>,
    /** The scope the card currently has selected. */
    scope: CompileScope,
    /** The profile's own game name, for the This Game label; null under Global. */
    selectedGameName: String?,
    onScopeChange: (CompileScope) -> Unit,
    scheduleEnabled: Boolean,
    scheduleIntervalHours: Int,
    scheduleNextRunAt: Long?,
    onScheduleEnabledChange: (Boolean) -> Unit,
    onScheduleIntervalChange: (Int) -> Unit,
    onRun: (Boolean) -> Unit,
    onStop: () -> Unit,
    /** True when the enrolled schedule can no longer run (privilege or consent revoked). */
    scheduleNeedsPermission: Boolean = false
) {
    var force by remember { mutableStateOf(false) }
    Column {
        // Three scopes over one backend. The card used to offer a two-chip selector plus a second
        // list of every game, so choosing a game here meant choosing it twice; the single-game
        // scope now reads the profile the workspace already has selected.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.gt_booster_scope_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            InfoButton(InfoTopics.appBooster)
        }
        Spacer(modifier = Modifier.height(6.dp))
        SegmentedScopeSelector(
            scope = scope,
            targets = targets,
            onScopeChange = onScopeChange
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = scopeHint(scope, targets, selectedGameName),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))
        // Without -f the platform skips any app already in the requested filter, so a re-run would
        // report success having compiled nothing. Kept as the reference project's "force optimize".
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = force, onCheckedChange = { force = it }, enabled = !state.isRunning)
            Text(stringResource(R.string.booster_force_label), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (state.isRunning) {
            CatsmokerButton(
                onClick = onStop,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) { Text(stringResource(R.string.booster_stop)) }
        } else {
            // The only path from this card into compilation. Selecting a scope above cannot reach
            // here, and neither can a schedule: both are configuration, not execution.
            CatsmokerButton(
                onClick = { onRun(force) },
                modifier = Modifier.fillMaxWidth(),
                enabled = targets[scope]?.selectable == true
            ) {
                Text(stringResource(R.string.booster_start))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = boosterStatusText(state),
                fontSize = 12.sp,
                color = if (state.outcome is BoosterOutcome.Unavailable || state.outcome is BoosterOutcome.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        if (state.isRunning) {
            Spacer(modifier = Modifier.height(8.dp))
            val progress = state.progress
            if (progress == null) {
                // Still querying the app list: there is no percentage yet, so a
                // travelling wave shows work without pretending a percentage.
                SquigglyProgressBar(progress = null, animate = true)
            } else {
                SquigglyProgressBar(progress = progress, animate = true)
            }
        }
        if (log.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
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
        // The log above dies with the app; this is every finished sweep the device actually
        // reported, newest first, so "what did the last boost do" has an answer tomorrow too.
        if (history.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            CollapsibleExplainer(
                title = stringResource(R.string.gt_booster_history),
                lines = history.asReversed().take(10).map { run -> boosterHistoryLine(run) }
            )
        }
        // The recurring version of the same sweep, driven by WorkManager while the app is closed.
        // Its stated limits are in the section's info sheet — rough intervals, skipped (not
        // failed) runs without privilege, and WorkManager's estimate rather than a promised time.
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(12.dp))
        DexoptScheduleSection(
            enabled = scheduleEnabled,
            intervalHours = scheduleIntervalHours,
            nextRunAt = scheduleNextRunAt,
            onEnabledChange = onScheduleEnabledChange,
            onIntervalChange = onScheduleIntervalChange,
            needsPermission = scheduleNeedsPermission
        )
    }
}
/**
 * The recurring dexopt sweep's controls. Every claim on the row is something the device or
 * WorkManager reported: the switch state is the persisted setting *and* the enrollment, and the
 * next-run line is WorkManager's own current estimate — "unknown" when it will not say, never a
 * time nobody promised.
 */
@Composable
internal fun DexoptScheduleSection(
    enabled: Boolean,
    intervalHours: Int,
    nextRunAt: Long?,
    onEnabledChange: (Boolean) -> Unit,
    onIntervalChange: (Int) -> Unit,
    needsPermission: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (needsPermission) {
            // The schedule is still enrolled, but the worker will skip every run until the
            // missing privilege comes back — say so here rather than letting the switch imply
            // that sweeps are happening.
            RequirementNotice(stringResource(R.string.gt_sched_needs_permission))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.gt_booster_schedule),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    when {
                        enabled && nextRunAt != null -> stringResource(R.string.gt_booster_next, formatScheduleTime(nextRunAt))
                        enabled -> stringResource(R.string.gt_booster_next_unknown)
                        else -> stringResource(R.string.gt_booster_sched_off)
                    },
                    fontSize = 11.sp,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            InfoButton(InfoTopics.dexoptSchedule)
            LabelledSwitch(label = stringResource(R.string.gt_booster_schedule), checked = enabled, onCheckedChange = onEnabledChange)
        }
        if (enabled) {
            // Changing the interval retunes the schedule in place (UPDATE, not REPLACE), so the
            // countdown is not restarted from zero on every tap.
            // Four chips wrap instead of scrolling: always fully visible.
            ChipFlowRow {
                DexoptScheduleStore.INTERVAL_CHOICES.forEach { hours ->
                    FilterChip(
                        selected = intervalHours == hours,
                        onClick = { onIntervalChange(hours) },
                        label = { Text(intervalLabel(hours)) }
                    )
                }
            }
        }
    }
}
/**
 * The three scopes as one mutually-exclusive segmented row.
 *
 * Every scope stays visible. A scope the workspace cannot support is disabled with its reason on
 * the hint line below rather than removed, so the card does not change shape when a profile is
 * switched and the user can see that the option exists and why it is unavailable.
 */
@Composable
internal fun SegmentedScopeSelector(
    scope: CompileScope,
    targets: Map<CompileScope, CompileTarget>,
    onScopeChange: (CompileScope) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CompileScope.entries.forEach { entry ->
            val selectable = targets[entry]?.selectable == true
            FilterChip(
                selected = scope == entry,
                onClick = { onScopeChange(entry) },
                enabled = selectable,
                label = {
                    Text(
                        stringResource(scopeLabel(entry)),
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

@StringRes
private fun scopeLabel(scope: CompileScope): Int = when (scope) {
    CompileScope.ThisGame -> R.string.gt_booster_scope_this_game
    CompileScope.AllGames -> R.string.gt_booster_scope_all_games
    CompileScope.AllApps -> R.string.gt_booster_scope_all_apps
}

/**
 * One line saying what the selected scope will actually compile.
 *
 * Names the resolved target instead of restating the scope: "Overwatch 2 only" and "3 games" are
 * answers to the question the user is asking, and "This Game" alone is not.
 */
@Composable
internal fun scopeHint(
    scope: CompileScope,
    targets: Map<CompileScope, CompileTarget>,
    selectedGameName: String?
): String {
    val target = targets[scope]
    return when (target?.block) {
        CompileScopeBlock.NoGameProfile -> stringResource(R.string.gt_booster_scope_no_game)
        CompileScopeBlock.NoGames -> stringResource(R.string.gt_booster_no_games_scope)
        null -> when (scope) {
            CompileScope.ThisGame -> stringResource(
                R.string.gt_booster_scope_hint_this,
                selectedGameName ?: target?.packages?.firstOrNull().orEmpty()
            )
            CompileScope.AllGames -> stringResource(
                R.string.gt_booster_scope_hint_games,
                target?.packages?.size ?: 0
            )
            CompileScope.AllApps -> stringResource(R.string.gt_booster_scope_hint_apps)
        }
    }
}

@Composable
internal fun boosterHistoryLine(run: BoosterRun): String {
    val locale = LocalConfiguration.current.locales[0]
    val when_ = java.text.SimpleDateFormat("d MMM, HH:mm", locale)
        .format(java.util.Date(run.startedAt))
    val minutes = run.durationMs / 60000
    val seconds = (run.durationMs % 60000) / 1000
    val duration = stringResource(R.string.gt_booster_hist_dur, minutes, seconds)
    val tail = when (run.outcome) {
        "cancelled" -> stringResource(R.string.gt_booster_hist_cancelled)
        "failed" -> stringResource(R.string.gt_booster_hist_failed)
        else -> ""
    }
    return pluralStringResource(
        R.plurals.gt_booster_hist,
        run.optimized,
        when_,
        run.optimized,
        run.skipped,
        run.failed,
        duration,
        tail
    )
}
/** One line saying what the sweep is doing, in counts the engine measured. */
@Composable
internal fun boosterStatusText(state: BoosterState): String = when (val outcome = state.outcome) {
    BoosterOutcome.Idle -> stringResource(R.string.booster_status_idle)
    BoosterOutcome.Running -> state.currentPackage?.let { pkg ->
        stringResource(R.string.booster_status_compiling, state.processedCount + 1, state.totalCount, pkg)
    } ?: stringResource(R.string.booster_status_preparing)
    BoosterOutcome.Completed -> pluralStringResource(
        R.plurals.booster_status_done,
        state.optimizedCount,
        state.optimizedCount,
        state.skippedCount,
        state.failedCount
    )
    BoosterOutcome.Cancelled -> {
        val processed = state.processedCount
        pluralStringResource(R.plurals.booster_status_cancelled, processed, processed)
    }
    // The engine's own words for what the device refused — not a generic failure message.
    is BoosterOutcome.Unavailable -> outcome.reason
    is BoosterOutcome.Failed -> stringResource(R.string.booster_status_failed, outcome.reason)
}
