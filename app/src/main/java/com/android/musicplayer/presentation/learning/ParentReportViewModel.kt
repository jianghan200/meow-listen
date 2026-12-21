package com.android.musicplayer.presentation.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LearningReport
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.RewardItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ParentReportUiState(
    val loading: Boolean = true,
    val report: LearningReport? = null,
    val loadFailed: Boolean = false
)

class ParentReportViewModel(
    private val repository: LessonRepository
) : ViewModel() {

    private val _state = MutableStateFlow(ParentReportUiState())
    val state: StateFlow<ParentReportUiState> = _state.asStateFlow()

    val lessons: StateFlow<List<LessonSummary>> = repository.observeSummaries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val rewards: StateFlow<List<RewardItem>> = repository.observeRewards()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.report == null, loadFailed = false) }
            try {
                val report = repository.getReport()
                _state.value = ParentReportUiState(loading = false, report = report)
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, loadFailed = true) }
            }
        }
    }
}
