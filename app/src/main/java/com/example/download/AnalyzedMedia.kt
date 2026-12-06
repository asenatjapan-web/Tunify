package com.example.download

data class AnalyzedMedia(
    val url: String = "",
    val title: String = "",
    val artist: String = "Unknown Artist",
    val album: String = "Tunify Downloads",
    val durationMs: Long = 0L,
    val durationSeconds: Long = 0L,
    val coverUri: String? = null,
    val extension: String = "mp3",
    val estimatedSizeBytes: Long = 0L,
    val directStreamUrl: String? = null
)
