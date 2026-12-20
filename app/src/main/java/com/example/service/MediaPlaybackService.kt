package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.MainActivity
import com.example.R
import com.example.model.AudioFxMode
import com.example.model.PlayerState
import com.example.model.RepeatMode
import com.example.model.Song
import com.example.player.AudioFxController
import com.example.player.TunifyExoPlayerFactory
import com.example.util.ArtistNormalizer
import com.example.widget.TunifyMusicWidgetProvider
import com.example.widget.WidgetStateBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bulletproof Dual-Deck Foreground Audio Media Service for Tunify (powered by Jetpack Media3 ExoPlayer):
 * - Instant offline/local playback with zero fake buffering.
 * - Sample-accurate seeking across ALL audio formats (MP3 VBR/CBR without Xing, M4A, fMP4, ADTS AAC, WebM/Opus, OGG, WAV, FLAC).
 * - One-click Audio FX (Normal, Slowed + Reverb, Nightcore) with silent graceful fallback.
 * - Smooth Equal-Power Dual-Deck Crossfade (0s–8s, default 3s) with strict cancellation on manual actions.
 * - Full Lock Screen MediaSession with normalized metadata, async remote cover art, and FX-aware playback speed.
 */
class MediaPlaybackService : Service() {

    companion object {
        const val TAG = "MediaPlaybackService"
        const val CHANNEL_ID = "channel_music_playback"
        const val NOTIFICATION_ID = 1001

        private const val FX_PREFS_NAME = "tunify_audio_fx_prefs"
        private const val KEY_FX_MODE = "fx_mode"
        private const val KEY_REVERB_INTENSITY = "reverb_intensity"
        private const val KEY_CROSSFADE_SECONDS = "crossfade_seconds"
        private const val KEY_BASS_CLARITY = "bass_clarity_boost"

        const val ACTION_PLAY = "com.example.service.ACTION_PLAY"
        const val ACTION_PAUSE = "com.example.service.ACTION_PAUSE"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.service.ACTION_TOGGLE_PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.service.ACTION_NEXT"
        const val ACTION_PREVIOUS = "com.example.service.ACTION_PREVIOUS"
        const val ACTION_STOP = "com.example.service.ACTION_STOP"
        const val ACTION_SEEK_TO = "com.example.service.ACTION_SEEK_TO"
        const val EXTRA_SEEK_POSITION = "extra_seek_position"

        fun startService(context: Context) {
            val intent = Intent(context, MediaPlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val binder = MediaPlaybackBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val artHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private var activePlayer: ExoPlayer? = null
    private var activeFxController: AudioFxController = AudioFxController()

    // Dual-deck standby ExoPlayer for seamless crossfade
    private var standbyPlayer: ExoPlayer? = null
    private var standbyFxController: AudioFxController = AudioFxController()
    private var crossfadeJob: Job? = null
    private var isCrossfading: Boolean = false

    private var isPrepared: Boolean = false
    private var lastRetriedToken: Long = -1L
    private var lastFxRecoveredToken: Long = -1L
    private var pendingSeekTargetMs: Long = -1L
    private var seekHoldUntilMs: Long = 0L

    private var mediaSession: MediaSessionCompat? = null
    private var progressJob: Job? = null
    private var remoteArtJob: Job? = null
    private var playToken: Long = 0L

    private var cachedRemoteArtUri: String? = null
    private var cachedRemoteArtBitmap: Bitmap? = null

    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    private var onSongFinishedCallback: (() -> Unit)? = null
    private var onSongStartedCallback: ((Song) -> Unit)? = null
    @Volatile
    private var stopAfterCurrentTrack: Boolean = false

    fun setStopAfterCurrentTrack(enabled: Boolean) {
        stopAfterCurrentTrack = enabled
        if (enabled) {
            runOnMain { cancelActiveCrossfade() }
        }
    }

    val audioRoutingManager by lazy { com.example.util.AudioRoutingManager.getInstance(applicationContext) }

    private val routingDisconnectedListener: () -> Unit = {
        Log.i(TAG, "Headphones disconnected -> auto-pausing playback")
        pause()
    }

    private val routingDeviceChangedListener: (android.media.AudioDeviceInfo?) -> Unit = { deviceInfo ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runOnMain {
                try {
                    activePlayer?.setPreferredAudioDevice(deviceInfo)
                    standbyPlayer?.setPreferredAudioDevice(deviceInfo)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to switch active ExoPlayer audio device", e)
                }
            }
        }
    }

    private var isNoisyReceiverRegistered = false
    private val becomingNoisyReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                Log.i(TAG, "Audio becoming noisy: headphones unplugged -> auto-pausing playback")
                pause()
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun registerNoisyReceiver() {
        if (!isNoisyReceiverRegistered) {
            try {
                val filter = android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(becomingNoisyReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    registerReceiver(becomingNoisyReceiver, filter)
                }
                isNoisyReceiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Could not register becoming noisy receiver", e)
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        if (isNoisyReceiverRegistered) {
            try {
                unregisterReceiver(becomingNoisyReceiver)
            } catch (_: Exception) {}
            isNoisyReceiverRegistered = false
        }
    }

    inner class MediaPlaybackBinder : Binder() {
        fun getService(): MediaPlaybackService = this@MediaPlaybackService
        fun getMediaSessionToken(): MediaSessionCompat.Token? = mediaSession?.sessionToken
        fun getAudioRoutingManager(): com.example.util.AudioRoutingManager = audioRoutingManager
        fun selectAudioOutputDevice(device: com.example.model.AudioOutputDevice) {
            this@MediaPlaybackService.selectAudioOutputDevice(device)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        restoreAudioFxPreferences()
        createNotificationChannel()
        setupMediaSession()

        audioRoutingManager.addHeadphonesDisconnectedListener(routingDisconnectedListener)
        audioRoutingManager.addRouteChangedListener(routingDeviceChangedListener)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private fun restoreAudioFxPreferences() {
        try {
            val prefs = getSharedPreferences(FX_PREFS_NAME, Context.MODE_PRIVATE)
            val modeName = prefs.getString(KEY_FX_MODE, AudioFxMode.NORMAL.name)
            val fxMode = runCatching { AudioFxMode.valueOf(modeName ?: AudioFxMode.NORMAL.name) }
                .getOrDefault(AudioFxMode.NORMAL)
            val reverb = prefs.getFloat(KEY_REVERB_INTENSITY, 0.30f).coerceIn(0f, 1f)
            val crossfade = prefs.getInt(KEY_CROSSFADE_SECONDS, 3).coerceIn(0, 8)
            val bassClarity = prefs.getBoolean(KEY_BASS_CLARITY, false)
            _playerState.update {
                it.copy(
                    fxMode = fxMode,
                    reverbIntensity = reverb,
                    crossfadeSeconds = crossfade,
                    bassClarityBoost = bassClarity
                )
            }
        } catch (_: Exception) {}
    }

    private fun saveAudioFxPreferences(
        mode: AudioFxMode,
        reverb: Float,
        crossfade: Int,
        bassClarity: Boolean = _playerState.value.bassClarityBoost
    ) {
        try {
            getSharedPreferences(FX_PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_FX_MODE, mode.name)
                .putFloat(KEY_REVERB_INTENSITY, reverb.coerceIn(0f, 1f))
                .putInt(KEY_CROSSFADE_SECONDS, crossfade.coerceIn(0, 8))
                .putBoolean(KEY_BASS_CLARITY, bassClarity)
                .apply()
        } catch (_: Exception) {}
    }

    private var audioManager: AudioManager? = null
    private var focusRequest: Any? = null
    private var wasPlayingBeforeFocusLoss = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        runOnMain {
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    wasPlayingBeforeFocusLoss = false
                    pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    wasPlayingBeforeFocusLoss = activePlayer?.isPlaying == true || activePlayer?.playWhenReady == true
                    pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    try { activePlayer?.volume = 0.2f } catch (_: Exception) {}
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    try { activePlayer?.volume = 1.0f } catch (_: Exception) {}
                    if (wasPlayingBeforeFocusLoss) {
                        wasPlayingBeforeFocusLoss = false
                        resume()
                    }
                }
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        return try {
            val am = audioManager ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        } catch (e: Exception) {
            true
        }
    }

    private fun abandonAudioFocus() {
        try {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (focusRequest as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusChangeListener)
            }
        } catch (_: Exception) {}
    }

    private fun setupMediaSession() {
        try {
            val mediaButtonReceiverPendingIntent = MediaButtonReceiver.buildMediaButtonPendingIntent(
                this,
                PlaybackStateCompat.ACTION_PLAY_PAUSE
            )

            mediaSession = MediaSessionCompat(this, TAG).apply {
                setFlags(
                    MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
                )
                setMediaButtonReceiver(mediaButtonReceiverPendingIntent)

                setCallback(object : MediaSessionCompat.Callback() {
                    override fun onPlay() = resume()
                    override fun onPause() = pause()
                    override fun onSkipToNext() = next()
                    override fun onSkipToPrevious() = previous()
                    override fun onStop() = stopPlayback()
                    override fun onSeekTo(pos: Long) = seekTo(pos)
                    override fun onFastForward() {
                        val cur = _playerState.value
                        val dur = cur.durationMs.coerceAtLeast(0L)
                        val target = if (dur > 0L) (cur.currentPositionMs + 10_000L).coerceAtMost(dur) else cur.currentPositionMs + 10_000L
                        seekTo(target)
                    }
                    override fun onRewind() {
                        val cur = _playerState.value
                        val target = (cur.currentPositionMs - 10_000L).coerceAtLeast(0L)
                        seekTo(target)
                    }
                    override fun onCustomAction(action: String?, extras: android.os.Bundle?) {
                        if (action == ACTION_TOGGLE_PLAY_PAUSE) togglePlayPause()
                    }
                })

                isActive = true
            }
            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_NONE, 0L)
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing MediaSession", e)
        }
    }

    private fun updateMediaSessionPlaybackState(state: Int, positionMs: Long) {
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_REWIND

        val activeSpeed = _playerState.value.fxMode.playbackSpeed
        val playbackSpeed = if (state == PlaybackStateCompat.STATE_PLAYING) activeSpeed else 0.0f
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, positionMs.coerceAtLeast(0L), playbackSpeed)
            .build()

        mediaSession?.setPlaybackState(playbackState)
    }

    private fun updateMediaSessionMetadata(song: Song, artwork: Bitmap?) {
        val displayTitle = song.title.trim().ifBlank { "Tunify" }
        val displayArtist = if (ArtistNormalizer.isUnknownArtist(song.artist)) "Unknown Artist" else song.artist.trim()
        val duration = _playerState.value.durationMs.takeIf { it > 0L } ?: song.durationMs
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, displayArtist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, song.album.ifBlank { "Tunify" })
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)

        if (artwork != null) {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, artwork)
        }

        mediaSession?.setMetadata(metadataBuilder.build())
    }

    private fun fetchRemoteArtworkIfNeeded(song: Song, token: Long) {
        remoteArtJob?.cancel()
        val cover = song.coverUri ?: song.artworkUrl
        if (cover.isNullOrBlank() || (!cover.startsWith("http://") && !cover.startsWith("https://"))) {
            return
        }
        if (cachedRemoteArtUri == cover && cachedRemoteArtBitmap != null) {
            updateMediaSessionMetadata(song, cachedRemoteArtBitmap)
            updateForegroundNotification(song, _playerState.value.isPlaying, cachedRemoteArtBitmap)
            return
        }
        remoteArtJob = serviceScope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(cover).build()
                artHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@launch
                    val bytes = resp.body?.bytes() ?: return@launch
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@launch
                    withContext(Dispatchers.Main) {
                        if (token == playToken) {
                            cachedRemoteArtUri = cover
                            cachedRemoteArtBitmap = bmp
                            updateMediaSessionMetadata(song, bmp)
                            updateForegroundNotification(song, _playerState.value.isPlaying, bmp)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    // ==================== ONE-CLICK AUDIO FX & CROSSFADE CONTROLS ====================

    fun setAudioFxMode(mode: AudioFxMode) {
        val current = _playerState.value
        _playerState.update { it.copy(fxMode = mode, errorMessage = null) }
        saveAudioFxPreferences(mode, current.reverbIntensity, current.crossfadeSeconds, current.bassClarityBoost)
        runOnMain {
            activePlayer?.let { player ->
                if (isPrepared) {
                    applyAudioFxSilently(player, activeFxController, mode, current.reverbIntensity, current.bassClarityBoost)
                    val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(current.currentPositionMs)
                    val st = if (player.isPlaying) {
                        PlaybackStateCompat.STATE_PLAYING
                    } else {
                        PlaybackStateCompat.STATE_PAUSED
                    }
                    updateMediaSessionPlaybackState(st, pos)
                }
            }
        }
    }

    fun setReverbIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        val current = _playerState.value
        _playerState.update { it.copy(reverbIntensity = clamped) }
        saveAudioFxPreferences(current.fxMode, clamped, current.crossfadeSeconds, current.bassClarityBoost)
        runOnMain {
            activePlayer?.let { player ->
                if (isPrepared && current.fxMode == AudioFxMode.SLOWED_REVERB) {
                    applyAudioFxSilently(player, activeFxController, current.fxMode, clamped, current.bassClarityBoost)
                }
            }
        }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, 8)
        val current = _playerState.value
        _playerState.update { it.copy(crossfadeSeconds = clamped) }
        saveAudioFxPreferences(current.fxMode, current.reverbIntensity, clamped, current.bassClarityBoost)
        if (clamped == 0) {
            runOnMain { cancelActiveCrossfade() }
        }
    }

    fun setBassClarityBoost(enabled: Boolean) {
        val current = _playerState.value
        _playerState.update { it.copy(bassClarityBoost = enabled) }
        saveAudioFxPreferences(current.fxMode, current.reverbIntensity, current.crossfadeSeconds, enabled)
        runOnMain {
            activePlayer?.let { player ->
                if (isPrepared) {
                    applyAudioFxSilently(player, activeFxController, current.fxMode, current.reverbIntensity, enabled)
                }
            }
            standbyPlayer?.let { sp ->
                applyAudioFxSilently(sp, standbyFxController, current.fxMode, current.reverbIntensity, enabled)
            }
        }
    }

    private fun applyAudioFxSilently(
        player: ExoPlayer,
        fxController: AudioFxController,
        mode: AudioFxMode,
        reverbIntensity: Float,
        bassClarityBoost: Boolean = _playerState.value.bassClarityBoost
    ) {
        runCatching {
            fxController.applyToExoPlayer(player, mode, reverbIntensity, bassClarityBoost)
        }.onFailure { e ->
            Log.w(TAG, "AudioFx application non-fatal fallback: ${e.message}")
        }
    }

    private fun extractDurationFallback(cleanFile: File?, playableUri: String): Long {
        if (cleanFile == null && !playableUri.startsWith("content://")) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            if (cleanFile != null && cleanFile.exists()) {
                java.io.FileInputStream(cleanFile).use { fis ->
                    retriever.setDataSource(fis.fd)
                }
            } else {
                retriever.setDataSource(this, Uri.parse(playableUri))
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_PLAY -> {
                    if (activePlayer == null) togglePlayPause() else resume()
                }
                ACTION_PAUSE -> pause()
                ACTION_TOGGLE_PLAY_PAUSE -> togglePlayPause()
                ACTION_NEXT -> next()
                ACTION_PREVIOUS -> previous()
                ACTION_STOP -> stopPlayback()
                ACTION_SEEK_TO -> {
                    val pos = intent.getLongExtra(EXTRA_SEEK_POSITION, 0L)
                    seekTo(pos)
                }
            }
        }
        return START_NOT_STICKY
    }

    fun setPlaybackCallbacks(
        onSongStarted: ((Song) -> Unit)? = null,
        onSongFinished: (() -> Unit)? = null
    ) {
        this.onSongStartedCallback = onSongStarted
        this.onSongFinishedCallback = onSongFinished
    }

    private fun cancelActiveCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        isCrossfading = false
        val sp = standbyPlayer
        standbyPlayer = null
        if (sp != null) {
            standbyFxController.detachFromExoPlayer(sp)
            try {
                sp.stop()
                sp.release()
            } catch (_: Exception) {}
        } else {
            standbyFxController.detachFromExoPlayer(null)
        }
        try { activePlayer?.volume = 1.0f } catch (_: Exception) {}
    }

    private fun toPlayableMediaUri(playableUri: String, cleanFile: File?): Uri {
        return when {
            cleanFile != null && cleanFile.exists() -> Uri.fromFile(cleanFile)
            playableUri.startsWith("content://", true) ||
                playableUri.startsWith("http://", true) ||
                playableUri.startsWith("https://", true) ||
                playableUri.startsWith("file://", true) -> Uri.parse(playableUri)
            else -> Uri.fromFile(File(playableUri))
        }
    }

    private fun resolveExoDuration(
        player: ExoPlayer,
        cleanFile: File?,
        playableUri: String,
        fallbackSongDurationMs: Long,
        cacheManager: com.example.cache.StreamAudioCacheManager
    ): Long {
        val rawDuration = runCatching {
            player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        }.getOrDefault(0L)
        if (rawDuration > 0L) return rawDuration
        val sidecarDur = if (cleanFile != null) cacheManager.readDurationSidecarMs(cleanFile) else 0L
        if (sidecarDur > 0L) return sidecarDur
        val retrieverDur = extractDurationFallback(cleanFile, playableUri)
        if (retrieverDur > 0L) return retrieverDur
        return fallbackSongDurationMs.coerceAtLeast(0L)
    }

    /**
     * Prepares and starts playback of the exact specified song from local storage or stream cache.
     * - Instant Offline Playback: NEVER shows buffering banners for local/downloaded/cached tracks.
     * - Immediately cancels any in-flight dual-deck crossfade so two songs never overlap.
     * - Uses Media3 ExoPlayer with index/CBR seeking for zero-snapback scrubbing across all formats.
     */
    @OptIn(UnstableApi::class)
    fun playSong(song: Song, queue: List<Song> = emptyList(), startPositionMs: Long = 0L) {
        val appCtx = try { applicationContext } catch (_: Exception) { null }
        if (appCtx == null) {
            _playerState.update { it.copy(isPlaying = false, isBuffering = false) }
            return
        }

        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(appCtx)
        val playableUri = cacheManager.resolvePlayableUri(song)
        if (playableUri.isBlank()) {
            _playerState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "لا يوجد مصدر صوتي متاح / Audio source unavailable"
                )
            }
            return
        }

        val cleanFile = getCleanFile(playableUri)
        val isLocalSource = (cleanFile != null && cleanFile.exists()) || playableUri.startsWith("content://", true)

        if (cleanFile != null) {
            if (!cleanFile.exists() || !cleanFile.canRead() || cleanFile.length() == 0L) {
                _playerState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "الملف غير متاح أو تالف / Local audio file is missing or unreadable"
                    )
                }
                return
            }
        } else if (playableUri.startsWith("content://", true)) {
            val accessible = try {
                contentResolver.openFileDescriptor(Uri.parse(playableUri), "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            if (!accessible) {
                _playerState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "لا يمكن الوصول للملف الصوتي / Audio file inaccessible"
                    )
                }
                return
            }
        }

        val updatedQueue = if (queue.isNotEmpty()) queue else {
            val curQueue = _playerState.value.queue
            if (curQueue.any { it.id == song.id }) curQueue else listOf(song)
        }
        val targetIndex = updatedQueue.indexOfFirst { it.id == song.id }.let { if (it >= 0) it else 0 }

        cacheManager.prefetchNextQueueSongs(updatedQueue, targetIndex)

        _playerState.update {
            it.copy(
                currentSong = song,
                queue = updatedQueue,
                currentQueueIndex = targetIndex,
                currentPositionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = song.durationMs,
                errorMessage = null,
                isBuffering = !isLocalSource,
                streamPreparationProgress = null,
                streamPreparationStatus = null
            )
        }

        val immediateArt = getArtworkBitmap(song)
        updateMediaSessionMetadata(song, immediateArt)
        updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING, startPositionMs.coerceAtLeast(0L))
        updateForegroundNotification(song, true, immediateArt)

        runOnMain {
            cancelActiveCrossfade()
            playToken++
            val thisToken = playToken
            pendingSeekTargetMs = if (startPositionMs > 0L) startPositionMs else -1L
            seekHoldUntilMs = if (startPositionMs > 0L) SystemClock.elapsedRealtime() + 800L else 0L
            stopProgressTracker()

            val oldPlayer = activePlayer
            activePlayer = null
            isPrepared = false
            if (oldPlayer != null) {
                activeFxController.detachFromExoPlayer(oldPlayer)
                try {
                    oldPlayer.stop()
                    oldPlayer.release()
                } catch (e: Exception) {
                    Log.w(TAG, "Error releasing previous ExoPlayer", e)
                }
            } else {
                activeFxController.detachFromExoPlayer(null)
            }

            if (!requestAudioFocus()) {
                _playerState.update {
                    it.copy(isPlaying = false, isBuffering = false, errorMessage = "تعذر الحصول على التركيز الصوتي")
                }
                return@runOnMain
            }

            audioRoutingManager.enforceMediaAudioRoutingMode()

            try {
                val mediaUri = toPlayableMediaUri(playableUri, cleanFile)
                val newPlayer = TunifyExoPlayerFactory.create(this@MediaPlaybackService, handleAudioFocus = false).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val currentPreferred = audioRoutingManager.selectedDeviceInfo.value
                        if (currentPreferred != null) {
                            runCatching { setPreferredAudioDevice(currentPreferred) }
                        }
                    }

                    var notifiedReady = false
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (thisToken != playToken) return
                            when (playbackState) {
                                Player.STATE_BUFFERING -> {
                                    if (!isLocalSource) {
                                        _playerState.update { it.copy(isBuffering = true) }
                                    }
                                }
                                Player.STATE_READY -> {
                                    isPrepared = true
                                    val duration = resolveExoDuration(
                                        player = this@apply,
                                        cleanFile = cleanFile,
                                        playableUri = playableUri,
                                        fallbackSongDurationMs = song.durationMs,
                                        cacheManager = cacheManager
                                    )
                                    val now = SystemClock.elapsedRealtime()
                                    val holdingSeek = now < seekHoldUntilMs && pendingSeekTargetMs >= 0L
                                    val livePos = currentPosition.coerceAtLeast(0L)
                                    if (holdingSeek && abs(livePos - pendingSeekTargetMs) <= 2000L) {
                                        pendingSeekTargetMs = -1L
                                        seekHoldUntilMs = 0L
                                    }
                                    val reportedPos = if (pendingSeekTargetMs >= 0L && now < seekHoldUntilMs) {
                                        pendingSeekTargetMs
                                    } else {
                                        livePos
                                    }

                                    val stNow = _playerState.value
                                    applyAudioFxSilently(this@apply, activeFxController, stNow.fxMode, stNow.reverbIntensity, stNow.bassClarityBoost)

                                    if (!notifiedReady) {
                                        notifiedReady = true
                                        volume = 1.0f
                                        registerNoisyReceiver()
                                        _playerState.update {
                                            it.copy(
                                                isPlaying = playWhenReady,
                                                isBuffering = false,
                                                errorMessage = null,
                                                streamPreparationProgress = null,
                                                streamPreparationStatus = null,
                                                currentPositionMs = reportedPos,
                                                durationMs = if (duration > 0L) duration else it.durationMs
                                            )
                                        }
                                        val art = getArtworkBitmap(song)
                                        updateMediaSessionMetadata(song, art)
                                        val pbState = if (playWhenReady) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
                                        updateMediaSessionPlaybackState(pbState, reportedPos)
                                        startProgressTracker(thisToken)
                                        updateForegroundNotification(song, playWhenReady, art)
                                        if (startPositionMs <= 0L) {
                                            onSongStartedCallback?.invoke(song)
                                        }
                                    } else {
                                        _playerState.update {
                                            it.copy(
                                                isPlaying = isPlaying,
                                                isBuffering = false,
                                                currentPositionMs = reportedPos,
                                                durationMs = if (duration > 0L) duration else it.durationMs
                                            )
                                        }
                                    }
                                }
                                Player.STATE_ENDED -> {
                                    if (!isCrossfading) {
                                        stopProgressTracker()
                                        pendingSeekTargetMs = -1L
                                        seekHoldUntilMs = 0L
                                        val dur = resolveExoDuration(
                                            player = this@apply,
                                            cleanFile = cleanFile,
                                            playableUri = playableUri,
                                            fallbackSongDurationMs = _playerState.value.durationMs,
                                            cacheManager = cacheManager
                                        )
                                        _playerState.update { it.copy(isPlaying = false, currentPositionMs = 0L, durationMs = dur) }
                                        updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED, 0L)
                                        handleAutoNext()
                                    }
                                }
                            }
                        }

                        override fun onIsPlayingChanged(playing: Boolean) {
                            if (thisToken != playToken || isCrossfading) return
                            if (isPrepared) {
                                val pos = currentPosition.coerceAtLeast(0L)
                                val effectivePos = if (SystemClock.elapsedRealtime() < seekHoldUntilMs && pendingSeekTargetMs >= 0L) {
                                    pendingSeekTargetMs
                                } else pos
                                _playerState.update { it.copy(isPlaying = playing, currentPositionMs = effectivePos) }
                                val st = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
                                updateMediaSessionPlaybackState(st, effectivePos)
                            }
                        }

                        override fun onPositionDiscontinuity(
                            oldPosition: Player.PositionInfo,
                            newPosition: Player.PositionInfo,
                            reason: Int
                        ) {
                            if (thisToken != playToken) return
                            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                                val pos = newPosition.positionMs.coerceAtLeast(0L)
                                val expected = pendingSeekTargetMs
                                if (expected <= 0L || pos > 0L) {
                                    pendingSeekTargetMs = -1L
                                    seekHoldUntilMs = 0L
                                }
                                val report = if (pendingSeekTargetMs >= 0L && SystemClock.elapsedRealtime() < seekHoldUntilMs) {
                                    pendingSeekTargetMs
                                } else pos
                                val stNow = _playerState.value
                                val playing = isPlaying || playWhenReady
                                _playerState.update { it.copy(currentPositionMs = report, isPlaying = playing) }
                                val pb = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
                                updateMediaSessionPlaybackState(pb, report)
                            }
                        }

                        override fun onAudioSessionIdChanged(audioSessionId: Int) {
                            if (thisToken != playToken) return
                            val st = _playerState.value
                            applyAudioFxSilently(this@apply, activeFxController, st.fxMode, st.reverbIntensity, st.bassClarityBoost)
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (thisToken != playToken) return
                            stopProgressTracker()
                            Log.e(TAG, "ExoPlayer Error: ${error.errorCodeName} for song ${song.title}", error)

                            val stNow = _playerState.value
                            if (isLocalSource &&
                                stNow.fxMode == AudioFxMode.SLOWED_REVERB &&
                                activeFxController.isAuxReverbActive() &&
                                lastFxRecoveredToken != thisToken
                            ) {
                                lastFxRecoveredToken = thisToken
                                val resumePos = stNow.currentPositionMs.coerceAtLeast(0L)
                                activeFxController.disableAuxOnly(this@apply)
                                isPrepared = false
                                serviceScope.launch(Dispatchers.Main) {
                                    if (thisToken == playToken) {
                                        playSong(song, _playerState.value.queue, startPositionMs = resumePos)
                                    }
                                }
                                return
                            }

                            val isRemote = !isLocalSource || playableUri.startsWith("http://", true) || playableUri.startsWith("https://", true)
                            if (isRemote && lastRetriedToken != thisToken) {
                                lastRetriedToken = thisToken
                                isPrepared = false
                                _playerState.update {
                                    it.copy(
                                        isPlaying = false,
                                        isBuffering = true,
                                        errorMessage = null
                                    )
                                }
                                serviceScope.launch(Dispatchers.IO) {
                                    try {
                                        val key = cacheManager.getCacheKey(song)
                                        val cachedFile = cacheManager.getCachedFile(key)
                                        var localPath: String? = null
                                        if (playableUri.startsWith("http://", true) || playableUri.startsWith("https://", true)) {
                                            val ok = cacheManager.downloadStreamToCache(playableUri, cachedFile)
                                            if (ok && cachedFile.exists() && cacheManager.isValidAudioFile(cachedFile)) {
                                                localPath = cachedFile.absolutePath
                                            }
                                        }
                                        if (localPath == null) {
                                            val resolved = com.example.download.OnlineStreamResolver.resolveStreamUrl(
                                                youtubeUrl = song.sourceUrl ?: playableUri,
                                                title = song.title,
                                                artist = song.artist,
                                                context = applicationContext,
                                                expectedDurationMs = song.durationMs,
                                                forceRefresh = true
                                            )
                                            if (!resolved.isNullOrBlank()) {
                                                localPath = resolved
                                            }
                                        }
                                        if (!localPath.isNullOrBlank()) {
                                            val targetPath = localPath
                                            withContext(Dispatchers.Main) {
                                                if (thisToken == playToken) {
                                                    val localSong = song.copy(localUri = targetPath)
                                                    playSong(localSong, _playerState.value.queue)
                                                }
                                            }
                                            return@launch
                                        }
                                    } catch (e: Exception) {
                                        Log.w(TAG, "Automatic online stream recovery failed", e)
                                    }

                                    withContext(Dispatchers.Main) {
                                        if (thisToken == playToken) {
                                            _playerState.update {
                                                it.copy(
                                                    isPlaying = false,
                                                    isBuffering = false,
                                                    errorMessage = "تعذر تشغيل هذا المقطع حالياً. يرجى تجربة مقطع آخر."
                                                )
                                            }
                                            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_ERROR, 0L)
                                            updateForegroundNotification(song, false, null)
                                        }
                                    }
                                }
                                return
                            }

                            _playerState.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = false,
                                    errorMessage = "تعذر تشغيل الملف الصوتي. يرجى إعادة المحاولة."
                                )
                            }
                            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_ERROR, 0L)
                            updateForegroundNotification(song, false, null)
                        }
                    })

                    setMediaItem(MediaItem.fromUri(mediaUri))
                    if (startPositionMs > 0L) {
                        seekTo(startPositionMs)
                    }
                    prepare()
                    playWhenReady = true
                }
                activePlayer = newPlayer
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize ExoPlayer for song ${song.title}", e)
                _playerState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "تعذر تحميل ملف الصوت: ${e.localizedMessage}"
                    )
                }
            }

            fetchRemoteArtworkIfNeeded(song, thisToken)
        }
    }

    // ==================== DUAL-DECK SMOOTH CROSSFADE ====================

    private fun resolveNextAutoTrack(): Pair<Song, Int>? {
        val state = _playerState.value
        val queue = state.queue
        if (queue.size <= 1) return null
        if (state.repeatMode == RepeatMode.ONE) return null

        val currentIndex = queue.indexOfFirst { it.id == state.currentSong?.id }.let {
            if (it >= 0) it else state.currentQueueIndex
        }
        val nextIndex = if (state.isShuffle) {
            val pool = queue.indices.filter { it != currentIndex }
            if (pool.isNotEmpty()) pool.random() else return null
        } else {
            val candidate = currentIndex + 1
            when {
                candidate in queue.indices -> candidate
                state.repeatMode == RepeatMode.ALL -> 0
                else -> return null
            }
        }
        return queue[nextIndex] to nextIndex
    }

    @OptIn(UnstableApi::class)
    private fun initiateCrossfadeOnMain(
        nextSong: Song,
        nextIndex: Int,
        fadeSeconds: Int,
        originToken: Long
    ) {
        if (isCrossfading || fadeSeconds <= 0) return
        val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(applicationContext)
        val nextUri = cacheManager.resolvePlayableUri(nextSong)
        if (nextUri.isBlank()) return

        val cleanFile = getCleanFile(nextUri)
        val isLocal = (cleanFile != null && cleanFile.exists()) || nextUri.startsWith("content://", true)
        if (!isLocal && !nextUri.startsWith("http", true)) return

        isCrossfading = true
        standbyFxController.detachFromExoPlayer(standbyPlayer)
        standbyPlayer?.let {
            try {
                it.stop()
                it.release()
            } catch (_: Exception) {}
        }
        standbyPlayer = null

        try {
            val mediaUri = toPlayableMediaUri(nextUri, cleanFile)
            var startedRamp = false
            val incoming = TunifyExoPlayerFactory.create(this@MediaPlaybackService, handleAudioFocus = false).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    audioRoutingManager.selectedDeviceInfo.value?.let { dev ->
                        runCatching { setPreferredAudioDevice(dev) }
                    }
                }
                volume = 0f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY && !startedRamp) {
                            if (!isCrossfading || originToken != playToken) {
                                runCatching { stop(); release() }
                                return
                            }
                            startedRamp = true
                            val st = _playerState.value
                            applyAudioFxSilently(this@apply, standbyFxController, st.fxMode, st.reverbIntensity, st.bassClarityBoost)
                            launchCrossfadeRamp(this@apply, nextSong, nextIndex, fadeSeconds, originToken)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        cancelActiveCrossfade()
                    }
                })
                setMediaItem(MediaItem.fromUri(mediaUri))
                prepare()
                playWhenReady = true
            }
            standbyPlayer = incoming
        } catch (e: Exception) {
            Log.w(TAG, "Crossfade standby init failed", e)
            cancelActiveCrossfade()
        }
    }

    private fun launchCrossfadeRamp(
        incomingPlayer: ExoPlayer,
        nextSong: Song,
        nextIndex: Int,
        fadeSeconds: Int,
        originToken: Long
    ) {
        crossfadeJob?.cancel()
        crossfadeJob = serviceScope.launch(Dispatchers.Main) {
            val steps = 30
            val totalFadeMs = (fadeSeconds * 1000L).coerceIn(500L, 8000L)
            val stepDelay = (totalFadeMs / steps).coerceAtLeast(25L)

            for (i in 1..steps) {
                delay(stepDelay)
                if (!isCrossfading || originToken != playToken) return@launch
                val t = i.toFloat() / steps.toFloat()
                val outVol = cos(t * PI / 2.0).toFloat().coerceIn(0f, 1f)
                val inVol = sin(t * PI / 2.0).toFloat().coerceIn(0f, 1f)
                try { activePlayer?.volume = outVol } catch (_: Exception) {}
                try { incomingPlayer.volume = inVol } catch (_: Exception) {}
            }

            if (!isCrossfading || originToken != playToken) return@launch

            val outgoing = activePlayer
            if (outgoing != null) {
                activeFxController.detachFromExoPlayer(outgoing)
                try {
                    outgoing.stop()
                    outgoing.release()
                } catch (_: Exception) {}
            } else {
                activeFxController.detachFromExoPlayer(null)
            }

            playToken++
            val promotedToken = playToken
            pendingSeekTargetMs = -1L
            seekHoldUntilMs = 0L
            activePlayer = incomingPlayer
            val oldController = activeFxController
            activeFxController = standbyFxController
            standbyFxController = oldController
            standbyPlayer = null
            isCrossfading = false
            isPrepared = true

            try { incomingPlayer.volume = 1.0f } catch (_: Exception) {}

            val cacheManager = com.example.cache.StreamAudioCacheManager.getInstance(applicationContext)
            incomingPlayer.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (promotedToken != playToken) return
                    if (playbackState == Player.STATE_ENDED && !isCrossfading) {
                        stopProgressTracker()
                        pendingSeekTargetMs = -1L
                        seekHoldUntilMs = 0L
                        val dur = incomingPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                            ?: _playerState.value.durationMs
                        _playerState.update { it.copy(isPlaying = false, currentPositionMs = 0L, durationMs = dur) }
                        updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED, 0L)
                        handleAutoNext()
                    }
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int
                ) {
                    if (promotedToken != playToken) return
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                        val pos = newPosition.positionMs.coerceAtLeast(0L)
                        if (pendingSeekTargetMs <= 0L || pos > 0L) {
                            pendingSeekTargetMs = -1L
                            seekHoldUntilMs = 0L
                        }
                        val playing = incomingPlayer.isPlaying || incomingPlayer.playWhenReady
                        _playerState.update { it.copy(currentPositionMs = pos, isPlaying = playing) }
                        val st = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
                        updateMediaSessionPlaybackState(st, pos)
                    }
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (promotedToken != playToken) return
                    val st = _playerState.value
                    applyAudioFxSilently(incomingPlayer, activeFxController, st.fxMode, st.reverbIntensity, st.bassClarityBoost)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (promotedToken != playToken) return
                    stopProgressTracker()
                    val stNow = _playerState.value
                    if (stNow.fxMode == AudioFxMode.SLOWED_REVERB &&
                        activeFxController.isAuxReverbActive() &&
                        lastFxRecoveredToken != promotedToken
                    ) {
                        lastFxRecoveredToken = promotedToken
                        val resumePos = stNow.currentPositionMs.coerceAtLeast(0L)
                        activeFxController.disableAuxOnly(incomingPlayer)
                        isPrepared = false
                        serviceScope.launch(Dispatchers.Main) {
                            if (promotedToken == playToken) {
                                playSong(nextSong, _playerState.value.queue, startPositionMs = resumePos)
                            }
                        }
                        return
                    }
                    Log.e(TAG, "Promoted deck ExoPlayer error: ${error.errorCodeName}", error)
                    _playerState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            errorMessage = "تعذر تشغيل الملف الصوتي. يرجى إعادة المحاولة."
                        )
                    }
                    updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_ERROR, 0L)
                    updateForegroundNotification(nextSong, false, null)
                }
            })

            val livePos = incomingPlayer.currentPosition.coerceAtLeast(0L)
            val liveDur = incomingPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: nextSong.durationMs
            val queue = _playerState.value.queue
            _playerState.update {
                it.copy(
                    currentSong = nextSong,
                    currentQueueIndex = nextIndex,
                    isPlaying = true,
                    isBuffering = false,
                    errorMessage = null,
                    currentPositionMs = livePos,
                    durationMs = if (liveDur > 0L) liveDur else nextSong.durationMs
                )
            }

            val art = getArtworkBitmap(nextSong)
            updateMediaSessionMetadata(nextSong, art)
            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING, livePos)
            updateForegroundNotification(nextSong, true, art)
            startProgressTracker(promotedToken)
            onSongStartedCallback?.invoke(nextSong)
            fetchRemoteArtworkIfNeeded(nextSong, promotedToken)
            cacheManager.prefetchNextQueueSongs(queue, nextIndex)
        }
    }

    fun togglePlayPause() {
        val cur = _playerState.value
        val activeSong = cur.currentSong
        if (activeSong == null) {
            val restored = cur.queue.firstOrNull() ?: WidgetStateBridge.loadSnapshot(this).song
            if (restored != null) {
                val targetQueue = if (cur.queue.isNotEmpty()) cur.queue else listOf(restored)
                playSong(restored, targetQueue)
            }
            return
        }
        if (cur.isPlaying) {
            pause()
        } else {
            if (activePlayer == null || !isPrepared ||
                (cur.currentPositionMs >= cur.durationMs && cur.durationMs > 0L)
            ) {
                val resumeAt = if (cur.currentPositionMs > 0L && cur.currentPositionMs < cur.durationMs) {
                    cur.currentPositionMs
                } else 0L
                playSong(activeSong, cur.queue, startPositionMs = resumeAt)
            } else {
                resume()
            }
        }
    }

    fun pause() {
        runOnMain {
            cancelActiveCrossfade()
            val player = activePlayer ?: return@runOnMain
            if (!isPrepared) return@runOnMain
            try {
                if (player.isPlaying || player.playWhenReady) {
                    player.pause()
                    unregisterNoisyReceiver()
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    _playerState.update { it.copy(isPlaying = false, isBuffering = false, currentPositionMs = pos) }
                    updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED, pos)
                    _playerState.value.currentSong?.let { updateForegroundNotification(it, false, null) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error pausing playback", e)
            }
        }
    }

    fun resume() {
        if (requestAudioFocus()) {
            runOnMain {
                val player = activePlayer ?: return@runOnMain
                if (!isPrepared) return@runOnMain
                try {
                    if (!player.isPlaying) {
                        audioRoutingManager.enforceMediaAudioRoutingMode()
                        player.volume = 1.0f
                        player.play()
                        val st = _playerState.value
                        applyAudioFxSilently(player, activeFxController, st.fxMode, st.reverbIntensity, st.bassClarityBoost)
                        registerNoisyReceiver()
                        val pos = player.currentPosition.coerceAtLeast(0L)
                        _playerState.update {
                            it.copy(
                                isPlaying = true,
                                isBuffering = false,
                                errorMessage = null,
                                currentPositionMs = pos
                            )
                        }
                        updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING, pos)
                        startProgressTracker(playToken)
                        _playerState.value.currentSong?.let { updateForegroundNotification(it, true, null) }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error resuming playback", e)
                }
            }
        }
    }

    fun seekTo(positionMs: Long) {
        runOnMain {
            cancelActiveCrossfade()
            val player = activePlayer ?: return@runOnMain
            if (!isPrepared && player.playbackState == Player.STATE_IDLE) return@runOnMain
            try {
                val nativeDur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val effectiveDur = when {
                    nativeDur > 0L -> nativeDur
                    _playerState.value.durationMs > 0L -> _playerState.value.durationMs
                    else -> _playerState.value.currentSong?.durationMs ?: 0L
                }
                val safePos = if (effectiveDur > 500L) {
                    positionMs.coerceIn(0L, effectiveDur - 500L)
                } else {
                    positionMs.coerceAtLeast(0L)
                }

                pendingSeekTargetMs = safePos
                seekHoldUntilMs = SystemClock.elapsedRealtime() + 800L

                player.seekTo(safePos)

                _playerState.update {
                    it.copy(
                        currentPositionMs = safePos,
                        durationMs = if (effectiveDur > 0L) effectiveDur else it.durationMs
                    )
                }
                val state = if (player.isPlaying || player.playWhenReady) {
                    PlaybackStateCompat.STATE_PLAYING
                } else {
                    PlaybackStateCompat.STATE_PAUSED
                }
                updateMediaSessionPlaybackState(state, safePos)
            } catch (e: Exception) {
                Log.w(TAG, "Error seeking position", e)
            }
        }
    }

    fun next() {
        runOnMain {
            cancelActiveCrossfade()
            val state = _playerState.value
            val queue = state.queue
            if (queue.isEmpty()) return@runOnMain

            if (state.repeatMode == RepeatMode.ONE && state.currentSong != null) {
                playSong(state.currentSong, queue)
                return@runOnMain
            }

            val currentIndex = queue.indexOfFirst { it.id == state.currentSong?.id }.let {
                if (it >= 0) it else state.currentQueueIndex
            }

            val nextIndex = if (state.isShuffle) {
                val pool = queue.indices.filter { it != currentIndex }
                if (pool.isNotEmpty()) pool.random() else 0
            } else {
                currentIndex + 1
            }

            if (nextIndex in queue.indices) {
                playSong(queue[nextIndex], queue)
            } else if (queue.isNotEmpty()) {
                playSong(queue.first(), queue)
            } else {
                stopPlayback()
            }
        }
    }

    fun previous() {
        runOnMain {
            cancelActiveCrossfade()
            val state = _playerState.value
            val queue = state.queue
            if (queue.isEmpty()) return@runOnMain

            if (state.currentPositionMs > 3000L) {
                seekTo(0L)
                return@runOnMain
            }

            val currentIndex = queue.indexOfFirst { it.id == state.currentSong?.id }.let {
                if (it >= 0) it else state.currentQueueIndex
            }

            val prevIndex = currentIndex - 1
            if (prevIndex in queue.indices) {
                playSong(queue[prevIndex], queue)
            } else if (state.repeatMode == RepeatMode.ALL && queue.isNotEmpty()) {
                playSong(queue.last(), queue)
            } else {
                seekTo(0L)
            }
        }
    }

    fun toggleShuffle() {
        runOnMain { cancelActiveCrossfade() }
        _playerState.update { it.copy(isShuffle = !it.isShuffle) }
    }

    fun toggleRepeat() {
        runOnMain { cancelActiveCrossfade() }
        _playerState.update {
            val nextMode = when (it.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            it.copy(repeatMode = nextMode)
        }
    }

    fun stopPlayback() {
        runOnMain {
            cancelActiveCrossfade()
            remoteArtJob?.cancel()
            unregisterNoisyReceiver()
            abandonAudioFocus()
            playToken++
            pendingSeekTargetMs = -1L
            seekHoldUntilMs = 0L
            stopProgressTracker()
            val oldPlayer = activePlayer
            activePlayer = null
            isPrepared = false
            if (oldPlayer != null) {
                activeFxController.detachFromExoPlayer(oldPlayer)
                try {
                    oldPlayer.stop()
                    oldPlayer.release()
                } catch (e: Exception) {
                    Log.w(TAG, "Error stopping ExoPlayer", e)
                }
            } else {
                activeFxController.detachFromExoPlayer(null)
            }
            _playerState.update { it.copy(isPlaying = false, isBuffering = false, currentPositionMs = 0L) }
            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED, 0L)
            try {
                if (baseContext != null) {
                    TunifyMusicWidgetProvider.updateWidget(
                        this@MediaPlaybackService,
                        _playerState.value.currentSong,
                        false
                    )
                }
            } catch (_: Exception) {}
            try {
                if (baseContext != null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            } catch (_: Exception) {}
        }
    }

    private fun handleAutoNext() {
        if (stopAfterCurrentTrack) {
            stopAfterCurrentTrack = false
            _playerState.update { it.copy(isPlaying = false, isBuffering = false, currentPositionMs = 0L) }
            updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED, 0L)
            _playerState.value.currentSong?.let { updateForegroundNotification(it, false, null) }
            onSongFinishedCallback?.invoke()
            return
        }
        val state = _playerState.value
        when (state.repeatMode) {
            RepeatMode.ONE -> state.currentSong?.let { playSong(it, state.queue) }
            RepeatMode.ALL, RepeatMode.OFF -> next()
        }
    }

    private fun startProgressTracker(token: Long) {
        stopProgressTracker()
        progressJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive) {
                try {
                    if (token != playToken) return@launch
                    val player = activePlayer
                    if (player != null && player.isPlaying) {
                        val now = SystemClock.elapsedRealtime()
                        val isHoldingSeek = now < seekHoldUntilMs && pendingSeekTargetMs >= 0L
                        val pos = if (isHoldingSeek) {
                            pendingSeekTargetMs
                        } else {
                            player.currentPosition.coerceAtLeast(0L)
                        }
                        val rawDur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                        val st = _playerState.value
                        val effectiveDur = if (rawDur > 0L) rawDur else st.durationMs
                        _playerState.update {
                            it.copy(
                                isPlaying = true,
                                isBuffering = false,
                                currentPositionMs = pos,
                                durationMs = effectiveDur
                            )
                        }
                        updateMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING, pos)

                        val cfSec = st.crossfadeSeconds
                        if (!stopAfterCurrentTrack && !isHoldingSeek && cfSec > 0 && !isCrossfading && effectiveDur > (cfSec * 1000L + 3000L)) {
                            val speed = st.fxMode.playbackSpeed.coerceAtLeast(0.5f)
                            val realRemainingMs = ((effectiveDur - pos).coerceAtLeast(0L) / speed).toLong()
                            if (realRemainingMs in 300L..(cfSec * 1000L)) {
                                val nextCandidate = resolveNextAutoTrack()
                                if (nextCandidate != null) {
                                    initiateCrossfadeOnMain(
                                        nextSong = nextCandidate.first,
                                        nextIndex = nextCandidate.second,
                                        fadeSeconds = cfSec,
                                        originToken = token
                                    )
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
                delay(120)
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun updateForegroundNotification(song: Song, isPlaying: Boolean, preloadedArt: Bitmap? = null) {
        try {
            val notification = buildNotification(song, isPlaying, preloadedArt)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (fgsEx: Exception) {
                Log.w(TAG, "startForeground restricted by OS, posting notification instead", fgsEx)
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.notify(NOTIFICATION_ID, notification)
            TunifyMusicWidgetProvider.updateWidget(this@MediaPlaybackService, song, isPlaying)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update notification", e)
        }
    }

    private fun getArtworkBitmap(song: Song): Bitmap? {
        val cover = song.coverUri ?: song.artworkUrl
        if (!cover.isNullOrBlank() && cover == cachedRemoteArtUri && cachedRemoteArtBitmap != null) {
            return cachedRemoteArtBitmap
        }
        try {
            if (!cover.isNullOrBlank() && !cover.startsWith("http")) {
                val cleanCoverPath = cover.removePrefix("file://")
                val file = File(cleanCoverPath)
                if (file.exists()) {
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) return bmp
                }
            }
        } catch (_: Exception) {}

        try {
            val retriever = MediaMetadataRetriever()
            try {
                if (song.localUri.startsWith("content://")) {
                    retriever.setDataSource(this, Uri.parse(song.localUri))
                } else {
                    val cleanPath = song.localUri.removePrefix("file://")
                    val file = File(cleanPath)
                    if (file.exists()) {
                        retriever.setDataSource(file.absolutePath)
                    } else {
                        return null
                    }
                }
                val artBytes = retriever.embeddedPicture
                if (artBytes != null && artBytes.isNotEmpty()) {
                    return BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size)
                }
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
        } catch (_: Exception) {}

        return null
    }

    private fun buildNotification(song: Song, isPlaying: Boolean, preloadedArt: Bitmap?): Notification {
        val displayTitle = song.title.trim().ifBlank { "Tunify" }
        val displayArtist = if (ArtistNormalizer.isUnknownArtist(song.artist)) "Unknown Artist" else song.artist.trim()
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_PREVIOUS }
        val prevPendingIntent = PendingIntent.getService(this, 1, prevIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val playPauseIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_TOGGLE_PLAY_PAUSE }
        val playPausePendingIntent = PendingIntent.getService(this, 2, playPauseIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val nextIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_NEXT }
        val nextPendingIntent = PendingIntent.getService(this, 3, nextIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (isPlaying) "Pause" else "Play"

        val artworkBitmap: Bitmap? = preloadedArt ?: getArtworkBitmap(song)
        val finalLargeIcon = artworkBitmap ?: BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)

        val mediaStyle = MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        mediaSession?.let {
            mediaStyle.setMediaSession(it.sessionToken)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(displayTitle)
            .setContentText(displayArtist)
            .setSubText("Tunify")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setLargeIcon(finalLargeIcon)
            .setContentIntent(openAppPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevPendingIntent)
            .addAction(playPauseIcon, playPauseTitle, playPausePendingIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextPendingIntent)
            .setStyle(mediaStyle)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "تشغيل الموسيقى / Music Playback"
            val descriptionText = "إشعارات التحكم في تشغيل الصوت في الخلفية"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    fun selectAudioOutputDevice(device: com.example.model.AudioOutputDevice) {
        audioRoutingManager.selectAudioDevice(device)
    }

    @OptIn(UnstableApi::class)
    fun syncPreferredAudioDevice(deviceInfo: android.media.AudioDeviceInfo?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runOnMain {
                runCatching {
                    activePlayer?.setPreferredAudioDevice(deviceInfo)
                    standbyPlayer?.setPreferredAudioDevice(deviceInfo)
                }
            }
        }
    }

    private fun getCleanFile(localUri: String): File? {
        if (localUri.startsWith("http://", ignoreCase = true) ||
            localUri.startsWith("https://", ignoreCase = true) ||
            localUri.startsWith("content://", ignoreCase = true)
        ) {
            return null
        }
        val path = localUri.removePrefix("file://")
        return File(path)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterNoisyReceiver()
        audioRoutingManager.removeHeadphonesDisconnectedListener(routingDisconnectedListener)
        audioRoutingManager.removeRouteChangedListener(routingDeviceChangedListener)
        stopPlayback()
        activeFxController.releaseEffects()
        standbyFxController.releaseEffects()
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
            mediaSession = null
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing MediaSession", e)
        }
        serviceScope.cancel()
    }
}
