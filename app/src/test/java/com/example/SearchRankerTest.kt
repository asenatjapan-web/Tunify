package com.example

import com.example.model.MusicResultType
import com.example.util.SearchRanker
import com.example.util.SearchRanker.RawSearchCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankerTest {

    @Test
    fun hardFiltersRemixesCoversShortsAndBoostsOfficialTopic() {
        val candidates = listOf(
            RawSearchCandidate(
                videoId = "remix123456",
                rawTitle = "Ghaba (DJ Remix 8D Slowed + Reverb)",
                rawChannel = "Trap Remixes",
                durationSeconds = 210,
                durationText = "3:30",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "short123456",
                rawTitle = "Marwan Pablo Ghaba",
                rawChannel = "Shorts Clips",
                durationSeconds = 35,
                durationText = "0:35",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "mix12345678",
                rawTitle = "Marwan Pablo Ghaba Full Album Compilation",
                rawChannel = "Mixes",
                durationSeconds = 1800,
                durationText = "30:00",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "unofficial1",
                rawTitle = "Marwan Pablo - Ghaba (Lyrics)",
                rawChannel = "Random Uploader",
                durationSeconds = 195,
                durationText = "3:15",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "official123",
                rawTitle = "Ghaba (Official Audio)",
                rawChannel = "Marwan Pablo - Topic",
                durationSeconds = 192,
                durationText = "3:12",
                thumbnailUrl = "",
                isOfficialArtistChannel = true
            )
        )

        val ranked = SearchRanker.filterAndRank(candidates, "Marwan Pablo Ghaba", MusicResultType.SONGS)
        assertEquals(2, ranked.size)
        assertEquals("official123", ranked.first().videoId)
        assertFalse(ranked.any { it.videoId == "remix123456" })
        assertFalse(ranked.any { it.videoId == "short123456" })
        assertFalse(ranked.any { it.videoId == "mix12345678" })
    }

    @Test
    fun allowsRemixWhenUserExplicitlyRequestsRemixInArabicOrEnglish() {
        val candidates = listOf(
            RawSearchCandidate(
                videoId = "remix123456",
                rawTitle = "تملي معاك ريمكس",
                rawChannel = "DJ Arabic",
                durationSeconds = 215,
                durationText = "3:35",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "orig1234567",
                rawTitle = "تملي معاك (Official Audio)",
                rawChannel = "Amr Diab - Topic",
                durationSeconds = 268,
                durationText = "4:28",
                thumbnailUrl = ""
            )
        )

        val ranked = SearchRanker.filterAndRank(candidates, "تملي معاك ريمكس", MusicResultType.SONGS)
        assertTrue(ranked.any { it.videoId == "remix123456" })
    }

    @Test
    fun selectBestVerifiedCandidateRejectsWrongDurationAndRemixes() {
        val candidates = listOf(
            RawSearchCandidate(
                videoId = "remix999999",
                rawTitle = "Blinding Lights (Slowed + Reverb)",
                rawChannel = "Vibe Edits",
                durationSeconds = 200,
                durationText = "3:20",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "wrongdur111",
                rawTitle = "The Weeknd - Blinding Lights",
                rawChannel = "TheWeekndVEVO",
                durationSeconds = 260,
                durationText = "4:20",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "exact000001",
                rawTitle = "Blinding Lights (Official Audio)",
                rawChannel = "The Weeknd - Topic",
                durationSeconds = 201,
                durationText = "3:21",
                thumbnailUrl = ""
            )
        )

        val best = SearchRanker.selectBestVerifiedCandidate(
            candidates = candidates,
            expectedTitle = "Blinding Lights",
            expectedArtist = "The Weeknd",
            expectedDurationMs = 200_000L
        )
        assertNotNull(best)
        assertEquals("exact000001", best?.videoId)

        val mismatchOnly = SearchRanker.selectBestVerifiedCandidate(
            candidates = listOf(candidates[0]),
            expectedTitle = "Blinding Lights",
            expectedArtist = "The Weeknd",
            expectedDurationMs = 200_000L
        )
        assertNull(mismatchOnly)
    }

    @Test
    fun toDisplayResultPreservesFullOriginalYouTubeTitle() {
        val candidate = RawSearchCandidate(
            videoId = "pablo000001",
            rawTitle = "ABYUSIF x MARWAN PABLO - KARMA (Official Music Video)",
            rawChannel = "Marwan Pablo - Topic",
            durationSeconds = 195,
            durationText = "3:15",
            thumbnailUrl = "https://i.ytimg.com/vi/pablo000001/hqdefault.jpg"
        )
        val display = SearchRanker.toDisplayResult(candidate, MusicResultType.SONGS)
        assertEquals("ABYUSIF x MARWAN PABLO - KARMA (Official Music Video)", display.title)
        assertEquals("Marwan Pablo", display.artist)

        val arabicCandidate = RawSearchCandidate(
            videoId = "pablo000002",
            rawTitle = "FREE | مروان بابلو و مولوتوف - فري",
            rawChannel = "MARWAN PABLO",
            durationSeconds = 178,
            durationText = "2:58",
            thumbnailUrl = ""
        )
        val arabicDisplay = SearchRanker.toDisplayResult(arabicCandidate, MusicResultType.SONGS)
        assertEquals("FREE | مروان بابلو و مولوتوف - فري", arabicDisplay.title)
        assertEquals("MARWAN PABLO", arabicDisplay.artist)
    }

    @Test
    fun buildSanitizedAudioFileNamePreservesOriginalTitleWithoutDuplicatingArtist() {
        val fileNameWithArtistInTitle = com.example.util.PublicMusicStorageHelper.buildSanitizedAudioFileName(
            artist = "MARWAN PABLO",
            title = "ABYUSIF x MARWAN PABLO - KARMA",
            extension = "mp3"
        )
        assertEquals("ABYUSIF x MARWAN PABLO - KARMA.mp3", fileNameWithArtistInTitle)

        val fileNamePipeConverted = com.example.util.PublicMusicStorageHelper.buildSanitizedAudioFileName(
            artist = "MARWAN PABLO",
            title = "Matafetch | مروان بابلو - مطفتش",
            extension = "m4a"
        )
        assertEquals("MARWAN PABLO - Matafetch مروان بابلو - مطفتش.m4a", fileNamePipeConverted)
    }
}
