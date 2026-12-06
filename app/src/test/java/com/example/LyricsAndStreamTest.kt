package com.example

import com.example.data.lyrics.LyricsService
import com.example.data.lyrics.LyricsUrlExtractor
import com.example.download.SoundCloudStreamResolver
import com.example.download.YouTubeSearchEngine
import com.example.model.MusicResultType
import com.example.model.YouTubeSearchResult
import com.example.util.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LyricsAndStreamTest {

    @Test
    fun buildTitleOnlyVariants_splitsBilingualYoutubeTitles() {
        val service = LyricsService()
        val variants = service.buildTitleOnlyVariants(
            rawTitle = "MOUSV - SHAR X KHEIR | موسى - شر X خير (Official Video)",
            rawArtist = "MOUSV"
        )
        assertTrue(variants.any { it.equals("SHAR X KHEIR", ignoreCase = true) })
        assertTrue(variants.any { it.contains("شر X خير") })
    }

    @Test
    fun isStrictMatch_rejectsForeignArtistForShortTitleMvp() {
        val service = LyricsService()
        // Same short title "MVP", wrong artist -> MUST reject
        assertFalse(
            service.isStrictMatch(
                queryTitle = "MVP",
                queryArtist = "Arsenik",
                queryDurationMs = 190_000L,
                resultTitle = "MVP",
                resultArtist = "Big L",
                resultDurationSec = 219
            )
        )
        // Same short title "MVP", matching artist -> MUST accept
        assertTrue(
            service.isStrictMatch(
                queryTitle = "MVP",
                queryArtist = "Arsenik",
                queryDurationMs = 190_000L,
                resultTitle = "MVP",
                resultArtist = "Arsenik",
                resultDurationSec = 192
            )
        )
    }

    @Test
    fun scoreCandidateTrack_rejectsRemixesAndSlowedVersions() {
        val remixScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Mabda2 (Slowed + Reverb Remix)",
            uploaderName = "Random Remixer",
            durationMs = 210_000L,
            expectedTitle = "Mabda2",
            expectedArtist = "Marwan Pablo"
        )
        val originalScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Mabda2",
            uploaderName = "Marwan Pablo",
            durationMs = 185_000L,
            expectedTitle = "Mabda2",
            expectedArtist = "Marwan Pablo"
        )
        assertTrue("Remix must be strongly rejected (score=$remixScore)", remixScore < 0)
        assertTrue("Original track must score high (score=$originalScore)", originalScore >= 50)
    }

    @Test
    fun rankAndFilterMusicResults_prefersOfficialTrackOverRemix() {
        val engine = YouTubeSearchEngine()
        val remix = YouTubeSearchResult(
            id = "remix123",
            title = "Marwan Pablo - Mabda2 (Slowed + Reverb Remix)",
            artist = "DJ Random",
            duration = "3:40",
            thumbnailUrl = "",
            url = "https://www.youtube.com/watch?v=remix123"
        )
        val official = YouTubeSearchResult(
            id = "orig456",
            title = "Marwan Pablo - Mabda2 (Official Audio)",
            artist = "Marwan Pablo - Topic",
            duration = "3:05",
            thumbnailUrl = "",
            url = "https://www.youtube.com/watch?v=orig456"
        )

        val ranked = engine.rankAndFilterMusicResults(
            items = listOf(remix, official),
            query = "Marwan Pablo Mabda2",
            resultType = MusicResultType.SONGS
        )
        assertEquals("orig456", ranked.first().id)
    }

    @Test
    fun extractGeniusBalanced_handlesNestedDivs() {
        val html = """
            <html><body>
            <div data-lyrics-container="true">
                <div class="LyricsHeader__Container"><span>5 Contributors</span></div>
                [Chorus]<br/>
                First nested <div><span>line here</span></div><br/>
                Second line of lyrics
            </div>
            </body></html>
        """.trimIndent()

        val extracted = LyricsUrlExtractor.extractGeniusBalanced(html)
        assertTrue(extracted.contains("[Chorus]"))
        assertTrue(extracted.contains("First nested"))
        assertTrue(extracted.contains("Second line of lyrics"))
    }

    @Test
    fun estimateSyncedLinesFromPlain_generatesMonotonicTimestamps() {
        val plain = """
            Line one of the song
            Line two of the song
            Line three of the song
            Line four of the song
        """.trimIndent()

        val lines = LyricsUrlExtractor.estimateSyncedLinesFromPlain(plain, 180_000L)
        assertEquals(4, lines.size)
        for (i in 1 until lines.size) {
            assertTrue(lines[i].timeMs > lines[i - 1].timeMs)
        }
        assertTrue(lines.last().timeMs < 180_000L)
    }

    @Test
    fun localization_englishAndArabicStringsPopulated() {
        val ar = AppStrings.Arabic
        val en = AppStrings.English
        assertTrue(ar.searchSuggestedTitle.isNotBlank())
        assertTrue(en.searchSuggestedTitle.isNotBlank())
        assertTrue(en.followsScreenTitle.isNotBlank())
        assertTrue(en.audioOutputTitle.isNotBlank())
        assertTrue(en.storageStreamCacheTitle.isNotBlank())
        assertTrue(en.lyricsImportUrlTitle.isNotBlank())
        assertFalse(en.navHome == ar.navHome)
    }

    @Test
    fun parseCleanTrackMetadata_cleansClutteredYoutubeOnlineTitles() {
        val karma = LyricsService.parseCleanTrackMetadata(
            rawTitle = "MARWAN PABLO X ABYUSIF - KARMA | مروان بابلو و أبيوسف - كارما (Prod. Molotof)",
            rawArtist = "Red Bull Sika - ريد بُل سيكا"
        )
        assertEquals("KARMA", karma.primaryTitle)
        assertEquals("MARWAN PABLO", karma.primaryArtist)
        assertFalse(
            "Clean search query must not include featured artists or producer tags: ${karma.cleanSearchQuery}",
            karma.cleanSearchQuery.contains("Molotof", ignoreCase = true) ||
                karma.cleanSearchQuery.contains("ABYUSIF", ignoreCase = true)
        )
        assertTrue(karma.altTitles.any { it.contains("كارما") })

        val colors = LyricsService.parseCleanTrackMetadata(
            rawTitle = "TUL8TE - Garee2a Awy | A COLORS SHOW",
            rawArtist = "COLORS"
        )
        assertEquals("Garee2a Awy", colors.primaryTitle)
        assertEquals("TUL8TE", colors.primaryArtist)
        assertFalse(colors.cleanSearchQuery.contains("COLORS", ignoreCase = true))

        val arabicPipe = LyricsService.parseCleanTrackMetadata(
            rawTitle = "تسالنيش | كريم أسامة ومولوتوف وغالية",
            rawArtist = "Red Bull Sika"
        )
        assertEquals("تسالنيش", arabicPipe.primaryTitle)
        assertFalse(arabicPipe.cleanSearchQuery.contains("Red Bull", ignoreCase = true))

        val mousv = LyricsService.parseCleanTrackMetadata(
            rawTitle = "MOUSV - SHAR X KHEIR | موسى - شر X خير (Official Video)",
            rawArtist = "MOUSV"
        )
        assertEquals("SHAR X KHEIR", mousv.primaryTitle)
        assertEquals("MOUSV", mousv.primaryArtist)
        assertTrue(mousv.altTitles.any { it.contains("شر X خير") })
    }

    @Test
    fun scoreCandidateTrack_rejectsDurationMismatchAndArabicRemix() {
        val mismatchedDuration = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Mabda2",
            uploaderName = "Marwan Pablo",
            durationMs = 240_000L, // 60s longer than original 180s -> extended/remix!
            expectedTitle = "Mabda2",
            expectedArtist = "Marwan Pablo",
            expectedDurationMs = 180_000L
        )
        val arabicRemix = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "مروان بابلو - مبدأ ريمكس بطيء",
            uploaderName = "DJ Test",
            durationMs = 182_000L,
            expectedTitle = "مبدأ",
            expectedArtist = "مروان بابلو",
            expectedDurationMs = 180_000L
        )
        val exactMatch = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Mabda2",
            uploaderName = "Marwan Pablo",
            durationMs = 182_000L,
            expectedTitle = "Mabda2",
            expectedArtist = "Marwan Pablo",
            expectedDurationMs = 180_000L
        )
        assertTrue("Duration mismatch (>20s) must be rejected (score=$mismatchedDuration)", mismatchedDuration < 0)
        assertTrue("Arabic remix must be rejected (score=$arabicRemix)", arabicRemix < 0)
        assertTrue("Exact studio match must score high (score=$exactMatch)", exactMatch >= 50)
    }

    @Test
    fun extractYouTubeId_handlesAllFormatsWithoutFalseMatches() {
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.download.AudioDownloadManager.extractYouTubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=ABCDEF12345")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.download.AudioDownloadManager.extractYouTubeId("https://youtu.be/dQw4w9WgXcQ?si=XYZ98765432")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.download.AudioDownloadManager.extractYouTubeId("https://music.youtube.com/watch?si=12345678901&v=dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.download.AudioDownloadManager.extractYouTubeId("https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            com.example.download.AudioDownloadManager.extractYouTubeId("https://www.youtube.com/live/dQw4w9WgXcQ")
        )
        assertEquals(
            null,
            com.example.download.AudioDownloadManager.extractYouTubeId("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT")
        )
    }

    @Test
    fun urlSecurityValidator_allowsPublicHttpAndBlocksPrivateOrUnsafeSchemes() {
        assertTrue(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("https://genius.com/Artist-song-lyrics"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("file:///etc/passwd"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("javascript:alert(1)"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("http://127.0.0.1:8080/admin"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("http://localhost/secret"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("http://192.168.1.1/router"))
        assertFalse(com.example.util.UrlSecurityValidator.isSafePublicHttpUrl("http://10.0.0.1/internal"))
    }

    @Test
    fun detectAudioExtension_identifiesM4aMp3WebmOggWavMagicBytes() {
        val m4aHeader = byteArrayOf(0x00, 0x00, 0x00, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        val mp3Header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00)
        val webmHeader = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x00, 0x00, 0x00, 0x00)
        val oggHeader = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0x00, 0x00, 0x00, 0x00)

        assertEquals("m4a", com.example.cache.StreamAudioCacheManager.detectAudioExtension(m4aHeader))
        assertEquals("mp3", com.example.cache.StreamAudioCacheManager.detectAudioExtension(mp3Header))
        assertEquals("webm", com.example.cache.StreamAudioCacheManager.detectAudioExtension(webmHeader))
        assertEquals("ogg", com.example.cache.StreamAudioCacheManager.detectAudioExtension(oggHeader))
    }

    @Test
    fun audioFxMode_hasExpectedRatesPitchAndQuickToggle() {
        val normal = com.example.player.AudioFxMode.NORMAL
        val slowed = com.example.player.AudioFxMode.SLOWED_REVERB
        val nightcore = com.example.player.AudioFxMode.NIGHTCORE

        assertEquals(1.0f, normal.playbackRate, 0.001f)
        assertEquals(1.0f, normal.pitchFactor, 0.001f)
        assertEquals(0.86f, slowed.playbackRate, 0.001f)
        assertEquals(0.86f, slowed.pitchFactor, 0.001f)
        assertEquals(1.22f, nightcore.playbackRate, 0.001f)
        assertEquals(1.22f, nightcore.pitchFactor, 0.001f)

        assertEquals(slowed, normal.nextQuickToggle())
        assertEquals(nightcore, slowed.nextQuickToggle())
        assertEquals(normal, nightcore.nextQuickToggle())

        assertEquals(slowed, com.example.player.AudioFxMode.fromStorageKey("slowed_reverb"))
        assertEquals(nightcore, com.example.player.AudioFxMode.fromStorageKey("nightcore"))
        assertEquals(normal, com.example.player.AudioFxMode.fromStorageKey("unknown_key"))
    }

    @Test
    fun coverArtColorExtractor_extractsVibrantColorsAndIgnoresBlackWhite() {
        val black = 0xFF050505.toInt()
        val white = 0xFFFAFAFA.toInt()
        val vibrantRed = 0xFFE6192E.toInt()
        val vibrantCyan = 0xFF00C8E6.toInt()

        // Mixed pixels: lots of black & white plus vibrant red (dominant) and cyan (secondary)
        val pixels = IntArray(100) { idx ->
            when {
                idx < 40 -> black
                idx < 70 -> white
                idx < 90 -> vibrantRed
                else -> vibrantCyan
            }
        }
        val palette = com.example.util.CoverArtColorExtractor.extractFromPixels(pixels)
        // Primary should be strongly reddish (red > green and red > blue)
        assertTrue("Expected reddish primary, got ${palette.primary}", palette.primary.red > palette.primary.blue + 0.3f)
        // Secondary should be cyan/blueish (blue > red)
        assertTrue("Expected cyan secondary, got ${palette.secondary}", palette.secondary.blue > palette.secondary.red + 0.2f)

        // Monochrome pixels should return deterministic title fallback
        val fallback = com.example.util.CoverArtColorExtractor.deterministicFallbackPalette("Mabda2", "Marwan Pablo")
        val sameFallback = com.example.util.CoverArtColorExtractor.deterministicFallbackPalette("Mabda2", "Marwan Pablo")
        assertEquals(fallback, sameFallback)
        assertEquals(fallback, com.example.util.CoverArtColorExtractor.extractFromPixels(IntArray(16) { black }, fallback))
    }

    @Test
    fun localization_audioFxCrossfadeAndWidgetStringsAreBilingual() {
        val ar = AppStrings.Arabic
        val en = AppStrings.English
        assertTrue(ar.fxSlowedReverb.isNotBlank() && en.fxSlowedReverb.isNotBlank())
        assertTrue(ar.fxNightcore.isNotBlank() && en.fxNightcore.isNotBlank())
        assertTrue(ar.crossfadeTitle.isNotBlank() && en.crossfadeTitle.isNotBlank())
        assertTrue(ar.floatingWidgetBtn.isNotBlank() && en.floatingWidgetBtn.isNotBlank())
        assertTrue(ar.crossfadeSecondsFormat(3).contains("3"))
        assertTrue(en.crossfadeSecondsFormat(3).contains("3"))
        assertFalse(ar.fxSlowedReverb == en.fxSlowedReverb)
        assertFalse(ar.crossfadeOff == en.crossfadeOff)
    }

    @Test
    fun aiVibeService_parsesStructuredJsonAndBuildsLocalFallback() {
        val lib = listOf(
            com.example.model.Song(id = 101L, title = "Mabda2", artist = "Marwan Pablo", album = "Single", localUri = "/tmp/1.mp3"),
            com.example.model.Song(id = 102L, title = "Late Night Vibes", artist = "The Weeknd", album = "After Hours", localUri = "/tmp/2.mp3"),
            com.example.model.Song(id = 103L, title = "Tamally Maak", artist = "Amr Diab", album = "Classic", localUri = "/tmp/3.mp3")
        )
        val rawJson = """
            {
              "playlistTitleAr": "سهر آخر الليل",
              "playlistTitleEn": "Midnight Drive",
              "vibeDescriptionAr": "أجواء هادئة لقيادة الليل.",
              "vibeDescriptionEn": "Smooth late-night driving vibes.",
              "accentColor": "#06B6D4",
              "matchedTrackIds": ["102", "101", "999999"]
            }
        """.trimIndent()

        val parsed = com.example.ai.AiVibeService.parseVibeJson(rawJson, lib)
        assertEquals("سهر آخر الليل", parsed.playlistTitleAr)
        assertEquals("Midnight Drive", parsed.playlistTitleEn)
        assertEquals("#06B6D4", parsed.accentColorHex)
        assertEquals(listOf(102L, 101L), parsed.matchedTrackIds)
        assertEquals(2, parsed.matchedSongs.size)

        // Invalid hex normalizes safely
        assertEquals("#8B5CF6", com.example.ai.AiVibeService.normalizeHexColor("not-a-color"))
        assertEquals("#F43F5E", com.example.ai.AiVibeService.normalizeHexColor("F43F5E"))

        // Local fallback always returns tracks & accent color
        val fallback = com.example.ai.AiVibeService.buildLocalFallbackMix("سهر وروقان بالليل", lib)
        assertTrue(fallback.isOfflineFallback)
        assertTrue(fallback.matchedSongs.isNotEmpty())
        assertTrue(fallback.accentColorHex.startsWith("#"))
    }

    @Test
    fun listeningStatsManager_enforces15SecondThresholdAndComputesStreaksAndPeakBucket() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val manager = com.example.stats.ListeningStatsManager.getInstance(context)
        val testSong = com.example.model.Song(
            id = 55501L,
            title = "Test Track",
            artist = "Test Artist",
            album = "Test Album",
            localUri = "/tmp/test.mp3"
        )
        val beforePlays = manager.snapshot.value.totalTracksPlayed
        val token = 9001L
        manager.onTrackSessionStarted(testSong, token)

        // 14 seconds -> NOT yet counted as a qualified play
        repeat(14) { manager.recordPlaybackTick(testSong, token, 1L) }
        assertEquals(beforePlays, manager.snapshot.value.totalTracksPlayed)

        // 15th second -> counts exactly +1 qualified play
        manager.recordPlaybackTick(testSong, token, 1L)
        assertEquals(beforePlays + 1, manager.snapshot.value.totalTracksPlayed)

        // 15 more seconds in the same session -> still +1 play (no double count!)
        repeat(15) { manager.recordPlaybackTick(testSong, token, 1L) }
        assertEquals(beforePlays + 1, manager.snapshot.value.totalTracksPlayed)
        assertTrue(manager.snapshot.value.totalListeningSeconds >= 30L)

        // Consecutive streak calculation
        val dates = setOf("2026-11-28", "2026-11-29", "2026-11-30", "2026-11-25")
        assertEquals(3, com.example.stats.ListeningStatsManager.computeStreakDays(dates, "2026-11-30", "2026-11-29"))
        assertEquals(0, com.example.stats.ListeningStatsManager.computeStreakDays(setOf("2026-11-20"), "2026-11-30", "2026-11-29"))

        // Peak bucket resolution
        val morningHours = MutableList(24) { 0L }.apply { this[8] = 600L }
        assertEquals(com.example.stats.ListeningPeakBucket.MORNING_LISTENER, com.example.stats.ListeningStatsManager.resolvePeakBucket(morningHours))
        val nightHours = MutableList(24) { 0L }.apply { this[23] = 900L }
        assertEquals(com.example.stats.ListeningPeakBucket.NIGHT_OWL, com.example.stats.ListeningStatsManager.resolvePeakBucket(nightHours))
    }

    @Test
    fun storyCardRenderer_producesExact1080x1920BitmapsAcrossAllThemes() {
        for (theme in com.example.util.LyricCardTheme.entries) {
            val bmp = com.example.util.StoryCardRenderer.renderLyricStoryBitmap(
                lyricText = "كل ليلة بنسمع أغاني رايقة\nLate night vibes on Tunify",
                songTitle = "Mabda2",
                artistName = "Marwan Pablo",
                theme = theme,
                coverBitmap = null
            )
            assertEquals(1080, bmp.width)
            assertEquals(1920, bmp.height)
            bmp.recycle()
        }

        val wrappedBmp = com.example.util.StoryCardRenderer.renderWrappedStoryBitmap(
            stats = com.example.stats.ListeningStatsSnapshot(
                totalListeningSeconds = 5400L,
                totalTracksPlayed = 18,
                currentStreakDays = 4,
                topTracks = listOf(
                    com.example.stats.TrackStat(1L, "Mabda2", "Marwan Pablo", null, 7, 1200L)
                ),
                topArtists = listOf(
                    com.example.stats.ArtistStat("Marwan Pablo", null, 7, 1200L)
                ),
                peakBucket = com.example.stats.ListeningPeakBucket.NIGHT_OWL
            ),
            isArabic = true,
            topCoverBitmap = null
        )
        assertEquals(1080, wrappedBmp.width)
        assertEquals(1920, wrappedBmp.height)
        wrappedBmp.recycle()
    }

    @Test
    fun localization_aiVibeLyricCardAndWrappedStringsAreBilingual() {
        val ar = AppStrings.Arabic
        val en = AppStrings.English
        assertTrue(ar.navStats.isNotBlank() && en.navStats.isNotBlank())
        assertTrue(ar.searchAiVibePill.isNotBlank() && en.searchAiVibePill.isNotBlank())
        assertTrue(ar.shareLyricCardBtn.isNotBlank() && en.shareLyricCardBtn.isNotBlank())
        assertTrue(ar.statsShareWrappedBtn.isNotBlank() && en.statsShareWrappedBtn.isNotBlank())
        assertTrue(ar.lyricCardAiSuggestBtn.isNotBlank() && en.lyricCardAiSuggestBtn.isNotBlank())
        assertFalse(ar.navStats == en.navStats)
        assertFalse(ar.aiVibePlayMixBtn == en.aiVibePlayMixBtn)
        assertTrue(ar.aiVibeSourceYoutube.isNotBlank() && en.aiVibeSourceYoutube.isNotBlank())
        assertTrue(ar.aiVibePlayAllQueueBtn.isNotBlank() && en.aiVibePlayAllQueueBtn.isNotBlank())
        assertTrue(ar.fxReverbIntensityTitle.isNotBlank() && en.fxReverbIntensityTitle.isNotBlank())
        assertFalse(ar.aiVibeSourceYoutube == en.aiVibeSourceYoutube)
    }

    @Test
    fun artistNormalizer_extractsFromUnknownAndDeduplicatesBilingualArtists() {
        val pablo = com.example.util.ArtistNormalizer.normalizeTrackMetadata(
            rawTitle = "MARWAN PABLO - ABU MECCA (Official Audio)",
            rawArtist = "<unknown>"
        )
        assertEquals("Marwan Pablo", pablo.displayArtist)
        assertEquals("ABU MECCA", pablo.cleanTitle)

        val idEn = com.example.util.ArtistNormalizer.canonicalArtistId("Arsenik")
        val idBilingual = com.example.util.ArtistNormalizer.canonicalArtistId("Arsenik - أرسينك")
        val idAr = com.example.util.ArtistNormalizer.canonicalArtistId("أرسينك")
        assertEquals(idEn, idBilingual)
        assertEquals(idEn, idAr)
        assertTrue(com.example.util.ArtistNormalizer.areSameArtist("Arsenik - أرسينك", "Arsenik"))

        val redBull = com.example.util.ArtistNormalizer.normalizeTrackMetadata(
            rawTitle = "MARWAN PABLO X ABYUSIF - KARMA (Official Video)",
            rawArtist = "Red Bull Sika - ريد بُل سيكا"
        )
        assertEquals("Marwan Pablo", redBull.displayArtist)
        assertFalse(redBull.displayArtist.contains("Red Bull", ignoreCase = true))

        val colors = com.example.util.ArtistNormalizer.normalizeTrackMetadata(
            rawTitle = "TUL8TE - Garee2a Awy | A COLORS SHOW",
            rawArtist = "COLORS"
        )
        assertEquals("TUL8TE", colors.displayArtist)
        assertEquals("Garee2a Awy", colors.cleanTitle)

        assertTrue(com.example.util.ArtistNormalizer.areSameArtist("Karim Osama | كريم أسامة", "كريم اسامه"))
        assertTrue(com.example.util.ArtistNormalizer.areSameArtist("Karim Osama X @ELWaili", "Karim Osama"))

        assertEquals(
            com.example.util.ArtistNormalizer.normalizeArabic("أحمد سعد"),
            com.example.util.ArtistNormalizer.normalizeArabic("احمد سعد")
        )
        assertEquals(
            com.example.util.ArtistNormalizer.normalizeArabic("موسى"),
            com.example.util.ArtistNormalizer.normalizeArabic("موسي")
        )
    }

    @Test
    fun aiVibeService_parsesYouTubeDiscoveryJsonSafely() {
        val rawJson = """
            {
              "playlistTitleAr": "سهرة راب مصري",
              "playlistTitleEn": "Egyptian Rap Night",
              "vibeDescriptionAr": "تشكيلة حماسية للقيادة بالليل.",
              "vibeDescriptionEn": "High-energy Egyptian rap for late night drives.",
              "accentColor": "#EC4899",
              "recommendations": [
                { "title": "Mabda2", "artist": "Marwan Pablo", "searchQuery": "Marwan Pablo Mabda2 official audio" },
                { "title": "El Bakht", "artist": "Wegz", "searchQuery": "Wegz El Bakht official audio" }
              ]
            }
        """.trimIndent()

        val parsed = com.example.ai.AiVibeService.parseYouTubeVibeJson(rawJson)
        assertEquals("سهرة راب مصري", parsed.playlistTitleAr)
        assertEquals("Egyptian Rap Night", parsed.playlistTitleEn)
        assertEquals("#EC4899", parsed.accentColorHex)
        assertEquals(2, parsed.recommendations.size)
        assertEquals("Mabda2", parsed.recommendations[0].title)
        assertEquals("Marwan Pablo", parsed.recommendations[0].artist)
        assertTrue(parsed.recommendations[1].searchQuery.contains("Wegz"))
    }

    @Test
    fun audioFxController_clampsReverbIntensityAndAuxSendLevel() {
        assertEquals(0f, com.example.player.AudioFxController.clampReverbIntensity(-0.5f), 0.001f)
        assertEquals(1f, com.example.player.AudioFxController.clampReverbIntensity(2.5f), 0.001f)
        assertEquals(0.45f, com.example.player.AudioFxController.clampReverbIntensity(0.45f), 0.001f)

        val quietSend = com.example.player.AudioFxController.computeAuxSendLevel(0f)
        val midSend = com.example.player.AudioFxController.computeAuxSendLevel(0.5f)
        val maxSend = com.example.player.AudioFxController.computeAuxSendLevel(1f)
        assertEquals(0f, quietSend, 0.001f)
        assertTrue(midSend in 0.25f..0.75f)
        assertTrue(maxSend <= 0.85f && maxSend > midSend)
    }

    @Test
    fun scoreCandidateTrack_matchesBilingualYoutubeTitlesAndWordBoundaries() {
        val freeScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Free",
            uploaderName = "Marwan Pablo",
            durationMs = 178_000L,
            expectedTitle = "FREE | مروان بابلو و مولوتوف - فري",
            expectedArtist = "MARWAN PABLO",
            expectedDurationMs = 180_000L
        )
        assertTrue("Bilingual pipe title FREE must match (score=$freeScore)", freeScore >= 50)

        val karmaScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "KARMA",
            uploaderName = "ABYUSIF",
            durationMs = 201_000L,
            expectedTitle = "ABYUSIF x MARWAN PABLO - KARMA",
            expectedArtist = "Red Bull Sika",
            expectedDurationMs = 205_000L
        )
        assertTrue("Compound collab title KARMA must match (score=$karmaScore)", karmaScore >= 50)

        val aliveScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Stay Alive",
            uploaderName = "Official Artist",
            durationMs = 195_000L,
            expectedTitle = "Stay Alive",
            expectedArtist = "Official Artist",
            expectedDurationMs = 195_000L
        )
        assertTrue("Word 'Alive' must NOT trigger 'live' remix filter (score=$aliveScore)", aliveScore >= 50)

        val freeRemixScore = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "FREE (Slowed + Reverb Remix)",
            uploaderName = "DJ Random",
            durationMs = 180_000L,
            expectedTitle = "FREE | مروان بابلو و مولوتوف - فري",
            expectedArtist = "MARWAN PABLO",
            expectedDurationMs = 180_000L
        )
        assertTrue("Remix must still be strictly rejected (score=$freeRemixScore)", freeRemixScore < 0)
    }

    @Test
    fun scoreCandidateTrack_toleratesMusicVideoIntroAndSafeUploaderNames() {
        // Official MV often has a ~40s cinematic intro compared to studio audio on SoundCloud
        val mvIntroMatch = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Masr7ya",
            uploaderName = "Cairo House",
            durationMs = 195_000L,
            expectedTitle = "Masr7ya | مروان بابلو - مسرحية",
            expectedArtist = "MARWAN PABLO",
            expectedDurationMs = 235_000L
        )
        assertTrue(
            "40s MV-vs-studio duration diff & 'Cairo House' uploader must be accepted (score=$mvIntroMatch)",
            mvIntroMatch >= 30
        )

        // Title containing 'House' or 'Remix' must still be rejected when unrequested
        val houseMixTitle = SoundCloudStreamResolver.scoreCandidateTrack(
            trackTitle = "Marwan Pablo - Masr7ya (House Edit)",
            uploaderName = "Random Channel",
            durationMs = 195_000L,
            expectedTitle = "Masr7ya | مروان بابلو - مسرحية",
            expectedArtist = "MARWAN PABLO",
            expectedDurationMs = 195_000L
        )
        assertTrue("Unrequested 'House Edit' in title must be rejected (score=$houseMixTitle)", houseMixTitle < 0)
    }

    @Test
    fun audioContainerRemuxer_detectsFragmentedTsAdtsAndVideoContainersAccurately() {
        val tempDir = kotlin.io.path.createTempDirectory("tunify_remux_test").toFile()
        try {
            fun makeTempFile(name: String, prefixBytes: ByteArray, totalSize: Int = 20_000): java.io.File {
                val f = java.io.File(tempDir, name)
                val data = ByteArray(totalSize)
                prefixBytes.copyInto(data)
                f.writeBytes(data)
                return f
            }

            // 1. MPEG-TS (0x47 at 0 and 188) -> needs remux
            val tsBytes = ByteArray(400).apply {
                this[0] = 0x47
                this[188] = 0x47
            }
            assertTrue(com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(makeTempFile("test.ts", tsBytes)))

            // 2. Raw ADTS AAC (0xFF 0xF1) -> needs remux
            val adtsBytes = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte())
            assertTrue(com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(makeTempFile("test.aac", adtsBytes)))

            // 3. Fragmented MP4 (`ftyp` + `moof`) -> needs remux
            val fmp4Header = "0000ftypmp42....moof....".toByteArray(Charsets.ISO_8859_1)
            assertTrue(com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(makeTempFile("frag.m4a", fmp4Header)))

            // 4. Clean single-moov M4A (`ftyp` + `moov` + `soun`) -> does NOT need remux
            val cleanM4aHeader = "0000ftypM4A ....moov....soun....".toByteArray(Charsets.ISO_8859_1)
            assertFalse(com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(makeTempFile("clean.m4a", cleanM4aHeader)))

            // 5. Clean MP3 (`ID3`) -> does NOT need remux
            val mp3Header = "ID3\u0003\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
            assertFalse(com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(makeTempFile("clean.mp3", mp3Header)))

            // 6. Offset ID3 header (leading zero-padded MP3) -> detectAudioExtension still finds mp3
            val paddedMp3 = ByteArray(128).apply {
                this[32] = 'I'.code.toByte()
                this[33] = 'D'.code.toByte()
                this[34] = '3'.code.toByte()
            }
            assertEquals("mp3", com.example.cache.StreamAudioCacheManager.detectAudioExtension(paddedMp3))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun widgetStateBridge_persistsAndRestoresPlaybackSnapshotAcrossReloads() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.example.widget.WidgetStateBridge.clearState(context)

        val emptySnap = com.example.widget.WidgetStateBridge.loadSnapshot(context)
        assertEquals(null, emptySnap.song)
        assertFalse(emptySnap.isPlaying)

        val song = com.example.model.Song(
            id = 42L,
            title = "Free",
            artist = "Marwan Pablo",
            album = "Tunify",
            durationMs = 195_000L,
            localUri = "/storage/emulated/0/Music/Tunify/free.mp3",
            coverUri = "https://example.com/cover.jpg"
        )
        com.example.widget.WidgetStateBridge.saveState(context, song, true)
        val loaded = com.example.widget.WidgetStateBridge.loadSnapshot(context)
        assertEquals("Free", loaded.song?.title)
        assertEquals("Marwan Pablo", loaded.song?.artist)
        assertTrue(loaded.isPlaying)

        com.example.widget.WidgetStateBridge.updatePlayingOnly(context, false)
        val paused = com.example.widget.WidgetStateBridge.loadSnapshot(context)
        assertEquals("Free", paused.song?.title)
        assertFalse(paused.isPlaying)

        val viewsAr = com.example.widget.TunifyMusicWidgetProvider.buildPopulatedRemoteViews(
            context = context,
            song = paused.song,
            isPlaying = false,
            isArabic = true,
            albumBitmap = null
        )
        assertTrue(viewsAr.layoutId == R.layout.widget_music_player)

        com.example.widget.WidgetStateBridge.clearState(context)
        assertEquals(null, com.example.widget.WidgetStateBridge.loadSnapshot(context).song)
    }

    @Test
    fun wrappedStoryHelper_handlesEmptyAndPopulatedHeroArtworkSafely() {
        val emptyStats = com.example.service.ListeningStatsSnapshot()
        assertEquals(null, com.example.ui.components.WrappedStoryHelper.resolveHeroCoverUri(emptyStats))
        assertEquals("0 ث", com.example.ui.components.WrappedStoryHelper.formatListeningTime(0L, isArabic = true))
        assertEquals("0s", com.example.ui.components.WrappedStoryHelper.formatListeningTime(-10L, isArabic = false))
        assertEquals(0, com.example.ui.components.WrappedStoryHelper.prevSlideIndex(0))
        assertEquals(4, com.example.ui.components.WrappedStoryHelper.nextSlideIndex(4, totalSlides = 5))

        val populatedStats = com.example.service.ListeningStatsSnapshot(
            totalListeningSeconds = 5400L,
            totalPlays = 18,
            currentStreakDays = 4,
            topTracks = listOf(
                com.example.service.TrackStatEntry(
                    trackKey = "k1",
                    songId = 10L,
                    title = "Garee2a Awy",
                    artistDisplay = "TUL8TE",
                    canonicalArtistId = "tul8te",
                    coverUri = "https://example.com/top1.jpg",
                    plays = 12,
                    listeningSeconds = 2400L
                )
            )
        )
        assertEquals(
            "https://example.com/top1.jpg",
            com.example.ui.components.WrappedStoryHelper.resolveHeroCoverUri(populatedStats)
        )
        assertEquals("1س 30د", com.example.ui.components.WrappedStoryHelper.formatListeningTime(5400L, isArabic = true))
        assertEquals("1h 30m", com.example.ui.components.WrappedStoryHelper.formatListeningTime(5400L, isArabic = false))
    }
}
