package com.android.musicplayer.data.source.remote.baidu

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.android.musicplayer.domain.repository.CloudMusicRepository
import java.io.File

/** Process-wide edge cache for streamed learning videos (HLS segments and progressive dlinks). */
object VideoPlaybackCache {
    private const val CACHE_DIR = "learning_video_cache"
    private const val MAX_BYTES = 512L * 1024L * 1024L

    @Volatile
    private var instance: SimpleCache? = null

    fun get(context: Context): SimpleCache {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val appContext = context.applicationContext
            val dir = File(appContext.cacheDir, CACHE_DIR).apply { mkdirs() }
            val cache = SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                StandaloneDatabaseProvider(appContext)
            )
            instance = cache
            return cache
        }
    }
}

/**
 * Video-learning data source: play while caching.
 *
 * Network media (HLS segments/manifests fetched over HTTP and progressive baidu:// dlinks)
 * goes through Media3 CacheDataSource; local file/content URIs bypass the cache. The
 * underlying CloudPlaybackDataSourceFactory keeps dlink resolution, headers and auth retry.
 */
@OptIn(UnstableApi::class)
class VideoPlaybackDataSourceFactory(
    context: Context,
    repository: Lazy<CloudMusicRepository>
) : DataSource.Factory {
    constructor(context: Context, repository: CloudMusicRepository) : this(context, lazyOf(repository))

    private val appContext = context.applicationContext
    private val upstreamFactory = CloudPlaybackDataSourceFactory(appContext, repository)
    private val cacheFactory = CacheDataSource.Factory()
        .setCache(VideoPlaybackCache.get(appContext))
        .setUpstreamDataSourceFactory(upstreamFactory)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    override fun createDataSource(): DataSource =
        RoutingDataSource(upstreamFactory, cacheFactory)
}

@OptIn(UnstableApi::class)
private class RoutingDataSource(
    private val directFactory: DataSource.Factory,
    private val cacheFactory: DataSource.Factory
) : DataSource {

    private var delegate: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val cacheable = uri.scheme != "file" && uri.scheme != "content"
        val target = if (cacheable) {
            cacheFactory.createDataSource()
        } else {
            directFactory.createDataSource()
        }
        listeners.forEach { target.addTransferListener(it) }
        delegate = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: -1

    override fun getUri(): Uri? = delegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        delegate?.responseHeaders ?: emptyMap()

    override fun close() {
        val current = delegate
        delegate = null
        current?.close()
    }
}
