package com.catsmoker.app.screens.gaming.mode

/**
 * What a device's own property dump says its vendor stack is.
 *
 * Only the Gaming Mode report needs this, and only to choose the reason line for a vendor-only
 * control that is absent: "only on Qualcomm devices" is a false claim on a Qualcomm device whose
 * ROM ships without the control, which is exactly what the POCO X3 NFC (SM7150, HyperOS,
 * Android 15, 2026-11-27) demonstrated.
 */
internal data class VendorStack(val qualcomm: Boolean, val mediaTek: Boolean)

/**
 * Reads the vendor out of a `getprop` dump.
 *
 * The dump is the measured fact rather than a curated chipset list: a Qualcomm device carries
 * `ro.vendor.qti.*` because its whole vendor stack defines them, and a MediaTek one carries
 * `ro.vendor.mediatek.*` plus an `mt…` hardware name. Both markers are absent on any other vendor,
 * which is the answer the reason lines need — not knowing is handled by the caller passing null.
 */
internal fun detectVendorStack(dump: String): VendorStack = VendorStack(
    qualcomm = dump.contains("[ro.vendor.qti."),
    mediaTek = dump.contains("[ro.vendor.mediatek.") || MEDIATEK_HARDWARE_NAME.containsMatchIn(dump)
)

/**
 * MediaTek's `ro.hardware` is the SoC's own MT number (`mt6789`, `mt6893`, …), printed exactly as
 * the kernel names the board. Anchored on the closing bracket so `[ro.hardware]: [mt…]` cannot match
 * a value that merely starts with "mt".
 */
private val MEDIATEK_HARDWARE_NAME = Regex("""\[ro\.hardware]: \[mt\d[^]]*]""")
