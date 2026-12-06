package com.example.model

enum class MusicResultType {
    ALL,
    SONGS,
    ALBUMS,
    ARTISTS
}

data class YouTubeSearchResult(
    val id: String,
    val title: String,
    val artist: String,
    val duration: String,
    val thumbnailUrl: String,
    val url: String = "https://www.youtube.com/watch?v=$id",
    val resultType: MusicResultType = MusicResultType.SONGS
)
