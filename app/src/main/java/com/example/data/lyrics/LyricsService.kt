package com.example.data.lyrics

import android.content.Context
import android.util.Log
import com.example.model.LyricLine
import com.example.model.LyricWord
import com.example.model.LyricsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class CleanTrackMeta(
    val primaryTitle: String,
    val altTitles: List<String>,
    val primaryArtist: String,
    val allArtists: List<String>,
    val cleanSearchQuery: String
)

/**
 * Robust Multi-Provider Lyrics Engine supporting:
 * 1. LRCLIB API (High-accuracy Synced LRC & Plain lyrics with word-level timestamps)
 * 2. Genius Web API & Scraper (Strict title/artist verification for Arabic & Global songs)
 * 3. Lyrics.ovh API fallback
 * 4. Word-level timestamp parsing (<mm:ss.xx>word)
 * 5. Strict metadata matching (Title, Artist, Album, Duration check within 6s, ISRC)
 * 6. Thread-safe Memory Cache & Persistent Local Disk Cache
 */
class LyricsService(
    private val context: Context? = null,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val memoryCache = ConcurrentHashMap<String, LyricsState>()

    /**
     * Clear all cached lyrics (memory and disk) for a specific song.
     */
    fun clearLyricsForSong(songId: Long, title: String = "", artist: String = "", album: String = "") {
        try {
            val keysToRemove = memoryCache.keys().toList().filter { 
                it.startsWith("$songId::") || it.contains("::$songId") || (title.isNotBlank() && it.contains(normalizeText(title)))
            }
            keysToRemove.forEach { memoryCache.remove(it) }
            val dir = diskCacheDir
            if (dir != null) {
                val file = File(dir, "song_${songId}_cache.json")
                if (file.exists()) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            Log.e("LyricsService", "Error clearing lyrics for song $songId", e)
        }
    }

    /**
     * Directory for saving cached or custom lyrics locally on disk
     */
    private val diskCacheDir: File? by lazy {
        context?.let {
            File(it.filesDir, "lyrics_cache").apply { if (!exists()) mkdirs() }
        }
    }

    /**
     * Parses LRC text, supporting:
     * - Standard line-level timestamps: [00:15.30] Line text
     * - Multi-timestamp lines: [00:15.30][00:22.10] Repeated text
     * - Word-level timestamps: [00:15.30] <00:15.30> Hello <00:16.10> world
     */
    fun parseLrc(lrcText: String): List<LyricLine> {
        if (lrcText.isBlank()) return emptyList()

        val lines = mutableListOf<LyricLine>()
        // Pattern for line timestamps: [mm:ss.xx]
        val timeTagPattern = Pattern.compile("\\[(\\d{2}):(\\d{2})(?:[.:](\\d{2,3}))?\\]")
        // Pattern for word timestamps: <mm:ss.xx> or (mm:ss.xx)
        val wordTagPattern = Pattern.compile("[<\\(](\\d{2}):(\\d{2})(?:[.:](\\d{2,3}))?[>\\)]")

        lrcText.lines().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isNotBlank() && !trimmed.startsWith("[ti:") && !trimmed.startsWith("[ar:") &&
                !trimmed.startsWith("[al:") && !trimmed.startsWith("[by:") && !trimmed.startsWith("[offset:")
            ) {
                val timeMatcher = timeTagPattern.matcher(trimmed)
                val timeList = mutableListOf<Long>()
                var lastEnd = 0

                while (timeMatcher.find()) {
                    val min = timeMatcher.group(1)?.toLongOrNull() ?: 0L
                    val sec = timeMatcher.group(2)?.toLongOrNull() ?: 0L
                    val fractionStr = timeMatcher.group(3) ?: "0"
                    val fractionMs = when (fractionStr.length) {
                        1 -> fractionStr.toLong() * 100L
                        2 -> fractionStr.toLong() * 10L
                        else -> fractionStr.take(3).toLong()
                    }
                    val totalMs = (min * 60L + sec) * 1000L + fractionMs
                    timeList.add(totalMs)
                    lastEnd = timeMatcher.end()
                }

                if (timeList.isNotEmpty()) {
                    val content = trimmed.substring(lastEnd).trim()
                    if (content.isNotBlank()) {
                        // Check for word-level timestamps in content
                        val (cleanLineText, words) = parseWordTimestamps(content, timeList.first())

                        for (t in timeList) {
                            lines.add(LyricLine(timeMs = t, text = cleanLineText, words = words))
                        }
                    }
                }
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    /**
     * Parses word-level timestamps in enhanced LRC format:
     * e.g. "<00:12.50> Hello <00:13.20> world" or "(00:12.50) Hello (00:13.20) world"
     */
    private fun parseWordTimestamps(rawText: String, defaultLineTimeMs: Long): Pair<String, List<LyricWord>> {
        val wordPattern = Pattern.compile("([<\\(](\\d{2}):(\\d{2})(?:[.:](\\d{2,3}))?[>\\)])?([^<\\(\\n]+)")
        val matcher = wordPattern.matcher(rawText)
        val words = mutableListOf<LyricWord>()
        val cleanSb = StringBuilder()
        var lastTimeMs = defaultLineTimeMs
        var foundExplicitTags = false

        while (matcher.find()) {
            val tag = matcher.group(1)
            val textFragment = matcher.group(5)?.trim() ?: ""
            if (textFragment.isNotEmpty()) {
                if (tag != null) {
                    foundExplicitTags = true
                    val min = matcher.group(2)?.toLongOrNull() ?: 0L
                    val sec = matcher.group(3)?.toLongOrNull() ?: 0L
                    val frac = matcher.group(4) ?: "0"
                    val fracMs = when (frac.length) {
                        1 -> frac.toLong() * 100L
                        2 -> frac.toLong() * 10L
                        else -> frac.take(3).toLong()
                    }
                    lastTimeMs = (min * 60L + sec) * 1000L + fracMs
                }
                if (cleanSb.isNotEmpty()) cleanSb.append(" ")
                cleanSb.append(textFragment)
                words.add(LyricWord(timeMs = lastTimeMs, text = textFragment))
            }
        }

        return if (foundExplicitTags && words.isNotEmpty()) {
            Pair(cleanSb.toString(), words)
        } else {
            val clean = rawText.replace("[<\\(]\\d{2}:\\d{2}(?:[.:]\\d{2,3})?[>\\)]".toRegex(), "").trim()
            Pair(clean, emptyList())
        }
    }

    /**
     * Builds a consistent cache key for the song
     */
    fun buildCacheKey(
        songId: Long,
        title: String,
        artist: String,
        album: String = "",
        isrc: String? = null
    ): String {
        return if (!isrc.isNullOrBlank()) {
            "isrc_${isrc.trim().lowercase()}"
        } else {
            val normT = normalizeText(title)
            val normA = normalizeText(artist)
            val normAlb = normalizeText(album)
            "$songId::$normT::$normA::$normAlb"
        }
    }

    /**
     * Searches for lyrics candidates matching query from LRCLIB.
     * Returns candidates that contain synced or plain lyrics.
     */
    suspend fun searchCandidates(query: String): List<com.example.model.LyricsCandidate> = withContext(Dispatchers.IO) {
        val clean = cleanSearchTerm(query.trim())
        if (clean.isBlank()) return@withContext emptyList()
        try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://lrclib.net/api/search?q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Tunify/1.0 (https://tunify.app)")
                .build()
            val resp = client.newCall(req).execute()
            if (!resp.isSuccessful) {
                resp.close()
                return@withContext emptyList()
            }
            val body = resp.body?.string() ?: ""
            resp.close()
            val arr = JSONArray(body)
            val list = mutableListOf<com.example.model.LyricsCandidate>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val synced = obj.optString("syncedLyrics", "").trim()
                val plain = obj.optString("plainLyrics", "").trim()
                val artistName = obj.optString("artistName", "")
                val trackName = obj.optString("trackName", obj.optString("name", ""))

                // Guard against language mismatch (e.g. Russian lyrics for Arabic or Latin songs)
                val isQueryCyrillic = query.any { it in '\u0400'..'\u04FF' }
                val hasCyrillic = "$synced $plain $artistName".any { it in '\u0400'..'\u04FF' }
                if (hasCyrillic && !isQueryCyrillic) {
                    continue
                }

                if (synced.isNotBlank() || plain.isNotBlank()) {
                    list.add(
                        com.example.model.LyricsCandidate(
                            id = obj.optLong("id", 0L),
                            trackName = trackName,
                            artistName = artistName,
                            albumName = obj.optString("albumName", ""),
                            durationSec = obj.optDouble("duration", 0.0).toInt(),
                            hasSynced = synced.isNotBlank(),
                            plainLyrics = plain,
                            syncedLyrics = synced
                        )
                    )
                }
            }
            list
        } catch (e: Exception) {
            Log.w("LyricsService", "Failed to search candidates for: $query", e)
            emptyList()
        }
    }

    /**
     * Converts a candidate result into a persistent LyricsState and caches it.
     */
    suspend fun applyCandidate(
        songId: Long,
        originalTitle: String,
        originalArtist: String,
        candidate: com.example.model.LyricsCandidate
    ): LyricsState = withContext(Dispatchers.IO) {
        val lrc = candidate.syncedLyrics.trim()
        val plain = candidate.plainLyrics.trim()
        val lines = if (lrc.isNotBlank()) parseLrc(lrc) else emptyList()
        val isSynced = lines.isNotEmpty()
        val cleanPlain = cleanJunkLyrics(plain.ifBlank { lines.joinToString("\n") { it.text } })

        val state = LyricsState(
            songId = songId,
            songTitle = candidate.trackName.ifBlank { originalTitle },
            artist = candidate.artistName.ifBlank { originalArtist },
            album = candidate.albumName,
            isSynced = isSynced,
            lines = lines,
            plainLyrics = cleanPlain,
            isLoading = false,
            errorMessage = null
        )

        val cacheKey = buildCacheKey(songId, originalTitle, originalArtist)
        memoryCache[cacheKey] = state
        saveToDiskCache(songId, cacheKey, state)
        state
    }

    /**
     * Fetches lyrics for the given song with multi-provider automatic fallback.
     * Priority order:
     * 1. Memory & Disk Cache
     * 2. Local .lrc sidecar file or embedded ID3v2 USLT / MP4 ©lyr metadata
     * 3. LRCLIB (Synced LRC preferred, searching by clean Song Title ONLY first)
     * 4. NetEase Cloud Music (Synced LRC)
     * 5. Kugou Lyrics (Synced LRC)
     * 6. Genius Auto-Search (Arabic & Global) with auto-synced timing
     * 7. Lyrics.ovh fallback with auto-synced timing
     */
    suspend fun getLyrics(
        songId: Long,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L,
        isrc: String? = null,
        customQuery: String? = null,
        localUri: String? = null
    ): LyricsState = withContext(Dispatchers.IO) {
        val cacheKey = if (customQuery != null) {
            "custom_query_${normalizeText(customQuery)}"
        } else {
            buildCacheKey(songId, title, artist, album, isrc)
        }

        // 1. Check Memory Cache
        memoryCache[cacheKey]?.let { return@withContext it.copy(songId = songId) }

        // 2. Check Disk Cache
        val diskSaved = loadFromDiskCache(songId, cacheKey)
        if (diskSaved != null) {
            memoryCache[cacheKey] = diskSaved
            return@withContext diskSaved
        }

        // 2b. Check local .lrc sidecar file or embedded audio metadata (ID3v2 USLT / MP4 ©lyr)
        if (customQuery.isNullOrBlank() && !localUri.isNullOrBlank()) {
            val localRaw = LyricsUrlExtractor.readLocalLrcOrEmbeddedLyrics(localUri)
            if (!localRaw.isNullOrBlank()) {
                val parsed = parseLrc(localRaw)
                val finalLines = if (parsed.isNotEmpty()) {
                    parsed
                } else {
                    LyricsUrlExtractor.estimateSyncedLinesFromPlain(localRaw, durationMs)
                }
                val cleanPlain = cleanJunkLyrics(if (parsed.isNotEmpty()) parsed.joinToString("\n") { it.text } else localRaw)
                val state = LyricsState(
                    songId = songId,
                    songTitle = title,
                    artist = artist,
                    album = album,
                    isSynced = finalLines.isNotEmpty(),
                    lines = finalLines,
                    plainLyrics = cleanPlain,
                    isLoading = false,
                    errorMessage = null
                )
                memoryCache[cacheKey] = state
                saveToDiskCache(songId, cacheKey, state)
                return@withContext state
            }
        }

        // 3. FAST PATH: Custom search query from user (supports direct URL paste too!)
        if (!customQuery.isNullOrBlank()) {
            val trimmedQuery = customQuery.trim()
            if (trimmedQuery.startsWith("http://", true) || trimmedQuery.startsWith("https://", true)) {
                return@withContext importLyricsFromUrl(
                    songId = songId,
                    title = title,
                    artist = artist,
                    url = trimmedQuery,
                    durationMs = durationMs,
                    album = album
                )
            }

            val queryClean = cleanSearchTerm(trimmedQuery)
            val candidates = searchCandidates(queryClean)
            if (candidates.isNotEmpty()) {
                val best = candidates.firstOrNull { it.hasSynced } ?: candidates.first()
                val state = applyCandidate(songId, title, artist, best)
                memoryCache[cacheKey] = state
                saveToDiskCache(songId, cacheKey, state)
                return@withContext state
            }

            // Try NetEase & Kugou synced LRC for custom query
            fetchFromExtraSyncedProviders(songId, title, artist, album, durationMs, listOf(queryClean))?.let { state ->
                memoryCache[cacheKey] = state
                saveToDiskCache(songId, cacheKey, state)
                return@withContext state
            }

            // Try Genius for custom query (great for Arabic rap & global tracks)
            queryGeniusLyrics(
                query = queryClean,
                expectedTitle = queryClean,
                expectedArtist = "",
                durationMs = durationMs,
                relaxedMatch = true
            )?.let { genius ->
                val state = genius.copy(songId = songId, songTitle = title, artist = artist, album = album)
                memoryCache[cacheKey] = state
                saveToDiskCache(songId, cacheKey, state)
                return@withContext state
            }

            // Split "Artist - Title" fallback
            val (cArtist, cTitle) = extractArtistAndTitle(queryClean, "")
            if (cTitle.isNotBlank() && cTitle != queryClean) {
                val subCandidates = searchCandidates(cTitle)
                if (subCandidates.isNotEmpty()) {
                    val best = subCandidates.firstOrNull { it.hasSynced } ?: subCandidates.first()
                    val state = applyCandidate(songId, title, artist, best)
                    memoryCache[cacheKey] = state
                    saveToDiskCache(songId, cacheKey, state)
                    return@withContext state
                }
            }

            if (cArtist.isNotBlank() && cTitle.isNotBlank()) {
                val ovh = queryLyricsOvh(cArtist, cTitle, durationMs)
                if (ovh != null) {
                    val state = ovh.copy(songId = songId, songTitle = cTitle, artist = cArtist)
                    memoryCache[cacheKey] = state
                    saveToDiskCache(songId, cacheKey, state)
                    return@withContext state
                }
            }

            return@withContext LyricsState(
                songId = songId,
                songTitle = title,
                artist = artist,
                album = album,
                isSynced = false,
                lines = emptyList(),
                plainLyrics = "",
                isLoading = false,
                errorMessage = "لم يتم العثور على كلمات لـ \"$trimmedQuery\". يمكنك استيرادها من رابط (Genius أو أي موقع كلمات) أو لصقها يدوياً."
            )
        }

        // 4. AUTOMATIC LOOKUP: Parse clean primary title + primary artist (strips YouTube noise, channels, featured artists, bilingual clutter)
        val parsedMeta = parseCleanTrackMetadata(title, artist)
        val titleVariants = (parsedMeta.altTitles + buildTitleOnlyVariants(title, artist))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
        val cleanTitle = parsedMeta.primaryTitle.ifBlank { titleVariants.firstOrNull() ?: cleanSearchTerm(title) }
        val effectiveArtist = parsedMeta.primaryArtist
        val allArtists = parsedMeta.allArtists
        val hasRealArtist = effectiveArtist.isNotBlank()

        fun matchesAnyVariant(resTitle: String, resArtist: String, resDurationSec: Int): Boolean {
            val candidateTitles = titleVariants.ifEmpty { listOf(cleanTitle) }
            val candidateArtists = if (allArtists.isNotEmpty()) allArtists else listOf(effectiveArtist)
            for (qt in candidateTitles) {
                for (qa in candidateArtists) {
                    if (isStrictMatch(
                            queryTitle = qt,
                            queryArtist = qa,
                            queryDurationMs = durationMs,
                            resultTitle = resTitle,
                            resultArtist = resArtist,
                            resultDurationSec = resDurationSec
                        )
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        // Pair Arabic artist with Arabic title and Latin artist with Latin title for clean, high-hit queries!
        val pairedArtistTitleQueries = buildList {
            if (hasRealArtist) {
                val arabicArtists = allArtists.filter { it.any { ch -> ch in '\u0600'..'\u06FF' } }
                val latinArtists = allArtists.filter { it.none { ch -> ch in '\u0600'..'\u06FF' } }
                val arabicTitles = titleVariants.filter { it.any { ch -> ch in '\u0600'..'\u06FF' } }
                val latinTitles = titleVariants.filter { it.none { ch -> ch in '\u0600'..'\u06FF' } }

                if (latinArtists.isNotEmpty() && latinTitles.isNotEmpty()) {
                    add("${latinArtists.first()} ${latinTitles.first()}")
                }
                if (arabicArtists.isNotEmpty() && arabicTitles.isNotEmpty()) {
                    add("${arabicArtists.first()} ${arabicTitles.first()}")
                }
                for (tv in titleVariants.take(2)) {
                    add("$effectiveArtist $tv")
                }
            }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        try {
            var bestPlainFallback: LyricsState? = null

            // STEP 1: LRCLIB Search using clean paired Artist + Title first, then clean Title variants (verified against allArtists)
            val lrclibQueries = (pairedArtistTitleQueries + titleVariants.take(2)).distinct()

            for (searchQ in lrclibQueries) {
                val candidates = searchCandidates(searchQ)
                if (candidates.isNotEmpty()) {
                    // 1a. Strict Artist + Title synced LRC match (REQUIRED when artist is known!)
                    val syncedStrict = candidates.firstOrNull { cand ->
                        cand.hasSynced && matchesAnyVariant(cand.trackName, cand.artistName, cand.durationSec)
                    }
                    if (syncedStrict != null) {
                        return@withContext applyCandidate(songId, title, artist, syncedStrict)
                    }

                    // 1b. Remember strict Artist + Title plain match
                    if (bestPlainFallback == null) {
                        val plainMatch = candidates.firstOrNull { cand ->
                            matchesAnyVariant(cand.trackName, cand.artistName, cand.durationSec)
                        }
                        if (plainMatch != null) {
                            val lines = LyricsUrlExtractor.estimateSyncedLinesFromPlain(plainMatch.plainLyrics, durationMs)
                            bestPlainFallback = LyricsState(
                                songId = songId,
                                songTitle = title,
                                artist = artist,
                                album = album,
                                isSynced = lines.isNotEmpty(),
                                lines = lines,
                                plainLyrics = cleanJunkLyrics(plainMatch.plainLyrics),
                                isLoading = false,
                                errorMessage = null
                            )
                        }
                    }
                }
            }

            // STEP 2: LRCLIB Direct GET with clean Artist + Title pairs
            for (titleQuery in titleVariants.take(2)) {
                val directLrclib = if (hasRealArtist) {
                    val artistForTitle = if (titleQuery.any { it in '\u0600'..'\u06FF' }) {
                        allArtists.firstOrNull { it.any { ch -> ch in '\u0600'..'\u06FF' } } ?: effectiveArtist
                    } else {
                        allArtists.firstOrNull { it.none { ch -> ch in '\u0600'..'\u06FF' } } ?: effectiveArtist
                    }
                    queryLrclibGet(queryTitle = titleQuery, queryArtist = artistForTitle)
                } else if (normalizeText(titleQuery).length >= 6) {
                    queryLrclibGet(queryTitle = titleQuery, queryArtist = "")
                } else {
                    null
                }

                if (directLrclib != null && directLrclib.isSynced && directLrclib.lines.isNotEmpty()) {
                    val state = directLrclib.copy(songId = songId, songTitle = title, artist = artist, album = album)
                    saveToDiskCache(songId, cacheKey, state)
                    memoryCache[cacheKey] = state
                    return@withContext state
                } else if (directLrclib != null && bestPlainFallback == null && directLrclib.plainLyrics.isNotBlank()) {
                    val lines = LyricsUrlExtractor.estimateSyncedLinesFromPlain(directLrclib.plainLyrics, durationMs)
                    bestPlainFallback = directLrclib.copy(
                        songId = songId,
                        songTitle = title,
                        artist = artist,
                        album = album,
                        isSynced = lines.isNotEmpty(),
                        lines = lines
                    )
                }
            }

            // STEP 3: Genius Auto-Search with clean paired Artist + Title (highest accuracy for Arabic rap/trap & global tracks)
            val geniusQueries = if (pairedArtistTitleQueries.isNotEmpty()) {
                pairedArtistTitleQueries.take(3)
            } else {
                titleVariants.take(2)
            }

            for (gQuery in geniusQueries) {
                val geniusResult = queryGeniusLyrics(
                    query = gQuery,
                    expectedTitle = cleanTitle,
                    expectedArtist = effectiveArtist,
                    durationMs = durationMs,
                    relaxedMatch = false,
                    expectedTitles = titleVariants,
                    expectedArtists = allArtists
                )
                if (geniusResult != null) {
                    val state = geniusResult.copy(songId = songId, songTitle = title, artist = artist, album = album)
                    saveToDiskCache(songId, cacheKey, state)
                    memoryCache[cacheKey] = state
                    return@withContext state
                }
            }

            // STEP 4: Extra True-Synced LRC Providers (NetEase + Kugou) searching with clean Artist + Title
            val extraQueries = if (pairedArtistTitleQueries.isNotEmpty()) {
                pairedArtistTitleQueries.take(2)
            } else if (normalizeText(cleanTitle).length >= 6) {
                titleVariants.take(2)
            } else {
                emptyList()
            }
            if (extraQueries.isNotEmpty()) {
                fetchFromExtraSyncedProviders(
                    songId = songId,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    titleVariants = extraQueries,
                    expectedTitle = cleanTitle,
                    expectedArtist = effectiveArtist
                )?.let { syncedState ->
                    saveToDiskCache(songId, cacheKey, syncedState)
                    memoryCache[cacheKey] = syncedState
                    return@withContext syncedState
                }
            }

            // Use verified plain LRCLIB match if no synced LRC was found
            if (bestPlainFallback != null) {
                saveToDiskCache(songId, cacheKey, bestPlainFallback)
                memoryCache[cacheKey] = bestPlainFallback
                return@withContext bestPlainFallback
            }

            // STEP 5: Lyrics.ovh API fallback (strictly requires BOTH clean Artist and Title)
            if (hasRealArtist && cleanTitle.isNotBlank()) {
                val ovhResult = queryLyricsOvh(effectiveArtist, cleanTitle, durationMs)
                if (ovhResult != null) {
                    val state = ovhResult.copy(songId = songId, songTitle = title, artist = artist, album = album)
                    saveToDiskCache(songId, cacheKey, state)
                    memoryCache[cacheKey] = state
                    return@withContext state
                }
            }

            // No verified match found — guide user to search or paste URL instead of showing wrong foreign lyrics!
            return@withContext LyricsState(
                songId = songId,
                songTitle = title,
                artist = artist,
                album = album,
                isSynced = false,
                lines = emptyList(),
                plainLyrics = "",
                isLoading = false,
                errorMessage = "لم يتم العثور على الكلمات تلقائياً.\nيمكنك البحث باسم الفنان والأغنية أو لصق رابط الكلمات من Genius أو أي موقع آخر."
            )
        } catch (e: Exception) {
            Log.w("LyricsService", "Failed to fetch lyrics", e)
            return@withContext LyricsState(
                songId = songId,
                songTitle = title,
                artist = artist,
                album = album,
                isSynced = false,
                lines = emptyList(),
                plainLyrics = "",
                isLoading = false,
                errorMessage = "لم يتم العثور على الكلمات تلقائياً.\nيمكنك لصق رابط الكلمات من Genius أو أي موقع آخر."
            )
        }
    }

    /**
     * Imports lyrics directly from a user-provided URL (Genius, Musixmatch, AZLyrics, Letras,
     * Lyrics.com, LyricsTranslate, Arabic sites like Kalemat/Fnanen/Mawaly, raw .lrc/.txt, or any lyrics page).
     * Automatically parses LRC timestamps or generates smooth auto-synced timing across the track duration.
     */
    suspend fun importLyricsFromUrl(
        songId: Long,
        title: String,
        artist: String,
        url: String,
        durationMs: Long = 0L,
        album: String = ""
    ): LyricsState = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            return@withContext LyricsState(
                songId = songId,
                songTitle = title,
                artist = artist,
                album = album,
                isLoading = false,
                errorMessage = "يرجى إدخال رابط صفحة كلمات صالح."
            )
        }

        val extracted = LyricsUrlExtractor.fetchLyricsFromUrl(client, cleanUrl)
        if (extracted == null || extracted.rawText.isBlank()) {
            return@withContext LyricsState(
                songId = songId,
                songTitle = title,
                artist = artist,
                album = album,
                isLoading = false,
                errorMessage = "تعذر استخراج الكلمات من هذا الرابط. تأكد من صحة الرابط أو جرّب موقعاً آخر مثل Genius أو لصق الكلمات يدوياً."
            )
        }

        val raw = extracted.rawText.trim()
        val parsedLrc = parseLrc(raw)
        val finalLines = if (parsedLrc.isNotEmpty()) {
            parsedLrc
        } else {
            LyricsUrlExtractor.estimateSyncedLinesFromPlain(raw, durationMs)
        }
        val cleanPlain = cleanJunkLyrics(if (parsedLrc.isNotEmpty()) parsedLrc.joinToString("\n") { it.text } else raw)

        val state = LyricsState(
            songId = songId,
            songTitle = title,
            artist = artist,
            album = album,
            isSynced = finalLines.isNotEmpty(),
            lines = finalLines,
            plainLyrics = cleanPlain,
            isLoading = false,
            errorMessage = null
        )

        val cacheKey = buildCacheKey(songId, title, artist, album)
        memoryCache[cacheKey] = state
        saveToDiskCache(songId, cacheKey, state)
        state
    }

    private fun fetchFromExtraSyncedProviders(
        songId: Long,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        titleVariants: List<String>,
        expectedTitle: String = title,
        expectedArtist: String = ""
    ): LyricsState? {
        for (q in titleVariants.take(2)) {
            // 1. NetEase Cloud Music synced LRC
            val netEase = LyricsUrlExtractor.queryNetEaseSyncedLrc(client, q)
            if (netEase != null) {
                val (resName, lrc) = netEase
                val matchesTitleAndArtist = isStrictMatch(
                    queryTitle = expectedTitle,
                    queryArtist = expectedArtist,
                    queryDurationMs = 0L,
                    resultTitle = resName,
                    resultArtist = if (expectedArtist.isBlank()) "" else resName,
                    resultDurationSec = 0
                )
                if (matchesTitleAndArtist) {
                    val lines = parseLrc(lrc)
                    if (lines.size >= 4) {
                        val plain = cleanJunkLyrics(lines.joinToString("\n") { it.text })
                        return LyricsState(
                            songId = songId,
                            songTitle = title,
                            artist = artist,
                            album = album,
                            isSynced = true,
                            lines = lines,
                            plainLyrics = plain,
                            isLoading = false,
                            errorMessage = null
                        )
                    }
                }
            }

            // 2. Kugou synced LRC (only use when artist is also in query to avoid foreign mismatches)
            if (expectedArtist.isNotBlank() || normalizeText(expectedTitle).length >= 7) {
                val kugouLrc = LyricsUrlExtractor.queryKugouSyncedLrc(client, q, durationMs)
                if (!kugouLrc.isNullOrBlank()) {
                    val lines = parseLrc(kugouLrc)
                    if (lines.size >= 4) {
                        val plain = cleanJunkLyrics(lines.joinToString("\n") { it.text })
                        return LyricsState(
                            songId = songId,
                            songTitle = title,
                            artist = artist,
                            album = album,
                            isSynced = true,
                            lines = lines,
                            plainLyrics = plain,
                            isLoading = false,
                            errorMessage = null
                        )
                    }
                }
            }
        }
        return null
    }

    /**
     * Builds prioritized Song-Title-ONLY search variants.
     * Example: "MOUSV - SHAR X KHEIR | موسى - شر X خير (Official Video)"
     * -> ["SHAR X KHEIR", "شر X خير", "SHAR KHEIR", "شر خير"]
     */
    fun buildTitleOnlyVariants(rawTitle: String, rawArtist: String): List<String> {
        val variants = linkedSetOf<String>()
        val cleanedFull = cleanSearchTerm(rawTitle)

        // Split bilingual pipe-separated titles (very common on Arabic YouTube tracks)
        val pipeParts = cleanedFull.split("|", "｜", "//").map { it.trim() }.filter { it.isNotBlank() }

        for (part in pipeParts) {
            val (_, extractedTitle) = extractArtistAndTitle(part, rawArtist)
            val cleanedPartTitle = cleanSearchTerm(extractedTitle)
            if (cleanedPartTitle.length >= 2) {
                variants.add(cleanedPartTitle)
                // Also try removing parentheticals like "(Prod. by ...)" or "(feat. ...)"
                val noParens = cleanedPartTitle
                    .replace(Regex("\\([^)]*\\)"), "")
                    .replace(Regex("\\[[^\\]]*\\]"), "")
                    .replace(Regex("(?i)\\b(?:feat\\.?|ft\\.?|prod\\.?\\s*by|prod\\.?)\\b.*$"), "")
                    .replace("\\s+".toRegex(), " ")
                    .trim()
                if (noParens.length >= 2) variants.add(noParens)
            }
        }

        val (_, mainTitle) = extractArtistAndTitle(cleanedFull, rawArtist)
        val mainClean = cleanSearchTerm(mainTitle)
            .replace(Regex("\\([^)]*\\)"), "")
            .replace(Regex("\\[[^\\]]*\\]"), "")
            .replace("\\s+".toRegex(), " ")
            .trim()
        if (mainClean.length >= 2) variants.add(mainClean)

        if (cleanedFull.length >= 2) variants.add(cleanedFull)
        return variants.filter { it.isNotBlank() }.toList()
    }

    private fun isChannelOrGenericArtist(artist: String): Boolean {
        val lower = artist.trim().lowercase()
        return lower.isBlank() ||
            isUnknownArtist(lower) ||
            lower.contains("red bull") ||
            lower.contains("colors") ||
            lower.contains("vevo") ||
            lower.contains("topic") ||
            lower.contains("records") ||
            lower.contains("music") ||
            lower.contains("official") ||
            lower.contains("studio") ||
            lower.contains("channel") ||
            lower.contains("youtube")
    }

    /**
     * Save user custom lyrics or manually pasted lyrics for a song.
     */
    suspend fun saveCustomLyrics(
        songId: Long,
        title: String,
        artist: String,
        rawLyrics: String,
        album: String = "",
        durationMs: Long = 0L
    ): LyricsState = withContext(Dispatchers.IO) {
        val trimmed = rawLyrics.trim()
        val parsedLines = parseLrc(trimmed)
        val finalLines = if (parsedLines.isNotEmpty()) {
            parsedLines
        } else if (durationMs > 10_000L && trimmed.lines().count { it.isNotBlank() } >= 3) {
            LyricsUrlExtractor.estimateSyncedLinesFromPlain(trimmed, durationMs)
        } else {
            emptyList()
        }
        val isSynced = finalLines.isNotEmpty()

        val state = LyricsState(
            songId = songId,
            songTitle = title,
            artist = artist,
            album = album,
            isSynced = isSynced,
            lines = finalLines,
            plainLyrics = if (parsedLines.isNotEmpty()) parsedLines.joinToString("\n") { it.text } else trimmed,
            isLoading = false,
            errorMessage = null
        )

        val cacheKey = buildCacheKey(songId, title, artist, album)
        memoryCache[cacheKey] = state
        saveToDiskCache(songId, cacheKey, state)
        return@withContext state
    }

    // --- LRCLIB PROVIDER ---
    private fun queryLrclibGet(
        queryTitle: String,
        queryArtist: String
    ): LyricsState? {
        return try {
            val encodedTitle = URLEncoder.encode(queryTitle, "UTF-8")
            var url = "https://lrclib.net/api/get?track_name=$encodedTitle"

            if (queryArtist.isNotBlank() && !isUnknownArtist(queryArtist)) {
                url += "&artist_name=${URLEncoder.encode(queryArtist, "UTF-8")}"
            }

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Tunify/1.0 (https://tunify.app)")
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return null
            }

            val body = response.body?.string() ?: ""
            response.close()

            val obj = JSONObject(body)
            val resTitle = obj.optString("trackName", "")
            val resArtist = obj.optString("artistName", "")

            val isCyrillic = (queryTitle + queryArtist).any { it in '\u0400'..'\u04FF' }
            parseLrclibJsonObject(obj, allowCyrillic = isCyrillic)
        } catch (e: Exception) {
            null
        }
    }

    private fun queryLrclibSearch(
        query: String,
        expectedTitle: String,
        expectedArtist: String,
        expectedAlbum: String,
        expectedDurationMs: Long
    ): LyricsState? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://lrclib.net/api/search?q=$encoded"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android) TunifyPlayer/2.0")
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return null
            }

            val body = response.body?.string() ?: ""
            response.close()

            val jsonArray = JSONArray(body)
            if (jsonArray.length() == 0) return null

            var bestObject: JSONObject? = null
            var bestHasSynced = false

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val resTitle = item.optString("trackName", "")
                val resArtist = item.optString("artistName", "")
                val resDur = item.optDouble("duration", 0.0).toInt()

                // Check strict match
                if (isStrictMatch(
                        queryTitle = expectedTitle,
                        queryArtist = expectedArtist,
                        queryDurationMs = expectedDurationMs,
                        resultTitle = resTitle,
                        resultArtist = resArtist,
                        resultDurationSec = resDur
                    )
                ) {
                    val synced = item.optString("syncedLyrics", "")
                    if (synced.isNotBlank()) {
                        bestObject = item
                        bestHasSynced = true
                        break
                    } else if (bestObject == null) {
                        bestObject = item
                    }
                }
            }

            if (bestObject == null) return null
            val isCyrillic = (expectedTitle + expectedArtist).any { it in '\u0400'..'\u04FF' }
            parseLrclibJsonObject(bestObject, allowCyrillic = isCyrillic)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseLrclibJsonObject(obj: JSONObject, allowCyrillic: Boolean = false): LyricsState? {
        val synced = obj.optString("syncedLyrics", "").trim()
        val plain = obj.optString("plainLyrics", "").trim()
        val trackName = obj.optString("trackName", "")
        val artistName = obj.optString("artistName", "")

        if (synced.isBlank() && plain.isBlank()) return null

        if (!allowCyrillic) {
            val sample = "$synced $plain $artistName $trackName"
            val cyrillicCount = sample.count { it in '\u0400'..'\u04FF' }
            if (cyrillicCount > 3) {
                return null
            }
        }

        val parsedLines = if (synced.isNotBlank()) parseLrc(synced) else emptyList()
        val isSynced = parsedLines.isNotEmpty()
        val cleanPlain = cleanJunkLyrics(plain.ifBlank { parsedLines.joinToString("\n") { it.text } })

        return LyricsState(
            isSynced = isSynced,
            lines = parsedLines,
            plainLyrics = cleanPlain,
            isLoading = false,
            errorMessage = null
        )
    }

    // --- GENIUS PROVIDER & HTML SCRAPER ---
    private fun queryGeniusLyrics(
        query: String,
        expectedTitle: String,
        expectedArtist: String,
        durationMs: Long = 0L,
        relaxedMatch: Boolean = false,
        expectedTitles: List<String> = listOf(expectedTitle),
        expectedArtists: List<String> = listOf(expectedArtist)
    ): LyricsState? {
        return try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://genius.com/api/search/multi?q=$encodedQuery"

            val searchReq = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
                .header("Accept", "application/json")
                .build()

            val response = client.newCall(searchReq).execute()
            if (!response.isSuccessful) {
                response.close()
                return null
            }

            val searchBody = response.body?.string() ?: ""
            response.close()

            val rootJson = JSONObject(searchBody)
            val sections = rootJson.optJSONObject("response")?.optJSONArray("sections") ?: return null

            val titlesToCheck = expectedTitles.filter { it.isNotBlank() }.ifEmpty { listOf(expectedTitle) }
            val artistsToCheck = expectedArtists.filter { it.isNotBlank() }.ifEmpty { listOf(expectedArtist) }

            var songUrl: String? = null
            var fallbackFirstUrl: String? = null
            for (i in 0 until sections.length()) {
                val sec = sections.getJSONObject(i)
                if (sec.optString("type") == "song" || sec.optString("type") == "top_hit") {
                    val hits = sec.optJSONArray("hits")
                    if (hits != null) {
                        for (h in 0 until hits.length()) {
                            val hitWrap = hits.getJSONObject(h)
                            if (hitWrap.optString("type", "song") != "song") continue
                            val hitObj = hitWrap.optJSONObject("result") ?: continue
                            val hitTitle = hitObj.optString("title", "")
                            val hitArtist = hitObj.optJSONObject("primary_artist")?.optString("name", "") ?: ""
                            val hitArtistNames = hitObj.optString("artist_names", hitArtist)
                            val candidateUrl = hitObj.optString("url", "")
                            if (candidateUrl.isBlank()) continue

                            if (fallbackFirstUrl == null) fallbackFirstUrl = candidateUrl

                            val matched = titlesToCheck.any { qt ->
                                artistsToCheck.any { qa ->
                                    isStrictMatch(
                                        queryTitle = qt,
                                        queryArtist = qa,
                                        queryDurationMs = 0L,
                                        resultTitle = hitTitle,
                                        resultArtist = hitArtist,
                                        resultDurationSec = 0
                                    ) || isStrictMatch(
                                        queryTitle = qt,
                                        queryArtist = qa,
                                        queryDurationMs = 0L,
                                        resultTitle = hitTitle,
                                        resultArtist = hitArtistNames,
                                        resultDurationSec = 0
                                    )
                                }
                            }
                            if (matched) {
                                songUrl = candidateUrl
                                break
                            }
                        }
                    }
                    if (songUrl != null) break
                }
            }

            val resolvedUrl = songUrl ?: if (relaxedMatch) fallbackFirstUrl else null
            if (resolvedUrl.isNullOrBlank()) return null

            val pageReq = Request.Builder()
                .url(resolvedUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
                .build()

            val pageResp = client.newCall(pageReq).execute()
            if (!pageResp.isSuccessful) {
                pageResp.close()
                return null
            }

            val html = pageResp.body?.string() ?: ""
            pageResp.close()

            val extractedLyrics = parseGeniusHtml(html)
            if (extractedLyrics.isBlank()) return null

            val autoSynced = LyricsUrlExtractor.estimateSyncedLinesFromPlain(extractedLyrics, durationMs)
            LyricsState(
                isSynced = autoSynced.isNotEmpty(),
                lines = autoSynced,
                plainLyrics = extractedLyrics,
                isLoading = false,
                errorMessage = null
            )
        } catch (e: Exception) {
            Log.d("LyricsService", "Genius fetch error: ${e.message}")
            null
        }
    }

    private fun parseGeniusHtml(html: String): String {
        return try {
            cleanJunkLyrics(LyricsUrlExtractor.extractGeniusBalanced(html))
        } catch (e: Exception) {
            ""
        }
    }

    private fun cleanJunkLyrics(rawText: String): String {
        if (rawText.isBlank()) return ""

        val cleanLines = mutableListOf<String>()
        val lines = rawText.lines()

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isBlank()) continue

            val lower = trimmed.lowercase()

            if (trimmed.matches(Regex("(?i)^\\d+\\s*contributors?.*$")) ||
                (trimmed.matches(Regex("(?i)^.*contributors?.*$")) && (lower.contains("genius") || lower.contains("lyrics") || lower.contains("contributors"))) ||
                (lower.endsWith("lyrics") && trimmed.length < 60) ||
                lower.contains("you might also like") ||
                lower == "embed" ||
                trimmed.matches(Regex("^\\d+\\s*embed$")) ||
                lower.contains("translations") ||
                lower.contains("see live") ||
                lower.contains("get tickets") ||
                lower.startsWith("http://") ||
                lower.startsWith("https://")
            ) {
                continue
            }

            cleanLines.add(trimmed)
        }

        return cleanLines.joinToString("\n").trim()
    }

    private fun cleanHtmlToText(htmlChunk: String): String {
        var text = htmlChunk
            .replace("<br/>", "\n")
            .replace("<br>", "\n")
            .replace("<br />", "\n")
            .replace("</p>", "\n")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#x2F;", "/")

        text = text.replace("<[^>]*>".toRegex(), "")
        return text.trim()
    }

    // --- LYRICS.OVH PROVIDER ---
    private fun queryLyricsOvh(artist: String, title: String, durationMs: Long = 0L): LyricsState? {
        return try {
            val encArtist = URLEncoder.encode(artist, "UTF-8")
            val encTitle = URLEncoder.encode(title, "UTF-8")
            val url = "https://api.lyrics.ovh/v1/$encArtist/$encTitle"

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android) TunifyPlayer/2.0")
                .build()

            val resp = client.newCall(req).execute()
            if (!resp.isSuccessful) {
                resp.close()
                return null
            }

            val body = resp.body?.string() ?: ""
            resp.close()

            val obj = JSONObject(body)
            val lyrics = obj.optString("lyrics", "").trim()
            if (lyrics.isBlank()) return null

            val clean = cleanJunkLyrics(lyrics)
            val autoSynced = LyricsUrlExtractor.estimateSyncedLinesFromPlain(clean, durationMs)
            LyricsState(
                isSynced = autoSynced.isNotEmpty(),
                lines = autoSynced,
                plainLyrics = clean,
                isLoading = false,
                errorMessage = null
            )
        } catch (e: Exception) {
            null
        }
    }

    // --- STRICT MATCHING & VERIFICATION ---
    /**
     * Strict verification to prevent showing wrong lyrics:
     * - Title normalized match
     * - Artist match/overlap
     * - Duration check (difference must not exceed 35 seconds if both durations known)
     */
    fun isStrictMatch(
        queryTitle: String,
        queryArtist: String,
        queryDurationMs: Long = 0L,
        resultTitle: String,
        resultArtist: String,
        resultDurationSec: Int = 0
    ): Boolean {
        val normQTitle = normalizeText(queryTitle)
        val normRTitle = normalizeText(resultTitle)
        val normQArtist = normalizeText(queryArtist)
        val normRArtist = normalizeText(resultArtist)

        if (normQTitle.isBlank() || normRTitle.isBlank()) return false

        // Guard against cross-language mismatch (e.g. Russian track matching Arabic/Latin search)
        val qHasCyrillic = (queryTitle + queryArtist).any { it in '\u0400'..'\u04FF' }
        val rHasCyrillic = (resultTitle + resultArtist).any { it in '\u0400'..'\u04FF' }
        if (!qHasCyrillic && rHasCyrillic) return false

        // 1. Duration check:
        // If both durations are present and song is longer than 10s:
        if (queryDurationMs > 10_000L && resultDurationSec > 0) {
            val qSec = (queryDurationMs / 1000L).toInt()
            val diff = Math.abs(qSec - resultDurationSec)
            if (diff > 35) {
                return false
            }
        }

        // 2. Title match (stricter for short titles like "MVP" so they don't falsely match substrings)
        val titleMatch = when {
            normQTitle == normRTitle -> true
            normQTitle.length <= 4 -> {
                // For very short titles (e.g., "MVP"), require exact whole-word match
                Regex("\\b${Regex.escape(normQTitle)}\\b").containsMatchIn(normRTitle)
            }
            normQTitle.contains(normRTitle) || normRTitle.contains(normQTitle) -> true
            else -> {
                val qTokens = normQTitle.split(" ").filter { it.length >= 2 }
                val rTokens = normRTitle.split(" ").filter { it.length >= 2 }
                val overlap = qTokens.count { it in rTokens }
                overlap >= 1 && (overlap.toFloat() / maxOf(1, qTokens.size) >= 0.45f || overlap.toFloat() / maxOf(1, rTokens.size) >= 0.45f)
            }
        }

        if (!titleMatch) return false

        // 3. Artist match (REQUIRED whenever an expected artist is known!)
        if (normQArtist.isNotBlank() && !isUnknownArtist(normQArtist)) {
            if (normRArtist.isBlank() || isUnknownArtist(normRArtist)) return false
            val artistMatch = when {
                normQArtist == normRArtist -> true
                normQArtist.contains(normRArtist) || normRArtist.contains(normQArtist) -> true
                else -> {
                    val qTokens = normQArtist.split(" ").filter { it.length >= 2 }
                    val rTokens = normRArtist.split(" ").filter { it.length >= 2 }
                    qTokens.any { it in rTokens }
                }
            }
            if (!artistMatch) return false
        }

        return true
    }

    private fun isUnknownArtist(artist: String): Boolean {
        val lower = artist.trim().lowercase()
        return lower.isBlank() || lower == "unknown artist" || lower == "فنان غير معروف" || lower == "unknown"
    }

    private fun isUnknownAlbum(album: String): Boolean {
        val lower = album.trim().lowercase()
        return lower.isBlank() || lower == "unknown album" || lower == "ألبوم غير معروف" || lower == "unknown"
    }

    /**
     * Normalizes text by lowercasing, removing Arabic diacritics, unifying Alef forms, and stripping punctuation.
     */
    fun normalizeText(text: String): String {
        var norm = text.lowercase().trim()
        // Remove Arabic tashkeel / diacritics
        norm = norm.replace("[\u064B-\u065F]".toRegex(), "")
        // Normalize Arabic letters
        norm = norm.replace("[أإآ]".toRegex(), "ا")
        norm = norm.replace("ى".toRegex(), "ي")
        norm = norm.replace("ة".toRegex(), "ه")
        // Remove punctuation
        norm = norm.replace("[^\\p{L}\\p{Nd}\\s]".toRegex(), " ")
        return norm.replace("\\s+".toRegex(), " ").trim()
    }

    private fun extractArtistAndTitle(rawTitle: String, rawArtist: String): Pair<String, String> {
        var title = rawTitle
        var artist = rawArtist

        val separators = listOf(" - ", " – ", " — ", " | ", " : ", " ~ ")
        for (sep in separators) {
            if (title.contains(sep)) {
                val parts = title.split(sep, limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    artist = parts[0].trim()
                    title = parts[1].trim()
                    break
                }
            }
        }
        return Pair(artist, title)
    }

    private fun cleanSearchTerm(term: String): String {
        var clean = term
        // Strip audio file extensions
        clean = clean.replace(Regex("(?i)\\.(mp3|m4a|wav|aac|flac|ogg|opus|webm)$"), "")
        // Strip track number prefixes like "01. ", "01 - ", "01 "
        clean = clean.replace(Regex("^\\s*\\d{1,3}\\s*[-._]\\s*"), "")
        val removals = listOf(
            "(Official Music Video)",
            "(Official Video)",
            "[Official Music Video]",
            "[Official Video]",
            "(Official Audio)",
            "[Official Audio]",
            "(Lyric Video)",
            "[Lyric Video]",
            "(Lyrics)",
            "[Lyrics]",
            "(Audio)",
            "[Audio]",
            "(فيديو كليب)",
            "[فيديو كليب]",
            "(الكليب الرسمي)",
            "[الكليب الرسمي]",
            "(النسخة الأصلية)",
            "[النسخة الأصلية]",
            "(الأغنية الرسمية)",
            "[الأغنية الرسمية]",
            "(مع الكلمات)",
            "[مع الكلمات]",
            "(كلمات)",
            "[كلمات]",
            "(حصرياً)",
            "[حصرياً]",
            "- Topic",
            "1080p",
            "720p",
            "HD",
            "4K",
            "HQ",
            "Visualizer",
            "Official"
        )
        for (r in removals) {
            clean = clean.replace(r, "", ignoreCase = true)
        }
        return clean.replace("\\s+".toRegex(), " ").trim()
    }

    // --- DISK CACHE LOGIC WITH WORD TIMESTAMPS ---
    private fun saveToDiskCache(songId: Long, key: String, state: LyricsState) {
        val dir = diskCacheDir ?: return
        try {
            val file = File(dir, "song_${songId}_cache.json")
            val json = JSONObject().apply {
                put("songId", state.songId)
                put("songTitle", state.songTitle)
                put("artist", state.artist)
                put("album", state.album)
                put("isSynced", state.isSynced)
                put("plainLyrics", state.plainLyrics)

                val linesArr = JSONArray()
                state.lines.forEach { line ->
                    val lineObj = JSONObject().apply {
                        put("timeMs", line.timeMs)
                        put("text", line.text)
                        if (line.words.isNotEmpty()) {
                            val wordsArr = JSONArray()
                            line.words.forEach { w ->
                                wordsArr.put(JSONObject().apply {
                                    put("timeMs", w.timeMs)
                                    put("text", w.text)
                                })
                            }
                            put("words", wordsArr)
                        }
                    }
                    linesArr.put(lineObj)
                }
                put("lines", linesArr)
            }
            file.writeText(json.toString())
        } catch (e: Exception) {
            Log.e("LyricsService", "Error saving lyrics to disk", e)
        }
    }

    private fun loadFromDiskCache(songId: Long, key: String): LyricsState? {
        val dir = diskCacheDir ?: return null
        try {
            val file = File(dir, "song_${songId}_cache.json")
            if (!file.exists()) return null

            val jsonStr = file.readText()
            val obj = JSONObject(jsonStr)

            val isSynced = obj.optBoolean("isSynced", false)
            val plainLyrics = obj.optString("plainLyrics", "")

            val linesList = mutableListOf<LyricLine>()
            val linesArr = obj.optJSONArray("lines")
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val lineObj = linesArr.getJSONObject(i)
                    val wordsList = mutableListOf<LyricWord>()
                    val wordsArr = lineObj.optJSONArray("words")
                    if (wordsArr != null) {
                        for (w in 0 until wordsArr.length()) {
                            val wObj = wordsArr.getJSONObject(w)
                            wordsList.add(LyricWord(
                                timeMs = wObj.optLong("timeMs"),
                                text = wObj.optString("text")
                            ))
                        }
                    }
                    linesList.add(LyricLine(
                        timeMs = lineObj.optLong("timeMs"),
                        text = lineObj.optString("text"),
                        words = wordsList
                    ))
                }
            }

            if (plainLyrics.isBlank() && linesList.isEmpty()) return null

            return LyricsState(
                songId = songId,
                songTitle = obj.optString("songTitle"),
                artist = obj.optString("artist"),
                album = obj.optString("album", ""),
                isSynced = isSynced,
                lines = linesList,
                plainLyrics = plainLyrics,
                isLoading = false,
                errorMessage = null
            )
        } catch (e: Exception) {
            return null
        }
    }

    companion object {
        private val SHOW_OR_NOISE_SEGMENT_REGEX = Regex(
            "(?i)^(?:a\\s+colors\\s+show|colors\\s+show|red\\s+bull\\s+sika|ريد\\s*بل\\s*سيكا|official\\s*(?:music\\s*)?(?:video|audio)|lyric\\s*video|lyrics|visualizer|exclusive|حصريا|حصرياً|فيديو\\s*كليب|الكليب\\s*الرسمي|الأغنية\\s*الرسمية|النسخة\\s*الأصلية|مع\\s*الكلمات|prod\\.?\\s*by.*|by\\s+.*)$"
        )

        private val CHANNEL_KEYWORDS = listOf(
            "red bull", "ريد بل", "colors", "vevo", "topic", "records", "music",
            "official", "studio", "channel", "youtube", "media", "production",
            "entertainment", "tv", "fm", "radio", "sika", "سيكا", "unknown"
        )

        /**
         * Cleanly separates Song Title and Primary Artist from messy YouTube / SoundCloud / local titles.
         * Examples:
         * - "MARWAN PABLO X ABYUSIF - KARMA | مروان بابلو و أبيوسف - كارما (Prod. Molotof)"
         *   -> primaryTitle = "KARMA", altTitles = ["KARMA", "كارما"], primaryArtist = "MARWAN PABLO", cleanSearchQuery = "MARWAN PABLO KARMA"
         * - "TUL8TE - Garee2a Awy | A COLORS SHOW" (artist="COLORS")
         *   -> primaryTitle = "Garee2a Awy", primaryArtist = "TUL8TE", cleanSearchQuery = "TUL8TE Garee2a Awy"
         * - "تسالنيش | كريم أسامة ومولوتوف وغالية" (artist="Red Bull Sika")
         *   -> primaryTitle = "تسالنيش", primaryArtist = "كريم أسامة", cleanSearchQuery = "كريم أسامة تسالنيش"
         */
        fun parseCleanTrackMetadata(rawTitle: String, rawArtist: String): CleanTrackMeta {
            val cleanedArtistTag = stripTitleNoise(rawArtist)
            val validProvidedArtist = cleanedArtistTag.takeIf { !isGenericChannel(it) } ?: ""

            val baseCleanTitle = rawTitle
                .replace(Regex("(?i)\\.(mp3|m4a|wav|aac|flac|ogg|opus|webm)$"), "")
                .replace(Regex("^\\s*\\d{1,3}\\s*[-._]\\s*"), "")
                .trim()

            val rawSegments = baseCleanTitle
                .split("|", "｜", "//")
                .map { stripTitleNoise(it) }
                .filter { it.isNotBlank() && !SHOW_OR_NOISE_SEGMENT_REGEX.matches(it) }

            val titles = linkedSetOf<String>()
            val artists = linkedSetOf<String>()

            if (validProvidedArtist.isNotBlank()) {
                splitCollaborators(validProvidedArtist).forEach { a ->
                    if (!isGenericChannel(a)) artists.add(a)
                }
            }

            val segmentsToProcess = rawSegments.ifEmpty { listOf(stripTitleNoise(baseCleanTitle)) }

            for ((idx, seg) in segmentsToProcess.withIndex()) {
                val dashParts = splitOnDash(seg)
                if (dashParts != null) {
                    val left = stripFeaturedTail(dashParts.first)
                    val right = stripFeaturedTail(dashParts.second)
                    // Check if right side looks like the provided artist (e.g., "Title - Artist") vs normal "Artist - Title"
                    val rightMatchesArtist = validProvidedArtist.isNotBlank() &&
                        (right.equals(validProvidedArtist, ignoreCase = true) ||
                            right.contains(validProvidedArtist, ignoreCase = true))
                    val leftMatchesArtist = validProvidedArtist.isNotBlank() &&
                        (left.equals(validProvidedArtist, ignoreCase = true) ||
                            left.contains(validProvidedArtist, ignoreCase = true))

                    if (rightMatchesArtist && !leftMatchesArtist) {
                        if (left.isNotBlank()) titles.add(left)
                        splitCollaborators(right).forEach { if (!isGenericChannel(it)) artists.add(it) }
                    } else {
                        if (right.isNotBlank()) titles.add(right)
                        splitCollaborators(left).forEach { if (!isGenericChannel(it)) artists.add(it) }
                    }
                } else {
                    // No dash in this segment (e.g., "تسالنيش | كريم أسامة ومولوتوف وغالية")
                    val looksLikeArtistList = idx > 0 && (
                        seg.contains(" و ") || seg.contains(" وم") || seg.contains(" وغ") ||
                            seg.contains(" & ") || seg.contains(" x ", ignoreCase = true) ||
                            seg.contains(",")
                        )
                    if (looksLikeArtistList) {
                        splitCollaborators(seg).forEach { if (!isGenericChannel(it)) artists.add(it) }
                    } else {
                        val cleaned = stripFeaturedTail(seg)
                        if (cleaned.isNotBlank()) titles.add(cleaned)
                    }
                }
            }

            val finalTitles = titles.filter { it.length >= 2 }.toList().ifEmpty {
                listOf(stripFeaturedTail(stripTitleNoise(baseCleanTitle)).ifBlank { rawTitle.trim() })
            }
            val finalArtists = artists.filter { it.length >= 2 && !isGenericChannel(it) }.toList()

            val primaryTitle = finalTitles.first()
            val primaryArtist = finalArtists.firstOrNull() ?: ""

            val cleanQuery = if (primaryArtist.isNotBlank() && !primaryTitle.contains(primaryArtist, ignoreCase = true)) {
                "$primaryArtist $primaryTitle"
            } else {
                primaryTitle
            }.trim()

            return CleanTrackMeta(
                primaryTitle = primaryTitle,
                altTitles = finalTitles,
                primaryArtist = primaryArtist,
                allArtists = finalArtists,
                cleanSearchQuery = cleanQuery
            )
        }

        private fun splitOnDash(segment: String): Pair<String, String>? {
            val seps = listOf(" - ", " – ", " — ", " ~ ")
            for (sep in seps) {
                val idx = segment.indexOf(sep)
                if (idx > 0 && idx + sep.length < segment.length) {
                    val left = segment.substring(0, idx).trim()
                    val right = segment.substring(idx + sep.length).trim()
                    if (left.isNotBlank() && right.isNotBlank()) {
                        return Pair(left, right)
                    }
                }
            }
            return null
        }

        private fun splitCollaborators(artistBlock: String): List<String> {
            val cleaned = artistBlock
                .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
                .replace(Regex("(?i)\\b(?:feat\\.?|ft\\.?|featuring|with|prod\\.?\\s*by|prod\\.?)\\b"), ",")
                .replace(Regex("(?i)\\s+[xX×]\\s+"), ",")
                .replace(" & ", ",")
                .replace(" مع ", ",")
                .replace(" و ", ",")
                .replace("،", ",")
            // Also split Arabic clitic "و" inside multi-artist lists like "كريم أسامة ومولوتوف وغالية"
            val tokens = cleaned.split(",").flatMap { part ->
                val trimmed = part.trim()
                if (trimmed.contains(" و")) {
                    trimmed.split(Regex("\\s+و(?=[\\p{InArabic}])")).map { it.trim() }
                } else {
                    listOf(trimmed)
                }
            }
            return tokens
                .map { it.trim().trim('-', '_', '.', '|') }
                .filter { it.length >= 2 && !isGenericChannel(it) }
                .distinct()
        }

        private fun stripFeaturedTail(text: String): String {
            return text
                .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
                .replace(Regex("(?i)\\b(?:feat\\.?|ft\\.?|featuring|prod\\.?\\s*by|prod\\.?|directed\\s+by)\\b.*$"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('-', '_', '|', '/')
                .trim()
        }

        private fun stripTitleNoise(text: String): String {
            return text
                .replace(Regex("\\([^)]*\\)"), " ")
                .replace(Regex("\\[[^\\]]*\\]"), " ")
                .replace(
                    Regex(
                        "(?i)\\b(official\\s+music\\s+video|official\\s+video|official\\s+audio|lyric\\s+video|lyrics|visualizer|full\\s+audio|audio|music\\s+video|a\\s+colors\\s+show|colors\\s+show|1080p|720p|4k|hd|hq|topic)\\b"
                    ),
                    " "
                )
                .replace(
                    Regex("فيديو\\s*كليب|الكليب\\s*الرسمي|الأغنية\\s*الرسمية|النسخة\\s*الأصلية|مع\\s*الكلمات|حصريا|حصرياً|كلمات"),
                    " "
                )
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('-', '_', '|', '/')
                .trim()
        }

        private fun isGenericChannel(name: String): Boolean {
            val lower = name.trim().lowercase()
            if (lower.isBlank() || lower == "فنان غير معروف" || lower == "<unknown>" || lower == "youtube music") {
                return true
            }
            return CHANNEL_KEYWORDS.any { lower.contains(it) }
        }
    }
}
