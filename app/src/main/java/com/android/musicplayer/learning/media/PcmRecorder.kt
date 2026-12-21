package com.android.musicplayer.learning.media

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Records 16 kHz / mono / 16-bit PCM into a WAV file.
 *
 * This format is accepted by the pronunciation-assessment provider and is easy to play
 * locally.  Files are kept in the app's private storage; the video itself never leaves the
 * device.
 */
class PcmRecorder {

    private val lock = Any()
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private var outputFile: File? = null
    private var outputStream: FileOutputStream? = null
    @Volatile
    private var running = false
    @Volatile
    private var lastError: Throwable? = null
    private var totalPcmBytes = 0L

    val isRecording: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start(file: File): Boolean {
        synchronized(lock) {
            if (running) return false
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                lastError = IllegalStateException("AudioRecord unavailable")
                return false
            }
            val bufferSize = maxOf(minBuffer * 2, SAMPLE_RATE / 4 * 2)
            val audioRecord = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (e: Exception) {
                lastError = e
                return false
            }
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release()
                lastError = IllegalStateException("AudioRecord not initialised")
                return false
            }
            file.parentFile?.mkdirs()
            val stream = try {
                FileOutputStream(file)
            } catch (e: Exception) {
                audioRecord.release()
                lastError = e
                return false
            }
            stream.write(wavHeader(0))
            outputStream = stream
            outputFile = file
            record = audioRecord
            totalPcmBytes = 0L
            lastError = null
            running = true
            try {
                audioRecord.startRecording()
            } catch (e: Exception) {
                lastError = e
                running = false
                cleanup()
                return false
            }
            worker = thread(name = "meow-pcm-recorder", isDaemon = true) {
                pump(audioRecord, stream)
            }
            return true
        }
    }

    fun stop(): File? {
        val file: File?
        synchronized(lock) {
            if (!running) {
                cleanup()
                return outputFile?.takeIf { it.length() > WAV_HEADER_SIZE }
            }
            running = false
            runCatching { record?.stop() }
            file = outputFile
        }
        worker?.join(1200)
        synchronized(lock) {
            cleanup()
            val result = file?.takeIf { it.length() > WAV_HEADER_SIZE && lastError == null }
            if (result != null) {
                runCatching { patchHeader(result, totalPcmBytes) }
            }
            return if (lastError == null) result else null
        }
    }

    fun release() {
        synchronized(lock) {
            running = false
            runCatching { record?.stop() }
        }
        worker?.join(600)
        synchronized(lock) { cleanup() }
    }

    val errorMessage: String? get() = lastError?.message

    private fun pump(audioRecord: AudioRecord, stream: FileOutputStream) {
        val buffer = ByteArray(4096)
        try {
            while (running) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                if (read > 0) {
                    stream.write(buffer, 0, read)
                    synchronized(lock) {
                        totalPcmBytes += read
                        if (totalPcmBytes > MAX_BYTES) {
                            lastError = IllegalStateException("recording too long")
                            running = false
                            break
                        }
                    }
                } else if (read < 0) {
                    lastError = IllegalStateException("recording read failed ($read)")
                    running = false
                    break
                }
            }
        } catch (e: Exception) {
            lastError = e
            running = false
        } finally {
            runCatching { stream.flush() }
            runCatching { stream.close() }
        }
    }

    private fun cleanup() {
        runCatching { record?.release() }
        record = null
        runCatching { outputStream?.close() }
        outputStream = null
        worker = null
    }

    private fun patchHeader(file: File, dataBytes: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(4)
            raf.writeInt(littleEndianInt((36 + dataBytes).toInt()))
            raf.seek(40)
            raf.writeInt(littleEndianInt(dataBytes.toInt()))
        }
    }

    private fun wavHeader(dataBytes: Long): ByteArray {
        val header = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36 + dataBytes).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(1) // mono
        header.putInt(SAMPLE_RATE)
        header.putInt(SAMPLE_RATE * 2)
        header.putShort(2) // block align
        header.putShort(16) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes.toInt())
        return header.array()
    }

    private fun littleEndianInt(value: Int): Int = Integer.reverseBytes(value)

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WAV_HEADER_SIZE = 44
        const val MAX_BYTES = 60L * 1024L * 1024L // one hour of 16 kHz mono PCM
    }
}
