package com.example

import com.example.download.SpotifyPlaylistErrorKind
import com.example.download.SpotifyPlaylistFetchResult
import com.example.download.SpotifyPlaylistParser
import com.example.model.SpotifyBatchRunState
import com.example.model.SpotifyPlaylistImportState
import com.example.model.SpotifyPlaylistTrackItem
import com.example.model.SpotifyTrackImportStatus
import com.example.util.SearchRanker
import com.example.util.SearchRanker.RawSearchCandidate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SpotifyPlaylistParserTest {

    @Test
    fun extractsPlaylistIdAcrossUrlVariantsAndSpotifyUris() {
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractPlaylistId("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123")
        )
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractPlaylistId("https://open.spotify.com/intl-ar/playlist/37i9dQZF1DXcBWIGoYBM5M")
        )
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractPlaylistId("https://open.spotify.com/embed/playlist/37i9dQZF1DXcBWIGoYBM5M")
        )
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractPlaylistId("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M")
        )
        assertEquals(
            "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractPlaylistId("Check out this playlist https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=xyz")
        )
        assertNull(SpotifyPlaylistParser.extractPlaylistId("https://open.spotify.com/track/1234567890abc"))
        assertNull(SpotifyPlaylistParser.extractPlaylistId("not a url"))
    }

    @Test
    fun detectsNonPlaylistSpotifyLinksGracefully() = runBlocking {
        assertEquals(
            "track",
            SpotifyPlaylistParser.detectNonPlaylistSpotifyKind("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
        )
        assertEquals(
            "album",
            SpotifyPlaylistParser.detectNonPlaylistSpotifyKind("https://open.spotify.com/intl-ar/album/1234567890abc")
        )

        val res = SpotifyPlaylistParser.fetchPlaylist(
            "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC",
            isArabic = true
        )
        assertTrue(res is SpotifyPlaylistFetchResult.Error)
        assertEquals(SpotifyPlaylistErrorKind.NOT_A_PLAYLIST, (res as SpotifyPlaylistFetchResult.Error).kind)

        val invalidRes = SpotifyPlaylistParser.fetchPlaylist("   ", isArabic = false)
        assertTrue(invalidRes is SpotifyPlaylistFetchResult.Error)
        assertEquals(SpotifyPlaylistErrorKind.INVALID_URL, (invalidRes as SpotifyPlaylistFetchResult.Error).kind)
    }

    @Test
    fun parsesEmbedNextDataJsonWithCleanUnicodeAndDurations() {
        val sampleJson = """
            {
              "props": {
                "pageProps": {
                  "status": 200,
                  "state": {
                    "data": {
                      "entity": {
                        "type": "playlist",
                        "name": "Cairo Late Night",
                        "subtitle": "Tunify Picks",
                        "coverArt": {
                          "sources": [
                            { "url": "https://i.scdn.co/image/cover123" }
                          ]
                        },
                        "trackList": [
                          {
                            "uid": "tr1",
                            "title": "El Mabda2",
                            "subtitle": "Marwan\u00A0Pablo, Molotof",
                            "duration": 182000
                          },
                          {
                            "uid": "tr2",
                            "title": "Blinding Lights",
                            "subtitle": "The Weeknd",
                            "duration": 200040
                          }
                        ]
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = SpotifyPlaylistParser.parseEmbedNextDataJson("pl1234567890", sampleJson)
        assertNotNull(parsed)
        assertEquals("Cairo Late Night", parsed?.title)
        assertEquals("Tunify Picks", parsed?.subtitle)
        assertEquals("https://i.scdn.co/image/cover123", parsed?.coverUrl)
        assertEquals(2, parsed?.tracks?.size)
        assertEquals("El Mabda2", parsed?.tracks?.get(0)?.title)
        assertEquals("Marwan Pablo, Molotof", parsed?.tracks?.get(0)?.artist)
        assertEquals(182000L, parsed?.tracks?.get(0)?.durationMs)
    }

    @Test
    fun returnsNullOnPrivateOr404EmbedPayload() {
        val notFoundJson = """{"props":{"pageProps":{"status":404}}}"""
        assertNull(SpotifyPlaylistParser.parseEmbedNextDataJson("pl1234567890", notFoundJson))

        val emptyJson = """
            {"props":{"pageProps":{"status":200,"state":{"data":{"entity":{"type":"playlist","name":"Empty","trackList":[]}}}}}}
        """.trimIndent()
        val emptyParsed = SpotifyPlaylistParser.parseEmbedNextDataJson("pl1234567890", emptyJson)
        assertNotNull(emptyParsed)
        assertTrue(emptyParsed?.tracks?.isEmpty() == true)
    }

    @Test
    fun computesBatchProgressAndSelectionCountersAccurately() {
        val tracks = listOf(
            SpotifyPlaylistTrackItem("1", 0, "Song A", "Artist A", 180_000L, isSelected = true, status = SpotifyTrackImportStatus.SAVED, progress = 1f),
            SpotifyPlaylistTrackItem("2", 1, "Song B", "Artist B", 180_000L, isSelected = true, status = SpotifyTrackImportStatus.FAILED),
            SpotifyPlaylistTrackItem("3", 2, "Song C", "Artist C", 180_000L, isSelected = false, status = SpotifyTrackImportStatus.PENDING)
        )
        val state = SpotifyPlaylistImportState(
            playlistTitle = "Mix",
            tracks = tracks,
            runState = SpotifyBatchRunState.COMPLETED
        )
        assertEquals(2, state.selectedCount)
        assertEquals(1, state.savedCount)
        assertEquals(1, state.failedCount)
        assertEquals(1f, state.overallProgress, 0.01f)
    }

    @Test
    fun rankerMatchesOfficialOriginalAndSkipsVariantsWhenUnrequested() {
        val candidates = listOf(
            RawSearchCandidate("rem12345678", "El Mabda2 (Slowed + Reverb)", "Edits Channel", 185, "3:05", ""),
            RawSearchCandidate("cov12345678", "El Mabda2 Acoustic Cover", "Fan Cover", 183, "3:03", ""),
            RawSearchCandidate("ori12345678", "El Mabda2 (Official Audio)", "Marwan Pablo - Topic", 182, "3:02", "")
        )
        val verified = SearchRanker.selectBestVerifiedCandidates(
            candidates = candidates,
            expectedTitle = "El Mabda2",
            expectedArtist = "Marwan Pablo",
            expectedDurationMs = 182_000L,
            limit = 3
        )
        assertEquals(1, verified.size)
        assertEquals("ori12345678", verified.first().videoId)
    }
}
