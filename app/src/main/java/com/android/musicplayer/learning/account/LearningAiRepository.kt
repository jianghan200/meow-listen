package com.android.musicplayer.learning.account

import android.content.Context
import android.net.Uri
import com.android.musicplayer.learning.model.SubtitleCue
import java.io.File
import java.util.UUID

/**
 * Membership- and consent-gated AI operations.
 *
 * The server is still authoritative (every AI call requires a valid Bearer token and an
 * active membership). The local checks exist only to avoid uploading anything when the
 * feature is obviously unavailable and to point the parent at the right next step.
 */
class LearningAiRepository(
    context: Context,
    private val api: LearningApiClient,
    private val accountRepository: LearningAccountRepository,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val appContext = context.applicationContext

    init {
        // Do not leave temporary extracted audio behind after an interrupted AI
        // subtitle request. Files are private to this app's cache directory.
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("ai_audio_") && file.name.endsWith(".m4a")) {
                    file.delete()
                }
            }
        }
    }

    suspend fun generateSubtitles(videoUri: Uri): List<SubtitleCue> {
        val token = requireEligibleToken()
        val audio = File(appContext.cacheDir, "ai_audio_${UUID.randomUUID()}.m4a")
        try {
            try {
                LearningAudioExtractor.extractToM4a(
                    appContext,
                    videoUri,
                    audio,
                    LearningApiClient.MAX_ASR_AUDIO_BYTES
                )
            } catch (e: LearningAudioException) {
                throw LearningAiException(e.code)
            }
            val cues = mapApi {
                api.transcribe(token, audio)
            }
            if (cues.isEmpty()) throw LearningAiException("ai_empty")
            return cues
        } finally {
            runCatching { audio.delete() }
        }
    }

    suspend fun explainWord(word: String, sentence: String?): WordCoachContent {
        val token = requireEligibleToken()
        val cleanWord = word.trim().take(80)
        if (cleanWord.isEmpty()) throw LearningAiException("invalid_request")
        val cleanSentence = sentence?.trim()?.take(500)?.takeIf { it.isNotEmpty() }
        return mapApi { api.wordCoach(token, cleanWord, cleanSentence) }
    }

    suspend fun assessPronunciation(audioFile: File, referenceText: String): PronunciationResult {
        val token = requireEligibleToken()
        if (!audioFile.exists() || audioFile.length() <= 0L) {
            throw LearningAiException("no_audio")
        }
        if (audioFile.length() > LearningApiClient.MAX_PRONUNCIATION_AUDIO_BYTES) {
            throw LearningAiException("payload_too_large")
        }
        val reference = referenceText.trim().take(500)
        if (reference.isEmpty()) throw LearningAiException("invalid_request")
        return mapApi { api.assessPronunciation(token, audioFile, reference) }
    }

    private fun requireEligibleToken(): String {
        if (!api.isConfigured) throw LearningAiException("not_configured")
        val token = accountRepository.currentToken()
        val account = accountRepository.state.value
        if (token == null || account.user == null) throw LearningAiException("login_required")
        if (!accountRepository.hasCurrentConsent()) throw LearningAiException("consent_required")
        val membership = account.membership
        if (membership == null || !membership.isActiveAt(clock())) {
            throw LearningAiException("membership_required")
        }
        return token
    }

    private suspend fun <T> mapApi(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: LearningApiException) {
            when {
                e.httpStatus == 401 -> {
                    accountRepository.onSessionUnauthorized()
                    throw LearningAiException("login_required")
                }
                e.httpStatus == 402 -> {
                    runCatching { accountRepository.refresh() }
                    throw LearningAiException("membership_required")
                }
                e.errorCode == "pronunciation_unrecognized" ->
                    throw LearningAiException("pronunciation_unrecognized")
                e.errorCode == "ai_not_configured" -> throw LearningAiException("not_configured")
                e.errorCode == "payload_too_large" -> throw LearningAiException("payload_too_large")
                e.errorCode == "invalid_request" -> throw LearningAiException("invalid_request")
                e.httpStatus >= 500 || e.errorCode == "ai_upstream_error" ->
                    throw LearningAiException("ai_upstream_error")
                else -> throw LearningAiException(e.errorCode)
            }
        } catch (e: LearningTransportException) {
            throw LearningAiException("network")
        }
    }
}
