package com.catsmoker.app.screens.editgamefiles.games.pubg

/**
 * Picks the `UserCustom.ini` backup that belongs with an `Active.sav` backup.
 *
 * The unified apply writes both files in one action, so a restore that only put the save back
 * would leave the FPS ceiling at whatever the last apply chose. Both files have to revert
 * together. The apply copies the ini *before* the save, so the pair is always adjacent in time
 * and the contemporaneous ini is the newest one whose backup is not newer than the save's —
 * never a later apply's ceiling. A save backed up before this rule existed (or on a device with
 * no ini) simply has no pair, and restoring it touches the save alone.
 */
internal object PubgBackupPairing {

    /**
     * The timestamp of the ini backup to restore with a save backup taken at
     * [saveTimestamp], or null when no ini backup is old enough to belong to it.
     */
    fun pairedIniTimestamp(saveTimestamp: Long, iniTimestamps: List<Long>): Long? =
        iniTimestamps.filter { it <= saveTimestamp }.maxOrNull()
}
