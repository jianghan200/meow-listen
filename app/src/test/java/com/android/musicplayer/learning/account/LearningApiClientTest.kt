package com.android.musicplayer.learning.account

import com.android.musicplayer.learning.model.SubtitleCue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LearningApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: LearningApiClient
    private lateinit var httpClient: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient()
        client = LearningApiClient(
            httpClient = httpClient,
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartext = true
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    @Test
    fun `register posts credentials and consent then parses account and session`() = runBlocking {
        server.enqueue(jsonResponse(201, """
            {"user":{"id":"u1","email":"parent@example.com","displayName":"妈妈","createdAt":10},
             "session":{"token":"token-1","expiresAt":99},
             "membership":{"tier":"free","active":false,"expiresAt":null}}
        """.trimIndent()))

        val response = client.register(
            email = "parent@example.com",
            password = "correct-horse",
            displayName = "妈妈",
            consentVersion = "2026-12"
        )

        assertEquals("u1", response.user.id)
        assertEquals("妈妈", response.user.displayName)
        assertEquals("token-1", response.session.token)
        assertFalse(response.membership.active)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/learning/auth/register", request.path)
        assertEquals(null, request.getHeader("Authorization"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"email\":\"parent@example.com\""))
        assertTrue(body.contains("\"consentVersion\":\"2026-12\""))
    }

    @Test
    fun `me and logout send the bearer token`() = runBlocking {
        server.enqueue(jsonResponse(200, """
            {"user":{"id":"u1","email":"parent@example.com","displayName":"妈妈","createdAt":10},
             "membership":{"tier":"premium","active":true,"expiresAt":9999999999999}}
        """.trimIndent()))
        server.enqueue(MockResponse().setResponseCode(204))

        val me = client.me("secret-token")
        assertTrue(me.membership.active)
        val meRequest = server.takeRequest()
        assertEquals("GET", meRequest.method)
        assertEquals("/v1/learning/me", meRequest.path)
        assertEquals("Bearer secret-token", meRequest.getHeader("Authorization"))

        client.logout("secret-token")
        val logoutRequest = server.takeRequest()
        assertEquals("POST", logoutRequest.method)
        assertEquals("/v1/learning/auth/logout", logoutRequest.path)
        assertEquals("Bearer secret-token", logoutRequest.getHeader("Authorization"))
    }

    @Test
    fun `api error codes are surfaced without parsing a success body`() = runBlocking {
        server.enqueue(jsonResponse(401, """{"error":"invalid_credentials"}"""))
        val error = runCatching { client.login("parent@example.com", "wrong-password") }
            .exceptionOrNull()
        assertTrue(error is LearningApiException)
        assertEquals("invalid_credentials", (error as LearningApiException).errorCode)
        assertEquals(401, error.httpStatus)
    }

    @Test
    fun `sync conflict exposes the server revision and snapshot`() = runBlocking {
        server.enqueue(jsonResponse(409, """
            {"error":"sync_conflict","revision":4,"updatedAt":12345,
             "data":{"schemaVersion":1,"words":[],"rewards":[]}}
        """.trimIndent()))

        val error = runCatching {
            client.syncPut("token-1", 3, SyncSnapshot())
        }.exceptionOrNull()

        assertTrue(error is LearningSyncConflictException)
        error as LearningSyncConflictException
        assertEquals(4, error.revision)
        assertEquals(12345L, error.updatedAt)
        assertNotNull(error.data)
        assertEquals(0, error.data?.words?.size)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/v1/learning/sync", request.path)
        assertTrue(request.body.readUtf8().contains("\"baseRevision\":3"))
    }

    @Test
    fun `transcribe sends only an audio multipart and parses cues`() = runBlocking {
        server.enqueue(jsonResponse(200, """
            {"cues":[{"startMs":0,"endMs":2500,"text":"Hello!"}]}
        """.trimIndent()))
        val audio = File.createTempFile("clip", ".m4a")
        audio.writeBytes(byteArrayOf(1, 2, 3))
        try {
            val cues = client.transcribe("token-1", audio)
            assertEquals(listOf(SubtitleCue(0, 2500, "Hello!")), cues)
            val request = server.takeRequest()
            assertEquals("/v1/learning/ai/transcribe", request.path)
            assertEquals("Bearer token-1", request.getHeader("Authorization"))
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("name=\"audio\""))
            assertTrue(body.contains("name=\"language\""))
            assertTrue(body.contains("en"))
        } finally {
            audio.delete()
        }
    }

    @Test
    fun `game binding status is parsed for a logged-in account`() = runBlocking {
        server.enqueue(jsonResponse(200, """{"linked":true,"gamePlayerId":"player-1"}"""))
        val status = client.gameStatus("token-1")
        assertTrue(status.linked)
        assertEquals("player-1", status.gamePlayerId)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/learning/integration/status", request.path)
        assertEquals("Bearer token-1", request.getHeader("Authorization"))
    }

    @Test
    fun `an unconfigured base url fails before touching the network`() = runBlocking {
        val unconfigured = LearningApiClient(OkHttpClient(), "", allowCleartext = true)
        assertFalse(unconfigured.isConfigured)
        val error = runCatching { unconfigured.login("parent@example.com", "password123") }
            .exceptionOrNull()
        assertTrue(error is LearningApiException)
        assertEquals("not_configured", (error as LearningApiException).errorCode)
        assertEquals(0, server.requestCount)
        unconfigured.let { }
    }

    private fun jsonResponse(code: Int, body: String): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setBody(body)
}
