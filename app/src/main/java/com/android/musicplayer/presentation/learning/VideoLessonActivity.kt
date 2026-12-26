package com.android.musicplayer.presentation.learning

import android.Manifest
import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.databinding.ActivityVideoLessonBinding
import com.android.musicplayer.databinding.DialogProgressBinding
import com.android.musicplayer.databinding.DialogSimpleInputBinding
import com.android.musicplayer.learning.account.LearningSessionTracker
import com.android.musicplayer.learning.domain.AutoQualityController
import com.android.musicplayer.learning.domain.CloudSubtitleReader
import com.android.musicplayer.learning.domain.LessonCueItem
import com.android.musicplayer.learning.domain.LessonCueTimeline
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.SubtitleFileReader
import com.android.musicplayer.learning.domain.SubtitleTooLargeException
import com.android.musicplayer.learning.domain.VideoFolderScanner
import com.android.musicplayer.learning.domain.VideoQuizFrequency
import com.android.musicplayer.learning.domain.WordTokenizer
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.media.CloudVideoStreamResolver
import com.android.musicplayer.learning.media.LearningMediaCapture
import com.android.musicplayer.learning.media.PcmRecorder
import com.android.musicplayer.learning.media.ResolvedVideoStream
import com.android.musicplayer.learning.media.WordContextDraft
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.learning.model.LessonDetail
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.QuizQuestion
import com.android.musicplayer.learning.model.SegmentContent
import com.android.musicplayer.learning.model.SubtitleParseException
import com.android.musicplayer.learning.model.VideoQuality
import com.android.musicplayer.learning.model.WordContext
import com.android.musicplayer.learning.model.WordToken
import com.android.musicplayer.usage.UsageBlock
import com.android.musicplayer.usage.UsageBlockReason
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvLocalMediaPickerActivity
import com.android.musicplayer.presentation.tv.TvMediaPickMode
import com.android.musicplayer.utils.userMessage
import com.android.player.video.VideoLessonPlayer
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class VideoLessonActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoLessonBinding
    private val viewModel: VideoLessonViewModel by viewModel()
    private val wordbookRepository: WordbookRepository by inject()
    private val lessonRepository: LessonRepository by inject()
    private val sessionTracker: LearningSessionTracker by inject()
    private val cloudSubtitleReader: CloudSubtitleReader by inject()
    private val mediaCapture: LearningMediaCapture by inject()
    private val streamResolver: CloudVideoStreamResolver by inject()
    private val qualityController = AutoQualityController()

    private var lessonId: String = ""
    private var autoSidecarSubtitleAttempted = false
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
    private var pendingSeekMs: Long? = null
    private var resumePlaybackOnPrepare = false
    private var pendingRestoreCueIndex: Int? = null
    private var pendingRestoredCueRecordings: Map<String, String>? = null
    private var pendingRestoredRecordingPath: String? = null
    private var restoredFollowPanelVisible = false
    private var lastWasPlayingBeforePause = false
    private var lastPositionBeforePauseMs = 0L
    private var firstFrameRendered = false
    private var lastPosterThumbnail: String? = null
    private var thumbnailCaptureAttempted = false
    private var usingHls = false
    private var resolvingStream = false
    private var prepareGeneration = 0
    private var playbackStarted = false
    private var fallbackAttempted = false
    private var qualityGraceUntil = 0L
    private var lastBandwidthCheckAt = 0L
    private val hlsStreamCache = mutableMapOf<VideoQuality, ResolvedVideoStream>()
    private var lastSubtitleText: String? = null
    private var lastSubtitleVisible: Boolean? = null
    private var lastTimeText: String? = null
    private val thumbnailRequested = HashSet<String>()

    // ---- 断点续播 / 自动播放 / 学习流程（看前热身 → 正片 → 片中小考 → 片尾考题） ----
    private enum class TvFlowPhase { NONE, PRE_STUDY, PLAYING, MID_QUIZ, END_QUIZ, COMPLETED }

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var freshEntry = false
    private var autoPlayStartedOnce = false
    private var userPaused = false
    private var resumeApplied = false
    private var resumeHintPending = false
    private var startPositionForSessionMs = 0L
    private var lastPositionSavedAt = 0L
    private var lastSavedPositionMs = -1L
    private var videoEndReached = false
    private var endQuizLaunched = false
    private var restoredTvFlowPhase: TvFlowPhase = TvFlowPhase.NONE
    private var restoredMidQuizSegmentId: String? = null
    private var wasPlayingBeforeExitDialog = false
    private var exitDialog: AlertDialog? = null
    private var awaitingEndQuizResult = false
    private var evaluateQuizReturnOnRender = false
    private var restoredMidQuizAnswered = false
    private var restoredMidQuizWrongAttempts = 0
    private var restoredPreStudyRemainingMs = 0L

    private var tvFlowPhase: TvFlowPhase = TvFlowPhase.NONE
    private var tvFlowOverlayVisible = false
    private var tvFlowOverlay: View? = null
    private var tvFlowCard: View? = null
    private var tvFlowTag: TextView? = null
    private var tvFlowHint: TextView? = null
    private var tvFlowTitle: TextView? = null
    private var tvFlowBody: TextView? = null
    private var tvFlowWords: LinearLayout? = null
    private var tvFlowQuiz: View? = null
    private var tvFlowPrompt: TextView? = null
    private var tvFlowOptions: LinearLayout? = null
    private var tvFlowFeedback: TextView? = null
    private var tvFlowProgress: ProgressBar? = null
    private var tvFlowActions: View? = null
    private var tvFlowPrimary: MaterialButton? = null
    private var tvFlowSecondary: MaterialButton? = null
    private var tvFlowPrimaryAction: (() -> Unit)? = null
    private var tvFlowSecondaryAction: (() -> Unit)? = null
    private var tvFlowInitialFocus: View? = null
    private var tvVideoOsd: TextView? = null
    private val tvFlowHandler = Handler(Looper.getMainLooper())
    private val tvOsdHandler = Handler(Looper.getMainLooper())
    private val tvOsdHideRunnable = Runnable {
        if (::binding.isInitialized) tvVideoOsd?.isVisible = false
    }
    private var preStudyRemainingMs = 0L
    private val preStudyTick = object : Runnable {
        override fun run() {
            if (!::binding.isInitialized || tvFlowPhase != TvFlowPhase.PRE_STUDY) return
            preStudyRemainingMs -= TV_PRE_STUDY_TICK_MS
            if (preStudyRemainingMs <= 0L) {
                finishTvPreStudy()
                return
            }
            val total = (TV_PRE_STUDY_SECONDS * 1000L).coerceAtLeast(1L)
            tvFlowProgress?.progress = ((preStudyRemainingMs * 100) / total).toInt().coerceIn(0, 100)
            val seconds = ((preStudyRemainingMs + 999) / 1000).toInt()
            tvFlowBody?.text = getString(R.string.tv_flow_prestudy_body, seconds)
            tvFlowHandler.postDelayed(this, TV_PRE_STUDY_TICK_MS)
        }
    }
    private var activeMidQuizSegment: SegmentContent? = null
    private var activeMidQuizQuestion: QuizQuestion? = null
    private var midQuizWrongAttempts = 0
    private var midQuizAnswered = false
    private var midQuizResumePositionMs = 0L
    private var midQuizContinuityPos = 0L
    private var lastObservedPositionMs = -1L
    /** 片中小考的时间锚点：上一次小考（或开始/续播）的位置，用来控制出题频率。 */
    private var midQuizAnchorMs = 0L
    private var midQuizAnchorRestored = false
    /** 按台词句数出题时，上一次出题所在的字幕句序号；下一题在第 +N 句的句末触发。 */
    private var midQuizLineAnchorIndex = -1
    private var midQuizLineAnchorRestored = false
    private val midQuizPromptedSegments = HashSet<String>()
    private val midQuizOptionButtons = mutableListOf<MaterialButton>()
    private val midQuizAutoContinueRunnable = Runnable {
        if (tvFlowOverlayVisible && tvFlowPhase == TvFlowPhase.MID_QUIZ && midQuizAnswered) {
            continueTvMidQuiz()
        }
    }

    private val usageHandler = Handler(Looper.getMainLooper())
    private var usageTickerActive = false
    private var lastUsageTickElapsedMs = 0L
    private var usageDialog: AlertDialog? = null
    private val videoUsageTicker = object : Runnable {
        override fun run() {
            if (!usageTickerActive) return
            val now = SystemClock.elapsedRealtime()
            val delta = (now - lastUsageTickElapsedMs).coerceIn(0L, 5_000L)
            lastUsageTickElapsedMs = now
            val block = UsageLimitController.onVideoActiveTime(this@VideoLessonActivity, delta)
            if (block != null) {
                stopVideoUsageTracking()
                player?.pause()
                showUsageBlock(block)
                return
            }
            awardTimeStarMilestones()
            usageHandler.postDelayed(this, VIDEO_USAGE_TICK_MS)
        }
    }

    /** 每专注看动画 10 分钟奖励 1 颗小星星，每天最多 3 颗；不打断播放，只轻提示。 */
    private fun awardTimeStarMilestones() {
        val buckets = LearningProgressStore.consumeTimeStarGrants(this)
        if (buckets.isEmpty()) return
        val day = LearningProgressStore.state.value.dayKey
        lifecycleScope.launch {
            var grantedAny = false
            for (bucket in buckets) {
                val granted = runCatching {
                    lessonRepository.grantReward(
                        id = "time:$day:$bucket",
                        type = "STAR",
                        title = getString(R.string.reward_time_star_title, bucket * 10),
                        detail = getString(R.string.reward_time_star_detail),
                        stars = 1,
                        lessonId = lessonId
                    )
                }.getOrDefault(false)
                grantedAny = grantedAny || granted
            }
            if (grantedAny && !isFinishing && !isDestroyed) {
                Toast.makeText(
                    this@VideoLessonActivity,
                    getString(R.string.reward_time_star_toast, buckets.last() * 10),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private val hideControlsRunnable = Runnable {
        if (::binding.isInitialized && player?.isPlaying == true &&
            !TvMode.isTelevision(this)
        ) {
            binding.videoLessonPlay.isVisible = false
        }
    }
    private var tvInitialFocusRequested = false
    private var tvControlsVisible = true
    private var tvWordOverlayVisible = false
    private var tvTopOverlay: View? = null
    private var tvBottomOverlay: View? = null
    private var tvWordOverlay: View? = null
    private var tvWordScroll: HorizontalScrollView? = null
    private var tvWordRow: LinearLayout? = null
    private var tvWordHint: TextView? = null
    private var tvWordEmoji: TextView? = null
    private var tvWordTitle: TextView? = null
    private var tvWordPhonetic: TextView? = null
    private var tvWordPos: TextView? = null
    private var tvWordLevel: TextView? = null
    private var tvWordMeaning: TextView? = null
    private var tvWordDefinition: TextView? = null
    private var tvWordExampleEn: TextView? = null
    private var tvWordExampleZh: TextView? = null
    private var tvWordAddButton: MaterialButton? = null
    private var tvWordCloseButton: MaterialButton? = null
    private var tvWordEntries: Map<String, LexiconEntry> = emptyMap()
    private var tvRenderedWordKey: String? = null
    private var tvCurrentWordKey: String? = null
    private var tvWordLoading = false
    private var tvWordAdding = false
    private var tvWordAdded = false
    private var tvWordEntry: LexiconEntry? = null
    private var tvWordExampleSentence: String? = null
    private var tvWordExampleTranslation: String? = null
    private var tvWordSegment: SegmentContent? = null
    private var tvWordCue: LessonCueItem? = null
    private var tvWordOriginView: View? = null
    private var tvWordLookupJob: Job? = null
    private val tvAutoHideHandler = Handler(Looper.getMainLooper())
    private val tvAutoHideRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!::binding.isInitialized || !TvMode.isTelevision(this@VideoLessonActivity)) {
                return
            }
            if (tvWordOverlayVisible || tvFlowOverlayVisible || exitDialog?.isShowing == true) {
                return
            }
            if (player?.isPlaying == true && !isRecording) {
                if (isDescendantOfView(currentFocus, tvWordRow)) {
                    tvAutoHideHandler.postDelayed(this, TV_AUTO_HIDE_MS)
                    return
                }
                setTvControlsVisible(false)
            }
        }
    }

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

    private val pickTvSubtitle = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let(::importSubtitle)
        }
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
            if (dismissTvWordOverlay()) return
            if (exitDialog?.isShowing == true) {
                exitDialog?.dismiss()
                return
            }
            if (tvFlowOverlayVisible) {
                when (tvFlowPhase) {
                    TvFlowPhase.MID_QUIZ -> {
                        skipTvMidQuizAndResume()
                        return
                    }
                    TvFlowPhase.PRE_STUDY -> {
                        finishToLibrary()
                        return
                    }
                    TvFlowPhase.END_QUIZ, TvFlowPhase.COMPLETED -> {
                        finishToLibrary()
                        return
                    }
                    else -> {
                        finishToLibrary()
                        return
                    }
                }
            }
            if (TvMode.isTelevision(this@VideoLessonActivity)) {
                // 电视端返回键是“先退回观看，再退出”：控制条还在时先收起并恢复播放；
                // 控制条已收起、正在看动画时直接退出并记住进度，不再弹确认框打断。
                if (tvControlsVisible) {
                    returnToTvPlaybackFromControls()
                } else {
                    finishToLibrary()
                }
                return
            }
            // 手机/平板保留退出确认，避免孩子误触丢进度。
            confirmExitPlayback()
        }
    }

    private fun returnToTvPlaybackFromControls() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        cancelTvControlsAutoHide()
        setTvControlsVisible(false)
        if (player?.isPlaying != true) {
            if (blockVideoIfNeeded()) {
                setTvControlsVisible(true)
                return
            }
            player?.play()
        }
        tvFlowHandler.post {
            if (!::binding.isInitialized || tvFlowOverlayVisible || tvWordOverlayVisible) {
                return@post
            }
            if (!tvControlsVisible) {
                binding.videoLessonStage.requestFocus()
            }
        }
    }

    private val playerListener = object : VideoLessonPlayer.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!::binding.isInitialized) return
            if (isPlaying) {
                val block = UsageLimitController.checkVideoStart(this@VideoLessonActivity)
                if (block != null) {
                    stopVideoUsageTracking()
                    binding.videoLessonPlay.post {
                        player?.pause()
                        showUsageBlock(block)
                    }
                } else {
                    startVideoUsageTracking()
                }
            } else {
                stopVideoUsageTracking()
            }
            binding.videoLessonPlay.setImageResource(
                if (isPlaying) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_24
            )
            binding.videoLessonPlay.contentDescription = getString(
                if (isPlaying) R.string.video_pause else R.string.video_play
            )
            if (tvFlowOverlayVisible) {
                if (isPlaying) playbackStarted = true
                cancelTvControlsAutoHide()
                return
            }
            if (isPlaying) {
                playbackStarted = true
                hidePlaybackControls()
            } else {
                showPlaybackControls()
                if (TvMode.isTelevision(this@VideoLessonActivity) && !tvWordOverlayVisible) {
                    ensureTvPauseFocus()
                }
            }
        }

        override fun onRenderedFirstFrame() {
            if (!::binding.isInitialized) return
            firstFrameRendered = true
            binding.videoLessonPoster.isVisible = false
            maybeCaptureThumbnailFromPlayer()
        }

        override fun onBufferingChanged(isBuffering: Boolean) {
            if (!::binding.isInitialized) return
            if (!resolvingStream) {
                showBuffering(isBuffering, R.string.video_buffering)
            }
            if (isBuffering && usingHls && qualityController.autoMode && playbackStarted &&
                !isRecording && !resolvingStream
            ) {
                val now = SystemClock.elapsedRealtime()
                if (now >= qualityGraceUntil) {
                    val target = qualityController.onRebuffer(now)
                    if (target != null && target != qualityController.currentQuality) {
                        switchQuality(target)
                    }
                }
            }
        }

        override fun onPositionChanged(positionMs: Long) {
            handlePositionChanged(positionMs)
        }

        override fun onSegmentEnded() {
            handlePlaybackEnded()
        }

        override fun onPlaybackError(userMessage: String?) {
            if (!::binding.isInitialized) return
            val detail = viewModel.state.value.detail
            if (detail != null && detail.summary.isCloud && usingHls && !fallbackAttempted) {
                fallbackToProgressive(detail)
                return
            }
            showBuffering(false)
            Toast.makeText(
                this@VideoLessonActivity,
                userMessage ?: getString(R.string.video_error_generic),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (TvMode.isTelevision(this)) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoLessonBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!UsageLimitController.isVideoPlaybackAllowed(this)) {
            Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        lessonId = intent.getStringExtra(EXTRA_LESSON_ID).orEmpty()
        if (lessonId.isNullOrBlank()) {
            finish()
            return
        }
        if (savedInstanceState != null) {
            pendingSeekMs = savedInstanceState.getLong(STATE_POSITION_MS, 0L)
                .takeIf { it > 0L }
            resumePlaybackOnPrepare = savedInstanceState.getBoolean(STATE_WAS_PLAYING, false)
            pendingRestoreCueIndex = savedInstanceState.getInt(STATE_CUE_INDEX, -1)
                .takeIf { it >= 0 }
            loopEnabled = savedInstanceState.getBoolean(STATE_LOOP_ENABLED, false)
            restoredFollowPanelVisible = savedInstanceState.getBoolean(
                STATE_FOLLOW_PANEL_VISIBLE,
                false
            )
            pendingRestoredRecordingPath = savedInstanceState.getString(STATE_RECORDING_PATH)
            recordingPath = pendingRestoredRecordingPath
            restoredTvFlowPhase = savedInstanceState.getString(STATE_TV_FLOW_PHASE)
                ?.let { name -> runCatching { TvFlowPhase.valueOf(name) }.getOrNull() }
                ?: TvFlowPhase.NONE
            restoredMidQuizSegmentId = savedInstanceState.getString(STATE_MID_QUIZ_SEGMENT_ID)
            restoredMidQuizAnswered = savedInstanceState.getBoolean(STATE_MID_QUIZ_ANSWERED, false)
            restoredMidQuizWrongAttempts = savedInstanceState.getInt(STATE_MID_QUIZ_WRONG, 0)
            restoredPreStudyRemainingMs = savedInstanceState.getLong(
                STATE_PRE_STUDY_REMAINING_MS,
                0L
            )
            if (savedInstanceState.containsKey(STATE_MID_QUIZ_ANCHOR_MS)) {
                midQuizAnchorMs = savedInstanceState.getLong(STATE_MID_QUIZ_ANCHOR_MS, 0L)
                midQuizAnchorRestored = true
            }
            if (savedInstanceState.containsKey(STATE_MID_QUIZ_LINE_ANCHOR)) {
                midQuizLineAnchorIndex = savedInstanceState.getInt(STATE_MID_QUIZ_LINE_ANCHOR, -1)
                midQuizLineAnchorRestored = true
            }
            val savedRecordings = savedInstanceState.getBundle(STATE_CUE_RECORDINGS)
            if (savedRecordings != null) {
                val restored = mutableMapOf<String, String>()
                savedRecordings.keySet().forEach { key ->
                    savedRecordings.getString(key)?.let { restored[key] = it }
                }
                pendingRestoredCueRecordings = restored
            }
        } else {
            val explicitSeek = intent.getLongExtra(EXTRA_SEEK_MS, -1L)
            pendingSeekMs = explicitSeek.takeIf { it >= 0L }
            freshEntry = explicitSeek < 0L
        }
        val savedQuality = AppPreferences.getVideoQualityPreference(this)
        if (savedQuality == "AUTO") {
            qualityController.selectAuto(SystemClock.elapsedRealtime())
        } else {
            val manual = runCatching { VideoQuality.valueOf(savedQuality) }.getOrNull()
            if (manual != null) {
                qualityController.selectManual(manual, SystemClock.elapsedRealtime())
            } else {
                qualityController.selectAuto(SystemClock.elapsedRealtime())
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.root.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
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
        binding.videoLessonQualityChip.setOnClickListener { showQualityMenu() }
        binding.videoLessonStage.setOnClickListener { onStageTapped() }
        binding.videoLessonPlayer.setOnClickListener { onStageTapped() }
        binding.videoLessonPoster.setOnClickListener { onStageTapped() }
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

        binding.videoLessonFollowPanel.isVisible = restoredFollowPanelVisible
        binding.videoLessonBuffering.isVisible = false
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
        if (TvMode.isTelevision(this)) setupTvMode()
    }

    /** 电视端全屏视频 + 遥控器学习交互：播放控制、逐词学习、答题弹框。 */
    private fun setupTvMode() {
        binding.videoLessonStage.fitBounds = true
        binding.videoLessonStage.isFocusable = true
        binding.videoLessonStage.isFocusableInTouchMode = false
        tvTopOverlay = findViewById(R.id.tv_video_top_overlay)
        tvBottomOverlay = findViewById(R.id.tv_video_bottom_overlay)
        tvWordOverlay = findViewById(R.id.tv_word_dialog_scrim)
        tvWordScroll = findViewById(R.id.tv_video_word_scroll)
        tvWordRow = findViewById(R.id.tv_video_word_row)
        tvWordHint = findViewById(R.id.tv_video_word_hint)
        tvWordEmoji = findViewById(R.id.tv_word_emoji)
        tvWordTitle = findViewById(R.id.tv_word_title)
        tvWordPhonetic = findViewById(R.id.tv_word_phonetic)
        tvWordPos = findViewById(R.id.tv_word_pos)
        tvWordLevel = findViewById(R.id.tv_word_level)
        tvWordMeaning = findViewById(R.id.tv_word_meaning)
        tvWordDefinition = findViewById(R.id.tv_word_definition)
        tvWordExampleEn = findViewById(R.id.tv_word_example_en)
        tvWordExampleZh = findViewById(R.id.tv_word_example_zh)
        tvWordAddButton = findViewById(R.id.tv_word_add_button)
        tvWordCloseButton = findViewById(R.id.tv_word_close_button)
        tvFlowOverlay = findViewById(R.id.tv_flow_overlay)
        tvFlowCard = findViewById(R.id.tv_flow_card)
        tvFlowTag = findViewById(R.id.tv_flow_tag)
        tvFlowHint = findViewById(R.id.tv_flow_hint)
        tvFlowTitle = findViewById(R.id.tv_flow_title)
        tvFlowBody = findViewById(R.id.tv_flow_body)
        tvFlowWords = findViewById(R.id.tv_flow_words)
        tvFlowQuiz = findViewById(R.id.tv_flow_quiz)
        tvFlowPrompt = findViewById(R.id.tv_flow_prompt)
        tvFlowOptions = findViewById(R.id.tv_flow_options)
        tvFlowFeedback = findViewById(R.id.tv_flow_feedback)
        tvFlowProgress = findViewById(R.id.tv_flow_progress)
        tvFlowActions = findViewById(R.id.tv_flow_actions)
        tvFlowPrimary = findViewById(R.id.tv_flow_primary)
        tvFlowSecondary = findViewById(R.id.tv_flow_secondary)
        tvVideoOsd = findViewById(R.id.tv_video_osd)
        tvFlowOverlay?.isVisible = false
        tvFlowPrimary?.setOnClickListener { tvFlowPrimaryAction?.invoke() }
        tvFlowSecondary?.setOnClickListener { tvFlowSecondaryAction?.invoke() }
        tvFlowPrimary?.let { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
        tvFlowSecondary?.let { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }

        findViewById<View?>(R.id.tv_video_top_back)?.let { back ->
            back.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            TvFocusStyler.install(back, 1.08f)
        }
        findViewById<View?>(R.id.tv_video_top_more)?.let { more ->
            more.setOnClickListener { binding.videoLessonToolbar.showOverflowMenu() }
            TvFocusStyler.install(more, 1.08f)
        }
        val controls = listOfNotNull(
            binding.videoLessonPlay,
            binding.videoLessonControlReplay,
            binding.videoLessonControlLoop,
            binding.videoLessonPrevSentence,
            binding.videoLessonNextSentence,
            binding.videoLessonQuizButton,
            binding.videoLessonTranslationToggle,
            binding.videoLessonQualityChip,
            binding.videoLessonNext,
            tvWordAddButton,
            tvWordCloseButton,
            binding.videoLessonAddSubtitle,
            binding.videoLessonAddCloudSubtitle,
            binding.videoLessonAiSubtitle
        )
        controls.forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
        if (tvWordAddButton != null) {
            tvWordAddButton?.setOnClickListener { addTvWordToWordbook() }
        }
        if (tvWordCloseButton != null) {
            tvWordCloseButton?.setOnClickListener { dismissTvWordOverlay() }
        }
        setTvControlsVisible(true)
    }

    private fun requestTvInitialFocus() {
        if (!TvMode.isTelevision(this) || tvInitialFocusRequested) return
        if (!::binding.isInitialized || !binding.videoLessonContentGroup.isVisible) return
        tvInitialFocusRequested = true
        binding.videoLessonPlay.post { ensureTvFocus() }
    }

    private fun ensureTvFocus() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (!binding.videoLessonContentGroup.isVisible) {
            focusTvMissingActionIfNeeded()
            return
        }
        if (tvFlowOverlayVisible) {
            val current = currentFocus
            if (current != null && current.isShown && isDescendantOfView(current, tvFlowOverlay)) {
                return
            }
            val target = tvFlowInitialFocus?.takeIf { it.isShown }
                ?: tvFlowPrimary?.takeIf { it.isShown }
                ?: tvFlowSecondary?.takeIf { it.isShown }
                ?: return
            if (!target.requestFocus()) target.requestFocusFromTouch()
            return
        }
        val current = currentFocus
        if (current != null && current.isShown) return
        if (tvWordOverlayVisible) {
            focusTvWordPrimaryAction()
            return
        }
        if (!tvControlsVisible) {
            binding.videoLessonStage.requestFocus()
            return
        }
        val target = binding.videoLessonPlay.takeIf { it.isShown }
            ?: binding.videoLessonQuizButton.takeIf { it.isShown }
            ?: binding.root
        if (!target.requestFocus()) target.requestFocusFromTouch()
    }

    private fun focusTvMissingActionIfNeeded() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (!binding.videoLessonMissingGroup.isVisible) return
        val target = binding.videoLessonAddSubtitle.takeIf { it.isShown }
            ?: binding.videoLessonAddCloudSubtitle.takeIf { it.isShown }
            ?: binding.videoLessonAiSubtitle.takeIf { it.isShown }
            ?: return
        target.post { if (target.isShown && !target.hasFocus()) target.requestFocus() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::binding.isInitialized) {
            binding.root.post { ensureTvFocus() }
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
            if (awaitingEndQuizResult) {
                awaitingEndQuizResult = false
                evaluateQuizReturnOnRender = true
            }
            if (tvFlowPhase == TvFlowPhase.PRE_STUDY && tvFlowOverlayVisible) {
                tvFlowHandler.removeCallbacks(preStudyTick)
                tvFlowHandler.postDelayed(preStudyTick, TV_PRE_STUDY_TICK_MS)
            }
            if (tvFlowPhase == TvFlowPhase.MID_QUIZ && tvFlowOverlayVisible && midQuizAnswered) {
                scheduleMidQuizAutoContinue()
            }
        }
        if (::binding.isInitialized) {
            if (!tvFlowOverlayVisible && !tvWordOverlayVisible) {
                if (player?.isPlaying == true) hidePlaybackControls() else showPlaybackControls()
            }
        }
    }

    override fun onPause() {
        stopVideoUsageTracking()
        cancelTvControlsAutoHide()
        lastWasPlayingBeforePause = player?.isPlaying == true
        lastPositionBeforePauseMs = player?.currentPositionMs ?: pendingSeekMs ?: 0L
        sessionTracker.onActivityPaused()
        if (followModelPlaying) {
            followModelPlaying = false
            applyPlaybackRangeForCurrentCue()
        }
        if (isRecording) finishRecording()
        stopMinePlayback()
        player?.pause()
        if (tvFlowPhase == TvFlowPhase.PRE_STUDY) {
            tvFlowHandler.removeCallbacks(preStudyTick)
        }
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        savePositionNow(force = true)
        if (::binding.isInitialized) binding.videoLessonPlay.removeCallbacks(hideControlsRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::binding.isInitialized) return
        val position = player?.currentPositionMs?.takeIf { it > 0L }
            ?: pendingSeekMs
            ?: lastPositionBeforePauseMs
            ?: 0L
        outState.putLong(STATE_POSITION_MS, position.coerceAtLeast(0L))
        outState.putBoolean(
            STATE_WAS_PLAYING,
            lastWasPlayingBeforePause || resumePlaybackOnPrepare || player?.isPlaying == true
        )
        outState.putInt(STATE_CUE_INDEX, currentCueIndex)
        outState.putBoolean(STATE_LOOP_ENABLED, loopEnabled)
        outState.putBoolean(
            STATE_FOLLOW_PANEL_VISIBLE,
            binding.videoLessonFollowPanel.isVisible
        )
        outState.putString(STATE_RECORDING_PATH, recordingPath)
        outState.putString(STATE_TV_FLOW_PHASE, tvFlowPhase.name)
        outState.putString(
            STATE_MID_QUIZ_SEGMENT_ID,
            activeMidQuizSegment?.id ?: restoredMidQuizSegmentId
        )
        outState.putBoolean(STATE_MID_QUIZ_ANSWERED, midQuizAnswered)
        outState.putInt(STATE_MID_QUIZ_WRONG, midQuizWrongAttempts)
        outState.putLong(STATE_PRE_STUDY_REMAINING_MS, preStudyRemainingMs)
        outState.putLong(STATE_MID_QUIZ_ANCHOR_MS, midQuizAnchorMs)
        outState.putInt(STATE_MID_QUIZ_LINE_ANCHOR, midQuizLineAnchorIndex)
        val recordings = Bundle()
        cueRecordings.forEach { (key, value) -> recordings.putString(key, value) }
        outState.putBundle(STATE_CUE_RECORDINGS, recordings)
    }

    override fun onDestroy() {
        cancelTvControlsAutoHide()
        tvWordLookupJob?.cancel()
        tvWordLookupJob = null
        stopVideoUsageTracking()
        usageDialog?.dismiss()
        usageDialog = null
        aiProgressDialog?.dismiss()
        aiProgressDialog = null
        exitDialog?.dismiss()
        exitDialog = null
        tvFlowHandler.removeCallbacks(preStudyTick)
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        tvOsdHandler.removeCallbacks(tvOsdHideRunnable)
        if (::binding.isInitialized) binding.videoLessonPlay.removeCallbacks(hideControlsRunnable)
        savePositionNow(force = true)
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
        if (detail.summary.status == LessonStatus.NEEDS_SUBTITLE &&
            !detail.summary.isCloud &&
            !autoSidecarSubtitleAttempted
        ) {
            // Single local videos imported without a subtitle still auto-find a
            // same-name SRT/VTT beside the video when playback starts.
            autoSidecarSubtitleAttempted = true
            tryAutoAttachSidecarSubtitle(detail.summary)
        }
        binding.videoLessonLoadingGroup.isVisible = false
        binding.videoLessonContentGroup.isVisible = !missing
        binding.videoLessonMissingGroup.isVisible = missing
        val isCloudVideo = detail.summary.isCloud
        binding.videoLessonQualityChip.isVisible = isCloudVideo
        updateQualityChip()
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
            focusTvMissingActionIfNeeded()
            return
        }

        val timelineChanged = timeline.cues != newTimeline.cues ||
            preparedVideoUri != detail.summary.videoUri
        timeline = newTimeline
        if (timelineChanged || preparedVideoUri == null) {
            prepareLessonPlayback(detail)
        }
        if (!firstFrameRendered) maybeLoadPoster(detail.summary)
        val index = currentCueIndex.coerceIn(0, timeline.size - 1)
        applyCueIndex(detail, index)
        maybeEvaluateQuizReturn(detail)
        requestTvInitialFocus()
    }

    private fun tryAutoAttachSidecarSubtitle(summary: LessonSummary) {
        lifecycleScope.launch {
            val matched = runCatching {
                VideoFolderScanner(this@VideoLessonActivity)
                    .findSubtitleForVideo(Uri.parse(summary.videoUri))
            }.getOrNull() ?: return@launch
            val loaded = runCatching {
                SubtitleFileReader.load(this@VideoLessonActivity, matched.uri)
            }.getOrNull() ?: return@launch
            if (loaded.cues.isEmpty()) return@launch
            val attached = runCatching {
                lessonRepository.replaceSubtitle(summary.id, loaded.cues, loaded.source)
            }.isSuccess
            if (attached && !isFinishing && !isDestroyed) {
                Toast.makeText(
                    this@VideoLessonActivity,
                    getString(R.string.video_lesson_auto_subtitle_attached, matched.fileName),
                    Toast.LENGTH_SHORT
                ).show()
                viewModel.refresh()
            } else if (!attached) {
                // Allow a later manual retry without looping within this render.
                autoSidecarSubtitleAttempted = false
            }
        }
    }

    private fun prepareLessonPlayback(detail: LessonDetail) {
        val videoPlayer = player ?: return
        if (isRecording) finishRecording()
        stopMinePlayback()
        followModelPlaying = false
        val hadPreparedBefore = preparedVideoUri != null
        val previousPosition = if (hadPreparedBefore) {
            (player?.currentPositionMs ?: 0L).coerceAtLeast(0L)
        } else {
            0L
        }
        preparedVideoUri = detail.summary.videoUri
        val totalDuration = timelineDurationMs(detail)
        val startPositionMs = when {
            pendingSeekMs != null -> pendingSeekMs!!.coerceAtLeast(0L)
            hadPreparedBefore && resumeApplied -> previousPosition
            !resumeApplied -> {
                resumeApplied = true
                val saved = detail.summary.lastPositionMs
                val resumable = saved >= RESUME_MIN_POSITION_MS &&
                    saved < totalDuration - RESUME_END_GUARD_MS &&
                    !detail.summary.completed &&
                    !detail.episodeQuizPassed
                if (resumable) {
                    resumeHintPending = true
                    saved
                } else {
                    0L
                }
            }
            else -> 0L
        }
        resumeApplied = true
        startPositionForSessionMs = startPositionMs
        if (!hadPreparedBefore && !midQuizAnchorRestored) {
            midQuizAnchorMs = startPositionMs
        }
        midQuizAnchorRestored = false
        lastObservedPositionMs = startPositionMs
        videoEndReached = false
        endQuizLaunched = false
        awaitingEndQuizResult = false
        evaluateQuizReturnOnRender = false
        val startIndex = when {
            timeline.size == 0 -> 0
            startPositionMs > 0L -> timeline.indexAt(startPositionMs)
            else -> (pendingRestoreCueIndex ?: 0).coerceIn(0, timeline.size - 1)
        }
        if (!hadPreparedBefore && !midQuizLineAnchorRestored) {
            midQuizLineAnchorIndex = startIndex - 1
        }
        midQuizLineAnchorRestored = false
        currentCueIndex = startIndex
        currentCue = timeline.get(startIndex)
        currentSegment = currentCue?.let { detail.segments.getOrNull(it.segmentIndex) }
        pendingRestoredCueRecordings?.let { restored ->
            cueRecordings.clear()
            cueRecordings.putAll(restored)
        } ?: cueRecordings.clear()
        pendingRestoredCueRecordings = null
        currentCue?.let { cue ->
            recordingPath = currentSegment?.let { recordingPathForCue(it, cue) }
                ?: pendingRestoredRecordingPath?.takeIf { cue.index == pendingRestoreCueIndex }
        }
        pendingRestoredRecordingPath = null
        firstFrameRendered = false
        lastPosterThumbnail = null
        thumbnailCaptureAttempted = false
        playbackStarted = false
        fallbackAttempted = false
        usingHls = false
        resolvingStream = false
        binding.videoLessonPoster.isVisible = true
        maybeLoadPoster(detail.summary)
        maybeGenerateLessonThumbnail(detail.summary)
        val total = totalDuration
        val startProgress = startPositionMs.coerceIn(0L, total)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        binding.videoLessonSeek.max = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
        binding.videoLessonSeek.progress = startProgress
        binding.videoLessonTime.text = getString(
            R.string.video_lesson_time_format,
            LearningFormat.clock(startPositionMs),
            LearningFormat.clock(total)
        )
        binding.videoLessonSubtitleOverlay.isVisible = false
        lastSubtitleText = null
        lastSubtitleVisible = false
        lastTimeText = null
        currentCue?.let { updateSubtitleOverlay(it, startPositionMs) }
        binding.videoLessonPlay.setImageResource(R.drawable.baseline_play_arrow_24)
        binding.videoLessonPlay.contentDescription = getString(R.string.video_play)
        binding.videoLessonPlay.isVisible = true
        binding.videoFollowStatus.text = ""
        val generation = ++prepareGeneration
        showBuffering(true, R.string.video_loading_stream)
        if (!detail.summary.isCloud) {
            resolvingStream = false
            usingHls = false
            binding.videoLessonQualityChip.isVisible = false
            videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
            videoPlayer.prepare(Uri.parse(detail.summary.videoUri), startPositionMs, Long.MAX_VALUE)
            finishInitialPrepare()
            return
        }
        binding.videoLessonQualityChip.isVisible = true
        resolvingStream = true
        val targetQuality = qualityController.currentQuality
        updateQualityChip()
        lifecycleScope.launch {
            val stream = resolveStream(detail.summary, targetQuality)
            if (generation != prepareGeneration || isFinishing || isDestroyed) return@launch
            resolvingStream = false
            usingHls = stream.isHls
            if (stream.isHls) hlsStreamCache[targetQuality] = stream
            videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
            videoPlayer.prepare(stream.uri, startPositionMs, Long.MAX_VALUE, stream.mimeType)
            finishInitialPrepare()
            updateQualityChip()
            if (!stream.isHls) showBuffering(true, R.string.video_buffering)
        }
    }

    private suspend fun resolveStream(
        summary: LessonSummary,
        quality: VideoQuality
    ): ResolvedVideoStream {
        val cached = hlsStreamCache[quality]
        if (cached != null) {
            val path = cached.uri.path
            if (cached.uri.scheme == "file" && path != null && File(path).isFile) return cached
        }
        return streamResolver.resolve(summary, quality)
    }

    private fun switchQuality(target: VideoQuality) {
        val detail = viewModel.state.value.detail ?: return
        val videoPlayer = player ?: return
        if (!detail.summary.isCloud || resolvingStream || isRecording) return
        val generation = ++prepareGeneration
        val startPosition = videoPlayer.currentPositionMs.coerceAtLeast(0L)
        val wasPlaying = videoPlayer.isPlaying
        resolvingStream = true
        qualityGraceUntil = SystemClock.elapsedRealtime() + 5_000L
        showBuffering(true, R.string.video_switching_quality)
        lifecycleScope.launch {
            val stream = resolveStream(detail.summary, target)
            if (generation != prepareGeneration || isFinishing || isDestroyed) return@launch
            resolvingStream = false
            val now = SystemClock.elapsedRealtime()
            usingHls = stream.isHls
            if (stream.isHls) {
                hlsStreamCache[target] = stream
                qualityController.confirmSwitch(target, now)
                AppPreferences.setVideoQualityPreference(
                    this@VideoLessonActivity,
                    if (qualityController.autoMode) "AUTO" else target.name
                )
            } else {
                qualityController.noteFailedAttempt(now)
                Toast.makeText(
                    this@VideoLessonActivity,
                    R.string.video_quality_switch_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
            videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
            videoPlayer.prepare(stream.uri, startPosition, Long.MAX_VALUE, stream.mimeType)
            if (loopEnabled) applyPlaybackRangeForCurrentCue()
            if (wasPlaying) videoPlayer.play()
            updateQualityChip()
        }
    }

    private fun fallbackToProgressive(detail: LessonDetail) {
        val videoPlayer = player ?: return
        fallbackAttempted = true
        val position = videoPlayer.currentPositionMs.coerceAtLeast(0L)
        val wasPlaying = videoPlayer.isPlaying
        ++prepareGeneration
        resolvingStream = false
        usingHls = false
        qualityGraceUntil = SystemClock.elapsedRealtime() + 5_000L
        showBuffering(true, R.string.video_loading_stream)
        videoPlayer.setSegment(0L, Long.MAX_VALUE, false)
        videoPlayer.prepare(Uri.parse(detail.summary.videoUri), position, Long.MAX_VALUE)
        if (loopEnabled) applyPlaybackRangeForCurrentCue()
        if (wasPlaying) videoPlayer.play()
        updateQualityChip()
        Toast.makeText(this, R.string.video_quality_switch_failed, Toast.LENGTH_SHORT).show()
    }

    private fun showQualityMenu() {
        if (isRecording) return
        val detail = viewModel.state.value.detail ?: return
        if (!detail.summary.isCloud) return
        val popup = PopupMenu(this, binding.videoLessonQualityChip)
        val autoTitle = if (qualityController.autoMode) {
            "✓ " + getString(R.string.video_quality_auto)
        } else {
            getString(R.string.video_quality_auto)
        }
        popup.menu.add(0, MENU_QUALITY_AUTO, 0, autoTitle)
        VideoQuality.entries.forEachIndexed { index, quality ->
            val title = if (!qualityController.autoMode && quality == qualityController.currentQuality) {
                "✓ ${quality.label}"
            } else {
                quality.label
            }
            popup.menu.add(0, MENU_QUALITY_BASE + index, index + 1, title)
        }
        popup.setOnMenuItemClickListener { item ->
            val now = SystemClock.elapsedRealtime()
            when {
                item.itemId == MENU_QUALITY_AUTO -> {
                    qualityController.selectAuto(now)
                    AppPreferences.setVideoQualityPreference(this, "AUTO")
                    lastBandwidthCheckAt = 0L
                    updateQualityChip()
                    if (!usingHls) switchQuality(qualityController.currentQuality)
                }
                item.itemId >= MENU_QUALITY_BASE -> {
                    val target = VideoQuality.entries.getOrNull(item.itemId - MENU_QUALITY_BASE)
                        ?: return@setOnMenuItemClickListener false
                    val previous = qualityController.currentQuality
                    qualityController.selectManual(target, now)
                    AppPreferences.setVideoQualityPreference(this, target.name)
                    updateQualityChip()
                    if (target != previous || !usingHls) switchQuality(target)
                }
            }
            true
        }
        popup.show()
    }

    private fun updateQualityChip() {
        if (!::binding.isInitialized) return
        val detail = viewModel.state.value.detail
        val cloud = detail?.summary?.isCloud == true
        binding.videoLessonQualityChip.isVisible = cloud
        if (!cloud) return
        val label = when {
            !usingHls && !resolvingStream -> getString(R.string.video_quality_chip_original)
            qualityController.autoMode -> getString(
                R.string.video_quality_chip_auto,
                qualityController.currentQuality.label
            )
            else -> qualityController.currentQuality.label
        }
        binding.videoLessonQualityChip.text = label
    }

    private fun maybeAutoQualitySwitch() {
        val detail = viewModel.state.value.detail ?: return
        val videoPlayer = player ?: return
        if (!detail.summary.isCloud || !usingHls || resolvingStream || isRecording ||
            !qualityController.autoMode || !playbackStarted || !videoPlayer.isPlaying
        ) return
        val now = SystemClock.elapsedRealtime()
        if (now < qualityGraceUntil) return
        if (now - lastBandwidthCheckAt < 1_000L) return
        lastBandwidthCheckAt = now
        val bandwidth = videoPlayer.bandwidthEstimateBps
        if (bandwidth <= 0L) return
        val buffered = (videoPlayer.bufferedPositionMs - videoPlayer.currentPositionMs)
            .coerceAtLeast(0L)
        val target = qualityController.onBandwidthSample(now, bandwidth, buffered) ?: return
        if (target != qualityController.currentQuality) switchQuality(target)
    }

    private fun showBuffering(
        visible: Boolean,
        @StringRes textRes: Int = R.string.video_buffering
    ) {
        if (!::binding.isInitialized) return
        binding.videoLessonBuffering.isVisible = visible
        if (visible) binding.videoLessonBufferingText.setText(textRes)
    }

    private fun finishInitialPrepare() {
        pendingSeekMs = null
        pendingRestoreCueIndex = null
        if (loopEnabled) applyPlaybackRangeForCurrentCue()
        val detail = viewModel.state.value.detail ?: return
        if (!TvMode.isTelevision(this)) {
            if (resumePlaybackOnPrepare) {
                resumePlaybackOnPrepare = false
                freshEntry = false
                autoPlayStartedOnce = true
                tvFlowPhase = TvFlowPhase.PLAYING
                if (!blockVideoIfNeeded()) player?.play()
            } else if (freshEntry && !autoPlayStartedOnce) {
                freshEntry = false
                autoPlayStartedOnce = true
                tvFlowPhase = TvFlowPhase.PLAYING
                if (blockVideoIfNeeded()) return
                showResumeHintIfPending()
                player?.play()
            }
            return
        }
        if (restoredTvFlowPhase != TvFlowPhase.NONE) {
            val phase = restoredTvFlowPhase
            restoredTvFlowPhase = TvFlowPhase.NONE
            restoreTvFlowPhase(detail, phase)
            return
        }
        if (tvFlowPhase != TvFlowPhase.NONE && tvFlowPhase != TvFlowPhase.PLAYING) return
        if (freshEntry && !autoPlayStartedOnce) {
            freshEntry = false
            if (!detail.episodeQuizPassed && !detail.summary.completed &&
                startPositionForSessionMs < RESUME_MIN_POSITION_MS
            ) {
                showTvPreStudy(detail)
            } else {
                autoPlayStartedOnce = true
                tvFlowPhase = TvFlowPhase.PLAYING
                if (!blockVideoIfNeeded()) {
                    showResumeHintIfPending()
                    player?.play()
                }
            }
            return
        }
        if (resumePlaybackOnPrepare) {
            resumePlaybackOnPrepare = false
            autoPlayStartedOnce = true
            tvFlowPhase = TvFlowPhase.PLAYING
            if (!blockVideoIfNeeded()) player?.play()
            return
        }
        if (tvFlowPhase == TvFlowPhase.NONE) {
            tvFlowPhase = TvFlowPhase.PLAYING
        }
    }

    private fun showResumeHintIfPending() {
        if (!resumeHintPending) return
        resumeHintPending = false
        Toast.makeText(this, R.string.video_lesson_resumed_from, Toast.LENGTH_SHORT).show()
    }

    private fun maybeLoadPoster(summary: LessonSummary) {
        if (!::binding.isInitialized || firstFrameRendered) return
        val path = summary.thumbnailPath?.takeIf { it.isNotBlank() && File(it).isFile }
        if (path == lastPosterThumbnail && binding.videoLessonPoster.isVisible) return
        lastPosterThumbnail = path
        binding.videoLessonPoster.isVisible = true
        if (path != null) {
            binding.videoLessonPoster.load(File(path)) {
                crossfade(true)
                fallback(R.drawable.scene_sunrise)
                error(R.drawable.scene_sunrise)
            }
        } else {
            binding.videoLessonPoster.load(R.drawable.scene_sunrise)
        }
    }

    private fun maybeGenerateLessonThumbnail(summary: LessonSummary) {
        val path = summary.thumbnailPath
        if (!path.isNullOrBlank() && File(path).isFile) return
        if (!thumbnailRequested.add(summary.id)) return
        lifecycleScope.launch {
            val generated = runCatching { mediaCapture.ensureLessonThumbnail(summary) }.getOrNull()
            if (generated != null) {
                viewModel.updateThumbnail(generated)
            } else {
                thumbnailRequested.remove(summary.id)
            }
        }
    }

    private fun maybeCaptureThumbnailFromPlayer() {
        if (thumbnailCaptureAttempted) return
        val summary = viewModel.state.value.detail?.summary ?: return
        val path = summary.thumbnailPath
        if (!path.isNullOrBlank() && File(path).isFile) return
        thumbnailCaptureAttempted = true
        lifecycleScope.launch {
            val captured = runCatching {
                mediaCapture.captureLessonThumbnailFromPlayer(binding.videoLessonPlayer, summary.id)
            }.getOrNull()
            if (captured != null) viewModel.updateThumbnail(captured)
        }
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
            binding.videoLessonQuizButton.setText(
                if (isLandscape()) R.string.video_lesson_quiz_short
                else R.string.video_lesson_quiz
            )
        }

        val keywords = keywordsForCue(segment, cueItem.text)
        renderSentence(cueItem.text, keywords, segment, cueItem)
        renderKeywords(keywords, segment, cueItem)
        renderPronunciation(detail, segment, state)
        updateFollowButtons()
        updateTransportEnabled()
        if (TvMode.isTelevision(this)) renderTvCue(detail, cueItem, segment, state)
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

    private fun renderTvCue(
        detail: LessonDetail,
        cueItem: LessonCueItem,
        segment: SegmentContent,
        state: LessonUiState
    ) {
        if (!TvMode.isTelevision(this)) return
        val wordKey = "${cueItem.index}:${cueItem.text}"
        tvCurrentWordKey = wordKey
        if (tvControlsVisible) {
            ensureTvWordStrip(cueItem, segment, wordKey)
        }
        val focused = currentFocus
        if (focused == null || !isDescendantOfView(focused, tvWordRow)) {
            tvWordHint?.setText(R.string.tv_video_word_hint_default)
        }
        val position = player?.currentPositionMs ?: cueItem.startMs
        updateSubtitleOverlay(cueItem, position)
    }

    private fun ensureTvWordStrip(cueItem: LessonCueItem, segment: SegmentContent, key: String) {
        val row = tvWordRow ?: return
        if (tvRenderedWordKey == key && row.childCount > 0) return
        renderTvWordStrip(cueItem, segment, key)
    }

    private fun renderTvWordStrip(
        cueItem: LessonCueItem,
        segment: SegmentContent,
        key: String
    ) {
        val row = tvWordRow ?: return
        val hadFocus = isDescendantOfView(currentFocus, row)
        row.removeAllViews()
        tvRenderedWordKey = key
        val keywords = keywordsForCue(segment, cueItem.text)
        val keywordMap = HashMap<String, LexiconEntry>()
        keywords.forEach { entry ->
            keywordMap[entry.word.lowercase()] = entry
            entry.forms.forEach { keywordMap[it.lowercase()] = entry }
        }
        tvWordEntries = keywordMap
        val tokens = WordTokenizer.tokenize(cueItem.text)
        tvWordScroll?.isVisible = tokens.isNotEmpty()
        if (tokens.isEmpty()) {
            tvWordHint?.setText(R.string.tv_video_word_hint_default)
            return
        }
        val density = resources.displayMetrics.density
        tokens.forEach { token ->
            val keyword = keywordMap[token.normalized]
            val chip = TextView(this).apply {
                text = token.surface
                setTextColor(ContextCompat.getColor(context, R.color.text_on_media))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setTypeface(
                    typeface,
                    if (keyword != null) android.graphics.Typeface.BOLD
                    else android.graphics.Typeface.NORMAL
                )
                background = ContextCompat.getDrawable(context, R.drawable.bg_tv_video_word_chip)
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(
                    (14 * density).toInt(),
                    (8 * density).toInt(),
                    (14 * density).toInt(),
                    (8 * density).toInt()
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * density).toInt() }
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = false
                contentDescription = token.surface
                setOnClickListener {
                    openTvWord(token, keyword, segment, cueItem, this)
                }
            }
            TvFocusStyler.install(chip, 1.08f) { hasFocus ->
                if (hasFocus) {
                    updateTvWordHint(token, keyword)
                    val scroll = tvWordScroll ?: return@install
                    scroll.post {
                        val target = (chip.left - (scroll.width - chip.width) / 2)
                            .coerceAtLeast(0)
                        scroll.smoothScrollTo(target, 0)
                    }
                }
            }
            row.addView(chip)
        }
        if (hadFocus) {
            row.post { row.getChildAt(0)?.requestFocus() }
        }
    }

    private fun updateTvWordHint(token: WordToken, keyword: LexiconEntry?) {
        val hint = tvWordHint ?: return
        val meaning = keyword?.meaningZh?.takeIf { it.isNotBlank() }
        hint.text = if (meaning != null) {
            getString(R.string.tv_video_word_hint_meaning, token.surface, meaning)
        } else {
            getString(R.string.tv_video_word_hint_focus, token.surface)
        }
    }

    private fun openTvWord(
        token: WordToken,
        keyword: LexiconEntry?,
        segment: SegmentContent,
        cueItem: LessonCueItem,
        origin: View
    ) {
        if (tvWordOverlayVisible) return
        pauseForReading()
        cancelTvControlsAutoHide()
        tvWordOriginView = origin
        tvWordSegment = segment
        tvWordCue = cueItem
        tvWordExampleSentence = cueItem.text
        tvWordExampleTranslation = cueItem.translation ?: segment.translation
        tvWordEntry = null
        tvWordAdded = false
        tvWordAdding = false
        tvWordLoading = true
        tvWordLookupJob?.cancel()
        bindTvWordDialog(token.surface, keyword, null, loading = true)
        showTvWordOverlay()
        tvWordLookupJob = lifecycleScope.launch {
            val looked = runCatching { wordbookRepository.lookup(token.surface) }.getOrNull()
                ?: runCatching { wordbookRepository.lookup(token.normalized) }.getOrNull()
            val merged = mergeTvWordEntry(looked, keyword) ?: LexiconEntry(
                word = token.surface,
                phonetic = null,
                meaningZh = "",
                emoji = null,
                level = 2
            )
            val existing = runCatching { wordbookRepository.getWordbookItem(merged.word) }.getOrNull()
                ?: runCatching { wordbookRepository.getWordbookItem(token.surface) }.getOrNull()
            if (!tvWordOverlayVisible) return@launch
            tvWordEntry = merged
            tvWordAdded = existing != null
            tvWordLoading = false
            bindTvWordDialog(merged.word, keyword, merged, loading = false)
            focusTvWordPrimaryAction()
        }
    }

    private fun mergeTvWordEntry(
        primary: LexiconEntry?,
        keyword: LexiconEntry?
    ): LexiconEntry? {
        if (primary == null) return keyword
        if (keyword == null) return primary
        return primary.copy(
            phonetic = primary.phonetic ?: keyword.phonetic,
            meaningZh = primary.meaningZh.ifBlank { keyword.meaningZh },
            emoji = primary.emoji ?: keyword.emoji,
            partOfSpeech = primary.partOfSpeech ?: keyword.partOfSpeech,
            definitionEn = primary.definitionEn ?: keyword.definitionEn,
            forms = if (primary.forms.isEmpty()) keyword.forms else primary.forms
        )
    }

    private fun bindTvWordDialog(
        displayWord: String,
        keyword: LexiconEntry?,
        entry: LexiconEntry?,
        loading: Boolean
    ) {
        val word = entry?.word?.takeIf { it.isNotBlank() } ?: displayWord
        tvWordEmoji?.text = if (loading) {
            "🔍"
        } else {
            entry?.emoji?.takeIf { it.isNotBlank() } ?: word.take(1).uppercase()
        }
        tvWordTitle?.text = word
        val phonetic = entry?.phonetic?.takeIf { it.isNotBlank() }
        tvWordPhonetic?.isVisible = !loading && phonetic != null
        if (!loading && phonetic != null) {
            tvWordPhonetic?.text = getString(R.string.word_phonetic_format, phonetic)
        }
        val pos = entry?.partOfSpeech?.takeIf { it.isNotBlank() }
        tvWordPos?.isVisible = !loading && pos != null
        if (!loading && pos != null) tvWordPos?.text = pos
        tvWordLevel?.isVisible = !loading
        if (!loading) tvWordLevel?.setText(levelLabelRes(entry?.level ?: 2))
        tvWordMeaning?.text = when {
            loading -> getString(R.string.tv_video_word_loading)
            else -> entry?.meaningZh?.takeIf { it.isNotBlank() }
                ?: getString(R.string.word_not_found)
        }
        val definition = entry?.definitionEn?.takeIf { it.isNotBlank() }
        tvWordDefinition?.isVisible = !loading && definition != null
        if (!loading && definition != null) tvWordDefinition?.text = definition
        tvWordExampleEn?.text = tvWordExampleSentence.orEmpty()
        val translation = tvWordExampleTranslation?.takeIf { it.isNotBlank() }
        tvWordExampleZh?.isVisible = translation != null
        if (translation != null) tvWordExampleZh?.text = translation
        val add = tvWordAddButton ?: return
        when {
            loading -> {
                add.isEnabled = false
                add.alpha = 0.55f
                add.setText(R.string.word_add)
            }
            tvWordAdding -> {
                add.isEnabled = true
                add.alpha = 0.75f
                add.setText(R.string.word_add_saving)
            }
            tvWordAdded -> {
                add.isEnabled = false
                add.alpha = 0.55f
                add.setText(R.string.word_added)
            }
            else -> {
                add.isEnabled = true
                add.alpha = 1f
                add.setText(R.string.word_add)
            }
        }
    }

    private fun showTvWordOverlay() {
        val overlay = tvWordOverlay ?: return
        tvWordOverlayVisible = true
        cancelTvControlsAutoHide()
        setTvBackgroundFocusBlocked(true)
        tvWordOverlay?.isVisible = true
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(150L).start()
        refreshTvSubtitle()
    }

    private fun dismissTvWordOverlay(): Boolean {
        if (!tvWordOverlayVisible) return false
        tvWordOverlayVisible = false
        tvWordLookupJob?.cancel()
        tvWordLookupJob = null
        tvWordOverlay?.animate()?.cancel()
        tvWordOverlay?.isVisible = false
        setTvBackgroundFocusBlocked(false)
        refreshTvSubtitle()
        val origin = tvWordOriginView
        tvWordOriginView = null
        binding.root.post {
            if (!::binding.isInitialized) return@post
            val target = when {
                origin != null && origin.isShown -> origin
                tvControlsVisible && binding.videoLessonPlay.isShown -> binding.videoLessonPlay
                else -> binding.videoLessonStage
            }
            if (!target.requestFocus()) target.requestFocusFromTouch()
            if (player?.isPlaying == true) scheduleTvControlsAutoHide()
        }
        return true
    }

    private fun focusTvWordPrimaryAction() {
        val target = when {
            tvWordLoading || tvWordAdded -> tvWordCloseButton
            else -> tvWordAddButton
        } ?: tvWordCloseButton ?: tvWordAddButton ?: return
        target.post {
            if (tvWordOverlayVisible && target.isShown) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    private fun addTvWordToWordbook() {
        if (tvWordLoading || tvWordAdding || tvWordAdded) return
        val entry = tvWordEntry ?: return
        val cue = tvWordCue ?: return
        val detail = viewModel.state.value.detail ?: return
        tvWordAdding = true
        bindTvWordDialog(entry.word, null, entry, loading = false)
        lifecycleScope.launch {
            val entryToSave = if (entry.meaningZh.isBlank()) {
                entry.copy(meaningZh = getString(R.string.word_no_meaning))
            } else {
                entry
            }
            val context = WordContext(
                lessonId = lessonId,
                lessonTitle = detail.summary.title,
                startMs = cue.startMs,
                endMs = cue.endMs
            )
            val ok = runCatching {
                wordbookRepository.addWord(
                    entryToSave,
                    tvWordExampleSentence,
                    tvWordExampleTranslation,
                    lessonId,
                    context
                )
            }.getOrDefault(false)
            val nowAdded = ok || runCatching {
                wordbookRepository.getWordbookItem(entryToSave.word) != null
            }.getOrDefault(false)
            if (isFinishing || isDestroyed) return@launch
            tvWordAdding = false
            if (nowAdded) {
                tvWordEntry = entryToSave
                tvWordAdded = true
                if (tvWordOverlayVisible) {
                    bindTvWordDialog(entryToSave.word, null, entryToSave, loading = false)
                    focusTvWordPrimaryAction()
                }
                Toast.makeText(
                    this@VideoLessonActivity,
                    R.string.word_book_added_message,
                    Toast.LENGTH_SHORT
                ).show()
                val draft = WordContextDraft(
                    videoUri = detail.summary.videoUri,
                    positionMs = cue.startMs,
                    startMs = cue.startMs,
                    endMs = cue.endMs
                )
                mediaCapture.extractWordContextAsync(
                    word = entryToSave.word,
                    draft = draft,
                    needImage = true,
                    needAudio = true
                )
            } else {
                if (tvWordOverlayVisible) {
                    bindTvWordDialog(entryToSave.word, null, entryToSave, loading = false)
                }
                Toast.makeText(
                    this@VideoLessonActivity,
                    R.string.word_add_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setTvBackgroundFocusBlocked(blocked: Boolean) {
        val focusability = if (blocked) {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } else {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        (tvTopOverlay as? ViewGroup)?.descendantFocusability = focusability
        (tvBottomOverlay as? ViewGroup)?.descendantFocusability = focusability
        binding.videoLessonStage.isFocusable = !blocked
        binding.videoLessonStage.isFocusableInTouchMode = false
        binding.videoLessonPlay.isFocusable = !blocked
        binding.videoLessonPlay.isFocusableInTouchMode = false
    }

    private fun setTvControlsVisible(visible: Boolean) {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (tvControlsVisible == visible) {
            if (visible) {
                ensureTvWordStripForCurrentCue()
                refreshTvSubtitle()
            }
            return
        }
        tvControlsVisible = visible
        tvTopOverlay?.isVisible = visible
        tvBottomOverlay?.isVisible = visible
        binding.videoLessonPlay.isVisible = visible
        if (visible) {
            ensureTvWordStripForCurrentCue()
            refreshTvSubtitle()
            if (player?.isPlaying == true) scheduleTvControlsAutoHide() else cancelTvControlsAutoHide()
            if (!tvWordOverlayVisible && !tvFlowOverlayVisible) {
                val current = currentFocus
                if (current == null || !current.isShown ||
                    current === binding.videoLessonStage ||
                    current === binding.videoLessonPlayer ||
                    current === binding.videoLessonPoster
                ) {
                    focusTvPlayButton()
                }
            }
        } else {
            cancelTvControlsAutoHide()
            val focused = currentFocus
            if (focused === binding.videoLessonPlay ||
                isDescendantOfView(focused, tvTopOverlay) ||
                isDescendantOfView(focused, tvBottomOverlay)
            ) {
                binding.videoLessonStage.requestFocus()
            }
            refreshTvSubtitle()
        }
    }

    private fun ensureTvWordStripForCurrentCue() {
        if (!TvMode.isTelevision(this)) return
        val cue = currentCue ?: return
        val segment = currentSegment ?: return
        val key = "${cue.index}:${cue.text}"
        tvCurrentWordKey = key
        ensureTvWordStrip(cue, segment, key)
    }

    private fun refreshTvSubtitle() {
        val cue = currentCue ?: return
        val position = player?.currentPositionMs ?: cue.startMs
        updateSubtitleOverlay(cue, position)
    }

    private fun scheduleTvControlsAutoHide() {
        if (!TvMode.isTelevision(this)) return
        tvAutoHideHandler.removeCallbacks(tvAutoHideRunnable)
        if (player?.isPlaying == true && !tvWordOverlayVisible && !isRecording) {
            tvAutoHideHandler.postDelayed(tvAutoHideRunnable, TV_AUTO_HIDE_MS)
        }
    }

    private fun cancelTvControlsAutoHide() {
        tvAutoHideHandler.removeCallbacks(tvAutoHideRunnable)
    }

    private fun focusTvPlayButton() {
        val play = binding.videoLessonPlay
        if (!play.isShown || !play.isFocusable) return
        if (!play.requestFocus()) play.requestFocusFromTouch()
    }

    private fun focusTvTopControl() {
        if (!tvControlsVisible) return
        val back = findViewById<View?>(R.id.tv_video_top_back)?.takeIf { it.isShown } ?: return
        if (!back.requestFocus()) back.requestFocusFromTouch()
    }

    private fun ensureTvPauseFocus() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (tvFlowOverlayVisible || tvWordOverlayVisible || exitDialog?.isShowing == true) return
        if (!tvControlsVisible) return
        val current = currentFocus
        if (current == null || !current.isShown ||
            current === binding.videoLessonStage ||
            current === binding.videoLessonPlayer ||
            current === binding.videoLessonPoster
        ) {
            binding.videoLessonPlay.post {
                if (::binding.isInitialized && !tvFlowOverlayVisible &&
                    !tvWordOverlayVisible && tvControlsVisible
                ) {
                    focusTvPlayButton()
                }
            }
        }
    }

    private fun focusFirstTvWord() {
        ensureTvWordStripForCurrentCue()
        val first = tvWordRow?.getChildAt(0)
        if (first != null && first.isShown) {
            if (!first.requestFocus()) first.requestFocusFromTouch()
        } else {
            focusTvPlayButton()
        }
    }

    private fun isDescendantOfView(view: View?, parent: View?): Boolean {
        if (view == null || parent == null) return false
        var current: Any? = view
        while (current is View) {
            if (current === parent) return true
            current = current.parent
        }
        return false
    }

    // ---- 学习流程浮层：看前看点 → 正片 → 片中小考点 → 片尾考题 → 完成 ----

    private fun showTvFlowOverlay(phase: TvFlowPhase) {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        val wasVisible = tvFlowOverlayVisible
        tvFlowPhase = phase
        tvFlowOverlayVisible = true
        cancelTvControlsAutoHide()
        tvFlowHandler.removeCallbacks(preStudyTick)
        setTvBackgroundFocusBlocked(true)
        val overlay = tvFlowOverlay ?: return
        overlay.isVisible = true
        overlay.alpha = 1f
        if (!wasVisible) {
            overlay.animate().cancel()
            val card = tvFlowCard
            if (card != null) {
                card.animate().cancel()
                card.alpha = 0f
                card.translationY = 18f * resources.displayMetrics.density
                card.animate().alpha(1f).translationY(0f).setDuration(180L).start()
            } else {
                overlay.alpha = 0f
                overlay.animate().alpha(1f).setDuration(150L).start()
            }
        } else {
            tvFlowCard?.alpha = 1f
            tvFlowCard?.translationY = 0f
        }
    }

    private fun hideTvFlowOverlay() {
        tvFlowHandler.removeCallbacks(preStudyTick)
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        tvFlowOverlayVisible = false
        tvFlowOverlay?.animate()?.cancel()
        tvFlowOverlay?.isVisible = false
        tvFlowOverlay?.alpha = 1f
        tvFlowCard?.animate()?.cancel()
        tvFlowCard?.alpha = 1f
        tvFlowCard?.translationY = 0f
        tvFlowPrimaryAction = null
        tvFlowSecondaryAction = null
        tvFlowInitialFocus = null
        clearTvFlowOptions()
        if (::binding.isInitialized) setTvBackgroundFocusBlocked(false)
    }

    private fun clearTvFlowOptions() {
        tvFlowOptions?.removeAllViews()
        midQuizOptionButtons.clear()
    }

    private fun focusTvFlowTarget(target: View?) {
        val view = target ?: return
        view.post {
            if (!::binding.isInitialized || !tvFlowOverlayVisible) return@post
            if (view.isShown) {
                if (!view.requestFocus()) view.requestFocusFromTouch()
            }
        }
    }

    private fun bindTvFlowWords(entries: List<LexiconEntry>) {
        val container = tvFlowWords ?: return
        container.removeAllViews()
        container.isVisible = entries.isNotEmpty()
        if (entries.isEmpty()) return
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()
        val white = ContextCompat.getColor(this, R.color.text_on_media)
        val soft = ContextCompat.getColor(this, R.color.tv_flow_text_soft)
        val accent = ContextCompat.getColor(this, R.color.tv_flow_accent)
        entries.chunked(2).forEach { rowEntries ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            rowEntries.forEachIndexed { column, entry ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ContextCompat.getDrawable(context, R.drawable.bg_tv_flow_word)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (column == 0) marginEnd = dp(4) else marginStart = dp(4)
                    }
                }
                val hasEmoji = !entry.emoji.isNullOrBlank()
                if (hasEmoji) {
                    cell.addView(TextView(this).apply {
                        text = entry.emoji
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(dp(30), dp(34))
                    })
                }
                val wordColumn = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply { if (hasEmoji) marginStart = dp(8) }
                }
                wordColumn.addView(TextView(this).apply {
                    text = entry.word
                    setTextColor(white)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                val phonetic = entry.phonetic?.takeIf { it.isNotBlank() }
                if (phonetic != null) {
                    wordColumn.addView(TextView(this).apply {
                        text = if (phonetic.startsWith("/")) phonetic else "/$phonetic/"
                        setTextColor(soft)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                cell.addView(wordColumn)
                cell.addView(TextView(this).apply {
                    text = entry.meaningZh
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                })
                row.addView(cell)
            }
            if (rowEntries.size == 1) {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(4) }
                )
            }
            container.addView(row)
        }
    }

    /** 片前只做“看点预告”：优先挑出后面小考会考到的词，让孩子带着注意点看动画。 */
    private fun preStudyKeywords(detail: LessonDetail): List<LexiconEntry> {
        val entries = ArrayList<LexiconEntry>()
        val seen = HashSet<String>()
        fun add(entry: LexiconEntry?) {
            if (entry == null || entries.size >= 4) return
            if (seen.add(entry.word.lowercase())) entries.add(entry)
        }
        detail.segments.forEach { segment ->
            val quizWord = segment.quiz.firstOrNull()?.word
            add(segment.keywords.firstOrNull { it.word.equals(quizWord, ignoreCase = true) })
            add(segment.keywords.firstOrNull())
        }
        if (entries.size < 4) {
            detail.segments.forEach { segment -> segment.keywords.forEach(::add) }
        }
        return entries
    }

    private fun showTvPreStudy(detail: LessonDetail, restoredRemainingMs: Long = 0L) {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        player?.pause()
        showTvFlowOverlay(TvFlowPhase.PRE_STUDY)
        tvFlowTag?.setText(R.string.tv_flow_prestudy_tag)
        tvFlowHint?.isVisible = false
        tvFlowTitle?.isVisible = true
        tvFlowTitle?.setText(R.string.tv_flow_prestudy_title)
        tvFlowBody?.isVisible = true
        bindTvFlowWords(preStudyKeywords(detail))
        tvFlowQuiz?.isVisible = false
        tvFlowProgress?.isVisible = true
        tvFlowProgress?.max = 100
        tvFlowActions?.isVisible = true
        tvFlowPrimary?.isVisible = true
        tvFlowPrimary?.setText(R.string.tv_flow_prestudy_start)
        tvFlowPrimaryAction = { finishTvPreStudy() }
        tvFlowSecondary?.isVisible = false
        tvFlowSecondaryAction = null
        tvFlowInitialFocus = tvFlowPrimary
        preStudyRemainingMs = if (restoredRemainingMs > 0L) {
            restoredRemainingMs.coerceAtMost(TV_PRE_STUDY_SECONDS * 1000L)
        } else {
            TV_PRE_STUDY_SECONDS * 1000L
        }
        val total = (TV_PRE_STUDY_SECONDS * 1000L).coerceAtLeast(1L)
        tvFlowProgress?.progress = ((preStudyRemainingMs * 100) / total).toInt().coerceIn(0, 100)
        val seconds = ((preStudyRemainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        tvFlowBody?.text = getString(R.string.tv_flow_prestudy_body, seconds)
        focusTvFlowTarget(tvFlowPrimary)
        tvFlowHandler.removeCallbacks(preStudyTick)
        tvFlowHandler.postDelayed(preStudyTick, TV_PRE_STUDY_TICK_MS)
    }

    private fun finishTvPreStudy() {
        if (tvFlowPhase != TvFlowPhase.PRE_STUDY) return
        tvFlowHandler.removeCallbacks(preStudyTick)
        preStudyRemainingMs = 0L
        hideTvFlowOverlay()
        tvFlowPhase = TvFlowPhase.PLAYING
        freshEntry = false
        autoPlayStartedOnce = true
        if (!blockVideoIfNeeded()) {
            player?.play()
        }
        tvFlowHandler.post {
            if (!::binding.isInitialized || tvFlowOverlayVisible || tvWordOverlayVisible) {
                return@post
            }
            if (player?.isPlaying == true && !tvControlsVisible) {
                binding.videoLessonStage.requestFocus()
            } else {
                ensureTvFocus()
            }
        }
    }

    private fun formatTvQuizPrompt(question: QuizQuestion): CharSequence {
        val prompt = question.prompt
        val newline = prompt.indexOf('\n')
        if (newline < 0) return prompt
        val styled = SpannableStringBuilder(prompt)
        styled.setSpan(
            android.text.style.RelativeSizeSpan(0.72f),
            newline + 1,
            prompt.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        styled.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(this, R.color.tv_flow_text_soft)),
            newline + 1,
            prompt.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return styled
    }

    private fun showTvMidQuizOverlay(segment: SegmentContent, question: QuizQuestion) {
        showTvFlowOverlay(TvFlowPhase.MID_QUIZ)
        tvFlowTag?.setText(R.string.tv_flow_mid_quiz_tag)
        tvFlowHint?.isVisible = !midQuizAnswered
        tvFlowHint?.setText(R.string.tv_flow_mid_quiz_hint)
        tvFlowTitle?.isVisible = false
        tvFlowBody?.isVisible = false
        tvFlowWords?.isVisible = false
        tvFlowQuiz?.isVisible = true
        tvFlowProgress?.isVisible = false
        tvFlowActions?.isVisible = false
        tvFlowPrimary?.isVisible = false
        tvFlowPrimaryAction = null
        tvFlowSecondary?.isVisible = false
        tvFlowSecondaryAction = null
        tvFlowPrompt?.text = formatTvQuizPrompt(question)
        tvFlowFeedback?.isVisible = false
        tvFlowFeedback?.text = ""
        clearTvFlowOptions()
        val container = tvFlowOptions ?: return
        val density = resources.displayMetrics.density
        val rowTopMargin = (8 * density).toInt()
        val columnGap = (5 * density).toInt()
        val labels = intArrayOf(
            R.string.quiz_answer_a,
            R.string.quiz_answer_b,
            R.string.quiz_answer_c,
            R.string.quiz_answer_d
        )
        val options = question.options
        var row: LinearLayout? = null
        options.forEachIndexed { index, optionText ->
            val column = index % 2
            if (column == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = rowTopMargin }
                }
                container.addView(row)
            }
            val parent = row ?: return@forEachIndexed
            val option = layoutInflater.inflate(
                R.layout.view_tv_flow_option,
                parent,
                false
            ) as MaterialButton
            option.text = if (index < labels.size) {
                getString(labels[index]) + ". " + optionText
            } else {
                optionText
            }
            option.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                if (column == 0) marginEnd = columnGap else marginStart = columnGap
            }
            option.setOnClickListener { onTvMidQuizOptionSelected(index) }
            TvFocusStyler.install(option, 1.03f)
            parent.addView(option)
            midQuizOptionButtons.add(option)
            if (column == 1 || index == options.lastIndex) {
                if (column == 0) {
                    parent.addView(
                        View(this),
                        LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = columnGap }
                    )
                }
                row = null
            }
        }
        updateTvMidQuizOptionColors(null, answered = false)
        if (midQuizAnswered) {
            applyTvMidQuizAnsweredState(firstTryCorrect = midQuizWrongAttempts == 0)
        } else {
            tvFlowInitialFocus = midQuizOptionButtons.firstOrNull()
            focusTvFlowTarget(tvFlowInitialFocus)
        }
    }

    private fun updateTvMidQuizOptionColors(selectedIndex: Int?, answered: Boolean) {
        val question = activeMidQuizQuestion ?: return
        val neutralBg = ContextCompat.getColor(this, R.color.tv_flow_option)
        val neutralStroke = ContextCompat.getColor(this, R.color.tv_flow_option_stroke)
        val neutralText = ContextCompat.getColor(this, R.color.text_on_media)
        val correctBg = ContextCompat.getColor(this, R.color.tv_flow_correct)
        val correctStroke = ContextCompat.getColor(this, R.color.tv_flow_correct_stroke)
        val correctText = ContextCompat.getColor(this, R.color.tv_flow_correct_text)
        val wrongBg = ContextCompat.getColor(this, R.color.tv_flow_wrong)
        val wrongStroke = ContextCompat.getColor(this, R.color.tv_flow_wrong_stroke)
        val wrongText = ContextCompat.getColor(this, R.color.tv_flow_wrong_text)
        midQuizOptionButtons.forEachIndexed { index, button ->
            when {
                answered && index == question.answerIndex -> {
                    button.backgroundTintList = ColorStateList.valueOf(correctBg)
                    button.strokeColor = ColorStateList.valueOf(correctStroke)
                    button.setTextColor(correctText)
                }
                !answered && index == selectedIndex -> {
                    button.backgroundTintList = ColorStateList.valueOf(wrongBg)
                    button.strokeColor = ColorStateList.valueOf(wrongStroke)
                    button.setTextColor(wrongText)
                }
                else -> {
                    button.backgroundTintList = ColorStateList.valueOf(neutralBg)
                    button.strokeColor = ColorStateList.valueOf(neutralStroke)
                    button.setTextColor(neutralText)
                }
            }
            button.alpha = if (answered && index != question.answerIndex) 0.45f else 1f
        }
    }

    private fun scheduleMidQuizAutoContinue() {
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        tvFlowHandler.postDelayed(midQuizAutoContinueRunnable, TV_MID_QUIZ_AUTO_CONTINUE_MS)
    }

    private fun applyTvMidQuizAnsweredState(firstTryCorrect: Boolean) {
        midQuizOptionButtons.forEach { button -> button.isClickable = false }
        updateTvMidQuizOptionColors(activeMidQuizQuestion?.answerIndex, answered = true)
        tvFlowFeedback?.isVisible = true
        tvFlowFeedback?.setText(
            if (firstTryCorrect) R.string.tv_flow_mid_quiz_correct_first
            else R.string.tv_flow_mid_quiz_correct_retry
        )
        tvFlowFeedback?.setTextColor(ContextCompat.getColor(this, R.color.tv_flow_correct_text))
        tvFlowHint?.isVisible = false
        tvFlowActions?.isVisible = false
        tvFlowPrimary?.isVisible = false
        tvFlowPrimaryAction = null
        tvFlowSecondary?.isVisible = false
        tvFlowSecondaryAction = null
        // 答对只给一句轻反馈，1 秒后自动回到动画，不要求孩子再找“继续”按钮。
        scheduleMidQuizAutoContinue()
    }

    private fun onTvMidQuizOptionSelected(index: Int) {
        if (midQuizAnswered) return
        val question = activeMidQuizQuestion ?: return
        val segment = activeMidQuizSegment ?: return
        if (index == question.answerIndex) {
            midQuizAnswered = true
            val firstTry = if (midQuizWrongAttempts == 0) 1 else 0
            if (!segment.completed) {
                viewModel.completeSegment(segment.id, firstTry, 1)
            }
            applyTvMidQuizAnsweredState(firstTryCorrect = firstTry == 1)
        } else {
            midQuizWrongAttempts++
            updateTvMidQuizOptionColors(index, answered = false)
            tvFlowFeedback?.isVisible = true
            tvFlowFeedback?.setText(R.string.tv_flow_mid_quiz_wrong)
            tvFlowFeedback?.setTextColor(ContextCompat.getColor(this, R.color.tv_flow_wrong_text))
        }
    }

    private fun enterTvMidQuiz(
        segment: SegmentContent,
        savedPositionMs: Long,
        restored: Boolean = false
    ) {
        val question = segment.quiz.firstOrNull() ?: return
        if (!restored) {
            midQuizWrongAttempts = 0
            midQuizAnswered = false
        }
        activeMidQuizSegment = segment
        activeMidQuizQuestion = question
        midQuizResumePositionMs = savedPositionMs.coerceAtLeast(0L)
        midQuizContinuityPos = midQuizResumePositionMs
        if (tvFlowOverlayVisible && tvFlowPhase == TvFlowPhase.MID_QUIZ) return
        player?.pause()
        cancelTvControlsAutoHide()
        setTvControlsVisible(false)
        showTvMidQuizOverlay(segment, question)
    }

    private fun continueTvMidQuiz() {
        if (!tvFlowOverlayVisible || tvFlowPhase != TvFlowPhase.MID_QUIZ) return
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        val resumePos = midQuizResumePositionMs.coerceAtLeast(0L)
        hideTvFlowOverlay()
        tvFlowPhase = TvFlowPhase.PLAYING
        clearActiveMidQuiz()
        lastObservedPositionMs = resumePos
        val detail = viewModel.state.value.detail
        if (detail != null && timeline.size > 0) {
            applyCueIndex(detail, timeline.indexAt(resumePos).coerceIn(0, timeline.size - 1))
        }
        player?.seekTo(resumePos)
        if (blockVideoIfNeeded()) {
            setTvControlsVisible(true)
            focusTvPlayButton()
            return
        }
        player?.play()
        tvFlowHandler.post {
            if (!::binding.isInitialized || tvFlowOverlayVisible || tvWordOverlayVisible) {
                return@post
            }
            if (player?.isPlaying == true && !tvControlsVisible) {
                binding.videoLessonStage.requestFocus()
            } else {
                ensureTvFocus()
            }
        }
    }

    private fun skipTvMidQuizAndResume() {
        if (!tvFlowOverlayVisible || tvFlowPhase != TvFlowPhase.MID_QUIZ) return
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        if (!midQuizAnswered) {
            activeMidQuizSegment?.let { segment ->
                if (!segment.completed) {
                    viewModel.completeSegment(segment.id, 0, 1)
                }
            }
        }
        continueTvMidQuiz()
    }

    private fun clearActiveMidQuiz() {
        tvFlowHandler.removeCallbacks(midQuizAutoContinueRunnable)
        activeMidQuizSegment = null
        activeMidQuizQuestion = null
        midQuizWrongAttempts = 0
        midQuizAnswered = false
        midQuizResumePositionMs = 0L
        midQuizContinuityPos = 0L
    }

    private fun showTvEndQuizOverlay() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (tvFlowOverlayVisible && tvFlowPhase == TvFlowPhase.END_QUIZ) {
            focusTvFlowTarget(tvFlowPrimary)
            return
        }
        if (tvFlowOverlayVisible && tvFlowPhase == TvFlowPhase.COMPLETED) return
        videoEndReached = true
        cancelTvControlsAutoHide()
        player?.pause()
        showTvFlowOverlay(TvFlowPhase.END_QUIZ)
        tvFlowTag?.setText(R.string.tv_flow_end_quiz_tag)
        tvFlowHint?.isVisible = false
        tvFlowTitle?.isVisible = true
        tvFlowTitle?.setText(R.string.tv_flow_end_quiz_title)
        tvFlowBody?.isVisible = true
        tvFlowBody?.setText(R.string.tv_flow_end_quiz_body)
        tvFlowWords?.isVisible = false
        tvFlowQuiz?.isVisible = false
        tvFlowProgress?.isVisible = false
        tvFlowActions?.isVisible = true
        tvFlowPrimary?.isVisible = true
        tvFlowPrimary?.setText(R.string.tv_flow_end_quiz_start)
        tvFlowPrimaryAction = { startTvEndQuiz() }
        tvFlowSecondary?.isVisible = true
        tvFlowSecondary?.setText(R.string.tv_flow_end_quiz_back)
        tvFlowSecondaryAction = { finishToLibrary() }
        tvFlowInitialFocus = tvFlowPrimary
        focusTvFlowTarget(tvFlowPrimary)
    }

    private fun startTvEndQuiz() {
        if (!TvMode.isTelevision(this) || awaitingEndQuizResult) return
        awaitingEndQuizResult = true
        endQuizLaunched = true
        val snapshot = viewModel.state.value.detail
        lifecycleScope.launch {
            val current = viewModel.state.value.detail ?: snapshot
            current?.segments?.filter { !it.completed }?.forEach { segment ->
                runCatching {
                    lessonRepository.completeSegment(lessonId, segment.id, 0, 0)
                }
            }
            if (isFinishing || isDestroyed) {
                awaitingEndQuizResult = false
                return@launch
            }
            viewModel.refresh()
            val launched = runCatching {
                startActivity(
                    Intent(this@VideoLessonActivity, VideoQuizActivity::class.java)
                        .putExtra(VideoQuizActivity.EXTRA_LESSON_ID, lessonId)
                        .putExtra(VideoQuizActivity.EXTRA_MODE, QuizMode.EPISODE.name)
                )
            }.isSuccess
            if (!launched) awaitingEndQuizResult = false
        }
    }

    private fun maybeEvaluateQuizReturn(detail: LessonDetail) {
        if (!evaluateQuizReturnOnRender) return
        evaluateQuizReturnOnRender = false
        if (!TvMode.isTelevision(this)) return
        if (detail.episodeQuizPassed) {
            showTvCompletedOverlay()
        } else {
            videoEndReached = true
            showTvEndQuizOverlay()
        }
    }

    private fun showTvCompletedOverlay() {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        if (tvFlowOverlayVisible && tvFlowPhase == TvFlowPhase.COMPLETED) {
            focusTvFlowTarget(tvFlowPrimary)
            return
        }
        videoEndReached = true
        cancelTvControlsAutoHide()
        player?.pause()
        showTvFlowOverlay(TvFlowPhase.COMPLETED)
        tvFlowTag?.setText(R.string.video_library_done_short)
        tvFlowHint?.isVisible = false
        tvFlowTitle?.isVisible = true
        tvFlowTitle?.setText(R.string.tv_flow_end_review_title)
        tvFlowBody?.isVisible = true
        tvFlowBody?.setText(R.string.tv_flow_end_review_body)
        tvFlowWords?.isVisible = false
        tvFlowQuiz?.isVisible = false
        tvFlowProgress?.isVisible = false
        tvFlowActions?.isVisible = true
        val hasNext = viewModel.state.value.nextLessonId != null
        if (hasNext) {
            tvFlowPrimary?.isVisible = true
            tvFlowPrimary?.setText(R.string.tv_flow_end_next)
            tvFlowPrimaryAction = { openNextLesson() }
            tvFlowSecondary?.isVisible = true
            tvFlowSecondary?.setText(R.string.tv_flow_end_replay)
            tvFlowSecondaryAction = { replayFromCompleted() }
        } else {
            tvFlowPrimary?.isVisible = true
            tvFlowPrimary?.setText(R.string.tv_flow_end_replay)
            tvFlowPrimaryAction = { replayFromCompleted() }
            tvFlowSecondary?.isVisible = true
            tvFlowSecondary?.setText(R.string.tv_flow_end_quiz_back)
            tvFlowSecondaryAction = { finishToLibrary() }
        }
        tvFlowInitialFocus = tvFlowPrimary
        focusTvFlowTarget(tvFlowPrimary)
    }

    private fun replayFromCompleted() {
        hideTvFlowOverlay()
        tvFlowPhase = TvFlowPhase.PLAYING
        videoEndReached = false
        endQuizLaunched = false
        awaitingEndQuizResult = false
        resumeHintPending = false
        lastObservedPositionMs = 0L
        midQuizAnchorMs = 0L
        midQuizLineAnchorIndex = -1
        midQuizPromptedSegments.clear()
        val detail = viewModel.state.value.detail
        player?.seekTo(0L)
        if (detail != null) applyCueIndex(detail, 0)
        applyPlaybackRangeForCurrentCue()
        savePositionNow(force = true, overridePositionMs = 0L)
        if (blockVideoIfNeeded()) {
            setTvControlsVisible(true)
            focusTvPlayButton()
            return
        }
        player?.play()
        tvFlowHandler.post {
            if (!::binding.isInitialized || tvFlowOverlayVisible || tvWordOverlayVisible) {
                return@post
            }
            if (player?.isPlaying == true && !tvControlsVisible) {
                binding.videoLessonStage.requestFocus()
            } else {
                ensureTvFocus()
            }
        }
    }

    private fun finishToLibrary() {
        if (isFinishing) return
        player?.pause()
        savePositionNow(force = true)
        finish()
    }

    private fun restoreTvFlowPhase(detail: LessonDetail, phase: TvFlowPhase) {
        when (phase) {
            TvFlowPhase.PRE_STUDY -> showTvPreStudy(detail, restoredPreStudyRemainingMs)
            TvFlowPhase.PLAYING -> {
                tvFlowPhase = TvFlowPhase.PLAYING
                freshEntry = false
                autoPlayStartedOnce = true
                if (resumePlaybackOnPrepare) {
                    resumePlaybackOnPrepare = false
                    if (!blockVideoIfNeeded()) player?.play()
                } else {
                    player?.pause()
                    setTvControlsVisible(true)
                    focusTvPlayButton()
                }
            }
            TvFlowPhase.MID_QUIZ -> {
                val segment = detail.segments.firstOrNull { it.id == restoredMidQuizSegmentId }
                    ?.takeIf { it.quiz.isNotEmpty() }
                if (segment != null) {
                    midQuizWrongAttempts = restoredMidQuizWrongAttempts
                    midQuizAnswered = restoredMidQuizAnswered
                    enterTvMidQuiz(segment, startPositionForSessionMs, restored = true)
                } else {
                    tvFlowPhase = TvFlowPhase.PLAYING
                }
                restoredMidQuizSegmentId = null
            }
            TvFlowPhase.END_QUIZ -> showTvEndQuizOverlay()
            TvFlowPhase.COMPLETED -> showTvCompletedOverlay()
            TvFlowPhase.NONE -> Unit
        }
    }

    // ---- 返回确认 / 断点保存 ----

    private fun confirmExitPlayback() {
        if (exitDialog?.isShowing == true || isFinishing) return
        val wasPlaying = player?.isPlaying == true
        wasPlayingBeforeExitDialog = wasPlaying
        if (wasPlaying) player?.pause()
        cancelTvControlsAutoHide()
        savePositionNow(force = true)
        val dialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_exit_confirm_title)
            .setMessage(R.string.video_exit_confirm_message)
            .setNegativeButton(R.string.video_exit_confirm_stay) { d, _ ->
                d.dismiss()
                resumeAfterExitDialogCancel()
            }
            .setPositiveButton(R.string.video_exit_confirm_leave) { d, _ ->
                d.dismiss()
                leaveAfterExitConfirm()
            }
            .setOnCancelListener { resumeAfterExitDialogCancel() }
            .create()
        exitDialog = dialog
        dialog.show()
    }

    private fun resumeAfterExitDialogCancel() {
        exitDialog = null
        val resumePlayback = wasPlayingBeforeExitDialog
        wasPlayingBeforeExitDialog = false
        if (!::binding.isInitialized || isFinishing) return
        if (resumePlayback) {
            if (!tvFlowOverlayVisible && !blockVideoIfNeeded()) {
                player?.play()
            } else if (tvFlowOverlayVisible) {
                ensureTvFocus()
            }
        } else {
            if (!tvFlowOverlayVisible && !tvWordOverlayVisible) {
                if (TvMode.isTelevision(this)) {
                    setTvControlsVisible(true)
                    binding.root.post { ensureTvFocus() }
                } else {
                    showPlaybackControls()
                }
            } else if (TvMode.isTelevision(this)) {
                ensureTvFocus()
            }
        }
    }

    private fun leaveAfterExitConfirm() {
        exitDialog = null
        wasPlayingBeforeExitDialog = false
        player?.pause()
        savePositionNow(force = true)
        finish()
    }

    private fun savePositionNow(force: Boolean = false, overridePositionMs: Long? = null) {
        if (!::binding.isInitialized) return
        val detail = viewModel.state.value.detail ?: return
        if (detail.segments.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPositionSavedAt < POSITION_SAVE_INTERVAL_MS) return
        val total = timelineDurationMs(detail)
        val raw = (overridePositionMs ?: player?.currentPositionMs ?: pendingSeekMs
            ?: lastPositionBeforePauseMs ?: 0L).coerceAtLeast(0L)
        val target = when {
            detail.episodeQuizPassed || detail.summary.completed -> 0L
            videoEndReached -> (total - RESUME_NEAR_END_BACKOFF_MS).coerceAtLeast(0L)
            raw >= total - 500L -> (total - RESUME_NEAR_END_BACKOFF_MS).coerceAtLeast(0L)
            raw < RESUME_MIN_POSITION_MS -> 0L
            else -> raw
        }
        lastPositionSavedAt = now
        if (target == lastSavedPositionMs) return
        lastSavedPositionMs = target
        persistScope.launch {
            runCatching { lessonRepository.savePlaybackPosition(lessonId, target) }
                .onFailure { lastSavedPositionMs = -1L }
        }
    }

    private fun showTvOsd(text: String) {
        if (!TvMode.isTelevision(this) || !::binding.isInitialized) return
        val osd = tvVideoOsd ?: return
        osd.text = text
        osd.isVisible = true
        tvOsdHandler.removeCallbacks(tvOsdHideRunnable)
        tvOsdHandler.postDelayed(tvOsdHideRunnable, TV_OSD_MS)
    }

    private fun seekBy(deltaMs: Long) {
        if (tvFlowOverlayVisible || tvWordOverlayVisible) return
        val detail = viewModel.state.value.detail ?: return
        if (timeline.size == 0) return
        val total = timelineDurationMs(detail)
        val target = ((player?.currentPositionMs ?: 0L) + deltaMs).coerceIn(0L, total)
        followModelPlaying = false
        applyCueIndex(detail, timeline.indexAt(target))
        applyPlaybackRangeForCurrentCue()
        player?.seekTo(target)
        currentCue?.let { updateSubtitleOverlay(it, target) }
        val seconds = (kotlin.math.abs(deltaMs) / 1000L).toInt()
        showTvOsd(
            getString(
                if (deltaMs >= 0L) R.string.video_seek_forward_osd
                else R.string.video_seek_back_osd,
                seconds,
                LearningFormat.clock(target)
            )
        )
        if (tvControlsVisible) scheduleTvControlsAutoHide()
    }

    private fun levelLabelRes(level: Int): Int = when (level) {
        1 -> R.string.word_level_1
        2 -> R.string.word_level_2
        3 -> R.string.word_level_3
        4 -> R.string.word_level_4
        else -> R.string.word_level_2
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
        val root = binding.root
        lifecycleScope.launch {
            val detail = viewModel.state.value.detail
            val cue = preferredCue ?: currentCue
            val positionMs = player?.currentPositionMs
                ?.takeIf { pos -> cue != null && pos in cue.startMs..cue.endMs }
                ?: cue?.startMs
                ?: 0L
            val frameTemp = if (detail != null) {
                runCatching {
                    mediaCapture.captureWordFrame(
                        if (firstFrameRendered) binding.videoLessonPlayer else null,
                        detail.summary.videoUri,
                        positionMs
                    )
                }.getOrNull()
            } else {
                null
            }
            if (isFinishing || isDestroyed || !root.isAttachedToWindow ||
                supportFragmentManager.findFragmentByTag("WordDetailBottomSheet") != null
            ) {
                frameTemp?.let { runCatching { File(it).delete() } }
                return@launch
            }
            val context = WordContextUi(
                lessonId = lessonId,
                lessonTitle = detail?.summary?.title,
                startMs = cue?.startMs,
                endMs = cue?.endMs,
                frameTempPath = frameTemp,
                videoUri = detail?.summary?.videoUri,
                capturePositionMs = positionMs,
                live = true,
                sourceType = detail?.summary?.sourceType
            )
            WordDetailBottomSheet.show(
                supportFragmentManager,
                entry,
                exampleEn,
                exampleZh,
                lessonId,
                context
            )
        }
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
                videoEndReached = false
                lastObservedPositionMs = 0L
                savePositionNow(force = true, overridePositionMs = 0L)
            }
            if (blockVideoIfNeeded()) return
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
        if (blockVideoIfNeeded()) return
        player?.play()
    }

    private fun blockVideoIfNeeded(): Boolean {
        val block = UsageLimitController.checkVideoStart(this) ?: return false
        player?.pause()
        showUsageBlock(block)
        return true
    }

    private fun startVideoUsageTracking() {
        if (usageTickerActive) return
        usageTickerActive = true
        lastUsageTickElapsedMs = SystemClock.elapsedRealtime()
        usageHandler.removeCallbacks(videoUsageTicker)
        usageHandler.postDelayed(videoUsageTicker, VIDEO_USAGE_TICK_MS)
    }

    private fun stopVideoUsageTracking() {
        usageTickerActive = false
        usageHandler.removeCallbacks(videoUsageTicker)
    }

    private fun showUsageBlock(block: UsageBlock) {
        if (isFinishing || isDestroyed) return
        val message = UsageLimitController.messageFor(this, block)
        if (usageDialog?.isShowing == true) {
            usageDialog?.dismiss()
        }
        val finishAfter = block.reason == UsageBlockReason.VIDEO_DISABLED ||
            block.reason == UsageBlockReason.DAILY_LIMIT
        val dialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.usage_block_title)
            .setMessage(message)
            .setPositiveButton(R.string.usage_block_ok) { d, _ ->
                d.dismiss()
                if (finishAfter) finish()
            }
            .setOnCancelListener {
                if (finishAfter && !isFinishing) finish()
            }
            .show()
        usageDialog = dialog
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
            val progress = positionMs.coerceIn(0L, total)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (binding.videoLessonSeek.progress != progress) {
                binding.videoLessonSeek.progress = progress
            }
            val timeText = getString(
                R.string.video_lesson_time_format,
                LearningFormat.clock(positionMs.coerceAtLeast(0L)),
                LearningFormat.clock(total)
            )
            if (lastTimeText != timeText) {
                binding.videoLessonTime.text = timeText
                lastTimeText = timeText
            }
        }
        currentCue?.let { updateSubtitleOverlay(it, positionMs) }
        maybeAutoQualitySwitch()
        maybePromptMidQuiz(detail, positionMs)
        savePositionNow(force = false)
    }

    private fun maybePromptMidQuiz(detail: LessonDetail, positionMs: Long) {
        if (!TvMode.isTelevision(this)) return
        if (tvFlowPhase != TvFlowPhase.PLAYING || tvFlowOverlayVisible) return
        if (tvWordOverlayVisible || exitDialog?.isShowing == true) return
        if (videoEndReached) return
        val previous = lastObservedPositionMs
        lastObservedPositionMs = positionMs
        if (previous < 0L || positionMs <= previous) return
        val frequency = AppPreferences.getVideoQuizFrequency(this)
        // Ignore jumps caused by seeking; only prompt when the playhead crosses a boundary.
        if (positionMs - previous > 2500L) {
            if (frequency is VideoQuizFrequency.Lines) {
                // 拖动进度后从当前句重新开始数，避免一拖动就补出前面的题。
                midQuizLineAnchorIndex = timeline.indexAt(positionMs) - 1
            }
            return
        }
        when (frequency) {
            is VideoQuizFrequency.Time ->
                maybePromptTimeQuiz(detail, positionMs, previous, frequency.seconds * 1000L)
            is VideoQuizFrequency.Lines ->
                maybePromptLineQuiz(detail, positionMs, previous, frequency.count)
            VideoQuizFrequency.Off -> Unit
        }
    }

    private fun maybePromptTimeQuiz(
        detail: LessonDetail,
        positionMs: Long,
        previous: Long,
        intervalMs: Long
    ) {
        if (intervalMs <= 0L) return
        val crossed = detail.segments.firstOrNull { segment ->
            if (segment.completed || segment.id in midQuizPromptedSegments) return@firstOrNull false
            if (segment.endMs <= segment.startMs) return@firstOrNull false
            val trigger = (segment.endMs - MID_QUIZ_TRIGGER_LEAD_MS)
                .coerceAtLeast(segment.startMs)
            previous < trigger && positionMs >= trigger
        } ?: return
        // 频率闸门：距上次小考（或开始/续播）不够间隔就安静跳过，不再每段都出题。
        if (crossed.endMs - midQuizAnchorMs < intervalMs) return
        // 离片尾太近时留给片尾回顾，不在结尾前突然拦一道题。
        if (timelineDurationMs(detail) - crossed.endMs < MID_QUIZ_END_GUARD_MS) return
        midQuizPromptedSegments.add(crossed.id)
        if (crossed.quiz.isEmpty()) {
            viewModel.completeSegmentWithoutQuiz(crossed.id)
            return
        }
        midQuizAnchorMs = crossed.endMs
        val savedPosition = maxOf(positionMs, player?.currentPositionMs ?: positionMs)
        enterTvMidQuiz(crossed, savedPosition)
    }

    private fun maybePromptLineQuiz(
        detail: LessonDetail,
        positionMs: Long,
        previous: Long,
        lineCount: Int
    ) {
        if (lineCount <= 0 || timeline.size == 0) return
        val currentCueIndex = timeline.indexAt(positionMs)
        val targetIndex = midQuizLineAnchorIndex + lineCount
        if (targetIndex < currentCueIndex) {
            // 改过频率或中途续播导致目标句已经过去：从当前句重新起算。
            midQuizLineAnchorIndex = currentCueIndex - 1
            return
        }
        if (targetIndex < 0 || targetIndex >= timeline.size) return
        val cue = timeline.get(targetIndex) ?: return
        if (cue.endMs <= cue.startMs) {
            midQuizLineAnchorIndex = targetIndex
            return
        }
        val trigger = (cue.endMs - MID_QUIZ_TRIGGER_LEAD_MS).coerceAtLeast(cue.startMs)
        if (!(previous < trigger && positionMs >= trigger)) return
        // 到了第 N 句的句末：无论是否成功出题，都从这一句重新数下一轮。
        midQuizLineAnchorIndex = targetIndex
        val crossed = detail.segments.getOrNull(cue.segmentIndex) ?: return
        if (crossed.completed || crossed.id in midQuizPromptedSegments) return
        if (timelineDurationMs(detail) - cue.endMs < MID_QUIZ_END_GUARD_MS) return
        midQuizPromptedSegments.add(crossed.id)
        if (crossed.quiz.isEmpty()) {
            viewModel.completeSegmentWithoutQuiz(crossed.id)
            return
        }
        midQuizAnchorMs = cue.endMs
        val savedPosition = maxOf(positionMs, player?.currentPositionMs ?: positionMs)
        enterTvMidQuiz(crossed, savedPosition)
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
        lastSubtitleVisible = false
        if (TvMode.isTelevision(this)) {
            if (tvFlowPhase == TvFlowPhase.PRE_STUDY ||
                tvFlowPhase == TvFlowPhase.MID_QUIZ ||
                tvFlowPhase == TvFlowPhase.END_QUIZ ||
                tvFlowPhase == TvFlowPhase.COMPLETED
            ) {
                if (tvFlowPhase == TvFlowPhase.END_QUIZ) {
                    videoEndReached = true
                    savePositionNow(force = true)
                }
                return
            }
            videoEndReached = true
            cancelTvControlsAutoHide()
            val detail = viewModel.state.value.detail
            if (detail?.episodeQuizPassed == true) {
                showTvCompletedOverlay()
            } else {
                showTvEndQuizOverlay()
            }
            savePositionNow(force = true)
            return
        }
        videoEndReached = true
        savePositionNow(force = true)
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
        if (wasPlaying && !blockVideoIfNeeded()) player?.play()
    }

    private fun onStageTapped() {
        if (!::binding.isInitialized) return
        if (TvMode.isTelevision(this)) {
            if (!tvControlsVisible) {
                setTvControlsVisible(true)
            } else {
                togglePlay()
            }
            return
        }
        if (player?.isPlaying == true) {
            showPlaybackControlsTemporarily()
        } else if (binding.videoLessonPlay.isVisible) {
            hidePlaybackControls()
        } else {
            showPlaybackControls()
        }
    }

    private fun showPlaybackControls() {
        if (!::binding.isInitialized) return
        binding.videoLessonPlay.removeCallbacks(hideControlsRunnable)
        binding.videoLessonPlay.isVisible = true
        if (TvMode.isTelevision(this)) {
            setTvControlsVisible(true)
            scheduleTvControlsAutoHide()
        }
    }

    private fun showPlaybackControlsTemporarily() {
        if (!::binding.isInitialized) return
        binding.videoLessonPlay.removeCallbacks(hideControlsRunnable)
        binding.videoLessonPlay.isVisible = true
        if (TvMode.isTelevision(this)) {
            setTvControlsVisible(true)
            scheduleTvControlsAutoHide()
        } else {
            binding.videoLessonPlay.postDelayed(hideControlsRunnable, 2500L)
        }
    }

    private fun hidePlaybackControls() {
        if (!::binding.isInitialized) return
        binding.videoLessonPlay.removeCallbacks(hideControlsRunnable)
        if (TvMode.isTelevision(this)) {
            if (player?.isPlaying == true) scheduleTvControlsAutoHide()
            else setTvControlsVisible(true)
        } else {
            binding.videoLessonPlay.isVisible = false
        }
    }

    private fun timelineDurationMs(detail: LessonDetail): Long {
        val known = detail.summary.videoDurationMs
        val playerDuration = player?.durationMs ?: 0L
        val cueEnd = timeline.cues.lastOrNull()?.endMs ?: 0L
        return maxOf(known, playerDuration, cueEnd, 1000L)
    }

    private fun updateLoopUi() {
        val colorRes = if (loopEnabled) {
            R.color.colorPrimary
        } else if (TvMode.isTelevision(this)) {
            R.color.text_on_media
        } else {
            R.color.iconColor
        }
        binding.videoLessonControlLoop.setColorFilter(
            ContextCompat.getColor(this, colorRes)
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
        if (blockVideoIfNeeded()) {
            followModelPlaying = false
            applyPlaybackRangeForCurrentCue()
            return
        }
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
            if (TvMode.isTelevision(this)) {
                awaitingEndQuizResult = true
                endQuizLaunched = true
            }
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
        if (TvMode.isTelevision(this)) {
            pickTvSubtitle.launch(TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.SUBTITLE))
            return
        }
        try {
            pickSubtitle.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.video_error_generic, Toast.LENGTH_SHORT).show()
        }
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
        val show = positionMs >= cue.startMs && positionMs < cue.endMs && cue.text.isNotBlank()
        if (show) {
            if (lastSubtitleText != cue.text) {
                binding.videoLessonSubtitleOverlay.text = cue.text
                lastSubtitleText = cue.text
            }
            val tvSubtitleVisible = !TvMode.isTelevision(this) ||
                (!tvControlsVisible && !tvWordOverlayVisible)
            if (lastSubtitleVisible != tvSubtitleVisible) {
                binding.videoLessonSubtitleOverlay.isVisible = tvSubtitleVisible
                lastSubtitleVisible = tvSubtitleVisible
            }
        } else if (lastSubtitleVisible != false) {
            binding.videoLessonSubtitleOverlay.isVisible = false
            lastSubtitleVisible = false
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (TvMode.isTelevision(this) && event.action == KeyEvent.ACTION_DOWN) {
            if (tvWordOverlayVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_REWIND,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return true
                }
                return super.dispatchKeyEvent(event)
            }
            if (tvFlowOverlayVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_REWIND,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return true
                }
                // 答对后的 1 秒反馈里不再接受方向/确定键，避免误触选项或把画面切走。
                if (tvFlowPhase == TvFlowPhase.MID_QUIZ && midQuizAnswered) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                    }
                }
                return super.dispatchKeyEvent(event)
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlay()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (player?.isPlaying != true) togglePlay()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (player?.isPlaying == true) togglePlay()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekBy(-TV_SEEK_STEP_MS)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    seekBy(TV_SEEK_STEP_MS)
                    return true
                }
            }
            if (!tvControlsVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        setTvControlsVisible(true)
                        togglePlay()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_MENU,
                    KeyEvent.KEYCODE_INFO -> {
                        setTvControlsVisible(true)
                        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                            focusFirstTvWord()
                        } else {
                            focusTvPlayButton()
                        }
                        return true
                    }
                }
            } else {
                val playing = player?.isPlaying == true
                if (!playing) {
                    val focused = currentFocus
                    val onStage = focused == null || !focused.isShown ||
                        focused === binding.videoLessonStage ||
                        focused === binding.videoLessonPlayer ||
                        focused === binding.videoLessonPoster
                    if (onStage) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                focusTvPlayButton()
                                return true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                focusFirstTvWord()
                                return true
                            }
                        }
                    } else if (focused === binding.videoLessonPlay) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                focusFirstTvWord()
                                return true
                            }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                focusTvTopControl()
                                return true
                            }
                        }
                    } else if (isDescendantOfView(focused, tvWordRow) &&
                        event.keyCode == KeyEvent.KEYCODE_DPAD_UP
                    ) {
                        focusTvPlayButton()
                        return true
                    }
                }
                scheduleTvControlsAutoHide()
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        val focused = currentFocus
                        val onControl = focused != null &&
                            focused !== binding.videoLessonStage &&
                            focused !== binding.videoLessonPlayer &&
                            focused !== binding.videoLessonPoster &&
                            focused.isClickable
                        if (!onControl) {
                            togglePlay()
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val VIDEO_USAGE_TICK_MS = 1_000L
        private const val TV_AUTO_HIDE_MS = 3_500L
        private const val TV_SEEK_STEP_MS = 10_000L
        private const val TV_OSD_MS = 1_400L
        private const val TV_PRE_STUDY_SECONDS = 5
        private const val TV_PRE_STUDY_TICK_MS = 1_000L
        private const val MID_QUIZ_TRIGGER_LEAD_MS = 400L
        private const val MID_QUIZ_END_GUARD_MS = 8_000L
        private const val TV_MID_QUIZ_AUTO_CONTINUE_MS = 1_000L
        private const val POSITION_SAVE_INTERVAL_MS = 3_000L
        private const val RESUME_MIN_POSITION_MS = 1_500L
        private const val RESUME_END_GUARD_MS = 500L
        private const val RESUME_NEAR_END_BACKOFF_MS = 2_000L
        const val EXTRA_LESSON_ID = "lesson_id"
        const val EXTRA_SEEK_MS = "seek_ms"
        private const val MENU_QUALITY_AUTO = 9001
        private const val MENU_QUALITY_BASE = 9100
        private const val STATE_POSITION_MS = "video_lesson_position_ms"
        private const val STATE_WAS_PLAYING = "video_lesson_was_playing"
        private const val STATE_CUE_INDEX = "video_lesson_cue_index"
        private const val STATE_LOOP_ENABLED = "video_lesson_loop_enabled"
        private const val STATE_FOLLOW_PANEL_VISIBLE = "video_lesson_follow_panel_visible"
        private const val STATE_RECORDING_PATH = "video_lesson_recording_path"
        private const val STATE_CUE_RECORDINGS = "video_lesson_cue_recordings"
        private const val STATE_TV_FLOW_PHASE = "video_lesson_tv_flow_phase"
        private const val STATE_MID_QUIZ_SEGMENT_ID = "video_lesson_mid_quiz_segment_id"
        private const val STATE_MID_QUIZ_ANSWERED = "video_lesson_mid_quiz_answered"
        private const val STATE_MID_QUIZ_WRONG = "video_lesson_mid_quiz_wrong"
        private const val STATE_PRE_STUDY_REMAINING_MS = "video_lesson_pre_study_remaining_ms"
        private const val STATE_MID_QUIZ_ANCHOR_MS = "video_lesson_mid_quiz_anchor_ms"
        private const val STATE_MID_QUIZ_LINE_ANCHOR = "video_lesson_mid_quiz_line_anchor"
    }
}
