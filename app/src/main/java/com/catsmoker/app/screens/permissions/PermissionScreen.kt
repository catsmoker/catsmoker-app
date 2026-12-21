package com.catsmoker.app.screens.permissions

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AndroidAccess
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.shell.RootRequestResult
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
    // obeys. The current step survives it in the committed draft.
    var rootResult by remember { mutableStateOf<RootRequestResult?>(null) }
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                PermissionViewModel.UiEvent.RestartApp -> LocaleHelper.restartApp(context)
                is PermissionViewModel.UiEvent.RootRequestFinished -> rootResult = event.result
            }
        }
    }

    // Returning from Android settings is what turns a pending usage/DND toggle into a stored
    // opt-in — or leaves it refused when the grant was not given.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
        // Re-read when either privilege status changes: installing a manager while this screen is
        // open should name it without a restart.
        val rootManagerLabel = remember(root, shizuku.status) { viewModel.detectedRootManager() }
        PermissionsListScreen(
            uiState = uiState,
            access = android,
            root = root,
            shizuku = shizuku.status,
            rootManagerLabel = rootManagerLabel,
            onPermissionResult = viewModel::onPermissionResult,
            onRequestRoot = viewModel::requestRootPermission,
            onRequestShizuku = viewModel::requestShizukuPermission,
            onGamingAccessToggle = viewModel::onGamingAccessToggle,
            onDone = { viewModel.onDone(onDone) },
            onContinue = viewModel::onAccessContinue,
            onBack = onBack,
        )
    }

    rootResult?.let { result ->
        RootResultDialog(
            result = result,
            onDismiss = { rootResult = null },
            onRetry = {
                rootResult = null
                viewModel.requestRootPermission()
            }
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
            access = AndroidAccess(inventoryConsent = true, usageConsent = false)
                .withStatus(AppPermission.USAGE, AccessStatus.GRANTED)
                .withStatus(AppPermission.OVERLAY, AccessStatus.GRANTED),
            root = AccessStatus.DENIED,
            shizuku = AccessStatus.DISCONNECTED,
            rootManagerLabel = "Magisk",
            onPermissionResult = {},
            onRequestRoot = {},
            onRequestShizuku = {},
            onDone = {}
        )
    }
}
