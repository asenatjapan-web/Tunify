package com.example.download

import android.content.Context
import android.util.Log
import com.example.cache.StreamAudioCacheManager
import com.example.util.AudioContainerRemuxer
import com.example.util.SearchRanker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

/**
 * Multi-Source Bulletproof Online Audio Stream & Download Resolver.
 * Supports YouTube, SoundCloud, Spotify track URLs, Audius, Cobalt/MP3 converters, and direct audio links.
 *
 * Every candidate URL is validated and buffered into verified decodable local audio
 * before committing; if one extractor returns 403/HTML/empty, it automatically falls
 * through to the next working source without cancelling healthy mirrors prematurely.
 */
object OnlineStreamResolver {

    private const val TAG = "OnlineStreamResolver"

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 128
        maxRequestsPerHost = 16
    }

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            return if (v4.isNotEmpty()) v4 + all.filter { it !is Inet4Address } else all
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .dispatcher(sharedDispatcher)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fastProbeClient = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .dispatcher(sharedDispatcher)
        .connectTimeout(5500, TimeUnit.MILLISECONDS)
        .readTimeout(6500, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val streamUrlCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var fastestPipedMirror: String? = null

    @Volatile
    private var fastestInvidiousMirror: String? = null

    private const val MIRROR_RACE_TIMEOUT_MS = 4200L
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private data class InnerTubeCandidate(
        val url: String,
        val headers: Map<String, String>,
        val label: String
    )

    private data class InnerTubeExtraction(
        val candidates: List<InnerTubeCandidate>,
        val extractedTitle: String? = null,
        val extractedAuthor: String? = null,
        val extractedDurationMs: Long = 0L
    )

    private fun isPlaceholderTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return true
        val t = title.trim().lowercase()
        return t == "audio track" ||
            t == "youtube track" ||
            t == "soundcloud track" ||
            t == "spotify track" ||
            t == "unknown track" ||
            t.startsWith("youtube audio") ||
            t.startsWith("http://") ||
            t.startsWith("https://")
    }

    suspend fun resolveStreamUrl(
        youtubeUrl: String,
        title: String? = null,
        artist: String? = null,
        context: Context? = null,
        onProgress: ((Float, String) -> Unit)? = null,
        expectedDurationMs: Long = 0L,
        forceRefresh: Boolean = false,
        runFallbackSearchIfDirectFails: Boolean = true
    ): String? = withContext(Dispatchers.IO) {
        val rawInput = youtubeUrl.trim()
        val isScSearch = rawInput.startsWith("scsearch:", ignoreCase = true)
        if (!isScSearch &&
            rawInput.isNotBlank() &&
            !rawInput.startsWith("/") &&
            !com.example.util.UrlSecurityValidator.isSafePublicHttpUrl(rawInput, resolveDns = true)
        ) {
            Log.w(TAG, "Rejected unsafe URL in OnlineStreamResolver")
            onProgress?.invoke(0f, "الرابط غير صالح أو غير مدعوم")
            return@withContext null
        }

        var effectiveTitle = title?.trim()
        var effectiveArtist = artist?.trim()
        var effectiveDurationMs = expectedDurationMs
        val explicitYouTubeVideoId = if (isScSearch) null else AudioDownloadManager.extractYouTubeId(rawInput)
        var videoId = explicitYouTubeVideoId

        val cacheIdentifier = videoId ?: rawInput.ifBlank { "${effectiveTitle}_${effectiveArtist}" }
        val cacheManager = context?.let { StreamAudioCacheManager.getInstance(it) }
        val cacheKey = cacheManager?.getCacheKeyForString("stream_$cacheIdentifier") ?: "stream_${cacheIdentifier.hashCode()}"

        if (forceRefresh) {
            streamUrlCache.remove(cacheKey)
            cacheManager?.let { cm ->
                val base = cm.getCachedFile(cacheKey)
                listOf("m4a", "mp3", "webm", "aac", "ogg", "flac", "wav").forEach { ext ->
                    File(base.parentFile, "$cacheKey.$ext").takeIf { it.exists() }?.delete()
                }
            }
        }

        // 1. Instant local disk cache check (validated decodable audio only; remuxes legacy fMP4 if needed)
        if (!forceRefresh && cacheManager != null) {
            val baseCached = cacheManager.getCachedFile(cacheKey)
            val cachedCandidates = listOf("m4a", "mp3", "webm", "aac", "ogg", "flac", "wav").map { ext ->
                File(baseCached.parentFile, "$cacheKey.$ext")
            }
            for (cachedFile in cachedCandidates) {
                if (cachedFile.exists()) {
                    if (cacheManager.isDecodableAudioFile(cachedFile)) {
                        var activeCached = cachedFile
                        if (AudioContainerRemuxer.needsSeekableM4aRemux(cachedFile)) {
                            val upgraded = File(cachedFile.parentFile, "$cacheKey.m4a")
                            val tempRemux = File(cachedFile.parentFile, "${cacheKey}_upgrade.m4a")
                            if (AudioContainerRemuxer.remuxAudioToSeekableM4a(cachedFile, tempRemux)) {
                                cacheManager.copyDurationSidecarIfPresent(cachedFile, upgraded)
                                if (cachedFile != upgraded && cachedFile.exists()) cachedFile.delete()
                                if (upgraded.exists()) upgraded.delete()
                                if (tempRemux.renameTo(upgraded)) {
                                    activeCached = upgraded
                                }
                            } else if (tempRemux.exists()) {
                                tempRemux.delete()
                            }
                        }
                        activeCached.setLastModified(System.currentTimeMillis())
                        onProgress?.invoke(1.0f, "تم تجهيز البث بنجاح (100%)")
                        return@withContext activeCached.absolutePath
                    } else {
                        cachedFile.delete()
                        File(cachedFile.parentFile, "${cachedFile.name}.dur").delete()
                    }
                }
            }
        }

        // In-memory cache (local decodable file paths only)
        if (!forceRefresh) {
            streamUrlCache[cacheKey]?.let { cachedPath ->
                if (cachedPath.startsWith("/")) {
                    val f = File(cachedPath)
                    if (f.exists() && (cacheManager == null || cacheManager.isDecodableAudioFile(f))) {
                        onProgress?.invoke(1.0f, "تم تجهيز البث بنجاح (100%)")
                        return@withContext cachedPath
                    } else {
                        streamUrlCache.remove(cacheKey)
                    }
                }
            }
        }

        onProgress?.invoke(0.10f, "جارِ فحص مصادر البث المباشر (10%)...")
        val commitMutex = Mutex()

        suspend fun tryCommitCandidate(
            candidateUrl: String?,
            label: String,
            customHeaders: Map<String, String> = emptyMap(),
            attemptSuffix: String = ""
        ): String? {
            if (candidateUrl.isNullOrBlank()) return null
            if (cacheManager != null) {
                val canonicalFile = cacheManager.getCachedFile(cacheKey)
                val workDestFile = if (attemptSuffix.isBlank()) {
                    canonicalFile
                } else {
                    File(canonicalFile.parentFile, "${cacheKey}_${attemptSuffix}.m4a")
                }
                onProgress?.invoke(0.65f, "جارِ تثبيت دفق الصوت ($label)...")
                val ok = cacheManager.downloadStreamToCache(
                    streamUrl = candidateUrl,
                    destinationFile = workDestFile,
                    onProgress = onProgress,
                    customHeaders = customHeaders
                )
                if (ok && workDestFile.exists() && cacheManager.isValidAudioFile(workDestFile)) {
                    val detectedExt = StreamAudioCacheManager.detectAudioExtension(workDestFile, fallback = "m4a")
                    val decodableCheckFile = if (detectedExt != "m4a") {
                        val renamed = File(workDestFile.parentFile, "${workDestFile.nameWithoutExtension}.$detectedExt")
                        if (renamed.exists()) renamed.delete()
                        cacheManager.copyDurationSidecarIfPresent(workDestFile, renamed)
                        File(workDestFile.parentFile, "${workDestFile.name}.dur").delete()
                        if (workDestFile.renameTo(renamed)) renamed else workDestFile
                    } else workDestFile

                    if (cacheManager.isDecodableAudioFile(decodableCheckFile)) {
                        val finalPath = commitMutex.withLock {
                            val finalCanonical = File(canonicalFile.parentFile, "$cacheKey.$detectedExt")
                            if (decodableCheckFile.absolutePath == finalCanonical.absolutePath) {
                                finalCanonical.absolutePath
                            } else {
                                if (finalCanonical.exists()) finalCanonical.delete()
                                cacheManager.copyDurationSidecarIfPresent(decodableCheckFile, finalCanonical)
                                File(decodableCheckFile.parentFile, "${decodableCheckFile.name}.dur").delete()
                                val moved = decodableCheckFile.renameTo(finalCanonical) || run {
                                    runCatching {
                                        decodableCheckFile.copyTo(finalCanonical, overwrite = true)
                                        decodableCheckFile.delete()
                                        true
                                    }.getOrDefault(false)
                                }
                                if (moved && finalCanonical.exists()) finalCanonical.absolutePath else decodableCheckFile.absolutePath
                            }
                        }
                        streamUrlCache[cacheKey] = finalPath
                        onProgress?.invoke(1.0f, "تم تجهيز البث بنجاح (100%)")
                        return finalPath
                    } else {
                        Log.w(TAG, "Candidate from $label was not decodable ($detectedExt), trying next source...")
                        if (decodableCheckFile.exists()) decodableCheckFile.delete()
                        File(decodableCheckFile.parentFile, "${decodableCheckFile.name}.dur").delete()
                        return null
                    }
                } else {
                    if (attemptSuffix.isNotBlank() && workDestFile.exists()) {
                        workDestFile.delete()
                        File(workDestFile.parentFile, "${workDestFile.name}.dur").delete()
                    }
                    Log.w(TAG, "Candidate from $label failed buffering/validation, trying next source...")
                    return null
                }
            }
            return candidateUrl
        }

        // 2. Direct audio file URL (MP3/M4A/AAC/OGG/WAV/FLAC)
        if (isDirectAudioUrl(rawInput)) {
            tryCommitCandidate(rawInput, "رابط مباشر")?.let { return@withContext it }
        }

        // 3. Spotify track link -> resolve title & artist, then strictly verify official YouTube/SoundCloud candidate
        if (rawInput.contains("spotify.com", ignoreCase = true) || rawInput.contains("spotify.link", ignoreCase = true)) {
            onProgress?.invoke(0.20f, "جارِ قراءة بيانات أغنية Spotify (20%)...")
            val meta = resolveSpotifyMetadata(rawInput)
            if (meta != null) {
                if (isPlaceholderTitle(effectiveTitle)) effectiveTitle = meta.first
                if (effectiveArtist.isNullOrBlank()) effectiveArtist = meta.second
            }
            if (!isPlaceholderTitle(effectiveTitle)) {
                try {
                    val searchQuery = listOfNotNull(effectiveArtist, effectiveTitle)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                        .trim()
                    val rawCandidates = YouTubeSearchEngine().searchRawCandidates(searchQuery)
                    val verified = SearchRanker.selectBestVerifiedCandidate(
                        candidates = rawCandidates,
                        expectedTitle = effectiveTitle!!,
                        expectedArtist = effectiveArtist,
                        expectedDurationMs = effectiveDurationMs
                    )
                    if (verified != null) {
                        videoId = verified.videoId
                        if (effectiveDurationMs <= 0L && verified.durationSeconds > 0L) {
                            effectiveDurationMs = verified.durationSeconds * 1000L
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Verified YouTube search for Spotify track failed", e)
                }
            }
        }

        // 4. SoundCloud track URL -> resolve directly from SoundCloud API
        if (rawInput.contains("soundcloud.com", ignoreCase = true) || rawInput.contains("snd.sc", ignoreCase = true)) {
            onProgress?.invoke(0.25f, "جارِ تجهيز البث من SoundCloud (25%)...")
            val scDirect = SoundCloudStreamResolver.resolveStreamByUrl(rawInput)
            tryCommitCandidate(scDirect, "SoundCloud")?.let { return@withContext it }

            val meta = SoundCloudStreamResolver.fetchTrackMetadata(rawInput)
            if (meta != null) {
                if (isPlaceholderTitle(effectiveTitle)) effectiveTitle = meta.first
                if (effectiveArtist.isNullOrBlank()) effectiveArtist = meta.second
            }
        }

        // 5. EXACT videoId Extraction Chain -> InnerTube -> Piped/Invidious -> Stream-Through Cobalt & Converters
        if (!videoId.isNullOrBlank()) {
            if (isPlaceholderTitle(effectiveTitle) || effectiveArtist.isNullOrBlank()) {
                fetchYouTubeOEmbedMetadata(videoId)?.let { (oeTitle, oeAuthor) ->
                    if (isPlaceholderTitle(effectiveTitle)) effectiveTitle = oeTitle
                    if (effectiveArtist.isNullOrBlank()) effectiveArtist = oeAuthor
                }
            }

            // 5a. Parallel YouTube InnerTube API + Watch/Embed Page
            onProgress?.invoke(0.24f, "جارِ استخراج الصوت الأصلي من YouTube (24%)...")
            val ytExtraction = resolveYouTubeInnerTubeStreamsParallel(videoId)
            if (isPlaceholderTitle(effectiveTitle) && !ytExtraction.extractedTitle.isNullOrBlank()) {
                effectiveTitle = ytExtraction.extractedTitle
            }
            if (effectiveArtist.isNullOrBlank() && !ytExtraction.extractedAuthor.isNullOrBlank()) {
                effectiveArtist = ytExtraction.extractedAuthor
            }
            if (effectiveDurationMs <= 0L && ytExtraction.extractedDurationMs > 0L) {
                effectiveDurationMs = ytExtraction.extractedDurationMs
            }

            for (cand in ytExtraction.candidates.take(10)) {
                tryCommitCandidate(cand.url, cand.label, cand.headers)?.let { return@withContext it }
            }

            // 5b. Parallel Piped & Invidious Mirror Race
            onProgress?.invoke(0.42f, "جارِ الاتصال بمصدر البث الاحتياطي (42%)...")
            val mirrorCandidates = resolvePipedAndInvidiousParallel(videoId)
            for (mirrorCand in mirrorCandidates.take(10)) {
                tryCommitCandidate(mirrorCand.url, mirrorCand.label, mirrorCand.headers)?.let { return@withContext it }
            }

            // 5c. Stream-through Cobalt + MP3/M4A Converter Race (tests up to 3 returned URLs concurrently)
            onProgress?.invoke(0.60f, "جارِ استخراج الملف الصوتي من الخوادم السريعة (60%)...")
            resolveAndCommitConvertersAndCobalt(videoId) { cand, suffix ->
                tryCommitCandidate(cand.url, cand.label, cand.headers, attemptSuffix = suffix)
            }?.let { return@withContext it }
        }

        // 6. Multi-Engine Auto-Fallback (SoundCloud + Alternate YouTube `- Topic`/`VEVO`/Clean + Audius)
        if (runFallbackSearchIfDirectFails && !isPlaceholderTitle(effectiveTitle)) {
            val realTitle = effectiveTitle!!
            onProgress?.invoke(0.76f, "جارِ التحويل لمصادر صوتية بديلة موثوقة (76%)...")

            // 6a. SoundCloud verified match (supports bilingual YouTube titles & auto-refreshes client_id)
            val scStream = SoundCloudStreamResolver.resolveStreamByQuery(
                trackTitle = realTitle,
                artistName = effectiveArtist,
                expectedDurationMs = effectiveDurationMs
            )
            tryCommitCandidate(scStream, "SoundCloud Verified")?.let { return@withContext it }

            // 6b. Alternate official/clean YouTube uploads (runs even if videoId wasn't explicit, excluding failed IDs)
            val searchQueries = buildBilingualSearchQueries(realTitle, effectiveArtist)
            val triedVideoIds = hashSetOf<String>()
            if (!videoId.isNullOrBlank()) triedVideoIds.add(videoId)
            val ytEngine = YouTubeSearchEngine()

            val collectedAltCandidates = linkedMapOf<String, SearchRanker.RawSearchCandidate>()
            for (altQuery in searchQueries) {
                try {
                    val altCandidates = ytEngine.searchRawCandidates(altQuery)
                        .filter { it.videoId !in triedVideoIds }
                    altCandidates.forEach { collectedAltCandidates.putIfAbsent(it.videoId, it) }

                    val altVerifiedList = SearchRanker.selectBestVerifiedCandidates(
                        candidates = altCandidates,
                        expectedTitle = realTitle,
                        expectedArtist = effectiveArtist,
                        expectedDurationMs = effectiveDurationMs,
                        limit = 4
                    )
                    for (altVerified in altVerifiedList) {
                        if (!triedVideoIds.add(altVerified.videoId)) continue
                        val altExtraction = resolveYouTubeInnerTubeStreamsParallel(altVerified.videoId)
                        for (cand in altExtraction.candidates.take(6)) {
                            tryCommitCandidate(cand.url, cand.label, cand.headers)?.let { return@withContext it }
                        }
                        val altMirrors = resolvePipedAndInvidiousParallel(altVerified.videoId)
                        for (mirrorCand in altMirrors.take(6)) {
                            tryCommitCandidate(mirrorCand.url, mirrorCand.label, mirrorCand.headers)?.let { return@withContext it }
                        }
                        resolveAndCommitConvertersAndCobalt(altVerified.videoId) { cand, suffix ->
                            tryCommitCandidate(cand.url, cand.label, cand.headers, attemptSuffix = suffix)
                        }?.let { return@withContext it }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Alternate official YouTube fallback failed for '$altQuery': ${e.message}")
                }
            }

            // 6c. Relaxed clean YouTube pass (rejects remix/slowed/nightcore/covers/karaoke, accepts alternate clean uploads)
            val relaxedAlt = com.example.util.SpotifyTrackMatcher.selectRelaxedCleanFallback(
                candidates = collectedAltCandidates.values.filter { it.videoId !in triedVideoIds },
                expectedTitle = realTitle,
                expectedArtist = effectiveArtist.orEmpty(),
                expectedDurationMs = effectiveDurationMs,
                limit = 4
            )
            for (altCand in relaxedAlt) {
                if (!triedVideoIds.add(altCand.videoId)) continue
                val altExtraction = resolveYouTubeInnerTubeStreamsParallel(altCand.videoId)
                for (cand in altExtraction.candidates.take(5)) {
                    tryCommitCandidate(cand.url, cand.label, cand.headers)?.let { return@withContext it }
                }
                val altMirrors = resolvePipedAndInvidiousParallel(altCand.videoId)
                for (mirrorCand in altMirrors.take(5)) {
                    tryCommitCandidate(mirrorCand.url, mirrorCand.label, mirrorCand.headers)?.let { return@withContext it }
                }
                resolveAndCommitConvertersAndCobalt(altCand.videoId) { cand, suffix ->
                    tryCommitCandidate(cand.url, cand.label, cand.headers, attemptSuffix = suffix)
                }?.let { return@withContext it }
            }

            // 6d. Audius open music API fallback
            val audiusStream = resolveAudiusVerifiedStream(realTitle, effectiveArtist, effectiveDurationMs)
            tryCommitCandidate(audiusStream, "Audius Verified")?.let { return@withContext it }
        }

        onProgress?.invoke(0f, "لم تكتمل الاستجابة من المصادر الحالية — جرّب مرة أخرى")
        null
    }

    private fun buildBilingualSearchQueries(rawTitle: String, rawArtist: String?): List<String> {
        val queries = linkedSetOf<String>()
        val cleanArtist = com.example.util.SpotifyTrackMatcher.extractPrimaryArtist(rawArtist.orEmpty())
            .takeUnless { it.equals("YouTube", true) || it.equals("فنان غير معروف", true) || it.equals("Unknown Artist", true) }
            .orEmpty()
        val coreTitle = com.example.util.SpotifyTrackMatcher.extractCoreTitle(rawTitle)

        if (coreTitle.isNotBlank()) {
            val cleanFull = listOf(cleanArtist, coreTitle).filter { it.isNotBlank() }.joinToString(" ").trim()
            if (cleanFull.isNotBlank()) queries.add(cleanFull)
        }

        val full = listOf(cleanArtist, rawTitle).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (full.isNotBlank()) queries.add(full)

        // Split bilingual pipe titles ("FREE | مروان بابلو و مولوتوف - فري") so `- Topic` / Arabic audio uploads match easily
        rawTitle.split("|").forEach { part ->
            val cleanPart = part
                .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleanPart.length >= 2) {
                if (cleanArtist.isNotBlank() && !cleanPart.contains(cleanArtist, ignoreCase = true)) {
                    queries.add("$cleanArtist $cleanPart topic")
                    queries.add("$cleanArtist $cleanPart audio")
                }
                queries.add("$cleanPart audio")
                if (cleanPart.contains(" - ")) {
                    val right = cleanPart.substringAfter(" - ").trim()
                    if (right.length >= 2 && cleanArtist.isNotBlank()) {
                        queries.add("$cleanArtist $right")
                    }
                }
            }
        }
        return queries.take(6)
    }

    private fun fetchYouTubeOEmbedMetadata(videoId: String): Pair<String, String>? {
        return try {
            val encoded = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
            val req = Request.Builder()
                .url("https://www.youtube.com/oembed?url=$encoded&format=json")
                .header("User-Agent", USER_AGENT)
                .build()
            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string() ?: return null)
                val title = json.optString("title", "").trim()
                val author = json.optString("author_name", "").trim()
                if (title.isNotBlank()) title to author else null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun resolveSpotifyMetadata(spotifyUrl: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        try {
            val resolvedUrl = if (SpotifyPlaylistParser.isShortLink(spotifyUrl)) {
                val req = Request.Builder().url(spotifyUrl).header("User-Agent", USER_AGENT).build()
                client.newCall(req).execute().use { resp ->
                    val u = resp.request.url.toString()
                    if (u.contains("open.spotify.com/")) u
                    else SpotifyPlaylistParser.extractSpotifyUrlFromHtml(resp.body?.string().orEmpty()) ?: u
                }
            } else {
                spotifyUrl
            }

            val trackIdMatcher = Pattern.compile("track/([a-zA-Z0-9]+)").matcher(resolvedUrl)
            if (trackIdMatcher.find()) {
                val trackId = trackIdMatcher.group(1)
                val embedReq = Request.Builder()
                    .url("https://open.spotify.com/embed/track/$trackId")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(embedReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string() ?: ""
                        val titleM = Pattern.compile("<title>([^<]+)</title>", Pattern.CASE_INSENSITIVE).matcher(html)
                        if (titleM.find()) {
                            val rawTitle = titleM.group(1)?.replace(" | Spotify", "")?.trim() ?: ""
                            val bySplit = rawTitle.split(Regex("(?i)\\s+-\\s+song(?:\\s+and\\s+lyrics)?\\s+by\\s+|\\s+by\\s+"), limit = 2)
                            if (bySplit.size == 2) {
                                return@withContext Pair(bySplit[0].trim(), bySplit[1].trim())
                            }
                            if (rawTitle.isNotBlank()) {
                                return@withContext Pair(rawTitle, "")
                            }
                        }
                    }
                }
            }

            val encoded = URLEncoder.encode(resolvedUrl, "UTF-8")
            val req = Request.Builder()
                .url("https://open.spotify.com/oembed?url=$encoded")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string() ?: ""
                    val json = JSONObject(body)
                    val title = json.optString("title", "").trim()
                    if (title.isNotBlank()) {
                        return@withContext Pair(title, "")
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Spotify metadata extraction failed for $spotifyUrl", e)
        }
        null
    }

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedVisitorDataTs: Long = 0L

    private fun getOrFetchVisitorData(videoId: String): String? {
        val now = System.currentTimeMillis()
        cachedVisitorData?.let { existing ->
            if (now - cachedVisitorDataTs < 15L * 60L * 1000L && existing.isNotBlank()) {
                return existing
            }
        }
        return try {
            val req = Request.Builder()
                .url("https://www.youtube.com/embed/$videoId")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                .build()
            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val html = resp.body?.string() ?: return null
                val m = Pattern.compile("\"visitorData\"\\s*:\\s*\"([^\"]{10,})\"").matcher(html)
                if (m.find()) {
                    val vd = m.group(1)
                    if (!vd.isNullOrBlank()) {
                        cachedVisitorData = vd
                        cachedVisitorDataTs = now
                        return vd
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun resolveYouTubeInnerTubeStreamsParallel(videoId: String): InnerTubeExtraction = coroutineScope {
        val visitorData = getOrFetchVisitorData(videoId)

        data class ClientProfile(
            val name: String,
            val clientNameId: String,
            val version: String,
            val userAgent: String,
            val extraContext: Map<String, Any> = emptyMap(),
            val includeThirdPartyEmbed: Boolean = false,
            val priority: Int = 10
        )

        val profiles = listOf(
            ClientProfile(
                name = "ANDROID_VR",
                clientNameId = "28",
                version = "1.62.27",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                extraContext = mapOf(
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L",
                    "androidSdkVersion" to 32
                ),
                priority = 1
            ),
            ClientProfile(
                name = "IOS",
                clientNameId = "5",
                version = "20.10.4",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                extraContext = mapOf(
                    "deviceMake" to "Apple",
                    "deviceModel" to "iPhone16,2",
                    "osName" to "iPhone",
                    "osVersion" to "18.3.2.22D82"
                ),
                priority = 2
            ),
            ClientProfile(
                name = "ANDROID",
                clientNameId = "3",
                version = "20.10.38",
                userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14; Pixel 8) gzip",
                extraContext = mapOf(
                    "deviceMake" to "Google",
                    "deviceModel" to "Pixel 8",
                    "osName" to "Android",
                    "osVersion" to "14",
                    "androidSdkVersion" to 34
                ),
                priority = 3
            ),
            ClientProfile(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientNameId = "85",
                version = "2.0",
                userAgent = DESKTOP_USER_AGENT,
                extraContext = mapOf("clientScreen" to "EMBED"),
                includeThirdPartyEmbed = true,
                priority = 4
            ),
            ClientProfile(
                name = "TVHTML5",
                clientNameId = "7",
                version = "7.20250219.12.00",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                extraContext = mapOf(
                    "clientScreen" to "WATCH",
                    "platform" to "TV"
                ),
                priority = 5
            ),
            ClientProfile(
                name = "WEB_EMBEDDED_PLAYER",
                clientNameId = "56",
                version = "1.20250219.01.00",
                userAgent = DESKTOP_USER_AGENT,
                extraContext = mapOf("clientScreen" to "EMBED"),
                includeThirdPartyEmbed = true,
                priority = 6
            ),
            ClientProfile(
                name = "ANDROID_CREATOR",
                clientNameId = "14",
                version = "24.45.100",
                userAgent = "com.google.android.apps.youtube.creator/24.45.100 (Linux; U; Android 14; Pixel 8) gzip",
                extraContext = mapOf(
                    "deviceMake" to "Google",
                    "deviceModel" to "Pixel 8",
                    "osName" to "Android",
                    "osVersion" to "14",
                    "androidSdkVersion" to 34
                ),
                priority = 7
            ),
            ClientProfile(
                name = "MWEB",
                clientNameId = "2",
                version = "2.20250219.01.00",
                userAgent = USER_AGENT,
                extraContext = mapOf("clientScreen" to "WATCH"),
                priority = 8
            ),
            ClientProfile(
                name = "ANDROID_MUSIC",
                clientNameId = "21",
                version = "7.29.52",
                userAgent = "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14; Pixel 8) gzip",
                extraContext = mapOf(
                    "deviceMake" to "Google",
                    "deviceModel" to "Pixel 8",
                    "osName" to "Android",
                    "osVersion" to "14",
                    "androidSdkVersion" to 34
                ),
                priority = 9
            )
        )

        val collected = java.util.Collections.synchronizedList(mutableListOf<Pair<Int, InnerTubeCandidate>>())
        val foundTitle = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val foundAuthor = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val foundDurationMs = java.util.concurrent.atomic.AtomicLong(0L)

        fun captureVideoDetails(json: JSONObject) {
            val details = json.optJSONObject("videoDetails") ?: return
            if (foundTitle.get().isNullOrBlank()) {
                details.optString("title", "").trim().takeIf { it.isNotBlank() }?.let {
                    foundTitle.compareAndSet(null, it)
                }
            }
            if (foundAuthor.get().isNullOrBlank()) {
                details.optString("author", "").trim().takeIf { it.isNotBlank() }?.let {
                    foundAuthor.compareAndSet(null, it)
                }
            }
            if (foundDurationMs.get() <= 0L) {
                val sec = details.optString("lengthSeconds", "0").toLongOrNull() ?: 0L
                if (sec > 0L) foundDurationMs.compareAndSet(0L, sec * 1000L)
            }
        }

        val jobs = profiles.map { profile ->
            launch(Dispatchers.IO) {
                withTimeoutOrNull(6500L) {
                    try {
                        val clientObj = JSONObject().apply {
                            put("clientName", profile.name)
                            put("clientVersion", profile.version)
                            put("hl", "en")
                            put("gl", "EG")
                            if (!visitorData.isNullOrBlank()) {
                                put("visitorData", visitorData)
                            }
                            profile.extraContext.forEach { (k, v) -> put(k, v) }
                        }
                        val contextObj = JSONObject().put("client", clientObj)
                        if (profile.includeThirdPartyEmbed) {
                            contextObj.put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com"))
                        }
                        val payload = JSONObject().apply {
                            put("videoId", videoId)
                            put("contentCheckOk", true)
                            put("racyCheckOk", true)
                            put("context", contextObj)
                        }

                        val req = Request.Builder()
                            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                            .header("User-Agent", profile.userAgent)
                            .header("Content-Type", "application/json")
                            .header("X-YouTube-Client-Name", profile.clientNameId)
                            .header("X-YouTube-Client-Version", profile.version)
                            .header("Origin", "https://www.youtube.com")
                            .apply {
                                if (!visitorData.isNullOrBlank()) {
                                    header("X-Goog-Visitor-Id", visitorData)
                                }
                            }
                            .build()

                        val streamHeaders = mapOf("User-Agent" to profile.userAgent)
                        fastProbeClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val body = resp.body?.string() ?: return@use
                            val json = JSONObject(body)
                            captureVideoDetails(json)
                            val extracted = extractCandidatesFromPlayerJson(
                                json = json,
                                streamHeaders = streamHeaders,
                                label = "YouTube ${profile.name}"
                            )
                            extracted.forEachIndexed { idx, cand ->
                                collected.add((profile.priority * 10 + idx) to cand)
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "InnerTube ${profile.name} skipped for $videoId: ${e.message}")
                    }
                }
            }
        }

        val watchJob = launch(Dispatchers.IO) {
            withTimeoutOrNull(6500L) {
                try {
                    val req = Request.Builder()
                        .url("https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1")
                        .header("User-Agent", DESKTOP_USER_AGENT)
                        .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                        .build()
                    fastProbeClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val html = resp.body?.string() ?: return@use
                        if (foundTitle.get().isNullOrBlank()) {
                            val titleM = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL).matcher(html)
                            if (titleM.find()) {
                                val cleanPageTitle = titleM.group(1)
                                    ?.replace(" - YouTube", "", ignoreCase = true)
                                    ?.trim()
                                    .orEmpty()
                                if (cleanPageTitle.isNotBlank() && !cleanPageTitle.equals("YouTube", ignoreCase = true)) {
                                    foundTitle.compareAndSet(null, cleanPageTitle)
                                }
                            }
                        }
                        val matcher = Pattern.compile("var ytInitialPlayerResponse\\s*=\\s*(\\{.*?\\});</script>", Pattern.DOTALL).matcher(html)
                        if (matcher.find()) {
                            val jsonStr = matcher.group(1) ?: return@use
                            val json = JSONObject(jsonStr)
                            captureVideoDetails(json)
                            val extracted = extractCandidatesFromPlayerJson(
                                json = json,
                                streamHeaders = mapOf("User-Agent" to DESKTOP_USER_AGENT),
                                label = "YouTube Web"
                            )
                            extracted.forEachIndexed { idx, cand ->
                                collected.add((90 + idx) to cand)
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        jobs.forEach { it.join() }
        watchJob.join()

        // If regional gl="EG" returned zero stream candidates, quickly retry top 3 direct clients with gl="US"
        if (collected.isEmpty()) {
            val usJobs = profiles.take(3).map { profile ->
                launch(Dispatchers.IO) {
                    withTimeoutOrNull(4800L) {
                        try {
                            val clientObj = JSONObject().apply {
                                put("clientName", profile.name)
                                put("clientVersion", profile.version)
                                put("hl", "en")
                                put("gl", "US")
                                profile.extraContext.forEach { (k, v) -> put(k, v) }
                            }
                            val payload = JSONObject().apply {
                                put("videoId", videoId)
                                put("contentCheckOk", true)
                                put("racyCheckOk", true)
                                put("context", JSONObject().put("client", clientObj))
                            }
                            val req = Request.Builder()
                                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                                .header("User-Agent", profile.userAgent)
                                .header("Content-Type", "application/json")
                                .header("X-YouTube-Client-Name", profile.clientNameId)
                                .header("X-YouTube-Client-Version", profile.version)
                                .header("Origin", "https://www.youtube.com")
                                .build()
                            val streamHeaders = mapOf("User-Agent" to profile.userAgent)
                            fastProbeClient.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) return@use
                                val body = resp.body?.string() ?: return@use
                                val json = JSONObject(body)
                                captureVideoDetails(json)
                                val extracted = extractCandidatesFromPlayerJson(
                                    json = json,
                                    streamHeaders = streamHeaders,
                                    label = "YouTube ${profile.name} US"
                                )
                                extracted.forEachIndexed { idx, cand ->
                                    collected.add((100 + profile.priority * 10 + idx) to cand)
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
            usJobs.forEach { it.join() }
        }

        val seenUrls = hashSetOf<String>()
        val ordered = collected.sortedBy { it.first }
            .map { it.second }
            .filter { seenUrls.add(it.url) }

        InnerTubeExtraction(
            candidates = ordered,
            extractedTitle = foundTitle.get(),
            extractedAuthor = foundAuthor.get(),
            extractedDurationMs = foundDurationMs.get()
        )
    }

    private fun extractCandidatesFromPlayerJson(
        json: JSONObject,
        streamHeaders: Map<String, String>,
        label: String
    ): List<InnerTubeCandidate> {
        val playability = json.optJSONObject("playabilityStatus")?.optString("status", "OK") ?: "OK"
        if (!playability.equals("OK", ignoreCase = true) && !playability.equals("CONTENT_CHECK_REQUIRED", ignoreCase = true)) {
            return emptyList()
        }
        val streamingData = json.optJSONObject("streamingData") ?: return emptyList()

        var bestMp4Url: String? = null
        var bestMp4Bitrate = 0L
        var bestOpusOrOtherUrl: String? = null
        var bestOpusOrOtherBitrate = 0L

        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                val mime = fmt.optString("mimeType", "")
                val url = fmt.optString("url", "")
                if (url.isBlank()) continue
                val bitrate = fmt.optLong("bitrate", 0L)

                if (mime.startsWith("audio/mp4", ignoreCase = true)) {
                    if (bitrate >= bestMp4Bitrate) {
                        bestMp4Bitrate = bitrate
                        bestMp4Url = url
                    }
                } else if (mime.startsWith("audio/", ignoreCase = true)) {
                    if (bitrate >= bestOpusOrOtherBitrate) {
                        bestOpusOrOtherBitrate = bitrate
                        bestOpusOrOtherUrl = url
                    }
                }
            }
        }

        // Prefer highest-bitrate clean AAC (M4A) or Opus stream (favour AAC within 15kbps for seekable hardware compatibility)
        val orderedAdaptive = when {
            bestMp4Url != null && bestOpusOrOtherUrl != null -> {
                if (bestOpusOrOtherBitrate > bestMp4Bitrate + 15_000L && bestOpusOrOtherBitrate >= 128_000L) {
                    listOf(bestOpusOrOtherUrl, bestMp4Url)
                } else {
                    listOf(bestMp4Url, bestOpusOrOtherUrl)
                }
            }
            else -> listOfNotNull(bestMp4Url, bestOpusOrOtherUrl)
        }

        // ALWAYS extract progressive MP4 (itag=18) even if adaptive audio/mp4 is present;
        // AudioContainerRemuxer strips video into a seekable .m4a cleanly whenever adaptiveFormats returns 403!
        var progressiveMp4Url: String? = null
        val formats = streamingData.optJSONArray("formats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                val mime = fmt.optString("mimeType", "")
                val url = fmt.optString("url", "")
                if (url.isNotBlank() && mime.contains("mp4", ignoreCase = true)) {
                    progressiveMp4Url = url
                    break
                }
            }
        }

        val hlsUrl = streamingData.optString("hlsManifestUrl", "").takeIf { it.isNotBlank() }

        return (orderedAdaptive + listOfNotNull(hlsUrl, progressiveMp4Url)).distinct().map { u ->
            InnerTubeCandidate(url = u, headers = streamHeaders, label = label)
        }
    }

    private suspend fun resolvePipedAndInvidiousParallel(videoId: String): List<InnerTubeCandidate> = coroutineScope {
        val pipedInstances = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.ducks.party",
            "https://pipedapi.leptons.xyz"
        )
        val invidiousInstances = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be"
        )

        val collected = java.util.Collections.synchronizedList(mutableListOf<InnerTubeCandidate>())
        val jobs = mutableListOf<kotlinx.coroutines.Job>()

        val orderedPiped = fastestPipedMirror?.let { fast ->
            listOf(fast) + pipedInstances.filter { it != fast }
        } ?: pipedInstances

        orderedPiped.forEach { base ->
            jobs += launch(Dispatchers.IO) {
                withTimeoutOrNull(MIRROR_RACE_TIMEOUT_MS) {
                    fetchPipedStreamsFromInstance(base, videoId)
                }?.takeIf { it.isNotEmpty() }?.let { list ->
                    fastestPipedMirror = base
                    collected.addAll(list)
                }
            }
        }

        val orderedInvidious = fastestInvidiousMirror?.let { fast ->
            listOf(fast) + invidiousInstances.filter { it != fast }
        } ?: invidiousInstances

        orderedInvidious.forEach { base ->
            jobs += launch(Dispatchers.IO) {
                withTimeoutOrNull(MIRROR_RACE_TIMEOUT_MS) {
                    fetchInvidiousStreamsFromInstance(base, videoId)
                }?.takeIf { it.isNotEmpty() }?.let { list ->
                    fastestInvidiousMirror = base
                    collected.addAll(list)
                }
            }
        }

        jobs.forEach { it.join() }
        val seen = hashSetOf<String>()
        collected.filter { seen.add(it.url) }
    }

    private fun fetchPipedStreamsFromInstance(base: String, videoId: String): List<InnerTubeCandidate> {
        return try {
            val req = Request.Builder()
                .url("$base/streams/$videoId")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .build()

            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val json = JSONObject(body)
                val audioStreams = json.optJSONArray("audioStreams") ?: return emptyList()

                var bestM4a: String? = null
                var bestM4aBitrate = 0
                var bestAny: String? = null
                var bestAnyBitrate = 0

                for (i in 0 until audioStreams.length()) {
                    val s = audioStreams.optJSONObject(i) ?: continue
                    val url = s.optString("url", "")
                    val mime = s.optString("mimeType", "")
                    val bitrate = s.optInt("bitrate", 0)
                    if (url.isBlank()) continue

                    if (mime.contains("mp4", ignoreCase = true) || mime.contains("m4a", ignoreCase = true)) {
                        if (bitrate >= bestM4aBitrate) {
                            bestM4aBitrate = bitrate
                            bestM4a = url
                        }
                    }
                    if (bitrate >= bestAnyBitrate) {
                        bestAnyBitrate = bitrate
                        bestAny = url
                    }
                }
                val hls = json.optString("hls", "").takeIf { it.isNotBlank() }
                // Include progressive 360p MP4 from videoStreams as a last-resort fallback (remuxed cleanly to .m4a)
                var progressiveVideoMp4: String? = null
                val videoStreams = json.optJSONArray("videoStreams")
                if (videoStreams != null) {
                    for (i in 0 until videoStreams.length()) {
                        val vs = videoStreams.optJSONObject(i) ?: continue
                        val videoOnly = vs.optBoolean("videoOnly", true)
                        val mime = vs.optString("mimeType", "")
                        val url = vs.optString("url", "")
                        if (!videoOnly && url.isNotBlank() && mime.contains("mp4", ignoreCase = true)) {
                            progressiveVideoMp4 = url
                            break
                        }
                    }
                }
                listOfNotNull(bestM4a, bestAny, hls, progressiveVideoMp4).distinct().map { u ->
                    InnerTubeCandidate(
                        url = if (u.startsWith("/")) "$base$u" else u,
                        headers = mapOf("User-Agent" to DESKTOP_USER_AGENT),
                        label = "Piped"
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Piped mirror $base failed: ${e.message}")
            emptyList()
        }
    }

    private fun fetchInvidiousStreamsFromInstance(instanceBase: String, videoId: String): List<InnerTubeCandidate> {
        val instanceUrl = "$instanceBase/api/v1/videos/$videoId"
        return try {
            val req = Request.Builder()
                .url(instanceUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .build()

            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val json = JSONObject(body)
                val formats = json.optJSONArray("adaptiveFormats")

                var bestDirectM4a: String? = null
                var bestProxyM4a: String? = null
                var bestBitrate = 0L
                var anyAudio: String? = null

                if (formats != null) {
                    for (i in 0 until formats.length()) {
                        val f = formats.optJSONObject(i) ?: continue
                        val type = f.optString("type", "")
                        val directUrl = f.optString("url", "").trim()
                        val proxyUrl = f.optString("proxyUrl", "").trim()
                        val bitrate = f.optLong("bitrate", 0L)

                        if (type.startsWith("audio/mp4", ignoreCase = true)) {
                            if (bitrate >= bestBitrate) {
                                bestBitrate = bitrate
                                if (directUrl.isNotBlank()) bestDirectM4a = directUrl
                                if (proxyUrl.isNotBlank()) bestProxyM4a = if (proxyUrl.startsWith("/")) "$instanceBase$proxyUrl" else proxyUrl
                            }
                        } else if (type.startsWith("audio/", ignoreCase = true) && anyAudio == null) {
                            val candidate = directUrl.ifBlank { proxyUrl }
                            if (candidate.isNotBlank()) {
                                anyAudio = if (candidate.startsWith("/")) "$instanceBase$candidate" else candidate
                            }
                        }
                    }
                }

                var formatStreamFallback: String? = null
                val formatStreams = json.optJSONArray("formatStreams")
                if (formatStreams != null) {
                    for (i in 0 until formatStreams.length()) {
                        val fs = formatStreams.optJSONObject(i) ?: continue
                        val type = fs.optString("type", "")
                        val url = fs.optString("url", "").trim()
                        if (url.isNotBlank() && type.contains("mp4", ignoreCase = true)) {
                            formatStreamFallback = if (url.startsWith("/")) "$instanceBase$url" else url
                            break
                        }
                    }
                }

                val localProxyFallback = "$instanceBase/latest_version?id=$videoId&itag=140&local=true"

                listOfNotNull(bestDirectM4a, bestProxyM4a, anyAudio, formatStreamFallback, localProxyFallback).distinct().map { u ->
                    InnerTubeCandidate(
                        url = u,
                        headers = mapOf("User-Agent" to DESKTOP_USER_AGENT),
                        label = "Invidious"
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Invidious mirror $instanceBase failed: ${e.message}")
            emptyList()
        }
    }

    /**
     * Stream-through parallel race across Cobalt public instances AND fast MP3/M4A converter APIs.
     * Tests each returned audio link immediately via [commitCandidate]; NEVER cancels other running
     * servers until a candidate actually downloads and passes decodability verification.
     */
    private suspend fun resolveAndCommitConvertersAndCobalt(
        videoId: String,
        commitCandidate: suspend (InnerTubeCandidate, String) -> String?
    ): String? = coroutineScope {
        val watchUrl = "https://www.youtube.com/watch?v=$videoId"
        val encodedUrl = URLEncoder.encode(watchUrl, "UTF-8")

        val cobaltInstances = listOf(
            "https://api.cobalt.tools/",
            "https://cobalt-api.kwiatekmiki.com/",
            "https://co.eepy.today/",
            "https://cobalt.canine.tools/"
        )

        val ajaxEndpoints = listOf(
            "https://p.savenow.to/ajax/download.php?copyright=0&format=mp3&url=$encodedUrl&api=dfcb6d76f2f6a9894gjkege8a4ab232222" to "https://p.savenow.to/",
            "https://p.savenow.to/api/v2/download?button=1&format=mp3&iframe_source=direct-iframe&url=$encodedUrl" to "https://p.savenow.to/",
            "https://p.oceansaver.in/ajax/download.php?copyright=0&format=mp3&url=$encodedUrl&api=dfcb6d76f2f6a9894gjkege8a4ab232222" to "https://p.oceansaver.in/",
            "https://p.lbserver.xyz/ajax/download.php?copyright=0&format=mp3&url=$encodedUrl&api=dfcb6d76f2f6a9894gjkege8a4ab232222" to "https://p.lbserver.xyz/",
            "https://ab.cococococ.com/ajax/download.php?copyright=0&format=mp3&url=$encodedUrl&api=dfcb6d76f2f6a9894gjkege8a4ab232222" to "https://loader.to/",
            "https://ab.cococococ.com/ajax/download.php?copyright=0&format=m4a&url=$encodedUrl&api=dfcb6d76f2f6a9894gjkege8a4ab232222" to "https://loader.to/"
        )

        val candidateChannel = Channel<InnerTubeCandidate>(Channel.BUFFERED)
        val producerJobs = mutableListOf<kotlinx.coroutines.Job>()

        cobaltInstances.forEach { cobaltBase ->
            producerJobs += launch(Dispatchers.IO) {
                withTimeoutOrNull(4_500L) {
                    val resolvedUrl = queryCobaltInstance(cobaltBase, watchUrl)
                    if (!resolvedUrl.isNullOrBlank()) {
                        candidateChannel.trySend(
                            InnerTubeCandidate(
                                url = resolvedUrl,
                                headers = mapOf("User-Agent" to DESKTOP_USER_AGENT, "Referer" to cobaltBase),
                                label = "Cobalt Audio"
                            )
                        )
                    }
                }
            }
        }

        ajaxEndpoints.forEach { (endpoint, referer) ->
            producerJobs += launch(Dispatchers.IO) {
                withTimeoutOrNull(7_500L) {
                    val resolved = pollConverterEndpoint(endpoint, referer)
                    if (!resolved.isNullOrBlank()) {
                        candidateChannel.trySend(
                            InnerTubeCandidate(
                                url = resolved,
                                headers = mapOf("User-Agent" to DESKTOP_USER_AGENT, "Referer" to referer),
                                label = "MP3 Server"
                            )
                        )
                    }
                }
            }
        }

        val closer = launch(Dispatchers.IO) {
            producerJobs.forEach { it.join() }
            candidateChannel.close()
        }

        val testedUrls = java.util.Collections.synchronizedSet(hashSetOf<String>())
        val suffixCounter = AtomicInteger(0)
        val winnerDeferred = CompletableDeferred<String?>()

        // Process up to 3 returned CDN/converter candidates concurrently so one hung link never expires healthy ones!
        val workers = List(3) {
            launch(Dispatchers.IO) {
                for (cand in candidateChannel) {
                    if (winnerDeferred.isCompleted) break
                    if (!testedUrls.add(cand.url)) continue
                    val suffix = "w${suffixCounter.incrementAndGet()}"
                    val committed = commitCandidate(cand, suffix)
                    if (!committed.isNullOrBlank()) {
                        winnerDeferred.complete(committed)
                        break
                    }
                }
            }
        }

        val monitor = launch(Dispatchers.IO) {
            workers.forEach { it.join() }
            if (!winnerDeferred.isCompleted) {
                winnerDeferred.complete(null)
            }
        }

        return@coroutineScope try {
            winnerDeferred.await()
        } finally {
            monitor.cancel()
            closer.cancel()
            workers.forEach { it.cancel() }
            producerJobs.forEach { it.cancel() }
            candidateChannel.close()
        }
    }

    private fun normalizeConverterUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            else -> "https://$trimmed"
        }
    }

    private fun queryCobaltInstance(cobaltUrl: String, watchUrl: String): String? {
        return try {
            val payload = JSONObject().apply {
                put("url", watchUrl)
                put("downloadMode", "audio")
                put("audioFormat", "mp3")
                put("audioBitrate", "192")
            }
            val req = Request.Builder()
                .url(cobaltUrl)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .build()

            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                val status = json.optString("status", "").lowercase()
                when (status) {
                    "tunnel", "redirect", "stream" -> json.optString("url", "").takeIf { it.startsWith("http") }
                    "picker" -> {
                        val audioField = json.optString("audio", "").takeIf { it.startsWith("http") }
                        if (audioField != null) return audioField
                        val picker = json.optJSONArray("picker")
                        picker?.optJSONObject(0)?.optString("url", "")?.takeIf { it.startsWith("http") }
                    }
                    else -> json.optString("url", "").takeIf { it.startsWith("http") }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun pollConverterEndpoint(endpoint: String, referer: String): String? {
        try {
            var directUrl: String? = null
            var progressUrl: String? = null
            var jobId: String? = null

            val req = Request.Builder()
                .url(endpoint)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", referer)
                .header("Accept", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                val rawDl = json.optString("url").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optString("download_url").takeIf { it.isNotBlank() && it != "null" }
                val rawProg = json.optString("progress_url").takeIf { it.isNotBlank() && it != "null" }
                jobId = json.optString("id").takeIf { it.isNotBlank() && it != "null" }

                if (rawDl != null) {
                    directUrl = normalizeConverterUrl(rawDl)
                }
                if (rawProg != null) {
                    progressUrl = normalizeConverterUrl(rawProg)
                } else if (directUrl == null && jobId != null) {
                    val parsedUri = runCatching { URI(endpoint) }.getOrNull()
                    val baseHost = if (parsedUri != null && !parsedUri.host.isNullOrBlank()) {
                        "${parsedUri.scheme ?: "https"}://${parsedUri.host}"
                    } else {
                        "https://p.oceansaver.in"
                    }
                    progressUrl = "$baseHost/ajax/progress.php?id=${URLEncoder.encode(jobId, "UTF-8")}"
                }
            }

            if (directUrl != null) return directUrl

            val pollTarget = progressUrl ?: return null
            var attempts = 0
            while (attempts < 20 && directUrl == null) {
                delay(900)
                attempts++
                try {
                    val pReq = Request.Builder()
                        .url(pollTarget)
                        .header("User-Agent", DESKTOP_USER_AGENT)
                        .header("Referer", referer)
                        .header("Accept", "application/json")
                        .build()
                    client.newCall(pReq).execute().use { pResp ->
                        if (pResp.isSuccessful) {
                            val text = pResp.body?.string() ?: return@use
                            val pJson = JSONObject(text)
                            val dl = pJson.optString("download_url").takeIf { it.isNotBlank() && it != "null" }
                                ?: pJson.optString("url").takeIf { it.isNotBlank() && it != "null" }
                                ?: pJson.optJSONArray("alternative_download_urls")
                                    ?.optString(0)
                                    ?.takeIf { it.isNotBlank() && it != "null" }
                            if (dl != null) {
                                directUrl = normalizeConverterUrl(dl)
                            } else if (pJson.optInt("success", 0) == 1 && pJson.optString("text").contains("error", true)) {
                                return null
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            return directUrl
        } catch (_: Exception) {
            return null
        }
    }

    private fun resolveAudiusVerifiedStream(
        trackTitle: String,
        artistName: String?,
        expectedDurationMs: Long
    ): String? {
        return try {
            val query = SoundCloudStreamResolver.buildQueryVariants(trackTitle, artistName).firstOrNull() ?: return null
            val encoded = URLEncoder.encode(query, "UTF-8")
            val req = Request.Builder()
                .url("https://discoveryprovider.audius.co/v1/tracks/search?query=$encoded&app_name=Tunify")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()

            fastProbeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val data = JSONObject(body).optJSONArray("data") ?: return null
                for (i in 0 until minOf(data.length(), 10)) {
                    val track = data.optJSONObject(i) ?: continue
                    val id = track.optString("id", "").trim()
                    val tTitle = track.optString("title", "").trim()
                    val user = track.optJSONObject("user")?.optString("name", "").orEmpty()
                    val durMs = track.optLong("duration", 0L) * 1000L
                    if (id.isBlank() || tTitle.isBlank()) continue
                    val score = SoundCloudStreamResolver.scoreCandidateTrack(
                        trackTitle = tTitle,
                        uploaderName = user,
                        durationMs = durMs,
                        expectedTitle = trackTitle,
                        expectedArtist = artistName,
                        expectedDurationMs = expectedDurationMs
                    )
                    if (score >= 55) {
                        return "https://discoveryprovider.audius.co/v1/tracks/$id/stream?app_name=Tunify"
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isDirectAudioUrl(url: String): Boolean {
        val clean = url.substringBefore("?").lowercase()
        return clean.endsWith(".mp3") ||
            clean.endsWith(".m4a") ||
            clean.endsWith(".aac") ||
            clean.endsWith(".ogg") ||
            clean.endsWith(".opus") ||
            clean.endsWith(".wav") ||
            clean.endsWith(".flac")
    }
}
