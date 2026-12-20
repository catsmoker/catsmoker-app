package com.catsmoker.app.screens.gaming.audio

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioManager.AudioPlaybackCallback
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.platform.permissions.AccessStatus
import com.catsmoker.app.platform.permissions.AppPermission
import com.catsmoker.app.platform.permissions.PermissionManager
import com.catsmoker.app.screens.gaming.GameSettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Backing store for the live per-app audio mixer.
 *
 * [players] is the backend's own answer — an empty list means nothing is playing, not
 * that the mixer is broken; the capability state says whether the mixer is broken.
 * [busy] serializes one write at a time; a second slider gesture must wait rather than
 * interleave PlayerProxy writes.
 */
data class MixerState(
    val players: List<AudioPlayerRef> = emptyList(),
    val capability: AudioCapabilityState? = null,
    val playerError: Boolean = false,
    val gainError: Boolean = false,
    /** Gains the user has set, by piid. Absent = player is at its system gain. */
    val gains: Map<Int, Float> = emptyMap(),
    /** True when the mixer is busy (awaiting a backend write to confirm). */
    val busy: Boolean = false,
    /** Outputs a game can be pinned to right now, from the public device list. */
    val routeTargets: List<AudioRouteTarget> = emptyList(),
    /** Target selected for the next [applyRoute], or null while the user is still choosing. */
    val pendingRouteKey: String? = null,
    /** Packages ticked for the pending route. */
    val pendingRoutePackages: Set<String> = emptySet(),
    /** The route the privileged side has actually registered, or null when nothing is pinned. */
    val activeRoute: ActiveRoute? = null,
    val routeBusy: Boolean = false,
    /** True when the last route request was refused; the rows stay as they were. */
    val routeError: Boolean = false
)

/**
 * A route the audio policy engine accepted.
 *
 * It is stored only after the privileged side confirms registration — the switch moves because
 * the policy exists, so showing it on the strength of the tap would be a claim about audio that
 * nothing verified.
 */
data class ActiveRoute(
    val targetKey: String,
    val targetLabel: String,
    val packages: Set<String>
)

/**
 * The Bluetooth device manager's view. Every reading is nullable: an absent value is a
 * state ("not reported", "no device"), never a placeholder number.
 *
 * [deviceAddress] is the per-device identity key reserved for future per-device EQ profiles;
 * it is deliberately never shown as a setting the user can act on yet.
 */
data class BluetoothState(
    val hasPermission: Boolean = true,
    val adapterEnabled: Boolean? = null,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val codec: BluetoothCodecInfo? = null,
    val battery: Int? = null,
    val switching: Boolean = false,
    val switchOutcome: CodecSwitchOutcome = CodecSwitchOutcome.Idle,
    /** Device type label derived from major/minor class (e.g., "Headphones", "Speaker", "Car Audio"). */
    val deviceTypeLabel: String? = null
)

/** Where a codec-switch attempt ended. The write being accepted is not the end: only the
 *  re-read active codec confirms the switch. */
enum class CodecSwitchOutcome { Idle, Confirming, Confirmed, Unconfirmed, Failed }

@HiltViewModel
internal class GamingAudioViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val controller: AppVolumeController,
    private val backendProvider: AudioBackendProvider,
    private val permissions: PermissionManager,
    private val settings: GameSettingsStore
) : ViewModel() {
    private val operation = MutableStateFlow<VolumeOperation?>(null)
    val state = operation.asStateFlow()
    val supportsAppVolume: StateFlow<Boolean?> = controller.supportsAppVolume

    private val _mixer = MutableStateFlow(MixerState())
    val mixer = _mixer.asStateFlow()

    private val _bluetooth = MutableStateFlow(BluetoothState())
    val bluetooth = _bluetooth.asStateFlow()

    private val audioManager: AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val callbackHandler = Handler(Looper.getMainLooper())

    /** Adapter on/off drives the card's CTA; read once per refresh through the public API. */
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager

    /**
     * Connection and battery broadcasts are the only public signals a normal app gets; the
     * codec itself is hidden-API and only reachable through the privileged backend, so this
     * receiver re-reads the card whenever the headset connects, disconnects or reports level.
     * The battery action is a literal because ACTION_BATTERY_LEVEL_CHANGED is @SystemApi and
     * absent from the SDK android.jar; the string is stable across AOSP versions.
     */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> refreshBluetooth()
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothAdapter.ACTION_STATE_CHANGED -> refreshBluetooth()
            }
        }
    }

    /**
     * A change signal only. AOSP dispatches every active player to every registered callback
     * regardless of owner, but the payload is anonymized for non-privileged callers — uid and
     * package are stripped — so it never feeds the list itself. It only schedules the
     * re-enumeration that does, which is what makes "VLC started" visible without a tap.
     */
    private val playbackCallback = object : AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) =
            onPlaybackSignal()
    }

    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            backendProvider.capability.collect { cap ->
                _mixer.value = _mixer.value.copy(capability = cap)
                // The first enumeration can run before Shizuku/root binds (backend null), so a
                // player already running when the screen opened has to be re-read once the
                // backend becomes Available — otherwise the mixer stays on "No apps are
                // playing" until some later playback callback happens to fire.
                if (cap is AudioCapabilityState.Available) refreshPlayers()
            }
        }
        viewModelScope.launch { refreshPlayers() }
        audioManager.registerAudioPlaybackCallback(playbackCallback, callbackHandler)
        registerBluetoothReceiver()
        viewModelScope.launch { refreshBluetooth() }
        refreshRouteTargets()
    }

    private fun registerBluetoothReceiver() {
        // Device-level actions are literals: several (ACL, battery) are @SystemApi and absent
        // from the SDK android.jar. The action strings are stable across AOSP versions.
        val filter = IntentFilter().apply {
            addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            addAction("android.bluetooth.device.action.ACL_CONNECTED")
            addAction("android.bluetooth.device.action.ACL_DISCONNECTED")
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction("android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED")
        }
        ContextCompat.registerReceiver(context, bluetoothReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onCleared() {
        refreshJob?.cancel()
        codecSwitchJob?.cancel()
        try {
            context.unregisterReceiver(bluetoothReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered; cleanup must still cancel jobs and callbacks below.
        }
        audioManager.unregisterAudioPlaybackCallback(playbackCallback)
    }

    /** Re-reads the active player list from the backend. Safe to call repeatedly. */
    fun refreshPlayers() {
        viewModelScope.launch {
            val previous = _mixer.value.players
            enumerate()?.let { players ->
                _mixer.value = _mixer.value.copy(players = players)
                reapplySavedVolumes(previous, players)
            }
            // Outputs change with the players more often than not (a headset connects, a USB DAC
            // appears), so the same refresh keeps the routing chip row from going stale.
            refreshRouteTargets()
        }
    }

    /**
     * Coalesces the playback-callback burst into one enumeration, then re-applies saved volumes to
     * whatever piids are new. Players start and stop in clusters, so each cluster must not mean a
     * binder round trip per event.
     */
    private fun onPlaybackSignal() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            delay(PLAYBACK_SIGNAL_DEBOUNCE_MS)
            val previous = _mixer.value.players
            val players = enumerate() ?: return@launch
            _mixer.value = _mixer.value.copy(players = players)
            reapplySavedVolumes(previous, players)
        }
    }

    private suspend fun enumerate(): List<AudioPlayerRef>? {
        val backend = backendProvider.backend.value ?: return null
        val result = try {
            backend.getActivePlayers()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Reading active players failed", e)
            _mixer.value = _mixer.value.copy(playerError = true)
            return null
        }
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        if (error != null) {
            android.util.Log.w(TAG, "Reading active players failed", error)
            _mixer.value = _mixer.value.copy(playerError = true)
            return null
        }
        val players = result.getOrNull() ?: run {
            _mixer.value = _mixer.value.copy(playerError = true)
            return null
        }
        _mixer.value = _mixer.value.copy(playerError = false)
        return players
    }

    /**
     * Re-applies the volume a package was saved at to its players' new piids.
     *
     * A restart mints a fresh piid, and gains live on the piid, so the saved target has to follow
     * the package rather than the handle — otherwise a saved 40 % silently becomes 100 % the next
     * time the app is opened. Only packages the user has actually saved something for are touched.
     */
    private suspend fun reapplySavedVolumes(
        previous: List<AudioPlayerRef>,
        current: List<AudioPlayerRef>
    ) {
        val stalePiids = previous.map(AudioPlayerRef::piid).toSet()
        val targets = playersToReapply(current, stalePiids) { settings.read(it).appVolumePercent }
        for ((player, percent) in targets) {
            controller.apply(player.packageName, percent)
        }
    }

    /** Sets one player's gain and updates the local copy only after the backend confirms. */
    fun setPlayerGain(piid: Int, volume: Float) {
        if (_mixer.value.busy) return
        // The privileged backend is the only channel that can reach another app's player, so a
        // missing one is reported as a gain error instead of a slider that appears to save.
        if (backendProvider.backend.value == null) {
            _mixer.value = _mixer.value.copy(gainError = true)
            return
        }
        _mixer.value = _mixer.value.copy(busy = true)
        viewModelScope.launch {
            val backend = backendProvider.backend.value
            val gain = volume.coerceIn(0f, 1f)
            val ok = backend?.setPlayerVolume(piid, gain) == true
            _mixer.value = _mixer.value.copy(
                busy = false,
                gainError = !ok,
                gains = if (ok) _mixer.value.gains + (piid to gain) else _mixer.value.gains
            )
        }
    }

    fun read(pkg: String) = run(pkg) { controller.read(pkg) }
    fun apply(pkg: String, percent: Int) = run(pkg) { controller.apply(pkg, percent) }
    fun save(pkg: String, percent: Int?) = run(pkg) { controller.save(pkg, percent) }
    fun restore(pkg: String) = run(pkg) { controller.restore(pkg) }

    // ---- Per-app split routing ----

    /**
     * Re-reads the outputs a game can be pinned to. `GET_DEVICES_OUTPUTS` is public API, so the
     * chip row is honest on any device; only registering the policy needs privilege, and the
     * capability state already names what is missing when it does.
     */
    fun refreshRouteTargets() {
        val targets = try {
            AudioRouteTargets.fromDevices(audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList())
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Reading audio output devices failed", e)
            return
        }
        _mixer.value = _mixer.value.copy(routeTargets = targets)
    }

    /** Selects the output the pending route should target; null clears the pending selection. */
    fun selectRouteTarget(key: String?) {
        _mixer.value = _mixer.value.copy(pendingRouteKey = key, routeError = false)
    }

    /** Ticks or unticks one package for the pending route. */
    fun toggleRoutePackage(packageName: String) {
        val current = _mixer.value.pendingRoutePackages
        _mixer.value = _mixer.value.copy(
            pendingRoutePackages = if (packageName in current) current - packageName else current + packageName,
            routeError = false
        )
    }

    /**
     * Registers the pending route. The UID list comes from the live player enumeration, not from
     * the package name: the policy matches on UID, and a player that is not running has no UID to
     * pin yet.
     */
    fun applyRoute() {
        val snapshot = _mixer.value
        if (snapshot.routeBusy) return
        val target = snapshot.routeTargets.firstOrNull { it.key == snapshot.pendingRouteKey } ?: return
        val packages = snapshot.pendingRoutePackages
        if (packages.isEmpty()) return
        val uids = snapshot.players
            .asSequence()
            .filter { it.packageName in packages }
            .map { it.uid }
            .distinct()
            .toList()
            .toIntArray()
        if (uids.isEmpty()) {
            // No running player for the ticked packages: there is nothing to route, and a policy
            // over zero mixes would report success while moving no audio.
            _mixer.value = snapshot.copy(routeError = true)
            return
        }
        _mixer.value = snapshot.copy(routeBusy = true, routeError = false)
        viewModelScope.launch {
            val backend = backendProvider.backend.value
            val ok = backend?.setAppAudioRoutes(uids, target) == true
            _mixer.value = _mixer.value.copy(
                routeBusy = false,
                routeError = !ok,
                activeRoute = if (ok) ActiveRoute(target.key, target.label, packages) else _mixer.value.activeRoute
            )
        }
    }

    /** Drops the registered route. Leaves the pending selection alone so it can be re-applied. */
    fun clearRoute() {
        if (_mixer.value.routeBusy) return
        if (_mixer.value.activeRoute == null) return
        _mixer.value = _mixer.value.copy(routeBusy = true, routeError = false)
        viewModelScope.launch {
            val backend = backendProvider.backend.value
            val ok = backend?.clearAppAudioRoutes() == true
            _mixer.value = _mixer.value.copy(
                routeBusy = false,
                routeError = !ok,
                activeRoute = if (ok) null else _mixer.value.activeRoute
            )
        }
    }

    // ---- Bluetooth device manager ----

    /**
     * True when the app may talk to Bluetooth controllers.
     *
     * Checked through [PermissionManager] rather than a raw `checkSelfPermission`: on Android 8-11
     * `BLUETOOTH_CONNECT` does not exist, and treating that as a denial locked the Bluetooth card
     * on every device below Android 12. There the permission is [AccessStatus.UNSUPPORTED], which
     * means "not required", not "denied".
     */
    fun hasBluetoothPermission(): Boolean =
        when (permissions.checkStatus(AppPermission.BLUETOOTH)) {
            AccessStatus.GRANTED, AccessStatus.UNSUPPORTED -> true
            else -> false
        }

    /**
     * Re-reads everything the card shows. The codec read is also the device-identity read:
     * the privileged side resolves the connected A2DP device and returns name/address in the
     * same JSON, so the card can never show device A while reading device B. Without
     * privilege the rows stay empty and the capability state says why.
     */
    fun refreshBluetooth() {
        viewModelScope.launch {
            val backend = backendProvider.backend.value
            val codec = backend?.getBluetoothCodecInfo()
            val battery = backend?.getBluetoothBatteryLevel()
            _bluetooth.value = BluetoothState(
                hasPermission = hasBluetoothPermission(),
                adapterEnabled = bluetoothManager?.adapter?.isEnabled,
                deviceName = codec?.deviceName,
                deviceAddress = codec?.deviceAddress,
                codec = codec,
                battery = battery,
                deviceTypeLabel = codec?.deviceTypeLabel,
                switching = _bluetooth.value.switching,
                switchOutcome = _bluetooth.value.switchOutcome
            )
        }
    }

    private var codecSwitchJob: Job? = null

    /**
     * Writes the codec preference, warns nothing (the UI does), then re-reads after a settle
     * window. The binder write is a preference, not a fact: [CodecSwitchOutcome.Confirmed]
     * only happens when the re-read active codec is the requested one.
     */
    fun switchBluetoothCodec(codec: String) {
        if (_bluetooth.value.switching) return
        // Two live requirements, checked at the tap rather than from a cached flag: the runtime
        // Bluetooth permission (Android 12+, not required below) and a privileged channel for the
        // hidden A2DP write. Either missing is an honest failure, never a "Confirming" that can
        // only end unconfirmed.
        if (!hasBluetoothPermission() || backendProvider.backend.value == null) {
            _bluetooth.value = _bluetooth.value.copy(
                hasPermission = hasBluetoothPermission(),
                switching = false,
                switchOutcome = CodecSwitchOutcome.Failed
            )
            return
        }
        _bluetooth.value = _bluetooth.value.copy(switching = true, switchOutcome = CodecSwitchOutcome.Confirming)
        codecSwitchJob?.cancel()
        codecSwitchJob = viewModelScope.launch {
            val backend = backendProvider.backend.value
            val ok = backend != null && backend.setBluetoothCodecPreference(codec)
            if (!ok) {
                _bluetooth.value = _bluetooth.value.copy(
                    switching = false,
                    switchOutcome = CodecSwitchOutcome.Failed
                )
                return@launch
            }
            // The stack needs a second or two to renegotiate; the 23A probe saw the new codec
            // live within ~5 s. Re-read after the window and compare.
            delay(CODEC_SETTLE_MS)
            val settled = backend.getBluetoothCodecInfo()
            val confirmed = settled?.activeCodec?.equals(codec, ignoreCase = true) == true
            _bluetooth.value = BluetoothState(
                hasPermission = _bluetooth.value.hasPermission,
                adapterEnabled = _bluetooth.value.adapterEnabled,
                deviceName = _bluetooth.value.deviceName,
                deviceAddress = _bluetooth.value.deviceAddress,
                codec = settled ?: _bluetooth.value.codec,
                battery = backend.getBluetoothBatteryLevel(),
                deviceTypeLabel = settled?.deviceTypeLabel,
                switching = false,
                switchOutcome = if (confirmed) CodecSwitchOutcome.Confirmed else CodecSwitchOutcome.Unconfirmed
            )
        }
    }

    /**
     * One un-backoffed rebind attempt for the mixer's Retry CTA.
     */
    suspend fun retry(): Boolean {
        return backendProvider.retry()
    }

    /**
     * True when the backend is bound and can control players.
     *
     * A [StateFlow], not a computed getter: Compose reads it during composition, so a getter left
     * the sliders, routing and codec rows on the privilege state from whenever they last
     * recomposed — a Shizuku grant or loss while the screen was open never reached them.
     */
    val hasPrivilege: StateFlow<Boolean> = backendProvider.capability
        .map { it is AudioCapabilityState.Available }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            backendProvider.capability.value is AudioCapabilityState.Available
        )

    private fun run(pkg: String, action: suspend () -> AppVolumeState) {
        if (operation.value?.busy == true) return
        operation.value = VolumeOperation(pkg, operation.value?.takeIf { it.packageName == pkg }?.volume, true)
        viewModelScope.launch {
            try {
                operation.value = VolumeOperation(pkg, action(), false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e(TAG, "App volume operation failed for $pkg", e)
                operation.value = VolumeOperation(
                    pkg,
                    AppVolumeState(AppVolumeReply(AppVolumeStatus.FAILED)),
                    false
                )
            } finally {
                operation.value = operation.value?.copy(busy = false)
            }
        }
    }
}

internal data class VolumeOperation(val packageName: String, val volume: AppVolumeState?, val busy: Boolean)

/**
 * The players whose saved volume should be written to a freshly minted piid.
 *
 * A player is a target when its piid was not in the previous enumeration (so it is genuinely new,
 * not a row already shown) and its package has a saved percent. Pure so the re-apply decision is
 * unit-testable without a backend, a ViewModel, or a scheduler.
 */
internal fun playersToReapply(
    current: List<AudioPlayerRef>,
    previousPiids: Set<Int>,
    savedVolume: (String) -> Int?
): List<Pair<AudioPlayerRef, Int>> = current
    .filter { it.piid !in previousPiids }
    .mapNotNull { player -> savedVolume(player.packageName)?.let { player to it } }

/** Playback-callback bursts coalesce to one enumeration after this quiet window. */
internal const val PLAYBACK_SIGNAL_DEBOUNCE_MS = 300L

/**
 * How long the stack needs to renegotiate a codec preference before the re-read is honest.
 * The 23A probe saw SBC settle within ~5 s and AAC return within ~5 s after re-enabling
 * optional codecs; 3 s is the middle of the mandate's 1–5 s band.
 */
internal const val CODEC_SETTLE_MS = 3000L

private const val TAG = "GamingAudioViewModel"