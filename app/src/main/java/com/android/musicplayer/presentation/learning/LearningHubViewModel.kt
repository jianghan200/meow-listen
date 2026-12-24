package com.android.musicplayer.presentation.learning

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.LearningAccountRepository
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.account.SyncUiState
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.learning.progress.TodayLearningStats
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class LearningHubUiState(
    val stats: TodayLearningStats = TodayLearningStats(),
    val stars: Int = 0,
    val wordCount: Int = 0,
    val dueWords: Int = 0,
    val nextLockedLesson: LessonSummary? = null,
    val account: AccountState = AccountState(loading = false),
    val sync: SyncUiState = SyncUiState()
)

private data class HubLibraryState(
    val lessons: List<LessonSummary>,
    val stars: Int,
    val wordCount: Int,
    val dueWords: Int
)

private data class HubRuntimeState(
    val account: AccountState,
    val sync: SyncUiState,
    val stats: TodayLearningStats
)

class LearningHubViewModel(
    @Suppress("unused") private val appContext: Context,
    lessonRepository: LessonRepository,
    wordbookRepository: WordbookRepository,
    accountRepository: LearningAccountRepository,
    syncManager: LearningSyncManager
) : ViewModel() {

    private val libraryFlow = combine(
        lessonRepository.observeSummaries(),
        lessonRepository.observeRewards(),
        wordbookRepository.observeWords(),
        wordbookRepository.observeDueCount()
    ) { lessons, rewards, words, dueWords ->
        HubLibraryState(
            lessons = lessons,
            stars = rewards.sumOf { it.stars }.coerceAtLeast(0),
            wordCount = words.size,
            dueWords = dueWords
        )
    }

    private val runtimeFlow = combine(
        accountRepository.state,
        syncManager.state,
        LearningProgressStore.state
    ) { account, sync, stats ->
        HubRuntimeState(account = account, sync = sync, stats = stats)
    }

    val state: StateFlow<LearningHubUiState> = combine(libraryFlow, runtimeFlow) { library, runtime ->
        LearningHubUiState(
            stats = runtime.stats,
            stars = library.stars,
            wordCount = library.wordCount,
            dueWords = library.dueWords,
            nextLockedLesson = library.lessons.firstOrNull {
                !it.unlocked && it.status == LessonStatus.READY
            },
            account = runtime.account,
            sync = runtime.sync
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        LearningHubUiState()
    )
}
