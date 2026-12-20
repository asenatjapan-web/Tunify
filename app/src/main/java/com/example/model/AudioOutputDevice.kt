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
    val isAvailable: Boolean = true,
    val rawProductName: String? = null
) {
    fun shortLabel(isArabic: Boolean): String {
        val cleanProduct = rawProductName?.trim()?.takeIf {
            it.isNotBlank() &&
                !it.equals("speaker", ignoreCase = true) &&
                !it.equals("phone", ignoreCase = true)
        }
        if (cleanProduct != null && type != AudioDeviceType.SPEAKER) {
            return cleanProduct
        }
        return when (type) {
            AudioDeviceType.BLUETOOTH -> if (isArabic) "سماعة بلوتوث" else "Bluetooth Audio"
            AudioDeviceType.WIRED_HEADSET -> if (isArabic) "سماعة سلكية" else "Wired Headset"
            AudioDeviceType.USB -> if (isArabic) "صوت USB" else "USB Audio"
            AudioDeviceType.SPEAKER, AudioDeviceType.OTHER -> if (isArabic) "سماعة الهاتف" else "Phone Speaker"
        }
    }
}
