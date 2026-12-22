package com.android.musicplayer.learning.account

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.data.source.remote.baidu.InMemorySecretStore
import com.android.musicplayer.learning.data.local.LearningDatabase
import com.android.musicplayer.learning.data.local.RewardEntity
import com.android.musicplayer.learning.data.repository.LessonRepositoryImpl
import com.android.musicplayer.learning.data.repository.WordbookRepositoryImpl
import com.android.musicplayer.learning.domain.InMemoryLexicon
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.WordContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LearningSyncManagerTest {

    private lateinit var context: Context
    private lateinit var db: LearningDatabase
    private lateinit var lessons: LessonRepositoryImpl
    private lateinit var words: WordbookRepositoryImpl
    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient

    private val lexicon = InMemoryLexicon(
        listOf(
            LexiconEntry("cat", "kæt", "猫", "🐱", 2, "n.", listOf("cats")),
            LexiconEntry("apple", "æpl", "苹果", "🍎", 2, "n.", listOf("apples"))
        )
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("meow_learning_account", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("meow_learning_sync", Context.MODE_PRIVATE)
            .edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, LearningDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        lessons = LessonRepositoryImpl(
            db = db,
            lessonDao = db.lessonDao,
            segmentDao = db.segmentDao,
            lessonProgressDao = db.lessonProgressDao,
            segmentProgressDao = db.segmentProgressDao,
            rewardDao = db.rewardDao,
            sessionDao = db.learningSessionDao,
            wordDao = db.wordDao,
            lexicon = lexicon
        )
        words = WordbookRepositoryImpl(wordDao = db.wordDao, lexicon = lexicon)
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
        db.close()
    }

    @Test
    fun `sync pushes the merged snapshot, records last sync, and emits local rewards once`() = runBlocking {
        val api = LearningApiClient(
            httpClient = httpClient,
            rawBaseUrl = server.url("/").toString().trimEnd('/'),
            allowCleartext = true
        )
        val account = LearningAccountRepository(context, api, InMemorySecretStore())
        server.enqueue(jsonResponse(201, """
            {"user":{"id":"u1","email":"parent@example.com","displayName":"妈妈","createdAt":10},
             "session":{"token":"token-1","expiresAt":99},
             "membership":{"tier":"premium","active":true,"expiresAt":9999999999999}}
        """.trimIndent()))
        assertTrue(account.register("parent@example.com", "correct-horse", "妈妈", "2026-12").isSuccess)

        // One local word and one local, not-yet-emitted reward.
        assertTrue(
            words.addWord(
                LexiconEntry("cat", "kæt", "猫", "🐱", 2, "n."),
                "The cat is happy.",
                "猫很开心。",
                "lesson-1",
                WordContext(
                    lessonId = "lesson-1",
                    lessonTitle = "Cat Lesson",
                    startMs = 1_000L,
                    endMs = 2_000L,
                    imagePath = "/private/frame.jpg",
                    audioPath = "/private/clip.m4a"
                )
            )
        )
        db.rewardDao.insertAll(
            listOf(
                RewardEntity(
                    id = "seg:r1",
                    type = "STAR",
                    title = "完成第 1 段",
                    stars = 3,
                    lessonId = "lesson-1",
                    createdAt = 1_700_000_000_000L
                )
            )
        )

        // GET empty, PUT succeeds, then rewards/emit accepts the local reward.
        server.enqueue(jsonResponse(200, """{"revision":0,"updatedAt":null,"data":null}"""))
        server.enqueue(jsonResponse(200, """{"revision":1,"updatedAt":1700000000001}"""))
        server.enqueue(jsonResponse(200, """{"accepted":1}"""))

        val sync = LearningSyncManager(context, api, account, words, lessons)
        sync.requestSync()
        val synced = withTimeout(5_000) {
            sync.state.filter { !it.syncing && it.lastSyncedAt != null }.first()
        }
        assertEquals(1_700_000_000_001L, synced.lastSyncedAt)

        val registerRequest = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(registerRequest)
        val getRequest = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(getRequest)
        assertEquals("GET", getRequest!!.method)
        assertEquals("/v1/learning/sync", getRequest.path)
        assertEquals("Bearer token-1", getRequest.getHeader("Authorization"))

        val putRequest = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(putRequest)
        assertEquals("PUT", putRequest!!.method)
        assertEquals("/v1/learning/sync", putRequest.path)
        val putBody = putRequest.body.readUtf8()
        assertTrue(putBody.contains("\"baseRevision\":0"))
        assertTrue(putBody.contains("\"schemaVersion\":1"))
        assertTrue(putBody.contains("\"word\":\"cat\""))
        assertTrue(putBody.contains("\"id\":\"seg:r1\""))
        // Local media snapshot paths stay on-device and are not uploaded in the sync snapshot.
        assertTrue(!putBody.contains("contextImagePath"))
        assertTrue(!putBody.contains("contextAudioPath"))
        assertTrue(!putBody.contains("/private/frame.jpg"))
        assertTrue(!putBody.contains("/private/clip.m4a"))

        val emitRequest = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(emitRequest)
        assertEquals("POST", emitRequest!!.method)
        assertEquals("/v1/learning/rewards/emit", emitRequest.path)
        assertEquals("Bearer token-1", emitRequest.getHeader("Authorization"))
        assertTrue(emitRequest.body.readUtf8().contains("\"id\":\"seg:r1\""))

        withTimeout(5_000) {
            while (lessons.getUnsyncedRewards().isNotEmpty()) delay(20)
        }
        assertTrue(lessons.getUnsyncedRewards().isEmpty())
    }

    private fun jsonResponse(code: Int, body: String): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setBody(body)
}
