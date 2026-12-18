package com.catsmoker.app.screens.permissions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.catsmoker.app.R
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.screens.permissions.OnboardingFooterButton
import com.catsmoker.app.screens.permissions.OnboardingScaffold
import com.catsmoker.app.screens.permissions.OnboardingSectionHeader
import com.catsmoker.app.ui.components.LanguageSelectList

/**
 * Step zero: language selection.
 *
 * Selecting a language applies the locale immediately and restarts the process,
 * so the user sees their choice before tapping Continue to advance to the theme.
 * showBack is false because this is the first step in the onboarding flow.
 */
@Composable
fun LanguageStepScreen(
    languageTag: String,
    onLanguageChange: (String) -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit = {},
) {
    OnboardingScaffold(
        step = 0,
        showBack = false,
        onBack = onBack,
        title = stringResource(R.string.sys_first_run_title),
        subtitle = stringResource(R.string.sys_first_run_subtitle),
        hideSubtitleWhenCompact = true,
        footer = {
            OnboardingFooterButton(
                label = stringResource(R.string.sys_continue),
                onClick = onContinue
            )
        }
    ) { compact ->
        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f)) {
                OnboardingSectionHeader(index = "01", label = stringResource(R.string.sys_language_title))
                Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
                LanguageSelectList(
                    selectedTag = languageTag,
                    onSelect = onLanguageChange,
                    compact = compact
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.onb_language_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}