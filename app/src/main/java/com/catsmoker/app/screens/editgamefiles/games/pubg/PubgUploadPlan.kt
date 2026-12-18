package com.catsmoker.app.screens.editgamefiles.games.pubg

import com.catsmoker.app.R

import com.catsmoker.app.screens.editgamefiles.model.GameUploadFormat
import com.catsmoker.app.screens.editgamefiles.model.GameUploadTarget

/**
 * The two files the PUBG-family editor genuinely accepts from the user, with their
 * package-specific destinations and format rules.
 *
 * The old upload card offered one untyped picker and always wrote `Active.sav`, so a user who
 * picked `UserCustom.ini` silently replaced the save. This plan is the single source for the
 * target list, the destination path, format validation, and the merge that keeps the device's
 * `[BackUp DeviceProfile]` tail. PUBG variants differ only by package in the two paths, which
 * is why the caller supplies the package rather than duplicating a table in the ViewModel.
 */
object PubgUploadPlan {

    /** Header every real `UserCustom.ini` carries — one literals owner, [PubgUserCustom]. */
    const val USER_CUSTOM_HEADER = PubgUserCustom.ACTIVE_SECTION

    // The largest checked-in save is under 8 KiB and the largest INI under 5 KiB.
    // Leave room for later game versions without accepting arbitrary document sizes.
    internal fun uploadLimit(format: GameUploadFormat): Int = when (format) {
        GameUploadFormat.GVAS_SAVE -> 2 * 1024 * 1024
        GameUploadFormat.USER_CUSTOM_INI -> 256 * 1024
    }

    fun saveDir(packageName: String): String =
        "/Android/data/$packageName/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/SaveGames/"

    fun userCustomDir(packageName: String): String =
        "/Android/data/$packageName/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Config/Android/"

    /** The supported upload types in display order. */
    fun targets(packageName: String): List<GameUploadTarget> = listOf(
        GameUploadTarget(
            labelRes = R.string.gf_file_active_sav,
            fileName = "Active.sav",
            directory = saveDir(packageName),
            format = GameUploadFormat.GVAS_SAVE
        ),
        GameUploadTarget(
            labelRes = R.string.gf_file_usercustom_ini,
            fileName = "UserCustom.ini",
            directory = userCustomDir(packageName),
            format = GameUploadFormat.USER_CUSTOM_INI
        )
    )

    enum class Invalid {
        EMPTY,
        /** The picked file does not start with the UE4 `GVAS` magic. */
        NOT_GVAS,
        /** A text file without PUBG's own `[UserCustom DeviceProfile]` section. */
        NOT_USER_CUSTOM_INI
    }

    /** Validates the picked bytes against the selected target's real format. */
    fun validate(bytes: ByteArray, format: GameUploadFormat): Invalid? = when (format) {
        GameUploadFormat.GVAS_SAVE -> when {
            bytes.isEmpty() -> Invalid.EMPTY
            !bytes.startsWithGvas() -> Invalid.NOT_GVAS
            else -> null
        }
        GameUploadFormat.USER_CUSTOM_INI -> {
            // The structural rules live in PubgUserCustom.inspect so the profile push, the custom
            // upload and the tests share one definition. Beyond section order it rejects a
            // `+CVars=` line whose body is empty, odd-length or not upper-case hex, and a
            // duplicate line — each of which would otherwise be written into the game's config.
            if (bytes.isEmpty()) Invalid.EMPTY
            else if (!PubgUserCustom.inspect(bytes).isUsable) Invalid.NOT_USER_CUSTOM_INI
            else null
        }
    }

    /**
     * Bytes to write. A save is the user's file verbatim. An INI contributes only its active
     * section; the destination's own `[BackUp DeviceProfile]` tail wins, exactly as the
     * bundled profile path does. An imported file may itself carry a backup section from
     * another device — that section is deliberately discarded.
     */
    fun payload(
        imported: ByteArray,
        existing: ByteArray?,
        format: GameUploadFormat
    ): ByteArray = when (format) {
        GameUploadFormat.GVAS_SAVE -> imported
        GameUploadFormat.USER_CUSTOM_INI -> {
            val text = imported.toString(Charsets.UTF_8)
            val backup = text.indexOf(PubgUserCustom.BACKUP_SECTION)
            val active = if (backup >= 0) text.substring(0, backup) else text
            PubgUserCustom.mergePreservingBackup(existing, active.toByteArray(Charsets.UTF_8))
        }
    }

    private fun ByteArray.startsWithGvas(): Boolean {
        val magic = "GVAS".toByteArray(Charsets.US_ASCII)
        if (size < magic.size) return false
        return magic.indices.all { this[it] == magic[it] }
    }
}
