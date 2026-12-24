package com.android.musicplayer.presentation.learning

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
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
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityWordReviewBinding
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class WordReviewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWordReviewBinding
    private val viewModel: WordReviewViewModel by viewModel()
    private val sessionTracker: LearningSessionTracker by inject()

    private var lastScrolledKey = ""
    private var reviewAll = false
    private val isTv: Boolean get() = TvMode.isTelevision(this)
    private val tvOptionButtons = mutableListOf<MaterialButton>()
    private var lastTvFocusKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityWordReviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        reviewAll = intent.getBooleanExtra(EXTRA_REVIEW_ALL, false)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.reviewAppBar.updatePadding(top = bars.top)
            binding.reviewScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        binding.reviewToolbar.setNavigationOnClickListener { finish() }

        binding.reviewNext.setOnClickListener { viewModel.next() }
        binding.reviewEmptyBack.setOnClickListener { finish() }
        binding.reviewResultDone.setOnClickListener { finish() }
        if (isTv) {
            TvFocusStyler.install(binding.reviewNext, TvFocusStyler.BUTTON_FOCUS_SCALE)
            TvFocusStyler.install(binding.reviewEmptyBack, TvFocusStyler.BUTTON_FOCUS_SCALE)
            TvFocusStyler.install(binding.reviewResultDone, TvFocusStyler.BUTTON_FOCUS_SCALE)
        }

        viewModel.load(reviewAll)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sessionTracker.onActivityResumed(null)
    }

    override fun onPause() {
        sessionTracker.onActivityPaused()
        super.onPause()
    }

    private fun render(state: WordReviewUiState) {
        binding.reviewLoadingGroup.isVisible = state.loading
        binding.reviewContentGroup.isVisible = !state.loading && !state.empty && !state.finished &&
            !state.loadError
        binding.reviewEmptyGroup.isVisible = state.empty || state.loadError
        binding.reviewResultGroup.isVisible = state.finished

        if (state.finished) {
            renderResult(state)
            applyTvFocus(state)
            return
        }
        if (state.loading || state.empty || state.loadError) {
            applyTvFocus(state)
            return
        }
        renderQuestion(state)
        applyTvFocus(state)
    }

    private fun applyTvFocus(state: WordReviewUiState) {
        if (!isTv) return
        val key = when {
            state.finished -> "finished"
            state.empty || state.loadError -> "empty"
            state.loading -> "loading"
            else -> "${state.index}:${state.answered}:${state.selectedIndex}"
        }
        if (key == lastTvFocusKey) return
        lastTvFocusKey = key
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            when {
                state.finished -> focusTv(binding.reviewResultDone)
                state.empty || state.loadError -> focusTv(binding.reviewEmptyBack)
                state.loading -> Unit
                state.answered -> if (binding.reviewNext.isShown) focusTv(binding.reviewNext)
                else -> tvOptionButtons.firstOrNull()?.let(::focusTv)
            }
        }
    }

    private fun focusTv(view: View) {
        if (!view.isShown) {
            binding.root.post { if (view.isShown) focusTv(view) }
            return
        }
        if (!view.requestFocus()) view.requestFocusFromTouch()
    }

    private fun renderQuestion(state: WordReviewUiState) {
        val question = state.question ?: return
        val total = state.total.coerceAtLeast(1)
        binding.reviewProgress.max = total
        binding.reviewProgress.progress = state.index + 1
        binding.reviewProgressText.text = getString(
            R.string.review_progress,
            state.index + 1,
            state.total
        )
        val word = question.word.orEmpty()
        binding.reviewEmoji.text = state.emojis[word]?.takeIf { it.isNotBlank() }
            ?: word.take(1).uppercase()
        binding.reviewWord.text = word
        binding.reviewQuestion.text = getString(R.string.review_question, word)

        renderOptions(state)
        renderFeedback(state)
        val key = "${state.index}:${state.answered}:${state.selectedIndex}"
        if (state.answered && key != lastScrolledKey) {
            lastScrolledKey = key
            binding.reviewScroll.post {
                binding.reviewScroll.smoothScrollTo(0, binding.reviewFeedback.top)
            }
        } else if (!state.answered) {
            lastScrolledKey = ""
        }
    }

    private fun renderOptions(state: WordReviewUiState) {
        val question = state.question ?: return
        val container = binding.reviewOptions
        container.removeAllViews()
        tvOptionButtons.clear()
        val neutralBg = ContextCompat.getColor(this, R.color.surface_card)
        val neutralStroke = ContextCompat.getColor(this, R.color.stroke_soft)
        val neutralText = ContextCompat.getColor(this, R.color.colorTextPrimary)
        val correctBg = ContextCompat.getColor(this, R.color.video_quiz_correct_bg)
        val correctStroke = ContextCompat.getColor(this, R.color.success)
        val correctText = ContextCompat.getColor(this, R.color.success)
        val wrongBg = ContextCompat.getColor(this, R.color.video_quiz_wrong_bg)
        val wrongStroke = ContextCompat.getColor(this, R.color.destructive)
        val wrongText = ContextCompat.getColor(this, R.color.destructive)
        val labels = intArrayOf(
            R.string.quiz_answer_a,
            R.string.quiz_answer_b,
            R.string.quiz_answer_c,
            R.string.quiz_answer_d
        )
        question.options.forEachIndexed { index, optionText ->
            val option = LayoutInflater.from(this).inflate(
                R.layout.view_quiz_option,
                container,
                false
            ) as MaterialButton
            val label = if (index < labels.size) getString(labels[index]) else ""
            option.text = if (label.isNotEmpty()) "$label. $optionText" else optionText
            val isCorrect = index == question.answerIndex
            when {
                state.answered && isCorrect -> {
                    option.backgroundTintList = ColorStateList.valueOf(correctBg)
                    option.strokeColor = ColorStateList.valueOf(correctStroke)
                    option.setTextColor(correctText)
                }
                state.answered && state.selectedIndex == index -> {
                    option.backgroundTintList = ColorStateList.valueOf(wrongBg)
                    option.strokeColor = ColorStateList.valueOf(wrongStroke)
                    option.setTextColor(wrongText)
                }
                else -> {
                    option.backgroundTintList = ColorStateList.valueOf(neutralBg)
                    option.strokeColor = ColorStateList.valueOf(neutralStroke)
                    option.setTextColor(neutralText)
                }
            }
            option.setOnClickListener {
                if (!state.answered) viewModel.answer(index)
            }
            if (isTv) {
                TvFocusStyler.install(option, 1.03f)
                tvOptionButtons.add(option)
            }
            container.addView(option)
        }
    }

    private fun renderFeedback(state: WordReviewUiState) {
        val question = state.question ?: return
        if (!state.answered) {
            binding.reviewFeedback.isVisible = false
            return
        }
        binding.reviewFeedback.isVisible = true
        binding.reviewFeedback.setBackgroundResource(
            if (state.correct) R.drawable.bg_video_quiz_correct
            else R.drawable.bg_video_quiz_wrong
        )
        val correctAnswer = question.options.getOrNull(question.answerIndex).orEmpty()
        if (state.correct) {
            binding.reviewFeedbackTitle.setText(R.string.review_correct)
            binding.reviewFeedbackBody.text = correctAnswer
            binding.reviewFeedbackBody.isVisible = true
        } else {
            binding.reviewFeedbackTitle.text = getString(R.string.review_wrong, correctAnswer)
            binding.reviewFeedbackBody.isVisible = false
        }
        binding.reviewNext.isVisible = true
        binding.reviewNext.setText(
            if (state.index == state.questions.lastIndex) R.string.review_finish
            else R.string.review_next
        )
    }

    private fun renderResult(state: WordReviewUiState) {
        binding.reviewResultBody.text = getString(
            R.string.review_done_body,
            state.correctCount,
            state.total
        )
    }

    companion object {
        const val EXTRA_REVIEW_ALL = "review_all"
    }
}
