package com.catsmoker.app.screens.home

import com.catsmoker.app.R

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.application.navigation.Routes
import com.catsmoker.app.integrations.ads.AdBanner
import com.catsmoker.app.integrations.ads.AdPlacement
import com.catsmoker.app.integrations.ads.ReviewViewModel
import com.catsmoker.app.screens.settings.rememberAvailableUpdateName
import com.catsmoker.app.telemetry.model.FpsSource
import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.model.MetricsState
import com.catsmoker.app.ui.components.QuickActionButton
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.liquidGlassFinish
import com.catsmoker.app.ui.theme.CatsmokerTheme
import com.catsmoker.app.ui.theme.NdotFontFamily
import com.catsmoker.app.ui.theme.NothingRed
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

@Composable
fun HomeRoute(onNavigate: (String) -> Unit) {
    val viewModel: HomeViewModel = hiltViewModel()
    val availableUpdateName = rememberAvailableUpdateName()
    val state by viewModel.metricsState.collectAsStateWithLifecycle()
    val adsEnabled by viewModel.adsEnabled.collectAsStateWithLifecycle()

    // Review manager for automatic in-app review requests (Play Store variant only)
    val reviewViewModel: ReviewViewModel = hiltViewModel()
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    val resources = LocalResources.current
    var backPressedCount by remember { mutableIntStateOf(0) }
    var lastBackPressedTime by remember { mutableLongStateOf(0L) }

    BackHandler {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastBackPressedTime < 2000) {
            backPressedCount++
        } else {
            backPressedCount = 1
        }
        lastBackPressedTime = currentTime

        if (backPressedCount >= 3) {
            (context as? Activity)?.finish()
        } else {
            val remainingTaps = 3 - backPressedCount
            Toast.makeText(
                context,
                resources.getQuantityString(R.plurals.core_exit_tap, remainingTaps, remainingTaps),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Automatic review request after positive engagement (delayed to avoid onboarding/important tasks)
    LaunchedEffect(Unit) {
        // Wait for user to engage with the app before checking eligibility
        kotlinx.coroutines.delay(10.seconds)
        (context as? Activity)?.let { reviewViewModel.requestReviewIfEligible(it, scope) }
    }

    LaunchedEffect(Unit) {
        viewModel.startMetrics()
    }

    HomeScreen(
        state = state,
        adsEnabled = adsEnabled,
        availableUpdateName = availableUpdateName,
        onNavigateDistribution = onNavigate,
        onOpenEditGameFiles = { onNavigate(Routes.EDIT_GAME_FILES) },
        onOpenGamingTools = { onNavigate(Routes.GAMING_TOOLS) },
        onOpenSettings = { onNavigate(Routes.SETTINGS) }
    )
}

@Composable
fun HomeScreen(
    state: MetricsState,
    adsEnabled: Boolean,
    /** Version name of a release the last check found, null when up to date. Drives the update indicator on the Settings tile. */
    availableUpdateName: String? = null,
    onNavigateDistribution: (String) -> Unit,
    onOpenEditGameFiles: () -> Unit,
    onOpenGamingTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    var hydrationPhase by remember { mutableIntStateOf(if (isPreview) 4 else 3) }
    var showAdsDeferred by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (isPreview) return@LaunchedEffect
        withFrameNanos { }
        hydrationPhase = 4
    }

    LaunchedEffect(adsEnabled) {
        if (isPreview || !adsEnabled) return@LaunchedEffect
        kotlinx.coroutines.delay(5.seconds)
        showAdsDeferred = true
    }

    // Responsive dashboard: portrait keeps the existing no-scroll vertical rhythm
    // (performance card on top, quick actions below, ad slot reserved at the bottom);
    // landscape switches to a two-column layout so neither column is squeezed by the
    // short viewport height.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 24.dp)
    ) {
        val landscape = maxWidth > maxHeight
        // A desktop window is wide *and* tall. The portrait column would stretch the console
        // tiles to ~700x830 dp of mostly empty gradient, and the landscape split exists only to
        // rescue short viewports, not to fill a 1920x1200 one. Expanded therefore gets its own
        // bounded composition: a fixed-height telemetry card and a grid of content-sized tiles,
        // centred and capped so the window reads as a dashboard instead of a stretched phone.
        val expanded = maxWidth >= 792.dp && maxHeight >= 560.dp
        // Phone-sized badges look like crumbs once the tiles are half a metre wide on a
        // desktop window, so the badge (and the chevron inside it) tracks the window width
        // instead of staying at the 32/40dp phone values.
        val tileIconSize = when {
            maxWidth >= 1200.dp -> 64.dp
            maxWidth >= 840.dp -> 56.dp
            maxWidth >= 600.dp -> 46.dp
            landscape -> 32.dp
            else -> 40.dp
        }
        if (expanded) {
            ExpandedDashboard(
                state = state,
                hydrationPhase = hydrationPhase,
                adsEnabled = adsEnabled && hydrationPhase >= 3 && showAdsDeferred,
                availableUpdateName = availableUpdateName,
                onNavigateDistribution = onNavigateDistribution,
                onOpenEditGameFiles = onOpenEditGameFiles,
                onOpenGamingTools = onOpenGamingTools,
                onOpenSettings = onOpenSettings
            )
        } else if (!landscape) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
            HomeHeader(state = state, verticalPadding = 20.dp)

        // 2. Performance Monitor
        // Content-sized in portrait with a fixed chart height: the card used to be a screen
        // share (weight 1f) with the chart as the only flexible child, so every extra dp the
        // locale's script font added above the chart came straight out of the chart (100 dp in
        // English, 53 dp in Arabic). The console tiles below are the flexible half instead.
        if (hydrationPhase >= 1) {
            TelemetryCard(
                state = state,
                hydrationPhase = hydrationPhase,
                contentPadding = 16.dp,
                modifier = Modifier.fillMaxWidth(),
                chartHeight = PortraitChartHeight
            )
        } else {
            Spacer(modifier = Modifier.fillMaxWidth().height(TelemetryPlaceholderHeight))
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Quick Actions
        if (hydrationPhase >= 2) {
            QuickActionsSection(
                modifier = Modifier.fillMaxWidth().weight(1f),
                compact = false,
                iconSize = tileIconSize,
                availableUpdateName = availableUpdateName,
                onNavigateDistribution = onNavigateDistribution,
                onOpenEditGameFiles = onOpenEditGameFiles,
                onOpenGamingTools = onOpenGamingTools,
                onOpenSettings = onOpenSettings
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        // 0.07 rather than 0.1: with the telemetry card no longer taking a fixed share, the
        // console tiles and this gap split the leftover 1 : 0.07, which is the same ~28 dp gap
        // and the same tile height the phone had when the card was a weighted block.
        Spacer(modifier = Modifier.weight(0.07f))

        // 4. Ads (Ultra Deferred)
        val adSlotHeight = if (with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 600.dp) 90.dp else 50.dp
        if (adsEnabled && hydrationPhase >= 3 && showAdsDeferred) {
            AdBanner(placement = AdPlacement.HOME_PORTRAIT, modifier = Modifier.padding(bottom = 8.dp))
        } else {
            Spacer(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .height(adSlotHeight)
            )
        }
            }
        } else {
            // Landscape: two-column layout so the short viewport height does not
            // squeeze the performance card and the quick actions into one column.
            Column(modifier = Modifier.fillMaxSize().padding(vertical = 8.dp)) {
                HomeHeader(state = state, verticalPadding = 8.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (hydrationPhase >= 1) {
                        TelemetryCard(
                            state = state,
                            hydrationPhase = hydrationPhase,
                            contentPadding = 12.dp,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    if (hydrationPhase >= 2) {
                        QuickActionsSection(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            compact = true,
                            iconSize = tileIconSize,
                            availableUpdateName = availableUpdateName,
                            onNavigateDistribution = onNavigateDistribution,
                            onOpenEditGameFiles = onOpenEditGameFiles,
                            onOpenGamingTools = onOpenGamingTools,
                            onOpenSettings = onOpenSettings
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
                val adSlotHeight2 = if (with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 600.dp) 90.dp else 50.dp
                if (adsEnabled && hydrationPhase >= 3 && showAdsDeferred) {
                    AdBanner(placement = AdPlacement.HOME_EXPANDED, modifier = Modifier.padding(bottom = 4.dp))
                } else {
                    Spacer(modifier = Modifier.padding(bottom = 4.dp).height(adSlotHeight2))
                }
            }
        }
    }
}

/**
 * The title row: wordmark plus the two privilege badges.
 *
 * Shared by every dashboard branch. It used to be copy-pasted per branch, which is how the
 * landscape copy drifted (placeholder `?` instead of an em dash) from the portrait one.
 */
@Composable
private fun HomeHeader(state: MetricsState, verticalPadding: Dp) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = verticalPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.app_name),
            // The wordmark is the same Latin text in every language (the string is
            // translatable="false"), so it keeps the dot-matrix face instead of picking up the
            // taller line box of the Arabic, Devanagari or Thai face around it.
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = NdotFontFamily),
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(label = stringResource(R.string.res_method_root), active = state.hasRoot, activeColor = NothingRed)
            StatusBadge(label = stringResource(R.string.res_method_shizuku), active = state.hasShizuku, activeColor = NothingRed)
        }
    }
}

/**
 * The live telemetry card: the FPS readout, four compact stats, the combined chart and the
 * Home-only wireframe-cube surface.
 *
 * Extracted because the phone, landscape and expanded dashboards all show exactly this card and
 * had three copies of it. [contentPadding] is the only thing they disagree on — the scale comes
 * from the caller's `Modifier`, so the same card is a fixed-height panel on a desktop window, a
 * short landscape column, or content-sized on the phone.
 *
 * @param chartHeight fixed height for the chart, or null to let it take whatever height the card
 *   has left. The phone passes an explicit height so the plot is the same size in every language:
 *   the scripts whose faces carry taller line boxes (Arabic, Persian, Hindi, Thai) otherwise grew
 *   the readout row and squeezed the chart, which was the only flexible child inside the card.
 */
@Composable
private fun TelemetryCard(
    state: MetricsState,
    hydrationPhase: Int,
    contentPadding: Dp,
    modifier: Modifier = Modifier,
    chartHeight: Dp? = null
) {
    // The engine deliberately excludes CatSmoker's own package, so while Home is in front there
    // is no external target to read. This Home-only surface measures the UI's own frame clock
    // and feeds both the FPS slot and the lane below; MetricsEngine itself stays untouched.
    val live = rememberHomeLiveSurfaceState()
    // One row per second, all five channels at the same instant. The chart projects those rows by
    // timestamp, so every line scrolls at the same speed and shares one x per second.
    val chartSamples = rememberHomeChartSamples(state = state, liveFps = live.uiFps)

    SectionCard(modifier = modifier, contentPadding = contentPadding) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = stringResource(R.string.dash_live_performance),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    // The number is whatever was actually measured; when nothing was, the reason
                    // takes the label's place rather than a 0 appearing here.
                    Text(
                        text = when {
                            state.fps != null -> state.fps.toString()
                            live.isRunning && live.uiFps != null -> live.uiFps.toString()
                            else -> "—"
                        },
                        // The readout is ASCII digits in every language, so it keeps the dot-matrix
                        // face: its line box is the same in Arabic, Persian, Hindi, Thai and
                        // English, where the script faces differ by up to 35 dp around the same
                        // digits. Trimming the leading centres the digits in that box instead of
                        // leaving a dead band above and below them.
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontFeatureSettings = "tnum",
                            fontFamily = NdotFontFamily,
                            lineHeight = 56.sp,
                            lineHeightStyle = LineHeightStyle(
                                LineHeightStyle.Alignment.Center,
                                LineHeightStyle.Trim.Both
                            )
                        ),
                        color = NothingRed
                    )
                    Text(
                        text = when {
                            state.fps != null -> stringResource(R.string.dash_fps_label)
                            // The Home surface's own rate is the only FPS reading on screen, so it
                            // uses the plain `FPS` label; "UI FPS" would read as a second metric.
                            live.isRunning && live.uiFps != null ->
                                stringResource(R.string.dash_fps_label)
                            // Home's own surface owns the slot while it runs; the engine's
                            // watchdog status describes external targets and must not surface here.
                            live.isRunning -> stringResource(R.string.core_compact_loading)
                            else -> stringResource(R.string.dash_live_paused)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 12.dp)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CompactStat(
                        label = stringResource(R.string.core_metric_cpu),
                        value = state.cpuPercentage
                            ?.let { "$it%" }
                            ?: state.cpuReadStatus.compactLabel(),
                        color = Color(0xFF22C55E)
                    )
                    CompactStat(
                        label = stringResource(R.string.core_metric_ram),
                        value = state.ramUsedGb
                            ?.let { String.format(Locale.US, "%.1fG", it) }
                            ?: state.ramReadStatus.compactLabel(),
                        color = Color(0xFF3B82F6)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    // Label doubles as the source: SoC sensor when available, else battery.
                    CompactStat(
                        label = if (state.displayTempIsSoc) stringResource(R.string.core_metric_soc) else stringResource(R.string.core_metric_temp),
                        value = state.displayTempC
                            ?.let { "${it.toInt()}°" }
                            ?: state.displayTempReadStatus.compactLabel(),
                        color = Color(0xFFF59E0B)
                    )
                    CompactStat(
                        label = stringResource(R.string.core_metric_ping),
                        value = state.pingMs
                            ?.let { "${it}ms" }
                            ?: state.pingReadStatus.compactLabel(),
                        color = Color(0xFF8B5CF6)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (chartHeight != null) {
            // Fixed height: the plot is the same 100 dp in every locale and the card grows or
            // shrinks around it, instead of the chart absorbing the locale's line-box growth.
            val slot = Modifier.fillMaxWidth().height(chartHeight)
            if (hydrationPhase >= 4) {
                CombinedChart(
                    // One timestamped row per second: the same row feeds all five lines, so a
                    // channel that had no reading leaves a gap instead of borrowing a neighbour's
                    // timestamp. The engine only contributes readings it actually took.
                    samples = chartSamples,
                    ramTotal = state.ramTotalGb,
                    modifier = slot
                )
            } else {
                Spacer(modifier = slot)
            }
        } else {
            // A card with a definite height (landscape, expanded window) hands the leftover
            // height to the chart, which is the one element here that reads well at any size.
            val slot = Modifier.fillMaxWidth().weight(1f)
            if (hydrationPhase >= 4) {
                Box(modifier = slot) {
                    CombinedChart(
                        samples = chartSamples,
                        ramTotal = state.ramTotalGb,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Spacer(modifier = slot)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Home's own live rendering surface: a wireframe cube turning on its measured clock.
        // It stops requesting frames the moment it is paused, hidden or backgrounded.
        HomeLiveSurfaceStrip(reading = live, displayRefreshHz = state.displayRefreshHz)
    }
}

/** Widest the dashboard is allowed to draw; beyond this the cards stop being readable spans. */
private val DashboardMaxWidth = 1040.dp

/**
 * Chart height on the phone, identical in every language.
 *
 * 100 dp is what the chart had in English before, and what it kept for Arabic, Persian, Hindi,
 * Thai and Vietnamese only once the card stopped dividing its height between the readout and the
 * plot. Landscape and the expanded window still hand the chart whatever height is left over.
 */
private val PortraitChartHeight = 100.dp

/** Space reserved for the telemetry card before the first metrics frame arrives. */
private val TelemetryPlaceholderHeight = 278.dp
/** Fixed height of the telemetry panel on an expanded window. */
private val DashboardTelemetryHeight = 320.dp
/** Height of one console tile on an expanded window — content-sized, not window-sized. */
private val DashboardTileHeight = 152.dp

/**
 * The dashboard on an expanded window (desktop, large tablet, DeX).
 *
 * Measured before this existed, at 1920x1200 dp: the four console tiles came out ~700x830 dp
 * each, of which roughly four fifths was empty gradient, because both the tile rows and the
 * telemetry card were dividing whatever height the window happened to have. Nothing was broken
 * and nothing was off-screen — the composition simply stopped being a dashboard.
 *
 * So the expanded branch stops dividing and starts sizing: the workspace is capped at
 * [DashboardMaxWidth], the telemetry panel is a fixed [DashboardTelemetryHeight], the console
 * tiles are [DashboardTileHeight] tall, and the board is centred in the window rather than
 * pinned to the top. 1920 dp of window then reads as one composed board of real content instead
 * of a phone layout stretched in both axes, and it keeps the same shape when the window is
 * resized from 1200 dp to 720 dp tall.
 */
@Composable
private fun ExpandedDashboard(
    state: MetricsState,
    hydrationPhase: Int,
    adsEnabled: Boolean,
    availableUpdateName: String?,
    onNavigateDistribution: (String) -> Unit,
    onOpenEditGameFiles: () -> Unit,
    onOpenGamingTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = DashboardMaxWidth)
                .padding(vertical = 24.dp)
        ) {
            HomeHeader(state = state, verticalPadding = 0.dp)

            if (hydrationPhase >= 1) {
                TelemetryCard(
                    state = state,
                    hydrationPhase = hydrationPhase,
                    contentPadding = 20.dp,
                    modifier = Modifier.fillMaxWidth().height(DashboardTelemetryHeight)
                )
            } else {
                Spacer(modifier = Modifier.height(DashboardTelemetryHeight))
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (hydrationPhase >= 2) {
                QuickActionsSection(
                    modifier = Modifier.fillMaxWidth(),
                    compact = false,
                    iconSize = 56.dp,
                    tileHeight = DashboardTileHeight,
                    availableUpdateName = availableUpdateName,
                    onNavigateDistribution = onNavigateDistribution,
                    onOpenEditGameFiles = onOpenEditGameFiles,
                    onOpenGamingTools = onOpenGamingTools,
                    onOpenSettings = onOpenSettings
                )
            }
        }

        // The ad slot is the one thing that stays pinned: it is the only element that must sit
        // against the window edge rather than travel with the centred board.
        if (adsEnabled) {
            AdBanner(
                placement = AdPlacement.HOME_LANDSCAPE,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
            )
        }
    }
}

// Isolate stable navigation controls so telemetry updates can skip this subtree.
@Composable
private fun QuickActionsSection(
    modifier: Modifier,
    compact: Boolean,
    /** Badge size for the tiles; the host picks it from the window width. */
    iconSize: Dp,
    /**
     * Fixed height for each row of tiles, or null to divide the incoming height instead.
     *
     * Portrait and landscape divide whatever space the frame gives them, which is right on a
     * phone. An expanded window is far taller than four tiles need, and dividing it turned each
     * tile into ~830 dp of empty gradient; a null here is what keeps that from happening.
     */
    tileHeight: Dp? = null,
    availableUpdateName: String?,
    onNavigateDistribution: (String) -> Unit,
    onOpenEditGameFiles: () -> Unit,
    onOpenGamingTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val spacing = if (compact) 8.dp else 12.dp
    // Padding has to follow the badge: a 64dp badge inside 8dp padding is edge-to-edge.
    val contentPadding = when {
        iconSize >= 56.dp -> 20.dp
        iconSize >= 46.dp -> 16.dp
        compact -> 8.dp
        else -> 12.dp
    }

    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.dash_quick_actions),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )

        Column(
            modifier = if (tileHeight == null) Modifier.weight(1f) else Modifier,
            verticalArrangement = Arrangement.spacedBy(spacing)
        ) {
            Row(
                modifier = if (tileHeight == null) Modifier.weight(1f) else Modifier.height(tileHeight),
                horizontalArrangement = Arrangement.spacedBy(spacing)
            ) {
                DistributionQuickAction(onNavigateDistribution, contentPadding, iconSize)
                EditGameFilesAction(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = contentPadding,
                    iconSize = iconSize,
                    onClick = onOpenEditGameFiles
                )
            }

            Row(
                modifier = if (tileHeight == null) Modifier.weight(1f) else Modifier.height(tileHeight),
                horizontalArrangement = Arrangement.spacedBy(spacing)
            ) {
                QuickActionButton(
                    title = stringResource(R.string.Gaming_tools_title),
                    subtitle = stringResource(R.string.dash_gaming_tools_subtitle),
                    iconContainerColor = Color(0xFF10B981).copy(alpha = 0.15f),
                    iconContentColor = Color(0xFF34D399),
                    onClick = onOpenGamingTools,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    spreadGridContent = true,
                    showChevron = true,
                    contentPadding = contentPadding,
                    iconSize = iconSize,
                    icon = { Icon(Icons.Default.SportsEsports, null) }
                )
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    QuickActionButton(
                        title = stringResource(R.string.core_settings_title),
                        subtitle = stringResource(R.string.core_settings_subtitle),
                        iconContainerColor = Color(0xFF8B5CF6).copy(alpha = 0.15f),
                        iconContentColor = Color(0xFFA78BFA),
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxSize(),
                        spreadGridContent = true,
                        showChevron = true,
                        showIndicator = availableUpdateName != null,
                        contentPadding = contentPadding,
                        iconSize = iconSize,
                        icon = { Icon(Icons.Default.Settings, null) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(if (compact) 4.dp else 12.dp))
    }
}

@Composable
private fun EditGameFilesAction(
    modifier: Modifier,
    contentPadding: Dp,
    iconSize: Dp,
    onClick: () -> Unit
) {
    QuickActionButton(
        title = stringResource(R.string.dash_edit_files_title),
        subtitle = stringResource(R.string.dash_edit_files_subtitle),
        iconContainerColor = Color(0xFF3B82F6).copy(alpha = 0.15f),
        iconContentColor = Color(0xFF60A5FA),
        onClick = onClick,
        modifier = modifier,
        spreadGridContent = true,
        showChevron = true,
        contentPadding = contentPadding,
        iconSize = iconSize,
        icon = { Icon(Icons.Default.FolderOpen, null) }
    )
}

/**
 * The five-line Home chart on one fixed, timestamped axis.
 *
 * The chart always shows the last thirty seconds, right-aligned at the newest [samples] row. X is
 * projected from the sample's own timestamp ([homeChartX]), not from its index, which is what makes
 * all five lines scroll together: a second is `width / 30` for FPS, CPU, RAM, SoC and Ping alike,
 * and the first five seconds of a session occupy the right-most sixth of the canvas instead of
 * being stretched across the whole width until enough points exist.
 *
 * A channel with no reading at a timestamp leaves a gap ([homeChartSeries] breaks the path), so a
 * paused FPS line stops where the measurement stopped rather than drawing a straight lie across it.
 * Vertical hairlines every ten seconds keep the empty left side reading as a time axis rather than
 * as a broken chart, and drawing is clipped to the canvas so the anchor sample just past the left
 * edge exits cleanly instead of bleeding over the card.
 */
@Composable
fun CombinedChart(
    samples: List<ChartSample>,
    /** Total RAM, used as the y-scale. Null when it could not be read. */
    ramTotal: Float?,
    modifier: Modifier = Modifier
) {
    val nothingRed = NothingRed
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.onSurface.copy(alpha = 0.05f)
    val timeGridColor = colors.onSurface.copy(alpha = 0.10f)
    val chartBackground = colors.surfaceVariant.copy(alpha = 0.5f).compositeOver(colors.surface)
    val chartShape = RoundedCornerShape(12.dp)

    Spacer(
        // The caller sizes the chart: 100 dp on the phone in every locale, the leftover height in
        // landscape and on the expanded dashboard.
        modifier = modifier
            .fillMaxWidth()
            .clip(chartShape)
            .border(1.dp, colors.outline.copy(alpha = 0.3f), chartShape)
            .background(chartBackground)
            .liquidGlassFinish(chartShape, showRim = false, reflectionColor = colors.onSurface)
            .padding(8.dp)
            .drawWithCache {
                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                // The newest row is the right edge. Without one there is no time reference yet, so
                // only the horizontal scale lines are drawn.
                val windowEndMs = samples.lastOrNull()?.timestampMs
                val series = if (windowEndMs == null) {
                    emptyList()
                } else {
                    listOf(
                        ChartSeries(
                            color = nothingRed,
                            segments = homeChartSeries(samples, { it.fps }, windowEndMs, size.width, size.height, 60f)
                        ),
                        ChartSeries(
                            color = Color(0xFF22C55E),
                            segments = homeChartSeries(samples, { it.cpu }, windowEndMs, size.width, size.height, 100f)
                        ),
                        // With no total there is no scale, and with no total there are also no
                        // samples — the engine only pushes readings it actually took.
                        ChartSeries(
                            color = Color(0xFF3B82F6),
                            segments = homeChartSeries(samples, { it.ram }, windowEndMs, size.width, size.height, ramTotal ?: 0f)
                        ),
                        ChartSeries(
                            color = Color(0xFFF59E0B),
                            segments = homeChartSeries(samples, { it.temp }, windowEndMs, size.width, size.height, 60f)
                        ),
                        ChartSeries(
                            color = Color(0xFF8B5CF6),
                            segments = homeChartSeries(samples, { it.ping }, windowEndMs, size.width, size.height, 200f)
                        )
                    )
                }
                val timeGridXs = windowEndMs?.let { homeChartGridXs(it, size.width) } ?: emptyList()

                onDrawBehind {
                    // Draw horizontal telemetry grid lines
                    val h1 = size.height * 0.33f
                    val h2 = size.height * 0.66f
                    drawLine(gridColor, start = Offset(0f, h1), end = Offset(size.width, h1), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, start = Offset(0f, h2), end = Offset(size.width, h2), strokeWidth = 1.dp.toPx())

                    // Time grid: every ten seconds back from "now", so the window reads as a ruler.
                    timeGridXs.forEach { x ->
                        drawLine(timeGridColor, start = Offset(x, 0f), end = Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    }

                    clipRect {
                        series.forEach { drawChartSeries(it, stroke) }
                    }
                }
            }
    )
}

/** One projected line: its colour and the contiguous runs its readings form. */
private class ChartSeries(val color: Color, val segments: List<List<HomeChartPoint>>)

/**
 * Draws the runs of one series as a single [Path], breaking at each gap.
 *
 * An isolated reading has no neighbour to draw a line to, so it is marked with a dot of the stroke's
 * own width — a real measurement stays visible instead of disappearing for being alone.
 */
private fun DrawScope.drawChartSeries(
    series: ChartSeries,
    stroke: Stroke
) {
    if (series.segments.isEmpty()) return
    val path = Path()
    series.segments.forEach { segment ->
        segment.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
    }
    drawPath(path, series.color, style = stroke)

    val radius = stroke.width / 2f
    series.segments.forEach { segment ->
        if (segment.size == 1) {
            drawCircle(series.color, radius = radius, center = Offset(segment[0].x, segment[0].y))
        }
    }
}

@Composable
fun StatusBadge(label: String, active: Boolean, activeColor: Color) {
    Box(
        modifier = Modifier
            .background(
                if (active) activeColor.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                RoundedCornerShape(8.dp)
            )
            .border(
                1.dp,
                if (active) activeColor.copy(alpha = 0.3f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape)
            )
            Text(
                text = label,
                // "ROOT" and "SHIZUKU" are untranslated Latin labels, so they keep the
                // dot-matrix face and the same badge height in every locale.
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = NdotFontFamily),
                color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
fun CompactStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.End) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color.copy(alpha = 0.7f),
            fontSize = 9.sp
        )
        Text(
            text = value,
            // The value is digits plus a unit this app formats itself ("45%", "3.4G", "71°",
            // "48ms"), so it keeps the dot-matrix face and the same line box everywhere. The
            // label above stays in the language's own script face — "温度" needs it.
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = NdotFontFamily),
            color = color
        )
    }
}

/**
 * What a compact stat shows when there is no reading.
 *
 * Short enough for the dashboard row and never a number: a 0 here would be a value the device never
 * reported. The full reason is spelled out in the performance overlay, which has room for it.
 */
@Composable
private fun MetricReadStatus.compactLabel(): String = when (this) {
    MetricReadStatus.Loading -> stringResource(R.string.core_compact_loading)
    MetricReadStatus.PrivilegeDenied -> stringResource(R.string.core_compact_privilege)
    MetricReadStatus.Unsupported -> stringResource(R.string.core_compact_unsupported)
    else -> stringResource(R.string.core_compact_na)
}

/**
 * Small update-available indicator. Rendered only when an update is available.
 */
@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun MainPreview() {
    CatsmokerTheme {
        HomeScreen(
            state = MetricsState(
                fps = 60,
                fpsSource = FpsSource.SurfaceFlinger,
                fpsReadStatus = MetricReadStatus.Ok,
                cpuPercentage = 45,
                ramUsedGb = 4.2f,
                ramTotalGb = 8.0f,
                ramReadStatus = MetricReadStatus.Ok,
                batteryTempC = 38f,
                batteryReadStatus = MetricReadStatus.Ok,
                powerW = 4.8f,
                powerReadStatus = MetricReadStatus.Ok,
                pingMs = 24,
                pingReadStatus = MetricReadStatus.Ok,
                cpuReadStatus = MetricReadStatus.Ok,
                hasRoot = true,
                hasShizuku = true
            ),
            adsEnabled = true,
            onNavigateDistribution = {},
            onOpenEditGameFiles = {},
            onOpenGamingTools = {},
            onOpenSettings = {}
        )
    }
}
