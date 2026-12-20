package com.catsmoker.app.screens.gaming.audio

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.R
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.screens.gaming.components.ExpandableToolCard
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.FeatureAvailability
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon

/**
 * The Bluetooth device manager card: connected-headset identity, the live codec readout,
 * the codec switcher with per-codec availability reasons, and the reported battery level.
 *
 * Honesty rules baked into the rendering: every reading is optional, so a missing value
 * renders "not reported"/"not readable" and never a placeholder; the codec switch only
 * reports Confirmed after the re-read active codec matches; and codec rows keep their three
 * distinct sources apart (active, headset-selectable, phone-local) instead of merging them.
 */
@Composable
@SuppressLint("InlinedApi") // BLUETOOTH_CONNECT is a String constant; the OS rejects it below 31.
internal fun BluetoothDeviceCard(
    bluetooth: BluetoothState,
    hasPrivilege: Boolean,
    onRequestPrivilege: () -> Unit,
    onSwitch: (String) -> Unit,
    onRefresh: () -> Unit
) {
    // Configuration-aware resources: LocalContext is not, and a language switch mid-session
    // would otherwise hand the dialog a title from the previous configuration.
    val resources = androidx.compose.ui.platform.LocalResources.current
    // Route the grant through the same live gate/dialog as every other tool: the permission is
    // re-probed on ON_RESUME, and the stale flag from before a revocation cannot unlock the card.
    val requester = rememberRequirementRequester()

    val info = bluetooth.codec
    val icon = if (info != null) selectBluetoothIcon(info) else Icons.Filled.Bluetooth

    ExpandableToolCard(
        title = stringResource(R.string.gt_audio_bt_title),
        subtitle = stringResource(R.string.gt_audio_bt_subtitle),
        icon = icon,
        availability = if (!bluetooth.hasPermission) {
            FeatureAvailability.PermissionRequired
        } else {
            FeatureAvailability.Available
        }
    ) {
        BluetoothDeviceContent(
            bluetooth = bluetooth,
            hasPrivilege = hasPrivilege,
            onSwitch = onSwitch,
            onRefresh = onRefresh,
            onRequestPrivilege = onRequestPrivilege,
            onRequestPermission = {
                requester.request(
                    listOf(FeatureRequirement.Android(AppPermission.BLUETOOTH)),
                    resources.getString(R.string.gt_audio_bt_title)
                ) { onRefresh() }
            }
        )
    }
    RequirementDialog(requester = requester)
}

private fun selectBluetoothIcon(info: BluetoothCodecInfo): ImageVector {
    val major = info.deviceMajorClass ?: return Icons.Filled.Bluetooth
    val minor = info.deviceMinorClass ?: 0
    
    return when (major) {
        0x04 -> when (minor) { // Audio/Video
            0x01, 0x02 -> Icons.Filled.Hearing // Headset, Handsfree
            0x04 -> Icons.Filled.Speaker // Loudspeaker
            0x05 -> Icons.Filled.Headphones
            0x06 -> Icons.Filled.Audiotrack // Portable Audio
            0x07 -> Icons.Filled.DirectionsCar // Car Audio
            0x0D, 0x0E -> Icons.Filled.Tv // Video Monitor, Display
            0x10 -> Icons.Filled.Gamepad // Gaming/Toy
            else -> Icons.Filled.SpeakerGroup
        }
        0x02 -> Icons.Filled.Smartphone // Phone
        0x01 -> Icons.Filled.Computer // Computer
        0x07 -> Icons.Filled.Watch // Wearable
        else -> Icons.Filled.Bluetooth
    }
}

private fun detectBrand(name: String?): String? {
    if (name.isNullOrBlank()) return null
    val upper = name.uppercase()
    return when {
        upper.contains("SONY") -> "Sony"
        upper.contains("BOSE") -> "Bose"
        upper.contains("APPLE") || upper.contains("AIRPODS") -> "Apple"
        upper.contains("SAMSUNG") || upper.contains("GALAXY BUDS") -> "Samsung"
        upper.contains("GOOGLE") || upper.contains("PIXEL BUDS") -> "Google"
        upper.contains("SENNHEISER") -> "Sennheiser"
        upper.contains("JBL") -> "JBL"
        upper.contains("JABRA") -> "Jabra"
        upper.contains("ANKER") || upper.contains("SOUNDCORE") -> "Soundcore"
        upper.contains("BEATS") -> "Beats"
        upper.contains("AUDIO-TECHNICA") || upper.contains("ATH-") -> "Audio-Technica"
        upper.contains("NOTHING") -> "Nothing"
        upper.contains("XIAOMI") || upper.contains("REDMI") -> "Xiaomi"
        upper.contains("HUAWEI") -> "Huawei"
        upper.contains("ONEPLUS") -> "OnePlus"
        upper.contains("REALME") -> "Realme"
        upper.contains("MARSHALL") -> "Marshall"
        upper.contains("SHURE") -> "Shure"
        upper.contains("B&O") || upper.contains("BANG & OLUFSEN") -> "B&O"
        upper.contains("SKULLCANDY") -> "Skullcandy"
        upper.contains("PHILIPS") -> "Philips"
        upper.contains("CREATIVE") -> "Creative"
        upper.contains("LOGITECH") -> "Logitech"
        upper.contains("RAZER") -> "Razer"
        upper.contains("STEELSERIES") -> "SteelSeries"
        upper.contains("CORSAIR") -> "Corsair"
        upper.contains("HYPERX") -> "HyperX"
        else -> null
    }
}

@Composable
private fun BluetoothDeviceContent(
    bluetooth: BluetoothState,
    hasPrivilege: Boolean,
    onSwitch: (String) -> Unit,
    onRefresh: () -> Unit,
    onRequestPrivilege: () -> Unit,
    onRequestPermission: () -> Unit
) {
    val bodyStyle = MaterialTheme.typography.bodySmall
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val info = bluetooth.codec
    val tnumStyle = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    val tnumStyleSmall = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    var showCodecs by remember { mutableStateOf(false) }
    
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            !bluetooth.hasPermission -> {
                Text(stringResource(R.string.gt_audio_bt_needs_permission))
                TextButton(onClick = onRequestPermission) {
                    Text(stringResource(R.string.gt_audio_bt_grant))
                }
                // The codec itself still needs the privileged channel even once the runtime
                // permission is granted, so offer that request here too rather than waiting
                // for the user to discover the codec is unreadable afterwards.
                if (!hasPrivilege) {
                    TextButton(onClick = onRequestPrivilege) {
                        Text(stringResource(R.string.core_grant))
                    }
                }
            }
            bluetooth.adapterEnabled == false -> {
                Text(stringResource(R.string.gt_audio_bt_off))
            }
            info == null -> {
                // Without privilege the codec rows are unreadable by design (the readout needs
                // hidden A2DP APIs through the privileged service); name the missing door
                // instead of a generic error.
                if (hasPrivilege) {
                    Text(stringResource(R.string.gt_audio_bt_no_read))
                } else {
                    RequirementNoticeAction(
                        text = stringResource(R.string.gt_audio_bt_needs_privilege),
                        actionLabel = stringResource(R.string.core_grant),
                        onAction = onRequestPrivilege
                    )
                }
            }
            else -> {
                // Device identity header with squircle icon
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Squircle icon badge for Bluetooth type
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(40.dp * 0.32f))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = selectBluetoothIcon(info),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp * 0.5f)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                info.deviceName ?: stringResource(R.string.gt_audio_bt_no_read),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            // The brand chip adds information only when the device name does
                            // not already contain the brand ("soundcore P20i" + "Soundcore").
                            detectBrand(info.deviceName)?.takeIf { brand ->
                                info.deviceName?.contains(brand, ignoreCase = true) == false
                            }?.let { brand ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.padding(bottom = 1.dp)
                                ) {
                                    Text(
                                        brand,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            info.deviceTypeLabel?.let { label ->
                                Text(
                                    label,
                                    style = bodyStyle, color = mutedColor
                                )
                                Text("·", style = bodyStyle, color = mutedColor)
                            }
                            info.deviceAddress?.let {
                                Text(
                                    it,
                                    style = bodyStyle, color = mutedColor
                                )
                            }
                        }
                    }
                }
                
                // Active codec status pill
                info.activeCodec?.let { codec ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            stringResource(R.string.gt_audio_bt_active_codec, codec),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                
                // Technical readouts with tnum
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    info.sampleRate?.let { rate ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.gt_audio_bt_sample_rate_label), style = bodyStyle, color = mutedColor)
                            Text(
                                formatSampleRate(rate),
                                style = tnumStyleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    info.bitsPerSample?.let { bits ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.gt_audio_bt_bit_depth_label), style = bodyStyle, color = mutedColor)
                            Text(
                                "${bits}-bit",
                                style = tnumStyleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    info.channelMode?.let { mode ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.gt_audio_bt_channel_mode_label), style = bodyStyle, color = mutedColor)
                            Text(
                                mode,
                                style = bodyStyle,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.gt_audio_bt_battery_label), style = bodyStyle, color = mutedColor)
                        if (bluetooth.battery != null) {
                            Text(
                                "${bluetooth.battery}%",
                                style = tnumStyleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        } else {
                            Text(
                                stringResource(R.string.gt_audio_bt_battery_unreported),
                                style = bodyStyle,
                                color = mutedColor
                            )
                        }
                    }
                }
                
                // Collapsible codecs section
                val codecs = (info.selectableCodecs + info.localCodecs)
                    .distinctBy { it.lowercase() }
                val hasSelectable = codecs.any { codecOfferState(it, info) == CodecOfferState.SELECTABLE }
                
                val codecChevronAngle by animateFloatAsState(
                    targetValue = if (showCodecs) 180f else 0f,
                    animationSpec = tween(durationMillis = 220),
                    label = "codecChevron"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = codecs.isNotEmpty()) { showCodecs = !showCodecs }
                        .minimumInteractiveComponentSize()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.gt_audio_bt_codecs_title),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    if (codecs.isNotEmpty()) {
                        // Standalone borderless chevron: the whole header row is the target,
                        // so no pill or outline sits around the icon.
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(28.dp)
                                .graphicsLayer { rotationZ = codecChevronAngle }
                        )
                    }
                }
                
                AnimatedVisibility(
                    visible = showCodecs,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        codecs.forEach { codec ->
                            CodecRow(
                                codec = codec,
                                info = info,
                                switching = bluetooth.switching,
                                onSwitch = onSwitch
                            )
                        }
                        if (hasSelectable) {
                            Text(
                                stringResource(R.string.gt_audio_bt_switch_warning),
                                style = bodyStyle, color = mutedColor
                            )
                        }
                    }
                }
            }
        }
        when (bluetooth.switchOutcome) {
            CodecSwitchOutcome.Confirming ->
                Text(stringResource(R.string.gt_audio_bt_switch_confirming))
            CodecSwitchOutcome.Confirmed ->
                Text(
                    stringResource(
                        R.string.gt_audio_bt_switch_confirmed,
                        bluetooth.codec?.activeCodec ?: ""
                    )
                )
            CodecSwitchOutcome.Unconfirmed ->
                Text(
                    stringResource(
                        R.string.gt_audio_bt_switch_unconfirmed,
                        bluetooth.codec?.activeCodec ?: ""
                    )
                )
            CodecSwitchOutcome.Failed ->
                Text(stringResource(R.string.gt_audio_bt_switch_failed))
            CodecSwitchOutcome.Idle -> Unit
        }
    }
}

@Composable
private fun CodecRow(
    codec: String,
    info: BluetoothCodecInfo,
    switching: Boolean,
    onSwitch: (String) -> Unit
) {
    val state = codecOfferState(codec, info)
    val reasonRes = when (state) {
        CodecOfferState.ACTIVE -> R.string.gt_audio_bt_state_active
        CodecOfferState.SELECTABLE -> R.string.gt_audio_bt_state_selectable
        CodecOfferState.NOT_SELECTABLE -> R.string.gt_audio_bt_state_not_selectable
        CodecOfferState.NOT_SUPPORTED -> R.string.gt_audio_bt_state_not_supported
    }
    val reasonColor = when (state) {
        CodecOfferState.ACTIVE -> MaterialTheme.colorScheme.primary
        CodecOfferState.SELECTABLE -> MaterialTheme.colorScheme.primary
        CodecOfferState.NOT_SELECTABLE -> MaterialTheme.colorScheme.onSurfaceVariant
        CodecOfferState.NOT_SUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }
    val showSwitch = state == CodecOfferState.SELECTABLE
    
    // Nested surface for each codec row to prevent crowding
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(codec, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(reasonRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = reasonColor
                )
            }
            if (showSwitch) {
                Button(
                    onClick = { onSwitch(codec) },
                    enabled = !switching,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(stringResource(R.string.gt_audio_bt_switch))
                }
            }
        }
    }
}

/**
 * "44100" renders as "44.1 kHz" and "48000" as "48 kHz"; anything off the 100 Hz grid stays
 * honest in Hz. Internal so the format is unit-tested rather than eyeballed on a live headset.
 */
internal fun formatSampleRate(hz: Int): String = when {
    hz <= 0 -> "$hz Hz"
    hz % 1000 == 0 -> "${hz / 1000} kHz"
    hz % 100 == 0 -> "${hz / 1000}.${(hz % 1000) / 100} kHz"
    else -> "$hz Hz"
}