package com.example.util

import com.example.util.SearchRanker.RawSearchCandidate
import kotlin.math.abs

data class SpotifyScoredCandidate(
    val candidate: RawSearchCandidate,
    val score: Int,
    val titleMatchRatio: Float,
    val artistMatched: Boolean,
    val durationDiffSec: Long?,
    val passedStrictThreshold: Boolean
)

data class SpotifyTrackMatchResult(
    val verifiedForAutoDownload: List<RawSearchCandidate>,
    val topPickerCandidates: List<RawSearchCandidate>,
    val scoredCandidates: List<SpotifyScoredCandidate>,
    val needsReview: Boolean,
    val bestConfidenceScore: Int
)

/**
 * Strict Spotify-to-Audio Track Matcher.
 * 1. Cleans search queries by stripping noise suffixes like `(feat. ...)`, `(with ...)`,
 *    `[Remastered]`, `- Single Version`, and extra parenthetical notes while keeping core title + primary artist.
 * 2. Scores and gates candidates on:
 *    - Unwanted variant rejection (remix, slowed, sped up, nightcore, cover, live, karaoke, instrumental, 8d, etc.)
 *      unless explicitly present in the Spotify track name itself.
 *    - Core song title presence (supports Arabic/English normalization & bilingual split titles).
 *    - Artist name presence (including bilingual Arabic/English equivalents from ArtistNormalizer).
 *    - Duration proximity <= 20 seconds when Spotify track duration is known.
 *    - Minimum confidence score threshold; if none pass, flags track as `needsReview`.
 */
object SpotifyTrackMatcher {

    const val MAX_DURATION_DIFF_SECONDS = 20L
    const val MIN_CONFIDENCE_SCORE = 140

    private val NOISE_SUFFIX_PATTERNS = listOf(
        // Featured / collab parentheticals and inline suffixes
        Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|prod\.?\s+by)\b[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE),
        Regex("""\s+[-–—]\s+(?:feat\.?|ft\.?|featuring|with)\b.*$""", RegexOption.IGNORE_CASE),
        Regex("""\s+\b(?:feat\.?|ft\.?)\s+[^-–—\(\[]+$""", RegexOption.IGNORE_CASE),
        // Edition / version / remaster tags
        Regex("""\s*[\(\[]\s*[^)\]]*\b(?:remaster(?:ed)?|single\s+version|album\s+version|radio\s+edit|original\s+mix|deluxe(?:\s+edition)?|bonus\s+track|explicit|clean\s+version|stereo\s+mix|mono|anniversary|expanded|from\s+["“].*?["”]|soundtrack)\b[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE),
        Regex("""\s+[-–—]\s+(?:(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?|single\s+version|album\s+version|radio\s+edit|original\s+mix|deluxe(?:\s+edition)?|bonus\s+track|explicit|from\s+.*)$""", RegexOption.IGNORE_CASE),
        // Extra trailing parenthetical / bracket notes when core title precedes them
        Regex("""\s+\([^()]{2,64}\)\s*$"""),
        Regex("""\s+\[[^\[\]]{2,64}\]\s*$""")
    )

    private val OFFICIAL_AUDIO_SIGNALS = listOf(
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

    private val STRICT_VARIANT_TOKENS = listOf(
        "remix", "ريمكس", "ريميكس",
        "slowed", "reverb", "سلو", "بطيء", "بطئ", "مبطأ", "مبطئ", "تبطيء",
        "sped up", "speed up", "مسرع", "مسرعه", "تسريع",
        "nightcore", "نايت كور",
        "cover", "كفر", "كوفر",
        "live", "لايف", "حفلة", "حفله", "concert",
        "karaoke", "كاريوكي",
        "instrumental", "موسيقى فقط", "بدون موسيقى", "type beat",
        "8d", "8d audio", "16d", "3d audio",
        "mashup", "ماش اب", "ماشاب",
        "bass boosted", "bootleg", "lofi", "lo-fi",
        "tiktok", "تيك توك", "acoustic version", "piano version", "guitar cover",
        "edit", "flip", "rework", "ميكس"
    )

    private val NON_MUSIC_KEYWORDS = listOf(
        "podcast", "بودكاست", "interview", "مقابلة", "reaction", "ردة فعل", "ريأكشن",
        "tutorial", "شرح", "gameplay", "vlog", "فلوج", "#shorts", "shorts",
        "teaser", "تيزر", "promo", "برومو", "full album", "ألبوم كامل", "mixtape", "كولكشن"
    )

    /**
     * Strips noise suffixes like `(feat. ...)`, `(with ...)`, `[Remastered]`, `- Single Version`,
     * and trailing parenthetical notes while keeping the core song title intact.
     */
    fun extractCoreTitle(rawTitle: String): String {
        val trimmed = rawTitle.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
        if (trimmed.isBlank()) return ""

        var current = trimmed
        // Repeatedly strip trailing noise suffixes as long as meaningful core title (>= 2 chars) survives
        var changed = true
        var guard = 0
        while (changed && guard < 6) {
            changed = false
            guard++
            for (pattern in NOISE_SUFFIX_PATTERNS) {
                val candidate = pattern.replace(current, "").trim(' ', '-', '–', '—', '|', '•', '·')
                if (candidate != current && candidate.length >= 2) {
                    current = candidate
                    changed = true
                }
            }
        }
        return current.replace(Regex("\\s+"), " ").trim().ifBlank { trimmed }
    }

    /**
     * Extracts the primary artist before collaboration separators (`,`, `&`, `feat.`, `with`, `x`, `مع`).
     */
    fun extractPrimaryArtist(rawArtist: String): String {
        val trimmed = rawArtist.replace('\u00A0', ' ').trim()
        if (trimmed.isBlank() || ArtistNormalizer.isUnknownArtist(trimmed)) return ""
        val primary = trimmed
            .split(Regex("\\s*(?:,|&|\\bx\\b|\\b×\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b|\\s+مع\\s+)\\s*", RegexOption.IGNORE_CASE))
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
        return if (ArtistNormalizer.isUnknownArtist(primary)) "" else primary
    }

    /**
     * Builds a clean search query containing primary artist + core song title.
     * Preserves an explicit variant tag ONLY if the original Spotify title itself asks for it.
     */
    fun buildCleanSearchQuery(rawTitle: String, rawArtist: String): String {
        val coreTitle = extractCoreTitle(rawTitle)
        val primaryArtist = extractPrimaryArtist(rawArtist)
        val requestedVariant = detectRequestedVariantInTitle(rawTitle)

        return listOf(primaryArtist, coreTitle, requestedVariant)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { rawTitle.trim() }
    }

    /**
     * Generates up to 2 clean search queries (primary clean query + official audio query) for fallback recall.
     */
    fun buildSearchQueries(rawTitle: String, rawArtist: String): List<String> {
        val cleanPrimary = buildCleanSearchQuery(rawTitle, rawArtist)
        val coreTitle = extractCoreTitle(rawTitle)
        val primaryArtist = extractPrimaryArtist(rawArtist)

        val officialQuery = listOf(coreTitle, primaryArtist, "official audio")
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

        return listOf(cleanPrimary, officialQuery)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
    }

    /**
     * Extended clean query chain used when primary queries return sparse candidates.
     */
    fun buildExtendedSearchQueries(rawTitle: String, rawArtist: String): List<String> {
        val base = buildSearchQueries(rawTitle, rawArtist)
        val coreTitle = extractCoreTitle(rawTitle)
        val primaryArtist = extractPrimaryArtist(rawArtist)
        val audioQuery = listOf(coreTitle, primaryArtist, "audio")
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val lyricsQuery = listOf(coreTitle, primaryArtist, "lyrics")
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        return (base + listOfNotNull(audioQuery, lyricsQuery, coreTitle.takeIf { it.length >= 3 }))
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(5)
    }

    /**
     * Clean fallback selection when strict threshold returns empty (e.g., music video with +25s intro
     * or transliterated/label channel uploader). Still strictly rejects remixes, slowed, nightcore,
     * covers, karaoke, live concerts, and 8D versions unless present in the Spotify title.
     */
    fun selectRelaxedCleanFallback(
        candidates: List<RawSearchCandidate>,
        expectedTitle: String,
        expectedArtist: String,
        expectedDurationMs: Long,
        limit: Int = 5
    ): List<RawSearchCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val eval = evaluateTrackMatch(
            candidates = candidates,
            expectedTitle = expectedTitle,
            expectedArtist = expectedArtist,
            expectedDurationMs = expectedDurationMs,
            autoLimit = limit,
            pickerLimit = limit
        )
        if (eval.verifiedForAutoDownload.isNotEmpty()) {
            return eval.verifiedForAutoDownload
        }
        return eval.scoredCandidates
            .filter { scored ->
                val cand = scored.candidate
                val durationCliffCompensation = if ((scored.durationDiffSec ?: 0L) > MAX_DURATION_DIFF_SECONDS) 400 else 0
                val isOfficialSource = cand.isOfficialArtistChannel ||
                    cand.isVerifiedChannel ||
                    cand.rawChannel.endsWith("- topic", ignoreCase = true) ||
                    cand.rawChannel.endsWith("topic", ignoreCase = true)
                val strongTitleAndDurationMatch = scored.titleMatchRatio >= 0.85f &&
                    ((scored.durationDiffSec != null && scored.durationDiffSec <= 40L) || isOfficialSource)
                val artistPenaltyCompensation = if (!scored.artistMatched && strongTitleAndDurationMatch) 160 else 0
                val relaxedConfidence = scored.score + durationCliffCompensation + artistPenaltyCompensation
                !hasNonMusicSignal(cand, expectedTitle) &&
                    !hasDisallowedVariant(cand.rawTitle, cand.rawChannel, expectedTitle) &&
                    scored.titleMatchRatio >= 0.55f &&
                    (scored.durationDiffSec == null || scored.durationDiffSec <= 50L) &&
                    (scored.artistMatched || strongTitleAndDurationMatch) &&
                    (cand.durationSeconds == 0L || cand.durationSeconds in 45L..660L) &&
                    relaxedConfidence >= 120
            }
            .take(limit)
            .map { it.candidate }
    }

    /**
     * Strictly scores and verifies raw candidates for a Spotify track.
     * Returns `needsReview = true` when no candidate clears the strict confidence bar.
     */
    fun evaluateTrackMatch(
        candidates: List<RawSearchCandidate>,
        expectedTitle: String,
        expectedArtist: String,
        expectedDurationMs: Long,
        autoLimit: Int = 3,
        pickerLimit: Int = 4
    ): SpotifyTrackMatchResult {
        if (candidates.isEmpty()) {
            return SpotifyTrackMatchResult(
                verifiedForAutoDownload = emptyList(),
                topPickerCandidates = emptyList(),
                scoredCandidates = emptyList(),
                needsReview = true,
                bestConfidenceScore = 0
            )
        }

        val unique = candidates
            .filter { it.videoId.isNotBlank() && it.rawTitle.isNotBlank() }
            .distinctBy { it.videoId }

        val coreTitle = extractCoreTitle(expectedTitle)
        val titleParts = splitTitleVariants(coreTitle, expectedTitle)
        val artistAliases = collectArtistMatchAliases(expectedArtist)
        val requireArtistMatch = artistAliases.isNotEmpty()
        val expectedDurationSec = if (expectedDurationMs > 25_000L) expectedDurationMs / 1000L else 0L

        val scored = unique.map { cand ->
            scoreSingleCandidate(
                cand = cand,
                rawSpotifyTitle = expectedTitle,
                titleParts = titleParts,
                artistAliases = artistAliases,
                requireArtistMatch = requireArtistMatch,
                expectedDurationSec = expectedDurationSec
            )
        }.sortedByDescending { it.score }

        val verified = scored
            .filter { it.passedStrictThreshold }
            .take(autoLimit)
            .map { it.candidate }

        val pickerCandidates = scored
            .filter { !hasNonMusicSignal(it.candidate, expectedTitle) }
            .ifEmpty { scored }
            .take(pickerLimit)
            .map { it.candidate }

        return SpotifyTrackMatchResult(
            verifiedForAutoDownload = verified,
            topPickerCandidates = pickerCandidates,
            scoredCandidates = scored,
            needsReview = verified.isEmpty(),
            bestConfidenceScore = scored.firstOrNull()?.score ?: 0
        )
    }

    private fun scoreSingleCandidate(
        cand: RawSearchCandidate,
        rawSpotifyTitle: String,
        titleParts: List<String>,
        artistAliases: List<String>,
        requireArtistMatch: Boolean,
        expectedDurationSec: Long
    ): SpotifyScoredCandidate {
        val rawTitleLower = cand.rawTitle.lowercase()
        val rawChannelLower = cand.rawChannel.lowercase()
        val normCandTitle = normalizeText(cand.rawTitle)
        val normCandChannel = normalizeText(cand.rawChannel)
        val normCombined = "$normCandTitle $normCandChannel".trim()

        // 1. Check non-music noise
        val isNonMusic = hasNonMusicSignal(cand, rawSpotifyTitle)

        // 2. Check unwanted variants UNLESS explicitly present in the Spotify track title itself
        val hasUnwantedVariant = hasDisallowedVariant(cand.rawTitle, cand.rawChannel, rawSpotifyTitle)

        // 3. Check core title coverage (take highest ratio across bilingual segments if applicable)
        var bestTitleRatio = 0f
        var exactTitleSubstring = false
        for (part in titleParts) {
            val normPart = normalizeText(part)
            if (normPart.isBlank()) continue
            if (normCandTitle.contains(normPart)) {
                bestTitleRatio = 1f
                exactTitleSubstring = true
                break
            }
            val tokens = tokenizeTitle(normPart)
            if (tokens.isNotEmpty()) {
                val matched = tokens.count { tok -> containsTokenOrWord(normCandTitle, tok) }
                val ratio = matched.toFloat() / tokens.size.toFloat()
                val passesPart = if (tokens.size <= 2) ratio >= 0.99f else (ratio >= 0.60f && matched >= 2)
                if (ratio > bestTitleRatio) {
                    bestTitleRatio = ratio
                }
                if (passesPart) {
                    bestTitleRatio = maxOf(bestTitleRatio, ratio)
                }
            }
        }
        val titleTokensSample = tokenizeTitle(normalizeText(titleParts.firstOrNull().orEmpty()))
        val titleMatched = exactTitleSubstring || if (titleTokensSample.size <= 2) {
            bestTitleRatio >= 0.99f
        } else {
            bestTitleRatio >= 0.60f
        }

        // 4. Check artist presence (including bilingual Arabic/English equivalents)
        var artistInChannel = false
        var artistInTitle = false
        for (alias in artistAliases) {
            val normAlias = normalizeText(alias)
            if (normAlias.length < 2) continue
            if (matchesArtistAlias(normCandChannel, normAlias)) {
                artistInChannel = true
                break
            }
            if (matchesArtistAlias(normCandTitle, normAlias)) {
                artistInTitle = true
            }
        }
        val artistMatched = !requireArtistMatch || artistInChannel || artistInTitle

        // 5. Check duration (<= 20s tolerance when expectedDurationSec is known)
        val durationDiffSec: Long? = if (expectedDurationSec > 0L && cand.durationSeconds > 0L) {
            abs(cand.durationSeconds - expectedDurationSec)
        } else null

        val durationOk = when {
            durationDiffSec != null -> durationDiffSec <= MAX_DURATION_DIFF_SECONDS
            cand.durationSeconds > 0L -> cand.durationSeconds in 45L..600L
            else -> true
        }

        // 6. Compute confidence score
        var score = 0
        if (exactTitleSubstring) {
            score += 135
        } else {
            score += (bestTitleRatio * 95f).toInt()
        }
        if (artistInChannel) {
            score += 105
        } else if (artistInTitle) {
            score += 85
        } else if (requireArtistMatch) {
            score -= 160
        }

        // Official source boosts
        if (rawChannelLower.endsWith("- topic") || rawChannelLower.endsWith("topic")) score += 95
        if (cand.isOfficialArtistChannel) score += 85
        if (rawChannelLower.contains("vevo")) score += 75
        if (cand.isVerifiedChannel && !cand.isOfficialArtistChannel) score += 30
        if (OFFICIAL_AUDIO_SIGNALS.any { rawTitleLower.contains(it) }) score += 50

        // Duration scoring & penalty (±6s tight match gets highest precision boost)
        if (durationDiffSec != null) {
            score += when {
                durationDiffSec <= 6L -> 65
                durationDiffSec <= 12L -> 25
                durationDiffSec <= MAX_DURATION_DIFF_SECONDS -> 10
                else -> -400
            }
        } else if (cand.durationSeconds in 1L..44L || cand.durationSeconds > 600L) {
            score -= 350
        }

        if (hasUnwantedVariant) score -= 500
        if (isNonMusic) score -= 500
        if (!titleMatched) score -= 180

        // Also reward query-level keyword fit slightly
        val normPrimary = normalizeText(titleParts.firstOrNull().orEmpty())
        if (normPrimary.isNotBlank() && normCombined.contains(normPrimary)) score += 15

        val passed = !isNonMusic &&
            !hasUnwantedVariant &&
            titleMatched &&
            artistMatched &&
            durationOk &&
            score >= MIN_CONFIDENCE_SCORE

        return SpotifyScoredCandidate(
            candidate = cand,
            score = score,
            titleMatchRatio = bestTitleRatio,
            artistMatched = artistMatched,
            durationDiffSec = durationDiffSec,
            passedStrictThreshold = passed
        )
    }

    private fun hasDisallowedVariant(candTitle: String, candChannel: String, rawSpotifyTitle: String): Boolean {
        val normSpotifyTitle = normalizeText(rawSpotifyTitle)
        val normCandCombined = "${normalizeText(candTitle)} ${normalizeText(candChannel)}"
        return STRICT_VARIANT_TOKENS.any { keyword ->
            val normKey = normalizeText(keyword)
            normKey.isNotBlank() &&
                !containsKeywordToken(normSpotifyTitle, normKey) &&
                containsKeywordToken(normCandCombined, normKey)
        }
    }

    private fun hasNonMusicSignal(cand: RawSearchCandidate, rawSpotifyTitle: String): Boolean {
        val normSpotifyTitle = normalizeText(rawSpotifyTitle)
        val normCombined = "${normalizeText(cand.rawTitle)} ${normalizeText(cand.rawChannel)}"
        return NON_MUSIC_KEYWORDS.any { bad ->
            val normBad = normalizeText(bad)
            normBad.isNotBlank() &&
                !containsKeywordToken(normSpotifyTitle, normBad) &&
                containsKeywordToken(normCombined, normBad)
        }
    }

    private fun detectRequestedVariantInTitle(rawTitle: String): String {
        val normTitle = normalizeText(rawTitle)
        val key = STRICT_VARIANT_TOKENS.firstOrNull { variant ->
            val normVar = normalizeText(variant)
            normVar.isNotBlank() && containsKeywordToken(normTitle, normVar)
        }
        return key.orEmpty()
    }

    private fun splitTitleVariants(coreTitle: String, rawTitle: String): List<String> {
        val list = linkedSetOf(coreTitle, rawTitle)
        // Support bilingual titles like "El Bakht - البخت" or "Tamally Maak / تملي معاك"
        val split = coreTitle.split(Regex("\\s*(?:/|\\||—|–|\\s-\\s)\\s*"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (split.size >= 2) {
            list.addAll(split)
        }
        return list.filter { it.isNotBlank() }.toList()
    }

    private fun collectArtistMatchAliases(rawArtist: String): List<String> {
        if (rawArtist.isBlank() || ArtistNormalizer.isUnknownArtist(rawArtist)) return emptyList()
        val aliases = LinkedHashSet<String>()
        aliases.addAll(ArtistNormalizer.bilingualEquivalents(rawArtist))
        val chunks = rawArtist
            .split(Regex("\\s*(?:,|&|\\bx\\b|\\b×\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b|\\s+مع\\s+)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() && !ArtistNormalizer.isUnknownArtist(it) }
        for (chunk in chunks) {
            aliases.add(chunk)
            aliases.addAll(ArtistNormalizer.bilingualEquivalents(chunk))
        }
        return aliases.toList()
    }

    private fun matchesArtistAlias(normHaystack: String, normAlias: String): Boolean {
        if (normHaystack.isBlank() || normAlias.isBlank()) return false
        if (containsKeywordToken(normHaystack, normAlias)) return true
        val tokens = normAlias.split(" ").filter { it.length >= 2 }
        if (tokens.size >= 2) {
            return tokens.all { tok -> containsKeywordToken(normHaystack, tok) }
        }
        return false
    }

    private fun tokenizeTitle(normTitle: String): List<String> {
        val rawTokens = normTitle.split(" ").filter { it.isNotBlank() }
        val filtered = rawTokens.filter { it.length >= 2 }
        return if (filtered.isNotEmpty()) filtered else rawTokens
    }

    private fun containsTokenOrWord(haystack: String, token: String): Boolean {
        if (token.length <= 3) {
            return containsKeywordToken(haystack, token)
        }
        return haystack.contains(token)
    }

    internal fun normalizeText(text: String): String {
        var s = ArtistNormalizer.normalizeArabicChars(text.lowercase().trim())
        s = s.replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun containsKeywordToken(haystack: String, needle: String): Boolean {
        if (needle.isBlank() || haystack.isBlank()) return false
        if (needle.contains(" ")) {
            return Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack)
        }
        return if (needle.length <= 4 && needle.all { it.code < 128 }) {
            Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack)
        } else {
            Regex("(^|\\s)${Regex.escape(needle)}(\\s|$)").containsMatchIn(haystack) || haystack.contains(needle)
        }
    }
}
