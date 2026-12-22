package com.android.musicplayer.presentation.learning

import android.app.Activity
import android.content.Intent
import android.os.Bundle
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
import com.android.musicplayer.utils.ThemeManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class VideoImportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoImportBinding
    private val viewModel: VideoImportViewModel by viewModel()
    private var navigated = false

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
        super.onCreate(savedInstanceState)
        binding = ActivityVideoImportBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.videoImportArt.clipToOutline = true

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
                ImportRetryTarget.NONE -> Unit
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    private fun launchVideoPicker() {
        pickVideo.launch(arrayOf("video/*"))
    }

    private fun launchSubtitlePicker() {
        pickSubtitle.launch(arrayOf("*/*"))
    }

    private fun launchCloudVideoPicker() {
        pickCloudVideo.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.VIDEO))
    }

    private fun launchCloudSubtitlePicker() {
        pickCloudSubtitle.launch(CloudVideoPickerActivity.intentFor(this, CloudPickMode.SUBTITLE))
    }

    private fun render(state: VideoImportUiState) {
        binding.videoImportChooseCard.isVisible = state.video == null && state.loading == null
        binding.videoImportSelectedGroup.isVisible =
            state.video != null && state.loading == null && state.importedLessonId == null
        binding.videoImportLoadingGroup.isVisible = state.loading != null

        state.loading?.let { loading ->
            binding.videoImportLoadingText.setText(
                when (loading) {
                    ImportLoading.READING_VIDEO -> R.string.video_import_reading_video
                    ImportLoading.PARSING_SUBTITLE -> R.string.video_import_parsing
                    ImportLoading.IMPORTING -> R.string.video_import_importing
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

        val createdId = state.importedLessonId
        if (createdId != null && !navigated) {
            navigated = true
            viewModel.consumeImportedLesson()
            startActivity(
                Intent(this, VideoLessonActivity::class.java)
                    .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, createdId)
            )
            finish()
        }
    }

}
