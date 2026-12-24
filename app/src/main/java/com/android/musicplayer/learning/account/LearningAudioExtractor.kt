package com.android.musicplayer.learning.account

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

class LearningAudioException(val code: String) : Exception(code)

/**
 * Copies only the compressed audio track of the user's local video into an M4A.
 * The video track is never copied and never uploaded.
 */
object LearningAudioExtractor {

    suspend fun extractToM4a(
        context: Context,
        source: Uri,
        destination: File,
        maxBytes: Long
    ): Unit = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            try {
                if (source.scheme == "file") {
                    extractor.setDataSource(source.path ?: throw LearningAudioException("source_unreadable"))
                } else {
                    extractor.setDataSource(context, source, null)
                }
            } catch (e: Exception) {
                throw LearningAudioException("source_unreadable")
            }
            var audioTrack = -1
            var format: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    format = candidate
                    break
                }
            }
            if (audioTrack < 0 || format == null) {
                throw LearningAudioException("no_audio_track")
            }
            extractor.selectTrack(audioTrack)
            val output = try {
                MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } catch (e: Exception) {
                throw LearningAudioException("unsupported_audio_format")
            }
            muxer = output
            val outputTrack = try {
                output.addTrack(format)
            } catch (e: Exception) {
                throw LearningAudioException("unsupported_audio_format")
            }
            output.start()
            muxerStarted = true

            val maxInput = runCatching {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            }.getOrDefault(0)
            val bufferSize = maxOf(maxInput, 1 shl 20).coerceAtMost(4 shl 20)
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            var total = 0L
            var samples = 0
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs < 0) break
                total += size
                if (total > maxBytes) throw LearningAudioException("payload_too_large")
                val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                info.set(0, size, timeUs, flags)
                output.writeSampleData(outputTrack, buffer, info)
                samples += 1
                if (!extractor.advance()) break
            }
            if (samples == 0) throw LearningAudioException("no_audio_track")
        } catch (e: LearningAudioException) {
            destination.delete()
            throw e
        } catch (e: Exception) {
            destination.delete()
            throw LearningAudioException("audio_extraction_failed")
        } finally {
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            runCatching { extractor.release() }
        }
        if (!destination.exists() || destination.length() <= 0L) {
            destination.delete()
            throw LearningAudioException("audio_extraction_failed")
        }
        if (destination.length() > maxBytes) {
            destination.delete()
            throw LearningAudioException("payload_too_large")
        }
    }
}
