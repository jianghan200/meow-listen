package com.android.musicplayer.data.source.remote.baidu

import android.content.Context
import androidx.annotation.StringRes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.common.util.UnstableApi
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.utils.userMessage
import com.android.player.exo.PlaybackMessageException
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * 为播放器提供百度网盘数据源，同时保留本地文件、content URI 的默认行为。
 * 只在 ExoPlayer 的加载线程上解析 dlink；每个 HTTP 请求都携带 pan.baidu.com UA。
 * 遇 401/403 会强制刷新一次 dlink 并重试当前 Range 请求，与播放位置无关。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class CloudPlaybackDataSourceFactory(
    context: Context,
    private val repository: Lazy<CloudMusicRepository>
) : DataSource.Factory {
    constructor(context: Context, repository: CloudMusicRepository) : this(context, lazyOf(repository))

    private val appContext = context.applicationContext
    private val delegateFactory: DataSource.Factory = DefaultDataSource.Factory(
        appContext,
        DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
    )

    override fun createDataSource(): DataSource = RetryingCloudDataSource(
        delegateFactory = delegateFactory,
        resolve = ::resolveSpec,
        userMessage = ::mapFailureToMessage
    )

    private fun resolveSpec(dataSpec: DataSpec, forceRefresh: Boolean): DataSpec {
        if (dataSpec.uri.scheme != Song.CLOUD_URI_SCHEME ||
            dataSpec.uri.host != Song.CLOUD_URI_HOST
        ) {
            // HLS segment URLs returned by Baidu's streaming API are plain HTTPS URLs;
            // attach the same pan.baidu.com identity headers used by dlink requests.
            if (dataSpec.uri.scheme == "http" || dataSpec.uri.scheme == "https") {
                val headers = dataSpec.httpRequestHeaders + mapOf(
                    "User-Agent" to BaiduCloudApiClient.STREAMING_USER_AGENT,
                    "Accept-Encoding" to "identity"
                )
                return dataSpec.buildUpon()
                    .setHttpRequestHeaders(headers)
                    .build()
            }
            return dataSpec
        }
        val fsId = dataSpec.uri.pathSegments.lastOrNull()?.toLongOrNull()
        val remotePath = dataSpec.uri.getQueryParameter(QUERY_PATH).orEmpty()
        if (fsId == null || remotePath.isBlank()) {
            throw PlaybackMessageException(appContext.getString(R.string.cloud_error_permission))
        }
        val url = try {
            runBlocking { repository.value.resolveStreamUrl(fsId, remotePath, forceRefresh) }
        } catch (e: CloudException) {
            throw PlaybackMessageException(e.userMessage(appContext), e)
        } catch (e: IOException) {
            throw PlaybackMessageException(appContext.getString(R.string.cloud_error_network), e)
        }
        val headers = dataSpec.httpRequestHeaders + mapOf(
            "User-Agent" to BaiduCloudApiClient.PAN_USER_AGENT,
            "Accept-Encoding" to "identity"
        )
        return dataSpec.buildUpon()
            .setUri(url)
            .setHttpRequestHeaders(headers)
            .build()
    }

    private fun mapFailureToMessage(error: IOException): String = when (error) {
        is PlaybackMessageException -> error.userMessage
        is HttpDataSource.InvalidResponseCodeException -> when (error.responseCode) {
            401, 403 -> appContext.getString(R.string.cloud_error_stream_expired)
            404, 410 -> appContext.getString(R.string.cloud_error_not_found)
            429 -> appContext.getString(R.string.cloud_error_quota)
            in 500..599 -> appContext.getString(R.string.cloud_error_server)
            else -> appContext.getString(R.string.cloud_error_unknown)
        }
        else -> appContext.getString(R.string.cloud_error_network)
    }

    companion object {
        private const val QUERY_PATH = "path"
    }
}

/**
 * 轻量 DataSource 包装：对云盘 DataSpec 在 HTTP 401/403 时强制刷新 dlink 一次。
 * 重试会新建底层 DataSource 并重放原始 DataSpec（包含 ExoPlayer 计算好的 Range 位置）。
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class RetryingCloudDataSource(
    private val delegateFactory: DataSource.Factory,
    private val resolve: (DataSpec, Boolean) -> DataSpec,
    private val userMessage: (IOException) -> String
) : DataSource {

    private var delegate: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        val isCloud = dataSpec.uri.scheme == Song.CLOUD_URI_SCHEME
        val first = createDelegate()
        try {
            return first.open(resolve(dataSpec, false))
        } catch (e: IOException) {
            // 文件/本地错误和解析错误不重试；只处理云盘 dlink 的鉴权/过期。
            if (!isCloud || !isRetryableCloudResponse(e)) throw wrapIfCloud(isCloud, e)
            runCatching { first.close() }
            val second = createDelegate()
            return try {
                second.open(resolve(dataSpec, true))
            } catch (retryError: IOException) {
                throw wrapIfCloud(isCloud, retryError)
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return delegate?.read(buffer, offset, length) ?: -1
    }

    override fun getUri(): android.net.Uri? = delegate?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        delegate?.responseHeaders ?: emptyMap()

    override fun close() {
        delegate?.close()
        delegate = null
    }

    private fun createDelegate(): DataSource {
        val newDelegate = delegateFactory.createDataSource()
        listeners.forEach { newDelegate.addTransferListener(it) }
        delegate = newDelegate
        return newDelegate
    }

    private fun isRetryableCloudResponse(error: IOException): Boolean {
        val response = error as? HttpDataSource.InvalidResponseCodeException ?: return false
        return response.responseCode == 401 || response.responseCode == 403
    }

    private fun wrapIfCloud(isCloud: Boolean, error: IOException): IOException {
        if (!isCloud || error is PlaybackMessageException) return error
        return PlaybackMessageException(userMessage(error), error)
    }
}
