package com.android.musicplayer.presentation.tv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class TvCloudBindUiState(
    val configured: Boolean = true,
    val account: CloudAccountState = CloudAccountState.Disconnected(),
    val busy: Boolean = false,
    val actionFailure: CloudFailureReason? = null
) {
    val authorizeUrl: String?
        get() = (account as? CloudAccountState.Authorizing)?.authorizeUrl
}

/**
 * 电视端百度网盘扫码绑定状态机：
 * 创建匿名会话 → 展示授权 URL 二维码 → 持续向 Token Broker 轮询 → 自动连接。
 */
class TvCloudBindViewModel(
    private val accountManager: BaiduAccountManager,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS
) : ViewModel() {

    private val _state = MutableStateFlow(
        TvCloudBindUiState(
            configured = accountManager.isConfigured,
            account = accountManager.state.value
        )
    )
    val state: StateFlow<TvCloudBindUiState> = _state.asStateFlow()

    private var pollJob: Job? = null
    private var started = false

    init {
        viewModelScope.launch {
            accountManager.state.collect { account ->
                _state.update {
                    it.copy(
                        configured = accountManager.isConfigured,
                        account = account
                    )
                }
            }
        }
    }

    fun onActivityCreated() {
        if (started) return
        started = true
        if (!accountManager.isConfigured) return
        when (accountManager.state.value) {
            is CloudAccountState.Disconnected -> generateQr()
            is CloudAccountState.Authorizing -> ensurePolling()
            else -> Unit
        }
    }

    fun onActivityStarted() {
        if (accountManager.state.value is CloudAccountState.Authorizing) {
            ensurePolling()
        }
    }

    fun onActivityStopped() {
        pollJob?.cancel()
        pollJob = null
    }

    fun generateQr() {
        if (!accountManager.isConfigured || _state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, actionFailure = null) }
            try {
                accountManager.beginLogin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                _state.update { it.copy(actionFailure = e.reason) }
            } catch (e: Exception) {
                _state.update { it.copy(actionFailure = CloudFailureReason.UNKNOWN) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
            if (accountManager.state.value is CloudAccountState.Authorizing) {
                ensurePolling()
            }
        }
    }

    fun regenerate() {
        if (!accountManager.isConfigured || _state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, actionFailure = null) }
            try {
                accountManager.cancelAuthorization()
                accountManager.beginLogin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                _state.update { it.copy(actionFailure = e.reason) }
            } catch (e: Exception) {
                _state.update { it.copy(actionFailure = CloudFailureReason.UNKNOWN) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
            if (accountManager.state.value is CloudAccountState.Authorizing) {
                ensurePolling()
            }
        }
    }

    fun rebind() {
        if (!accountManager.isConfigured || _state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, actionFailure = null) }
            try {
                accountManager.logout()
                accountManager.beginLogin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                _state.update { it.copy(actionFailure = e.reason) }
            } catch (e: Exception) {
                _state.update { it.copy(actionFailure = CloudFailureReason.UNKNOWN) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
            if (accountManager.state.value is CloudAccountState.Authorizing) {
                ensurePolling()
            }
        }
    }

    fun cancelPending() {
        viewModelScope.launch {
            runCatching { accountManager.cancelAuthorization() }
        }
    }

    fun logout() {
        viewModelScope.launch {
            runCatching { accountManager.logout() }
        }
    }

    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive && accountManager.state.value is CloudAccountState.Authorizing) {
                delay(pollIntervalMs)
                if (accountManager.state.value !is CloudAccountState.Authorizing) break
                // 授权尚未在手机上完成时后端返回 authorization_pending；
                // 网络抖动保留等待状态，下一轮继续尝试。
                runCatching { accountManager.reconcilePending() }
            }
        }
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS = 2_000L
    }
}
