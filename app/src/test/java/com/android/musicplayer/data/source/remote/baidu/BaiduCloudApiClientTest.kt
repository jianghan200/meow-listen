package com.android.musicplayer.data.source.remote.baidu

import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFailureReason
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class BaiduCloudApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: BaiduCloudApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = BaiduCloudApiClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun listFolder_parsesResponseAndSendsExpectedQuery() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {"errno":0,"list":[
                  {"fs_id":11,"path":"/音乐/周杰伦","server_filename":"周杰伦","size":0,"isdir":1},
                  {"fs_id":22,"path":"/音乐/七里香.flac","server_filename":"七里香.flac","size":40000000,"isdir":0,"category":2,"server_mtime":1700000000}
                ]}
                """.trimIndent()
            )
        )
        // 客户端把主机写死为 pan.baidu.com；用拦截器把请求改到 MockWebServer。
        val recordingClient = BaiduCloudApiClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.newBuilder()
                    .scheme(server.url("/").scheme)
                    .host(server.url("/").host)
                    .port(server.url("/").port)
                    .build()
                chain.proceed(request.newBuilder().url(url).build())
            }.build()
        )

        val response = recordingClient.listFolder("token with/special", "/音乐/周杰伦", 0, 200)
        assertEquals(0, response.errno)
        assertEquals(2, response.list!!.size)
        val request = server.takeRequest()
        val url = request.requestUrl!!
        assertEquals("/rest/2.0/xpan/file", url.encodedPath)
        assertEquals("GET", request.method)
        assertEquals("list", url.queryParameter("method"))
        assertEquals("token with/special", url.queryParameter("access_token"))
        assertEquals("/音乐/周杰伦", url.queryParameter("dir"))
        assertEquals("0", url.queryParameter("start"))
        assertEquals("200", url.queryParameter("limit"))
        assertEquals("pan.baidu.com", request.getHeader("User-Agent"))
        assertEquals("application/json", request.getHeader("Accept"))
    }

    @Test
    fun fileMetas_requestsDlinkAndParsesIt() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"errno":0,"list":[{"fs_id":33,"dlink":"https://d.pcs.baidu.com/file/abc?sign=xyz"}]}"""
            )
        )
        val recordingClient = interceptingClient()
        val metas = recordingClient.fileMetas("tok", listOf(33L, 44L))

        assertEquals(1, metas.size)
        assertEquals(33L, metas.first().fsId)
        assertEquals("https://d.pcs.baidu.com/file/abc?sign=xyz", metas.first().dlink)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/rest/2.0/xpan/multimedia", url.encodedPath)
        assertEquals("filemetas", url.queryParameter("method"))
        assertEquals("[33,44]", url.queryParameter("fsids"))
        assertEquals("1", url.queryParameter("dlink"))
        assertEquals("tok", url.queryParameter("access_token"))
    }

    @Test
    fun fileMetas_emptyIdsSkipsNetwork() = runBlocking {
        val result = client.fileMetas("tok", emptyList())
        assertTrue(result.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun searchFiles_sendsScopedRecursiveQueryAndParsesFolders() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"errno":0,"list":[{"fs_id":55,"path":"/音乐/英文/国学","server_filename":"国学","size":0,"isdir":1}]}"""
            )
        )
        val recordingClient = interceptingClient()
        val response = recordingClient.searchFiles("tok", "国学 儿歌", "/音乐/英文", 1, 0, 100)

        assertEquals(1, response.list!!.size)
        assertEquals(1, response.list!!.first().isDir)
        val request = server.takeRequest()
        val url = request.requestUrl!!
        assertEquals("/rest/2.0/xpan/file", url.encodedPath)
        assertEquals("search", url.queryParameter("method"))
        assertEquals("tok", url.queryParameter("access_token"))
        assertEquals("国学 儿歌", url.queryParameter("key"))
        assertEquals("/音乐/英文", url.queryParameter("dir"))
        assertEquals("1", url.queryParameter("recursion"))
        assertEquals("0", url.queryParameter("page"))
        assertEquals("100", url.queryParameter("num"))
    }

    @Test
    fun xpanErrno_mapsToUserRelevantFailureReasons() = runBlocking {
        val cases = listOf(
            20016 to CloudFailureReason.AUTH_REQUIRED,
            20017 to CloudFailureReason.AUTH_REQUIRED,
            -6 to CloudFailureReason.AUTH_REQUIRED,
            31045 to CloudFailureReason.AUTH_REQUIRED,
            20011 to CloudFailureReason.QUOTA,
            20012 to CloudFailureReason.QUOTA,
            20013 to CloudFailureReason.QUOTA,
            -7 to CloudFailureReason.PERMISSION,
            31064 to CloudFailureReason.PERMISSION,
            -9 to CloudFailureReason.NOT_FOUND,
            31066 to CloudFailureReason.NOT_FOUND,
            12345 to CloudFailureReason.SERVER
        )
        val recordingClient = interceptingClient()
        cases.forEach { (errno, expected) ->
            server.enqueue(MockResponse().setBody("""{"errno":$errno}"""))
            try {
                recordingClient.listFolder("tok", "/", 0, 10)
                fail("expected CloudException for errno=$errno")
            } catch (e: CloudException) {
                assertEquals("errno=$errno", expected, e.reason)
                assertEquals(errno, e.apiErrno)
            }
        }
    }

    @Test
    fun httpErrors_mapWithoutLeakingResponseBody() = runBlocking {
        val cases = listOf(
            401 to CloudFailureReason.AUTH_REQUIRED,
            403 to CloudFailureReason.PERMISSION,
            404 to CloudFailureReason.NOT_FOUND,
            429 to CloudFailureReason.QUOTA,
            503 to CloudFailureReason.SERVER
        )
        val recordingClient = interceptingClient()
        cases.forEach { (status, expected) ->
            server.enqueue(
                MockResponse().setResponseCode(status).setBody("""{"errno":0,"message":"token=secret"}""")
            )
            try {
                recordingClient.listFolder("tok", "/", 0, 10)
                fail("expected CloudException for HTTP $status")
            } catch (e: CloudException) {
                assertEquals(expected, e.reason)
                assertEquals("http_$status", e.apiMessage)
                assertTrue(e.message!!.contains("secret").not())
            }
        }
    }

    @Test
    fun invalidJson_throwsServerFailure() = runBlocking {
        server.enqueue(MockResponse().setBody("not-json"))
        val recordingClient = interceptingClient()
        try {
            recordingClient.listFolder("tok", "/", 0, 10)
            fail("expected CloudException")
        } catch (e: CloudException) {
            assertEquals(CloudFailureReason.SERVER, e.reason)
            assertEquals("invalid_json", e.apiMessage)
        }
    }

    private fun interceptingClient(): BaiduCloudApiClient =
        BaiduCloudApiClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val base = server.url("/")
                val url = request.url.newBuilder()
                    .scheme(base.scheme)
                    .host(base.host)
                    .port(base.port)
                    .build()
                chain.proceed(request.newBuilder().url(url).build())
            }.build()
        )
}
