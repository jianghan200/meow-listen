package com.android.musicplayer.presentation.learning

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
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
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.databinding.ActivityVideoLessonBinding
import com.android.musicplayer.databinding.DialogProgressBinding
import com.android.musicplayer.databinding.DialogSimpleInputBinding
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.LessonCueItem
import com.android.musicplayer.learning.domain.LessonCueTimeline
import com.android.musicplayer.learning.domain.SubtitleFileReader
import com.android.musicplayer.learning.domain.SubtitleTooLargeException
import com.android.musicplayer.learning.domain.WordTokenizer
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.media.PcmRecorder
import com.android.musicplayer.learning.model.LessonDetail
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleParseException
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.userMessage
import com.android.player.video.VideoLessonPlayer
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class VideoLessonActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoLessonBinding
    private val viewModel: VideoLessonViewModel by viewModel()
    private val wordbookRepository: WordbookRepository by inject()
    private val sessionTracker: LearningSessionTracker by inject()
    private val cloudSubtitleReader: CloudSubtitleReader by inject()

    private var lessonId: String = ""
    private var player: VideoLessonPlayer? = null
    private var recorder: PcmRecorder? = null
    private var mediaPlayer: MediaPlayer? = null

    private var currentSegment: SegmentContent? = null
    private var currentCue: LessonCueItem? = null
    private var timeline: LessonCueTimeline = LessonCueTimeline.EMPTY
    private var currentCueIndex = 0
    private var preparedVideoUri: String? = null
    private var recordingPath: String? = null
    private val cueRecordings = mutableMapOf<String, String>()
    private var isRecording = false
    private var loopEnabled = false
    private var followModelPlaying = false
    private var isUserSeeking = false
    private var firstResume = true
    private var errorHandled = false
    private var aiProgressDialog: AlertDialog? = null

    private val recordPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecording() else showPermissionDialog()
    }

    private val pickSubtitle = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) importSubtitle(uri)
    }

    private val pickCloudSubtitle = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            CloudVideoPickerActivity.parseResult(result.data)?.let(::importCloudSubtitle)
        }
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            finish()
        }
    }

    private val playerListener = object : VideoLessonPlayer.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!::binding.isInitialized) return
            binding.videoLessonPlay.setImageResource(
                if (isPlaying) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_24
            )
            binding.videoLessonPlay.contentDescription = getString(
                if (isPlaying) R.string.video_pause else R.string.video_play
            )
        }

        override fun onPositionChanged(positionMs: Long) {
            handlePositionChanged(positionMs)
        }

        override fun onSegmentEnded() {
            handlePlaybackEnded()
        }

        override fun onPlaybackError(userMessage: String?) {
            if (!::binding.isInitialized) return
            Toast.makeText(
                this@VideoLessonActivity,
                userMessage ?: getString(R.string.video_error_generic),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoLessonBinding.inflate(layoutInflater)
        setContentView(binding.root)

        lessonId = intent.getStringExtra(EXTRA_LESSON_ID).orEmpty()
        if (lessonId.isNullOrBlank()) {
            finish()
            return
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.videoLessonAppBar.updatePadding(top = bars.top)
            binding.videoLessonScroll.updatePadding(bottom = bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        binding.videoLessonToolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        binding.videoLessonToolbar.inflateMenu(R.menu.menu_video_lesson)
        binding.videoLessonToolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_lesson_subtitle -> {
                    chooseSubtitle()
                    true
                }
                R.id.action_lesson_cloud_subtitle -> {
                    chooseCloudSubtitle()
                    true
                }
                R.id.action_lesson_ai_subtitle -> {
                    chooseAiSubtitle()
                    true
                }
                R.id.action_lesson_rename -> {
                    showRenameDialog()
                    true
                }
                R.id.action_lesson_delete -> {
                    confirmDelete()
                    true
                }
                else -> false
            }
        }

        binding.videoLessonAddSubtitle.setOnClickListener { launchSubtitlePicker() }
        binding.videoLessonAddCloudSubtitle.setOnClickListener { chooseCloudSubtitle() }
        binding.videoLessonAiSubtitle.setOnClickListener { viewModel.generateAiSubtitles() }
        binding.videoFollowAiScore.setOnClickListener { startPronunciationAssessment() }
        binding.videoLessonQuizButton.setOnClickListener { openQuizOrComplete() }
        binding.videoLessonNext.setOnClickListener { openNextLesson() }
        binding.videoLessonTranslationToggle.setOnClickListener { viewModel.toggleTranslation() }
        binding.videoLessonFollowButton.setOnClickListener { toggleFollowPanel() }
        binding.videoFollowPlayModel.setOnClickListener { playModelFromStart() }
        binding.videoFollowPlayMine.setOnClickListener { playMyRecording() }
        binding.videoFollowRecord.setOnClickListener { toggleRecording() }

        binding.videoLessonPlay.setOnClickListener { togglePlay() }
        binding.videoLessonControlReplay.setOnClickListener { replayCurrent() }
        binding.videoLessonControlLoop.setOnClickListener { toggleLoop() }
        binding.videoLessonPrevSentence.setOnClickListener {
            jumpToCue(timeline.previousIndex(currentCueIndex), R.string.video_lesson_first_sentence)
        }
        binding.videoLessonNextSentence.setOnClickListener {
            jumpToCue(timeline.nextIndex(currentCueIndex), R.string.video_lesson_last_sentence)
        }
        binding.videoLessonSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                isUserSeeking = true
                val detail = viewModel.state.value.detail ?: return
                if (timeline.size == 0) return
                val position = progress.toLong().coerceAtLeast(0L)
                binding.videoLessonTime.text = getString(
                    R.string.video_lesson_time_format,
                    LearningFormat.clock(position),
                    LearningFormat.clock(timelineDurationMs(detail))
                )
                timeline.get(timeline.indexAt(position))?.let { cue ->
                    updateSubtitleOverlay(cue, position)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val detail = viewModel.state.value.detail
                if (detail != null && timeline.size > 0 && player != null) {
                    val target = seekBar.progress.toLong()
                        .coerceIn(0L, timelineDurationMs(detail))
                    followModelPlaying = false
                    applyCueIndex(detail, timeline.indexAt(target))
                    applyPlaybackRangeForCurrentCue()
                    player?.seekTo(target)
                }
                isUserSeeking = false
            }
        })

        binding.videoLessonFollowPanel.isVisible = false
        updateLoopUi()
        binding.videoLessonToolbar.menu
            .findItem(R.id.action_lesson_subtitle)
            ?.setTitle(R.string.video_lesson_menu_change_subtitle)

        val videoPlayer = VideoLessonPlayer(this, playerListener)
        player = videoPlayer
        binding.videoLessonPlayer.player = videoPlayer.attach()

        viewModel.load(lessonId)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        LessonEvent.Deleted -> finish()
                        LessonEvent.SubtitleGenerated -> Toast.makeText(
                            this@VideoLessonActivity,
                            R.string.video_import_ai_ready,
                            Toast.LENGTH_SHORT
                        ).show()
                        is LessonEvent.AiFailure -> showAiFailure(event)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!isRecording) updateTransportEnabled()
    }

    override fun onResume() {
        super.onResume()
        sessionTracker.onActivityResumed(lessonId)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (firstResume) {
            firstResume = false
        } else {
            viewModel.refresh()
        }
    }

    override fun onPause() {
        sessionTracker.onActivityPaused()
        if (followModelPlaying) {
            followModelPlaying = false
            applyPlaybackRangeForCurrentCue()
        }
        if (isRecording) finishRecording()
        stopMinePlayback()
        player?.pause()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun onDestroy() {
        aiProgressDialog?.dismiss()
        aiProgressDialog = null
        stopMinePlayback()
        if (isRecording) {
            isRecording = false
            recorder?.stop()
        }
        recorder?.release()
        recorder = null
        binding.videoLessonPlayer.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun render(state: LessonUiState) {
        val detail = state.detail
        if (state.error != null) {
            if (detail == null || state.error != LessonLoadError.GENERIC) {
                if (!errorHandled) {
                    errorHandled = true
                    val message = when (state.error) {
                        LessonLoadError.NOT_FOUND -> getString(R.string.video_lesson_not_found)
                        LessonLoadError.LOCKED -> getString(R.string.video_lesson_locked)
                        LessonLoadError.GENERIC -> getString(R.string.video_error_generic)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    finish()
                }
                return
            }
            if (!errorHandled) {
                errorHandled = true
                Toast.makeText(this, R.string.video_error_generic, Toast.LENGTH_SHORT).show()
            }
        }

        syncAiProgressDialog(state.aiSubtitleBusy)
        if (detail == null || state.loading) {
            binding.videoLessonLoadingGroup.isVisible = true
            binding.videoLessonContentGroup.isVisible = false
            binding.videoLessonMissingGroup.isVisible = false
            player?.pause()
            return
        }

        binding.videoLessonToolbar.title = detail.summary.title
        val newTimeline = LessonCueTimeline.fromSegments(detail.segments)
        val missing = newTimeline.size == 0 || detail.summary.status == LessonStatus.NEEDS_SUBTITLE
        binding.videoLessonLoadingGroup.isVisible = false
        binding.videoLessonContentGroup.isVisible = !missing
        binding.videoLessonMissingGroup.isVisible = missing
        val isCloudVideo = detail.summary.isCloud
        binding.videoLessonAiSubtitle.isVisible = !isCloudVideo
        binding.videoLessonAiSubtitleHint.isVisible = !isCloudVideo
        binding.videoLessonToolbar.menu
            .findItem(R.id.action_lesson_ai_subtitle)
            ?.isVisible = !isCloudVideo
        binding.videoLessonToolbar.menu
            .findItem(R.id.action_lesson_subtitle)
            ?.setTitle(
                if (detail.summary.status == LessonStatus.NEEDS_SUBTITLE) {
                    R.string.video_lesson_menu_add_subtitle
                } else {
                    R.string.video_lesson_menu_change_subtitle
                }
            )

        if (missing) {
            timeline = newTimeline
            preparedVideoUri = null
            currentCue = null
            currentCueIndex = 0
            currentSegment = null
            player?.pause()
            return
        }

        val timelineChanged = timeline.cues != newTimeline.cues ||
            preparedVideoUri != detail.summary.videoUri
        timeline = newTimeline
        if (timelineChanged || preparedVideoUri == null) {
            prepareLessonPlayback(detail)
        }
        val index = currentCueIndex.coerceIn(0, timeline.size - 1)
        applyCueIndex(detail, index)
    }

    private fun prepareLessonPlayback(detail: LessonDetail) {
        val videoPlayer = player ?: return
        if (isRecording) finishRecording()
        stopMinePlayback()
        followModelPlaying = false
        preparedVideoUri = detail.summary.videoUri
        currentCueIndex = 0
        currentCue = timeline.get(0)
        currentSegment = currentCue?.let { detail.segments.getOrNull(it.segmentIndex) }
        cueRecordings.clear()
        currentCue?.let { cue ->
            recordingPath = currentSegment?.let { recordingPathForCue(it, cue) }
        }
        videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
        videoPlayer.prepare(Uri.parse(detail.summary.videoUri), 0L, Long.MAX_VALUE)
        val total = timelineDurationMs(detail)
        binding.videoLessonSeek.max = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
        binding.videoLessonSeek.progress = 0
        binding.videoLessonTime.text = getString(
            R.string.video_lesson_time_format,
            LearningFormat.clock(0L),
            LearningFormat.clock(total)
        )
        binding.videoLessonSubtitleOverlay.isVisible = false
        binding.videoLessonPlay.setImageResource(R.drawable.baseline_play_arrow_24)
        binding.videoLessonPlay.contentDescription = getString(R.string.video_play)
        binding.videoFollowStatus.text = ""
        if (loopEnabled) applyPlaybackRangeForCurrentCue()
    }

    private fun applyCueIndex(detail: LessonDetail, index: Int) {
        val cue = timeline.get(index) ?: return
        val cueChanged = currentCueIndex != index || currentCue?.segmentId != cue.segmentId ||
            currentCue?.startMs != cue.startMs
        currentCueIndex = index
        currentCue = cue
        currentSegment = detail.segments.getOrNull(cue.segmentIndex)
        if (cueChanged) {
            recordingPath = currentSegment?.let { recordingPathForCue(it, cue) }
            if (loopEnabled) applyPlaybackRangeForCurrentCue()
        }
        renderCue(detail, cue, currentSegment, viewModel.state.value)
    }

    private fun cueRecordingKey(cue: LessonCueItem, segment: SegmentContent) =
        "${segment.id}:${cue.index}"

    private fun recordingPathForCue(segment: SegmentContent, cue: LessonCueItem): String? =
        cueRecordings[cueRecordingKey(cue, segment)]
            ?: segment.recordingPath?.takeIf { segment.cues.size <= 1 }

    private fun renderCue(
        detail: LessonDetail,
        cueItem: LessonCueItem,
        segment: SegmentContent?,
        state: LessonUiState
    ) {
        if (segment == null) return
        val total = timeline.size.coerceAtLeast(1)
        val progress = (currentCueIndex + 1).coerceIn(0, total)
        binding.videoLessonProgress.max = total
        binding.videoLessonProgress.progress = progress
        val sentenceProgress = getString(R.string.video_lesson_sentence_progress, progress, total)
        binding.videoLessonProgressText.text = sentenceProgress
        binding.videoLessonStageChip.text = sentenceProgress

        val translation = cueItem.translation
            ?: segment.translation?.takeIf { segment.cues.size <= 1 && it.isNotBlank() }
        binding.videoLessonTranslationToggle.isVisible = translation != null
        binding.videoLessonTranslationToggle.setText(
            if (state.translationVisible) R.string.video_lesson_hide_translation
            else R.string.video_lesson_show_translation
        )
        binding.videoLessonTranslation.isVisible = state.translationVisible && translation != null
        binding.videoLessonTranslation.text = translation

        val phrase = segment.phrase?.takeIf {
            it.isNotBlank() && cueItem.text.contains(it, ignoreCase = true)
        }
        binding.videoLessonPhrase.isVisible = phrase != null
        if (phrase != null) {
            binding.videoLessonPhrase.text =
                getString(R.string.video_lesson_phrase_label) + "：" + phrase
        }

        val allDone = detail.segments.all { it.completed }
        val episodePassed = detail.episodeQuizPassed
        val nextId = state.nextLessonId
        if (episodePassed) {
            binding.videoLessonCompleteCard.isVisible = true
            binding.videoLessonCompleteTitle.setText(R.string.video_lesson_completed)
            binding.videoLessonCompleteBody.setText(
                if (nextId != null) R.string.video_lesson_completed_body
                else R.string.video_lesson_all_finished_body
            )
            binding.videoLessonNext.isVisible = nextId != null
            binding.videoLessonQuizButton.isVisible = false
        } else if (allDone) {
            binding.videoLessonCompleteCard.isVisible = true
            binding.videoLessonCompleteTitle.setText(R.string.video_lesson_all_segments_done)
            binding.videoLessonCompleteBody.setText(R.string.video_lesson_episode_ready)
            binding.videoLessonNext.isVisible = false
            binding.videoLessonQuizButton.isVisible = true
            binding.videoLessonQuizButton.setText(R.string.video_lesson_episode_quiz)
        } else {
            binding.videoLessonCompleteCard.isVisible = false
            binding.videoLessonNext.isVisible = false
            binding.videoLessonQuizButton.isVisible = true
            binding.videoLessonQuizButton.setText(R.string.video_lesson_quiz)
        }

        val keywords = keywordsForCue(segment, cueItem.text)
        renderSentence(cueItem.text, keywords, segment, cueItem)
        renderKeywords(keywords, segment, cueItem)
        renderPronunciation(detail, segment, state)
        updateFollowButtons()
        updateTransportEnabled()
    }

    private fun keywordsForCue(segment: SegmentContent, text: String): List<LexiconEntry> {
        if (segment.keywords.isEmpty()) return emptyList()
        val tokens = WordTokenizer.tokenize(text).mapTo(HashSet()) { it.normalized }
        return segment.keywords.filter { entry ->
            entry.word.lowercase() in tokens ||
                entry.forms.any { it.lowercase() in tokens }
        }.take(4)
    }

    private fun renderSentence(
        text: String,
        keywords: List<LexiconEntry>,
        segment: SegmentContent,
        cueItem: LessonCueItem
    ) {
        if (text.isBlank()) {
            binding.videoLessonSentence.text = ""
            return
        }
        val keywordMap = HashMap<String, LexiconEntry>()
        keywords.forEach { entry ->
            keywordMap[entry.word.lowercase()] = entry
            entry.forms.forEach { keywordMap[it.lowercase()] = entry }
        }
        val primary = ContextCompat.getColor(this, R.color.colorTextPrimary)
        val accent = ContextCompat.getColor(this, R.color.colorTextAccent)
        val highlight = ContextCompat.getColor(this, R.color.colorPrimaryLight)
        val builder = SpannableStringBuilder(text)
        WordTokenizer.tokenize(text).forEach { token ->
            val keyword = keywordMap[token.normalized]
            val span = object : ClickableSpan() {
                override fun onClick(widget: View) {
                    openWordFromToken(token.surface, token.normalized, keyword, segment, cueItem)
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.color = primary
                    ds.isUnderlineText = false
                }
            }
            builder.setSpan(span, token.start, token.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (keyword != null) {
                builder.setSpan(
                    StyleSpan(android.graphics.Typeface.BOLD),
                    token.start,
                    token.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                builder.setSpan(
                    ForegroundColorSpan(accent),
                    token.start,
                    token.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                builder.setSpan(
                    BackgroundColorSpan(highlight),
                    token.start,
                    token.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        binding.videoLessonSentence.text = builder
        binding.videoLessonSentence.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun renderKeywords(
        keywords: List<LexiconEntry>,
        segment: SegmentContent,
        cueItem: LessonCueItem
    ) {
        val row = binding.videoLessonKeywordsRow
        row.removeAllViews()
        val hasKeywords = keywords.isNotEmpty()
        binding.videoLessonKeywordsLabel.isVisible = hasKeywords
        binding.videoLessonKeywordsScroll.isVisible = hasKeywords
        if (!hasKeywords) return
        val density = resources.displayMetrics.density
        keywords.forEach { entry ->
            val chip = TextView(this).apply {
                text = buildString {
                    if (!entry.emoji.isNullOrBlank()) append(entry.emoji).append(' ')
                    append(entry.word)
                    if (entry.meaningZh.isNotBlank()) append(" · ").append(entry.meaningZh)
                }
                setTextColor(ContextCompat.getColor(context, R.color.colorTextPrimary))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_body))
                setBackgroundResource(R.drawable.bg_meow_chip)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (240 * density).toInt()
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
                isClickable = true
                isFocusable = true
                contentDescription = "${entry.word} ${entry.meaningZh}"
                setOnClickListener {
                    pauseForReading()
                    showWordSheet(entry, entry, segment, preferredCue = cueItem)
                }
            }
            row.addView(chip)
        }
    }

    private fun openWordFromToken(
        surface: String,
        normalized: String,
        keyword: LexiconEntry?,
        segment: SegmentContent,
        cueItem: LessonCueItem
    ) {
        pauseForReading()
        if (keyword != null) {
            showWordSheet(keyword, keyword, segment, normalized, cueItem)
            return
        }
        lifecycleScope.launch {
            val found = runCatching { wordbookRepository.lookup(surface) }.getOrNull()
                ?: runCatching { wordbookRepository.lookup(normalized) }.getOrNull()
            val entry = found ?: LexiconEntry(
                word = normalized,
                phonetic = null,
                meaningZh = "",
                emoji = null,
                level = 2
            )
            if (!isFinishing && !isDestroyed) {
                showWordSheet(entry, keyword, segment, normalized, cueItem)
            }
        }
    }

    private fun showWordSheet(
        entry: LexiconEntry,
        keyword: LexiconEntry?,
        segment: SegmentContent,
        matchKey: String? = null,
        preferredCue: LessonCueItem? = null
    ) {
        if (supportFragmentManager.findFragmentByTag("WordDetailBottomSheet") != null) return
        val forms = buildSet {
            add(matchKey ?: entry.word)
            add(entry.word)
            entry.forms.forEach { add(it) }
            keyword?.let {
                add(it.word)
                it.forms.forEach { add(it) }
            }
        }
        val preferredMatches = preferredCue?.let { cue ->
            WordTokenizer.tokenize(cue.text).any { it.normalized in forms }
        } == true
        val matchedCue = segment.cues.firstOrNull { cue ->
            WordTokenizer.tokenize(cue.text).any { it.normalized in forms }
        }
        val exampleEn = when {
            preferredMatches && preferredCue != null -> preferredCue.text
            matchedCue != null -> matchedCue.text
            preferredCue != null -> preferredCue.text
            else -> segment.text
        }
        val exampleZh = when {
            preferredMatches && preferredCue != null -> preferredCue.translation
            else -> matchedCue?.translation ?: preferredCue?.translation ?: segment.translation
        }
        WordDetailBottomSheet.show(
            supportFragmentManager,
            entry,
            exampleEn,
            exampleZh,
            lessonId
        )
    }

    private fun pauseForReading() {
        if (followModelPlaying) {
            followModelPlaying = false
            applyPlaybackRangeForCurrentCue()
        }
        player?.pause()
        stopMinePlayback()
    }

    private fun togglePlay() {
        if (isRecording) return
        val videoPlayer = player ?: return
        if (preparedVideoUri == null || timeline.size == 0 || currentCue == null) return
        if (videoPlayer.isPlaying) {
            if (followModelPlaying) {
                followModelPlaying = false
                applyPlaybackRangeForCurrentCue()
            }
            videoPlayer.pause()
        } else {
            stopMinePlayback()
            followModelPlaying = false
            val detail = viewModel.state.value.detail
            if (detail != null && (
                    videoPlayer.isEnded ||
                        videoPlayer.currentPositionMs >= timelineDurationMs(detail) - 100L
                    )
            ) {
                videoPlayer.seekTo(0L)
                applyCueIndex(detail, 0)
                applyPlaybackRangeForCurrentCue()
            }
            videoPlayer.play()
        }
    }

    private fun replayCurrent() {
        if (isRecording) return
        val cue = currentCue ?: return
        stopMinePlayback()
        followModelPlaying = false
        applyPlaybackRangeForCurrentCue()
        player?.seekTo(cue.startMs)
        player?.play()
    }

    private fun toggleLoop() {
        loopEnabled = !loopEnabled
        followModelPlaying = false
        applyPlaybackRangeForCurrentCue()
        updateLoopUi()
    }

    private fun applyPlaybackRangeForCurrentCue() {
        val videoPlayer = player ?: return
        val cue = currentCue ?: return
        if (loopEnabled) {
            videoPlayer.setSegment(cue.startMs, cue.endMs, true)
            val pos = videoPlayer.currentPositionMs
            if (pos < cue.startMs || pos >= cue.endMs) videoPlayer.seekTo(cue.startMs)
        } else {
            videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
        }
    }

    private fun handlePositionChanged(positionMs: Long) {
        if (!::binding.isInitialized) return
        val detail = viewModel.state.value.detail ?: return
        if (timeline.size == 0) return
        val cueIndex = timeline.indexAt(positionMs)
        if (cueIndex != currentCueIndex || currentCue == null) {
            applyCueIndex(detail, cueIndex)
        }
        val total = timelineDurationMs(detail)
        val seekMax = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
        if (binding.videoLessonSeek.max != seekMax) binding.videoLessonSeek.max = seekMax
        if (!isUserSeeking) {
            binding.videoLessonSeek.progress = positionMs.coerceIn(0L, total)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            binding.videoLessonTime.text = getString(
                R.string.video_lesson_time_format,
                LearningFormat.clock(positionMs.coerceAtLeast(0L)),
                LearningFormat.clock(total)
            )
        }
        currentCue?.let { updateSubtitleOverlay(it, positionMs) }
    }

    private fun handlePlaybackEnded() {
        if (!::binding.isInitialized) return
        if (followModelPlaying) {
            followModelPlaying = false
            binding.videoFollowStatus.text =
                if (recordingPath?.let { File(it).exists() } == true) {
                    getString(R.string.video_follow_recorded)
                } else {
                    ""
                }
            applyPlaybackRangeForCurrentCue()
            return
        }
        binding.videoLessonSubtitleOverlay.isVisible = false
        Toast.makeText(this, R.string.video_lesson_video_finished, Toast.LENGTH_SHORT).show()
    }

    private fun jumpToCue(index: Int?, boundaryMessage: Int) {
        if (isRecording) return
        if (index == null || index !in timeline.cues.indices) {
            Toast.makeText(this, boundaryMessage, Toast.LENGTH_SHORT).show()
            return
        }
        val detail = viewModel.state.value.detail ?: return
        val wasPlaying = player?.isPlaying == true
        stopMinePlayback()
        followModelPlaying = false
        applyCueIndex(detail, index)
        val cue = timeline.get(index) ?: return
        applyPlaybackRangeForCurrentCue()
        player?.seekTo(cue.startMs)
        updateSubtitleOverlay(cue, cue.startMs)
        if (wasPlaying) player?.play()
    }

    private fun timelineDurationMs(detail: LessonDetail): Long {
        val known = detail.summary.videoDurationMs
        val playerDuration = player?.durationMs ?: 0L
        val cueEnd = timeline.cues.lastOrNull()?.endMs ?: 0L
        return maxOf(known, playerDuration, cueEnd, 1000L)
    }

    private fun updateLoopUi() {
        binding.videoLessonControlLoop.setColorFilter(
            ContextCompat.getColor(this, if (loopEnabled) R.color.colorPrimary else R.color.iconColor)
        )
        binding.videoLessonControlLoop.contentDescription = getString(
            if (loopEnabled) R.string.video_lesson_loop_on else R.string.video_lesson_loop_off
        )
    }

    private fun toggleFollowPanel() {
        if (isRecording) finishRecording()
        val show = !binding.videoLessonFollowPanel.isVisible
        binding.videoLessonFollowPanel.isVisible = show
        if (show) {
            binding.videoLessonScroll.post {
                binding.videoLessonScroll.smoothScrollTo(0, binding.videoLessonFollowPanel.top)
            }
        }
    }

    private fun playModelFromStart() {
        if (isRecording) return
        val cue = currentCue ?: return
        stopMinePlayback()
        binding.videoLessonFollowPanel.isVisible = true
        binding.videoFollowStatus.setText(R.string.video_follow_model_playing)
        followModelPlaying = true
        player?.setSegment(cue.startMs, cue.endMs, false)
        player?.seekTo(cue.startMs)
        player?.play()
    }

    private fun playMyRecording() {
        if (isRecording) return
        val path = recordingPath?.takeIf { File(it).exists() }
        if (path == null) {
            Toast.makeText(this, R.string.video_follow_no_recording, Toast.LENGTH_SHORT).show()
            return
        }
        pauseForReading()
        followModelPlaying = false
        stopMinePlayback()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(path)
            mp.prepare()
            mp.start()
        } catch (e: Exception) {
            runCatching { mp.release() }
            Toast.makeText(this, R.string.video_follow_error, Toast.LENGTH_SHORT).show()
            return
        }
        mediaPlayer = mp
        binding.videoFollowStatus.setText(R.string.video_follow_playing)
        binding.videoFollowPlayMine.isEnabled = false
        mp.setOnCompletionListener {
            if (mediaPlayer === mp) {
                mediaPlayer = null
                binding.videoFollowStatus.setText(R.string.video_follow_recorded)
                updateFollowButtons()
            }
            runCatching { mp.release() }
        }
    }

    private fun stopMinePlayback() {
        val mp = mediaPlayer ?: return
        mediaPlayer = null
        runCatching { mp.stop() }
        runCatching { mp.release() }
        if (::binding.isInitialized && !isRecording) {
            binding.videoFollowStatus.text =
                if (recordingPath?.let { File(it).exists() } == true) {
                    getString(R.string.video_follow_recorded)
                } else {
                    ""
                }
            updateFollowButtons()
        }
    }

    private fun toggleRecording() {
        if (isRecording) {
            finishRecording()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startRecording()
        } else {
            recordPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        val segment = currentSegment ?: return
        val cue = currentCue ?: return
        if (isRecording) return
        pauseForReading()
        followModelPlaying = false
        stopMinePlayback()
        val dir = File(filesDir, "recordings").apply { mkdirs() }
        val file = File(dir, "${segment.id}_${cue.index}.wav")
        val rec = PcmRecorder()
        if (!rec.start(file)) {
            rec.release()
            Toast.makeText(this, R.string.video_follow_error, Toast.LENGTH_SHORT).show()
            return
        }
        recorder = rec
        isRecording = true
        binding.videoFollowStatus.setText(R.string.video_follow_recording)
        updateRecordingUi()
        updateTransportEnabled()
    }

    private fun finishRecording() {
        if (!isRecording) return
        isRecording = false
        val segment = currentSegment
        val cue = currentCue
        val file = recorder?.stop()
        recorder?.release()
        recorder = null
        val usable = file != null && file.exists() && file.length() > 44
        if (usable && segment != null) {
            recordingPath = file!!.absolutePath
            cue?.let { cueRecordings[cueRecordingKey(it, segment)] = recordingPath!! }
            currentSegment = segment.copy(recordingPath = recordingPath)
            viewModel.saveRecording(segment.id, recordingPath)
            binding.videoFollowStatus.setText(R.string.video_follow_recorded)
        } else {
            file?.delete()
            binding.videoFollowStatus.setText(R.string.video_follow_error)
            Toast.makeText(this, R.string.video_follow_error, Toast.LENGTH_SHORT).show()
        }
        updateRecordingUi()
        updateFollowButtons()
        updateTransportEnabled()
    }

    private fun updateRecordingUi() {
        binding.videoFollowRecord.setText(
            if (isRecording) R.string.video_follow_stop else R.string.video_follow_record
        )
        binding.videoFollowRecord.setIconResource(
            if (isRecording) R.drawable.ic_stop else R.drawable.ic_mic
        )
    }

    private fun updateFollowButtons() {
        val hasRecording = recordingPath?.let { File(it).exists() } == true
        binding.videoFollowPlayMine.isEnabled = !isRecording && hasRecording
        binding.videoFollowPlayModel.isEnabled = !isRecording
    }

    private fun updateTransportEnabled() {
        val enabled = !isRecording
        binding.videoLessonPlay.isEnabled = enabled
        binding.videoLessonControlReplay.isEnabled = enabled
        binding.videoLessonControlLoop.isEnabled = enabled
        binding.videoLessonPrevSentence.isEnabled = enabled
        binding.videoLessonNextSentence.isEnabled = enabled
        binding.videoLessonSeek.isEnabled = enabled
        binding.videoLessonQuizButton.isEnabled = enabled
        binding.videoLessonFollowButton.isEnabled = enabled
        binding.videoLessonTranslationToggle.isEnabled = enabled
        binding.videoLessonNext.isEnabled = enabled
        binding.videoFollowPlayModel.isEnabled = enabled
        val state = viewModel.state.value
        binding.videoLessonAiSubtitle.isEnabled = enabled && !state.aiSubtitleBusy
        binding.videoFollowAiScore.isEnabled = enabled && !state.pronunciationBusy
        binding.videoFollowAiScore.setText(
            if (state.pronunciationBusy) R.string.video_follow_ai_loading
            else R.string.video_follow_ai_score
        )
        if (isRecording) binding.videoFollowPlayMine.isEnabled = false
        updateRecordingUi()
    }

    private fun openQuizOrComplete() {
        if (isRecording) return
        if (followModelPlaying) {
            followModelPlaying = false
            applyPlaybackRangeForCurrentCue()
        }
        val state = viewModel.state.value
        val detail = state.detail ?: return
        if (detail.segments.isEmpty()) return
        if (detail.segments.all { it.completed }) {
            if (detail.episodeQuizPassed) return
            player?.pause()
            startActivity(
                Intent(this, VideoQuizActivity::class.java)
                    .putExtra(VideoQuizActivity.EXTRA_LESSON_ID, lessonId)
                    .putExtra(VideoQuizActivity.EXTRA_MODE, QuizMode.EPISODE.name)
            )
            return
        }
        val current = (currentCue?.segmentIndex ?: 0).coerceIn(0, detail.segments.lastIndex)
        val target = detail.segments.getOrNull(current)?.takeIf { !it.completed }
            ?: detail.segments.drop(current + 1).firstOrNull { !it.completed }
            ?: detail.segments.firstOrNull { !it.completed }
            ?: return
        if (target.quiz.isEmpty()) {
            Toast.makeText(this, R.string.video_lesson_no_quiz, Toast.LENGTH_SHORT).show()
            viewModel.completeSegmentWithoutQuiz(target.id)
        } else {
            player?.pause()
            startActivity(
                Intent(this, VideoQuizActivity::class.java)
                    .putExtra(VideoQuizActivity.EXTRA_LESSON_ID, lessonId)
                    .putExtra(VideoQuizActivity.EXTRA_SEGMENT_ID, target.id)
                    .putExtra(VideoQuizActivity.EXTRA_MODE, QuizMode.SEGMENT.name)
            )
        }
    }

    private fun openNextLesson() {
        val next = viewModel.state.value.nextLessonId ?: return
        startActivity(
            Intent(this, VideoLessonActivity::class.java)
                .putExtra(EXTRA_LESSON_ID, next)
        )
        finish()
    }

    private fun chooseSubtitle() {
        val detail = viewModel.state.value.detail ?: return
        if (detail.summary.status == LessonStatus.NEEDS_SUBTITLE) {
            launchSubtitlePicker()
        } else {
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.video_import_replace_subtitle_confirm_title)
                .setMessage(R.string.video_import_replace_subtitle_confirm_message)
                .setNegativeButton(R.string.video_cancel, null)
                .setPositiveButton(R.string.video_import_replace_subtitle_confirm) { _, _ ->
                    launchSubtitlePicker()
                }
                .show()
        }
    }

    private fun launchSubtitlePicker() {
        pickSubtitle.launch(arrayOf("*/*"))
    }

    private fun chooseCloudSubtitle() {
        val detail = viewModel.state.value.detail ?: return
        if (detail.summary.status == LessonStatus.NEEDS_SUBTITLE) {
            launchCloudSubtitlePicker()
        } else {
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.video_import_replace_subtitle_confirm_title)
                .setMessage(R.string.video_import_replace_subtitle_confirm_message)
                .setNegativeButton(R.string.video_cancel, null)
                .setPositiveButton(R.string.video_import_replace_subtitle_confirm) { _, _ ->
                    launchCloudSubtitlePicker()
                }
                .show()
        }
    }

    private fun launchCloudSubtitlePicker() {
        pickCloudSubtitle.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.SUBTITLE))
    }

    private fun importCloudSubtitle(file: CloudFile) {
        Toast.makeText(this, R.string.video_import_cloud_subtitle_loading, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val loaded = cloudSubtitleReader.load(file)
                Toast.makeText(
                    this@VideoLessonActivity,
                    R.string.video_import_parsing,
                    Toast.LENGTH_SHORT
                ).show()
                viewModel.replaceSubtitle(loaded.cues, loaded.source)
            } catch (e: CloudException) {
                showSubtitleError(e.userMessage(this@VideoLessonActivity))
            } catch (e: SubtitleTooLargeException) {
                showSubtitleError(e.message ?: getString(R.string.video_import_subtitle_file_too_large))
            } catch (e: SubtitleParseException) {
                showSubtitleError(e.message ?: getString(R.string.video_import_failed_title))
            } catch (e: Exception) {
                showSubtitleError(getString(R.string.video_error_generic))
            }
        }
    }

    private fun importSubtitle(uri: Uri) {
        lifecycleScope.launch {
            try {
                val loaded = SubtitleFileReader.load(this@VideoLessonActivity, uri)
                Toast.makeText(
                    this@VideoLessonActivity,
                    R.string.video_import_parsing,
                    Toast.LENGTH_SHORT
                ).show()
                viewModel.replaceSubtitle(loaded.cues, loaded.source)
            } catch (e: SubtitleTooLargeException) {
                showSubtitleError(e.message ?: getString(R.string.video_import_subtitle_file_too_large))
            } catch (e: SubtitleParseException) {
                showSubtitleError(e.message ?: getString(R.string.video_import_failed_title))
            } catch (e: Exception) {
                showSubtitleError(getString(R.string.video_error_generic))
            }
        }
    }

    private fun showSubtitleError(message: String) {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_import_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.video_ok, null)
            .show()
    }

    private fun chooseAiSubtitle() {
        val detail = viewModel.state.value.detail ?: return
        if (detail.summary.status == LessonStatus.NEEDS_SUBTITLE) {
            viewModel.generateAiSubtitles()
        } else {
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.video_import_replace_subtitle_confirm_title)
                .setMessage(R.string.video_import_replace_subtitle_confirm_message)
                .setNegativeButton(R.string.video_cancel, null)
                .setPositiveButton(R.string.video_import_replace_subtitle_confirm) { _, _ ->
                    viewModel.generateAiSubtitles()
                }
                .show()
        }
    }

    private fun syncAiProgressDialog(busy: Boolean) {
        if (busy) {
            if (aiProgressDialog?.isShowing == true) return
            val dialogBinding = DialogProgressBinding.inflate(layoutInflater)
            dialogBinding.dialogProgressText.setText(R.string.video_import_ai_generating)
            aiProgressDialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setView(dialogBinding.root)
                .setCancelable(false)
                .create()
            aiProgressDialog?.show()
        } else {
            aiProgressDialog?.dismiss()
            aiProgressDialog = null
        }
    }

    private fun renderPronunciation(
        detail: LessonDetail,
        segment: SegmentContent,
        state: LessonUiState
    ) {
        val score = if (state.pronunciationSegmentId == segment.id) {
            state.pronunciationScore
        } else {
            segment.pronunciationScore
        }
        val recognized = if (state.pronunciationSegmentId == segment.id) {
            state.pronunciationRecognized
        } else {
            null
        }
        binding.videoFollowAiResult.isVisible =
            score != null && !state.pronunciationBusy && detail.segments.isNotEmpty()
        if (score != null && !state.pronunciationBusy) {
            val base = getString(R.string.video_follow_ai_score_value, score)
            binding.videoFollowAiResult.text = if (!recognized.isNullOrBlank()) {
                base + "\n" + getString(R.string.video_follow_ai_recognized, recognized)
            } else {
                base
            }
        }
    }

    private fun startPronunciationAssessment() {
        if (isRecording) return
        if (viewModel.state.value.pronunciationBusy) return
        val segment = currentSegment ?: return
        val cue = currentCue ?: return
        val path = recordingPath?.takeIf { File(it).exists() }
        if (path == null) {
            Toast.makeText(this, R.string.video_follow_no_recording, Toast.LENGTH_SHORT).show()
            return
        }
        pauseForReading()
        followModelPlaying = false
        viewModel.assessPronunciation(segment.id, File(path), cue.text)
    }

    private fun showAiFailure(event: LessonEvent.AiFailure) {
        val (messageRes, needsAccount) = aiFailureMessage(event.context, event.code)
        if (needsAccount) {
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.video_ai_title)
                .setMessage(messageRes)
                .setNegativeButton(R.string.video_cancel, null)
                .setPositiveButton(R.string.video_account) { _, _ ->
                    startActivity(Intent(this, AccountActivity::class.java))
                }
                .show()
        } else {
            Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
        }
    }

    private fun aiFailureMessage(context: AiContext, code: String): Pair<Int, Boolean> {
        if (code == "login_required" || code == "membership_required" ||
            code == "session_expired" || code == "session_unauthorized"
        ) {
            val message = if (context == AiContext.SUBTITLE) {
                R.string.video_import_ai_member_required
            } else {
                R.string.video_follow_ai_member_required
            }
            return message to true
        }
        if (code == "consent_required") {
            return R.string.account_consent_required_for_ai to true
        }
        val message = when (context) {
            AiContext.SUBTITLE -> when (code) {
                "cloud_unsupported" -> R.string.video_import_ai_cloud_unsupported
                "not_configured" -> R.string.video_import_ai_disabled
                "no_audio_track", "no_audio" -> R.string.video_import_ai_no_audio
                "unsupported_audio_format", "audio_extraction_failed" ->
                    R.string.video_import_ai_unsupported_audio
                "payload_too_large" -> R.string.video_import_ai_too_large
                "network" -> R.string.video_no_network
                else -> R.string.video_import_ai_not_ready
            }
            AiContext.PRONUNCIATION -> when (code) {
                "not_configured" -> R.string.video_follow_ai_disabled
                "pronunciation_unrecognized" -> R.string.video_follow_ai_unrecognized
                "network" -> R.string.video_no_network
                "no_audio", "no_audio_track" -> R.string.video_follow_no_recording
                else -> R.string.video_follow_ai_not_ready
            }
        }
        return message to false
    }

    private fun showPermissionDialog() {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_follow_permission_title)
            .setMessage(R.string.video_follow_permission_body)
            .setNegativeButton(R.string.video_cancel, null)
            .setPositiveButton(R.string.video_follow_permission_confirm) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
                runCatching { startActivity(intent) }
            }
            .show()
    }

    private fun showRenameDialog() {
        val detail = viewModel.state.value.detail ?: return
        val dialogBinding = DialogSimpleInputBinding.inflate(layoutInflater)
        dialogBinding.inputLayout.hint = getString(R.string.video_import_rename_hint)
        dialogBinding.inputEdit.setText(detail.summary.title)
        dialogBinding.inputEdit.setSelection(detail.summary.title.length)
        val dialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_import_rename_title)
            .setView(dialogBinding.root)
            .setCancelable(true)
            .create()
        dialogBinding.buttonCancel.setOnClickListener { dialog.dismiss() }
        dialogBinding.buttonConfirm.setOnClickListener {
            val title = dialogBinding.inputEdit.text?.toString()?.trim().orEmpty()
            if (title.isEmpty()) {
                dialogBinding.inputLayout.error = getString(R.string.video_lesson_name_empty)
                return@setOnClickListener
            }
            dialogBinding.inputLayout.error = null
            viewModel.renameLesson(title)
            dialog.dismiss()
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    private fun confirmDelete() {
        val detail = viewModel.state.value.detail ?: return
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_import_delete_title)
            .setMessage(getString(R.string.video_import_delete_message, detail.summary.title))
            .setNegativeButton(R.string.video_cancel, null)
            .setPositiveButton(R.string.video_import_delete_confirm) { _, _ ->
                if (isRecording) finishRecording()
                stopMinePlayback()
                viewModel.deleteLesson()
            }
            .show()
    }

    private fun updateSubtitleOverlay(cue: LessonCueItem, positionMs: Long) {
        if (positionMs >= cue.startMs && positionMs < cue.endMs && cue.text.isNotBlank()) {
            binding.videoLessonSubtitleOverlay.text = cue.text
            binding.videoLessonSubtitleOverlay.isVisible = true
        } else {
            binding.videoLessonSubtitleOverlay.isVisible = false
        }
    }

    companion object {
        const val EXTRA_LESSON_ID = "lesson_id"
    }
}
