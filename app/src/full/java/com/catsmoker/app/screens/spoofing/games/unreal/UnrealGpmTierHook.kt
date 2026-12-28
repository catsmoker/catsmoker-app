package com.catsmoker.app.screens.spoofing.games.unreal

import com.catsmoker.app.platform.apps.GameEngineScanner
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Tencent GPM / PerfSight device-tier unlock for Unreal Engine games.
 *
 * ## Not a vanilla-Unreal feature (read before renaming or advertising)
 * `AndroidThunkJava_getDeviceLevel*`, `AndroidThunkJava_setDeviceLevel` and
 * `AndroidThunkJava_setQuality` are **not** part of stock Unreal Engine's `GameActivity`
 * (`Engine/Build/Android/Java/src/com/epicgames/unreal/GameActivity.java.template`). They are
 * generated into `GameActivity` by Tencent's GPM / PerfSight QCC device-tier SDK (via the UPL
 * `gameActivityClassAdditions` block) in titles that integrate it — Monster Hunter Outlanders
 * (`com.tencent.mhadv` / `com.garena.game.mho`) is the reference title. A vanilla UE4/UE5 game
 * resolves quality from device profiles (`AndroidDeviceProfiles.ini`) and exposes none of these
 * methods, so [hookUnrealGpmTier] finds `GameActivity`, finds no matching thunk and returns false
 * with nothing hooked. This file must not be described as working on "any Unreal game".
 *
 * ## What it does when the thunks exist
 * Those thunks answer the SDK's "which device tier is this" question from a cloud-controlled QCC
 * profile; when the local QCC parse fails, the game falls back to its locked default tiers. This
 * hook forces the top values (device level 6 on getters and setDeviceLevel, quality tier 7 on
 * setQuality) so the SDK's answer lands on the top preset. Only methods that actually exist,
 * return `int` (getters) or take an `int` argument (setters) are hooked; a thunk returning a
 * String is left alone and not counted as hooked.
 *
 * The quality argument convention is unverified across builds: PerfSight's own reporting API
 * encodes quality as a three-digit number (e.g. 221), while the Monster Hunter hook treats the
 * argument as a plain tier index. Forcing every int argument to 7 matches the per-game hook this
 * generalizes, but on a title whose `setQuality` takes an encoded value it may be meaningless.
 *
 * Installed only when the user switched the Unreal hook on and the package passed
 * [com.catsmoker.app.screens.spoofing.hooks.UniversalHookGate].
 */

/** The thunk host class built Android Unreal projects ship. */
const val UNREAL_GAME_ACTIVITY = GameEngineScanner.UNREAL_GAME_ACTIVITY

/**
 * Pure matching/rewriting policy of the Unreal GPM hook. No Xposed or Android types so every rule
 * is pinned by JVM unit tests.
 */
internal object UnrealGpmThunkPolicy {

    /** Device level the getters and `setDeviceLevel` are pinned to (max tier in QCC_75078920). */
    const val FORCED_DEVICE_LEVEL = 6

    /** Quality tier `setQuality` is pinned to. */
    const val FORCED_QUALITY_TIER = 7

    /** Getter thunks answering "what tier is this device" — forced to [FORCED_DEVICE_LEVEL]. */
    const val GET_DEVICE_LEVEL_PREFIX = "AndroidThunkJava_getDeviceLevel"

    /** Setter thunks whose integer argument is the tier. */
    const val SET_DEVICE_LEVEL = "AndroidThunkJava_setDeviceLevel"
    const val SET_QUALITY = "AndroidThunkJava_setQuality"

    /** Shape of one declared method the hook may touch (name + the two facts that matter). */
    data class ThunkShape(
        val name: String,
        val returnsInt: Boolean,
        val intArgCount: Int
    )

    /** What the hook should install for a class: empty lists mean "clean abort, nothing hooked". */
    data class Plan(
        val abort: Boolean,
        val getters: Set<String>,
        val setters: Map<String, Int>
    )

    fun isDeviceLevelGetter(name: String): Boolean = name.startsWith(GET_DEVICE_LEVEL_PREFIX)

    /** The tier a setter's int arguments are rewritten to, or null for any other method name. */
    fun forcedTierForSetter(name: String): Int? = when (name) {
        SET_DEVICE_LEVEL -> FORCED_DEVICE_LEVEL
        SET_QUALITY -> FORCED_QUALITY_TIER
        else -> null
    }

    /**
     * Builds the install plan: a missing GameActivity is a clean abort; getters only count when
     * they return `int` (a String-returning `*ByString` overload cannot be rewritten to a tier);
     * setters only count when they take at least one `int` argument.
     */
    fun plan(gameActivityFound: Boolean, methods: Collection<ThunkShape>): Plan {
        if (!gameActivityFound) return Plan(abort = true, getters = emptySet(), setters = emptyMap())
        val getters = methods
            .filter { isDeviceLevelGetter(it.name) && it.returnsInt }
            .map { it.name }
            .toSortedSet()
        val setters = methods
            .mapNotNull { shape ->
                val tier = forcedTierForSetter(shape.name) ?: return@mapNotNull null
                if (shape.intArgCount <= 0) return@mapNotNull null
                shape.name to tier
            }
            .toMap()
        return Plan(abort = false, getters = getters, setters = setters)
    }

    /** Getter answer rewrite: an `int` result becomes [FORCED_DEVICE_LEVEL]; anything else is untouched. */
    fun rewriteGetterResult(result: Any?): Any? =
        if (result is Int) FORCED_DEVICE_LEVEL else result

    /**
     * Setter argument rewrite: every `int` argument becomes [tier], non-int arguments stay as they
     * are. Returns true when at least one argument was rewritten.
     */
    fun rewriteSetterArgs(args: Array<Any?>, tier: Int): Boolean {
        var changed = false
        for (i in args.indices) {
            if (args[i] is Int) {
                args[i] = tier
                changed = true
            }
        }
        return changed
    }
}

/**
 * Installs the Unreal GPM/PerfSight tier hook into [classLoader], which must be the target
 * process's loader. Returns true when at least one thunk was hooked; false when the package does
 * not expose the GPM thunks (vanilla Unreal, a non-Unreal process, a stripped/renamed build) —
 * a clean abort with nothing hooked and nothing left behind.
 */
fun hookUnrealGpmTier(classLoader: ClassLoader, packageName: String, tag: String): Boolean {
    val clazz = XposedHelpers.findClassIfExists(UNREAL_GAME_ACTIVITY, classLoader)
    if (clazz == null) {
        XposedBridge.log(
            "$tag: $packageName has no $UNREAL_GAME_ACTIVITY — not an Unreal build, GPM tier hook skipped"
        )
        return false
    }

    val methods = clazz.declaredMethods
    val plan = UnrealGpmThunkPolicy.plan(
        gameActivityFound = true,
        methods = methods.map { method ->
            UnrealGpmThunkPolicy.ThunkShape(
                name = method.name,
                returnsInt = method.returnType == Int::class.javaPrimitiveType,
                intArgCount = method.parameterTypes.count { it == Int::class.javaPrimitiveType }
            )
        }
    )
    if (plan.abort) return false

    var hooked = 0

    // Getters: whatever the SDK resolved (QCC parse failure, server answer, string table), the
    // int answer becomes the top device level.
    val levelAnswer = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.result is Int) {
                param.result = UnrealGpmThunkPolicy.rewriteGetterResult(param.result)
            }
        }
    }
    for (method in methods) {
        if (method.name !in plan.getters) continue
        try {
            XposedBridge.hookMethod(method, levelAnswer)
            hooked++
            XposedBridge.log(
                "$tag: hooked $UNREAL_GAME_ACTIVITY.${method.name} -> level ${UnrealGpmThunkPolicy.FORCED_DEVICE_LEVEL}"
            )
        } catch (e: Throwable) {
            XposedBridge.log("$tag: failed to hook ${method.name}: ${e.message}")
        }
    }

    // Setters: the tier argument is pinned before the SDK sees it.
    for ((methodName, tier) in plan.setters) {
        val forceTier = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val args = param.args ?: return
                UnrealGpmThunkPolicy.rewriteSetterArgs(args, tier)
            }
        }
        for (method in methods) {
            if (method.name != methodName) continue
            try {
                XposedBridge.hookMethod(method, forceTier)
                hooked++
                XposedBridge.log("$tag: hooked $UNREAL_GAME_ACTIVITY.$methodName -> tier $tier")
            } catch (e: Throwable) {
                XposedBridge.log("$tag: failed to hook $methodName: ${e.message}")
            }
        }
    }

    if (hooked == 0) {
        XposedBridge.log(
            "$tag: $packageName exposes no Tencent GPM/PerfSight device-level thunks — left alone"
        )
    }
    return hooked > 0
}
