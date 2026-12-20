package com.catsmoker.app.platform.permissions

/**
 * The API-level and flavor support matrix behind [RequirementGate], kept as pure functions so the
 * "supported here or not" decisions can be tested on the JVM without an Android device.
 *
 * A requirement that the installed Android version or distribution cannot satisfy must be
 * reported as [AccessStatus.UNSUPPORTED] rather than shown as a missing grant: offering a button
 * for a permission the platform does not define is the one case where a permission dialog can
 * never lead anywhere.
 */
object RequirementRules {
    /** `BLUETOOTH_CONNECT` exists from Android 12 (API 31); below that Bluetooth is not gated. */
    fun bluetoothRuntimePermissionRequired(sdk: Int): Boolean = sdk >= 31

    /** `POST_NOTIFICATIONS` is a runtime permission from Android 13 (API 33). */
    fun notificationsRuntimePermissionRequired(sdk: Int): Boolean = sdk >= 33

    /** Legacy storage runtime permissions are the only file channel below Android 11 (API 30). */
    fun legacyStorageSupported(sdk: Int): Boolean = sdk <= 29

    /** All-files access needs Android 11+ and a flavor that declares `MANAGE_EXTERNAL_STORAGE`. */
    fun allFilesSupported(sdk: Int, hasAllFilesAccessCapability: Boolean): Boolean =
        sdk >= 30 && hasAllFilesAccessCapability

    /** Which storage requirement applies on this device/flavor, or null when neither can work. */
    fun storageRequirement(sdk: Int, hasAllFilesAccessCapability: Boolean): AppPermission? = when {
        allFilesSupported(sdk, hasAllFilesAccessCapability) -> AppPermission.ALL_FILES
        legacyStorageSupported(sdk) -> AppPermission.LEGACY_STORAGE
        else -> null
    }

    /**
     * Whether a set of requirement statuses permits the action.
     *
     * Only [AccessStatus.GRANTED] counts. [AccessStatus.VERIFYING] is deliberately not treated as
     * either granted or denied: the probe has not answered yet, so the gate must wait instead of
     * flashing a false warning or firing an action on an unverified channel. [AccessStatus.UNSUPPORTED]
     * can never be satisfied by waiting, so it never satisfies the requirement either.
     */
    fun isSatisfied(statuses: List<AccessStatus>): Boolean =
        statuses.isNotEmpty() && statuses.all { it == AccessStatus.GRANTED }

    /** Status to show for a requirement that this device/flavor cannot provide at all. */
    fun unsupportedStatus(): AccessStatus = AccessStatus.UNSUPPORTED
}

/**
 * Partitions evaluated requirements into satisfied / missing / unsupported, including
 * {@link FeatureRequirement.AnyOf} groups. Pure over the supplied evaluator, so the exact
 * grouping rules are testable without a device.
 */
object RequirementClassifier {
    fun classify(
        requirements: List<FeatureRequirement>,
        evaluate: (FeatureRequirement) -> RequirementItem
    ): RequirementReport {
        val satisfied = mutableListOf<RequirementItem>()
        val missing = mutableListOf<RequirementItem>()
        val unsupported = mutableListOf<RequirementItem>()

        fun addSingle(req: FeatureRequirement) {
            val item = evaluate(req)
            when (item.status) {
                AccessStatus.GRANTED -> satisfied.add(item)
                AccessStatus.UNSUPPORTED -> unsupported.add(item)
                else -> missing.add(item)
            }
        }

        for (req in requirements) {
            if (req !is FeatureRequirement.AnyOf) {
                addSingle(req)
                continue
            }
            // "Any one of these": satisfied by the first granted alternative. When none is
            // granted, every alternative the device could actually offer is listed as missing so
            // the dialog shows each path's own grant button, and only alternatives that are
            // impossible everywhere collapse into `unsupported`.
            val items = req.alternatives.map { evaluate(it) }
            val granted = items.firstOrNull { it.status == AccessStatus.GRANTED }
            if (granted != null) {
                satisfied.add(granted)
                continue
            }
            val reachable = items.filter { it.status != AccessStatus.UNSUPPORTED }
            if (reachable.isEmpty()) {
                items.firstOrNull()?.let { unsupported.add(it) }
            } else {
                reachable.forEach { missing.add(it.copy(isAlternative = true)) }
            }
        }

        return RequirementReport(
            requirements = requirements,
            satisfied = satisfied,
            missing = missing,
            unsupported = unsupported
        )
    }
}
