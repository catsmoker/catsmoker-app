# Full-variant rules (wired via proguardFile in the `full` flavor block).
# Never applies to playstore: Start.io and Xposed must not leak there.

# Start.io (formerly StartApp) SDK rules.
# com.startapp:inapp-sdk and com.startapp:json ship their own consumer ProGuard rules.

-keep class com.truenet.** {
    *;
}

-dontwarn android.webkit.JavascriptInterface
-dontwarn com.startapp.**

# Keep Xposed entry points and config names stable in release builds.
-keep class com.catsmoker.app.features.spoofdevice.root.XposedModule { *; }
-keep class com.catsmoker.app.screens.spoofing.hooks.XposedConfig { *; }
# NativeSpoofChannel's JNI entry points are resolved by their exact Kotlin names
# (Java_com_catsmoker_app_features_spoofdevice_root_NativeSpoofChannel_*), so a
# renamed class would make every native setter an UnsatisfiedLinkError in release.
-keep class com.catsmoker.app.features.spoofdevice.root.NativeSpoofChannel { *; }

# Gson persists these spoof models by field name and generic signature
# (SpoofRepository reads StoreData with StoreData::class.java). The release dex
# otherwise carries neither, so ladder rungs deserialize as LinkedTreeMap —
# the first ladder touch then crashes with ClassCastException — while profile
# fields silently load empty. Narrow per-class keeps.
-keep class com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository$StoreData { *; }
-keep class com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository$ProfileEntry { *; }
-keep class com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository$RateCandidate { *; }
-keep class com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository$UserPreset { *; }
-keepclassmembers class com.catsmoker.app.screens.spoofing.data.model.DeviceProfile {
    <fields>;
    <init>();
}

-dontwarn de.robv.android.xposed.**
