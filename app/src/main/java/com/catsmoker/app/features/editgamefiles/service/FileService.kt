package com.catsmoker.app.features.editgamefiles.service

import android.os.ParcelFileDescriptor
import android.util.Log
import com.catsmoker.app.platform.apps.AppDisplayName
import com.catsmoker.app.platform.io.readBoundedBytes
import com.catsmoker.app.platform.shell.MAX_SHIZUKU_FILE_BYTES

import com.catsmoker.app.IFileService
import com.catsmoker.app.shizuku.CommandResult

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import com.catsmoker.app.format.ignoreFailure
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs inside the Shizuku user-service process (shell UID). Every method must drain both
 * stdout and stderr, otherwise a chatty command fills the 64 KB pipe buffer and blocks
 * forever, taking the binder thread with it.
 */
// Shizuku user-service entry point, instantiated by the Shizuku framework via reflection.
class FileService : IFileService.Stub {

    constructor() : super()

    override fun destroy() {
        // The daemon is about to die; a live render policy would keep rerouting audio for a few
        // hundred milliseconds until audioserver reaps the binder, and the explicit release makes
        // the intent visible in logs.
        try {
            dropRoutedPolicy()
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "audio route: drop on destroy failed", t)
        }
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun executeCommand(command: Array<out String>?): Int {
        if (command == null) return -1
        return try {
            val result = runProcess(command)
            result.exitCode
        } catch (_: Exception) {
            -1
        }
    }

    override fun executeAndGetOutput(command: Array<out String>?): MutableList<String> {
        if (command == null) return mutableListOf()
        val result = executeForResult(command)
        val text = result.output.ifBlank { "" }
        return if (text.isEmpty()) mutableListOf() else text.lines().toMutableList()
    }

    override fun executeForResult(command: Array<out String>?): CommandResult {
        val result = CommandResult()
        result.output = ""
        result.error = ""
        result.exitCode = -1
        if (command == null) return result

        return try {
            runProcess(command)
        } catch (e: Exception) {
            result.error = e.message ?: e.javaClass.simpleName
            result
        }
    }

    private fun runProcess(command: Array<out String>): CommandResult {
        val result = CommandResult()
        result.output = ""
        result.error = ""
        result.exitCode = -1
        val process = ProcessBuilder(*command).start()
        val stdout = StringBuilder()
        val stderr = StringBuilder()

        val stdoutReader = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { stdout.append(it).append('\n') }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        val stderrReader = Thread {
            try {
                process.errorStream.bufferedReader().forEachLine { stderr.append(it).append('\n') }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            ignoreFailure { process.inputStream.close() }
            ignoreFailure { process.errorStream.close() }
            ignoreFailure { process.outputStream.close() }
            stdoutReader.join(DRAIN_JOIN_MILLIS)
            stderrReader.join(DRAIN_JOIN_MILLIS)
            result.exitCode = -1
            result.output = stdout.toString().trimEnd('\n')
            result.error = stderr.toString().trimEnd('\n')
            return result
        }

        stdoutReader.join(DRAIN_JOIN_MILLIS)
        stderrReader.join(DRAIN_JOIN_MILLIS)
        ignoreFailure { process.inputStream.close() }
        ignoreFailure { process.errorStream.close() }
        ignoreFailure { process.outputStream.close() }
        result.output = stdout.toString().trimEnd('\n')
        result.error = stderr.toString().trimEnd('\n')
        result.exitCode = process.exitValue()
        return result
    }

    override fun readSysfsThermal(): String {
        val root = File("/sys/class/thermal")
        val zones = root.listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") }
            ?: return ""
        val sb = StringBuilder()
        for (zone in zones.sortedBy { it.name }) {
            val type = readTrimmed(File(zone, "type")) ?: continue
            val lower = type.lowercase()
            if (lower.contains("trip") || lower.contains("threshold") || lower.contains("shutdown") || lower.contains("limit")) {
                continue
            }
            val temp = readTrimmed(File(zone, "temp")) ?: continue
            sb.append(type).append(':').append(temp).append('\n')
        }
        return sb.toString()
    }

    override fun readProcStat(): String = try {
        File("/proc/stat").readText()
    } catch (_: Exception) {
        ""
    }

    /**
     * Reads a whole file in one privileged process. Null means "not there / not readable" —
     * the caller distinguishes that from an empty file, which comes back as a zero-length
     * array. The file channel is opened inside this process (shell UID), so a save the game
     * wrote under its own ownership reads where the app's own uid cannot.
     */
    override fun readFile(path: String?): ByteArray? {
        if (path.isNullOrEmpty()) return null
        return try {
            File(path).takeIf { it.isFile }?.inputStream()?.use { it.readBoundedBytes(MAX_SHIZUKU_FILE_BYTES) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Writes [data] over [path] in one privileged process. Every byte is flushed to storage
     * inside this call — getFD().sync() before close — so the binder reply is the report,
     * per the house rule that a write reports what storage holds, not what was sent.
     */
    override fun writeFile(path: String?, data: ByteArray?): Boolean {
        if (path.isNullOrEmpty() || data == null) return false
        return try {
            val file = File(path)
            file.parentFile?.let { parent -> if (!parent.isDirectory) parent.mkdirs() }
            FileOutputStream(file).use { out ->
                out.write(data)
                out.flush()
                out.fd.sync()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun fileTransferVersion(): Int = 1

    override fun openFileForRead(path: String?): ParcelFileDescriptor? = try {
        path?.let(::File)?.takeIf { it.isFile }?.let {
            ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    } catch (_: Exception) {
        null
    }

    override fun writeFileFromDescriptor(path: String?, source: ParcelFileDescriptor?, size: Int): Boolean {
        if (source == null) return false
        return try {
            val data = ParcelFileDescriptor.AutoCloseInputStream(source).use {
                if (size !in 0..MAX_SHIZUKU_FILE_BYTES) return false
                it.readBoundedBytes(size)
            }
            // A broken transfer must not truncate the destination.
            data.size == size && writeFile(path, data)
        } catch (_: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------ audio
    //
    // Implemented in the privileged process (shell UID 2000 or root), where the
    // hidden android.media APIs below are permitted and MODIFY_AUDIO_ROUTING /
    // DUMP are held. Every method reports failure as an empty/false result rather
    // than throwing, per this file's binder contract.

    /**
     * Enumerates active playback via IAudioService.getActivePlaybackConfigurations(), mapping
     * each configuration to (uid -> package, piid, session). The uid -> package lookup runs
     * `cmd package list packages --uid` in this privileged process, so it works without the
     * app's QUERY_ALL_PACKAGES grant.
     */
    override fun getActiveAudioPlayers(): String {
        val audioService = audioService() ?: return "[]"
        val pm = systemContextOrNull()?.packageManager
        return try {
            @Suppress("UNCHECKED_CAST")
            val configs = audioService.javaClass
                .getMethod("getActivePlaybackConfigurations")
                .invoke(audioService) as? List<Any> ?: return "[]"
            val array = org.json.JSONArray()
            for (config in configs) {
                val cls = config.javaClass
                val uid = intOf(cls, config, "getClientUid")
                val piid = intOf(cls, config, "getPlayerInterfaceId")
                val sessionId = intOf(cls, config, "getSessionId")
                val playerState = intOf(cls, config, "getPlayerState")
                if (playerState != PLAYER_STATE_STARTED) continue
                if (piid < 0 || uid < 0) continue
                val pkg = packageForUid(uid)
                val entry = org.json.JSONObject()
                entry.put("packageName", pkg)
                entry.put("uid", uid)
                entry.put("piid", piid)
                entry.put("sessionId", sessionId)

                // Resolve the real app name here, where the shell process can see packages the
                // app's own visibility may hide. Only a name that is not the package is sent:
                // repeating the package made the mixer title read `org.videolan.vlc`, and an
                // empty value is the signal for the UI to run its own resolution stages.
                var installedLabel: String? = null
                if (pm != null && pkg.isNotBlank()) {
                    installedLabel = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrNull()
                }
                val label = AppDisplayName.resolve(pkg, installedLabel = installedLabel)
                entry.put("trackName", if (label == pkg) "" else label)

                array.put(entry)
            }
            array.toString()
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getActiveAudioPlayers failed", e)
            "[]"
        }
    }

    /**
     * Applies per-player gain via AudioPlaybackConfiguration.getPlayerProxy().setVolume(0..1).
     * Only the owning player's process may create it; the privileged service may.
     */
    override fun setPlayerVolume(piid: Int, volume: Float): Boolean {
        if (volume < 0f || volume > 1f) return false
        val audioService = audioService() ?: return false
        return try {
            @Suppress("UNCHECKED_CAST")
            val configs = audioService.javaClass
                .getMethod("getActivePlaybackConfigurations")
                .invoke(audioService) as? List<Any> ?: return false
            val config = configs.firstOrNull { intOf(it.javaClass, it, "getPlayerInterfaceId") == piid }
                ?: return false
            if (intOf(config.javaClass, config, "getPlayerState") != PLAYER_STATE_STARTED) return false
            val proxy = config.javaClass.getMethod("getPlayerProxy").invoke(config) ?: return false
            proxy.javaClass.getMethod("setVolume", Float::class.java).invoke(proxy, volume)
            // No public/hidden getter exposes the player's current gain, so re-read the live
            // configuration list to confirm this piid is still an active STARTED player after
            // the call (the closest available read-back) instead of trusting the call alone.
            @Suppress("UNCHECKED_CAST")
            val after = audioService.javaClass
                .getMethod("getActivePlaybackConfigurations")
                .invoke(audioService) as? List<Any> ?: return false
            val stillActive = after.any {
                intOf(it.javaClass, it, "getPlayerInterfaceId") == piid &&
                    intOf(it.javaClass, it, "getPlayerState") == PLAYER_STATE_STARTED
            }
            if (!stillActive) {
                android.util.Log.w(TAG, "setPlayerVolume($piid): player no longer active after call")
            }
            stillActive
        } catch (e: Exception) {
            android.util.Log.w(TAG, "setPlayerVolume($piid) failed", e)
            false
        }
    }

    /**
     * Writes the TAKE_AUDIO_FOCUS AppOp through `cmd appops`, which the privileged process
     * may run (shell/root holds MANAGE_APPOPS). "ignore" lets a game keep its focus and
     * stop ducking others; the default restores foreground semantics.
     *
     * Verified by reading the AppOp back, per the house rule that a setting write is only
     * reported after the persisted value is observed.
     */
    override fun setAudioFocusIgnored(packageName: String, ignore: Boolean): Boolean {
        if (!isValidPackageName(packageName)) return false
        val mode = if (ignore) "ignore" else "allow"
        val result = runProcess(arrayOf("cmd", "appops", "set", packageName, "TAKE_AUDIO_FOCUS", mode))
        if (result.exitCode != 0) return false
        val expectedMode = if (ignore) 1 else 0
        return getAudioFocusMode(packageName) == expectedMode
    }

    /**
     * Reads the current TAKE_AUDIO_FOCUS AppOp mode for [packageName].
     * @return AOSP AppOpsManager constant: 0=ALLOWED, 1=IGNORED, 2=ERRORED, 3=DEFAULT,
     *         4=FOREGROUND, -1 unknown.
     */
    override fun getAudioFocusMode(packageName: String): Int {
        if (!isValidPackageName(packageName)) return -1
        val result = runProcess(arrayOf("cmd", "appops", "get", packageName, "TAKE_AUDIO_FOCUS"))
        if (result.exitCode != 0) return -1
        // Output looks like: "TAKE_AUDIO_FOCUS: ignore" or "... allow".
        val match = Regex("""TAKE_AUDIO_FOCUS:\s*(\w+)""").find(result.output) ?: return -1
        return audioFocusModeCode(match.groupValues[1])
    }

    private fun intOf(cls: Class<*>, instance: Any, name: String): Int = try {
        (cls.getMethod(name).invoke(instance) as? Number)?.toInt() ?: -1
    } catch (_: Exception) {
        -1
    }

    /**
     * Resolves the system IAudioService via ServiceManager and wraps it in its Stub proxy,
     * entirely by reflection so this file keeps compiling without the hidden-API stub.
     *
     * The binder's registered name differs across builds: AOSP publishes `media.audio_service`
     * (Context.AUDIO_SERVICE), but some OEM/LineageOS builds register the same
     * `android.media.IAudioService` under the short alias `audio`. Both are tried; the
     * first that yields a binder wins.
     */
    private fun audioService(): Any? {
        for (name in AUDIO_SERVICE_NAMES) {
            val proxy = try {
                val binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, name) as? android.os.IBinder ?: continue
                Class.forName("android.media.IAudioService\$Stub")
                    .getMethod("asInterface", android.os.IBinder::class.java)
                    .invoke(null, binder)
            } catch (e: Exception) {
                android.util.Log.w(TAG, "IAudioService lookup via '$name' failed", e)
                continue
            }
            if (proxy != null) return proxy
        }
        android.util.Log.w(TAG, "No IAudioService binder under ${AUDIO_SERVICE_NAMES.toList()}")
        return null
    }

    /**
     * Maps a client uid to its package via `cmd package list packages --uid`, which the
     * privileged process may run. Results are cached for the life of the service process:
     * playback uids are few and stable within one mixing session.
     */
    private fun packageForUid(uid: Int): String {
        uidPackageCache[uid]?.let { return it }
        val pkg = try {
            val result = runProcess(arrayOf("cmd", "package", "list", "packages", "--uid", uid.toString()))
            if (result.exitCode != 0) "" else parsePackageOutput(result.output)
        } catch (_: Exception) {
            ""
        }
        uidPackageCache[uid] = pkg
        return pkg
    }

    private fun parsePackageOutput(output: String): String {
        // `pm list packages --uid` prints either "package:com.foo" or
        // "Package [com.foo] (10123)" depending on the platform version.
        Regex("""package:(\S+)""").find(output)?.groupValues?.get(1)?.let { return it }
        Regex("""Package\s+\[(\S+)\]""").find(output)?.groupValues?.get(1)?.let { return it }
        return ""
    }

    private fun isValidPackageName(name: String): Boolean =
        name.length <= 255 && PACKAGE_NAME_REGEX.matches(name)

    private fun readTrimmed(file: File): String? = try {
        if (file.canRead()) file.readText().trim().ifEmpty { null } else null
    } catch (_: Exception) {
        null
    }

    // ---- Bluetooth A2DP codec readout and switching (Phase 23B) ----

    /**
     * Active codec plus the codec sets of the connected A2DP device, as one JSON blob. Returns
     * "[]" on any failure so the caller treats an unreadable state as unavailable rather than
     * guessing. Codec names are normalized ("AAC_TYPE" -> "AAC", "STEREO_MODE" -> "STEREO").
     */
    override fun getBluetoothCodecStatus(): String = try {
        val a2dp = bluetoothA2dp()
        if (a2dp == null) {
            android.util.Log.w(TAG, "getBluetoothCodecStatus: no A2DP binder")
            return "[]"
        }
        val device = firstConnectedA2dpDevice(a2dp)
        if (device == null) {
            android.util.Log.w(TAG, "getBluetoothCodecStatus: no connected A2DP device")
            return "[]"
        }
        val status = codecStatus(a2dp, device)
            ?: return run {
                android.util.Log.w(TAG, "getBluetoothCodecStatus: getCodecStatus returned null")
                "[]"
            }
        val config = resolveMethod(status.javaClass, "getCodecConfig")?.invoke(status) ?: return "[]"
        val json = JSONObject()
        // Identity comes from the same binder read as the codec: one source of truth, so the
        // card can never show device A while reading device B.
        strField(device, "getName")?.let { json.put("deviceName", it) }
        strField(device, "getAddress")?.let { json.put("deviceAddress", it) }
        codecName(config)?.let { json.put("activeCodec", it) }
        codecHz(config)?.let { json.put("sampleRate", it) }
        codecBits(config)?.let { json.put("bitsPerSample", it) }
        modeName(config)?.let { json.put("channelMode", it) }

        // Device class for Bluetooth device type label (headphones, speaker, car audio, etc.)
        // getBluetoothClass() returns a BluetoothClass object, not a String
        val bluetoothClass = runCatching {
            resolveMethod(device.javaClass, "getBluetoothClass")?.invoke(device)
        }.getOrNull()
        if (bluetoothClass != null) {
            val major = runCatching {
                resolveMethod(bluetoothClass.javaClass, "getMajorDeviceClass")?.invoke(bluetoothClass)
            }.getOrNull() as? Int
            val minor = runCatching {
                resolveMethod(bluetoothClass.javaClass, "getMinorDeviceClass")?.invoke(bluetoothClass)
            }.getOrNull() as? Int
            if (major != null && minor != null) {
                json.put("deviceMajorClass", major)
                json.put("deviceMinorClass", minor)
            }
        }

        json.put("localCodecs", JSONArray(codecList(a2dp, status, "getCodecsLocalCapabilities", "getLocalCodecs")))
        json.put("selectableCodecs", JSONArray(codecList(a2dp, status, "getCodecsSelectableCapabilities", "getSelectableCodecs")))
        json.toString()
    } catch (e: Exception) {
        android.util.Log.w(TAG, "getBluetoothCodecStatus failed", e)
        "[]"
    }

    /** Forces the SBC fallback by disabling the device's optional codecs. Reversible. */
    override fun disableBluetoothOptionalCodecs(): Boolean = setOptionalCodecs(enable = false)

    /** Re-allows the device's preferred codecs; pair with [setBluetoothCodecPreference]. */
    override fun enableBluetoothOptionalCodecs(): Boolean = setOptionalCodecs(enable = true)

    /**
     * Issues the optional-codec toggle and only reports true when the binder's own state read-back
     * confirms the requested state; a bare return value or missing read-back is not proof.
     */
    private fun setOptionalCodecs(enable: Boolean): Boolean = try {
        val a2dp = bluetoothA2dp() ?: return false
        val device = firstConnectedA2dpDevice(a2dp) ?: return false
        val methodName = if (enable) "enableOptionalCodecs" else "disableOptionalCodecs"
        val method = optionalCodecsMethod(a2dp, methodName) ?: run {
            android.util.Log.w(TAG, "$methodName method not found")
            return false
        }
        runCatching { method.invoke(a2dp, device, attributionSource()) }
            .onFailure { android.util.Log.w(TAG, "$methodName failed", it) }
        val confirmed = optionalCodecsEnabled(a2dp, device)
        if (confirmed == null) {
            android.util.Log.w(TAG, "$methodName: optional codec state unreadable, not confirmed")
        }
        confirmed == enable
    } catch (e: Exception) {
        android.util.Log.w(TAG, "setOptionalCodecs($enable) failed", e)
        false
    }

    /** Reads whether the connected device currently has optional codecs enabled, or null if hidden. */
    private fun optionalCodecsEnabled(a2dp: Any, device: Any): Boolean? = try {
        val method = listOf("isOptionalCodecsEnabled", "getOptionalCodecsEnabled")
            .firstNotNullOfOrNull { resolveMethod(a2dp.javaClass, it) }
        method?.invoke(a2dp, device) as? Boolean
    } catch (e: Exception) {
        android.util.Log.w(TAG, "optionalCodecsEnabled read failed", e)
        null
    }

    /**
     * Prefers [codecName] (e.g. "AAC", "SBC") for the connected device by handing the binder the
     * matching config object from the device's own capability list — the same object shape the
     * 23A probe passed. Returns false when the codec is not in the device's lists.
     */
    /**
     * Prefers [codecName] (e.g. "AAC", "SBC") for the connected device by handing the binder the
     * matching config object from the device's own capability list — the same object shape the
     * 23A probe passed. Elevates priority to ensure the system picks it, toggles optional codecs
     * for SBC fallback, and handles the void return from the binder method.
     */
    override fun setBluetoothCodecPreference(codecName: String?): Boolean = try {
        if (codecName.isNullOrBlank()) return false
        val a2dp = bluetoothA2dp() ?: return false
        val device = firstConnectedA2dpDevice(a2dp) ?: return false
        val status = codecStatus(a2dp, device) ?: return false
        val config = codecConfigFor(status, codecName) ?: return false

        // Elevate priority so the system actually switches away from higher-priority defaults
        try {
            val field = config.javaClass.getDeclaredField("mCodecPriority")
            field.isAccessible = true
            field.set(config, 1000000) // CODEC_PRIORITY_HIGHEST
        } catch (_: Exception) {
            // Priority bump is best-effort; the binder request below is the actual switch.
        }

        // SBC is mandatory; switching to it typically requires disabling optional codecs.
        // Switching to an optional codec requires enabling them first.
        if (codecName.equals("SBC", ignoreCase = true)) {
            optionalCodecsMethod(a2dp, "disableOptionalCodecs")?.invoke(a2dp, device, attributionSource())
        } else {
            optionalCodecsMethod(a2dp, "enableOptionalCodecs")?.invoke(a2dp, device, attributionSource())
        }

        val method = setCodecConfigMethod(a2dp)
        val accepted = issueCodecPreference(
            methodFound = method != null,
            invoke = { method?.invoke(a2dp, device, config, attributionSource()) }
        )
        if (!accepted) {
            android.util.Log.w(TAG, "setBluetoothCodecPreference: setCodecConfigPreference unavailable or refused")
            return false
        }
        android.util.Log.i(TAG, "setBluetoothCodecPreference: $codecName issued successfully")
        true
    } catch (e: Exception) {
        android.util.Log.w(TAG, "setBluetoothCodecPreference failed", e)
        false
    }

    /**
     * The connected headset's battery level as the device reports it, or -1 when it does not
     * report one. A single level is all the P20i exposes; the caller must never split it into
     * left/right/case values.
     */
    override fun getBluetoothBatteryLevel(): Int = try {
        val a2dp = bluetoothA2dp() ?: return -1
        val device = firstConnectedA2dpDevice(a2dp) ?: return -1
        val level = resolveMethod(device.javaClass, "getBatteryLevel")?.invoke(device) as? Int ?: return -1
        if (level in 0..100) level else -1
    } catch (e: Exception) {
        android.util.Log.w(TAG, "getBluetoothBatteryLevel failed", e)
        -1
    }

    // ---- Per-app split audio routing (Phase 23C) ----

    /**
     * Routes the given app UIDs to one output device through a render AudioPolicy.
     *
     * Pattern derived from splitaudio (MIT; see docs/THIRD_PARTY_NOTICES.md): one AudioMix per
     * group of at most [MAX_UIDS_PER_MIX] UIDs, each mix matching the framework's
     * RULE_MATCH_UID and carrying ROUTE_FLAG_RENDER plus the target device.
     *
     * [ownerToken] is a binder owned by the app process that asked for the routing. This daemon
     * user-service outlives that process, and a policy that outlived its owner would keep
     * rerouting audio after the app was killed, so a DeathRecipient on the token unregisters
     * the policy the moment the owner dies.
     *
     * @param deviceType one of bluetooth_a2dp, wired_headset, wired_headphones, usb_device,
     *   usb_headset, speaker
     * @param deviceAddress MAC address for bluetooth_a2dp; ignored for other types
     * @return true only when a policy was registered and is now in effect
     */
    override fun setAppAudioRoutes(
        uids: IntArray,
        deviceType: String,
        deviceAddress: String?,
        ownerToken: android.os.IBinder?
    ): Boolean {
        if (uids.isEmpty()) {
            android.util.Log.i(TAG, "audio route: refused empty uid set")
            return false
        }
        // Drop the previous policy first: two policies matching the same UIDs would stack and
        // route them twice before audioserver resolved the conflict.
        dropRoutedPolicy()
        return try {
            val audioManager = systemAudioManagerOrNull()
            if (audioManager == null) {
                android.util.Log.w(TAG, "audio route: no AudioManager in this process")
                return false
            }
            val device = resolveAudioDevice(audioManager, deviceType, deviceAddress)
            if (device == null) {
                android.util.Log.w(TAG, "audio route: no connected output for $deviceType")
                return false
            }
            val policy = buildAudioPolicy(audioManager, uids, device)
            if (policy == null) {
                android.util.Log.w(TAG, "audio route: policy build/register refused")
                return false
            }
            routedPolicy = policy
            if (ownerToken != null) {
                val linked = runCatching { ownerToken.linkToDeath(ROUTE_OWNER_RECIPIENT, 0) }.isSuccess
                if (linked) {
                    routedToken = ownerToken
                } else {
                    // The owner is already gone; keeping the policy would outlive its reason.
                    android.util.Log.w(TAG, "audio route: owner token already dead; dropping policy")
                    dropRoutedPolicy()
                    return false
                }
            }
            // Nudge live tracks to move them under the new render mix. This is best-effort:
            // AAudio MMAP/FAST tracks may bypass the mix entirely; the policy catches new tracks.
            // A failing nudge must not drop a policy that is already registered.
            try {
                nudgeLiveTracks()
            } catch (e: Exception) {
                android.util.Log.w(TAG, "audio route: nudge failed", e)
            }
            android.util.Log.i(TAG, "audio route: registered ${uids.size} uid(s) to $deviceType")
            true
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "audio route: setAppAudioRoutes failed", t)
            dropRoutedPolicy()
            false
        }
    }

    /**
     * Removes the render policy registered by [setAppAudioRoutes], if one is live.
     * Safe when nothing was registered: the app may clear while the daemon holds no policy.
     */
    override fun clearAppAudioRoutes(): Boolean {
        dropRoutedPolicy()
        return true
    }

    /** Resolves an output [android.media.AudioDeviceInfo] by type (and MAC for A2DP), or null. */
    private fun resolveAudioDevice(
        audioManager: android.media.AudioManager,
        deviceType: String,
        address: String?
    ): android.media.AudioDeviceInfo? = runCatching {
        val wanted = when (deviceType) {
            "bluetooth_a2dp" -> android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            "wired_headset" -> android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
            "wired_headphones" -> android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            "usb_device" -> android.media.AudioDeviceInfo.TYPE_USB_DEVICE
            "usb_headset" -> android.media.AudioDeviceInfo.TYPE_USB_HEADSET
            "speaker" -> android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            else -> return null
        }
        // Only a connected output can carry a render route; an absent device is a refusal, and
        // the caller must report the missing device rather than silently route elsewhere.
        audioManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == wanted &&
                (wanted != android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    address == null ||
                    (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        it.address
                    } else {
                        null
                    }).equals(address, ignoreCase = true))
        }
    }.getOrNull()

    /**
     * Builds and registers one render policy covering every UID, in chunks of
     * [MAX_UIDS_PER_MIX].
     *
     * Hidden constant values are read off their classes instead of hardcoded: if a ROM renumbers
     * them the lookup fails loudly instead of routing audio to an unintended device.
     *
     * Two conditions decide whether a mix ever matches a playing track, both in AOSP
     * `AudioPolicyMixCollection::mixMatch`:
     *
     * 1. A criterion match. A `RULE_MATCH_UID` criterion matches every usage of that UID, because
     *    `areMixCriteriaMatched` only requires each *present dimension* to match -- adding usage
     *    criteria would narrow the mix to those usages, never widen it. There is also no
     *    `RULE_MATCH_USAGE` constant (the usage dimension is `RULE_MATCH_ATTRIBUTE_USAGE`, and it
     *    takes `AudioAttributes`, not an int), so a UID-only rule is both sufficient and the
     *    exact shape the framework expects here.
     * 2. The format gate. For a non-loopback mix the framework requires the client format and the
     *    mix format to be linear PCM, or identical. `AudioMix.Builder` leaves the format at
     *    `ENCODING_DEFAULT` when `setFormat` is not honoured, and `audio_is_linear_pcm(0)` is
     *    false, so such a mix is registered, dumps correctly, and then silently matches nothing.
     *    Hence the explicit PCM 16-bit / 48 kHz / stereo format, and the build log below.
     */
    private fun buildAudioPolicy(
        audioManager: android.media.AudioManager,
        uids: IntArray,
        device: android.media.AudioDeviceInfo
    ): Any? = try {
        val context = systemContextOrNull() ?: return null
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val formatClass = Class.forName("android.media.AudioFormat")

        val matchUid = ruleClass.getField("RULE_MATCH_UID").getInt(null)
        val renderFlag = mixClass.getField("ROUTE_FLAG_RENDER").getInt(null)

        val builder = policyBuilderClass
            .getConstructor(android.content.Context::class.java)
            .newInstance(context)
        val addMix = resolveMethod(policyBuilderClass, "addMix", mixClass) ?: return null

        for (chunk in uids.toList().chunked(MAX_UIDS_PER_MIX).take(MAX_MIXES_PER_POLICY)) {
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            // addMixRule(int rule, Object property); for a UID rule the property is the UID.
            val addRule = resolveMethod(
                ruleBuilderClass, "addMixRule",
                Int::class.javaPrimitiveType!!, Any::class.java
            ) ?: return null
            for (uid in chunk) addRule.invoke(ruleBuilder, matchUid, uid)
            val rule = resolveMethod(ruleBuilderClass, "build")?.invoke(ruleBuilder) ?: return null

            val mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule)
            val setRouteFlags = resolveMethod(mixBuilderClass, "setRouteFlags", Int::class.javaPrimitiveType!!)
                ?: return null
            val setDevice = resolveMethod(mixBuilderClass, "setDevice", android.media.AudioDeviceInfo::class.java)
                ?: return null
            val setFormat = resolveMethod(mixBuilderClass, "setFormat", formatClass) ?: return null
            setRouteFlags.invoke(mixBuilder, renderFlag)
            setDevice.invoke(mixBuilder, device)
            // The mix format must be linear PCM: a mix left at ENCODING_DEFAULT never passes
            // AudioPolicyMixCollection::mixMatch's format gate, so it registers and then silently
            // matches nothing. AudioFormat.Builder is public API; the constructors are hidden and
            // getConstructor() does not return them, which is how an earlier draft logged
            // NoSuchMethodException and refused every Apply.
            val audioFormat = android.media.AudioFormat.Builder()
                .setSampleRate(48000)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .build()
            setFormat.invoke(mixBuilder, audioFormat)
            val mix = resolveMethod(mixBuilderClass, "build")?.invoke(mixBuilder) ?: return null
            android.util.Log.i(
                TAG,
                "audio route: mix device=${device.type} format=$audioFormat rule=$rule"
            )
            addMix.invoke(builder, mix)
        }

        val policy = resolveMethod(policyBuilderClass, "build")?.invoke(builder) ?: return null
        if (registerAudioPolicy(audioManager, policyClass, policy)) policy else null
    } catch (t: Throwable) {
        android.util.Log.w(TAG, "audio route: buildAudioPolicy failed", t)
        null
    }

    /**
     * Registration moved between instance and static shapes across releases; try both.
     *
     * Both return an `int` status from the audio service (`AudioManager.SUCCESS` is 0, every
     * refusal is negative), not a Boolean — an older draft read the result as `Boolean` and so
     * reported every successful registration as a refusal while the policy stayed live.
     */
    private fun registerAudioPolicy(
        audioManager: android.media.AudioManager,
        policyClass: Class<*>,
        policy: Any
    ): Boolean {
        val static = resolveMethod(android.media.AudioManager::class.java, "registerAudioPolicyStatic", policyClass)
        if (static != null) {
            return runCatching { registrationSucceeded(static.invoke(null, policy)) }.getOrDefault(false)
        }
        val instance = resolveMethod(android.media.AudioManager::class.java, "registerAudioPolicy", policyClass)
            ?: return false
        return runCatching { registrationSucceeded(instance.invoke(audioManager, policy)) }.getOrDefault(false)
    }

    /**
     * The IBluetoothA2dp proxy. The 23A probe's proven route: bootstrap the Bluetooth
     * service manager (a bare service process has none), then `adapter.getProfile(A2DP)` —
     * a raw BinderProxy that must be wrapped in the AIDL stub. A second route reads the
     * adapter's own IBluetoothManager field, for builds where getProfile is unavailable.
     *
     * All reflective lookups here go through enumeration (see [resolveMethod]) because the app
     * targets a high SDK and the privileged process applies hidden-API lookup filtering to
     * getMethod/getDeclaredMethod for these non-SDK members.
     */
    private fun bluetoothA2dp(): Any? {
        val adapter = bluetoothAdapter()
        if (adapter != null) {
            // Primary route: adapter.getProfile(A2DP) -> raw BinderProxy.
            val binder = runCatching {
                resolveMethod(adapter.javaClass, "getProfile", Int::class.javaPrimitiveType!!)
                    ?.invoke(adapter, 2) // BluetoothProfile.A2DP
            }.getOrElse {
                android.util.Log.w(TAG, "bluetoothA2dp: getProfile failed", it)
                null
            }
            val wrapped = wrapA2dpStub(binder)
            if (wrapped != null) return wrapped
            // Second route: the adapter's own IBluetoothManager, found by field + method shape.
            val serviceBinder = runCatching {
                val field = adapter.javaClass.getDeclaredField("mService")
                field.isAccessible = true
                field.get(adapter)
            }.getOrNull()
            val profileMethod = serviceBinder?.javaClass?.methods?.firstOrNull {
                it.name == "getProfile" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }
            if (profileMethod != null) {
                val fallback = runCatching {
                    profileMethod.isAccessible = true
                    profileMethod.invoke(serviceBinder, 2)
                }.getOrNull()
                val wrappedFallback = wrapA2dpStub(fallback)
                if (wrappedFallback != null) return wrappedFallback
            }
        }
        android.util.Log.w(TAG, "No IBluetoothA2dp route")
        return null
    }

    /** Wraps a raw A2DP binder in the IBluetoothA2dp stub proxy, or null when it is not one. */
    private fun wrapA2dpStub(binder: Any?): Any? {
        if (binder == null) return null
        return runCatching {
            val stub = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
            val asInterface = resolveMethod(stub, "asInterface", android.os.IBinder::class.java)
            asInterface?.invoke(null, binder as android.os.IBinder)
        }.getOrElse {
            android.util.Log.w(TAG, "wrapA2dpStub failed", it)
            null
        }
    }

    /**
     * The local BluetoothAdapter. A bare service process has no Bluetooth bootstrap, so the
     * 23A probe's install-then-read pattern runs first; when a manager is already present it
     * is a no-op. Reflective lookups use enumeration for the hidden-API reasons in
     * [resolveMethod].
     */
    private fun bluetoothAdapter(): Any? {
        val init = try {
            Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
        } catch (e: Exception) {
            android.util.Log.w(TAG, "bluetoothAdapter: no BluetoothFrameworkInitializer", e)
            return null
        }
        val get = resolveMethod(init, "getBluetoothServiceManager")
        if (get?.invoke(null) == null) {
            val managerClass = try {
                Class.forName("android.os.BluetoothServiceManager")
            } catch (e: Exception) {
                android.util.Log.w(TAG, "bluetoothAdapter: no BluetoothServiceManager", e)
                return null
            }
            val manager = managerClass.declaredConstructors.firstOrNull { it.parameterCount == 0 }
                ?.let { ctor ->
                    runCatching { ctor.isAccessible = true; ctor.newInstance() }.getOrNull()
                }
            if (manager == null) {
                android.util.Log.w(TAG, "bluetoothAdapter: no BluetoothServiceManager constructor")
                return null
            }
            val set = resolveMethod(init, "setBluetoothServiceManager", managerClass)
            set?.invoke(null, manager)
        }
        return runCatching {
            resolveMethod(Class.forName("android.bluetooth.BluetoothAdapter"), "getDefaultAdapter")
                ?.invoke(null)
        }.onFailure {
            android.util.Log.w(TAG, "bluetoothAdapter: getDefaultAdapter failed", it)
        }.getOrNull()
    }

    /**
     * The first device whose A2DP connection state is STATE_CONNECTED (2). Queried through the
     * binder itself, which needs no app-level permission in the privileged process.
     *
     * Android 15 added an AttributionSource parameter to the A2DP binder queries, so each call
     * tries the classic no-arg shape first and retries with an attribution source when the
     * overload is the one-arg variant (as on LineageOS 22.2 / Android 15).
     */
    private fun firstConnectedA2dpDevice(a2dp: Any): Any? = run {
        val devices = runCatching {
            @Suppress("UNCHECKED_CAST")
            invokeBinder(a2dp, "getConnectedDevices") as? List<Any>
        }.onFailure {
            android.util.Log.w(TAG, "firstConnectedA2dpDevice: getConnectedDevices failed", it)
        }.getOrNull().orEmpty()
        devices.firstOrNull { device ->
            val state = runCatching {
                invokeBinder(
                    a2dp, "getConnectionState", android.bluetooth.BluetoothDevice::class.java, device
                ) as? Int
            }.getOrNull()
            state == 2 // BluetoothProfile.STATE_CONNECTED
        } ?: devices.firstOrNull()
    }

    /**
     * Invokes a binder query by name, tolerating the Android 15 AttributionSource overloads:
     * tries [args] as-is first, then the same call with a trailing attribution source appended
     * when the no-arg form is rejected or absent.
     */
    private fun invokeBinder(target: Any, name: String, vararg args: Any?): Any? {
        val direct = target.javaClass.methods
            .filter { it.name == name && it.parameterCount == args.size }
            .firstOrNull()
            ?.apply { isAccessible = true }
        if (direct != null) {
            val result = runCatching { direct.invoke(target, *args) }.getOrNull()
            if (result != null) return result
        }
        val withAttribution: List<Any?> = args.toList() + attributionSource()
        val attributionMethod = target.javaClass.methods.firstOrNull { m ->
            m.name == name && m.parameterCount == withAttribution.size &&
                m.parameterTypes.last().name.contains("AttributionSource")
        }?.apply { isAccessible = true }
        return attributionMethod?.invoke(target, *withAttribution.toTypedArray())
    }

    /** The BluetoothCodecStatus for [device], or null when unreadable. */
    private fun codecStatus(a2dp: Any, device: Any): Any? = runCatching {
        resolveMethod(
            a2dp.javaClass, "getCodecStatus",
            android.bluetooth.BluetoothDevice::class.java, attributionSourceClass()
        )?.invoke(a2dp, device, attributionSource())
    }.onFailure {
        android.util.Log.w(TAG, "codecStatus: getCodecStatus failed", it)
    }.getOrNull()

    /**
     * The codec names of one capability list. LineageOS 22.2 exposes
     * getCodecsLocalCapabilities/getCodecsSelectableCapabilities on the status object; older
     * builds used getLocalCodecs/getSelectableCodecs on the service. The entries are
     * BluetoothCodecConfig objects; on Android 13+ their getters return IntDef ints.
     */
    private fun codecList(a2dp: Any, status: Any, lineageName: String, legacyName: String): List<String> {
        for (target in listOf(status to lineageName, a2dp to legacyName)) {
            val (owner, method) = target
            val result = runCatching {
                resolveMethod(owner.javaClass, method)?.invoke(owner)
            }.getOrNull()
            @Suppress("UNCHECKED_CAST")
            val entries = result as? List<Any?> ?: continue
            val names = entries.mapNotNull { entry ->
                when (entry) {
                    is Int -> codecTypeNames[entry] ?: entry.toString()
                    else -> codecName(entry)
                }
            }
            if (names.isNotEmpty()) return names
        }
        return emptyList()
    }

    /**
     * The capability-list entry whose codec type matches [codec], for setCodecConfigPreference.
     * The binder takes a real BluetoothCodecConfig object, so the entry from the device's own
     * capability list is passed straight back rather than rebuilding one. Searches all four
     * capability list methods (LineageOS and legacy) before falling back to the active config.
     */
    private fun codecConfigFor(status: Any, codec: String): Any? {
        val methods = listOf(
            "getCodecsLocalCapabilities", "getLocalCodecs",
            "getCodecsSelectableCapabilities", "getSelectableCodecs"
        )
        for (method in methods) {
            val entries = runCatching {
                @Suppress("UNCHECKED_CAST")
                resolveMethod(status.javaClass, method)?.invoke(status) as? List<Any?>
            }.getOrNull() ?: continue
            val match = entries.firstOrNull { entry ->
                entry != null && codecName(entry).equals(codec, ignoreCase = true)
            }
            if (match != null) return match
        }
        // Fallback: if the target matches the active codec, use the active config
        val activeConfig = resolveMethod(status.javaClass, "getCodecConfig")?.invoke(status)
        if (activeConfig != null && codecName(activeConfig).equals(codec, ignoreCase = true)) {
            return activeConfig
        }
        return null
    }

    /**
     * The codec identity as a bare name ("AAC", "aptX HD", "LDAC", "SBC"). Android 13+
     * exposes getCodecName(); on LineageOS 22.2 / Android 15 only a 1-arg (AttributionSource)
     * overload exists, so the no-arg getter is absent. [codecTypeNames] resolves the IntDef
     * int from getCodecType() against the class's own SOURCE_CODEC_TYPE_* / CODEC_TYPE_*
     * constants (renamed in Android 13; both prefixes are tried). The raw constant name is
     * post-processed by [humanizeCodecName] to produce the display form.
     */
    private fun codecName(config: Any?): String? = runCatching {
        val cls = config?.javaClass ?: return null
        val type = resolveMethod(cls, "getCodecType")?.invoke(config) ?: return null
        when (type) {
            is Int -> humanizeCodecName(codecTypeNames[type] ?: type.toString())
            else -> type.toString().removeSuffix("_TYPE")
        }
    }.getOrNull()

    /**
     * Maps the raw constant suffix (e.g. "APTX_HD") to the human-readable codec name
     * ("aptX HD"). Only applied to values that actually come from the constant map;
     * genuine enum names from older builds pass through unchanged.
     */
    private fun humanizeCodecName(raw: String): String = when (raw.uppercase()) {
        "APTX_HD" -> "aptX HD"
        "APTX" -> "aptX"
        "APTX_ADAPTIVE" -> "aptX Adaptive"
        "LC3" -> "LC3"
        "OPUS" -> "Opus"
        else -> raw
    }

    /** "STEREO" — same IntDef-vs-enum handling as [codecName], via CHANNEL_MODE_* constants. */
    private fun modeName(config: Any?): String? = runCatching {
        val mode = resolveMethod(config?.javaClass ?: return null, "getChannelMode")?.invoke(config)
            ?: return null
        when (mode) {
            is Int -> channelModeNames[mode] ?: mode.toString()
            else -> mode.toString().removeSuffix("_MODE")
        }
    }.getOrNull()

    /**
     * The active sample rate in Hz. Android 13+ returns the IntDef int (1 = 44100); older
     * builds returned the real Hz, which passes through unchanged when no constant matches.
     */
    private fun codecHz(config: Any?): Int? = runCatching {
        val rate = resolveMethod(config?.javaClass ?: return null, "getSampleRate")
            ?.invoke(config) as? Int ?: return null
        sampleRateNames[rate]?.toIntOrNull() ?: rate
    }.getOrNull()

    /** The active bit depth, same IntDef-vs-raw handling as [codecHz] via BITS_PER_SAMPLE_*. */
    private fun codecBits(config: Any?): Int? = runCatching {
        val bits = resolveMethod(config?.javaClass ?: return null, "getBitsPerSample")
            ?.invoke(config) as? Int ?: return null
        bitsPerSampleNames[bits]?.toIntOrNull() ?: bits
    }.getOrNull()

    /**
     * value -> field-name map of the static int constants on [owner] whose names start with
     * any of [prefixes]. Android 13 turned the A2DP codec getters into IntDef int constants
     * and renamed the codec types to SOURCE_CODEC_TYPE_*; names are resolved from the class
     * itself instead of a hardcoded table, so the mapping survives ROMs that define extra
     * codecs. Earlier prefixes are tried first when both exist.
     */
    private fun intConstantMap(owner: Class<*>, vararg prefixes: String): Map<Int, String> =
        runCatching {
            owner.fields
                .filter { field -> prefixes.any { field.name.startsWith(it) } }
                .mapNotNull { field ->
                    val prefix = prefixes.first { field.name.startsWith(it) }
                    runCatching {
                        field.isAccessible = true
                        val value = field.get(null)
                        if (value is Int) value to field.name.removePrefix(prefix) else null
                    }.getOrNull()
                }
        }.getOrNull().orEmpty().toMap()

    private fun codecConfigClass(): Class<*> = Class.forName("android.bluetooth.BluetoothCodecConfig")

    private val codecTypeNames: Map<Int, String> by lazy {
        intConstantMap(codecConfigClass(), "CODEC_TYPE_", "SOURCE_CODEC_TYPE_")
    }
    private val sampleRateNames: Map<Int, String> by lazy {
        intConstantMap(codecConfigClass(), "SAMPLE_RATE_")
    }
    private val bitsPerSampleNames: Map<Int, String> by lazy {
        intConstantMap(codecConfigClass(), "BITS_PER_SAMPLE_")
    }
    private val channelModeNames: Map<Int, String> by lazy {
        intConstantMap(codecConfigClass(), "CHANNEL_MODE_")
    }

    /** A no-arg getter on [instance] resolved by enumeration ("getName", "getAddress"), or null. */
    private fun strField(instance: Any, name: String): String? = runCatching {
        resolveMethod(instance.javaClass, name)?.invoke(instance) as? String
    }.getOrNull()

    /**
     * The optional-codecs toggle on the binder, found by name and shape rather than exact
     * signature: ROMs differ in whether the second parameter is an AttributionSource.
     */
    private fun optionalCodecsMethod(a2dp: Any, name: String): java.lang.reflect.Method? =
        a2dp.javaClass.methods.firstOrNull { m ->
            m.name == name && m.parameterCount == 2 &&
                m.parameterTypes[0] == android.bluetooth.BluetoothDevice::class.java
        }

    /**
     * setCodecConfigPreference(device, config, attributionSource). The 23A probe located it by
     * name, arity and parameter shape because the AttributionSource parameter type is a hidden
     * class that cannot be named at compile time.
     */
    private fun setCodecConfigMethod(a2dp: Any): java.lang.reflect.Method? =
        a2dp.javaClass.methods.firstOrNull { m ->
            m.name == "setCodecConfigPreference" && m.parameterCount == 3 &&
                m.parameterTypes[0] == android.bluetooth.BluetoothDevice::class.java &&
                m.parameterTypes[2].name.contains("AttributionSource")
        }

    /**
     * The AttributionSource class for binder signatures. It lives in android.content (not
     * android.os) and is loaded reflectively so this file keeps compiling without the
     * hidden-API stub.
     */
    private fun attributionSourceClass(): Class<*> =
        Class.forName("android.content.AttributionSource")

    /**
     * The AttributionSource the binder checks against the caller. The uid must match the
     * binder caller (shell = 2000), never the pid — the 23A probe hit
     * "Calling uid: 2000 doesn't match source uid" with the wrong value.
     *
     * Constructors and the build() method are resolved by enumeration for the same reason the
     * binder methods are: hidden-API lookup filtering blocks getConstructor/getMethod for
     * non-SDK members in a process whose app targets a high SDK.
     */
    private fun attributionSource(): Any {
        val builderClass = Class.forName("android.content.AttributionSource\$Builder")
        var builder: Any? = null
        for (ctor in builderClass.declaredConstructors) {
            val params = ctor.parameterTypes
            val matches = (params.size == 1 && params[0] == Int::class.javaPrimitiveType) ||
                (params.size == 2 && params[0] == Int::class.javaPrimitiveType &&
                    params[1] == attributionSourceClass())
            if (!matches) continue
            val created = runCatching {
                ctor.isAccessible = true
                if (params.size == 1) ctor.newInstance(android.os.Process.myUid())
                else ctor.newInstance(android.os.Process.myUid(), null)
            }.getOrNull()
            if (created != null) {
                builder = created
                break
            }
        }
        val built = builder?.let { resolveMethod(builderClass, "build")?.invoke(it) }
        return built ?: throw IllegalStateException("AttributionSource.Builder unavailable")
    }

    private companion object {
        const val TAG = "FileService"

        /** UIDs accepted by one AudioMix; audioserver refuses mixes above this. */
        const val MAX_UIDS_PER_MIX = 20

        /** Render mixes a single AudioPolicy may carry. */
        const val MAX_MIXES_PER_POLICY = 50

        /** Service names for IAudioService; AOSP uses "media.audio_service" and some builds alias "audio". */
        private val AUDIO_SERVICE_NAMES = arrayOf("media.audio_service", "audio")

        /** The live render policy and the owner binder whose death must remove it. */
        @Volatile
        private var routedPolicy: Any? = null

        @Volatile
        private var routedToken: android.os.IBinder? = null

        /**
         * Runs on a binder thread when the app that requested routing dies. It deliberately lives
         * in the companion: the daemon may have been re-instantiated since the policy was
         * registered, and an instance field would lose the only handle to the live policy.
         */
        private val ROUTE_OWNER_RECIPIENT = object : android.os.IBinder.DeathRecipient {
            override fun binderDied() {
                android.util.Log.i(TAG, "audio route: owner process died; dropping routing")
                dropRoutedPolicy()
            }
        }

        /**
         * Reads the audio service's registration status.
         *
         * `AudioManager.registerAudioPolicy[Static]` answers with an `int`: 0 is
         * `AudioManager.SUCCESS` and every refusal is negative. Some releases wrapped it in a
         * Boolean, so both shapes are accepted — but the numeric one must be compared against
         * zero, not truthiness, or a successful registration reads as a refusal.
         */
        private fun registrationSucceeded(result: Any?): Boolean {
            val ok = when (result) {
                is Boolean -> result
                is Int -> result == 0
                else -> false
            }
            android.util.Log.i(TAG, "audio route: registration status=$result ok=$ok")
            return ok
        }

        /** Unregisters the live render policy, if any. Idempotent. */
        private fun dropRoutedPolicy() {
            routedToken?.let { token ->
                try {
                    token.unlinkToDeath(ROUTE_OWNER_RECIPIENT, 0)
                } catch (_: Exception) {
                    // The owner binder may already be dead; unregistration below still proceeds.
                }
            }
            routedToken = null
            val policy = routedPolicy ?: return
            routedPolicy = null
            runCatching {
                val audioManager = systemAudioManagerOrNull() ?: return@runCatching
                val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
                val unregister = resolveMethod(android.media.AudioManager::class.java, "unregisterAudioPolicy", policyClass)
                    ?: resolveMethod(android.media.AudioManager::class.java, "unregisterAudioPolicyAsync", policyClass)
                    ?: return@runCatching
                unregister.invoke(audioManager, policy)
            }.onFailure { android.util.Log.w(TAG, "audio route: unregister failed", it) }
        }

        /**
         * Requests a routing re-evaluation after a policy is registered.
         *
         * The policy mix only applies to *new* tracks created after registration. Tracks that were
         * already playing (including AAudio/MMMP/FAST tracks that may bypass the mix entirely) stay on
         * their original output. This method invalidates common media/game streams to request a
         * device/routing re-check. It deliberately avoids per-UID device affinity because that can
         * outlive the render policy without a verified snapshot/restore lifecycle.
         *
         * Failure is logged but not treated as a policy registration failure — the policy remains live.
         */
        private fun nudgeLiveTracks(): Boolean {
            var anyOk = false
            // Invalidate streams to trigger checkForDeviceAndOutputChanges / updateCallAndOutputRouting.
            //    This affects non-MMAP tracks; AAudio MMAP/FAST tracks explicitly bypass the primary mix
            //    and cannot be captured by a RENDER policy — we log that limitation honestly.
            val audioManager = systemAudioManagerOrNull()
            if (audioManager != null) {
                val invalidate = resolveMethod(audioManager.javaClass, "invalidateStreams", IntArray::class.java)
                if (invalidate != null) {
                    // Invalidate media/game/unknown streams (the usages covered by our RULE_MATCH_UID mixes).
                    // Stream types: 3=MUSIC, 15=GAME, 0=VOICE_CALL etc. We target the common playback streams.
                    val streams = intArrayOf(3, 15) // STREAM_MUSIC, STREAM_GAME
                    runCatching {
                        invalidate.invoke(audioManager, streams)
                        android.util.Log.i(TAG, "audio route: invalidateStreams invoked for media/game")
                        anyOk = true
                    }.onFailure { e ->
                        android.util.Log.w(TAG, "audio route: invalidateStreams failed", e)
                    }
                }
                // Also trigger the public routing re-evaluation path.
                val updateRouting = resolveMethod(audioManager.javaClass, "updateCallAndOutputRouting")
                if (updateRouting != null) {
                    runCatching {
                        updateRouting.invoke(audioManager)
                        android.util.Log.i(TAG, "audio route: updateCallAndOutputRouting invoked")
                    }.onFailure { e ->
                        android.util.Log.w(TAG, "audio route: updateCallAndOutputRouting failed", e)
                    }
                }
            }
            if (!anyOk) {
                android.util.Log.w(TAG, "audio route: nudgeLiveTracks — no nudge succeeded; live AAudio/MMMP tracks may not move")
            }
            return anyOk
        }

        /**
         * A real AudioManager for a process the shell user started with no app context.
         * Together with [systemContextOrNull] this mirrors what `adb shell cmd` tools do.
         */
        private fun systemAudioManagerOrNull(): android.media.AudioManager? = runCatching {
            val context = systemContextOrNull() ?: return null
            context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        }.getOrNull()

        /** The framework's own context, which carries a valid opPackageName for policies. */
        private fun systemContextOrNull(): android.content.Context? = runCatching {
            // Try currentApplication() first: works in the Shizuku user-service process where the
            // service runs as a regular app component with its own Application instance.
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            var activityThread = resolveMethod(activityThreadClass, "currentApplication")?.invoke(null)
            if (activityThread == null) {
                // Fallback: systemMain() for processes that have a system ActivityThread.
                activityThread = resolveMethod(activityThreadClass, "systemMain")?.invoke(null)
            }
            val at = activityThread ?: return null
            // Prefer getSystemContext() (carries opPackageName), fall back to the Application itself.
            val context = resolveMethod(at.javaClass, "getSystemContext")?.invoke(at)
                ?: at as? android.content.Context
            context as? android.content.Context
        }.getOrNull()

        /** AudioPlaybackConfiguration.PLAYER_STATE_STARTED; only this state is audible. */
        const val PLAYER_STATE_STARTED = 2

        const val COMMAND_TIMEOUT_SECONDS = 60L
        const val DRAIN_JOIN_MILLIS = 1000L

        /** Same grammar the client-side backend enforces before any AppOps command. */
        val PACKAGE_NAME_REGEX = Regex("""^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$""")

        /** uid -> package name, cached for the life of the service process. */
        val uidPackageCache = java.util.concurrent.ConcurrentHashMap<Int, String>()

        /**
         * Reflection helper for hidden framework members, by name and optional exact parameter
         * list.
         *
         * Why: the app targets a high SDK, so the Shizuku user-service process enforces hidden-API
         * restrictions. Those make the lookup methods (`getMethod`, `getDeclaredMethod`) throw
         * [NoSuchMethodException] for blacklisted members, while the method enumerations are not
         * filtered and [java.lang.reflect.Method.invoke] on an already-obtained method is not
         * re-checked. Enumeration + [isAccessible] is therefore the reliable route to hidden binder
         * methods. [paramTypes], when given, pins the exact overload.
         *
         * Lives in the companion because binder-death cleanup ([ROUTE_OWNER_RECIPIENT]) runs with
         * no service instance in hand.
         */
        private fun resolveMethod(
            owner: Class<*>,
            name: String,
            vararg paramTypes: Class<*>
        ): java.lang.reflect.Method? =
            (owner.methods.asSequence() + owner.declaredMethods.asSequence())
                .firstOrNull { m ->
                    m.name == name && (paramTypes.isEmpty() || m.parameterTypes.contentEquals(paramTypes))
                }
                ?.apply { isAccessible = true }
    }
}

/**
 * Maps the mode word `cmd appops get` prints for TAKE_AUDIO_FOCUS to the AOSP AppOpsManager
 * constant. Pure and internal so the focus-mode contract is unit-testable without a privileged
 * process; [FileService.getAudioFocusMode] is the only caller.
 */
internal fun audioFocusModeCode(modeWord: String): Int = when (modeWord) {
    "allow" -> 0       // MODE_ALLOWED
    "ignore" -> 1      // MODE_IGNORED
    "deny" -> 2        // MODE_ERRORED (appops prints "deny" for errored)
    "default" -> 3     // MODE_DEFAULT
    "foreground" -> 4  // MODE_FOREGROUND
    else -> -1
}

/**
 * Whether the codec-preference binder call can be considered issued.
 *
 * Split out as a pure function because the failure it guards was silent: a device whose
 * `BluetoothA2dp` exposes no `setCodecConfigPreference` method reported success, so the codec
 * card moved to "Confirming" for a write that never happened. A missing method, a null callback
 * and a thrown binder exception all mean "not issued".
 *
 * @param methodFound whether the hidden binder method was actually resolved on this device.
 * @param invoke performs the call; any exception it throws is treated as a refusal.
 */
internal fun issueCodecPreference(methodFound: Boolean, invoke: () -> Unit): Boolean {
    if (!methodFound) return false
    return try {
        invoke()
        true
    } catch (_: Throwable) {
        false
    }
}
