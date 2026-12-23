package com.android.player.exo

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import java.io.IOException

/** App 层在启动时注入一个可选的 DataSource.Factory（例如用于云盘流式播放）。 */
fun interface PlaybackDataSourceProvider {
    fun createDataSourceFactory(context: Context): DataSource.Factory
}

/**
 * 播放内核与 app 之间的最小扩展点。player 模块不依赖任何云盘实现；本地播放时 provider 为 null，
 * ExoPlayer 使用 Media3 默认配置。
 */
object PlaybackEnvironment {
    @Volatile
    var dataSourceProvider: PlaybackDataSourceProvider? = null

    /** Optional video-learning provider; includes the edge playback cache. */
    @Volatile
    var videoDataSourceProvider: PlaybackDataSourceProvider? = null

    /**
     * App 层注入的播放限制检查（家长设置的使用时间限制）。
     * 返回非空字符串表示必须拦截播放，并作为用户提示展示。
     */
    @Volatile
    var usageGate: PlaybackUsageGate? = null
}

/** 播放内核与 App 使用时间策略之间的最小扩展点，避免 player 模块依赖 App 设置。 */
interface PlaybackUsageGate {
    /** 每次播放进度更新时调用，deltaMillis 为本次新增的有效播放时长。 */
    fun onListeningProgress(deltaMillis: Long, mediaItem: MediaItem?): String?

    /** 开始/恢复播放前检查当前是否允许播放。 */
    fun checkListeningStart(mediaItem: MediaItem?): String? = null
}

/**
 * 数据源可以把用户可理解的中文错误原因放进这个异常。播放器 UI 会优先展示它，
 * 避免把 HTTP 错误码或内部异常文本直接抛给普通用户。
 */
class PlaybackMessageException(
    val userMessage: String,
    cause: Throwable? = null
) : IOException(userMessage, cause)

/** 沿 cause 链查找数据源提供的用户提示；不包含任何 URL、token 或请求头。 */
fun Throwable.findPlaybackUserMessage(): String? {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 12) {
        if (current is PlaybackMessageException) return current.userMessage
        current = current.cause
        depth++
    }
    return null
}
