package com.catsmoker.app.screens.settings.language

import com.catsmoker.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.Languages
import com.catsmoker.app.application.appearance.secondaryLabel
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.navigation.Routes
import com.catsmoker.app.ui.components.ScreenScaffold

/**
 * The language destination: one searchable, scrolling list of language standards.
 *
 * This is its own screen rather than a dialog or a grid of chips. A picker that has to show
 * every language the app ships (30 today, more later) cannot be a grid, and a dialog cannot
 * hold a search field, a "System default" row and 30 entries without pushing its own buttons
 * off a small screen. The Settings page keeps exactly one row showing the current choice and
 * navigates here.
 *
 * Ordering is the registry's: alphabetical by canonical English name, independent of the
 * current UI language, the device locale or the order the tables were authored. The selected
 * language stays at its alphabetical position and is marked in place.
 *
 * Selecting a language applies immediately (the process restarts in that language, which is
 * stated in the subtitle) and persists through [AppearanceStore].
 */
@Composable
fun LanguageRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    // Read once: any change restarts the process in the new language, so no cached copy of
    // the old label can survive on this screen.
    val current = remember { AppearanceStore.languageTag(context) }
    LanguageScreen(
        selectedTag = current,
        onSelect = { tag ->
            if (tag == current) {
                onBack()
            } else {
                // Persisted synchronously, then the process restarts: a bare recreate() would
                // leave the application context, cached ViewModel strings and running services
                // on the previous language.
                AppearanceStore.setLanguage(context, tag)
                // Land back on this screen (with Settings and the dashboard underneath) rather
                // than dropping the user on the dashboard after the process restarts.
                LocaleHelper.restartApp(context, restoreRoute = Routes.LANGUAGE)
            }
        },
        onBack = onBack
    )
}

@Composable
fun LanguageScreen(
    selectedTag: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = Languages.search(query)
    val listState = rememberLazyListState()

    ScreenScaffold(
        title = stringResource(R.string.sys_language_title),
        // Already translated everywhere: choosing a language restarts the app.
        subtitle = stringResource(R.string.onb_language_hint),
        onBack = onBack
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.sys_language_search)) },
            textStyle = MaterialTheme.typography.bodyMedium
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 8.dp)
                .selectableGroup(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (query.isBlank()) {
                item(key = "system") {
                    LanguageEntryRow(
                        endonym = stringResource(R.string.sys_lang_system),
                        secondary = null,
                        selected = selectedTag == AppearanceStore.LANGUAGE_SYSTEM,
                        onClick = { onSelect(AppearanceStore.LANGUAGE_SYSTEM) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                }
            }
            if (matches.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.sys_language_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                }
            }
            items(matches, key = { it.tag }) { language ->
                LanguageEntryRow(
                    endonym = language.endonym,
                    secondary = language.secondaryLabel(),
                    selected = selectedTag == language.tag,
                    onClick = { onSelect(language.tag) }
                )
            }
        }
    }
}

@Composable
private fun LanguageEntryRow(
    endonym: String,
    secondary: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                text = endonym,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (secondary != null) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
