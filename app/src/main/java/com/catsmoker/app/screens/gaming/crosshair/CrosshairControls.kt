package com.catsmoker.app.screens.gaming.crosshair

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.LabelledSwitch
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.CatsmokerOutlinedButton

/**
 * The crosshair card: what is equipped, the two presets, and the three ways to change it.
 *
 * Everything that customises the mark — shape, size, thickness, gap, rotation, colours, outline,
 * motion and position — lives in [CrosshairDesignerSheet]. It used to be duplicated here as well,
 * which meant the card was a second, longer copy of the editor and the two could disagree about what
 * "size" meant. The card now answers one question ("what am I aiming with?") and hands the rest to
 * the one surface that owns it.
 *
 * The only extra control kept here is the exit from move mode: while move mode is on the overlay is
 * taking taps, so the card must never be the reason a user cannot get out of it.
 */
@Composable
internal fun CrosshairCardContent(
    isRunning: Boolean,
    isMoveMode: Boolean,
    isOffCentre: Boolean,
    onSetMoveMode: (Boolean) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenDesigner: () -> Unit,
    onImportClick: () -> Unit,
    viewModel: CrosshairStyleViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.gt_crosshair_preset_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            // Which slot is live, in one character: the chips below show it too, but the label row
            // is what remains readable when the chips are compressed on a narrow screen.
            Text(
                if (state.secondaryActive) "B" else "A",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(6.dp))
        // A / B are the two ways to choose a preset by name. The one-tap Swap that used to sit beside
        // them is gone: it did exactly what tapping the other chip does, and it sat between the
        // presets and the actions as a third, unexplained control.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PresetChip(
                label = stringResource(R.string.gt_crosshair_preset_a),
                selected = !state.secondaryActive,
                onClick = { viewModel.switchPreset(secondary = false) }
            )
            PresetChip(
                label = stringResource(R.string.gt_crosshair_preset_b),
                selected = state.secondaryActive,
                onClick = { viewModel.switchPreset(secondary = true) }
            )
        }

        Spacer(Modifier.height(14.dp))
        // Equal weights, one shared outlined style, and a fixed height. The three labels used to
        // compete for width and wrap ("Crosshair Library" broke into two lines inside a third of a
        // phone), and Design was the only filled button — which read as "this is the button" rather
        // than as one of three equal entries. "Library" and "Import" say the same thing in the space
        // they are given, and the design entry keeps its full name because that is the one the user
        // has to find.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CatsmokerOutlinedButton(
                onClick = onOpenLibrary,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
            ) {
                // Autosizing is not available for AppCompat text in a Compose button, so the label is
                // kept to one short word and allowed to scale down one step instead of wrapping.
                Text(
                    stringResource(R.string.gt_crosshair_library_short),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
            CatsmokerOutlinedButton(
                onClick = onImportClick,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
            ) {
                Text(
                    stringResource(R.string.gt_crosshair_import),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
            CatsmokerOutlinedButton(
                onClick = onOpenDesigner,
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.weight(1f).height(BUTTON_HEIGHT)
            ) {
                Text(
                    stringResource(R.string.gt_crosshair_designer),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }

        // Only while it matters: move mode takes the game's taps, so the way out is on the card the
        // user just came from. With move mode off this row is not drawn at all.
        if (isMoveMode) {
            Spacer(Modifier.height(10.dp))
            CatsmokerButton(
                onClick = { onSetMoveMode(false) },
                modifier = Modifier.fillMaxWidth().height(BUTTON_HEIGHT)
            ) {
                Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.gt_crosshair_done), maxLines = 1)
            }
        } else if (isRunning && isOffCentre) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.gt_crosshair_recenter_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(12.dp))
        val toolbox = stringResource(R.string.gt_crosshair_toolbox)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(toolbox, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.gt_crosshair_toolbox_sub),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LabelledSwitch(
                label = toolbox,
                checked = state.toolboxEnabled,
                onCheckedChange = viewModel::setToolboxEnabled
            )
        }
    }
}

@Composable
internal fun PresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Neutral mid-dark preview surface: white and black marks both stay visible on it. */
internal val GalleryBackdrop = androidx.compose.ui.graphics.Color(0xFF2B2D31)

/** Tall enough for a 44 dp touch target at any font scale the system allows. */
private val BUTTON_HEIGHT = 44.dp
