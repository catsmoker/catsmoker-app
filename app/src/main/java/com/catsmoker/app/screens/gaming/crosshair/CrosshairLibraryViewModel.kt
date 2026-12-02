package com.catsmoker.app.screens.gaming.crosshair

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

@HiltViewModel
class CrosshairLibraryViewModel @Inject constructor(
    private val repository: CrosshairLibraryRepository
) : ViewModel() {

    data class UiState(
        val entries: List<CrosshairCatalogEntry> = emptyList(),
        val downloadedFiles: Map<String, File> = emptyMap(),
        val downloading: Set<String> = emptySet(),
        val failedDownloads: Set<String> = emptySet(),
        val isLoading: Boolean = true,
        val catalogLoadFailed: Boolean = false
    ) {
        val visibleEntries get() = mergeCrosshairEntries(entries, downloadedFiles.keys)
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, catalogLoadFailed = false) }
            val downloaded = withContext(Dispatchers.IO) { repository.downloadedFiles() }
            _uiState.update { it.copy(downloadedFiles = downloaded + it.downloadedFiles) }
            try {
                val entries = repository.catalog()
                _uiState.update {
                    it.copy(
                        entries = entries,
                        isLoading = false,
                        catalogLoadFailed = false
                    )
                }
            } catch (_: java.io.IOException) {
                _uiState.update { it.copy(isLoading = false, catalogLoadFailed = true) }
            } catch (_: JSONException) {
                _uiState.update { it.copy(isLoading = false, catalogLoadFailed = true) }
            } catch (_: IllegalArgumentException) {
                _uiState.update { it.copy(isLoading = false, catalogLoadFailed = true) }
            }
        }
    }

    fun download(filename: String) {
        if (filename in _uiState.value.downloading) return
        _uiState.update {
            it.copy(
                downloading = it.downloading + filename,
                failedDownloads = it.failedDownloads - filename
            )
        }
        viewModelScope.launch {
            try {
                val file = repository.download(filename)
                _uiState.update {
                    it.copy(
                        downloading = it.downloading - filename,
                        downloadedFiles = it.downloadedFiles + (CrosshairAssets.downloadedAssetName(filename) to file)
                    )
                }
            } catch (_: java.io.IOException) {
                markDownloadFailed(filename)
            } catch (_: IllegalArgumentException) {
                markDownloadFailed(filename)
            }
        }
    }

    private fun markDownloadFailed(filename: String) {
        _uiState.update {
            it.copy(
                downloading = it.downloading - filename,
                failedDownloads = it.failedDownloads + filename
            )
        }
    }
}
