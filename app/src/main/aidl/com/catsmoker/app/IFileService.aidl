package com.catsmoker.app;

import com.catsmoker.app.shizuku.CommandResult;
import android.os.ParcelFileDescriptor;

interface IFileService {
    void destroy();
    int executeCommand(in String[] command);
    List<String> executeAndGetOutput(in String[] command);

    /** Like executeAndGetOutput but also reports the exit code and stderr separately. */
    CommandResult executeForResult(in String[] command);

    /**
     * Sweeps /sys/class/thermal/thermal_zone* inside the privileged process and returns
     * "type:millidegrees" lines. Avoids forking a shell on every metrics poll.
     */
    String readSysfsThermal();

    /**
     * Returns the contents of /proc/stat, which SELinux hides from untrusted_app on modern
     * Android. Reading it here costs one binder call instead of forking `cat` every poll.
     */
    String readProcStat();

    /**
     * Reads a whole file in the privileged process and returns its bytes. One binder call
     * instead of a forked `cp` + a re-read of the temp copy; saves up to 11 KB per call but
     * mostly removes the two-second spawn cost on devices where forking is slow.
     * Returns null when the file does not exist or cannot be read — callers must keep that
     * distinct from an empty file.
     */
    byte[] readFile(String path);

    /**
     * Writes bytes over an existing-or-new file in the privileged process (O_TRUNC), returning
     * true only when every byte reached storage. One binder call instead of forked mkdir/cp.
     */
    boolean writeFile(String path, in byte[] data);

    // Append methods to preserve transaction IDs for existing bound helpers.
    int fileTransferVersion();
    ParcelFileDescriptor openFileForRead(String path);
    boolean writeFileFromDescriptor(String path, in ParcelFileDescriptor source, int size);

    // ---- Audio backend methods (added for Phase 22B) ----

    /**
     * Returns active audio players as JSON array of objects with fields:
     * packageName (string), uid (int), piid (int), sessionId (int), trackName (string, optional).
     * Reads `IAudioService.getActivePlaybackConfigurations()` via hidden-API reflection inside
     * the privileged process and keeps players whose state is STARTED (2) — paused, idle and
     * released players are not mixable.
     */
    String getActiveAudioPlayers();

    /**
     * Sets volume for a player by piid via `PlayerProxy.setVolume(float)`.
     * @param piid Player Interface ID from getActiveAudioPlayers
     * @param volume Gain factor 0.0f..1.0f (1.0f = unity)
     * @return true if the write was accepted
     */
    boolean setPlayerVolume(int piid, float volume);

    /**
     * Sets TAKE_AUDIO_FOCUS AppOp for a package.
     * @param packageName Target package
     * @param ignore true = ignore focus (allow simultaneous), false = restore allow (never the
     *        appops `default` mode, which would re-arm focus loss the game never asked for)
     * @return true if the AppOp write was accepted
     */
    boolean setAudioFocusIgnored(String packageName, boolean ignore);

    /**
     * Returns the AppOps MODE for TAKE_AUDIO_FOCUS for a package.
     * @return AOSP AppOpsManager constant: 0=MODE_ALLOWED, 1=MODE_IGNORED, 2=MODE_ERRORED,
     *         3=MODE_DEFAULT, 4=MODE_FOREGROUND, -1 unknown.
     */
    int getAudioFocusMode(String packageName);

    // ---- Bluetooth A2DP codec methods (added for Phase 23B B1/B2) ----

    /**
     * Returns codec status for the connected A2DP device as a JSON string.
     * Fields: activeCodec (string), sampleRate (int), bitsPerSample (int), channelMode (string),
     * localCodecs (array of codec names), selectableCodecs (array of codec names).
     * Empty string on error or no A2DP device.
     */
    String getBluetoothCodecStatus();

    /**
     * Disables all optional codecs for the A2DP device, forcing SBC fallback.
     * Returns true on success.
     */
    boolean disableBluetoothOptionalCodecs();

    /**
     * Enables optional codecs for the A2DP device.
     * Returns true on success.
     */
    boolean enableBluetoothOptionalCodecs();

    /**
     * Sets the preferred codec config for the A2DP device.
     * @param codecName codec name from selectableCodecs (e.g., "AAC", "SBC", "LDAC", "aptX", "aptX HD")
     * @return true on success.
     */
    boolean setBluetoothCodecPreference(String codecName);

    // ---- Bluetooth battery method (added for Phase 23B B3) ----

    /**
     * Returns the battery level of the connected A2DP device (0..100), or -1 if unavailable.
     * Reads from the privileged process where hidden getBatteryLevel() is accessible.
     */
    int getBluetoothBatteryLevel();

    // ---- Per-App Split Audio Routing (added for Phase 23C) ----

    /**
     * Routes a list of app UIDs to a specific audio device using AudioPolicy with RENDER mix.
     * Uses splitaudio's registerAll pattern: AudioPolicy$Builder + AudioMixingRule$Builder
     * with RULE_MATCH_UID + AudioMix$Builder.setRouteFlags(ROUTE_FLAG_RENDER) + setDevice().
     * @param uids Array of app UIDs to route (max 20 per mix, up to 50 mixes per policy)
     * @param deviceType Target device type (bluetooth_a2dp, wired_headset, wired_headphones,
     *                   usb_device, usb_headset, speaker)
     * @param deviceAddress Optional MAC address for Bluetooth devices
     * @param ownerToken Binder owned by the calling app process. A DeathRecipient is linked to
     *                   it so the routing is dropped when the app dies, even though this daemon
     *                   user-service outlives the app.
     * @return true if the policy was registered successfully
     */
    boolean setAppAudioRoutes(in int[] uids, String deviceType, String deviceAddress, in IBinder ownerToken);

    /**
     * Clears all per-app audio routes registered by this app.
     * Unregisters the AudioPolicy and cleans up the DeathRecipient.
     * @return true if cleanup completed
     */
    boolean clearAppAudioRoutes();
}
