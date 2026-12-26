package com.catsmoker.app.screens.gaming.crosshair

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import com.catsmoker.app.ui.components.BlurredDropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.NoticeTone
import com.catsmoker.app.ui.components.ScreenScaffold
import com.catsmoker.app.ui.components.SectionCard

/**
 * The crosshair gallery: every bundled design, the user's imported images, and the designs they saved.
 *
 * All of it is local. The collection used to be paged in from the project's GitHub repository, which
 * made a cosmetic gallery the one screen in Gaming Tools that needed a network and a catalog parse to
 * show anything at all; the designs now ship in the APK, so the grid renders from `assets/crosshair/`
 * with no loading state, no retry button, and no way for the gallery to receive content that was not
 * compiled into this build.
 *
 * Selecting a design applies it immediately to the live overlay as well as to the saved style — the
 * preview and the overlay read the same store, so there is nothing to "confirm".
 */
@Composable
fun CrosshairLibraryRoute(
    onBack: () -> Unit,
    viewModel: CrosshairStyleViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var showDesigner by remember { mutableStateOf(false) }

    // The gallery is a wall of previews of the mark the overlay is drawing, so the live one is held
    // off the screen for exactly as long as this destination is composed. DisposableEffect covers the
    // app-bar back arrow and Android Back alike (both leave the composition), and it never touches
    // the user's own hide/show setting — a crosshair that was off stays off, and one that was on comes
    // back when the grid goes away.
    DisposableEffect(Unit) {
        viewModel.suppressMarkForLibrary()
        onDispose { viewModel.releaseMarkSuppression() }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.importImage(uri)
    }

    ScreenScaffold(
        title = stringResource(R.string.gt_crosshair_library),
        subtitle = stringResource(R.string.gt_crosshair_library_sub),
        onBack = onBack
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            FeaturePurposeNotice(R.string.notice_crosshair, NoticeTone.Limitation)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(
                    onClick = { showDesigner = true },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.gt_crosshair_designer)) }
                androidx.compose.material3.OutlinedButton(
                    onClick = { importer.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.gt_crosshair_import)) }
            }
            if (state.importInProgress) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.gt_crosshair_import_working),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            state.importError?.let { error ->
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { viewModel.dismissImportError() }
                )
            }

            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(GALLERY_COLUMNS),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.designs.isNotEmpty()) {
                    item(span = { GridItemSpan(GALLERY_COLUMNS) }) {
                        SectionHeader(stringResource(R.string.gt_crosshair_my_designs))
                    }
                    items(state.designs, key = { it.id }) { preset ->
                        GalleryTile(
                            style = preset.style,
                            selected = state.style.assetId == null && state.style.design == preset.style.design &&
                                state.style.size == preset.style.size,
                            label = preset.name.ifBlank { stringResource(R.string.gt_crosshair_design_default_name) },
                            onClick = { viewModel.loadDesign(preset) }
                        )
                    }
                }
                if (state.imported.isNotEmpty()) {
                    item(span = { GridItemSpan(GALLERY_COLUMNS) }) {
                        SectionHeader(stringResource(R.string.gt_crosshair_my_images))
                    }
                    items(state.imported, key = { it }) { id ->
                        GalleryTile(
                            style = CrosshairStyle(assetId = id),
                            selected = state.style.assetId == id,
                            label = null,
                            onClick = { viewModel.select(id) },
                            onDelete = { viewModel.deleteImport(id) }
                        )
                    }                }
                item(span = { GridItemSpan(GALLERY_COLUMNS) }) {
                    SectionHeader(stringResource(R.string.gt_crosshair_bundled))
                }
                items(state.bundledIds, key = { it }) { id ->
                    GalleryTile(
                        style = CrosshairStyle(assetId = id),
                        selected = state.style.assetId == id,
                        label = null,
                        onClick = { viewModel.select(id) }
                    )
                }
            }
        }
    }

    if (showDesigner) {
        CrosshairDesignerSheet(
            onDismiss = { showDesigner = false },
            viewModel = viewModel
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    )
}

/**
 * One gallery cell.
 *
 * The tile draws the design through [CrosshairPreview], i.e. the overlay's own painter, rather than
 * showing the source PNG: a bundled 2375 px scope and a 512 px import then appear at the same size and
 * with the same treatment, which is what the user is actually choosing between.
 *
 * ## Tap selects, long press acts
 *
 * A tap equips the design — the only thing a gallery tile should do by default. Anything destructive
 * is behind a long press, which opens the same kind of small menu the game library uses, so an image
 * can no longer be deleted by mistaking a tile for a button. That matters more here than in the game
 * list: deleting an imported image cannot be undone (the original file in shared storage is the
 * user's, and this app only removes the copy it made).
 */
@Composable
private fun GalleryTile(
    style: CrosshairStyle,
    selected: Boolean,
    label: String?,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    var menuOpen by remember { mutableStateOf(false) }
    val deleteLabel = stringResource(R.string.gt_crosshair_delete)
    val actionsLabel = stringResource(R.string.gt_crosshair_tile_actions)
    Column {
        Box {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    // A fixed dark backdrop, not the theme surface: most designs are drawn in white, and a
                    // white mark on a light tile is invisible — the gallery would look empty on a light
                    // theme while the same design reads perfectly over a game.
                    .background(GALLERY_BACKDROP)
                    .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(12.dp))
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.gt_crosshair_use),
                        onClick = onClick,
                        onLongClickLabel = if (onDelete != null) actionsLabel else null,
                        onLongClick = if (onDelete != null) {
                            { menuOpen = true }
                        } else {
                            null
                        },
                        hapticFeedbackEnabled = true
                    )
                    .semantics(mergeDescendants = true) {
                        if (onDelete != null) {
                            customActions = listOf(
                                CustomAccessibilityAction(deleteLabel) { onDelete(); true }
                            )
                        }
                    }
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                CrosshairPreview(
                    style = style.copy(size = PREVIEW_SIZE),
                    modifier = Modifier.size(PREVIEW_SIZE.dp),
                    animated = false
                )
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = stringResource(R.string.gt_crosshair_selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(16.dp)
                    )
                }
            }
            if (onDelete != null) {
                BlurredDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(deleteLabel) },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        }
                    )
                }
            }
        }
        if (label != null) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** Four columns on a phone: 153 designs scroll past in about forty rows instead of ninety. */
private const val GALLERY_COLUMNS = 4

/** Gallery marks are drawn at one size so the grid reads as a palette, not a size comparison. */
private const val PREVIEW_SIZE = 40

/** Neutral mid-dark tile: white designs and black designs both stay visible against it. */
private val GALLERY_BACKDROP = Color(0xFF2B2D31)
