package com.example.download

import android.util.Log
import com.example.util.UrlSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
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

sealed class SpotifyPlaylistFetchResult {
    data class Success(val playlist: ParsedSpotifyPlaylist) : SpotifyPlaylistFetchResult()
    data class Error(
        val kind: SpotifyPlaylistErrorKind,
        val message: String
    ) : SpotifyPlaylistFetchResult()
}

/**
 * Extracts public Spotify playlist metadata and tracklists using Spotify's embed/web payload
 * without requiring API keys or login, handling localization prefixes, URI links, and shortlinks.
 */
object SpotifyPlaylistParser {

    private const val TAG = "SpotifyPlaylistParser"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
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
        """<script\s+id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )

    fun isShortLink(rawInput: String): Boolean {
        val lower = rawInput.trim().lowercase()
        return lower.contains("spotify.link/") || lower.contains("spoti.fi/") || lower.contains("spotify.app.link/")
    }

    fun extractPlaylistId(rawInput: String?): String? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()

        PLAYLIST_URI_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }

        // Support users pasting extra text around a link (e.g., WhatsApp/Spotify share text)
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

    suspend fun fetchPlaylist(rawInput: String, isArabic: Boolean): SpotifyPlaylistFetchResult =
        withContext(Dispatchers.IO) {
            val cleanedToken = extractFirstSpotifyToken(rawInput.trim()) ?: rawInput.trim()
            if (cleanedToken.isBlank()) {
                return@withContext errorResult(SpotifyPlaylistErrorKind.INVALID_URL, isArabic)
            }

            var targetInput = cleanedToken
            var playlistId = extractPlaylistId(targetInput)

            // Resolve spotify.link / spoti.fi shortlinks cleanly
            if (playlistId == null && isShortLink(targetInput)) {
                val urlWithScheme = if (targetInput.startsWith("http://", true) || targetInput.startsWith("https://", true)) {
                    targetInput
                } else {
                    "https://$targetInput"
                }
                if (!UrlSecurityValidator.isSafePublicHttpUrl(urlWithScheme, resolveDns = true)) {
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

            // 1. Primary path: Spotify Embed Next.js payload (fast, structured, includes duration & full artists)
            val embedUrl = "https://open.spotify.com/embed/playlist/$playlistId"
            try {
                val embedReq = Request.Builder()
                    .url(embedUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                    .build()

                client.newCall(embedReq).execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403 || resp.code == 404 || resp.code == 410) {
                        return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
                    }
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        val parsed = parseEmbedHtml(playlistId, html)
                        if (parsed != null) {
                            return@withContext if (parsed.tracks.isEmpty()) {
                                errorResult(SpotifyPlaylistErrorKind.EMPTY_PLAYLIST, isArabic)
                            } else {
                                SpotifyPlaylistFetchResult.Success(parsed)
                            }
                        }
                        if (looksPrivateOrNotFoundHtml(html)) {
                            return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Embed playlist fetch failed for $playlistId: ${e.message}")
            }

            // 2. Fallback path: Public web playlist HTML page
            val webUrl = "https://open.spotify.com/playlist/$playlistId"
            try {
                val webReq = Request.Builder()
                    .url(webUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                    .build()

                client.newCall(webReq).execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403 || resp.code == 404 || resp.code == 410) {
                        return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
                    }
                    if (!resp.isSuccessful) {
                        return@withContext errorResult(SpotifyPlaylistErrorKind.NETWORK_ERROR, isArabic)
                    }
                    val html = resp.body?.string().orEmpty()
                    val parsed = parseEmbedHtml(playlistId, html) ?: parseWebPlaylistHtmlFallback(playlistId, html)
                    if (parsed != null) {
                        return@withContext if (parsed.tracks.isEmpty()) {
                            errorResult(SpotifyPlaylistErrorKind.EMPTY_PLAYLIST, isArabic)
                        } else {
                            SpotifyPlaylistFetchResult.Success(parsed)
                        }
                    }
                    if (looksPrivateOrNotFoundHtml(html)) {
                        return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
                    }
                    return@withContext errorResult(SpotifyPlaylistErrorKind.PRIVATE_OR_UNAVAILABLE, isArabic)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Web playlist fallback failed for $playlistId: ${e.message}")
                return@withContext errorResult(SpotifyPlaylistErrorKind.NETWORK_ERROR, isArabic)
            }
        }

    private fun resolveRedirectUrl(shortUrl: String): String? {
        return try {
            val req = Request.Builder()
                .url(shortUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve short Spotify link $shortUrl: ${e.message}")
            null
        }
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
            // Check if Spotify.Entity JSON is embedded in a script tag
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

    private fun parseTracksArray(array: JSONArray): List<ParsedSpotifyTrack> {
        val result = mutableListOf<ParsedSpotifyTrack>()
        for (i in 0 until array.length()) {
            val rawObj = array.optJSONObject(i) ?: continue
            val obj = rawObj.optJSONObject("track") ?: rawObj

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
                    uid = "${i}_$uidBase",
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
            // Prefer middle/largest artwork URL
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
