package com.example.ai

import android.util.Log
import com.example.download.YouTubeSearchEngine
import com.example.model.MusicResultType
import com.example.model.Song
import com.example.model.YouTubeSearchResult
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

enum class AiVibeSourceMode {
    YOUTUBE_DISCOVERY,
    MY_LIBRARY
}

data class AiSongRecommendation(
    val title: String,
    val artist: String,
    val searchQuery: String
)

data class AiVibeMixResult(
    val playlistTitleAr: String,
    val playlistTitleEn: String,
    val vibeDescriptionAr: String,
    val vibeDescriptionEn: String,
    val accentColorHex: String,
    val matchedTrackIds: List<Long>,
    val matchedSongs: List<Song>,
    val isOfflineFallback: Boolean = false,
    val sourceMode: AiVibeSourceMode = AiVibeSourceMode.MY_LIBRARY,
    val youtubeTracks: List<YouTubeSearchResult> = emptyList()
)

sealed interface AiVibeUiState {
    data object Idle : AiVibeUiState
    data object Loading : AiVibeUiState
    data class Success(val mix: AiVibeMixResult) : AiVibeUiState
    data class Error(val message: String) : AiVibeUiState
}

/**
 * Gemini-powered AI Vibe Search & Iconic Lyric Suggestion service backed by Firebase AI Logic.
 * Uses Structured JSON Output (Schema.obj) with safe offline/rate-limit fallbacks.
 */
object AiVibeService {
    private const val TAG = "AiVibeService"
    private const val MODEL_NAME = "gemini-3.8-flash"

    private val vibeResponseSchema = Schema.obj(
        properties = mapOf(
            "playlistTitleAr" to Schema.string(description = "Creative short Arabic title for this mood playlist"),
            "playlistTitleEn" to Schema.string(description = "Creative short English title for this mood playlist"),
            "vibeDescriptionAr" to Schema.string(description = "One short expressive Arabic sentence describing the vibe"),
            "vibeDescriptionEn" to Schema.string(description = "One short expressive English sentence describing the vibe"),
            "accentColor" to Schema.string(description = "Vibrant hex color matching the mood, e.g. #8B5CF6"),
            "matchedTrackIds" to Schema.array(
                items = Schema.string(description = "Exact track ID string from the provided library list"),
                description = "Ordered list of track IDs from the user's library that best match the requested mood"
            )
        )
    )

    private val vibeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = vibeResponseSchema
                temperature = 0.7f
            }
        )
    }

    private val youtubeVibeResponseSchema = Schema.obj(
        properties = mapOf(
            "playlistTitleAr" to Schema.string(description = "Creative short Arabic title for this mood playlist"),
            "playlistTitleEn" to Schema.string(description = "Creative short English title for this mood playlist"),
            "vibeDescriptionAr" to Schema.string(description = "One short expressive Arabic sentence describing the vibe"),
            "vibeDescriptionEn" to Schema.string(description = "One short expressive English sentence describing the vibe"),
            "accentColor" to Schema.string(description = "Vibrant hex color matching the mood, e.g. #8B5CF6"),
            "recommendations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Exact song title"),
                        "artist" to Schema.string(description = "Primary artist name"),
                        "searchQuery" to Schema.string(description = "Clean YouTube search query like 'Artist - Song Title official audio'")
                    )
                ),
                description = "8 to 12 real songs from Egyptian, Arabic, or global music that perfectly match the vibe"
            )
        )
    )

    private val youtubeVibeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = youtubeVibeResponseSchema
                temperature = 0.8f
            }
        )
    }

    private val lyricLineModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.8f
            }
        )
    }

    /**
     * Discovers real playable YouTube tracks matching ANY free-form mood or vibe via Gemini + YouTubeSearchEngine.
     */
    suspend fun generateYouTubeVibeMix(
        vibeQuery: String,
        youTubeSearchEngine: YouTubeSearchEngine
    ): Result<AiVibeMixResult> = withContext(Dispatchers.IO) {
        val cleanQuery = vibeQuery.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty vibe query"))
        }

        val prompt = """
            You are Tunify's expert Arabic & International music discovery DJ.
            The user wants a curated YouTube playlist for this mood/scenario: "$cleanQuery"

            Instructions:
            1. Recommend 10 REAL, well-known, iconic songs that genuinely match the mood, energy, language, and atmosphere of "$cleanQuery".
            2. If the query is in Arabic or asks for Arabic/Egyptian/Gulf/Levantine/Shaabi/Mahraganat/Arabic Rap/Tarab vibes, prioritize authentic Arabic & Egyptian artists (e.g., Marwan Pablo, Wegz, Lege-Cy, Amr Diab, Cairokee, El Waili, Karim Osama, TUL8TE, Saint Levant, Fairuz, George Wassouf, Sherine, etc.) matching the exact requested mood.
            3. If the query is in English or requests Western/global genres, recommend real matching international tracks.
            4. For each recommendation, provide:
               - title: exact song title
               - artist: exact primary artist name
               - searchQuery: concise YouTube search query ("Artist - Song Title") that finds the original official studio track (no remixes or slowed versions unless requested).
            5. Return a vivid dark-theme-friendly hex accentColor (e.g. #8B5CF6, #F43F5E, #06B6D4, #F59E0B, #10B981).
            6. Write catchy, natural titles & 1-sentence descriptions in BOTH Arabic and English.
        """.trimIndent()

        var parsedMeta: ParsedYouTubeVibe? = null
        var usedFallback = false

        try {
            val response = withTimeout(45_000L) {
                youtubeVibeModel.generateContent(prompt)
            }
            val rawJson = response.text?.trim()
                ?: throw IllegalStateException("Empty Gemini response")
            parsedMeta = parseYouTubeVibeJson(rawJson)
        } catch (ce: CancellationException) {
            throw ce
        } catch (te: TimeoutCancellationException) {
            Log.e(TAG, "Gemini YouTube vibe search timed out", te)
            usedFallback = true
        } catch (e: Exception) {
            Log.e(TAG, "Gemini YouTube vibe search failed, falling back to direct YouTube discovery", e)
            usedFallback = true
        }

        val effectiveMeta = parsedMeta ?: buildFallbackYouTubeVibeMeta(cleanQuery)
        val recommendations = effectiveMeta.recommendations.take(12)

        val resolvedTracks = coroutineScope {
            if (recommendations.isNotEmpty()) {
                recommendations.map { rec ->
                    async {
                        val q = rec.searchQuery.ifBlank { "${rec.artist} ${rec.title}".trim() }
                        youTubeSearchEngine.search(q, MusicResultType.SONGS)
                            .getOrNull()
                            ?.firstOrNull()
                    }
                }.awaitAll()
                    .filterNotNull()
                    .distinctBy { it.id.ifBlank { it.url } }
            } else {
                emptyList()
            }
        }.let { initial ->
            if (initial.size >= 4) {
                initial
            } else {
                // Supplement with direct YouTube search on the vibe query itself so user always gets rich results
                val extra = youTubeSearchEngine.search(cleanQuery, MusicResultType.SONGS)
                    .getOrDefault(emptyList())
                (initial + extra).distinctBy { it.id.ifBlank { it.url } }.take(12)
            }
        }

        if (resolvedTracks.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Could not find matching YouTube songs right now. Please check your internet connection.")
            )
        }

        Result.success(
            AiVibeMixResult(
                playlistTitleAr = effectiveMeta.playlistTitleAr,
                playlistTitleEn = effectiveMeta.playlistTitleEn,
                vibeDescriptionAr = effectiveMeta.vibeDescriptionAr,
                vibeDescriptionEn = effectiveMeta.vibeDescriptionEn,
                accentColorHex = effectiveMeta.accentColorHex,
                matchedTrackIds = emptyList(),
                matchedSongs = emptyList(),
                isOfflineFallback = usedFallback,
                sourceMode = AiVibeSourceMode.YOUTUBE_DISCOVERY,
                youtubeTracks = resolvedTracks
            )
        )
    }

    data class ParsedYouTubeVibe(
        val playlistTitleAr: String,
        val playlistTitleEn: String,
        val vibeDescriptionAr: String,
        val vibeDescriptionEn: String,
        val accentColorHex: String,
        val recommendations: List<AiSongRecommendation>
    )

    fun parseYouTubeVibeJson(jsonString: String): ParsedYouTubeVibe {
        val json = JSONObject(jsonString)
        val titleAr = json.optString("playlistTitleAr").ifBlank { "اكتشاف مزاجك" }
        val titleEn = json.optString("playlistTitleEn").ifBlank { "AI Vibe Discovery" }
        val descAr = json.optString("vibeDescriptionAr").ifBlank { "أغاني مختارة خصيصاً لمزاجك الآن من يوتيوب." }
        val descEn = json.optString("vibeDescriptionEn").ifBlank { "Fresh YouTube tracks curated specifically for your mood." }
        val accentHex = normalizeHexColor(json.optString("accentColor", "#8B5CF6"))

        val recsArray = json.optJSONArray("recommendations") ?: json.optJSONArray("songs")
        val recs = mutableListOf<AiSongRecommendation>()
        if (recsArray != null) {
            for (i in 0 until recsArray.length()) {
                val obj = recsArray.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                val artist = obj.optString("artist").trim()
                val searchQuery = obj.optString("searchQuery").trim()
                    .ifBlank { listOf(artist, title).filter { it.isNotBlank() }.joinToString(" - ") }
                if (searchQuery.isNotBlank()) {
                    recs.add(AiSongRecommendation(title = title, artist = artist, searchQuery = searchQuery))
                }
            }
        }

        return ParsedYouTubeVibe(
            playlistTitleAr = titleAr,
            playlistTitleEn = titleEn,
            vibeDescriptionAr = descAr,
            vibeDescriptionEn = descEn,
            accentColorHex = accentHex,
            recommendations = recs
        )
    }

    private fun buildFallbackYouTubeVibeMeta(query: String): ParsedYouTubeVibe {
        val lower = query.lowercase()
        val (titleAr, titleEn, descAr, descEn, hex) = when {
            lower.contains("سهر") || lower.contains("روقان") || lower.contains("ليل") || lower.contains("chill") || lower.contains("night") ->
                Tuple5(
                    "سهر وروقان الليل",
                    "Late Night Chill",
                    "أغاني هادئة ومزاج رايق لجلسات آخر الليل.",
                    "Smooth, laid-back tracks curated for late-night drives and chill sessions.",
                    "#6366F1"
                )
            lower.contains("حماس") || lower.contains("طاقة") || lower.contains("جيم") || lower.contains("راب") || lower.contains("hype") || lower.contains("energy") || lower.contains("rap") ->
                Tuple5(
                    "طاقة وحماس عالي",
                    "High Energy Hype",
                    "تراكات قوية تشعل الأجواء وترفع طاقتك فوراً.",
                    "Hard-hitting tracks packed with momentum to keep your energy peaking.",
                    "#F43F5E"
                )
            lower.contains("طرب") || lower.contains("كلاسيك") || lower.contains("soul") || lower.contains("classic") ->
                Tuple5(
                    "طرب ومزاج أصيل",
                    "Classic Soul & Tarab",
                    "أغاني طرب أصيلة لإحساس عميق ومزاج عالي.",
                    "Timeless vocals and soulful melodies crafted for pure listening pleasure.",
                    "#F59E0B"
                )
            lower.contains("تركيز") || lower.contains("مذاكرة") || lower.contains("focus") || lower.contains("study") ->
                Tuple5(
                    "جلسة تركيز عميق",
                    "Deep Focus Flow",
                    "موسيقى هادئة ومتوازنة تساعدك على الإنجاز والتركيز.",
                    "Balanced atmospheric tracks designed to keep you locked in the zone.",
                    "#06B6D4"
                )
            else ->
                Tuple5(
                    "اكتشاف: ${query.take(24)}",
                    "Discover: ${query.take(24)}",
                    "مختارات يوتيوب متجددة تناسب \"$query\".",
                    "Fresh YouTube picks tailored to \"$query\".",
                    "#8B5CF6"
                )
        }
        val fallbackQueries = when {
            lower.contains("سهر") || lower.contains("روقان") || lower.contains("ليل") || lower.contains("chill") ->
                listOf("Lege-Cy", "Cairokee", "TUL8TE", "The Weeknd", "Saint Levant", "Amr Diab")
            lower.contains("حماس") || lower.contains("طاقة") || lower.contains("جيم") || lower.contains("راب") || lower.contains("rap") ->
                listOf("Marwan Pablo", "Wegz", "Abyusif", "Marwan Moussa", "Arsenik", "Karim Osama")
            lower.contains("طرب") || lower.contains("كلاسيك") || lower.contains("soul") ->
                listOf("George Wassouf", "Sherine", "Amr Diab", "Fairuz", "Wael Jassar", "Assala")
            lower.contains("تركيز") || lower.contains("مذاكرة") || lower.contains("focus") ->
                listOf("lofi hip hop instrumental", "ambient study music", "chill piano beats", "El Waili instrumental")
            else -> listOf("$query official audio", "$query أغنية")
        }
        return ParsedYouTubeVibe(
            playlistTitleAr = titleAr,
            playlistTitleEn = titleEn,
            vibeDescriptionAr = descAr,
            vibeDescriptionEn = descEn,
            accentColorHex = hex,
            recommendations = fallbackQueries.map { q ->
                AiSongRecommendation(title = q, artist = "", searchQuery = q)
            }
        )
    }

    /**
     * Generates a curated mood playlist from the user's library using Gemini Structured JSON Output.
     * Falls back cleanly to intelligent local mood matching if Gemini is offline or rate-limited.
     */
    suspend fun generateVibeMix(
        vibeQuery: String,
        librarySongs: List<Song>
    ): Result<AiVibeMixResult> = withContext(Dispatchers.IO) {
        val cleanQuery = vibeQuery.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty vibe query"))
        }
        if (librarySongs.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Library is empty"))
        }

        // Send a compact metadata list (cap to 120 tracks to keep latency crisp and prompt compact)
        val candidatePool = librarySongs.take(120)
        val catalogLines = candidatePool.joinToString("\n") { song ->
            val albumPart = song.album.takeIf { it.isNotBlank() && !it.equals("Unknown Album", true) } ?: ""
            val favTag = if (song.isFavorite) " [favorite]" else ""
            "${song.id} | ${song.title.take(64)} | ${song.artist.take(40)}${if (albumPart.isNotBlank()) " | ${albumPart.take(32)}" else ""}$favTag"
        }

        val prompt = """
            You are Tunify's music curator DJ.
            The user wants a mood mix for this vibe/scenario: "$cleanQuery"

            Here is the user's music library (format: id | title | artist | album):
            $catalogLines

            Instructions:
            1. Pick between 4 and 15 track IDs from the library above that best fit the mood, energy, language, and atmosphere of "$cleanQuery".
            2. Order them thoughtfully for a great listening flow.
            3. ONLY return IDs that exist verbatim in the list above.
            4. Return a vivid, dark-theme-friendly vibrant hex accentColor (e.g. #8B5CF6, #F43F5E, #06B6D4, #F59E0B, #10B981).
            5. Write catchy, natural titles & 1-sentence descriptions in BOTH Arabic and English.
        """.trimIndent()

        try {
            val response = withTimeout(45_000L) {
                vibeModel.generateContent(prompt)
            }
            val rawJson = response.text?.trim()
                ?: throw IllegalStateException("Empty Gemini response")

            val parsed = parseVibeJson(rawJson, librarySongs)
            if (parsed.matchedSongs.isNotEmpty()) {
                return@withContext Result.success(parsed)
            }
            // If Gemini returned zero valid IDs from library, merge its creative title/theme with local fallback picks
            val fallbackSongs = selectLocalFallbackSongs(cleanQuery, librarySongs)
            Result.success(
                parsed.copy(
                    matchedTrackIds = fallbackSongs.map { it.id },
                    matchedSongs = fallbackSongs
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (te: TimeoutCancellationException) {
            Log.e(TAG, "Gemini vibe search timed out", te)
            Result.success(buildLocalFallbackMix(cleanQuery, librarySongs))
        } catch (e: Exception) {
            Log.e(TAG, "Gemini vibe search failed, using smart local fallback", e)
            Result.success(buildLocalFallbackMix(cleanQuery, librarySongs))
        }
    }

    /**
     * Uses Gemini to suggest 1-2 iconic or poetic vibe lines for a song when creating a Share Lyric Card.
     */
    suspend fun suggestIconicLyricLine(
        songTitle: String,
        artist: String,
        preferArabic: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val langInstruction = if (preferArabic) {
            "Respond in Arabic if the song/artist is Arabic, otherwise respond in the song's original language."
        } else {
            "Respond in the song's original language (Arabic if Arabic artist/title, English otherwise)."
        }

        val prompt = """
            Suggest ONE short, iconic, emotionally resonant 1-to-2 line lyric quote or poetic vibe line (max 110 characters) suitable for an Instagram Story card for the song:
            Title: "$songTitle"
            Artist: "$artist"

            Rules:
            - $langInstruction
            - Output ONLY the 1-2 lines of text. No quotes around it, no explanation, no artist credit, no hashtags.
        """.trimIndent()

        try {
            val response = withTimeout(30_000L) {
                lyricLineModel.generateContent(prompt)
            }
            val line = response.text
                ?.trim()
                ?.removeSurrounding("\"")
                ?.removeSurrounding("«", "»")
                ?.trim()
            if (!line.isNullOrBlank()) {
                Result.success(line)
            } else {
                Result.failure(IllegalStateException("Empty AI suggestion"))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Failed to suggest iconic lyric line", e)
            Result.failure(e)
        }
    }

    /**
     * Parses Gemini's structured JSON response into an [AiVibeMixResult] with validated library matches.
     */
    fun parseVibeJson(jsonString: String, librarySongs: List<Song>): AiVibeMixResult {
        val json = JSONObject(jsonString)
        val titleAr = json.optString("playlistTitleAr").ifBlank { "ميكس مزاجك" }
        val titleEn = json.optString("playlistTitleEn").ifBlank { "Your Vibe Mix" }
        val descAr = json.optString("vibeDescriptionAr").ifBlank { "توليفة مختارة خصيصاً لمزاجك الآن." }
        val descEn = json.optString("vibeDescriptionEn").ifBlank { "A curated mix tailored to your current mood." }
        val accentHex = normalizeHexColor(json.optString("accentColor", "#8B5CF6"))

        val idsArray = json.optJSONArray("matchedTrackIds")
        val requestedIds = mutableListOf<Long>()
        if (idsArray != null) {
            for (i in 0 until idsArray.length()) {
                val raw = idsArray.optString(i).trim()
                raw.toLongOrNull()?.let { requestedIds.add(it) }
            }
        }

        val songById = librarySongs.associateBy { it.id }
        val matchedSongs = requestedIds.distinct().mapNotNull { songById[it] }

        return AiVibeMixResult(
            playlistTitleAr = titleAr,
            playlistTitleEn = titleEn,
            vibeDescriptionAr = descAr,
            vibeDescriptionEn = descEn,
            accentColorHex = accentHex,
            matchedTrackIds = matchedSongs.map { it.id },
            matchedSongs = matchedSongs,
            isOfflineFallback = false
        )
    }

    fun normalizeHexColor(raw: String): String {
        val cleaned = raw.trim().removePrefix("#")
        return if (cleaned.matches(Regex("^[0-9A-Fa-f]{6}$"))) {
            "#$cleaned"
        } else {
            "#8B5CF6"
        }
    }

    fun buildLocalFallbackMix(query: String, librarySongs: List<Song>): AiVibeMixResult {
        val lower = query.lowercase()
        val matched = selectLocalFallbackSongs(query, librarySongs)

        val (titleAr, titleEn, descAr, descEn, hex) = when {
            lower.contains("سهر") || lower.contains("روقان") || lower.contains("ليل") || lower.contains("chill") || lower.contains("night") ->
                Tuple5(
                    "سهر وروقان الليل",
                    "Late Night Chill",
                    "أجواء هادئة وموسيقى ناعمة لمزاج آخر الليل.",
                    "Smooth, laid-back tracks curated for late-night drives and chill sessions.",
                    "#6366F1"
                )
            lower.contains("حماس") || lower.contains("طاقة") || lower.contains("جيم") || lower.contains("راب") || lower.contains("hype") || lower.contains("energy") || lower.contains("rap") ->
                Tuple5(
                    "طاقة وحماس عالي",
                    "High Energy Hype",
                    "إيقاعات قوية تشعل الأجواء وترفع طاقتك فوراً.",
                    "Hard-hitting tracks packed with momentum to keep your energy peaking.",
                    "#F43F5E"
                )
            lower.contains("طرب") || lower.contains("كلاسيك") || lower.contains("soul") || lower.contains("classic") ->
                Tuple5(
                    "طرب ومزاج أصيل",
                    "Classic Soul & Tarab",
                    "مختارات أصيلة لإحساس عميق ومزاج رايق.",
                    "Timeless vocals and soulful melodies crafted for pure listening pleasure.",
                    "#F59E0B"
                )
            lower.contains("تركيز") || lower.contains("مذاكرة") || lower.contains("focus") || lower.contains("study") ->
                Tuple5(
                    "جلسة تركيز عميق",
                    "Deep Focus Flow",
                    "موسيقى متوازنة تساعدك على الإنجاز والتركيز.",
                    "Balanced atmospheric tracks designed to keep you locked in the zone.",
                    "#06B6D4"
                )
            else ->
                Tuple5(
                    "ميكس: ${query.take(24)}",
                    "Vibe: ${query.take(24)}",
                    "توليفة ذكية مختارة من مكتبتك تناسب \"$query\".",
                    "A smart selection from your library matched to \"$query\".",
                    "#8B5CF6"
                )
        }

        return AiVibeMixResult(
            playlistTitleAr = titleAr,
            playlistTitleEn = titleEn,
            vibeDescriptionAr = descAr,
            vibeDescriptionEn = descEn,
            accentColorHex = hex,
            matchedTrackIds = matched.map { it.id },
            matchedSongs = matched,
            isOfflineFallback = true
        )
    }

    private fun selectLocalFallbackSongs(query: String, librarySongs: List<Song>): List<Song> {
        val tokens = query.lowercase()
            .split(Regex("[\\s,/|]+"))
            .filter { it.length >= 2 }

        val scored = librarySongs.map { song ->
            val hay = "${song.title} ${song.artist} ${song.album}".lowercase()
            var score = 0
            for (t in tokens) {
                if (hay.contains(t)) score += 10
            }
            if (song.isFavorite) score += 3
            if (song.playCount > 0) score += (song.playCount.coerceAtMost(5))
            song to score
        }

        val directMatches = scored.filter { it.second >= 10 }.sortedByDescending { it.second }.map { it.first }
        if (directMatches.size >= 4) return directMatches.take(12)

        val remaining = scored
            .sortedByDescending { it.second }
            .map { it.first }
            .filter { it !in directMatches }
            .shuffled()

        return (directMatches + remaining).take(10)
    }

    private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
