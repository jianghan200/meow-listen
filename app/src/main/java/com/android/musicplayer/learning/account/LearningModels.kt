package com.android.musicplayer.learning.account

/** Version of the parent-consent text. Bump when the wording or scope changes. */
object LearningConsent {
    const val CURRENT_VERSION = "2026-12"
}

data class AccountUser(
    val id: String = "",
    val email: String = "",
    val displayName: String = "",
    val createdAt: Long = 0L
)

data class Membership(
    val tier: String = "free",
    val active: Boolean = false,
    val expiresAt: Long? = null
)

fun Membership.isActiveAt(now: Long): Boolean =
    active && expiresAt != null && expiresAt > now

data class AccountSession(
    val token: String = "",
    val expiresAt: Long = 0L
)

data class AuthResponse(
    val user: AccountUser = AccountUser(),
    val session: AccountSession = AccountSession(),
    val membership: Membership = Membership()
)

data class MeResponse(
    val user: AccountUser = AccountUser(),
    val membership: Membership = Membership()
)

data class MembershipResponse(
    val membership: Membership = Membership()
)

data class PairCodeInfo(
    val code: String = "",
    val expiresAt: Long = 0L
)

data class GameLinkStatus(
    val linked: Boolean = false,
    val gamePlayerId: String? = null
)

data class AccountState(
    val loading: Boolean = true,
    val user: AccountUser? = null,
    val membership: Membership? = null
) {
    val isLoggedIn: Boolean get() = user != null
    fun isMemberAt(now: Long): Boolean =
        membership?.isActiveAt(now) == true
}

class LearningApiException(
    val errorCode: String,
    val httpStatus: Int
) : Exception(errorCode)

class LearningTransportException(cause: Throwable) : Exception(cause)

class LearningSyncConflictException(
    val revision: Long,
    val updatedAt: Long?,
    val data: SyncPayload?
) : Exception("sync_conflict")

class LearningAiException(val code: String) : Exception(code)

data class WordCoachContent(
    val word: String = "",
    val meaningZh: String = "",
    val partOfSpeech: String = "",
    val exampleEn: String = "",
    val exampleZh: String = "",
    val tip: String = ""
)

data class PronunciationScores(
    val pronunciation: Int = 0,
    val accuracy: Int = 0,
    val fluency: Int = 0,
    val completeness: Int = 0
)

data class PronunciationWord(
    val word: String = "",
    val accuracy: Int = 0,
    val errorType: String = ""
)

data class PronunciationResult(
    val recognizedText: String = "",
    val scores: PronunciationScores = PronunciationScores(),
    val words: List<PronunciationWord> = emptyList()
)

/** Wire snapshot returned by GET /v1/learning/sync. Fields are nullable because the server stores opaque JSON. */
data class SyncPayload(
    val schemaVersion: Int? = null,
    val words: List<com.android.musicplayer.learning.model.WordbookItem>? = null,
    val rewards: List<com.android.musicplayer.learning.model.RewardItem>? = null
)

data class SyncSnapshot(
    val schemaVersion: Int = 1,
    val words: List<com.android.musicplayer.learning.model.WordbookItem> = emptyList(),
    val rewards: List<com.android.musicplayer.learning.model.RewardItem> = emptyList()
)

data class SyncGetResponse(
    val revision: Long = 0L,
    val updatedAt: Long? = null,
    val data: SyncPayload? = null
)

data class SyncPutResponse(
    val revision: Long = 0L,
    val updatedAt: Long? = null
)

data class RewardEventPayload(
    val id: String,
    val type: String,
    val title: String,
    val stars: Int,
    val lessonId: String?,
    val createdAt: Long
)
