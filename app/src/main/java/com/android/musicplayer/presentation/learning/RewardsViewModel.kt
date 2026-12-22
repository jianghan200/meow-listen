package com.android.musicplayer.presentation.learning

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.LearningAccountRepository
import com.android.musicplayer.learning.account.LearningApiException
import com.android.musicplayer.learning.account.LearningTransportException
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.RewardItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface RewardsEvent {
    data class Message(@StringRes val messageRes: Int) : RewardsEvent
}

data class GameUiState(
    val loading: Boolean = false,
    val linked: Boolean = false,
    val gamePlayerId: String? = null,
    val pairCode: String? = null,
    val pairCodeExpiresAt: Long? = null,
    val busy: Boolean = false
)

class RewardsViewModel(
    private val lessonRepository: LessonRepository,
    private val accountRepository: LearningAccountRepository
) : ViewModel() {

    val rewards: StateFlow<List<RewardItem>> = lessonRepository.observeRewards()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val account: StateFlow<AccountState> = accountRepository.state

    private val _game = MutableStateFlow(GameUiState())
    val game: StateFlow<GameUiState> = _game.asStateFlow()

    private val _events = MutableSharedFlow<RewardsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<RewardsEvent> = _events.asSharedFlow()

    private val configured: Boolean get() = accountRepository.configured

    fun configuredForUi(): Boolean = accountRepository.configured

    fun loadGameStatus() {
        if (!configured || accountRepository.currentToken() == null) {
            _game.value = GameUiState()
            return
        }
        if (_game.value.busy || _game.value.loading) return
        _game.update { it.copy(loading = true) }
        viewModelScope.launch {
            accountRepository.gameStatus()
                .onSuccess { status ->
                    _game.update {
                        it.copy(
                            loading = false,
                            linked = status.linked,
                            gamePlayerId = status.gamePlayerId
                        )
                    }
                }
                .onFailure { error ->
                    _game.update { it.copy(loading = false) }
                    _events.emit(RewardsEvent.Message(errorMessage(error)))
                }
        }
    }

    fun generatePairCode() {
        if (!configured) {
            viewModelScope.launch {
                _events.emit(RewardsEvent.Message(R.string.account_server_unconfigured))
            }
            return
        }
        if (_game.value.busy) return
        _game.update { it.copy(busy = true) }
        viewModelScope.launch {
            accountRepository.createPairCode()
                .onSuccess { info ->
                    _game.update {
                        it.copy(
                            busy = false,
                            pairCode = info.code,
                            pairCodeExpiresAt = info.expiresAt
                        )
                    }
                }
                .onFailure { error ->
                    _game.update { it.copy(busy = false) }
                    _events.emit(RewardsEvent.Message(errorMessage(error)))
                }
        }
    }

    fun clearPairCode() {
        _game.update { it.copy(pairCode = null, pairCodeExpiresAt = null) }
    }

    @StringRes
    private fun errorMessage(error: Throwable): Int = when (error) {
        is LearningApiException -> when (error.errorCode) {
            "login_required", "session_unauthorized", "session_expired" ->
                R.string.account_session_expired
            "not_configured" -> R.string.account_server_unconfigured
            else -> R.string.account_server_unavailable
        }
        is LearningTransportException -> R.string.account_network_error
        else -> R.string.account_server_unavailable
    }
}
