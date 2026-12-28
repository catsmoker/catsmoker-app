package com.catsmoker.app.screens.spoofing.hooks

import android.content.ContentResolver
import android.provider.Settings

/**
 * The Engine & Memory Hooks contract, shared by the app UI and the Xposed module.
 *
 * Every hook here is a runtime (RAM) method hook: it lives inside a game's process and changes
 * what the engine reports or allows, without touching a single byte on disk. That is the third
 * pillar next to File Engineering (disk) and Device Identity (props spoofing), and it is why a
 * hook never rides on a spoof profile assignment: a profile changes what the OS says about the
 * device, a hook changes what the engine does.
 *
 * ## Consent
 * Each hook is OFF until the user switches it on. The state travels to the target process the same
 * way the spoof config does — a `Settings.Global` flag, readable from any app — because the module
 * runs inside the game's own process and cannot read this app's private preferences. A missing
 * flag is "off": an unset switch must never be read as consent.
 *
 * ## What the module does with it
 * [com.catsmoker.app.features.spoofdevice.root.XposedModule] reads the flag in `reload()` and
 * installs the hook only when the flag is `"1"`. A disabled hook logs that it was disabled and
 * installs nothing, so "no toggle, no hook" holds even when the package is in the Xposed scope.
 */
object MemoryHooks {

    /** App-side store of the switches, so the UI can show them with no shell reachable. */
    const val PREFS_NAME = "memory_hooks_prefs"

    /**
     * Universal Unity FPS: the user's switch, `Settings.Global` flag (`"1"` = on).
     */
    const val UNITY_FPS_ENABLED_KEY = "catsmoker_unity_fps_enabled"

    /** Universal Unity FPS: the chosen cap, `"90"`, `"120"` or `"-1"` (unlimited). */
    const val UNITY_FPS_TARGET_KEY = "catsmoker_unity_fps_target"

    /** App-side names of the switches (the UI reads these; the module reads the globals). */
    const val PREF_UNITY_FPS_ENABLED = "unity_fps_enabled"
    const val PREF_UNITY_FPS_TARGET = "unity_fps_target"

    /** Unity's own "no explicit cap" value, offered to the user as *Unlimited*. */
    const val UNITY_FPS_UNLIMITED = -1

    /** Default cap: the 120 Hz class panel. */
    const val UNITY_FPS_DEFAULT_TARGET = 120

    /** The only caps the UI offers; [normalizeUnityFpsTarget] accepts nothing else. */
    val UNITY_FPS_TARGETS: List<Int> = listOf(90, 120, UNITY_FPS_UNLIMITED)

    /**
     * Target value meaning "raise to the panel's measured peak".
     */
    const val UNITY_FPS_PANEL_PEAK = 0

    /**
     * True only when the user explicitly switched the universal Unity FPS hook on.
     */
    fun isUnityFpsEnabled(resolver: ContentResolver): Boolean = try {
        parseFlag(Settings.Global.getString(resolver, UNITY_FPS_ENABLED_KEY))
    } catch (_: Throwable) {
        false
    }

    /**
     * Unreal Tencent GPM/PerfSight tier unlock: the user's switch (`Settings.Global` flag, `"1"` = on).
     */
    const val UNREAL_HOOK_ENABLED_KEY = "catsmoker_unreal_hook_enabled"

    /** App-side name of the switch. */
    const val PREF_UNREAL_HOOK_ENABLED = "unreal_hook_enabled"

    /** True only when the user explicitly switched the Unreal GPM/PerfSight hook on. */
    fun isUnrealHookEnabled(resolver: ContentResolver): Boolean = try {
        parseFlag(Settings.Global.getString(resolver, UNREAL_HOOK_ENABLED_KEY))
    } catch (_: Throwable) {
        false
    }

    /** The published Unity cap, or [UNITY_FPS_DEFAULT_TARGET] when unset or unrecognised. */
    fun unityFpsTarget(resolver: ContentResolver): Int = try {
        parseUnityFpsTarget(Settings.Global.getString(resolver, UNITY_FPS_TARGET_KEY))
    } catch (_: Throwable) {
        UNITY_FPS_DEFAULT_TARGET
    }

    /**
     * Pure fail-closed consent parse: only the exact literal `"1"` is on.
     */
    fun parseFlag(raw: String?): Boolean = raw == "1"

    /**
     * Pure parse of the stored Unity cap string. Unset, non-numeric or unrecognised values
     * fall back to [UNITY_FPS_DEFAULT_TARGET] through [normalizeUnityFpsTarget].
     */
    fun parseUnityFpsTarget(raw: String?): Int =
        normalizeUnityFpsTarget(raw?.toIntOrNull())

    /**
     * Clamps a stored cap to the offered set.
     */
    fun normalizeUnityFpsTarget(value: Int?): Int =
        if (value != null && value in UNITY_FPS_TARGETS) value else UNITY_FPS_DEFAULT_TARGET

    /** Active universal engine hook count (`0..2`) for the hub summary card. */
    fun activeUniversalHookCount(unityFpsEnabled: Boolean, unrealHookEnabled: Boolean): Int =
        (if (unityFpsEnabled) 1 else 0) + (if (unrealHookEnabled) 1 else 0)
}
