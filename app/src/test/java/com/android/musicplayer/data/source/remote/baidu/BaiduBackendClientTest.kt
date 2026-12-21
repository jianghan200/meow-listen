package com.android.musicplayer.data.source.remote.baidu

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class BaiduBackendClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: BaiduBackendClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = BaiduBackendClient(
            httpClient = OkHttpClient(),
            rawBaseUrl = server.url("/").toString(),
            allowCleartext = true
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun isConfigured_requiresHttpsUnlessExplicitlyAllowedForDebug() {
        assertFalse(BaiduBackendClient(OkHttpClient(), "").isConfigured)
        assertFalse(BaiduBackendClient(OkHttpClient(), "not a url").isConfigured)
        assertFalse(BaiduBackendClient(OkHttpClient(), "http://api.example.com").isConfigured)
        assertTrue(BaiduBackendClient(OkHttpClient(), "https://api.example.com").isConfigured)
        assertTrue(BaiduBackendClient(OkHttpClient(), "http://api.example.com", allowCleartext = true).isConfigured)
    }

    @Test
    fun createSession_postsSecretHashAndParsesAuthorizeUrl() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(201).setBody(
                """{"sessionId":"sess-1","authorizeUrl":"https://api.example.com/oauth/baidu/start?session=sess-1"}"""
            )
        )
        val launch = client.createSession("hash-value")

        assertEquals("sess-1", launch.sessionId)
        assertTrue(launch.authorizeUrl.endsWith("session=sess-1"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions", request.path)
        assertEquals("application/json; charset=utf-8", request.getHeader("Content-Type"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals("""{"secretHash":"hash-value"}""", request.body.readUtf8())
    }

    @Test
    fun fetchToken_sendsSessionSecretHeaderAndParsesPayload() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "sessionId":"sess-1",
                  "accessToken":"access-token",
                  "expiresAt":1780000000000,
                  "scope":"nd_open_read",
                  "authorizedPaths":["/音乐","/故事"],
                  "profile":{"name":"小橘","avatarUrl":"https://example.com/a.png"}
                }
                """.trimIndent()
            )
        )
        val token = client.fetchToken("sess-1", "raw-secret")

        assertEquals("sess-1", token.sessionId)
        assertEquals("access-token", token.accessToken)
        assertEquals(1780000000000L, token.expiresAt)
        assertEquals(listOf("/音乐", "/故事"), token.authorizedPaths)
        assertEquals("小橘", token.profile?.name)
        assertEquals("https://example.com/a.png", token.profile?.avatarUrl)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/sessions/sess-1/token", request.path)
        assertEquals("raw-secret", request.getHeader("X-Meow-Session-Secret"))
    }

    @Test
    fun refreshToken_usesRefreshEndpointAndPreservesErrorMapping() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"accessToken":"new-token","expiresAt":1790000000000,"authorizedPaths":["/音乐"],"profile":null}"""
            )
        )
        val token = client.refreshToken("sess-1", "secret")
        assertEquals("new-token", token.accessToken)
        val request = server.takeRequest()
        assertEquals("/v1/sessions/sess-1/refresh", request.path)
        assertEquals("POST", request.method)
        assertEquals("secret", request.getHeader("X-Meow-Session-Secret"))
    }

    @Test
    fun backendErrors_areExposedAsStableCodesAndStatuses() = runBlocking {
        val cases = listOf(
            Triple(409, "authorization_pending", 409),
            Triple(401, "reauth_required", 401),
            Triple(429, "refresh_in_progress", 429),
            Triple(401, "session_unauthorized", 401),
            Triple(503, "server_misconfigured", 503)
        )
        cases.forEach { (httpStatus, code, expectedStatus) ->
            server.enqueue(MockResponse().setResponseCode(httpStatus).setBody("""{"error":"$code"}"""))
            try {
                client.fetchToken("sess-1", "secret")
                fail("expected BackendApiException for $code")
            } catch (e: BackendApiException) {
                assertEquals(code, e.errorCode)
                assertEquals(expectedStatus, e.httpStatus)
            }
        }
    }

    @Test
    fun nonJsonErrorBody_fallsBackToHttpCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(502).setBody("<html>bad gateway</html>"))
        try {
            client.refreshToken("sess-1", "secret")
            fail("expected BackendApiException")
        } catch (e: BackendApiException) {
            assertEquals("http_502", e.errorCode)
            assertEquals(502, e.httpStatus)
        }
    }

    @Test
    fun deleteSession_usesDeleteAndAccepts204() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        client.deleteSession("sess-1", "secret")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/v1/sessions/sess-1", request.path)
        assertEquals("secret", request.getHeader("X-Meow-Session-Secret"))
    }

    @Test
    fun transportFailure_isWrappedAsBackendTransportException() = runBlocking {
        server.shutdown()
        try {
            client.createSession("hash")
            fail("expected BackendTransportException")
        } catch (e: BackendTransportException) {
            assertNotNull(e.cause)
        }
    }
}
