package com.catsmoker.app.integrations.ads

import android.app.Activity
import android.content.Context
import com.catsmoker.app.BuildConfig
import android.util.Log
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.catsmoker.app.format.ignoreFailure

/** Fail closed until this launch's CMP update/form finishes and SDK initialization completes. */
object AdConsentManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _canLoad = MutableStateFlow(false)
    val canLoad = _canLoad.asStateFlow()
    private val _privacyRequired = MutableStateFlow(false)
    val privacyRequired = _privacyRequired.asStateFlow()
    private var initialized = false
    private var initializing = false
    private var updated = false
    private var formOpen = false
    private var requestGeneration = 0

    fun gather(activity: Activity) {
        val generation = ++requestGeneration
        updated = false
        formOpen = false
        _canLoad.value = false
        try {
            val info = UserMessagingPlatform.getConsentInformation(activity)
            info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
                if (generation != requestGeneration || activity.isFinishing || activity.isDestroyed) return@requestConsentInfoUpdate
                try {
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                        if (generation == requestGeneration && !activity.isFinishing && !activity.isDestroyed) {
                            updated = error == null
                            refresh(activity)
                        }
                    }
                } catch (_: Exception) {
                    if (generation == requestGeneration) { updated = false; _canLoad.value = false }
                }
            }, { _ ->
                // Do not assume an old consent record is current when this update failed.
                if (generation == requestGeneration) { updated = false; refresh(activity) }
            })
        } catch (_: Exception) { updated = false; _canLoad.value = false }
    }

    fun showPrivacyOptions(activity: Activity) {
        if (formOpen || activity.isFinishing || activity.isDestroyed) return
        val generation = ++requestGeneration
        formOpen = true
        _canLoad.value = false // Dispose banners before changing or withdrawing a choice.
        try {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
                if (generation == requestGeneration) {
                    formOpen = false
                    updated = error == null && !activity.isFinishing && !activity.isDestroyed
                    refresh(activity)
                }
            }
        } catch (_: Exception) { formOpen = false; updated = false; _canLoad.value = false }
    }

    fun refresh(context: Context) {
        try {
            val info = UserMessagingPlatform.getConsentInformation(context)
            _privacyRequired.value = info.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
            val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            val eligible = AdConsentPolicy.canLoad(!prefs.getBoolean("is_first_run", true),
                updated, info.canRequestAds(), true,
                prefs.getBoolean(RemoveAdsPolicy.ENTITLED_PREF_KEY, false)) && !formOpen
            if (eligible && !initialized && !initializing) {
                initializing = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            // A release-signed build uses the production ad units, and those do not
                            // fill on a development phone — the SDK returns NO_FILL (3) and the
                            // banner collapses, which reads as "ads are broken". Registering the
                            // device id it prints in logcat turns the same request into a test ad.
                            // Empty unless local.properties sets ADMOB_TEST_DEVICE_ID, so a real
                            // release carries no test configuration at all.
                            if (BuildConfig.ADMOB_TEST_DEVICE_ID.isNotBlank()) {
                                ignoreFailure {
                                    MobileAds.setRequestConfiguration(
                                        RequestConfiguration.Builder()
                                            .setTestDeviceIds(listOf(BuildConfig.ADMOB_TEST_DEVICE_ID))
                                            .build()
                                    )
                                }
                            }
                            MobileAds.initialize(context.applicationContext) { status ->
                                // An adapter that fails to initialise makes every load answer
                                // "no fill", which reads exactly like an account problem. The
                                // status is the only place the SDK says which one it is.
                                status.adapterStatusMap.forEach { (name, adapter) ->
                                    Log.d(TAG, "adapter $name: ${adapter.initializationState} ${adapter.description}")
                                }
                                scope.launch { initialized = true; initializing = false; refresh(context) }
                            }
                        }
                    } catch (_: Exception) { initializing = false; _canLoad.value = false }
                }
            }
            _canLoad.value = eligible && initialized
        } catch (_: Exception) { _canLoad.value = false }
    }
}

private const val TAG = "AdConsent"
