package com.android.musicplayer.data.model

/** 云盘功能里对用户有意义的错误分类；UI 负责把分类映射为中文文案。 */
enum class CloudFailureReason {
    NOT_CONFIGURED,
    NOT_CONNECTED,
    AUTH_REQUIRED,
    AUTH_DENIED,
    NETWORK,
    QUOTA,
    PERMISSION,
    NOT_FOUND,
    SERVER,
    STORAGE_FULL,
    INCOMPLETE,
    BACKGROUND_LIMIT,
    UNKNOWN
}

/** 只携带用户可理解的失败分类和可选诊断信息，绝不携带 token、dlink 或 SecretKey。 */
class CloudException(
    val reason: CloudFailureReason,
    val apiErrno: Int? = null,
    val apiMessage: String? = null,
    cause: Throwable? = null
) : Exception(apiMessage ?: reason.name, cause)

data class CloudProfile(
    val name: String? = null,
    val avatarUrl: String? = null
)

/** 云盘目录项。根目录列表既可能是真实目录，也可能是用户授权的多个起始目录。 */
data class CloudFolder(
    val name: String,
    val path: String,
    val fsId: Long? = null
)

data class CloudAudio(
    val fsId: Long,
    val fileName: String,
    val path: String,
    val title: String,
    val sizeBytes: Long,
    val mimeType: String,
    val formatLabel: String,
    val modifiedAtSeconds: Long
)

data class CloudDirectoryPage(
    val folders: List<CloudFolder>,
    val tracks: List<CloudAudio>,
    val hasMore: Boolean,
    val nextStart: Int
)

data class CloudSearchResult(
    val folders: List<CloudFolder>,
    val tracks: List<CloudAudio>,
    val hasMore: Boolean
)

/**
 * Any non-directory file returned by the authorized Netdisk scope.
 *
 * Music browsing filters these to playable audio; video learning uses the same
 * listing to offer videos and sidecar subtitles without adding another token or
 * OAuth flow.
 */
data class CloudFile(
    val fsId: Long,
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    val category: Int,
    val modifiedAtSeconds: Long
)

data class CloudFilePage(
    val folders: List<CloudFolder>,
    val files: List<CloudFile>,
    val hasMore: Boolean,
    val nextStart: Int
)

data class CloudHlsPlaylist(
    val content: String,
    val requestUrl: String
)

enum class CloudDownloadState {
    QUEUED,
    DOWNLOADING,
    WAITING,
    PAUSED,
    FAILED,
    COMPLETED
}

/** 即使状态为 FAILED，只要 errorReason 为空也视为可重试的一般失败。 */
class CloudDownloadConverters {
    @androidx.room.TypeConverter
    fun stateToString(state: CloudDownloadState?): String? = state?.name

    @androidx.room.TypeConverter
    fun stringToState(value: String?): CloudDownloadState? =
        value?.let { runCatching { CloudDownloadState.valueOf(it) }.getOrNull() }

    @androidx.room.TypeConverter
    fun reasonToString(reason: CloudFailureReason?): String? = reason?.name

    @androidx.room.TypeConverter
    fun stringToReason(value: String?): CloudFailureReason? =
        value?.let { runCatching { CloudFailureReason.valueOf(it) }.getOrNull() }
}

/**
 * 网盘连接状态。只有 [Connected] 才能调用在线接口；[Disconnected] 和 [Authorizing]
 * 的失败原因来自上一次连接尝试，便于界面直接展示可行动的错误。
 */
sealed interface CloudAccountState {
    data object Unconfigured : CloudAccountState
    data class Disconnected(val failure: CloudFailureReason? = null) : CloudAccountState
    data class Authorizing(
        val authorizeUrl: String,
        val failure: CloudFailureReason? = null
    ) : CloudAccountState
    data class Connected(
        val scope: String,
        val authorizedPaths: List<String>,
        val profile: CloudProfile? = null
    ) : CloudAccountState
}
