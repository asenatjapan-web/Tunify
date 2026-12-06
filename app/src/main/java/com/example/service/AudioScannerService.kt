package com.example.service

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.example.data.db.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.model.AudioScanResult
import com.example.model.Song
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.example.util.PublicMusicStorageHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

/**
 * Per-File Local Audio Scanner with strict Artwork Isolation and Smart Artist Normalization:
 * - NEVER uses shared MediaStore folder/album art URIs (`content://media/external/audio/albumart/...`).
 * - Extracts embedded ID3v2 APIC / MP4 covr artwork strictly per individual file using a fresh
 *   MediaMetadataRetriever and writes it to `filesDir/track_art/art_<sha256>.jpg` keyed uniquely by file URI.
 * - Never shares mutable artwork variables across scan iterations.
 * - Normalizes every track's title & artist via ArtistNormalizer.
 * - When `forceRebuildArtwork = true` ("فحص الآن" / Scan Now), wipes stale artwork caches and
 *   repairs existing local tracks in Room cleanly.
 */
object AudioScannerService {
    private const val TAG = "AudioScannerService"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _scanResult = MutableStateFlow(AudioScanResult())
    val scanResult: StateFlow<AudioScanResult> = _scanResult.asStateFlow()

    fun startScan(context: Context, forceRebuildArtwork: Boolean = false) {
        if (_scanResult.value.isScanning) return
        val appContext = context.applicationContext

        scope.launch {
            _scanResult.value = AudioScanResult(
                isScanning = true,
                progress = 0.05f,
                statusText = if (forceRebuildArtwork) "Rebuilding covers & scanning..." else "Scanning audio storage..."
            )
            try {
                val artDir = File(appContext.filesDir, "track_art").apply {
                    if (forceRebuildArtwork && exists()) {
                        listFiles()?.forEach { runCatching { it.delete() } }
                    }
                    if (!exists()) mkdirs()
                }

                val repository = MusicRepository(AppDatabase.getDatabase(appContext))
                val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(appContext)
                val existingSongs = repository.getAllSongsOnce()
                val existingByUri = existingSongs.associateBy { it.localUri }.toMutableMap()
                val deletedList = repository.getDeletedSongsOnce()

                var scannedCount = 0
                var newFound = 0

                // 0. Strict On-Device Integrity Check: prune un-downloaded ghost cloud rows & corrupt/missing files
                val validExistingSongs = mutableListOf<Song>()
                val existingSignatureSet = mutableSetOf<String>()
                for (song in existingSongs) {
                    val hasPlayableLocalFile = PublicMusicStorageHelper.isAudioUriPlayableOnDevice(
                        appContext,
                        song.localUri,
                        cacheManager
                    )
                    val isCorruptJunk = !hasPlayableLocalFile || isCorruptOrJunkTrack(appContext, song, cacheManager)
                    if (!hasPlayableLocalFile || (forceRebuildArtwork && isCorruptJunk)) {
                        repository.deleteCorruptSongWithoutBlocking(song.id)
                        existingByUri.remove(song.localUri)
                    } else {
                        validExistingSongs.add(song)
                        existingSignatureSet.add(buildTrackDedupSignature(song.title, song.artist))
                    }
                }

                // 0b. Audit & rebuild per-file artwork and normalize artists/brackets on all existing local songs!
                val songsNeedingRepair = validExistingSongs.filter { song ->
                    val hasLegacyAlbumArt = song.coverUri?.contains("media/external/audio/albumart", ignoreCase = true) == true
                    val missingLocalArtFile = song.coverUri != null &&
                        !song.coverUri.startsWith("http") &&
                        !song.coverUri.startsWith("content://") &&
                        !File(song.coverUri.removePrefix("file://")).exists()
                    (forceRebuildArtwork && song.localUri.isNotBlank() && !song.localUri.startsWith("http")) ||
                        hasLegacyAlbumArt ||
                        missingLocalArtFile
                }

                songsNeedingRepair.forEachIndexed { index, song ->
                    val rebuiltCover: String? = when {
                        song.coverUri?.startsWith("http://") == true || song.coverUri?.startsWith("https://") == true -> {
                            song.coverUri
                        }
                        song.localUri.startsWith("content://") -> {
                            extractPerFileEmbeddedArtworkFromUri(appContext, Uri.parse(song.localUri), artDir)
                        }
                        song.localUri.isNotBlank() && !song.localUri.startsWith("http") -> {
                            val localFile = File(song.localUri.removePrefix("file://"))
                            if (localFile.exists()) {
                                extractPerFileEmbeddedArtworkFromFile(localFile, artDir)
                            } else null
                        }
                        else -> null
                    }

                    val repaired = song.copy(
                        coverUri = rebuiltCover,
                        artworkUrl = rebuiltCover
                    )
                    if (repaired != song) {
                        repository.updateSong(repaired)
                        existingByUri[repaired.localUri] = repaired
                    }
                    if (index % 8 == 0 && songsNeedingRepair.isNotEmpty()) {
                        _scanResult.value = _scanResult.value.copy(
                            progress = (0.05f + 0.25f * (index.toFloat() / songsNeedingRepair.size)).coerceIn(0.05f, 0.30f)
                        )
                    }
                }

                // 1. Scan real public Tunify folders (Music/Tunify, Download/Tunify) + legacy app folders
                val scannedDirs = PublicMusicStorageHelper.getPublicScanDirectories(appContext)

                val localFiles = scannedDirs.flatMap { dir ->
                    dir.listFiles()?.filter { f ->
                        f.isFile && f.length() >= 15_000L &&
                            f.extension.lowercase() in setOf("mp3", "m4a", "wav", "aac", "ogg", "flac", "webm", "opus") &&
                            cacheManager.isValidAudioFile(f)
                    }.orEmpty()
                }

                for (file in localFiles) {
                    scannedCount++
                    val path = file.absolutePath
                    if (path in existingByUri) continue
                    if (repository.matchesDeletedList(path, null, file.nameWithoutExtension, null, deletedList)) continue

                    val song = extractSongFromFile(file, artDir, cacheManager) ?: continue
                    val sig = buildTrackDedupSignature(song.title, song.artist)
                    if (sig in existingSignatureSet) continue
                    if (repository.matchesDeletedList(path, null, song.title, song.artist, deletedList)) continue

                    repository.insertSong(song)
                    existingByUri[path] = song
                    existingSignatureSet.add(sig)
                    newFound++
                }

                // 2. Scan Android MediaStore.Audio (explicitly prioritizes Music/Tunify & Download/Tunify for reinstall recovery!)
                try {
                    val projectionList = mutableListOf(
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST,
                        MediaStore.Audio.Media.ALBUM,
                        MediaStore.Audio.Media.DURATION,
                        MediaStore.Audio.Media.SIZE,
                        MediaStore.Audio.Media.DISPLAY_NAME
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        projectionList.add(MediaStore.Audio.Media.RELATIVE_PATH)
                    }
                    val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        "(${MediaStore.Audio.Media.SIZE} >= 15000) AND ((${MediaStore.Audio.Media.RELATIVE_PATH} LIKE '%Tunify%') OR (${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 15000))"
                    } else {
                        "${MediaStore.Audio.Media.SIZE} >= 15000 AND ${MediaStore.Audio.Media.DURATION} >= 15000"
                    }

                    appContext.contentResolver.query(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        projectionList.toTypedArray(),
                        selection,
                        null,
                        "${MediaStore.Audio.Media.DATE_ADDED} DESC"
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                        val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                        val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                        val displayNameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                        val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                        } else -1

                        val total = cursor.count.coerceAtLeast(1)
                        var idx = 0
                        while (cursor.moveToNext()) {
                            idx++
                            scannedCount++
                            val id = cursor.getLong(idCol)
                            val uriObj = ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                id
                            )
                            val contentUri = uriObj.toString()
                            if (contentUri in existingByUri) continue

                            val relPath = if (relPathCol >= 0) cursor.getString(relPathCol).orEmpty() else ""
                            val isInTunifyFolder = relPath.contains("Tunify", ignoreCase = true)

                            var durMs = cursor.getLong(durCol)
                            val fileSize = cursor.getLong(sizeCol)
                            if (fileSize < 15_000L) continue
                            if (durMs < 5_000L && isInTunifyFolder) {
                                durMs = extractDurationFromUri(appContext, uriObj)
                            }
                            if (durMs < 5_000L) continue

                            val rawTitle = cursor.getString(titleCol).orEmpty()
                            val rawDisplayName = if (displayNameCol >= 0) cursor.getString(displayNameCol).orEmpty() else ""
                            val rawArtist = cursor.getString(artistCol).orEmpty()
                            val rawAlbum = cursor.getString(albumCol).orEmpty()

                            val candidateTitle = when {
                                rawDisplayName.contains(" - ") && ArtistNormalizer.isUnknownArtist(rawArtist) ->
                                    rawDisplayName.substringBeforeLast(".")
                                rawTitle.isNotBlank() && !rawTitle.equals("<unknown>", ignoreCase = true) -> rawTitle
                                rawDisplayName.isNotBlank() -> rawDisplayName.substringBeforeLast(".")
                                else -> ""
                            }
                            if (!isValidTrackTitle(candidateTitle)) continue

                            val norm = ArtistNormalizer.normalizeTrack(candidateTitle, rawArtist, AppLanguage.ENGLISH)
                            val preservedTitle = candidateTitle.trim()
                            val preservedArtist = if (ArtistNormalizer.isUnknownArtist(rawArtist)) {
                                norm.displayArtist
                            } else {
                                rawArtist.trim()
                            }
                            if (!isValidTrackTitle(preservedTitle)) continue

                            val sig = buildTrackDedupSignature(preservedTitle, preservedArtist)
                            if (sig in existingSignatureSet) continue

                            // Strictly skip deleted songs (matches URI, sourceUrl, OR title+artist)
                            if (repository.matchesDeletedList(contentUri, null, preservedTitle, preservedArtist, deletedList)) {
                                continue
                            }

                            // Verify file descriptor is actually readable
                            if (PublicMusicStorageHelper.verifyContentUriSize(appContext, uriObj) < 15_000L) continue

                            // Strictly per-file embedded artwork (NEVER MediaStore shared folder/album art!)
                            val perFileCoverUri: String? = extractPerFileEmbeddedArtworkFromUri(appContext, uriObj, artDir)

                            val cleanAlbum = rawAlbum
                                .takeUnless {
                                    it.isBlank() || it.equals("<unknown>", ignoreCase = true) ||
                                        it.equals("Download", ignoreCase = true) ||
                                        it.equals("Music", ignoreCase = true)
                                } ?: "Tunify"

                            val song = Song(
                                id = 0L,
                                title = preservedTitle,
                                artist = preservedArtist,
                                album = cleanAlbum,
                                durationMs = durMs,
                                coverUri = perFileCoverUri,
                                artworkUrl = perFileCoverUri,
                                localUri = contentUri,
                                localFilePath = contentUri,
                                isDownloaded = true,
                                fileSize = fileSize,
                                addedDate = System.currentTimeMillis()
                            )
                            repository.insertSong(song)
                            existingByUri[contentUri] = song
                            existingSignatureSet.add(sig)
                            newFound++

                            if (idx % 6 == 0) {
                                _scanResult.value = _scanResult.value.copy(
                                    progress = (0.30f + 0.55f * (idx.toFloat() / total)).coerceIn(0.30f, 0.85f),
                                    scannedFilesCount = scannedCount,
                                    newSongsFound = newFound
                                )
                            }
                        }
                    }
                } catch (se: SecurityException) {
                    Log.w(TAG, "MediaStore.Audio permission not granted yet: ${se.message}")
                }

                // 3. Scan Android MediaStore.Downloads (API 29+) specifically for audio files saved in Download/Tunify
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        val dlProjection = arrayOf(
                            MediaStore.Downloads._ID,
                            MediaStore.Downloads.DISPLAY_NAME,
                            MediaStore.Downloads.SIZE,
                            MediaStore.Downloads.MIME_TYPE,
                            MediaStore.Downloads.RELATIVE_PATH
                        )
                        val dlSelection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE '%Tunify%' AND ${MediaStore.Downloads.SIZE} >= 15000"
                        appContext.contentResolver.query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            dlProjection,
                            dlSelection,
                            null,
                            "${MediaStore.Downloads.DATE_ADDED} DESC"
                        )?.use { cursor ->
                            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                            val mimeCol = cursor.getColumnIndex(MediaStore.Downloads.MIME_TYPE)
                            while (cursor.moveToNext()) {
                                scannedCount++
                                val id = cursor.getLong(idCol)
                                val displayName = cursor.getString(nameCol).orEmpty()
                                val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                                val ext = displayName.substringAfterLast(".", "").lowercase()
                                val isAudio = mime.startsWith("audio/", true) ||
                                    ext in setOf("mp3", "m4a", "wav", "aac", "ogg", "flac", "webm", "opus")
                                if (!isAudio) continue

                                val uriObj = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                                val contentUri = uriObj.toString()
                                if (contentUri in existingByUri) continue

                                val fileSize = cursor.getLong(sizeCol)
                                if (PublicMusicStorageHelper.verifyContentUriSize(appContext, uriObj) < 15_000L) continue

                                val extracted = extractMetadataFromUri(appContext, uriObj, displayName) ?: continue
                                val (normTitle, normArtist, durMs, embeddedArt) = extracted
                                if (durMs < 5_000L || !isValidTrackTitle(normTitle)) continue

                                val sig = buildTrackDedupSignature(normTitle, normArtist)
                                if (sig in existingSignatureSet) continue
                                if (repository.matchesDeletedList(contentUri, null, normTitle, normArtist, deletedList)) continue

                                val coverPath = writePerFileArtwork(contentUri, embeddedArt, artDir)
                                val song = Song(
                                    id = 0L,
                                    title = normTitle,
                                    artist = normArtist,
                                    album = "Tunify",
                                    durationMs = durMs,
                                    coverUri = coverPath,
                                    artworkUrl = coverPath,
                                    localUri = contentUri,
                                    localFilePath = contentUri,
                                    isDownloaded = true,
                                    fileSize = fileSize,
                                    addedDate = System.currentTimeMillis()
                                )
                                repository.insertSong(song)
                                existingByUri[contentUri] = song
                                existingSignatureSet.add(sig)
                                newFound++
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "MediaStore.Downloads Tunify scan skipped: ${e.message}")
                    }
                }

                _scanResult.value = AudioScanResult(
                    isScanning = false,
                    progress = 1f,
                    scannedFilesCount = scannedCount,
                    newSongsFound = newFound,
                    statusText = "Scan complete",
                    lastScanTimestamp = System.currentTimeMillis()
                )
            } catch (e: Exception) {
                Log.e(TAG, "Audio scan failed", e)
                _scanResult.value = AudioScanResult(
                    isScanning = false,
                    progress = 0f,
                    errorMessage = e.localizedMessage
                )
            }
        }
    }

    private fun isValidTrackTitle(title: String): Boolean {
        val meaningfulChars = title.trim().count { it.isLetterOrDigit() }
        return meaningfulChars >= 2
    }

    private fun isCorruptOrJunkTrack(
        context: Context,
        song: Song,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Boolean {
        // 1-letter / empty junk title with 0 duration (e.g. corrupt entry "ف")
        if (!isValidTrackTitle(song.title) && song.durationMs < 5_000L) return true
        if (song.localUri.startsWith("content://")) {
            val readable = try {
                context.contentResolver.openFileDescriptor(Uri.parse(song.localUri), "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            if (!readable) return true
            return song.durationMs <= 0L && !isValidTrackTitle(song.title)
        } else {
            val file = File(song.localUri.removePrefix("file://"))
            if (!file.exists() || !cacheManager.isValidAudioFile(file)) return true
            if (song.durationMs <= 0L && cacheManager.readDurationSidecarMs(file) <= 0L && !isValidTrackTitle(song.title)) {
                return true
            }
        }
        return false
    }

    private fun extractSongFromFile(
        file: File,
        artDir: File,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Song? {
        if (!cacheManager.isValidAudioFile(file)) return null

        val retriever = MediaMetadataRetriever()
        var rawTitle = file.nameWithoutExtension
        var rawArtist = ""
        var rawAlbum = "Tunify"
        var durationMs = 0L
        var hasAudio = false
        var embeddedBytes: ByteArray? = null

        try {
            java.io.FileInputStream(file).use { fis ->
                retriever.setDataSource(fis.fd)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }?.let { rawTitle = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }?.let { rawArtist = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }?.let { rawAlbum = it }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                .equals("yes", ignoreCase = true) || durationMs > 0L
            embeddedBytes = retriever.embeddedPicture
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        if (durationMs <= 0L) {
            durationMs = cacheManager.readDurationSidecarMs(file)
        }
        // Reject corrupt / 0-second / non-audio junk files!
        if ((!hasAudio && durationMs < 5_000L) || durationMs < 5_000L) {
            return null
        }

        val norm = ArtistNormalizer.normalizeTrack(rawTitle, rawArtist, AppLanguage.ENGLISH)
        val preservedTitle = rawTitle.trim()
        val preservedArtist = if (ArtistNormalizer.isUnknownArtist(rawArtist)) {
            norm.displayArtist
        } else {
            rawArtist.trim()
        }
        if (!isValidTrackTitle(preservedTitle)) return null

        val perFileCoverUri = writePerFileArtwork(file.absolutePath, embeddedBytes, artDir)

        return Song(
            id = 0L,
            title = preservedTitle,
            artist = preservedArtist,
            album = rawAlbum.takeUnless { it.equals("Download", true) || it.equals("Music", true) } ?: "Tunify",
            durationMs = durationMs,
            coverUri = perFileCoverUri,
            artworkUrl = perFileCoverUri,
            localUri = file.absolutePath,
            isDownloaded = true,
            fileSize = file.length(),
            addedDate = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
        )
    }

    private fun extractPerFileEmbeddedArtworkFromFile(file: File, artDir: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bytes = retriever.embeddedPicture
            writePerFileArtwork(file.absolutePath, bytes, artDir)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun extractPerFileEmbeddedArtworkFromUri(context: Context, uri: Uri, artDir: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture
            writePerFileArtwork(uri.toString(), bytes, artDir)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun writePerFileArtwork(uniqueTrackKey: String, bytes: ByteArray?, artDir: File): String? {
        if (bytes == null || bytes.size < 256) return null
        return try {
            val hash = sha256Short(uniqueTrackKey)
            val outFile = File(artDir, "art_$hash.jpg")
            outFile.writeBytes(bytes)
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private data class ExtractedUriAudioMeta(
        val title: String,
        val artist: String,
        val durationMs: Long,
        val embeddedArt: ByteArray?
    )

    private fun extractDurationFromUri(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun extractMetadataFromUri(context: Context, uri: Uri, displayName: String): ExtractedUriAudioMeta? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val rawTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: displayName.substringBeforeLast(".")
            val rawArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val art = retriever.embeddedPicture
            val norm = ArtistNormalizer.normalizeTrack(rawTitle, rawArtist, AppLanguage.ENGLISH)
            val preservedTitle = rawTitle.trim()
            val preservedArtist = if (ArtistNormalizer.isUnknownArtist(rawArtist)) {
                norm.displayArtist
            } else {
                rawArtist.trim()
            }
            ExtractedUriAudioMeta(preservedTitle, preservedArtist, durMs, art)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun buildTrackDedupSignature(title: String, artist: String): String {
        val normTitle = title.lowercase().replace(Regex("[^\\p{L}\\p{Nd}]"), "")
        val normArtist = ArtistNormalizer.canonicalArtistId(artist)
        return "$normArtist|$normTitle"
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }
}
