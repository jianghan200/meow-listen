package com.android.musicplayer.learning.account

import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.utils.await
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException

/**
 * Client for the app's own learning endpoints on the existing token-broker Worker.
 * The base URL is the same Worker that hosts the Baidu token broker; the learning
 * routes do not depend on any Baidu configuration.
 */
class LearningApiClient(
    private val httpClient: OkHttpClient,
    rawBaseUrl: String,
    private val allowCleartext: Boolean = false
) {
    private val gson = Gson()
    private val baseUrl = rawBaseUrl.trim().trimEnd('/')

    val isConfigured: Boolean
        get() {
            val parsed = baseUrl.toHttpUrlOrNull() ?: return false
            return parsed.scheme == "https" || (allowCleartext && parsed.scheme == "http")
        }

    private fun requireBase(): String {
        if (!isConfigured) throw LearningApiException("not_configured", 0)
        return baseUrl
    }

    private fun jsonPost(path: String, body: String, token: String? = null): Request =
        Request.Builder()
            .url(requireBase() + path)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .header("Accept", "application/json")
            .build()

    private fun getRequest(path: String, token: String? = null): Request =
        Request.Builder()
            .url(requireBase() + path)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .header("Accept", "application/json")
            .build()

    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        consentVersion: String?
    ): AuthResponse = execute(
        jsonPost(
            "/v1/learning/auth/register",
            gson.toJson(RegisterRequest(email, password, displayName, consentVersion))
        ),
        AuthResponse::class.java
    )

    suspend fun login(email: String, password: String): AuthResponse = execute(
        jsonPost(
            "/v1/learning/auth/login",
            gson.toJson(LoginRequest(email, password))
        ),
        AuthResponse::class.java
    )

    suspend fun logout(token: String) {
        executeEmpty(
            Request.Builder()
                .url(requireBase() + "/v1/learning/auth/logout")
                .post(EMPTY_BODY)
                .header("Authorization", "Bearer $token")
                .build()
        )
    }

    suspend fun me(token: String): MeResponse =
        execute(getRequest("/v1/learning/me", token), MeResponse::class.java)

    suspend fun deleteMe(token: String) {
        executeEmpty(
            Request.Builder()
                .url(requireBase() + "/v1/learning/me")
                .delete()
                .header("Authorization", "Bearer $token")
                .build()
        )
    }

    suspend fun redeemMembership(token: String, code: String): Membership =
        execute(
            jsonPost(
                "/v1/learning/membership/redeem",
                gson.toJson(RedeemRequest(code)),
                token
            ),
            MembershipResponse::class.java
        ).membership

    suspend fun syncGet(token: String): SyncGetResponse =
        execute(getRequest("/v1/learning/sync", token), SyncGetResponse::class.java)

    suspend fun syncPut(token: String, baseRevision: Long, snapshot: SyncSnapshot): SyncPutResponse {
        val request = Request.Builder()
            .url(requireBase() + "/v1/learning/sync")
            .put(gson.toJson(SyncPutRequest(baseRevision, snapshot)).toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        val response = call(request)
        response.use {
            if (it.isSuccessful) {
                return parseBody(it, SyncPutResponse::class.java)
            }
            if (it.code == 409) {
                val body = runCatching {
                    gson.fromJson(it.body?.string().orEmpty(), ConflictBody::class.java)
                }.getOrNull()
                throw LearningSyncConflictException(
                    revision = body?.revision ?: 0L,
                    updatedAt = body?.updatedAt,
                    data = body?.data
                )
            }
            throw parseError(it)
        }
    }

    suspend fun transcribe(token: String, audio: File, language: String = "en"): List<SubtitleCue> {
        if (audio.length() > MAX_ASR_AUDIO_BYTES) {
            throw LearningApiException("payload_too_large", 413)
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "audio",
                "clip.m4a",
                audio.asRequestBody("audio/mp4".toMediaType())
            )
            .addFormDataPart("language", language)
            .build()
        val response = execute(
            Request.Builder()
                .url(requireBase() + "/v1/learning/ai/transcribe")
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build(),
            TranscribeResponse::class.java
        )
        return response.cues
    }

    suspend fun wordCoach(token: String, word: String, sentence: String?): WordCoachContent =
        execute(
            jsonPost(
                "/v1/learning/ai/word",
                gson.toJson(WordRequest(word, sentence)),
                token
            ),
            WordCoachContent::class.java
        )

    suspend fun assessPronunciation(
        token: String,
        audio: File,
        referenceText: String
    ): PronunciationResult {
        if (audio.length() > MAX_PRONUNCIATION_AUDIO_BYTES) {
            throw LearningApiException("payload_too_large", 413)
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "audio",
                "recording.wav",
                audio.asRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("referenceText", referenceText)
            .build()
        return execute(
            Request.Builder()
                .url(requireBase() + "/v1/learning/ai/pronunciation")
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build(),
            PronunciationResult::class.java
        )
    }

    suspend fun createPairCode(token: String): PairCodeInfo =
        execute(
            Request.Builder()
                .url(requireBase() + "/v1/learning/integration/pair-code")
                .post(EMPTY_BODY)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build(),
            PairCodeInfo::class.java
        )

    suspend fun gameStatus(token: String): GameLinkStatus =
        execute(
            getRequest("/v1/learning/integration/status", token),
            GameLinkStatus::class.java
        )

    suspend fun emitRewards(token: String, events: List<RewardEventPayload>): Int =
        execute(
            jsonPost(
                "/v1/learning/rewards/emit",
                gson.toJson(RewardEventsRequest(events)),
                token
            ),
            AcceptedResponse::class.java
        ).accepted

    private suspend fun call(request: Request): okhttp3.Response {
        return try {
            httpClient.newCall(request).await()
        } catch (e: IOException) {
            throw LearningTransportException(e)
        }
    }

    private suspend fun <T> execute(request: Request, type: Class<T>): T {
        val response = call(request)
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw parseError(it)
                parseBody(it, type)
            }
        }
    }

    private suspend fun executeEmpty(request: Request) {
        val response = call(request)
        withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw parseError(it)
            }
        }
    }

    private fun <T> parseBody(response: okhttp3.Response, type: Class<T>): T {
        val text = try {
            response.body?.string().orEmpty()
        } catch (e: IOException) {
            throw LearningTransportException(e)
        }
        return try {
            gson.fromJson(text, type) ?: throw LearningApiException("invalid_response", response.code)
        } catch (e: JsonSyntaxException) {
            throw LearningApiException("invalid_response", response.code)
        }
    }

    private fun parseError(response: okhttp3.Response): Exception {
        val text = runCatching { response.body?.string() }.getOrNull().orEmpty()
        val code = runCatching { gson.fromJson(text, ErrorBody::class.java)?.error }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "http_${response.code}"
        return LearningApiException(code, response.code)
    }

    private data class RegisterRequest(
        val email: String,
        val password: String,
        val displayName: String,
        val consentVersion: String?
    )

    private data class LoginRequest(val email: String, val password: String)

    private data class RedeemRequest(val code: String)

    private data class SyncPutRequest(val baseRevision: Long, val data: SyncSnapshot)

    private data class ConflictBody(
        val error: String? = null,
        val revision: Long = 0L,
        val updatedAt: Long? = null,
        val data: SyncPayload? = null
    )

    private data class WordRequest(val word: String, val sentence: String?)

    private data class RewardEventsRequest(val events: List<RewardEventPayload>)

    private data class TranscribeResponse(val cues: List<SubtitleCue> = emptyList())

    private data class AcceptedResponse(val accepted: Int = 0)

    private data class ErrorBody(val error: String? = null)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_BODY = "".toRequestBody(null)
        const val MAX_ASR_AUDIO_BYTES = 25L * 1024L * 1024L
        const val MAX_PRONUNCIATION_AUDIO_BYTES = 5L * 1024L * 1024L
    }
}
