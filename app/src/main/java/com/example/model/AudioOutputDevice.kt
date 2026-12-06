package com.example.model

enum class AudioDeviceType {
    SPEAKER,
    WIRED_HEADSET,
    BLUETOOTH,
    USB,
    OTHER
}

data class AudioOutputDevice(
    val id: String,
    val name: String,
    val type: AudioDeviceType,
    val isSelected: Boolean = false,
    val isAvailable: Boolean = true
)
