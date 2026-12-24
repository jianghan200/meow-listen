package com.android.musicplayer.presentation.learning

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityVideoLibraryBinding
import com.android.musicplayer.databinding.DialogSimpleInputBinding
import com.android.musicplayer.learning.account.AccountState
import com.android.musicplayer.learning.account.LearningAccountRepository
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.account.isActiveAt
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.SubtitleFileReader
import com.android.musicplayer.learning.domain.SubtitleTooLargeException
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.learning.model.SubtitleParseException
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvLocalMediaPickerActivity
import com.android.musicplayer.presentation.tv.TvMediaPickMode
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class VideoLibraryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoLibraryBinding
    private val viewModel: VideoLibraryViewModel by viewModel()
    private val accountRepository: LearningAccountRepository by inject()
    private val syncManager: LearningSyncManager by inject()
    private val lessonRepository: LessonRepository by inject()
    private lateinit var adapter: VideoLessonAdapter
    private var pendingSubtitleLessonId: String? = null
    private val isTv: Boolean get() = TvMode.isTelevision(this)

    private val pickSubtitle = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val lessonId = pendingSubtitleLessonId
        pendingSubtitleLessonId = null
        if (uri != null && lessonId != null) {
            handleSubtitlePicked(lessonId, uri)
        }
    }

    private val pickTvSubtitle = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val lessonId = pendingSubtitleLessonId
        pendingSubtitleLessonId = null
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && lessonId != null) {
            handleSubtitlePicked(lessonId, uri)
        }
    }

    private fun handleSubtitlePicked(lessonId: String, uri: android.net.Uri) {
        lifecycleScope.launch {
            try {
                val loaded = SubtitleFileReader.load(this@VideoLibraryActivity, uri)
                viewModel.replaceSubtitle(lessonId, loaded.cues, loaded.source)
            } catch (e: SubtitleTooLargeException) {
                showError(e.message ?: getString(R.string.video_import_subtitle_file_too_large))
            } catch (e: SubtitleParseException) {
                showError(e.message ?: getString(R.string.video_import_failed_title))
            } catch (e: Exception) {
                showError(getString(R.string.video_error_generic))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoLibraryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!UsageLimitController.isVideoPlaybackAllowed(this)) {
            Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.videoLibraryAppBar.updatePadding(top = bars.top)
            binding.videoLibraryScroll.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.videoLibraryToolbar.setNavigationOnClickListener { finish() }
        binding.videoLibraryImport.setOnClickListener {
            ParentGate.require(this) { openImport() }
        }

        adapter = VideoLessonAdapter(object : VideoLessonAdapter.Listener {
            override fun onOpenLesson(lesson: LessonSummary) {
                openLesson(lesson.id)
            }

            override fun onLockedLesson(lesson: LessonSummary) {
                LessonUnlockDialog.show(this@VideoLibraryActivity, lesson, lessonRepository)
            }

            override fun onLessonMore(lesson: LessonSummary, anchor: android.view.View) {
                showLessonMenu(lesson, anchor)
            }
        })
        binding.videoLibraryList.layoutManager =
            if (isTv) GridLayoutManager(this, 2) else LinearLayoutManager(this)
        binding.videoLibraryList.adapter = adapter
        binding.videoLibraryList.itemAnimator = null
        if (isTv) setupTvMode()

        binding.videoLibraryEmpty.emptyStateTitle.setText(R.string.video_library_empty_title)
        binding.videoLibraryEmpty.emptyStateDesc.setText(R.string.video_library_empty_desc)
        binding.videoLibraryEmpty.emptyStateAction.isVisible = true
        binding.videoLibraryEmpty.emptyStateAction.setText(R.string.video_library_empty_action)
        binding.videoLibraryEmpty.emptyStateAction.setOnClickListener {
            ParentGate.require(this) { openImport() }
        }

        binding.videoLibraryWordbookCard.setOnClickListener {
            startActivity(Intent(this, WordbookActivity::class.java))
        }
        binding.videoLibraryReportCard.setOnClickListener {
            startActivity(Intent(this, ParentReportActivity::class.java))
        }
        binding.videoLibraryAccountChip.setOnClickListener {
            ParentGate.require(this) {
                startActivity(Intent(this, AccountActivity::class.java))
            }
        }
        binding.videoLibraryRewardsCard.setOnClickListener {
            startActivity(Intent(this, RewardsActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.lessons.collect { lessons ->
                    adapter.submitList(lessons)
                    binding.videoLibraryEmpty.root.isVisible = lessons.isEmpty()
                    binding.videoLibraryList.isVisible = lessons.isNotEmpty()
                    viewModel.ensureMissingThumbnails(lessons)
                    if (isTv) requestTvFocus(lessons.isNotEmpty())
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.dueCount.collect { due ->
                    binding.videoLibraryDue.text = if (due > 0) {
                        getString(R.string.video_library_wordbook_due_value, due)
                    } else {
                        getString(R.string.video_library_wordbook_none)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.totalStars.collect { stars ->
                    binding.videoLibraryStars.text =
                        getString(R.string.video_library_stars, stars)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                accountRepository.state.collect(::renderAccountChip)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    when (event) {
                        LibraryEvent.SubtitleUpdated -> Toast.makeText(
                            this@VideoLibraryActivity,
                            R.string.video_subtitle_updated,
                            Toast.LENGTH_SHORT
                        ).show()
                        LibraryEvent.Error -> Toast.makeText(
                            this@VideoLibraryActivity,
                            R.string.video_error_generic,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || isDestroyed) return
        if (!UsageLimitController.isVideoPlaybackAllowed(this)) {
            Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        syncManager.requestSync()
        if (isTv) {
            tvFocusRequested = false
            requestTvFocus(adapter.itemCount > 0)
        }
    }

    private fun setupTvMode() {
        findViewById<View?>(R.id.video_library_tv_back)?.let { back ->
            back.setOnClickListener { finish() }
            TvFocusStyler.install(back, 1.08f)
        }
        listOf<View>(
            binding.videoLibraryImport,
            binding.videoLibraryAccountChip,
            binding.videoLibraryWordbookCard,
            binding.videoLibraryRewardsCard,
            binding.videoLibraryReportCard,
            binding.videoLibraryEmpty.emptyStateAction
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private var tvFocusRequested = false
    private var tvLastHadLessons: Boolean? = null

    private fun requestTvFocus(hasLessons: Boolean) {
        if (!isTv) return
        if (tvLastHadLessons == hasLessons && tvFocusRequested) return
        tvLastHadLessons = hasLessons
        tvFocusRequested = true
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            val focused = currentFocus
            if (focused != null && focused.isShown) return@post
            val target = when {
                hasLessons -> {
                    val grid = binding.videoLibraryList
                    grid.post {
                        val holder = grid.findViewHolderForAdapterPosition(0)
                        val view = holder?.itemView ?: grid.getChildAt(0)
                        if (view != null) {
                            if (!view.requestFocus()) view.requestFocusFromTouch()
                        }
                    }
                    return@post
                }
                binding.videoLibraryEmpty.emptyStateAction.isShown ->
                    binding.videoLibraryEmpty.emptyStateAction
                else -> binding.videoLibraryImport
            }
            if (!target.requestFocus()) target.requestFocusFromTouch()
        }
    }

    private fun renderAccountChip(state: AccountState) {
        val textRes = when {
            !accountRepository.configured -> R.string.video_library_account_unavailable
            state.user == null -> R.string.video_library_account_login
            state.membership?.isActiveAt(System.currentTimeMillis()) == true ->
                R.string.video_library_account_member
            else -> R.string.video_library_account_free
        }
        binding.videoLibraryAccountChip.setText(textRes)
    }

    private fun openImport() {
        startActivity(Intent(this, VideoImportActivity::class.java))
    }

    private fun openLesson(lessonId: String) {
        startActivity(
            Intent(this, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lessonId)
        )
    }

    private fun showLessonMenu(lesson: LessonSummary, anchor: android.view.View) {
        val subtitleLabel = if (lesson.status == LessonStatus.NEEDS_SUBTITLE) {
            R.string.video_lesson_menu_add_subtitle
        } else {
            R.string.video_lesson_menu_change_subtitle
        }
        if (isTv) {
            val labels = arrayOf(
                getString(subtitleLabel),
                getString(R.string.video_rename),
                getString(R.string.video_delete)
            )
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(lesson.title)
                .setItems(labels) { _, which ->
                    when (which) {
                        0 -> chooseSubtitleFor(lesson)
                        1 -> showRenameDialog(lesson)
                        2 -> confirmDelete(lesson)
                    }
                }
                .show()
            return
        }
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_SUBTITLE, 0, subtitleLabel)
        popup.menu.add(0, MENU_RENAME, 1, R.string.video_rename)
        popup.menu.add(0, MENU_DELETE, 2, R.string.video_delete)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SUBTITLE -> chooseSubtitleFor(lesson)
                MENU_RENAME -> showRenameDialog(lesson)
                MENU_DELETE -> confirmDelete(lesson)
            }
            true
        }
        popup.show()
    }

    private fun chooseSubtitleFor(lesson: LessonSummary) {
        if (lesson.status == LessonStatus.NEEDS_SUBTITLE) {
            pendingSubtitleLessonId = lesson.id
            launchSubtitlePicker()
        } else {
            MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
                .setTitle(R.string.video_import_replace_subtitle_confirm_title)
                .setMessage(R.string.video_import_replace_subtitle_confirm_message)
                .setNegativeButton(R.string.video_cancel, null)
                .setPositiveButton(R.string.video_import_replace_subtitle_confirm) { _, _ ->
                    pendingSubtitleLessonId = lesson.id
                    launchSubtitlePicker()
                }
                .show()
        }
    }

    private fun launchSubtitlePicker() {
        if (isTv) {
            pickTvSubtitle.launch(
                TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.SUBTITLE)
            )
            return
        }
        try {
            pickSubtitle.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            showError(getString(R.string.video_error_generic))
        }
    }

    private fun showRenameDialog(lesson: LessonSummary) {
        val dialogBinding = DialogSimpleInputBinding.inflate(layoutInflater)
        dialogBinding.inputLayout.hint = getString(R.string.video_import_rename_hint)
        dialogBinding.inputEdit.setText(lesson.title)
        dialogBinding.inputEdit.setSelection(lesson.title.length)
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
            viewModel.renameLesson(lesson.id, title)
            dialog.dismiss()
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    private fun confirmDelete(lesson: LessonSummary) {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_import_delete_title)
            .setMessage(getString(R.string.video_import_delete_message, lesson.title))
            .setNegativeButton(R.string.video_cancel, null)
            .setPositiveButton(R.string.video_import_delete_confirm) { _, _ ->
                viewModel.deleteLesson(lesson.id)
            }
            .show()
    }

    private fun showError(message: String) {
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.video_import_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.video_ok, null)
            .show()
    }

    companion object {
        private const val MENU_SUBTITLE = 1
        private const val MENU_RENAME = 2
        private const val MENU_DELETE = 3
    }
}
