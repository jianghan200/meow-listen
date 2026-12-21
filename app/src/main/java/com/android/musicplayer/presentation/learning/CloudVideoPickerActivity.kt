package com.android.musicplayer.presentation.learning

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudFile
import com.android.musicplayer.databinding.ActivityCloudVideoPickerBinding
import com.android.musicplayer.presentation.main.MainActivity
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.message
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

/**
 * Picks one video or subtitle from the already-authorized Baidu Netdisk scope.
 *
 * The result is a lightweight CloudFile description; the caller imports it and
 * playback resolves a fresh dlink later through CloudPlaybackDataSourceFactory.
 */
class CloudVideoPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCloudVideoPickerBinding
    private val viewModel: CloudVideoPickerViewModel by viewModel()
    private lateinit var adapter: CloudPickerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityCloudVideoPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val mode = parseMode(intent)
        val toolbar = binding.cloudPickerToolbar
        toolbar.title = getString(
            if (mode == CloudPickMode.VIDEO) R.string.cloud_picker_title_video
            else R.string.cloud_picker_title_subtitle
        )
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.cloudPickerAppBar.updatePadding(top = bars.top)
            binding.cloudPickerContent.updatePadding(bottom = bars.bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!viewModel.goUp()) finish()
            }
        })

        binding.cloudPickerConnect.setOnClickListener { openCloudTab() }
        binding.cloudPickerUp.setOnClickListener {
            if (!viewModel.goUp()) finish()
        }

        adapter = CloudPickerAdapter(object : CloudPickerAdapter.Listener {
            override fun onFolderClick(row: CloudPickerRow.Folder) {
                viewModel.openFolder(row.folder)
            }

            override fun onFileClick(row: CloudPickerRow.File) {
                returnFile(row.file)
            }
        })
        binding.cloudPickerList.layoutManager = LinearLayoutManager(this)
        binding.cloudPickerList.adapter = adapter
        binding.cloudPickerList.itemAnimator = null
        binding.cloudPickerList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = recyclerView.adapter?.itemCount ?: 0
                if (total > 0 && layoutManager.findLastVisibleItemPosition() >= total - 3) {
                    viewModel.loadMore()
                }
            }
        })

        viewModel.start(mode)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { reason ->
                    Snackbar.make(binding.root, reason.message(this@CloudVideoPickerActivity), Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun render(state: CloudPickerUiState) {
        binding.cloudPickerConnectedGroup.isVisible = state.connected
        binding.cloudPickerDisconnectedGroup.isVisible = !state.connected
        if (!state.connected) return

        binding.cloudPickerUp.isVisible = state.canGoUp
        binding.cloudPickerUp.isEnabled = state.canGoUp
        binding.cloudPickerPath.text = when {
            state.rootMode -> getString(R.string.cloud_root_authorized)
            state.path == "/" -> getString(R.string.cloud_root_my_netdisk)
            else -> state.path.orEmpty()
        }
        adapter.submitList(state.items)

        val showLoading = state.loading
        val showList = !state.loading && state.items.isNotEmpty()
        val showEmpty = !state.loading && state.items.isEmpty()
        binding.cloudPickerLoading.isVisible = showLoading
        binding.cloudPickerList.isVisible = showList
        val empty = binding.cloudPickerEmpty
        empty.root.isVisible = showEmpty
        if (showEmpty) {
            empty.emptyStateIcon.setImageResource(R.drawable.ic_nav_cloud)
            empty.emptyStateAction.isVisible = false
            val error = state.error
            if (error != null) {
                empty.emptyStateTitle.setText(R.string.cloud_picker_error_title)
                empty.emptyStateDesc.text = error.message(this)
                empty.emptyStateAction.isVisible = true
                empty.emptyStateAction.setText(R.string.cloud_picker_retry)
                empty.emptyStateAction.setOnClickListener { viewModel.refresh() }
            } else if (state.rootMode && state.roots.isEmpty()) {
                empty.emptyStateTitle.setText(R.string.cloud_picker_no_folders_title)
                empty.emptyStateDesc.setText(R.string.cloud_picker_no_folders_body)
                empty.emptyStateAction.isVisible = true
                empty.emptyStateAction.setText(R.string.cloud_picker_go_cloud)
                empty.emptyStateAction.setOnClickListener { openCloudTab() }
            } else {
                empty.emptyStateTitle.setText(
                    if (state.mode == CloudPickMode.VIDEO) R.string.cloud_picker_empty_video_title
                    else R.string.cloud_picker_empty_subtitle_title
                )
                empty.emptyStateDesc.setText(
                    if (state.mode == CloudPickMode.VIDEO) R.string.cloud_picker_empty_video_body
                    else R.string.cloud_picker_empty_subtitle_body
                )
                empty.emptyStateAction.setOnClickListener(null)
            }
        }
    }

    private fun returnFile(file: CloudFile) {
        val data = Intent().apply {
            putExtra(EXTRA_FS_ID, file.fsId)
            putExtra(EXTRA_FILE_NAME, file.fileName)
            putExtra(EXTRA_PATH, file.path)
            putExtra(EXTRA_SIZE_BYTES, file.sizeBytes)
            putExtra(EXTRA_CATEGORY, file.category)
            putExtra(EXTRA_MODIFIED_AT, file.modifiedAtSeconds)
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun openCloudTab() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_CLOUD, true)
            }
        )
        finish()
    }

    companion object {
        private const val EXTRA_MODE = "cloud_pick_mode"
        private const val EXTRA_FS_ID = "cloud_file_fs_id"
        private const val EXTRA_FILE_NAME = "cloud_file_name"
        private const val EXTRA_PATH = "cloud_file_path"
        private const val EXTRA_SIZE_BYTES = "cloud_file_size"
        private const val EXTRA_CATEGORY = "cloud_file_category"
        private const val EXTRA_MODIFIED_AT = "cloud_file_modified_at"

        fun intentFor(context: Context, mode: CloudPickMode): Intent =
            Intent(context, CloudVideoPickerActivity::class.java).putExtra(EXTRA_MODE, mode.name)

        fun parseResult(data: Intent?): CloudFile? {
            if (data == null) return null
            val fsId = data.getLongExtra(EXTRA_FS_ID, 0L)
            val fileName = data.getStringExtra(EXTRA_FILE_NAME).orEmpty()
            val path = data.getStringExtra(EXTRA_PATH).orEmpty()
            if (fsId <= 0L || fileName.isBlank() || path.isBlank()) return null
            return CloudFile(
                fsId = fsId,
                fileName = fileName,
                path = path,
                sizeBytes = data.getLongExtra(EXTRA_SIZE_BYTES, 0L).coerceAtLeast(0L),
                category = data.getIntExtra(EXTRA_CATEGORY, 0),
                modifiedAtSeconds = data.getLongExtra(EXTRA_MODIFIED_AT, 0L)
            )
        }

        private fun parseMode(intent: Intent?): CloudPickMode {
            val raw = intent?.getStringExtra(EXTRA_MODE)
            return runCatching { CloudPickMode.valueOf(raw.orEmpty()) }.getOrDefault(CloudPickMode.VIDEO)
        }
    }
}
