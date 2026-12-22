package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.android.musicplayer.utils.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * 百度网盘开放平台只读接口。安全封装 access_token（不进入日志/异常文本），
 * token 失效映射为 AUTH_REQUIRED，由仓库统一刷新后重试一次。
 */
interface BaiduXpanService {
    suspend fun listFolder(accessToken: String, dir: String, start: Int, limit: Int): XpanListResponse
    suspend fun fileMetas(accessToken: String, fsIds: List<Long>): List<XpanFile>
    suspend fun searchFiles(
        accessToken: String,
        key: String,
        dir: String,
        recursion: Int,
        page: Int,
        num: Int
    ): XpanListResponse

    /** Returns the M3U8 playlist text for [path] transcoded to [transcodeType] (e.g. M3U8_AUTO_720). */
    suspend fun streaming(
        accessToken: String,
        path: String,
        transcodeType: String,
        adToken: String? = null
    ): XpanStreamingResult
}

data class XpanStreamingResult(
    val playlist: String,
    val requestUrl: String,
    val errno: Int = 0,
    val adToken: String? = null,
    val adTimeSeconds: Int = 0,
    val waitSeconds: Int = 0
)

class BaiduCloudApiClient(private val httpClient: OkHttpClient) : BaiduXpanService {
    private val gson = Gson()

    override suspend fun listFolder(
        accessToken: String,
        dir: String,
        start: Int,
        limit: Int
    ): XpanListResponse = withContext(Dispatchers.IO) {
        val url = "$XPAN_FILE_ENDPOINT".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("method", "list")
            ?.addQueryParameter("access_token", accessToken)
            ?.addQueryParameter("dir", dir)
            ?.addQueryParameter("start", start.toString())
            ?.addQueryParameter("limit", limit.toString())
            ?.addQueryParameter("order", "name")
            ?.addQueryParameter("desc", "0")
            ?.build()
            ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_url")
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", PAN_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val response = execute(request)
        val body = parseJson(response, XpanListResponse::class.java)
        if (body.errno != 0) throw xpanError(body.errno)
        body
    }

    override suspend fun fileMetas(accessToken: String, fsIds: List<Long>): List<XpanFile> =
        withContext(Dispatchers.IO) {
            if (fsIds.isEmpty()) return@withContext emptyList()
            val url = "$XPAN_MULTIMEDIA_ENDPOINT".toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("method", "filemetas")
                ?.addQueryParameter("access_token", accessToken)
                ?.addQueryParameter("fsids", fsIds.joinToString(prefix = "[", postfix = "]", separator = ","))
                ?.addQueryParameter("dlink", "1")
                ?.build()
                ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_url")
            val request = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", PAN_USER_AGENT)
                .header("Accept", "application/json")
                .build()
            val response = execute(request)
            val body = parseJson(response, XpanFileMetaResponse::class.java)
            if (body.errno != 0) throw xpanError(body.errno)
            body.list.orEmpty()
        }

    override suspend fun searchFiles(
        accessToken: String,
        key: String,
        dir: String,
        recursion: Int,
        page: Int,
        num: Int
    ): XpanListResponse = withContext(Dispatchers.IO) {
        val url = "$XPAN_FILE_ENDPOINT".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("method", "search")
            ?.addQueryParameter("access_token", accessToken)
            ?.addQueryParameter("key", key)
            ?.addQueryParameter("dir", dir)
            ?.addQueryParameter("recursion", recursion.toString())
            ?.addQueryParameter("page", page.toString())
            ?.addQueryParameter("num", num.toString())
            ?.addQueryParameter("web", "0")
            ?.build()
            ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_url")
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", PAN_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val response = execute(request)
        val body = parseJson(response, XpanListResponse::class.java)
        if (body.errno != 0) throw xpanError(body.errno)
        body
    }

    override suspend fun streaming(
        accessToken: String,
        path: String,
        transcodeType: String,
        adToken: String?
    ): XpanStreamingResult = withContext(Dispatchers.IO) {
        val urlBuilder = "$XPAN_FILE_ENDPOINT".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("method", "streaming")
            ?.addQueryParameter("access_token", accessToken)
            ?.addQueryParameter("path", path)
            ?.addQueryParameter("type", transcodeType)
        if (!adToken.isNullOrBlank()) {
            urlBuilder?.addQueryParameter("adToken", adToken)
        }
        val url = urlBuilder?.build()
            ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_url")
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", STREAMING_USER_AGENT)
            .header("Accept", "*/*")
            .build()
        val response = try {
            httpClient.newCall(request).await()
        } catch (e: IOException) {
            throw CloudException(CloudFailureReason.NETWORK, cause = e)
        }
        response.use {
            val text = try {
                it.body?.string().orEmpty()
            } catch (e: IOException) {
                throw CloudException(CloudFailureReason.NETWORK, cause = e)
            }
            if (!it.isSuccessful) {
                val reason = when (it.code) {
                    401 -> CloudFailureReason.AUTH_REQUIRED
                    403 -> CloudFailureReason.PERMISSION
                    404 -> CloudFailureReason.NOT_FOUND
                    429 -> CloudFailureReason.QUOTA
                    in 500..599 -> CloudFailureReason.SERVER
                    else -> CloudFailureReason.SERVER
                }
                throw CloudException(reason, apiMessage = "http_${it.code}")
            }
            val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (trimmed.startsWith("#EXTM3U")) {
                return@withContext XpanStreamingResult(text, url.toString())
            }
            val parsed = runCatching {
                gson.fromJson(trimmed, XpanStreamingError::class.java)
            }.getOrNull()
            val errno = parsed?.errno ?: 0
            if (errno == 133) {
                return@withContext XpanStreamingResult(
                    playlist = "",
                    requestUrl = url.toString(),
                    errno = 133,
                    adToken = parsed?.adToken,
                    adTimeSeconds = parsed?.adTime ?: 0,
                    waitSeconds = parsed?.ltime ?: 0
                )
            }
            if (errno != 0) {
                val reason = when (errno) {
                    -6, 20016, 20017, 31045 -> CloudFailureReason.AUTH_REQUIRED
                    31066, -9 -> CloudFailureReason.NOT_FOUND
                    else -> CloudFailureReason.SERVER
                }
                throw CloudException(
                    reason,
                    apiErrno = errno,
                    apiMessage = "streaming_errno_$errno"
                )
            }
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_streaming_response")
        }
    }

    private suspend fun execute(request: Request): String {
        val response = try {
            httpClient.newCall(request).await()
        } catch (e: IOException) {
            throw CloudException(CloudFailureReason.NETWORK, cause = e)
        }
        response.use {
            if (!it.isSuccessful) {
                val reason = when (it.code) {
                    401 -> CloudFailureReason.AUTH_REQUIRED
                    403 -> CloudFailureReason.PERMISSION
                    404 -> CloudFailureReason.NOT_FOUND
                    429 -> CloudFailureReason.QUOTA
                    in 500..599 -> CloudFailureReason.SERVER
                    else -> CloudFailureReason.SERVER
                }
                throw CloudException(reason, apiMessage = "http_${it.code}")
            }
            return try {
                it.body?.string().orEmpty()
            } catch (e: IOException) {
                throw CloudException(CloudFailureReason.NETWORK, cause = e)
            }
        }
    }

    private fun <T : Any> parseJson(text: String, type: Class<T>): T {
        return try {
            gson.fromJson(text, type)
                ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "empty_response")
        } catch (e: JsonSyntaxException) {
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_json", cause = e)
        }
    }

    private fun xpanError(errno: Int): CloudException {
        val reason = when (errno) {
            20016, 20017, -6, 31045 -> CloudFailureReason.AUTH_REQUIRED
            20011, 20012, 20013 -> CloudFailureReason.QUOTA
            -7, 31064 -> CloudFailureReason.PERMISSION
            -9, 31066 -> CloudFailureReason.NOT_FOUND
            else -> CloudFailureReason.SERVER
        }
        return CloudException(reason, apiErrno = errno, apiMessage = "xpan_errno_$errno")
    }

    companion object {
        private const val XPAN_FILE_ENDPOINT = "https://pan.baidu.com/rest/2.0/xpan/file"
        private const val XPAN_MULTIMEDIA_ENDPOINT = "https://pan.baidu.com/rest/2.0/xpan/multimedia"
        const val PAN_USER_AGENT = "pan.baidu.com"
        const val STREAMING_USER_AGENT = "xpanvideo;meowlisten;1.2;Android;ts"
    }
}

data class XpanStreamingError(
    @SerializedName("errno") val errno: Int = 0,
    @SerializedName("adTime") val adTime: Int = 0,
    @SerializedName("adToken") val adToken: String? = null,
    @SerializedName("ltime") val ltime: Int = 0
)

data class XpanListResponse(
    @SerializedName("errno") val errno: Int = 0,
    @SerializedName("list") val list: List<XpanFile>? = null
)

data class XpanFileMetaResponse(
    @SerializedName("errno") val errno: Int = 0,
    @SerializedName("list") val list: List<XpanFile>? = null
)

data class XpanFile(
    @SerializedName("fs_id") val fsId: Long = 0L,
    @SerializedName("path") val path: String? = null,
    @SerializedName("server_filename") val fileName: String? = null,
    @SerializedName("filename") val metaFileName: String? = null,
    @SerializedName("size") val size: Long = 0L,
    @SerializedName("isdir") val isDir: Int = 0,
    @SerializedName("category") val category: Int = 0,
    @SerializedName("server_mtime") val serverMtime: Long = 0L,
    @SerializedName("dlink") val dlink: String? = null
)
