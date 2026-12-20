package com.example.model

enum class SpotifyTrackImportStatus {
    PENDING,
    MATCHING,
    DOWNLOADING,
    SAVED,
    NEEDS_REVIEW,
    FAILED
}

enum class SpotifyBatchRunState {
    IDLE,
    PREVIEW,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED
}

data class SpotifyPlaylistTrackItem(
    val id: String,
    val index: Int,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L,
    val isSelected: Boolean = true,
    val status: SpotifyTrackImportStatus = SpotifyTrackImportStatus.PENDING,
    val matchedVideoId: String? = null,
    val matchedSourceLabel: String? = null,
    val progress: Float = 0f,
    val savedSongId: Long? = null,
    val errorMessage: String? = null,
    val suggestedCandidates: List<YouTubeSearchResult> = emptyList()
)

data class SpotifyFixMatchState(
    val trackId: String,
    val trackIndex: Int,
    val trackTitle: String,
    val trackArtist: String,
    val trackDurationMs: Long,
    val searchQuery: String,
    val isSearching: Boolean = false,
    val candidates: List<YouTubeSearchResult> = emptyList(),
    val errorMessage: String? = null
)

data class SpotifyPlaylistImportState(
    val inputUrl: String = "",
    val isFetchingPlaylist: Boolean = false,
    val fetchError: String? = null,
    val playlistId: String? = null,
    val playlistTitle: String = "",
    val targetPlaylistName: String = "",
    val playlistSubtitle: String = "",
    val coverUrl: String? = null,
    val fetchedTrackCount: Int = 0,
    val totalExpectedTracks: Int? = null,
    val tracks: List<SpotifyPlaylistTrackItem> = emptyList(),
    val runState: SpotifyBatchRunState = SpotifyBatchRunState.IDLE,
    val createdPlaylistId: Long? = null,
    val statusBanner: String? = null,
    val fixMatchState: SpotifyFixMatchState? = null
) {
    val selectedTracks: List<SpotifyPlaylistTrackItem>
        get() = tracks.filter { it.isSelected }

    val selectedCount: Int
        get() = tracks.count { it.isSelected }

    val savedCount: Int
        get() = tracks.count { it.isSelected && it.status == SpotifyTrackImportStatus.SAVED }

    val needsReviewCount: Int
        get() = tracks.count { it.isSelected && it.status == SpotifyTrackImportStatus.NEEDS_REVIEW }

    val failedCount: Int
        get() = tracks.count { it.isSelected && it.status == SpotifyTrackImportStatus.FAILED }

    val activeCount: Int
        get() = tracks.count {
            it.isSelected && (it.status == SpotifyTrackImportStatus.MATCHING || it.status == SpotifyTrackImportStatus.DOWNLOADING)
        }

    val pendingCount: Int
        get() = tracks.count { it.isSelected && it.status == SpotifyTrackImportStatus.PENDING }

    val allSelected: Boolean
        get() = tracks.isNotEmpty() && tracks.all { it.isSelected }

    val overallProgress: Float
        get() {
            val selected = selectedTracks
            if (selected.isEmpty()) return 0f
            val sum = selected.sumOf { item ->
                when (item.status) {
                    SpotifyTrackImportStatus.SAVED -> 1.0
                    SpotifyTrackImportStatus.NEEDS_REVIEW -> 1.0
                    SpotifyTrackImportStatus.FAILED -> 1.0
                    SpotifyTrackImportStatus.MATCHING -> 0.12
                    SpotifyTrackImportStatus.DOWNLOADING -> (0.2 + item.progress.coerceIn(0f, 1f) * 0.8)
                    SpotifyTrackImportStatus.PENDING -> 0.0
                }
            }
            return (sum / selected.size).toFloat().coerceIn(0f, 1f)
        }
}
