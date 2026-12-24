package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityLearningHubBinding
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

/**
 * 学习星球：孩子每天打开一次就能看懂——
 * 今天学了多少（英语熏听 / 中文熏听 / 看动画）、离小目标还差多少、
 * 英语时间能换多少中文时间、星星怎么来怎么花、生词本和同步状态。
 */
class LearningHubActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLearningHubBinding
    private val viewModel: LearningHubViewModel by viewModel()
    private val lessonRepository: LessonRepository by inject()
    private val syncManager: LearningSyncManager by inject()
    private val isTv: Boolean get() = TvMode.isTelevision(this)
    private var lastState: LearningHubUiState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityLearningHubBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.learningHubAppBar.updatePadding(top = bars.top)
            binding.learningHubScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.learningHubBack.setOnClickListener { finish() }

        binding.hubStartWatch.setOnClickListener {
            startActivity(Intent(this, VideoLibraryActivity::class.java))
        }
        binding.hubUnlockButton.setOnClickListener {
            val lesson = lastState?.nextLockedLesson
            if (lesson == null) {
                Toast.makeText(this, R.string.learning_hub_no_locked, Toast.LENGTH_SHORT).show()
            } else {
                LessonUnlockDialog.show(this, lesson, lessonRepository)
            }
        }
        binding.hubWordbookManage.setOnClickListener {
            startActivity(Intent(this, WordbookActivity::class.java))
        }
        binding.hubWordbookReview.setOnClickListener {
            val due = lastState?.dueWords ?: 0
            startActivity(
                Intent(this, WordReviewActivity::class.java)
                    .putExtra(WordReviewActivity.EXTRA_REVIEW_ALL, due <= 0)
            )
        }
        binding.hubSyncAction.setOnClickListener { onSyncAction() }
        binding.hubReportButton.setOnClickListener {
            startActivity(Intent(this, ParentReportActivity::class.java))
        }
        if (isTv) setupTvFocus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    lastState = state
                    render(state)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 家长设置里可能刚刚改了目标/兑换开关；重新读取今天的时长账本。
        LearningProgressStore.refresh(this)
        syncManager.requestSync()
    }

    private fun setupTvFocus() {
        listOf<View>(
            binding.learningHubBack,
            binding.hubStartWatch,
            binding.hubUnlockButton,
            binding.hubWordbookManage,
            binding.hubWordbookReview,
            binding.hubSyncAction,
            binding.hubReportButton
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            val current = currentFocus
            if (current != null && current !== binding.learningHubBack && current.isShown) {
                return@post
            }
            val target = binding.hubStartWatch
            if (target.isShown && !target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    private fun render(state: LearningHubUiState) {
        val stats = state.stats
        val englishMinutes = (stats.englishLearningMs / 60_000L).toInt()
        binding.hubHeroTitle.text = if (englishMinutes >= 1) {
            getString(R.string.learning_hub_hero_title, englishMinutes)
        } else {
            getString(R.string.learning_hub_hero_title_under_one)
        }
        val remainingMinutes = ((stats.goalMs - stats.englishLearningMs).coerceAtLeast(0L) + 59_999L) / 60_000L
        val goalTail = if (stats.englishLearningMs >= stats.goalMs) {
            getString(R.string.learning_hub_hero_done)
        } else {
            getString(R.string.learning_hub_hero_remaining, remainingMinutes.toInt().coerceAtLeast(1))
        }
        binding.hubHeroGoal.text = getString(
            R.string.learning_hub_hero_goal,
            stats.englishGoalMinutes,
            goalTail
        )
        binding.hubGoalProgress.progress = stats.goalProgress

        binding.hubStatEnglishValue.text = durationText(stats.englishListenMs)
        binding.hubStatChineseValue.text = durationText(stats.chineseListenMs)
        binding.hubStatVideoValue.text = durationText(stats.videoStudyMs)

        binding.hubExchangeBody.text = when {
            !stats.exchangeEnabled -> getString(R.string.learning_hub_exchange_off)
            stats.chineseListenMs <= 0L && stats.englishLearningMs < 60_000L ->
                getString(R.string.learning_hub_exchange_on_starting)
            stats.chineseListenMs <= 0L -> getString(
                R.string.learning_hub_exchange_on_ready,
                durationText(stats.englishLearningMs),
                durationText(stats.chineseAllowanceMs)
            )
            else -> getString(
                R.string.learning_hub_exchange_on_used,
                durationText(stats.chineseListenMs),
                durationText(stats.remainingChineseExchangeMs)
            )
        }

        binding.hubStarsBalance.text = getString(R.string.learning_hub_stars_balance, state.stars)
        val nextLocked = state.nextLockedLesson
        binding.hubUnlockButton.isEnabled = true
        if (nextLocked != null) {
            binding.hubUnlockButton.alpha = 1f
            binding.hubUnlockButton.text = getString(
                R.string.learning_hub_unlock_next,
                LessonUnlockDialog.UNLOCK_STAR_COST,
                nextLocked.title
            )
        } else {
            binding.hubUnlockButton.alpha = 0.6f
            binding.hubUnlockButton.text = getString(R.string.learning_hub_no_locked)
        }

        binding.hubWordbookSummary.text = if (state.wordCount <= 0) {
            getString(R.string.learning_hub_wordbook_empty)
        } else {
            getString(R.string.learning_hub_wordbook_summary, state.wordCount, state.dueWords)
        }
        binding.hubWordbookReview.isVisible = state.wordCount > 0
        binding.hubWordbookReview.text = if (state.dueWords > 0) {
            getString(R.string.learning_hub_wordbook_review, state.dueWords)
        } else {
            getString(R.string.learning_hub_wordbook_review_all)
        }

        renderSync(state)
    }

    private fun renderSync(state: LearningHubUiState) {
        val loggedIn = state.account.user != null
        binding.hubSyncStatus.text = when {
            !state.sync.online -> getString(R.string.learning_hub_sync_offline)
            !loggedIn -> getString(R.string.learning_hub_sync_logged_out)
            state.sync.syncing -> getString(R.string.learning_hub_sync_syncing)
            state.sync.error -> getString(R.string.learning_hub_sync_error)
            state.sync.lastSyncedAt != null -> getString(
                R.string.learning_hub_sync_done,
                LearningFormat.dateTime(state.sync.lastSyncedAt)
            )
            else -> getString(R.string.learning_hub_sync_waiting)
        }
        binding.hubSyncAction.text = if (!loggedIn) {
            getString(R.string.learning_hub_sync_action_login)
        } else {
            getString(R.string.learning_hub_sync_action_retry)
        }
    }

    private fun onSyncAction() {
        val state = lastState ?: return
        if (state.account.user == null) {
            ParentGate.require(this) {
                startActivity(Intent(this, AccountActivity::class.java))
            }
            return
        }
        if (!state.sync.online) {
            Toast.makeText(this, R.string.learning_hub_sync_offline, Toast.LENGTH_SHORT).show()
            return
        }
        syncManager.requestSync()
        Toast.makeText(this, R.string.learning_hub_sync_syncing, Toast.LENGTH_SHORT).show()
    }

    private fun durationText(millis: Long): String = when {
        millis <= 0L -> getString(R.string.learning_hub_minutes, 0)
        millis < 60_000L -> getString(R.string.learning_hub_minutes_under_one)
        else -> getString(R.string.learning_hub_minutes, (millis / 60_000L).toInt())
    }
}
