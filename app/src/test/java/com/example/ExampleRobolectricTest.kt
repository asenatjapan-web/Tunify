package com.example

import com.example.model.LyricLine
import com.example.model.RepeatMode
import com.example.model.Song
import com.example.ui.components.findActiveLineIndex
import com.example.ui.components.formatDuration
import com.example.ui.components.formatFileSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExampleRobolectricTest {

    @Test
    fun formatDuration_correctFormatting() {
        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:05", formatDuration(5000L))
        assertEquals("1:30", formatDuration(90000L))
        assertEquals("3:45", formatDuration(225000L))
        assertEquals("12:04", formatDuration(724000L))
    }

    @Test
    fun formatFileSize_correctUnits() {
        assertEquals("500 B", formatFileSize(500L))
        assertEquals("1 KB", formatFileSize(1024L))
        assertEquals("5.0 MB", formatFileSize(5 * 1024 * 1024L))
        assertEquals("1.5 GB", formatFileSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun songModel_holdsExactLocalUri() {
        val testPath = "/data/user/0/com.mymusic.app/files/music/my_song.mp3"
        val song = Song(
            id = 1L,
            localUri = testPath,
            title = "Midnight Echoes",
            artist = "Solaris",
            album = "Space Journey",
            durationMs = 180000L,
            isDownloaded = true
        )

        assertEquals(testPath, song.localUri)
        assertEquals("Midnight Echoes", song.title)
        assertTrue(song.isDownloaded)
        assertFalse(song.isFavorite)
    }

    @Test
    fun repeatMode_cyclesCorrectly() {
        val initial = RepeatMode.OFF
        val second = when (initial) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        assertEquals(RepeatMode.ALL, second)

        val third = when (second) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        assertEquals(RepeatMode.ONE, third)
    }

    @Test
    fun youtubeUrlDetection_identifiesValidLinks() {
        val yt1 = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        val yt2 = "https://youtu.be/dQw4w9WgXcQ"
        val yt3 = "https://youtube.com/shorts/abc12345"
        val yt4 = "https://m.youtube.com/watch?v=dQw4w9WgXcQ"
        val nonYt = "https://cdn.example.com/song.mp3"

        fun isYouTube(url: String): Boolean {
            val clean = url.lowercase().trim()
            return clean.contains("youtube.com/watch") ||
                    clean.contains("youtu.be/") ||
                    clean.contains("youtube.com/shorts/") ||
                    clean.contains("m.youtube.com/") ||
                    clean.contains("music.youtube.com/")
        }

        assertTrue(isYouTube(yt1))
        assertTrue(isYouTube(yt2))
        assertTrue(isYouTube(yt3))
        assertTrue(isYouTube(yt4))
        assertFalse(isYouTube(nonYt))
    }

    @Test
    fun userProfile_handlesGoogleAndGuestStates() {
        val guest = com.example.model.UserProfile(
            id = "guest_123",
            displayName = "ضيف",
            email = "guest@mymusic.app",
            isSignedIn = false,
            isGoogleUser = false,
            hasCompletedOnboarding = true
        )
        assertFalse(guest.isSignedIn)
        assertFalse(guest.isGoogleUser)
        assertTrue(guest.hasCompletedOnboarding)

        val googleUser = com.example.model.UserProfile(
            id = "firebase_uid_123",
            displayName = "أحمد محمد",
            email = "ahmed@gmail.com",
            avatarUri = "https://lh3.googleusercontent.com/a/test",
            isSignedIn = true,
            isGoogleUser = true,
            hasCompletedOnboarding = true
        )
        assertTrue(googleUser.isSignedIn)
        assertTrue(googleUser.isGoogleUser)
        assertEquals("firebase_uid_123", googleUser.id)
        assertEquals("ahmed@gmail.com", googleUser.email)
    }

    @Test
    fun lyricsService_parseLrcWithWordTimestamps() {
        val service = com.example.data.lyrics.LyricsService()
        val lrc = """
            [00:10.00] <00:10.00> Hello <00:11.50> world
            [00:15.50] Second line without word timestamps
        """.trimIndent()

        val parsed = service.parseLrc(lrc)
        assertEquals(2, parsed.size)
        assertEquals(10000L, parsed[0].timeMs)
        assertEquals("Hello world", parsed[0].text)
        assertEquals(2, parsed[0].words.size)
        assertEquals("Hello", parsed[0].words[0].text)
        assertEquals(10000L, parsed[0].words[0].timeMs)
        assertEquals("world", parsed[0].words[1].text)
        assertEquals(11500L, parsed[0].words[1].timeMs)

        assertEquals(15500L, parsed[1].timeMs)
        assertEquals("Second line without word timestamps", parsed[1].text)
        assertTrue(parsed[1].words.isEmpty())
    }

    @Test
    fun lyricsService_strictMatchVerifiesDurationAndTitle() {
        val service = com.example.data.lyrics.LyricsService()

        // Exact match
        assertTrue(
            service.isStrictMatch(
                queryTitle = "Tamally Maak",
                queryArtist = "Amr Diab",
                queryDurationMs = 210000L,
                resultTitle = "Tamally Maak",
                resultArtist = "Amr Diab",
                resultDurationSec = 210
            )
        )

        // Mismatched duration by more than 6 seconds must be rejected
        assertFalse(
            service.isStrictMatch(
                queryTitle = "Tamally Maak",
                queryArtist = "Amr Diab",
                queryDurationMs = 210000L,
                resultTitle = "Tamally Maak",
                resultArtist = "Amr Diab",
                resultDurationSec = 300
            )
        )
    }

    @Test
    fun findActiveLineIndex_binarySearchWorksAccurately() {
        val lines = listOf(
            LyricLine(1000L, "Line 1"),
            LyricLine(5000L, "Line 2"),
            LyricLine(10000L, "Line 3")
        )

        assertEquals(-1, findActiveLineIndex(lines, 500L))
        assertEquals(0, findActiveLineIndex(lines, 1000L))
        assertEquals(0, findActiveLineIndex(lines, 3500L))
        assertEquals(1, findActiveLineIndex(lines, 5000L))
        assertEquals(1, findActiveLineIndex(lines, 8000L))
        assertEquals(2, findActiveLineIndex(lines, 10000L))
        assertEquals(2, findActiveLineIndex(lines, 50000L))
    }

    @Test
    fun mediaPlaybackService_handlesUninitializedAndBlankCallsSafely() {
        val service = com.example.service.MediaPlaybackService()
        // Calling playback controls before mediaPlayer is initialized or prepared must not throw
        service.togglePlayPause()
        service.resume()
        service.pause()
        service.seekTo(15000L)
        service.next()
        service.previous()
        service.toggleShuffle()
        service.toggleRepeat()
        service.stopPlayback()

        // Playing a song with a blank path must gracefully handle without throwing
        val emptySong = Song(id = 99L, title = "Test Track", artist = "Test Artist")
        service.playSong(emptySong, emptyList())
        assertFalse(service.playerState.value.isPlaying)
        assertFalse(service.playerState.value.isBuffering)
    }
}

