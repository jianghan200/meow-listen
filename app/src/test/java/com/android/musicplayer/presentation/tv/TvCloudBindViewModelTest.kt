package com.android.musicplayer.presentation.tv

import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.source.remote.baidu.BackendApiException
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.FakeBackendGateway
import com.android.musicplayer.data.source.remote.baidu.InMemorySecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TvCloudBindViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun manager(
        backend: FakeBackendGateway,
        store: InMemorySecretStore = InMemorySecretStore()
    ) = BaiduAccountManager(backend, store)

    @Test
    fun openingBindScreen_createsQrSessionAndPollsUntilConnected() = runTest(dispatcher.scheduler) {
        val backend = FakeBackendGateway().apply {
            fetchError = BackendApiException("authorization_pending", 409)
        }
        val manager = manager(backend)
        val viewModel = TvCloudBindViewModel(manager, pollIntervalMs = 1_000L)

        viewModel.onActivityCreated()
        runCurrent()

        val waiting = viewModel.state.value
        assertTrue(waiting.account is CloudAccountState.Authorizing)
        assertEquals(
            "https://api.example.test/oauth/baidu/start?session=session-1",
            waiting.authorizeUrl
        )
        assertTrue(!waiting.busy)
        assertEquals(1, backend.createCalls)

        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(viewModel.state.value.account is CloudAccountState.Authorizing)

        backend.fetchError = null
        advanceTimeBy(1_000L)
        runCurrent()

        val state = viewModel.state.value
        val connected = state.account as CloudAccountState.Connected
        assertEquals("小橘", connected.profile?.name)
        assertEquals(listOf("/音乐"), connected.authorizedPaths)
        assertNull(state.actionFailure)
        assertEquals(2, backend.fetchCalls)
    }

    @Test
    fun regenerate_replacesPendingSessionWithFreshQr() = runTest(dispatcher.scheduler) {
        val backend = FakeBackendGateway()
        val manager = manager(backend)
        val viewModel = TvCloudBindViewModel(manager, pollIntervalMs = 60_000L)

        viewModel.onActivityCreated()
        runCurrent()
        assertEquals("session-1", (viewModel.state.value.account as CloudAccountState.Authorizing)
            .authorizeUrl.substringAfter("session="))

        backend.nextSessionId = "session-2"
        viewModel.regenerate()
        runCurrent()

        val url = (viewModel.state.value.account as CloudAccountState.Authorizing).authorizeUrl
        assertEquals("session-2", url.substringAfter("session="))
        assertEquals(2, backend.createCalls)
        assertEquals(1, backend.deleteCalls)
    }

    @Test
    fun cancelPending_clearsAuthorizationAndAllowsNewQr() = runTest(dispatcher.scheduler) {
        val backend = FakeBackendGateway()
        val manager = manager(backend)
        val viewModel = TvCloudBindViewModel(manager, pollIntervalMs = 60_000L)

        viewModel.onActivityCreated()
        runCurrent()
        viewModel.cancelPending()
        runCurrent()

        assertTrue(viewModel.state.value.account is CloudAccountState.Disconnected)
        assertEquals(1, backend.deleteCalls)

        viewModel.generateQr()
        runCurrent()
        assertTrue(viewModel.state.value.account is CloudAccountState.Authorizing)
        assertEquals(2, backend.createCalls)
    }

    @Test
    fun unconfiguredBackend_showsUnconfiguredWithoutCreatingSession() = runTest(dispatcher.scheduler) {
        val backend = FakeBackendGateway().apply { isConfigured = false }
        val manager = manager(backend)
        val viewModel = TvCloudBindViewModel(manager)

        viewModel.onActivityCreated()
        runCurrent()

        assertTrue(!viewModel.state.value.configured)
        assertTrue(viewModel.state.value.account is CloudAccountState.Unconfigured)
        assertEquals(0, backend.createCalls)
        assertNull(viewModel.state.value.authorizeUrl)
    }

    @Test
    fun initialCreateFailure_isExposedAsActionableFailure() = runTest(dispatcher.scheduler) {
        val backend = FakeBackendGateway().apply {
            createError = BackendApiException("server_error", 500)
        }
        val manager = manager(backend)
        val viewModel = TvCloudBindViewModel(manager)

        viewModel.onActivityCreated()
        runCurrent()

        assertTrue(viewModel.state.value.account is CloudAccountState.Disconnected)
        assertEquals(CloudFailureReason.SERVER, viewModel.state.value.actionFailure)
        assertTrue(!viewModel.state.value.busy)

        backend.createError = null
        viewModel.generateQr()
        runCurrent()
        val state = viewModel.state.value
        assertTrue(state.account is CloudAccountState.Authorizing)
        assertNull(state.actionFailure)
    }
}
