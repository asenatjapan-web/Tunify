package com.example.util

import java.util.Locale

data class NormalizedArtist(
    val canonicalId: String,
    val displayName: String,
    val displayNameAr: String = displayName
)

data class NormalizedTrackMeta(
    val cleanTitle: String,
    val displayArtist: String,
    val canonicalArtistId: String,
    val primaryArtist: String
)

/**
 * Unified Artist Recognition & Bilingual Deduplication Engine.
 * Normalizes English, Arabic, and combined bilingual artist tags (e.g. "Arsenik - أرسينك")
 * into one single canonicalArtistId and clean display name across scanner, search, library,
 * follows, and listening stats.
 */
object ArtistNormalizer {

    private data class CanonicalEntry(
        val id: String,
        val displayEn: String,
        val displayAr: String,
        val aliases: List<String>
    )

    private val canonicalCatalog = listOf(
        CanonicalEntry("arsenik", "Arsenik", "أرسينك", listOf("arsenik", "ارسنك", "ارسينك", "ارسينيك", "أرسينك", "أرسنك")),
        CanonicalEntry("marwan_pablo", "Marwan Pablo", "مروان بابلو", listOf("marwan pablo", "pablo", "مروان بابلو", "بابلو")),
        CanonicalEntry("lege_cy", "Lege-Cy", "ليجي-سي", listOf("lege-cy", "lege cy", "legecy", "ليجي-سي", "ليجي سي", "ليجيسي")),
        CanonicalEntry("hatembas", "HatemBas", "حاتم بس", listOf("hatembas", "hatem bas", "حاتم بس")),
        CanonicalEntry("karim_osama", "Karim Osama", "كريم أسامة", listOf("karim osama", "kareem osama", "كريم اسامة", "كريم اسامه", "كريم أسامة")),
        CanonicalEntry("el_waili", "El Waili", "الوايلي", listOf("el waili", "elwaili", "waili", "الوايلي", "الوائلي", "وايلي")),
        CanonicalEntry("moscow", "Moscow", "موسكو", listOf("moscow", "موسكو")),
        CanonicalEntry("tag", "TAG", "تاج", listOf("tag", "تاج")),
        CanonicalEntry("wegz", "Wegz", "ويجز", listOf("wegz", "ويجز", "وجز")),
        CanonicalEntry("abyusif", "Abyusif", "أبيوسف", listOf("abyusif", "abyo", "ابيوسف", "أبيوسف")),
        CanonicalEntry("marwan_moussa", "Marwan Moussa", "مروان موسى", listOf("marwan moussa", "marwan musa", "مروان موسى", "مروان موسي")),
        CanonicalEntry("afroto", "Afroto", "عفروتو", listOf("afroto", "عفروتو")),
        CanonicalEntry("ahmed_santa", "Ahmed Santa", "أحمد سانتا", listOf("ahmed santa", "santa", "احمد سانتا", "أحمد سانتا", "سانتا")),
        CanonicalEntry("saint_levant", "Saint Levant", "سانت ليفانت", listOf("saint levant", "سانت ليفانت")),
        CanonicalEntry("cairokee", "Cairokee", "كايروكي", listOf("cairokee", "كايروكي", "كيروكي")),
        CanonicalEntry("amr_diab", "Amr Diab", "عمرو دياب", listOf("amr diab", "عمرو دياب", "عمر دياب")),
        CanonicalEntry("tamer_hosny", "Tamer Hosny", "تامر حسني", listOf("tamer hosny", "تامر حسني", "تامر حسنى")),
        CanonicalEntry("tamer_ashour", "Tamer Ashour", "تامر عاشور", listOf("tamer ashour", "تامر عاشور")),
        CanonicalEntry("sherine", "Sherine", "شيرين عبد الوهاب", listOf("sherine", "sherine abdel wahab", "شيرين", "شيرين عبد الوهاب", "شيرين عبدالوهاب")),
        CanonicalEntry("mohamed_hamaki", "Mohamed Hamaki", "محمد حماقي", listOf("mohamed hamaki", "hamaki", "محمد حماقي", "محمد حماقى", "حماقي")),
        CanonicalEntry("ahmed_saad", "Ahmed Saad", "أحمد سعد", listOf("ahmed saad", "احمد سعد", "أحمد سعد")),
        CanonicalEntry("angham", "Angham", "أنغام", listOf("angham", "انغام", "أنغام")),
        CanonicalEntry("assala", "Assala", "أصالة", listOf("assala", "assala nasri", "اصالة", "أصالة", "أصالة نصري", "اصاله")),
        CanonicalEntry("mohamed_mounir", "Mohamed Mounir", "محمد منير", listOf("mohamed mounir", "mounir", "محمد منير", "منير")),
        CanonicalEntry("bahaa_sultan", "Bahaa Sultan", "بهاء سلطان", listOf("bahaa sultan", "بهاء سلطان")),
        CanonicalEntry("fairouz", "Fairouz", "فيروز", listOf("fairouz", "fairuz", "فيروز")),
        CanonicalEntry("umm_kulthum", "Umm Kulthum", "أم كلثوم", listOf("umm kulthum", "om kalsoum", "ام كلثوم", "أم كلثوم")),
        CanonicalEntry("abdel_halim_hafez", "Abdel Halim Hafez", "عبد الحليم حافظ", listOf("abdel halim hafez", "abdelhalim", "عبد الحليم حافظ", "عبدالحليم حافظ")),
        CanonicalEntry("nancy_ajram", "Nancy Ajram", "نانسي عجرم", listOf("nancy ajram", "نانسي عجرم", "نانسى عجرم")),
        CanonicalEntry("elissa", "Elissa", "إليسا", listOf("elissa", "اليسا", "إليسا")),
        CanonicalEntry("majid_almohandis", "Majid Almohandis", "ماجد المهندس", listOf("majid almohandis", "ماجد المهندس")),
        CanonicalEntry("hussain_al_jassmi", "Hussain Al Jassmi", "حسين الجسمي", listOf("hussain al jassmi", "حسين الجسمي", "حسين الجسمى")),
        CanonicalEntry("kadim_al_sahir", "Kadim Al Sahir", "كاظم الساهر", listOf("kadim al sahir", "kazem el saher", "كاظم الساهر")),
        CanonicalEntry("george_wassouf", "George Wassouf", "جورج وسوف", listOf("george wassouf", "جورج وسوف")),
        CanonicalEntry("saad_lamjarred", "Saad Lamjarred", "سعد لمجرد", listOf("saad lamjarred", "سعد لمجرد")),
        CanonicalEntry("cheb_khaled", "Cheb Khaled", "الشاب خالد", listOf("cheb khaled", "الشاب خالد", "شاب خالد")),
        CanonicalEntry("tul8te", "TUL8TE", "توليت", listOf("tul8te", "toolete", "توليت", "توليت - tul8te")),
        CanonicalEntry("shehab", "Shehab", "شهاب", listOf("shehab", "شهاب", "شهاب السيد")),
        CanonicalEntry("ziad_zaza", "Ziad Zaza", "زياد ظاظا", listOf("ziad zaza", "زياد ظاظا", "زازا")),
        CanonicalEntry("shabjdeed", "Shabjdeed", "شبجديد", listOf("shabjdeed", "شبجديد", "شب جديد")),
        CanonicalEntry("dizzytooskinny", "DizzyTooSkinny", "ديزي تو سكيني", listOf("dizzytooskinny", "dizzy", "ديزي تو سكيني")),
        CanonicalEntry("mousv", "Mousv", "موسى", listOf("mousv", "موسى سام", "موسى")),
        CanonicalEntry("wingii", "Wingii", "وينجي", listOf("wingii", "وينجي")),
        CanonicalEntry("the_weeknd", "The Weeknd", "The Weeknd", listOf("the weeknd", "weeknd", "ذا ويكند"))
    )

    private val aliasLookup: Map<String, CanonicalEntry> by lazy {
        val map = mutableMapOf<String, CanonicalEntry>()
        for (entry in canonicalCatalog) {
            map[normalizeKey(entry.id)] = entry
            map[normalizeKey(entry.displayEn)] = entry
            map[normalizeKey(entry.displayAr)] = entry
            for (alias in entry.aliases) {
                map[normalizeKey(alias)] = entry
            }
        }
        map
    }

    private val unknownArtistTokens = setOf(
        "", "unknown", "<unknown>", "unknown artist", "فنان غير معروف",
        "youtube", "youtube music", "music track", "رابط مباشر", "audio",
        "tunify", "download", "downloads", "music", "various artists", "null", "none"
    )

    private val noiseRegexes = listOf(
        Regex("\\((?:official\\s*(?:music\\s*)?(?:audio|video)|lyric\\s*video|lyrics|audio|video|hd|4k|hq|prod\\.?[^)]*|directed\\s*by[^)]*|فيديو\\s*كليب|الكليب\\s*الرسمي|الأغنية\\s*الرسمية|النسخة\\s*الأصلية|حصرياً|حصريا|كلمات)\\)", RegexOption.IGNORE_CASE),
        Regex("\\[(?:official\\s*(?:music\\s*)?(?:audio|video)|lyric\\s*video|lyrics|audio|video|hd|4k|hq|prod\\.?[^\\]]*|فيديو\\s*كليب|الكليب\\s*الرسمي|الأغنية\\s*الرسمية|النسخة\\s*الأصلية|حصرياً|حصريا|كلمات)\\]", RegexOption.IGNORE_CASE),
        Regex("\\s*\\|\\s*a\\s+colors\\s+show\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:official\\s+music\\s+video|official\\s+video|official\\s+audio|lyric\\s+video|music\\s+video|vevo)\\b", RegexOption.IGNORE_CASE),
        Regex("\\s*-\\s*topic$", RegexOption.IGNORE_CASE),
        Regex("\\b(?:320\\s*kbps|128\\s*kbps|mp3|m4a|flac|wav)\\b", RegexOption.IGNORE_CASE)
    )

    private val emptyBracketRegexes = listOf(
        Regex("\\[\\s*[-–—|•·.,:/]*\\s*\\]"),
        Regex("\\(\\s*[-–—|•·.,:/]*\\s*\\)"),
        Regex("\\{\\s*[-–—|•·.,:/]*\\s*\\}"),
        Regex("【\\s*[-–—|•·.,:/]*\\s*】")
    )

    private val genericChannelKeywordRegex = Regex(
        "\\b(?:official|lyrics?|lyric|music|channel|records?|recordz|topic|studios?|media|productions?|tv|hd|4k|audio|mix|remix|beats?|hits|songs?|vevo|entertainment|network|radio|fm|vibes?|slowed|reverb|nightcore|tiktok|shorts|clips?|videos?|world|club|arabic|arab|egypt|masr|red\\s*bull|colors)\\b|(?:أغاني|اغاني|كلمات|موسيقى|موسيقي|قناة|قناه|ميوزك|توزيع|تسجيلات|برودكشن|مهرجانات|تيك\\s*توك|ستوديو|استوديو|ريد\\s*ب[ُ]?ل)",
        RegexOption.IGNORE_CASE
    )

    private val collabSplitRegex = Regex(
        "\\s+(?:feat\\.?|ft\\.?|featuring|x|×|with|مع|&)\\s+|\\s*,\\s*",
        RegexOption.IGNORE_CASE
    )

    fun normalizeArabicChars(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ى' -> sb.append('ي')
                'ة' -> sb.append('ه')
                'ؤ' -> sb.append('و')
                'ئ' -> sb.append('ي')
                // Strip Arabic diacritics (tashkeel) and tatweel
                '\u0640', in '\u064B'..'\u065F', '\u0670' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun stripNoise(raw: String): String {
        var cleaned = raw
            .replace("@", "")
            .replace("_", " ")
            .trim()
        for (regex in noiseRegexes) {
            cleaned = regex.replace(cleaned, " ")
        }
        // Strip leftover empty or whitespace/punctuation-only brackets like [], [ ], (), {}, 【】
        var prev: String
        do {
            prev = cleaned
            for (emptyRegex in emptyBracketRegexes) {
                cleaned = emptyRegex.replace(cleaned, " ")
            }
        } while (cleaned != prev)

        // Collapse duplicate/dangling separators (e.g. "| |", "- -", "Skoot  |  ")
        cleaned = cleaned
            .replace(Regex("\\s*\\|\\s*(?:\\|\\s*)+"), " | ")
            .replace(Regex("\\s*[-–—]\\s*(?:[-–—]\\s*)+"), " - ")
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', '-', '|', '–', '—', '.', ':', '/', '•', '·')
        return cleaned
    }

    fun normalizeKey(raw: String): String {
        val stripped = normalizeArabicChars(stripNoise(raw).lowercase(Locale.ROOT))
        return stripped
            .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
            .trim()
            .replace(" ", "_")
    }

    fun isUnknownArtist(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return true
        val cleaned = stripNoise(raw).lowercase(Locale.ROOT)
        return cleaned.isBlank() || cleaned in unknownArtistTokens
    }

    /**
     * Detects generic YouTube re-uploader/lyrics/fan channels (e.g. "OM Official", "Arabic Lyrics Channel",
     * "Trap Music HD") so we prefer extracting the real artist from "Artist - Title" when available.
     * Real catalog artists with "Official" appended (e.g. "Wegz Official") are NOT treated as generic.
     */
    fun isGenericUploaderChannel(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return true
        val trimmed = raw.trim()
        if (isUnknownArtist(trimmed)) return true

        // If removing generic suffixes resolves to a known catalog artist, it's a real artist channel
        val withoutGenericWords = genericChannelKeywordRegex.replace(trimmed, " ")
            .replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        if (aliasLookup.containsKey(normalizeKey(trimmed)) ||
            (withoutGenericWords.isNotBlank() && aliasLookup.containsKey(normalizeKey(withoutGenericWords)))
        ) {
            return false
        }

        if (genericChannelKeywordRegex.containsMatchIn(trimmed)) {
            return true
        }
        return false
    }

    /**
     * Resolves any raw artist string (English, Arabic, bilingual "Arsenik - أرسينك",
     * or collab "Marwan Pablo x Molotof") into one canonical artist identity.
     */
    fun normalizeArtist(rawArtist: String?, language: AppLanguage = AppLanguage.ENGLISH): NormalizedArtist {
        if (isUnknownArtist(rawArtist)) {
            return NormalizedArtist(
                canonicalId = "unknown_artist",
                displayName = if (language == AppLanguage.ARABIC) "فنان غير معروف" else "Unknown Artist",
                displayNameAr = "فنان غير معروف"
            )
        }

        val cleaned = stripNoise(rawArtist!!)

        // 1. Direct exact catalog lookup
        aliasLookup[normalizeKey(cleaned)]?.let { entry ->
            return NormalizedArtist(
                canonicalId = entry.id,
                displayName = if (language == AppLanguage.ARABIC) entry.displayAr else entry.displayEn,
                displayNameAr = entry.displayAr
            )
        }

        // 2. Handle bilingual combined strings like:
        //    "Arsenik - أرسينك", "Karim Osama | كريم أسامة", "ويجز (Wegz)", "TAG | تاج"
        val bilingualParts = splitBilingualParts(cleaned)
        for (part in bilingualParts) {
            aliasLookup[normalizeKey(part)]?.let { entry ->
                return NormalizedArtist(
                    canonicalId = entry.id,
                    displayName = if (language == AppLanguage.ARABIC) entry.displayAr else entry.displayEn,
                    displayNameAr = entry.displayAr
                )
            }
        }

        // 3. Handle collabs: extract primary artist before "x", "feat.", "ft.", ",", "مع", "&"
        val primaryCandidate = extractPrimaryArtist(bilingualParts.firstOrNull() ?: cleaned)
        aliasLookup[normalizeKey(primaryCandidate)]?.let { entry ->
            return NormalizedArtist(
                canonicalId = entry.id,
                displayName = if (language == AppLanguage.ARABIC) entry.displayAr else entry.displayEn,
                displayNameAr = entry.displayAr
            )
        }

        // 4. If bilingualParts had both an English segment and an Arabic segment (unknown to catalog),
        //    prefer the Latin segment for canonicalId so "Foo - فو" and "Foo" always collapse together!
        val latinPart = bilingualParts.firstOrNull { it.any { ch -> ch in 'a'..'z' || ch in 'A'..'Z' } }
        val arabicPart = bilingualParts.firstOrNull { it.any { ch -> ch in '\u0600'..'\u06FF' } }

        if (latinPart != null && arabicPart != null) {
            val cleanLatin = toDisplayCase(extractPrimaryArtist(latinPart))
            val cleanArabic = extractPrimaryArtist(arabicPart)
            return NormalizedArtist(
                canonicalId = normalizeKey(cleanLatin).ifBlank { normalizeKey(cleanArabic) },
                displayName = cleanLatin,
                displayNameAr = cleanArabic
            )
        }

        val finalDisplay = toDisplayCase(primaryCandidate)
        val canonicalId = normalizeKey(finalDisplay).ifBlank { "unknown_artist" }
        return NormalizedArtist(
            canonicalId = canonicalId,
            displayName = finalDisplay,
            displayNameAr = finalDisplay
        )
    }

    /**
     * Normalizes both title and artist together.
     * If artist is unknown/missing OR a generic YouTube re-uploader channel (e.g. "OM Official"),
     * extracts the real artist cleanly from "Artist - Title".
     */
    fun normalizeTrack(
        rawTitle: String,
        rawArtist: String?,
        language: AppLanguage = AppLanguage.ENGLISH
    ): NormalizedTrackMeta {
        val cleanedRawTitle = stripNoise(
            rawTitle
                .replace(Regex("\\.(mp3|m4a|wav|aac|ogg|flac|opus|webm)$", RegexOption.IGNORE_CASE), "")
        )

        var workingTitle = cleanedRawTitle.ifBlank { rawTitle.trim() }
        var workingArtist = rawArtist?.trim().orEmpty()

        // Title parsing when artist is missing/unknown OR a generic uploader channel (e.g. "OM Official")
        val sepMatch = Regex("^(.{2,48}?)\\s+[-–—|]\\s+(.{2,})$").find(workingTitle)
        if (isUnknownArtist(workingArtist) || isGenericUploaderChannel(workingArtist)) {
            if (sepMatch != null) {
                val left = sepMatch.groupValues[1].trim()
                val right = sepMatch.groupValues[2].trim()
                val leftKnown = aliasLookup.containsKey(normalizeKey(extractPrimaryArtist(left)))
                val rightKnown = aliasLookup.containsKey(normalizeKey(extractPrimaryArtist(right)))
                val leftIsGeneric = isGenericUploaderChannel(left)
                val rightIsGeneric = isGenericUploaderChannel(right)
                if (!leftKnown && rightKnown) {
                    workingArtist = right
                    workingTitle = left
                } else if (!leftIsGeneric || leftKnown) {
                    workingArtist = left
                    workingTitle = right
                } else if (!rightIsGeneric) {
                    workingArtist = right
                    workingTitle = left
                }
            }
        } else if (sepMatch != null) {
            // Even if artist is present, if title starts with "Artist - Song", strip duplicated prefix cleanly
            val left = sepMatch.groupValues[1].trim()
            val right = sepMatch.groupValues[2].trim()
            val normLeft = normalizeArtist(left, AppLanguage.ENGLISH).canonicalId
            val normExisting = normalizeArtist(workingArtist, AppLanguage.ENGLISH).canonicalId
            if (normLeft == normExisting && right.length >= 2) {
                workingTitle = right
            }
        }

        val normalizedArtist = normalizeArtist(workingArtist, language)
        val cleanFinalTitle = stripNoise(workingTitle).ifBlank { stripNoise(rawTitle).ifBlank { "Untitled Track" } }

        return NormalizedTrackMeta(
            cleanTitle = cleanFinalTitle,
            displayArtist = normalizedArtist.displayName,
            canonicalArtistId = normalizedArtist.canonicalId,
            primaryArtist = normalizedArtist.displayName
        )
    }

    /**
     * Checks if two artist strings represent the exact same canonical artist.
     */
    fun isSameArtist(a: String?, b: String?): Boolean {
        if (isUnknownArtist(a) || isUnknownArtist(b)) return false
        return normalizeArtist(a).canonicalId == normalizeArtist(b).canonicalId
    }

    private fun splitBilingualParts(text: String): List<String> {
        // Split parenthetical translations like "ويجز (Wegz)" -> ["ويجز", "Wegz"]
        val parenRegex = Regex("^(.+?)\\s*\\(([^()]{2,32})\\)$")
        val parenMatch = parenRegex.find(text)
        if (parenMatch != null) {
            val a = parenMatch.groupValues[1].trim()
            val b = parenMatch.groupValues[2].trim()
            val aHasAr = a.any { it in '\u0600'..'\u06FF' }
            val bHasAr = b.any { it in '\u0600'..'\u06FF' }
            if (aHasAr != bHasAr) {
                return listOf(a, b)
            }
        }

        // Split on " - ", " | ", " / ", " — ", " – "
        val parts = text.split(Regex("\\s*(?:\\||—|–|/|\\s-\\s)\\s*"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        return if (parts.size >= 2) parts else listOf(text)
    }

    private fun extractPrimaryArtist(text: String): String {
        val parts = text.split(collabSplitRegex).map { it.trim() }.filter { it.isNotBlank() }
        return parts.firstOrNull() ?: text
    }

    private fun toDisplayCase(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return trimmed
        // Keep Arabic as-is
        if (trimmed.any { it in '\u0600'..'\u06FF' }) return trimmed
        // Keep short all-caps acronyms like "TAG", "DJ", "BTS"
        if (trimmed.length <= 4 && trimmed == trimmed.uppercase(Locale.ROOT)) return trimmed
        // Normalize ALL CAPS English like "MARWAN PABLO" -> "Marwan Pablo"
        val isAllCaps = trimmed == trimmed.uppercase(Locale.ROOT)
        val isAllLower = trimmed == trimmed.lowercase(Locale.ROOT)
        if (isAllCaps || isAllLower) {
            return trimmed.lowercase(Locale.ROOT)
                .split(" ")
                .joinToString(" ") { word ->
                    word.split("-").joinToString("-") { seg ->
                        seg.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) }
                    }
                }
        }
        return trimmed
    }

    fun canonicalArtistId(raw: String): String = normalizeArtist(raw).canonicalId

    fun normalizeTrackMetadata(
        rawTitle: String,
        rawArtist: String?,
        language: AppLanguage = AppLanguage.ENGLISH
    ): NormalizedTrackMeta = normalizeTrack(rawTitle, rawArtist, language)

    fun resolveArtist(rawArtist: String?): Pair<String, String> {
        val norm = normalizeArtist(rawArtist)
        return norm.displayName to norm.canonicalId
    }

    fun areSameArtist(a: String?, b: String?): Boolean = isSameArtist(a, b)

    fun normalizeArabic(input: String): String = normalizeArabicChars(input)

    /**
     * Returns all known Arabic and English equivalents/aliases for a raw artist string
     * (including catalog cross-language pairs and split collab/bilingual segments).
     */
    fun bilingualEquivalents(rawArtist: String?): List<String> {
        if (isUnknownArtist(rawArtist)) return emptyList()
        val cleaned = stripNoise(rawArtist!!)
        val collected = LinkedHashSet<String>()

        fun addEntry(entry: CanonicalEntry) {
            collected.add(entry.displayEn)
            collected.add(entry.displayAr)
            collected.addAll(entry.aliases)
        }

        collected.add(cleaned)
        aliasLookup[normalizeKey(cleaned)]?.let { addEntry(it) }

        val bilingualParts = splitBilingualParts(cleaned)
        for (part in bilingualParts) {
            collected.add(part)
            aliasLookup[normalizeKey(part)]?.let { addEntry(it) }
            val primary = extractPrimaryArtist(part)
            if (primary.isNotBlank()) {
                collected.add(primary)
                aliasLookup[normalizeKey(primary)]?.let { addEntry(it) }
            }
        }

        val collabParts = cleaned.split(collabSplitRegex).map { it.trim() }.filter { it.isNotBlank() }
        for (collab in collabParts) {
            collected.add(collab)
            aliasLookup[normalizeKey(collab)]?.let { addEntry(it) }
        }

        return collected
            .map { it.trim() }
            .filter { it.isNotBlank() && !isUnknownArtist(it) }
            .distinct()
    }
}
