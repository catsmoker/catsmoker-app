package com.catsmoker.app.screens.permissions

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.privacy.AnalyticsConsent
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.PermissionManager
import com.catsmoker.app.platform.shell.ShellRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which half of the permission checklist is shown. */
enum class PermissionPart { ACCESS, SYSTEM }

@HiltViewModel
class PermissionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shellRunner: ShellRunner,
    private val permissions: PermissionManager,
) : ViewModel() {

    data class UiState(
        /** True while the first-run flow is running; false when reopened from Settings. */
        val isOnboarding: Boolean = true,
        val choices: OnboardingState = OnboardingState(),
        val themeMode: AppearanceStore.ThemeMode = AppearanceStore.ThemeMode.SYSTEM,
        /** Applied immediately; the draft preserves the step across a process restart. */
        val languageTag: String = AppearanceStore.LANGUAGE_SYSTEM,
    ) {
        val isLanguageStep: Boolean
            get() = isOnboarding && choices.step == OnboardingState.Step.LANGUAGE
        val isThemeStep: Boolean
            get() = isOnboarding && choices.step == OnboardingState.Step.THEME
        val isAgreementStep: Boolean
            get() = isOnboarding && choices.step == OnboardingState.Step.AGREEMENT
        val isAppearanceStep: Boolean
            get() = isOnboarding && (choices.step == OnboardingState.Step.LANGUAGE ||
                    choices.step == OnboardingState.Step.THEME)

        /**
         * The two halves of the permission checklist. Settings walks them as two wizard pages
         * (`Next`, then `Back` + `Finish`), so the fallback half only decides which one onboarding
         * is currently asking about.
         */
        val checklistPart: PermissionPart
            get() = if (isOnboarding && choices.step == OnboardingState.Step.PERMISSIONS_SYSTEM) {
                PermissionPart.SYSTEM
            } else {
                PermissionPart.ACCESS
            }
    }

    /** One-shot UI actions the screen itself must perform (process restart for locale). */
    sealed interface UiEvent {
        data object RestartApp : UiEvent
        /** The root request did not produce a grant; the row must not silently stay off. */
        data object RootRequestFailed : UiEvent
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    val androidAccess = permissions.android
    val rootAccess = permissions.root
    val shizukuAccess = permissions.shizuku

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val draftStore = OnboardingDraftStore(context)

    init {
        val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        val firstRun = prefs.getBoolean("is_first_run", true)
        val accepted = prefs.getBoolean(AnalyticsConsent.KEY_TERMS_ACCEPTED, false)
        val accessAnswered = GamingAccessConsent.answered(context)
        val confirmedGamingAccess = readConfirmedGamingAccess()
        val initial = OnboardingState(
            step = when {
                !firstRun || accepted -> OnboardingState.Step.PERMISSIONS_SYSTEM
                AppearanceStore.isChosen(context) -> OnboardingState.Step.AGREEMENT
                else -> OnboardingState.Step.LANGUAGE
            },
            agreed = accepted,
            analytics = if (accepted) AnalyticsConsent.isEnabled(context)
                else prefs.getBoolean(AnalyticsConsent.KEY_ENABLED, OnboardingState.DEFAULT_ANALYTICS_SELECTION),
            inventory = if (accessAnswered) GamingAccessConsent.INVENTORY in confirmedGamingAccess else false,
            usage = if (accessAnswered) GamingAccessConsent.USAGE in confirmedGamingAccess else false,
            notifications = if (accessAnswered) GamingAccessConsent.NOTIFICATIONS in confirmedGamingAccess else false,
        )
        _uiState.update {
            it.copy(
                isOnboarding = firstRun,
                choices = if (firstRun) draftStore.read(initial) else initial,
                themeMode = AppearanceStore.themeModeSync(context),
                languageTag = AppearanceStore.languageTag(context)
            )
        }
    }

    fun onAgreedChange(agreed: Boolean) {
        updateChoices { copy(agreed = agreed) }
    }

    fun onAnalyticsChange(enabled: Boolean) = updateChoices { copy(analytics = enabled) }

    fun onAccessChange(key: String, selected: Boolean) {
        updateChoices {
            when (key) {
                GamingAccessConsent.INVENTORY -> copy(inventory = selected)
                GamingAccessConsent.USAGE -> copy(usage = selected)
                GamingAccessConsent.NOTIFICATIONS -> copy(notifications = selected)
                else -> this
            }
        }
        // Revocation is immediate, including while a previously enabled tool is running.
        if (!selected) setAccessAllowed(key, false)
    }

    /** A dedicated request button consents only to this capability when access is verified. */
    fun confirmAccessRequest(key: String) {
        val choices = _uiState.value.choices
        val selected = when (key) {
            GamingAccessConsent.USAGE -> choices.usage
            GamingAccessConsent.NOTIFICATIONS -> choices.notifications
            GamingAccessConsent.INVENTORY -> choices.inventory
            else -> false
        }
        if (selected) {
            val isGranted = when (key) {
                GamingAccessConsent.USAGE -> permissions.checkStatus(AppPermission.USAGE).isGranted
                GamingAccessConsent.NOTIFICATIONS -> permissions.checkStatus(AppPermission.DO_NOT_DISTURB).isGranted
                else -> true
            }
            if (isGranted) setAccessAllowed(key, true)
        }
    }

    private fun setAccessAllowed(key: String, allowed: Boolean) {
        GamingAccessConsent.setAllowed(context, key, allowed)
    }

    private fun readConfirmedGamingAccess(): Set<String> = setOf(
        GamingAccessConsent.INVENTORY,
        GamingAccessConsent.USAGE,
        GamingAccessConsent.NOTIFICATIONS,
    ).filterTo(mutableSetOf()) { GamingAccessConsent.allows(context, it) }

    fun onBack() = updateChoices { back() }

    private fun updateChoices(change: OnboardingState.() -> OnboardingState) {
        _uiState.update { it.copy(choices = it.choices.change()) }
        saveDraft()
    }

    private fun saveDraft(commit: Boolean = false) {
        val state = _uiState.value
        if (state.isOnboarding) draftStore.save(state.choices, state.languageTag, commit)
    }

    /** Theme previews live — the flow recomposes the whole app around the onboarding. */
    fun onThemeModeChanged(mode: AppearanceStore.ThemeMode) {
        AppearanceStore.setThemeMode(context, mode)
        _uiState.update { it.copy(themeMode = mode) }
    }

    /** Commit the current step before exit: a locale restart clears Android saved state. */
    fun onLanguageChanged(tag: String) {
        val normalized = LocaleHelper.normalizeTag(tag)
        val previous = LocaleHelper.normalizeTag(AppearanceStore.languageTag(context))
        // Following system is a different preference, even when its language matches.
        if (normalized == previous) return
        val previousLanguage = LocaleHelper.effectiveLanguageTag(context, previous)
        val selectedLanguage = LocaleHelper.effectiveLanguageTag(context, normalized)
        _uiState.update { it.copy(languageTag = normalized) }
        saveDraft(commit = true)
        AppearanceStore.setLanguage(context, normalized)
        if (previousLanguage != selectedLanguage) {
            _events.tryEmit(UiEvent.RestartApp)
        }
    }

    /**
     * Language step's Continue: advances from LANGUAGE to THEME.
     * Picking a language already applied it and restarted the process.
     */
    fun onLanguageContinue() {
        if (!_uiState.value.isLanguageStep) return
        updateChoices { continueLanguage() }
        saveDraft(commit = true)
    }

    /**
     * Theme step's Continue: records the theme and advances to AGREEMENT.
     */
    fun onThemeContinue() {
        val state = _uiState.value
        if (!state.isThemeStep) return
        AppearanceStore.setThemeMode(context, state.themeMode)
        AppearanceStore.setChosen(context)
        updateChoices { continueTheme() }
        saveDraft(commit = true)
    }

    /** First permission page's Continue: the choices are drafts until the flow is finished. */
    fun onAccessContinue() {
        if (!_uiState.value.isOnboarding) return
        updateChoices { continueAccess() }
    }

    /** Agreement step's Continue: advances only when the terms checkbox is checked. */
    fun onAgreementContinue(): Boolean {
        val current = _uiState.value
        if (!current.isAgreementStep) return false
        val next = current.choices.continueAgreement()
        if (next == current.choices) return false
        AnalyticsConsent.acceptAgreement(context, current.choices.analytics)
        updateChoices { next }
        return true
    }

    /**
     * Step three's DONE. Commits the onboarding flag before navigating so a first run
     * must not re-enter onboarding, and a Settings revisit lands on the permission list.
     */
    fun onDone(onDone: () -> Unit) {
        val state = _uiState.value
        if (state.isOnboarding && !state.choices.canFinish()) return
        GamingAccessConsent.save(context, state.choices.inventory, state.choices.usage, state.choices.notifications)
        if (state.isOnboarding) {
            context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit(commit = true) {
                putBoolean("is_first_run", false)
            }
            draftStore.clear()
        }
        onDone()
    }

    fun onPermissionResult(permission: AppPermission) = permissions.refresh(permission)

    fun requestRootPermission() {
        viewModelScope.launch {
            if (!shellRunner.requestRootPermission()) {
                _events.tryEmit(UiEvent.RootRequestFailed)
            }
        }
    }

    fun requestShizukuPermission() {
        viewModelScope.launch { shellRunner.requestShizukuPermission() }
    }
}
