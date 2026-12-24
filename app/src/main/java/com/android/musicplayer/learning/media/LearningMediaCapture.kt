package com.android.musicplayer.learning.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.RequiresApi
import androidx.media3.ui.PlayerView
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.remote.baidu.BaiduCloudApiClient
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.WordContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class WordContextDraft(
    val frameTempPath: String? = null,
    val videoUri: String? = null,
    val positionMs: Long? = null,
    val startMs: Long? = null,
    val endMs: Long? = null
)

data class SavedWordContext(
    val imagePath: String? = null,
    val audioPath: String? = null
)

/**
 * Captures the small media snapshots used by video learning:
 * - poster thumbnails for lessons that do not have one yet;
 * - the video frame at the moment a word is collected (PixelCopy first, then retriever);
 * - a short local audio clip of the sentence (compressed M4A copy, WAV decode fallback).
 *
 * Everything is written inside the app's private files/cache directories and is never
 * uploaded. Media failures are non-fatal: callers still save the word itself.
 */
class LearningMediaCapture(
    context: Context,
    private val cloudRepository: CloudMusicRepository,
    private val wordbookRepository: WordbookRepository
) {
    private val appContext = context.applicationContext
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun ensureLessonThumbnail(lesson: LessonSummary): String? {
        val existing = lesson.thumbnailPath
        if (!existing.isNullOrBlank() && File(existing).isFile) return existing
        return withContext(Dispatchers.IO) {
            val timeMs = if (lesson.videoDurationMs > 0L) {
                minOf(lesson.videoDurationMs / 4, 3_000L)
            } else {
                0L
            }
            val bitmap = extractFrameBitmap(lesson.videoUri, timeMs, exact = false)
                ?: return@withContext null
            val dir = File(appContext.filesDir, "learning_thumbs").apply { mkdirs() }
            val file = File(dir, "thumb_${lesson.id}_${System.currentTimeMillis()}.jpg")
            if (saveBitmap(bitmap, file, 82)) file.absolutePath else null
        }
    }

    suspend fun captureLessonThumbnailFromPlayer(
        playerView: PlayerView?,
        lessonId: String
    ): String? {
        val bitmap = captureSurfaceFrame(playerView) ?: return null
        return withContext(Dispatchers.IO) {
            val dir = File(appContext.filesDir, "learning_thumbs").apply { mkdirs() }
            val file = File(dir, "thumb_${lessonId}_${System.currentTimeMillis()}.jpg")
            if (saveBitmap(bitmap, file, 82)) file.absolutePath else null
        }
    }

    /**
     * Captures a frame for a word lookup. Uses the already-rendered video surface when
     * possible so even remote Netdisk videos capture instantly, then falls back to a
     * metadata-retriever frame. The file lives in cache until the word is actually added.
     */
    suspend fun captureWordFrame(
        playerView: PlayerView?,
        videoUri: String?,
        positionMs: Long
    ): String? {
        val surfaceFrame = captureSurfaceFrame(playerView)
        val bitmap = surfaceFrame ?: if (videoUri != null) {
            withContext(Dispatchers.IO) { extractFrameBitmap(videoUri, positionMs, exact = true) }
        } else {
            null
        }
        if (bitmap == null) return null
        return withContext(Dispatchers.IO) {
            val dir = File(appContext.cacheDir, "word_context_tmp").apply { mkdirs() }
            val file = File(dir, "frame_${UUID.randomUUID()}.jpg")
            if (saveBitmap(bitmap, file, 82)) file.absolutePath else null
        }
    }

    /** Fast path used when adding a word: only copies the already-captured temp frame. */
    suspend fun persistWordFrame(draft: WordContextDraft): String? = withContext(Dispatchers.IO) {
        val temp = draft.frameTempPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            ?: return@withContext null
        val dir = File(appContext.filesDir, "learning_word_context").apply { mkdirs() }
        val target = File(dir, "frame_${UUID.randomUUID()}.jpg")
        val copied = runCatching {
            temp.copyTo(target, overwrite = true)
            if (target.isFile && target.length() > 0L) {
                temp.delete()
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (copied) target.absolutePath else null
    }

    /**
     * Extracts the slower context media (remote frame/audio clip) off the UI path. The
     * word is already saved before this runs; once finished the local paths are attached
     * to the wordbook row and reported to [onUpdate] on the main thread.
     */
    fun extractWordContextAsync(
        word: String,
        draft: WordContextDraft,
        needImage: Boolean,
        needAudio: Boolean,
        onUpdate: ((SavedWordContext) -> Unit)? = null
    ) {
        if (!needImage && !needAudio) return
        backgroundScope.launch {
            val dir = File(appContext.filesDir, "learning_word_context").apply { mkdirs() }
            val id = UUID.randomUUID().toString()
            val image = if (needImage) {
                runCatching { persistFrame(draft, dir, id) }.getOrNull()
            } else null
            val audio = if (needAudio) {
                runCatching { persistAudio(draft, dir, id) }.getOrNull()
            } else null
            if (image != null || audio != null) {
                runCatching { wordbookRepository.updateWordContextMedia(word, image, audio) }
            }
            withContext(Dispatchers.Main) {
                onUpdate?.invoke(SavedWordContext(imagePath = image, audioPath = audio))
            }
        }
    }

    suspend fun saveWordContext(draft: WordContextDraft): SavedWordContext =
        withContext(Dispatchers.IO) {
            val dir = File(appContext.filesDir, "learning_word_context").apply { mkdirs() }
            val id = UUID.randomUUID().toString()
            val imagePath = persistFrame(draft, dir, id)
            val audioPath = persistAudio(draft, dir, id)
            SavedWordContext(imagePath = imagePath, audioPath = audioPath)
        }

    private suspend fun persistFrame(
        draft: WordContextDraft,
        dir: File,
        id: String
    ): String? {
        val temp = draft.frameTempPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        if (temp != null) {
            val target = File(dir, "frame_$id.jpg")
            val copied = runCatching {
                temp.copyTo(target, overwrite = true)
                if (target.isFile && target.length() > 0L) {
                    temp.delete()
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (copied) return target.absolutePath
        }
        val videoUri = draft.videoUri ?: return null
        val bitmap = extractFrameBitmap(
            videoUri = videoUri,
            positionMs = draft.positionMs ?: draft.startMs ?: 0L,
            exact = true
        ) ?: return null
        val target = File(dir, "frame_$id.jpg")
        return if (saveBitmap(bitmap, target, 82)) target.absolutePath else null
    }

    private suspend fun persistAudio(
        draft: WordContextDraft,
        dir: File,
        id: String
    ): String? {
        val videoUri = draft.videoUri ?: return null
        val startMs = draft.startMs ?: return null
        val endMs = draft.endMs ?: return null
        if (endMs <= startMs) return null
        val startUs = startMs.coerceAtLeast(0L) * 1_000L
        val endUs = minOf(endMs, startMs + MAX_CLIP_MS) * 1_000L
        val source = try {
            resolveSource(videoUri)
        } catch (_: Exception) {
            return null
        }
        val m4a = File(dir, "clip_$id.m4a")
        if (runCatching { extractAudioToM4a(source, startUs, endUs, m4a) }.getOrDefault(false)) {
            return m4a.absolutePath
        }
        runCatching { m4a.delete() }
        val wav = File(dir, "clip_$id.wav")
        return if (runCatching { extractAudioToWav(source, startUs, endUs, wav) }.getOrDefault(false)) {
            wav.absolutePath
        } else {
            runCatching { wav.delete() }
            null
        }
    }

    private suspend fun captureSurfaceFrame(playerView: PlayerView?): Bitmap? {
        if (playerView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val surfaceView = playerView.videoSurfaceView as? SurfaceView ?: return null
        if (surfaceView.width <= 0 || surfaceView.height <= 0) return null
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                try {
                    PixelCopyApi24.request(surfaceView) { bitmap ->
                        if (bitmap != null && cont.isActive) {
                            cont.resume(bitmap)
                        } else {
                            bitmap?.recycle()
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private suspend fun extractFrameBitmap(
        videoUri: String,
        positionMs: Long,
        exact: Boolean
    ): Bitmap? {
        val source = try {
            resolveSource(videoUri)
        } catch (_: Exception) {
            return null
        }
        return withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                if (source.url != null) {
                    retriever.setDataSource(
                        source.url,
                        mapOf("User-Agent" to BaiduCloudApiClient.PAN_USER_AGENT)
                    )
                } else if (source.uri?.scheme == "file") {
                    retriever.setDataSource(source.uri.path)
                } else {
                    retriever.setDataSource(appContext, source.uri!!)
                }
                val timeUs = positionMs.coerceAtLeast(0L) * 1_000L
                val option = if (exact) {
                    MediaMetadataRetriever.OPTION_CLOSEST
                } else {
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                }
                val frame = retriever.getFrameAtTime(timeUs, option)
                    ?: retriever.getFrameAtTime(0L, option)
                    ?: return@withContext null
                val maxWidth = 720
                if (frame.width > maxWidth) {
                    val height = (frame.height * (maxWidth.toFloat() / frame.width))
                        .roundToInt()
                        .coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(frame, maxWidth, height, true)
                    if (scaled !== frame) frame.recycle()
                    scaled
                } else {
                    frame
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    private fun saveBitmap(bitmap: Bitmap, file: File, quality: Int): Boolean {
        return try {
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (file.length() > 0L) {
                runCatching { bitmap.recycle() }
                true
            } else {
                file.delete()
                false
            }
        } catch (_: Exception) {
            runCatching { file.delete() }
            false
        }
    }

    private suspend fun resolveSource(videoUri: String): VideoSource {
        val uri = Uri.parse(videoUri)
        if (uri.scheme == Song.CLOUD_URI_SCHEME && uri.host == Song.CLOUD_URI_HOST) {
            val fsId = uri.pathSegments.lastOrNull()?.toLongOrNull()
                ?: throw IOException("missing fsId")
            val remotePath = uri.getQueryParameter("path").orEmpty()
            if (remotePath.isBlank()) throw IOException("missing remote path")
            val url = cloudRepository.resolveStreamUrl(fsId, remotePath)
            return VideoSource(url = url)
        }
        return VideoSource(uri = uri)
    }

    private fun openExtractor(source: VideoSource): ExtractorHandle? {
        val extractor = MediaExtractor()
        var dataSource: CloudRangeMediaDataSource? = null
        return try {
            val url = source.url
            if (url != null) {
                val size = discoverRemoteSize(url)
                if (size <= 0L) throw IOException("unknown remote size")
                val ds = CloudRangeMediaDataSource(url, size, httpClient)
                dataSource = ds
                extractor.setDataSource(ds)
            } else if (source.uri?.scheme == "file") {
                extractor.setDataSource(source.uri!!.path!!)
            } else {
                extractor.setDataSource(appContext, source.uri!!, null)
            }
            ExtractorHandle(extractor, dataSource)
        } catch (_: Exception) {
            runCatching { extractor.release() }
            runCatching { dataSource?.close() }
            null
        }
    }

    private fun discoverRemoteSize(url: String): Long {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BaiduCloudApiClient.PAN_USER_AGENT)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-0")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val contentRange = response.header("Content-Range")
            val total = contentRange?.substringAfterLast('/')?.toLongOrNull()
            if (total != null && total > 0L) return total
            val length = response.body?.contentLength() ?: -1L
            if (length > 0L) return length
        }
        throw IOException("remote size unavailable")
    }

    private fun findAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) return index to format
        }
        return null
    }

    private fun extractAudioToM4a(
        source: VideoSource,
        startUs: Long,
        endUs: Long,
        destination: File
    ): Boolean {
        val handle = openExtractor(source) ?: return false
        val extractor = handle.extractor
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val (trackIndex, format) = findAudioTrack(extractor) ?: return false
            extractor.selectTrack(trackIndex)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outputTrack = muxer.addTrack(format)
            muxer.start()
            started = true
            val maxInput = runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }
                .getOrDefault(0)
            val bufferSize = maxOf(maxInput, 1 shl 20).coerceAtMost(4 shl 20)
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            var baseUs = -1L
            var written = 0
            var guard = 0
            while (guard++ < 10_000) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) break
                if (sampleTimeUs > endUs + 50_000L) break
                if (sampleTimeUs >= startUs - 5_000L) {
                    if (baseUs < 0L) baseUs = sampleTimeUs
                    val flags = if (
                        extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    ) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, (sampleTimeUs - baseUs).coerceAtLeast(0L), flags)
                    muxer.writeSampleData(outputTrack, buffer, info)
                    written++
                    if (destination.length() > MAX_CLIP_BYTES) {
                        throw IOException("clip too large")
                    }
                }
                if (!extractor.advance()) break
            }
            if (written == 0) return false
            return destination.isFile && destination.length() > 0L
        } catch (_: Exception) {
            runCatching { destination.delete() }
            return false
        } finally {
            if (muxer != null) {
                if (started) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            handle.close()
        }
    }

    private fun extractAudioToWav(
        source: VideoSource,
        startUs: Long,
        endUs: Long,
        destination: File
    ): Boolean {
        val handle = openExtractor(source) ?: return false
        val extractor = handle.extractor
        var decoder: MediaCodec? = null
        try {
            val (trackIndex, format) = findAudioTrack(extractor) ?: return false
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.isEmpty()) return false
            extractor.selectTrack(trackIndex)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()
            val pcm = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sampleRate = 44_100
            var channels = 1
            var guard = 0
            while (!outputDone && guard++ < 3_000) {
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(5_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                        if (inputBuffer == null) {
                            inputDone = true
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                        } else {
                            inputBuffer.clear()
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val sampleTimeUs = extractor.sampleTime
                                if (sampleTimeUs < 0L || sampleTimeUs > endUs + 250_000L) {
                                    decoder.queueInputBuffer(
                                        inputIndex,
                                        0,
                                        0,
                                        0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    inputDone = true
                                } else {
                                    decoder.queueInputBuffer(inputIndex, 0, size, sampleTimeUs, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }
                }
                val outputIndex = decoder.dequeueOutputBuffer(info, 5_000)
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outputFormat = decoder.outputFormat
                    sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        .coerceAtLeast(8_000)
                    channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        .coerceAtLeast(1)
                } else if (outputIndex >= 0) {
                    val outputBuffer = decoder.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && info.size > 0) {
                        val chunk = ByteArray(info.size)
                        outputBuffer.position(info.offset)
                        outputBuffer.limit(info.offset + info.size)
                        outputBuffer.get(chunk)
                        val bytesPerFrame = channels * 2
                        val chunkStartUs = info.presentationTimeUs
                        val chunkDurationUs =
                            chunk.size.toLong() * 1_000_000L / (sampleRate.toLong() * bytesPerFrame)
                        val fromUs = maxOf(chunkStartUs, startUs)
                        val toUs = minOf(chunkStartUs + chunkDurationUs, endUs)
                        if (toUs > fromUs) {
                            val skipRaw = ((fromUs - chunkStartUs) * sampleRate / 1_000_000L *
                                bytesPerFrame).toInt().coerceIn(0, chunk.size)
                            val skip = skipRaw - (skipRaw % bytesPerFrame)
                            val takeRaw = ((toUs - fromUs) * sampleRate / 1_000_000L *
                                bytesPerFrame).toInt().coerceAtLeast(0)
                            val take = takeRaw - (takeRaw % bytesPerFrame)
                            val length = minOf(take, chunk.size - skip).coerceAtLeast(0)
                            if (length > 0) pcm.write(chunk, skip, length)
                        }
                    }
                    decoder.releaseOutputBuffer(outputIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }
            if (pcm.size() == 0) return false
            writeWav(destination, pcm.toByteArray(), sampleRate, channels)
            return destination.isFile && destination.length() > 0L
        } catch (_: Exception) {
            runCatching { destination.delete() }
            return false
        } finally {
            if (decoder != null) {
                runCatching { decoder.stop() }
                runCatching { decoder.release() }
            }
            handle.close()
        }
    }

    private fun writeWav(destination: File, pcm: ByteArray, sampleRate: Int, channels: Int) {
        val dataSize = pcm.size
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        FileOutputStream(destination).use { out ->
            out.write(header.array())
            out.write(pcm)
        }
    }

    private data class VideoSource(val uri: Uri? = null, val url: String? = null)

    private class ExtractorHandle(
        val extractor: MediaExtractor,
        private val dataSource: MediaDataSource?
    ) {
        fun close() {
            runCatching { extractor.release() }
            runCatching { dataSource?.close() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private object PixelCopyApi24 {
        fun request(surfaceView: SurfaceView, onReady: (Bitmap?) -> Unit) {
            val width = surfaceView.width
            val height = surfaceView.height
            if (width <= 0 || height <= 0) {
                onReady(null)
                return
            }
            val scale = min(1f, 720f / width)
            val targetWidth = max(1, (width * scale).roundToInt())
            val targetHeight = max(1, (height * scale).roundToInt())
            val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            try {
                android.view.PixelCopy.request(
                    surfaceView,
                    bitmap,
                    { result ->
                        if (result == android.view.PixelCopy.SUCCESS) onReady(bitmap)
                        else {
                            bitmap.recycle()
                            onReady(null)
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            } catch (_: Exception) {
                bitmap.recycle()
                onReady(null)
            }
        }
    }

    private class CloudRangeMediaDataSource(
        url: String,
        private val totalSize: Long,
        private val client: OkHttpClient
    ) : MediaDataSource() {

        private val requestUrl = url
        private val lock = Any()
        private val cache = object : LinkedHashMap<Long, ByteArray>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
                size > MAX_CACHED_BLOCKS
        }

        override fun getSize(): Long = totalSize

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (position < 0L || offset < 0 || length < 0) return -1
            if (length == 0) return 0
            if (position >= totalSize) return -1
            var pos = position
            var copied = 0
            var remaining = minOf(length.toLong(), totalSize - position).toInt()
            while (remaining > 0) {
                val blockStart = (pos / BLOCK_SIZE) * BLOCK_SIZE
                val block = loadBlock(blockStart) ?: return if (copied > 0) copied else -1
                val inBlock = (pos - blockStart).toInt()
                if (inBlock >= block.size) return if (copied > 0) copied else -1
                val take = minOf(remaining, block.size - inBlock)
                System.arraycopy(block, inBlock, buffer, offset + copied, take)
                copied += take
                pos += take
                remaining -= take
            }
            return copied
        }

        private fun loadBlock(blockStart: Long): ByteArray? {
            synchronized(lock) {
                cache[blockStart]?.let { return it }
            }
            val blockEnd = minOf(blockStart + BLOCK_SIZE - 1L, totalSize - 1L)
            val request = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", BaiduCloudApiClient.PAN_USER_AGENT)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=$blockStart-$blockEnd")
                .build()
            val expectedBytes = (blockEnd - blockStart + 1L).toInt()
            val bytes = try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return null
                    if (blockStart > 0L && response.code != 206) return null
                    val input = response.body?.byteStream() ?: return null
                    // Never consume more than one cached block, even if a server ignores Range
                    // and replies 200 with the whole file.
                    val out = ByteArray(expectedBytes)
                    var total = 0
                    while (total < expectedBytes) {
                        val read = input.read(out, total, expectedBytes - total)
                        if (read < 0) break
                        total += read
                    }
                    if (total <= 0) return null
                    if (total == out.size) out else out.copyOf(total)
                }
            } catch (_: Exception) {
                return null
            }
            if (bytes.isEmpty()) return null
            synchronized(lock) {
                cache[blockStart] = bytes
            }
            return bytes
        }

        override fun close() {
            synchronized(lock) { cache.clear() }
        }

        companion object {
            private const val BLOCK_SIZE = 1024L * 1024L
            private const val MAX_CACHED_BLOCKS = 4
        }
    }

    companion object {
        private const val MAX_CLIP_MS = 30_000L
        private const val MAX_CLIP_BYTES = 12L * 1024L * 1024L
    }
}
