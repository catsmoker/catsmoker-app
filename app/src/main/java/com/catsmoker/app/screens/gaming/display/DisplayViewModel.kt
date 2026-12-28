package com.catsmoker.app.screens.gaming.display

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.platform.device.isSamsung
import com.catsmoker.app.platform.display.AttachedDisplay
import com.catsmoker.app.platform.permissions.PermissionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Screen state for the refresh-rate card.
 *
 * @param selectedDisplayId the display the card acts on. Follows the external display when one
 *   is attached, because that is the one whose rate a user cannot set anywhere else, and falls
 *   back to the built-in panel otherwise.
 * @param savedHz the preference this device would apply for the *selected* display's context.
 * @param savedScope which context that preference belongs to, so the label can name it.
 */
data class DisplayUiState(
    val engine: DisplayEngineState = DisplayEngineState(),
    val selectedDisplayId: Int? = null,
    val busy: Boolean = false,
    val savedHz: Float? = null,
    val savedScope: String = DisplayRateStore.GLOBAL
) {
    val selected: AttachedDisplay?
        get() = engine.displays.firstOrNull { it.id == selectedDisplayId } ?: engine.external ?: engine.builtIn

    val hasExternal: Boolean get() = engine.external != null

    /** True while a mode switch is waiting for the user to keep it. */
    val awaitingConfirmation: Boolean get() = engine.revertSeconds != null
}

/**
 * The refresh-rate card's ViewModel.
 *
 * It owns no display logic of its own — [DisplayEngine] does the work and holds the state, and
 * this class only decides which display the card is looking at and which context a saved
 * preference belongs to. Kept apart from Gaming Tools' main ViewModel so the display slice stays
 * one vertical: screen, state and engine behind one card.
 */
@HiltViewModel
class DisplayViewModel @Inject constructor(
    private val engine: DisplayEngine,
    private val rates: DisplayRateStore,
    private val permissions: PermissionManager
) : ViewModel() {

    private val _ui = MutableStateFlow(DisplayUiState())
    val ui: StateFlow<DisplayUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            // A change left unconfirmed by a previous process is rolled back before anything
            // is shown, so the card never presents a state nobody agreed to.
            engine.recoverIfNeeded()
            engine.refresh()
        }
        viewModelScope.launch { engine.observeDisplays() }
        viewModelScope.launch {
            engine.state.collect { state ->
                _ui.update { current ->
                    current.copy(
                        engine = state,
                        selectedDisplayId = current.selectedDisplayId?.takeIf { id -> state.displays.any { it.id == id } }
                    ).withSavedRate()
                }
            }
        }
    }

    fun refresh() = viewModelScope.launch { engine.refresh() }

    /**
     * Called when the card returns to the foreground.
     *
     * The privileged probe is cached per process, so a Root/Shizuku grant made in Settings while
     * this screen was away has to invalidate it — otherwise the composer rows stay refused until
     * the app is restarted even though the device can drive them now.
     */
    fun onResume() = viewModelScope.launch {
        permissions.refreshPrivileges()
        engine.refresh(recheckPrivilege = true)
    }

    fun select(displayId: Int) = _ui.update {
        it.copy(selectedDisplayId = displayId).withSavedRate()
    }

    fun applyMaximum() {
        val target = _ui.value.selected ?: return
        if (_ui.value.busy || _ui.value.awaitingConfirmation) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                engine.applyMaximum(target.id)
                engine.refresh()
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun restore() {
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                engine.restore()
                engine.refresh()
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun confirm() = viewModelScope.launch { engine.confirm() }

    /** Keeps [hz] as this context's preference so the automation can apply it later. */
    fun savePreference(hz: Float) {
        val scope = scopeFor()
        rates.setRate(scope, hz)
        _ui.update { it.copy(savedHz = hz, savedScope = scope) }
    }

    private fun scopeFor(): String {
        val state = _ui.value
        val selected = state.selected
        return when {
            selected != null && selected.isExternal && isSamsung() -> DisplayRateStore.DEX
            selected != null && selected.isExternal -> DisplayRateStore.EXTERNAL
            else -> DisplayRateStore.GLOBAL
        }
    }

    private fun DisplayUiState.withSavedRate(): DisplayUiState {
        val scope = when {
            selected?.isExternal == true && isSamsung() -> DisplayRateStore.DEX
            selected?.isExternal == true -> DisplayRateStore.EXTERNAL
            else -> DisplayRateStore.GLOBAL
        }
        return copy(savedHz = rates.rate(scope), savedScope = scope)
    }

}
