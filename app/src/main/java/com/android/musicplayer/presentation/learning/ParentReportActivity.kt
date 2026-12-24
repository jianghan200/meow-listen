package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityParentReportBinding
import com.android.musicplayer.learning.model.LearningReport
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.RewardItem
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvScrollKeys
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class ParentReportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityParentReportBinding
    private val viewModel: ParentReportViewModel by viewModel()
    private lateinit var recentAdapter: ReportLessonAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityParentReportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (isTv) {
            TvFocusStyler.install(
                binding.reportEmpty.emptyStateAction,
                TvFocusStyler.BUTTON_FOCUS_SCALE
            )
            TvScrollKeys.install(binding.reportScroll)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.reportAppBar.updatePadding(top = bars.top)
            binding.reportScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.reportToolbar.setNavigationOnClickListener { finish() }

        recentAdapter = ReportLessonAdapter()
        binding.reportRecentList.layoutManager = LinearLayoutManager(this)
        binding.reportRecentList.adapter = recentAdapter
        binding.reportRecentList.itemAnimator = null

        binding.reportEmpty.emptyStateAction.isVisible = true
        binding.reportEmpty.emptyStateAction.setText(R.string.report_empty_action)
        binding.reportEmpty.emptyStateAction.setOnClickListener { goToLibrary() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    viewModel.state,
                    viewModel.lessons,
                    viewModel.rewards
                ) { state, lessons, rewards -> Triple(state, lessons, rewards) }
                    .collect { (state, lessons, rewards) ->
                        render(state, lessons, rewards)
                    }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.load()
    }

    private fun render(
        state: ParentReportUiState,
        lessons: List<LessonSummary>,
        rewards: List<RewardItem>
    ) {
        val report = state.report
        val loading = state.loading && report == null
        binding.reportLoadingGroup.isVisible = loading
        if (report == null) {
            binding.reportContentGroup.isVisible = false
            binding.reportEmpty.root.isVisible = !loading
            if (state.loadFailed) {
                binding.reportEmpty.emptyStateTitle.setText(R.string.report_load_failed_title)
                binding.reportEmpty.emptyStateDesc.setText(R.string.report_load_failed_body)
                binding.reportEmpty.emptyStateAction.isVisible = false
            }
            return
        }

        val isEmpty = lessons.isEmpty() && report.sessions == 0 &&
            report.wordsAdded == 0 && report.stars == 0
        binding.reportEmpty.root.isVisible = isEmpty
        binding.reportContentGroup.isVisible = !isEmpty
        if (isEmpty) {
            binding.reportEmpty.emptyStateTitle.setText(R.string.report_empty_title)
            binding.reportEmpty.emptyStateDesc.setText(R.string.report_empty_body)
            binding.reportEmpty.emptyStateAction.isVisible = true
            binding.reportEmpty.emptyStateAction.setText(R.string.report_empty_action)
            return
        }

        bindContent(report, lessons, rewards)
    }

    private fun bindContent(
        report: LearningReport,
        lessons: List<LessonSummary>,
        rewards: List<RewardItem>
    ) {
        val b = binding
        b.reportGeneratedChip.text = getString(
            R.string.report_streak
        ) + " " + getString(R.string.report_streak_days, report.streakDays) +
            "  ·  " + getString(
                R.string.report_generated_at,
                LearningFormat.dateTime(System.currentTimeMillis())
            )
        b.reportTimeValue.text = if (report.totalActiveMillis in 1 until 60_000) {
            getString(R.string.report_minutes_under_one)
        } else {
            getString(R.string.report_minutes_format, report.totalActiveMillis / 60_000)
        }
        b.reportSegmentsValue.text = report.segmentsCompleted.toString()
        b.reportStarsValue.text = report.stars.toString()
        b.reportActiveDaysValue.text = report.activeDays.toString()
        b.reportSessionsValue.text = report.sessions.toString()

        b.reportWordsValue.text = getString(R.string.report_words_added, report.wordsAdded)
        b.reportMasteredValue.text = getString(R.string.report_words_mastered, report.wordsMastered)
        b.reportDueValue.text = getString(R.string.report_words_due, report.dueWords)
        b.reportMasteryBar.max = report.wordsAdded.coerceAtLeast(1)
        b.reportMasteryBar.progress = report.wordsMastered.coerceIn(0, b.reportMasteryBar.max)

        val recent = lessons
            .filter { it.lastOpenedAt != null }
            .sortedByDescending { it.lastOpenedAt }
            .take(3)
        recentAdapter.submitList(recent)
        b.reportRecentList.isVisible = recent.isNotEmpty()
        b.reportRecentEmpty.isVisible = recent.isEmpty()

        val badges = rewards.filter { it.type == "BADGE" }
        b.reportBadgesLabel.isVisible = badges.isNotEmpty()
        b.reportBadgesScroll.isVisible = badges.isNotEmpty()
        b.reportBadgesRow.removeAllViews()
        badges.forEach { badge ->
            b.reportBadgesRow.addView(badgeChip("★ ${badge.title}"))
        }
    }

    private fun badgeChip(text: String): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(context, R.color.colorTextPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
            setBackgroundResource(R.drawable.bg_meow_chip)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (44 * density).toInt()
            setPadding(
                (12 * density).toInt(),
                (8 * density).toInt(),
                (12 * density).toInt(),
                (8 * density).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (8 * density).toInt() }
        }
    }

    private fun goToLibrary() {
        startActivity(
            Intent(this, VideoLibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }
}
