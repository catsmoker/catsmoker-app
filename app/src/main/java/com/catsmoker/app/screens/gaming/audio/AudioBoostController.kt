package com.catsmoker.app.screens.gaming.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.catsmoker.app.format.ignoreFailure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.collections.LinkedHashMap

/**
 * Session-0 loudness boost + 10-band ISO EQ using pure [DynamicsProcessing] (API 28+).
 *
 * The old implementation stacked a global make-up-gain enhancer, a double-gain
 * [DynamicsProcessing] limiter, a keep-alive visualiser effect and a media-key bounce — each of
 * which fails silently on different devices, leaving a slider that claims to boost while
 * changing zero decibels. This rewrite keeps one effect that has a verifiable contract:
 * [DynamicsProcessing] with a pre-gain stage, a 10-band pre-EQ, and a hard limiter, attached
 * to the global output mix (session 0). The effect either attaches and [hasControl] returns
 * true, or it does not, and the UI must not pretend otherwise.
 *
 * Effects on the global mix are torn down when the active output device changes. An
 * [AudioDeviceCallback] rebuilds the chain and re-applies the level/EQ instead of leaving
 * the user with a slider that claims to be doing something.
 *
 * This is a process-scoped singleton. The boost/EQ sits on the global mix so it survives the
 * user leaving the Gaming Tools screen and opening a game. Turning the boost *off* is
 * [applyBoost] with level 0 (and EQ flat), which releases the effect. [release] is only for genuine
 * end-of-life; nothing in the UI calls it.
 *
 * Per-device EQ profiles are keyed by output type: bt:<mac>, wired, usb, or speaker.
 * Profiles auto-load on output change; the UI surfaces the active profile name.
 */
class AudioBoostController(private val context: Context) {
    private val audioManager: AudioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var dynamicsProcessing: DynamicsProcessing? = null
    private val handler = Handler(Looper.getMainLooper())

    // Every state mutation below runs on this one daemon thread. Device callbacks arrive on the
    // main handler, and UI/startup callers can come from any dispatcher; both are queued here so
    // applyBoost/setEqBand/onOutputChanged can never race or tear down each other's effect.
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "catsmoker-audio-boost").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)

    private var currentLevel = 0
    private var currentEqPreset = EqPreset.Flat
    private var currentEqGains = IntArray(EQ_BAND_COUNT) // dB * 100 for precision
    private var released = false

    /**
     * Unit this engine proved it accepts for [DynamicsProcessing.EqBand] cutoffs; null until the
     * first effect is created. See [createEffect].
     */
    private var eqCutoffScale: CutoffScale? = null

    /** Cutoff unit a [DynamicsProcessing.EqBand] table is written in. */
    private enum class CutoffScale { MILLIHERTZ, HERTZ }

    // Private mutable state flows for proper exposure
    private val _outputDevice = MutableStateFlow<String?>(null)
    private val _outputProfileKey = MutableStateFlow<String?>(null)
    private val _eqPreset = MutableStateFlow<EqPreset>(EqPreset.Flat)
    private val _eqGains = MutableStateFlow<IntArray>(IntArray(EQ_BAND_COUNT))
    private val _effectsAttached = MutableStateFlow<Boolean?>(null)

    /** Human-readable active output device, or null before the first query. */
    val outputDevice: StateFlow<String?> = _outputDevice.asStateFlow()

    /** Per-device profile key (bt:<mac>, wired, usb, speaker). */
    val outputProfileKey: StateFlow<String?> = _outputProfileKey.asStateFlow()

    /** Current EQ preset. */
    val eqPreset: StateFlow<EqPreset> = _eqPreset.asStateFlow()

    /** Current per-band EQ gains in centi-dB (10 bands). */
    val eqGains: StateFlow<IntArray> = _eqGains.asStateFlow()

    /**
     * Whether the framework attached the [DynamicsProcessing] effect and [hasControl] returned true.
     *
     * Null means "not attempted yet" — a card cannot claim the feature works before anything has
     * run, and it must not claim it is unsupported either. A false here is evidence: the effect
     * constructor or its [enabled] write was refused, or [hasControl] returned false, so the
     * slider would move without changing a single decibel.
     */
    val effectsAttached: StateFlow<Boolean?> = _effectsAttached.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = submit { onOutputChangedInternal() }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = submit { onOutputChangedInternal() }
    }

    init {
        submit {
            audioManager.registerAudioDeviceCallback(deviceCallback, handler)
            _outputDevice.value = describeActiveOutput()
            _outputProfileKey.value = deriveProfileKey()
            loadProfileForCurrentOutput()
        }
    }

    private fun submit(block: () -> Unit) {
        if (closed.get()) return
        try {
            executor.execute { if (!released) block() }
        } catch (_: RejectedExecutionException) {
            // Already released; nothing to apply.
        }
    }

    private fun onOutputChangedInternal() {
        if (released) return
        _outputDevice.value = describeActiveOutput()
        val newKey = deriveProfileKey()
        val keyChanged = _outputProfileKey.value != newKey
        _outputProfileKey.value = newKey
        // The new output path needs its own effect instance; reuse yields a silent no-op.
        teardownEffects()
        if (keyChanged) {
            loadProfileForCurrentOutput()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hasActiveEffect()) {
            applyDynamicsProcessing()
        }
        _effectsAttached.value = dynamicsProcessing?.hasControl() == true
    }

    /** [AudioDeviceInfo.getAddress] exists from API 28; below it Bluetooth matching cannot use it. */
    private fun deviceAddress(device: AudioDeviceInfo): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address else null

    /** Derives the profile key from the active output device. */
    private fun deriveProfileKey(): String? = activeOutputDevice()?.let { device ->
        profileKeyFor(device.type, deviceAddress(device))
    }

    /** Loads the EQ profile for the current output device. */
    private fun loadProfileForCurrentOutput() {
        val key = _outputProfileKey.value ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val presetName = prefs.getString("$key.preset", EqPreset.Flat.name)
        // A profile saved under a preset that no longer exists falls back to Flat instead of
        // crashing the whole audio screen on a stale preference.
        currentEqPreset = presetName
            ?.let { name -> runCatching { EqPreset.valueOf(name) }.getOrNull() }
            ?: EqPreset.Flat
        for (i in 0 until EQ_BAND_COUNT) {
            currentEqGains[i] = prefs.getInt("$key.eq.$i", 0)
        }
        // Update state flows
        _eqPreset.value = currentEqPreset
        _eqGains.value = currentEqGains.copyOf()
    }

    /** Saves the EQ profile for the current output device. */
    private fun saveProfileForCurrentOutput() {
        val key = _outputProfileKey.value ?: return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString("$key.preset", currentEqPreset.name)
            for (i in 0 until EQ_BAND_COUNT) {
                putInt("$key.eq.$i", currentEqGains[i])
            }
        }
    }

    /** Whether there is any reason to keep the effect attached (boost > 0 or non-flat EQ). */
    private fun hasActiveEffect(): Boolean = currentLevel > 0 || currentEqGains.any { it != 0 }

    /**
     * @param level 0..100. 0 releases the effect *only if EQ is also flat*; a retained
     *   instance still occupies a slot in the global chain, so "off" with flat EQ means nothing is attached.
     */
    fun applyBoost(level: Int) {
        submit { applyBoostInternal(level) }
    }

    private fun applyBoostInternal(level: Int) {
        if (released) return
        currentLevel = level.coerceIn(0, MAX_LEVEL)

        if (!hasActiveEffect()) {
            teardownEffects()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _effectsAttached.value = false
            return
        }

        applyDynamicsProcessing()
        _effectsAttached.value = dynamicsProcessing?.hasControl() == true
    }

    /**
     * Re-attaches the effect after the band table changed.
     *
     * Bands only ever reach this engine through the config bundle, and a config cannot be
     * re-applied to a live effect, so a band change releases the old instance and creates a new
     * one. The gain and limiter settings are rebuilt identically, so the only thing that moves is
     * the band table.
     */
    private fun reattachForBands() {
        if (!hasActiveEffect()) {
            teardownEffects()
            return
        }
        ignoreFailure { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _effectsAttached.value = false
            return
        }
        applyDynamicsProcessing()
        _effectsAttached.value = dynamicsProcessing?.hasControl() == true
    }

    /**
     * Sets the EQ preset and applies it immediately if the effect is active.
     */
    fun setEqPreset(preset: EqPreset) {
        submit {
            currentEqPreset = preset
            currentEqGains = preset.gains.copyOf()
            _eqPreset.value = preset
            _eqGains.value = currentEqGains.copyOf()
            saveProfileForCurrentOutput()
            reattachForBands()
        }
    }

    /**
     * Sets a single EQ band gain and applies it immediately if the effect is active.
     * @param bandIndex 0..9 (31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz)
     * @param gainCentiDb Gain in centi-dB (dB × 100), range -1200..+1200. The UI already works
     *   in this unit, and [currentEqGains] stores it directly, so clamping it as whole dB
     *   (the old -12..+12 bound) crushed every drag to ±0.12 dB.
     */
    fun setEqBand(bandIndex: Int, gainCentiDb: Int) {
        if (bandIndex !in 0 until EQ_BAND_COUNT) return
        val clamped = clampEqGainCentiDb(gainCentiDb)
        submit {
            if (currentEqGains[bandIndex] == clamped) return@submit

            // Seed Custom from the active preset on the first band change after a preset selection.
            // This ensures dragging a band doesn't reset other bands to zero.
            if (currentEqPreset != EqPreset.Custom) {
                currentEqPreset = EqPreset.Custom
                _eqPreset.value = EqPreset.Custom
            }

            currentEqGains[bandIndex] = clamped
            _eqGains.value = currentEqGains.copyOf()
            saveProfileForCurrentOutput()
            reattachForBands()
        }
    }

    /**
     * Sets all EQ band gains at once and applies them immediately if the effect is active.
     * @param gainsCentiDb Array of 10 gains in centi-dB (dB × 100), each -1200..+1200
     */
    fun setAllEqBands(gainsCentiDb: IntArray) {
        if (gainsCentiDb.size != EQ_BAND_COUNT) return
        val copy = gainsCentiDb.copyOf()
        submit {
            for (i in 0 until EQ_BAND_COUNT) {
                currentEqGains[i] = clampEqGainCentiDb(copy[i])
            }
            currentEqPreset = EqPreset.Custom
            _eqPreset.value = EqPreset.Custom
            _eqGains.value = currentEqGains.copyOf()
            saveProfileForCurrentOutput()
            reattachForBands()
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun applyDynamicsProcessing() {
        try {
            // Bands travel inside the config: this effect engine refuses every effect-level band
            // write ("bad parameter value"), so one effect is rebuilt per band change instead.
            val fx = dynamicsProcessing ?: createEffect().also { dynamicsProcessing = it }

            // The only gain stage DynamicsProcessing has is the per-channel input gain (dB).
            // Level 0..100 maps to 0..MAX_BOOST_DB via the same curve the UI displays;
            // the limiter catches what the gain clips.
            fx.setInputGainAllChannelsTo(boostGainDb(currentLevel))
            fx.enabled = true
        } catch (t: Throwable) {
            Log.w(TAG, "DynamicsProcessing unavailable", t)
            ignoreFailure { dynamicsProcessing?.release() }
            dynamicsProcessing = null
        }
    }

    /**
     * Creates the effect, settling once which cutoff unit this device's engine accepts.
     *
     * [DynamicsProcessing.EqBand] documents its cutoff in milliHertz and AOSP validates that
     * range, but the LineageOS 22.2 build on POCO surya validates against 20 kHz in plain Hz:
     * the documented mHz table is refused with `AudioEffect: bad parameter value` while the Hz
     * table is accepted (both measured on device, same bands, same gains). The documented unit
     * is tried first so stock devices keep AOSP semantics; whichever unit the engine accepted is
     * remembered, so every later rebuild speaks the same one.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun createEffect(): DynamicsProcessing {
        val settled = eqCutoffScale
        if (settled != null) {
            return DynamicsProcessing(0, GLOBAL_SESSION, buildConfig(settled))
                .also { logEngineBands(it) }
        }
        var refusalMessage: String? = null
        try {
            val fx = DynamicsProcessing(0, GLOBAL_SESSION, buildConfig(CutoffScale.MILLIHERTZ))
            eqCutoffScale = CutoffScale.MILLIHERTZ
            logEngineBands(fx)
            return fx
        } catch (t: IllegalArgumentException) {
            refusalMessage = t.message
        }
        val fx = DynamicsProcessing(0, GLOBAL_SESSION, buildConfig(CutoffScale.HERTZ))
        eqCutoffScale = CutoffScale.HERTZ
        Log.i(TAG, "EQ cutoffs must be Hz on this engine (mHz refused: $refusalMessage)")
        logEngineBands(fx)
        return fx
    }

    /**
     * Reads the band table back out of the engine, so a gain that never reached the effect shows
     * up in the log instead of only in the UI.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun logEngineBands(fx: DynamicsProcessing) {
        runCatching {
            val eq = fx.config.getPreEqByChannelIndex(0)
            val table = (0 until fx.config.preEqBandCount).joinToString { i ->
                val band = eq.getBand(i)
                "${band.cutoffFrequency.toInt()}Hz@${band.gain}dB"
            }
            Log.i(TAG, "EQ engine bands: $table")
        }.onFailure { Log.w(TAG, "EQ engine readback failed: $it") }
    }

    /**
     * Builds the effect configuration with the whole band table inside it.
     *
     * This engine refuses every effect-level `setPreEqBandByChannelIndex` write with "bad
     * parameter value" - all ten bands, both channels - while the effect itself creates fine
     * (observed live on POCO surya / LineageOS 22.2). Bands therefore travel in the config
     * bundle that `dp_set_config` reads at construction, so a band change rebuilds the effect
     * rather than writing a parameter into it.
     *
     * [scale] is not a preference: it is the unit this engine proved it accepts (see
     * [createEffect]); the band table is identical either way.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun buildConfig(scale: CutoffScale): DynamicsProcessing.Config {
        val builder = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNEL_COUNT,
            true, EQ_BAND_COUNT,    // pre-EQ enabled with 10 bands
            false, 0,                // no MBC
            false, 0,                // no post-EQ
            true                     // limiter in use
        )
            .setPreEqAllChannelsTo(buildPreEq(scale))
            .setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(
                    true,                 // in use (must match the config)
                    true,                 // enabled
                    0,                    // link group: all channels react together
                    LIMITER_ATTACK_MS,    // ms
                    LIMITER_RELEASE_MS,   // ms
                    LIMITER_RATIO,        // 20:1 — hard knee
                    LIMITER_THRESHOLD_DB, // -1 dBFS ceiling
                    0f                    // no post-gain
                )
            )
        // Cutoff frequencies are in mHz (milliHertz) = Hz * 1000. Every band is written on every
        // rebuild, so the table stays sorted by cutoff no matter which band the user moved.
        return builder.build()
    }

    /**
     * One [DynamicsProcessing.Eq] carrying all ten bands, for the config builder to copy.
     *
     * `Config.Builder` has no per-band setter — the band table only exists on [DynamicsProcessing.Eq],
     * which the builder then accepts as a whole via `setPreEqAllChannelsTo`.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun buildPreEq(scale: CutoffScale): DynamicsProcessing.Eq {
        val eq = DynamicsProcessing.Eq(true, true, EQ_BAND_COUNT)
        for (i in 0 until EQ_BAND_COUNT) {
            eq.setBand(
                i,
                DynamicsProcessing.EqBand(
                    true,
                    when (scale) {
                        CutoffScale.MILLIHERTZ -> EQ_CENTER_FREQUENCIES_MHZ[i].toFloat()
                        CutoffScale.HERTZ -> EQ_CENTER_FREQUENCIES[i].toFloat()
                    },
                    currentEqGains[i].toFloat() / 100f  // centi-dB -> dB
                )
            )
        }
        return eq
    }

    private fun teardownEffects() {
        ignoreFailure { dynamicsProcessing?.enabled = false }
        ignoreFailure { dynamicsProcessing?.release() }
        dynamicsProcessing = null
    }

    /**
     * Permanent end of life: after this the controller is inert and cannot be revived.
     *
     * Not a screen-teardown hook. Use `applyBoost(0)` to turn the boost off — that releases the effect
     * but leaves the controller able to boost again. Nothing in the UI calls this, because the boost is
     * meant to outlive every screen in the process.
     */
    fun release() {
        if (!closed.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    released = true
                    ignoreFailure { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
                    teardownEffects()
                } finally {
                    executor.shutdown()
                }
            }
        } catch (_: RejectedExecutionException) {
            executor.shutdown()
        }
    }

    private fun describeActiveOutput(): String? = try {
        activeOutputDevice()?.let { device -> audioDeviceLabel(context, device) }
    } catch (t: Throwable) {
        Log.w(TAG, "Could not enumerate output devices", t)
        null
    }

    private fun activeOutputDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The framework tells us exactly where media would be routed.
            val routed = runCatching {
                audioManager.getAudioDevicesForAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
            }.getOrNull()?.firstOrNull()
            if (routed != null) return routed
        }

        // Otherwise approximate the platform's routing precedence by what is connected.
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return ROUTING_PRECEDENCE.firstNotNullOfOrNull { type ->
            devices.firstOrNull { it.type == type }
        } ?: devices.firstOrNull()
    }

    companion object {
        const val TAG = "AudioBoostController"

        /** Session 0 = the global output mix. */
        const val GLOBAL_SESSION = 0
        const val MAX_LEVEL = 100
        const val CHANNEL_COUNT = 2

        /** Number of ISO EQ bands (10-band: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz). */
        const val EQ_BAND_COUNT = 10

        /** ISO center frequencies for the 10 bands in Hz. */
        val EQ_CENTER_FREQUENCIES = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

        /** ISO center frequencies in mHz (Hz * 1000) for DynamicsProcessing EqBand. */
        val EQ_CENTER_FREQUENCIES_MHZ = intArrayOf(31000, 62000, 125000, 250000, 500000, 1000000, 2000000, 4000000, 8000000, 16000000)

        /** EQ gain range in dB. */
        const val MIN_EQ_DB = -12
        const val MAX_EQ_DB = 12

        /** EQ gain range in centi-dB (dB × 100), the unit [setEqBand] accepts and stores. */
        const val MIN_EQ_CENTI_DB = MIN_EQ_DB * 100
        const val MAX_EQ_CENTI_DB = MAX_EQ_DB * 100

        /** Clamps a centi-dB band gain to the range the EQ band table accepts. */
        fun clampEqGainCentiDb(gainCentiDb: Int): Int =
            gainCentiDb.coerceIn(MIN_EQ_CENTI_DB, MAX_EQ_CENTI_DB)

        /**
         * Maximum pre-gain in dB (15 dB at level 100, linear in level).
         *
         * The ceiling is 15 dB, not the 30 dB of the first rewrite: past that the limiter is
         * asked to hold back more than the effect's ratio can, and the output turns audible
         * mush on Bluetooth A2DP links where the encoder is already lossy. 15 dB is the band
         * where the make-up gain is still recognisably the same signal, just louder.
         */
        const val MAX_BOOST_DB = 15f

        /**
         * Pre-gain at which the UI must warn about clipping (10 dB = two thirds of the ceiling).
         *
         * The limiter holds the peak, but sustained gain above this point pushes the Bluetooth
         * encoder and the amp into audible distortion on cheap IEMs; the warning says so while
         * the slider is still under the user's finger.
         */
        const val CLIPPING_WARNING_DB = 10f

        /**
         * Linear gain curve: level 0..100 maps to 0..MAX_BOOST_DB dB, clamped to the range.
         *
         * Pure so the UI readout, the effect configuration and the unit tests all run the same
         * arithmetic — a display that rounds differently from the write is how a slider starts
         * lying about decibels.
         */
        fun boostGainDb(level: Int): Float =
            (level.coerceIn(0, MAX_LEVEL).toFloat() / MAX_LEVEL) * MAX_BOOST_DB

        /** Whether [level] has entered the range where the limiter will be audibly working. */
        fun clippingRisk(level: Int): Boolean = boostGainDb(level) >= CLIPPING_WARNING_DB

        const val LIMITER_ATTACK_MS = 1f
        const val LIMITER_RELEASE_MS = 60f
        const val LIMITER_RATIO = 20f
        const val LIMITER_THRESHOLD_DB = -1f

        /** SharedPreferences name for per-device EQ profiles. */
        const val PREFS_NAME = "audio_boost_profiles"

        /**
         * Persistence key for one output path.
         *
         * Pure and companion-level so the contract is testable: a profile belongs to the headset,
         * not to the phone, so A2DP is keyed by the adapter address (two headsets can be
         * connected at once) while every other type is keyed by its class because it has no
         * stable identity of its own.
         */
        fun profileKeyFor(type: Int, address: String?): String = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ->
                "bt:" + address.orEmpty().replace(":", "").uppercase().ifEmpty { "UNKNOWN" }
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_HDMI -> "hdmi"
            // BLE audio devices report their own types (API 31/33); they keep separate profiles
            // so a LE headset does not inherit an A2DP profile keyed by a different address.
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "ble"
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> "le_broadcast"
            else -> "other:$type"
        }

        /** Rough mirror of the platform's media-output precedence, best first. */
        val ROUTING_PRECEDENCE = listOf(
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )

        /**
         * Human-readable label for an EQ center frequency.
         */
        fun eqBandLabel(bandIndex: Int): String = when (bandIndex) {
            0 -> "31 Hz"
            1 -> "62 Hz"
            2 -> "125 Hz"
            3 -> "250 Hz"
            4 -> "500 Hz"
            5 -> "1 kHz"
            6 -> "2 kHz"
            7 -> "4 kHz"
            8 -> "8 kHz"
            9 -> "16 kHz"
            else -> "${EQ_CENTER_FREQUENCIES[bandIndex]} Hz"
        }

        /**
         * Compact label for the EQ deck, where ten columns share one card width.
         *
         * Derived from the same table as [eqBandLabel] so a changed frequency cannot leave the
         * deck labelling an old one; the unit moves to the deck's semantics description.
         */
        fun eqBandShortLabel(bandIndex: Int): String {
            val hz = EQ_CENTER_FREQUENCIES.getOrNull(bandIndex) ?: return ""
            return if (hz >= 1000) "${hz / 1000}k" else "$hz"
        }
    }
}

/**
 * 10-band EQ presets. Gains are in centi-dB (dB * 100) for precision; one entry per ISO band,
 * low to high. Top-level rather than nested in the controller so UI files reference one type
 * name, and a saved profile's `preset` string maps to exactly one enum.
 */
enum class EqPreset(val gains: IntArray) {
    /** Neutral: every band at 0 dB. */
    Flat(intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),

    /** V-shape: lifted mids for footsteps and gunfire, tamed sub-bass hiss. */
    Gaming(intArrayOf(-200, -100, 0, 100, 200, 300, 400, 300, 200, 100)),

    /** Low-shelf emphasis for rumble-heavy content. */
    Bass(intArrayOf(600, 500, 400, 300, 200, 100, 0, -100, -200, -300)),

    /** Presence lift for dialogue; recessed sub-bass and air. */
    Vocal(intArrayOf(-300, -200, -100, 0, 200, 400, 500, 400, 200, 0)),

    /** User-defined gains; set as soon as any band is moved off the saved preset. */
    Custom(intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
}