package com.example.util

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.cache.StreamAudioCacheManager
import com.example.data.repository.MusicRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class SavedPublicAudio(
    val uriOrPath: String,
    val displayPath: String,
    val fileSize: Long,
    val isPublicSurvivesUninstall: Boolean
)

/**
 * Manages real public device storage for Tunify audio downloads so saved tracks:
 * 1) Appear directly in the phone's public Music/Tunify (or Download/Tunify) folder,
 * 2) Survive app uninstalls permanently,
 * 3) Play instantaneously offline via MediaStore content:// URI or direct file descriptor.
 */
object PublicMusicStorageHelper {

    private const val TAG = "PublicMusicStorageHelper"
    const val TUNIFY_FOLDER = "Tunify"
    const val MIN_VALID_AUDIO_BYTES = 15_000L

    fun buildSanitizedAudioFileName(
        artist: String?,
        title: String?,
        extension: String
    ): String {
        val cleanExt = extension.lowercase()
            .removePrefix(".")
            .takeIf { it in setOf("mp3", "m4a", "webm", "ogg", "aac", "wav", "flac", "opus") }
            ?: "mp3"
        val cleanTitle = stripIllegalPathChars(title.orEmpty()).ifBlank { "Audio Track" }
        val cleanArtist = stripIllegalPathChars(artist.orEmpty())
            .takeUnless { ArtistNormalizer.isUnknownArtist(it) }
            .orEmpty()

        val base = if (cleanArtist.isNotBlank() &&
            !cleanTitle.contains(cleanArtist, ignoreCase = true)
        ) {
            "$cleanArtist - $cleanTitle"
        } else {
            cleanTitle
        }
        return "${base.take(140).trim(' ', '.', '_', '-')}.$cleanExt"
    }

    fun stripIllegalPathChars(raw: String): String {
        return raw
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun mimeTypeForExtension(extension: String): String {
        return when (extension.lowercase().removePrefix(".")) {
            "mp3" -> "audio/mpeg"
            "m4a", "mp4" -> "audio/mp4"
            "webm" -> "audio/webm"
            "ogg", "opus" -> "audio/ogg"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            else -> "audio/mpeg"
        }
    }

    /**
     * Legacy helper returning an app-accessible Tunify music directory (used for fallback & scanning).
     */
    fun getPublicMusicDirectory(context: Context): File {
        val publicMusic = runCatching {
            @Suppress("DEPRECATION")
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), TUNIFY_FOLDER)
        }.getOrNull()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && publicMusic != null) {
            if (publicMusic.exists() || publicMusic.mkdirs()) {
                return publicMusic
            }
        }
        val externalMusic = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        val preferred = if (externalMusic != null) {
            File(externalMusic, TUNIFY_FOLDER)
        } else {
            File(context.filesDir, "music")
        }
        if (!preferred.exists()) {
            preferred.mkdirs()
        }
        return preferred
    }

    /**
     * Returns all physical directories to check during Scan Now (real public Music/Tunify & Download/Tunify
     * plus any legacy app directories).
     */
    fun getPublicScanDirectories(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        runCatching {
            @Suppress("DEPRECATION")
            dirs.add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), TUNIFY_FOLDER))
            @Suppress("DEPRECATION")
            dirs.add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), TUNIFY_FOLDER))
        }
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let {
            dirs.add(File(it, TUNIFY_FOLDER))
        }
        dirs.add(File(context.filesDir, "offline_music"))
        dirs.add(File(context.filesDir, "music"))
        return dirs.distinctBy { it.absolutePath }
    }

    /**
     * Persists a validated audio file directly into REAL public device storage:
     * - Android 10+ (API 29+): Writes via Scoped Storage MediaStore into `Music/Tunify/<Artist> - <Title>.<ext>`
     *   (with automatic fallback to `Download/Tunify/` if MIME/container requires Downloads). Zero write permissions needed!
     * - Android 9 and below (API <= 28): Writes directly to `/storage/emulated/0/Music/Tunify/` (or `Download/Tunify/`)
     *   and registers with MediaScannerConnection.
     *
     * Files saved via this method stay permanently in the user's phone Files/Music even if Tunify is uninstalled.
     */
    fun saveAudioToPublicDeviceStorage(
        context: Context,
        sourceFile: File,
        artist: String,
        title: String,
        album: String = "Tunify",
        extension: String = "mp3",
        durationMs: Long = 0L
    ): SavedPublicAudio? {
        if (!sourceFile.exists() || sourceFile.length() < MIN_VALID_AUDIO_BYTES) {
            Log.w(TAG, "Refusing to export invalid/small audio file: ${sourceFile.length()} bytes")
            return null
        }

        val expectedSize = sourceFile.length()
        val safeFileName = buildSanitizedAudioFileName(artist, title, extension)
        val mimeType = mimeTypeForExtension(extension)
        val cleanTitle = stripIllegalPathChars(title).ifBlank { "Audio Track" }
        val cleanArtist = stripIllegalPathChars(artist).ifBlank { "Unknown Artist" }
        val cleanAlbum = album.ifBlank { "Tunify" }

        // 1. Android 10+ (API 29+): Scoped Storage MediaStore -> Music/Tunify (then Download/Tunify fallback)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val baseName = safeFileName.substringBeforeLast(".")
            val extName = safeFileName.substringAfterLast(".", "m4a")
            val candidateNames = listOf(
                safeFileName,
                "$baseName (2).$extName",
                "$baseName (3).$extName",
                "$baseName (${System.currentTimeMillis() % 10000}).$extName"
            )

            for (candName in candidateNames) {
                val musicSaved = writeToMediaStoreAudioQ(
                    context = context,
                    sourceFile = sourceFile,
                    fileName = candName,
                    mimeType = mimeType,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanAlbum,
                    durationMs = durationMs,
                    expectedSize = expectedSize
                )
                if (musicSaved != null) return musicSaved
            }

            val downloadMimes = listOf(mimeType, "application/octet-stream").distinct()
            for (candMime in downloadMimes) {
                for (candName in candidateNames.take(3)) {
                    val downloadsSaved = writeToMediaStoreDownloadsQ(
                        context = context,
                        sourceFile = sourceFile,
                        fileName = candName,
                        mimeType = candMime,
                        expectedSize = expectedSize
                    )
                    if (downloadsSaved != null) return downloadsSaved
                }
            }
        }

        // 2. Android 9 and below (or OEM fallback): Direct public Music/Tunify or Download/Tunify folder
        @Suppress("DEPRECATION")
        val legacyPublicDirs = listOfNotNull(
            runCatching { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), TUNIFY_FOLDER) }.getOrNull(),
            runCatching { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), TUNIFY_FOLDER) }.getOrNull()
        )
        for (dir in legacyPublicDirs) {
            val saved = writeToDirectPublicFolder(context, sourceFile, dir, safeFileName, mimeType, expectedSize)
            if (saved != null) return saved
        }

        // 3. Last-resort app-accessible Music/Tunify fallback so strict OEM MediaStore quirks never fail a valid download
        val appExternalFallbackDir = getPublicMusicDirectory(context)
        writeToDirectPublicFolder(context, sourceFile, appExternalFallbackDir, safeFileName, mimeType, expectedSize)?.let {
            return it.copy(isPublicSurvivesUninstall = false)
        }

        return null
    }

    private fun writeToMediaStoreAudioQ(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        expectedSize: Long
    ): SavedPublicAudio? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_MUSIC}/$TUNIFY_FOLDER/"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            if (durationMs > 0L) {
                put(MediaStore.Audio.Media.DURATION, durationMs)
            }
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            insertedUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            var bytesWritten = 0L
            resolver.openOutputStream(insertedUri, "w")?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    bytesWritten = input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            } ?: throw IllegalStateException("openOutputStream returned null for $insertedUri")

            if (bytesWritten < MIN_VALID_AUDIO_BYTES || bytesWritten != expectedSize) {
                throw IllegalStateException("Short write to MediaStore Audio: $bytesWritten vs $expectedSize")
            }

            val finalizeValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(insertedUri, finalizeValues, null, null)

            // Verify written public URI is readable
            val verifiedSize = verifyContentUriSize(context, insertedUri)
            if (verifiedSize < MIN_VALID_AUDIO_BYTES) {
                throw IllegalStateException("Verification failed for MediaStore Audio URI ($verifiedSize bytes)")
            }

            Log.i(TAG, "Saved audio to public storage: $relativePath$fileName ($verifiedSize bytes)")
            SavedPublicAudio(
                uriOrPath = insertedUri.toString(),
                displayPath = "$relativePath$fileName",
                fileSize = verifiedSize,
                isPublicSurvivesUninstall = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore.Audio insert failed for $fileName ($mimeType): ${e.message}")
            insertedUri?.let { runCatching { resolver.delete(it, null, null) } }
            null
        }
    }

    private fun writeToMediaStoreDownloadsQ(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        expectedSize: Long
    ): SavedPublicAudio? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$TUNIFY_FOLDER/"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            var bytesWritten = 0L
            resolver.openOutputStream(insertedUri, "w")?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    bytesWritten = input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            } ?: throw IllegalStateException("openOutputStream returned null for $insertedUri")

            if (bytesWritten < MIN_VALID_AUDIO_BYTES || bytesWritten != expectedSize) {
                throw IllegalStateException("Short write to MediaStore Downloads: $bytesWritten vs $expectedSize")
            }

            val finalizeValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, finalizeValues, null, null)

            val verifiedSize = verifyContentUriSize(context, insertedUri)
            if (verifiedSize < MIN_VALID_AUDIO_BYTES) {
                throw IllegalStateException("Verification failed for MediaStore Downloads URI ($verifiedSize bytes)")
            }

            Log.i(TAG, "Saved audio to public Downloads: $relativePath$fileName ($verifiedSize bytes)")
            SavedPublicAudio(
                uriOrPath = insertedUri.toString(),
                displayPath = "$relativePath$fileName",
                fileSize = verifiedSize,
                isPublicSurvivesUninstall = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore.Downloads insert failed for $fileName: ${e.message}")
            insertedUri?.let { runCatching { resolver.delete(it, null, null) } }
            null
        }
    }

    private fun writeToDirectPublicFolder(
        context: Context,
        sourceFile: File,
        dir: File,
        fileName: String,
        mimeType: String,
        expectedSize: Long
    ): SavedPublicAudio? {
        return try {
            if (!dir.exists() && !dir.mkdirs()) return null
            var destFile = File(dir, fileName)
            if (destFile.exists()) {
                val base = fileName.substringBeforeLast(".")
                val ext = fileName.substringAfterLast(".", "mp3")
                var counter = 2
                while (destFile.exists() && counter < 50) {
                    destFile = File(dir, "$base ($counter).$ext")
                    counter++
                }
            }
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }
            if (!destFile.exists() || destFile.length() != expectedSize || destFile.length() < MIN_VALID_AUDIO_BYTES) {
                if (destFile.exists()) destFile.delete()
                return null
            }
            // Register immediately with Android MediaScanner so Files & Music apps index it
            runCatching {
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    arrayOf(destFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
            }
            SavedPublicAudio(
                uriOrPath = destFile.absolutePath,
                displayPath = destFile.absolutePath,
                fileSize = destFile.length(),
                isPublicSurvivesUninstall = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "Direct public folder write failed for ${dir.absolutePath}: ${e.message}")
            null
        }
    }

    fun verifyContentUriSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val statSize = pfd.statSize
                if (statSize >= MIN_VALID_AUDIO_BYTES) {
                    return statSize
                }
                // Some providers return statSize == -1; verify by reading header + checking stream
                if (statSize < 0L) {
                    var total = 0L
                    val buf = ByteArray(16 * 1024)
                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        while (true) {
                            val r = fis.read(buf)
                            if (r <= 0) break
                            total += r
                            if (total >= MIN_VALID_AUDIO_BYTES) return total
                        }
                    }
                    return total
                }
                statSize
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Strict On-Device Integrity Check:
     * Returns true ONLY if `uriOrPath` points to a real, readable, non-empty audio file on THIS device.
     * Cloud URLs (`http://`, `https://`), empty URIs, deleted files, and < 15KB corrupt stubs return false.
     */
    fun isAudioUriPlayableOnDevice(
        context: Context,
        uriOrPath: String?,
        cacheManager: StreamAudioCacheManager = StreamAudioCacheManager.getInstance(context)
    ): Boolean {
        val clean = uriOrPath?.trim().orEmpty()
        if (clean.isBlank() || clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            return false
        }
        return if (clean.startsWith("content://", true)) {
            verifyContentUriSize(context, Uri.parse(clean)) >= MIN_VALID_AUDIO_BYTES
        } else {
            val file = File(clean.removePrefix("file://"))
            file.exists() && file.isFile && cacheManager.isValidAudioFile(file)
        }
    }

    /**
     * Migrates any previously downloaded audio files stored in app-private folders
     * (`filesDir/music`, `filesDir/offline_music`, or `Android/data/.../files/Music/Tunify`)
     * into real public device storage (`Music/Tunify`) so they survive app uninstalls.
     */
    suspend fun migratePrivateFilesToPublicStorage(
        context: Context,
        repository: MusicRepository
    ) {
        try {
            val privateRoots = listOfNotNull(
                File(context.filesDir, "music").absolutePath,
                File(context.filesDir, "offline_music").absolutePath,
                context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.absolutePath
            )
            if (privateRoots.isEmpty()) return

            val cacheManager = StreamAudioCacheManager.getInstance(context)
            val allSongs = repository.getAllSongsOnce()
            for (song in allSongs) {
                val path = song.localUri.removePrefix("file://")
                if (path.startsWith("content://", true) || path.startsWith("http", true)) continue
                val isInPrivateDir = privateRoots.any { root -> path.startsWith(root) }
                if (!isInPrivateDir) continue

                val srcFile = File(path)
                if (!srcFile.exists() || !srcFile.isFile || !cacheManager.isValidAudioFile(srcFile)) continue

                val ext = StreamAudioCacheManager.detectAudioExtension(
                    srcFile,
                    fallback = srcFile.extension.ifBlank { "mp3" }
                )
                val migrated = saveAudioToPublicDeviceStorage(
                    context = context,
                    sourceFile = srcFile,
                    artist = song.artist,
                    title = song.title,
                    album = song.album,
                    extension = ext,
                    durationMs = song.durationMs
                )
                if (migrated != null) {
                    repository.updateSong(
                        song.copy(
                            localUri = migrated.uriOrPath,
                            localFilePath = migrated.uriOrPath,
                            isDownloaded = true,
                            fileSize = migrated.fileSize
                        )
                    )
                    runCatching { srcFile.delete() }
                    runCatching { File(srcFile.parentFile, "${srcFile.name}.dur").delete() }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Private-to-public migration skipped due to error", e)
        }
    }

    fun deleteAudioFile(context: Context, localUri: String): Boolean {
        val clean = localUri.trim()
        if (clean.isBlank() || clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            return false
        }
        return try {
            if (clean.startsWith("content://", ignoreCase = true)) {
                val rows = context.contentResolver.delete(Uri.parse(clean), null, null)
                rows > 0
            } else {
                val file = File(clean.removePrefix("file://"))
                if (file.exists()) file.delete() else false
            }
        } catch (se: SecurityException) {
            // On Android 11+, files restored after an uninstall/reinstall belong to a prior UID;
            // we still remove the song from Room + blocklist cleanly without crashing.
            Log.w(TAG, "Cannot physically delete external file owned by another install UID: $clean")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete audio file: $clean", e)
            false
        }
    }
}
