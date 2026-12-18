package com.catsmoker.app.screens.gaming.crosshair

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Style state for the crosshair card and the library screen.
 *
 * ## Why this is separate from `GamingToolsViewModel`
 *
 * The card and the gallery are two surfaces over one persisted style. A second copy of the style in
 * the tools view model would have to be kept in step with this one by hand, and the first thing that
 * would drift is the preview. Both surfaces therefore read and write [CrosshairStyleStore] through
 * this view model, and the overlay is told to re-read it after every change rather than being handed
 * a style of its own.
 *
 * Running state is *not* owned here: the service broadcasts what it actually did, and the caller
 * already tracks that. This model only ever asks the service to re-read the persisted style.
 */
@HiltViewModel
class CrosshairStyleViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val styleStore: CrosshairStyleStore,
    private val positionStore: CrosshairPositionStore,
    private val imageLoader: CrosshairImageLoader,
    private val visibility: CrosshairVisibility
) : ViewModel() {

    data class UiState(
        val style: CrosshairStyle = CrosshairStyle(),
        val presets: CrosshairPresets = CrosshairPresets(),
        val imported: List<String> = emptyList(),
        val designs: List<CrosshairDesignPreset> = emptyList(),
        val toolboxEnabled: Boolean = false,
        val importInProgress: Boolean = false,
        /** Transient outcome of the last import, cleared once shown. */
        val importError: Int? = null,
        /** True while the user is dragging a slider, so the overlay is refreshed on release only. */
        val editing: Boolean = false
    ) {
        val bundledIds: List<String> get() = CrosshairBuiltins.ids
        val secondaryActive: Boolean get() = presets.secondaryActive
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        reload()
        // The store is the only writer of the active preset, and both this screen and the floating
        // toolbox switch through it. Collecting it here is what makes a switch made inside a game
        // show up on the card (and in the designer) without reopening either.
        viewModelScope.launch {
            styleStore.presetsFlow.collect { presets ->
                _uiState.update { it.copy(presets = presets, style = presets.active) }
            }
        }
    }

    fun reload() {
        val presets = styleStore.presets()
        _uiState.update {
            it.copy(
                style = presets.active,
                presets = presets,
                imported = styleStore.importedIds(),
                designs = styleStore.designs(),
                toolboxEnabled = styleStore.toolboxEnabled
            )
        }
    }

    /**
     * Applies a style edit.
     *
     * [live] is false while a slider is being dragged: the preview redraws from state on every frame,
     * but the overlay is only told to re-read once, on release. That keeps a drag from posting an
     * intent and restarting a window sixty times a second.
     */
    fun update(style: CrosshairStyle, live: Boolean = true) {
        val sanitized = style.sanitized()
        _uiState.update { it.copy(style = sanitized, editing = !live) }
        styleStore.updateActiveStyle(sanitized)
        if (live) notifyService()
    }

    /** Ends a drag: persists the value already in state and refreshes the overlay once. */
    fun commit() {
        _uiState.update { it.copy(editing = false) }
        styleStore.updateActiveStyle(_uiState.value.style)
        notifyService()
    }

    fun select(id: String) = update(_uiState.value.style.copy(assetId = CrosshairAssets.normalize(id)))

    fun selectDesign(design: CrosshairDesign) =
        update(_uiState.value.style.copy(design = design, assetId = null))

    fun switchPreset(secondary: Boolean) {
        val presets = styleStore.selectPreset(secondary)
        _uiState.update { it.copy(presets = presets, style = presets.active) }
        notifyService()
    }

    // ---- imported images -------------------------------------------------------------------

    fun importImage(uri: Uri) {
        if (_uiState.value.importInProgress) return
        _uiState.update { it.copy(importInProgress = true, importError = null) }
        viewModelScope.launch {
            val directory = File(context.filesDir, CrosshairAssets.IMPORT_DIRECTORY)
            val outcome = withContext(Dispatchers.IO) { CrosshairImportOffer.import(context, uri, directory) }
            when (outcome) {
                is CrosshairImportOffer.Outcome.Success -> {
                    val style = _uiState.value.style.copy(assetId = outcome.id)
                    _uiState.update {
                        it.copy(
                            importInProgress = false,
                            imported = styleStore.importedIds(),
                            style = style
                        )
                    }
                    styleStore.updateActiveStyle(style)
                    notifyService()
                }
                else -> _uiState.update {
                    it.copy(importInProgress = false, importError = importErrorFor(outcome))
                }
            }
        }
    }

    fun dismissImportError() = _uiState.update { it.copy(importError = null) }

    /**
     * Deletes an imported image, after making every reference to it safe.
     *
     * The file is the only thing that may disappear. Two presets can point at the same image, so the
     * deletion first rewrites either of them to the bundled default — otherwise the surviving preset
     * would keep an id whose file is gone, which is exactly how a crosshair ends up invisible with no
     * way to see why. The user's original image in shared storage is never touched: this app only
     * ever deletes its own copy under `filesDir`.
     */
    fun deleteImport(id: String) {
        val presets = styleStore.presets()
        val repaired = presets.withoutAsset(id)
        if (repaired != presets) styleStore.setPresets(repaired)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { styleStore.deleteImport(id) }
            imageLoader.invalidate(id)
            _uiState.update {
                it.copy(
                    imported = styleStore.importedIds(),
                    presets = styleStore.presets(),
                    style = styleStore.activeStyle()
                )
            }
            notifyService()
        }
    }

    // ---- saved designs ---------------------------------------------------------------------

    fun saveDesign(name: String) {
        val style = _uiState.value.style.copy(assetId = null)
        val id = CrosshairImportOffer.importIdFor("design" + style.encode()).replace("import_", "design_").replace(".png", "")
        val designs = styleStore.saveDesign(CrosshairDesignPreset(id, name.take(32), style))
        _uiState.update { it.copy(designs = designs) }
    }

    fun deleteDesign(id: String) {
        _uiState.update { it.copy(designs = styleStore.deleteDesign(id)) }
    }

    fun loadDesign(preset: CrosshairDesignPreset) = update(preset.style)

    // ---- sharing ---------------------------------------------------------------------------

    fun shareCode(): String = _uiState.value.style.shareCode()

    /** Returns true when [code] was a crosshair code this build understands. */
    fun applyCode(code: String): Boolean {
        val style = CrosshairStyle.decodeShareCode(code) ?: return false
        update(style)
        return true
    }

    // ---- position -------------------------------------------------------------------------

    fun nudge(dx: Int, dy: Int) {
        positionStore.save(positionStore.offsetX + dx, positionStore.offsetY + dy)
        notifyService(CrosshairOverlayService.ACTION_RESET_POSITION)
    }

    fun recentre() {
        positionStore.clear()
        notifyService(CrosshairOverlayService.ACTION_RESET_POSITION)
    }

    var offsetX: Int = 0
        private set
    var offsetY: Int = 0
        private set

    fun refreshPosition() {
        offsetX = positionStore.offsetX
        offsetY = positionStore.offsetY
    }

    // ---- library browsing ------------------------------------------------------------------

    /**
     * Hides the drawn mark for as long as the Library is open.
     *
     * The Library is a grid of previews of the very mark the overlay draws, so the live crosshair sits
     * in the middle of the very designs the user is comparing. This is a *third* visibility state on
     * purpose — not the user's own hide/show toggle, which must survive a Library visit — so it is
     * held in memory only and is dropped when the Library leaves the composition (including Back and
     * a configuration change), when this model is cleared, and by any service restart.
     */
    fun suppressMarkForLibrary() = visibility.setSuppressed(true)

    fun releaseMarkSuppression() = visibility.setSuppressed(false)

    override fun onCleared() {
        // A Library that goes away without running its DisposableEffect's dispose (process-level
        // teardown, task removal) must not leave the user's crosshair hidden.
        releaseMarkSuppression()
    }

    // ---- toolbox ---------------------------------------------------------------------------

    fun setToolboxEnabled(enabled: Boolean) {
        styleStore.toolboxEnabled = enabled
        _uiState.update { it.copy(toolboxEnabled = enabled) }
        notifyService(CrosshairOverlayService.ACTION_TOGGLE_TOOLBOX)
    }

    /** The overlay re-reads the persisted style; a stopped service simply ignores this. */
    private fun notifyService(action: String = CrosshairOverlayService.ACTION_REFRESH_STYLE) {
        if (!CrosshairOverlayService.isRunning) return
        ContextCompat.startForegroundService(
            context,
            Intent(context, CrosshairOverlayService::class.java).setAction(action)
        )
    }

    private fun importErrorFor(outcome: CrosshairImportOffer.Outcome): Int = when (outcome) {
        CrosshairImportOffer.Outcome.TooLarge -> R.string.gt_crosshair_import_too_large
        CrosshairImportOffer.Outcome.Unsupported -> R.string.gt_crosshair_import_unsupported
        CrosshairImportOffer.Outcome.Corrupt -> R.string.gt_crosshair_import_corrupt
        else -> R.string.gt_crosshair_import_unreadable
    }
}
