package com.catsmoker.app.screens.editgamefiles.model

import androidx.annotation.StringRes

/**
 * One editable thing about a game, as the Edit Game Files screen offers it.
 *
 * A profile pairs the label the user picks with the bundled asset that carries it. PUBG has
 * four (max-FPS and iPad-view saves, plus the generated `UserCustom.ini` device profile and the
 * generated `UserSettings.ini` audio/water profile); Genshin Impact has one (the tuned
 * `hardware_model_config.json`); PUBG: New State has one whose asset is empty because its file is
 * transformed in place under root (see [GameConfig.rootOnlyIniPath]).
 *
 * The label travels as a string-resource ID, never a resolved string: these configs are built in
 * a ViewModel with the application context, whose locale is frozen at process start, and the
 * ViewModel survives the activity `recreate()` a language switch performs — a resolved label
 * would stay in the previous language no matter what the user picks. The screen resolves the
 * ID with `stringResource`, which always follows the current language.
 *
 * [assetPath] is nullable: when null, the profile is a *generated* profile (PUBG UserCustom.ini,
 * UserSettings.ini) whose bytes are produced by the app at push time from the user's selected
 * options. A generated profile cannot seed a missing device file (no bundled asset to write),
 * but it can patch/merge into an existing device file.
 */
data class GameProfile(
    @StringRes val labelRes: Int,
    val assetPath: String? = null,
    /**
     * Where this profile's file lands, as a path relative to external storage (same convention
     * as [GameConfig.saveDir]). Null keeps the config's own directory. The `UserCustom.ini`
     * profile needs this: its file is not the config's `Active.sav` and sits in the game's
     * `Saved/Config/Android/` folder instead of `SaveGames/` (backlog item M190).
     */
    val targetDir: String? = null,
    /**
     * The file name this profile overwrites when it differs from [GameConfig.saveFile]. Also
     * keys the profile's backups, so a restore puts the right bytes back into the right file.
     */
    val targetFile: String? = null,
    /**
     * True when the push must merge with the file already on the device instead of replacing it
     * wholesale: the bundled asset is only the `[UserCustom DeviceProfile]` section, and the
     * device's own `[BackUp DeviceProfile]` tail is carried over — the merge the eu GFX tool
     * performs (backlog items M190/M191). ZARCHIVER is never offered for these profiles: a manual copy
     * cannot read the current file, so it could not preserve that section.
     */
    val preserveDeviceProfileBackup: Boolean = false,
    /**
     * Int32 fields this profile rewrites *inside the save already on the device*, by the name the
     * file spells them (`BattleFPS`, `TpViewValue`, …). Empty for whole-file templates.
     *
     * The PUBG `Active.sav` profiles are the reason this exists. Their bundled blobs are whole
     * saves from the reference tools (one author's sensitivity, one author's iPad layout), so
     * pushing them over a player's own save would replace every setting the profile does not
     * name — while *keeping* the player's file, as the old code did, applied nothing at all and
     * still reported success. Patching the handful of ints the profile is about is the reference
     * tools' own mechanism (`savedit.sh`'s sed rewrite) and leaves the rest of the save alone.
     * A file the game has not written yet is still seeded with the bundled asset — there is
     * nothing else to base a patch on.
     *
     * ZARCHIVER is never offered for these profiles either: a manual copy cannot read the
     * current file to patch it.
     */
    val saveEdits: Map<String, Int> = emptyMap(),
    /**
     * Optional one-paragraph explanation shown under the profile's label in the editor — what the
     * profile really writes and what it cannot do.
     *
     * The Genshin profile needs one: it writes a hardware capability profile (core masks, Vulkan/
     * GL flags, `isVariableMaxFPS`), and on Adreno 6xx phones Genshin's own allowlist keeps it on
     * OpenGL ES with the client capped at 60 FPS. Naming that on the card is the difference between
     * a profile whose effect is unverified and a profile that promises something it cannot deliver.
     * Null for profiles whose label already says everything.
     */
    @StringRes val descriptionRes: Int? = null
)

/**
 * One genuinely supported custom-file destination for a game.
 *
 * The file type is selected first; [GameUploadTarget.directory] and [GameUploadTarget.fileName]
 * then resolve the destination automatically for the selected game variant. That keeps the
 * upload UI from asking a beginner to know the package-specific `Android/data/<package>/...` tree, while still naming the path
 * in the confirmation copy.
 */
enum class GameUploadFormat {
    /** UE4 GVAS save, starting with the `GVAS` magic. */
    GVAS_SAVE,

    /** PUBG `UserCustom.ini`; imported active section, destination's backup tail preserved. */
    USER_CUSTOM_INI
}

data class GameUploadTarget(
    @StringRes val labelRes: Int,
    val fileName: String,
    /** Directory below external storage, with leading and trailing slash. */
    val directory: String,
    val format: GameUploadFormat
) {
    fun destination(externalStoragePath: String): String =
        externalStoragePath + directory + fileName
}

data class GameConfig(
    val packageName: String,
    val saveDir: String,
    val saveFile: String,
    val profiles: List<GameProfile> = emptyList(),
    /**
     * Absolute path of the file whose deletion reverts every push this screen made, or null when
     * the game has no resettable file.
     *
     * PUBG regenerates `Active.sav` from its own defaults on the next launch, so deleting it is
     * the clean revert for both profiles — the mechanism `reference/gamingtools/
     * BattleGrounds_GFX-main` exposes as "Reset Active.sav". Genshin Impact's config always
     * exists on a working install and the game does not rebuild it from defaults, so there is
     * no reset channel for it and the field stays null.
     */
    val resetFilePath: String? = null,
    /**
     * The file name the UI should show when talking about this game's reset, defaulting to
     * [saveFile]. Exists because the reset button and its confirmation dialog once hardcoded
     * "ACTIVE.SAV" and showed it for every game — including Genshin, whose file is
     * `hardware_model_config.json` and which has no reset at all (null [resetFilePath] hides
     * the button entirely).
     */
    val resetFileLabel: String = saveFile,
    /**
     * Whether the screen's Custom File Upload section applies to this game.
     *
     * Custom upload pushes an arbitrary user-picked file over the game's config — that only
     * makes sense where the file format is the game's own opaque save blob the user may have
     * obtained elsewhere: PUBG's `Active.sav`. Genshin's `hardware_model_config.json` is a
     * model-keyed template this app generates (and the game's lookup is exact), so a random
     * dropped-in file would just break the lookup — the bundled profile is the whole surface,
     * and the section is hidden for it.
     */
    val allowCustomUpload: Boolean = false,
    /**
     * The supported custom-file types for this game, in display order. Empty for configs
     * that do not accept a dropped-in file. PUBG-family entries carry both `Active.sav` and
     * `UserCustom.ini`; each target resolves its own package-specific destination.
     */
    val uploadTargets: List<GameUploadTarget> = emptyList(),
    /**
     * Whether the screen shows the inline save editor for this game — read-modify-write of the
     * fields the save already carries, rather than pushing a bundled file over it.
     *
     * Only PUBG's `Active.sav` qualifies today: its GVAS layout is verified byte-level (see
     * [com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSavePatcher]), and the closed-source
     * reference tools improve exactly these ints inside the user's own save. Whole-file
     * templates (Genshin) stay false — there is nothing to patch, only a file to replace.
     */
    val supportsSavePatching: Boolean = false,
    /**
     * Absolute path of a file this config edits in place under root instead of pushing a bundled
     * asset to it — or null for the normal asset-push games.
     *
     * PUBG: New State's `GameUserSettings.ini` lives in the game's private data directory
     * (`/data/data/...`), which neither SAF nor Shizuku can reach, so this config has no
     * delivery channels at all: APPLY runs
     * [com.catsmoker.app.screens.editgamefiles.games.newstate.NewStateIniTransform] over the bytes the
     * device already holds and writes them back through root. For such a config [saveDir] and
     * [saveFile] are labels only; the reset, custom-upload and save-editor flags stay false,
     * and the restore channel targets this same path.
     */
    val rootOnlyIniPath: String? = null
)
