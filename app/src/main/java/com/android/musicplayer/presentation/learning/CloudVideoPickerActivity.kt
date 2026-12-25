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
import com.android.musicplayer.presentation.tv.TvCloudBindActivity
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.android.musicplayer.utils.message
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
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
    private var pickJob: Job? = null
    private val isTv: Boolean get() = TvMode.isTelevision(this)
    private var lastTvListKey: Any? = null
    private var tvFocusPending = false
    private var tvFocusAttempts = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityCloudVideoPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val mode = parseMode(intent)
        val toolbar = binding.cloudPickerToolbar
        toolbar.title = getString(
            when (mode) {
                CloudPickMode.VIDEO -> R.string.cloud_picker_title_video
                CloudPickMode.SUBTITLE -> R.string.cloud_picker_title_subtitle
                CloudPickMode.FOLDER -> R.string.cloud_picker_title_folder
                CloudPickMode.AUDIO -> R.string.cloud_picker_title_audio
            }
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
        binding.cloudPickerPickFolder.setOnClickListener { returnCurrentFolder() }
        if (isTv) setupTvControls()

        adapter = CloudPickerAdapter(object : CloudPickerAdapter.Listener {
            override fun onFolderClick(row: CloudPickerRow.Folder) {
                viewModel.openFolder(row.folder)
            }

            override fun onFileClick(row: CloudPickerRow.File) {
                when (viewModel.state.value.mode) {
                    CloudPickMode.VIDEO -> {
                        // Return immediately with the selected address; only reuse a subtitle
                        // that is already visible on the panel, without extra network requests.
                        returnFile(row.file, viewModel.findLoadedMatchingSubtitle(row.file))
                    }
                    CloudPickMode.SUBTITLE -> returnFile(row.file)
                    // Folder modes only pick folders; file rows are informative.
                    CloudPickMode.FOLDER,
                    CloudPickMode.AUDIO -> Unit
                }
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

    override fun onDestroy() {
        tvFocusPending = false
        pickJob = null
        super.onDestroy()
    }

    private fun setupTvControls() {
        findViewById<android.view.View?>(R.id.cloud_picker_tv_back)?.let { back ->
            back.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
            TvFocusStyler.install(back, 1.08f)
        }
        TvFocusStyler.install(binding.cloudPickerUp, 1.08f)
        TvFocusStyler.install(
            binding.cloudPickerPickFolder,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.cloudPickerConnect,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.cloudPickerEmpty.emptyStateAction,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private fun render(state: CloudPickerUiState) {
        binding.cloudPickerConnectedGroup.isVisible = state.connected
        binding.cloudPickerDisconnectedGroup.isVisible = !state.connected
        if (!state.connected) {
            lastTvListKey = null
            tvFocusPending = false
            if (isTv) {
                binding.cloudPickerConnect.post {
                    if (!isFinishing && !isDestroyed &&
                        binding.cloudPickerConnect.isShown &&
                        !binding.cloudPickerConnect.hasFocus()
                    ) {
                        binding.cloudPickerConnect.requestFocus()
                    }
                }
            }
            return
        }

        binding.cloudPickerUp.isVisible = state.canGoUp
        binding.cloudPickerUp.isEnabled = state.canGoUp
        val pickFolderVisible = state.connected && !state.rootMode && !state.path.isNullOrBlank()
        binding.cloudPickerPickFolder.isVisible = pickFolderVisible
        binding.cloudPickerPickFolder.text = getString(
            when (state.mode) {
                CloudPickMode.AUDIO -> R.string.cloud_picker_pick_folder_audio
                else -> R.string.cloud_picker_pick_folder
            }
        )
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
        if (isTv) {
            if (showLoading || state.items.isEmpty()) {
                lastTvListKey = null
            } else if (showList) {
                val listKey = (state.path ?: "") to state.items.map { it.key }
                if (listKey != lastTvListKey) {
                    lastTvListKey = listKey
                    binding.cloudPickerList.scrollToPosition(0)
                    requestTvListFocus()
                }
            }
        }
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
                    if (state.mode == CloudPickMode.SUBTITLE) {
                        R.string.cloud_picker_empty_subtitle_title
                    } else {
                        R.string.cloud_picker_empty_video_title
                    }
                )
                empty.emptyStateDesc.setText(
                    if (state.mode == CloudPickMode.SUBTITLE) {
                        R.string.cloud_picker_empty_subtitle_body
                    } else {
                        R.string.cloud_picker_empty_video_body
                    }
                )
                empty.emptyStateAction.setOnClickListener(null)
            }
            if (isTv) focusTvEmptyAction()
        }
    }

    private fun requestTvListFocus() {
        tvFocusPending = true
        tvFocusAttempts = 0
        binding.cloudPickerList.post { focusTvFirstRow() }
    }

    private fun focusTvFirstRow() {
        if (!isTv || !tvFocusPending || isFinishing || isDestroyed) return
        val layoutManager = binding.cloudPickerList.layoutManager as? LinearLayoutManager ?: return
        val first = layoutManager.findViewByPosition(0)
        if (first != null && first.isFocusable && first.isShown) {
            first.requestFocus()
            if (first.hasFocus()) {
                tvFocusPending = false
                return
            }
        }
        if (++tvFocusAttempts < 20) {
            binding.cloudPickerList.postDelayed({ focusTvFirstRow() }, 100L)
        } else {
            tvFocusPending = false
        }
    }

    private fun focusTvEmptyAction() {
        tvFocusPending = false
        val empty = binding.cloudPickerEmpty
        val target = when {
            empty.emptyStateAction.isVisible -> empty.emptyStateAction
            binding.cloudPickerUp.isVisible -> binding.cloudPickerUp
            else -> findViewById<android.view.View?>(R.id.cloud_picker_tv_back)
        } ?: return
        target.post {
            if (!isFinishing && !isDestroyed && target.isShown && !target.hasFocus()) {
                target.requestFocus()
            }
        }
    }

    private fun returnFile(file: CloudFile, subtitle: CloudFile? = null) {
        val data = Intent().apply {
            putFileExtras("", file)
            subtitle?.let { putFileExtras(EXTRA_SUBTITLE_PREFIX, it) }
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun returnCurrentFolder() {
        val folder = viewModel.currentFolder() ?: return
        val data = Intent().apply {
            putExtra(EXTRA_FOLDER_PATH, folder.path)
            putExtra(EXTRA_FOLDER_NAME, folder.name)
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun Intent.putFileExtras(prefix: String, file: CloudFile) {
        putExtra(prefix + EXTRA_FS_ID, file.fsId)
        putExtra(prefix + EXTRA_FILE_NAME, file.fileName)
        putExtra(prefix + EXTRA_PATH, file.path)
        putExtra(prefix + EXTRA_SIZE_BYTES, file.sizeBytes)
        putExtra(prefix + EXTRA_CATEGORY, file.category)
        putExtra(prefix + EXTRA_MODIFIED_AT, file.modifiedAtSeconds)
    }

    private fun openCloudTab() {
        if (isTv) {
            startActivity(Intent(this, TvCloudBindActivity::class.java))
            finish()
            return
        }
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
        private const val EXTRA_SUBTITLE_PREFIX = "cloud_subtitle_"
        private const val EXTRA_FOLDER_PATH = "cloud_folder_path"
        private const val EXTRA_FOLDER_NAME = "cloud_folder_name"

        fun intentFor(context: Context, mode: CloudPickMode): Intent =
            Intent(context, CloudVideoPickerActivity::class.java).putExtra(EXTRA_MODE, mode.name)

        /** Folder result of a FOLDER / AUDIO mode pick. */
        fun parseFolderResult(data: Intent?): CloudFolderPick? {
            if (data == null) return null
            val path = data.getStringExtra(EXTRA_FOLDER_PATH).orEmpty()
            if (path.isBlank()) return null
            val name = data.getStringExtra(EXTRA_FOLDER_NAME).orEmpty()
                .ifBlank { path.trimEnd('/').substringAfterLast('/') }
            return CloudFolderPick(path = path, name = name)
        }

        fun parseResult(data: Intent?): CloudFile? = parsePickResult(data)?.file

        /** Video result may include a same-name subtitle found automatically. */
        fun parsePickResult(data: Intent?): CloudVideoPickResult? {
            val file = parseFile(data, "") ?: return null
            return CloudVideoPickResult(
                file = file,
                subtitle = parseFile(data, EXTRA_SUBTITLE_PREFIX)
            )
        }

        private fun parseFile(data: Intent?, prefix: String): CloudFile? {
            if (data == null) return null
            val fsId = data.getLongExtra(prefix + EXTRA_FS_ID, 0L)
            val fileName = data.getStringExtra(prefix + EXTRA_FILE_NAME).orEmpty()
            val path = data.getStringExtra(prefix + EXTRA_PATH).orEmpty()
            if (fsId <= 0L || fileName.isBlank() || path.isBlank()) return null
            return CloudFile(
                fsId = fsId,
                fileName = fileName,
                path = path,
                sizeBytes = data.getLongExtra(prefix + EXTRA_SIZE_BYTES, 0L).coerceAtLeast(0L),
                category = data.getIntExtra(prefix + EXTRA_CATEGORY, 0),
                modifiedAtSeconds = data.getLongExtra(prefix + EXTRA_MODIFIED_AT, 0L)
            )
        }

        private fun parseMode(intent: Intent?): CloudPickMode {
            val raw = intent?.getStringExtra(EXTRA_MODE)
            return runCatching { CloudPickMode.valueOf(raw.orEmpty()) }.getOrDefault(CloudPickMode.VIDEO)
        }
    }
}

data class CloudVideoPickResult(
    val file: CloudFile,
    val subtitle: CloudFile? = null
)
