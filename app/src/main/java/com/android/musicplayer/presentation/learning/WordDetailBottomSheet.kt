package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.android.musicplayer.R
import com.android.musicplayer.databinding.BottomSheetWordDetailBinding
import com.android.musicplayer.learning.account.LearningAiException
import com.android.musicplayer.learning.account.LearningAiRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.model.LexiconEntry
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class WordDetailBottomSheet : BottomSheetDialogFragment() {

    private var binding: BottomSheetWordDetailBinding? = null
    private val wordbookRepository: WordbookRepository by inject()
    private val aiRepository: LearningAiRepository by inject()
    private var entry: LexiconEntry? = null
    private var sourceLessonId: String? = null
    private var exampleEn: String? = null
    private var exampleZh: String? = null
    private var added = false
    private var aiBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        val word = args.getString(ARG_WORD).orEmpty()
        entry = LexiconEntry(
            word = word,
            phonetic = args.getString(ARG_PHONETIC),
            meaningZh = args.getString(ARG_MEANING).orEmpty(),
            emoji = args.getString(ARG_EMOJI),
            level = args.getInt(ARG_LEVEL, 2),
            partOfSpeech = args.getString(ARG_POS)
        )
        sourceLessonId = args.getString(ARG_SOURCE_LESSON)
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

        viewLifecycleOwner.lifecycleScope.launch {
            val existing = runCatching { wordbookRepository.getWordbookItem(e.word) }.getOrNull()
            added = existing != null
            bindButtons(e)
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
        super.onDestroyView()
        binding = null
    }

    private fun bindButtons(e: LexiconEntry) {
        val b = binding ?: return
        val hasMeaning = !e.meaningZh.isNullOrBlank()
        if (added) {
            b.wordAddButton.setText(R.string.word_added)
            b.wordAddButton.isEnabled = false
            b.wordAddButton.alpha = 0.55f
            b.wordRemoveButton.isVisible = true
        } else {
            b.wordAddButton.setText(R.string.word_add)
            b.wordAddButton.isEnabled = hasMeaning
            b.wordAddButton.alpha = if (hasMeaning) 1f else 0.45f
            b.wordRemoveButton.isVisible = false
        }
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
        if (added) return
        val b = binding ?: return
        b.wordAddButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = runCatching {
                wordbookRepository.addWord(e, exampleEn, exampleZh, sourceLessonId)
            }.getOrDefault(false)
            if (ok || runCatching { wordbookRepository.getWordbookItem(e.word) != null }.getOrDefault(false)) {
                added = true
                bindButtons(e)
                Toast.makeText(requireContext(), R.string.word_book_added_message, Toast.LENGTH_SHORT).show()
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
        private const val ARG_EXAMPLE_EN = "example_en"
        private const val ARG_EXAMPLE_ZH = "example_zh"
        private const val ARG_SOURCE_LESSON = "source_lesson"

        fun show(
            fragmentManager: FragmentManager,
            entry: LexiconEntry,
            exampleEn: String?,
            exampleZh: String?,
            sourceLessonId: String?
        ) {
            val fragment = WordDetailBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_WORD, entry.word)
                    putString(ARG_PHONETIC, entry.phonetic)
                    putString(ARG_MEANING, entry.meaningZh)
                    putString(ARG_EMOJI, entry.emoji)
                    putInt(ARG_LEVEL, entry.level)
                    putString(ARG_POS, entry.partOfSpeech)
                    putString(ARG_EXAMPLE_EN, exampleEn)
                    putString(ARG_EXAMPLE_ZH, exampleZh)
                    putString(ARG_SOURCE_LESSON, sourceLessonId)
                }
            }
            fragment.show(fragmentManager, TAG)
        }
    }
}
