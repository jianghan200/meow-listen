package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.ArrayDeque

@OptIn(ExperimentalCoroutinesApi::class)
class BaiduAccountManagerTest {

    private val backend = FakeBackendGateway()
    private val store = InMemorySecretStore()
    private var now = 1_000_000L

    private fun manager() = BaiduAccountManager(backend, store) { now }

    private suspend fun connectedManager(): BaiduAccountManager {
        val manager = manager()
        manager.beginLogin()
        manager.onOAuthResult("success", null)
        return manager
    }

    @Test
    fun configuredBackend_withoutStoredSession_isDisconnected() {
        val state = manager().state.value
        assertTrue(state is CloudAccountState.Disconnected)
        assertNull((state as CloudAccountState.Disconnected).failure)
    }

    @Test
    fun unconfiguredBackend_isUnconfigured_andRefusesLogin() = runTest {
        backend.isConfigured = false
        val manager = manager()
        assertTrue(manager.state.value is CloudAccountState.Unconfigured)
        try {
            manager.beginLogin()
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.NOT_CONFIGURED, e.reason)
        }
    }

    @Test
    fun beginLogin_createsSessionAndPersistsPendingAuthorization() = runTest {
        val manager = manager()
        val url = manager.beginLogin()

        assertEquals("https://api.example.test/oauth/baidu/start?session=session-1", url)
        assertEquals(1, backend.createCalls)
        assertEquals(43, backend.lastSecretHash!!.length)
        val state = manager.state.value as CloudAccountState.Authorizing
        assertEquals(url, state.authorizeUrl)
        assertEquals(1, store.values.size)
        assertTrue(store.values.values.first().contains("\"stage\":\"pending\""))
    }

    @Test
    fun oauthSuccess_exchangesSessionForTokenAndConnects() = runTest {
        val manager = manager()
        manager.beginLogin()
        manager.onOAuthResult("success", null)

        val state = manager.state.value as CloudAccountState.Connected
        assertEquals(listOf("/音乐"), state.authorizedPaths)
        assertEquals("小橘", state.profile?.name)
        assertEquals("access-1", manager.requireAccessToken())
        assertEquals(1, backend.fetchCalls)
        assertTrue(store.values.values.first().contains("\"stage\":\"connected\""))
    }

    @Test
    fun oauthDenied_clearsPendingAndShowsUserFacingReason() = runTest {
        val manager = manager()
        manager.beginLogin()
        manager.onOAuthResult("error", "access_denied")

        val state = manager.state.value as CloudAccountState.Disconnected
        assertEquals(CloudFailureReason.AUTH_DENIED, state.failure)
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun oauthError_doesNotLogoutAnAlreadyConnectedUser() = runTest {
        val manager = connectedManager()
        manager.onOAuthResult("error", "access_denied")
        assertTrue(manager.state.value is CloudAccountState.Connected)
    }

    @Test
    fun pendingAuthorization_isRecoveredWhenCallbackWasLost() = runTest {
        val manager = manager()
        val url = manager.beginLogin()
        // 浏览器已授权但深链丢失：后端此时返回 token，下一次回到 App 可补取。
        manager.reconcilePending()
        val state = manager.state.value as CloudAccountState.Connected
        assertEquals(listOf("/音乐"), state.authorizedPaths)
        assertNotNull(url)
        assertEquals(1, backend.fetchCalls)
    }

    @Test
    fun pendingAuthorization_networkErrorKeepsWaitingState() = runTest {
        backend.fetchError = BackendTransportException(IOException("offline"))
        val manager = manager()
        val url = manager.beginLogin()
        manager.onOAuthResult("success", null)
        val waiting = manager.state.value as CloudAccountState.Authorizing
        assertEquals(url, waiting.authorizeUrl)
        assertEquals(CloudFailureReason.NETWORK, waiting.failure)
        assertTrue(store.values.isNotEmpty())

        backend.fetchError = null
        manager.reconcilePending()
        val connected = manager.state.value as CloudAccountState.Connected
        assertEquals(listOf("/音乐"), connected.authorizedPaths)
    }

    @Test
    fun pendingAuthorization_stillPendingOnBackend() = runTest {
        backend.fetchError = BackendApiException("authorization_pending", 409)
        val manager = manager()
        manager.beginLogin()
        manager.onOAuthResult("success", null)
        val state = manager.state.value as CloudAccountState.Authorizing
        assertNull(state.failure)
        assertTrue(store.values.isNotEmpty())
    }

    @Test
    fun canceledAuthorization_clearsPendingRecordAndDeletesRemoteSession() = runTest {
        val manager = manager()
        manager.beginLogin()
        manager.cancelAuthorization()
        assertTrue(manager.state.value is CloudAccountState.Disconnected)
        assertTrue(store.values.isEmpty())
        assertEquals(1, backend.deleteCalls)
    }

    @Test
    fun cancelAuthorization_stillClearsLocalStateIfRemoteDeleteFails() = runTest {
        val manager = manager()
        manager.beginLogin()
        backend.deleteError = BackendTransportException(IOException("offline"))
        manager.cancelAuthorization()
        assertTrue(manager.state.value is CloudAccountState.Disconnected)
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun requireAccessToken_usesFreshCachedTokenWithoutCallingBackend() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 24 * 60 * 60 * 1000L)
        val manager = connectedManager()
        assertEquals("access-1", manager.requireAccessToken())
        assertEquals(0, backend.refreshCalls)
    }

    @Test
    fun requireAccessToken_refreshesWhenNearExpiry() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        backend.refreshPayload = backend.refreshPayload.copy(expiresAt = now + 24 * 60 * 60 * 1000L)
        val manager = connectedManager()
        assertEquals("access-2", manager.requireAccessToken())
        assertEquals(1, backend.refreshCalls)
        assertEquals("access-2", manager.requireAccessToken())
        assertEquals(1, backend.refreshCalls)
    }

    @Test
    fun requireAccessToken_usesOldTokenIfRefreshFailsButOldTokenStillValid() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        val manager = connectedManager()
        backend.refreshError = BackendTransportException(IOException("offline"))
        // 有效期仍在 10 分钟刷新窗口内，但旧 token 本身尚未过期。
        assertEquals("access-1", manager.requireAccessToken())
        assertTrue(manager.state.value is CloudAccountState.Connected)
    }

    @Test
    fun requireAccessToken_throwsNetworkErrorWhenOldTokenExpires() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        val manager = connectedManager()
        backend.refreshError = BackendTransportException(IOException("offline"))
        now += 120_000L
        try {
            manager.requireAccessToken()
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.NETWORK, e.reason)
        }
    }

    @Test
    fun refresh_reauthRequired_clearsSessionAndReportsAuthRequired() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        val manager = connectedManager()
        backend.refreshError = BackendApiException("reauth_required", 401)
        try {
            manager.requireAccessToken(forceRefresh = true)
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.AUTH_REQUIRED, e.reason)
        }
        val state = manager.state.value as CloudAccountState.Disconnected
        assertEquals(CloudFailureReason.AUTH_REQUIRED, state.failure)
        assertTrue(store.values.isEmpty())
        assertNull(manager.currentSessionId())
    }

    @Test
    fun refresh_inProgress_isRetriedAfterShortDelay() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        backend.refreshQueue = ArrayDeque(
            listOf(
                Result.failure(BackendApiException("refresh_in_progress", 429)),
                Result.success(
                    backend.refreshPayload.copy(expiresAt = now + 24 * 60 * 60 * 1000L)
                )
            )
        )
        val manager = connectedManager()
        assertEquals("access-2", manager.requireAccessToken(forceRefresh = true))
        assertEquals(2, backend.refreshCalls)
        assertTrue(manager.state.value is CloudAccountState.Connected)
    }

    @Test
    fun concurrentTokenRequests_onlyRefreshOnce() = runTest {
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        backend.refreshPayload = backend.refreshPayload.copy(expiresAt = now + 24 * 60 * 60 * 1000L)
        val gate = CompletableDeferred<Unit>()
        backend.refreshGate = gate
        val manager = connectedManager()

        var first: String? = null
        var second: String? = null
        val job1 = launch { first = manager.requireAccessToken() }
        val job2 = launch { second = manager.requireAccessToken() }
        runCurrent()
        assertEquals(1, backend.refreshCalls)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("access-2", first)
        assertEquals("access-2", second)
        assertEquals(1, backend.refreshCalls)
    }

    @Test
    fun logout_deletesRemoteSessionAndClearsLocalState() = runTest {
        val manager = connectedManager()
        manager.logout()
        assertEquals(1, backend.deleteCalls)
        assertTrue(manager.state.value is CloudAccountState.Disconnected)
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun logout_succeedsLocallyEvenIfRemoteDeleteFails() = runTest {
        val manager = connectedManager()
        backend.deleteError = BackendTransportException(IOException("offline"))
        manager.logout()
        assertTrue(manager.state.value is CloudAccountState.Disconnected)
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun secureStoreFailure_duringLoginDoesNotLeavePendingState() = runTest {
        store.failWrites = true
        val manager = manager()
        try {
            manager.beginLogin()
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.SERVER, e.reason)
        }
        assertTrue(manager.state.value is CloudAccountState.Disconnected)
    }

    @Test
    fun secureStoreFailure_afterTokenFetch_clearsHalfConnectedState() = runTest {
        val manager = manager()
        manager.beginLogin()
        store.failWrites = true
        manager.onOAuthResult("success", null)
        val state = manager.state.value as CloudAccountState.Disconnected
        assertEquals(CloudFailureReason.SERVER, state.failure)
        assertFalse(manager.state.value is CloudAccountState.Connected)
    }

    @Test
    fun sha256Base64Url_matchesKnownVector() {
        assertEquals(
            "LPJNul-wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ",
            BaiduAccountManager.sha256Base64Url("hello")
        )
    }

    @Test
    fun blockingRefreshInProgress_isRetried() = runBlocking {
        // runBlocking 覆盖真实调度器上的同一条重试路径，避免只依赖 runTest 虚拟时间。
        backend.tokenPayload = backend.tokenPayload.copy(expiresAt = now + 60_000L)
        backend.refreshQueue = ArrayDeque(
            listOf(
                Result.failure(BackendApiException("refresh_in_progress", 429)),
                Result.success(backend.refreshPayload.copy(expiresAt = now + 86_400_000L))
            )
        )
        val manager = connectedManager()
        assertEquals("access-2", manager.requireAccessToken(forceRefresh = true))
    }
}
