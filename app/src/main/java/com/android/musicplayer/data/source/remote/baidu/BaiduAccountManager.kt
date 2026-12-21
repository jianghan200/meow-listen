package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.CloudProfile
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 管理本机与 Token Broker 之间的匿名会话。
 *
 * - 设备生成 256-bit session secret，仅将其 SHA-256 发给服务端；请求 token 时在 HTTPS Header 中出示原始 secret。
 * - access_token 用 Keystore 加密保存；refresh_token 永不进入 App。
 * - 所有刷新都经过单飞互斥锁，服务端还会用刷新锁防止 Baidu 一次性 refresh_token 被并发消费。
 */
class BaiduAccountManager(
    private val backend: BaiduBackendGateway,
    private val secureStore: SecureSecretStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val gson = Gson()
    private val refreshMutex = Mutex()

    @Volatile
    private var recordCache: SessionRecord? = readRecordFromDisk()

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<CloudAccountState> = _state.asStateFlow()

    val isConfigured: Boolean
        get() = backend.isConfigured

    /** 换账号或退出登录后，进程内任何按 session 缓存的播放直链都必须失效。 */
    fun currentSessionId(): String? = recordCache?.takeIf { it.stage == STAGE_CONNECTED }?.sessionId

    /** 登录按钮点击：创建匿名会话并拿到百度授权 URL；持久化在打开浏览器之前完成。 */
    suspend fun beginLogin(): String = refreshMutex.withLock {
        beginLoginLocked()
    }

    private suspend fun beginLoginLocked(): String {
        if (!backend.isConfigured) throw CloudException(CloudFailureReason.NOT_CONFIGURED)
        val secret = generateSecret()
        val secretHash = sha256Base64Url(secret)
        val launch = try {
            backend.createSession(secretHash)
        } catch (e: BackendTransportException) {
            throw CloudException(CloudFailureReason.NETWORK, cause = e)
        } catch (e: BackendApiException) {
            throw CloudException(
                if (e.errorCode == "not_configured") CloudFailureReason.NOT_CONFIGURED else CloudFailureReason.SERVER,
                apiMessage = e.errorCode,
                cause = e
            )
        }
        val record = SessionRecord(
            sessionId = launch.sessionId,
            secret = secret,
            authorizeUrl = launch.authorizeUrl,
            stage = STAGE_PENDING
        )
        if (!persistRecord(record)) {
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "secure_store_failed")
        }
        recordCache = record
        _state.value = CloudAccountState.Authorizing(launch.authorizeUrl)
        return launch.authorizeUrl
    }

    /**
     * 从浏览器深链返回。成功时向 Broker 取回 access_token；失败时清理本次待授权会话。
     * 任何原因都不把 token 放进深链。
     */
    suspend fun onOAuthResult(status: String?, reason: String?) {
        if (!backend.isConfigured) return
        var sessionToDelete: SessionRecord? = null
        refreshMutex.withLock {
            if (status == "success") {
                val pending = recordCache?.takeIf { it.stage == STAGE_PENDING } ?: return
                fetchPendingTokenLocked(pending)
            } else {
                val current = recordCache
                if (current != null && current.stage == STAGE_PENDING) {
                    clearRecordLocked()
                    _state.value = CloudAccountState.Disconnected(mapOAuthReason(reason))
                    // 用户拒绝或回调失败时，顺手清理服务端匿名会话，避免长期留存无用记录。
                    sessionToDelete = current
                } else if (_state.value !is CloudAccountState.Connected) {
                    _state.value = CloudAccountState.Disconnected(mapOAuthReason(reason))
                }
            }
        }
        sessionToDelete?.let { session ->
            runCatching { backend.deleteSession(session.sessionId, session.secret) }
        }
    }

    /**
     * 用户从浏览器返回或 App 被重新拉起时调用。若授权回调的深链丢失，这里可以凭已保存的
     * 会话补取 token，而无需用户重复授权。
     */
    suspend fun reconcilePending() {
        refreshMutex.withLock {
            if (!backend.isConfigured) return
            val pending = recordCache?.takeIf { it.stage == STAGE_PENDING } ?: return
            fetchPendingTokenLocked(pending)
        }
    }

    suspend fun cancelAuthorization() {
        val pending = refreshMutex.withLock {
            val current = recordCache
            if (current != null && current.stage == STAGE_PENDING) {
                clearRecordLocked()
                _state.value = CloudAccountState.Disconnected()
                current
            } else {
                null
            }
        } ?: return
        // 本地立即回到未登录；服务端匿名会话尽力清理，不阻塞用户操作。
        runCatching { backend.deleteSession(pending.sessionId, pending.secret) }
    }

    /**
     * 在线接口唯一获取 token 的入口。token 到期前 10 分钟主动刷新；刷新失败但旧 token 尚未过期时
     * 继续使用旧 token，直到下一次真正失效或重新授权。
     */
    suspend fun requireAccessToken(forceRefresh: Boolean = false): String {
        refreshMutex.withLock {
            val record = recordCache ?: run {
                markDisconnectedLocked(CloudFailureReason.NOT_CONNECTED)
                throw CloudException(CloudFailureReason.NOT_CONNECTED)
            }
            if (record.stage != STAGE_CONNECTED) {
                throw CloudException(CloudFailureReason.NOT_CONNECTED)
            }
            val now = clock()
            val cachedToken = record.accessToken
            val tokenFresh = cachedToken != null &&
                now < record.accessExpiresAt - ACCESS_REFRESH_MARGIN_MS
            if (!forceRefresh && tokenFresh) return cachedToken!!

            return try {
                refreshTokenLocked(record)
            } catch (e: CloudException) {
                val stillValid = cachedToken != null && now < record.accessExpiresAt
                if (!forceRefresh && stillValid &&
                    (e.reason == CloudFailureReason.NETWORK || e.reason == CloudFailureReason.SERVER)
                ) {
                    cachedToken
                } else {
                    throw e
                }
            }
        }
    }

    /** 在线接口返回鉴权错误且刷新后仍失败时，让界面回到需要重新连接的状态。 */
    suspend fun markAuthRequired() {
        refreshMutex.withLock {
            clearRecordLocked()
            _state.value = CloudAccountState.Disconnected(CloudFailureReason.AUTH_REQUIRED)
        }
    }

    /** 仅用于调试/异常排查，不包含任何凭据。 */
    fun currentState(): CloudAccountState = _state.value

    /**
     * 本地立即清理登录态，服务端会话删除尽力而为。离线下载文件不在这里删除。
     * 本地状态更新在 refreshMutex 内完成，保证在途刷新不会在登出后又写回 Connected。
     */
    suspend fun logout() {
        val record = refreshMutex.withLock {
            val current = recordCache
            clearRecordLocked()
            _state.value = CloudAccountState.Disconnected()
            current
        }
        record?.let { session ->
            runCatching { backend.deleteSession(session.sessionId, session.secret) }
        }
    }

    private suspend fun fetchPendingTokenLocked(pending: SessionRecord) {
        if (!backend.isConfigured) {
            _state.value = CloudAccountState.Unconfigured
            return
        }
        try {
            val payload = backend.fetchToken(pending.sessionId, pending.secret)
            connectLocked(pending, payload)
        } catch (e: BackendTransportException) {
            _state.value = CloudAccountState.Authorizing(pending.authorizeUrl, CloudFailureReason.NETWORK)
        } catch (e: BackendApiException) {
            when (e.errorCode) {
                "authorization_pending" -> {
                    // 用户在授权页还未点确认；保持等待，等回调或下次回到 App。
                    _state.value = CloudAccountState.Authorizing(pending.authorizeUrl)
                }
                "session_unauthorized", "reauth_required" -> {
                    clearRecordLocked()
                    _state.value = CloudAccountState.Disconnected(CloudFailureReason.AUTH_REQUIRED)
                }
                else -> {
                    _state.value = CloudAccountState.Authorizing(pending.authorizeUrl, CloudFailureReason.SERVER)
                }
            }
        } catch (e: CloudException) {
            // 服务端已授权但本机无法安全保存等情形：不要留下半连接状态。
            clearRecordLocked()
            _state.value = CloudAccountState.Disconnected(e.reason)
        }
    }

    private suspend fun refreshTokenLocked(record: SessionRecord): String {
        if (!backend.isConfigured) throw CloudException(CloudFailureReason.NOT_CONFIGURED)
        var attempt = 0
        while (true) {
            attempt++
            try {
                val payload = backend.refreshToken(record.sessionId, record.secret)
                val updated = connectLocked(record, payload)
                return updated.accessToken
                    ?: throw CloudException(CloudFailureReason.SERVER, apiMessage = "empty_access_token")
            } catch (e: BackendTransportException) {
                throw CloudException(CloudFailureReason.NETWORK, cause = e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackendApiException) {
                when (e.errorCode) {
                    "refresh_in_progress" -> {
                        if (attempt <= 3) {
                            delay(1_500L)
                            continue
                        }
                        throw CloudException(CloudFailureReason.SERVER, apiMessage = e.errorCode, cause = e)
                    }
                    "session_unauthorized", "reauth_required", "authorization_pending" -> {
                        clearRecordLocked()
                        _state.value = CloudAccountState.Disconnected(CloudFailureReason.AUTH_REQUIRED)
                        throw CloudException(CloudFailureReason.AUTH_REQUIRED, apiMessage = e.errorCode, cause = e)
                    }
                    else -> throw CloudException(CloudFailureReason.SERVER, apiMessage = e.errorCode, cause = e)
                }
            }
        }
    }

    private suspend fun connectLocked(previous: SessionRecord, payload: BackendTokenPayload): SessionRecord {
        if (payload.accessToken.isBlank() || payload.expiresAt <= 0L) {
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "invalid_token_payload")
        }
        val profile = payload.profile?.let { p ->
            CloudProfile(name = p.name?.takeIf { it.isNotBlank() }, avatarUrl = p.avatarUrl?.takeIf { it.isNotBlank() })
        }
        val updated = previous.copy(
            stage = STAGE_CONNECTED,
            accessToken = payload.accessToken,
            accessExpiresAt = payload.expiresAt,
            scope = payload.scope.orEmpty(),
            authorizedPaths = payload.authorizedPaths.orEmpty(),
            profile = profile
        )
        if (!persistRecord(updated)) {
            // 如果服务端已经完成登录但本机无法安全保存，保留内存态会让重启后丢登录信息；
            // 失败已经通过异常反馈给调用方，并退出到未登录。
            throw CloudException(CloudFailureReason.SERVER, apiMessage = "secure_store_failed")
        }
        recordCache = updated
        _state.value = CloudAccountState.Connected(
            scope = updated.scope,
            authorizedPaths = updated.authorizedPaths,
            profile = updated.profile
        )
        return updated
    }

    private fun markDisconnectedLocked(reason: CloudFailureReason) {
        clearRecordLocked()
        _state.value = CloudAccountState.Disconnected(reason)
    }

    private fun clearRecordLocked() {
        recordCache = null
        secureStore.remove(KEY_SESSION)
    }

    private fun initialState(): CloudAccountState {
        if (!backend.isConfigured) return CloudAccountState.Unconfigured
        val record = recordCache ?: return CloudAccountState.Disconnected()
        return when (record.stage) {
            STAGE_CONNECTED -> CloudAccountState.Connected(
                scope = record.scope,
                authorizedPaths = record.authorizedPaths,
                profile = record.profile
            )
            else -> CloudAccountState.Authorizing(record.authorizeUrl)
        }
    }

    private fun readRecordFromDisk(): SessionRecord? {
        val raw = secureStore.getString(KEY_SESSION) ?: return null
        return try {
            gson.fromJson(raw, SessionRecord::class.java)?.takeIf {
                it.sessionId.isNotBlank() && it.secret.isNotBlank() && it.authorizeUrl.isNotBlank() &&
                    (it.stage == STAGE_PENDING || it.stage == STAGE_CONNECTED)
            }
        } catch (e: JsonSyntaxException) {
            null
        }
    }

    private fun persistRecord(record: SessionRecord): Boolean =
        secureStore.putString(KEY_SESSION, gson.toJson(record))

    private data class SessionRecord(
        @SerializedName("sessionId") val sessionId: String,
        @SerializedName("secret") val secret: String,
        @SerializedName("authorizeUrl") val authorizeUrl: String,
        @SerializedName("stage") val stage: String,
        @SerializedName("accessToken") val accessToken: String? = null,
        @SerializedName("accessExpiresAt") val accessExpiresAt: Long = 0L,
        @SerializedName("scope") val scope: String = "",
        @SerializedName("authorizedPaths") val authorizedPaths: List<String> = emptyList(),
        @SerializedName("profile") val profile: CloudProfile? = null
    )

    companion object {
        private const val KEY_SESSION = "baidu_session_v1"
        private const val STAGE_PENDING = "pending"
        private const val STAGE_CONNECTED = "connected"
        private const val ACCESS_REFRESH_MARGIN_MS = 10 * 60 * 1000L

        private fun generateSecret(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return base64UrlNoPadding(bytes)
        }

        fun sha256Base64Url(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return base64UrlNoPadding(digest)
        }

        /**
         * 自实现无填充 base64url：minSdk 23 尚不支持 java.util.Base64（API 26 才有），
         * 也避免为了 43 个字符引入 Android Base64，使账号状态机可在纯 JVM 测试中运行。
         */
        private fun base64UrlNoPadding(bytes: ByteArray): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
            val out = StringBuilder((bytes.size * 4 + 2) / 3)
            var i = 0
            while (i + 2 < bytes.size) {
                val n = ((bytes[i].toInt() and 0xFF) shl 16) or
                    ((bytes[i + 1].toInt() and 0xFF) shl 8) or
                    (bytes[i + 2].toInt() and 0xFF)
                out.append(alphabet[(n ushr 18) and 0x3F])
                out.append(alphabet[(n ushr 12) and 0x3F])
                out.append(alphabet[(n ushr 6) and 0x3F])
                out.append(alphabet[n and 0x3F])
                i += 3
            }
            when (bytes.size - i) {
                1 -> {
                    val n = (bytes[i].toInt() and 0xFF) shl 16
                    out.append(alphabet[(n ushr 18) and 0x3F])
                    out.append(alphabet[(n ushr 12) and 0x3F])
                }
                2 -> {
                    val n = ((bytes[i].toInt() and 0xFF) shl 16) or
                        ((bytes[i + 1].toInt() and 0xFF) shl 8)
                    out.append(alphabet[(n ushr 18) and 0x3F])
                    out.append(alphabet[(n ushr 12) and 0x3F])
                    out.append(alphabet[(n ushr 6) and 0x3F])
                }
            }
            return out.toString()
        }

        private fun mapOAuthReason(reason: String?): CloudFailureReason = when (reason) {
            "access_denied" -> CloudFailureReason.AUTH_DENIED
            "network" -> CloudFailureReason.NETWORK
            "exchange_failed", "invalid_state", "server_error" -> CloudFailureReason.SERVER
            else -> CloudFailureReason.AUTH_REQUIRED
        }
    }
}
