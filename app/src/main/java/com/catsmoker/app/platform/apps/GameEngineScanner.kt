package com.catsmoker.app.platform.apps

/** Game engine families the scanner can recognise from an installed app. */
enum class GameEngine { UNITY, UNREAL }

/**
 * Engine signatures shared by the app's hooks and tests.
 *
 * Only the pure classifier remains: native library names (`libunity.so`, `libil2cpp.so`,
 * `libUE4.so`, `libUnreal.so`) and the two engine activity entry points. The earlier installed-app
 * scan was unused and removed.
 */
object GameEngineScanner {

    /** Engine-identifying native libraries, as they appear in `lib/<abi>/`. */
    val UNITY_NATIVE_LIBS = setOf("libunity.so", "libil2cpp.so")
    val UNREAL_NATIVE_LIBS = setOf("libUE4.so", "libUnreal.so")

    /** Engine-identifying activity entry points (the thunk hosts the hooks attach to). */
    const val UNITY_PLAYER_ACTIVITY = "com.unity3d.player.UnityPlayerActivity"

    /** UE5 / stock-template Unreal host class. */
    const val UNREAL_GAME_ACTIVITY = "com.epicgames.unreal.GameActivity"

    /**
     * UE4 Unreal host class. Built Android UE4 projects (e.g. Delta Force Mobile, `com.proxima.dfm`)
     * ship their `GameActivity` under this descriptor, not [UNREAL_GAME_ACTIVITY].
     */
    const val UNREAL_UE4_GAME_ACTIVITY = "com.epicgames.ue4.GameActivity"

    /** Every Unreal host activity descriptor the scanner and the hooks recognise. */
    val UNREAL_GAME_ACTIVITY_HOSTS: Set<String> = setOf(
        UNREAL_GAME_ACTIVITY,
        UNREAL_UE4_GAME_ACTIVITY
    )

    /**
     * The pure half: which engine, if any, a set of library names and activity class names
     * points at. Unreal wins a tie — a package can only be installed as one engine's game in
     * practice, and the two signature sets never overlap. Null means "neither engine".
     */
    fun detectEngine(
        nativeLibs: Collection<String>,
        activities: Collection<String>
    ): GameEngine? {
        val unreal = nativeLibs.any { it in UNREAL_NATIVE_LIBS } ||
            activities.any { it in UNREAL_GAME_ACTIVITY_HOSTS }
        val unity = nativeLibs.any { it in UNITY_NATIVE_LIBS } ||
            activities.any { it == UNITY_PLAYER_ACTIVITY }
        return when {
            unreal -> GameEngine.UNREAL
            unity -> GameEngine.UNITY
            else -> null
        }
    }
}
