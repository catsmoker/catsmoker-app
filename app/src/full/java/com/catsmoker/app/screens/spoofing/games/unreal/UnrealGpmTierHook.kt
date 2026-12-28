package com.catsmoker.app.screens.spoofing.games.unreal

import com.catsmoker.app.platform.apps.GameEngineScanner
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Tencent GPM / PerfSight device-tier unlock for Unreal Engine games (UE4 and UE5).
 *
 * ## Not a vanilla-Unreal feature (read before renaming or advertising)
 * `AndroidThunkJava_getDeviceLevel*`, `AndroidThunkJava_setDeviceLevel` and
 * `AndroidThunkJava_setQuality` are **not** part of stock Unreal Engine's `GameActivity`
 * (`Engine/Build/Android/Java/src/com/epicgames/unreal/GameActivity.java.template`). They are
 * generated into `GameActivity` by Tencent's GPM / PerfSight QCC device-tier SDK (via the UPL
 * `gameActivityClassAdditions` block) in titles that integrate it — Monster Hunter Outlanders
 * (`com.tencent.mhadv` / `com.garena.game.mho`) and Delta Force Mobile (`com.proxima.dfm`) are
 * the reference titles. A vanilla UE4/UE5 game resolves quality from device profiles
 * (`AndroidDeviceProfiles.ini`) and exposes none of these methods, so [hookUnrealGpmTier] finds
 * `GameActivity`, finds no matching thunk and returns false with nothing hooked. This file must
 * not be described as working on "any Unreal game".
 *
 * ## Both host class descriptors
 * Unreal projects put `GameActivity` under one of two descriptors: UE5 / stock builds use
 * `com.epicgames.unreal.GameActivity`, while built UE4 projects use
 * `com.epicgames.ue4.GameActivity` (verified on Delta Force Mobile's APK). The hook probes both
 * in [UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES] order and installs on the first one present in
 * the target process that actually declares GPM thunks. When neither is present, it is a clean
 * abort with nothing hooked.
 *
 * ## What it does when the thunks exist
 * Those thunks answer the SDK's "which device tier is this" question from a cloud-controlled QCC
 * profile; when the local QCC parse fails, the game falls back to its locked default tiers. This
 * hook forces the top values (device level 6 on getters and setDeviceLevel, quality tier 7 on
 * setQuality) so the SDK's answer lands on the top preset. Only methods that actually exist,
 * return `int` (getters) or take an `int` argument (setters) are hooked; a thunk returning a
 * String is left alone and not counted as hooked.
 *
 * ## Setters are rewritten by position, not "every int"
 * `AndroidThunkJava_setDeviceLevel(I)` takes one int (the tier). `AndroidThunkJava_setQuality(II)`
 * takes **two** ints and the meaning of the second argument is unverified (it could be a mode
 * flag, a frame rate or an encoded value). Blindly overwriting every int argument would clobber
 * that unknown parameter, so each setter rewrites only the tier slot (see
 * [UnrealGpmThunkPolicy.setterArgIndex]). The quality argument convention itself is also
 * unverified across builds: PerfSight's reporting API encodes quality as a three-digit number
 * (e.g. 221), while the Monster Hunter hook treats the argument as a plain tier index. Forcing
 * the tier slot to 7 matches the per-game hook this generalizes, but on a title whose `setQuality`
 * takes an encoded value it may be meaningless.
 *
 * ## `setTargetFramerate` is deliberately not hooked
 * The SDK also exposes `AndroidThunkJava_setTargetFramerate(I)`, but this is a device-tier unlock,
 * not a frame-rate uncapper. Rewriting an engine-reported frame rate is a visible gameplay change
 * and an extra anti-cheat signal, so it is left untouched and documented here rather than forced.
 *
 * ## Anti-cheat warning
 * Titles that integrate Tencent GPM/PerfSight are frequently protected by Tencent's Anti-Cheat
 * Expert (ACE — `libanogs.so`, present in Delta Force Mobile). Memory hooks are detectable and may
 * flag or ban the account they run in. The hook is OFF by default; the user opts in at their own
 * risk via [com.catsmoker.app.screens.spoofing.hooks.MemoryHooks].
 *
 * Installed only when the user switched the Unreal hook on and the package passed
 * [com.catsmoker.app.screens.spoofing.hooks.UniversalHookGate].
 */

/** UE5 / stock-template thunk host class. */
const val UNREAL_GAME_ACTIVITY = GameEngineScanner.UNREAL_GAME_ACTIVITY

/** UE4 thunk host class (Delta Force Mobile / `com.proxima.dfm` ships this descriptor). */
const val UNREAL_UE4_GAME_ACTIVITY = GameEngineScanner.UNREAL_UE4_GAME_ACTIVITY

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

    /**
     * Known GPM/PerfSight thunk that this hook deliberately does **not** touch. Listed so the
     * exclusion is explicit and testable rather than an accidental omission.
     */
    const val SET_TARGET_FRAMERATE = "AndroidThunkJava_setTargetFramerate"

    /** Host class descriptors to probe, in order: UE5 first, then UE4. */
    val GAME_ACTIVITY_CLASSES: List<String> = listOf(
        UNREAL_GAME_ACTIVITY,
        UNREAL_UE4_GAME_ACTIVITY
    )

    /**
     * Index of the single int argument each setter's tier value lives in. `setDeviceLevel(I)` and
     * `setQuality(II)` both carry the tier in position 0; any further argument is left untouched.
     */
    const val SETTER_TIER_ARG_INDEX = 0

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

    /** The tier a setter's tier slot is rewritten to, or null for any other method name. */
    fun forcedTierForSetter(name: String): Int? = when (name) {
        SET_DEVICE_LEVEL -> FORCED_DEVICE_LEVEL
        SET_QUALITY -> FORCED_QUALITY_TIER
        else -> null
    }

    /**
     * Position of the int argument a setter rewrites. Only this slot is changed; a second int
     * argument (the unverified `setQuality(II)` parameter) is always left untouched.
     */
    fun setterArgIndex(name: String): Int? =
        if (forcedTierForSetter(name) == null) null else SETTER_TIER_ARG_INDEX

    /**
     * Chooses the host class descriptor to hook from the class names actually resolvable in the
     * process. Returns the first candidate present, or null when neither exists (clean abort).
     */
    fun chooseHostClass(available: Collection<String>): String? =
        GAME_ACTIVITY_CLASSES.firstOrNull { it in available }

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
     * Setter argument rewrite: only the tier slot ([argIndex], default [SETTER_TIER_ARG_INDEX])
     * becomes [tier]; every other argument — including a second int on `setQuality(II)` — is left
     * exactly as the SDK passed it. Returns true when the tier slot was rewritten.
     */
    fun rewriteSetterArgs(
        args: Array<Any?>,
        tier: Int,
        argIndex: Int = SETTER_TIER_ARG_INDEX
    ): Boolean {
        if (argIndex !in args.indices) return false
        if (args[argIndex] !is Int) return false
        args[argIndex] = tier
        return true
    }
}

/**
 * Installs the Unreal GPM/PerfSight tier hook into [classLoader], which must be the target
 * process's loader. Probes both `GameActivity` host descriptors (UE5 then UE4) and installs on the
 * first one that exists and declares GPM thunks. Returns true when at least one thunk was hooked;
 * false when neither class exists or neither declares the thunks (vanilla Unreal, a non-Unreal
 * process, a stripped/renamed build) — a clean abort with nothing hooked and nothing left behind.
 */
fun hookUnrealGpmTier(classLoader: ClassLoader, packageName: String, tag: String): Boolean {
    var hostClass: Class<*>? = null
    var hostName: String? = null
    var hostMethods: Array<java.lang.reflect.Method>? = null
    var plan: UnrealGpmThunkPolicy.Plan? = null
    var anyClassFound = false

    for (candidate in UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES) {
        val clazz = XposedHelpers.findClassIfExists(candidate, classLoader) ?: continue
        anyClassFound = true
        val methods = clazz.declaredMethods
        val candidatePlan = UnrealGpmThunkPolicy.plan(
            gameActivityFound = true,
            methods = methods.map { method ->
                UnrealGpmThunkPolicy.ThunkShape(
                    name = method.name,
                    returnsInt = method.returnType == Int::class.javaPrimitiveType,
                    intArgCount = method.parameterTypes.count { it == Int::class.javaPrimitiveType }
                )
            }
        )
        // A host class with no GPM thunks is left alone; keep probing the other descriptor.
        if (candidatePlan.getters.isEmpty() && candidatePlan.setters.isEmpty()) continue
        hostClass = clazz
        hostName = candidate
        hostMethods = methods
        plan = candidatePlan
        break
    }

    if (hostClass == null || hostMethods == null || plan == null) {
        if (!anyClassFound) {
            XposedBridge.log(
                "$tag: $packageName has no ${UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES.joinToString(" / ")} — not an Unreal build, GPM tier hook skipped"
            )
        } else {
            XposedBridge.log(
                "$tag: $packageName exposes no Tencent GPM/PerfSight device-level thunks — left alone"
            )
        }
        return false
    }

    val methods = hostMethods
    val resolvedPlan = plan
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
        if (method.name !in resolvedPlan.getters) continue
        try {
            XposedBridge.hookMethod(method, levelAnswer)
            hooked++
            XposedBridge.log(
                "$tag: hooked $hostName.${method.name} -> level ${UnrealGpmThunkPolicy.FORCED_DEVICE_LEVEL}"
            )
        } catch (e: Throwable) {
            XposedBridge.log("$tag: failed to hook ${method.name}: ${e.message}")
        }
    }

    // Setters: only the tier slot is pinned before the SDK sees it.
    for ((methodName, tier) in resolvedPlan.setters) {
        val argIndex = UnrealGpmThunkPolicy.setterArgIndex(methodName)
            ?: UnrealGpmThunkPolicy.SETTER_TIER_ARG_INDEX
        val forceTier = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val args = param.args ?: return
                UnrealGpmThunkPolicy.rewriteSetterArgs(args, tier, argIndex)
            }
        }
        for (method in methods) {
            if (method.name != methodName) continue
            try {
                XposedBridge.hookMethod(method, forceTier)
                hooked++
                XposedBridge.log("$tag: hooked $hostName.$methodName -> tier $tier (arg $argIndex)")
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
