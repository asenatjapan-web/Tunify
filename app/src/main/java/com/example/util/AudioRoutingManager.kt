package com.example.util

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.example.model.AudioDeviceType
import com.example.model.AudioOutputDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AudioRoutingManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _availableDevices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val availableDevices: StateFlow<List<AudioOutputDevice>> = _availableDevices.asStateFlow()

    private val _currentDevice = MutableStateFlow<AudioOutputDevice>(
        AudioOutputDevice(
            id = "speaker_default",
            name = "سماعة الهاتف (Speaker)",
            type = AudioDeviceType.SPEAKER,
            isSelected = true
        )
    )
    val currentDevice: StateFlow<AudioOutputDevice> = _currentDevice.asStateFlow()

    private val _selectedDeviceInfo = MutableStateFlow<AudioDeviceInfo?>(null)
    val selectedDeviceInfo: StateFlow<AudioDeviceInfo?> = _selectedDeviceInfo.asStateFlow()

    var onDeviceRouteChangedListener: ((AudioDeviceInfo?) -> Unit)? = null
    var onHeadphonesDisconnectedListener: (() -> Unit)? = null

    private val deviceCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshDevices()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshDevices()
                val hasHeadphonesRemoved = removedDevices?.any {
                    isBluetoothDevice(it.type) || isWiredHeadset(it.type) || isUsbAudio(it.type)
                } == true
                if (hasHeadphonesRemoved) {
                    Log.i("AudioRoutingManager", "Headphones or Bluetooth output removed -> invoking auto-pause")
                    onHeadphonesDisconnectedListener?.invoke()
                }
            }
        }
    } else null

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && deviceCallback != null) {
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        }
        refreshDevices()
    }

    fun refreshDevices() {
        try {
            val deviceList = mutableListOf<AudioOutputDevice>()
            var activeDevice: AudioOutputDevice? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

                val hasBluetooth = outputs.any { isBluetoothDevice(it.type) }
                val hasWired = outputs.any { isWiredHeadset(it.type) }
                val hasUsb = outputs.any { isUsbAudio(it.type) }

                // Check active communication device on Android 12+
                val activeCommDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.communicationDevice
                } else null

                // 1. Phone Speaker (Always available)
                val speakerInfo = outputs.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

                // Determine selection based on explicit user preference if chosen, otherwise system default
                val explicitlySelectedType = _selectedDeviceInfo.value?.type
                val hasUserExplicitChoice = _selectedDeviceInfo.value != null

                val isSpeakerSelected = if (hasUserExplicitChoice) {
                    explicitlySelectedType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else if (activeCommDevice != null) {
                    activeCommDevice.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    !hasBluetooth && !hasWired && !hasUsb
                }

                val speakerDevice = AudioOutputDevice(
                    id = speakerInfo?.id?.toString() ?: "speaker",
                    name = "سماعة الهاتف (Speaker)",
                    type = AudioDeviceType.SPEAKER,
                    isSelected = isSpeakerSelected
                )
                deviceList.add(speakerDevice)
                if (isSpeakerSelected) activeDevice = speakerDevice

                // 2. Bluetooth Devices
                val btDevices = outputs.filter { isBluetoothDevice(it.type) }
                for (bt in btDevices) {
                    val rawBtName = try {
                        bt.productName?.toString()?.takeIf { it.isNotBlank() }
                    } catch (_: SecurityException) {
                        null
                    } catch (_: Exception) {
                        null
                    }
                    val name = if (!rawBtName.isNullOrBlank()) {
                        "بلوتوث: $rawBtName"
                    } else {
                        "سماعة بلوتوث (Bluetooth)"
                    }
                    val isBtSelected = if (hasUserExplicitChoice) {
                        _selectedDeviceInfo.value?.id == bt.id || (_selectedDeviceInfo.value != null && isBluetoothDevice(_selectedDeviceInfo.value!!.type))
                    } else if (activeCommDevice != null) {
                        activeCommDevice.id == bt.id
                    } else {
                        hasBluetooth
                    }
                    val btDev = AudioOutputDevice(
                        id = bt.id.toString(),
                        name = name,
                        type = AudioDeviceType.BLUETOOTH,
                        isSelected = isBtSelected
                    )
                    deviceList.add(btDev)
                    if (isBtSelected) activeDevice = btDev
                }

                // 3. Wired Headset
                val wiredDevices = outputs.filter { isWiredHeadset(it.type) }
                for (w in wiredDevices) {
                    val name = if (!w.productName.isNullOrBlank()) {
                        "سماعة سلكية: ${w.productName}"
                    } else {
                        "سماعات الأذن السلكية (Headset)"
                    }
                    val isWiredSelected = if (hasUserExplicitChoice) {
                        _selectedDeviceInfo.value?.id == w.id || (_selectedDeviceInfo.value != null && isWiredHeadset(_selectedDeviceInfo.value!!.type))
                    } else if (activeCommDevice != null) {
                        activeCommDevice.id == w.id
                    } else {
                        !hasBluetooth && hasWired
                    }
                    val wiredDev = AudioOutputDevice(
                        id = w.id.toString(),
                        name = name,
                        type = AudioDeviceType.WIRED_HEADSET,
                        isSelected = isWiredSelected
                    )
                    deviceList.add(wiredDev)
                    if (isWiredSelected) activeDevice = wiredDev
                }

                // 4. USB Audio
                val usbDevices = outputs.filter { isUsbAudio(it.type) }
                for (u in usbDevices) {
                    val name = if (!u.productName.isNullOrBlank()) {
                        "صوت USB: ${u.productName}"
                    } else {
                        "سماعة USB (Type-C Audio)"
                    }
                    val isUsbSelected = if (hasUserExplicitChoice) {
                        _selectedDeviceInfo.value?.id == u.id || (_selectedDeviceInfo.value != null && isUsbAudio(_selectedDeviceInfo.value!!.type))
                    } else if (activeCommDevice != null) {
                        activeCommDevice.id == u.id
                    } else {
                        !hasBluetooth && !hasWired && hasUsb
                    }
                    val usbDev = AudioOutputDevice(
                        id = u.id.toString(),
                        name = name,
                        type = AudioDeviceType.USB,
                        isSelected = isUsbSelected
                    )
                    deviceList.add(usbDev)
                    if (isUsbSelected) activeDevice = usbDev
                }
            } else {
                // Fallback for API < 23
                val isWired = audioManager.isWiredHeadsetOn
                val isBt = audioManager.isBluetoothA2dpOn || audioManager.isBluetoothScoOn

                val speaker = AudioOutputDevice("speaker", "سماعة الهاتف", AudioDeviceType.SPEAKER, !isWired && !isBt)
                deviceList.add(speaker)
                if (!isWired && !isBt) activeDevice = speaker

                if (isWired) {
                    val wired = AudioOutputDevice("wired", "سماعات الأذن السلكية", AudioDeviceType.WIRED_HEADSET, !isBt)
                    deviceList.add(wired)
                    if (!isBt) activeDevice = wired
                }

                if (isBt) {
                    val bt = AudioOutputDevice("bluetooth", "سماعة بلوتوث", AudioDeviceType.BLUETOOTH, true)
                    deviceList.add(bt)
                    activeDevice = bt
                }
            }

            _availableDevices.value = deviceList
            if (activeDevice != null) {
                _currentDevice.value = activeDevice
            }
        } catch (e: Exception) {
            Log.w("AudioRoutingManager", "Error refreshing audio devices", e)
        }
    }

    fun getAudioDeviceInfoFor(device: AudioOutputDevice): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            return outputs.find { it.id.toString() == device.id }
                ?: when (device.type) {
                    AudioDeviceType.SPEAKER -> outputs.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    AudioDeviceType.BLUETOOTH -> outputs.find { isBluetoothDevice(it.type) }
                    AudioDeviceType.WIRED_HEADSET -> outputs.find { isWiredHeadset(it.type) }
                    AudioDeviceType.USB -> outputs.find { isUsbAudio(it.type) }
                    else -> null
                }
        }
        return null
    }

    fun selectAudioDevice(device: AudioOutputDevice): Boolean {
        return try {
            val targetInfo = getAudioDeviceInfoFor(device)
            _selectedDeviceInfo.value = targetInfo

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (targetInfo != null && device.type != AudioDeviceType.SPEAKER) {
                    try {
                        audioManager.setCommunicationDevice(targetInfo)
                    } catch (e: Exception) {
                        Log.w("AudioRoutingManager", "setCommunicationDevice failed", e)
                    }
                } else {
                    try {
                        audioManager.clearCommunicationDevice()
                    } catch (_: Exception) {}
                }
            }

            // Normal speakerphone fallback without SCO
            @Suppress("DEPRECATION")
            try {
                audioManager.isSpeakerphoneOn = (device.type == AudioDeviceType.SPEAKER)
            } catch (_: Exception) {}

            _currentDevice.value = device.copy(isSelected = true)
            onDeviceRouteChangedListener?.invoke(targetInfo)
            refreshDevices()
            true
        } catch (e: Exception) {
            Log.e("AudioRoutingManager", "Failed to set audio device", e)
            false
        }
    }

    fun openSystemBluetoothSettings() {
        try {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && deviceCallback != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Exception) {}
        }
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
}
