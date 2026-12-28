package com.catsmoker.app.screens.spoofing.hooks

/**
 * Package gate shared by the universal engine hooks (Unity FPS delivery, Unreal GPM tier hook).
 *
 * The user's "any game" switch is consent for games only. The module is loaded into every
 * scoped process, and LSPosed/Vector can widen a scope by hand, so a package has to pass four
 * gates before a universal hook may install into it:
 *
 * 1. it is not CatSmoker itself ([OWN_PACKAGE]) — diagnostics read real hardware;
 * 2. it is not on [XposedConfig.NEVER_SPOOF_PACKAGES] — banking and root/privilege infrastructure
 *    must never be touched, even by a universal switch;
 * 3. it is not in the user's Safe Mode list ([safeModePackages]) — Safe Mode skips both device
 *    spoofing and universal memory hooks so the app runs untouched;
 * 4. its package name is not under a framework / system / OEM namespace
 *    ([SYSTEM_PACKAGE_PREFIXES]) and, when the package manager answered, it does not carry the
 *    platform's `FLAG_SYSTEM` bit.
 *
 * A failed package-manager lookup passes `systemFlagged = null`: the prefix gates still hold
 * (no package-manager call needed) and an unknown app is treated as a normal app rather than as
 * a system package — the same fallback the module has always used.
 *
 * Kept free of `android.*` types so the deny list and Safe Mode parsing are pinned by JVM tests.
 */
object UniversalHookGate {

    /** Must match the `applicationId` of the full and Play builds. */
    const val OWN_PACKAGE = "com.catsmoker.app"

    /** Android package name: at least two dot-separated segments starting with a letter. */
    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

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
     * Parses a comma- or newline-delimited Safe Mode package list from `Settings.Global` or
     * profile properties.
     *
     * Trims whitespace, skips empty and malformed entries, and deduplicates while preserving
     * insertion order.
     */
    fun parseSafeModePackages(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        val out = LinkedHashSet<String>()
        raw.split(',', '\n').forEach { token ->
            val trimmed = token.trim()
            if (PACKAGE_NAME_REGEX.matches(trimmed)) {
                out.add(trimmed)
            }
        }
        return out
    }

    /**
     * Canonical comma-separated form written to `Settings.Global` for [parseSafeModePackages].
     * Returns an empty string when no valid entries remain.
     */
    fun formatSafeModePackages(packages: Collection<String>): String =
        packages.asSequence()
            .map(String::trim)
            .filter { PACKAGE_NAME_REGEX.matches(it) }
            .distinct()
            .sorted()
            .joinToString(",")

    /**
     * Whether a package may receive a universal engine hook.
     *
     * @param packageName package the module is loading into.
     * @param systemFlagged true when the package manager reported `FLAG_SYSTEM`; false when it
     *   reported a normal app; null when the lookup failed and only the name gates apply.
     * @param safeModePackages packages opted out through Safe Mode (skips both spoofing and
     *   universal memory hooks).
     */
    fun isTargetable(
        packageName: String,
        systemFlagged: Boolean?,
        neverSpoof: Set<String> = XposedConfig.NEVER_SPOOF_PACKAGES,
        safeModePackages: Set<String> = emptySet()
    ): Boolean {
        if (packageName.isEmpty()) return false
        if (packageName == OWN_PACKAGE) return false
        if (packageName in neverSpoof) return false
        if (packageName in safeModePackages) return false
        if (SYSTEM_PACKAGE_PREFIXES.any { packageName.startsWith(it) }) return false
        return systemFlagged != true
    }
}
