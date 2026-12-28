package com.catsmoker.app.platform.apps

/**
 * Human-readable application names for the per-app audio mixer.
 *
 * The mixer learns packages from a privileged service, and that path can hand back the raw
 * package name when a label lookup is refused (a package visible only by intent match, a
 * process that died between enumeration and lookup, a label that is itself the package).
 * A row titled `org.videolan.vlc` is not a title, so resolution has three fallbacks and the
 * last one is still readable: the last package segment with its first letter capitalised.
 *
 * Pure and JVM-testable, because the order of the stages is the contract — a label that is
 * actually a package name must never win over the dictionary or the formatted segment.
 */
object AppDisplayName {

    /**
     * Names for apps whose label is frequently unreadable from the caller's package
     * visibility. Keys are package names, values are the names users know them by.
     */
    private val KNOWN_NAMES = mapOf(
        "org.videolan.vlc" to "VLC",
        "com.brave.browser" to "Brave",
        "com.android.chrome" to "Chrome",
        "com.google.android.youtube" to "YouTube",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.apps.photos" to "Photos",
        "com.spotify.music" to "Spotify",
        "com.discord" to "Discord",
        "org.telegram.messenger" to "Telegram",
        "com.whatsapp" to "WhatsApp",
        "com.instagram.android" to "Instagram",
        "com.facebook.katana" to "Facebook",
        "com.netflix.mediaclient" to "Netflix",
        "com.amazon.mShop.android.shopping" to "Amazon",
        "com.tencent.ig" to "PUBG MOBILE",
        "com.tencent.igce" to "PUBG MOBILE",
        "com.tencent.igfit" to "PUBG MOBILE",
        "com.tencent.iglite" to "PUBG MOBILE LITE",
        "com.tencent.tmgp.pubgmhd" to "PUBG MOBILE",
        "com.proxima.dfm" to "Delta Force",
        "com.pubg.imobile" to "PUBG MOBILE",
        "com.pubg.krmobile" to "PUBG MOBILE",
        "com.pubg.newstate" to "NEW STATE MOBILE",
        "com.rekoo.pubgm" to "PUBG MOBILE",
        "com.vng.pubgmobile" to "PUBG MOBILE",
        "com.miHoYo.GenshinImpact" to "Genshin Impact",
        "com.miHoYo.hkrpg" to "Honkai: Star Rail",
        "com.HoYoverse.hkrpgoversea" to "Honkai: Star Rail",
        "com.kurogame.wutheringwaves.global" to "Wuthering Waves",
        "com.mojang.minecraftpe" to "Minecraft",
        "com.roblox.client" to "Roblox",
        "com.sec.android.app.music" to "Samsung Music",
        "com.samsung.android.music" to "Samsung Music",
        "com.miui.player" to "Mi Music"
    )

    /**
     * Resolves the label to render for [packageName].
     *
     * [trackName] is whatever the player reported. It is trusted only when it reads as a
     * name: not blank, not the package name, and not dotted (dots are the package marker;
     * a media file such as `tone.wav` is a track, not an app). [installedLabel] is
     * `PackageManager.getApplicationLabel`, which is the authoritative name when readable.
     */
    fun resolve(
        packageName: String,
        trackName: String? = null,
        installedLabel: String? = null
    ): String {
        trackName.asDisplayName(packageName)?.let { return it }
        installedLabel.asDisplayName(packageName)?.let { return it }
        KNOWN_NAMES[packageName]?.let { return it }
        return fallback(packageName)
    }

    /**
     * Last package segment, underscores as spaces, first letter capitalised.
     *
     * `com.example.my_app` becomes `My app`: still not the developer's label, but a word a
     * user can match to the app instead of a package identifier.
     */
    fun fallback(packageName: String): String {
        val segment = packageName.substringAfterLast('.').replace('_', ' ').trim()
        if (segment.isEmpty()) return packageName
        return segment.replaceFirstChar { it.uppercase() }
    }

    private fun String?.asDisplayName(packageName: String): String? {
        val clean = this?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean == packageName) return null
        if (clean.contains('.')) return null
        return clean
    }
}
