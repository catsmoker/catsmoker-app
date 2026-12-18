package com.catsmoker.app.screens.gaming.mode

import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.R

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.platform.device.DeviceCapabilities
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.FeatureAvailability
import com.catsmoker.app.ui.components.FeatureAvailabilityNote

/**
 * The standalone Fixed Performance Mode switch, with an account of what it actually does.
 *
 * The card used to say only "Locks CPU/GPU frequencies to max for consistent FPS", which is both
 * vague and slightly wrong — the vendor's power HAL picks the operating point, and on most SoCs it is
 * a *sustainable* one rather than the boost ceiling. Both answers now live behind the card's info
 * button and are written in plain words, but they still say who chooses the clocks and what the
 * switch cannot promise.
 *
 * The Android 11 requirement is checked here rather than assumed: on older builds `cmd power` has no
 * `set-fixed-performance-mode-enabled` sub-command at all, so the switch is disabled and says why
 * instead of flipping and doing nothing.
 */
@Composable
fun FixedPerformanceModeCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    /**
     * True while Gaming Mode holds this same switch itself (F1/F5). The switch stays
     * usable — this is the standalone control — but the row says who else drives it
     * so two "performance mode" switches stop looking like rivals.
     */
    isGamingModeActive: Boolean = false,
    hasPrivilege: Boolean = true
) {
    val supported = DeviceCapabilities.detect(
        DeviceCapabilities.DeviceInfo(sdkInt = Build.VERSION.SDK_INT)
    ).supportsFixedPerformanceMode

    val availability = when {
        !supported -> FeatureAvailability.Unsupported
        !hasPrivilege -> FeatureAvailability.PermissionRequired
        else -> FeatureAvailability.Available
    }
    SectionCard(availability = availability) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Red.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Speed,
                        null,
                        tint = Color.Red,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.gt_fp_title),
                        fontWeight = FontWeight.Bold,
                        color = if (supported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 15.sp
                    )
                    Text(
                        text = stringResource(R.string.gt_fp_sub),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                    FeatureAvailabilityNote(availability)
                }

                InfoButton(InfoTopics.fixedPerformance, enabled = supported)

                LabelledSwitch(
                    label = stringResource(R.string.gt_fp_title),
                    checked = enabled && supported,
                    onCheckedChange = onToggle,
                    enabled = supported && hasPrivilege,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Red,
                        checkedTrackColor = Color.Red.copy(alpha = 0.3f)
                    )
                )
            }

            if (isGamingModeActive && supported) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFFFB300).copy(alpha = 0.12f))
                        .padding(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.gt_managed_by_gaming_mode),
                        color = Color(0xFF8D6E00),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            if (availability == FeatureAvailability.PermissionRequired) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.gt_needs_root_shizuku_change),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}
