package com.catsmoker.app.screens.gaming

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import com.catsmoker.app.ui.components.BlurredModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.core.graphics.drawable.toBitmap
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.InfoTopic
import java.util.Locale

/**
 * The persistent active-profile selector.
 *
 * This replaced the inline "Your Games" grid. The collection used to sit at the top of the Profiles
 * tab, so a large library pushed every optimization card below the fold — and the same collection
 * was the only way to change which profile the other six tabs were editing.
 *
 * The selector is one row pinned above the tab content, so context is visible from every tab. Tap
 * opens [GamePickerSheet]; nothing else in the workspace repeats the profile's name.
 */
@Composable
fun GamingProfileSelector(
    game: GameInfo?,
    packageName: String?,
    help: InfoTopic,
    onOpen: () -> Unit
) {
    val name = game?.appName ?: packageName ?: stringResource(R.string.gt_context_global)
    val icon = game?.let { remember(it.packageName, it.icon) { it.icon.toBitmap().asImageBitmap() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(
                    if (game == null) R.string.gt_profile_caption_global
                    else R.string.gt_profile_caption_game
                ),
                fontSize = 10.sp,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        InfoButton(topic = help, compact = true)
        Icon(
            imageVector = Icons.Default.UnfoldMore,
            contentDescription = stringResource(R.string.gt_profile_picker_open),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * The game picker: a modal sheet over the workspace, opened by an explicit tap.
 *
 * It is a sheet rather than an inline grid because the collection is navigation state, not a
 * feature card — and because a sheet can grow to nearly full height on its own without pushing the
 * optimization cards anywhere. Search filters in place; the grid scrolls independently.
 *
 * Selecting a game only selects its profile. Launch and pre-compile stay behind the tile's own
 * menu ([GameLibraryTile]), so choosing a profile can never start a game or a compile.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamePickerSheet(
    games: List<GameInfo>,
    selectedPkg: String?,
    optimizingPkg: String?,
    onSelect: (String?) -> Unit,
    onAddGame: () -> Unit,
    onLaunchGame: (String) -> Unit,
    onRemoveGame: (String) -> Unit,
    onOptimizeGame: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }
    var openMenuPkg by rememberSaveable { mutableStateOf<String?>(null) }
    val width = LocalConfiguration.current.screenWidthDp
    // The sheet mirrors the window instead of a phone width: a tablet or DeX window gets more
    // columns and a wider sheet, not a phone column marooned in the middle.
    val columns = when {
        width >= 1000 -> 7
        width >= 840 -> 6
        width >= 600 -> 5
        // At a large font scale a three-column title still fits; four would truncate every name.
        else -> 4
    }
    val filtered = remember(games, query) {
        if (query.isBlank()) games
        else {
            val needle = query.lowercase(Locale.ROOT)
            games.filter {
                it.appName.lowercase(Locale.ROOT).contains(needle) ||
                    it.packageName.lowercase(Locale.ROOT).contains(needle)
            }
        }
    }
    BlurredModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = if (width >= 840) 720.dp else 640.dp,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Bounded, so the grid inside can scroll on its own: a lazy grid inside an
                // unbounded sheet column would be measured with infinite height.
                .fillMaxHeight(0.9f)
                .padding(horizontal = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.gt_section_your_library),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onAddGame) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.core_desc_add),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (games.isNotEmpty()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.gt_library_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }
            GlobalProfileRow(
                selected = selectedPkg == null,
                onSelect = {
                    onSelect(null)
                    onDismiss()
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(6.dp))
            when {
                games.isEmpty() -> EmptyLibrary(onAddGame)
                filtered.isEmpty() -> Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.gt_library_no_match),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.packageName }) { game ->
                        GameLibraryTile(
                            game = game,
                            isSelected = selectedPkg == game.packageName,
                            onSelect = {
                                openMenuPkg = null
                                onSelect(game.packageName)
                                onDismiss()
                            },
                            isMenuOpen = openMenuPkg == game.packageName,
                            onOpenMenu = { openMenuPkg = game.packageName },
                            onDismissMenu = { openMenuPkg = null },
                            onLaunch = onLaunchGame,
                            onRemove = onRemoveGame,
                            onOptimize = onOptimizeGame,
                            isOptimizing = optimizingPkg == game.packageName,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/** The Global profile, as the first row of the picker rather than a separate control. */
@Composable
private fun GlobalProfileRow(selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 10.dp)
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Public,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.gt_context_global),
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.gt_profile_caption_global),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun EmptyLibrary(onAddGame: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.gt_no_games_detected),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onAddGame) {
            Text(stringResource(R.string.gt_profile_picker_add))
        }
    }
}
