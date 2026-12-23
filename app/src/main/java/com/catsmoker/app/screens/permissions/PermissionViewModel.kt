package com.catsmoker.app.screens.permissions

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.R
import com.catsmoker.app.application.appearance.AppearanceStore
import com.catsmoker.app.application.appearance.LocaleHelper
import com.catsmoker.app.application.privacy.AnalyticsConsent
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.PermissionManager
import com.catsmoker.app.platform.shell.RootRequestResult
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
        /**
         * The terms step, on a first run or on a revisit that has no recorded agreement.
         *
         * `terms_accepted` is the gate Gaming Mode and automation read. Gating this screen on
         * `isOnboarding` alone meant a returning user whose flag was missing saw the permission
         * checklist and could never record the agreement again — the terms screen existed only
         * while `is_first_run` was still set. It must read the step, not the draft checkbox: with
         * the box ticked the step is still AGREEMENT, and gating on `agreed` there sent the screen
         * back to the checklist before Continue could write the flag.
         */
        val isAgreementStep: Boolean
            get() = choices.step == OnboardingState.Step.AGREEMENT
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
        /**
         * The root request finished. A grant needs no dialog — the tile turns green — while every
         * refusal opens the diagnostics dialog naming which side failed.
         */
        data class RootRequestFinished(val result: RootRequestResult) : UiEvent
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    val androidAccess = permissions.android
    val rootAccess = permissions.root
    val shizukuAccess = permissions.shizuku

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val draftStore = OnboardingDraftStore(context)

    /**
     * The gaming-access row whose Android settings screen is currently open, if any.
     *
     * Set when the user flips the switch ON for usage access or Do Not Disturb, and resolved on
     * the next resume: the opt-in is stored only when Android reports the grant, so backing out
     * of Settings leaves the switch off and the consent untouched.
     */
    private var pendingSystemKey: String? = null

    init {
        val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        val firstRun = prefs.getBoolean("is_first_run", true)
        val accepted = prefs.getBoolean(AnalyticsConsent.KEY_TERMS_ACCEPTED, false)
        val accessAnswered = GamingAccessConsent.answered(context)
        val confirmedGamingAccess = readConfirmedGamingAccess()
        val initial = OnboardingState(
            step = when {
                accepted -> OnboardingState.Step.PERMISSIONS_SYSTEM
                // A first run keeps its fixed order: language, then theme, then the terms. A
                // revisit without a recorded agreement goes straight to the terms — the one screen
                // that can still satisfy the gate Gaming Mode and automation read.
                firstRun -> if (AppearanceStore.isChosen(context)) OnboardingState.Step.AGREEMENT
                    else OnboardingState.Step.LANGUAGE
                else -> OnboardingState.Step.AGREEMENT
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

    /**
     * The switch IS the request — there is no separate "Allow" button any more.
     *
     * - **Installed apps** is consent-only, so flipping it ON stores the opt-in immediately.
     * - **Foreground app** and **Do Not Disturb during games** need an Android grant as well.
     *   Their consent is *not* stored here: the screen opens the matching Android settings screen
     *   and [onResume] stores the opt-in once the OS actually reports the grant. Backing out
     *   leaves the switch off and the consent refused.
     * - Flipping any row OFF revokes the opt-in at once, including while a tool is running.
     */
    fun onGamingAccessToggle(key: String, enabled: Boolean) {
        val status = liveStatus(key)
        updateChoices {
            when (key) {
                GamingAccessConsent.INVENTORY -> copy(inventory = enabled)
                GamingAccessConsent.USAGE -> copy(usage = enabled)
                GamingAccessConsent.NOTIFICATIONS -> copy(notifications = enabled)
                else -> this
            }
        }
        if (!enabled) {
            if (pendingSystemKey == key) pendingSystemKey = null
            setAccessAllowed(key, GamingAccessRules.consentAfterToggleOff())
            return
        }
        val persistNow = GamingAccessRules.consentAfterToggleOn(key, status)
        setAccessAllowed(key, persistNow)
        pendingSystemKey = when {
            persistNow -> null
            GamingAccessRules.requiresAndroidGrant(key) -> key
            else -> null
        }
    }

    /** The row whose Android settings screen the toggle ON still has to open, if any. */
    fun systemAccessKeyPending(): String? = pendingSystemKey

    /**
     * Called when the permissions screen returns to the foreground.
     *
     * Resolves a pending toggle against the live OS state: granted stores the opt-in and turns the
     * switch on, still-denied stores nothing and leaves the switch off.
     */
    fun onResume() {
        permissions.refresh()
        val pending = pendingSystemKey ?: return
        val status = permissions.checkStatus(pendingPermission(pending))
        val allowed = GamingAccessRules.consentAfterSystemReturn(pending, status)
        setAccessAllowed(pending, allowed)
        updateChoices {
            when (pending) {
                GamingAccessConsent.USAGE -> copy(usage = allowed)
                GamingAccessConsent.NOTIFICATIONS -> copy(notifications = allowed)
                else -> this
            }
        }
        pendingSystemKey = null
    }

    private fun liveStatus(key: String): AccessStatus = when (key) {
        GamingAccessConsent.USAGE -> permissions.checkStatus(AppPermission.USAGE)
        GamingAccessConsent.NOTIFICATIONS -> permissions.checkStatus(AppPermission.DO_NOT_DISTURB)
        else -> AccessStatus.GRANTED
    }

    private fun pendingPermission(key: String): AppPermission = when (key) {
        GamingAccessConsent.USAGE -> AppPermission.USAGE
        else -> AppPermission.DO_NOT_DISTURB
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
        // Only what is actually allowed is saved: a usage or DND row that was ticked but never
        // granted by Android is written as false, never as a consent the OS will refuse.
        val inventory = GamingAccessRules.consentOnFinish(
            GamingAccessConsent.INVENTORY, state.choices.inventory, AccessStatus.GRANTED
        )
        val usage = GamingAccessRules.consentOnFinish(
            GamingAccessConsent.USAGE, state.choices.usage, permissions.checkStatus(AppPermission.USAGE)
        )
        val dnd = GamingAccessRules.consentOnFinish(
            GamingAccessConsent.NOTIFICATIONS, state.choices.notifications,
            permissions.checkStatus(AppPermission.DO_NOT_DISTURB)
        )
        GamingAccessConsent.save(context, inventory, usage, dnd)
        if (state.isOnboarding) {
            context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit(commit = true) {
                putBoolean("is_first_run", false)
            }
            draftStore.clear()
        }
        onDone()
    }

    fun onPermissionResult(permission: AppPermission) = permissions.refresh(permission)

    /**
     * Asks the root manager for root and reports the classified outcome.
     *
     * A grant only updates the status; every refusal carries the exact cause (no `su` binary,
     * refused by the manager, prompt timed out, not UID 0, app-side shell error) so the screen can
     * name the failing side instead of one vague sentence.
     */
    fun requestRootPermission() {
        viewModelScope.launch {
            val result = shellRunner.requestRootResult()
            if (result !is RootRequestResult.Granted) {
                _events.emit(UiEvent.RootRequestFinished(result))
            }
        }
    }

    /**
     * The installed root manager's name (Magisk / KernelSU / APatch), or null when none is there.
     *
     * Only the three packages the manifest already declares in `<queries>` are probed, so the
     * answer is a fact about this device rather than a guess from what `su` did or did not say.
     */
    fun detectedRootManager(): String? {
        val pm = context.packageManager
        return ROOT_MANAGER_PACKAGES.firstOrNull { (pkg, _) ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }?.let { (_, labelRes) -> context.getString(labelRes) }
    }

    fun requestShizukuPermission() {
        viewModelScope.launch { shellRunner.requestShizukuPermission() }
    }
}

private val ROOT_MANAGER_PACKAGES = listOf(
    "com.topjohnwu.magisk" to R.string.core_root_manager_magisk,
    "me.weishu.kernelsu" to R.string.core_root_manager_kernelsu,
    "me.bmax.apatch" to R.string.core_root_manager_apatch
)
