package com.catsmoker.app.screens.gaming.display

/**
 * One way of moving a display's rate.
 *
 * These are mechanisms, not features, and several of them can be present on the same
 * phone. The engine tries the ones the device actually supports and reports which one
 * did the work, because "it worked" is not the useful fact — "it worked through the
 * composer, and the settings key was ignored" is.
 */
enum class DisplayBackend {
    /** AOSP `system:min_refresh_rate` / `peak_refresh_rate`. Every device, app or shell UID. */
    STANDARD_SETTINGS,

    /** A vendor settings key that replaces or overrides the AOSP pair on that skin. */
    OEM_SETTINGS,

    /**
     * `SurfaceControl.setDesiredDisplayModeSpecs` through the composer.
     *
     * The public-in-shape route to a *mode* (not just a preference), gated on
     * `ACCESS_SURFACE_FLINGER`, which the shell UID holds and an ordinary app does not.
     */
    DISPLAY_MODE_SPECS
}

/**
 * The UID compatibility matrix, as the mechanism table the UI shows advanced users.
 *
 * Each row is a mechanism and which identities can drive it. The values are the result of
 * reading the platform's own checks rather than trial and error:
 *
 * - `min_refresh_rate`/`peak_refresh_rate` are `Settings.System` rows: the app needs
 *   `WRITE_SETTINGS`, or the shell UID writes them through `settings put`.
 * - `setDesiredDisplayModeSpecs` is gated on `ACCESS_SURFACE_FLINGER`
 *   (`SurfaceComposerAIDL::checkAccessPermission`). That permission is declared by
 *   `com.android.shell` and by the platform, so `shell`, `system` and `root` hold it; an
 *   ordinary app does not.
 * - The SurfaceFlinger debug backdoor (codes 1000+ — force composite, mode set, and the
 *   "show refresh rate" overlay) is gated on `HARDWARE_TEST`, which is `signature` only.
 *   The shell UID does **not** hold it, so that family is genuinely out of reach without
 *   root/system, however hidden the API is.
 *
 * Legacy Samsung pacesetter/DeX restore is handled only for snapshots written by older builds;
 * those mechanisms are not part of the current probe, planner or capability matrix.
 */
object UidMatrix {

    data class Row(
        val mechanism: String,
        val app: Boolean,
        val shell: Boolean,
        val system: Boolean,
        val root: Boolean,
        val note: String
    )

    val rows: List<Row> = listOf(
        Row(
            mechanism = "min_refresh_rate / peak_refresh_rate",
            app = true, shell = true, system = true, root = true,
            note = "WRITE_SETTINGS for the app; `settings put` otherwise"
        ),
        Row(
            mechanism = "setDesiredDisplayModeSpecs",
            app = false, shell = true, system = true, root = true,
            note = "ACCESS_SURFACE_FLINGER; held by com.android.shell"
        ),
        Row(
            mechanism = "SurfaceFlinger debug backdoor (1000+)",
            app = false, shell = false, system = true, root = true,
            note = "HARDWARE_TEST is signature-only; includes the refresh overlay"
        ),
        Row(
            mechanism = "sysfs display nodes",
            app = false, shell = false, system = false, root = true,
            note = "SELinux never grants these to shell"
        )
    )
}
