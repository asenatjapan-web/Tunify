package com.example.util

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.example.model.AudioDeviceType
import com.example.model.AudioOutputDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Manages media audio output routing strictly under USAGE_MEDIA + CONTENT_TYPE_MUSIC (MODE_NORMAL).
 * Automatically routes playback to connected Bluetooth A2DP / BLE headsets or wired / USB earphones
 * by default without ever hijacking the audio path via communication mode or speakerphone forcing.
 */
class AudioRoutingManager(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _availableDevices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val availableDevices: StateFlow<List<AudioOutputDevice>> = _availableDevices.asStateFlow()

    private val _currentDevice = MutableStateFlow(
        AudioOutputDevice(
            id = "speaker_default",
            name = "Phone Speaker / سماعة الهاتف",
            type = AudioDeviceType.SPEAKER,
            isSelected = true
        )
    )
    val currentDevice: StateFlow<AudioOutputDevice> = _currentDevice.asStateFlow()

    private val _selectedDeviceInfo = MutableStateFlow<AudioDeviceInfo?>(null)
    val selectedDeviceInfo: StateFlow<AudioDeviceInfo?> = _selectedDeviceInfo.asStateFlow()

    private val routeChangedListeners = CopyOnWriteArraySet<(AudioDeviceInfo?) -> Unit>()
    private val headphonesDisconnectedListeners = CopyOnWriteArraySet<() -> Unit>()

    var onDeviceRouteChangedListener: ((AudioDeviceInfo?) -> Unit)? = null
    var onHeadphonesDisconnectedListener: (() -> Unit)? = null

    @Volatile
    private var lastDisconnectPauseElapsedMs = -10_000L

    @Volatile
    private var isSystemReceiverRegistered = false

    @Volatile
    private var isReleased = false

    fun addRouteChangedListener(listener: (AudioDeviceInfo?) -> Unit) {
        routeChangedListeners.add(listener)
    }

    fun removeRouteChangedListener(listener: (AudioDeviceInfo?) -> Unit) {
        routeChangedListeners.remove(listener)
    }

    fun addHeadphonesDisconnectedListener(listener: () -> Unit) {
        headphonesDisconnectedListeners.add(listener)
    }

    fun removeHeadphonesDisconnectedListener(listener: () -> Unit) {
        headphonesDisconnectedListeners.remove(listener)
    }

    private fun notifyRouteChanged(target: AudioDeviceInfo?) {
        mainHandler.post {
            runCatching { onDeviceRouteChangedListener?.invoke(target) }
            routeChangedListeners.forEach { listener ->
                runCatching { listener(target) }
            }
        }
    }

    private fun notifyHeadphonesDisconnected() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDisconnectPauseElapsedMs < 650L) return
        lastDisconnectPauseElapsedMs = now
        mainHandler.post {
            runCatching { onHeadphonesDisconnectedListener?.invoke() }
            headphonesDisconnectedListeners.forEach { listener ->
                runCatching { listener() }
            }
        }
    }

    /**
     * Strictly guarantees standard media playback routing (MODE_NORMAL, no VoIP communication device
     * lock, and speakerphone off) so Android routes USAGE_MEDIA automatically to Bluetooth A2DP /
     * BLE / Wired / USB headsets whenever connected.
     */
    fun enforceMediaAudioRoutingMode() {
        try {
            if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to reset AudioManager mode to MODE_NORMAL", e)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (audioManager.communicationDevice != null) {
                    audioManager.clearCommunicationDevice()
                }
            } catch (e: Exception) {
                Log.w(TAG, "clearCommunicationDevice fallback", e)
            }
        }

        @Suppress("DEPRECATION")
        try {
            if (audioManager.isSpeakerphoneOn) {
                audioManager.isSpeakerphoneOn = false
            }
        } catch (_: Exception) {}
    }

    private val deviceCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                val hasExternalAdded = addedDevices?.any { isExternalHeadset(it.type) } == true
                if (hasExternalAdded) {
                    Log.i(TAG, "External Bluetooth/wired/USB headset connected -> routing media automatically")
                    _selectedDeviceInfo.value = null
                    enforceMediaAudioRoutingMode()
                    notifyRouteChanged(null)
                }
                refreshDevices()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                val selectedId = _selectedDeviceInfo.value?.id
                val removedSelected = removedDevices?.any { it.id == selectedId } == true
                val hasHeadphonesRemoved = removedDevices?.any { isExternalHeadset(it.type) } == true
                if (removedSelected || hasHeadphonesRemoved) {
                    _selectedDeviceInfo.value = null
                    notifyRouteChanged(null)
                }
                refreshDevices()
                if (hasHeadphonesRemoved) {
                    Log.i(TAG, "Headphones or Bluetooth output removed -> invoking auto-pause")
                    notifyHeadphonesDisconnected()
                }
            }
        }
    } else null

    private val systemAudioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            try {
                when (action) {
                    AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                        Log.i(TAG, "ACTION_AUDIO_BECOMING_NOISY -> clearing override & pausing playback")
                        _selectedDeviceInfo.value = null
                        enforceMediaAudioRoutingMode()
                        refreshDevices()
                        notifyRouteChanged(null)
                        notifyHeadphonesDisconnected()
                    }
                    AudioManager.ACTION_HEADSET_PLUG -> {
                        val state = intent.getIntExtra("state", -1)
                        if (state == 1) {
                            Log.i(TAG, "Wired headset plugged -> routing media automatically")
                            _selectedDeviceInfo.value = null
                            enforceMediaAudioRoutingMode()
                            refreshDevices()
                            notifyRouteChanged(null)
                        } else if (state == 0) {
                            Log.i(TAG, "Wired headset unplugged -> pausing playback")
                            _selectedDeviceInfo.value = null
                            refreshDevices()
                            notifyRouteChanged(null)
                            notifyHeadphonesDisconnected()
                        }
                    }
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                        if (state == BluetoothProfile.STATE_CONNECTED) {
                            Log.i(TAG, "Bluetooth A2DP connected -> routing media to Bluetooth")
                            _selectedDeviceInfo.value = null
                            enforceMediaAudioRoutingMode()
                            refreshDevices()
                            notifyRouteChanged(null)
                        } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                            Log.i(TAG, "Bluetooth A2DP disconnected -> pausing playback cleanly")
                            _selectedDeviceInfo.value = null
                            refreshDevices()
                            notifyRouteChanged(null)
                            notifyHeadphonesDisconnected()
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        enforceMediaAudioRoutingMode()
                        mainHandler.postDelayed({
                            if (!isReleased) {
                                _selectedDeviceInfo.value = null
                                enforceMediaAudioRoutingMode()
                                refreshDevices()
                                notifyRouteChanged(null)
                            }
                        }, 350L)
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        mainHandler.postDelayed({
                            if (!isReleased) {
                                _selectedDeviceInfo.value = null
                                refreshDevices()
                                notifyRouteChanged(null)
                            }
                        }, 200L)
                    }
                }
            } catch (se: SecurityException) {
                Log.w(TAG, "Bluetooth/audio broadcast SecurityException handled gracefully", se)
            } catch (e: Exception) {
                Log.w(TAG, "System audio broadcast error handled gracefully", e)
            }
        }
    }

    init {
        enforceMediaAudioRoutingMode()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && deviceCallback != null) {
            try {
                audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
            } catch (e: Exception) {
                Log.w(TAG, "registerAudioDeviceCallback failed", e)
            }
        }
        registerSystemAudioReceiver()
        refreshDevices()
    }

    private fun registerSystemAudioReceiver() {
        if (isSystemReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                addAction(AudioManager.ACTION_HEADSET_PLUG)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(systemAudioReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(systemAudioReceiver, filter)
            }
            isSystemReceiverRegistered = true
        } catch (se: SecurityException) {
            Log.w(TAG, "Missing permission for Bluetooth broadcast registration", se)
        } catch (e: Exception) {
            Log.w(TAG, "Could not register system audio receiver", e)
        }
    }

    fun refreshDevices() {
        try {
            val deviceList = mutableListOf<AudioOutputDevice>()
            var activeDevice: AudioOutputDevice? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

                val btDevices = outputs.filter { isBluetoothDevice(it.type) }
                val wiredDevices = outputs.filter { isWiredHeadset(it.type) }
                val usbDevices = outputs.filter { isUsbAudio(it.type) }

                val hasBluetooth = btDevices.isNotEmpty()
                val hasWired = wiredDevices.isNotEmpty()
                val hasUsb = usbDevices.isNotEmpty()

                val explicitInfo = _selectedDeviceInfo.value
                // Validate that any explicit device override still exists in system outputs
                val validExplicitInfo = if (explicitInfo != null && outputs.any { it.id == explicitInfo.id }) {
                    explicitInfo
                } else {
                    if (explicitInfo != null) _selectedDeviceInfo.value = null
                    null
                }
                val hasExplicitChoice = validExplicitInfo != null

                // 1. Phone Speaker (Always available)
                val speakerInfo = outputs.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                val isSpeakerSelected = if (hasExplicitChoice) {
                    validExplicitInfo?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    !hasBluetooth && !hasWired && !hasUsb
                }

                val speakerDevice = AudioOutputDevice(
                    id = speakerInfo?.id?.toString() ?: "speaker",
                    name = "سماعة الهاتف (Phone Speaker)",
                    type = AudioDeviceType.SPEAKER,
                    isSelected = isSpeakerSelected,
                    rawProductName = null
                )
                deviceList.add(speakerDevice)
                if (isSpeakerSelected) activeDevice = speakerDevice

                // 2. Bluetooth Audio Devices (A2DP / BLE / Hearing Aid) — prefer A2DP over SCO if both appear
                val prioritizedBt = btDevices.sortedBy {
                    when (it.type) {
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 0
                        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 1
                        AudioDeviceInfo.TYPE_HEARING_AID -> 2
                        else -> 3
                    }
                }
                val seenBtNames = mutableSetOf<String>()
                for (bt in prioritizedBt) {
                    val rawBtName = try {
                        bt.productName?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    } catch (_: SecurityException) {
                        null
                    } catch (_: Exception) {
                        null
                    }
                    // Deduplicate SCO alias when A2DP entry for the same headset is already listed
                    val dedupKey = (rawBtName ?: bt.type.toString()).lowercase()
                    if (!seenBtNames.add(dedupKey) && bt.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                        continue
                    }

                    val name = if (!rawBtName.isNullOrBlank()) {
                        rawBtName
                    } else {
                        "سماعة بلوتوث (Bluetooth Audio)"
                    }
                    val isBtSelected = if (hasExplicitChoice) {
                        validExplicitInfo?.id == bt.id
                    } else {
                        activeDevice?.type != AudioDeviceType.BLUETOOTH && hasBluetooth
                    }
                    val btDev = AudioOutputDevice(
                        id = bt.id.toString(),
                        name = name,
                        type = AudioDeviceType.BLUETOOTH,
                        isSelected = isBtSelected,
                        rawProductName = rawBtName
                    )
                    deviceList.add(btDev)
                    if (isBtSelected) activeDevice = btDev
                }

                // 3. Wired Headset
                for (w in wiredDevices) {
                    val rawWired = runCatching { w.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()
                    val name = rawWired ?: "سماعة سلكية (Wired Headset)"
                    val isWiredSelected = if (hasExplicitChoice) {
                        validExplicitInfo?.id == w.id
                    } else {
                        !hasBluetooth && hasWired && activeDevice?.type != AudioDeviceType.WIRED_HEADSET
                    }
                    val wiredDev = AudioOutputDevice(
                        id = w.id.toString(),
                        name = name,
                        type = AudioDeviceType.WIRED_HEADSET,
                        isSelected = isWiredSelected,
                        rawProductName = rawWired
                    )
                    deviceList.add(wiredDev)
                    if (isWiredSelected) activeDevice = wiredDev
                }

                // 4. USB Audio
                for (u in usbDevices) {
                    val rawUsb = runCatching { u.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } }.getOrNull()
                    val name = rawUsb ?: "صوت USB (USB Audio)"
                    val isUsbSelected = if (hasExplicitChoice) {
                        validExplicitInfo?.id == u.id
                    } else {
                        !hasBluetooth && !hasWired && hasUsb && activeDevice?.type != AudioDeviceType.USB
                    }
                    val usbDev = AudioOutputDevice(
                        id = u.id.toString(),
                        name = name,
                        type = AudioDeviceType.USB,
                        isSelected = isUsbSelected,
                        rawProductName = rawUsb
                    )
                    deviceList.add(usbDev)
                    if (isUsbSelected) activeDevice = usbDev
                }
            } else {
                @Suppress("DEPRECATION")
                val isWired = audioManager.isWiredHeadsetOn
                @Suppress("DEPRECATION")
                val isBt = audioManager.isBluetoothA2dpOn || audioManager.isBluetoothScoOn

                val speaker = AudioOutputDevice("speaker", "سماعة الهاتف (Phone Speaker)", AudioDeviceType.SPEAKER, !isWired && !isBt)
                deviceList.add(speaker)
                if (!isWired && !isBt) activeDevice = speaker

                if (isWired) {
                    val wired = AudioOutputDevice("wired", "سماعة سلكية (Wired Headset)", AudioDeviceType.WIRED_HEADSET, !isBt)
                    deviceList.add(wired)
                    if (!isBt) activeDevice = wired
                }

                if (isBt) {
                    val bt = AudioOutputDevice("bluetooth", "سماعة بلوتوث (Bluetooth Audio)", AudioDeviceType.BLUETOOTH, true)
                    deviceList.add(bt)
                    activeDevice = bt
                }
            }

            _availableDevices.value = deviceList
            if (activeDevice != null) {
                _currentDevice.value = activeDevice
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error refreshing audio devices", e)
        }
    }

    fun getAudioDeviceInfoFor(device: AudioOutputDevice): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return outputs.find { it.id.toString() == device.id }
                ?: when (device.type) {
                    AudioDeviceType.SPEAKER -> outputs.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    AudioDeviceType.BLUETOOTH -> outputs.find { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                        ?: outputs.find { isBluetoothDevice(it.type) }
                    AudioDeviceType.WIRED_HEADSET -> outputs.find { isWiredHeadset(it.type) }
                    AudioDeviceType.USB -> outputs.find { isUsbAudio(it.type) }
                    else -> null
                }
        }
        return null
    }

    /**
     * Switches output device cleanly under USAGE_MEDIA without touching setCommunicationDevice()
     * or speakerphone flags.
     */
    fun selectAudioDevice(device: AudioOutputDevice): Boolean {
        return try {
            enforceMediaAudioRoutingMode()

            val targetInfo = getAudioDeviceInfoFor(device)
            val hasExternalConnected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isExternalHeadset(it.type) }
            } else {
                false
            }

            // If user taps Speaker while no external device is connected, keep route automatic (null)
            // so future Bluetooth/wired connections switch automatically without staying pinned.
            val effectiveTarget = if (device.type == AudioDeviceType.SPEAKER && !hasExternalConnected) {
                null
            } else {
                targetInfo
            }

            _selectedDeviceInfo.value = effectiveTarget
            _currentDevice.value = device.copy(isSelected = true)
            notifyRouteChanged(effectiveTarget)
            refreshDevices()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set audio device", e)
            false
        }
    }

    /**
     * Clears any manual device pin so Android routes USAGE_MEDIA to the active Bluetooth/wired headset.
     */
    fun resetToAutomaticMediaRouting() {
        enforceMediaAudioRoutingMode()
        _selectedDeviceInfo.value = null
        notifyRouteChanged(null)
        refreshDevices()
    }

    fun openSystemBluetoothSettings() {
        try {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            appContext.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                appContext.startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    /**
     * Detaches non-singleton listeners safely; avoids unregistering the shared singleton callbacks
     * unless release() is called on final teardown.
     */
    fun release() {
        if (this === instance) {
            // Shared singleton stays alive across Service/ViewModel lifecycle transitions;
            // callers should remove their own listeners cleanly.
            return
        }
        isReleased = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && deviceCallback != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Exception) {}
        }
        if (isSystemReceiverRegistered) {
            try {
                appContext.unregisterReceiver(systemAudioReceiver)
            } catch (_: Exception) {}
            isSystemReceiverRegistered = false
        }
    }

    private fun isExternalHeadset(type: Int): Boolean {
        return isBluetoothDevice(type) || isWiredHeadset(type) || isUsbAudio(type)
    }

    private fun isBluetoothDevice(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && type == AudioDeviceInfo.TYPE_HEARING_AID) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }

    private fun isWiredHeadset(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
    }

    private fun isUsbAudio(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET)
    }

    companion object {
        private const val TAG = "AudioRoutingManager"

        @Volatile
        private var instance: AudioRoutingManager? = null

        fun getInstance(context: Context): AudioRoutingManager {
            return instance ?: synchronized(this) {
                instance ?: AudioRoutingManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
