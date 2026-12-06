package com.example.util

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Zero-loss audio container remuxer built on Android's native MediaExtractor + MediaMuxer.
 *
 * Converts fragmented MP4 (HLS #EXT-X-MAP / DASH `moof` segments), raw ADTS AAC, MPEG-TS AAC,
 * or progressive video+audio MP4 (`itag=18`) into a clean, single-`moov`, 100% seekable `.m4a`
 * file with an intact sample seek table (`stts`/`stsz`/`stco`) and accurate duration metadata.
 *
 * No transcoding occurs — encoded audio frames are copied bit-for-bit in ~200-400ms.
 */
object AudioContainerRemuxer {

    private const val TAG = "AudioContainerRemuxer"
    private const val MIN_REMUXED_BYTES = 15_000L

    /**
     * Inspects the file header/boxes to see if it contains fragmented MP4 (`moof`),
     * MPEG-TS (`0x47`), raw ADTS AAC, or a video track that should be stripped to pure `.m4a`.
     */
    fun needsSeekableM4aRemux(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < MIN_REMUXED_BYTES) return false
        return try {
            val probeLen = minOf(file.length(), 64 * 1024L).toInt()
            val buf = ByteArray(probeLen)
            val read = file.inputStream().use { it.read(buf) }
            if (read < 16) return false

            // 1. MPEG-TS sync byte 0x47 at 0 and 188
            if (read >= 377 &&
                (buf[0].toInt() and 0xFF) == 0x47 &&
                (buf[188].toInt() and 0xFF) == 0x47
            ) {
                return true
            }

            // 2. Raw ADTS AAC frame sync (0xFF 0xF0/0xF1/0xF8/0xF9 -> layer bits == 00)
            val b0 = buf[0].toInt() and 0xFF
            val b1 = buf[1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xF6) == 0xF0) {
                return true
            }

            // 3. Fragmented MP4 (`moof` box) or progressive video MP4 (`ftyp` + `vide` handler / `avc1`/`vp09`)
            val ascii = String(buf, 0, read, Charsets.ISO_8859_1)
            val isMp4 = read >= 8 &&
                buf[4] == 'f'.code.toByte() &&
                buf[5] == 't'.code.toByte() &&
                buf[6] == 'y'.code.toByte() &&
                buf[7] == 'p'.code.toByte()

            if (isMp4 && (ascii.contains("moof") || ascii.contains("vide") || ascii.contains("avc1"))) {
                return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Remuxes the audio track of [sourceFile] into a clean seekable `.m4a` at [destM4aFile].
     * Returns true ONLY if [destM4aFile] was produced cleanly, is >= 15KB, and has valid audio frames.
     */
    fun remuxAudioToSeekableM4a(sourceFile: File, destM4aFile: File): Boolean {
        if (!sourceFile.exists() || sourceFile.length() < MIN_REMUXED_BYTES) return false

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        return try {
            FileInputStream(sourceFile).use { fis ->
                extractor.setDataSource(fis.fd)
            }

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                return false
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
            // MediaMuxer MUXER_OUTPUT_MPEG_4 supports AAC (mp4a-latm) reliably across all Android API 24+ devices
            if (!mime.contains("mp4a") && !mime.contains("aac")) {
                return false
            }

            destM4aFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (destM4aFile.exists()) destM4aFile.delete()

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(destM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrackIndex = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val maxBufSize = runCatching {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            }.getOrDefault(256 * 1024).coerceIn(64 * 1024, 1024 * 1024)
            val buffer = ByteBuffer.allocate(maxBufSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var sampleCount = 0
            var lastPtsUs = -1L

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                // Guard strictly monotonic PTS for MediaMuxer stability
                val monotonicPtsUs = if (lastPtsUs >= 0L && sampleTimeUs <= lastPtsUs) {
                    lastPtsUs + 1L
                } else {
                    sampleTimeUs
                }
                lastPtsUs = monotonicPtsUs

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = monotonicPtsUs
                @Suppress("DEPRECATION")
                bufferInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }

                muxer.writeSampleData(muxTrackIndex, buffer, bufferInfo)
                sampleCount++
                extractor.advance()
            }

            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null

            val ok = sampleCount >= 20 &&
                destM4aFile.exists() &&
                destM4aFile.length() >= MIN_REMUXED_BYTES
            if (!ok && destM4aFile.exists()) {
                destM4aFile.delete()
            } else if (ok) {
                Log.d(TAG, "Remuxed seekable M4A cleanly ($sampleCount frames, ${destM4aFile.length() / 1024} KB)")
            }
            ok
        } catch (e: Exception) {
            Log.w(TAG, "Remux to seekable M4A skipped (${e.message})")
            if (destM4aFile.exists()) destM4aFile.delete()
            false
        } finally {
            try {
                if (muxerStarted) muxer?.stop()
            } catch (_: Exception) {}
            try {
                muxer?.release()
            } catch (_: Exception) {}
            try {
                extractor.release()
            } catch (_: Exception) {}
        }
    }
}
