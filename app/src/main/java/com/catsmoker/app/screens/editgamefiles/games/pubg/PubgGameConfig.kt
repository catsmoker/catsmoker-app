package com.catsmoker.app.screens.editgamefiles.games.pubg

import com.catsmoker.app.R

import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgSavePatcher
import com.catsmoker.app.screens.editgamefiles.games.pubg.PubgUploadPlan
import com.catsmoker.app.screens.editgamefiles.model.GameConfig
import com.catsmoker.app.screens.editgamefiles.model.GameProfile

internal fun buildPubgConfig(packageName: String): GameConfig {
    return GameConfig(
        packageName = packageName,
        saveDir = PubgUploadPlan.saveDir(packageName),
        saveFile = "Active.sav",
        profiles = listOf(
            // Generated profiles (assetPath = null): the app produces bytes at push time from
            // user-selected options. These profiles cannot seed a missing device file — they
            // require an existing file to patch/merge into. The saveEdits map is the patch
            // payload for Active.sav profiles; the UserCustom profile merges its generated
            // template into the device's file (preserving [BackUp DeviceProfile]).
            GameProfile(
                labelRes = R.string.gf_profile_unlock_120,
                assetPath = null,
                saveEdits = PubgSavePatcher.fpsEdits(120)
            ),
            GameProfile(
                labelRes = R.string.gf_profile_tablet,
                assetPath = null,
                saveEdits = PubgSavePatcher.viewEdits(PubgSavePatcher.TABLET_VIEW)
            ),
            GameProfile(
                labelRes = R.string.gf_profile_user_custom,
                assetPath = null,
                targetDir = PubgUploadPlan.userCustomDir(packageName),
                targetFile = "UserCustom.ini",
                preserveDeviceProfileBackup = true
            ),
            // Same directory as UserCustom.ini, different file: [PubgUserSettings] merges two
            // sections ([SoundQuality], [ArtQuality]) into the game-written UserSettings.ini.
            // preserveDeviceProfileBackup keeps the push routed through a read-modify-write of
            // the device file instead of a whole-file replace, so the game's own sections
            // survive. The template carries no [BackUp DeviceProfile] block, so that merge is a
            // pure pass-through of every line that does not match the two CVar keys.
            GameProfile(
                labelRes = R.string.gf_profile_user_settings,
                assetPath = null,
                targetDir = PubgUploadPlan.userCustomDir(packageName),
                targetFile = "UserSettings.ini",
                preserveDeviceProfileBackup = true
            )
        ),
        resetFilePath = "/storage/emulated/0" + PubgUploadPlan.saveDir(packageName) + "Active.sav",
        allowCustomUpload = true,
        uploadTargets = PubgUploadPlan.targets(packageName),
        supportsSavePatching = true
    )
}