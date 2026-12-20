package com.example.download

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import com.example.cache.StreamAudioCacheManager
import com.example.data.repository.MusicRepository
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.Song
import com.example.util.PublicMusicStorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class AudioDownloadManager(
    private val context: Context,
    private val repository: MusicRepository
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _activeTasksFlow = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val activeTasksFlow: StateFlow<Map<String, DownloadTask>> = _activeTasksFlow.asStateFlow()

    // Bound concurrent extractions to 2 so tapping 5-10 songs in a row never triggers IP rate-limits (HTTP 429)
    private val downloadSemaphore = Semaphore(2)

    suspend fun analyzeUrl(rawUrl: String): Result<AnalyzedMedia> = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank()) {
            return@withContext Result.failure(Exception("يرجى إدخال رابط صالح"))
        }

        try {
            val ytId = extractYouTubeId(cleanUrl)
            if (ytId != null) {
                val oembedUrl = "https://www.youtube.com/oembed?url=${URLEncoder.encode("https://www.youtube.com/watch?v=$ytId", "UTF-8")}&format=json"
                val req = Request.Builder().url(oembedUrl).header("User-Agent", USER_AGENT).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string() ?: "{}")
                        val title = json.optString("title", "YouTube Track").ifBlank { "YouTube Track" }
                        val author = json.optString("author_name", "YouTube").ifBlank { "YouTube" }
                        val thumb = json.optString("thumbnail_url", "https://i.ytimg.com/vi/$ytId/hqdefault.jpg")
                        return@withContext Result.success(
                            AnalyzedMedia(
                                url = cleanUrl,
                                title = title,
                                artist = author,
                                coverUri = thumb,
                                extension = "mp3"
                            )
                        )
                    }
                }
                return@withContext Result.success(
                    AnalyzedMedia(
                        url = cleanUrl,
                        title = "YouTube Audio ($ytId)",
                        artist = "YouTube",
                        coverUri = "https://i.ytimg.com/vi/$ytId/hqdefault.jpg",
                        extension = "mp3"
                    )
                )
            }

            if (cleanUrl.contains("soundcloud.com", ignoreCase = true) || cleanUrl.contains("snd.sc", ignoreCase = true)) {
                val meta = SoundCloudStreamResolver.fetchTrackMetadata(cleanUrl)
                return@withContext Result.success(
                    AnalyzedMedia(
                        url = cleanUrl,
                        title = meta?.first ?: "SoundCloud Track",
                        artist = meta?.second ?: "SoundCloud",
                        coverUri = meta?.third,
                        extension = "mp3"
                    )
                )
            }

            if (cleanUrl.contains("spotify.com", ignoreCase = true) || cleanUrl.contains("spotify.link", ignoreCase = true)) {
                val meta = OnlineStreamResolver.resolveSpotifyMetadata(cleanUrl)
                return@withContext Result.success(
                    AnalyzedMedia(
                        url = cleanUrl,
                        title = meta?.first ?: "Spotify Track",
                        artist = meta?.second?.ifBlank { "Spotify" } ?: "Spotify",
                        extension = "mp3"
                    )
                )
            }

            val fileName = cleanUrl.substringAfterLast("/").substringBefore("?").ifBlank { "Audio Track" }
            val ext = fileName.substringAfterLast(".", "mp3").lowercase().takeIf { it.length <= 5 } ?: "mp3"
            return@withContext Result.success(
                AnalyzedMedia(
                    url = cleanUrl,
                    title = fileName.substringBeforeLast(".").ifBlank { "Audio Track" },
                    artist = "رابط مباشر",
                    extension = ext
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "analyzeUrl failed for $cleanUrl", e)
            Result.failure(Exception("تعذر تحليل الرابط: ${e.localizedMessage}"))
        }
    }

    suspend fun downloadDirectUrl(
        rawUrl: String,
        format: String = "mp3",
        expectedTitle: String? = null,
        expectedArtist: String? = null,
        expectedDurationMs: Long = 0L,
        expectedCoverUri: String? = null,
        onStatusUpdate: ((String) -> Unit)? = null,
        onProgress: ((Float, Long, Long) -> Unit)? = null,
        enableFallbackSearch: Boolean = true
    ): Result<Song> = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        val taskId = UUID.randomUUID().toString()

        try {
            onStatusUpdate?.invoke("جاري تحليل بيانات المقطع...")
            val analyzed = if (!expectedTitle.isNullOrBlank()) {
                val ytId = extractYouTubeId(cleanUrl)
                AnalyzedMedia(
                    url = cleanUrl,
                    title = expectedTitle.trim(),
                    artist = expectedArtist?.trim()?.ifBlank { "فنان غير معروف" } ?: "فنان غير معروف",
                    durationMs = expectedDurationMs,
                    coverUri = expectedCoverUri?.takeIf { it.isNotBlank() }
                        ?: ytId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
                    extension = format
                )
            } else {
                analyzeUrl(cleanUrl).getOrElse {
                    AnalyzedMedia(url = cleanUrl, title = "Audio Track", artist = "فنان غير معروف", extension = format)
                }
            }

            val initialTask = DownloadTask(
                id = taskId,
                url = cleanUrl,
                title = analyzed.title,
                artist = analyzed.artist,
                progress = 0.05f,
                status = DownloadStatus.DOWNLOADING
            )
            _activeTasksFlow.update { it + (taskId to initialTask) }

            onStatusUpdate?.invoke("جاري استخراج رابط الصوت المباشر...")
            val resolvedPathOrUrl = downloadSemaphore.withPermit {
                var resolved: String? = null
                val maxResolveAttempts = 2
                for (attempt in 0 until maxResolveAttempts) {
                    resolved = OnlineStreamResolver.resolveStreamUrl(
                        youtubeUrl = cleanUrl,
                        title = analyzed.title,
                        artist = analyzed.artist,
                        context = context,
                        expectedDurationMs = analyzed.durationMs.takeIf { it > 0L } ?: expectedDurationMs,
                        onProgress = { p, status ->
                            onStatusUpdate?.invoke(status)
                            onProgress?.invoke(p * 0.9f, 0L, 0L)
                            _activeTasksFlow.update { map ->
                                map[taskId]?.let { t -> map + (taskId to t.copy(progress = p * 0.9f)) } ?: map
                            }
                        },
                        forceRefresh = attempt > 0,
                        runFallbackSearchIfDirectFails = enableFallbackSearch
                    )
                    if (resolved != null) break
                    if (attempt < maxResolveAttempts - 1) {
                        val backoffMs = 800L * (1 shl attempt)
                        onStatusUpdate?.invoke("إعادة المحاولة تلقائياً لتفادي ضغط الخوادم...")
                        kotlinx.coroutines.delay(backoffMs)
                    }
                }
                resolved ?: if (enableFallbackSearch) {
                    val broadTitle = com.example.util.SpotifyTrackMatcher.extractCoreTitle(analyzed.title)
                        .ifBlank { analyzed.title }
                    val broadArtist = com.example.util.SpotifyTrackMatcher.extractPrimaryArtist(analyzed.artist)
                    onStatusUpdate?.invoke("جاري البحث في المصادر الصوتية البديلة...")
                    OnlineStreamResolver.resolveStreamUrl(
                        youtubeUrl = "scsearch:${listOf(broadArtist, broadTitle).filter { it.isNotBlank() }.joinToString(" ")}",
                        title = broadTitle,
                        artist = broadArtist.ifBlank { analyzed.artist },
                        context = context,
                        expectedDurationMs = analyzed.durationMs.takeIf { it > 0L } ?: expectedDurationMs,
                        onProgress = { p, status ->
                            onStatusUpdate?.invoke(status)
                            onProgress?.invoke((0.75f + p * 0.15f).coerceIn(0.75f, 0.9f), 0L, 0L)
                        },
                        forceRefresh = true,
                        runFallbackSearchIfDirectFails = true
                    )
                } else null
            } ?: throw Exception("لم تتوفر استجابة كافية من الخوادم لهذه الأغنية، جرب إعادة المحاولة")

            val cacheManager = StreamAudioCacheManager.getInstance(context)
            val stagingTempFile = File(context.cacheDir, "dl_stage_${taskId}.tmp")
            var stagedWithExt: File? = null
            val remuxOutput = File(context.cacheDir, "dl_remux_${taskId}.m4a")
            var sourceDurSidecarMs = 0L

            try {
                val sourceFile = File(resolvedPathOrUrl)
                if (resolvedPathOrUrl.startsWith("/") && sourceFile.exists() && cacheManager.isValidAudioFile(sourceFile)) {
                    sourceDurSidecarMs = cacheManager.readDurationSidecarMs(sourceFile)
                    sourceFile.inputStream().use { input ->
                        FileOutputStream(stagingTempFile).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                            output.flush()
                        }
                    }
                    onProgress?.invoke(0.95f, stagingTempFile.length(), stagingTempFile.length())
                } else {
                    val ok = cacheManager.downloadStreamToCache(
                        streamUrl = resolvedPathOrUrl,
                        destinationFile = stagingTempFile,
                        onProgress = { p, status ->
                            onStatusUpdate?.invoke(status)
                            onProgress?.invoke((p * 0.95f).coerceIn(0f, 0.95f), stagingTempFile.length(), 0L)
                        }
                    )
                    sourceDurSidecarMs = cacheManager.readDurationSidecarMs(stagingTempFile)
                    if (!ok || !stagingTempFile.exists()) {
                        throw Exception("فشل تنزيل الملف الصوتي، يرجى إعادة المحاولة / Audio download failed, please try again")
                    }
                }

                // STRICT BINARY AUDIO + DECODABILITY VALIDATION BEFORE EXPORTING TO DEVICE STORAGE
                if (!stagingTempFile.exists() || stagingTempFile.length() < 15_000L || !cacheManager.isValidAudioFile(stagingTempFile)) {
                    throw Exception("الملف الصوتي الذي تم تنزيله تالف أو غير صالح / Downloaded audio file is invalid or corrupted")
                }

                // Detect TRUE container extension from magic bytes so M4A/WebM/OGG streams are NEVER misnamed!
                val initialExt = StreamAudioCacheManager.detectAudioExtension(
                    stagingTempFile,
                    fallback = if (resolvedPathOrUrl.endsWith(".m4a", ignoreCase = true)) "m4a"
                    else format.lowercase().takeIf { it in setOf("mp3", "m4a", "webm", "ogg", "aac", "wav", "flac") } ?: "m4a"
                )
                val stagedFile = File(context.cacheDir, "dl_stage_${taskId}.$initialExt")
                stagedWithExt = stagedFile
                var decodableSource = if (stagingTempFile.renameTo(stagedFile)) stagedFile else stagingTempFile
                var finalExt = initialExt

                if (com.example.util.AudioContainerRemuxer.needsSeekableM4aRemux(decodableSource)) {
                    if (com.example.util.AudioContainerRemuxer.remuxAudioToSeekableM4a(decodableSource, remuxOutput) &&
                        cacheManager.isDecodableAudioFile(remuxOutput)
                    ) {
                        if (decodableSource.exists()) decodableSource.delete()
                        decodableSource = remuxOutput
                        finalExt = "m4a"
                    } else if (remuxOutput.exists()) {
                        remuxOutput.delete()
                    }
                }

                // Verify decodability BEFORE writing to public device storage
                if (!cacheManager.isDecodableAudioFile(decodableSource)) {
                    if (decodableSource.exists()) decodableSource.delete()
                    throw Exception("الملف الصوتي غير قابل للتشغيل، يرجى إعادة المحاولة / Audio file is not playable, please retry")
                }

                val extractedDurationMs = extractDurationMs(decodableSource.absolutePath)
                val durationMs = when {
                    extractedDurationMs > 0L -> extractedDurationMs
                    sourceDurSidecarMs > 0L -> sourceDurSidecarMs
                    else -> analyzed.durationMs
                }
                val preservedTitle = analyzed.title.trim().ifBlank { "Audio Track" }
                val preservedArtist = analyzed.artist.trim().ifBlank { "فنان غير معروف" }

                // Persist PHYSICALLY to real public device storage (Music/Tunify or Download/Tunify)
                // so the file appears in phone Files/Music AND survives app uninstalls!
                val savedPublic = PublicMusicStorageHelper.saveAudioToPublicDeviceStorage(
                    context = context,
                    sourceFile = decodableSource,
                    artist = preservedArtist,
                    title = preservedTitle,
                    album = analyzed.album.ifBlank { "Tunify" },
                    extension = finalExt,
                    durationMs = durationMs
                )
                if (decodableSource.exists()) decodableSource.delete()
                if (remuxOutput.exists()) remuxOutput.delete()
                stagedWithExt?.takeIf { it.exists() }?.delete()

                if (savedPublic == null || !PublicMusicStorageHelper.isAudioUriPlayableOnDevice(context, savedPublic.uriOrPath, cacheManager)) {
                    throw Exception("تعذر حفظ الملف الصوتي في ملفات الجهاز / Failed to save audio to device storage")
                }

                val persistedUri = savedPublic.uriOrPath
                val persistedSize = savedPublic.fileSize
                onProgress?.invoke(1.0f, persistedSize, persistedSize)

                // User explicitly downloaded this track -> unblock ONLY this track from deleted_songs
                repository.removeDeletedRecordFor(
                    localUri = persistedUri,
                    sourceUrl = cleanUrl,
                    title = preservedTitle,
                    artist = preservedArtist
                )

                // Update existing single row if present, otherwise insert 1 row (NEVER bulk overwrite library)
                val existingRow = repository.findExistingSong(
                    sourceUrl = cleanUrl,
                    title = preservedTitle,
                    artist = preservedArtist
                )
                val savedSong = if (existingRow != null) {
                    val updated = existingRow.copy(
                        localUri = persistedUri,
                        localFilePath = persistedUri,
                        title = preservedTitle,
                        artist = preservedArtist,
                        album = analyzed.album.ifBlank { existingRow.album },
                        durationMs = if (durationMs > 0L) durationMs else existingRow.durationMs,
                        coverUri = analyzed.coverUri ?: existingRow.coverUri,
                        artworkUrl = analyzed.coverUri ?: existingRow.artworkUrl,
                        isDownloaded = true,
                        sourceUrl = cleanUrl,
                        fileSize = persistedSize
                    )
                    repository.updateSong(updated)
                    updated
                } else {
                    val newSong = Song(
                        id = 0L,
                        localUri = persistedUri,
                        localFilePath = persistedUri,
                        title = preservedTitle,
                        artist = preservedArtist,
                        album = analyzed.album.ifBlank { "Tunify" },
                        durationMs = durationMs,
                        coverUri = analyzed.coverUri,
                        artworkUrl = analyzed.coverUri,
                        isDownloaded = true,
                        sourceUrl = cleanUrl,
                        isFavorite = false,
                        playCount = 0,
                        lastPlayedTimestamp = 0L,
                        addedDate = System.currentTimeMillis(),
                        fileSize = persistedSize
                    )
                    val insertedId = repository.insertSong(newSong)
                    newSong.copy(id = insertedId)
                }

                _activeTasksFlow.update { map ->
                    map + (taskId to initialTask.copy(
                        title = savedSong.title,
                        artist = savedSong.artist,
                        progress = 1f,
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = persistedSize,
                        totalBytes = persistedSize,
                        localPath = persistedUri
                    ))
                }
                Result.success(savedSong)
            } finally {
                if (stagingTempFile.exists()) stagingTempFile.delete()
                stagedWithExt?.takeIf { it.exists() }?.delete()
                if (remuxOutput.exists()) remuxOutput.delete()
                File(stagingTempFile.parentFile, "${stagingTempFile.name}.dur").delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadDirectUrl failed for $cleanUrl", e)
            _activeTasksFlow.update { map ->
                val prev = map[taskId] ?: DownloadTask(
                    id = taskId,
                    url = cleanUrl,
                    title = cleanUrl,
                    artist = ""
                )
                map + (taskId to prev.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = e.localizedMessage ?: "فشل التحميل / Download failed"
                ))
            }
            Result.failure(e)
        }
    }

    private fun copyAndVerifyFile(src: File, dest: File): Boolean {
        return try {
            dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (dest.exists()) dest.delete()
            val expectedLen = src.length()
            src.inputStream().use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }
            dest.exists() && dest.length() == expectedLen && expectedLen >= 15_000L
        } catch (e: Exception) {
            Log.w(TAG, "copyAndVerifyFile failed for ${dest.absolutePath}", e)
            if (dest.exists()) dest.delete()
            false
        }
    }

    suspend fun importFromInputStream(
        inputStream: InputStream,
        displayName: String,
        size: Long
    ): Result<Song> = withContext(Dispatchers.IO) {
        try {
            val fallbackExt = displayName.substringAfterLast(".", "mp3").lowercase().takeIf { it.length <= 5 } ?: "mp3"
            val tempFile = File(context.cacheDir, "imp_${System.currentTimeMillis()}.tmp")

            try {
                inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                }
                val cacheManager = StreamAudioCacheManager.getInstance(context)
                if (!cacheManager.isValidAudioFile(tempFile)) {
                    return@withContext Result.failure(Exception("الملف المختار ليس ملفاً صوتياً صالحاً / Selected file is not a valid audio file"))
                }
                val trueExt = StreamAudioCacheManager.detectAudioExtension(tempFile, fallback = fallbackExt)

                val retriever = MediaMetadataRetriever()
                var title = displayName.substringBeforeLast(".").ifBlank { "Imported Audio" }
                var artist = "فنان غير معروف"
                var album = "ألبوم غير معروف"
                var durationMs = 0L
                var embeddedArtBytes: ByteArray? = null
                try {
                    java.io.FileInputStream(tempFile).use { fis ->
                        retriever.setDataSource(fis.fd)
                    }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { artist = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }?.let { album = it }
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    embeddedArtBytes = retriever.embeddedPicture
                } catch (_: Exception) {
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }

                val preservedTitle = title.trim().ifBlank { "Imported Audio" }
                val preservedArtist = artist.trim().ifBlank { "فنان غير معروف" }
                val savedPublic = PublicMusicStorageHelper.saveAudioToPublicDeviceStorage(
                    context = context,
                    sourceFile = tempFile,
                    artist = preservedArtist,
                    title = preservedTitle,
                    album = album.ifBlank { "Tunify" },
                    extension = trueExt,
                    durationMs = durationMs
                ) ?: return@withContext Result.failure(Exception("تعذر حفظ الملف الصوتي في ملفات الجهاز / Could not save imported audio file to device storage"))

                val artDir = File(context.filesDir, "track_art").apply { if (!exists()) mkdirs() }
                var extractedArtPath: String? = null
                if (embeddedArtBytes != null && embeddedArtBytes.size >= 256) {
                    runCatching {
                        val outArt = File(artDir, "art_imp_${System.currentTimeMillis()}.jpg")
                        outArt.writeBytes(embeddedArtBytes)
                        extractedArtPath = outArt.absolutePath
                    }
                }

                repository.removeDeletedRecordFor(
                    localUri = savedPublic.uriOrPath,
                    sourceUrl = null,
                    title = preservedTitle,
                    artist = preservedArtist
                )

                val song = Song(
                    id = 0L,
                    localUri = savedPublic.uriOrPath,
                    localFilePath = savedPublic.uriOrPath,
                    title = preservedTitle,
                    artist = preservedArtist,
                    album = album.ifBlank { "Tunify" },
                    durationMs = durationMs,
                    coverUri = extractedArtPath,
                    artworkUrl = extractedArtPath,
                    isDownloaded = true,
                    sourceUrl = null,
                    isFavorite = false,
                    addedDate = System.currentTimeMillis(),
                    fileSize = savedPublic.fileSize.takeIf { it > 0L } ?: size
                )
                val id = repository.insertSong(song)
                Result.success(song.copy(id = id))
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun removeTaskForSong(song: Song) {
        _activeTasksFlow.update { map ->
            map.filterValues { task ->
                task.localPath != song.localUri &&
                    (song.sourceUrl == null || task.url != song.sourceUrl) &&
                    !isSameTitle(task.title, song.title)
            }
        }
    }

    fun removeTaskByUrl(url: String) {
        val targetYt = extractYouTubeId(url)
        _activeTasksFlow.update { map ->
            map.filterValues { task ->
                val taskYt = extractYouTubeId(task.url)
                task.url != url && (targetYt == null || taskYt != targetYt)
            }
        }
    }

    fun removeTask(taskId: String) {
        _activeTasksFlow.update { it - taskId }
    }

    fun clearFailedTasks() {
        _activeTasksFlow.update { map ->
            map.filterValues { it.status != DownloadStatus.FAILED }
        }
    }

    fun clearAllTasks() {
        _activeTasksFlow.value = emptyMap()
    }

    private fun extractDurationMs(path: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            val file = File(path)
            if (file.exists()) {
                java.io.FileInputStream(file).use { fis ->
                    retriever.setDataSource(fis.fd)
                }
            } else {
                retriever.setDataSource(path)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(80).ifBlank { "audio" }
    }

    companion object {
        private const val TAG = "AudioDownloadManager"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val YT_ID_PATTERNS = listOf(
            Pattern.compile("(?:v=|/)([0-9A-Za-z_-]{11})(?:[?&/#]|$)"),
            Pattern.compile("youtu\\.be/([0-9A-Za-z_-]{11})"),
            Pattern.compile("shorts/([0-9A-Za-z_-]{11})"),
            Pattern.compile("embed/([0-9A-Za-z_-]{11})")
        )

        fun extractYouTubeId(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val trimmed = url.trim()
            if (trimmed.length == 11 && trimmed.matches(Regex("[0-9A-Za-z_-]{11}"))) {
                return trimmed
            }
            if (!trimmed.contains("youtu", ignoreCase = true)) return null
            for (pattern in YT_ID_PATTERNS) {
                val m = pattern.matcher(trimmed)
                if (m.find()) return m.group(1)
            }
            return null
        }

        fun isSameTitle(a: String?, b: String?): Boolean {
            if (a.isNullOrBlank() || b.isNullOrBlank()) return false
            val na = a.lowercase().replace(Regex("[^\\p{L}\\p{Nd}]"), "")
            val nb = b.lowercase().replace(Regex("[^\\p{L}\\p{Nd}]"), "")
            return na.isNotBlank() && na == nb
        }
    }
}
