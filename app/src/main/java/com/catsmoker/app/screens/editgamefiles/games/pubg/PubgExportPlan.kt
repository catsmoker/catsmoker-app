package com.catsmoker.app.screens.editgamefiles.games.pubg

import com.catsmoker.app.screens.editgamefiles.model.GameConfig
import com.catsmoker.app.screens.editgamefiles.model.GameProfile
import com.catsmoker.app.screens.editgamefiles.model.GameUploadFormat
import com.catsmoker.app.screens.editgamefiles.storage.ProfilePushPlan

/**
 * A detached copy of what a profile push would write — the one capability the closed-source
 * reference had and this editor did not.
 *
 * The payload is decided by [ProfilePushPlan], the same object every delivery channel uses, so an
 * export can never be a different file from the one APPLY would land. What differs is the
 * destination: the bytes go to a document the user picks through the Storage Access Framework and
 * the game's own file is never touched. That is what makes export the safe way to look at a
 * profile on a device with no privileged channel, and the way to move a tuned configuration
 * between installs without a write.
 *
 * The file name keeps the game's own name and extension (`Active.sav`, `UserCustom.ini`) behind a
 * `catsmoker_<variant>_` prefix, so a document provider cannot mislabel the type and a user can
 * tell two variants' exports apart.
 */
object PubgExportPlan {

    /** A provider may rewrite a text file's bytes; the opaque binary type keeps both formats intact. */
    const val MIME_TYPE = "application/octet-stream"

    data class Plan(
        val fileName: String,
        val format: GameUploadFormat,
        val bytes: ByteArray
    ) {
        override fun equals(other: Any?): Boolean = other is Plan &&
            fileName == other.fileName && format == other.format && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = 31 * (31 * fileName.hashCode() + format.hashCode()) + bytes.contentHashCode()
    }

    sealed interface Outcome {
        data class Ready(val plan: Plan) : Outcome
        data class Refused(val reasons: Map<String, String>) : Outcome
        data object NothingToApply : Outcome
    }

    /** `Active.sav` for a save profile, `UserCustom.ini` for the device-profile merge. */
    fun formatOf(profile: GameProfile?): GameUploadFormat =
        if (profile?.preserveDeviceProfileBackup == true) {
            GameUploadFormat.USER_CUSTOM_INI
        } else {
            GameUploadFormat.GVAS_SAVE
        }

    /**
     * `catsmoker_<package token>_<target name>` — the token is the package's last segment
     * (`ig`, `krmobile`, `imobile`), which is what tells two installed variants apart.
     */
    fun fileName(config: GameConfig, profile: GameProfile?): String {
        val target = profile?.targetFile ?: config.saveFile
        val token = config.packageName.substringAfterLast('.')
        return "catsmoker_${token}_$target"
    }

    /**
     * The bytes an export would carry for [profile] over [existing].
     *
     * @param existing the device's current file, or null when it has not written one. Only the
     * profiles that need it ([ProfilePushPlan.needsExistingFile]) should supply it.
     */
    fun plan(
        config: GameConfig,
        profile: GameProfile?,
        existing: ByteArray?,
        asset: ByteArray
    ): Outcome = when (val resolved = ProfilePushPlan.resolve(
        existing = existing,
        asset = asset,
        profile = profile,
        requiresDeviceModel = config.requiresDeviceModel
    )) {
        is ProfilePushPlan.Result.Bytes -> Outcome.Ready(
            Plan(fileName(config, profile), formatOf(profile), resolved.bytes)
        )
        is ProfilePushPlan.Result.Refused -> Outcome.Refused(resolved.fieldReasons)
        ProfilePushPlan.Result.NothingToApply -> Outcome.NothingToApply
    }

    /**
     * A completed inline editor patch, offered as a detached copy.
     *
     * Same file name and format as the profile export, but the bytes come from the editor's own
     * patch instead of a bundled asset. The editor reaches this only through the same
     * [PubgSavePatcher.patch] the APPLY button uses, so `FIELD_RANGES`, the layout check and the
     * all-or-nothing refusal apply to an export exactly as they do to a write.
     */
    fun planPatched(config: GameConfig, patched: ByteArray): Plan =
        Plan(fileName(config, null), GameUploadFormat.GVAS_SAVE, patched)

    /**
     * True when what the provider stored is exactly what was written. A truncated or rewritten
     * document is the one failure mode a user-chosen destination adds, and it is checked rather
     * than assumed.
     */
    fun verify(exported: ByteArray?, expected: ByteArray): Boolean =
        exported != null && exported.contentEquals(expected)
}
