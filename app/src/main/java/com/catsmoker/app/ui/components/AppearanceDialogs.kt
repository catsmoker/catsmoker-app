package com.catsmoker.app.ui.components

import com.catsmoker.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.AppLanguage
import com.catsmoker.app.application.appearance.Languages
import com.catsmoker.app.application.appearance.secondaryLabel

/**
 * Shared appearance pickers: the first-run welcome step and the Settings rows use the
 * same option rows, so a language/theme choice looks identical in both places.
 */
@Composable
fun SelectableOptionRow(
    selected: Boolean,
    label: String,
    availability: FeatureAvailability = FeatureAvailability.Available,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .featureAppearance(availability)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !availability.isIncompatible, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, enabled = !availability.isIncompatible)
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(label, color = MaterialTheme.colorScheme.onSurface)
            FeatureAvailabilityNote(availability)
        }
    }
}

@Composable
fun ThemeModeOptions(
    selected: AppearanceStore.ThemeMode,
    onSelect: (AppearanceStore.ThemeMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppearanceStore.ThemeMode.entries.forEach { mode ->
            SelectableOptionRow(
                selected = selected == mode,
                label = themeModeLabel(mode),
                availability = themeModeAvailability(mode),
                onClick = { onSelect(mode) }
            )
        }
    }
}

fun themeModeAvailability(
    mode: AppearanceStore.ThemeMode,
    supportsDynamic: Boolean = AppearanceStore.supportsDynamicColor
): FeatureAvailability =
    if (mode == AppearanceStore.ThemeMode.DYNAMIC && !supportsDynamic) {
        FeatureAvailability.Unsupported
    } else FeatureAvailability.Available

@Composable
fun themeModeLabel(mode: AppearanceStore.ThemeMode): String = when (mode) {
    AppearanceStore.ThemeMode.SYSTEM -> stringResource(R.string.sys_theme_system)
    AppearanceStore.ThemeMode.DARK -> stringResource(R.string.sys_theme_dark)
    AppearanceStore.ThemeMode.LIGHT -> stringResource(R.string.sys_theme_light)
    AppearanceStore.ThemeMode.DYNAMIC -> stringResource(R.string.sys_theme_dynamic)
}

/**
 * Native name of a shipped language — never translated, by definition. An unsupported tag
 * has no endonym: the caller shows the stored tag instead of inventing a name for it.
 */
fun languageEndonym(tag: String): String = Languages.byTag(tag)?.endonym.orEmpty()

@Composable
fun languageDisplayName(tag: String): String {
    val endonym = languageEndonym(tag)
    return endonym.ifEmpty { stringResource(R.string.sys_lang_system) }
}

/**
 * The whole language picker: "System default" first, then one row per shipped language
 * standard, with search.
 *
 * Deliberately not a country list. A language appears once, under its native name, with its
 * English name as the secondary line; the two languages that genuinely ship two standards
 * (Punjabi, Kurdish) get one row per standard, labelled with that standard. Search accepts
 * native names, English names, tags and the legacy region identifiers (`pt-BR`, `ar-EG`,
 * `zh-CN`) so anyone arriving from an older build or from their OS locale still finds the
 * consolidated entry.
 *
 * The list scrolls inside a bounded height: every shipped entry must not push the dialog's
 * buttons off screen on a small phone, and the same composable backs the onboarding step.
 *
 * One entry per row, no section headings: a language is named once, on its own row, and a
 * split language says which standard the row is in the secondary line ("Gurmukhi",
 * "Sorani"). Naming the parent language above its own entries only adds a second, competing
 * label to the list.
 */
@Composable
fun LanguageSelectList(
    selectedTag: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    maxHeight: Dp = 420.dp,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = Languages.search(query)

    Column(modifier = modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.sys_language_search)) },
            textStyle = MaterialTheme.typography.bodyMedium
        )
        LazyColumn(modifier = Modifier.heightIn(max = maxHeight)) {
            if (query.isBlank()) {
                item(key = "system") {
                    LanguageRow(
                        label = stringResource(R.string.sys_lang_system),
                        secondary = null,
                        selected = selectedTag == AppearanceStore.LANGUAGE_SYSTEM,
                        compact = compact,
                        onClick = { onSelect(AppearanceStore.LANGUAGE_SYSTEM) }
                    )
                    HorizontalDivider()
                }
            }
            if (matches.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.sys_language_search_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            }
            items(matches, key = { it.tag }) { language ->
                LanguageRow(
                    label = language.endonym,
                    secondary = language.secondaryLabel(),
                    selected = selectedTag == language.tag,
                    compact = compact,
                    onClick = { onSelect(language.tag) }
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(
    label: String,
    secondary: String?,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = if (compact) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(
                text = label,
                style = if (compact) MaterialTheme.typography.bodyMedium
                else MaterialTheme.typography.bodyLarge,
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
