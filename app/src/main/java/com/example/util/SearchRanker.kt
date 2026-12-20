package com.example.util

import com.example.model.MusicResultType
import com.example.model.YouTubeSearchResult
import kotlin.math.abs

/**
 * Strict Original-Track Search Filter & Ranker for Tunify.
 *
 * Operates on RAW YouTube/Piped/Invidious metadata BEFORE display title cleanup
 * so official signals (`- Topic`, `VEVO`, Official Artist Channel badge, `Official Audio`)
 * are preserved and unwanted remixes/covers/shorts/compilations are hard-filtered out
 * unless the user explicitly requested them.
 */
object SearchRanker {

    data class RawSearchCandidate(
        val videoId: String,
        val rawTitle: String,
        val rawChannel: String,
        val durationSeconds: Long,
        val durationText: String,
        val thumbnailUrl: String,
        val isOfficialArtistChannel: Boolean = false,
        val isVerifiedChannel: Boolean = false
    )

    // Variant / alteration keywords that should be HARD-FILTERED unless explicitly requested in the query
    private val VARIANT_KEYWORDS = listOf(
        "remix", "ريمكس", "ريميكس",
        "slowed", "reverb", "سلو", "بطيء", "بطئ", "مبطأ", "مبطئ", "تبطيء",
        "sped up", "speed up", "مسرع", "مسرعه", "تسريع",
        "nightcore", "نايت كور",
        "cover", "كفر", "كوفر",
        "8d", "8d audio", "16d", "3d audio",
        "karaoke", "كاريوكي",
        "instrumental", "موسيقى فقط", "بدون موسيقى", "type beat",
        "live", "لايف", "حفلة", "حفله", "concert",
        "mashup", "ماش اب", "ماشاب",
        "مهرجان", "مهرجانات",
        "bass boosted", "bootleg", "dj ", "lofi", "lo-fi",
        "tiktok", "تيك توك", "flip", "rework", "edit",
        "توزيع", "مكس", "ميكس", "pitched", "acoustic version", "piano version", "guitar cover"
    )

    // Non-music video content keywords (always filtered unless explicitly searched)
    private val NON_MUSIC_KEYWORDS = listOf(
        "مسلسل", "حلقة", "فيلم كامل", "full movie", "episode", "season",
        "podcast", "بودكاست", "gameplay", "شرح", "طريقة عمل", "review",
        "مراجعة", "تحدي", "vlog", "فلوج", "مقابلة", "interview",
        "بث مباشر", "live stream", "tutorial", "reaction", "ردة فعل", "ريأكشن",
        "تحليل مباراة", "اهداف مباراة", "كوميديا", "مقلب", "prank",
        "اخبار", "news", "#shorts", "shorts", "teaser", "تيزر", "برومو", "promo",
        "snippet", "مقطع قصير", "behind the scenes", "كواليس"
    )

    // Strong positive signals for authentic original studio releases
    private val OFFICIAL_TITLE_SIGNALS = listOf(
        "official audio",
        "official music video",
        "official video",
        "official lyric video",
        "official visualizer",
        "الأغنية الرسمية",
        "الكليب الرسمي",
        "الفيديو الرسمي",
        "النسخة الأصلية",
        "الصوت الرسمي"
    )

    /**
     * Checks whether the user's query explicitly requested a remix, cover, slowed, live, or other variant.
     */
    fun queryExplicitlyRequestsVariant(query: String): Boolean {
        val normQuery = normalizeForMatching(query)
        if (normQuery.isBlank()) return false
        return VARIANT_KEYWORDS.any { keyword ->
            val normKey = normalizeForMatching(keyword)
            normKey.isNotBlank() && containsKeywordToken(normQuery, normKey)
        }
    }

    /**
     * Checks whether a candidate title or channel contains any unwanted variant keyword
     * that was NOT requested in the query.
     */
    fun hasUnrequestedVariant(rawTitle: String, rawChannel: String, query: String): Boolean {
        val normQuery = normalizeForMatching(query)
        val normTitle = normalizeForMatching(rawTitle)
        val normChannel = normalizeForMatching(rawChannel)
        val combined = "$normTitle $normChannel"

        return VARIANT_KEYWORDS.any { keyword ->
            val normKey = normalizeForMatching(keyword)
            normKey.isNotBlank() &&
                !containsKeywordToken(normQuery, normKey) &&
                containsKeywordToken(combined, normKey)
        }
    }

    /**
     * Hard-filters and ranks raw search candidates so the #1 result is always the official original track.
     */
    fun filterAndRank(
        candidates: List<RawSearchCandidate>,
        query: String,
        resultType: MusicResultType = MusicResultType.SONGS
    ): List<RawSearchCandidate> {
        if (candidates.isEmpty()) return emptyList()

        val normQuery = normalizeForMatching(query)
        val queryTokens = normQuery.split(" ").filter { it.length >= 2 }
        val userWantsVariant = queryExplicitlyRequestsVariant(query)

        // Deduplicate by videoId first while preserving official signals
        val unique = candidates
            .filter { it.videoId.isNotBlank() && it.rawTitle.isNotBlank() }
            .distinctBy { it.videoId }

        val strictFiltered = unique.filter { item ->
            val normTitle = normalizeForMatching(item.rawTitle)
            val normChannel = normalizeForMatching(item.rawChannel)
            val combined = "$normTitle $normChannel"

            // 1. Hard-filter non-music videos unless explicitly searched
            val isNonMusic = NON_MUSIC_KEYWORDS.any { bad ->
                val normBad = normalizeForMatching(bad)
                normBad.isNotBlank() &&
                    !containsKeywordToken(normQuery, normBad) &&
                    containsKeywordToken(combined, normBad)
            }
            if (isNonMusic) return@filter false

            // 2. Hard-filter Shorts (< 60s) and long compilations (> 10 min = 600s) for SONGS
            if (resultType == MusicResultType.SONGS && item.durationSeconds > 0L) {
                if (item.durationSeconds < 60L || item.durationSeconds > 600L) {
                    return@filter false
                }
            }

            // 3. Hard-filter remixes, covers, slowed, sped-up, nightcore, live, karaoke, mashup, etc.
            if (!userWantsVariant && hasUnrequestedVariant(item.rawTitle, item.rawChannel, query)) {
                return@filter false
            }

            true
        }

        // Only relax duration/non-music slightly if strict filtering removed 100% of items;
        // still NEVER let remixes/covers jump ahead of originals.
        val pool = if (strictFiltered.isNotEmpty()) {
            strictFiltered
        } else {
            unique.filter { item ->
                if (resultType == MusicResultType.SONGS && item.durationSeconds in 1L..44L) false
                else !(!userWantsVariant && hasUnrequestedVariant(item.rawTitle, item.rawChannel, query))
            }.ifEmpty { unique }
        }

        return pool.sortedByDescending { item ->
            scoreCandidate(item, normQuery, queryTokens, userWantsVariant)
        }
    }

    /**
     * Strictly verifies and picks the best candidate when resolving from metadata
     * (e.g., Spotify URL or AI Vibe recommendation).
     * Enforces:
     * 1. Zero unrequested remix/cover/slowed/live/karaoke/8D/mashup candidates.
     * 2. Duration tolerance `<= 15` seconds when expectedDurationMs is known.
     * 3. Official Audio / `- Topic` / Official Artist Channel priority.
     */
    fun selectBestVerifiedCandidate(
        candidates: List<RawSearchCandidate>,
        expectedTitle: String,
        expectedArtist: String? = null,
        expectedDurationMs: Long = 0L
    ): RawSearchCandidate? {
        val fullQuery = listOfNotNull(expectedArtist, expectedTitle)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val ranked = filterAndRank(candidates, fullQuery, MusicResultType.SONGS)
        if (ranked.isEmpty()) return null

        val userWantsVariant = queryExplicitlyRequestsVariant(fullQuery)
        val expectedSec = if (expectedDurationMs > 30_000L) expectedDurationMs / 1000L else 0L

        val verified = ranked.filter { cand ->
            if (!userWantsVariant && hasUnrequestedVariant(cand.rawTitle, cand.rawChannel, fullQuery)) {
                return@filter false
            }
            if (expectedSec > 0L && cand.durationSeconds > 0L) {
                if (abs(cand.durationSeconds - expectedSec) > 15L) {
                    return@filter false
                }
            }
            true
        }.sortedByDescending { cand ->
            val tightDurationBonus = if (expectedSec > 0L && cand.durationSeconds > 0L && abs(cand.durationSeconds - expectedSec) <= 6L) 1 else 0
            tightDurationBonus
        }

        return verified.firstOrNull() ?: ranked.firstOrNull { cand ->
            val variantAllowed = userWantsVariant || !hasUnrequestedVariant(cand.rawTitle, cand.rawChannel, fullQuery)
            val durationOk = expectedSec <= 0L || cand.durationSeconds <= 0L || abs(cand.durationSeconds - expectedSec) <= 25L
            variantAllowed && durationOk
        }
    }

    /**
     * Returns up to [limit] verified official original candidates (tolerating up to 25s studio-vs-MV intro difference)
     * so fallback downloaders can test `- Topic` / `VEVO` audio uploads if the primary videoId is blocked.
     */
    fun selectBestVerifiedCandidates(
        candidates: List<RawSearchCandidate>,
        expectedTitle: String,
        expectedArtist: String? = null,
        expectedDurationMs: Long = 0L,
        limit: Int = 3
    ): List<RawSearchCandidate> {
        val fullQuery = listOfNotNull(expectedArtist, expectedTitle)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val ranked = filterAndRank(candidates, fullQuery, MusicResultType.SONGS)
        if (ranked.isEmpty()) return emptyList()

        val userWantsVariant = queryExplicitlyRequestsVariant(fullQuery)
        val expectedSec = if (expectedDurationMs > 30_000L) expectedDurationMs / 1000L else 0L

        return ranked.filter { cand ->
            val variantAllowed = userWantsVariant || !hasUnrequestedVariant(cand.rawTitle, cand.rawChannel, fullQuery)
            val durationOk = expectedSec <= 0L || cand.durationSeconds <= 0L || abs(cand.durationSeconds - expectedSec) <= 25L
            variantAllowed && durationOk
        }.sortedByDescending { cand ->
            if (expectedSec > 0L && cand.durationSeconds > 0L && abs(cand.durationSeconds - expectedSec) <= 6L) 1 else 0
        }.take(limit)
    }

    /**
     * Converts a ranked RawSearchCandidate into a YouTubeSearchResult
     * while preserving the exact original YouTube title intact as requested.
     */
    fun toDisplayResult(
        candidate: RawSearchCandidate,
        targetType: MusicResultType
    ): YouTubeSearchResult {
        val originalTitle = candidate.rawTitle.trim().ifBlank { "أغنية صوتية" }
        val originalArtist = candidate.rawChannel
            .replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "YouTube" }

        val assignedType = when {
            targetType != MusicResultType.ALL -> targetType
            originalTitle.contains("album", ignoreCase = true) ||
                originalTitle.contains("ألبوم") -> MusicResultType.ALBUMS
            else -> MusicResultType.SONGS
        }

        val thumb = candidate.thumbnailUrl.ifBlank {
            "https://i.ytimg.com/vi/${candidate.videoId}/hqdefault.jpg"
        }

        return YouTubeSearchResult(
            id = candidate.videoId,
            title = originalTitle,
            artist = originalArtist,
            duration = candidate.durationText.ifBlank { formatSeconds(candidate.durationSeconds) },
            thumbnailUrl = thumb,
            url = "https://www.youtube.com/watch?v=${candidate.videoId}",
            resultType = assignedType
        )
    }

    fun parseDurationTextToSeconds(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val parts = raw.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            2 -> parts[0] * 60L + parts[1]
            1 -> parts[0]
            else -> 0L
        }
    }

    fun formatSeconds(seconds: Long): String {
        if (seconds <= 0L) return ""
        val mins = seconds / 60L
        val secs = seconds % 60L
        return if (mins >= 60L) {
            val hrs = mins / 60L
            val remMins = mins % 60L
            String.format("%d:%02d:%02d", hrs, remMins, secs)
        } else {
            String.format("%d:%02d", mins, secs)
        }
    }

    private fun scoreCandidate(
        item: RawSearchCandidate,
        normQuery: String,
        queryTokens: List<String>,
        userWantsVariant: Boolean
    ): Int {
        val rawTitleLower = item.rawTitle.lowercase()
        val rawChannelLower = item.rawChannel.lowercase()
        val normTitle = normalizeForMatching(item.rawTitle)
        val normChannel = normalizeForMatching(item.rawChannel)
        val combinedNorm = "$normTitle $normChannel"

        var score = 0

        // 1. Massive priority boost for YouTube Music auto-generated studio masters (`- Topic`),
        //    Verified Official Artist Channels, and VEVO / Official record label channels.
        if (rawChannelLower.endsWith("- topic") || rawChannelLower.endsWith("topic")) {
            score += 125
        }
        if (item.isOfficialArtistChannel) {
            score += 115
        }
        if (rawChannelLower.contains("vevo")) {
            score += 100
        }
        if (item.isVerifiedChannel && !item.isOfficialArtistChannel) {
            score += 45
        }
        if (rawChannelLower.contains("official") || rawChannelLower.contains("rotana") ||
            rawChannelLower.contains("nogoum") || rawChannelLower.contains("mazzika") ||
            rawChannelLower.contains("universal music") || rawChannelLower.contains("sony music") ||
            rawChannelLower.contains("warner music")
        ) {
            score += 50
        }

        // 2. Strong boost for Official Audio / Official Music Video titles
        if (OFFICIAL_TITLE_SIGNALS.any { rawTitleLower.contains(it) }) {
            score += 70
        }

        // 3. Exact & high-coverage query matching (Arabic & English normalized)
        if (normQuery.isNotBlank()) {
            if (normTitle == normQuery) {
                score += 90
            } else if (normTitle.contains(normQuery)) {
                score += 65
            } else if (combinedNorm.contains(normQuery)) {
                score += 50
            }

            if (queryTokens.isNotEmpty()) {
                val matchedTokens = queryTokens.count { token -> combinedNorm.contains(token) }
                val matchRatio = matchedTokens.toFloat() / queryTokens.size.toFloat()
                score += (matchedTokens * 18)
                if (matchRatio >= 0.99f) score += 35
                else if (matchRatio < 0.4f) score -= 55
            }
        }

        // 4. Ideal studio track length (2 to 6 minutes)
        when (item.durationSeconds) {
            in 110L..360L -> score += 22
            in 60L..109L -> score += 5
            in 361L..600L -> score += 8
            in 1L..59L -> score -= 180
            else -> if (item.durationSeconds > 600L) score -= 180
        }

        // 5. Severe penalty if any unrequested variant survived fallback
        if (!userWantsVariant && hasUnrequestedVariant(item.rawTitle, item.rawChannel, normQuery)) {
            score -= 500
        }

        return score
    }

    private fun cleanDisplayTitle(raw: String): String {
        var clean = raw
        val garbagePatterns = listOf(
            "(Official Music Video)", "[Official Music Video]",
            "(Official Video)", "[Official Video]",
            "(Official Audio)", "[Official Audio]",
            "(Official Lyric Video)", "[Official Lyric Video]",
            "(Official Visualizer)", "[Official Visualizer]",
            "(Lyric Video)", "[Lyric Video]",
            "(Lyrics)", "[Lyrics]",
            "(Audio)", "[Audio]",
            "(فيديو كليب)", "[فيديو كليب]",
            "(الكليب الرسمي)", "[الكليب الرسمي]",
            "(الفيديو الرسمي)", "[الفيديو الرسمي]",
            "(النسخة الأصلية)", "[النسخة الأصلية]",
            "(الأغنية الرسمية)", "[الأغنية الرسمية]",
            "(حصرياً)", "[حصرياً]", "(حصريا)", "[حصريا]",
            "HD", "4K"
        )
        for (garbage in garbagePatterns) {
            clean = clean.replace(garbage, "", ignoreCase = true)
        }
        return clean.trim().replace(Regex("\\s+"), " ")
    }

    private fun normalizeForMatching(text: String): String {
        var s = text.lowercase().trim()
        // Normalize Arabic diacritics, alef forms, yaa, taa marbuta
        s = s.replace(Regex("[\u064B-\u065F\u0670]"), "")
        s = s.replace(Regex("[أإآ]"), "ا")
        s = s.replace("ى", "ي")
        s = s.replace("ة", "ه")
        s = s.replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun containsKeywordToken(haystack: String, needle: String): Boolean {
        if (needle.isBlank() || haystack.isBlank()) return false
        if (needle.contains(" ")) {
            return haystack.contains(needle)
        }
        // Boundary-safe match for short ASCII tokens like "8d", "dj", "live", "edit"
        return if (needle.length <= 4 && needle.all { it.code < 128 }) {
            Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack)
        } else {
            haystack.contains(needle)
        }
    }
}
