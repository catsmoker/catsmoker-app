package com.catsmoker.app.screens.gaming.cleaning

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
import android.os.StatFs
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.catsmoker.app.screens.gaming.components.RequirementNotice
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.R
import com.catsmoker.app.application.distribution.VariantCapabilities
import com.catsmoker.app.format.formatBytes
import com.catsmoker.app.screens.gaming.cleaning.CleanerScheduleStore
import com.catsmoker.app.screens.gaming.cleaning.CleaningFeature
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.formatScheduleTime
import com.catsmoker.app.screens.gaming.components.intervalLabel
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import com.catsmoker.app.ui.components.ChipFlowRow
import com.catsmoker.app.ui.components.InfoButton
import java.io.File

@Composable
fun CleaningContent(
    isRooted: Boolean,
    isShizukuActive: Boolean,
    cleanResult: CleaningFeature.CleanResult?,
    report: CleaningFeature.ScanReport?,
    isScanning: Boolean,
    isCleaning: Boolean,
    keepEntries: Set<String>,
    cleanPatterns: Set<String>,
    onAddKeepEntry: (String) -> Unit,
    onRemoveKeepEntry: (String) -> Unit,
    onAddCleanPattern: (String) -> Unit,
    onRemoveCleanPattern: (String) -> Unit,
    onScan: () -> Unit,
    onPerform: (List<CleaningFeature.Category>) -> Unit,
    onGrantStorageAccess: () -> Unit,
    /** Live storage capability (all-files on Android 11+, legacy runtime grant below). */
    storageGranted: Boolean,
    /**
     * Whether this device/flavor has any storage grant to offer at all. False on Android 11+ Play
     * builds, which declare no all-files access: offering a "let this app see all files" button
     * there would only open a dialog whose requirement can never be satisfied.
     */
    storageGrantAvailable: Boolean,
    /** Opens the Root/Shizuku request for `Android/data`, which no storage grant can reach. */
    onRequestPrivilege: () -> Unit,
    scheduleEnabled: Boolean,
    scheduleIntervalHours: Int,
    scheduleNextRunAt: Long?,
    onScheduleEnabledChange: (Boolean) -> Unit,
    onScheduleIntervalChange: (Int) -> Unit,
    /** True when the enrolled sweep has no working channel left and will skip its runs. */
    scheduleNeedsPermission: Boolean = false,
    // The memory half. RAM reclaim and filesystem trim live in this same card because they are
    // the same job — make room now — and three stacked cards made the memory section one and a
    // half screens tall before a single button was pressed.
    isBoostingRam: Boolean,
    ramResult: String?,
    onBoostRam: () -> Unit,
    isTrimmingStorage: Boolean,
    trimResult: String?,
    canTrim: Boolean,
    onTrimStorage: () -> Unit
) {
    var selectedCategories by remember { mutableStateOf(CleaningFeature.Category.entries.filter { !it.isAggressive }.toSet()) }
    var reviewExpanded by rememberSaveable { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val resultsByCategory = remember(report) { report?.results?.associateBy { it.category }.orEmpty() }
    val motionMs = rememberMotionDurationMs()
    // A finished scan opens the review once: the user asked to look, and the categories are the
    // result. Collapsing it again stays collapsed — the effect only fires when the report changes.
    LaunchedEffect(report) {
        if (report != null && report.results.isNotEmpty()) reviewExpanded = true
    }
    // One line that answers "what is there?". The channel note replaces it before the first
    // scan, because then the useful fact is how much of the device can be reached at all.
    val statusText = when {
        isCleaning -> stringResource(R.string.gt_cleaner_busy_cleaning)
        isScanning -> stringResource(R.string.gt_cleaner_busy_scanning)
        report == null -> stringResource(
            R.string.gt_cleaner_reach,
            when {
                isRooted -> stringResource(R.string.gt_cleaner_reach_root)
                isShizukuActive -> stringResource(R.string.gt_cleaner_reach_shizuku)
                else -> stringResource(R.string.gt_cleaner_reach_plain)
            }
        )
        !report.scannedAnything -> stringResource(R.string.gt_cleaner_unreadable)
        // A scan that could not walk shared storage has not "looked everywhere": say what
        // it did check instead of reporting the skipped area as empty (see limitations).
        report.results.isEmpty() && !report.scannedSharedStorage ->
            stringResource(R.string.gt_cleaner_looked_partial)
        report.results.isEmpty() -> stringResource(R.string.gt_cleaner_looked_empty)
        else -> {
            val count = report.totalItems
            if (report.totalBytes == 0L) {
                pluralStringResource(R.plurals.gt_cleaner_empty_only, count, count)
            } else {
                pluralStringResource(R.plurals.gt_cleaner_can_free, count, formatBytes(report.totalBytes), count)
            }
        }
    }
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    // One statvfs call, re-read when a scan or clean finishes, so the gauge's "free space" is a
    // measurement taken now rather than a number remembered from when the card first composed.
    val storage = remember(report, cleanResult) {
        runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()?.let {
            it.availableBytes to it.totalBytes
        }
    }
    // Haptics once per completed clean — not per recomposition, and not for a scan (there is
    // nothing to confirm). Reduced-motion users still get it; this is touch feedback, not motion.
    var hapticResult by remember { mutableStateOf<CleaningFeature.CleanResult?>(null) }
    LaunchedEffect(cleanResult) {
        if (cleanResult != null && cleanResult !== hapticResult) {
            hapticResult = cleanResult
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    // The ring's own centre: a measured size while idle, the live state while working. It is the
    // one figure the card is about, so it is the one thing drawn at display size.
    val gaugeHeadline = when {
        isCleaning -> stringResource(R.string.gt_cleaner_gauge_working)
        isScanning -> stringResource(R.string.gt_cleaner_gauge_scanning)
        report != null -> formatBytes(report.totalBytes)
        cleanResult != null && cleanResult.freedBytes > 0 -> formatBytes(cleanResult.freedBytes)
        else -> "—"
    }
    val cleanedBytes = cleanResult?.freedBytes ?: 0L
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CleaningGauge(
                fraction = when {
                    isScanning || isCleaning -> null
                    // The ring's fill is the measured cleanable share of the data partition, which
                    // is a real ratio; it is not a "health score" invented for the animation.
                    storage != null && report != null && storage.second > 0 ->
                        (report.totalBytes.toFloat() / storage.second.toFloat()).coerceIn(0f, 1f)
                    else -> 0f
                },
                headline = gaugeHeadline,
                caption = statusText,
                animated = motionMs > 0,
                success = cleanResult != null && !isScanning && !isCleaning && cleanedBytes > 0
            )
        }
        if (storage != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.gt_cleaner_free_of,
                    formatBytes(storage.first),
                    formatBytes(storage.second)
                ),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        // One primary action. Scanning is what the card is for, and cleaning is the same decision
        // one step later, so they share the prominent slot instead of sitting side by side as two
        // equally weighted buttons the user has to tell apart.
        if (report != null && selectedCategories.isNotEmpty() && report.scannedAnything) {
            CatsmokerButton(
                onClick = { onPerform(selectedCategories.toList()) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isScanning && !isCleaning
            ) {
                if (isCleaning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.gt_cleaner_clean_selected,
                            formatBytes(
                                report.results
                                    .filter { it.category in selectedCategories }
                                    .sumOf { it.sizeBytes }
                            )
                        )
                    )
                }
            }
        } else {
            CatsmokerButton(
                onClick = onScan,
                modifier = Modifier.fillMaxWidth(),
                enabled = !isScanning && !isCleaning
            ) {
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current
                    )
                } else {
                    Text(stringResource(R.string.gt_cleaner_scan))
                }
            }
        }
        // Secondary actions, deliberately quiet: memory reclaim and a filesystem trim are one-tap
        // utilities, not the card's main job, and three filled buttons made the card look like a
        // menu. Disabled rather than hidden when the backend is missing, so the possibility stays
        // visible with its reason attached.
        Spacer(modifier = Modifier.height(2.dp))
        // The three actions below share a row, and only the memory one is a device-wide reclaim.
        // Stating that here keeps "free RAM" from reading as "give the game more RAM".
        FeaturePurposeNotice(R.string.notice_ram_boost)
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CleaningSecondaryAction(
                icon = Icons.Default.Memory,
                label = stringResource(R.string.gt_ram_free),
                busy = isBoostingRam,
                enabled = !isBoostingRam,
                onClick = onBoostRam
            )
            CleaningSecondaryAction(
                icon = Icons.Default.CleaningServices,
                label = stringResource(R.string.gt_trim_title),
                busy = isTrimmingStorage,
                enabled = !isTrimmingStorage && canTrim,
                onClick = onTrimStorage
            )
            CleaningSecondaryAction(
                icon = Icons.Default.Tune,
                // The label names what the tap will do, so an open review is not a mystery fold.
                label = stringResource(
                    if (reviewExpanded) R.string.gt_cleaner_review_hide else R.string.gt_cleaner_review
                ),
                busy = false,
                enabled = report != null && !isScanning && !isCleaning && report.scannedAnything,
                onClick = { reviewExpanded = !reviewExpanded }
            )
        }
        if (!canTrim) {
            Text(
                text = stringResource(R.string.gt_trim_need),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // The toasts are transient; keeping the measured result on the card lets the user read it.
        listOfNotNull(ramResult, trimResult).forEach { result ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = result,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
            )
        }
        // Review and clean are one disclosure: the category checkboxes decide what Clean removes,
        // so separating them into "review here, clean there" was two steps for one decision.
        AnimatedVisibility(
            visible = reviewExpanded,
            enter = fadeIn(tween(motionMs)) + expandVertically(tween(motionMs)),
            exit = fadeOut(tween(motionMs)) + shrinkVertically(tween(motionMs))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                CleaningFeature.Category.entries.forEach { category ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .clickable {
                                selectedCategories = if (selectedCategories.contains(category)) {
                                    selectedCategories - category
                                } else {
                                    selectedCategories + category
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = selectedCategories.contains(category),
                            onCheckedChange = { checked ->
                                selectedCategories = if (checked) selectedCategories + category else selectedCategories - category
                            }
                        )
                        Text(
                            categoryLabel(category),
                            modifier = Modifier.weight(1f),
                            fontSize = 12.sp,
                            color = if (category.isAggressive) Color.Red else MaterialTheme.colorScheme.onSurface
                        )
                        // Only a measured size is shown as a size. "Not scanned" and "none found"
                        // are different outcomes and neither of them is 0 B. The count leads,
                        // because empty files and folders are real finds that reclaim no bytes.
                        val entry = resultsByCategory[category]
                        when {
                            report == null -> Unit
                            entry != null -> Text(
                                stringResource(R.string.gt_cleaner_found_count, entry.itemCount, formatBytes(entry.sizeBytes)),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            report.scannedAnything -> Text(stringResource(R.string.gt_cleaner_none_found), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> Text(stringResource(R.string.gt_cleaner_not_scanned), fontSize = 10.sp, color = Color(0xFFFFB300))
                        }
                    }
                }
            }
        }
        // The outcome of the last clean, in one line. This replaced a scrolling terminal view: the
        // figures are the same measured counts the log lines were built from, so nothing is lost,
        // but the result is readable at a glance instead of needing to be parsed out of a transcript.
        if (cleanResult != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CleanResultRow(cleanResult)
        }
        if (report != null) {
            if (report.limitations.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFFFB300).copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(stringResource(R.string.gt_cleaner_limitations_title), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFB300))
                    report.limitations.forEach { limitation ->
                        Text("• $limitation", fontSize = 11.sp, color = Color(0xFFFFB300), lineHeight = 15.sp)
                    }
                }
            }
            if (keepEntries.isNotEmpty() || cleanPatterns.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                CleanerRulesSummary(
                    keepEntries = keepEntries,
                    cleanPatterns = cleanPatterns,
                    onRemoveKeepEntry = onRemoveKeepEntry,
                    onRemoveCleanPattern = onRemoveCleanPattern
                )
            }
        }
        // The two grants the cleaner can use, offered whenever they are missing rather than only
        // after a scan has already come back empty. Android 11+ all-files access and the Android
        // 8-10 legacy storage prompt are different mechanisms, and Android/data is reachable only
        // through Root/Shizuku on either — each missing piece gets its own button.
        val needsStorage = !storageGranted && storageGrantAvailable
        val needsPrivilege = !isRooted && !isShizukuActive
        if (needsStorage || needsPrivilege) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (needsStorage) {
                    CatsmokerOutlinedButton(onClick = onGrantStorageAccess, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.gt_cleaner_grant), fontSize = 12.sp)
                    }
                }
                if (needsPrivilege) {
                    CatsmokerOutlinedButton(onClick = onRequestPrivilege, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.gt_cleaner_grant_priv), fontSize = 12.sp)
                    }
                }
            }
        }
        // Schedule and rule editing sit behind one disclosure. Neither is needed to scan once,
        // and both were permanently on screen before.
        Spacer(modifier = Modifier.height(2.dp))
        TextButton(onClick = { advancedExpanded = !advancedExpanded }) {
            Text(
                if (advancedExpanded) stringResource(R.string.gt_cleaner_advanced_hide)
                else stringResource(R.string.gt_cleaner_advanced),
                fontSize = 12.sp
            )
        }
        AnimatedVisibility(
            visible = advancedExpanded,
            enter = fadeIn(tween(motionMs)) + expandVertically(tween(motionMs)),
            exit = fadeOut(tween(motionMs)) + shrinkVertically(tween(motionMs))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                CleanerScheduleSection(
                    needsPermission = scheduleNeedsPermission,
                    enabled = scheduleEnabled,
                    intervalHours = scheduleIntervalHours,
                    nextRunAt = scheduleNextRunAt,
                    onEnabledChange = onScheduleEnabledChange,
                    onIntervalChange = onScheduleIntervalChange
                )
                CleanerRulesEditor(
                    keepCount = keepEntries.size,
                    patternCount = cleanPatterns.size,
                    onAddKeepEntry = onAddKeepEntry,
                    onAddCleanPattern = onAddCleanPattern
                )
            }
        }
    }
}

/**
 * The card's one large visual: a ring around the figure the card is about.
 *
 * The ring is a real ratio while idle (measured cleanable bytes against the data partition's
 * capacity) and an indeterminate sweep while a scan or clean runs — never a made-up percentage for
 * work whose progress cannot be measured. [animated] is false when the user has turned animations
 * off, in which case the ring holds a static arc instead of spinning.
 *
 * The spinning state only exists while [fraction] is null, so an idle card costs no frame work.
 */
@Composable
private fun CleaningGauge(
    fraction: Float?,
    headline: String,
    caption: String,
    animated: Boolean,
    success: Boolean
) {
    val accent = if (success) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val settled by animateFloatAsState(
        targetValue = fraction ?: 0f,
        animationSpec = tween(if (animated) 480 else 0),
        label = "cleanerGauge"
    )
    // Created only while indeterminate: an infinite transition left running on an idle card is a
    // permanent frame callback for a decoration nobody is looking at.
    val rotation = if (fraction == null && animated) {
        val transition = rememberInfiniteTransition(label = "cleanerSweep")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "cleanerSweepAngle"
        ).value
    } else {
        0f
    }
    val stroke = 9.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(88.dp)) {
                val inset = stroke.toPx() / 2f
                val arcSize = androidx.compose.ui.geometry.Size(
                    size.width - stroke.toPx(),
                    size.height - stroke.toPx()
                )
                drawArc(
                    color = track,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round)
                )
                if (fraction == null) {
                    drawArc(
                        color = accent,
                        startAngle = rotation - 90f,
                        sweepAngle = 80f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round)
                    )
                } else {
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * settled,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (success) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = headline,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                } else {
                    Text(
                        text = headline,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = caption,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

/** A quiet icon-and-label action, sized for the row of secondary cleaner commands. */
@Composable
private fun CleaningSecondaryAction(
    icon: ImageVector,
    label: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}
/**
 * Reveal animation length for the cleaner's disclosures.
 *
 * Compose animations do not read Android's animator duration scale by themselves, so a user who
 * turned animations off for accessibility would still get an expanding panel here. 0 makes the
 * reveal instant instead of merely fast.
 */
@Composable
internal fun rememberMotionDurationMs(): Int {
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (scale <= 0f) 0 else 180
    }
}
/**
 * The user's own keep/clean rules, listed with a way to remove each.
 *
 * Shown only when at least one rule exists — the empty state is the common case and needs no UI.
 * A rule change applies from the *next* scan, not to the report already on screen, so the row
 * never pretends a rule edited the numbers above it.
 */@Composable
internal fun CleanerRulesSummary(
    keepEntries: Set<String>,
    cleanPatterns: Set<String>,
    onRemoveKeepEntry: (String) -> Unit,
    onRemoveCleanPattern: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF64B5F6).copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(stringResource(R.string.gt_cleaner_rules_title), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF64B5F6))
        keepEntries.forEach { entry ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.gt_cleaner_rule_keep, entry), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { onRemoveKeepEntry(entry) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.gt_cleaner_remove_keep), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
            }
        }
        cleanPatterns.forEach { pattern ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.gt_cleaner_rule_clean, pattern), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { onRemoveCleanPattern(pattern) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.gt_cleaner_remove_clean), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}
/**
 * Collapsed entry point for adding keep entries and clean patterns.
 *
 * Both kinds are typed free-form, so the editor stays one expanded section with two fields rather
 * than two dialogs. Keep entries are plain text (a path or a bare file name); clean patterns are
 * regular-expression text matched against the whole path, and an invalid one is rejected by the
 * ViewModel with a toast rather than stored to break every later scan.
 */
@Composable
internal fun CleanerRulesEditor(
    keepCount: Int,
    patternCount: Int,
    onAddKeepEntry: (String) -> Unit,
    onAddCleanPattern: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var keepInput by remember { mutableStateOf("") }
    var patternInput by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }) {
            val ruleCount = keepCount + patternCount
            Text(
                if (expanded) stringResource(R.string.gt_cleaner_rules_hide)
                else if (ruleCount > 0) stringResource(R.string.gt_cleaner_rules_add_count, ruleCount)
                else stringResource(R.string.gt_cleaner_rules_add),
                fontSize = 12.sp
            )
        }
        if (expanded) {
            Text(
                stringResource(R.string.gt_cleaner_rules_help),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = keepInput,
                    onValueChange = { keepInput = it },
                    placeholder = { Text(stringResource(R.string.gt_cleaner_keep_hint), fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp)
                )
                CatsmokerButton(
                    onClick = {
                        onAddKeepEntry(keepInput)
                        keepInput = ""
                    },
                    enabled = keepInput.isNotBlank()
                ) { Text(stringResource(R.string.gt_cleaner_add)) }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = patternInput,
                    onValueChange = { patternInput = it },
                    placeholder = { Text(stringResource(R.string.gt_cleaner_pattern_hint), fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp)
                )
                CatsmokerButton(
                    onClick = {
                        onAddCleanPattern(patternInput)
                        patternInput = ""
                    },
                    enabled = patternInput.isNotBlank()
                ) { Text(stringResource(R.string.gt_cleaner_add)) }
            }
        }
    }
}
/**
 * States the result of a clean in one line, with a green check when something was actually removed.
 *
 * The headline is deliberately not always "Cleaned N MB". Empty files and empty folders are real junk
 * that frees no bytes, so a clean can legitimately remove hundreds of items and reclaim nothing —
 * printing "Cleaned 0 B" there would read as a failure. Whatever cannot be stated as a measured figure
 * is stated as what it is instead.
 */
@Composable
internal fun CleanResultRow(result: CleaningFeature.CleanResult) {
    val success = !result.removedNothing
    val accent = if (success) Color(0xFF4CAF50) else Color(0xFFFFB300)
    val headline = when {
        result.removedNothing && result.failedItems > 0 -> stringResource(R.string.gt_cleaner_result_nothing_failed)
        result.removedNothing -> stringResource(R.string.gt_cleaner_result_nothing)
        // A size of zero after real deletions means everything removed was empty, which is a
        // different fact from having freed nothing measurable.
        result.freedBytes == 0L && result.unmeasuredItems == 0 ->
            pluralStringResource(R.plurals.gt_cleaner_result_empty, result.deletedItems, result.deletedItems)
        result.unmeasuredItems > 0 ->
            stringResource(R.string.gt_cleaner_result_at_least, formatBytes(result.freedBytes))
        else -> stringResource(R.string.gt_cleaner_result_freed, formatBytes(result.freedBytes))
    }
    // Every count that is not zero gets said out loud. An item that was listed and then not removed
    // has to be accounted for somewhere, or the headline overstates what happened.
    val details = buildList {
        if (!result.removedNothing) add(Pair(R.plurals.gt_cleaner_detail_deleted, result.deletedItems))
        if (result.unmeasuredItems > 0) {
            add(Pair(R.plurals.gt_cleaner_detail_unmeasured, result.unmeasuredItems))
        }
        if (result.failedItems > 0) {
            add(
                Pair(
                    if (result.privileged) R.plurals.gt_cleaner_detail_failed_priv
                    else R.plurals.gt_cleaner_detail_failed_nopriv,
                    result.failedItems
                )
            )
        }
        if (result.alreadyGoneItems > 0) add(Pair(R.plurals.gt_cleaner_detail_gone, result.alreadyGoneItems))
        if (result.protectedSkips > 0) add(Pair(R.plurals.gt_cleaner_detail_protected, result.protectedSkips))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (success) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(headline, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = accent)
        }
        details.forEach { (res, count) ->
            Text("• " + pluralStringResource(res, count, count), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), lineHeight = 15.sp)
        }
        if (result.trimmedInternalCaches) {
            Text("• " + stringResource(R.string.gt_cleaner_detail_trim), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), lineHeight = 15.sp)
        }
    }
}
/**
 * Localized label for a cleaner bucket. The enum itself carries the English words (it has no
 * Context), so the mapping lives here at the call site inside the composable.
 */
@Composable
internal fun categoryLabel(category: CleaningFeature.Category): String = stringResource(
    when (category) {
        CleaningFeature.Category.CACHE -> R.string.gt_cat_cache
        CleaningFeature.Category.TEMP -> R.string.gt_cat_temp
        CleaningFeature.Category.THUMBNAILS -> R.string.gt_cat_thumbs
        CleaningFeature.Category.EMPTY_FILES -> R.string.gt_cat_empty_files
        CleaningFeature.Category.EMPTY_DIRS -> R.string.gt_cat_empty_dirs
        CleaningFeature.Category.LOGS -> R.string.gt_cat_logs
        CleaningFeature.Category.CORPSES -> R.string.gt_cat_corpses
        CleaningFeature.Category.INSTALLERS -> R.string.gt_cat_installers
    }
)
/**
 * The recurring junk sweep's controls. Same contract as the dexopt schedule: the switch state
 * is the persisted setting *and* the enrollment, the next-run line is WorkManager's own
 * estimate, and the interval chips retune in place. The explainer states the unattended
 * boundary up front — safe buckets only, aggressive ones stay manual in every run.
 */
@Composable
internal fun CleanerScheduleSection(
    enabled: Boolean,
    intervalHours: Int,
    nextRunAt: Long?,
    onEnabledChange: (Boolean) -> Unit,
    onIntervalChange: (Int) -> Unit,
    needsPermission: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (needsPermission) {
            // Still enrolled, but the worker will skip every run without a channel — the switch
            // must not read as "sweeping every N hours" while that is true.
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
            InfoButton(InfoTopics.cleaningSchedule)
            LabelledSwitch(label = stringResource(R.string.gt_booster_schedule), checked = enabled, onCheckedChange = onEnabledChange)
        }
        if (enabled) {
            ChipFlowRow {
                CleanerScheduleStore.INTERVAL_CHOICES.forEach { hours ->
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
