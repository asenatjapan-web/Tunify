package com.example

import com.example.model.SpotifyBatchRunState
import com.example.model.SpotifyPlaylistImportState
import com.example.model.SpotifyPlaylistTrackItem
import com.example.model.SpotifyTrackImportStatus
import com.example.util.SearchRanker.RawSearchCandidate
import com.example.util.SpotifyTrackMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SpotifyTrackMatcherTest {

    @Test
    fun stripsNoiseSuffixesAndBuildsCleanQueryKeepingCoreTitleAndPrimaryArtist() {
        assertEquals(
            "Blinding Lights",
            SpotifyTrackMatcher.extractCoreTitle("Blinding Lights (feat. Rosalía) [Remastered 2024]")
        )
        assertEquals(
            "Tamally Maak",
            SpotifyTrackMatcher.extractCoreTitle("Tamally Maak - Single Version")
        )
        assertEquals(
            "Levitating",
            SpotifyTrackMatcher.extractCoreTitle("Levitating (with DaBaby)")
        )
        assertEquals(
            "Amr Diab Tamally Maak",
            SpotifyTrackMatcher.buildCleanSearchQuery(
                rawTitle = "Tamally Maak (Remastered) [Deluxe Edition]",
                rawArtist = "Amr Diab, Some Producer"
            )
        )
        assertEquals(
            "Wegz El Bakht",
            SpotifyTrackMatcher.buildCleanSearchQuery(
                rawTitle = "El Bakht (from El Bakht Soundtrack)",
                rawArtist = "Wegz feat. Guest"
            )
        )
    }

    @Test
    fun requiresBothCoreTitleAndBilingualArtistAndAcceptsArabicEquivalent() {
        val candidates = listOf(
            // Same title, completely wrong artist -> must reject
            RawSearchCandidate(
                videoId = "wrongArtist1",
                rawTitle = "تملي معاك (Official Audio)",
                rawChannel = "Cover Band Studio",
                durationSeconds = 260,
                durationText = "4:20",
                thumbnailUrl = ""
            ),
            // Exact track from bilingual Arabic artist equivalent ("عمرو دياب" for "Amr Diab")
            RawSearchCandidate(
                videoId = "amrOfficial1",
                rawTitle = "تملي معاك - Tamally Maak (Official Audio)",
                rawChannel = "عمرو دياب - Amr Diab",
                durationSeconds = 261,
                durationText = "4:21",
                thumbnailUrl = "",
                isOfficialArtistChannel = true
            )
        )

        val result = SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = candidates,
            expectedTitle = "Tamally Maak - Remastered",
            expectedArtist = "Amr Diab",
            expectedDurationMs = 260_000L
        )

        assertFalse(result.needsReview)
        assertEquals(1, result.verifiedForAutoDownload.size)
        assertEquals("amrOfficial1", result.verifiedForAutoDownload.first().videoId)
    }

    @Test
    fun rejectsUnwantedVariantsUnlessExplicitlyPresentInSpotifyTitle() {
        val candidates = listOf(
            RawSearchCandidate("v_remix", "El Bakht (DJ Remix)", "Wegz - Topic", 198, "3:18", ""),
            RawSearchCandidate("v_slowed", "El Bakht (Slowed + Reverb)", "Lofi Edits", 225, "3:45", ""),
            RawSearchCandidate("v_sped", "El Bakht Sped Up", "TikTok Audio", 160, "2:40", ""),
            RawSearchCandidate("v_cover", "البخت كفر جيتار", "Guitar Cover", 190, "3:10", ""),
            RawSearchCandidate("v_live", "Wegz - El Bakht (Live Concert)", "Wegz Official", 205, "3:25", ""),
            RawSearchCandidate("v_8d", "El Bakht 8D Audio", "8D Tunes", 198, "3:18", ""),
            RawSearchCandidate("v_official", "Wegz - El Bakht (Official Audio)", "Wegz - Topic", 199, "3:19", "", isOfficialArtistChannel = true)
        )

        val originalEval = SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = candidates,
            expectedTitle = "El Bakht",
            expectedArtist = "Wegz",
            expectedDurationMs = 199_000L
        )
        assertFalse(originalEval.needsReview)
        assertEquals(listOf("v_official"), originalEval.verifiedForAutoDownload.map { it.videoId })

        // Now when Spotify track itself explicitly says "(Remix)"
        val remixEval = SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = listOf(
                RawSearchCandidate("v_remix", "El Bakht (Remix)", "Wegz - Topic", 198, "3:18", "", isOfficialArtistChannel = true)
            ),
            expectedTitle = "El Bakht (Remix)",
            expectedArtist = "Wegz",
            expectedDurationMs = 198_000L
        )
        assertFalse(remixEval.needsReview)
        assertEquals("v_remix", remixEval.verifiedForAutoDownload.first().videoId)
    }

    @Test
    fun rejectsCandidatesWhoseDurationDiffersByMoreThan20SecondsAndFlagsNeedsReview() {
        val candidates = listOf(
            RawSearchCandidate(
                videoId = "tooLong1234",
                rawTitle = "Wegz - El Bakht (Extended Version)",
                rawChannel = "Wegz - Topic",
                durationSeconds = 245, // +46s diff > 20s limit
                durationText = "4:05",
                thumbnailUrl = "",
                isOfficialArtistChannel = true
            ),
            RawSearchCandidate(
                videoId = "tooShort123",
                rawTitle = "Wegz - El Bakht",
                rawChannel = "Wegz",
                durationSeconds = 155, // -44s diff > 20s limit
                durationText = "2:35",
                thumbnailUrl = ""
            )
        )

        val eval = SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = candidates,
            expectedTitle = "El Bakht",
            expectedArtist = "Wegz",
            expectedDurationMs = 199_000L
        )

        assertTrue(eval.needsReview)
        assertTrue(eval.verifiedForAutoDownload.isEmpty())
        // Still surfaces topPickerCandidates so Fix Match modal shows them immediately
        assertEquals(2, eval.topPickerCandidates.size)
    }

    @Test
    fun flagsNeedsReviewWhenNoCandidateClearsConfidenceThreshold() {
        val unrelated = listOf(
            RawSearchCandidate("unrel1", "Completely Different Song", "Other Artist", 200, "3:20", ""),
            RawSearchCandidate("unrel2", "Another Random Track", "Random Channel", 195, "3:15", "")
        )
        val eval = SpotifyTrackMatcher.evaluateTrackMatch(
            candidates = unrelated,
            expectedTitle = "El Bakht",
            expectedArtist = "Wegz",
            expectedDurationMs = 199_000L
        )
        assertTrue(eval.needsReview)
        assertTrue(eval.verifiedForAutoDownload.isEmpty())
        assertEquals(2, eval.topPickerCandidates.size)

        // Verify state counters count NEEDS_REVIEW cleanly
        val state = SpotifyPlaylistImportState(
            tracks = listOf(
                SpotifyPlaylistTrackItem("1", 0, "A", "X", status = SpotifyTrackImportStatus.SAVED, progress = 1f),
                SpotifyPlaylistTrackItem("2", 1, "B", "Y", status = SpotifyTrackImportStatus.NEEDS_REVIEW)
            ),
            runState = SpotifyBatchRunState.COMPLETED
        )
        assertEquals(1, state.savedCount)
        assertEquals(1, state.needsReviewCount)
        assertEquals(1f, state.overallProgress, 0.01f)
    }

    @Test
    fun relaxedCleanFallbackAcceptsMusicVideoWithIntroWhileRejectingVariants() {
        val candidates = listOf(
            RawSearchCandidate(
                videoId = "badSlowed",
                rawTitle = "Wegz - El Bakht (Slowed + Reverb)",
                rawChannel = "Mood Edits",
                durationSeconds = 205,
                durationText = "3:25",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "badRemix",
                rawTitle = "Wegz - El Bakht (DJ Remix)",
                rawChannel = "Club Remixes",
                durationSeconds = 200,
                durationText = "3:20",
                thumbnailUrl = ""
            ),
            RawSearchCandidate(
                videoId = "mvClean",
                rawTitle = "Wegz - El Bakht (Official Music Video)",
                rawChannel = "Wegz",
                durationSeconds = 228, // +29s intro beyond strict 20s bar, within 50s clean bar
                durationText = "3:48",
                thumbnailUrl = ""
            )
        )

        val relaxed = SpotifyTrackMatcher.selectRelaxedCleanFallback(
            candidates = candidates,
            expectedTitle = "El Bakht",
            expectedArtist = "Wegz",
            expectedDurationMs = 199_000L
        )
        assertEquals(1, relaxed.size)
        assertEquals("mvClean", relaxed.first().videoId)

        val queries = SpotifyTrackMatcher.buildExtendedSearchQueries("El Bakht (Remastered)", "Wegz")
        assertTrue(queries.size >= 3)
        assertTrue(queries.any { it.contains("El Bakht", ignoreCase = true) })
    }

    @Test
    fun relaxedCleanFallbackRecoversLabelUploadWithExactTitleAndMatchingDuration() {
        val labelCandidate = RawSearchCandidate(
            videoId = "rotana12345",
            rawTitle = "Ya Layaly (Official Audio)",
            rawChannel = "Rotana Music",
            durationSeconds = 212,
            durationText = "3:32",
            thumbnailUrl = "",
            isVerifiedChannel = true
        )
        val wrongDurationCover = RawSearchCandidate(
            videoId = "badDurCover1",
            rawTitle = "Ya Layaly",
            rawChannel = "Random Studio",
            durationSeconds = 270, // +58s mismatch
            durationText = "4:30",
            thumbnailUrl = ""
        )

        val recovered = SpotifyTrackMatcher.selectRelaxedCleanFallback(
            candidates = listOf(wrongDurationCover, labelCandidate),
            expectedTitle = "Ya Layaly",
            expectedArtist = "Sherine Unknown Alias",
            expectedDurationMs = 210_000L
        )
        assertEquals(1, recovered.size)
        assertEquals("rotana12345", recovered.first().videoId)
    }
}
