package com.catsmoker.app.screens.gaming.audio

import android.media.AudioDeviceInfo
import android.os.Build

/**
 * One physical output a game can be pinned to.
 *
 * [wireType] is the only field that crosses the binder: the privileged UserService resolves it
 * back to an `AudioDeviceInfo` type constant. The strings are a wire contract with
 * `FileService.resolveAudioDevice` — renaming one silently mis-routes audio instead of failing,
 * so they are matched in `AudioSplitRoutingTest` rather than left to a comment.
 *
 * [deviceAddress] is present only for Bluetooth. Two A2DP headsets can be connected at once and
 * the type alone cannot tell them apart, so the address is part of both the request and the key.
 */
data class AudioRouteTarget(
    val key: String,
    val label: String,
    val wireType: String,
    val deviceAddress: String? = null
)

/**
 * Maps the device list the audio stack reports into the targets this app can actually route to.
 *
 * A device this app has no route path for is dropped rather than shown greyed out: a target the
 * privileged side cannot resolve would produce a switch that never moves audio, which is the
 * degraded substitute the capability rules forbid.
 */
internal object AudioRouteTargets {

    /** Wire token for a Bluetooth A2DP sink. */
    const val WIRE_BLUETOOTH_A2DP = "bluetooth_a2dp"

    /** Wire token for a 3.5 mm headset with microphone. */
    const val WIRE_WIRED_HEADSET = "wired_headset"

    /** Wire token for 3.5 mm headphones without a microphone. */
    const val WIRE_WIRED_HEADPHONES = "wired_headphones"

    /** Wire token for a USB audio device. */
    const val WIRE_USB_DEVICE = "usb_device"

    /** Wire token for a USB headset. */
    const val WIRE_USB_HEADSET = "usb_headset"

    /** Wire token for the built-in speaker. */
    const val WIRE_SPEAKER = "speaker"

    /**
     * Builds the target for one reported output, or null when this app has no route path for it.
     *
     * Split out from [forDevice] so the mapping is unit-testable: `AudioDeviceInfo` is final with
     * no public constructor, so a test cannot build one.
     */
    fun forType(type: Int, address: String?, productName: CharSequence?): AudioRouteTarget? {
        val wire = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> WIRE_BLUETOOTH_A2DP
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> WIRE_WIRED_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> WIRE_WIRED_HEADPHONES
            AudioDeviceInfo.TYPE_USB_DEVICE -> WIRE_USB_DEVICE
            AudioDeviceInfo.TYPE_USB_HEADSET -> WIRE_USB_HEADSET
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> WIRE_SPEAKER
            else -> return null
        }
        // A2DP without an address cannot be told apart from a second headset, and the privileged
        // side would have to pick one — refuse instead of guessing which headset gets the game.
        if (wire == WIRE_BLUETOOTH_A2DP && address.isNullOrBlank()) return null
        val normalizedAddress = address?.takeIf { wire == WIRE_BLUETOOTH_A2DP }
        return AudioRouteTarget(
            key = keyOf(wire, normalizedAddress),
            label = labelOf(wire, productName),
            wireType = wire,
            deviceAddress = normalizedAddress
        )
    }

    /** Target for one device as reported by `AudioManager.getDevices(GET_DEVICES_OUTPUTS)`. */
    fun forDevice(device: AudioDeviceInfo): AudioRouteTarget? {
        // AudioDeviceInfo.getAddress requires API 28; below that Bluetooth targets have no
        // address and forType rejects A2DP without one rather than guessing.
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address else null
        return forType(device.type, address, device.productName)
    }

    /**
     * Targets for a whole device list, de-duplicated by key and ordered speaker-last so the row
     * of chips puts the interesting outputs first.
     */
    fun fromDevices(devices: List<AudioDeviceInfo>): List<AudioRouteTarget> = devices
        .mapNotNull(::forDevice)
        .distinctBy(AudioRouteTarget::key)
        .sortedBy { it.wireType == WIRE_SPEAKER }

    /** Stable identity for a target: the wire token plus the address that distinguishes it. */
    fun keyOf(wireType: String, address: String?): String =
        if (address.isNullOrBlank()) wireType else "$wireType:$address"

    /**
     * Human label. The product name is what the user recognises ("soundcore P20i"), but a
     * nameless device still gets a label that says which class of output it is.
     */
    private fun labelOf(wireType: String, productName: CharSequence?): String {
        val name = productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        return when (wireType) {
            WIRE_BLUETOOTH_A2DP -> name ?: "Bluetooth headset"
            WIRE_WIRED_HEADSET -> name ?: "Wired headset"
            WIRE_WIRED_HEADPHONES -> name ?: "Wired headphones"
            WIRE_USB_DEVICE -> name ?: "USB audio"
            WIRE_USB_HEADSET -> name ?: "USB headset"
            WIRE_SPEAKER -> "Phone speaker"
            else -> wireType
        }
    }
}
