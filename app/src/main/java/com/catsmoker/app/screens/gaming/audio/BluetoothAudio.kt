package com.catsmoker.app.screens.gaming.audio

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the connected A2DP device is actually playing, and what the two codec lists say.
 *
 * Every field is nullable because the binder only reports what it reports: a missing sample
 * rate stays missing instead of being filled with a default. The three lists have distinct
 * meanings and must never be merged in the UI:
 *
 * - [localCodecs] — **phone-local** capabilities: what the phone's stack can encode.
 * - [selectableCodecs] — **headset-selectable**: what the headset accepts right now in this
 *   connection. Only these can actually be switched to.
 * - [activeCodec] — what is actually streaming.
 */
data class BluetoothCodecInfo(
    val deviceName: String?,
    val deviceAddress: String?,
    val activeCodec: String?,
    val sampleRate: Int?,
    val bitsPerSample: Int?,
    val channelMode: String?,
    val localCodecs: List<String>,
    val selectableCodecs: List<String>,
    /** Major device class (e.g., AUDIO_VIDEO, PHONE). See BluetoothClass.Device.Major. */
    val deviceMajorClass: Int? = null,
    /** Minor device class (e.g., WEARABLE_HEADSET, HANDSFREE, LOUDSPEAKER). See BluetoothClass.Device.Minor. */
    val deviceMinorClass: Int? = null,
    /** Human-readable device type label derived from major/minor class (e.g., "Headphones", "Speaker", "Car Audio"). */
    val deviceTypeLabel: String? = null
)

/**
 * Why a codec is or is not offered in the switcher. Pure mapping so the "explain why an
 * unavailable codec cannot be selected" rule is unit-testable without a device.
 */
enum class CodecOfferState {
    /** This codec is streaming right now. */
    ACTIVE,

    /** The headset accepts it in the current connection; selecting it is possible. */
    SELECTABLE,

    /** The phone's stack can encode it, but the headset is not accepting it in this
     *  connection (e.g. LDAC on an AAC/SBC headset). The phone cannot force the headset to
     *  accept a codec it does not offer, so selecting it alone will not take effect. */
    NOT_SELECTABLE,

    /** Not in the phone's local list at all — this phone cannot encode it. */
    NOT_SUPPORTED
}

/**
 * The offer state of [codec] given [info]. A codec that is both local and selectable is
 * SELECTABLE unless it is the active one; a codec the headset lists locally but does not
 * currently accept is NOT_SELECTABLE; anything else is NOT_SUPPORTED.
 */
fun codecOfferState(codec: String, info: BluetoothCodecInfo): CodecOfferState {
    if (codec.equals(info.activeCodec, ignoreCase = true)) return CodecOfferState.ACTIVE
    if (info.selectableCodecs.any { it.equals(codec, ignoreCase = true) }) return CodecOfferState.SELECTABLE
    if (info.localCodecs.any { it.equals(codec, ignoreCase = true) }) return CodecOfferState.NOT_SELECTABLE
    return CodecOfferState.NOT_SUPPORTED
}

/**
 * Parses the JSON wire format of [IFileService.getBluetoothCodecStatus]. Returns null for the
 * failure sentinel ("[]"), blank input or malformed JSON — the caller renders "not readable",
 * never a guessed codec. Pure and top-level so the wire contract is unit-testable.
 */
fun parseBluetoothCodecJson(json: String): BluetoothCodecInfo? {
    if (json.isBlank() || json.trim() == "[]") return null
    return try {
        val obj = JSONObject(json)
        val majorClass = obj.optIntOrNull("deviceMajorClass")
        val minorClass = obj.optIntOrNull("deviceMinorClass")
        val typeLabel = majorClass?.let { maj ->
            obj.optString("deviceTypeLabel").takeIf { it.isNotBlank() }
                ?: bluetoothDeviceTypeLabel(maj, minorClass ?: 0)
        }
        BluetoothCodecInfo(
            deviceName = obj.optString("deviceName").takeIf { it.isNotBlank() },
            deviceAddress = obj.optString("deviceAddress").takeIf { it.isNotBlank() },
            activeCodec = obj.optString("activeCodec").takeIf { it.isNotBlank() },
            sampleRate = obj.optIntOrNull("sampleRate"),
            bitsPerSample = obj.optIntOrNull("bitsPerSample"),
            channelMode = obj.optString("channelMode").takeIf { it.isNotBlank() },
            localCodecs = obj.stringList("localCodecs"),
            selectableCodecs = obj.stringList("selectableCodecs"),
            deviceMajorClass = majorClass,
            deviceMinorClass = minorClass,
            deviceTypeLabel = typeLabel
        )
    } catch (_: Exception) {
        null
    }
}

/**
 * Maps Bluetooth major/minor device class to a human-readable label.
 * Based on Bluetooth Assigned Numbers: Device Class Major/Minor.
 */
internal fun bluetoothDeviceTypeLabel(majorClass: Int, minorClass: Int): String {
    return when (majorClass) {
        // Major Class: Audio/Video (0x04)
        0x04 -> when (minorClass) {
            0x01 -> "Wearable Headset"
            0x02 -> "Handsfree"
            0x03 -> "Microphone"
            0x04 -> "Loudspeaker"
            0x05 -> "Headphones"
            0x06 -> "Portable Audio"
            0x07 -> "Car Audio"
            0x08 -> "Set-top Box"
            0x09 -> "HiFi Audio Device"
            0x0A -> "VCR"
            0x0B -> "Video Camera"
            0x0C -> "Camcorder"
            0x0D -> "Video Monitor"
            0x0E -> "Video Display & Loudspeaker"
            0x0F -> "Video Conferencing"
            0x10 -> "Gaming/Toy"
            else -> "Audio/Video Device"
        }
        // Major Class: Phone (0x02)
        0x02 -> when (minorClass) {
            0x01 -> "Cellular"
            0x02 -> "Cordless"
            0x03 -> "Smartphone"
            0x04 -> "Wired Modem"
            0x05 -> "Common ISDN Access"
            else -> "Phone"
        }
        // Major Class: Computer (0x01)
        0x01 -> when (minorClass) {
            0x01 -> "Desktop"
            0x02 -> "Server"
            0x03 -> "Laptop"
            0x04 -> "Handheld PC/PDA"
            0x05 -> "Palm-size PC/PDA"
            0x06 -> "Wearable Computer"
            else -> "Computer"
        }
        // Major Class: Peripheral (0x05)
        0x05 -> "Peripheral"
        // Major Class: Imaging (0x06)
        0x06 -> "Imaging Device"
        // Major Class: Wearable (0x07)
        0x07 -> "Wearable"
        // Major Class: Toy (0x08)
        0x08 -> "Toy"
        // Major Class: Health (0x09)
        0x09 -> "Health Device"
        else -> "Unknown Device"
    }
}

/**
 * Sanitizes a raw battery reading. Only 0..100 is a real level; -1 (not reported), 101+ and
 * negative values become null so the UI says "Battery not reported" instead of showing a
 * fabricated number. Pure — the service side also clamps, this is the second gate.
 */
fun sanitizeBatteryLevel(raw: Int?): Int? = raw?.takeIf { it in 0..100 }

private fun JSONObject.optIntOrNull(name: String): Int? =
    if (has(name) && !isNull(name)) optInt(name) else null

private fun JSONObject.stringList(name: String): List<String> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        array.optString(i).takeIf { it.isNotBlank() }
    }
}