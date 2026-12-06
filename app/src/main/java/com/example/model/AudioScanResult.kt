package com.example.model

data class AudioScanResult(
    val isScanning: Boolean = false,
    val progress: Float = 0f,
    val scannedFilesCount: Int = 0,
    val newSongsFound: Int = 0,
    val statusText: String = "",
    val lastScanTimestamp: Long = 0L,
    val errorMessage: String? = null
)
