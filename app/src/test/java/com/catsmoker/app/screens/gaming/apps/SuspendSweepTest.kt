package com.catsmoker.app.screens.gaming.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The store that owns the active game must never be part of Gaming Mode's freeze sweep: Epic's
 * store (`com.epicgames.portal`) is the install source and EOS auth surface for a store-installed
 * game, and suspending it mid-match kills the store under the running game.
 */
class SuspendSweepTest {

    private val self = "com.catsmoker.app"

    @Test
    fun `epic games store is never a suspend target`() {
        val targets = SuspendSweep.resolveTargets(
            sweepTargets = listOf("com.epicgames.portal", "com.example.someapp"),
            extraPicks = setOf("com.epicgames.portal"),
            exempt = emptySet(),
            activeGamePkg = "com.epicgames.fortnite",
            selfPkg = self
        )
        assertFalse(targets.contains("com.epicgames.portal"))
        assertTrue(targets.contains("com.example.someapp"))
    }

    @Test
    fun `active game installer on the exempt list is spared`() {
        val targets = SuspendSweep.resolveTargets(
            sweepTargets = listOf("com.android.vending", "com.example.someapp"),
            extraPicks = emptySet(),
            exempt = setOf("com.android.vending"),
            activeGamePkg = "com.epicgames.fortnite",
            selfPkg = self
        )
        assertFalse(targets.contains("com.android.vending"))
        assertTrue(targets.contains("com.example.someapp"))
    }

    @Test
    fun `kept apps are never targets and the active game is not an extra pick`() {
        val targets = SuspendSweep.resolveTargets(
            sweepTargets = listOf("com.example.kept"),
            extraPicks = setOf("com.example.kept", "com.epicgames.fortnite"),
            exempt = setOf("com.example.kept"),
            activeGamePkg = "com.epicgames.fortnite",
            selfPkg = self
        )
        assertFalse(targets.contains("com.example.kept"))
        assertFalse(targets.contains("com.epicgames.fortnite"))
    }
}
