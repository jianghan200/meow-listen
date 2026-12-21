package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.utils.await
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class BackendSessionLaunch(
    @SerializedName("sessionId") val sessionId: String,
    @SerializedName("authorizeUrl") val authorizeUrl: String
)

data class BackendProfile(
    @SerializedName("name") val name: String? = null,
    @SerializedName("avatarUrl") val avatarUrl: String? = null
)

data class BackendTokenPayload(
    @SerializedName("sessionId") val sessionId: String = "",
    @SerializedName("accessToken") val accessToken: String,
    @SerializedName("expiresAt") val expiresAt: Long,
    @SerializedName("scope") val scope: String? = null,
    @SerializedName("authorizedPaths") val authorizedPaths: List<String>? = null,
    @SerializedName("profile") val profile: BackendProfile? = null
)

class BackendApiException(
    val errorCode: String,
    val httpStatus: Int
) : Exception("$errorCode ($httpStatus)")

/** Token Broker 的最小接口；拆分出来是为了让账号状态机可以在 JVM 上做完整单元测试。 */
interface BaiduBackendGateway {
    val isConfigured: Boolean
    suspend fun createSession(secretHash: String): BackendSessionLaunch
    suspend fun fetchToken(sessionId: String, sessionSecret: String): BackendTokenPayload
    suspend fun refreshToken(sessionId: String, sessionSecret: String): BackendTokenPayload
    suspend fun deleteSession(sessionId: String, sessionSecret: String)
}

/**
 * 与自建 Token Broker 通信。客户端只拿到短期 access_token；AppKey、SecretKey 和
 * Baidu refresh_token 都留在服务端。接口错误用 [BackendApiException] 区分，便于上层映射 UI。
 */
class BaiduBackendClient(
    private val httpClient: OkHttpClient,
    rawBaseUrl: String,
    private val allowCleartext: Boolean = false
) : BaiduBackendGateway {
    private val gson = Gson()
    private val baseUrl = rawBaseUrl.trim().trimEnd('/')

    override val isConfigured: Boolean
        get() {
            val parsed = baseUrl.toHttpUrlOrNull() ?: return false
            return parsed.scheme == "https" || (allowCleartext && parsed.scheme == "http")
        }

    private fun requireBase(): String {
        if (!isConfigured) throw BackendApiException("not_configured", 0)
        return baseUrl
    }

    override suspend fun createSession(secretHash: String): BackendSessionLaunch {
        val body = gson.toJson(CreateSessionRequest(secretHash))
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("${requireBase()}/v1/sessions")
            .post(body)
            .header("Accept", "application/json")
            .build()
        return executeJson(request)
    }

    override suspend fun fetchToken(sessionId: String, sessionSecret: String): BackendTokenPayload =
        tokenRequest("${requireBase()}/v1/sessions/${sessionId}/token", sessionSecret)

    override suspend fun refreshToken(sessionId: String, sessionSecret: String): BackendTokenPayload =
        tokenRequest("${requireBase()}/v1/sessions/${sessionId}/refresh", sessionSecret)

    override suspend fun deleteSession(sessionId: String, sessionSecret: String) {
        val request = Request.Builder()
            .url("${requireBase()}/v1/sessions/${sessionId}")
            .delete()
            .header("X-Meow-Session-Secret", sessionSecret)
            .header("Accept", "application/json")
            .build()
        val response = try {
            httpClient.newCall(request).await()
        } catch (e: IOException) {
            throw BackendTransportException(e)
        }
        withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful && it.code != 404) throw parseError(it)
            }
        }
    }

    private suspend fun tokenRequest(url: String, sessionSecret: String): BackendTokenPayload {
        val request = Request.Builder()
            .url(url)
            .post(EMPTY_BODY)
            .header("X-Meow-Session-Secret", sessionSecret)
            .header("Accept", "application/json")
            .build()
        return executeJson(request)
    }

    private suspend inline fun <reified T : Any> executeJson(request: Request): T {
        val response = try {
            httpClient.newCall(request).await()
        } catch (e: IOException) {
            throw BackendTransportException(e)
        }
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw parseError(it)
                val text = try {
                    it.body?.string().orEmpty()
                } catch (e: IOException) {
                    throw BackendTransportException(e)
                }
                try {
                    gson.fromJson(text, T::class.java)
                        ?: throw BackendApiException("invalid_response", it.code)
                } catch (e: JsonSyntaxException) {
                    throw BackendApiException("invalid_response", it.code)
                }
            }
        }
    }

    private fun parseError(response: okhttp3.Response): Exception {
        val text = runCatching { response.body?.string() }.getOrNull().orEmpty()
        val error = runCatching {
            gson.fromJson(text, ErrorBody::class.java)?.error
        }.getOrNull() ?: "http_${response.code}"
        return BackendApiException(error, response.code)
    }

    private data class CreateSessionRequest(
        @SerializedName("secretHash") val secretHash: String
    )

    private data class ErrorBody(
        @SerializedName("error") val error: String? = null
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_BODY = "".toRequestBody(null)
        private const val CONNECT_TIMEOUT_SECONDS = 15L
        private const val READ_TIMEOUT_SECONDS = 30L
        private const val WRITE_TIMEOUT_SECONDS = 15L

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/** 网络错误与后端业务错误分开，刷新时前者保留登录态、后者可以决定重新授权。 */
class BackendTransportException(cause: Throwable) : IOException(cause)
