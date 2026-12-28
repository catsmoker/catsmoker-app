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
 *
 * The universal Unity FPS uncap is the one hook that is not addressed by package: it is read in
 * every process the module loads into, so the user's switch alone decides — plus the module's
 * own system-package gate, so the switch cannot reach the framework, SystemUI or GMS.
 */
object MemoryHooks {

    /** `Settings.Global` key prefix. One key per hook, so a switch is never shared between two games. */
    const val GLOBAL_KEY_PREFIX = "catsmoker_hook_"

    /** App-side store of the same switches, so the UI can show them with no shell reachable. */
    const val PREFS_NAME = "memory_hooks_prefs"

    /**
     * One runtime hook, addressed by the package it runs in and the flag the user toggles.
     *
     * [packageName] is the only package the hook may ever install into; [id] forms the
     * `Settings.Global` key ([globalKey]) so renaming or adding a hook needs no store migration.
     */
    enum class Hook(val id: String, val packageName: String) {
        /** Monster Hunter Outlanders — forces Tencent GPM device level 6 / quality tier 7. */
        MONSTER_HUNTER_GPM("mh_gpm", "com.tencent.mhadv"),

        /** OneState RP — raises the Unity frame-rate cap to the panel peak (120 FPS class panels). */
        ONE_STATE_UNITY_FPS("onestate_unity", "com.Chillgaming.oneState");

        val globalKey: String get() = GLOBAL_KEY_PREFIX + id
    }

    /**
     * Universal Unity FPS: the user's switch, `Settings.Global` flag (`"1"` = on).
     *
     * Unlike the per-game [Hook] entries this one is not addressed by package: it is read in
     * every process the module is loaded into, so the game does not need an assignment, a
     * profile or a scope entry of its own — the user's switch plus the engine probe decides.
     */
    const val UNITY_FPS_ENABLED_KEY = "catsmoker_unity_fps_enabled"

    /** Universal Unity FPS: the chosen cap, `"90"`, `"120"` or `"-1"` (unlimited). */
    const val UNITY_FPS_TARGET_KEY = "catsmoker_unity_fps_target"

    /** App-side names of the same two switches (the UI reads these; the module reads the globals). */
    const val PREF_UNITY_FPS_ENABLED = "unity_fps_enabled"
    const val PREF_UNITY_FPS_TARGET = "unity_fps_target"

    /** Unity's own "no explicit cap" value, offered to the user as *Unlimited*. */
    const val UNITY_FPS_UNLIMITED = -1

    /** Default cap: the 120 Hz class panel, the same tier the per-game hook targeted. */
    const val UNITY_FPS_DEFAULT_TARGET = 120

    /** The only caps the UI offers; [normalizeUnityFpsTarget] accepts nothing else. */
    val UNITY_FPS_TARGETS: List<Int> = listOf(90, 120, UNITY_FPS_UNLIMITED)

    /**
     * Target value meaning "raise to the panel's measured peak" — the behaviour every
     * profile-assigned package had before the universal switch existed, and still gets
     * while the universal switch is off.
     */
    const val UNITY_FPS_PANEL_PEAK = 0

    /**
     * True only when the user explicitly switched the universal Unity FPS hook on.
     *
     * Fail-closed like [isEnabled]: only the exact value this app writes counts as consent.
     */
    fun isUnityFpsEnabled(resolver: ContentResolver): Boolean = try {
        parseFlag(Settings.Global.getString(resolver, UNITY_FPS_ENABLED_KEY))
    } catch (_: Throwable) {
        false
    }

    /**
     * Unreal Tencent GPM/PerfSight tier unlock: the user's switch (`Settings.Global` flag, `"1"` = on).
     *
     * Only affects Unreal games that ship Tencent's GPM/PerfSight device-level thunks (not
     * vanilla UE4/UE5). Read in every process the module loads into, like the Unity one: the
     * switch is consent for games, and the module's system-package gate keeps it out of the
     * framework and GMS.
     */
    const val UNREAL_HOOK_ENABLED_KEY = "catsmoker_unreal_hook_enabled"

    /** App-side name of the same switch. */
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
     *
     * Anything else — `null` (unset), `"0"`, `"true"`, `" 1"`, junk, a truncated write —
     * reads as off. Kept free of Android types so the rule is unit-testable on the JVM.
     */
    fun parseFlag(raw: String?): Boolean = raw == "1"

    /**
     * Pure parse of the stored Unity cap string. Unset, non-numeric or unrecognised values
     * fall back to [UNITY_FPS_DEFAULT_TARGET] through [normalizeUnityFpsTarget].
     */
    fun parseUnityFpsTarget(raw: String?): Int =
        normalizeUnityFpsTarget(raw?.toIntOrNull())

    /**
     * Clamps a stored cap to the offered set. Anything else — a missing key, a truncated
     * write, an older build's value — becomes the default rather than a number nobody chose.
     */
    fun normalizeUnityFpsTarget(value: Int?): Int =
        if (value != null && value in UNITY_FPS_TARGETS) value else UNITY_FPS_DEFAULT_TARGET

    /**
     * True only when the user explicitly switched [hook] on.
     *
     * Anything other than `"1"` — an absent key, a read error, an old build's `"true"` — is off.
     * Fail-closed is the whole point: the switch is consent, so only the exact value this app
     * writes counts as consent.
     */
    fun isEnabled(resolver: ContentResolver, hook: Hook): Boolean = try {
        parseFlag(Settings.Global.getString(resolver, hook.globalKey))
    } catch (_: Throwable) {
        false
    }

    /** Package name the hook is allowed to run in. */
    fun hookForPackage(packageName: String): Hook? =
        Hook.entries.firstOrNull { it.packageName == packageName }
}
