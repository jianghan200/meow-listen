package com.android.musicplayer.presentation.learning

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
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
import com.android.musicplayer.databinding.ActivityVideoQuizBinding
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.learning.model.QuizQuestionType
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class VideoQuizActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoQuizBinding
    private val viewModel: VideoQuizViewModel by viewModel()
    private val sessionTracker: LearningSessionTracker by inject()

    private var lessonId: String = ""
    private var segmentId: String? = null
    private var mode: QuizMode = QuizMode.SEGMENT
    private var saveErrorShown = false
    private var lastScrollKey = ""
    private val isTv: Boolean get() = TvMode.isTelevision(this)
    private val tvOptionButtons = mutableListOf<MaterialButton>()
    private var lastTvFocusKey: String? = null

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val state = viewModel.state.value
            if (state.loading || state.finished || state.empty || state.loadError) {
                finish()
            } else {
                confirmExit()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv_Quiz)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoQuizBinding.inflate(layoutInflater)
        setContentView(binding.root)

        lessonId = intent.getStringExtra(EXTRA_LESSON_ID).orEmpty()
        segmentId = intent.getStringExtra(EXTRA_SEGMENT_ID)
        mode = runCatching {
            QuizMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: QuizMode.SEGMENT.name)
        }.getOrDefault(QuizMode.SEGMENT)
        if (lessonId.isBlank()) {
            finish()
            return
        }

        binding.quizToolbar.title = getString(
            if (mode == QuizMode.EPISODE) R.string.quiz_title_episode
            else R.string.quiz_title_segment
        )
        binding.quizToolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.quizAppBar.updatePadding(top = bars.top)
            binding.quizScroll.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.quizNext.setOnClickListener { viewModel.nextQuestion() }
        binding.quizResultDone.setOnClickListener { finish() }
        binding.quizEmptyBack.setOnClickListener { finish() }
        if (isTv) setupTvMode()

        viewModel.start(lessonId, segmentId, mode)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sessionTracker.onActivityResumed(lessonId)
    }

    override fun onPause() {
        sessionTracker.onActivityPaused()
        super.onPause()
    }

    private fun setupTvMode() {
        TvFocusStyler.install(binding.quizNext, TvFocusStyler.BUTTON_FOCUS_SCALE)
        TvFocusStyler.install(binding.quizResultDone, TvFocusStyler.BUTTON_FOCUS_SCALE)
        TvFocusStyler.install(binding.quizEmptyBack, TvFocusStyler.BUTTON_FOCUS_SCALE)
    }

    private fun render(state: VideoQuizUiState) {
        binding.quizLoadingGroup.isVisible = state.loading
        binding.quizContentGroup.isVisible = !state.loading && !state.empty && !state.finished && !state.loadError
        binding.quizEmptyGroup.isVisible = state.empty || state.loadError
        binding.quizResultGroup.isVisible = state.finished

        if (state.loadError) {
            binding.quizEmptyBack.isVisible = true
        }
        if (state.saveError && !saveErrorShown) {
            saveErrorShown = true
            showSaveErrorDialog()
        }
        if (state.finished) {
            renderResult(state)
            applyTvFocus(state)
            return
        }
        if (state.loading || state.empty || state.loadError) {
            applyTvFocus(state)
            return
        }

        val question = state.question ?: return
        val total = state.total.coerceAtLeast(1)
        binding.quizProgress.max = total
        binding.quizProgress.progress = state.index + 1
        binding.quizProgressText.text = getString(
            R.string.quiz_progress,
            state.index + 1,
            state.total
        )
        binding.quizQuestionType.text = getString(
            if (mode == QuizMode.EPISODE) R.string.quiz_kind_challenge
            else R.string.quiz_kind_practice,
            when (question.type) {
                QuizQuestionType.WORD_MEANING -> getString(R.string.quiz_type_word_meaning)
                QuizQuestionType.MEANING_TO_WORD -> getString(R.string.quiz_type_meaning_to_word)
                QuizQuestionType.SENTENCE_BLANK -> getString(R.string.quiz_type_sentence_blank)
            }
        )
        binding.quizPrompt.text = question.prompt

        val example = question.exampleSentence?.takeIf { it.isNotBlank() }
        val showExample = example != null && question.type == QuizQuestionType.WORD_MEANING
        binding.quizExample.isVisible = showExample
        if (showExample) {
            val translation = question.exampleTranslation?.takeIf { it.isNotBlank() }
            binding.quizExample.text = if (translation != null) "$example\n$translation" else example
        }

        renderOptions(state)
        renderFeedback(state)

        val scrollKey = "${state.index}:${state.selectedIndex}:${state.answeredCorrectly}:${state.wrongAttempts}"
        if (state.selectedIndex != null && scrollKey != lastScrollKey) {
            lastScrollKey = scrollKey
            binding.quizScroll.post {
                binding.quizScroll.smoothScrollTo(0, binding.quizFeedback.top)
            }
        } else if (state.selectedIndex == null) {
            lastScrollKey = ""
        }
        applyTvFocus(state)
    }

    private fun applyTvFocus(state: VideoQuizUiState) {
        if (!isTv) return
        val key = when {
            state.finished -> "finished"
            state.empty || state.loadError -> "empty"
            state.loading -> "loading"
            else -> "${state.index}:${state.selectedIndex}:${state.answeredCorrectly}:${state.saving}"
        }
        if (key == lastTvFocusKey) return
        lastTvFocusKey = key
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            when {
                state.finished -> focusTv(binding.quizResultDone)
                state.empty || state.loadError -> focusTv(binding.quizEmptyBack)
                state.loading -> Unit
                state.answeredCorrectly -> focusTv(binding.quizNext)
                state.selectedIndex != null -> tvOptionButtons.getOrNull(state.selectedIndex)
                    ?.let(::focusTv)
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

    private fun showTvDialogFocus(dialog: AlertDialog, positive: Boolean) {
        if (!isTv) return
        dialog.window?.decorView?.post {
            val which = if (positive) DialogInterface.BUTTON_POSITIVE else DialogInterface.BUTTON_NEGATIVE
            dialog.getButton(which)?.let(::focusTv)
        }
    }

    private fun renderOptions(state: VideoQuizUiState) {
        val question = state.question ?: return
        val container = binding.quizOptions
        container.removeAllViews()
        tvOptionButtons.clear()
        val answered = state.answeredCorrectly
        val selected = state.selectedIndex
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
        val density = resources.displayMetrics.density
        var tvRow: LinearLayout? = null

        question.options.forEachIndexed { index, optionText ->
            val parentForInflate: ViewGroup = if (isTv) {
                if (index % 2 == 0) {
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (8 * density).toInt() }
                    }.also {
                        tvRow = it
                        container.addView(it)
                    }
                } else {
                    tvRow ?: container
                }
            } else {
                container
            }
            val option = LayoutInflater.from(this).inflate(
                R.layout.view_quiz_option,
                parentForInflate,
                false
            ) as MaterialButton
            if (isTv) {
                option.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (index % 2 == 0) {
                        marginEnd = (5 * density).toInt()
                    } else {
                        marginStart = (5 * density).toInt()
                    }
                }
                TvFocusStyler.install(option, 1.03f)
                tvOptionButtons.add(option)
            }
            val label = if (index < labels.size) getString(labels[index]) else ""
            option.text = if (label.isNotEmpty()) "$label. $optionText" else optionText
            val isCorrectOption = index == question.answerIndex
            when {
                answered && isCorrectOption -> {
                    option.backgroundTintList = ColorStateList.valueOf(correctBg)
                    option.strokeColor = ColorStateList.valueOf(correctStroke)
                    option.setTextColor(correctText)
                }
                !answered && selected == index -> {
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
            option.setOnClickListener { viewModel.selectOption(index) }
            if (isTv) {
                (tvRow ?: container).addView(option)
            } else {
                container.addView(option)
            }
        }
    }

    private fun renderFeedback(state: VideoQuizUiState) {
        val question = state.question ?: return
        val selected = state.selectedIndex
        if (selected == null) {
            binding.quizFeedback.isVisible = false
            return
        }
        binding.quizFeedback.isVisible = true
        binding.quizFeedback.setBackgroundResource(
            if (state.answeredCorrectly) R.drawable.bg_video_quiz_correct
            else R.drawable.bg_video_quiz_wrong
        )
        binding.quizFeedbackTitle.text = when {
            state.answeredCorrectly && state.wrongAttempts == 0 ->
                getString(R.string.quiz_feedback_correct_first)
            state.answeredCorrectly -> getString(R.string.quiz_feedback_correct_retry)
            else -> getString(R.string.quiz_wrong)
        }
        binding.quizExplanation.isVisible = state.answeredCorrectly
        binding.quizExplanation.text = question.explanation

        binding.quizNext.isVisible = state.answeredCorrectly
        binding.quizNext.isEnabled = !state.saving
        binding.quizNext.text = if (state.saving) {
            getString(R.string.quiz_saving)
        } else if (state.index == state.questions.lastIndex) {
            getString(R.string.quiz_submit)
        } else {
            getString(R.string.quiz_next)
        }
    }

    private fun renderResult(state: VideoQuizUiState) {
        val completedWithoutQuiz = state.completedWithoutQuiz
        binding.quizResultStars.isVisible = !completedWithoutQuiz
        binding.quizResultStarsText.isVisible = !completedWithoutQuiz
        binding.quizResultStars.text = buildString {
            repeat(state.stars.coerceIn(0, 3)) { append("★") }
            repeat((3 - state.stars.coerceIn(0, 3))) { append("☆") }
        }
        binding.quizResultStarsText.text = getString(R.string.quiz_done_stars, state.stars)
        binding.quizResultTitle.setText(
            if (mode == QuizMode.EPISODE) R.string.quiz_episode_done_title
            else R.string.quiz_segment_done_title
        )
        binding.quizResultBody.text = if (completedWithoutQuiz) {
            getString(R.string.quiz_done_body)
        } else {
            getString(R.string.quiz_first_try_format, state.firstTryCorrect, state.total)
        }
    }

    private fun showSaveErrorDialog() {
        val dialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.quiz_save_error)
            .setCancelable(false)
            .setPositiveButton(R.string.video_retry) { _, _ ->
                saveErrorShown = false
                viewModel.retrySave()
            }
            .setNegativeButton(R.string.quiz_exit_confirm) { _, _ -> finish() }
            .show()
        showTvDialogFocus(dialog, positive = true)
    }

    private fun confirmExit() {
        val dialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.quiz_exit_title)
            .setMessage(R.string.quiz_exit_message)
            .setNegativeButton(R.string.quiz_continue, null)
            .setPositiveButton(R.string.quiz_exit_confirm) { _, _ -> finish() }
            .show()
        showTvDialogFocus(dialog, positive = false)
    }

    companion object {
        const val EXTRA_LESSON_ID = "lesson_id"
        const val EXTRA_SEGMENT_ID = "segment_id"
        const val EXTRA_MODE = "mode"
    }
}
