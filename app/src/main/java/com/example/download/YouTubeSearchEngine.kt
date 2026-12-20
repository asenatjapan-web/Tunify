package com.example.download

import android.util.Log
import com.example.model.MusicResultType
import com.example.model.YouTubeSearchResult
import com.example.util.SearchRanker
import com.example.util.SearchRanker.RawSearchCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * High-Speed, Original-Only YouTube Music Search Engine:
 * - 10-minute in-memory session cache (0ms repeat searches).
 * - True cancellable OkHttp calls (immediately aborts stale in-flight HTTP calls on new typing).
 * - Parallel mirror racing (`3500ms` timeout per mirror) across YouTube InnerTube JSON API,
 *   Piped music mirrors, and Invidious mirrors, remembering the fastest healthy mirror.
 * - Strict original-track hard-filtering and official channel/topic ranking via `SearchRanker`.
 */
class YouTubeSearchEngine(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()
) {
    private val userAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private data class CacheEntry(
        val results: List<YouTubeSearchResult>,
        val rawCandidates: List<RawSearchCandidate>,
        val timestampMs: Long
    )

    data class ArtistSpotlightInfo(
        val artistName: String,
        val avatarUrl: String = "",
        val subscriberCountText: String? = null,
        val descriptionSnippet: String? = null,
        val isVerified: Boolean = false,
        val channelId: String? = null
    )

    data class ArtistProfileData(
        val artistName: String,
        val spotlight: ArtistSpotlightInfo? = null,
        val popularTracks: List<YouTubeSearchResult> = emptyList(),
        val latestReleases: List<YouTubeSearchResult> = emptyList(),
        val latestSingle: YouTubeSearchResult? = null
    )

    companion object {
        private const val TAG = "YouTubeSearchEngine"
        private const val CACHE_TTL_MS = 10L * 60L * 1000L // 10 minutes
        private const val MIRROR_TIMEOUT_MS = 3500L
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        // Shared across instances so repeated searches from Search, Follows, or AI Vibe hit 0ms cache
        private val searchCache = ConcurrentHashMap<String, CacheEntry>()
        private val artistAvatarCache = ConcurrentHashMap<String, String>()
        private val artistSpotlightCache = ConcurrentHashMap<String, ArtistSpotlightInfo>()
        private val artistProfileCache = ConcurrentHashMap<String, Pair<Long, ArtistProfileData>>()

        @Volatile
        private var fastestHealthySource: String = "innertube"

        private val PIPED_SEARCH_MIRRORS = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.ducks.party",
            "https://pipedapi.leptons.xyz"
        )

        private val INVIDIOUS_SEARCH_MIRRORS = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be"
        )
    }

    /**
     * Searches specifically for official original songs, albums, or artists.
     * Cached in memory for 10 minutes; aborts immediately if cancelled.
     */
    suspend fun search(
        query: String,
        resultType: MusicResultType = MusicResultType.SONGS
    ): Result<List<YouTubeSearchResult>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.success(emptyList())
        }

        val cacheKey = "${resultType.name}|${cleanQuery.lowercase()}"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { entry ->
            if (now - entry.timestampMs < CACHE_TTL_MS) {
                return@withContext Result.success(entry.results)
            } else {
                searchCache.remove(cacheKey)
            }
        }

        try {
            val rawCandidates = fetchRawCandidatesFast(cleanQuery, resultType)
            if (rawCandidates.isEmpty()) {
                return@withContext Result.success(emptyList())
            }

            val rankedRaw = SearchRanker.filterAndRank(rawCandidates, cleanQuery, resultType)
            val displayResults = rankedRaw.map { SearchRanker.toDisplayResult(it, resultType) }

            if (displayResults.isNotEmpty()) {
                searchCache[cacheKey] = CacheEntry(
                    results = displayResults,
                    rawCandidates = rankedRaw,
                    timestampMs = System.currentTimeMillis()
                )
            }

            Result.success(displayResults)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Search failed for '$cleanQuery'", e)
            Result.failure(e)
        }
    }

    /**
     * Returns raw ranked search candidates (with exact durationSeconds & raw official flags)
     * for strict metadata-to-YouTube verification (e.g. Spotify URLs / AI Vibe Discovery).
     */
    suspend fun searchRawCandidates(
        query: String,
        resultType: MusicResultType = MusicResultType.SONGS,
        preserveExactQuery: Boolean = false
    ): List<RawSearchCandidate> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()

        val cacheKey = "${resultType.name}|${if (preserveExactQuery) "exact|" else ""}${cleanQuery.lowercase()}"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { entry ->
            if (now - entry.timestampMs < CACHE_TTL_MS && entry.rawCandidates.isNotEmpty()) {
                return@withContext entry.rawCandidates
            }
        }

        val raw = fetchRawCandidatesFast(cleanQuery, resultType, preserveExactQuery)
        val ranked = SearchRanker.filterAndRank(raw, cleanQuery, resultType)
        if (ranked.isNotEmpty()) {
            searchCache[cacheKey] = CacheEntry(
                results = ranked.map { SearchRanker.toDisplayResult(it, resultType) },
                rawCandidates = ranked,
                timestampMs = System.currentTimeMillis()
            )
        }
        ranked
    }

    /**
     * Fetches the artist's real YouTube Channel / Official Artist Avatar URL.
     * Priority:
     * 1. InnerTube Channel Search (`params = EgIQAg%3D%3D`) parsing `channelRenderer`
     * 2. InnerTube Track Search parsing `channelThumbnailSupportedRenderers` on `videoRenderer`
     * 3. Piped `/search?filter=channels` mirror fallback
     */
    suspend fun fetchYouTubeArtistAvatar(artistName: String): String? = withContext(Dispatchers.IO) {
        val clean = artistName
            .replace(Regex("""\((?:feat|ft|with|official|audio|remix).*?\)|\[.*?\]""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (clean.isBlank()) return@withContext null

        val key = clean.lowercase()
        artistAvatarCache[key]?.let { return@withContext it }

        val normalizedQuery = com.example.util.ArtistNormalizer.canonicalArtistId(clean)

        // 1. InnerTube Channel-filtered search
        val channelFilterAvatar = runCatching {
            withTimeoutOrNull(4200L) {
                fetchInnerTubeChannelAvatar(query = clean, canonicalQuery = normalizedQuery, channelOnly = true)
            }
        }.getOrNull()
        if (!channelFilterAvatar.isNullOrBlank()) {
            artistAvatarCache[key] = channelFilterAvatar
            return@withContext channelFilterAvatar
        }

        // 2. InnerTube general search (extracts channelRenderer OR owner channelThumbnailWithLinkRenderer)
        val generalAvatar = runCatching {
            withTimeoutOrNull(4200L) {
                fetchInnerTubeChannelAvatar(query = "$clean official", canonicalQuery = normalizedQuery, channelOnly = false)
            }
        }.getOrNull()
        if (!generalAvatar.isNullOrBlank()) {
            artistAvatarCache[key] = generalAvatar
            return@withContext generalAvatar
        }

        // 3. Piped channel search fallback
        for (mirror in PIPED_SEARCH_MIRRORS.take(2)) {
            val pipedAvatar = runCatching {
                withTimeoutOrNull(3200L) {
                    val encoded = URLEncoder.encode(clean, "UTF-8")
                    val req = Request.Builder()
                        .url("$mirror/search?q=$encoded&filter=channels")
                        .header("User-Agent", userAgent)
                        .header("Accept", "application/json")
                        .build()
                    val body = executeCancellableString(req) ?: return@withTimeoutOrNull null
                    val items = JSONObject(body).optJSONArray("items") ?: return@withTimeoutOrNull null
                    for (i in 0 until minOf(items.length(), 4)) {
                        val obj = items.optJSONObject(i) ?: continue
                        val thumb = normalizeAvatarUrl(obj.optString("thumbnail", ""))
                        if (thumb.isNotBlank()) return@withTimeoutOrNull thumb
                    }
                    null
                }
            }.getOrNull()
            if (!pipedAvatar.isNullOrBlank()) {
                artistAvatarCache[key] = pipedAvatar
                return@withContext pipedAvatar
            }
        }

        null
    }

    private suspend fun fetchInnerTubeChannelAvatar(
        query: String,
        canonicalQuery: String,
        channelOnly: Boolean
    ): String? {
        val payload = JSONObject().apply {
            put("query", query)
            if (channelOnly) {
                put("params", "EgIQAg%3D%3D")
            }
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20240726.00.00")
                        put("hl", "en")
                        put("gl", "EG")
                    }
                )
            )
        }
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .build()

        val body = executeCancellableString(request) ?: return null
        val root = JSONObject(body)
        val contents = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnSearchResultsRenderer")
            ?.optJSONObject("primaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?: return null

        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE

        for (i in 0 until contents.length()) {
            val items = contents.optJSONObject(i)
                ?.optJSONObject("itemSectionRenderer")
                ?.optJSONArray("contents")
                ?: continue

            for (j in 0 until items.length()) {
                val item = items.optJSONObject(j) ?: continue

                // Case A: Dedicated channelRenderer (highest authority)
                val channel = item.optJSONObject("channelRenderer")
                if (channel != null) {
                    val channelTitle = channel.optJSONObject("title")?.optString("simpleText").orEmpty()
                        .ifBlank {
                            channel.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
                        }
                    val thumbs = channel.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    val rawThumb = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                    } else ""
                    val url = normalizeAvatarUrl(rawThumb)
                    if (url.isNotBlank()) {
                        val badges = channel.optJSONArray("ownerBadges")
                        var score = 50
                        if (badges != null) {
                            for (b in 0 until badges.length()) {
                                val style = badges.optJSONObject(b)
                                    ?.optJSONObject("metadataBadgeRenderer")
                                    ?.optString("style", "").orEmpty()
                                if (style.contains("ARTIST", true)) score += 60
                                else if (style.contains("VERIFIED", true)) score += 30
                            }
                        }
                        val chanCanon = com.example.util.ArtistNormalizer.canonicalArtistId(channelTitle)
                        if (canonicalQuery.isNotBlank() && chanCanon == canonicalQuery) score += 80
                        else if (canonicalQuery.isNotBlank() && (chanCanon.contains(canonicalQuery) || canonicalQuery.contains(chanCanon))) score += 35
                        if (score > bestScore) {
                            bestScore = score
                            bestUrl = url
                        }
                    }
                }

                // Case B: videoRenderer -> owner channel avatar
                val video = item.optJSONObject("videoRenderer")
                if (video != null) {
                    val ownerName = video.optJSONObject("ownerText")
                        ?.optJSONArray("runs")
                        ?.optJSONObject(0)
                        ?.optString("text", "")
                        .orEmpty()
                    val thumbs = video.optJSONObject("channelThumbnailSupportedRenderers")
                        ?.optJSONObject("channelThumbnailWithLinkRenderer")
                        ?.optJSONObject("thumbnail")
                        ?.optJSONArray("thumbnails")
                    val rawThumb = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                    } else ""
                    val url = normalizeAvatarUrl(rawThumb)
                    if (url.isNotBlank()) {
                        val ownerCanon = com.example.util.ArtistNormalizer.canonicalArtistId(ownerName)
                        var score = 10
                        if (canonicalQuery.isNotBlank() && (ownerCanon == canonicalQuery || ownerCanon.contains(canonicalQuery))) {
                            score += 45
                        }
                        val badges = video.optJSONArray("ownerBadges")
                        if (badges != null) {
                            for (b in 0 until badges.length()) {
                                val style = badges.optJSONObject(b)
                                    ?.optJSONObject("metadataBadgeRenderer")
                                    ?.optString("style", "").orEmpty()
                                if (style.contains("ARTIST", true)) score += 40
                                else if (style.contains("VERIFIED", true)) score += 20
                            }
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestUrl = url
                        }
                    }
                }
            }
        }
        return bestUrl
    }

    /**
     * Fetches real artist metadata from YouTube's official channel search (`channelRenderer`)
     * for the Spotify-style "About the Artist" card: high-res avatar, verified badge, subscriber count, and bio snippet.
     */
    suspend fun fetchArtistSpotlight(artistName: String): ArtistSpotlightInfo? = withContext(Dispatchers.IO) {
        val clean = artistName
            .replace(Regex("""\((?:feat|ft|with|official|audio|remix).*?\)|\[.*?\]""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (clean.isBlank() || com.example.util.ArtistNormalizer.isUnknownArtist(clean)) return@withContext null

        val key = clean.lowercase()
        artistSpotlightCache[key]?.let { return@withContext it }

        val canonicalQuery = com.example.util.ArtistNormalizer.canonicalArtistId(clean)
        val spotlight = runCatching {
            withTimeoutOrNull(4500L) {
                fetchInnerTubeChannelSpotlight(query = clean, canonicalQuery = canonicalQuery)
            }
        }.getOrNull()

        if (spotlight != null) {
            artistSpotlightCache[key] = spotlight
            if (spotlight.avatarUrl.isNotBlank()) {
                artistAvatarCache[key] = spotlight.avatarUrl
            }
            return@withContext spotlight
        }

        val fallbackAvatar = fetchYouTubeArtistAvatar(clean).orEmpty()
        if (fallbackAvatar.isNotBlank()) {
            val info = ArtistSpotlightInfo(
                artistName = clean,
                avatarUrl = fallbackAvatar,
                isVerified = false
            )
            artistSpotlightCache[key] = info
            return@withContext info
        }
        null
    }

    /**
     * Loads full Spotify-style Artist Profile data:
     * - Official channel spotlight (high-res avatar, verified badge, subscribers, bio, channelId)
     * - Ranked original Popular tracks
     * - Chronological Latest Releases directly from the artist's YouTube channel Videos tab
     *   (filtering out fan remixes, covers, slowed versions, and shorts)
     */
    suspend fun fetchArtistProfile(artistName: String): ArtistProfileData = withContext(Dispatchers.IO) {
        val clean = artistName
            .replace(Regex("""\((?:feat|ft|with|official|audio|remix).*?\)|\[.*?\]""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (clean.isBlank() || com.example.util.ArtistNormalizer.isUnknownArtist(clean)) {
            return@withContext ArtistProfileData(artistName = artistName.trim())
        }

        val cacheKey = clean.lowercase()
        val now = System.currentTimeMillis()
        artistProfileCache[cacheKey]?.let { (cachedAt, cachedData) ->
            if (now - cachedAt < CACHE_TTL_MS &&
                (cachedData.popularTracks.isNotEmpty() || cachedData.latestReleases.isNotEmpty())
            ) {
                return@withContext cachedData
            }
        }

        coroutineScope {
            val spotlightDeferred = async { runCatching { fetchArtistSpotlight(clean) }.getOrNull() }
            val popularDeferred = async {
                runCatching {
                    search("$clean official audio", MusicResultType.SONGS).getOrDefault(emptyList())
                }.getOrDefault(emptyList())
            }
            val latestSearchFallbackDeferred = async {
                runCatching {
                    search("$clean new song", MusicResultType.SONGS).getOrDefault(emptyList())
                }.getOrDefault(emptyList())
            }

            val spotlight = spotlightDeferred.await()
            val popularRaw = popularDeferred.await()
            val cleanCanon = com.example.util.ArtistNormalizer.canonicalArtistId(clean)

            val popularSorted = popularRaw
                .distinctBy { it.id.ifBlank { it.url } }
                .sortedByDescending { item ->
                    val artCanon = com.example.util.ArtistNormalizer.canonicalArtistId(item.artist)
                    val titleMatch = item.title.contains(clean, ignoreCase = true)
                    when {
                        cleanCanon.isNotBlank() && (artCanon == cleanCanon || artCanon.contains(cleanCanon) || cleanCanon.contains(artCanon)) -> 2
                        titleMatch -> 1
                        else -> 0
                    }
                }
                .take(15)

            val channelUploads = spotlight?.channelId?.takeIf { it.isNotBlank() }?.let { cid ->
                runCatching {
                    withTimeoutOrNull(4500L) {
                        fetchChannelLatestVideos(cid, spotlight.artistName.ifBlank { clean })
                    }.orEmpty()
                }.getOrDefault(emptyList())
            }.orEmpty()

            val fallbackReleases = (latestSearchFallbackDeferred.await() + popularSorted)
                .distinctBy { it.id.ifBlank { it.url } }

            val finalLatest = if (channelUploads.isNotEmpty()) {
                channelUploads.take(15)
            } else {
                fallbackReleases.take(15)
            }

            val finalPopular = popularSorted.ifEmpty { finalLatest.take(10) }
            val latestSingle = finalLatest.firstOrNull() ?: finalPopular.firstOrNull()

            val profile = ArtistProfileData(
                artistName = spotlight?.artistName?.ifBlank { clean } ?: clean,
                spotlight = spotlight,
                popularTracks = finalPopular,
                latestReleases = finalLatest,
                latestSingle = latestSingle
            )
            if (finalPopular.isNotEmpty() || finalLatest.isNotEmpty()) {
                artistProfileCache[cacheKey] = System.currentTimeMillis() to profile
            }
            profile
        }
    }

    private suspend fun fetchChannelLatestVideos(
        channelId: String,
        artistName: String
    ): List<YouTubeSearchResult> {
        val payload = JSONObject().apply {
            put("browseId", channelId)
            put("params", "EgZ2aWRlb3PyBgQKAjoA") // Official Channel "Videos" chronological newest-first
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20240726.00.00")
                        put("hl", "en")
                        put("gl", "EG")
                    }
                )
            )
        }
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .build()

        val body = executeCancellableString(request) ?: return emptyList()
        return parseInnerTubeChannelBrowseJson(JSONObject(body), artistName)
    }

    internal fun parseInnerTubeChannelBrowseJson(
        root: JSONObject,
        artistName: String
    ): List<YouTubeSearchResult> {
        val chronological = mutableListOf<YouTubeSearchResult>()
        val seenIds = mutableSetOf<String>()

        fun processVideoObj(video: JSONObject) {
            val videoId = video.optString("videoId", "").trim()
            if (videoId.length != 11 || !seenIds.add(videoId)) return

            // Skip Shorts / Reels explicitly
            if (video.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true) return

            val titleObj = video.optJSONObject("title")
            val rawTitle = titleObj?.optString("simpleText").orEmpty().ifBlank {
                val runs = titleObj?.optJSONArray("runs")
                buildString {
                    if (runs != null) {
                        for (r in 0 until runs.length()) {
                            append(runs.optJSONObject(r)?.optString("text").orEmpty())
                        }
                    }
                }
            }.trim()
            if (rawTitle.isBlank()) return

            // Duration check: exclude shorts (< 60s) and long live sets/compilations (> 10m)
            var durationText = video.optJSONObject("lengthText")?.optString("simpleText").orEmpty().trim()
            if (durationText.isBlank()) {
                val overlays = video.optJSONArray("thumbnailOverlays")
                if (overlays != null) {
                    for (k in 0 until overlays.length()) {
                        val overlayTime = overlays.optJSONObject(k)
                            ?.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                        val style = overlayTime?.optString("style").orEmpty()
                        if (style.equals("SHORTS", ignoreCase = true)) return
                        val text = overlayTime?.optJSONObject("text")?.optString("simpleText").orEmpty().trim()
                        if (text.isNotBlank()) {
                            durationText = text
                            break
                        }
                    }
                }
            }
            val durationSec = SearchRanker.parseDurationTextToSeconds(durationText)
            if (durationSec in 1L..59L || durationSec > 600L) return

            // Filter out unwanted fan remixes / covers / slowed / live unless artist name itself implies it
            if (SearchRanker.hasUnrequestedVariant(rawTitle, artistName, artistName)) return

            val thumbs = video.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                normalizeAvatarUrl(thumbs.optJSONObject(thumbs.length() - 1)?.optString("url"))
            } else {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

            val cand = RawSearchCandidate(
                videoId = videoId,
                rawTitle = rawTitle,
                rawChannel = artistName,
                durationSeconds = durationSec,
                durationText = durationText.ifBlank { SearchRanker.formatSeconds(durationSec) },
                thumbnailUrl = thumbUrl,
                isOfficialArtistChannel = true,
                isVerifiedChannel = true
            )
            chronological.add(SearchRanker.toDisplayResult(cand, MusicResultType.SONGS))
        }

        fun walkJson(node: Any?) {
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("videoRenderer")?.let { processVideoObj(it) }
                    node.optJSONObject("gridVideoRenderer")?.let { processVideoObj(it) }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k != "videoRenderer" && k != "gridVideoRenderer") {
                            walkJson(node.opt(k))
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walkJson(node.opt(i))
                    }
                }
            }
        }

        walkJson(root.optJSONObject("contents"))
        return chronological
    }

    private suspend fun fetchInnerTubeChannelSpotlight(
        query: String,
        canonicalQuery: String
    ): ArtistSpotlightInfo? {
        val payload = JSONObject().apply {
            put("query", query)
            put("params", "EgIQAg%3D%3D")
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20240726.00.00")
                        put("hl", "en")
                        put("gl", "EG")
                    }
                )
            )
        }
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .build()

        val body = executeCancellableString(request) ?: return null
        val root = JSONObject(body)
        val contents = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnSearchResultsRenderer")
            ?.optJSONObject("primaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?: return null

        var bestInfo: ArtistSpotlightInfo? = null
        var bestScore = Int.MIN_VALUE

        for (i in 0 until contents.length()) {
            val items = contents.optJSONObject(i)
                ?.optJSONObject("itemSectionRenderer")
                ?.optJSONArray("contents")
                ?: continue

            for (j in 0 until items.length()) {
                val channel = items.optJSONObject(j)?.optJSONObject("channelRenderer") ?: continue
                val channelTitle = channel.optJSONObject("title")?.optString("simpleText").orEmpty()
                    .ifBlank {
                        channel.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
                    }
                    .trim()
                val thumbs = channel.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                val rawThumb = if (thumbs != null && thumbs.length() > 0) {
                    thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                } else ""
                val url = normalizeAvatarUrl(rawThumb, targetSize = 800)

                val badges = channel.optJSONArray("ownerBadges")
                var score = 50
                var isVerified = false
                if (badges != null) {
                    for (b in 0 until badges.length()) {
                        val style = badges.optJSONObject(b)
                            ?.optJSONObject("metadataBadgeRenderer")
                            ?.optString("style", "").orEmpty()
                        if (style.contains("ARTIST", true)) {
                            score += 60
                            isVerified = true
                        } else if (style.contains("VERIFIED", true)) {
                            score += 30
                            isVerified = true
                        }
                    }
                }
                val chanCanon = com.example.util.ArtistNormalizer.canonicalArtistId(channelTitle)
                if (canonicalQuery.isNotBlank() && chanCanon == canonicalQuery) score += 80
                else if (canonicalQuery.isNotBlank() && (chanCanon.contains(canonicalQuery) || canonicalQuery.contains(chanCanon))) score += 35

                val subsText = channel.optJSONObject("subscriberCountText")?.optString("simpleText").orEmpty()
                    .ifBlank {
                        channel.optJSONObject("videoCountText")?.optString("simpleText").orEmpty()
                    }
                    .trim()
                    .takeIf { it.isNotBlank() }

                val descRuns = channel.optJSONObject("descriptionSnippet")?.optJSONArray("runs")
                val descText = if (descRuns != null) {
                    buildString {
                        for (r in 0 until descRuns.length()) {
                            append(descRuns.optJSONObject(r)?.optString("text").orEmpty())
                        }
                    }.trim().takeIf { it.isNotBlank() }
                } else null

                val resolvedChannelId = channel.optString("channelId", "").trim()
                    .ifBlank {
                        channel.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("browseEndpoint")
                            ?.optString("browseId", "")
                            .orEmpty()
                            .trim()
                    }
                    .takeIf { it.isNotBlank() }

                if (score > bestScore && (url.isNotBlank() || subsText != null || descText != null)) {
                    bestScore = score
                    bestInfo = ArtistSpotlightInfo(
                        artistName = channelTitle.ifBlank { query },
                        avatarUrl = url,
                        subscriberCountText = subsText,
                        descriptionSnippet = descText,
                        isVerified = isVerified,
                        channelId = resolvedChannelId
                    )
                }
            }
        }
        return bestInfo
    }

    internal fun normalizeAvatarUrl(raw: String?, targetSize: Int = 400): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        val withScheme = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            else -> trimmed
        }
        return withScheme.replace(Regex("""=s\d+-c-"""), "=s$targetSize-c-")
    }

    private fun buildRefinedQuery(cleanQuery: String, resultType: MusicResultType): String {
        val hasArabic = cleanQuery.any { it in '\u0600'..'\u06FF' }
        val userWantsVariant = SearchRanker.queryExplicitlyRequestsVariant(cleanQuery)
        return when (resultType) {
            MusicResultType.SONGS -> {
                if (hasArabic || userWantsVariant) {
                    cleanQuery
                } else {
                    val alreadyQualified = listOf("official", "audio", "song", "music", "track", "topic")
                        .any { cleanQuery.contains(it, ignoreCase = true) }
                    if (!alreadyQualified && cleanQuery.length <= 28) {
                        "$cleanQuery official audio"
                    } else {
                        cleanQuery
                    }
                }
            }
            MusicResultType.ALBUMS -> {
                val albumKeywords = listOf("album", "ألبوم", "كامل", "full album")
                if (albumKeywords.none { cleanQuery.contains(it, ignoreCase = true) }) {
                    if (hasArabic) "$cleanQuery ألبوم" else "$cleanQuery full album"
                } else cleanQuery
            }
            MusicResultType.ARTISTS -> {
                val artistKeywords = listOf("artist", "فنان", "مطرب", "songs", "أغاني")
                if (artistKeywords.none { cleanQuery.contains(it, ignoreCase = true) }) {
                    if (hasArabic) "$cleanQuery أغاني" else "$cleanQuery songs"
                } else cleanQuery
            }
            MusicResultType.ALL -> cleanQuery
        }
    }

    /**
     * Races the fastest healthy search sources in parallel (`Promise.any` equivalent in Kotlin Coroutines)
     * with a strict 3500ms timeout per source. Never blocks sequentially on dead mirrors!
     */
    private suspend fun fetchRawCandidatesFast(
        cleanQuery: String,
        resultType: MusicResultType,
        preserveExactQuery: Boolean = false
    ): List<RawSearchCandidate> = coroutineScope {
        val refinedQuery = if (preserveExactQuery) cleanQuery else buildRefinedQuery(cleanQuery, resultType)

        // Build ordered racing tasks: prioritize fastest healthy source + InnerTube + top Piped/Invidious mirrors
        val racers = mutableListOf<Pair<String, suspend () -> List<RawSearchCandidate>>>()
        racers.add("innertube" to { searchViaInnerTubeJson(refinedQuery) })
        PIPED_SEARCH_MIRRORS.take(2).forEach { mirror ->
            racers.add(mirror to { searchViaPipedMirror(mirror, refinedQuery, resultType) })
        }
        INVIDIOUS_SEARCH_MIRRORS.take(2).forEach { mirror ->
            racers.add(mirror to { searchViaInvidiousMirror(mirror, refinedQuery) })
        }

        // Put remembered fastest healthy source first
        val preferred = fastestHealthySource
        val sortedRacers = racers.sortedByDescending { if (it.first == preferred) 1 else 0 }

        // Race all fast JSON sources simultaneously; accept the FIRST non-empty valid response immediately!
        val resultChannel = Channel<Pair<String, List<RawSearchCandidate>>>(Channel.BUFFERED)
        val jobs = sortedRacers.map { (sourceId, fetcher) ->
            launch(Dispatchers.IO) {
                val list = withTimeoutOrNull(MIRROR_TIMEOUT_MS) {
                    try {
                        fetcher()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        emptyList()
                    }
                }.orEmpty()
                if (list.isNotEmpty()) {
                    resultChannel.trySend(sourceId to list)
                }
            }
        }

        // Close channel automatically if all racing jobs finish with empty results
        val watcher = launch(Dispatchers.IO) {
            jobs.forEach { it.join() }
            resultChannel.close()
        }

        val winner = resultChannel.receiveCatching().getOrNull()
        // Immediately cancel all slower in-flight HTTP calls once the fastest mirror wins!
        watcher.cancel()
        jobs.forEach { it.cancel() }
        resultChannel.close()

        if (winner != null && winner.second.isNotEmpty()) {
            fastestHealthySource = winner.first
            return@coroutineScope winner.second
        }

        // Last-resort fallback: YouTube HTML search (still cancellable + 5000ms bounded)
        withTimeoutOrNull(5000L) {
            searchViaYouTubeHtml(refinedQuery)
        }.orEmpty()
    }

    /**
     * Ultra-fast YouTube InnerTube `/youtubei/v1/search` JSON API.
     * Much faster and smaller than HTML scraping, and includes `ownerBadges` (Official Artist Channel!).
     */
    private suspend fun searchViaInnerTubeJson(query: String): List<RawSearchCandidate> {
        val payload = JSONObject().apply {
            put("query", query)
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20240726.00.00")
                        put("hl", "en")
                        put("gl", "EG")
                    }
                )
            )
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
            .header("Origin", "https://www.youtube.com")
            .build()

        val body = executeCancellableString(request) ?: return emptyList()
        return parseInnerTubeSearchJson(JSONObject(body))
    }

    private suspend fun searchViaPipedMirror(
        baseUrl: String,
        query: String,
        resultType: MusicResultType
    ): List<RawSearchCandidate> {
        val filter = if (resultType == MusicResultType.SONGS) "music_songs" else "videos"
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$baseUrl/search?q=$encoded&filter=$filter")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()

        val body = executeCancellableString(req) ?: return emptyList()
        val json = JSONObject(body)
        val items = json.optJSONArray("items") ?: return emptyList()

        val out = mutableListOf<RawSearchCandidate>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url", "")
            val videoId = AudioDownloadManager.extractYouTubeId("https://www.youtube.com$rawUrl")
                ?: rawUrl.substringAfter("v=", "").substringBefore("&").takeIf { it.length == 11 }
                ?: continue
            val title = obj.optString("title", "").trim()
            if (title.isBlank()) continue
            val uploader = obj.optString("uploaderName", "").trim()
            val durationSec = obj.optLong("duration", 0L).coerceAtLeast(0L)
            val thumb = obj.optString("thumbnail", "").ifBlank {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }
            val verified = obj.optBoolean("uploaderVerified", false)
            val isShort = obj.optBoolean("isShort", false)
            if (isShort) continue

            out.add(
                RawSearchCandidate(
                    videoId = videoId,
                    rawTitle = title,
                    rawChannel = uploader,
                    durationSeconds = durationSec,
                    durationText = SearchRanker.formatSeconds(durationSec),
                    thumbnailUrl = thumb,
                    isOfficialArtistChannel = verified && filter == "music_songs",
                    isVerifiedChannel = verified
                )
            )
        }
        return out
    }

    private suspend fun searchViaInvidiousMirror(
        baseUrl: String,
        query: String
    ): List<RawSearchCandidate> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$baseUrl/api/v1/search?q=$encoded&type=video")
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()

        val body = executeCancellableString(req) ?: return emptyList()
        val arr = JSONArray(body)

        val out = mutableListOf<RawSearchCandidate>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val videoId = obj.optString("videoId", "").trim()
            if (videoId.length != 11) continue
            val title = obj.optString("title", "").trim()
            if (title.isBlank()) continue
            val author = obj.optString("author", "").trim()
            val verified = obj.optBoolean("authorVerified", false)
            val durationSec = obj.optLong("lengthSeconds", 0L).coerceAtLeast(0L)
            val thumbs = obj.optJSONArray("videoThumbnails")
            var thumbUrl = ""
            if (thumbs != null && thumbs.length() > 0) {
                thumbUrl = thumbs.optJSONObject(0)?.optString("url", "") ?: ""
            }
            if (thumbUrl.isBlank()) {
                thumbUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }

            out.add(
                RawSearchCandidate(
                    videoId = videoId,
                    rawTitle = title,
                    rawChannel = author,
                    durationSeconds = durationSec,
                    durationText = SearchRanker.formatSeconds(durationSec),
                    thumbnailUrl = thumbUrl,
                    isOfficialArtistChannel = verified && (author.endsWith("Topic", true) || author.contains("VEVO", true)),
                    isVerifiedChannel = verified
                )
            )
        }
        return out
    }

    private suspend fun searchViaYouTubeHtml(query: String): List<RawSearchCandidate> {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("https://www.youtube.com/results?search_query=$encodedQuery")
            .header("User-Agent", userAgent)
            .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
            .build()

        val html = executeCancellableString(request) ?: return emptyList()
        val pattern = Pattern.compile("var ytInitialData = (\\{.*?\\});</script>", Pattern.DOTALL)
        val matcher = pattern.matcher(html)
        if (!matcher.find()) return emptyList()
        val jsonStr = matcher.group(1) ?: return emptyList()
        return parseInnerTubeSearchJson(JSONObject(jsonStr))
    }

    private fun parseInnerTubeSearchJson(root: JSONObject): List<RawSearchCandidate> {
        val results = mutableListOf<RawSearchCandidate>()
        try {
            val contents = root.optJSONObject("contents")
                ?.optJSONObject("twoColumnSearchResultsRenderer")
                ?.optJSONObject("primaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")
                ?: return results

            for (i in 0 until contents.length()) {
                val section = contents.optJSONObject(i)?.optJSONObject("itemSectionRenderer")
                val items = section?.optJSONArray("contents") ?: continue

                for (j in 0 until items.length()) {
                    val item = items.optJSONObject(j) ?: continue
                    val video = item.optJSONObject("videoRenderer") ?: continue

                    val videoId = video.optString("videoId", "").trim()
                    if (videoId.length != 11) continue

                    // Title (RAW)
                    val titleRuns = video.optJSONObject("title")?.optJSONArray("runs")
                    val rawTitle = buildString {
                        if (titleRuns != null) {
                            for (r in 0 until titleRuns.length()) {
                                append(titleRuns.optJSONObject(r)?.optString("text", "").orEmpty())
                            }
                        }
                    }.trim()
                    if (rawTitle.isBlank()) continue

                    // Channel / Artist (RAW - preserves "- Topic" and "VEVO" for ranking!)
                    val ownerRuns = video.optJSONObject("ownerText")?.optJSONArray("runs")
                    val rawChannel = ownerRuns?.optJSONObject(0)?.optString("text", "")?.trim().orEmpty()

                    // Detect Official Artist Channel & Verified Badges
                    var isOfficialArtist = false
                    var isVerified = false
                    val badges = video.optJSONArray("ownerBadges")
                    if (badges != null) {
                        for (b in 0 until badges.length()) {
                            val badgeObj = badges.optJSONObject(b)?.optJSONObject("metadataBadgeRenderer")
                            val style = badgeObj?.optString("style", "").orEmpty()
                            val tooltip = badgeObj?.optString("tooltip", "").orEmpty()
                            if (style.contains("ARTIST", ignoreCase = true) ||
                                tooltip.contains("Official Artist", ignoreCase = true)
                            ) {
                                isOfficialArtist = true
                                isVerified = true
                            } else if (style.contains("VERIFIED", ignoreCase = true) ||
                                tooltip.contains("Verified", ignoreCase = true)
                            ) {
                                isVerified = true
                            }
                        }
                    }

                    // Duration
                    val durationText = video.optJSONObject("lengthText")?.optString("simpleText", "").orEmpty()
                    val durationSec = SearchRanker.parseDurationTextToSeconds(durationText)

                    // Thumbnail
                    val thumbs = video.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    var thumbUrl = ""
                    if (thumbs != null && thumbs.length() > 0) {
                        thumbUrl = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "").orEmpty()
                    }
                    if (thumbUrl.isBlank()) {
                        thumbUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    }

                    results.add(
                        RawSearchCandidate(
                            videoId = videoId,
                            rawTitle = rawTitle,
                            rawChannel = rawChannel,
                            durationSeconds = durationSec,
                            durationText = durationText,
                            thumbnailUrl = thumbUrl,
                            isOfficialArtistChannel = isOfficialArtist,
                            isVerifiedChannel = isVerified
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Gracefully ignore partial parse issues
        }
        return results
    }

    /**
     * Convenience wrapper delegating to SearchRanker for ranking YouTubeSearchResult lists directly.
     */
    fun rankAndFilterMusicResults(
        items: List<YouTubeSearchResult>,
        query: String,
        resultType: MusicResultType = MusicResultType.SONGS
    ): List<YouTubeSearchResult> {
        val raw = items.map { item ->
            RawSearchCandidate(
                videoId = item.id,
                rawTitle = item.title,
                rawChannel = item.artist,
                durationSeconds = SearchRanker.parseDurationTextToSeconds(item.duration),
                durationText = item.duration,
                thumbnailUrl = item.thumbnailUrl
            )
        }
        return SearchRanker.filterAndRank(raw, query, resultType)
            .map { SearchRanker.toDisplayResult(it, resultType) }
    }

    /**
     * Executes an OkHttp Request with immediate coroutine cancellation support (`call.cancel()`),
     * acting as an exact AbortController for stale search queries.
     */
    private suspend fun executeCancellableString(request: Request): String? =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                try {
                    call.cancel()
                } catch (_: Exception) {}
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!cont.isActive) return
                        if (!resp.isSuccessful) {
                            cont.resume(null)
                            return
                        }
                        try {
                            cont.resume(resp.body?.string())
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            })
        }
}
