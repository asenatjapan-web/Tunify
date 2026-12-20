package com.example.model

enum class AudioFxMode(
    val playbackSpeed: Float,
    val pitchFactor: Float
) {
    NORMAL(1.0f, 1.0f),
    SLOWED_REVERB(0.86f, 0.86f),
    NIGHTCORE(1.22f, 1.22f)
}

data class Song(
    val id: Long = 0L,
    val title: String = "",
    val artist: String = "Unknown Artist",
    val album: String = "Tunify",
    val duration: Long = 0L,
    val durationMs: Long = duration,
    val streamUrl: String? = null,
    val artworkUrl: String? = null,
    val coverUri: String? = artworkUrl,
    val localFilePath: String? = null,
    val localUri: String = localFilePath ?: "",
    val isDownloaded: Boolean = false,
    val sourceUrl: String? = streamUrl,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedTimestamp: Long = 0L,
    val addedDate: Long = System.currentTimeMillis(),
    val fileSize: Long = 0L
)

data class Playlist(
    val id: Long = 0L,
    val name: String = "",
    val description: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val songCount: Int = 0,
    val coverUri: String? = null
)

enum class DownloadStatus {
    IDLE,
    ANALYZING,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

data class DownloadTask(
    val id: String,
    val url: String,
    val title: String,
    val artist: String,
    val progress: Float = 0f,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val localPath: String? = null,
    val errorMessage: String? = null
)

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

data class PlayerState(
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queue: List<Song> = emptyList(),
    val currentQueueIndex: Int = -1,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val errorMessage: String? = null,
    val isBuffering: Boolean = false,
    val streamPreparationProgress: Float? = null,
    val streamPreparationStatus: String? = null,
    val fxMode: AudioFxMode = AudioFxMode.NORMAL,
    val reverbIntensity: Float = 0.30f,
    val crossfadeSeconds: Int = 3,
    val bassClarityBoost: Boolean = false
)

data class StorageStats(
    val totalAppMusicBytes: Long = 0L,
    val downloadedSongCount: Int = 0,
    val totalStorageBytes: Long = 0L,
    val freeStorageBytes: Long = 0L,
    val streamCacheBytes: Long = 0L,
    val streamCachedCount: Int = 0
)
