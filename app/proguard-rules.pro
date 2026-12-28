# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Shared rules (both variants). Variant-only rules live in
# src/full/proguard-rules.pro (Start.io, Xposed, spoof Gson models);
# AdMob/Firebase consumer rules ship inside their AARs — no app rules needed.

-keepattributes Exceptions, InnerClasses, Signature, Deprecated, SourceFile, LineNumberTable, *Annotation*, EnclosingMethod

-dontwarn org.jetbrains.annotations.**

# Gson persists these shared models by field name and generic signature
# (GamingOptimizationSnapshot the same way SpoofRepository reads StoreData).
# Narrow per-class keeps: no broad-rule inspection debt.
-keep class com.catsmoker.app.screens.gaming.mode.GamingOptimizationSnapshot { *; }
-keep class com.catsmoker.app.screens.gaming.mode.SettingValue { *; }

# Other Gson-persisted models (preset options, benchmark tuner state, imported packs, booster
# history). Their JSON field names are persisted across app updates, so renaming them on a
# minified release would silently drop a user's existing saved data.
-keep class com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaConfigGenerator$Options { *; }
-keep class com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaBenchmarkTuner$TunerState { *; }
-keep class com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaBenchmarkTuner$RoundResult { *; }
-keep class com.catsmoker.app.screens.editgamefiles.games.wutheringwaves.WuwaCommunityPackStore$StoredPack { *; }
-keep class com.catsmoker.app.screens.gaming.compilation.BoosterRun { *; }

# ShellRunner reflects Shizuku's newProcess(String[], String[], String) — the one-shot
# remote-shell channel (BattleGrounds_GFX's mechanism) that works when the user-service helper
# will not start. R8 must not rename/remove the method on the library class. No visibility
# modifier: the method's visibility changed across shizuku-api releases, and pinning one
# (e.g. `private`) makes the rule match nothing on versions that declared it otherwise.
# Return type is ShizukuRemoteProcess (a java.lang.Process), not Process itself — spelling it
# as java.lang.Process matches nothing and R8 fails the build ("matches no class members").
-keepclassmembers class rikka.shizuku.Shizuku {
    static rikka.shizuku.ShizukuRemoteProcess newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}

# FileService is the Shizuku UserService the app binds as its privileged helper. The Shizuku
# server creates it in a shell-UID process from the class *name* the app passes in
# USER_SERVICE_ARG_COMPONENT (ShizukuAccess.FILE_SERVICE_CLASS), so nothing in the app
# instantiates it and R8 dropped the whole class from the release dex: the helper then failed
# with ClassNotFoundException and every Shizuku-backed file/audio/thermal call fell back.
# Keep the class name, its no-arg constructor and the IFileService.Stub implementation.
-keep class com.catsmoker.app.features.editgamefiles.service.FileService { *; }

# The display helper is started as `app_process /system/bin <class>` from a shell-UID child,
# so the *name* is the entry point and `main` is what `app_process` invokes by reflection.
# Renaming either silently disables every privileged display backend.
-keep class com.catsmoker.app.screens.gaming.display.DisplayShellMain {
    public static void main(java.lang.String[]);
}

# DisplaySnapshot is persisted by Gson with its field names (the same hazard as the models
# above), and the pending-confirmation flag in it is what makes a crashed mode switch
# recoverable on the next launch.
-keep class com.catsmoker.app.screens.gaming.display.DisplaySnapshot { *; }
-keep class com.catsmoker.app.screens.gaming.display.StoredMode { *; }

-keep class androidx.core.app.CoreComponentFactory { *; }
