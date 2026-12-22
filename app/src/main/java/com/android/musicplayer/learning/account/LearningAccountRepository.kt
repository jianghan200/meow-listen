package com.android.musicplayer.learning.account

import android.content.Context
import com.android.musicplayer.data.source.remote.baidu.SecureSecretStore
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns the parent account for the learning feature. Accounts are the app's own
 * email/password accounts; they are never game-platform accounts.
 *
 * Only the session token is kept in Android Keystore-backed storage. The profile and
 * membership snapshot is cached so the UI can render while the network is unavailable;
 * membership is always re-checked by the server before any AI work is performed.
 */
class LearningAccountRepository(
    private val context: Context,
    private val api: LearningApiClient,
    private val secureStore: SecureSecretStore
) {
    private val gson = Gson()
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var token: String? = secureStore.getString(KEY_TOKEN)

    private val _state = MutableStateFlow(AccountState(loading = true))
    val state: StateFlow<AccountState> = _state.asStateFlow()

    private val _consentVersion = MutableStateFlow(prefs.getString(KEY_CONSENT, null))
    val consentVersion: StateFlow<String?> = _consentVersion.asStateFlow()

    val configured: Boolean get() = api.isConfigured

    init {
        val cached = loadCached()
        if (token == null) {
            _state.value = AccountState(loading = false)
        } else {
            if (cached != null) {
                _state.value = AccountState(
                    loading = false,
                    user = cached.user,
                    membership = cached.membership
                )
            }
            if (api.isConfigured) {
                scope.launch {
                    val result = refresh()
                    if (result.isFailure && _state.value.user == null) {
                        _state.update { it.copy(loading = false) }
                    }
                }
            } else {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun currentToken(): String? = token

    fun currentConsentVersion(): String? = _consentVersion.value

    fun hasCurrentConsent(): Boolean = currentConsentVersion() == LearningConsent.CURRENT_VERSION

    fun acceptConsent() {
        prefs.edit().putString(KEY_CONSENT, LearningConsent.CURRENT_VERSION).apply()
        _consentVersion.value = LearningConsent.CURRENT_VERSION
    }

    /** Marks the local session as invalid after the server rejected it. */
    fun invalidateSession() = clearSession()

    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        consentVersion: String?
    ): Result<AccountState> = accountResult {
        val response = api.register(email, password, displayName, consentVersion)
        setToken(response.session.token)
        if (consentVersion != null) acceptConsent()
        applyUser(response.user, response.membership)
        _state.value
    }

    suspend fun login(email: String, password: String): Result<AccountState> = accountResult {
        val response = api.login(email, password)
        setToken(response.session.token)
        applyUser(response.user, response.membership)
        _state.value
    }

    suspend fun refresh(): Result<AccountState> = accountResult {
        val currentToken = token ?: throw LearningApiException("login_required", 401)
        try {
            val me = api.me(currentToken)
            applyUser(me.user, me.membership)
            _state.value
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) clearSession()
            throw e
        }
    }

    suspend fun logout() {
        val currentToken = token
        if (currentToken != null && api.isConfigured) {
            runCatching { api.logout(currentToken) }
        }
        clearSession()
    }

    suspend fun deleteAccount(): Result<Unit> = accountResult {
        val currentToken = token ?: throw LearningApiException("login_required", 401)
        try {
            api.deleteMe(currentToken)
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) clearSession()
            throw e
        }
        clearSession()
    }

    suspend fun redeemMembership(code: String): Result<Membership> = accountResult {
        val currentToken = token ?: throw LearningApiException("login_required", 401)
        try {
            val membership = api.redeemMembership(currentToken, code)
            _state.value.user?.let { applyUser(it, membership) }
            membership
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) clearSession()
            throw e
        }
    }

    suspend fun createPairCode(): Result<PairCodeInfo> = accountResult {
        val currentToken = token ?: throw LearningApiException("login_required", 401)
        try {
            api.createPairCode(currentToken)
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) clearSession()
            throw e
        }
    }

    suspend fun gameStatus(): Result<GameLinkStatus> = accountResult {
        val currentToken = token ?: throw LearningApiException("login_required", 401)
        try {
            api.gameStatus(currentToken)
        } catch (e: LearningApiException) {
            if (e.httpStatus == 401) clearSession()
            throw e
        }
    }

    /** Called after a 401 from an AI/sync call so the UI can show the login form. */
    fun onSessionUnauthorized() = clearSession()

    private inline fun <T> accountResult(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun applyUser(user: AccountUser, membership: Membership) {
        _state.value = AccountState(loading = false, user = user, membership = membership)
        cacheSession(user, membership)
    }

    private fun setToken(value: String) {
        token = value
        if (value.isBlank()) {
            secureStore.remove(KEY_TOKEN)
        } else {
            // If the Keystore is unavailable the token still works for this process;
            // the next launch will simply ask the parent to sign in again.
            secureStore.putString(KEY_TOKEN, value)
        }
    }

    private fun clearSession() {
        token = null
        secureStore.remove(KEY_TOKEN)
        prefs.edit().remove(KEY_CACHED).apply()
        _state.value = AccountState(loading = false)
    }

    private fun cacheSession(user: AccountUser, membership: Membership) {
        val json = gson.toJson(CachedSession(user, membership))
        prefs.edit().putString(KEY_CACHED, json).apply()
    }

    private fun loadCached(): CachedSession? {
        val json = prefs.getString(KEY_CACHED, null) ?: return null
        return runCatching { gson.fromJson(json, CachedSession::class.java) }.getOrNull()
    }

    private data class CachedSession(val user: AccountUser, val membership: Membership)

    companion object {
        private const val PREFS_NAME = "meow_learning_account"
        private const val KEY_TOKEN = "learning_session_token"
        private const val KEY_CACHED = "learning_cached_account"
        private const val KEY_CONSENT = "learning_consent_version"
    }
}
