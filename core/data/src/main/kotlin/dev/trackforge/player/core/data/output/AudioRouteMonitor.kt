package dev.trackforge.player.core.data.output

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.model.OutputProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import dev.trackforge.player.core.data.playback.ApplicationScope

/**
 * Tracks the active playback output route and maps it to an [OutputProfile.deviceKey]
 * (SPEAKER / WIRED / USB / bt:&lt;mac&gt; / btname:&lt;type&gt;:&lt;name&gt;). Emits on connect/disconnect via [AudioDeviceCallback].
 */
@Singleton
class AudioRouteMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _deviceKey = MutableStateFlow(resolveActiveKey())
    val deviceKey: StateFlow<String> = _deviceKey.asStateFlow()

    private val _seenBluetooth = MutableStateFlow<List<SeenBluetooth>>(emptyList())
    val seenBluetooth: StateFlow<List<SeenBluetooth>> = _seenBluetooth.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            publish()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            publish()
        }
    }

    fun start() {
        audioManager.registerAudioDeviceCallback(callback, null)
        publish()
        Timber.d("AudioRouteMonitor started key=%s", _deviceKey.value)
    }

    fun stop() {
        try {
            audioManager.unregisterAudioDeviceCallback(callback)
        } catch (_: Throwable) {
        }
    }

    /** Force a re-read (e.g. after focus changes). */
    fun refresh() = publish()

    private fun publish() {
        scope.launch {
            val key = resolveActiveKey()
            if (key != _deviceKey.value) {
                Timber.i("Audio route → %s", key)
                _deviceKey.value = key
            }
            rememberBluetooth()
        }
    }

    private fun rememberBluetooth() {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val found = devices.filter { it.isSink && isBluetooth(it) }.map { info ->
            SeenBluetooth(key = btKey(info), displayName = info.productName?.toString()?.ifBlank { null } ?: "Bluetooth")
        }
        if (found.isEmpty()) return
        val merged = (_seenBluetooth.value + found).distinctBy { it.key }
        if (merged != _seenBluetooth.value) _seenBluetooth.value = merged
    }

    private fun isBluetooth(info: AudioDeviceInfo): Boolean {
        if (info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        return Build.VERSION.SDK_INT >= 31 && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    private fun resolveActiveKey(): String {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        // Priority: BT A2DP → wired → USB → speaker (matches user expectation when multiple present).
        pick(devices, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)?.let { return btKey(it) }
        if (Build.VERSION.SDK_INT >= 31) {
            pick(devices, AudioDeviceInfo.TYPE_BLE_HEADSET)?.let { return btKey(it) }
        }
        pick(devices, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            ?.let { return OutputProfile.KEY_WIRED }
        pick(
            devices,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
        )?.let { return OutputProfile.KEY_USB }
        pick(devices, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)?.let { return OutputProfile.KEY_SPEAKER }
        return OutputProfile.KEY_SPEAKER
    }

    private fun pick(devices: Array<AudioDeviceInfo>, vararg types: Int): AudioDeviceInfo? {
        val set = types.toSet()
        return devices.firstOrNull { it.isSink && it.type in set }
    }

    private fun btKey(info: AudioDeviceInfo): String {
        // AudioDeviceInfo.getAddress is API 28+; older releases fall back to the btname key (BN-084).
        val address = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) null else try {
            info.address?.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
        } catch (_: Throwable) {
            null
        }
        return if (address != null) {
            OutputProfile.bluetoothKey(address)
        } else {
            // No readable MAC (BLUETOOTH_CONNECT denied / OEM): §4 btname:<type+productName> key,
            // so each device still gets its own profile and rule instead of one shared bucket.
            val type = if (info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) "a2dp" else "ble"
            OutputProfile.bluetoothNameKey(type, info.productName?.toString())
        }
    }
}

data class SeenBluetooth(val key: String, val displayName: String)
