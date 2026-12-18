package com.catsmoker.app.telemetry.model

import com.catsmoker.app.R

import androidx.annotation.StringRes

/**
 * Why a metric holds the value it holds.
 *
 * A reading that could not be taken carries one of these instead of a number, so the UI can say
 * what happened rather than print a 0 the device never reported.
 *
 * @param labelRes string resource the UI shows in place of a value — a resource, not text,
 *   so the dashboard and the overlay report the reason in the app language.
 */
enum class MetricReadStatus(@StringRes val labelRes: Int) {
    /** No reading has been taken yet. */
    Loading(R.string.core_read_loading),

    /** A real value was read. */
    Ok(R.string.core_read_ok),

    /** The source answered, but with nothing in it. */
    EmptyOutput(R.string.core_read_empty),

    /** The source answered with something that could not be read as a value. */
    ParseFailed(R.string.core_read_parse),

    /**
     * The source exists, but reaching it needs root or Shizuku and neither is available in a form
     * this app can use. Kept as one value for call sites that cannot tell the two apart; the
     * specific states below are preferred wherever the reason is known.
     */
    PrivilegeDenied(R.string.core_read_privilege),

    /** Shizuku is installed but not running, so its diagnostic channel cannot be opened. */
    ShizukuDisconnected(R.string.core_read_shizuku_disconnected),

    /** Shizuku is running but this app has not been granted access to it. */
    ShizukuUnauthorized(R.string.core_read_shizuku_unauthorized),

    /** The device is rooted, but this app has not been granted (or has lost) superuser access. */
    RootUnauthorized(R.string.core_read_root_unauthorized),

    /** A normal Android permission this metric needs has not been granted. */
    PermissionRequired(R.string.core_read_permission),

    /** The window does not hold enough samples yet for the statistic to mean anything. */
    InsufficientSamples(R.string.core_read_collecting),

    /** A read failed this once — a provider transition or a transient kernel error. */
    TemporarilyUnavailable(R.string.core_read_temporarily),

    /** This Android version does not expose the API the metric needs. */
    AndroidVersionUnsupported(R.string.core_read_android_unsupported),

    /** This hardware or kernel does not expose the value at all. */
    Unsupported(R.string.core_read_unsupported),

    /**
     * Privilege is in place and the command ran, but nothing in the answer belongs to the app in
     * front: it has no layer SurfaceFlinger attributes frames to (a menu, a launcher, a game that
     * has not presented yet), or the platform collected no per-layer statistics for it.
     *
     * This is the state that must NOT be reported as a privilege problem — the privilege is already
     * granted, and asking for it again is what made the frame-rate row look broken on a phone whose
     * Shizuku access was working.
     */
    NoRenderingSurface(R.string.core_read_no_surface);
}
