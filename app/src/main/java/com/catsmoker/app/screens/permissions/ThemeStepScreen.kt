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
import com.catsmoker.app.screens.permissions.ThemeModeCards

/**
 * Step one: theme selection.
 *
 * showBack is true because the user can return to the language step.
 * DYNAMIC mode is disabled (0.45f alpha) on devices below Android 12.
 */
@Composable
fun ThemeStepScreen(
    themeMode: AppearanceStore.ThemeMode,
    onThemeChange: (AppearanceStore.ThemeMode) -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit = {},
) {
    OnboardingScaffold(
        step = 1,
        showBack = true,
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
                OnboardingSectionHeader(index = "01", label = stringResource(R.string.sys_theme_title))
                Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
                ThemeModeCards(
                    selected = themeMode,
                    onSelect = onThemeChange,
                    compact = compact,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.onb_theme_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}