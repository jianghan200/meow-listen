package com.android.musicplayer.di.module

import android.content.Context
import androidx.room.Room
import com.android.musicplayer.BuildConfig
import com.android.musicplayer.learning.account.LearningAccountRepository
import com.android.musicplayer.learning.account.LearningAiRepository
import com.android.musicplayer.learning.account.LearningApiClient
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.CloudVideoFolderScanner
import com.android.musicplayer.learning.domain.CloudVideoMetadataReader
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.data.local.LEARNING_MIGRATION_1_2
import com.android.musicplayer.learning.data.local.LEARNING_MIGRATION_2_3
import com.android.musicplayer.learning.data.local.LEARNING_MIGRATION_3_4
import com.android.musicplayer.learning.data.local.LearningDatabase
import com.android.musicplayer.learning.data.repository.LessonRepositoryImpl
import com.android.musicplayer.learning.data.repository.WordbookRepositoryImpl
import com.android.musicplayer.learning.domain.AssetLexicon
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.Lexicon
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.media.CloudVideoStreamResolver
import com.android.musicplayer.learning.media.LearningMediaCapture
import com.android.musicplayer.presentation.learning.AccountViewModel
import com.android.musicplayer.presentation.learning.CloudVideoPickerViewModel
import com.android.musicplayer.presentation.learning.LearningHubViewModel
import com.android.musicplayer.presentation.learning.ParentReportViewModel
import com.android.musicplayer.presentation.learning.RewardsViewModel
import com.android.musicplayer.presentation.learning.VideoImportViewModel
import com.android.musicplayer.presentation.learning.VideoLessonViewModel
import com.android.musicplayer.presentation.learning.VideoLibraryViewModel
import com.android.musicplayer.presentation.learning.VideoQuizViewModel
import com.android.musicplayer.presentation.learning.WordReviewViewModel
import com.android.musicplayer.presentation.learning.WordbookViewModel
import org.koin.android.ext.koin.androidContext
import okhttp3.OkHttpClient
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

val LearningModule = module {
    single { createLearningDatabase(androidContext()) }
    single { get<LearningDatabase>().lessonDao }
    single { get<LearningDatabase>().segmentDao }
    single { get<LearningDatabase>().lessonProgressDao }
    single { get<LearningDatabase>().segmentProgressDao }
    single { get<LearningDatabase>().wordDao }
    single { get<LearningDatabase>().rewardDao }
    single { get<LearningDatabase>().learningSessionDao }
    single<Lexicon> { AssetLexicon(androidContext().assets) }
    single<LessonRepository> {
        LessonRepositoryImpl(
            db = get(),
            lessonDao = get(),
            segmentDao = get(),
            lessonProgressDao = get(),
            segmentProgressDao = get(),
            rewardDao = get(),
            sessionDao = get(),
            wordDao = get(),
            lexicon = get()
        )
    }
    single<WordbookRepository> {
        WordbookRepositoryImpl(
            wordDao = get(),
            lexicon = get()
        )
    }

    single(named("learningHttp")) {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(240, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    single {
        LearningApiClient(
            httpClient = get(named("learningHttp")),
            rawBaseUrl = BuildConfig.BAIDU_BACKEND_BASE_URL,
            allowCleartext = BuildConfig.DEBUG
        )
    }
    single {
        LearningAccountRepository(
            context = androidContext(),
            api = get(),
            secureStore = get()
        )
    }
    single {
        LearningAiRepository(
            context = androidContext(),
            api = get(),
            accountRepository = get()
        )
    }
    single {
        LearningSyncManager(
            context = androidContext(),
            api = get(),
            accountRepository = get(),
            wordbookRepository = get(),
            lessonRepository = get()
        )
    }
    single { LearningSessionTracker(repository = get()) }
    single { LearningMediaCapture(context = androidContext(), cloudRepository = get(), wordbookRepository = get()) }
    single { CloudVideoStreamResolver(context = androidContext(), cloudRepository = get()) }
    single { CloudVideoMetadataReader(context = androidContext(), cloudRepository = get()) }
    single { CloudSubtitleReader(cloudRepository = get()) }
    single { CloudVideoFolderScanner(cloudRepository = get()) }

    viewModel { VideoLibraryViewModel(get(), get(), get()) }
    viewModel { VideoImportViewModel(androidContext(), get(), get(), get(), get()) }
    viewModel { CloudVideoPickerViewModel(androidContext(), get(), get()) }
    viewModel { VideoLessonViewModel(get(), get()) }
    viewModel { VideoQuizViewModel(get()) }
    viewModel { WordbookViewModel(get(), get()) }
    viewModel { WordReviewViewModel(get(), get()) }
    viewModel { LearningHubViewModel(androidContext(), get(), get(), get(), get()) }
    viewModel { ParentReportViewModel(get()) }
    viewModel { AccountViewModel(get(), get()) }
    viewModel { RewardsViewModel(get(), get()) }
}

private fun createLearningDatabase(context: Context): LearningDatabase =
    Room.databaseBuilder(
        context,
        LearningDatabase::class.java,
        LearningDatabase.DB_NAME
    )
        .addMigrations(LEARNING_MIGRATION_1_2, LEARNING_MIGRATION_2_3, LEARNING_MIGRATION_3_4)
        .build()
