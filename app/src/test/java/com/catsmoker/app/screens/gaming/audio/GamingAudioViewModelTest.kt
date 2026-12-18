package com.catsmoker.app.screens.gaming.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class GamingAudioViewModelTest {
    @Test
    fun playersToReapplyOnlyReturnsNewPlayersWithSavedVolumes() {
        val existing = AudioPlayerRef("com.example.old", 10001, 11, 1, null)
        val restarted = AudioPlayerRef("com.example.game", 10002, 22, 2, null)
        val unsaved = AudioPlayerRef("com.example.music", 10003, 33, 3, null)

        val targets = playersToReapply(
            current = listOf(existing, restarted, unsaved),
            previousPiids = setOf(existing.piid)
        ) { packageName ->
            if (packageName == restarted.packageName) 35 else null
        }

        assertEquals(listOf(restarted to 35), targets)
    }
}
