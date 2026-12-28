package com.catsmoker.app.screens.home

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import com.catsmoker.app.integrations.ads.AdManager
import com.catsmoker.app.telemetry.MetricsEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val metricsEngine: dagger.Lazy<MetricsEngine>,
    private val adManager: AdManager
) : ViewModel() {

    val metricsState by lazy { metricsEngine.get().state }

    private val _adsEnabled = MutableStateFlow(adManager.isEnabled())
    val adsEnabled: StateFlow<Boolean> = _adsEnabled.asStateFlow()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // The selected gateway owns its preference key; no billing policy enters Full.
        if (adManager.isPreferenceKey(key)) {
            _adsEnabled.update { adManager.isEnabled() }
        }
    }

    init {
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener)
    }

    fun startMetrics() {
        metricsEngine.get().acquire(this)
    }

    override fun onCleared() {
        metricsEngine.get().release(this)
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener)
    }
}
