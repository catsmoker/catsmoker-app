package com.catsmoker.app.screens.spoofing.games.monsterhunter

import com.catsmoker.app.screens.spoofing.games.unreal.UnrealGpmThunkPolicy
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * MH Outlanders (com.tencent.mhadv) GPM device level override.
 *
 * The game uses Tencent's GPM SDK which determines device tier via QCC (Quality Control Center).
 * Server config requests send "ForbiddenGetBrand/Model", local QCC asset parse fails,
 * and the judge never produces a level → game falls back to default (locked tiers).
 *
 * This hook intercepts the GPM JNI thunks and forces a high device level/class when the
 * game queries or sets them. It reads no spoof profile — the device level it forces is a
 * constant — so [com.catsmoker.app.features.spoofdevice.root.XposedModule] installs it for
 * com.tencent.mhadv whether or not the user assigned a profile to the game, exactly like
 * OneState RP's Unity frame-rate delivery.
 *
 * Target methods (from libUE4.so / classes.dex):
 * - AndroidThunkJava_getDeviceLevelByQcc / ByString / SyncFromServerByQcc / setDeviceLevel / setQuality
 *   (declared on `GameActivity`, probed on both host descriptors via [UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES])
 * - Native: GPMHelper::SetDeviceLevel (not hookable from Java)
 *
 * Anti-cheat: titles using Tencent GPM/PerfSight may be protected by Tencent ACE (`libanogs.so`).
 * Memory hooks are detectable — this hook is OFF by default and opt-in at the user's own risk.
 */
const val MH_OUTLANDERS_PACKAGE = "com.tencent.mhadv"


internal fun hookMonsterHunterGpm(classLoader: ClassLoader, packageName: String, tag: String): Boolean {
    // Only apply to MH Outlanders
    if (packageName != MH_OUTLANDERS_PACKAGE) return false

    // Target: Unreal GameActivity (UE5 `com.epicgames.unreal.GameActivity` or UE4
    // `com.epicgames.ue4.GameActivity`) — probe both, install on the first that exists.
    var clazz: Class<*>? = null
    var hostName: String? = null
    for (candidate in UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES) {
        val found = XposedHelpers.findClassIfExists(candidate, classLoader)
        if (found != null) {
            clazz = found
            hostName = candidate
            break
        }
    }
    if (clazz == null) {
        XposedBridge.log(
            "$tag: GameActivity class not found (${UnrealGpmThunkPolicy.GAME_ACTIVITY_CLASSES.joinToString(" / ")}), GPM hook skipped"
        )
        return false
    }

    val getterNames = setOf(
        "AndroidThunkJava_getDeviceLevelByQcc",
        "AndroidThunkJava_getDeviceLevelSyncFromServerByQcc",
        "AndroidThunkJava_getDeviceLevelByString"
    )
    val setterNames = setOf(
        "AndroidThunkJava_setDeviceLevel",
        "AndroidThunkJava_setQuality"
    )
    val getterHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            param.result = UnrealGpmThunkPolicy.rewriteGetterResult(param.result)
        }
    }
    val setterHooks = setterNames.associateWith { name ->
        val tier = requireNotNull(UnrealGpmThunkPolicy.forcedTierForSetter(name))
        val argIndex = UnrealGpmThunkPolicy.setterArgIndex(name)
            ?: UnrealGpmThunkPolicy.SETTER_TIER_ARG_INDEX
        object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.args?.let { UnrealGpmThunkPolicy.rewriteSetterArgs(it, tier, argIndex) }
            }
        }
    }

    var hooked = 0
    for (method in clazz.declaredMethods) {
        val isGetter = method.name in getterNames &&
            method.returnType == Int::class.javaPrimitiveType
        val isSetter = method.name in setterNames &&
            method.parameterTypes.any { it == Int::class.javaPrimitiveType }
        if (!isGetter && !isSetter) continue
        try {
            XposedBridge.hookMethod(method, if (isGetter) getterHook else setterHooks.getValue(method.name))
            hooked++
            if (isGetter) {
                XposedBridge.log(
                    "$tag: hooked $hostName.${method.name} (Int return) -> force level " +
                        UnrealGpmThunkPolicy.FORCED_DEVICE_LEVEL
                )
            } else {
                XposedBridge.log(
                    "$tag: hooked $hostName.${method.name} (Int arg) -> force tier " +
                        UnrealGpmThunkPolicy.forcedTierForSetter(method.name)
                )
            }
        } catch (e: Throwable) {
            XposedBridge.log("$tag: failed to hook ${method.name}: ${e.message}")
        }
    }
    if (hooked == 0) {
        XposedBridge.log("$tag: no int GPM thunks found on GameActivity; hook skipped")
    }
    return hooked > 0
}
