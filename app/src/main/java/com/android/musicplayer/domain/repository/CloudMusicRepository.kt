package com.android.musicplayer.domain.repository

import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudSearchResult
import com.android.musicplayer.data.model.CloudFilePage
import com.android.musicplayer.data.model.CloudHlsPlaylist

/**
 * 只读的云端音乐能力。路径授权校验、token 刷新和 dlink 过期处理都对表现层透明。
 * 失败统一抛 CloudException；其中可能触发重新连接授权的原因由 UI 映射为文案。
 */
interface CloudMusicRepository {
    suspend fun listFolder(path: String, start: Int, limit: Int): CloudDirectoryPage

    /** 用户主动下载当前文件夹时使用；内部逐页拉取，不会一次性返回海量结果。 */
    suspend fun listAllTracksInFolder(path: String): List<CloudAudio>

    /** 递归列出文件夹及子文件夹中的全部音频，用于“下载整个目录”前统计文件数与大小。 */
    suspend fun listAllTracksRecursive(path: String): List<CloudAudio>

    /**
     * 在指定目录下搜索（recursion=1 时包含子文件夹）。
     * foldersOnly=true 时只返回文件夹，便于快速跳转深层目录。
     */
    suspend fun search(
        key: String,
        dir: String,
        recursive: Boolean,
        foldersOnly: Boolean
    ): CloudSearchResult

    /**
     * Lists every file in an authorized folder (not only audio). Used by the
     * video-learning import picker, which filters videos/subtitles at the UI
     * layer but must keep the same authorization checks as music browsing.
     */
    suspend fun listFiles(path: String, start: Int, limit: Int): CloudFilePage

    /**
     * Downloads a small file (for example SRT/VTT subtitles) from the signed
     * dlink while enforcing the same authorized-path and token rules as
     * playback. Re-resolves the dlink once on HTTP 401/403.
     */
    suspend fun readFileBytes(fsId: Long, remotePath: String, maxBytes: Long): ByteArray

    /**
     * 返回可交给 ExoPlayer 或离线下载器的短期 URL。remotePath 会先通过授权目录校验；
     * URL 只在内存中缓存并随账号切换失效，forceRefresh 用于 HTTP 401/403 时强制重新获取 dlink。
     */
    suspend fun resolveStreamUrl(
        fsId: Long,
        remotePath: String,
        forceRefresh: Boolean = false
    ): String

    /**
     * Fetches Baidu Netdisk's HLS playlist for one transcode quality
     * (M3U8_AUTO_144/480/720/1080). Polls briefly while transcoding is incomplete
     * so callers get a seekable VOD playlist with an ENDLIST whenever possible.
     */
    suspend fun resolveHlsPlaylist(
        fsId: Long,
        remotePath: String,
        transcodeType: String,
        forceRefresh: Boolean = false
    ): CloudHlsPlaylist
}
