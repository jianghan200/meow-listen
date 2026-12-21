package com.android.musicplayer.presentation.learning

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.R
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.LearningAccountRepository
import com.android.musicplayer.learning.account.LearningApiException
import com.android.musicplayer.learning.account.LearningConsent
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.account.LearningTransportException
import com.android.musicplayer.learning.account.Membership
import com.android.musicplayer.learning.account.SyncEvent
import com.android.musicplayer.learning.account.SyncUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AccountEvent {
    data class Message(@StringRes val messageRes: Int) : AccountEvent
    data object Authenticated : AccountEvent
    data object LoggedOut : AccountEvent
    data object AccountDeleted : AccountEvent
    data class MembershipActivated(val membership: Membership) : AccountEvent
}

/**
 * Shared controller for the account, membership and rewards surfaces. The repository
 * owns the session; this ViewModel only turns actions into user-facing events.
 */
class AccountViewModel(
    private val accountRepository: LearningAccountRepository,
    private val syncManager: LearningSyncManager
) : ViewModel() {

    val state: StateFlow<AccountState> = accountRepository.state
    val consentVersion: StateFlow<String?> = accountRepository.consentVersion
    val syncState: StateFlow<SyncUiState> = syncManager.state
    val configured: Boolean get() = accountRepository.configured

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _events = MutableSharedFlow<AccountEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AccountEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            syncManager.events.collect { event ->
                when (event) {
                    SyncEvent.Success -> _events.emit(
                        AccountEvent.Message(R.string.account_sync_success)
                    )
                    SyncEvent.Error -> _events.emit(
                        AccountEvent.Message(R.string.account_sync_error)
                    )
                }
            }
        }
    }

    fun isConsentAccepted(): Boolean = accountRepository.hasCurrentConsent()

    fun login(email: String, password: String) {
        if (_busy.value) return
        val cleanEmail = email.trim()
        if (!isValidEmail(cleanEmail)) {
            emitMessage(R.string.account_email_invalid)
            return
        }
        if (password.isEmpty()) {
            emitMessage(R.string.account_login_failed)
            return
        }
        if (!configured) {
            emitMessage(R.string.account_server_unconfigured)
            return
        }
        runAction {
            accountRepository.login(cleanEmail, password)
                .onSuccess {
                    _events.emit(AccountEvent.Authenticated)
                    syncManager.requestSync()
                }
                .onFailure { emitFailure(it) }
        }
    }

    fun register(email: String, password: String, displayName: String, consentAccepted: Boolean) {
        if (_busy.value) return
        val cleanEmail = email.trim()
        val cleanName = displayName.trim()
        if (!isValidEmail(cleanEmail)) {
            emitMessage(R.string.account_email_invalid)
            return
        }
        if (password.length < 8) {
            emitMessage(R.string.account_password_too_short)
            return
        }
        if (password.length > 256) {
            emitMessage(R.string.account_password_too_long)
            return
        }
        if (cleanName.isEmpty()) {
            emitMessage(R.string.account_display_name_required)
            return
        }
        if (cleanName.length > 40) {
            emitMessage(R.string.account_display_name_required)
            return
        }
        if (!consentAccepted) {
            emitMessage(R.string.account_privacy_required)
            return
        }
        if (!configured) {
            emitMessage(R.string.account_server_unconfigured)
            return
        }
        runAction {
            accountRepository.register(
                email = cleanEmail,
                password = password,
                displayName = cleanName,
                consentVersion = LearningConsent.CURRENT_VERSION
            ).onSuccess {
                _events.emit(AccountEvent.Authenticated)
                syncManager.requestSync()
            }.onFailure { emitFailure(it) }
        }
    }

    fun acceptConsent() {
        accountRepository.acceptConsent()
        emitMessage(R.string.account_privacy_saved)
    }

    fun logout() {
        if (_busy.value) return
        runAction {
            accountRepository.logout()
            _events.emit(AccountEvent.LoggedOut)
        }
    }

    fun deleteAccount() {
        if (_busy.value) return
        if (!configured) {
            emitMessage(R.string.account_server_unconfigured)
            return
        }
        runAction {
            accountRepository.deleteAccount()
                .onSuccess { _events.emit(AccountEvent.AccountDeleted) }
                .onFailure { emitFailure(it) }
        }
    }

    fun redeemMembership(code: String) {
        if (_busy.value) return
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) {
            emitMessage(R.string.membership_code_invalid)
            return
        }
        if (!configured) {
            emitMessage(R.string.account_server_unconfigured)
            return
        }
        runAction {
            accountRepository.redeemMembership(cleanCode)
                .onSuccess { membership ->
                    _events.emit(AccountEvent.MembershipActivated(membership))
                }
                .onFailure { error ->
                    if (error is LearningApiException && error.httpStatus == 401) {
                        emitMessage(R.string.account_session_expired)
                    } else if (error is LearningApiException &&
                        (error.errorCode == "invalid_code" || error.errorCode == "code_already_used")
                    ) {
                        emitMessage(R.string.membership_redeem_failed)
                    } else {
                        emitFailure(error)
                    }
                }
        }
    }

    fun syncNow() {
        if (!configured) {
            emitMessage(R.string.account_server_unconfigured)
            return
        }
        syncManager.requestSync()
    }

    fun refreshAccount() {
        if (_busy.value || !configured) return
        if (accountRepository.currentToken() == null) return
        viewModelScope.launch {
            accountRepository.refresh()
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        _busy.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun emitFailure(error: Throwable) {
        _events.emit(AccountEvent.Message(failureMessage(error)))
    }

    private fun emitMessage(@StringRes messageRes: Int) {
        viewModelScope.launch { _events.emit(AccountEvent.Message(messageRes)) }
    }

    @StringRes
    private fun failureMessage(error: Throwable): Int = when (error) {
        is LearningApiException -> when (error.errorCode) {
            "invalid_credentials" -> R.string.account_login_failed
            "email_taken" -> R.string.account_email_taken
            "session_unauthorized", "login_required", "session_expired" ->
                R.string.account_session_expired
            "not_configured" -> R.string.account_server_unconfigured
            "invalid_code", "code_already_used" -> R.string.membership_redeem_failed
            "invalid_request" -> R.string.account_email_invalid
            else -> R.string.account_server_unavailable
        }
        is LearningTransportException -> R.string.account_network_error
        else -> R.string.account_server_unavailable
    }

    private fun isValidEmail(email: String): Boolean =
        email.length in 3..254 &&
            EMAIL_PATTERN.matches(email)

    companion object {
        private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+$")
    }
}
