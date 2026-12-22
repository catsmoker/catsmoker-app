package com.catsmoker.app.screens.gaming.mode

import com.google.gson.Gson

/**
 * The user's real system state, read once *before* Gaming Mode writes anything.
 *
 * Every field is either the value the device actually held or null for "we could not read it, so do
 * not touch it on the way back". Nothing here is a default this app assumed — restoring an assumed
 * value would silently overwrite a preference the user had set deliberately.
 *
 * DNS is not part of this contract. Android owns resolver configuration through the network's
 * `LinkProperties` and the Private DNS setting, and Gaming Mode never writes a resolver value, so
 * there is nothing of its own to put back. A snapshot written by an older build may still carry a
 * `dnsServers` entry; Gson drops the unknown field on read, which is exactly the intent: the
 * retired restore step must not run against a device-global file.
 */
data class GamingOptimizationSnapshot(
    /** Null is a legacy session whose wider writes still require recovery. */
    val preparationPolicyVersion: Int? = null,
    val displayOverridesOwned: Boolean? = null,
    /**
     * `cmd game list-modes`'s answer for the target package before Gaming Mode touched it
     * (`standard`, `performance`, `battery`, `custom`). Null when no game was targeted, the
     * device predates Android 12, or the ROM would not answer.
     */
    val previousGameMode: String? = null,
    /**
     * The custom game-manager intervention (`cmd game set --fps …`) the package already carried,
     * as `cmd game list-configs` reported it before activation — `null` when there was none.
     *
     * A mode switch alone does not undo a custom entry: `cmd game reset` clears it. Recording
     * whether one existed is what lets the revert choose between re-issuing the user's own custom
     * entry and clearing ours, instead of leaving a `mode 4` row behind.
     */
    val previousGameCustomFps: Int? = null,
    /** The custom entry's render scale, restored with [previousGameCustomFps]. */
    val previousGameCustomScaling: Float? = null,
    val activeGamePackage: String?,
    val activeGameUid: Int?,
    val timestamp: Long,
    val minRefreshRate: SettingValue?,
    val peakRefreshRate: SettingValue?,
    val touchResponseSpeed: SettingValue?,
    /**
     * `system pointer_speed` (-7..+7, stock 0) as it was before Gaming Mode set the user's
     * touch-speed choice. null means unreadable (or predates the choice feature in an old
     * snapshot) — the revert then leaves the key alone rather than restoring an assumption.
     */
    val pointerSpeed: SettingValue? = null,
    val userPreferredDisplayModeId: SettingValue?,
    val affectedPackages: Set<String>?,
    val uidWhitelistedBefore: Boolean = false,
    val vivoGameCubeApps: String? = null,
    val vivoSpeedModeApps: String? = null,
    /**
     * The two vivo high-refresh-rate whitelist CSVs (`vivo_high_refresh_rate_apps`,
     * `vivo_screen_refresh_rate_apps_list`) as the device held them, same contract as
     * [vivoGameCubeApps] above: null when there was no game to target or the device is not
     * vivo/iQOO, blank when the key was simply not set. The skin keeps its panel at peak only
     * for apps on these lists, so Gaming Mode appends the game to them on activation and the
     * whole recorded value goes back on the way out.
     */
    val vivoHighRefreshRateApps: String? = null,
    val vivoScreenRefreshRateAppsList: String? = null,
    /**
     * `global vivo_screen_refresh_rate_mode` as the device held it, before Gaming Mode's
     * display-mode lock wrote
     * [com.catsmoker.app.screens.gaming.mode.VivoDisplayMode.REFRESH_RATE_MODE_VALUE]
     * beside the standard
     * `min_refresh_rate`/`peak_refresh_rate` pair. Same null contract as the whitelist CSVs
     * above — null when the device is not vivo/iQOO (or the read failed), blank when the key
     * was simply not set, which the revert turns into a delete.
     */
    val vivoScreenRefreshRateMode: SettingValue? = null,
    val originalRingtoneVolume: Int? = null,
    val originalBrightnessMode: Int? = null,
    val originalRotation: Int? = null,
    /**
     * `global always_finish_activities` as it was — the "Don't keep activities" developer option.
     * Absent (`existed = false`) is the normal case and means "delete it again on the way out".
     */
    val alwaysFinishActivities: SettingValue? = null,
    /**
     * The whole `global activity_manager_constants` CSV as it was, not just the one key inside it
     * that Gaming Mode edits. Restoring the string wholesale is the only way to leave any other
     * constant the user or ROM had set in that CSV untouched.
     */
    val activityManagerConstants: SettingValue? = null,
    /**
     * True when the metered-background restriction was *already* engaged before activation.
     *
     * Gaming Mode then leaves it alone on the way out, because it belongs to the user's own
     * Background Data Restriction switch rather than to this session.
     */
    val backgroundDataRestrictedBefore: Boolean = false,
    /** Read for recovery of sessions written before Gaming Mode kept its own DND record. */
    val originalInterruptionFilter: Int? = null,
    /**
     * The `device_config game_overlay` entry the target game had before Gaming Mode wrote one.
     *
     * `existed = false` is the normal case — most games carry no intervention — and means "delete
     * ours on the way out", which is the reference script `genshun.sh`'s own revert step. A value
     * goes back verbatim, because overwriting another tool's intervention with an assumed "unset"
     * would be the same mistake as restoring an assumed setting over a deliberate one. null means
     * there was no game to target, the device is too old for game interventions, or the read
     * failed — in all three cases the flag is left completely alone.
     */
    val gameOverlay: SettingValue? = null,
    /**
     * Qualcomm's `vendor.gpu.mode` as the vendor booted with it — what Gaming Mode's GPU
     * performance switch puts back on deactivation.
     *
     * `existed = false` is the normal case on every SoC that is not Qualcomm (or whose vendor
     * does not expose the knob): the activation-side gate then skips the switch entirely, so
     * there is nothing to restore. null means the property could not be read at all, and the
     * revert leaves it alone.
     */
    val vendorGpuMode: SettingValue? = null,
    /**
     * `vendor.gfx.low_quality` as it was — the second half of the same Qualcomm switch, restored
     * by the same rule as [vendorGpuMode].
     */
    val vendorGfxLowQuality: SettingValue? = null,
    /**
     * Qualcomm's `debug.vendor.qti.game.fps` as it was before Gaming Mode hinted the panel's
     * measured peak at the vendor's perf framework.
     *
     * `existed = false` is the normal case — nothing defines the property until something sets
     * it — and unlike every other field here, the revert cannot fully honour it: `setprop` can
     * neither create nor delete a property, so a hint that did not exist before is left in
     * place until the next reboot clears the debug property area. The leftover is bounded and
     * stated (see `GamingModeReport.qtiGameFps`) rather than hidden. null means the read failed
     * and the property is left completely alone.
     */
    val debugVendorQtiGameFps: SettingValue? = null,
    /**
     * MediaTek game-mode nodes as they were before Gaming Mode wrote them: GED parameter node
     * path → prior raw value, plus
     * [com.catsmoker.app.screens.gaming.mode.MediaTekGameMode.PPM_POLICY_STATUS_NODE] → the prior
     * status-dump text (restored by re-issuing per-index states parsed from it, since the node
     * reports status rather than re-writable text).
     *
     * Empty is the normal case on every non-MediaTek SoC (and on MediaTek builds without the
     * nodes): the activation-side gate then skips the switch entirely, so there is nothing to
     * restore. Only nodes the device actually had are recorded, so the revert touches nothing
     * it never changed. Older snapshots can omit this map.
     */
    val mediatekGameNodes: Map<String, String>? = null,
    /**
     * Snapdragon widen-only priors as they were before Gaming Mode wrote them: `<policyDir>/scaling_max_freq`
     * → prior kHz text, widened cpuset node path → prior `cpus` body, and — since the kernel-node
     * families joined the channel — the schedutil rate limit / hispeed jump / iowait boost of each
     * policy, `msm_performance`'s touch boost and declared CPU ceilings, every `core_ctl` cluster's
     * floor and ceiling, and `cpu_boost`'s input boost switch and per-CPU `cpu:freq` list. Only
     * nodes the device actually had are recorded, so the revert touches nothing it never changed.
     *
     * Nullable on purpose: Gson materializes objects
     * without running the Kotlin constructor, so a snapshot written before this
     * field existed carries null here rather than the declared default — and a
     * non-null access on that would throw instead of restoring. Every reader
     * uses `.orEmpty()`, so old snapshots behave as "no Snapdragon nodes" and
     * the whole restore still parses rather than failing.
     */
    val snapdragonCpuNodes: Map<String, String>? = null,
    /**
     * `cpu_input_boost` and `/dev/stune` priors: boost-parent node path → prior raw value, for
     * the nodes [com.catsmoker.app.screens.gaming.mode.CpuInputBoostNodes] would write
     * (the master switch, the per-CPU `ib_freqs` body and
     * the dynamic stune boost). Empty/null is the normal case on kernels without the interface —
     * the activation-side gate then skips the family entirely. The static top-app boost is never
     * recorded because it is never written (it is the target's reference, not a knob).
     *
     * Nullable for the same Gson reason as [snapdragonCpuNodes]: an old snapshot carries null, and
     * every reader uses `.orEmpty()` so it behaves as "no input-boost nodes".
     */
    val cpuInputBoostNodes: Map<String, String>? = null,
    /**
     * Per-policy governor priors: `<policyDir>/scaling_governor` → the governor the policy ran
     * before Gaming Mode switched it to `performance`. Recorded only for policies that list
     * `performance` in their own `scaling_available_governors`, so the revert writes back a
     * governor the kernel declared it can run. Null/empty on devices without cpufreq policies.
     */
    val cpuGovernorNodes: Map<String, String>? = null,
    /**
     * The Spectrum profile property this session wrote
     * ([com.catsmoker.app.screens.gaming.mode.SpectrumProfile.PROFILE_PROP] or its
     * vendor twin), or null when the device declares no usable Spectrum interface.
     *
     * The property itself carries the prior value in [spectrumProfile]; it is stored only when
     * the support property confirmed the interface *and* the profile property already existed.
     * That second gate matters: `setprop` cannot delete a `persist.*` property, so writing one
     * that did not exist would be a permanent, reboot-surviving device change no revert could
     * undo. A kernel that advertises support without shipping a profile property is left alone.
     */
    val spectrumProfileProperty: String? = null,
    /** The profile property's prior value, restored verbatim on deactivation. */
    val spectrumProfile: String? = null,
    /**
     * The `/data` block device's queue priors: `read_ahead_kb` node → prior KB text. The device is
     * resolved from `/proc/mounts` at capture time
     * ([com.catsmoker.app.screens.gaming.mode.StorageTuning.dataBlockDeviceName]) and the
     * map is empty when nothing has headroom, so a device already at its queue maximum is never
     * written and old snapshots restore nothing.
     */
    val storageTuningNodes: Map<String, String>? = null,
    /**
     * VM watermark priors: `min_free_kbytes` / `extra_free_kbytes` node → prior KB text, recorded
     * only where [com.catsmoker.app.screens.gaming.mode.MemoryTuning] would raise the
     * value. Empty/null means "no headroom" or an
     * unreadable device fact — the revert then touches nothing.
     */
    val memoryTuningNodes: Map<String, String>? = null
) {
    internal val hasPerGameSettingsToRestore: Boolean
        get() {
            if (activeGamePackage == null) return false
            if (originalRingtoneVolume != null) return true
            return displayOverridesOwned != false &&
                (originalBrightnessMode != null || originalRotation != null)
        }

    internal fun restorePerGameSettings(
        restoreVolume: (Int) -> Boolean,
        restoreBrightnessMode: (Int) -> Boolean,
        restoreRotation: (Int) -> Boolean
    ): GamingOptimizationSnapshot {
        if (!hasPerGameSettingsToRestore) return this
        val restoreDisplay = displayOverridesOwned != false
        return copy(
            originalRingtoneVolume = originalRingtoneVolume?.takeIf { !restoreVolume(it) },
            originalBrightnessMode = originalBrightnessMode?.takeIf { restoreDisplay && !restoreBrightnessMode(it) },
            originalRotation = originalRotation?.takeIf { restoreDisplay && !restoreRotation(it) }
        )
    }

    fun toJson(): String = gson.toJson(this)

    companion object {
        private val gson = Gson()

        fun fromJson(json: String): GamingOptimizationSnapshot? {
            return try { gson.fromJson(json, GamingOptimizationSnapshot::class.java) } catch (_: Exception) { null }
        }
    }
}
