package com.catsmoker.app.screens.gaming.audio

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBoostControllerTest {
    @Test
    fun boostGainDbClampsTheLevelAndMapsTheFullRange() {
        assertEquals(0f, AudioBoostController.boostGainDb(-1), 0f)
        assertEquals(7.5f, AudioBoostController.boostGainDb(50), 0.001f)
        assertEquals(15f, AudioBoostController.boostGainDb(101), 0f)
    }

    @Test
    fun clippingRiskStartsAtTheConfiguredThreshold() {
        assertFalse(AudioBoostController.clippingRisk(66))
        assertTrue(AudioBoostController.clippingRisk(67))
    }

    @Test
    fun profileKeyForUsesStablePerOutputKeys() {
        assertEquals(
            "bt:AABBCCDDEEFF",
            AudioBoostController.profileKeyFor(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "AA:BB:CC:DD:EE:FF")
        )
        assertEquals("wired", AudioBoostController.profileKeyFor(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, null))
        assertEquals("speaker", AudioBoostController.profileKeyFor(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, null))
    }

    @Test
    fun eqGainClampsToTheSupportedCentiDbRange() {
        assertEquals(-1200, AudioBoostController.clampEqGainCentiDb(-1300))
        assertEquals(325, AudioBoostController.clampEqGainCentiDb(325))
        assertEquals(1200, AudioBoostController.clampEqGainCentiDb(1500))
    }
}
