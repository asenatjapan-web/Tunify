package com.example.data.lyrics

import android.util.Base64
import android.util.Log
import com.example.model.LyricLine
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.regex.Pattern

data class ExtractedWebLyrics(
    val rawText: String,
    val title: String = "",
    val artist: String = "",
    val sourceName: String = "Web"
)

/**
 * Multi-site lyrics extractor & extra synced-LRC provider engine.
 * Supports:
 * - Direct .lrc / .txt URLs
 * - Genius (balanced div depth parser + __PRELOADED_STATE__)
 * - Musixmatch (__NEXT_DATA__ JSON + mxm-lyrics__content)
 * - AZLyrics, Letras.mus.br, Lyrics.com, LyricsTranslate, LyricsMode, SongLyrics
 * - Arabic lyrics websites (Kalemat, Fnanen, Aghani, Mawaly, El-Fann, Shiraa, etc.)
 * - Universal smart HTML lyrics container heuristic for ANY lyrics webpage
 * - Local .lrc sidecar files & embedded ID3v2 USLT / MP4 ©lyr metadata
 * - NetEase Cloud Music & Kugou synced LRC providers
 */
object LyricsUrlExtractor {

    private const val TAG = "LyricsUrlExtractor"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    /**
     * Reads a matching .lrc sidecar file next to a local audio file, or embedded ID3v2 USLT / MP4 ©lyr lyrics.
     */
    fun readLocalLrcOrEmbeddedLyrics(localUri: String?): String? {
        if (localUri.isNullOrBlank()) return null
        if (localUri.startsWith("http://", true) || localUri.startsWith("https://", true) || localUri.startsWith("content://", true)) {
            return null
        }

        val cleanPath = localUri.removePrefix("file://")
        val audioFile = File(cleanPath)
        if (!audioFile.exists() || !audioFile.canRead()) return null

        // 1. Check .lrc sidecar next to audio file
        val parent = audioFile.parentFile
        val baseName = audioFile.nameWithoutExtension
        if (parent != null && baseName.isNotBlank()) {
            val sidecarCandidates = listOf(
                File(parent, "$baseName.lrc"),
                File(parent, "$baseName.LRC"),
                File(parent, "$baseName.txt")
            )
            for (lrcFile in sidecarCandidates) {
                if (lrcFile.exists() && lrcFile.canRead() && lrcFile.length() in 10..500_000L) {
                    try {
                        val content = lrcFile.readText(Charsets.UTF_8).trim()
                        if (content.isNotBlank()) {
                            Log.d(TAG, "Loaded local sidecar lyrics: ${lrcFile.name}")
                            return content
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        // 2. Check embedded ID3v2 USLT frame (MP3) or MP4 ©lyr atom (M4A)
        return try {
            readEmbeddedId3OrMp4Lyrics(audioFile)
        } catch (_: Exception) {
            null
        }
    }

    private fun readEmbeddedId3OrMp4Lyrics(file: File): String? {
        val ext = file.extension.lowercase()
        val maxRead = minOf(file.length(), 512 * 1024L).toInt()
        if (maxRead < 64) return null

        val bytes = ByteArray(maxRead)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(bytes)
        }

        // MP3 ID3v2 USLT frame
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            val usltMarker = "USLT".toByteArray(Charsets.US_ASCII)
            val idx = indexOfBytes(bytes, usltMarker)
            if (idx > 0 && idx + 14 < bytes.size) {
                val frameSize = ((bytes[idx + 4].toInt() and 0xFF) shl 24) or
                    ((bytes[idx + 5].toInt() and 0xFF) shl 16) or
                    ((bytes[idx + 6].toInt() and 0xFF) shl 8) or
                    (bytes[idx + 7].toInt() and 0xFF)
                val safeSize = frameSize.coerceIn(0, bytes.size - (idx + 10))
                if (safeSize > 6) {
                    val encoding = bytes[idx + 10].toInt() and 0xFF
                    // Skip 1 byte encoding + 3 bytes language
                    val contentStart = idx + 14
                    val contentLen = safeSize - 4
                    if (contentStart + contentLen <= bytes.size) {
                        val charset: Charset = when (encoding) {
                            1 -> Charsets.UTF_16
                            2 -> Charsets.UTF_16BE
                            3 -> Charsets.UTF_8
                            else -> Charsets.ISO_8859_1
                        }
                        val raw = String(bytes, contentStart, contentLen, charset)
                        val cleaned = raw.substringAfter('\u0000', raw).replace("\u0000", "").trim()
                        if (cleaned.length > 20) return cleaned
                    }
                }
            }
        }

        // MP4/M4A ©lyr atom (0xA9 'l' 'y' 'r')
        if (ext == "m4a" || ext == "mp4" || ext == "aac") {
            val lyrMarker = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
            val idx = indexOfBytes(bytes, lyrMarker)
            if (idx > 0) {
                val dataMarker = "data".toByteArray(Charsets.US_ASCII)
                val dataIdx = indexOfBytes(bytes, dataMarker, startFrom = idx)
                if (dataIdx > idx && dataIdx + 12 < bytes.size && dataIdx - idx < 64) {
                    val dataAtomSize = ((bytes[dataIdx - 4].toInt() and 0xFF) shl 24) or
                        ((bytes[dataIdx - 3].toInt() and 0xFF) shl 16) or
                        ((bytes[dataIdx - 2].toInt() and 0xFF) shl 8) or
                        (bytes[dataIdx - 1].toInt() and 0xFF)
                    val textStart = dataIdx + 12
                    val textLen = (dataAtomSize - 16).coerceIn(0, bytes.size - textStart)
                    if (textLen > 20) {
                        val text = String(bytes, textStart, textLen, Charsets.UTF_8).trim()
                        if (text.length > 20) return text
                    }
                }
            }
        }

        return null
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, startFrom: Int = 0): Int {
        outer@ for (i in startFrom..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * Fetches and extracts lyrics from ANY supported lyrics URL (Genius, Musixmatch, AZLyrics,
     * Letras, Lyrics.com, LyricsTranslate, Arabic sites like Kalemat/Fnanen/Mawaly, raw .lrc, or generic web page).
     */
    fun fetchLyricsFromUrl(client: OkHttpClient, rawUrl: String): ExtractedWebLyrics? {
        val cleanUrl = rawUrl.trim().let {
            if (!it.startsWith("http://", true) && !it.startsWith("https://", true)) "https://$it" else it
        }
        if (!com.example.util.UrlSecurityValidator.isSafePublicHttpUrl(cleanUrl, resolveDns = true)) {
            Log.w(TAG, "Blocked unsafe lyrics URL")
            return null
        }

        try {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,*/*;q=0.7")
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "HTTP ${resp.code} fetching lyrics URL: $cleanUrl")
                    return null
                }
                val contentType = (resp.header("Content-Type", "") ?: "").lowercase()
                val body = resp.body?.string() ?: return null
                if (body.isBlank()) return null

                // 1. Direct LRC or plain text file URL
                if (cleanUrl.endsWith(".lrc", true) ||
                    cleanUrl.endsWith(".txt", true) ||
                    contentType.contains("text/plain") ||
                    (!body.contains("<html", true) && body.contains(Regex("\\[\\d{2}:\\d{2}")))
                ) {
                    return ExtractedWebLyrics(rawText = body.trim(), sourceName = "LRC File")
                }

                val lowerUrl = cleanUrl.lowercase()
                val pageTitle = extractPageTitle(body)

                // 2. Site-specific high-precision extractors
                val extracted: Pair<String, String>? = when {
                    lowerUrl.contains("genius.com") -> {
                        val txt = extractGeniusBalanced(body)
                        if (txt.isNotBlank()) txt to "Genius" else null
                    }
                    lowerUrl.contains("musixmatch.com") -> {
                        val txt = extractMusixmatch(body)
                        if (txt.isNotBlank()) txt to "Musixmatch" else null
                    }
                    lowerUrl.contains("azlyrics.com") -> {
                        val txt = extractAzLyrics(body)
                        if (txt.isNotBlank()) txt to "AZLyrics" else null
                    }
                    lowerUrl.contains("letras.mus.br") || lowerUrl.contains("letras.com") -> {
                        val txt = extractLetras(body)
                        if (txt.isNotBlank()) txt to "Letras" else null
                    }
                    lowerUrl.contains("lyrics.com") -> {
                        val txt = extractLyricsCom(body)
                        if (txt.isNotBlank()) txt to "Lyrics.com" else null
                    }
                    lowerUrl.contains("lyricstranslate.com") -> {
                        val txt = extractLyricsTranslate(body)
                        if (txt.isNotBlank()) txt to "LyricsTranslate" else null
                    }
                    else -> null
                }

                if (extracted != null && extracted.first.length >= 25) {
                    return ExtractedWebLyrics(
                        rawText = extracted.first,
                        title = pageTitle,
                        sourceName = extracted.second
                    )
                }

                // 3. JSON-LD structured lyrics fallback
                val jsonLdLyrics = extractJsonLdLyrics(body)
                if (jsonLdLyrics.length >= 25) {
                    return ExtractedWebLyrics(rawText = jsonLdLyrics, title = pageTitle, sourceName = "Web")
                }

                // 4. Universal smart HTML lyrics container extractor (works for Arabic sites: Kalemat, Fnanen, Mawaly, El-Fann, etc.)
                val genericLyrics = extractGenericHtmlLyrics(body)
                if (genericLyrics.length >= 25) {
                    return ExtractedWebLyrics(rawText = genericLyrics, title = pageTitle, sourceName = "Web")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed extracting lyrics from URL $cleanUrl", e)
        }
        return null
    }

    /**
     * Balanced-depth Genius lyrics extractor (handles nested divs inside data-lyrics-container="true")
     * with fallback to __PRELOADED_STATE__ JSON and legacy <div class="lyrics">.
     */
    fun extractGeniusBalanced(html: String): String {
        val sb = StringBuilder()
        val marker = "data-lyrics-container=\"true\""
        var searchIdx = 0

        while (true) {
            val attrIdx = html.indexOf(marker, searchIdx)
            if (attrIdx == -1) break
            val openTagEnd = html.indexOf('>', attrIdx)
            if (openTagEnd == -1) break

            // Walk forward tracking nested <div ...> and </div> tags
            var depth = 1
            var pos = openTagEnd + 1
            var endIdx = -1

            while (pos < html.length && depth > 0) {
                val nextOpen = html.indexOf("<div", pos, ignoreCase = true)
                val nextClose = html.indexOf("</div>", pos, ignoreCase = true)
                if (nextClose == -1) break

                if (nextOpen != -1 && nextOpen < nextClose) {
                    depth++
                    pos = nextOpen + 4
                } else {
                    depth--
                    if (depth == 0) {
                        endIdx = nextClose
                        break
                    }
                    pos = nextClose + 6
                }
            }

            if (endIdx > openTagEnd) {
                val innerHtml = html.substring(openTagEnd + 1, endIdx)
                // Remove Genius LyricsHeader / Contributor bar divs inside the container
                val cleanedInner = innerHtml.replace(
                    Regex("<div[^>]*class=\"[^\"]*(?:LyricsHeader|Contributors|Header)[^\"]*\"[^>]*>.*?</div>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                    ""
                )
                val text = htmlChunkToPlainText(cleanedInner)
                if (text.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append(text)
                }
                searchIdx = endIdx + 6
            } else {
                searchIdx = openTagEnd + 1
            }
        }

        if (sb.isBlank()) {
            val legacyMatcher = Pattern.compile("<div[^>]*class=\"lyrics\"[^>]*>(.*?)</div>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE).matcher(html)
            if (legacyMatcher.find()) {
                sb.append(htmlChunkToPlainText(legacyMatcher.group(1) ?: ""))
            }
        }

        return stripCommonWebNoise(sb.toString())
    }

    private fun extractMusixmatch(html: String): String {
        // 1. Try __NEXT_DATA__ JSON (contains clean full lyrics body)
        try {
            val nextDataMatcher = Pattern.compile("<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html)
            if (nextDataMatcher.find()) {
                val jsonText = nextDataMatcher.group(1) ?: ""
                val bodyMatcher = Pattern.compile("\"lyrics\"\\s*:\\s*\\{[^}]*?\"body\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(jsonText)
                if (bodyMatcher.find()) {
                    val escaped = bodyMatcher.group(1) ?: ""
                    val unescaped = JSONObject("{\"v\":\"$escaped\"}").optString("v", "")
                    if (unescaped.length > 25) return stripCommonWebNoise(unescaped)
                }
            }
        } catch (_: Exception) {}

        // 2. Fallback to mxm-lyrics__content spans
        val sb = StringBuilder()
        val spanPattern = Pattern.compile("<span[^>]*class=\"[^\"]*lyrics__content[^\"]*\"[^>]*>(.*?)</span>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        val m = spanPattern.matcher(html)
        while (m.find()) {
            val t = htmlChunkToPlainText(m.group(1) ?: "")
            if (t.isNotBlank()) sb.append(t).append("\n")
        }
        return stripCommonWebNoise(sb.toString())
    }

    private fun extractAzLyrics(html: String): String {
        val marker = "Usage of azlyrics.com content by any third-party lyrics provider is prohibited"
        val idx = html.indexOf(marker)
        if (idx != -1) {
            val commentEnd = html.indexOf("-->", idx)
            if (commentEnd != -1) {
                val divEnd = html.indexOf("</div>", commentEnd)
                if (divEnd > commentEnd) {
                    return stripCommonWebNoise(htmlChunkToPlainText(html.substring(commentEnd + 3, divEnd)))
                }
            }
        }
        return ""
    }

    private fun extractLetras(html: String): String {
        val patterns = listOf(
            Pattern.compile("<div[^>]*class=\"[^\"]*lyric-original[^\"]*\"[^>]*>(.*?)</div>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE),
            Pattern.compile("<div[^>]*class=\"[^\"]*cnt-letra[^\"]*\"[^>]*>(.*?)</div>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        )
        for (p in patterns) {
            val m = p.matcher(html)
            if (m.find()) {
                val text = stripCommonWebNoise(htmlChunkToPlainText(m.group(1) ?: ""))
                if (text.length >= 25) return text
            }
        }
        return ""
    }

    private fun extractLyricsCom(html: String): String {
        val m = Pattern.compile("<pre[^>]*id=\"lyric-body-text\"[^>]*>(.*?)</pre>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE).matcher(html)
        return if (m.find()) stripCommonWebNoise(htmlChunkToPlainText(m.group(1) ?: "")) else ""
    }

    private fun extractLyricsTranslate(html: String): String {
        val m = Pattern.compile("<div[^>]*class=\"[^\"]*ltf[^\"]*\"[^>]*>(.*?)</div>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE).matcher(html)
        return if (m.find()) stripCommonWebNoise(htmlChunkToPlainText(m.group(1) ?: "")) else ""
    }

    private fun extractJsonLdLyrics(html: String): String {
        try {
            val ldPattern = Pattern.compile("<script[^>]*type=\"application/ld\\+json\"[^>]*>(.*?)</script>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
            val m = ldPattern.matcher(html)
            while (m.find()) {
                val jsonText = m.group(1)?.trim() ?: continue
                if (jsonText.contains("lyrics", ignoreCase = true)) {
                    val obj = JSONObject(jsonText)
                    val lyricsObj = obj.optJSONObject("lyrics")
                    val text = lyricsObj?.optString("text", "")?.ifBlank { obj.optString("lyrics", "") } ?: ""
                    if (text.length >= 25) return stripCommonWebNoise(text)
                }
            }
        } catch (_: Exception) {}
        return ""
    }

    /**
     * Universal smart lyrics extractor for Arabic & international websites
     * (Kalemat, Fnanen, Mawaly, Aghani, El-Fann, Shiraa, SongLyrics, LyricsMode, etc.).
     */
    private fun extractGenericHtmlLyrics(html: String): String {
        // Strip non-content sections
        var cleaned = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<nav[^>]*>.*?</nav>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<header[^>]*>.*?</header>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<footer[^>]*>.*?</footer>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<aside[^>]*>.*?</aside>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

        // Priority 1: Containers with lyric/kalemat/words/song-text class or id
        val namedContainerRegex = Pattern.compile(
            "<(?:div|section|article|pre)[^>]*(?:class|id)=\"[^\"]*(?:lyric|kalemat|kalimat|words|song-text|song_text|entry-content|post-content|article-body|tlyrics)[^\"]*\"[^>]*>(.*?)</(?:div|section|article|pre)>",
            Pattern.DOTALL or Pattern.CASE_INSENSITIVE
        )
        var bestCandidate = ""
        var bestScore = 0.0

        val namedMatcher = namedContainerRegex.matcher(cleaned)
        while (namedMatcher.find()) {
            val text = stripCommonWebNoise(htmlChunkToPlainText(namedMatcher.group(1) ?: ""))
            val score = scoreLyricsCandidate(text)
            if (score > bestScore) {
                bestScore = score
                bestCandidate = text
            }
        }

        if (bestScore >= 12.0 && bestCandidate.length >= 40) {
            return bestCandidate
        }

        // Priority 2: Score all <article> and <div> blocks with multiple <br> or <p> tags
        val blockPattern = Pattern.compile("<(?:article|div)[^>]*>(.*?)</(?:article|div)>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        val blockMatcher = blockPattern.matcher(cleaned)
        while (blockMatcher.find()) {
            val raw = blockMatcher.group(1) ?: continue
            val brCount = Regex("<br\\s*/?>|</p>", RegexOption.IGNORE_CASE).findAll(raw).count()
            if (brCount < 5) continue
            val text = stripCommonWebNoise(htmlChunkToPlainText(raw))
            val score = scoreLyricsCandidate(text)
            if (score > bestScore) {
                bestScore = score
                bestCandidate = text
            }
        }

        return bestCandidate
    }

    private fun scoreLyricsCandidate(text: String): Double {
        if (text.length < 30 || text.length > 15_000) return 0.0
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size < 4) return 0.0
        val lyricLikeLines = lines.count { it.length in 3..110 && !it.startsWith("http", true) }
        val avgLen = lines.map { it.length }.average()
        if (avgLen > 140.0) return 0.0 // Likely prose article, not lyrics
        return lyricLikeLines.toDouble()
    }

    private fun extractPageTitle(html: String): String {
        val m = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE).matcher(html)
        return if (m.find()) htmlChunkToPlainText(m.group(1) ?: "").replace("\n", " ").trim() else ""
    }

    fun htmlChunkToPlainText(htmlChunk: String): String {
        var text = htmlChunk
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("</div>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]*>"), "")

        // Decode common HTML entities & numeric entities
        text = text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#x2F;", "/")
            .replace("&nbsp;", " ")
            .replace("&hellip;", "...")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")

        // Decode numeric decimal entities like &#1575; (common in Arabic sites)
        val decPattern = Pattern.compile("&#(\\d+);")
        val decMatcher = decPattern.matcher(text)
        val decSb = StringBuffer()
        while (decMatcher.find()) {
            val code = decMatcher.group(1)?.toIntOrNull()
            val replacement = if (code != null && code in 32..0x10FFFF) {
                String(Character.toChars(code))
            } else ""
            decMatcher.appendReplacement(decSb, java.util.regex.Matcher.quoteReplacement(replacement))
        }
        decMatcher.appendTail(decSb)
        text = decSb.toString()

        // Decode numeric hex entities like &#x0627;
        val hexPattern = Pattern.compile("&#x([0-9a-fA-F]+);")
        val hexMatcher = hexPattern.matcher(text)
        val hexSb = StringBuffer()
        while (hexMatcher.find()) {
            val code = hexMatcher.group(1)?.toIntOrNull(16)
            val replacement = if (code != null && code in 32..0x10FFFF) {
                String(Character.toChars(code))
            } else ""
            hexMatcher.appendReplacement(hexSb, java.util.regex.Matcher.quoteReplacement(replacement))
        }
        hexMatcher.appendTail(hexSb)

        return hexSb.toString()
            .lines()
            .map { it.trim() }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun stripCommonWebNoise(raw: String): String {
        val noiseKeywords = listOf(
            "you might also like",
            "see live",
            "get tickets",
            "embed",
            "contributors",
            "translations",
            "read more",
            "share this",
            "cookie policy",
            "privacy policy",
            "all rights reserved",
            "جميع الحقوق محفوظة",
            "شارك الكلمات",
            "أضف تعليق"
        )
        return raw.lines()
            .map { it.trim() }
            .filter { line ->
                if (line.isBlank()) return@filter true
                val lower = line.lowercase()
                if (lower.startsWith("http://") || lower.startsWith("https://")) return@filter false
                if (line.matches(Regex("^\\d+\\s*contributors?.*$", RegexOption.IGNORE_CASE))) return@filter false
                if (line.matches(Regex("^\\d+\\s*embed$", RegexOption.IGNORE_CASE))) return@filter false
                if (noiseKeywords.any { lower == it || (line.length < 55 && lower.contains(it)) }) return@filter false
                true
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * NetEase Cloud Music synced LRC search & fetch (strong global & indie synced LRC database).
     */
    fun queryNetEaseSyncedLrc(client: OkHttpClient, titleQuery: String): Pair<String, String>? {
        return try {
            val encoded = URLEncoder.encode(titleQuery.trim(), "UTF-8")
            val searchReq = Request.Builder()
                .url("https://music.163.com/api/search/get?s=$encoded&type=1&limit=5")
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://music.163.com/")
                .build()

            client.newCall(searchReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val root = JSONObject(body)
                val songs = root.optJSONObject("result")?.optJSONArray("songs") ?: return null
                if (songs.length() == 0) return null

                for (i in 0 until minOf(songs.length(), 3)) {
                    val songObj = songs.getJSONObject(i)
                    val id = songObj.optLong("id", 0L)
                    val songName = songObj.optString("name", "")
                    if (id <= 0L) continue

                    val lrcReq = Request.Builder()
                        .url("https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1")
                        .header("User-Agent", DESKTOP_UA)
                        .header("Referer", "https://music.163.com/")
                        .build()

                    client.newCall(lrcReq).execute().use { lrcResp ->
                        if (lrcResp.isSuccessful) {
                            val lrcJson = JSONObject(lrcResp.body?.string() ?: "{}")
                            val lrc = lrcJson.optJSONObject("lrc")?.optString("lyric", "")?.trim() ?: ""
                            if (lrc.contains(Regex("\\[\\d{2}:\\d{2}"))) {
                                return Pair(songName, lrc)
                            }
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.d(TAG, "NetEase LRC lookup skipped: ${e.message}")
            null
        }
    }

    /**
     * Kugou Synced LRC search & fetch (returns base64-decoded [mm:ss.xx] LRC).
     */
    fun queryKugouSyncedLrc(client: OkHttpClient, titleQuery: String, durationMs: Long): String? {
        return try {
            val encoded = URLEncoder.encode(titleQuery.trim(), "UTF-8")
            val durParam = if (durationMs > 10_000L) "&duration=$durationMs" else ""
            val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$encoded$durParam"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", DESKTOP_UA)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string() ?: "{}")
                val candidates = json.optJSONArray("candidates") ?: return null
                if (candidates.length() == 0) return null

                val first = candidates.getJSONObject(0)
                val id = first.optString("id", "")
                val accesskey = first.optString("accesskey", "")
                if (id.isBlank() || accesskey.isBlank()) return null

                val dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accesskey&fmt=lrc&charset=utf8"
                val dlReq = Request.Builder().url(dlUrl).header("User-Agent", DESKTOP_UA).build()
                client.newCall(dlReq).execute().use { dlResp ->
                    if (!dlResp.isSuccessful) return null
                    val dlJson = JSONObject(dlResp.body?.string() ?: "{}")
                    val b64 = dlJson.optString("content", "")
                    if (b64.isNotBlank()) {
                        val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8).trim()
                        if (decoded.contains(Regex("\\[\\d{2}:\\d{2}"))) {
                            return decoded
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.d(TAG, "Kugou LRC lookup skipped: ${e.message}")
            null
        }
    }

    /**
     * Generates smooth auto-paced synchronized LyricLines from plain lyrics (e.g. Genius or imported URL)
     * across the track duration so synchronized scrolling & tap-to-seek work even when no LRC file exists.
     */
    fun estimateSyncedLinesFromPlain(plainLyrics: String, durationMs: Long): List<LyricLine> {
        val rawLines = plainLyrics.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (rawLines.isEmpty()) return emptyList()

        val effectiveDuration = if (durationMs > 20_000L) durationMs else (rawLines.size * 3800L).coerceAtLeast(150_000L)
        // Leave a realistic intro (5%) and outro (5%) buffer
        val introMs = (effectiveDuration * 0.05).toLong().coerceIn(2_000L, 12_000L)
        val activeSpanMs = (effectiveDuration - introMs - (effectiveDuration * 0.05).toLong()).coerceAtLeast(15_000L)

        // Weight each line by character length (section markers like [Chorus] get small weight)
        val weights = rawLines.map { line ->
            if (line.startsWith("[") && line.endsWith("]")) 6.0
            else line.length.coerceIn(10, 80).toDouble()
        }
        val totalWeight = weights.sum().coerceAtLeast(1.0)

        var accumulatedWeight = 0.0
        return rawLines.mapIndexed { idx, line ->
            val timeMs = introMs + ((accumulatedWeight / totalWeight) * activeSpanMs).toLong()
            accumulatedWeight += weights[idx]
            LyricLine(timeMs = timeMs, text = line)
        }
    }
}
