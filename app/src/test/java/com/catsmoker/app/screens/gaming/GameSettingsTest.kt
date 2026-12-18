package com.catsmoker.app.screens.gaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameSettingsTest {
    @Test
    fun appVolumePercentRoundTrips() {
        assertEquals(35, GameSettings.decode(GameSettings(appVolumePercent = 35).encode()).appVolumePercent)
    }

    @Test
    fun missingOrOutOfRangeAppVolumeDoesNotBecomeASetting() {
        assertNull(GameSettings.decode("""{"version":1}""").appVolumePercent)
        assertNull(GameSettings.decode("""{"version":1,"appVolumePercent":101}""").appVolumePercent)
    }
}
