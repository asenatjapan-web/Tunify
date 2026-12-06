package com.example.service

import android.content.Context
import android.util.Log
import com.example.model.Song
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TrackStatEntry(
    val trackKey: String,
    val songId: Long,
    val title: String,
    val artistDisplay: String,
    val canonicalArtistId: String,
    val coverUri: String?,
    val plays: Int,
    val listeningSeconds: Long
)

data class ArtistStatEntry(
    val canonicalArtistId: String,
    val displayName: String,
    val displayNameAr: String,
    val plays: Int,
    val listeningSeconds: Long,
    val sampleCoverUri: String?
)

data class ListeningPeakBadge(
    val labelAr: String,
    val labelEn: String,
    val peakHour: Int
)

data class ListeningStatsSnapshot(
    val totalListeningSeconds: Long = 0L,
    val totalPlays: Int = 0,
    val currentStreakDays: Int = 0,
    val topTracks: List<TrackStatEntry> = emptyList(),
    val topArtists: List<ArtistStatEntry> = emptyList(),
    val hourlyDistribution: List<Long> = List(24) { 0L },
    val peakBadge: ListeningPeakBadge = ListeningPeakBadge("سهران الليل", "Night Owl", 22)
)

/**
 * Local Listening Stats Engine ("Tunify Wrapped").
 * - Counts a play strictly after 15 seconds of listening on a track session.
 * - Accumulates real listening seconds per track, per canonicalArtistId (100% deduplicated),
 *   per hour of day, and active calendar days for daily listening streak.
 * - Automatically migrates & merges duplicate artist rows on startup.
 */
class StatsService private constructor(context: Context) {

    private val appContext = context.applicationContext
    private var activeUserId: String? = null
    private var statsFile: File = File(appContext.filesDir, "tunify_listening_stats_v2.json")
    private val lock = Any()

    private val trackStats = mutableMapOf<String, MutableTrackStat>()
    private val artistStats = mutableMapOf<String, MutableArtistStat>()
    private val hourlySeconds = LongArray(24)
    private val activeDates = mutableSetOf<String>()
    private var totalSeconds: Long = 0L
    private var totalPlays: Int = 0

    // Live playback session accumulator for the 15-second play rule
    private var activeSessionTrackKey: String? = null
    private var activeSessionAccumulatedSec: Long = 0L
    private var activeSessionPlayCounted: Boolean = false

    private val _statsFlow = MutableStateFlow(ListeningStatsSnapshot())
    val statsFlow: StateFlow<ListeningStatsSnapshot> = _statsFlow.asStateFlow()

    private data class MutableTrackStat(
        val trackKey: String,
        var songId: Long,
        var title: String,
        var artistDisplay: String,
        var canonicalArtistId: String,
        var coverUri: String?,
        var plays: Int,
        var seconds: Long
    )

    private data class MutableArtistStat(
        val canonicalArtistId: String,
        var displayName: String,
        var displayNameAr: String,
        var plays: Int,
        var seconds: Long,
        var sampleCoverUri: String?
    )

    init {
        publishSnapshot()
    }

    /**
     * Switches listening stats persistence to a strict per-user file (`tunify_listening_stats_<uid>.json`).
     * Passing null (on sign-out) resets in-memory stats to an empty snapshot cleanly.
     */
    fun setActiveUser(userId: String?) {
        synchronized(lock) {
            val cleanUid = userId?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("guest") }
            if (cleanUid == activeUserId && cleanUid != null) return
            activeUserId = cleanUid
            trackStats.clear()
            artistStats.clear()
            hourlySeconds.fill(0L)
            activeDates.clear()
            totalSeconds = 0L
            totalPlays = 0
            activeSessionTrackKey = null
            activeSessionAccumulatedSec = 0L
            activeSessionPlayCounted = false

            if (cleanUid != null) {
                val safeUid = cleanUid.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                statsFile = File(appContext.filesDir, "tunify_listening_stats_${safeUid}.json")
                loadFromDiskLocked()
            }
            publishSnapshotLocked()
        }
    }

    /**
     * Called once per second while a song is actively playing.
     * Increments listening seconds immediately and counts 1 play once the track
     * crosses 15 seconds in the current session.
     */
    fun recordListeningTick(song: Song, deltaSeconds: Long = 1L) {
        if (deltaSeconds <= 0L) return
        synchronized(lock) {
            val meta = ArtistNormalizer.normalizeTrack(song.title, song.artist, AppLanguage.ENGLISH)
            val normAr = ArtistNormalizer.normalizeArtist(meta.displayArtist, AppLanguage.ARABIC)
            val trackKey = buildTrackKey(song, meta.cleanTitle, meta.canonicalArtistId)

            if (activeSessionTrackKey != trackKey) {
                activeSessionTrackKey = trackKey
                activeSessionAccumulatedSec = 0L
                activeSessionPlayCounted = false
            }

            activeSessionAccumulatedSec += deltaSeconds
            totalSeconds += deltaSeconds

            val nowCal = Calendar.getInstance()
            val hour = nowCal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            hourlySeconds[hour] += deltaSeconds
            activeDates.add(formatDateKey(nowCal.time))

            val tStat = trackStats.getOrPut(trackKey) {
                MutableTrackStat(
                    trackKey = trackKey,
                    songId = song.id,
                    title = meta.cleanTitle,
                    artistDisplay = meta.displayArtist,
                    canonicalArtistId = meta.canonicalArtistId,
                    coverUri = song.coverUri ?: song.artworkUrl,
                    plays = 0,
                    seconds = 0L
                )
            }
            tStat.seconds += deltaSeconds
            tStat.songId = if (song.id > 0L) song.id else tStat.songId
            tStat.title = meta.cleanTitle
            tStat.artistDisplay = meta.displayArtist
            if (!song.coverUri.isNullOrBlank()) {
                tStat.coverUri = song.coverUri
            }

            val aStat = artistStats.getOrPut(meta.canonicalArtistId) {
                MutableArtistStat(
                    canonicalArtistId = meta.canonicalArtistId,
                    displayName = meta.displayArtist,
                    displayNameAr = normAr.displayNameAr,
                    plays = 0,
                    seconds = 0L,
                    sampleCoverUri = song.coverUri ?: song.artworkUrl
                )
            }
            aStat.seconds += deltaSeconds
            if (!song.coverUri.isNullOrBlank() && aStat.sampleCoverUri.isNullOrBlank()) {
                aStat.sampleCoverUri = song.coverUri
            }

            if (!activeSessionPlayCounted && activeSessionAccumulatedSec >= PLAY_THRESHOLD_SECONDS) {
                activeSessionPlayCounted = true
                totalPlays += 1
                tStat.plays += 1
                aStat.plays += 1
            }

            // Persist every 5 seconds or immediately when a play is counted
            if (activeSessionAccumulatedSec == PLAY_THRESHOLD_SECONDS || totalSeconds % 5L == 0L) {
                saveToDiskLocked()
            }
            publishSnapshotLocked()
        }
    }

    fun resetCurrentSession() {
        synchronized(lock) {
            activeSessionTrackKey = null
            activeSessionAccumulatedSec = 0L
            activeSessionPlayCounted = false
            saveToDiskLocked()
        }
    }

    /**
     * One-time migration: merges duplicate raw artist records in stats via ArtistNormalizer
     * and backfills historical playCounts from the user's Room library if stats are empty.
     */
    fun migrateAndNormalizeStats(librarySongs: List<Song>) {
        synchronized(lock) {
            // 1. Re-normalize and merge existing artist stats so duplicates collapse cleanly
            val mergedArtists = mutableMapOf<String, MutableArtistStat>()
            for (old in artistStats.values) {
                val normEn = ArtistNormalizer.normalizeArtist(old.displayName, AppLanguage.ENGLISH)
                val normAr = ArtistNormalizer.normalizeArtist(old.displayName, AppLanguage.ARABIC)
                val target = mergedArtists.getOrPut(normEn.canonicalId) {
                    MutableArtistStat(
                        canonicalArtistId = normEn.canonicalId,
                        displayName = normEn.displayName,
                        displayNameAr = normAr.displayNameAr,
                        plays = 0,
                        seconds = 0L,
                        sampleCoverUri = old.sampleCoverUri
                    )
                }
                target.plays += old.plays
                target.seconds += old.seconds
                if (target.sampleCoverUri.isNullOrBlank() && !old.sampleCoverUri.isNullOrBlank()) {
                    target.sampleCoverUri = old.sampleCoverUri
                }
            }
            artistStats.clear()
            artistStats.putAll(mergedArtists)

            // 2. Refresh covers and normalized names on existing track stats from library
            val songsById = librarySongs.associateBy { it.id }
            for (t in trackStats.values) {
                val libSong = songsById[t.songId]
                val meta = ArtistNormalizer.normalizeTrack(
                    libSong?.title ?: t.title,
                    libSong?.artist ?: t.artistDisplay,
                    AppLanguage.ENGLISH
                )
                t.title = meta.cleanTitle
                t.artistDisplay = meta.displayArtist
                t.canonicalArtistId = meta.canonicalArtistId
                if (!libSong?.coverUri.isNullOrBlank()) {
                    t.coverUri = libSong?.coverUri
                }
            }

            // 3. If user already has playCounts in Room from prior sessions and stats is empty, backfill cleanly
            if (totalPlays == 0 && librarySongs.any { it.playCount > 0 }) {
                for (song in librarySongs.filter { it.playCount > 0 }) {
                    val meta = ArtistNormalizer.normalizeTrack(song.title, song.artist, AppLanguage.ENGLISH)
                    val normAr = ArtistNormalizer.normalizeArtist(meta.displayArtist, AppLanguage.ARABIC)
                    val key = buildTrackKey(song, meta.cleanTitle, meta.canonicalArtistId)
                    val estSeconds = (song.durationMs / 1000L).coerceIn(30L, 240L) * song.playCount
                    val existing = trackStats[key]
                    if (existing == null) {
                        trackStats[key] = MutableTrackStat(
                            trackKey = key,
                            songId = song.id,
                            title = meta.cleanTitle,
                            artistDisplay = meta.displayArtist,
                            canonicalArtistId = meta.canonicalArtistId,
                            coverUri = song.coverUri,
                            plays = song.playCount,
                            seconds = estSeconds
                        )
                        val aStat = artistStats.getOrPut(meta.canonicalArtistId) {
                            MutableArtistStat(
                                canonicalArtistId = meta.canonicalArtistId,
                                displayName = meta.displayArtist,
                                displayNameAr = normAr.displayNameAr,
                                plays = 0,
                                seconds = 0L,
                                sampleCoverUri = song.coverUri
                            )
                        }
                        aStat.plays += song.playCount
                        aStat.seconds += estSeconds
                        totalPlays += song.playCount
                        totalSeconds += estSeconds
                        if (song.lastPlayedTimestamp > 0L) {
                            activeDates.add(formatDateKey(Date(song.lastPlayedTimestamp)))
                        }
                    }
                }
            }

            saveToDiskLocked()
            publishSnapshotLocked()
        }
    }

    private fun buildTrackKey(song: Song, cleanTitle: String, canonicalArtistId: String): String {
        return "${ArtistNormalizer.normalizeKey(cleanTitle)}::$canonicalArtistId"
    }

    private fun computeStreakDaysLocked(): Int {
        if (activeDates.isEmpty()) return 0
        val cal = Calendar.getInstance()
        val todayKey = formatDateKey(cal.time)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayKey = formatDateKey(cal.time)

        val checkCal = Calendar.getInstance()
        if (todayKey !in activeDates) {
            if (yesterdayKey !in activeDates) return 0
            checkCal.add(Calendar.DAY_OF_YEAR, -1)
        }

        var streak = 0
        while (formatDateKey(checkCal.time) in activeDates) {
            streak++
            checkCal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return streak
    }

    private fun computePeakBadgeLocked(): ListeningPeakBadge {
        var bestHour = 22
        var maxSec = -1L
        for (h in 0 until 24) {
            if (hourlySeconds[h] > maxSec) {
                maxSec = hourlySeconds[h]
                bestHour = h
            }
        }
        return when (bestHour) {
            in 5..11 -> ListeningPeakBadge("صباحي رايق", "Early Bird", bestHour)
            in 12..16 -> ListeningPeakBadge("طاقة الظهيرة", "Midday Groover", bestHour)
            in 17..21 -> ListeningPeakBadge("أجواء المساء", "Sunset Viber", bestHour)
            else -> ListeningPeakBadge("سهران الليل", "Night Owl", bestHour)
        }
    }

    private fun publishSnapshot() {
        synchronized(lock) { publishSnapshotLocked() }
    }

    private fun publishSnapshotLocked() {
        val top5Tracks = trackStats.values
            .filter { it.plays > 0 || it.seconds >= 5L }
            .sortedWith(compareByDescending<MutableTrackStat> { it.plays }.thenByDescending { it.seconds })
            .take(5)
            .map {
                TrackStatEntry(
                    trackKey = it.trackKey,
                    songId = it.songId,
                    title = it.title,
                    artistDisplay = it.artistDisplay,
                    canonicalArtistId = it.canonicalArtistId,
                    coverUri = it.coverUri,
                    plays = it.plays,
                    listeningSeconds = it.seconds
                )
            }

        val top5Artists = artistStats.values
            .filter { it.canonicalArtistId != "unknown_artist" && (it.plays > 0 || it.seconds >= 5L) }
            .sortedWith(compareByDescending<MutableArtistStat> { it.seconds }.thenByDescending { it.plays })
            .take(5)
            .map {
                ArtistStatEntry(
                    canonicalArtistId = it.canonicalArtistId,
                    displayName = it.displayName,
                    displayNameAr = it.displayNameAr,
                    plays = it.plays,
                    listeningSeconds = it.seconds,
                    sampleCoverUri = it.sampleCoverUri
                )
            }

        _statsFlow.value = ListeningStatsSnapshot(
            totalListeningSeconds = totalSeconds,
            totalPlays = totalPlays,
            currentStreakDays = computeStreakDaysLocked(),
            topTracks = top5Tracks,
            topArtists = top5Artists,
            hourlyDistribution = hourlySeconds.toList(),
            peakBadge = computePeakBadgeLocked()
        )
    }

    private fun saveToDiskLocked() {
        if (activeUserId == null) return
        try {
            val root = JSONObject().apply {
                put("totalSeconds", totalSeconds)
                put("totalPlays", totalPlays)
                put("hourly", JSONArray().apply { hourlySeconds.forEach { put(it) } })
                put("dates", JSONArray().apply { activeDates.forEach { put(it) } })
                put("tracks", JSONArray().apply {
                    trackStats.values.forEach { t ->
                        put(JSONObject().apply {
                            put("key", t.trackKey)
                            put("songId", t.songId)
                            put("title", t.title)
                            put("artist", t.artistDisplay)
                            put("artistId", t.canonicalArtistId)
                            put("cover", t.coverUri ?: "")
                            put("plays", t.plays)
                            put("seconds", t.seconds)
                        })
                    }
                })
                put("artists", JSONArray().apply {
                    artistStats.values.forEach { a ->
                        put(JSONObject().apply {
                            put("id", a.canonicalArtistId)
                            put("name", a.displayName)
                            put("nameAr", a.displayNameAr)
                            put("plays", a.plays)
                            put("seconds", a.seconds)
                            put("cover", a.sampleCoverUri ?: "")
                        })
                    }
                })
            }
            statsFile.writeText(root.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving listening stats", e)
        }
    }

    private fun loadFromDiskLocked() {
        try {
            if (!statsFile.exists()) return
            val root = JSONObject(statsFile.readText())
                totalSeconds = root.optLong("totalSeconds", 0L)
                totalPlays = root.optInt("totalPlays", 0)

                val hArr = root.optJSONArray("hourly")
                if (hArr != null) {
                    for (i in 0 until minOf(24, hArr.length())) {
                        hourlySeconds[i] = hArr.optLong(i, 0L)
                    }
                }

                val dArr = root.optJSONArray("dates")
                if (dArr != null) {
                    for (i in 0 until dArr.length()) {
                        val d = dArr.optString(i)
                        if (d.isNotBlank()) activeDates.add(d)
                    }
                }

                val tArr = root.optJSONArray("tracks")
                if (tArr != null) {
                    for (i in 0 until tArr.length()) {
                        val o = tArr.optJSONObject(i) ?: continue
                        val key = o.optString("key")
                        if (key.isBlank()) continue
                        trackStats[key] = MutableTrackStat(
                            trackKey = key,
                            songId = o.optLong("songId", 0L),
                            title = o.optString("title"),
                            artistDisplay = o.optString("artist"),
                            canonicalArtistId = o.optString("artistId"),
                            coverUri = o.optString("cover").ifBlank { null },
                            plays = o.optInt("plays", 0),
                            seconds = o.optLong("seconds", 0L)
                        )
                    }
                }

                val aArr = root.optJSONArray("artists")
                if (aArr != null) {
                    for (i in 0 until aArr.length()) {
                        val o = aArr.optJSONObject(i) ?: continue
                        val id = o.optString("id")
                        if (id.isBlank()) continue
                        artistStats[id] = MutableArtistStat(
                            canonicalArtistId = id,
                            displayName = o.optString("name"),
                            displayNameAr = o.optString("nameAr", o.optString("name")),
                            plays = o.optInt("plays", 0),
                            seconds = o.optLong("seconds", 0L),
                            sampleCoverUri = o.optString("cover").ifBlank { null }
                        )
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "Failed loading listening stats", e)
        }
    }

    private fun formatDateKey(date: Date): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)
    }

    companion object {
        private const val TAG = "StatsService"
        private const val PLAY_THRESHOLD_SECONDS = 15L

        @Volatile
        private var instance: StatsService? = null

        fun getInstance(context: Context): StatsService {
            return instance ?: synchronized(this) {
                instance ?: StatsService(context.applicationContext).also { instance = it }
            }
        }
    }
}
