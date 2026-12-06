package com.example.util

import android.content.Context
import com.example.download.YouTubeSearchEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ArtistImageResolver {

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val youTubeEngine by lazy { YouTubeSearchEngine() }
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // Curated verified artist portrait fallbacks when offline or YouTube avatar lookup is unavailable
    private val verifiedArtistImages = mapOf(
        "عمرو دياب" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/cb/Amr_Diab_2019.jpg/600px-Amr_Diab_2019.jpg",
        "amr diab" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/cb/Amr_Diab_2019.jpg/600px-Amr_Diab_2019.jpg",
        "تامر حسني" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/23/Tamer_Hosny_2019.jpg/600px-Tamer_Hosny_2019.jpg",
        "tamer hosny" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/23/Tamer_Hosny_2019.jpg/600px-Tamer_Hosny_2019.jpg",
        "شيرين عبد الوهاب" to "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f6/Sherine_Abdel-Wahab_2019.jpg/600px-Sherine_Abdel-Wahab_2019.jpg",
        "شيرين" to "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f6/Sherine_Abdel-Wahab_2019.jpg/600px-Sherine_Abdel-Wahab_2019.jpg",
        "sherine" to "https://upload.wikimedia.org/wikipedia/commons/thumb/f/f6/Sherine_Abdel-Wahab_2019.jpg/600px-Sherine_Abdel-Wahab_2019.jpg",
        "محمد حماقي" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/91/Mohamed_Hamaki_2019.jpg/600px-Mohamed_Hamaki_2019.jpg",
        "حماقي" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/91/Mohamed_Hamaki_2019.jpg/600px-Mohamed_Hamaki_2019.jpg",
        "mohamed hamaki" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/91/Mohamed_Hamaki_2019.jpg/600px-Mohamed_Hamaki_2019.jpg",
        "hamaki" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/91/Mohamed_Hamaki_2019.jpg/600px-Mohamed_Hamaki_2019.jpg",
        "ويجز" to "https://upload.wikimedia.org/wikipedia/commons/thumb/d/d4/Wegz_2022.jpg/600px-Wegz_2022.jpg",
        "wegz" to "https://upload.wikimedia.org/wikipedia/commons/thumb/d/d4/Wegz_2022.jpg/600px-Wegz_2022.jpg",
        "كايروكي" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e4/Amir_Eid_Cairokee.jpg/600px-Amir_Eid_Cairokee.jpg",
        "cairokee" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e4/Amir_Eid_Cairokee.jpg/600px-Amir_Eid_Cairokee.jpg",
        "أمير عيد" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e4/Amir_Eid_Cairokee.jpg/600px-Amir_Eid_Cairokee.jpg",
        "amir eid" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e4/Amir_Eid_Cairokee.jpg/600px-Amir_Eid_Cairokee.jpg",
        "أحمد سعد" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/22/Ahmed_Saad_2022.jpg/600px-Ahmed_Saad_2022.jpg",
        "ahmed saad" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/22/Ahmed_Saad_2022.jpg/600px-Ahmed_Saad_2022.jpg",
        "أنغام" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/6f/Angham_2019.jpg/600px-Angham_2019.jpg",
        "angham" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/6f/Angham_2019.jpg/600px-Angham_2019.jpg",
        "أصالة" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/77/Assala_Nasri_2019.jpg/600px-Assala_Nasri_2019.jpg",
        "أصالة نصري" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/77/Assala_Nasri_2019.jpg/600px-Assala_Nasri_2019.jpg",
        "assala" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/77/Assala_Nasri_2019.jpg/600px-Assala_Nasri_2019.jpg",
        "نانسي عجرم" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/cb/Nancy_Ajram_2019.jpg/600px-Nancy_Ajram_2019.jpg",
        "nancy ajram" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/cb/Nancy_Ajram_2019.jpg/600px-Nancy_Ajram_2019.jpg",
        "إليسا" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a2/Elissa_2019.jpg/600px-Elissa_2019.jpg",
        "elissa" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a2/Elissa_2019.jpg/600px-Elissa_2019.jpg",
        "فيروز" to "https://upload.wikimedia.org/wikipedia/commons/thumb/8/87/Fairouz_1971.jpg/600px-Fairouz_1971.jpg",
        "fairuz" to "https://upload.wikimedia.org/wikipedia/commons/thumb/8/87/Fairouz_1971.jpg/600px-Fairouz_1971.jpg",
        "أم كلثوم" to "https://upload.wikimedia.org/wikipedia/commons/thumb/1/1a/Oum_Kalthoum.jpg/600px-Oum_Kalthoum.jpg",
        "umm kulthum" to "https://upload.wikimedia.org/wikipedia/commons/thumb/1/1a/Oum_Kalthoum.jpg/600px-Oum_Kalthoum.jpg",
        "oum kalthoum" to "https://upload.wikimedia.org/wikipedia/commons/thumb/1/1a/Oum_Kalthoum.jpg/600px-Oum_Kalthoum.jpg",
        "عبد الحليم حافظ" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/62/Abdel_Halim_Hafez.jpg/600px-Abdel_Halim_Hafez.jpg",
        "abdel halim hafez" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/62/Abdel_Halim_Hafez.jpg/600px-Abdel_Halim_Hafez.jpg",
        "محمد منير" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/92/Mohamed_Mounir_2019.jpg/600px-Mohamed_Mounir_2019.jpg",
        "mohamed mounir" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/92/Mohamed_Mounir_2019.jpg/600px-Mohamed_Mounir_2019.jpg",
        "بهاء سلطان" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/aa/Bahaa_Sultan.jpg/600px-Bahaa_Sultan.jpg",
        "bahaa sultan" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/aa/Bahaa_Sultan.jpg/600px-Bahaa_Sultan.jpg",
        "ماجد المهندس" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/60/Majid_Al_Muhandis_2019.jpg/600px-Majid_Al_Muhandis_2019.jpg",
        "majid al muhandis" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/60/Majid_Al_Muhandis_2019.jpg/600px-Majid_Al_Muhandis_2019.jpg",
        "حسين الجسمي" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e5/Hussain_Al_Jassmi.jpg/600px-Hussain_Al_Jassmi.jpg",
        "hussain al jassmi" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e5/Hussain_Al_Jassmi.jpg/600px-Hussain_Al_Jassmi.jpg",
        "كاظم الساهر" to "https://upload.wikimedia.org/wikipedia/commons/thumb/3/39/Kadim_Al_Sahir_2019.jpg/600px-Kadim_Al_Sahir_2019.jpg",
        "kadim al sahir" to "https://upload.wikimedia.org/wikipedia/commons/thumb/3/39/Kadim_Al_Sahir_2019.jpg/600px-Kadim_Al_Sahir_2019.jpg",
        "جورج وسوف" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/George_Wassouf.jpg/600px-George_Wassouf.jpg",
        "george wassouf" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/George_Wassouf.jpg/600px-George_Wassouf.jpg",
        "مروان بابلو" to "https://upload.wikimedia.org/wikipedia/commons/thumb/4/4b/Marwan_Pablo.jpg/600px-Marwan_Pablo.jpg",
        "marwan pablo" to "https://upload.wikimedia.org/wikipedia/commons/thumb/4/4b/Marwan_Pablo.jpg/600px-Marwan_Pablo.jpg",
        "مروان موسى" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/7a/Marwan_Moussa.jpg/600px-Marwan_Moussa.jpg",
        "marwan moussa" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/7a/Marwan_Moussa.jpg/600px-Marwan_Moussa.jpg",
        "عفروتو" to "https://upload.wikimedia.org/wikipedia/commons/thumb/5/53/Afroto_Rapper.jpg/600px-Afroto_Rapper.jpg",
        "afroto" to "https://upload.wikimedia.org/wikipedia/commons/thumb/5/53/Afroto_Rapper.jpg/600px-Afroto_Rapper.jpg",
        "سعد لمجرد" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e0/Saad_Lamjarred_2019.jpg/600px-Saad_Lamjarred_2019.jpg",
        "saad lamjarred" to "https://upload.wikimedia.org/wikipedia/commons/thumb/e/e0/Saad_Lamjarred_2019.jpg/600px-Saad_Lamjarred_2019.jpg",
        "الشاب خالد" to "https://upload.wikimedia.org/wikipedia/commons/thumb/b/be/Cheb_Khaled_2012.jpg/600px-Cheb_Khaled_2012.jpg",
        "cheb khaled" to "https://upload.wikimedia.org/wikipedia/commons/thumb/b/be/Cheb_Khaled_2012.jpg/600px-Cheb_Khaled_2012.jpg",
        "the weeknd" to "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a0/The_Weeknd_Cannes_2023.lapresse.ca_%28cropped%29.jpg/600px-The_Weeknd_Cannes_2023.lapresse.ca_%28cropped%29.jpg",
        "taylor swift" to "https://upload.wikimedia.org/wikipedia/commons/thumb/b/b5/191125_Taylor_Swift_at_the_2019_American_Music_Awards.png/600px-191125_Taylor_Swift_at_the_2019_American_Music_Awards.png",
        "billie eilish" to "https://upload.wikimedia.org/wikipedia/commons/thumb/d/d4/Billie_Eilish_at_the_2024_Golden_Globes_%28cropped%29.jpg/600px-Billie_Eilish_at_the_2024_Golden_Globes_%28cropped%29.jpg",
        "drake" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/28/Drake_July_2016.jpg/600px-Drake_July_2016.jpg",
        "eminem" to "https://upload.wikimedia.org/wikipedia/commons/thumb/4/46/Eminem_2021_Color_Corrected.jpg/600px-Eminem_2021_Color_Corrected.jpg",
        "ariana grande" to "https://upload.wikimedia.org/wikipedia/commons/thumb/d/dd/Ariana_Grande_Grammys_2020.png/600px-Ariana_Grande_Grammys_2020.png",
        "dua lipa" to "https://upload.wikimedia.org/wikipedia/commons/thumb/1/1c/DuaLipaO2020522_%28cropped%29.jpg/600px-DuaLipaO2020522_%28cropped%29.jpg",
        "ed sheeran" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/c1/Ed_Sheeran-6886_%28cropped%29.jpg/600px-Ed_Sheeran-6886_%28cropped%29.jpg",
        "adele" to "https://upload.wikimedia.org/wikipedia/commons/thumb/5/52/Adele_for_Vogue_in_2021.jpg/600px-Adele_for_Vogue_in_2021.jpg",
        "justin bieber" to "https://upload.wikimedia.org/wikipedia/commons/thumb/d/da/Justin_Bieber_in_2015.jpg/600px-Justin_Bieber_in_2015.jpg",
        "travis scott" to "https://upload.wikimedia.org/wikipedia/commons/thumb/1/14/Travis_Scott_-_Openair_Frauenfeld_2019_08_%28cropped%29.jpg/600px-Travis_Scott_-_Openair_Frauenfeld_2019_08_%28cropped%29.jpg",
        "coldplay" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/2e/Coldplay_2017.jpg/600px-Coldplay_2017.jpg",
        "rihanna" to "https://upload.wikimedia.org/wikipedia/commons/thumb/c/c2/Rihanna_Fenty_2018.png/600px-Rihanna_Fenty_2018.png"
    )

    fun isYouTubeAvatarUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.contains("yt3.googleusercontent.com", ignoreCase = true) ||
            url.contains("yt3.ggpht.com", ignoreCase = true) ||
            url.contains("i.ytimg.com", ignoreCase = true)
    }

    fun normalizeAvatarUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.contains("unsplash.com", ignoreCase = true)) return ""
        val withScheme = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            else -> trimmed
        }
        return withScheme.replace(Regex("""=s\d+-c-"""), "=s400-c-")
    }

    fun getInitialArtistPhoto(artistName: String, fallbackUrl: String? = null): String {
        val clean = cleanArtistKey(artistName)
        if (clean.isBlank()) return normalizeAvatarUrl(fallbackUrl)

        memoryCache[clean]?.let { return it }
        verifiedArtistImages[clean]?.let { return it }

        for ((key, url) in verifiedArtistImages) {
            if (clean.contains(key) || key.contains(clean)) {
                return url
            }
        }

        return normalizeAvatarUrl(fallbackUrl)
    }

    /**
     * Resolves an artist's real YouTube channel/artist avatar first, with clean multi-tier fallbacks:
     * Tier 1: In-Memory & Persistent Disk Cache (`artist_photo_cache_v2`)
     * Tier 2: Real YouTube Official Artist / Channel Avatar (`channelRenderer` + `channelThumbnailWithLinkRenderer`)
     * Tier 3: Top YouTube Track Cover (`i.ytimg.com/vi/<id>/hqdefault.jpg`)
     * Tier 4: Deezer Artist Search API
     * Tier 5: iTunes Search API
     * Tier 6: Curated fallback / Track Cover / empty string (UI renders stylized gradient monogram)
     */
    suspend fun resolveRealArtistPhoto(
        context: Context,
        artistName: String,
        fallbackUrl: String? = null
    ): String = withContext(Dispatchers.IO) {
        val clean = cleanArtistKey(artistName)
        if (clean.isBlank()) return@withContext normalizeAvatarUrl(fallbackUrl)

        val cacheKey = ArtistNormalizer.canonicalArtistId(artistName).ifBlank { clean }

        memoryCache[cacheKey]?.let { cachedMem ->
            if (isYouTubeAvatarUrl(cachedMem) || cachedMem.isNotBlank()) {
                return@withContext cachedMem
            }
        }

        val prefs = context.getSharedPreferences("artist_photo_cache_v2", Context.MODE_PRIVATE)
        val cachedDisk = normalizeAvatarUrl(prefs.getString(cacheKey, null))
        if (cachedDisk.isNotBlank()) {
            memoryCache[cacheKey] = cachedDisk
            return@withContext cachedDisk
        }

        // Tier 2: Real YouTube Artist / Channel Avatar
        try {
            val ytAvatar = normalizeAvatarUrl(youTubeEngine.fetchYouTubeArtistAvatar(artistName))
            if (ytAvatar.isNotBlank()) {
                memoryCache[cacheKey] = ytAvatar
                memoryCache[clean] = ytAvatar
                prefs.edit().putString(cacheKey, ytAvatar).apply()
                return@withContext ytAvatar
            }
        } catch (_: Exception) {}

        // Tier 3: Top YouTube Track Cover Fallback
        try {
            val encodedQuery = URLEncoder.encode("$clean official music", "UTF-8")
            val ytSearchUrl = "https://www.youtube.com/results?search_query=$encodedQuery"
            val request = Request.Builder()
                .url(ytSearchUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string() ?: ""
                    val ytAvatarRegex = Regex("""(https://yt3\.(?:googleusercontent|ggpht)\.com/[^"'\s\\]+)""")
                    val avatarMatch = ytAvatarRegex.find(html)
                    if (avatarMatch != null) {
                        val avatar = normalizeAvatarUrl(avatarMatch.groupValues[1])
                        if (avatar.isNotBlank()) {
                            memoryCache[cacheKey] = avatar
                            prefs.edit().putString(cacheKey, avatar).apply()
                            return@withContext avatar
                        }
                    }
                    val vidRegex = Regex("/vi/([a-zA-Z0-9_-]{11})/")
                    val vidMatch = vidRegex.find(html)
                    if (vidMatch != null) {
                        val thumb = "https://i.ytimg.com/vi/${vidMatch.groupValues[1]}/hqdefault.jpg"
                        memoryCache[cacheKey] = thumb
                        prefs.edit().putString(cacheKey, thumb).apply()
                        return@withContext thumb
                    }
                }
            }
        } catch (_: Exception) {}

        // Tier 4: Deezer Artist Search API
        try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val deezerUrl = "https://api.deezer.com/search/artist?q=$encoded&limit=1"
            val request = Request.Builder()
                .url(deezerUrl)
                .header("User-Agent", "Mozilla/5.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val data = json.optJSONArray("data")
                        if (data != null && data.length() > 0) {
                            val artistObj = data.getJSONObject(0)
                            val pic = normalizeAvatarUrl(
                                artistObj.optString("picture_xl",
                                    artistObj.optString("picture_big",
                                        artistObj.optString("picture_medium", "")))
                            )
                            if (pic.isNotBlank()) {
                                memoryCache[cacheKey] = pic
                                prefs.edit().putString(cacheKey, pic).apply()
                                return@withContext pic
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        // Tier 5: iTunes Search API
        try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val itunesUrl = "https://itunes.apple.com/search?term=$encoded&entity=song&limit=1"
            val request = Request.Builder()
                .url(itunesUrl)
                .header("User-Agent", "Mozilla/5.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()
                    if (!body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val results = json.optJSONArray("results")
                        if (results != null && results.length() > 0) {
                            val firstObj = results.getJSONObject(0)
                            val artwork100 = firstObj.optString("artworkUrl100", "")
                            if (artwork100.isNotBlank()) {
                                val highRes = artwork100.replace("100x100bb.jpg", "600x600bb.jpg")
                                    .replace("100x100bb.png", "600x600bb.png")
                                memoryCache[cacheKey] = highRes
                                prefs.edit().putString(cacheKey, highRes).apply()
                                return@withContext highRes
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        // Tier 6: Curated fallback or track cover fallback
        val curated = getInitialArtistPhoto(artistName, fallbackUrl)
        return@withContext curated
    }

    fun cleanArtistKey(name: String): String {
        return name.lowercase()
            .replace(Regex("""\((?:official|audio|remix|feat|ft|كليب|فيديو|أغنية|مهرجان).*?\)|\[.*?\]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[-–—_]"""), " ")
            .trim()
    }
}
