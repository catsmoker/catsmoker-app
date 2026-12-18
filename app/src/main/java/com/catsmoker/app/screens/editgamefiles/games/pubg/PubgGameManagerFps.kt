package com.catsmoker.app.screens.editgamefiles.games.pubg

import android.os.Build

/**
 * Turns a chosen PUBG frame-rate tier into the `cmd game` call that lifts Android's own cap.
 *
 * A save edit or a `UserCustom.ini` push changes what the game asks for, but GameManager keeps its
 * per-uid override at the value the game last voted for - on the reference device the override sat at
 * `60` while the panel ran its 120 Hz mode. `cmd game set --fps` is the only supported way to move
 * that vote, and it is a framework shell command: hidden below Android 12 and unavailable on ROMs
 * that ship without GameManager, so every call site treats it as best-effort.
 */
internal object PubgGameManagerFps {

    /** At or above this tier the override is raised; below it the override is cleared. */
    const val LIFT_FROM_FPS = 90

    /** GameManager's shell surface landed in Android 12; nothing earlier can honour this. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /**
     * The `cmd game` arguments for [fps].
     *
     * `reset` rather than `set --fps 60` below the lift threshold: the game's own vote is already 60
     * there, and a leftover 120 override would keep the display voting high behind a 60 fps game.
     */
    fun arguments(packageName: String, fps: Int): List<String> =
        if (fps >= LIFT_FROM_FPS) {
            listOf("cmd", "game", "set", "--fps", fps.toString(), packageName)
        } else {
            listOf("cmd", "game", "reset", packageName)
        }

    /** The frame rate behind a `BattleFPS` save value; null for a value no tier wrote. */
    fun fpsOf(battleFps: Int?): Int? =
        PubgSavePatcher.FPS_TIERS.firstOrNull { it.battleFps == battleFps }?.fps
}
