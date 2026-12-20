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

    @Test
    fun parsesPathfinderAndWebApiPlaylistJsonWithPaginatedOffsetUids() {
        val pathfinderJson = """
            {
              "data": {
                "playlistV2": {
                  "__typename": "Playlist",
                  "name": "Massive 1500 Mix",
                  "ownerV2": { "data": { "name": "Tunify Curator" } },
                  "images": { "items": [ { "sources": [ { "url": "https://i.scdn.co/image/pf_cover" } ] } ] },
                  "content": {
                    "totalCount": 1500,
                    "items": [
                      {
                        "uid": "same_uid",
                        "itemV2": {
                          "data": {
                            "uri": "spotify:track:abc100",
                            "name": "Track Page Two",
                            "artists": { "items": [ { "profile": { "name": "Wegz" } } ] },
                            "trackDuration": { "totalMilliseconds": 205000 }
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val pfPage = SpotifyPlaylistParser.parsePathfinderPlaylistJson(pathfinderJson, offset = 100)
        assertNotNull(pfPage)
        assertEquals("Massive 1500 Mix", pfPage?.title)
        assertEquals("Tunify Curator", pfPage?.subtitle)
        assertEquals(1500, pfPage?.totalCount)
        assertEquals(1, pfPage?.tracks?.size)
        assertEquals("100_same_uid", pfPage?.tracks?.first()?.uid)
        assertEquals("Track Page Two", pfPage?.tracks?.first()?.title)
        assertEquals("Wegz", pfPage?.tracks?.first()?.artist)
        assertEquals(205000L, pfPage?.tracks?.first()?.durationMs)

        val webApiJson = """
            {
              "name": "Arabic Classics",
              "owner": { "display_name": "Malek" },
              "images": [ { "url": "https://i.scdn.co/image/web_cover" } ],
              "tracks": {
                "total": 450,
                "items": [
                  {
                    "track": {
                      "id": "tr_web_1",
                      "name": "Tamally Maak",
                      "duration_ms": 260000,
                      "artists": [ { "name": "Amr Diab" } ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val webPage0 = SpotifyPlaylistParser.parseWebApiPlaylistJson(webApiJson, offset = 0)
        val webPage2 = SpotifyPlaylistParser.parseWebApiPlaylistJson(webApiJson, offset = 200)
        assertNotNull(webPage0)
        assertNotNull(webPage2)
        assertEquals(450, webPage0?.totalCount)
        assertEquals("Tamally Maak", webPage0?.tracks?.first()?.title)
        assertTrue(webPage0?.tracks?.first()?.uid != webPage2?.tracks?.first()?.uid)
    }

    @Test
    fun extractsSessionTokenPairFromEmbedNextDataRegardlessOfScriptAttributeOrder() {
        val embedHtml = """
            <html><head></head><body>
            <script type="application/json" id="__NEXT_DATA__" nonce="xyz123">{
              "props": {
                "pageProps": {
                  "state": {
                    "data": {
                      "entity": {
                        "type": "playlist",
                        "name": "Massive Arabic Mix",
                        "trackList": [
                          { "uid": "t1", "title": "Song 1", "subtitle": "Wegz", "duration": 180000 }
                        ]
                      }
                    },
                    "settings": {
                      "clientId": "ab9ad0d96a624805a7d51e8868df1f97",
                      "session": {
                        "accessToken": "BQD_SAMPLE_EMBED_TOKEN_123456"
                      }
                    }
                  }
                }
              }
            }</script>
            </body></html>
        """.trimIndent()

        val parsed = SpotifyPlaylistParser.parseEmbedHtml("37i9dQZF1DXcBWIGoYBM5M", embedHtml)
        assertNotNull(parsed)
        assertEquals("Massive Arabic Mix", parsed?.title)

        val tokenPair = SpotifyPlaylistParser.extractSessionTokenPairFromEmbedHtml(embedHtml)
        assertNotNull(tokenPair)
        assertEquals("BQD_SAMPLE_EMBED_TOKEN_123456", tokenPair?.first)
        assertEquals("ab9ad0d96a624805a7d51e8868df1f97", tokenPair?.second)
    }

    @Test
    fun extractsSpotifyUrlFromBranchInterstitialHtml() {
        val branchHtml = """
            <html><head>
            <meta property="al:android:url" content="spotify://playlist/4rnleEAOdmFAbRcNCgZMpY" />
            </head><body><a href="https://open.spotify.com/playlist/4rnleEAOdmFAbRcNCgZMpY?si=abc">Open</a></body></html>
        """.trimIndent()
        val extracted = SpotifyPlaylistParser.extractSpotifyUrlFromHtml(branchHtml)
        assertNotNull(extracted)
        assertEquals("4rnleEAOdmFAbRcNCgZMpY", SpotifyPlaylistParser.extractPlaylistId(extracted))

        val uriOnlyHtml = """<script>var deep = "spotify:playlist:6yPiKpy7evrwvZodByKvM9";</script>"""
        val extractedUri = SpotifyPlaylistParser.extractSpotifyUrlFromHtml(uriOnlyHtml)
        assertEquals("6yPiKpy7evrwvZodByKvM9", SpotifyPlaylistParser.extractPlaylistId(extractedUri))
    }

    @Test
    fun discoversLivePathfinderHashesFromWebPlayerBundleJs() {
        val sampleHtml = """
            <script defer src="https://open.spotifycdn.com/cdn/build/web-player/web-player.7ab6f206.js"></script>
        """.trimIndent()
        val scriptUrls = SpotifyPlaylistParser.extractWebPlayerScriptUrls(sampleHtml)
        assertEquals(
            listOf("https://open.spotifycdn.com/cdn/build/web-player/web-player.7ab6f206.js"),
            scriptUrls
        )

        val sampleJs = """
            new l("fetchPlaylist","query","9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e",null),
            new l("fetchPlaylistContents","query","9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e",null)
        """.trimIndent()
        val (plHash, contHash) = SpotifyPlaylistParser.extractOperationHashesFromJs(sampleJs)
        assertEquals("9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e", plHash)
        assertEquals("9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e", contHash)
    }

    @Test
    fun parsesEpisodeAndFirstArtistFallbackInPathfinderJson() {
        val mixedJson = """
            {
              "data": {
                "playlistV2": {
                  "__typename": "Playlist",
                  "name": "Mixed Playlist",
                  "content": {
                    "totalCount": 2,
                    "items": [
                      {
                        "uid": "u1",
                        "itemV2": {
                          "data": {
                            "uri": "spotify:track:t1",
                            "name": "Track FirstArtist",
                            "firstArtist": { "items": [ { "profile": { "name": "Marwan Pablo" } } ] },
                            "duration": { "totalMilliseconds": 195000 }
                          }
                        }
                      },
                      {
                        "uid": "u2",
                        "itemV2": {
                          "data": {
                            "uri": "spotify:episode:ep1",
                            "name": "Deep Talk Episode",
                            "podcastV2": { "data": { "name": "Cairo Podcast" } },
                            "duration": { "totalMilliseconds": 600000 }
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = SpotifyPlaylistParser.parsePathfinderPlaylistJson(mixedJson, offset = 100)
        assertNotNull(parsed)
        assertEquals(2, parsed?.tracks?.size)
        assertEquals("Marwan Pablo", parsed?.tracks?.get(0)?.artist)
        assertEquals("Cairo Podcast", parsed?.tracks?.get(1)?.artist)
    }
}
