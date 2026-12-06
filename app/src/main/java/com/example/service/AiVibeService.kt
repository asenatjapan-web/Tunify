package com.example.service

import android.util.Log
import com.example.download.YouTubeSearchEngine
import com.example.model.MusicResultType
import com.example.model.Song
import com.example.model.YouTubeSearchResult
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class AiVibeRecommendedTrack(
    val title: String,
    val artist: String,
    val searchQuery: String
)

data class AiVibePlaylistResult(
    val playlistTitleAr: String,
    val playlistTitleEn: String,
    val vibeDescriptionAr: String,
    val vibeDescriptionEn: String,
    val accentColorHex: String,
    val resolvedYouTubeTracks: List<YouTubeSearchResult> = emptyList(),
    val matchedLibrarySongs: List<Song> = emptyList()
)

enum class VibeSourceMode {
    YOUTUBE_DISCOVERY,
    MY_LIBRARY
}

/**
 * AI Vibe Search & Lyric Quote Engine backed by Firebase AI Logic (gemini-3.8-flash).
 * - Uses structured JSON Schema (Schema.obj) for guaranteed valid JSON output.
 * - Resolves YouTube tracks in parallel via YouTubeSearchEngine so users can play or download immediately.
 * - Rethrows CancellationException and surfaces authentic errors.
 */
class AiVibeService(
    private val youTubeSearchEngine: YouTubeSearchEngine
) {
    private val vibeDiscoverySchema = Schema.obj(
        properties = mapOf(
            "playlistTitleAr" to Schema.string("Short poetic Arabic playlist title matching the mood"),
            "playlistTitleEn" to Schema.string("Short punchy English playlist title matching the mood"),
            "vibeDescriptionAr" to Schema.string("1 sentence Arabic description of the mood"),
            "vibeDescriptionEn" to Schema.string("1 sentence English description of the mood"),
            "accentColor" to Schema.string("Hex color string like #8B5CF6 matching the vibe"),
            "tracks" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string("Real song title"),
                        "artist" to Schema.string("Real primary artist name"),
                        "searchQuery" to Schema.string("Best concise YouTube search query for the official song audio")
                    )
                ),
                description = "8 to 10 real, well-known songs matching the user's exact vibe"
            )
        )
    )

    private val libraryMatchSchema = Schema.obj(
        properties = mapOf(
            "playlistTitleAr" to Schema.string("Short Arabic playlist title"),
            "playlistTitleEn" to Schema.string("Short English playlist title"),
            "vibeDescriptionAr" to Schema.string("1 sentence Arabic description"),
            "vibeDescriptionEn" to Schema.string("1 sentence English description"),
            "accentColor" to Schema.string("Hex color string like #8B5CF6"),
            "selectedIndices" to Schema.array(
                items = Schema.integer("0-based index from the provided library list"),
                description = "Up to 12 indices of the best-matching songs ordered by vibe fit"
            )
        )
    )

    private val lyricSuggestSchema = Schema.obj(
        properties = mapOf(
            "lines" to Schema.array(
                items = Schema.string("One lyric line"),
                description = "2 to 3 iconic, emotional, or memorable lines fitting the song"
            )
        )
    )

    private val vibeDiscoveryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = vibeDiscoverySchema
            }
        )
    }

    private val libraryMatchModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = libraryMatchSchema
            }
        )
    }

    private val lyricSuggestModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = lyricSuggestSchema
            }
        )
    }

    /**
     * Generates a curated YouTube Discovery vibe playlist using Gemini and resolves all
     * recommended tracks in parallel through YouTubeSearchEngine.
     */
    suspend fun discoverYouTubeVibe(
        vibeQuery: String,
        language: AppLanguage
    ): AiVibePlaylistResult = withContext(Dispatchers.IO) {
        val prompt = """
            You are Tunify's expert bilingual music curator specializing in Arabic, Egyptian rap/trap, classic tarab, and global music.
            The user wants a vibe playlist for: "$vibeQuery"
            Return 9 REAL, iconic, widely available songs from the wider music world (NOT fictional songs) that authentically match this mood and cultural context.
            If the query is in Arabic or mentions Arabic/Egyptian genres, prioritize authentic Arabic/Egyptian tracks unless international songs clearly fit.
            Ensure every searchQuery is clean and targets the official studio audio on YouTube (e.g. "Marwan Pablo Ghaba official audio").
        """.trimIndent()

        val response = try {
            withTimeout(45_000L) {
                vibeDiscoveryModel.generateContent(prompt)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI Vibe discovery timed out", e)
            throw Exception(
                if (language == AppLanguage.ARABIC) "انتهت مهلة البحث الذكي، يرجى المحاولة مرة أخرى."
                else "AI Vibe search timed out. Please try again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI Vibe discovery failed", e)
            throw Exception(e.localizedMessage ?: "AI Vibe discovery failed.")
        }

        val rawJson = response.text ?: throw IllegalStateException("Empty AI response.")
        val json = JSONObject(rawJson)
        val titleAr = json.optString("playlistTitleAr", vibeQuery).ifBlank { vibeQuery }
        val titleEn = json.optString("playlistTitleEn", vibeQuery).ifBlank { vibeQuery }
        val descAr = json.optString("vibeDescriptionAr", "")
        val descEn = json.optString("vibeDescriptionEn", "")
        val accent = json.optString("accentColor", "#8B5CF6").ifBlank { "#8B5CF6" }

        val recommended = mutableListOf<AiVibeRecommendedTrack>()
        val tracksArr = json.optJSONArray("tracks")
        if (tracksArr != null) {
            for (i in 0 until tracksArr.length()) {
                val obj = tracksArr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                val artist = obj.optString("artist").trim()
                val sq = obj.optString("searchQuery").trim().ifBlank { "$artist $title" }
                if (title.isNotBlank()) {
                    recommended.add(AiVibeRecommendedTrack(title, artist, sq))
                }
            }
        }

        // Resolve recommended songs in parallel through Tunify's verified original-track YouTubeSearchEngine
        val semaphore = Semaphore(4)
        val resolved = coroutineScope {
            recommended.take(10).map { rec ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val rawCandidates = youTubeSearchEngine.searchRawCandidates(rec.searchQuery, MusicResultType.SONGS)
                        val verified = com.example.util.SearchRanker.selectBestVerifiedCandidate(
                            candidates = rawCandidates,
                            expectedTitle = rec.title,
                            expectedArtist = rec.artist,
                            expectedDurationMs = 0L
                        )
                        val display = verified?.let {
                            com.example.util.SearchRanker.toDisplayResult(it, MusicResultType.SONGS)
                        } ?: youTubeSearchEngine.search(rec.searchQuery, MusicResultType.SONGS)
                            .getOrDefault(emptyList())
                            .firstOrNull()
                        if (display != null) {
                            display.copy(
                                artist = display.artist.ifBlank { rec.artist }
                            )
                        } else null
                    }
                }
            }.awaitAll().filterNotNull().distinctBy { it.id }
        }

        AiVibePlaylistResult(
            playlistTitleAr = titleAr,
            playlistTitleEn = titleEn,
            vibeDescriptionAr = descAr,
            vibeDescriptionEn = descEn,
            accentColorHex = accent,
            resolvedYouTubeTracks = resolved
        )
    }

    /**
     * Matches and orders the best-fitting tracks from the user's own Tunify library for the given vibe.
     */
    suspend fun matchLibraryVibe(
        vibeQuery: String,
        librarySongs: List<Song>,
        language: AppLanguage
    ): AiVibePlaylistResult = withContext(Dispatchers.IO) {
        if (librarySongs.isEmpty()) {
            return@withContext AiVibePlaylistResult(
                playlistTitleAr = vibeQuery,
                playlistTitleEn = vibeQuery,
                vibeDescriptionAr = "لا توجد أغانٍ في مكتبتك بعد.",
                vibeDescriptionEn = "No songs in your library yet.",
                accentColorHex = "#8B5CF6",
                matchedLibrarySongs = emptyList()
            )
        }

        val catalogSlice = librarySongs.take(80)
        val indexedList = catalogSlice.mapIndexed { idx, song ->
            "$idx: ${song.title} — ${song.artist}"
        }.joinToString("\n")

        val prompt = """
            The user wants songs from their personal music library matching the vibe: "$vibeQuery".
            Here are their songs (index: title — artist):
            $indexedList

            Pick the indices (up to 12) that best match this mood, ordered from strongest fit to weakest fit.
        """.trimIndent()

        val response = try {
            withTimeout(40_000L) {
                libraryMatchModel.generateContent(prompt)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI Library Vibe match timed out", e)
            throw Exception(
                if (language == AppLanguage.ARABIC) "انتهت مهلة تحليل مكتبتك، حاول مجدداً."
                else "Library vibe matching timed out. Please try again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI Library Vibe match failed", e)
            throw Exception(e.localizedMessage ?: "Library vibe matching failed.")
        }

        val rawJson = response.text ?: throw IllegalStateException("Empty AI response.")
        val json = JSONObject(rawJson)
        val indicesArr = json.optJSONArray("selectedIndices")
        val picked = mutableListOf<Song>()
        if (indicesArr != null) {
            for (i in 0 until indicesArr.length()) {
                val idx = indicesArr.optInt(i, -1)
                if (idx in catalogSlice.indices) {
                    picked.add(catalogSlice[idx])
                }
            }
        }

        AiVibePlaylistResult(
            playlistTitleAr = json.optString("playlistTitleAr", vibeQuery).ifBlank { vibeQuery },
            playlistTitleEn = json.optString("playlistTitleEn", vibeQuery).ifBlank { vibeQuery },
            vibeDescriptionAr = json.optString("vibeDescriptionAr", ""),
            vibeDescriptionEn = json.optString("vibeDescriptionEn", ""),
            accentColorHex = json.optString("accentColor", "#8B5CF6").ifBlank { "#8B5CF6" },
            matchedLibrarySongs = picked.distinctBy { it.id }
        )
    }

    /**
     * Suggests 2-3 iconic / emotionally fitting lines for a Share Lyric Card via Firebase AI Logic.
     */
    suspend fun suggestIconicLyricLines(
        songTitle: String,
        artistName: String,
        language: AppLanguage
    ): List<String> = withContext(Dispatchers.IO) {
        val prompt = """
            Suggest 2 to 3 short, iconic, shareable poetic lyric-card lines capturing the signature hook or mood of the song "$songTitle" by "$artistName".
            Match the song's original language (Arabic if it is an Arabic song, English if English).
            Keep each line concise (under 48 characters) so it looks crisp on a 9:16 Instagram Story Lyric Card.
        """.trimIndent()

        val response = try {
            withTimeout(30_000L) {
                lyricSuggestModel.generateContent(prompt)
            }
        } catch (e: TimeoutCancellationException) {
            throw Exception(
                if (language == AppLanguage.ARABIC) "انتهت مهلة الاقتراح الذكي."
                else "AI suggestion timed out."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI lyric suggestion failed", e)
            throw Exception(e.localizedMessage ?: "AI suggestion failed.")
        }

        val rawJson = response.text ?: throw IllegalStateException("Empty AI response.")
        val json = JSONObject(rawJson)
        val arr = json.optJSONArray("lines") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotBlank() } }.take(4)
    }

    companion object {
        private const val TAG = "AiVibeService"
        private const val MODEL_NAME = "gemini-3.8-flash"
    }
}
