package com.catsmoker.app.screens.editgamefiles.games.pubg

import com.catsmoker.app.screens.editgamefiles.model.GameProfile
import com.catsmoker.app.screens.editgamefiles.model.GameUploadFormat

/**
 * What pushing a profile would do to the file the device holds right now — decided without
 * writing anything.
 *
 * The three PUBG delivery channels all end in `ProfilePushPlan.resolve`, so this object asks the
 * same question with the same inputs: the file already on the device, the bundled asset, and the
 * profile. Its answer is the one the user has never been shown: a `UserCustom.ini` profile is a
 * replacement, not a merge, and on a live 4.6.0 file it drops 23 of the 43 active lines the game
 * wrote (see [PubgUserCustom.preview]). A save profile is the opposite shape — it rewrites two or
 * three named ints inside the player's own file and leaves everything else alone.
 *
 * Both counts are reported rather than a single "will apply" fact, because the numbers are what
 * make the two shapes distinguishable to someone deciding whether to press the button.
 */
object PubgProfilePreview {

    /** The write shape the selected profile has on this device. */
    enum class Operation {
        /** No device file yet — the profile is written as-is and the game adopts it on launch. */
        SEED,

        /** `UserCustom.ini`: the active section is replaced, the game's backup tail is kept. */
        REPLACE_ACTIVE_SECTION,

        /** `Active.sav`: the named ints are patched inside the player's own save. */
        PATCH_FIELDS,

        /** The profile has nothing to change over this file; a write would be a no-op. */
        NO_CHANGE,

        /**
         * `UserSettings.ini`: only the two named CVar sections are rewritten. Unlike
         * [REPLACE_ACTIVE_SECTION] this is not a replacement — every other section of the file
         * keeps its bytes, so the counts here are section keys, not cvar lines.
         */
        MERGE_SECTIONS
    }

    data class Result(
        val operation: Operation,
        val format: GameUploadFormat,
        /** Entries the profile carries (cvar lines, or edited fields for a save). */
        val profileEntries: Int = 0,
        /** Entries the destination's active section holds today. */
        val currentEntries: Int = 0,
        /** Entries both sides carry, by their exact line (a save's edited fields, by name). */
        val sharedEntries: Int = 0,
        /** Entries the write introduces that the file does not hold today. */
        val addedEntries: Int = 0,
        /** Entries the file holds today that the write removes. */
        val removedEntries: Int = 0,
        /** True when the game's own `[BackUp DeviceProfile]` section survives the write. */
        val keepsBackupTail: Boolean = false,
        /** Line ending the write will use — the destination's own, or the profile's for a seed. */
        val newline: String = "\n",
        /** Why the profile itself cannot be written (null when it is structurally valid). */
        val profileProblem: PubgUserCustom.Problem? = null,
        /**
         * Why the destination cannot be trusted as a write target, when it is a real file the
         * checker does not recognise. Informational: the write path refuses on its own rules,
         * and a seed (no file) is not a problem.
         */
        val destinationProblem: PubgUserCustom.Problem? = null,
        /** GVAS layout the destination carries, for a save profile (null for an INI). */
        val saveLayout: PubgSavePatcher.SaveLayout? = null,
        /**
         * Identity of the device file this result was measured against, or null when the game had
         * not written one. [PubgWriteGuard] compares it with the file the write is about to
         * overwrite, so a preview cannot be applied to bytes it never described.
         */
        val source: PubgWriteGuard.Fingerprint? = null,
        /** The save fields whose on-device value differs, as `Name: old -> new`. */
        val changedFields: List<String> = emptyList(),
        /** Field-level reasons the patcher would refuse the write; empty when it would go ahead. */
        val refusal: Map<String, String> = emptyMap()
    ) {
        /** True when an existing configuration is being rewritten rather than created. */
        val replacesExisting: Boolean
            get() = operation == Operation.REPLACE_ACTIVE_SECTION || operation == Operation.PATCH_FIELDS

        /** True when the write removes entries the file holds today. */
        val isDestructive: Boolean get() = removedEntries > 0

        /** Destructive replacements ask once before the method chooser opens. */
        val needsConfirmation: Boolean get() = isDestructive

        /** True when the write would go ahead: valid profile, no refusal, something to change. */
        val isApplicable: Boolean
            get() = profileProblem == null && refusal.isEmpty() && operation != Operation.NO_CHANGE
    }

    /**
     * @param existing the file on the device, or null/empty when the game has not written it.
     * @param asset the bundled profile's bytes (already through the device-model transform).
     * @param profile the selected profile, or null for a config with no profile list.
     * @param requiresDeviceModel true for a template that names this device (Genshin).
     */
    fun of(
        existing: ByteArray?,
        asset: ByteArray,
        profile: GameProfile?,
        requiresDeviceModel: Boolean
    ): Result {
        // Only the PUBG shapes are measured; a model-named template has no structure to count.
        if (requiresDeviceModel) return Result(Operation.SEED, GameUploadFormat.USER_CUSTOM_INI)

        val present = existing != null && existing.isNotEmpty()

        // Checked before the preserve branch: both generated PUBG profiles set
        // `preserveDeviceProfileBackup`, but only `UserCustom.ini` is a section *replacement*
        // guarded by a backup tail. `UserSettings.ini` is a plain-text merge of two CVar
        // sections, so measuring it as a UserCustom replacement would report entries and
        // dropped lines that do not exist in that file.
        if (profile?.targetFile == PubgUserSettings.FILE_NAME) {
            val measure = PubgUserSettings.measure(existing, asset)
            return Result(
                operation = Operation.MERGE_SECTIONS,
                format = GameUploadFormat.USER_CUSTOM_INI,
                profileEntries = measure.sectionKeys,
                currentEntries = measure.matchedKeys,
                sharedEntries = measure.matchedKeys - measure.changedKeys,
                addedEntries = measure.changedKeys,
                removedEntries = 0,
                keepsBackupTail = false,
                newline = measure.newline,
                source = measure.source?.let(PubgWriteGuard::of)
            )
        }

        if (profile?.preserveDeviceProfileBackup == true) {
            val profileCheck = PubgUserCustom.inspect(asset)
            val destinationCheck = existing?.takeIf { it.isNotEmpty() }?.let(PubgUserCustom::inspect)
            val measure = PubgUserCustom.preview(existing?.takeIf { it.isNotEmpty() }, asset)
            val shared = (measure.deviceLines - measure.droppedLines).coerceAtLeast(0)
            return Result(
                operation = if (present) Operation.REPLACE_ACTIVE_SECTION else Operation.SEED,
                format = GameUploadFormat.USER_CUSTOM_INI,
                profileEntries = measure.profileLines,
                currentEntries = measure.deviceLines,
                sharedEntries = shared,
                addedEntries = (measure.profileLines - shared).coerceAtLeast(0),
                removedEntries = measure.droppedLines,
                keepsBackupTail = measure.hasBackupSection,
                newline = destinationCheck?.newline ?: profileCheck.newline,
                profileProblem = profileCheck.problem,
                destinationProblem = destinationCheck?.problem,
                source = existing?.takeIf { it.isNotEmpty() }?.let(PubgWriteGuard::of)
            )
        }

        val edits = profile?.saveEdits.orEmpty()
        if (!present) {
            return Result(
                operation = Operation.SEED,
                format = GameUploadFormat.GVAS_SAVE,
                profileEntries = edits.size
            )
        }
        val save = existing ?: ByteArray(0)
        if (edits.isEmpty()) {
            // The bundled asset would replace a save the game already wrote. Nothing here owns
            // that decision, and ProfilePushPlan refuses it for the same reason.
            return Result(
                operation = Operation.NO_CHANGE,
                format = GameUploadFormat.GVAS_SAVE,
                saveLayout = PubgSavePatcher.read(save).layout()
            )
        }

        val read = PubgSavePatcher.read(save)
        // Name and both values, because a count alone does not tell a player whether 6 -> 8 is
        // the change they meant. A field the save does not carry reads as "absent -> value".
        val changed = edits.mapNotNull { (name, value) ->
            val current = (read.fields[name] as? PubgSavePatcher.FieldOutcome.Value)?.value
            when {
                current == value -> null
                current == null -> "$name: absent -> $value"
                else -> "$name: $current -> $value"
            }
        }

        return when (val patch = PubgSavePatcher.patch(save, edits)) {
            is PubgSavePatcher.PatchResult.Ok -> Result(
                operation = Operation.PATCH_FIELDS,
                format = GameUploadFormat.GVAS_SAVE,
                profileEntries = edits.size,
                currentEntries = edits.size,
                sharedEntries = edits.size - changed.size,
                addedEntries = changed.size,
                removedEntries = 0,
                saveLayout = read.layout(),
                changedFields = changed,
                source = PubgWriteGuard.of(save)
            )
            is PubgSavePatcher.PatchResult.Refused -> Result(
                operation = Operation.PATCH_FIELDS,
                format = GameUploadFormat.GVAS_SAVE,
                profileEntries = edits.size,
                currentEntries = edits.size,
                saveLayout = read.layout(),
                changedFields = changed,
                refusal = patch.reasons,
                source = PubgWriteGuard.of(save)
            )        }
    }
}
