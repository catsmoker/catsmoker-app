package com.catsmoker.app.screens.spoofing.hooks

/**
 * Package gate shared by the universal engine hooks (Unity FPS delivery, Unreal GPM tier hook).
 *
 * The user's "any game" switch is consent for games only. The module is loaded into every
 * scoped process, and LSPosed/Vector can widen a scope by hand, so a package has to pass three
 * gates before a universal hook may install into it:
 *
 * 1. it is not CatSmoker itself ([OWN_PACKAGE]) — diagnostics read real hardware;
 * 2. it is not on [XposedConfig.NEVER_SPOOF_PACKAGES] — banking and root/privilege infrastructure
 *    must never be touched, even by a universal switch;
 * 3. its package name is not under a framework / system / OEM namespace
 *    ([SYSTEM_PACKAGE_PREFIXES]) and, when the package manager answered, it does not carry the
 *    platform's `FLAG_SYSTEM` bit.
 *
 * A failed package-manager lookup passes `systemFlagged = null`: the prefix gates still hold
 * (no package-manager call needed) and an unknown app is treated as a normal app rather than as
 * a system package — the same fallback the module has always used.
 *
 * Kept free of `android.*` types so the deny list is pinned by JVM unit tests.
 */
object UniversalHookGate {

    /** Must match the `applicationId` of the full and Play builds. */
    const val OWN_PACKAGE = "com.catsmoker.app"

    /**
     * Framework, SystemUI, GMS and OEM namespaces the universal hooks must never touch.
     * No package in these namespaces is a Unity/Unreal game, and a module hook there is a
     * stability risk the user's "any game" switch does not cover.
     */
    val SYSTEM_PACKAGE_PREFIXES: List<String> = listOf(
        "android",
        "com.android.",
        "com.google.android.",
        "com.samsung.android.",
        "com.sec.android.",
        "com.oneplus.",
        "com.coloros.",
        "com.oplus.",
        "com.miui.",
        "com.xiaomi.",
        "com.huawei.",
        "com.hihonor.",
        "com.qualcomm.",
        "com.mediatek."
    )

    /**
     * Whether a package may receive a universal engine hook.
     *
     * @param packageName package the module is loading into.
     * @param systemFlagged true when the package manager reported `FLAG_SYSTEM`; false when it
     *   reported a normal app; null when the lookup failed and only the name gates apply.
     */
    fun isTargetable(
        packageName: String,
        systemFlagged: Boolean?,
        neverSpoof: Set<String> = XposedConfig.NEVER_SPOOF_PACKAGES
    ): Boolean {
        if (packageName.isEmpty()) return false
        if (packageName == OWN_PACKAGE) return false
        if (packageName in neverSpoof) return false
        if (SYSTEM_PACKAGE_PREFIXES.any { packageName.startsWith(it) }) return false
        return systemFlagged != true
    }
}
