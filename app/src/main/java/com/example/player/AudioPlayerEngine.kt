package com.example.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.model.AudioFxMode
import com.example.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream

/**
 * Fallback Media3 ExoPlayer engine used when MediaPlaybackService is not yet bound.
 * Guarantees accurate sample/index seeking across ALL audio formats (MP3 VBR/CBR, M4A, fMP4, ADTS AAC, WebM, OGG),
 * HAL-safe AudioFxController, and smooth anti-snapback seek hold.
 */
class AudioPlayerEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStateUpdated: (isPlaying: Boolean, positionMs: Long, durationMs: Long) -> Unit,
    private val onSongFinished: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var preferredDevice: AudioDeviceInfo? = null
    @Volatile
    private var isPrepared = false

    private var fxMode: AudioFxMode = AudioFxMode.NORMAL
    private var reverbIntensity: Float = 0.30f
    private var bassClarityBoost: Boolean = false
    private val fxController = AudioFxController()

    private var currentSong: Song? = null
    private var resolvedDurationMs: Long = 0L
    private var hasRetriedAuxError = false
    private var playToken: Long = 0L

    @Volatile
    private var pendingSeekTargetMs: Long = -1L
    @Volatile
    private var seekHoldUntilMs: Long = 0L

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    @OptIn(UnstableApi::class)
    fun setPreferredAudioDevice(device: AudioDeviceInfo?) {
        runOnMain {
            preferredDevice = device
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try { exoPlayer?.setPreferredAudioDevice(device) } catch (_: Exception) {}
            }
        }
    }

    fun setAudioFx(
        mode: AudioFxMode,
        reverb: Float = reverbIntensity,
        bassClarity: Boolean = bassClarityBoost
    ) {
        runOnMain {
            fxMode = mode
            reverbIntensity = reverb.coerceIn(0f, 1f)
            bassClarityBoost = bassClarity
            val player = exoPlayer ?: return@runOnMain
            if (isPrepared) {
                runCatching {
                    fxController.applyToExoPlayer(player, fxMode, reverbIntensity, bassClarityBoost)
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun play(song: Song, startPositionMs: Long = 0L) {
        runOnMain {
            runCatching {
                com.example.util.AudioRoutingManager.getInstance(context).enforceMediaAudioRoutingMode()
            }
            stopInternal(keepAuxSupport = true)
            currentSong = song
            resolvedDurationMs = song.durationMs.coerceAtLeast(0L)
            if (startPositionMs <= 0L) {
                hasRetriedAuxError = false
            }

            val uriStr = song.localUri.ifBlank { song.sourceUrl ?: "" }
            if (uriStr.isBlank()) {
                onError("No playable audio source")
                return@runOnMain
            }
            val isLocal = !uriStr.startsWith("http://", true) && !uriStr.startsWith("https://", true)
            val thisToken = ++playToken

            val mediaUri = when {
                uriStr.startsWith("content://", true) ||
                    uriStr.startsWith("http://", true) ||
                    uriStr.startsWith("https://", true) ||
                    uriStr.startsWith("file://", true) -> Uri.parse(uriStr)
                else -> Uri.fromFile(File(uriStr))
            }

            try {
                val player = TunifyExoPlayerFactory.create(context, handleAudioFocus = true).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && preferredDevice != null) {
                        runCatching { setPreferredAudioDevice(preferredDevice) }
                    }

                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (thisToken != playToken) return
                            when (playbackState) {
                                Player.STATE_READY -> {
                                    isPrepared = true
                                    val dur = resolveEffectiveDuration(this@apply, uriStr, song.durationMs)
                                    resolvedDurationMs = dur
                                    if (pendingSeekTargetMs >= 0L) {
                                        val live = currentPosition.coerceAtLeast(0L)
                                        if (kotlin.math.abs(live - pendingSeekTargetMs) <= 2000L ||
                                            SystemClock.elapsedRealtime() >= seekHoldUntilMs
                                        ) {
                                            pendingSeekTargetMs = -1L
                                            seekHoldUntilMs = 0L
                                        }
                                    }
                                    runCatching {
                                        fxController.applyToExoPlayer(this@apply, fxMode, reverbIntensity, bassClarityBoost)
                                    }
                                    val pos = if (pendingSeekTargetMs >= 0L && SystemClock.elapsedRealtime() < seekHoldUntilMs) {
                                        pendingSeekTargetMs
                                    } else {
                                        currentPosition.coerceAtLeast(0L)
                                    }
                                    onStateUpdated(isPlaying, pos, dur)
                                    startProgressPolling()
                                }
                                Player.STATE_ENDED -> {
                                    stopProgressPolling()
                                    pendingSeekTargetMs = -1L
                                    seekHoldUntilMs = 0L
                                    onStateUpdated(false, 0L, resolvedDurationMs.coerceAtLeast(song.durationMs))
                                    onSongFinished()
                                }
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
                                if (pendingSeekTargetMs <= 0L || pos > 0L) {
                                    pendingSeekTargetMs = -1L
                                    seekHoldUntilMs = 0L
                                }
                                val dur = resolveEffectiveDuration(this@apply, uriStr, song.durationMs)
                                onStateUpdated(isPlaying, pos, dur)
                            }
                        }

                        override fun onAudioSessionIdChanged(audioSessionId: Int) {
                            if (thisToken != playToken) return
                            runCatching {
                                fxController.applyToExoPlayer(this@apply, fxMode, reverbIntensity, bassClarityBoost)
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (thisToken != playToken) return
                            if (isLocal && fxMode == AudioFxMode.SLOWED_REVERB && fxController.isAuxReverbActive() && !hasRetriedAuxError) {
                                hasRetriedAuxError = true
                                val resumePos = runCatching { currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                                fxController.disableAuxOnly(this@apply)
                                play(song, startPositionMs = resumePos)
                                return
                            }
                            Log.e("AudioPlayerEngine", "ExoPlayer error: ${error.errorCodeName}", error)
                            stopProgressPolling()
                            isPrepared = false
                            onError("Unable to play audio")
                        }
                    })

                    setMediaItem(MediaItem.fromUri(mediaUri))
                    if (startPositionMs > 0L) {
                        seekTo(startPositionMs)
                    }
                    prepare()
                    playWhenReady = true
                }
                exoPlayer = player
                onStateUpdated(true, startPositionMs.coerceAtLeast(0L), resolvedDurationMs)
            } catch (e: Exception) {
                Log.e("AudioPlayerEngine", "Failed to start ExoPlayer playback", e)
                onError(e.localizedMessage ?: "Playback failed")
            }
        }
    }

    private fun resolveEffectiveDuration(player: ExoPlayer, uriStr: String, fallbackMs: Long): Long {
        val nativeDur = runCatching {
            player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        }.getOrDefault(0L)
        if (nativeDur > 0L) return nativeDur
        if (resolvedDurationMs > 0L) return resolvedDurationMs
        val retrieved = extractDurationFallback(uriStr)
        if (retrieved > 0L) return retrieved
        return fallbackMs.coerceAtLeast(0L)
    }

    private fun extractDurationFallback(uriStr: String): Long {
        if (uriStr.startsWith("http://", true) || uriStr.startsWith("https://", true)) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            if (uriStr.startsWith("content://")) {
                retriever.setDataSource(context, Uri.parse(uriStr))
            } else {
                val f = File(uriStr.removePrefix("file://"))
                if (!f.exists()) return 0L
                FileInputStream(f).use { fis -> retriever.setDataSource(fis.fd) }
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun pause() {
        runOnMain {
            try {
                val player = exoPlayer ?: return@runOnMain
                if (isPrepared && (player.isPlaying || player.playWhenReady)) {
                    player.pause()
                    stopProgressPolling()
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = resolveEffectiveDuration(player, "", resolvedDurationMs)
                    onStateUpdated(false, pos, dur)
                }
            } catch (_: Exception) {}
        }
    }

    fun resume() {
        runOnMain {
            try {
                val player = exoPlayer ?: return@runOnMain
                if (isPrepared) {
                    runCatching {
                        com.example.util.AudioRoutingManager.getInstance(context).enforceMediaAudioRoutingMode()
                    }
                    player.play()
                    runCatching {
                        fxController.applyToExoPlayer(player, fxMode, reverbIntensity, bassClarityBoost)
                    }
                    startProgressPolling()
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = resolveEffectiveDuration(player, "", resolvedDurationMs)
                    onStateUpdated(true, pos, dur)
                }
            } catch (_: Exception) {}
        }
    }

    fun seekTo(positionMs: Long) {
        runOnMain {
            try {
                val player = exoPlayer ?: return@runOnMain
                if (isPrepared || player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                    val dur = resolveEffectiveDuration(player, "", resolvedDurationMs)
                    val safePos = if (dur > 500L) {
                        positionMs.coerceIn(0L, dur - 500L)
                    } else {
                        positionMs.coerceAtLeast(0L)
                    }
                    pendingSeekTargetMs = safePos
                    seekHoldUntilMs = SystemClock.elapsedRealtime() + 800L
                    player.seekTo(safePos)
                    onStateUpdated(player.playWhenReady, safePos, dur)
                }
            } catch (_: Exception) {}
        }
    }

    private fun stopInternal(keepAuxSupport: Boolean) {
        stopProgressPolling()
        pendingSeekTargetMs = -1L
        seekHoldUntilMs = 0L
        isPrepared = false
        val old = exoPlayer
        exoPlayer = null
        if (old != null) {
            fxController.detachFromExoPlayer(old)
            if (!keepAuxSupport) {
                fxController.releaseEffects()
            }
            try { old.stop() } catch (_: Exception) {}
            try { old.release() } catch (_: Exception) {}
        } else if (!keepAuxSupport) {
            fxController.releaseEffects()
        }
    }

    fun stop() {
        runOnMain { stopInternal(keepAuxSupport = true) }
    }

    fun release() {
        runOnMain { stopInternal(keepAuxSupport = false) }
    }

    private fun startProgressPolling() {
        stopProgressPolling()
        progressJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                val player = exoPlayer
                if (player != null && isPrepared) {
                    try {
                        val playing = player.isPlaying
                        val now = SystemClock.elapsedRealtime()
                        val reportedPos = if (now < seekHoldUntilMs && pendingSeekTargetMs >= 0L) {
                            pendingSeekTargetMs
                        } else {
                            player.currentPosition.coerceAtLeast(0L)
                        }
                        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: resolvedDurationMs
                        if (dur > 0L) resolvedDurationMs = dur
                        onStateUpdated(playing, reportedPos, dur)
                    } catch (_: Exception) {}
                }
                delay(150L)
            }
        }
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
    }
}
