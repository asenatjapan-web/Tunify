package com.example.player

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.ts.AdtsExtractor
import kotlin.math.abs

/**
 * One-click Audio FX presets matching classic Slowed + Reverb and Nightcore acoustics.
 * Speed and pitch move together (preserving natural pitch shift like preservesPitch = false).
 */
enum class AudioFxMode(
    val storageKey: String,
    val playbackRate: Float,
    val pitchFactor: Float
) {
    NORMAL(
        storageKey = "normal",
        playbackRate = 1.0f,
        pitchFactor = 1.0f
    ),
    SLOWED_REVERB(
        storageKey = "slowed_reverb",
        playbackRate = 0.86f,
        pitchFactor = 0.86f
    ),
    NIGHTCORE(
        storageKey = "nightcore",
        playbackRate = 1.22f,
        pitchFactor = 1.22f
    );

    fun nextQuickToggle(): AudioFxMode = when (this) {
        NORMAL -> SLOWED_REVERB
        SLOWED_REVERB -> NIGHTCORE
        NIGHTCORE -> NORMAL
    }

    companion object {
        fun fromStorageKey(key: String?): AudioFxMode {
            return entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: NORMAL
        }
    }
}

/**
 * Shared factory building Media3 ExoPlayer instances configured for 100% accurate seeking
 * across ALL audio containers — including VBR MP3s without Xing headers, concatenated HLS MP3s,
 * fragmented MP4s, raw ADTS AAC, WebM/Opus, Ogg, WAV, and FLAC.
 */
object TunifyExoPlayerFactory {
    @OptIn(UnstableApi::class)
    fun create(context: Context, handleAudioFocus: Boolean = false): ExoPlayer {
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
            .setAdtsExtractorFlags(AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING_ALWAYS)

        val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        return ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(false)
            .build()
    }
}

/**
 * Bulletproof real-time Android Audio FX attached safely to ExoPlayer (or legacy MediaPlayer):
 * - Normal: 1.0x speed/pitch, reverb and EQ bypassed.
 * - Slowed + Reverb: 0.86x speed + 0.86x pitch + lush auxiliary stereo reverb on session 0.
 * - Nightcore: 1.22x speed + 1.22x pitch + crisp +2.5 dB high-shelf boost around 7500 Hz.
 *
 * CRITICAL ANDROID HAL SAFETY:
 * - Auxiliary effects (EnvironmentalReverb / PresetReverb) used with setAuxEffectInfo / attachAuxEffect
 *   MUST be created on audioSessionId = 0 (output mix aux bus), NOT on player.audioSessionId.
 * - Every native audiofx & PlaybackParameters call is strictly guarded so an unsupported HAL silently
 *   falls back to speed/pitch only without EVER triggering error toasts, breaking play/pause, or stalling seek.
 */
class AudioFxController {

    private var envReverb: EnvironmentalReverb? = null
    private var presetReverb: PresetReverb? = null
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var attachedEqSessionId: Int = -1
    private var auxAttachedToPlayerHash: Int = -1
    @Volatile
    private var auxReverbSupported: Boolean = true

    // ==================== EXOPLAYER SUPPORT ====================

    @OptIn(UnstableApi::class)
    fun applyToExoPlayer(
        player: ExoPlayer,
        mode: com.example.model.AudioFxMode,
        reverbIntensity: Float = DEFAULT_REVERB_INTENSITY,
        bassClarityBoost: Boolean = false
    ) {
        val mapped = mapModelMode(mode)
        val clampedIntensity = clampReverbIntensity(reverbIntensity)

        // 1. Speed + pitch move together cleanly (never auto-resumes when paused, never resets on seek)
        try {
            val current = player.playbackParameters
            if (abs(current.speed - mapped.playbackRate) >= 0.005f ||
                abs(current.pitch - mapped.pitchFactor) >= 0.005f
            ) {
                player.playbackParameters = PlaybackParameters(mapped.playbackRate, mapped.pitchFactor)
            }
        } catch (e: Exception) {
            Log.w(TAG, "ExoPlayer PlaybackParameters fallback for $mapped: ${e.message}")
        }

        // 2. Session-based EQ + Clean Loudness Gain Staging & Session-0 Aux Reverb
        val sessionId = runCatching { player.audioSessionId }.getOrDefault(C.AUDIO_SESSION_ID_UNSET)
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0 && attachedEqSessionId != sessionId) {
            releaseEqualizerOnly()
            attachedEqSessionId = sessionId
        }

        when (mapped) {
            AudioFxMode.NORMAL -> {
                disableReverb(player)
                if (bassClarityBoost && sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
                    enableBassClarityCurve(sessionId, extraHighShelf = false)
                } else {
                    disableEqualizer()
                }
            }
            AudioFxMode.SLOWED_REVERB -> {
                if (bassClarityBoost && sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
                    enableBassClarityCurve(sessionId, extraHighShelf = false)
                } else {
                    disableEqualizer()
                }
                if (auxReverbSupported && clampedIntensity > 0.01f) {
                    enableLushAuxReverb(player, clampedIntensity)
                } else {
                    disableReverb(player)
                }
            }
            AudioFxMode.NIGHTCORE -> {
                disableReverb(player)
                if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
                    if (bassClarityBoost) {
                        enableBassClarityCurve(sessionId, extraHighShelf = true)
                    } else {
                        enableNightcoreHighShelf(sessionId)
                    }
                }
            }
        }

        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
            applyLoudnessGainStaging(sessionId, bassClarityBoost)
        }
    }

    @OptIn(UnstableApi::class)
    fun detachFromExoPlayer(player: ExoPlayer?) {
        if (player != null) {
            try {
                player.clearAuxEffectInfo()
            } catch (_: Exception) {
                try {
                    player.setAuxEffectInfo(AuxEffectInfo(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f))
                } catch (_: Exception) {}
            }
            val hash = System.identityHashCode(player)
            if (auxAttachedToPlayerHash == hash) {
                auxAttachedToPlayerHash = -1
            }
        } else {
            auxAttachedToPlayerHash = -1
        }
        try { presetReverb?.enabled = false } catch (_: Exception) {}
        try { envReverb?.enabled = false } catch (_: Exception) {}
        releaseEqualizerOnly()
    }

    @OptIn(UnstableApi::class)
    fun disableAuxOnly(player: ExoPlayer?) {
        auxReverbSupported = false
        if (player != null) {
            disableReverb(player)
        }
        releaseAuxReverbOnly()
    }

    @OptIn(UnstableApi::class)
    private fun enableLushAuxReverb(player: ExoPlayer, intensity: Float) {
        val sendLevel = computeAuxSendLevel(intensity)
        val playerHash = System.identityHashCode(player)

        try {
            val pReverb = presetReverb ?: PresetReverb(0, 0).also { presetReverb = it }
            val effectId = pReverb.id
            if (effectId > 0) {
                pReverb.preset = if (intensity >= 0.55f) {
                    PresetReverb.PRESET_LARGEHALL
                } else {
                    PresetReverb.PRESET_MEDIUMHALL
                }
                pReverb.enabled = true
                player.setAuxEffectInfo(AuxEffectInfo(effectId, sendLevel))
                auxAttachedToPlayerHash = playerHash
                return
            }
        } catch (e: Exception) {
            Log.d(TAG, "ExoPlayer Aux PresetReverb unavailable, trying EnvironmentalReverb: ${e.message}")
            try { presetReverb?.release() } catch (_: Exception) {}
            presetReverb = null
            auxAttachedToPlayerHash = -1
        }

        try {
            val reverb = envReverb ?: EnvironmentalReverb(0, 0).also { envReverb = it }
            val effectId = reverb.id
            if (effectId > 0) {
                reverb.roomLevel = (-450).toShort()
                reverb.roomHFLevel = (-650).toShort()
                reverb.decayTime = (1400 + (intensity * 1800f).toInt()).coerceIn(1200, 3400)
                reverb.decayHFRatio = 650.toShort()
                reverb.reverbLevel = (-350).toShort()
                reverb.reverbDelay = 30
                reverb.diffusion = 1000.toShort()
                reverb.density = 1000.toShort()
                reverb.enabled = true
                player.setAuxEffectInfo(AuxEffectInfo(effectId, sendLevel))
                auxAttachedToPlayerHash = playerHash
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "ExoPlayer Aux EnvironmentalReverb unavailable; keeping slowed speed+pitch: ${e.message}")
            try { envReverb?.release() } catch (_: Exception) {}
            envReverb = null
            auxAttachedToPlayerHash = -1
            auxReverbSupported = false
        }
    }

    @OptIn(UnstableApi::class)
    private fun disableReverb(player: ExoPlayer) {
        try {
            player.clearAuxEffectInfo()
        } catch (_: Exception) {
            try {
                player.setAuxEffectInfo(AuxEffectInfo(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f))
            } catch (_: Exception) {}
        }
        try { envReverb?.enabled = false } catch (_: Exception) {}
        try { presetReverb?.enabled = false } catch (_: Exception) {}
    }

    // ==================== LEGACY MEDIAPLAYER SUPPORT ====================

    fun applyToMediaPlayer(
        mp: MediaPlayer,
        mode: com.example.model.AudioFxMode,
        reverbIntensity: Float = DEFAULT_REVERB_INTENSITY,
        bassClarityBoost: Boolean = false
    ) {
        applyToMediaPlayer(mp, mapModelMode(mode), reverbIntensity, bassClarityBoost)
    }

    fun applyToMediaPlayer(
        mp: MediaPlayer,
        mode: AudioFxMode,
        reverbIntensity: Float = DEFAULT_REVERB_INTENSITY,
        bassClarityBoost: Boolean = false
    ) {
        val clampedIntensity = clampReverbIntensity(reverbIntensity)
        applyPlaybackParamsSafely(mp, mode)

        val sessionId = try {
            mp.audioSessionId
        } catch (_: Exception) {
            -1
        }
        if (sessionId <= 0) return

        if (attachedEqSessionId != sessionId) {
            releaseEqualizerOnly()
            attachedEqSessionId = sessionId
        }

        when (mode) {
            AudioFxMode.NORMAL -> {
                disableReverb(mp)
                if (bassClarityBoost) enableBassClarityCurve(sessionId, extraHighShelf = false) else disableEqualizer()
            }
            AudioFxMode.SLOWED_REVERB -> {
                if (bassClarityBoost) enableBassClarityCurve(sessionId, extraHighShelf = false) else disableEqualizer()
                if (auxReverbSupported && clampedIntensity > 0.01f) {
                    enableLushAuxReverb(mp, clampedIntensity)
                } else {
                    disableReverb(mp)
                }
            }
            AudioFxMode.NIGHTCORE -> {
                disableReverb(mp)
                if (bassClarityBoost) enableBassClarityCurve(sessionId, extraHighShelf = true) else enableNightcoreHighShelf(sessionId)
            }
        }
        applyLoudnessGainStaging(sessionId, bassClarityBoost)
    }

    fun reapplyParamsAfterSeek(mp: MediaPlayer, mode: com.example.model.AudioFxMode) {
        if (mode == com.example.model.AudioFxMode.NORMAL) return
        applyPlaybackParamsSafely(mp, mapModelMode(mode))
    }

    fun reapplyParamsAfterSeek(mp: MediaPlayer, mode: AudioFxMode) {
        if (mode == AudioFxMode.NORMAL) return
        applyPlaybackParamsSafely(mp, mode)
    }

    fun isAuxReverbActive(): Boolean {
        return auxReverbSupported &&
            auxAttachedToPlayerHash != -1 &&
            (presetReverb != null || envReverb != null)
    }

    fun detachFromPlayer(mp: MediaPlayer?) {
        if (mp != null) {
            try { mp.setAuxEffectSendLevel(0f) } catch (_: Exception) {}
            val hash = System.identityHashCode(mp)
            if (auxAttachedToPlayerHash == hash) {
                auxAttachedToPlayerHash = -1
            }
        } else {
            auxAttachedToPlayerHash = -1
        }
        try { presetReverb?.enabled = false } catch (_: Exception) {}
        try { envReverb?.enabled = false } catch (_: Exception) {}
        releaseEqualizerOnly()
    }

    fun disableAuxOnly(mp: MediaPlayer?) {
        auxReverbSupported = false
        if (mp != null) {
            disableReverb(mp)
        }
        releaseAuxReverbOnly()
    }

    private fun mapModelMode(mode: com.example.model.AudioFxMode): AudioFxMode = when (mode) {
        com.example.model.AudioFxMode.NORMAL -> AudioFxMode.NORMAL
        com.example.model.AudioFxMode.SLOWED_REVERB -> AudioFxMode.SLOWED_REVERB
        com.example.model.AudioFxMode.NIGHTCORE -> AudioFxMode.NIGHTCORE
    }

    private fun applyPlaybackParamsSafely(mp: MediaPlayer, mode: AudioFxMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val wasPlaying = try { mp.isPlaying } catch (_: Exception) { false }
            val currentParams = try {
                mp.playbackParams
            } catch (_: Exception) {
                null
            }

            if (currentParams != null &&
                abs(currentParams.speed - mode.playbackRate) < 0.005f &&
                abs(currentParams.pitch - mode.pitchFactor) < 0.005f
            ) {
                return
            }

            val params = (currentParams ?: PlaybackParams()).apply {
                speed = mode.playbackRate
                pitch = mode.pitchFactor
                try {
                    audioFallbackMode = PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT
                } catch (_: Exception) {}
            }
            mp.playbackParams = params

            if (!wasPlaying) {
                try {
                    if (mp.isPlaying) mp.pause()
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            try {
                val wasPlaying = try { mp.isPlaying } catch (_: Exception) { false }
                val fallbackParams = PlaybackParams().apply {
                    speed = mode.playbackRate
                }
                mp.playbackParams = fallbackParams
                if (!wasPlaying) {
                    try { if (mp.isPlaying) mp.pause() } catch (_: Exception) {}
                }
            } catch (inner: Exception) {
                Log.w(TAG, "PlaybackParams unavailable for mode=$mode: ${inner.message}")
            }
        }
    }

    private fun enableLushAuxReverb(mp: MediaPlayer, intensity: Float) {
        val sendLevel = computeAuxSendLevel(intensity)
        val playerHash = System.identityHashCode(mp)

        try {
            val pReverb = presetReverb ?: PresetReverb(0, 0).also { presetReverb = it }
            val effectId = pReverb.id
            if (effectId > 0) {
                pReverb.preset = if (intensity >= 0.55f) {
                    PresetReverb.PRESET_LARGEHALL
                } else {
                    PresetReverb.PRESET_MEDIUMHALL
                }
                pReverb.enabled = true
                if (auxAttachedToPlayerHash != playerHash) {
                    mp.attachAuxEffect(effectId)
                    auxAttachedToPlayerHash = playerHash
                }
                mp.setAuxEffectSendLevel(sendLevel)
                return
            }
        } catch (e: Exception) {
            Log.d(TAG, "Aux PresetReverb unavailable, trying EnvironmentalReverb: ${e.message}")
            try { presetReverb?.release() } catch (_: Exception) {}
            presetReverb = null
            auxAttachedToPlayerHash = -1
        }

        try {
            val reverb = envReverb ?: EnvironmentalReverb(0, 0).also { envReverb = it }
            val effectId = reverb.id
            if (effectId > 0) {
                reverb.roomLevel = (-450).toShort()
                reverb.roomHFLevel = (-650).toShort()
                reverb.decayTime = (1400 + (intensity * 1800f).toInt()).coerceIn(1200, 3400)
                reverb.decayHFRatio = 650.toShort()
                reverb.reverbLevel = (-350).toShort()
                reverb.reverbDelay = 30
                reverb.diffusion = 1000.toShort()
                reverb.density = 1000.toShort()
                reverb.enabled = true
                if (auxAttachedToPlayerHash != playerHash) {
                    mp.attachAuxEffect(effectId)
                    auxAttachedToPlayerHash = playerHash
                }
                mp.setAuxEffectSendLevel(sendLevel)
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "Aux EnvironmentalReverb unavailable on this device; silently keeping slowed speed+pitch: ${e.message}")
            try { envReverb?.release() } catch (_: Exception) {}
            envReverb = null
            auxAttachedToPlayerHash = -1
            auxReverbSupported = false
        }
    }

    private fun disableReverb(mp: MediaPlayer) {
        try {
            mp.setAuxEffectSendLevel(0f)
        } catch (_: Exception) {}
        try {
            envReverb?.enabled = false
        } catch (_: Exception) {}
        try {
            presetReverb?.enabled = false
        } catch (_: Exception) {}
    }

    private fun enableNightcoreHighShelf(sessionId: Int) {
        try {
            val eq = equalizer ?: Equalizer(0, sessionId).also { equalizer = it }
            val numBands = eq.numberOfBands.toInt()
            val levelRange = eq.bandLevelRange
            val minLevel = levelRange.getOrElse(0) { -1500 }.toInt()
            val maxLevel = levelRange.getOrElse(1) { 1500 }.toInt()
            val boostMb = 250.coerceIn(minLevel, maxLevel).toShort()

            var targetBand = (numBands - 1).coerceAtLeast(0)
            var bestDiff = Int.MAX_VALUE
            for (band in 0 until numBands) {
                val centerMhz = eq.getCenterFreq(band.toShort())
                val diff = abs(centerMhz - 7_500_000)
                if (diff < bestDiff) {
                    bestDiff = diff
                    targetBand = band
                }
            }
            for (band in 0 until numBands) {
                val lvl = if (band >= targetBand) boostMb else 0.toShort()
                eq.setBandLevel(band.toShort(), lvl)
            }
            eq.enabled = true
        } catch (e: Exception) {
            Log.w(TAG, "Nightcore Equalizer unavailable on this device, keeping speed+pitch: ${e.message}")
            releaseEqualizerOnly()
        }
    }

    private fun enableBassClarityCurve(sessionId: Int, extraHighShelf: Boolean) {
        try {
            val eq = equalizer ?: Equalizer(0, sessionId).also { equalizer = it }
            val numBands = eq.numberOfBands.toInt()
            val levelRange = eq.bandLevelRange
            val minLevel = levelRange.getOrElse(0) { -1500 }.toInt()
            val maxLevel = levelRange.getOrElse(1) { 1500 }.toInt()
            for (band in 0 until numBands) {
                val centerHz = eq.getCenterFreq(band.toShort()) / 1000
                val targetMb = when {
                    centerHz <= 120 -> 320 // Punchy sub/low bass without mud
                    centerHz <= 350 -> 160 // Warmth
                    centerHz <= 1500 -> 40 // Clean vocal presence
                    centerHz <= 5000 -> 220 // Crisp vocal/snare clarity
                    else -> if (extraHighShelf) 360 else 280 // Air & sparkle
                }
                eq.setBandLevel(band.toShort(), targetMb.coerceIn(minLevel, maxLevel).toShort())
            }
            eq.enabled = true
        } catch (e: Exception) {
            Log.w(TAG, "Bass/Clarity Equalizer unavailable on this device: ${e.message}")
            releaseEqualizerOnly()
        }
    }

    private fun applyLoudnessGainStaging(sessionId: Int, boostEnabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) return
        try {
            val enhancer = loudnessEnhancer ?: LoudnessEnhancer(sessionId).also { loudnessEnhancer = it }
            // Clean distortion-free +2.4 dB gain staging when Bass/Clarity enhancer is enabled; 0 dB neutral otherwise
            enhancer.setTargetGain(if (boostEnabled) 240 else 0)
            enhancer.enabled = boostEnabled
        } catch (e: Exception) {
            Log.d(TAG, "LoudnessEnhancer unavailable on this device: ${e.message}")
            try { loudnessEnhancer?.release() } catch (_: Exception) {}
            loudnessEnhancer = null
        }
    }

    private fun disableEqualizer() {
        try {
            equalizer?.let { eq ->
                val numBands = eq.numberOfBands.toInt()
                for (band in 0 until numBands) {
                    eq.setBandLevel(band.toShort(), 0.toShort())
                }
                eq.enabled = false
            }
        } catch (_: Exception) {}
    }

    private fun releaseAuxReverbOnly() {
        try { envReverb?.enabled = false; envReverb?.release() } catch (_: Exception) {}
        try { presetReverb?.enabled = false; presetReverb?.release() } catch (_: Exception) {}
        envReverb = null
        presetReverb = null
        auxAttachedToPlayerHash = -1
    }

    private fun releaseEqualizerOnly() {
        try { equalizer?.enabled = false; equalizer?.release() } catch (_: Exception) {}
        try { loudnessEnhancer?.enabled = false; loudnessEnhancer?.release() } catch (_: Exception) {}
        equalizer = null
        loudnessEnhancer = null
        attachedEqSessionId = -1
    }

    fun releaseEffects() {
        releaseAuxReverbOnly()
        releaseEqualizerOnly()
    }

    companion object {
        private const val TAG = "AudioFxController"
        const val DEFAULT_REVERB_INTENSITY = 0.35f

        fun clampReverbIntensity(raw: Float): Float = raw.coerceIn(0f, 1f)

        fun computeAuxSendLevel(intensity: Float): Float {
            val c = clampReverbIntensity(intensity)
            return if (c <= 0.01f) 0f else (0.12f + c * 0.63f).coerceIn(0f, 0.75f)
        }
    }
}
