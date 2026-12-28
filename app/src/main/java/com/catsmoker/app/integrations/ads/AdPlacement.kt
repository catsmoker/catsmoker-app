package com.catsmoker.app.integrations.ads

/**
 * Where on a screen a banner sits, as far as ad reporting is concerned.
 *
 * Lives in `main` because it is the vocabulary shared screens pass to the
 * variant banner: the two variants are a same-FQN pair and cannot reference
 * each other's types, so the placement enum is the only part of the seam both
 * sides can name. It carries no SDK knowledge — the `playstore` banner maps it
 * to its own AdMob unit, the `full` banner ignores it (Start.io has no per-unit
 * reporting).
 *
 * One unit per placement, not one unit per screen family: AdMob reports
 * impressions, eCPM and match rate per ad unit, so a shared unit would blend a
 * pinned bottom banner with the portrait slot and hide which placement actually
 * earns. Collapsing them back into one unit would erase that split.
 *
 * The list is exhaustive on purpose. Every banner the app draws names a case
 * here, so the ad unit for a placement is decided in exactly one place —
 * `unitIdFor` in the `playstore` banner — and a new banner cannot reach AdMob
 * with an ID nobody accounted for.
 */
enum class AdPlacement {
    /** Home, portrait phones: the bottom slot under the quick actions. */
    HOME_PORTRAIT,

    /** Home, expanded window (tablet/desktop): the slot inside the dashboard grid. */
    HOME_EXPANDED,

    /** Home, landscape phones: the banner pinned to the window edge. */
    HOME_LANDSCAPE,

    /** Gaming Tools, appended to the tool list. Inline-height banner. */
    GAMING_TOOLS,

    /** About screen. Inline-height banner. */
    ABOUT,

    /** Spoofing & Hooks (Full only). Pinned to the bottom of the screen. */
    SPOOF_DEVICE,
}
