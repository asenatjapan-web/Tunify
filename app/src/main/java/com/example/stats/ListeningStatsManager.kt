package com.example.stats

import android.content.Context
import com.example.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TrackStat(
    val songId: Long,
    val title: String,
    val artist: String,
    val coverUri: String?,
    val playCount: Int,
    val totalSeconds: Long
)

data class ArtistStat(
    val artistName: String,
    val coverUri: String?,
    val playCount: Int,
    val totalSeconds: Long
)

enum class ListeningPeakBucket(
    val labelAr: String,
    val labelEn: String,
    val subtitleAr: String,
    val subtitleEn: String
) {
    NIGHT_OWL(
        labelAr = "سهران الليل",
        labelEn = "Night Owl",
        subtitleAr = "ذروة استماعك في ساعات الليل المتأخرة",
        subtitleEn = "Your peak vibes happen late at night"
    ),
    MORNING_LISTENER(
        labelAr = "مستمع صباحي",
        labelEn = "Morning Listener",
        subtitleAr = "تبدأ يومك دائماً بالموسيقى",
        subtitleEn = "You kick off your mornings with music"
    ),
    AFTERNOON_GROOVER(
        labelAr = "مزاج الظهيرة",
        labelEn = "Afternoon Groover",
        subtitleAr = "أغلب وقت استماعك في منتصف اليوم",
        subtitleEn = "Your soundtrack peaks through the afternoon"
    ),
    EVENING_VIBER(
        labelAr = "أجواء المساء",
        labelEn = "Evening Viber",
        subtitleAr = "تستمتع بأغانيك المفضلة مع غروب الشمس",
        subtitleEn = "Evening sessions are your prime listening window"
    )
}

data class ListeningStatsSnapshot(
    val totalListeningSeconds: Long = 0L,
    val totalTracksPlayed: Int = 0,
    val currentStreakDays: Int = 0,
    val topTracks: List<TrackStat> = emptyList(),
    val topArtists: List<ArtistStat> = emptyList(),
    val hourlySeconds: List<Long> = List(24) { 0L },
    val peakBucket: ListeningPeakBucket = ListeningPeakBucket.NIGHT_OWL
) {
    val topArtistName: String? get() = topArtists.firstOrNull()?.artistName
    val hoursPart: Long get() = totalListeningSeconds / 3600L
    val minutesPart: Long get() = (totalListeningSeconds % 3600L) / 60L
}

/**
 * Persistent Tunify Listening Analytics ("Tunify Wrapped") tracker.
 * - Counts a track play once the song has played for at least 15 seconds in a session.
 * - Accumulates total listening seconds per track, per artist, and per hour of the day.
 * - Computes consecutive daily listening streaks.
 */
class ListeningStatsManager private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "tunify_listening_stats"
        private const val KEY_PAYLOAD = "stats_json_v1"
        const val PLAY_QUALIFY_SECONDS = 15L

        @Volatile
        private var INSTANCE: ListeningStatsManager? = null

        fun getInstance(context: Context): ListeningStatsManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ListeningStatsManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        fun computeStreakDays(activeDateKeys: Set<String>, todayKey: String, yesterdayKey: String): Int {
            if (activeDateKeys.isEmpty()) return 0
            val anchor = when {
                activeDateKeys.contains(todayKey) -> todayKey
                activeDateKeys.contains(yesterdayKey) -> yesterdayKey
                else -> return 0
            }
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val cal = Calendar.getInstance()
            cal.time = fmt.parse(anchor) ?: return 0
            var streak = 0
            while (activeDateKeys.contains(fmt.format(cal.time))) {
                streak++
                cal.add(Calendar.DAY_OF_YEAR, -1)
            }
            return streak
        }

        fun resolvePeakBucket(hourlySeconds: List<Long>): ListeningPeakBucket {
            if (hourlySeconds.size < 24 || hourlySeconds.all { it == 0L }) {
                return ListeningPeakBucket.NIGHT_OWL
            }
            val nightSum = (listOf(22, 23, 0, 1, 2, 3, 4)).sumOf { hourlySeconds[it] }
            val morningSum = (5..11).sumOf { hourlySeconds[it] }
            val afternoonSum = (12..16).sumOf { hourlySeconds[it] }
            val eveningSum = (17..21).sumOf { hourlySeconds[it] }

            val best = maxOf(nightSum, morningSum, afternoonSum, eveningSum)
            return when (best) {
                nightSum -> ListeningPeakBucket.NIGHT_OWL
                eveningSum -> ListeningPeakBucket.EVENING_VIBER
                morningSum -> ListeningPeakBucket.MORNING_LISTENER
                else -> ListeningPeakBucket.AFTERNOON_GROOVER
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val trackMap = mutableMapOf<Long, TrackStat>()
    private val artistMap = mutableMapOf<String, ArtistStat>()
    private val hourlySeconds = LongArray(24)
    private val activeDates = mutableSetOf<String>()
    private var totalListeningSeconds: Long = 0L
    private var totalTracksPlayed: Int = 0

    // Session tracking for the 15-second qualification rule
    private var sessionKey: String = ""
    private var sessionAccumulatedSeconds: Long = 0L
    private var sessionPlayCounted: Boolean = false
    private var lastPersistTimestampMs: Long = 0L

    private val _snapshot = MutableStateFlow(ListeningStatsSnapshot())
    val snapshot: StateFlow<ListeningStatsSnapshot> = _snapshot.asStateFlow()

    init {
        loadFromPrefs()
        migrateStatsWithArtistNormalizer()
    }

    /**
     * Called by MediaPlaybackService whenever a new song playback session starts.
     */
    fun onTrackSessionStarted(song: Song, playToken: Long) {
        synchronized(lock) {
            sessionKey = "${song.id}:$playToken"
            sessionAccumulatedSeconds = 0L
            sessionPlayCounted = false
        }
    }

    /**
     * Called once per elapsed second of active playback.
     * Records +1 qualified play once the current track session reaches [PLAY_QUALIFY_SECONDS] (15s).
     */
    fun recordPlaybackTick(song: Song, playToken: Long, deltaSeconds: Long = 1L) {
        if (deltaSeconds <= 0L) return
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val dateKey = formatDateKey(now.time)

        synchronized(lock) {
            val expectedSession = "${song.id}:$playToken"
            if (sessionKey != expectedSession) {
                sessionKey = expectedSession
                sessionAccumulatedSeconds = 0L
                sessionPlayCounted = false
            }

            totalListeningSeconds += deltaSeconds
            hourlySeconds[hour] += deltaSeconds
            activeDates.add(dateKey)
            sessionAccumulatedSeconds += deltaSeconds

            val normalized = com.example.util.ArtistNormalizer.normalizeTrackMetadata(song.title, song.artist)
            val cleanArtist = normalized.displayArtist
            val artistKey = normalized.canonicalArtistId
            val cover = song.coverUri ?: song.artworkUrl

            val existingTrack = trackMap[song.id]
            val qualifyNow = !sessionPlayCounted && sessionAccumulatedSeconds >= PLAY_QUALIFY_SECONDS
            if (qualifyNow) {
                sessionPlayCounted = true
                totalTracksPlayed += 1
            }

            trackMap[song.id] = TrackStat(
                songId = song.id,
                title = normalized.cleanTitle.ifBlank { "Untitled" },
                artist = cleanArtist,
                coverUri = cover ?: existingTrack?.coverUri,
                playCount = (existingTrack?.playCount ?: 0) + if (qualifyNow) 1 else 0,
                totalSeconds = (existingTrack?.totalSeconds ?: 0L) + deltaSeconds
            )

            val existingArtist = artistMap[artistKey]
            artistMap[artistKey] = ArtistStat(
                artistName = cleanArtist,
                coverUri = cover ?: existingArtist?.coverUri,
                playCount = (existingArtist?.playCount ?: 0) + if (qualifyNow) 1 else 0,
                totalSeconds = (existingArtist?.totalSeconds ?: 0L) + deltaSeconds
            )

            val nowMs = System.currentTimeMillis()
            if (qualifyNow || nowMs - lastPersistTimestampMs >= 5_000L) {
                persistLocked()
                lastPersistTimestampMs = nowMs
            }
            emitSnapshotLocked()
        }
    }

    /**
     * Merges duplicate artist entries (e.g. "Arsenik - أرسينك" + "Arsenik", "Marwan Pablo - Topic")
     * into unified canonical artists combining play counts & listening seconds.
     */
    fun migrateStatsWithArtistNormalizer() {
        synchronized(lock) {
            var changed = false

            val normalizedTracks = mutableMapOf<Long, TrackStat>()
            for ((id, track) in trackMap) {
                val meta = com.example.util.ArtistNormalizer.normalizeTrackMetadata(track.title, track.artist)
                if (meta.displayArtist != track.artist || meta.cleanTitle != track.title) {
                    changed = true
                }
                normalizedTracks[id] = track.copy(
                    title = meta.cleanTitle,
                    artist = meta.displayArtist
                )
            }
            trackMap.clear()
            trackMap.putAll(normalizedTracks)

            val mergedArtists = mutableMapOf<String, ArtistStat>()
            for ((oldKey, stat) in artistMap) {
                val (displayName, canonicalId) = com.example.util.ArtistNormalizer.resolveArtist(stat.artistName)
                if (oldKey != canonicalId || displayName != stat.artistName) {
                    changed = true
                }
                val existing = mergedArtists[canonicalId]
                mergedArtists[canonicalId] = if (existing == null) {
                    stat.copy(artistName = displayName)
                } else {
                    changed = true
                    ArtistStat(
                        artistName = displayName,
                        coverUri = existing.coverUri ?: stat.coverUri,
                        playCount = existing.playCount + stat.playCount,
                        totalSeconds = existing.totalSeconds + stat.totalSeconds
                    )
                }
            }
            artistMap.clear()
            artistMap.putAll(mergedArtists)

            if (changed) {
                persistLocked()
            }
            emitSnapshotLocked()
        }
    }

    fun flush() {
        synchronized(lock) {
            persistLocked()
            emitSnapshotLocked()
        }
    }

    private fun emitSnapshot() {
        synchronized(lock) {
            emitSnapshotLocked()
        }
    }

    private fun emitSnapshotLocked() {
        val cal = Calendar.getInstance()
        val todayKey = formatDateKey(cal.time)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayKey = formatDateKey(cal.time)

        val topTracks = trackMap.values
            .filter { it.playCount > 0 || it.totalSeconds >= 5L }
            .sortedWith(compareByDescending<TrackStat> { it.playCount }.thenByDescending { it.totalSeconds })
            .take(5)

        val topArtists = artistMap.values
            .filter { it.playCount > 0 || it.totalSeconds >= 5L }
            .sortedWith(compareByDescending<ArtistStat> { it.totalSeconds }.thenByDescending { it.playCount })
            .take(5)

        val hourList = hourlySeconds.toList()
        _snapshot.value = ListeningStatsSnapshot(
            totalListeningSeconds = totalListeningSeconds,
            totalTracksPlayed = totalTracksPlayed,
            currentStreakDays = computeStreakDays(activeDates, todayKey, yesterdayKey),
            topTracks = topTracks,
            topArtists = topArtists,
            hourlySeconds = hourList,
            peakBucket = resolvePeakBucket(hourList)
        )
    }

    private fun formatDateKey(date: Date): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)
    }

    private fun persistLocked() {
        try {
            val root = JSONObject().apply {
                put("totalSeconds", totalListeningSeconds)
                put("totalPlays", totalTracksPlayed)

                val hoursArr = JSONArray()
                hourlySeconds.forEach { hoursArr.put(it) }
                put("hourlySeconds", hoursArr)

                val datesArr = JSONArray()
                activeDates.sorted().takeLast(120).forEach { datesArr.put(it) }
                put("activeDates", datesArr)

                val tracksArr = JSONArray()
                trackMap.values.forEach { t ->
                    tracksArr.put(
                        JSONObject().apply {
                            put("songId", t.songId)
                            put("title", t.title)
                            put("artist", t.artist)
                            put("coverUri", t.coverUri ?: "")
                            put("playCount", t.playCount)
                            put("totalSeconds", t.totalSeconds)
                        }
                    )
                }
                put("tracks", tracksArr)

                val artistsArr = JSONArray()
                artistMap.values.forEach { a ->
                    artistsArr.put(
                        JSONObject().apply {
                            put("artistName", a.artistName)
                            put("coverUri", a.coverUri ?: "")
                            put("playCount", a.playCount)
                            put("totalSeconds", a.totalSeconds)
                        }
                    )
                }
                put("artists", artistsArr)
            }
            prefs.edit().putString(KEY_PAYLOAD, root.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun loadFromPrefs() {
        try {
            val raw = prefs.getString(KEY_PAYLOAD, null) ?: return
            val root = JSONObject(raw)
            totalListeningSeconds = root.optLong("totalSeconds", 0L).coerceAtLeast(0L)
            totalTracksPlayed = root.optInt("totalPlays", 0).coerceAtLeast(0)

            val hoursArr = root.optJSONArray("hourlySeconds")
            if (hoursArr != null) {
                for (i in 0 until minOf(24, hoursArr.length())) {
                    hourlySeconds[i] = hoursArr.optLong(i, 0L).coerceAtLeast(0L)
                }
            }

            val datesArr = root.optJSONArray("activeDates")
            if (datesArr != null) {
                for (i in 0 until datesArr.length()) {
                    datesArr.optString(i).takeIf { it.isNotBlank() }?.let { activeDates.add(it) }
                }
            }

            val tracksArr = root.optJSONArray("tracks")
            if (tracksArr != null) {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    val id = obj.optLong("songId", 0L)
                    if (id == 0L) continue
                    trackMap[id] = TrackStat(
                        songId = id,
                        title = obj.optString("title", ""),
                        artist = obj.optString("artist", ""),
                        coverUri = obj.optString("coverUri").takeIf { it.isNotBlank() },
                        playCount = obj.optInt("playCount", 0),
                        totalSeconds = obj.optLong("totalSeconds", 0L)
                    )
                }
            }

            val artistsArr = root.optJSONArray("artists")
            if (artistsArr != null) {
                for (i in 0 until artistsArr.length()) {
                    val obj = artistsArr.optJSONObject(i) ?: continue
                    val name = obj.optString("artistName", "").trim()
                    if (name.isBlank()) continue
                    artistMap[name.lowercase(Locale.ROOT)] = ArtistStat(
                        artistName = name,
                        coverUri = obj.optString("coverUri").takeIf { it.isNotBlank() },
                        playCount = obj.optInt("playCount", 0),
                        totalSeconds = obj.optLong("totalSeconds", 0L)
                    )
                }
            }
        } catch (_: Exception) {}
    }
}
