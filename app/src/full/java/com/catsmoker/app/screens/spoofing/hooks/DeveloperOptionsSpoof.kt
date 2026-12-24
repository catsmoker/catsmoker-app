package com.catsmoker.app.screens.spoofing.hooks

import java.lang.reflect.Method

/**
 * "Hide / spoof Developer Options" vocabulary, full variant only.
 *
 * Games such as PUBG Mobile New State refuse to run when Developer Options or ADB debugging
 * are enabled, while CatSmoker itself depends on Shizuku/Developer Options. Rather than
 * turning the setting off device-wide, the module answers a target package's reads as if
 * neither were enabled, using the same profile channel every other spoof value travels on.
 *
 * Reference: `xfqwdsj/IAmNotADeveloper` (Settings.Global/Secure/System, Settings$NameValueCache
 * and android.os.SystemProperties interception).
 *
 * Everything here is pure so the module hooks stay thin and the behaviour is unit-testable.
 */
object DeveloperOptionsSpoof {

    /** Settings keys the target must never see enabled. */
    val SETTINGS_KEYS = setOf(
        "development_settings_enabled",
        "adb_enabled",
        "adb_wifi_enabled"
    )

    /** ADB state reported as stopped while the feature is on. */
    const val ADB_SERVICE_PROP = "init.svc.adbd"
    const val ADB_SERVICE_VALUE = "stopped"

    /** USB function-file-system readiness, forced to not-ready. */
    const val USB_FFS_READY_PROP = "sys.usb.ffs.ready"
    const val USB_FFS_READY_VALUE = "0"

    /** USB configuration properties from which "adb" is stripped. */
    val USB_CONFIG_PROPS = setOf(
        "sys.usb.config",
        "persist.sys.usb.config",
        "sys.usb.state"
    )

    fun isSettingsKey(name: String?): Boolean = name != null && name in SETTINGS_KEYS

    /**
     * The value a Settings getter should answer for an intercepted key.
     *
     * Typed getters (`getInt`/`getLong`/`getFloat`) answer a numeric zero of their own type and
     * every string getter answers `"0"` — [method] is the hooked method, so the answer matches
     * whatever the caller asked for instead of throwing a ClassCastException inside the app.
     */
    fun settingsAnswer(method: Method?): Any? {
        val name = method?.name ?: return "0"
        return when (name) {
            "getInt", "getIntForUser" -> 0
            "getLong", "getLongForUser" -> 0L
            "getFloat", "getFloatForUser" -> 0f
            else -> "0"
        }
    }

    /**
     * Spoofed value for a debugging/USB system property, or null when the key is not one we hide.
     *
     * [original] is the value the platform really answered; the usb-config keys only differ from
     * it when it actually names "adb".
     */
    fun propAnswer(key: String?, original: String?): String? = when (key) {
        ADB_SERVICE_PROP -> ADB_SERVICE_VALUE
        USB_FFS_READY_PROP -> USB_FFS_READY_VALUE
        in USB_CONFIG_PROPS -> stripAdb(original)
        else -> null
    }

    /**
     * Removes the `adb` component from a comma-separated USB configuration value.
     *
     * `"mtp,adb"` -> `"mtp"`, `"adb"` -> `"none"`, `"mtp"` -> null (nothing to change so the real
     * value passes through untouched). Function-file-system entries are dropped with adb, since
     * `ffs` only exists to carry an adb session.
     */
    fun stripAdb(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.none { it.equals("adb", ignoreCase = true) }) return null
        val kept = parts.filterNot { it.equals("adb", ignoreCase = true) || it.equals("ffs", ignoreCase = true) }
        return if (kept.isEmpty()) "none" else kept.joinToString(",")
    }
}
