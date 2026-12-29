package com.catsmoker.app.screens.spoofing.appassignment

import android.content.pm.PackageManager
import com.catsmoker.app.platform.apps.GameEngine
import com.catsmoker.app.platform.apps.GameEngineScanner
import java.util.zip.ZipFile

/**
 * Classifies an installed package as a Unity or Unreal title.
 *
 * The classification reads the two facts [GameEngineScanner.detectEngine] already understands and
 * nothing else: the activity entry points the package declares (a cheap `PackageManager` read) and,
 * only when the declared activities name no engine, the engine libraries inside the package's APK
 * (`lib/<abi>/libunity.so`, `libUE4.so`, …).
 *
 * Both reads cost real IO on a slow flash and can never run on the main thread — the caller is an
 * IO-dispatched pass behind a per-package cache (see [com.catsmoker.app.screens.spoofing.state.SpoofDeviceViewModel]).
 * The APK read is the expensive half, so it is skipped whenever the activity name already answered:
 * every stock Unity and Unreal build declares its player activity.
 */
object AppEngineDetector {

    /** Engine of one installed package, or null when nothing in it names Unity or Unreal. */
    fun detect(pm: PackageManager, packageName: String): GameEngine? {
        GameEngineScanner.detectEngine(emptyList(), declaredActivities(pm, packageName))
            ?.let { return it }
        val apkPath = runCatching { pm.getApplicationInfo(packageName, 0).sourceDir }.getOrNull()
            ?: return null
        return GameEngineScanner.detectEngine(nativeLibNames(apkPath), emptyList())
    }

    /**
     * Activity class names as the manifest declares them, with the relative form (".MainActivity")
     * resolved against the package the same way the platform does.
     */
    private fun declaredActivities(pm: PackageManager, packageName: String): List<String> =
        runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
                .activities
                .orEmpty()
                .mapNotNull { info -> info?.name }
                .map { name ->
                    when {
                        name.startsWith(".") -> packageName + name
                        name.contains('.') -> name
                        else -> "$packageName.$name"
                    }
                }
        }.getOrDefault(emptyList())

    /** Engine library file names shipped in `lib/<abi>/`, empty when the APK cannot be read. */
    private fun nativeLibNames(apkPath: String): List<String> =
        runCatching {
            ZipFile(apkPath).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("lib/") && it.endsWith(".so") }
                    .map { it.substringAfterLast('/') }
                    .filter { it in GameEngineScanner.UNITY_NATIVE_LIBS || it in GameEngineScanner.UNREAL_NATIVE_LIBS }
                    .toList()
            }
        }.getOrDefault(emptyList())
}
