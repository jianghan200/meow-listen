package com.android.musicplayer.presentation.learning

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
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
import com.android.musicplayer.presentation.tv.TvImportSourceDialog
import com.android.musicplayer.presentation.tv.TvLocalMediaPickerActivity
import com.android.musicplayer.presentation.tv.TvMediaPickMode
import com.android.musicplayer.utils.AppPreferences
import com.android.musicplayer.utils.NaturalNameComparator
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
    private lateinit var adapter: VideoLessonBrowseAdapter
    private lateinit var folderAdapter: VideoFolderAdapter
    private var browseMode: VideoBrowseMode = VideoBrowseMode.GRID
    private var folderKey: String? = null
    private var folderName: String? = null
    private var pendingSubtitleLessonId: String? = null
    private val isTv by lazy(LazyThreadSafetyMode.NONE) { TvMode.isTelevision(this) }
    private var boundedGrid = false
    private var pendingFocusId: String? = null
    private val isFolderMode: Boolean get() = !folderKey.isNullOrBlank()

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
        pendingFocusId = savedInstanceState?.getString("tvLessonFocus")
        folderKey = intent.getStringExtra(EXTRA_FOLDER_KEY)?.takeIf { it.isNotBlank() }
        folderName = intent.getStringExtra(EXTRA_FOLDER_NAME)?.takeIf { it.isNotBlank() }
        browseMode = if (AppPreferences.getVideoLibraryViewMode(this) == "LIST") {
            VideoBrowseMode.LIST
        } else {
            VideoBrowseMode.GRID
        }

        if (!UsageLimitController.isVideoPlaybackAllowed(this)) {
            Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (isFolderMode) {
            binding.videoLibraryToolbar.title =
                folderName ?: getString(R.string.video_library_folders_title)
            binding.videoLibraryCardsRow.isVisible = false
            binding.videoLibraryRewardsCard.isVisible = false
            binding.videoLibraryImport.isVisible = false
            binding.videoLibraryAccountChip.isVisible = false
            findViewById<View?>(R.id.video_library_hero)?.isVisible = false
            findViewById<View?>(R.id.video_library_my_lessons_title)?.isVisible = false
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

        adapter = VideoLessonBrowseAdapter(object : VideoLessonBrowseAdapter.Listener {
            override fun onOpenLesson(lesson: LessonSummary) {
                pendingFocusId = lesson.id
                openLesson(lesson.id)
            }

            override fun onLockedLesson(lesson: LessonSummary) {
                LessonUnlockDialog.show(this@VideoLibraryActivity, lesson, lessonRepository)
            }

            override fun onLessonMore(lesson: LessonSummary, anchor: android.view.View) {
                if (isTv) ParentGate.require(this@VideoLibraryActivity) { showLessonMenu(lesson, anchor) }
                else showLessonMenu(lesson, anchor)
            }
        }, browseMode)
        binding.videoLibraryList.adapter = adapter
        binding.videoLibraryList.itemAnimator = null
        applyBrowseLayoutManager(scrollToTop = true)
        binding.videoLibraryViewToggle.setOnClickListener { toggleBrowseMode() }

        folderAdapter = VideoFolderAdapter { folder ->
            startActivity(folderIntent(this, folder.key, folder.name))
        }
        binding.videoLibraryFolderList.layoutManager =
            if (isTv) GridLayoutManager(this, 2) else LinearLayoutManager(this)
        binding.videoLibraryFolderList.adapter = folderAdapter
        binding.videoLibraryFolderList.itemAnimator = null
        binding.videoLibraryFolderList.isNestedScrollingEnabled = false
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
                viewModel.lessons.collectLatest { lessons -> applyLessons(lessons) }
            }
        }
        if (!isFolderMode) observeLibraryHeader()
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

    private fun observeLibraryHeader() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.dueCount.collect { due ->
                        binding.videoLibraryDue.text = if (due > 0) {
                            getString(R.string.video_library_wordbook_due_value, due)
                        } else getString(R.string.video_library_wordbook_none)
                    }
                }
                launch {
                    viewModel.totalStars.collect { stars ->
                        binding.videoLibraryStars.text = getString(R.string.video_library_stars, stars)
                    }
                }
                accountRepository.state.collect(::renderAccountChip)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val list = binding.videoLibraryList
        val position = list.focusedChild?.let(list::getChildAdapterPosition)
        outState.putString("tvLessonFocus", position?.let { adapter.currentList.getOrNull(it)?.id } ?: pendingFocusId)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || isDestroyed) return
        if (!UsageLimitController.isVideoPlaybackAllowed(this)) {
            Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) { syncManager.requestSync() }
        if (isTv && tvLastHadLessons != null && binding.root.findFocus()?.isShown != true) {
            tvFocusRequested = false
            requestTvFocus(adapter.itemCount > 0 || folderAdapter.itemCount > 0)
        }
    }

    private fun setupTvMode() {
        // In folder mode the grid is the only content. Give it the viewport directly:
        // wrap_content inside NestedScrollView would measure and bind every episode.
        val root = binding.root as? LinearLayout
        if (isFolderMode && root != null) {
            val grid = binding.videoLibraryList
            val parent = grid.parent as ViewGroup
            parent.removeView(grid)
            grid.setPadding(parent.paddingLeft, parent.paddingTop, parent.paddingRight, parent.paddingBottom)
            grid.clipToPadding = false
            grid.itemAnimator = null
            grid.isVisible = false
            root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            boundedGrid = true
            findViewById<View>(R.id.tv_episode_hint).isVisible = true
            grid.viewTreeObserver.addOnGlobalFocusChangeListener { _, focused ->
                if (focused?.parent !== grid) return@addOnGlobalFocusChangeListener
                val position = grid.getChildAdapterPosition(focused)
                val item = adapter.currentList.getOrNull(position) ?: return@addOnGlobalFocusChangeListener
                pendingFocusId = item.id
                binding.videoLibraryToolbar.subtitle = getString(
                    R.string.tv_watch_selection, position + 1, adapter.itemCount, item.title
                )
            }
            grid.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    val item = adapter.currentList.getOrNull(grid.getChildAdapterPosition(view)) ?: return
                    viewModel.ensureMissingThumbnails(listOf(item))
                }
                override fun onChildViewDetachedFromWindow(view: View) = Unit
            })
        }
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
        TvFocusStyler.install(binding.videoLibraryViewToggle, TvFocusStyler.BUTTON_FOCUS_SCALE)
    }

    private fun browseSpanCount(): Int {
        val widthDp = resources.configuration.screenWidthDp
        return if (isTv) {
            if (widthDp >= 900) 5 else 4
        } else {
            (widthDp / 120).coerceIn(3, 6)
        }
    }

    /** 根据当前浏览方式切换布局：网格一屏 12-20 个，列表单列紧凑。 */
    private fun applyBrowseLayoutManager(scrollToTop: Boolean = false) {
        val list = binding.videoLibraryList
        val firstPosition = (list.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()
            ?.takeIf { it >= 0 } ?: 0
        adapter.mode = browseMode
        list.layoutManager = if (browseMode == VideoBrowseMode.LIST) {
            LinearLayoutManager(this)
        } else {
            GridLayoutManager(this, browseSpanCount())
        }
        updateBrowseToggleUi()
        if (!scrollToTop && firstPosition > 0) {
            list.scrollToPosition(firstPosition)
        }
    }

    private fun toggleBrowseMode() {
        browseMode = if (browseMode == VideoBrowseMode.GRID) {
            VideoBrowseMode.LIST
        } else {
            VideoBrowseMode.GRID
        }
        AppPreferences.setVideoLibraryViewMode(this, browseMode.name)
        applyBrowseLayoutManager()
        if (boundedGrid && adapter.itemCount > 0) {
            val position = adapter.currentList.indexOfFirst { it.id == pendingFocusId }
            focusPosition(binding.videoLibraryList, position.coerceAtLeast(0))
        }
    }

    private fun updateBrowseToggleUi() {
        val toggle = binding.videoLibraryViewToggle
        toggle.isVisible = isFolderMode
        if (!isFolderMode) return
        val toList = browseMode == VideoBrowseMode.GRID
        toggle.setText(if (toList) R.string.video_library_view_list else R.string.video_library_view_grid)
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (toList) R.drawable.ic_view_list else R.drawable.ic_view_grid,
            0,
            0,
            0
        )
        toggle.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(this, R.color.colorTextPrimary)
        )
    }

    private suspend fun applyLessons(lessons: List<LessonSummary>) {
        val folderMode = isFolderMode
        val (folders, visibleLessons) = withContext(Dispatchers.Default) {
            val order = Comparator<LessonSummary> { a, b -> NaturalNameComparator.compare(a.title, b.title) }
            if (folderMode) {
                val selected = lessons.filter {
                    if (folderKey == STANDALONE_FOLDER_KEY) it.folderKey.isNullOrBlank()
                    else it.folderKey == folderKey
                }.sortedWith(order)
                emptyList<VideoFolder>() to selected
            } else {
                videoFolders(lessons, getString(R.string.video_library_folders_title)) to
                    lessons.filter { it.folderKey.isNullOrBlank() }
            }
        }
        val showFolders = !folderMode && folders.isNotEmpty()
        updateBrowseToggleUi()
        binding.videoLibraryFoldersGroup.isVisible = showFolders
        binding.videoLibraryFolderList.isVisible = showFolders

        val empty = if (folderMode) visibleLessons.isEmpty() else lessons.isEmpty()
        binding.videoLibraryEmpty.root.isVisible = empty
        binding.videoLibraryList.isVisible = visibleLessons.isNotEmpty()
        if (!folderMode) {
            findViewById<View?>(R.id.video_library_my_lessons_title)?.isVisible =
                folders.isEmpty() || visibleLessons.isNotEmpty()
        }
        if (boundedGrid) {
            binding.videoLibraryScroll.isVisible = empty
            findViewById<View>(R.id.tv_episode_hint).isVisible = !empty
            if (empty) binding.videoLibraryToolbar.subtitle = null
        } else {
            viewModel.ensureMissingThumbnails(visibleLessons)
        }
        folderAdapter.submitList(folders) {
            if (isTv && showFolders) requestTvFocus(true)
        }
        adapter.submitList(visibleLessons) {
            if (isTv && !showFolders) requestTvFocus(!empty)
        }
    }

    private var tvFocusRequested = false
    private var tvLastHadLessons: Boolean? = null

    private fun requestTvFocus(hasContent: Boolean) {
        if (!isTv) return
        if (tvLastHadLessons == hasContent && tvFocusRequested) return
        tvLastHadLessons = hasContent
        tvFocusRequested = true
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            if (hasContent) {
                val grid = if (binding.videoLibraryFoldersGroup.isVisible &&
                    folderAdapter.itemCount > 0
                ) {
                    binding.videoLibraryFolderList
                } else {
                    binding.videoLibraryList
                }
                val desired = if (grid === binding.videoLibraryList && pendingFocusId != null) {
                    adapter.currentList.indexOfFirst { it.id == pendingFocusId }.coerceAtLeast(0)
                } else 0
                focusPosition(grid, desired)
                return@post
            }
            val focused = binding.root.findFocus()
            val tvBack = findViewById<View?>(R.id.video_library_tv_back)
            if (focused != null && focused.isShown && focused !== tvBack) return@post
            val target = when {
                binding.videoLibraryEmpty.emptyStateAction.isShown ->
                    binding.videoLibraryEmpty.emptyStateAction
                else -> binding.videoLibraryImport
            }
            if (!target.requestFocus()) target.requestFocusFromTouch()
        }
    }

    private fun focusPosition(grid: RecyclerView, position: Int) {
        grid.scrollToPosition(position)
        grid.doOnPreDraw {
            val target = grid.findViewHolderForAdapterPosition(position)?.itemView ?: return@doOnPreDraw
            if (!target.requestFocus()) target.requestFocusFromTouch()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (boundedGrid && event.action == KeyEvent.ACTION_DOWN) {
            val grid = binding.videoLibraryList
            if (event.keyCode == KeyEvent.KEYCODE_MENU && grid.hasFocus()) {
                if (event.repeatCount == 0) grid.focusedChild?.performLongClick()
                return true
            }
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> 1
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> -1
                else -> 0
            }
            if (direction != 0 && grid.hasFocus() && adapter.itemCount > 0) {
                val current = grid.focusedChild?.let(grid::getChildAdapterPosition)
                    ?.takeIf { it != RecyclerView.NO_POSITION } ?: return super.dispatchKeyEvent(event)
                val step = when (val layout = grid.layoutManager) {
                    is GridLayoutManager -> {
                        val rows = (layout.findLastCompletelyVisibleItemPosition() -
                            layout.findFirstCompletelyVisibleItemPosition() + 1) /
                            layout.spanCount
                        rows.coerceAtLeast(1) * layout.spanCount
                    }
                    is LinearLayoutManager -> {
                        (layout.findLastCompletelyVisibleItemPosition() -
                            layout.findFirstCompletelyVisibleItemPosition() + 1).coerceAtLeast(1)
                    }
                    else -> return super.dispatchKeyEvent(event)
                }
                focusPosition(grid, (current + direction * step).coerceIn(0, adapter.itemCount - 1))
                return true
            }
        }
        return super.dispatchKeyEvent(event)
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
        if (isTv) {
            // 电视端直达文件夹选择：来源（本机/网盘）选定后直接进文件夹浏览器。
            TvImportSourceDialog.show(this) { source ->
                startActivity(VideoImportActivity.tvFolderIntent(this, source))
            }
            return
        }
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
        const val EXTRA_FOLDER_KEY = "folder_key"
        const val EXTRA_FOLDER_NAME = "folder_name"

        /** 伪文件夹 key：电视端看动画页把未分组的单个视频归入同一张卡片。 */
        const val STANDALONE_FOLDER_KEY = "~standalone"

        fun folderIntent(context: android.content.Context, key: String, name: String): Intent =
            Intent(context, VideoLibraryActivity::class.java)
                .putExtra(EXTRA_FOLDER_KEY, key)
                .putExtra(EXTRA_FOLDER_NAME, name)
    }
}
