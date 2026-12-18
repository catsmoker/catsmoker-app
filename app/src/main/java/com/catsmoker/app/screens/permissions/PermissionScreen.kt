package com.catsmoker.app.screens.permissions

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AndroidAccess
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.ui.theme.CatsmokerTheme

@Composable
fun PermissionRoute(onDone: () -> Unit) {
    val viewModel: PermissionViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val hasPreviousStep = uiState.isOnboarding && !uiState.isLanguageStep
    BackHandler(enabled = hasPreviousStep) { viewModel.onBack() }
    val onBack: () -> Unit = {
        if (hasPreviousStep) viewModel.onBack() else dispatcher?.onBackPressed()
    }
    // A newly picked language restarts the process — the ViewModel asks, the screen
    // obeys. The current step survives it in the committed draft. A refused root
    // request is named instead of leaving the row off with no explanation.
    val rootDeniedMessage = stringResource(R.string.core_perm_root_denied)
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                PermissionViewModel.UiEvent.RestartApp -> LocaleHelper.restartApp(context)
                PermissionViewModel.UiEvent.RootRequestFailed ->
                    Toast.makeText(context, rootDeniedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (uiState.isLanguageStep) {
        LanguageStepScreen(
            languageTag = uiState.languageTag,
            onLanguageChange = viewModel::onLanguageChanged,
            onContinue = { viewModel.onLanguageContinue() },
            onBack = onBack,
        )
    } else if (uiState.isThemeStep) {
        ThemeStepScreen(
            themeMode = uiState.themeMode,
            onThemeChange = viewModel::onThemeModeChanged,
            onContinue = { viewModel.onThemeContinue() },
            onBack = onBack,
        )
    } else if (uiState.isAgreementStep) {
        AgreementStepScreen(
            agreed = uiState.choices.agreed,
            onAgreedChange = viewModel::onAgreedChange,
            analytics = uiState.choices.analytics,
            onAnalyticsChange = viewModel::onAnalyticsChange,
            onBack = onBack,
            onContinue = { viewModel.onAgreementContinue() },
        )
    } else {
        val android by viewModel.androidAccess.collectAsStateWithLifecycle()
        val root by viewModel.rootAccess.collectAsStateWithLifecycle()
        val shizuku by viewModel.shizukuAccess.collectAsStateWithLifecycle()
        PermissionsListScreen(
            uiState = uiState,
            access = android,
            root = root,
            shizuku = shizuku.status,
            onPermissionResult = viewModel::onPermissionResult,
            onRequestRoot = viewModel::requestRootPermission,
            onRequestShizuku = viewModel::requestShizukuPermission,
            onAccessChange = viewModel::onAccessChange,
            onConfirmAccessRequest = viewModel::confirmAccessRequest,
            onContinue = viewModel::onAccessContinue,
            onBack = onBack,
            onDone = { viewModel.onDone(onDone) }
        )
    }
}


@Composable
fun LanguageStepPreview() {
    CatsmokerTheme {
        LanguageStepScreen(
            languageTag = AppearanceStore.LANGUAGE_SYSTEM,
            onLanguageChange = {},
            onContinue = {},
        )
    }
}

@Composable
fun ThemeStepPreview() {
    CatsmokerTheme {
        ThemeStepScreen(
            themeMode = AppearanceStore.ThemeMode.SYSTEM,
            onThemeChange = {},
            onContinue = {},
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun AgreementStepPreview() {
    CatsmokerTheme {
        AgreementStepScreen(agreed = true, onAgreedChange = {}, onContinue = {})
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun PermissionsPreview() {
    CatsmokerTheme {
        PermissionsListScreen(
            uiState = PermissionViewModel.UiState(
                choices = OnboardingState(step = OnboardingState.Step.PERMISSIONS_ACCESS),
            ),
            access = AndroidAccess(inventoryConsent = true, usageConsent = true)
                .withStatus(AppPermission.USAGE, AccessStatus.GRANTED)
                .withStatus(AppPermission.OVERLAY, AccessStatus.GRANTED),
            root = AccessStatus.GRANTED,
            shizuku = AccessStatus.DISCONNECTED,
            onPermissionResult = {},
            onRequestRoot = {},
            onRequestShizuku = {},
            onDone = {}
        )
    }
}
