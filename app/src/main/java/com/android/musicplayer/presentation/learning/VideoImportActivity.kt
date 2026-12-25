package com.android.musicplayer.presentation.learning

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityVideoImportBinding
import com.android.musicplayer.learning.model.LessonSource
import com.android.musicplayer.presentation.learning.VideoImportViewModel
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvLocalMediaPickerActivity
import com.android.musicplayer.presentation.tv.TvMediaPickMode
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class VideoImportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoImportBinding
    private val viewModel: VideoImportViewModel by viewModel()
    private var navigated = false
    private val isTv: Boolean get() = TvMode.isTelevision(this)
    private var lastTvFocusKey: String? = null

    private val pickVideo = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onVideoPicked(uri)
    }

    private val pickSubtitle = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onSubtitlePicked(uri)
    }

    private val pickTvVideo = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            if (TvLocalMediaPickerActivity.isFolderPickResult(result.data)) {
                viewModel.onFolderPicked(uri)
            } else {
                viewModel.onVideoPicked(uri)
            }
        }
    }

    private val pickFolderTree = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.onFolderPicked(uri)
        }
    }

    private val pickTvSubtitle = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let(viewModel::onSubtitlePicked)
        }
    }

    private val pickCloudVideo = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            CloudVideoPickerActivity.parsePickResult(result.data)?.let {
                viewModel.onCloudVideoPicked(it.file, it.subtitle)
            }
        }
    }

    private val pickCloudSubtitle = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            CloudVideoPickerActivity.parseResult(result.data)?.let(viewModel::onCloudSubtitlePicked)
        }
    }

    private val pickCloudFolder = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            CloudVideoPickerActivity.parseFolderResult(result.data)?.let {
                viewModel.onCloudFolderPicked(it)
            }
        }
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (viewModel.state.value.loading != null) {
                MaterialAlertDialogBuilder(this@VideoImportActivity)
                    .setTitle(R.string.video_import_leave_title)
                    .setMessage(R.string.video_import_leave_message)
                    .setPositiveButton(R.string.video_import_leave_confirm) { _, _ -> finish() }
                    .setNegativeButton(R.string.video_import_leave_cancel, null)
                    .show()
            } else {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityVideoImportBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.videoImportArt.clipToOutline = true
        if (isTv) setupTvMode()

        ViewCompat.setOnApplyWindowInsetsListener(binding.videoImportAppBar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.updatePadding(top = bars.top)
            insets
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        binding.videoImportToolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        binding.videoImportPickVideo.setOnClickListener { launchVideoPicker() }
        binding.videoImportPickFolder.setOnClickListener { launchFolderPicker() }
        binding.videoImportPickCloudFolder.setOnClickListener { launchCloudFolderPicker() }
        binding.videoImportPickAgain.setOnClickListener { launchVideoPicker() }
        binding.videoImportPickCloudVideo.setOnClickListener { launchCloudVideoPicker() }
        binding.videoImportPickSubtitle.setOnClickListener { launchSubtitlePicker() }
        binding.videoImportPickCloudSubtitle.setOnClickListener { launchCloudSubtitlePicker() }
        binding.videoImportSkipSubtitle.setOnClickListener { viewModel.importWithoutSubtitle() }
        binding.videoImportErrorRetry.setOnClickListener {
            val target = viewModel.state.value.retryTarget
            viewModel.clearError()
            when (target) {
                ImportRetryTarget.VIDEO -> launchVideoPicker()
                ImportRetryTarget.SUBTITLE -> launchSubtitlePicker()
                ImportRetryTarget.CLOUD_VIDEO -> launchCloudVideoPicker()
                ImportRetryTarget.CLOUD_SUBTITLE -> launchCloudSubtitlePicker()
                ImportRetryTarget.FOLDER -> launchFolderPicker()
                ImportRetryTarget.CLOUD_FOLDER -> launchCloudFolderPicker()
                ImportRetryTarget.NONE -> Unit
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }

        // 电视端直达文件夹选择：入口页（看动画空态/家长设置）已经让家长选好来源，
        // 这里直接弹出对应的文件夹浏览器，不再停在逐个视频的导入页。
        if (isTv) {
            when (intent.getStringExtra(EXTRA_TV_FOLDER_SOURCE)) {
                TV_FOLDER_SOURCE_LOCAL -> launchFolderPicker()
                TV_FOLDER_SOURCE_CLOUD -> launchCloudFolderPicker()
            }
        }
    }

    private fun launchVideoPicker() {
        if (isTv) {
            pickTvVideo.launch(TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.VIDEO))
            return
        }
        try {
            pickVideo.launch(arrayOf("video/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, R.string.video_error_generic, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchFolderPicker() {
        if (isTv) {
            pickTvVideo.launch(TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.VIDEO))
            return
        }
        try {
            pickFolderTree.launch(null)
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(
                this,
                R.string.video_error_generic,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun launchSubtitlePicker() {
        if (isTv) {
            pickTvSubtitle.launch(TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.SUBTITLE))
            return
        }
        try {
            pickSubtitle.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, R.string.video_error_generic, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchCloudVideoPicker() {
        pickCloudVideo.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.VIDEO))
    }

    private fun launchCloudFolderPicker() {
        pickCloudFolder.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.FOLDER))
    }

    private fun launchCloudSubtitlePicker() {
        pickCloudSubtitle.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.SUBTITLE))
    }

    private fun setupTvMode() {
        findViewById<View?>(R.id.video_import_tv_back)?.let { back ->
            back.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            TvFocusStyler.install(back, 1.08f)
        }
        listOf<View>(
            binding.videoImportPickVideo,
            binding.videoImportPickFolder,
            binding.videoImportPickCloudFolder,
            binding.videoImportPickCloudVideo,
            binding.videoImportPickSubtitle,
            binding.videoImportPickCloudSubtitle,
            binding.videoImportSkipSubtitle,
            binding.videoImportPickAgain,
            binding.videoImportErrorRetry
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private fun applyTvFocus(state: VideoImportUiState) {
        if (!isTv) return
        val key = when {
            state.loading != null -> "loading"
            state.error != null -> "error:${state.retryTarget}"
            state.video != null -> "selected"
            else -> "choose"
        }
        if (key == lastTvFocusKey) return
        lastTvFocusKey = key
        binding.root.post {
            if (isFinishing || isDestroyed) return@post
            val target: View = when {
                state.loading != null -> return@post
                state.error != null -> binding.videoImportErrorRetry
                state.video != null -> binding.videoImportPickCloudSubtitle
                else -> binding.videoImportPickFolder
            }
            if (target.isShown && !target.hasFocus()) {
                if (!target.requestFocus()) target.requestFocusFromTouch()
            }
        }
    }

    private fun render(state: VideoImportUiState) {
        binding.videoImportChooseCard.isVisible =
            state.video == null && state.loading == null &&
                state.importedFolderName == null &&
                (!isTv || state.error == null)
        binding.videoImportSelectedGroup.isVisible =
            state.video != null && state.loading == null && state.importedLessonId == null
        binding.videoImportLoadingGroup.isVisible = state.loading != null

        state.folderProgress?.let { progress ->
            binding.videoImportLoadingText.text = getString(
                R.string.video_import_folder_progress,
                progress.folderName,
                progress.done,
                progress.total
            )
        } ?: state.loading?.let { loading ->
            binding.videoImportLoadingText.setText(
                when (loading) {
                    ImportLoading.READING_VIDEO -> R.string.video_import_reading_video
                    ImportLoading.PARSING_SUBTITLE -> R.string.video_import_parsing
                    ImportLoading.IMPORTING -> R.string.video_import_importing
                    ImportLoading.IMPORTING_FOLDER -> R.string.video_import_loading
                }
            )
        }

        state.error?.let { error ->
            binding.videoImportErrorCard.isVisible = true
            binding.videoImportErrorMessage.text = error
            binding.videoImportErrorTitle.setText(
                if (state.video == null) R.string.video_import_something_wrong
                else R.string.video_import_failed_title
            )
        } ?: run {
            binding.videoImportErrorCard.isVisible = false
        }

        binding.videoImportCloudBadge.isVisible = state.video?.sourceType == LessonSource.BAIDU
        binding.videoImportSubtitleMatched.isVisible = !state.matchedSubtitleName.isNullOrBlank()
        state.matchedSubtitleName?.takeIf { it.isNotBlank() }?.let { name ->
            binding.videoImportSubtitleMatched.text =
                getString(R.string.video_import_subtitle_auto_matched, name)
        }
        state.video?.let { video ->
            binding.videoImportVideoTitle.text = video.title
            binding.videoImportVideoMeta.text = if (video.durationMs > 0) {
                getString(
                    R.string.video_import_duration_format,
                    LearningFormat.duration(video.durationMs)
                )
            } else {
                getString(R.string.video_import_duration_unknown)
            }
            if (video.thumbnailPath != null) {
                binding.videoImportThumbnail.load(File(video.thumbnailPath)) {
                    crossfade(true)
                    fallback(R.drawable.scene_sunrise)
                    error(R.drawable.scene_sunrise)
                }
            } else {
                binding.videoImportThumbnail.load(R.drawable.scene_sunrise)
            }
        }

        val importedFolderName = state.importedFolderName
        if (importedFolderName != null && !navigated) {
            navigated = true
            val message = if (state.importedFolderSkipped > 0) {
                getString(
                    R.string.video_import_folder_done_skipped,
                    importedFolderName,
                    state.importedFolderCount,
                    state.importedFolderMatchedSubtitles,
                    state.importedFolderSkipped
                )
            } else {
                getString(
                    R.string.video_import_folder_done,
                    importedFolderName,
                    state.importedFolderCount,
                    state.importedFolderMatchedSubtitles
                )
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            startActivity(
                Intent(this, VideoLibraryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
            return
        }

        val createdId = state.importedLessonId
        if (createdId != null && !navigated) {
            navigated = true
            viewModel.consumeImportedLesson()
            if (state.importedLessonLocked) {
                Toast.makeText(this, R.string.video_import_saved_locked, Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(this, VideoLibraryActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            } else {
                startActivity(
                    Intent(this, VideoLessonActivity::class.java)
                        .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, createdId)
                )
            }
            finish()
            return
        }
        applyTvFocus(state)
    }

    companion object {
        const val EXTRA_TV_FOLDER_SOURCE = "tv_folder_source"
        const val TV_FOLDER_SOURCE_LOCAL = "local"
        const val TV_FOLDER_SOURCE_CLOUD = "cloud"

        fun tvFolderIntent(context: android.content.Context, source: String): Intent =
            Intent(context, VideoImportActivity::class.java)
                .putExtra(EXTRA_TV_FOLDER_SOURCE, source)
    }
}
