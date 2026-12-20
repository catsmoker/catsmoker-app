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
import com.catsmoker.app.screens.gaming.GameInfo
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.screens.gaming.components.RequirementNotice
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.rememberRequirementRequester
import com.catsmoker.app.screens.gaming.network.BackgroundDataRestrictor
import com.catsmoker.app.screens.gaming.network.BackgroundNetworkControls
import java.io.File

/**
 * Two independent ways to stop other apps using the network on the full build;
 * Play ships only the Data Saver half.
 *
 * They are separate switches because they are separate mechanisms with separate requirements, and
 * either alone is a sensible choice:
 * - **App block (local VPN)** works on any network and needs no root, but only one VPN can be active
 *   on the device at a time. Full build only; Play's VpnService policy rejects a non-core VPN.
 * - **Data Saver** is Android's own policy, needs root or Shizuku, and only applies to metered
 *   networks — but it costs nothing and leaves the VPN slot free.
 *
 * Turning both on is allowed and is the strongest setting. Nothing here forces a choice between them.
 *
 * Everything shown is read from the device: [BackgroundDataRestrictor.Status] carries nulls for
 * anything that could not be read, and those render as an explicit unavailable line rather than a
 * default that would look like a reading. Distribution-specific controls are supplied by the
 * selected flavor, not hidden shared implementations.
 */
@Composable
fun BackgroundDataContent(
    status: BackgroundDataRestrictor.Status?,
    engaged: Boolean,
    isChanging: Boolean,
    hasPrivilege: Boolean,
    games: List<GameInfo>,
    onSetDataSaver: (Boolean) -> Unit,
    /** Re-reads the switch state after the privilege grant lands. */
    onRefresh: () -> Unit = {}
) {
    // Hoisted out of the lambda: LocalContext is not configuration-aware, so a language or theme
    // change mid-composition would otherwise hand the dialog a stale title.
    val toolTitle = stringResource(R.string.gt_tool_net_title)
    // The switch stays disabled without privilege, so the notice beside it carries the grant:
    // tapping Grant opens the Root/Shizuku request instead of leaving a dead row.
    val requester = rememberRequirementRequester()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BackgroundNetworkControls(games)
        NetworkBlockSwitch(
            title = stringResource(R.string.gt_net_ds_title),
            subtitle = stringResource(R.string.gt_net_ds_sub),
            checked = status?.dataSaverOn == true,
            enabled = hasPrivilege && !isChanging,
            busy = isChanging,
            onCheckedChange = onSetDataSaver
        )
        if (!hasPrivilege) {
            RequirementNoticeAction(
                text = stringResource(R.string.gt_net_ds_need),
                actionLabel = stringResource(R.string.core_grant)
            ) {
                requester.request(
                    listOf(FeatureRequirement.RootOrShizuku),
                    toolTitle
                ) { onRefresh() }
            }
        }

        // One state line, then a line only when something actually needs saying. The previous
        // version printed the metered state, the per-app limitation and the full exempted-package
        // list as three more paragraphs; the first is a fact the switch above already reflects, and
        // the other two are in the card's info sheet.
        val stateLine = when {
            status == null -> stringResource(R.string.gt_net_checking)
            status.dataSaverOn == null -> stringResource(R.string.gt_net_unknown)
            status.dataSaverOn == true && status.restrictedUids.isNotEmpty() ->
                pluralStringResource(R.plurals.gt_net_ds_on_count, status.restrictedUids.size, status.restrictedUids.size)
            status.dataSaverOn == true -> stringResource(R.string.gt_net_on)
            // Off with apps still restricted is a real state, not a contradiction: the per-app
            // blacklist blocks whether or not Data Saver is on, and `disable` deliberately leaves
            // behind entries this app did not add.
            status.restrictedUids.isNotEmpty() ->
                pluralStringResource(R.plurals.gt_net_ds_off_stopped, status.restrictedUids.size, status.restrictedUids.size)
            else -> stringResource(R.string.gt_net_off)
        }
        Text(
            stateLine,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (status?.dataSaverOn == null) Color(0xFFFFB74D) else MaterialTheme.colorScheme.primary
        )
        if (engaged) {
            Text(
                stringResource(R.string.gt_net_engaged),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // Only a limitation that changes what the switch above can do is worth a line here.
        if (status != null && !status.perAppSupported && status.privileged) {
            Text(
                stringResource(R.string.gt_net_no_perapp),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    RequirementDialog(requester = requester)
}

/**
 * One labelled on/off row for [BackgroundDataContent].
 *
 * Switches use measured state: the flavor's network control and read-back Data Saver value —
 * so it never moves on tap alone. [busy] shows a spinner in place of the switch while the operation
 * is in flight, which is what stops a second tap racing the first.
 */
@Composable
internal fun NetworkBlockSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 14.sp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            LabelledSwitch(label = title, checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        }
    }
}

