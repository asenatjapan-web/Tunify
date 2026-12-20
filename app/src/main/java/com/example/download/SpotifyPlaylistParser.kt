package com.example.download

import android.util.Base64
import android.util.Log
import com.example.util.UrlSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

enum class SpotifyPlaylistErrorKind {
    INVALID_URL,
    NOT_A_PLAYLIST,
    PRIVATE_OR_UNAVAILABLE,
    EMPTY_PLAYLIST,
    NETWORK_ERROR
}

data class ParsedSpotifyTrack(
    val uid: String,
    val title: String,
    val artist: String,
    val durationMs: Long
)

data class ParsedSpotifyPlaylist(
    val playlistId: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val tracks: List<ParsedSpotifyTrack>
)

data class ParsedSpotifyPageResult(
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val totalCount: Int?,
    val tracks: List<ParsedSpotifyTrack>
)

sealed class SpotifyPlaylistFetchResult {
    data class Success(val playlist: ParsedSpotifyPlaylist) : SpotifyPlaylistFetchResult()
    data class Error(
        val kind: SpotifyPlaylistErrorKind,
        val message: String
    ) : SpotifyPlaylistFetchResult()
}

/**
 * Extracts public Spotify playlist metadata and complete paginated tracklists (100 to 5,000+ songs)
 * without requiring API keys or user login. Uses Spotify's anonymous web-player session tokens
 * with Pathfinder GraphQL & Web API pagination, falling back seamlessly to Embed Next.js / HTML.
 */
object SpotifyPlaylistParser {

    private const val TAG = "SpotifyPlaylistParser"
    private const val PAGE_LIMIT = 100
    private const val MAX_PAGINATION_TRACKS = 10_000
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    private const val PATHFINDER_FETCH_PLAYLIST_HASH =
        "9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e"
    private const val PATHFINDER_FETCH_CONTENTS_HASH =
        "9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e"
    private const val LEGACY_FETCH_PLAYLIST_HASH =
        "91d4c2bc3e0cd1bc672281c4f1f59f43ff55ba726ca04a45810d99bd091f3f0e"
    private const val LEGACY_FETCH_CONTENTS_HASH =
        "7982b11e21535cd2594badc40030b745671b61a1fa66766e569d45e6364f3422"

    @Volatile
    private var discoveredFetchPlaylistHash: String? = null

    @Volatile
    private var discoveredFetchContentsHash: String? = null

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            return if (v4.isNotEmpty()) v4 + all.filter { it !is Inet4Address } else all
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
        .connectTimeout(14, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val PLAYLIST_URL_REGEX = Regex(
        """(?i)(?:https?://)?(?:open\.)?spotify\.com/(?:intl-[a-z0-9-]+/)?(?:embed/)?playlist/([A-Za-z0-9]{10,40})"""
    )
    private val PLAYLIST_URI_REGEX = Regex(
        """(?i)^spotify:(?:user:[^:]+:)?playlist:([A-Za-z0-9]{10,40})$"""
    )
    private val NON_PLAYLIST_URL_REGEX = Regex(
        """(?i)(?:open\.spotify\.com/(?:intl-[a-z0-9-]+/)?(?:embed/)?(track|album|artist|episode|show)/[A-Za-z0-9]+|spotify:(track|album|artist|episode|show):[A-Za-z0-9]+)"""
    )
    private val NEXT_DATA_PATTERN = Pattern.compile(
        """<script[^>]*\bid=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val SESSION_SCRIPT_PATTERN = Pattern.compile(
        """<script[^>]*\bid=["']session["'][^>]*>(.*?)</script>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val INITIAL_STATE_PATTERN = Pattern.compile(
        """<script[^>]*\bid=["']initialState["'][^>]*>(.*?)</script>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )

    private data class AnonymousSession(
        val accessToken: String,
        val clientId: String,
        val clientToken: String?
    )

    fun isShortLink(rawInput: String): Boolean {
        val lower = rawInput.trim().lowercase()
        return lower.contains("spotify.link/") || lower.contains("spoti.fi/") || lower.contains("spotify.app.link/")
    }

    fun extractPlaylistId(rawInput: String?): String? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()

        PLAYLIST_URI_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }

        val normalized = extractFirstSpotifyToken(trimmed) ?: trimmed
        PLAYLIST_URI_REGEX.find(normalized)?.groupValues?.getOrNull(1)?.let { return it }
        PLAYLIST_URL_REGEX.find(normalized)?.groupValues?.getOrNull(1)?.let { return it }

        return null
    }

    fun detectNonPlaylistSpotifyKind(rawInput: String?): String? {
        if (rawInput.isNullOrBlank()) return null
        val match = NON_PLAYLIST_URL_REGEX.find(rawInput.trim()) ?: return null
        return match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.lowercase()
    }

    internal fun extractFirstSpotifyToken(rawText: String): String? {
        val tokens = rawText.split(Regex("\\s+"))
        return tokens.firstOrNull { token ->
            token.contains("spotify.com/", ignoreCase = true) ||
                token.contains("spotify.link/", ignoreCase = true) ||
                token.contains("spoti.fi/", ignoreCase = true) ||
                token.startsWith("spotify:", ignoreCase = true)
        }?.trimEnd(',', '.', ';', ')', ']')
    }

    suspend fun fetchPlaylist(
        rawInput: String,
        isArabic: Boolean,
        onProgress: ((fetched: Int, total: Int?) -> Unit)? = null
    ): SpotifyPlaylistFetchResult = withContext(Dispatchers.IO) {
        val cleanedToken = extractFirstSpotifyToken(rawInput.trim()) ?: rawInput.trim()
        if (cleanedToken.isBlank()) {
            return@withContext errorResult(SpotifyPlaylistErrorKind.INVALID_URL, isArabic)
        }

        var targetInput = cleanedToken
        var playlistId = extractPlaylistId(targetInput)

        if (playlistId == null && isShortLink(targetInput)) {
            val urlWithScheme = if (targetInput.startsWith("http://", true) || targetInput.startsWith("https://", true)) {
                targetInput
            } else {
                "https://$targetInput"
            }
            if (!UrlSecurityValidator.isSafePublicHttpUrl(urlWithScheme, resolveDns = false)) {
                return@withContext errorResult(SpotifyPlaylistErrorKind.INVALID_URL, isArabic)
            }
            val resolved = resolveRedirectUrl(urlWithScheme)
            if (!resolved.isNullOrBlank()) {
                targetInput = resolved
                playlistId = extractPlaylistId(resolved)
            } else {
                return@withContext errorResult(SpotifyPlaylistErrorKind.NETWORK_ERROR, isArabic)
            }
        }

        if (playlistId == null) {
            val kind = if (detectNonPlaylistSpotifyKind(targetInput) != null) {
                SpotifyPlaylistErrorKind.NOT_A_PLAYLIST
            } else {
                SpotifyPlaylistErrorKind.INVALID_URL
            }
            return@withContext errorResult(kind, isArabic)
        }

        var embedBaseline: ParsedSpotifyPlaylist? = null
        var embedHttpStatus = 0
        var embedPrivateHtml = false

        // 1. Fetch Web playlist HTML AND Embed HTML in parallel with retry resilience
        var webHtml = ""
        var embedHtml = ""
        var webHttpStatus = 0
        coroutineScope {
            val webDeferred = async(Dispatchers.IO) {
                val (code, body) = fetchSpotifyPageWithRetry("https://open.spotify.com/playlist/$playlistId", attempts = 2)
                webHttpStatus = code
                body
            }
            val embedDeferred = async(Dispatchers.IO) {
                val (code, body) = fetchSpotifyPageWithRetry("https://open.spotify.com/embed/playlist/$playlistId", attempts = 3)
                embedHttpStatus = code
                body
            }

            webHtml = webDeferred.await()
            embedHtml = embedDeferred.await()
            if (embedHtml.isNotBlank()) {
                embedBaseline = parseEmbedHtml(playlistId, embedHtml)
                embedPrivateHtml = embedBaseline == null && looksPrivateOrNotFoundHtml(embedHtml)
            }
        }

        // Parse initialState / Spotify.Entity baseline from web HTML if embed didn't return tracks
        val webBaseline = if (webHtml.isNotBlank()) {
            parseEmbedHtml(playlistId, webHtml)
                ?: parseInitialStateHtml(playlistId, webHtml)
                ?: parseWebPlaylistHtmlFallback(playlistId, webHtml)
        } else null

        val bestHtmlBaseline = listOfNotNull(embedBaseline, webBaseline)
            .maxByOrNull { it.tracks.size }

        if (bestHtmlBaseline != null) {
            onProgress?.invoke(bestHtmlBaseline.tracks.size, null)
        }

        // 2. Acquire anonymous web/embed accessToken and paginate ALL tracks (>100, e.g., 1,500+)
        val session = obtainAnonymousSession(webHtml = webHtml, embedHtml = embedHtml)
        if (session != null) {
            // Try Pathfinder GraphQL pagination first (returns complete tracklists for huge playlists)
            val pathfinderPlaylist = fetchFullPlaylistViaPathfinder(
                playlistId = playlistId,
                initialSession = session,
                webHtml = webHtml,
                metadataFallback = bestHtmlBaseline,
                onProgress = onProgress
            )
            if (pathfinderPlaylist != null && pathfinderPlaylist.tracks.size >= (bestHtmlBaseline?.tracks?.size ?: 0)) {
                return@withContext if (pathfinderPlaylist.tracks.isEmpty()) {
                    errorResult(SpotifyPlaylistErrorKind.EMPTY_PLAYLIST, isArabic)
                } else {
                    SpotifyPlaylistFetchResult.Success(pathfinderPlaylist)
                }
            }

            // Try Spotify Web API pagination (/playlists/{id}/tracks + /playlists/{id}/items)
            val webApiPlaylist = fetchFullPlaylistViaWebApi(
                playlistId = playlistId,
                session = session,
                metadataFallback = bestHtmlBaseline,
                onProgress = onProgress
            )
            if (webApiPlaylist != null && webApiPlaylist.tracks.size >= (bestHtmlBaseline?.tracks?.size ?: 0)) {
                return@withContext if (webApiPlaylist.tracks.isEmpty()) {
                    errorResult(SpotifyPlaylistErrorKind.EMPTY_PLAYLIST, isArabic)
                } else {
                    SpotifyPlaylistFetchResult.Success(webApiPlaylist)
                }
            }
        }

        // 3. Fallback: if HTML baseline exists, return it
        if (bestHtmlBaseline != null) {
            return@withContext if (bestHtmlBaseline.tracks.isEmpty()) {
                errorResult(SpotifyPlaylistErrorKind.EMPTY_PLAYLIST, isArabic)
            } else {
                SpotifyPlaylistFetchResult.Success(bestHtmlBaseline)
            }
        }

        if (embedHttpStatus in setOf(401, 403, 404, 410) ||
            webHttpStatus in setOf(401, 403, 404, 410) ||
            embedPrivateHtml ||
            (webHtml.isNotBlank() && looksPrivateOrNotFoundHtml(webHtml))
        ) {
            return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
        }

        return@withContext errorResult(SpotifyPlaylistErrorKind.NETWORK_ERROR, isArabic)
    }

    private suspend fun fetchSpotifyPageWithRetry(url: String, attempts: Int = 2): Pair<Int, String> {
        var lastStatus = 0
        val mobileUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
        for (attempt in 0 until attempts) {
            val ua = if (attempt % 2 == 0) USER_AGENT else mobileUa
            val res = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                    .header("Referer", "https://open.spotify.com/")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val body = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                    code to body
                }
            }.getOrNull()
            if (res != null) {
                lastStatus = res.first
                if (res.second.isNotBlank()) return res
                if (res.first in setOf(401, 403, 404, 410)) return res
            }
            if (attempt < attempts - 1) {
                delay(250L * (attempt + 1))
            }
        }
        return lastStatus to ""
    }

    internal fun extractSessionTokenPairFromEmbedHtml(html: String): Pair<String, String>? {
        if (html.isBlank()) return null
        val matcher = NEXT_DATA_PATTERN.matcher(html)
        if (!matcher.find()) return null
        val jsonText = matcher.group(1)?.trim().orEmpty()
        if (jsonText.isBlank()) return null
        return runCatching {
            val root = JSONObject(jsonText)
            val state = root.optJSONObject("props")
                ?.optJSONObject("pageProps")
                ?.optJSONObject("state")
            val settings = state?.optJSONObject("settings")
            val sessionObj = settings?.optJSONObject("session")
                ?: state?.optJSONObject("session")
            val token = sessionObj?.optString("accessToken", "")?.trim().orEmpty()
            val cid = settings?.optString("clientId", "")?.trim()
                ?.ifBlank { sessionObj?.optString("clientId", "")?.trim().orEmpty() }
                .orEmpty()
            if (token.isNotBlank()) token to cid else null
        }.getOrNull()
    }

    private suspend fun obtainAnonymousSession(webHtml: String, embedHtml: String = ""): AnonymousSession? {
        var accessToken = ""
        var clientId = ""

        // Source 1 (Primary): Embed __NEXT_DATA__ (`props.pageProps.state.settings.session.accessToken`)
        val embedTokenPair = extractSessionTokenPairFromEmbedHtml(embedHtml)
            ?: extractSessionTokenPairFromEmbedHtml(webHtml)
        if (embedTokenPair != null) {
            accessToken = embedTokenPair.first
            clientId = embedTokenPair.second
        }

        // Source 2: If embed page for target playlist failed or lacked token, fetch anonymous token from fallback embed seed
        if (accessToken.isBlank()) {
            val (_, seedHtml) = fetchSpotifyPageWithRetry(
                "https://open.spotify.com/embed/track/4uLU6hMCjMI75M1A2tKUQC",
                attempts = 2
            )
            extractSessionTokenPairFromEmbedHtml(seedHtml)?.let { pair ->
                accessToken = pair.first
                if (pair.second.isNotBlank()) clientId = pair.second
            }
        }

        // Source 3: <script id="session" type="application/json"> inside open.spotify.com/playlist/{id}
        if (accessToken.isBlank() && webHtml.isNotBlank()) {
            val m = SESSION_SCRIPT_PATTERN.matcher(webHtml)
            if (m.find()) {
                val jsonText = m.group(1)?.trim().orEmpty()
                if (jsonText.isNotBlank()) {
                    runCatching {
                        val sJson = JSONObject(jsonText)
                        accessToken = sJson.optString("accessToken", "").trim()
                        clientId = sJson.optString("clientId", "").trim()
                    }
                }
            }
        }

        // Source 4: Legacy https://open.spotify.com/get_access_token fallback
        if (accessToken.isBlank()) {
            val tokenEndpoints = listOf(
                "https://open.spotify.com/get_access_token?reason=transport&productType=web-player",
                "https://open.spotify.com/get_access_token?reason=init&productType=embed"
            )
            for (ep in tokenEndpoints) {
                runCatching {
                    val req = Request.Builder()
                        .url(ep)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("Referer", "https://open.spotify.com/")
                        .header("Origin", "https://open.spotify.com")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            val json = JSONObject(body)
                            val tok = json.optString("accessToken", "").trim()
                            val cid = json.optString("clientId", "").trim()
                            if (tok.isNotBlank()) {
                                accessToken = tok
                                if (cid.isNotBlank()) clientId = cid
                            }
                        }
                    }
                }
                if (accessToken.isNotBlank()) break
            }
        }

        if (accessToken.isBlank()) return null

        val effectiveClientId = clientId.ifBlank { "ab9ad0d96a624805a7d51e8868df1f97" }
        return AnonymousSession(
            accessToken = accessToken,
            clientId = effectiveClientId,
            clientToken = null
        )
    }

    private fun fetchSpotifyClientToken(clientId: String): String? {
        return runCatching {
            val payload = JSONObject().put(
                "client_data",
                JSONObject()
                    .put("client_version", "1.2.52.442.g0c6d56f8")
                    .put("client_id", clientId)
                    .put(
                        "js_sdk_data",
                        JSONObject()
                            .put("device_brand", "unknown")
                            .put("device_model", "unknown")
                            .put("os", "windows")
                            .put("os_version", "NT 10.0")
                            .put("device_id", java.util.UUID.randomUUID().toString())
                            .put("device_type", "computer")
                    )
            )
            val req = Request.Builder()
                .url("https://clienttoken.spotify.com/v1/clienttoken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optJSONObject("granted_token")?.optString("token")?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private data class PathfinderAttemptResult(
        val page: ParsedSpotifyPageResult?,
        val unauthorized: Boolean = false,
        val persistedQueryNotFound: Boolean = false
    )

    internal fun extractWebPlayerScriptUrls(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val regex = Regex("""https://open\.spotifycdn\.com/cdn/build/web-player/web-player\.[A-Za-z0-9_-]+\.js""")
        return regex.findAll(html).map { it.value }.distinct().toList()
    }

    internal fun extractOperationHashesFromJs(js: String): Pair<String?, String?> {
        if (js.isBlank()) return null to null
        val fetchPlRegex = Regex(""""fetchPlaylist"\s*,\s*"(?:query|mutation)"\s*,\s*"([0-9a-f]{64})"""")
        val fetchContRegex = Regex(""""fetchPlaylistContents"\s*,\s*"(?:query|mutation)"\s*,\s*"([0-9a-f]{64})"""")
        val plHash = fetchPlRegex.find(js)?.groupValues?.getOrNull(1)
        val contHash = fetchContRegex.find(js)?.groupValues?.getOrNull(1)
        return plHash to contHash
    }

    private suspend fun discoverLivePathfinderHashes(webHtml: String) {
        val candidateUrls = extractWebPlayerScriptUrls(webHtml).ifEmpty {
            val (_, rootHtml) = fetchSpotifyPageWithRetry("https://open.spotify.com/", attempts = 1)
            extractWebPlayerScriptUrls(rootHtml)
        }
        for (jsUrl in candidateUrls.take(2)) {
            val jsText = runCatching {
                val req = Request.Builder()
                    .url(jsUrl)
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            val (plHash, contHash) = extractOperationHashesFromJs(jsText)
            if (!plHash.isNullOrBlank()) discoveredFetchPlaylistHash = plHash
            if (!contHash.isNullOrBlank()) discoveredFetchContentsHash = contHash
            if (!plHash.isNullOrBlank() || !contHash.isNullOrBlank()) break
        }
    }

    private suspend fun fetchFullPlaylistViaPathfinder(
        playlistId: String,
        initialSession: AnonymousSession,
        webHtml: String,
        metadataFallback: ParsedSpotifyPlaylist?,
        onProgress: ((fetched: Int, total: Int?) -> Unit)?
    ): ParsedSpotifyPlaylist? = coroutineScope {
        var activeSession = initialSession
        var playlistHash = discoveredFetchPlaylistHash ?: PATHFINDER_FETCH_PLAYLIST_HASH
        var contentsHash = discoveredFetchContentsHash ?: PATHFINDER_FETCH_CONTENTS_HASH

        suspend fun fetchPageWithFallbacks(
            offset: Int,
            limit: Int,
            preferContentsOp: Boolean
        ): ParsedSpotifyPageResult? {
            val op = if (preferContentsOp) "fetchPlaylistContents" else "fetchPlaylist"
            val primaryHash = if (preferContentsOp) contentsHash else playlistHash
            val secondaryHash = if (preferContentsOp) LEGACY_FETCH_CONTENTS_HASH else LEGACY_FETCH_PLAYLIST_HASH

            var res = fetchPathfinderPage(playlistId, offset, limit, op, primaryHash, activeSession)
            if (res.unauthorized) {
                val fresh = obtainAnonymousSession(webHtml = "", embedHtml = "")
                if (fresh != null) {
                    activeSession = fresh.copy(
                        clientToken = fresh.clientToken ?: fetchSpotifyClientToken(fresh.clientId)
                    )
                    res = fetchPathfinderPage(playlistId, offset, limit, op, primaryHash, activeSession)
                }
            }
            if (res.persistedQueryNotFound || (res.page == null && offset == 0)) {
                if (discoveredFetchPlaylistHash == null) {
                    discoverLivePathfinderHashes(webHtml)
                    discoveredFetchPlaylistHash?.let { playlistHash = it }
                    discoveredFetchContentsHash?.let { contentsHash = it }
                    val refreshedHash = if (preferContentsOp) contentsHash else playlistHash
                    if (refreshedHash != primaryHash) {
                        val liveRes = fetchPathfinderPage(playlistId, offset, limit, op, refreshedHash, activeSession)
                        if (liveRes.page != null) return liveRes.page
                    }
                }
                if (secondaryHash != primaryHash) {
                    val altRes = fetchPathfinderPage(playlistId, offset, limit, op, secondaryHash, activeSession)
                    if (altRes.page != null) return altRes.page
                }
                // Cross-op fallback
                val otherOp = if (preferContentsOp) "fetchPlaylist" else "fetchPlaylistContents"
                val otherHash = if (preferContentsOp) playlistHash else contentsHash
                val crossRes = fetchPathfinderPage(playlistId, offset, limit, otherOp, otherHash, activeSession)
                if (crossRes.page != null) return crossRes.page
            }
            return res.page
        }

        val page0 = fetchPageWithFallbacks(offset = 0, limit = PAGE_LIMIT, preferContentsOp = false)
            ?: return@coroutineScope null

        val totalExpected = (page0.totalCount ?: page0.tracks.size).coerceAtMost(MAX_PAGINATION_TRACKS)
        val collectedByOffset = java.util.TreeMap<Int, List<ParsedSpotifyTrack>>()
        collectedByOffset[0] = page0.tracks
        onProgress?.invoke(page0.tracks.size, page0.totalCount)

        if (totalExpected > PAGE_LIMIT && page0.tracks.isNotEmpty()) {
            val remainingOffsets = mutableListOf<Int>()
            var off = PAGE_LIMIT
            while (off < totalExpected) {
                remainingOffsets.add(off)
                off += PAGE_LIMIT
            }

            val missingOffsets = mutableListOf<Int>()
            var consecutiveEmptyChunks = 0

            // Controlled concurrency of 3 pages per batch with gentle pacing to load 1,500+ tracks cleanly
            for ((chunkIdx, chunk) in remainingOffsets.chunked(3).withIndex()) {
                if (chunkIdx > 0) delay(120L)
                val pages = chunk.map { pageOffset ->
                    async(Dispatchers.IO) {
                        pageOffset to fetchPageWithFallbacks(
                            offset = pageOffset,
                            limit = PAGE_LIMIT,
                            preferContentsOp = true
                        )
                    }
                }.awaitAll()

                var chunkAdded = 0
                for ((pageOffset, pageRes) in pages) {
                    if (pageRes != null && pageRes.tracks.isNotEmpty()) {
                        collectedByOffset[pageOffset] = pageRes.tracks
                        chunkAdded++
                    } else {
                        missingOffsets.add(pageOffset)
                    }
                }
                val currentCount = collectedByOffset.values.sumOf { it.size }
                onProgress?.invoke(currentCount, page0.totalCount)
                if (chunkAdded > 0) {
                    consecutiveEmptyChunks = 0
                } else {
                    consecutiveEmptyChunks++
                    if (consecutiveEmptyChunks >= 5) {
                        val nextIdx = (chunkIdx + 1) * 3
                        if (nextIdx < remainingOffsets.size) {
                            missingOffsets.addAll(remainingOffsets.subList(nextIdx, remainingOffsets.size))
                        }
                        break
                    }
                }
            }

            // Gap-filling sequential recovery for any skipped offsets (including 50-item half splits on stubborn buckets)
            if (missingOffsets.isNotEmpty()) {
                for (missOff in missingOffsets) {
                    delay(240L)
                    val recovered = fetchPageWithFallbacks(
                        offset = missOff,
                        limit = PAGE_LIMIT,
                        preferContentsOp = true
                    )
                    if (recovered != null && recovered.tracks.isNotEmpty()) {
                        collectedByOffset[missOff] = recovered.tracks
                    } else {
                        val halfA = fetchPageWithFallbacks(missOff, PAGE_LIMIT / 2, true)
                        delay(150L)
                        val halfB = fetchPageWithFallbacks(missOff + PAGE_LIMIT / 2, PAGE_LIMIT / 2, true)
                        val merged = (halfA?.tracks.orEmpty()) + (halfB?.tracks.orEmpty())
                        if (merged.isNotEmpty()) {
                            collectedByOffset[missOff] = merged
                        }
                    }
                    onProgress?.invoke(collectedByOffset.values.sumOf { it.size }, page0.totalCount)
                }
            }
        }

        val allTracks = collectedByOffset.values.flatten().mapIndexed { idx, t ->
            t.copy(uid = "${idx}_${t.uid.substringAfter("_", t.uid)}")
        }
        ParsedSpotifyPlaylist(
            playlistId = playlistId,
            title = page0.title.ifBlank { metadataFallback?.title ?: "Spotify Playlist" },
            subtitle = page0.subtitle.ifBlank { metadataFallback?.subtitle.orEmpty() },
            coverUrl = page0.coverUrl ?: metadataFallback?.coverUrl,
            tracks = allTracks
        )
    }

    private suspend fun fetchPathfinderPage(
        playlistId: String,
        offset: Int,
        limit: Int,
        operationName: String,
        shaHash: String,
        session: AnonymousSession
    ): PathfinderAttemptResult {
        val variablesJson = JSONObject()
            .put("uri", "spotify:playlist:$playlistId")
            .put("offset", offset)
            .put("limit", limit)
        if (operationName == "fetchPlaylist") {
            variablesJson.put("enableWatchFeedEntrypoint", false)
        }
        val extensionsJson = JSONObject().put(
            "persistedQuery",
            JSONObject().put("version", 1).put("sha256Hash", shaHash)
        )
        val url = "https://api-partner.spotify.com/pathfinder/v1/query" +
            "?operationName=$operationName" +
            "&variables=${URLEncoder.encode(variablesJson.toString(), "UTF-8")}" +
            "&extensions=${URLEncoder.encode(extensionsJson.toString(), "UTF-8")}"

        var sawUnauthorized = false
        var sawPersistedQueryError = false

        for (attempt in 0..2) {
            var retryDelayMs = 0L
            var shouldStop = false
            val outcome = runCatching {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer ${session.accessToken}")
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .header("app-platform", "WebPlayer")
                    .header("spotify-app-version", "1.2.52.442.g0c6d56f8")
                    .header("Origin", "https://open.spotify.com")
                    .header("Referer", "https://open.spotify.com/")
                if (!session.clientToken.isNullOrBlank()) {
                    reqBuilder.header("client-token", session.clientToken)
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    when {
                        resp.code == 429 -> {
                            val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 8L) ?: (attempt + 1L)
                            retryDelayMs = waitSec * 1000L
                            null
                        }
                        resp.code == 401 -> {
                            sawUnauthorized = true
                            shouldStop = true
                            null
                        }
                        resp.code >= 500 -> {
                            retryDelayMs = 450L * (attempt + 1)
                            null
                        }
                        !resp.isSuccessful -> {
                            shouldStop = true
                            null
                        }
                        else -> {
                            val rawBody = resp.body?.string().orEmpty()
                            if (rawBody.contains("PersistedQueryNotFound", ignoreCase = true)) {
                                sawPersistedQueryError = true
                                shouldStop = true
                                null
                            } else {
                                parsePathfinderPlaylistJson(rawBody, offset).also { parsed ->
                                    if (parsed == null) retryDelayMs = 350L
                                }
                            }
                        }
                    }
                }
            }.getOrElse {
                // Transient network IOException / timeout -> retry with backoff
                retryDelayMs = 450L * (attempt + 1)
                null
            }

            if (outcome != null) return PathfinderAttemptResult(page = outcome)
            if (shouldStop) break
            if (attempt < 2) {
                delay(if (retryDelayMs > 0L) retryDelayMs else 400L * (attempt + 1))
            }
        }
        return PathfinderAttemptResult(
            page = null,
            unauthorized = sawUnauthorized,
            persistedQueryNotFound = sawPersistedQueryError
        )
    }

    private suspend fun fetchFullPlaylistViaWebApi(
        playlistId: String,
        session: AnonymousSession,
        metadataFallback: ParsedSpotifyPlaylist?,
        onProgress: ((fetched: Int, total: Int?) -> Unit)?
    ): ParsedSpotifyPlaylist? = coroutineScope {
        val page0Meta = fetchWebApiHeaderAndFirstPage(playlistId, session) ?: return@coroutineScope null
        val totalExpected = (page0Meta.totalCount ?: page0Meta.tracks.size).coerceAtMost(MAX_PAGINATION_TRACKS)
        val collectedByOffset = java.util.TreeMap<Int, List<ParsedSpotifyTrack>>()
        collectedByOffset[0] = page0Meta.tracks
        onProgress?.invoke(page0Meta.tracks.size, page0Meta.totalCount)

        if (totalExpected > page0Meta.tracks.size && page0Meta.tracks.isNotEmpty()) {
            val remainingOffsets = mutableListOf<Int>()
            var off = page0Meta.tracks.size.coerceAtLeast(PAGE_LIMIT)
            while (off < totalExpected) {
                remainingOffsets.add(off)
                off += PAGE_LIMIT
            }

            for (chunk in remainingOffsets.chunked(3)) {
                val pages = chunk.map { pageOffset ->
                    async(Dispatchers.IO) {
                        pageOffset to fetchWebApiTracksPage(playlistId, pageOffset, PAGE_LIMIT, session)
                    }
                }.awaitAll()

                var anyAdded = false
                for ((pageOffset, pageRes) in pages) {
                    if (pageRes != null && pageRes.tracks.isNotEmpty()) {
                        collectedByOffset[pageOffset] = pageRes.tracks
                        anyAdded = true
                    }
                }
                val currentCount = collectedByOffset.values.sumOf { it.size }
                onProgress?.invoke(currentCount, page0Meta.totalCount)
                if (!anyAdded) break
            }
        }

        val allTracks = collectedByOffset.values.flatten().mapIndexed { idx, t ->
            t.copy(uid = "${idx}_${t.uid.substringAfter("_", t.uid)}")
        }
        ParsedSpotifyPlaylist(
            playlistId = playlistId,
            title = page0Meta.title.ifBlank { metadataFallback?.title ?: "Spotify Playlist" },
            subtitle = page0Meta.subtitle.ifBlank { metadataFallback?.subtitle.orEmpty() },
            coverUrl = page0Meta.coverUrl ?: metadataFallback?.coverUrl,
            tracks = allTracks
        )
    }

    private fun fetchWebApiHeaderAndFirstPage(
        playlistId: String,
        session: AnonymousSession
    ): ParsedSpotifyPageResult? {
        val urls = listOf(
            "https://api.spotify.com/v1/playlists/$playlistId?additional_types=track&market=from_token",
            "https://api.spotify.com/v1/playlists/$playlistId?additional_types=track&market=US",
            "https://api.spotify.com/v1/playlists/$playlistId/tracks?offset=0&limit=$PAGE_LIMIT&additional_types=track&market=from_token"
        )
        for (url in urls) {
            val parsed = executeWebApiJsonRequest(url, session) { body ->
                parseWebApiPlaylistJson(body, offset = 0)
            }
            if (parsed != null && parsed.tracks.isNotEmpty()) return parsed
        }
        return null
    }

    private suspend fun fetchWebApiTracksPage(
        playlistId: String,
        offset: Int,
        limit: Int,
        session: AnonymousSession
    ): ParsedSpotifyPageResult? {
        val urls = listOf(
            "https://api.spotify.com/v1/playlists/$playlistId/tracks?offset=$offset&limit=$limit&additional_types=track&market=from_token",
            "https://api.spotify.com/v1/playlists/$playlistId/items?offset=$offset&limit=$limit&additional_types=track&market=from_token"
        )
        for (attempt in 0..2) {
            for (url in urls) {
                var rateLimitWaitMs = 0L
                val parsed = executeWebApiJsonRequest(
                    url = url,
                    session = session,
                    onRateLimit = { wait -> rateLimitWaitMs = wait }
                ) { body ->
                    parseWebApiPlaylistJson(body, offset = offset)
                }
                if (parsed != null && parsed.tracks.isNotEmpty()) return parsed
                if (rateLimitWaitMs > 0L) {
                    delay(rateLimitWaitMs)
                }
            }
        }
        return null
    }

    private fun <T> executeWebApiJsonRequest(
        url: String,
        session: AnonymousSession,
        onRateLimit: ((Long) -> Unit)? = null,
        parser: (String) -> T?
    ): T? {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${session.accessToken}")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://open.spotify.com")
                .header("Referer", "https://open.spotify.com/")
            if (!session.clientToken.isNullOrBlank()) {
                reqBuilder.header("client-token", session.clientToken)
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 8L) ?: 2L
                    onRateLimit?.invoke(waitSec * 1000L)
                    return@use null
                }
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                parser(body)
            }
        }.getOrNull()
    }

    internal fun parsePathfinderPlaylistJson(jsonText: String, offset: Int = 0): ParsedSpotifyPageResult? {
        if (jsonText.isBlank()) return null
        return try {
            val root = JSONObject(jsonText)
            val data = root.optJSONObject("data") ?: return null
            val playlistV2 = data.optJSONObject("playlistV2") ?: return null
            val typeName = playlistV2.optString("__typename", "")
            if (typeName.equals("NotFound", ignoreCase = true) || typeName.equals("GenericError", ignoreCase = true)) {
                return null
            }

            val title = cleanSpotifyText(playlistV2.optString("name", ""))
            val ownerName = cleanSpotifyText(
                playlistV2.optJSONObject("ownerV2")?.optJSONObject("data")?.optString("name", "").orEmpty()
            )
            val coverUrl = playlistV2.optJSONObject("images")
                ?.optJSONArray("items")
                ?.optJSONObject(0)
                ?.optJSONArray("sources")
                ?.optJSONObject(0)
                ?.optString("url")
                ?.takeIf { it.isNotBlank() }

            val content = playlistV2.optJSONObject("content") ?: playlistV2
            val totalCount = content.optInt("totalCount", -1).takeIf { it >= 0 }
            val items = content.optJSONArray("items") ?: JSONArray()

            val tracks = mutableListOf<ParsedSpotifyTrack>()
            for (i in 0 until items.length()) {
                val entry = items.optJSONObject(i) ?: continue
                val uidRaw = entry.optString("uid", "")
                val itemV2 = entry.optJSONObject("itemV2")?.optJSONObject("data")
                    ?: entry.optJSONObject("item")?.optJSONObject("data")
                    ?: continue
                val trackName = cleanSpotifyText(itemV2.optString("name", ""))
                if (trackName.isBlank()) continue

                val artistsArr = itemV2.optJSONObject("artists")?.optJSONArray("items")
                    ?: itemV2.optJSONObject("firstArtist")?.optJSONArray("items")
                val artistNames = mutableListOf<String>()
                if (artistsArr != null) {
                    for (a in 0 until artistsArr.length()) {
                        val aObj = artistsArr.optJSONObject(a) ?: continue
                        val aName = cleanSpotifyText(
                            aObj.optJSONObject("profile")?.optString("name", "")
                                ?.ifBlank { aObj.optString("name", "") }
                                .orEmpty()
                        )
                        if (aName.isNotBlank()) artistNames.add(aName)
                    }
                }
                if (artistNames.isEmpty()) {
                    val podcastCreator = cleanSpotifyText(
                        itemV2.optJSONObject("podcastV2")?.optJSONObject("data")?.optString("name", "")
                            ?.ifBlank { itemV2.optJSONObject("show")?.optString("name", "").orEmpty() }
                            .orEmpty()
                    )
                    if (podcastCreator.isNotBlank()) artistNames.add(podcastCreator)
                }
                val artist = artistNames.joinToString(", ").ifBlank { "Unknown Artist" }
                val durMs = itemV2.optJSONObject("trackDuration")?.optLong("totalMilliseconds", 0L)
                    ?: itemV2.optJSONObject("duration")?.optLong("totalMilliseconds", 0L)
                    ?: 0L
                val uri = itemV2.optString("uri", "")
                val uidBase = uidRaw.ifBlank { uri }.ifBlank { "${trackName}_$artist" }

                tracks.add(
                    ParsedSpotifyTrack(
                        uid = "${offset + i}_$uidBase",
                        title = trackName,
                        artist = artist,
                        durationMs = durMs.coerceAtLeast(0L)
                    )
                )
            }

            ParsedSpotifyPageResult(
                title = title,
                subtitle = ownerName,
                coverUrl = coverUrl,
                totalCount = totalCount,
                tracks = tracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "Pathfinder parse error: ${e.message}")
            null
        }
    }

    internal fun parseWebApiPlaylistJson(jsonText: String, offset: Int = 0): ParsedSpotifyPageResult? {
        if (jsonText.isBlank()) return null
        return try {
            val root = JSONObject(jsonText)
            val title = cleanSpotifyText(root.optString("name", ""))
            val owner = cleanSpotifyText(root.optJSONObject("owner")?.optString("display_name", "").orEmpty())
            val cover = root.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }

            val tracksObj = root.optJSONObject("tracks") ?: root
            val totalCount = tracksObj.optInt("total", -1).takeIf { it >= 0 }
            val items = tracksObj.optJSONArray("items") ?: JSONArray()
            val tracks = parseTracksArray(items, offsetBase = offset)

            ParsedSpotifyPageResult(
                title = title,
                subtitle = owner,
                coverUrl = cover,
                totalCount = totalCount,
                tracks = tracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "Web API parse error: ${e.message}")
            null
        }
    }

    internal fun parseInitialStateHtml(playlistId: String, html: String): ParsedSpotifyPlaylist? {
        if (html.isBlank()) return null
        return runCatching {
            val m = INITIAL_STATE_PATTERN.matcher(html)
            if (!m.find()) return null
            val b64 = m.group(1)?.trim().orEmpty()
            if (b64.isBlank()) return null
            val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val root = JSONObject(decoded)
            val entity = root.optJSONObject("entities")
                ?.optJSONObject("items")
                ?.optJSONObject("spotify:playlist:$playlistId")
                ?: return null
            val title = cleanSpotifyText(entity.optString("name", "")).ifBlank { "Spotify Playlist" }
            val owner = cleanSpotifyText(
                entity.optJSONObject("ownerV2")?.optJSONObject("data")?.optString("name", "").orEmpty()
            )
            val cover = entity.optJSONObject("images")
                ?.optJSONArray("items")?.optJSONObject(0)
                ?.optJSONArray("sources")?.optJSONObject(0)
                ?.optString("url")?.takeIf { it.isNotBlank() }
            val pf = parsePathfinderPlaylistJson(
                JSONObject().put("data", JSONObject().put("playlistV2", entity)).toString(),
                offset = 0
            )
            val tracks = pf?.tracks.orEmpty()
            if (tracks.isEmpty()) null
            else ParsedSpotifyPlaylist(
                playlistId = playlistId,
                title = title,
                subtitle = owner,
                coverUrl = cover,
                tracks = tracks
            )
        }.getOrNull()
    }

    internal fun extractSpotifyUrlFromHtml(html: String): String? {
        if (html.isBlank()) return null
        val urlRegex = Regex(
            """(?i)(https?://open\.spotify\.com/(?:intl-[a-z0-9-]+/)?(?:embed/)?(?:playlist|track|album|artist|episode|show)/[A-Za-z0-9]+)"""
        )
        urlRegex.find(html)?.groupValues?.getOrNull(1)?.let { return it }

        val appUriRegex = Regex(
            """(?i)spotify:(?:user:[^:"'\s<>]+:)?(playlist|track|album|artist|episode|show):([A-Za-z0-9]{10,40})"""
        )
        appUriRegex.find(html)?.let { match ->
            val kind = match.groupValues[1].lowercase()
            val id = match.groupValues[2]
            return "https://open.spotify.com/$kind/$id"
        }

        val slashAppUriRegex = Regex(
            """(?i)spotify://(playlist|track|album|artist|episode|show)/([A-Za-z0-9]{10,40})"""
        )
        slashAppUriRegex.find(html)?.let { match ->
            val kind = match.groupValues[1].lowercase()
            val id = match.groupValues[2]
            return "https://open.spotify.com/$kind/$id"
        }
        return null
    }

    private suspend fun resolveRedirectUrl(shortUrl: String): String? {
        repeat(2) { attempt ->
            try {
                val req = Request.Builder()
                    .url(shortUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    if (extractPlaylistId(finalUrl) != null || detectNonPlaylistSpotifyKind(finalUrl) != null) {
                        return finalUrl
                    }
                    val html = resp.body?.string().orEmpty()
                    extractSpotifyUrlFromHtml(html)?.let { return it }
                    if (resp.isSuccessful && !isShortLink(finalUrl)) {
                        return finalUrl
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to resolve short Spotify link $shortUrl (attempt $attempt): ${e.message}")
            }
            if (attempt == 0) delay(250L)
        }
        return null
    }

    internal fun parseEmbedHtml(playlistId: String, html: String): ParsedSpotifyPlaylist? {
        if (html.isBlank()) return null
        val matcher = NEXT_DATA_PATTERN.matcher(html)
        if (!matcher.find()) return null
        val jsonText = matcher.group(1)?.trim().orEmpty()
        if (jsonText.isBlank()) return null
        return parseEmbedNextDataJson(playlistId, jsonText)
    }

    internal fun parseEmbedNextDataJson(playlistId: String, jsonText: String): ParsedSpotifyPlaylist? {
        return try {
            val root = JSONObject(jsonText)
            val pageProps = root.optJSONObject("props")?.optJSONObject("pageProps") ?: return null
            val statusCode = pageProps.optInt("status", 200)
            if (statusCode == 401 || statusCode == 403 || statusCode == 404) {
                return null
            }

            val stateData = pageProps.optJSONObject("state")?.optJSONObject("data")
            val entity = stateData?.optJSONObject("entity")
                ?: pageProps.optJSONObject("entity")
                ?: return null

            val typeStr = entity.optString("type", "")
            if (typeStr.isNotBlank() && !typeStr.equals("playlist", ignoreCase = true)) {
                return null
            }

            val playlistTitle = cleanSpotifyText(
                entity.optString("name", "")
                    .ifBlank { entity.optString("title", "") }
            ).ifBlank { "Spotify Playlist" }

            val subtitle = cleanSpotifyText(
                entity.optString("subtitle", "")
                    .ifBlank {
                        entity.optJSONObject("owner")?.optString("display_name", "").orEmpty()
                    }
            )

            val coverUrl = extractCoverUrl(entity)
            val tracksArray = entity.optJSONArray("trackList")
                ?: entity.optJSONObject("tracks")?.optJSONArray("items")
                ?: JSONArray()

            val tracks = parseTracksArray(tracksArray)
            ParsedSpotifyPlaylist(
                playlistId = playlistId,
                title = playlistTitle,
                subtitle = subtitle,
                coverUrl = coverUrl,
                tracks = tracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing Spotify __NEXT_DATA__: ${e.message}")
            null
        }
    }

    internal fun parseWebPlaylistHtmlFallback(playlistId: String, html: String): ParsedSpotifyPlaylist? {
        if (html.isBlank()) return null
        return try {
            val entityMarker = "Spotify.Entity = "
            val markerIdx = html.indexOf(entityMarker)
            if (markerIdx >= 0) {
                val jsonStart = html.indexOf('{', markerIdx)
                if (jsonStart >= 0) {
                    val jsonEnd = findMatchingJsonBrace(html, jsonStart)
                    if (jsonEnd > jsonStart) {
                        val entityJson = JSONObject(html.substring(jsonStart, jsonEnd + 1))
                        val title = cleanSpotifyText(entityJson.optString("name", "")).ifBlank { "Spotify Playlist" }
                        val ownerName = cleanSpotifyText(entityJson.optJSONObject("owner")?.optString("display_name", "").orEmpty())
                        val cover = entityJson.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
                        val items = entityJson.optJSONObject("tracks")?.optJSONArray("items") ?: JSONArray()
                        val tracks = parseTracksArray(items)
                        return ParsedSpotifyPlaylist(
                            playlistId = playlistId,
                            title = title,
                            subtitle = ownerName,
                            coverUrl = cover,
                            tracks = tracks
                        )
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "Web fallback parse error: ${e.message}")
            null
        }
    }

    private fun parseTracksArray(array: JSONArray, offsetBase: Int = 0): List<ParsedSpotifyTrack> {
        val result = mutableListOf<ParsedSpotifyTrack>()
        for (i in 0 until array.length()) {
            val rawObj = array.optJSONObject(i) ?: continue
            val obj = rawObj.optJSONObject("track") ?: rawObj.optJSONObject("item") ?: rawObj

            val rawTitle = obj.optString("title", "")
                .ifBlank { obj.optString("name", "") }
            val cleanTitle = cleanSpotifyText(rawTitle)
            if (cleanTitle.isBlank()) continue

            val subtitleArtists = cleanSpotifyText(obj.optString("subtitle", ""))
            val arrayArtists = extractArtistsFromArray(obj.optJSONArray("artists"))
            val artist = subtitleArtists.ifBlank { arrayArtists }.ifBlank { "Unknown Artist" }

            val durationMs = when {
                obj.has("duration") -> obj.optLong("duration", 0L)
                obj.has("duration_ms") -> obj.optLong("duration_ms", 0L)
                else -> 0L
            }.coerceAtLeast(0L)

            val uidBase = obj.optString("uid", "")
                .ifBlank { obj.optString("uri", "") }
                .ifBlank { obj.optString("id", "") }
                .ifBlank { "${cleanTitle}_${artist}" }

            result.add(
                ParsedSpotifyTrack(
                    uid = "${offsetBase + i}_$uidBase",
                    title = cleanTitle,
                    artist = artist,
                    durationMs = durationMs
                )
            )
        }
        return result
    }

    private fun extractArtistsFromArray(artistsArray: JSONArray?): String {
        if (artistsArray == null || artistsArray.length() == 0) return ""
        val names = mutableListOf<String>()
        for (i in 0 until artistsArray.length()) {
            val item = artistsArray.optJSONObject(i)
            val name = item?.optString("name", "") ?: artistsArray.optString(i, "")
            val cleaned = cleanSpotifyText(name)
            if (cleaned.isNotBlank()) names.add(cleaned)
        }
        return names.joinToString(", ")
    }

    private fun extractCoverUrl(entity: JSONObject): String? {
        val coverSources = entity.optJSONObject("coverArt")?.optJSONArray("sources")
        if (coverSources != null && coverSources.length() > 0) {
            val preferred = coverSources.optJSONObject(0)?.optString("url").orEmpty()
            if (preferred.isNotBlank()) return preferred
        }
        val visualImages = entity.optJSONObject("visualIdentity")?.optJSONArray("image")
        if (visualImages != null && visualImages.length() > 0) {
            val url = visualImages.optJSONObject(0)?.optString("url").orEmpty()
            if (url.isNotBlank()) return url
        }
        val images = entity.optJSONArray("images")
        if (images != null && images.length() > 0) {
            val url = images.optJSONObject(0)?.optString("url").orEmpty()
            if (url.isNotBlank()) return url
        }
        return null
    }

    private fun cleanSpotifyText(raw: String): String {
        return raw
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun looksPrivateOrNotFoundHtml(html: String): Boolean {
        val lower = html.lowercase()
        return lower.contains("page not found") ||
            lower.contains("couldn't find that playlist") ||
            lower.contains("this playlist is private") ||
            lower.contains("something went wrong")
    }

    private fun findMatchingJsonBrace(text: String, startIdx: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIdx until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    internal fun errorResult(kind: SpotifyPlaylistErrorKind, isArabic: Boolean): SpotifyPlaylistFetchResult.Error {
        val msg = when (kind) {
            SpotifyPlaylistErrorKind.INVALID_URL -> if (isArabic) {
                "يرجى لصق رابط قائمة تشغيل Spotify صالح (مثل open.spotify.com/playlist/...)."
            } else {
                "Please paste a valid Spotify playlist link (e.g. open.spotify.com/playlist/...)."
            }
            SpotifyPlaylistErrorKind.NOT_A_PLAYLIST -> if (isArabic) {
                "هذا رابط أغنية أو ألبوم وليس قائمة تشغيل. يمكنك استيراد الأغاني الفردية من شاشة استيراد الروابط، أو لصق رابط Playlist هنا."
            } else {
                "This looks like a Spotify track or album link rather than a playlist. Please paste a Spotify Playlist URL."
            }
            SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE -> if (isArabic) {
                "هذه القائمة خاصة أو غير متاحة حالياً. تأكد من أن القائمة عامة (Public) على Spotify ثم أعد المحاولة."
            } else {
                "This playlist appears to be private or unavailable. Make sure it is set to Public on Spotify and try again."
            }
            SpotifyPlaylistErrorKind.EMPTY_PLAYLIST -> if (isArabic) {
                "قائمة التشغيل هذه لا تحتوي على أي أغانٍ."
            } else {
                "This Spotify playlist doesn't contain any tracks."
            }
            SpotifyPlaylistErrorKind.NETWORK_ERROR -> if (isArabic) {
                "تعذر الاتصال بخوادم Spotify الآن. تحقق من اتصالك بالإنترنت وأعد المحاولة."
            } else {
                "Unable to reach Spotify right now. Check your internet connection and try again."
            }
        }
        return SpotifyPlaylistFetchResult.Error(kind, msg)
    }
}
