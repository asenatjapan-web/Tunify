package com.example.model

/**
 * Represents a single timed word in a lyric line for word-level lyrics.
 */
data class LyricWord(
    val timeMs: Long = 0L,
    val text: String = ""
)

/**
 * Represents a single timed lyric line in a song.
 */
data class LyricLine(
    val timeMs: Long = 0L,
    val text: String = "",
    val words: List<LyricWord> = emptyList()
) {
    val timestampMs: Long get() = timeMs
}

/**
 * State representing lyrics for the current song.
 */
data class LyricsState(
    val songId: Long = -1L,
    val songTitle: String = "",
    val artist: String = "",
    val album: String = "",
    val isSynced: Boolean = false,
    val lines: List<LyricLine> = emptyList(),
    val plainLyrics: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Candidate result from open lyrics search
 */
data class LyricsCandidate(
    val id: Long = 0L,
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String = "",
    val durationSec: Int = 0,
    val hasSynced: Boolean = false,
    val plainLyrics: String = "",
    val syncedLyrics: String = ""
)
