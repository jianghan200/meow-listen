package com.android.musicplayer.presentation.learning

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.android.musicplayer.data.model.CloudAudio
import com.android.musicplayer.data.model.CloudDirectoryPage
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.data.model.CloudFilePage
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.CloudHlsPlaylist
import com.android.musicplayer.data.model.CloudSearchResult
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.CloudVideoFolderScanner
import com.android.musicplayer.learning.domain.CloudVideoMetadataReader
import com.android.musicplayer.learning.domain.LessonImportInput
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.RewardItem
import com.android.musicplayer.learning.model.SubtitleCue
import com.android.musicplayer.learning.model.LearningReport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CloudFolderImportTest {

    private val srtBytes = """
        1
        00:00:01,000 --> 00:00:02,000
        Hello cat.

        2
        00:00:03,000 --> 00:00:04,000
        Hello dog.
    """.trimIndent().toByteArray()

    private fun cloudFile(
        dir: String,
        name: String,
        fsId: Long,
        category: Int
    ): CloudFile = CloudFile(
        fsId = fsId,
        fileName = name,
        path = "$dir/$name",
        sizeBytes = 1024L,
        category = category,
        modifiedAtSeconds = 0L
    )

    @Test
    fun cloudFolderPick_importsAllVideosWithMatchedSubtitles() = runBlocking {
        val dir = "/英语动画/Rocket Girl"
        val repository = FakeCloudRepository(
            filesByDir = mapOf(
                dir to listOf(
                    cloudFile(dir, "001.mp4", 101L, 1),
                    cloudFile(dir, "001.en.srt", 201L, 0),
                    cloudFile(dir, "002.mp4", 102L, 1)
                )
            ),
            subtitleBytes = mapOf(201L to srtBytes)
        )
        val lessonRepository = RecordingLessonRepository()
        val appContext = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = VideoImportViewModel(
            appContext = appContext,
            lessonRepository = lessonRepository,
            cloudVideoFolderScanner = CloudVideoFolderScanner(repository),
            cloudVideoMetadataReader = CloudVideoMetadataReader(appContext, repository),
            cloudSubtitleReader = CloudSubtitleReader(repository)
        )

        viewModel.onCloudFolderPicked(CloudFolderPick(path = dir, name = "Rocket Girl"))
        // 扫描跑在 Dispatchers.IO，轮询等待导入完成。
        val deadline = System.currentTimeMillis() + 5_000
        while (viewModel.state.value.importedFolderName == null &&
            System.currentTimeMillis() < deadline
        ) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()

        val state = viewModel.state.value
        assertEquals(null, state.error)
        assertEquals(null, state.loading)
        assertEquals("Rocket Girl", state.importedFolderName)
        assertEquals("baidu:$dir", state.importedFolderKey)
        assertEquals(2, state.importedFolderCount)
        assertEquals(1, state.importedFolderMatchedSubtitles)
        assertEquals(0, state.importedFolderSkipped)

        val imported = lessonRepository.imported
        assertEquals(2, imported.size)
        assertEquals("baidu:$dir", imported[0].folderKey)
        assertEquals("Rocket Girl", imported[0].folderName)
        assertTrue(imported[0].unlockImmediately)
        assertEquals(2, imported[0].cues.size)
        assertEquals(0, imported[1].cues.size)
        assertTrue(imported[0].videoUri.startsWith("baidu://track/"))
        assertNotNull(imported[0].remoteFsId)
    }

    private class FakeCloudRepository(
        private val filesByDir: Map<String, List<CloudFile>>,
        private val subtitleBytes: Map<Long, ByteArray> = emptyMap()
    ) : CloudMusicRepository {
        override suspend fun listFolder(
            path: String,
            start: Int,
            limit: Int
        ): CloudDirectoryPage = throw UnsupportedOperationException()

        override suspend fun listAllTracksInFolder(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun listAllTracksRecursive(path: String): List<CloudAudio> =
            throw UnsupportedOperationException()

        override suspend fun search(
            key: String,
            dir: String,
            recursive: Boolean,
            foldersOnly: Boolean
        ): CloudSearchResult = throw UnsupportedOperationException()

        override suspend fun listFiles(path: String, start: Int, limit: Int): CloudFilePage =
            CloudFilePage(
                folders = emptyList(),
                files = filesByDir[path].orEmpty(),
                hasMore = false,
                nextStart = start
            )

        override suspend fun readFileBytes(
            fsId: Long,
            remotePath: String,
            maxBytes: Long
        ): ByteArray = subtitleBytes[fsId]
            ?: throw IllegalStateException("no bytes for $fsId")

        override suspend fun resolveStreamUrl(
            fsId: Long,
            remotePath: String,
            forceRefresh: Boolean
        ): String = throw UnsupportedOperationException()

        override suspend fun resolveHlsPlaylist(
            fsId: Long,
            remotePath: String,
            transcodeType: String,
            forceRefresh: Boolean
        ): CloudHlsPlaylist = throw UnsupportedOperationException()
    }

    private class RecordingLessonRepository : LessonRepository {
        val imported = mutableListOf<LessonImportInput>()

        override fun observeSummaries(): Flow<List<LessonSummary>> = MutableStateFlow(emptyList())
        override suspend fun getLessonDetail(lessonId: String) = null
        override suspend fun getLessonSummary(lessonId: String): LessonSummary? = null
        override suspend fun importLesson(input: LessonImportInput): String {
            imported += input
            return "lesson-${imported.size}"
        }

        override suspend fun unlockLesson(lessonId: String) = Unit
        override suspend fun grantReward(
            id: String,
            type: String,
            title: String,
            detail: String?,
            stars: Int,
            lessonId: String?
        ): Boolean = true

        override suspend fun spendStars(amount: Int, title: String, detail: String?): Boolean = true
        override suspend fun unlockLessonWithStars(lessonId: String, cost: Int): Boolean = true
        override suspend fun updateThumbnail(lessonId: String, thumbnailPath: String?) = Unit
        override suspend fun replaceSubtitle(
            lessonId: String,
            cues: List<SubtitleCue>,
            source: String
        ) = Unit

        override suspend fun renameLesson(lessonId: String, title: String) = Unit
        override suspend fun deleteLesson(lessonId: String) = Unit
        override suspend fun setCurrentSegment(lessonId: String, index: Int) = Unit
        override suspend fun savePlaybackPosition(lessonId: String, positionMs: Long) = Unit
        override suspend fun getEpisodeQuiz(lessonId: String): List<QuizQuestion> = emptyList()
        override suspend fun completeSegment(
            lessonId: String,
            segmentId: String,
            firstTryCorrect: Int,
            totalQuestions: Int
        ): Boolean = true

        override suspend fun completeEpisode(
            lessonId: String,
            firstTryCorrect: Int,
            totalQuestions: Int
        ): Boolean = true

        override fun observeRewards(): Flow<List<RewardItem>> = MutableStateFlow(emptyList())
        override suspend fun getReport(): LearningReport = throw UnsupportedOperationException()
        override suspend fun startSession(lessonId: String?): String = "session"
        override suspend fun endSession(sessionId: String, activeMillis: Long) = Unit
        override suspend fun touchOpened(lessonId: String) = Unit
        override suspend fun saveRecording(segmentId: String, path: String?) = Unit
        override suspend fun savePronunciation(segmentId: String, score: Int, stars: Int) = Unit
        override suspend fun getNextLessonId(lessonId: String): String? = null
        override suspend fun getAllRewards(): List<RewardItem> = emptyList()
        override suspend fun getUnsyncedRewards(): List<RewardItem> = emptyList()
        override suspend fun markRewardsSynced(ids: List<String>) = Unit
        override suspend fun mergeRewardsFromSync(items: List<RewardItem>) = Unit
    }
}
