package com.example.download

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * High-speed SoundCloud stream resolver supporting both direct SoundCloud track URLs
 * (soundcloud.com / on.soundcloud.com) and bilingual Arabic/English title+artist queries.
 * Automatically refreshes expired SoundCloud client_ids from live JS bundles and HTML hydration.
 */
object SoundCloudStreamResolver {

    private const val TAG = "SoundCloudResolver"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val FALLBACK_CLIENT_IDS = listOf(
        "ZQwbK1JR6Svs9xsJzQ0oDqiegz0A2U8d",
        "V7f0p2q7JD4voO1Esqg6bwwtNYcYAtLC",
        "iZIs9mchVcX5lhVRyQGGAYlNPVldzAoX",
        "a3e059563d7fd3372b49b37f00a00bcf",
        "2t9loNQH90kzJcsFCODdigxfp325aq4z",
        "fDoItMDbsbZz8dY16ZzARC3zg7C4V0vM"
    )

    @Volatile
    private var activeClientId: String = FALLBACK_CLIENT_IDS.first()

    @Volatile
    private var lastClientIdRefreshMs: Long = 0L

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            return if (v4.isNotEmpty()) v4 + all.filter { it !is Inet4Address } else all
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val streamCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private const val CACHE_TTL_MS = 15 * 60 * 1000L

    /**
     * Resolves a direct SoundCloud track page URL (including on.soundcloud.com short links)
     * into a playable progressive MP3 or HLS stream URL.
     */
    suspend fun resolveStreamByUrl(trackUrl: String): String? = withContext(Dispatchers.IO) {
        val cleanUrl = trackUrl.trim()
        if (cleanUrl.isBlank()) return@withContext null

        getCached(cleanUrl)?.let { return@withContext it }

        val expandedUrl = expandShortUrlIfNeeded(cleanUrl)
        val cid = ensureClientId()

        var stream = resolveTrackViaApi(expandedUrl, cid)
        if (stream == null) {
            val freshId = refreshClientId(force = true)
            if (!freshId.isNullOrBlank()) {
                activeClientId = freshId
                stream = resolveTrackViaApi(expandedUrl, freshId)
            }
        }

        if (stream != null) {
            streamCache[cleanUrl] = stream to System.currentTimeMillis()
            Log.d(TAG, "Resolved direct SoundCloud URL: $cleanUrl")
        }
        stream
    }

    /**
     * Resolves a playable SoundCloud stream by searching track title & artist.
     * Supports bilingual Arabic/English YouTube titles by trying clean segment variants
     * and auto-refreshing expired SoundCloud client_ids on 401/403.
     */
    suspend fun resolveStreamByQuery(
        trackTitle: String,
        artistName: String? = null,
        expectedDurationMs: Long = 0L
    ): String? = withContext(Dispatchers.IO) {
        val variants = buildQueryVariants(trackTitle, artistName)
        if (variants.isEmpty()) return@withContext null

        val primaryKey = "${variants.first().lowercase()}_${expectedDurationMs / 10_000L}"
        getCached(primaryKey)?.let { return@withContext it }

        var cid = ensureClientId()
        var needsAuthRefresh = false
        var resolved: String? = null

        for (query in variants) {
            val (url, authFailed) = searchAndExtractStream(
                query = query,
                clientId = cid,
                expectedTitle = trackTitle,
                expectedArtist = artistName,
                expectedDurationMs = expectedDurationMs
            )
            if (url != null) {
                resolved = url
                break
            }
            if (authFailed) {
                needsAuthRefresh = true
                break
            }
        }

        if (resolved == null) {
            val refreshedId = refreshClientId(force = true)
            if (!refreshedId.isNullOrBlank() && (refreshedId != cid || needsAuthRefresh)) {
                activeClientId = refreshedId
                cid = refreshedId
                for (query in variants) {
                    val (url, _) = searchAndExtractStream(
                        query = query,
                        clientId = cid,
                        expectedTitle = trackTitle,
                        expectedArtist = artistName,
                        expectedDurationMs = expectedDurationMs
                    )
                    if (url != null) {
                        resolved = url
                        break
                    }
                }
            }
        }

        if (resolved == null) {
            resolved = searchViaWebHtmlFallback(
                variants = variants,
                clientId = cid,
                expectedTitle = trackTitle,
                expectedArtist = artistName,
                expectedDurationMs = expectedDurationMs
            )
        }

        if (resolved != null) {
            streamCache[primaryKey] = resolved to System.currentTimeMillis()
            Log.d(TAG, "Resolved SoundCloud stream for '${variants.first()}'")
        }

        resolved
    }

    /**
     * Fetches basic metadata (title, artist, coverUrl) for a SoundCloud URL via public oEmbed.
     */
    suspend fun fetchTrackMetadata(trackUrl: String): Triple<String, String, String?>? = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(trackUrl.trim(), "UTF-8")
            val req = Request.Builder()
                .url("https://soundcloud.com/oembed?format=json&url=$encoded")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string() ?: return@withContext null
                    val json = JSONObject(body)
                    val title = json.optString("title", "").trim()
                    val author = json.optString("author_name", "").trim()
                    val thumb = json.optString("thumbnail_url", "").takeIf { it.isNotBlank() }
                    if (title.isNotBlank()) {
                        return@withContext Triple(title, author.ifBlank { "SoundCloud" }, thumb)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "SoundCloud oEmbed failed for $trackUrl", e)
        }
        null
    }

    private fun getCached(key: String): String? {
        val entry = streamCache[key] ?: return null
        return if (System.currentTimeMillis() - entry.second < CACHE_TTL_MS) {
            entry.first
        } else {
            streamCache.remove(key)
            null
        }
    }

    private fun expandShortUrlIfNeeded(url: String): String {
        if (!url.contains("on.soundcloud.com", ignoreCase = true) && !url.contains("snd.sc", ignoreCase = true)) {
            return url
        }
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (_: Exception) {
            url
        }
    }

    private suspend fun ensureClientId(): String {
        val now = System.currentTimeMillis()
        if (now - lastClientIdRefreshMs > 20 * 60 * 1000L) {
            val fresh = refreshClientId(force = false)
            if (!fresh.isNullOrBlank()) {
                activeClientId = fresh
                lastClientIdRefreshMs = now
            }
        }
        return activeClientId
    }

    private fun resolveTrackViaApi(trackUrl: String, clientId: String): String? {
        try {
            val encoded = URLEncoder.encode(trackUrl, "UTF-8")
            val apiUrl = "https://api-v2.soundcloud.com/resolve?url=$encoded&client_id=$clientId"
            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                return extractBestStreamFromTrackJson(json, clientId)
            }
        } catch (e: Exception) {
            Log.w(TAG, "SoundCloud resolve API failed for $trackUrl", e)
        }
        return null
    }

    /**
     * Scores a SoundCloud candidate track against the requested title and artist.
     * Supports bilingual YouTube titles (e.g., "Matafetch | مروان بابلو - مطفتش" matching
     * "Marwan Pablo - Matafetch" or "مروان بابلو - مطفتش") while strictly rejecting
     * remixes, slowed/reverb edits, covers, karaoke, and instrumentals.
     */
    fun scoreCandidateTrack(
        trackTitle: String,
        uploaderName: String,
        durationMs: Long,
        expectedTitle: String,
        expectedArtist: String?,
        expectedDurationMs: Long = 0L
    ): Int {
        val normTrack = normalizeArabicAndLatin(trackTitle)
        val normUploader = normalizeArabicAndLatin(uploaderName)
        val normExpectedTitle = normalizeArabicAndLatin(expectedTitle)
        val cleanExpectedArtist = expectedArtist
            ?.takeUnless {
                it.equals("YouTube", true) ||
                    it.equals("SoundCloud", true) ||
                    it.equals("فنان غير معروف", true) ||
                    it.equals("Unknown Artist", true)
            }.orEmpty()
        val normExpectedArtist = normalizeArabicAndLatin(cleanExpectedArtist)

        if (normTrack.isBlank() || normExpectedTitle.isBlank()) return -1000
        if (durationMs in 1..45_000L || durationMs > 12 * 60_000L) return -1000

        // Allow up to 50s difference (music videos often have cinematic intros/outros vs studio audio)
        if (expectedDurationMs > 30_000L && durationMs > 0L) {
            val diffMs = kotlin.math.abs(durationMs - expectedDurationMs)
            if (diffMs > 50_000L) return -1000
        }

        val strictAlterationKeywords = listOf(
            "remix", "ريمكس", "ريميكس", "slowed", "reverb", "سلو", "بطيء", "بطئ", "مبطأ", "مبطئ", "تبطيء",
            "sped up", "speed up", "مسرع", "مسرعه", "تسريع", "nightcore", "نايت كور", "cover", "كفر", "كوفر",
            "karaoke", "كاريوكي", "instrumental", "موسيقى فقط", "بدون موسيقى", "type beat", "mashup",
            "ماش اب", "8d", "bass boosted", "bootleg", "live", "لايف", "حفله", "حفلة",
            "pitched", "مهرجان", "مهرجانات", "tiktok", "تيك توك", "teaser", "snippet", "مقطع",
            "drill remix", "afro remix", "trap remix"
        )
        // Words that commonly appear in legitimate uploader usernames ("Cairo House", "DJ Feed")
        // should only reject a candidate when they appear inside the track title itself.
        val titleOnlyAlterationKeywords = listOf(
            "dj", "edit", "flip", "flipped", "rework", "demo", "ديمو", "house", "techno", "lofi", "lo fi"
        )

        val candidateFull = "$normTrack $normUploader"
        val expectedFullRaw = normalizeArabicAndLatin("$expectedTitle $cleanExpectedArtist", stripBrackets = false)
        val candidateFullRaw = normalizeArabicAndLatin("$trackTitle $uploaderName", stripBrackets = false)
        val candidateTitleRaw = normalizeArabicAndLatin(trackTitle, stripBrackets = false)

        for (bad in strictAlterationKeywords) {
            val normBad = normalizeArabicAndLatin(bad, stripBrackets = false)
            if (normBad.isNotBlank() &&
                !containsTokenSafe(expectedFullRaw, normBad) &&
                containsTokenSafe(candidateFullRaw, normBad)
            ) {
                return -1000
            }
        }
        for (bad in titleOnlyAlterationKeywords) {
            val normBad = normalizeArabicAndLatin(bad, stripBrackets = false)
            if (normBad.isNotBlank() &&
                !containsTokenSafe(expectedFullRaw, normBad) &&
                containsTokenSafe(candidateTitleRaw, normBad)
            ) {
                return -1000
            }
        }

        // Extract clean bilingual / hyphenated title segments so "FREE | مروان بابلو و مولوتوف - فري"
        // matches "FREE" or "فري" or "Marwan Pablo - Free" cleanly!
        val titleSegments = extractCoreSegments(expectedTitle, cleanExpectedArtist)
        val normSegments = titleSegments.map { normalizeArabicAndLatin(it) }.filter { it.isNotBlank() }

        var score = 0
        val trackTokens = normTrack.split(" ").filter { it.length >= 2 }.toSet()
        val combinedTokens = "$normTrack $normUploader".split(" ").filter { it.length >= 2 }.toSet()

        var bestTitleScore = -500
        if (normTrack == normExpectedTitle) {
            bestTitleScore = 80
        } else if (normTrack.contains(normExpectedTitle) || normExpectedTitle.contains(normTrack)) {
            bestTitleScore = 60
        }

        for (seg in normSegments) {
            if (seg == normTrack) {
                bestTitleScore = maxOf(bestTitleScore, 75)
            } else if (seg.length >= 3 && (normTrack.contains(seg) || seg.contains(normTrack))) {
                bestTitleScore = maxOf(bestTitleScore, 60)
            } else {
                val segTokens = seg.split(" ").filter { it.length >= 2 }
                if (segTokens.isNotEmpty()) {
                    val matched = segTokens.count { it in combinedTokens }
                    val ratio = matched.toFloat() / segTokens.size
                    if (ratio >= 0.75f) bestTitleScore = maxOf(bestTitleScore, 50)
                    else if (ratio >= 0.5f && matched >= 1) bestTitleScore = maxOf(bestTitleScore, 35)
                }
            }
        }

        // Fallback full token overlap check
        if (bestTitleScore < 0) {
            val expectedTokens = normExpectedTitle.split(" ").filter { it.length >= 2 }
            if (expectedTokens.isNotEmpty()) {
                val matched = expectedTokens.count { it in trackTokens }
                val ratio = matched.toFloat() / expectedTokens.size
                if (ratio >= 0.5f) bestTitleScore = 30
            }
        }

        if (bestTitleScore < 0) return -500
        score += bestTitleScore

        // Artist / Uploader matching (checks expectedArtist + artist words extracted from title like "Marwan Pablo")
        val candidateArtists = buildList {
            if (normExpectedArtist.isNotBlank()) add(normExpectedArtist)
            // Also extract artist mentions from bilingual titles ("Artist - Title")
            expectedTitle.split("|").forEach { part ->
                if (part.contains(" - ")) {
                    val left = normalizeArabicAndLatin(part.substringBefore(" - "))
                    if (left.length >= 3) add(left)
                }
            }
        }.distinct()

        if (candidateArtists.isNotEmpty()) {
            val artistMatched = candidateArtists.any { expArt ->
                val artTokens = expArt.split(" ").filter { it.length >= 2 }
                normUploader.contains(expArt) ||
                    expArt.contains(normUploader) ||
                    artTokens.any { token -> candidateFull.contains(token) }
            }
            if (artistMatched) {
                score += 40
            } else if (normExpectedArtist.isNotBlank()) {
                score -= 25
            }
        }

        // Bonus for tight duration match
        if (expectedDurationMs > 30_000L && durationMs > 0L) {
            val diff = kotlin.math.abs(durationMs - expectedDurationMs)
            when {
                diff <= 5_000L -> score += 20
                diff <= 15_000L -> score += 12
                else -> score += 4
            }
        } else if (durationMs in 90_000L..360_000L) {
            score += 10
        }

        return score
    }

    private fun containsTokenSafe(haystack: String, needle: String): Boolean {
        if (needle.isBlank() || haystack.isBlank()) return false
        if (needle.contains(" ")) return haystack.contains(needle)
        return if (needle.all { it.code < 128 }) {
            Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack)
        } else {
            Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack)
        }
    }

    private fun extractCoreSegments(rawTitle: String, expectedArtist: String): List<String> {
        val segments = linkedSetOf<String>()
        val cleaned = cleanSearchTerm(rawTitle)
        if (cleaned.isNotBlank()) segments.add(cleaned)

        val normArtist = normalizeArabicAndLatin(expectedArtist)
        for (pipePart in rawTitle.split("|")) {
            val partClean = cleanSearchTerm(pipePart)
            if (partClean.isNotBlank()) segments.add(partClean)
            if (pipePart.contains(" - ")) {
                val left = cleanSearchTerm(pipePart.substringBefore(" - "))
                val right = cleanSearchTerm(pipePart.substringAfter(" - "))
                val leftNorm = normalizeArabicAndLatin(left)
                val rightNorm = normalizeArabicAndLatin(right)
                // Prefer the non-artist segment as core song title
                if (normArtist.isNotBlank() && leftNorm.contains(normArtist) && right.isNotBlank()) {
                    segments.add(right)
                } else if (normArtist.isNotBlank() && rightNorm.contains(normArtist) && left.isNotBlank()) {
                    segments.add(left)
                } else {
                    if (left.isNotBlank()) segments.add(left)
                    if (right.isNotBlank()) segments.add(right)
                }
            }
        }
        return segments.toList()
    }

    private fun normalizeArabicAndLatin(text: String, stripBrackets: Boolean = true): String {
        var s = text.lowercase().trim()
        s = s.replace(Regex("[\u064B-\u065F\u0670]"), "")
        s = s.replace(Regex("[أإآ]"), "ا")
        s = s.replace("ى", "ي")
        s = s.replace("ة", "ه")
        if (stripBrackets) {
            s = s.replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
        }
        s = s.replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun searchAndExtractStream(
        query: String,
        clientId: String,
        expectedTitle: String = query,
        expectedArtist: String? = null,
        expectedDurationMs: Long = 0L
    ): Pair<String?, Boolean> {
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://api-v2.soundcloud.com/search/tracks?q=$encodedQuery&client_id=$clientId&limit=20"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    Log.w(TAG, "SoundCloud search auth HTTP ${resp.code} — client_id needs refresh")
                    return null to true
                }
                if (!resp.isSuccessful) {
                    Log.w(TAG, "SoundCloud search HTTP ${resp.code} for '$query'")
                    return null to false
                }
                val body = resp.body?.string() ?: return null to false
                val json = JSONObject(body)
                val collection = json.optJSONArray("collection") ?: return null to false

                val scoredCandidates = mutableListOf<Pair<Int, JSONObject>>()
                for (i in 0 until collection.length()) {
                    val track = collection.getJSONObject(i)
                    val policy = track.optString("policy", "")
                    if (policy.equals("SNIP", ignoreCase = true)) continue
                    val durationMs = track.optLong("duration", 0L)
                    val candTitle = track.optString("title", "")
                    val uploader = track.optJSONObject("user")?.optString("username", "") ?: ""
                    val score = scoreCandidateTrack(
                        trackTitle = candTitle,
                        uploaderName = uploader,
                        durationMs = durationMs,
                        expectedTitle = expectedTitle,
                        expectedArtist = expectedArtist,
                        expectedDurationMs = expectedDurationMs
                    )
                    if (score >= 15) {
                        scoredCandidates.add(score to track)
                    }
                }

                for ((score, track) in scoredCandidates.sortedByDescending { it.first }) {
                    val url = extractBestStreamFromTrackJson(track, clientId)
                    if (!url.isNullOrBlank()) {
                        Log.d(TAG, "Selected SoundCloud original match (score=$score): ${track.optString("title")}")
                        return url to false
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error in SoundCloud search for '$query'", e)
        }
        return null to false
    }

    /**
     * Fallback HTML search parsing SoundCloud's `__sc_hydration` JSON when `api-v2` search rejects `client_id`.
     */
    private fun searchViaWebHtmlFallback(
        variants: List<String>,
        clientId: String,
        expectedTitle: String,
        expectedArtist: String?,
        expectedDurationMs: Long
    ): String? {
        for (query in variants.take(2)) {
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val req = Request.Builder()
                    .url("https://soundcloud.com/search/sounds?q=$encoded")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val html = resp.body?.string() ?: return@use
                    val hydrationMarker = "window.__sc_hydration = "
                    val idx = html.indexOf(hydrationMarker)
                    if (idx >= 0) {
                        val after = html.substring(idx + hydrationMarker.length)
                        val endIdx = after.indexOf(";</script>").takeIf { it >= 0 } ?: after.indexOf("</script>")
                        if (endIdx > 0) {
                            val arr = JSONArray(after.substring(0, endIdx))
                            val scored = mutableListOf<Pair<Int, JSONObject>>()
                            for (i in 0 until arr.length()) {
                                val entry = arr.optJSONObject(i) ?: continue
                                val data = entry.opt("data")
                                val collection = when (data) {
                                    is JSONObject -> data.optJSONArray("collection")
                                    is JSONArray -> data
                                    else -> null
                                } ?: continue
                                for (j in 0 until collection.length()) {
                                    val obj = collection.optJSONObject(j) ?: continue
                                    val track = obj.optJSONObject("track") ?: obj
                                    if (!track.has("media") || !track.has("title")) continue
                                    if (track.optString("policy", "").equals("SNIP", ignoreCase = true)) continue
                                    val s = scoreCandidateTrack(
                                        trackTitle = track.optString("title", ""),
                                        uploaderName = track.optJSONObject("user")?.optString("username", "").orEmpty(),
                                        durationMs = track.optLong("duration", 0L),
                                        expectedTitle = expectedTitle,
                                        expectedArtist = expectedArtist,
                                        expectedDurationMs = expectedDurationMs
                                    )
                                    if (s >= 15) scored.add(s to track)
                                }
                            }
                            for ((_, track) in scored.sortedByDescending { it.first }) {
                                val url = extractBestStreamFromTrackJson(track, clientId)
                                if (!url.isNullOrBlank()) return url
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun extractBestStreamFromTrackJson(track: JSONObject, clientId: String): String? {
        val trackAuth = track.optString("track_authorization").takeIf { it.isNotBlank() }
        val media = track.optJSONObject("media") ?: return null
        val transcodings = media.optJSONArray("transcodings") ?: return null

        // Priority 1: Progressive MP3 (zero HLS overhead, 100% MediaPlayer native)
        for (t in 0 until transcodings.length()) {
            val trans = transcodings.getJSONObject(t)
            val format = trans.optJSONObject("format")
            val protocol = format?.optString("protocol", "") ?: ""
            val streamInfoUrl = trans.optString("url", "")
            val snipped = trans.optBoolean("snipped", false)

            if (!snipped && protocol.equals("progressive", ignoreCase = true) && streamInfoUrl.isNotBlank()) {
                val directUrl = fetchStreamRedirectUrl(streamInfoUrl, clientId, trackAuth)
                if (!directUrl.isNullOrBlank()) return directUrl
            }
        }

        // Priority 2: Unencrypted HLS audio/mpeg (MP3 segments, directly concatenable)
        for (t in 0 until transcodings.length()) {
            val trans = transcodings.getJSONObject(t)
            val format = trans.optJSONObject("format")
            val protocol = format?.optString("protocol", "") ?: ""
            val mimeType = format?.optString("mime_type", "") ?: ""
            val streamInfoUrl = trans.optString("url", "")
            val snipped = trans.optBoolean("snipped", false)

            if (snipped || protocol.contains("encrypted", ignoreCase = true)) continue
            if (protocol.equals("hls", ignoreCase = true) && mimeType.contains("mpeg", ignoreCase = true) && streamInfoUrl.isNotBlank()) {
                val directUrl = fetchStreamRedirectUrl(streamInfoUrl, clientId, trackAuth)
                if (!directUrl.isNullOrBlank()) return directUrl
            }
        }

        // Priority 3: Unencrypted HLS audio/mp4 (fMP4 with #EXT-X-MAP init segment)
        for (t in 0 until transcodings.length()) {
            val trans = transcodings.getJSONObject(t)
            val format = trans.optJSONObject("format")
            val protocol = format?.optString("protocol", "") ?: ""
            val mimeType = format?.optString("mime_type", "") ?: ""
            val streamInfoUrl = trans.optString("url", "")

            if (protocol.contains("encrypted", ignoreCase = true)) continue
            if (protocol.equals("hls", ignoreCase = true) && mimeType.contains("mp4", ignoreCase = true) && streamInfoUrl.isNotBlank()) {
                val directUrl = fetchStreamRedirectUrl(streamInfoUrl, clientId, trackAuth)
                if (!directUrl.isNullOrBlank()) return directUrl
            }
        }

        // Priority 4: Any remaining unencrypted progressive or HLS stream
        for (t in 0 until transcodings.length()) {
            val trans = transcodings.getJSONObject(t)
            val format = trans.optJSONObject("format")
            val protocol = format?.optString("protocol", "") ?: ""
            val streamInfoUrl = trans.optString("url", "")

            if (protocol.contains("encrypted", ignoreCase = true)) continue
            if ((protocol.equals("progressive", ignoreCase = true) || protocol.equals("hls", ignoreCase = true)) && streamInfoUrl.isNotBlank()) {
                val directUrl = fetchStreamRedirectUrl(streamInfoUrl, clientId, trackAuth)
                if (!directUrl.isNullOrBlank()) return directUrl
            }
        }

        return null
    }

    private fun fetchStreamRedirectUrl(streamInfoUrl: String, clientId: String, trackAuth: String?): String? {
        try {
            var targetUrl = if (streamInfoUrl.contains("?")) "$streamInfoUrl&client_id=$clientId" else "$streamInfoUrl?client_id=$clientId"
            if (!trackAuth.isNullOrBlank()) {
                targetUrl += "&track_authorization=$trackAuth"
            }
            val req = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string() ?: return null
                    val json = JSONObject(body)
                    val direct = json.optString("url")
                    if (direct.isNotBlank() && !direct.equals("null", ignoreCase = true)) {
                        return direct
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private suspend fun refreshClientId(force: Boolean): String? = coroutineScope {
        val pages = listOf("https://soundcloud.com/discover", "https://soundcloud.com", "https://m.soundcloud.com")
        val scriptPattern = Pattern.compile("src=[\"'](https://[^\"']+sndcdn\\.com/assets/[^\"']+\\.js)[\"']")
        val cidPatterns = listOf(
            Pattern.compile("client_id[\"']?\\s*[:=]\\s*[\"']([a-zA-Z0-9_-]{32})[\"']"),
            Pattern.compile("client_id=([a-zA-Z0-9_-]{32})")
        )

        for (page in pages) {
            try {
                val req = Request.Builder()
                    .url(page)
                    .header("User-Agent", USER_AGENT)
                    .build()

                val scriptUrls = mutableListOf<String>()
                var inlineCandidate: String? = null
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string() ?: return@use
                        for (p in cidPatterns) {
                            val inlineMatcher = p.matcher(html)
                            if (inlineMatcher.find()) {
                                val found = inlineMatcher.group(1)
                                if (!found.isNullOrBlank() && isValidClientId(found)) {
                                    inlineCandidate = found
                                    break
                                }
                            }
                        }
                        if (inlineCandidate == null) {
                            val matcher = scriptPattern.matcher(html)
                            while (matcher.find()) {
                                matcher.group(1)?.let { scriptUrls.add(it) }
                            }
                        }
                    }
                }
                if (inlineCandidate != null) {
                    lastClientIdRefreshMs = System.currentTimeMillis()
                    return@coroutineScope inlineCandidate
                }

                if (scriptUrls.isNotEmpty()) {
                    // Fetch all latest JS asset bundles concurrently instead of sequentially (~1.5s vs 15s)
                    val candidates = scriptUrls.takeLast(8).reversed().map { scriptUrl ->
                        async(Dispatchers.IO) {
                            withTimeoutOrNull(4500L) {
                                try {
                                    val sReq = Request.Builder().url(scriptUrl).header("User-Agent", USER_AGENT).build()
                                    client.newCall(sReq).execute().use { sResp ->
                                        if (sResp.isSuccessful) {
                                            val js = sResp.body?.string() ?: return@use null
                                            for (p in cidPatterns) {
                                                val cidMatcher = p.matcher(js)
                                                if (cidMatcher.find()) {
                                                    val found = cidMatcher.group(1)
                                                    if (!found.isNullOrBlank()) return@use found
                                                }
                                            }
                                        }
                                        null
                                    }
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        }
                    }.awaitAll().filterNotNull().distinct()

                    for (cand in candidates) {
                        if (isValidClientId(cand)) {
                            lastClientIdRefreshMs = System.currentTimeMillis()
                            Log.d(TAG, "Refreshed live SoundCloud client_id")
                            return@coroutineScope cand
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        if (force) {
            for (fallback in FALLBACK_CLIENT_IDS) {
                if (fallback != activeClientId && isValidClientId(fallback)) return@coroutineScope fallback
            }
        }
        null
    }

    private fun isValidClientId(candidate: String): Boolean {
        return try {
            val req = Request.Builder()
                .url("https://api-v2.soundcloud.com/tracks?ids=293&client_id=$candidate")
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }

    fun buildQueryVariants(trackTitle: String, artistName: String?): List<String> {
        val result = linkedSetOf<String>()
        val cleanArtist = artistName?.let { cleanSearchTerm(it) }
            ?.takeIf {
                !it.equals("unknown artist", true) &&
                    !it.equals("فنان غير معروف", true) &&
                    !it.equals("youtube music", true) &&
                    !it.equals("youtube", true)
            }
            ?: ""

        // Split bilingual titles like "FREE | مروان بابلو و مولوتوف - فري"
        val pipeParts = trackTitle.split("|").map { cleanSearchTerm(it) }.filter { it.isNotBlank() }
        val primaryClean = cleanSearchTerm(trackTitle)

        if (pipeParts.isNotEmpty()) {
            val firstPart = pipeParts.first()
            if (cleanArtist.isNotBlank() && !firstPart.contains(cleanArtist, ignoreCase = true)) {
                result.add("$cleanArtist $firstPart")
            }
            result.add(firstPart)
            for (part in pipeParts.drop(1)) {
                result.add(part)
                if (part.contains(" - ")) {
                    val right = cleanSearchTerm(part.substringAfter(" - "))
                    if (right.isNotBlank()) {
                        if (cleanArtist.isNotBlank()) result.add("$cleanArtist $right")
                        result.add(right)
                    }
                }
            }
        }

        if (primaryClean.isNotBlank()) {
            if (cleanArtist.isNotBlank() && !primaryClean.contains(cleanArtist, ignoreCase = true)) {
                result.add("$cleanArtist $primaryClean")
            }
            result.add(primaryClean)
        }

        val coreStrippedArtist = if (cleanArtist.isNotBlank() && primaryClean.contains(cleanArtist, ignoreCase = true)) {
            primaryClean.replace(cleanArtist, "", ignoreCase = true).replace(Regex("^[-–—:\\s]+|[-–—:\\s]+$"), "").trim()
        } else ""
        if (coreStrippedArtist.length >= 3) {
            result.add("$cleanArtist $coreStrippedArtist")
            result.add(coreStrippedArtist)
        }

        return result.filter { it.isNotBlank() }.distinct().take(8)
    }

    private fun cleanSearchTerm(input: String): String {
        return input
            .replace(Regex("\\[.*?\\]|\\(.*?\\)"), " ")
            .replace(Regex("(?i)\\b(official|music|video|audio|lyrics|lyric|hd|4k|hq|visualizer|topic|colors show)\\b"), " ")
            .replace(Regex("فيديو|كليب|حصريا|حصرياً|الرسمي|الأغنية الرسمية|مع الكلمات|كلمات"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
