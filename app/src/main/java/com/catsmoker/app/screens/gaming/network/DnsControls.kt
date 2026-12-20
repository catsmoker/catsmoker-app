package com.catsmoker.app.screens.gaming.network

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
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.screens.gaming.network.DnsFeature
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton
import java.io.File

/**
 * The Private DNS card.
 *
 * It reports the resolver the device is actually configured to use — `private_dns_mode` and
 * `private_dns_specifier` read back from the platform — not what this app last asked for. The
 * provider tiles are the control: the one whose hostname matches the stored specifier is drawn
 * selected, so nothing has to also say "set to …" in words.
 *
 * The default card is: two mode controls (Off / Automatic), the provider grid with each provider's
 * measured round-trip inside its own tile, a compact measure action, and one line naming the
 * network's own DNS when that is useful. The verbose labels the earlier version carried ("Set to",
 * "Private DNS hostname reported by Android", the separate latency list) are gone — the tile that
 * is selected and the number under each name say the same thing.
 */
@Composable
fun DnsContent(
    status: DnsFeature.Status?,
    isChanging: Boolean,
    onRefresh: () -> Unit,
    onApplyProvider: (DnsFeature.Provider) -> Unit,
    onSetAutomatic: () -> Unit,
    onDisable: () -> Unit,
    /**
     * Measured ICMP round-trip per provider id, or null when never measured. A provider present
     * with a null value was measured and did not answer — rendered as "no reply", never as 0 ms.
     */
    pingMs: Map<String, Int?>?,
    isMeasuringPing: Boolean,
    onMeasurePing: () -> Unit
) {
    val toolTitle = stringResource(R.string.gt_tool_net_title)
    val requester = rememberRequirementRequester()
    // Private DNS is equally settable from Settings, so the reading is refreshed on open rather
    // than trusted from whenever this app last wrote it.
    LaunchedEffect(Unit) { onRefresh() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (isChanging) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.gt_dns_applying), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        when {
            status == null -> Text(
                stringResource(R.string.gt_dns_checking),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            !status.supported -> {
                Text(
                    status.unsupportedReason ?: stringResource(R.string.gt_dns_unsupported_generic),
                    fontSize = 12.sp, color = Color(0xFFEF9A9A)
                )
                // Global rule: the options stay visible but disabled, so the user sees what newer
                // phones offer instead of nothing. Disabled tiles cannot be tapped.
                Spacer(modifier = Modifier.height(8.dp))
                DnsModeControls(
                    mode = null,
                    enabled = false,
                    onSetAutomatic = onSetAutomatic,
                    onDisable = onDisable
                )
                DnsProviderGrid(
                    selectedHostname = null,
                    selectedMode = null,
                    enabled = false,
                    pingMs = null,
                    onApplyProvider = onApplyProvider
                )
            }
            else -> {
                // A mode that could not be read is the one thing here that needs attention: the
                // tiles would otherwise all look unselected with no explanation.
                if (status.mode == null) {
                    Text(
                        stringResource(
                            R.string.gt_dns_unreadable_mode,
                            status.rawMode ?: stringResource(R.string.gt_dns_could_not_read)
                        ),
                        fontSize = 12.sp,
                        color = Color(0xFFFFB74D)
                    )
                }
                if (status.vpnActive) {
                    Text(
                        stringResource(R.string.gt_dns_vpn_note),
                        fontSize = 11.sp, color = Color(0xFFFFB74D)
                    )
                }
                if (!status.canWrite) {
                    // Actionable: the same live gate every other tool uses, so the missing
                    // Root/Shizuku grant (or the ADB hint) is one tap away.
                    RequirementNoticeAction(
                        text = stringResource(R.string.gt_dns_need),
                        actionLabel = stringResource(R.string.core_grant)
                    ) {
                        requester.request(
                            listOf(FeatureRequirement.RootOrShizukuOrWriteSecureSettings),
                            toolTitle
                        ) { onRefresh() }
                    }
                }

                val writable = status.canWrite && !isChanging
                // Modes first: Off and Automatic are not brands, so they are two small controls
                // above the grid rather than tiles competing with the providers for attention.
                DnsModeControls(
                    mode = status.mode,
                    enabled = writable,
                    onSetAutomatic = onSetAutomatic,
                    onDisable = onDisable
                )
                DnsProviderGrid(
                    selectedHostname = status.hostname,
                    selectedMode = status.mode,
                    enabled = writable,
                    pingMs = pingMs,
                    onApplyProvider = onApplyProvider
                )
                // The network's own resolvers, when the platform reports them. One compact row;
                // it is the only place the current network's DNS is stated, and it says nothing
                // about the provider choice the tiles already show.
                if (status.reportedServers.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.gt_dns_network_dns,
                            status.reportedServers.joinToString()
                        ),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                CatsmokerOutlinedButton(
                    onClick = onMeasurePing,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isMeasuringPing && !isChanging
                ) {
                    if (isMeasuringPing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.gt_dns_ping_measure), fontSize = 12.sp)
                    }
                }
            }
        }
    }
    // Hosted here, next to the notice that opens it: the card owns its own grant flow.
    RequirementDialog(requester = requester)
}

/**
 * Off and Automatic, as one compact segmented row.
 *
 * They are configuration modes, not providers: giving them a full branded tile made a mode look
 * like a company, and they carried a badge with an invented letter. Two small chips above the grid
 * say the same thing in a fraction of the space.
 */
@Composable
private fun DnsModeControls(
    mode: DnsFeature.Mode?,
    enabled: Boolean,
    onSetAutomatic: () -> Unit,
    onDisable: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = mode == DnsFeature.Mode.OFF,
            onClick = onDisable,
            enabled = enabled,
            label = { Text(stringResource(R.string.gt_dns_off), fontSize = 11.sp) },
            leadingIcon = {
                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(14.dp))
            }
        )
        FilterChip(
            selected = mode == DnsFeature.Mode.AUTOMATIC,
            onClick = onSetAutomatic,
            enabled = enabled,
            label = { Text(stringResource(R.string.gt_dns_auto), fontSize = 11.sp) },
            leadingIcon = {
                Icon(Icons.Default.Autorenew, contentDescription = null, modifier = Modifier.size(14.dp))
            }
        )
    }
}

/**
 * The provider grid: the vendor's own mark, its name, and its measured round-trip.
 *
 * Equally sized cells that fill the row they are on — the previous version used a fixed 104 dp
 * width inside a wrapping FlowRow, which left a dead strip on the right of a phone. The column
 * count follows the window so a tablet or DeX window shows one balanced row instead of two.
 *
 * The latency slot is reserved on every tile whether or not a measurement exists, so a result
 * arriving does not change the tile's height.
 */
@Composable
internal fun DnsProviderGrid(
    selectedHostname: String?,
    selectedMode: DnsFeature.Mode?,
    enabled: Boolean,
    pingMs: Map<String, Int?>?,
    onApplyProvider: (DnsFeature.Provider) -> Unit
) {
    // Window size, not the display's: a split-screen or freeform window is what the grid lives in.
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp().value }
    // Four real providers; two columns on a phone keeps each cell wide enough for a wordmark and
    // "Cloudflare", and one column count everywhere means no second grid implementation.
    val columns = if (width >= 600) 4 else 2
    DnsFeature.PROVIDERS.chunked(columns).forEach { row ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            row.forEach { provider ->
                DnsProviderTile(
                    provider = provider,
                    selected = selectedMode == DnsFeature.Mode.PROVIDER &&
                        selectedHostname == provider.hostname,
                    enabled = enabled,
                    latencyMs = pingMs?.get(provider.id),
                    measured = pingMs != null,
                    onClick = { onApplyProvider(provider) },
                    modifier = Modifier.weight(1f)
                )
            }
            // Keep the trailing row's cells the same width as the full rows.
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * The square every provider logo is drawn into.
 *
 * The drawables are built for exactly this box: each is 30 dp square and sized so its artwork
 * covers the same ink area. Changing the number without regenerating them re-introduces the size
 * mismatch the normalised canvases exist to remove.
 */
private val DnsLogoBox = 30.dp

@Composable
private fun DnsProviderTile(
    provider: DnsFeature.Provider,
    selected: Boolean,
    enabled: Boolean,
    latencyMs: Int?,
    measured: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(provider.tint)
    val border = if (selected) accent else MaterialTheme.colorScheme.outlineVariant
    val container = if (selected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(12.dp))
            // selectable, not clickable: the outline is also what a screen reader announces.
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .semantics { this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // One band, one box, one size for every provider. The drawables are pre-normalised: each is a
        // 30 dp square canvas whose artwork covers the same ink area as the other three and is
        // centred in it, so a wordmark and a square mark read as equals instead of one dominating.
        // Same box for all four also means the baselines below line up without per-logo nudging.
        Box(modifier = Modifier.height(DnsLogoBox).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(provider.logoRes),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(DnsLogoBox)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = provider.label,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
        // Reserved line: a measurement filling in must not move the grid.
        Text(
            text = when {
                !measured -> " "
                latencyMs == null -> stringResource(R.string.gt_dns_ping_none)
                else -> stringResource(R.string.gt_dns_latency, latencyMs)
            },
            fontSize = 10.sp,
            maxLines = 1,
            color = if (latencyMs == null && measured) Color(0xFFFFB74D)
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Localized DNS mode name. The enum itself keeps the `Settings.Global` values (never translated),
 * so the mapping lives here at the call site inside the composable.
 */
@Composable
internal fun dnsModeLabel(mode: DnsFeature.Mode): String = stringResource(
    when (mode) {
        DnsFeature.Mode.OFF -> R.string.gt_dns_off
        DnsFeature.Mode.AUTOMATIC -> R.string.gt_dns_auto
        DnsFeature.Mode.PROVIDER -> R.string.gt_dns_mode_provider
    }
)
