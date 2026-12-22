package com.catsmoker.app.screens.gaming.mode

/**
 * Whether a kernel node recorded in the pre-activation snapshot has to be written back on
 * deactivation, kept pure so the rule is unit-tested instead of only observable on a phone.
 *
 * Every apply path that touches a kernel node is root-gated
 * ([GamingEngine]'s Snapdragon ceilings, governor, input boost, storage and VM watermark writes all
 * return early without root), so on a device whose privilege is **Shizuku only** this session wrote
 * none of them. A recorded node whose value reads differently afterwards was moved by the phone's
 * own performance service, not by us: measured on a POCO X3 NFC (Android 15, Shizuku without root),
 * `policy6/scaling_max_freq` was 1209600 at capture and 2304000 by the time Gaming Mode was turned
 * off. Treating that as a leftover made deactivation report a restore it could not perform, which
 * keeps the session open forever and blocks the next activation.
 */
object KernelNodeRestore {

    /** What deactivation does with one recorded node. */
    enum class Action {
        /** The node still holds its prior — nothing could have changed it. */
        SKIP_UNCHANGED,

        /** The value differs but this session cannot have written it (no root) — leave it alone. */
        SKIP_NOT_OURS,

        /** Write the prior back and verify it. */
        WRITE
    }

    fun decide(current: String?, prior: String, rootAvailable: Boolean): Action = when {
        current != null && current.trim() == prior.trim() -> Action.SKIP_UNCHANGED
        !rootAvailable -> Action.SKIP_NOT_OURS
        else -> Action.WRITE
    }
}
