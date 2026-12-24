package com.android.musicplayer.presentation.learning

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityWordbookBinding
import com.android.musicplayer.learning.model.LexiconEntry
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class WordbookActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWordbookBinding
    private val viewModel: WordbookViewModel by viewModel()
    private lateinit var adapter: WordbookAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityWordbookBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.wordbookAppBar.updatePadding(top = bars.top)
            binding.wordbookScroll.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.wordbookToolbar.setNavigationOnClickListener { finish() }

        adapter = WordbookAdapter { item -> showWordSheet(item) }
        binding.wordbookList.layoutManager = LinearLayoutManager(this)
        binding.wordbookList.adapter = adapter
        binding.wordbookList.itemAnimator = null

        binding.wordbookEmpty.emptyStateTitle.setText(R.string.wordbook_empty_title)
        binding.wordbookEmpty.emptyStateDesc.setText(R.string.wordbook_empty_desc)
        binding.wordbookEmpty.emptyStateAction.isVisible = true
        binding.wordbookEmpty.emptyStateAction.setText(R.string.wordbook_empty_action)
        binding.wordbookEmpty.emptyStateAction.setOnClickListener {
            startActivity(
                Intent(this, VideoLibraryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }

        binding.wordbookReviewButton.setOnClickListener {
            val due = viewModel.dueCount.value
            startActivity(
                Intent(this, WordReviewActivity::class.java)
                    .putExtra(WordReviewActivity.EXTRA_REVIEW_ALL, due <= 0)
            )
        }
        if (isTv) setupTvMode()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.words, viewModel.dueCount) { words, due -> words to due }
                    .collect { (words, due) ->
                        render(words, due)
                    }
            }
        }
    }

    private fun setupTvMode() {
        TvFocusStyler.install(binding.wordbookReviewButton, TvFocusStyler.BUTTON_FOCUS_SCALE)
        TvFocusStyler.install(
            binding.wordbookEmpty.emptyStateAction,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private var tvFocusRequested = false
    private var tvLastEntryCount: Int? = null

    private fun requestTvFocus(entryCount: Int) {
        if (!TvMode.isTelevision(this)) return
        if (tvFocusRequested && tvLastEntryCount == entryCount) return
        tvFocusRequested = true
        tvLastEntryCount = entryCount
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            val current = currentFocus
            if (current != null && current.isShown) return@post
            if (entryCount > 0) {
                binding.wordbookReviewButton.requestFocus()
            } else if (binding.wordbookEmpty.emptyStateAction.isShown) {
                if (!binding.wordbookEmpty.emptyStateAction.requestFocus()) {
                    binding.wordbookEmpty.emptyStateAction.requestFocusFromTouch()
                }
            }
        }
    }

    private fun render(entries: List<WordbookEntry>, due: Int) {
        adapter.submitList(entries)
        binding.wordbookList.isVisible = entries.isNotEmpty()
        binding.wordbookEmpty.root.isVisible = entries.isEmpty()
        binding.wordbookCount.isVisible = entries.isNotEmpty()
        binding.wordbookCount.text = getString(R.string.wordbook_count, entries.size)
        binding.wordbookDueChip.text = getString(R.string.wordbook_due_chip, due)
        binding.wordbookReviewButton.isEnabled = entries.isNotEmpty()
        binding.wordbookReviewButton.setText(
            if (due > 0) R.string.wordbook_review else R.string.wordbook_review_all
        )
        requestTvFocus(entries.size)
    }

    private fun showWordSheet(entry: WordbookEntry) {
        val item = entry.item
        val lexiconEntry = LexiconEntry(
            word = item.word,
            phonetic = item.phonetic,
            meaningZh = item.meaningZh,
            emoji = item.emoji,
            level = item.level,
            partOfSpeech = item.partOfSpeech
        )
        WordDetailBottomSheet.show(
            supportFragmentManager,
            lexiconEntry,
            item.exampleSentence,
            item.exampleTranslation,
            item.sourceLessonId,
            WordContextUi(
                lessonId = item.sourceLessonId,
                lessonTitle = item.sourceLessonTitle,
                startMs = item.sourceStartMs,
                endMs = item.sourceEndMs,
                imagePath = item.contextImagePath,
                audioPath = item.contextAudioPath,
                sourceType = entry.sourceType
            )
        )
    }
}
