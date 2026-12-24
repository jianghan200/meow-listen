package com.android.musicplayer.presentation.learning

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.databinding.BottomSheetWordDetailBinding
import com.android.musicplayer.learning.account.LearningAiException
import com.android.musicplayer.learning.account.LearningAiRepository
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.media.LearningMediaCapture
import com.android.musicplayer.learning.media.WordContextDraft
import com.android.musicplayer.learning.model.LessonSource
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.learning.model.WordContext
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.io.File

data class WordContextUi(
    val lessonId: String? = null,
    val lessonTitle: String? = null,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val imagePath: String? = null,
    val audioPath: String? = null,
    val frameTempPath: String? = null,
    val videoUri: String? = null,
    val capturePositionMs: Long? = null,
    val live: Boolean = false,
    val sourceType: String? = null
)

class WordDetailBottomSheet : BottomSheetDialogFragment() {

    private var binding: BottomSheetWordDetailBinding? = null
    private val wordbookRepository: WordbookRepository by inject()
    private val aiRepository: LearningAiRepository by inject()
    private val lessonRepository: LessonRepository by inject()
    private val mediaCapture: LearningMediaCapture by inject()
    private var entry: LexiconEntry? = null
    private var definitionEn: String? = null
    private var sourceLessonId: String? = null
    private var sourceLessonTitle: String? = null
    private var sourceType: String? = null
    private var contextStartMs: Long? = null
    private var contextEndMs: Long? = null
    private var contextImagePath: String? = null
    private var contextAudioPath: String? = null
    private var frameTempPath: String? = null
    private var videoUri: String? = null
    private var capturePositionMs: Long? = null
    private var liveLesson = false
    private var sourceLessonMissing = false
    private var exampleEn: String? = null
    private var exampleZh: String? = null
    private var added = false
    private var adding = false
    private var aiBusy = false
    private var audioPlayer: MediaPlayer? = null
    private var audioPlaying = false
    private var preparingAudio = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        val word = args.getString(ARG_WORD).orEmpty()
        definitionEn = args.getString(ARG_DEFINITION_EN)
        entry = LexiconEntry(
            word = word,
            phonetic = args.getString(ARG_PHONETIC),
            meaningZh = args.getString(ARG_MEANING).orEmpty(),
            emoji = args.getString(ARG_EMOJI),
            level = args.getInt(ARG_LEVEL, 2),
            partOfSpeech = args.getString(ARG_POS),
            definitionEn = definitionEn
        )
        sourceLessonId = args.getString(ARG_SOURCE_LESSON)
        sourceLessonTitle = args.getString(ARG_LESSON_TITLE)
        sourceType = args.getString(ARG_SOURCE_TYPE)
        contextStartMs = args.longOrNull(ARG_START_MS)
        contextEndMs = args.longOrNull(ARG_END_MS)
        contextImagePath = args.getString(ARG_CONTEXT_IMAGE)
        contextAudioPath = args.getString(ARG_CONTEXT_AUDIO)
        frameTempPath = args.getString(ARG_FRAME_TEMP)
        videoUri = args.getString(ARG_VIDEO_URI)
        capturePositionMs = args.longOrNull(ARG_POSITION_MS)
        liveLesson = args.getBoolean(ARG_LIVE, false)
        exampleEn = args.getString(ARG_EXAMPLE_EN)
        exampleZh = args.getString(ARG_EXAMPLE_ZH)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val viewBinding = BottomSheetWordDetailBinding.inflate(inflater, container, false)
        binding = viewBinding
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val b = binding ?: return
        val e = entry ?: return
        b.wordEmoji.text = e.emoji?.takeIf { it.isNotBlank() }
            ?: e.word.take(1).uppercase()
        b.wordTitle.text = e.word
        val phonetic = e.phonetic?.takeIf { it.isNotBlank() }
        b.wordPhonetic.isVisible = phonetic != null
        b.wordPhonetic.text = phonetic?.let { getString(R.string.word_phonetic_format, it) }
        b.wordLevelChip.setText(levelLabel(e.level))
        b.wordPosChip.isVisible = !e.partOfSpeech.isNullOrBlank()
        b.wordPosChip.text = e.partOfSpeech
        b.wordMeaning.text = e.meaningZh?.takeIf { it.isNotBlank() }
            ?: getString(R.string.word_not_found)
        bindDefinition(e)
        b.wordExampleGroup.isVisible = !exampleEn.isNullOrBlank()
        b.wordExampleEn.text = exampleEn
        b.wordExampleZh.isVisible = !exampleZh.isNullOrBlank()
        b.wordExampleZh.text = exampleZh

        // The AI explanation is a P1, membership-gated feature.  Until it is wired the
        // dictionary explanation added at import time remains the reliable source.
        b.wordAiButton.isVisible = true
        b.wordAiGroup.isVisible = false

        b.wordCloseButton.setOnClickListener { dismiss() }
        b.wordRemoveButton.setOnClickListener { entry?.let { confirmRemove(it) } }
        b.wordAddButton.setOnClickListener { entry?.let { add(it) } }
        b.wordAiButton.setOnClickListener { entry?.let { askAi(it) } }
        b.wordContextAudio.setOnClickListener { toggleAudio() }
        b.wordContextJump.setOnClickListener { jumpToLesson() }
        b.wordExampleGroup.setOnClickListener { toggleAudio() }

        bindContext()
        setupTvFocus()

        viewLifecycleOwner.lifecycleScope.launch {
            val existing = runCatching { wordbookRepository.getWordbookItem(e.word) }.getOrNull()
            added = existing != null
            if (existing != null && contextImagePath == null && frameTempPath == null) {
                contextImagePath = existing.contextImagePath
                contextAudioPath = existing.contextAudioPath
                if (sourceLessonId == null) sourceLessonId = existing.sourceLessonId
                if (sourceLessonTitle == null) sourceLessonTitle = existing.sourceLessonTitle
                if (contextStartMs == null) {
                    contextStartMs = existing.sourceStartMs
                    contextEndMs = existing.sourceEndMs
                }
                bindContext()
            }
            bindButtons(e)
            focusTvPrimaryAction()
        }

        if (!liveLesson) {
            val lessonId = sourceLessonId
            if (lessonId != null) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val summary = runCatching { lessonRepository.getLessonSummary(lessonId) }.getOrNull()
                    if (summary == null) {
                        sourceLessonMissing = true
                    } else {
                        sourceType = summary.sourceType
                        if (sourceLessonTitle.isNullOrBlank()) {
                            sourceLessonTitle = summary.title
                        }
                    }
                    bindContext()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog ?: return
        if (!resources.getBoolean(R.bool.is_tablet)) return
        val maxWidth = resources.getDimensionPixelSize(R.dimen.song_detail_sheet_max_width)
        val screenWidth = resources.displayMetrics.widthPixels
        val lp = dialog.window?.attributes ?: return
        lp.width = minOf(screenWidth, maxWidth)
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        dialog.window?.attributes = lp
    }

    override fun onDestroyView() {
        stopAudio()
        if (!added) {
            frameTempPath?.let { path -> runCatching { File(path).delete() } }
        }
        super.onDestroyView()
        binding = null
    }

    private fun bindDefinition(e: LexiconEntry) {
        val b = binding ?: return
        val definition = definitionEn?.takeIf { it.isNotBlank() }
            ?: e.definitionEn?.takeIf { it.isNotBlank() }
        b.wordEnDefinitionGroup.isVisible = definition != null
        b.wordEnDefinition.text = definition
        if (definition == null) {
            viewLifecycleOwner.lifecycleScope.launch {
                val lookedUp = runCatching { wordbookRepository.lookup(e.word) }.getOrNull()
                val found = lookedUp?.definitionEn?.takeIf { it.isNotBlank() } ?: return@launch
                definitionEn = found
                binding?.wordEnDefinitionGroup?.isVisible = true
                binding?.wordEnDefinition?.text = found
            }
        }
    }

    private fun bindContext() {
        val b = binding ?: return
        val imageFile = (contextImagePath ?: frameTempPath)
            ?.let(::File)
            ?.takeIf { it.isFile && it.length() > 0L }
        val audioFile = contextAudioPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        val hasContext = sourceLessonId != null || sourceLessonTitle != null ||
            contextStartMs != null || imageFile != null || audioFile != null ||
            frameTempPath != null || videoUri != null
        b.wordContextGroup.isVisible = hasContext
        if (!hasContext) return
        if (imageFile != null) {
            b.wordContextImage.isVisible = true
            b.wordContextImage.load(imageFile) {
                crossfade(true)
                fallback(R.drawable.scene_sunrise)
                error(R.drawable.scene_sunrise)
            }
        } else {
            b.wordContextImage.isVisible = false
        }
        val title = sourceLessonTitle?.takeIf { it.isNotBlank() }
        val time = contextStartMs?.let { LearningFormat.clock(it) }
        val baseText = when {
            title != null && time != null -> getString(R.string.word_context_video, title, time)
            title != null -> title
            time != null -> getString(R.string.word_context_video_unknown, time)
            else -> getString(R.string.word_context_label)
        }
        val sourceLabel = when {
            sourceType == LessonSource.BAIDU -> getString(R.string.wordbook_source_cloud)
            sourceType == LessonSource.LOCAL -> getString(R.string.wordbook_source_local)
            else -> null
        }
        val textWithSource = if (sourceLabel != null) "$sourceLabel · $baseText" else baseText
        b.wordContextVideo.text = if (sourceLessonMissing) {
            "$textWithSource · ${getString(R.string.word_context_lesson_missing)}"
        } else {
            textWithSource
        }
        val showAudio = audioFile != null
        val canPrepare = canPrepareAudio()
        b.wordContextAudio.isVisible = showAudio || canPrepare || preparingAudio
        if (!showAudio && !canPrepare && !preparingAudio) {
            stopAudio()
        } else {
            stopAudioIfMissing(audioFile != null)
            updateAudioButton()
        }
        val showJump = !liveLesson && sourceLessonId != null && !sourceLessonMissing
        b.wordContextJump.isVisible = showJump
        b.wordContextJump.setText(
            if (isCloudSource()) R.string.word_context_jump_cloud else R.string.word_context_jump
        )
        b.wordContextActions.isVisible =
            b.wordContextAudio.isVisible || showJump
        b.wordContextHint.isVisible = liveLesson && !added
    }

    private fun setupTvFocus() {
        val context = context ?: return
        if (!TvMode.isTelevision(context)) return
        val b = binding ?: return
        listOf(
            b.wordAiButton,
            b.wordAddButton,
            b.wordRemoveButton,
            b.wordCloseButton,
            b.wordContextAudio,
            b.wordContextJump,
            b.wordExampleGroup
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private fun focusTvPrimaryAction() {
        val context = context ?: return
        if (!TvMode.isTelevision(context)) return
        val b = binding ?: return
        b.root.post {
            val current = binding ?: return@post
            val target = when {
                current.wordAddButton.isShown && current.wordAddButton.isEnabled ->
                    current.wordAddButton
                current.wordCloseButton.isShown -> current.wordCloseButton
                else -> return@post
            }
            if (!target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    private fun canPrepareAudio(): Boolean {
        if (preparingAudio || sourceLessonMissing) return false
        if (liveLesson && !added) return false
        if (hasPlayableAudio()) return false
        val start = contextStartMs ?: return false
        val end = contextEndMs ?: return false
        return sourceLessonId != null && end > start
    }

    private fun hasPlayableAudio(): Boolean {
        val file = contextAudioPath?.let(::File) ?: return false
        return file.isFile && file.length() > 0L
    }

    private fun stopAudioIfMissing(stillHasAudio: Boolean) {
        if (!stillHasAudio && audioPlaying) stopAudio()
    }

    private fun bindButtons(e: LexiconEntry) {
        val b = binding ?: return
        if (added) {
            b.wordAddButton.setText(R.string.word_added)
            b.wordAddButton.isEnabled = false
            b.wordAddButton.alpha = 0.55f
            b.wordRemoveButton.isVisible = true
        } else {
            b.wordAddButton.setText(if (adding) R.string.word_add_saving else R.string.word_add)
            // Unknown names/rare words may not have a dictionary entry yet; still let the
            // child collect them now (AI explanation can fill the meaning later).
            b.wordAddButton.isEnabled = !adding
            b.wordAddButton.alpha = if (adding) 0.55f else 1f
            b.wordRemoveButton.isVisible = false
        }
    }

    private fun updateAudioButton() {
        val b = binding ?: return
        val hasAudio = hasPlayableAudio()
        val canPrepare = canPrepareAudio()
        val showAudio = hasAudio || canPrepare || preparingAudio
        b.wordContextAudio.isVisible = showAudio
        b.wordContextAudio.isEnabled = !preparingAudio || hasAudio
        b.wordContextAudio.setText(
            when {
                audioPlaying -> R.string.word_context_audio_stop
                preparingAudio -> R.string.word_example_audio_preparing
                else -> R.string.word_context_audio
            }
        )
        b.wordContextAudio.setIconResource(
            when {
                audioPlaying -> R.drawable.ic_stop
                preparingAudio -> R.drawable.ic_volume
                else -> R.drawable.ic_volume
            }
        )
        val exampleVisible = !exampleEn.isNullOrBlank()
        val showHint = exampleVisible && (showAudio || preparingAudio || hasAudio)
        b.wordExampleAudioHint.isVisible = showHint
        b.wordContextActions.isVisible =
            b.wordContextAudio.isVisible || b.wordContextJump.isVisible
        if (showHint) {
            val textRes = when {
                audioPlaying -> R.string.word_example_audio_playing
                preparingAudio -> R.string.word_example_audio_preparing
                hasAudio || canPrepare -> R.string.word_example_audio_hint
                else -> R.string.word_example_audio_unavailable
            }
            b.wordExampleAudioHint.setText(textRes)
        }
    }

    private fun toggleAudio() {
        if (audioPlaying) {
            stopAudio()
            return
        }
        val path = contextAudioPath?.takeIf { File(it).let { f -> f.isFile && f.length() > 0L } }
        if (path != null) {
            playAudio(path)
            return
        }
        if (preparingAudio) return
        if (canPrepareAudio()) {
            prepareAudioOnDemand()
        } else if (binding?.wordExampleAudioHint?.isVisible == true) {
            binding?.wordExampleAudioHint?.setText(R.string.word_example_audio_unavailable)
        }
    }

    private fun playAudio(path: String) {
        val mp = MediaPlayer()
        try {
            mp.setDataSource(path)
            mp.prepare()
            mp.start()
        } catch (_: Exception) {
            runCatching { mp.release() }
            Toast.makeText(requireContext(), R.string.word_context_audio_error, Toast.LENGTH_SHORT).show()
            return
        }
        audioPlayer = mp
        audioPlaying = true
        updateAudioButton()
        mp.setOnCompletionListener { stopAudio() }
    }

    private fun prepareAudioOnDemand() {
        val word = entry?.word ?: return
        val lessonId = sourceLessonId ?: return
        val start = contextStartMs ?: return
        val end = contextEndMs ?: return
        preparingAudio = true
        updateAudioButton()
        viewLifecycleOwner.lifecycleScope.launch {
            val summary = runCatching { lessonRepository.getLessonSummary(lessonId) }.getOrNull()
            if (summary == null) {
                preparingAudio = false
                binding?.let { b ->
                    if (!liveLesson) {
                        sourceLessonMissing = true
                        bindContext()
                    } else {
                        updateAudioButton()
                    }
                }
                return@launch
            }
            val draft = WordContextDraft(
                videoUri = summary.videoUri,
                positionMs = start,
                startMs = start,
                endMs = end
            )
            mediaCapture.extractWordContextAsync(
                word = word,
                draft = draft,
                needImage = false,
                needAudio = true
            ) { saved ->
                preparingAudio = false
                val path = saved.audioPath
                if (path != null) {
                    contextAudioPath = path
                    if (binding != null) {
                        bindContext()
                        playAudio(path)
                    }
                } else {
                    updateAudioButton()
                    activity?.let { act ->
                        Toast.makeText(act, R.string.word_context_audio_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun stopAudio() {
        val mp = audioPlayer
        audioPlayer = null
        audioPlaying = false
        mp?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        updateAudioButton()
    }

    private fun isCloudSource(): Boolean =
        sourceType == LessonSource.BAIDU && !sourceLessonMissing

    private fun jumpToLesson() {
        val lessonId = sourceLessonId ?: return
        val ctx = requireContext()
        if (isCloudSource() && !AppPreferences.isCloudVideoJumpReminderDisabled(ctx)) {
            showCloudJumpReminder(ctx, lessonId)
        } else {
            performJump(ctx, lessonId)
        }
    }

    private fun showCloudJumpReminder(context: Context, lessonId: String) {
        val checkBox = CheckBox(context).apply {
            setText(R.string.cloud_video_jump_no_remind)
        }
        val density = resources.displayMetrics.density
        val container = FrameLayout(context).apply {
            setPadding(
                (24 * density).toInt(),
                (6 * density).toInt(),
                (24 * density).toInt(),
                0
            )
            addView(
                checkBox,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(context, R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_video_jump_reminder_title)
            .setMessage(R.string.cloud_video_jump_reminder_message)
            .setView(container)
            .setNegativeButton(R.string.video_cancel, null)
            .setPositiveButton(R.string.cloud_video_jump_continue) { _, _ ->
                if (checkBox.isChecked) {
                    AppPreferences.setCloudVideoJumpReminderDisabled(context, true)
                }
                performJump(context, lessonId)
            }
            .show()
    }

    private fun performJump(context: Context, lessonId: String) {
        stopAudio()
        dismiss()
        context.startActivity(
            Intent(context, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
                .apply {
                    contextStartMs?.let {
                        putExtra(VideoLessonActivity.EXTRA_SEEK_MS, it)
                    }
                }
        )
    }

    private fun askAi(e: LexiconEntry) {
        if (aiBusy) return
        val b = binding ?: return
        aiBusy = true
        b.wordAiButton.isEnabled = false
        b.wordAiButton.alpha = 0.55f
        b.wordAiButton.setText(R.string.word_ai_loading)
        b.wordAiGroup.isVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val content = aiRepository.explainWord(e.word, exampleEn)
                val updated = e.copy(
                    meaningZh = content.meaningZh.ifBlank { e.meaningZh },
                    partOfSpeech = content.partOfSpeech.ifBlank { e.partOfSpeech }
                )
                entry = updated
                if (exampleEn.isNullOrBlank() && content.exampleEn.isNotBlank()) {
                    exampleEn = content.exampleEn
                    exampleZh = content.exampleZh.takeIf { it.isNotBlank() }
                    b.wordExampleGroup.isVisible = true
                    b.wordExampleEn.text = exampleEn
                    b.wordExampleZh.isVisible = !exampleZh.isNullOrBlank()
                    b.wordExampleZh.text = exampleZh
                }
                b.wordMeaning.text = updated.meaningZh
                b.wordPosChip.isVisible = !updated.partOfSpeech.isNullOrBlank()
                b.wordPosChip.text = updated.partOfSpeech
                b.wordAiMeaning.text = content.meaningZh
                b.wordAiExample.text = buildString {
                    append(content.exampleEn)
                    if (content.exampleZh.isNotBlank()) append("\n").append(content.exampleZh)
                }
                b.wordAiTip.isVisible = content.tip.isNotBlank()
                b.wordAiTip.text = getString(R.string.word_ai_tip_label) + "：" + content.tip
                b.wordAiGroup.isVisible = true
                bindButtons(updated)
            } catch (e: LearningAiException) {
                handleAiFailure(e.code)
            } catch (e: Exception) {
                Toast.makeText(requireContext(), R.string.word_ai_generic_error, Toast.LENGTH_SHORT).show()
            } finally {
                aiBusy = false
                val current = binding
                if (current != null) {
                    current.wordAiButton.isEnabled = true
                    current.wordAiButton.alpha = 1f
                    current.wordAiButton.setText(R.string.word_ai)
                }
            }
        }
    }

    private fun handleAiFailure(code: String) {
        val context = context ?: return
        when (code) {
            "login_required", "membership_required", "session_expired",
            "session_unauthorized", "consent_required" -> {
                val messageRes = if (code == "consent_required") {
                    R.string.account_consent_required_for_ai
                } else {
                    R.string.word_ai_member_required
                }
                MaterialAlertDialogBuilder(context, R.style.AppTheme_Dialog)
                    .setTitle(R.string.video_ai_title)
                    .setMessage(messageRes)
                    .setNegativeButton(R.string.video_cancel, null)
                    .setPositiveButton(R.string.video_account) { _, _ ->
                        dismiss()
                        runCatching {
                            startActivity(Intent(requireContext(), AccountActivity::class.java))
                        }
                    }
                    .show()
            }
            "not_configured" -> {
                Toast.makeText(context, R.string.word_ai_not_ready, Toast.LENGTH_SHORT).show()
            }
            "network" -> {
                Toast.makeText(context, R.string.video_no_network, Toast.LENGTH_SHORT).show()
            }
            else -> {
                Toast.makeText(context, R.string.word_ai_generic_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun add(e: LexiconEntry) {
        if (added || adding) return
        val b = binding ?: return
        adding = true
        b.wordAddButton.isEnabled = false
        b.wordAddButton.setText(R.string.word_add_saving)
        viewLifecycleOwner.lifecycleScope.launch {
            val draft = if (liveLesson || frameTempPath != null) {
                WordContextDraft(
                    frameTempPath = frameTempPath,
                    videoUri = videoUri,
                    positionMs = capturePositionMs ?: contextStartMs,
                    startMs = contextStartMs,
                    endMs = contextEndMs
                )
            } else {
                null
            }
            // Copy the already-captured frame first (quick). Slow frame/audio extraction from
            // the video runs in the background after the word has been added immediately.
            val quickImage = if (draft?.frameTempPath != null) {
                runCatching { mediaCapture.persistWordFrame(draft) }.getOrNull()
            } else {
                null
            }
            if (quickImage != null) {
                contextImagePath = quickImage
                frameTempPath = null
            }
            val context = if (
                sourceLessonId != null || sourceLessonTitle != null ||
                contextStartMs != null || contextAudioPath != null || contextImagePath != null
            ) {
                WordContext(
                    lessonId = sourceLessonId,
                    lessonTitle = sourceLessonTitle,
                    startMs = contextStartMs,
                    endMs = contextEndMs,
                    imagePath = contextImagePath,
                    audioPath = contextAudioPath
                )
            } else {
                null
            }
            val entryToSave = if (e.meaningZh.isBlank()) {
                e.copy(meaningZh = getString(R.string.word_no_meaning))
            } else {
                e
            }
            val ok = runCatching {
                wordbookRepository.addWord(
                    entryToSave,
                    exampleEn,
                    exampleZh,
                    sourceLessonId,
                    context
                )
            }.getOrDefault(false)
            adding = false
            if (ok || runCatching { wordbookRepository.getWordbookItem(e.word) != null }.getOrDefault(false)) {
                added = true
                if (e.meaningZh.isBlank()) {
                    entry = entryToSave
                    binding?.wordMeaning?.text = entryToSave.meaningZh
                }
                bindContext()
                bindButtons(entryToSave)
                Toast.makeText(requireContext(), R.string.word_book_added_message, Toast.LENGTH_SHORT).show()
                if (draft != null) {
                    val start = contextStartMs
                    val end = contextEndMs
                    val needAudio = contextAudioPath == null && draft.videoUri != null &&
                        start != null && end != null && end > start
                    val needImage = contextImagePath == null &&
                        (draft.frameTempPath != null || draft.videoUri != null)
                    if (needAudio || needImage) {
                        val bgDraft = if (needImage) {
                            draft.copy(frameTempPath = if (quickImage != null) null else draft.frameTempPath)
                        } else {
                            draft.copy(frameTempPath = null)
                        }
                        if (needAudio) {
                            preparingAudio = true
                            updateAudioButton()
                        }
                        mediaCapture.extractWordContextAsync(
                            word = e.word,
                            draft = bgDraft,
                            needImage = needImage,
                            needAudio = needAudio
                        ) { saved ->
                            preparingAudio = false
                            saved.imagePath?.let { contextImagePath = it }
                            saved.audioPath?.let { contextAudioPath = it }
                            if (binding != null) bindContext()
                        }
                    }
                }
            } else {
                bindButtons(e)
                Toast.makeText(requireContext(), R.string.word_add_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmRemove(e: LexiconEntry) {
        MaterialAlertDialogBuilder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.word_remove_confirm_title)
            .setMessage(R.string.word_remove_confirm_message)
            .setNegativeButton(R.string.video_cancel, null)
            .setPositiveButton(R.string.word_remove_confirm) { _, _ -> remove(e) }
            .show()
    }

    private fun remove(e: LexiconEntry) {
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = runCatching { wordbookRepository.removeWord(e.word) }.isSuccess
            if (ok) {
                added = false
                stopAudio()
                contextImagePath?.let { path -> if (File(path).parentFile?.name == "learning_word_context") {
                    runCatching { File(path).delete() }
                } }
                contextAudioPath?.let { path -> if (File(path).parentFile?.name == "learning_word_context") {
                    runCatching { File(path).delete() }
                } }
                contextImagePath = null
                contextAudioPath = null
                bindContext()
                bindButtons(e)
                Toast.makeText(requireContext(), R.string.word_book_removed_message, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), R.string.word_remove_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun levelLabel(level: Int): Int = when (level) {
        1 -> R.string.word_level_1
        2 -> R.string.word_level_2
        3 -> R.string.word_level_3
        4 -> R.string.word_level_4
        else -> R.string.word_level_2
    }

    companion object {
        private const val TAG = "WordDetailBottomSheet"
        private const val ARG_WORD = "word"
        private const val ARG_PHONETIC = "phonetic"
        private const val ARG_MEANING = "meaning"
        private const val ARG_EMOJI = "emoji"
        private const val ARG_LEVEL = "level"
        private const val ARG_POS = "pos"
        private const val ARG_DEFINITION_EN = "definition_en"
        private const val ARG_EXAMPLE_EN = "example_en"
        private const val ARG_EXAMPLE_ZH = "example_zh"
        private const val ARG_SOURCE_LESSON = "source_lesson"
        private const val ARG_LESSON_TITLE = "lesson_title"
        private const val ARG_START_MS = "start_ms"
        private const val ARG_END_MS = "end_ms"
        private const val ARG_CONTEXT_IMAGE = "context_image"
        private const val ARG_CONTEXT_AUDIO = "context_audio"
        private const val ARG_FRAME_TEMP = "frame_temp"
        private const val ARG_VIDEO_URI = "video_uri"
        private const val ARG_POSITION_MS = "position_ms"
        private const val ARG_LIVE = "live"
        private const val ARG_SOURCE_TYPE = "source_type"

        private fun Bundle.longOrNull(key: String): Long? =
            if (containsKey(key)) getLong(key) else null

        fun show(
            fragmentManager: FragmentManager,
            entry: LexiconEntry,
            exampleEn: String?,
            exampleZh: String?,
            sourceLessonId: String?,
            context: WordContextUi? = null
        ) {
            val fragment = WordDetailBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_WORD, entry.word)
                    putString(ARG_PHONETIC, entry.phonetic)
                    putString(ARG_MEANING, entry.meaningZh)
                    putString(ARG_EMOJI, entry.emoji)
                    putInt(ARG_LEVEL, entry.level)
                    putString(ARG_POS, entry.partOfSpeech)
                    putString(ARG_DEFINITION_EN, entry.definitionEn)
                    putString(ARG_EXAMPLE_EN, exampleEn)
                    putString(ARG_EXAMPLE_ZH, exampleZh)
                    putString(ARG_SOURCE_LESSON, context?.lessonId ?: sourceLessonId)
                    putString(ARG_LESSON_TITLE, context?.lessonTitle)
                    context?.startMs?.let { putLong(ARG_START_MS, it) }
                    context?.endMs?.let { putLong(ARG_END_MS, it) }
                    putString(ARG_CONTEXT_IMAGE, context?.imagePath)
                    putString(ARG_CONTEXT_AUDIO, context?.audioPath)
                    putString(ARG_FRAME_TEMP, context?.frameTempPath)
                    putString(ARG_VIDEO_URI, context?.videoUri)
                    context?.capturePositionMs?.let { putLong(ARG_POSITION_MS, it) }
                    putBoolean(ARG_LIVE, context?.live == true)
                    putString(ARG_SOURCE_TYPE, context?.sourceType)
                }
            }
            fragment.show(fragmentManager, TAG)
        }
    }
}
