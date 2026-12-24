package com.android.musicplayer.learning.account

import android.content.Context
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.WordbookItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncUiState(
    val syncing: Boolean = false,
    val lastSyncedAt: Long? = null,
    val error: Boolean = false,
    /** 当前是否有可用网络；离线时本地照常学习，联网后自动补同步。 */
    val online: Boolean = true
)

sealed interface SyncEvent {
    data object Success : SyncEvent
    data object Error : SyncEvent
}

/**
 * Cloud sync for the free-form snapshot the backend stores
 * (schemaVersion + wordbook + rewards). Conflicts are merged and retried a bounded
 * number of times using the revision returned by the server; the server's conditional
 * write remains the source of truth.
 */
class LearningSyncManager(
    context: Context,
    private val api: LearningApiClient,
    private val accountRepository: LearningAccountRepository,
    private val wordbookRepository: WordbookRepository,
    private val lessonRepository: LessonRepository
) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        SyncUiState(lastSyncedAt = prefs.getLong(KEY_LAST_SYNC, 0L).takeIf { it > 0L })
    )
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<SyncEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SyncEvent> = _events.asSharedFlow()

    private var syncJob: Job? = null

    init {
        scope.launch {
            accountRepository.state.collect { account ->
                if (!account.loading && account.user == null) {
                    resetMeta()
                }
            }
        }
    }

    fun setOnline(online: Boolean) {
        val wasOnline = _state.value.online
        _state.update { it.copy(online = online) }
        if (online && !wasOnline) requestSync()
    }

    fun requestSync() {
        if (!api.isConfigured) return
        if (accountRepository.currentToken() == null) return
        if (!_state.value.online) return
        if (syncJob?.isActive == true) return
        syncJob = scope.launch { runSync() }
    }

    private suspend fun runSync() {
        val token = accountRepository.currentToken() ?: return
        _state.update { it.copy(syncing = true, error = false) }
        try {
            val remote = try {
                api.syncGet(token)
            } catch (e: LearningApiException) {
                if (e.httpStatus == 401) {
                    accountRepository.onSessionUnauthorized()
                    _state.update { it.copy(syncing = false) }
                    return
                }
                throw e
            }
            mergePayload(remote.data)

            var revision = remote.revision
            var pushed: SyncPutResponse? = null
            var attempt = 0
            while (attempt < MAX_CONFLICT_RETRIES) {
                attempt += 1
                val snapshot = buildSnapshot()
                try {
                    pushed = api.syncPut(token, revision, snapshot)
                    break
                } catch (e: LearningSyncConflictException) {
                    revision = e.revision
                    mergePayload(e.data)
                    if (attempt >= MAX_CONFLICT_RETRIES) throw e
                }
            }
            val result = pushed ?: throw LearningApiException("sync_failed", 0)

            // If the parent signed out while the request was in flight, do not
            // resurrect a stale "last synced" record for the next session.
            if (accountRepository.currentToken() != token) {
                _state.update { it.copy(syncing = false) }
                return
            }
            val now = result.updatedAt ?: System.currentTimeMillis()
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            _state.update { it.copy(syncing = false, lastSyncedAt = now, error = false) }
            runCatching { emitRewards(token) }
            _events.emit(SyncEvent.Success)
        } catch (e: CancellationException) {
            _state.update { it.copy(syncing = false) }
            throw e
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) accountRepository.onSessionUnauthorized()
            _state.update { it.copy(syncing = false, error = true) }
            _events.emit(SyncEvent.Error)
        } catch (e: Exception) {
            _state.update { it.copy(syncing = false, error = true) }
            _events.emit(SyncEvent.Error)
        }
    }

    private suspend fun mergePayload(payload: SyncPayload?) {
        val words: List<WordbookItem> = payload?.words.orEmpty()
        if (words.isNotEmpty()) wordbookRepository.mergeFromSync(words)
        val rewards = payload?.rewards.orEmpty()
        if (rewards.isNotEmpty()) lessonRepository.mergeRewardsFromSync(rewards)
    }

    private suspend fun buildSnapshot(): SyncSnapshot = SyncSnapshot(
        schemaVersion = 1,
        words = wordbookRepository.getAllItems(),
        rewards = lessonRepository.getAllRewards()
    )

    /**
     * Sends locally earned rewards to the game platform bridge. Ids are stable and
     * the server deduplicates, so a retry after a partial failure is safe.
     */
    private suspend fun emitRewards(token: String) {
        val unsynced = lessonRepository.getUnsyncedRewards()
        if (unsynced.isEmpty()) return
        for (chunk in unsynced.chunked(MAX_REWARD_EVENTS)) {
            val payload = chunk.map { reward ->
                RewardEventPayload(
                    id = reward.id,
                    type = reward.type,
                    title = reward.title,
                    stars = reward.stars,
                    lessonId = reward.lessonId,
                    createdAt = reward.createdAt
                )
            }
            try {
                api.emitRewards(token, payload)
                lessonRepository.markRewardsSynced(chunk.map { it.id })
            } catch (e: LearningApiException) {
                if (e.httpStatus == 401) {
                    accountRepository.onSessionUnauthorized()
                }
                return
            } catch (e: Exception) {
                return
            }
        }
    }

    private fun resetMeta() {
        val current = _state.value
        if (current.lastSyncedAt == null && !current.syncing && !current.error) return
        prefs.edit().remove(KEY_LAST_SYNC).apply()
        _state.value = SyncUiState(online = current.online)
    }

    companion object {
        private const val PREFS_NAME = "meow_learning_sync"
        private const val KEY_LAST_SYNC = "last_synced_at"
        private const val MAX_CONFLICT_RETRIES = 3
        private const val MAX_REWARD_EVENTS = 100
    }
}
