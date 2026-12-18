package com.catsmoker.app.screens.gaming.audio

import android.content.Context
import android.media.AudioDeviceInfo
import com.catsmoker.app.R

/**
 * How one output device is named in the Audio tab.
 *
 * `productName` on its own is not an identity: ROMs report several outputs with the same product
 * string (a MIUI build names the speaker, the wired path and the USB path alike), so a list built
 * from it alone shows the same line three times. The device type is the part that actually
 * differs, and the product name is only appended when it says something the type does not.
 *
 * Shared with [AudioBoostController] so the boost readout and the device list can never disagree
 * about what the current output is called.
 */
internal fun audioDeviceLabel(context: Context, device: AudioDeviceInfo): String {
    val kind = audioDeviceTypeLabel(context, device.type)
    val name = device.productName?.toString()?.trim().orEmpty()
    return if (name.isEmpty() || name.equals(kind, ignoreCase = true)) kind else "$kind — $name"
}

/**
 * The localised class name for an [AudioDeviceInfo] type.
 *
 * The BLE and eARC type constants are API 31+ additions but compile to inlined ints, so comparing
 * them is safe on older releases where the framework can never report those values.
 */
internal fun audioDeviceTypeLabel(context: Context, type: Int): String = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST -> context.getString(R.string.gt_audio_bt)

    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL -> context.getString(R.string.gt_audio_wired)

    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_ACCESSORY,
    AudioDeviceInfo.TYPE_DOCK -> context.getString(R.string.gt_audio_usb)

    AudioDeviceInfo.TYPE_HDMI,
    AudioDeviceInfo.TYPE_HDMI_ARC,
    AudioDeviceInfo.TYPE_HDMI_EARC -> context.getString(R.string.gt_audio_hdmi)

    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> context.getString(R.string.gt_audio_speaker)
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> context.getString(R.string.gt_audio_earpiece)
    else -> context.getString(R.string.gt_audio_unknown)
}
