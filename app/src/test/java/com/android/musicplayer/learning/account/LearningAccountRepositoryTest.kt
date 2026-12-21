package com.android.musicplayer.learning.account

import android.app.Application
import android.content.Context
import com.android.musicplayer.data.source.remote.baidu.InMemorySecretStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LearningAccountRepositoryTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient
    private lateinit var api: LearningApiClient
    private lateinit var store: InMemorySecretStore
    private lateinit var repository: LearningAccountRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("meow_learning_account", Context.MODE_PRIVATE)
            .edit().clear().commit()
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient()
        api = LearningApiClient(
            httpClient = httpClient,
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartext = true
        )
        store = InMemorySecretStore()
        repository = LearningAccountRepository(context, api, store)
    }

    @After
    fun tearDown() {
        server.shutdown()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    @Test
    fun `register stores token and consent, updates state, and survives a cached restart`() = runBlocking {
        server.enqueue(jsonResponse(201, registerBody(freeMembership())))

        val result = repository.register(
            "parent@example.com",
            "correct-horse",
            "妈妈",
            LearningConsent.CURRENT_VERSION
        )

        assertTrue(result.isSuccess)
        val state = result.getOrThrow()
        assertFalse(state.loading)
        assertEquals("parent@example.com", state.user?.email)
        assertEquals("妈妈", state.user?.displayName)
        assertFalse(state.isMemberAt(System.currentTimeMillis()))
        assertTrue(repository.hasCurrentConsent())
        assertEquals("token-1", repository.currentToken())
        assertTrue(store.values.containsValue("token-1"))

        // A fresh repository instance restores the cached user and token from storage.
        val restored = LearningAccountRepository(context, api, store)
        assertEquals("parent@example.com", restored.state.value.user?.email)
        assertEquals("token-1", restored.currentToken())
    }

    @Test
    fun `refresh on a 401 revokes the local session and cached profile`() = runBlocking {
        server.enqueue(jsonResponse(201, registerBody(freeMembership())))
        repository.register("parent@example.com", "correct-horse", "妈妈", null)

        server.enqueue(jsonResponse(401, """{"error":"session_unauthorized"}"""))
        val result = repository.refresh()

        assertTrue(result.isFailure)
        assertNull(repository.currentToken())
        assertNull(repository.state.value.user)
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun `logout clears local session even when the server is unreachable`() = runBlocking {
        server.enqueue(jsonResponse(201, registerBody(freeMembership())))
        repository.register("parent@example.com", "correct-horse", "妈妈", null)

        server.enqueue(jsonResponse(500, """{"error":"internal_error"}"""))
        repository.logout()

        assertNull(repository.currentToken())
        assertNull(repository.state.value.user)
    }

    @Test
    fun `redeem extends membership and unlocks the word coach endpoint`() = runBlocking {
        server.enqueue(jsonResponse(201, registerBody(freeMembership())))
        repository.register("parent@example.com", "correct-horse", "妈妈", LearningConsent.CURRENT_VERSION)

        val premium = """{"membership":{"tier":"premium","active":true,"expiresAt":9999999999999}}"""
        server.enqueue(jsonResponse(200, premium))
        val redeemed = repository.redeemMembership("ABCD-EFGH")
        assertTrue(redeemed.isSuccess)
        assertTrue(repository.state.value.isMemberAt(System.currentTimeMillis()))

        server.enqueue(jsonResponse(200, """
            {"word":"apple","meaningZh":"苹果","partOfSpeech":"n.",
             "exampleEn":"I eat an apple.","exampleZh":"我吃一个苹果。","tip":"圆圆的、甜甜的水果"}
        """.trimIndent()))
        val ai = LearningAiRepository(context, api, repository)
        val content = ai.explainWord("apple", "I eat an apple.")
        assertEquals("苹果", content.meaningZh)
        assertEquals("n.", content.partOfSpeech)

        val registerRequest = server.takeRequest()
        assertEquals("/v1/learning/auth/register", registerRequest.path)
        val redeemRequest = server.takeRequest()
        assertEquals("/v1/learning/membership/redeem", redeemRequest.path)
        assertEquals("Bearer token-1", redeemRequest.getHeader("Authorization"))
        val wordRequest = server.takeRequest()
        assertEquals("/v1/learning/ai/word", wordRequest.path)
        assertEquals("Bearer token-1", wordRequest.getHeader("Authorization"))
        assertTrue(wordRequest.body.readUtf8().contains("\"sentence\":\"I eat an apple.\""))
    }

    @Test
    fun `ai is gated by login, consent, membership and configuration before any network call`() = runBlocking {
        val ai = LearningAiRepository(context, api, repository)

        assertEquals("login_required", ai.attemptExplainWord("apple", null).failureCode())

        server.enqueue(jsonResponse(201, registerBody(freeMembership())))
        repository.register("parent@example.com", "correct-horse", "妈妈", null)
        assertFalse(repository.hasCurrentConsent())
        assertEquals("consent_required", ai.attemptExplainWord("apple", null).failureCode())

        repository.acceptConsent()
        assertEquals("membership_required", ai.attemptExplainWord("apple", null).failureCode())
        assertEquals(1, server.requestCount)

        val unconfiguredAi = LearningAiRepository(
            context,
            LearningApiClient(OkHttpClient(), "", allowCleartext = true),
            repository
        )
        assertEquals("not_configured", unconfiguredAi.attemptExplainWord("apple", null).failureCode())
    }

    private suspend fun LearningAiRepository.attemptExplainWord(word: String, sentence: String?): Result<WordCoachContent> =
        runCatching { explainWord(word, sentence) }

    private fun Result<WordCoachContent>.failureCode(): String? =
        (exceptionOrNull() as? LearningAiException)?.code

    private fun registerBody(membership: String): String = """
        {"user":{"id":"u1","email":"parent@example.com","displayName":"妈妈","createdAt":10},
         "session":{"token":"token-1","expiresAt":99},
         "membership":$membership}
    """.trimIndent()

    private fun freeMembership(): String =
        """{"tier":"free","active":false,"expiresAt":null}"""

    private fun jsonResponse(code: Int, body: String): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setBody(body)
}
