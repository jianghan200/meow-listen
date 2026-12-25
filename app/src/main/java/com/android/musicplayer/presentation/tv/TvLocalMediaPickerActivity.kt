package com.android.musicplayer.presentation.tv

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ActivityTvLocalPickerBinding
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 电视端内置的本地/外接存储媒体选择器。
 *
 * 多数 Android TV 固件没有 DocumentsUI，直接调用 ACTION_OPEN_DOCUMENT 会抛
 * ActivityNotFoundException 并闪退回桌面；同时外接硬盘也没有 SAF 入口。
 * 这里直接按目录浏览已挂载的存储卷（/storage/<卷ID> 与电视内部存储），
 * 供遥控器选择本机动画和 SRT/VTT 字幕。
 */
class TvLocalMediaPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTvLocalPickerBinding
    private lateinit var adapter: TvLocalPickerAdapter
    private val mode: TvMediaPickMode by lazy {
        runCatching {
            TvMediaPickMode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty())
        }.getOrDefault(TvMediaPickMode.VIDEO)
    }

    private var currentRoot: File? = null
    private var currentDir: File? = null
    private var loadGeneration = 0
    private var tvFocusPending = false
    private var tvFocusAttempts = 0
    private var emptyAction: () -> Unit = { loadCurrent() }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadCurrent() else showPermissionEmpty()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityTvLocalPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvLocalPickerToolbar.title = getString(
            when (mode) {
                TvMediaPickMode.VIDEO -> R.string.tv_local_picker_title_video
                TvMediaPickMode.SUBTITLE -> R.string.tv_local_picker_title_subtitle
                TvMediaPickMode.AUDIO -> R.string.tv_local_picker_title_audio
            }
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!goUp()) finish()
            }
        })
        binding.tvLocalPickerToolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        binding.tvLocalPickerBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.tvLocalPickerUp.setOnClickListener { goUp() }
        binding.tvLocalPickerRetry.setOnClickListener { emptyAction() }
        TvFocusStyler.install(binding.tvLocalPickerBack, 1.08f)
        TvFocusStyler.install(binding.tvLocalPickerUp, 1.08f)
        TvFocusStyler.install(binding.tvLocalPickerRetry, TvFocusStyler.BUTTON_FOCUS_SCALE)
        TvFocusStyler.install(binding.tvLocalPickerPickFolder, TvFocusStyler.BUTTON_FOCUS_SCALE)
        binding.tvLocalPickerPickFolder.setOnClickListener { returnCurrentFolder() }

        adapter = TvLocalPickerAdapter(::onEntryClicked)
        binding.tvLocalPickerList.layoutManager = LinearLayoutManager(this)
        binding.tvLocalPickerList.adapter = adapter
        binding.tvLocalPickerList.itemAnimator = null

        ensurePermissionAndLoad()
    }

    private fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            if (mode == TvMediaPickMode.AUDIO) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun ensurePermissionAndLoad() {
        val permission = requiredPermission()
        if (ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            loadCurrent()
        } else {
            showLoading()
            permissionLauncher.launch(permission)
        }
    }

    private fun goUp(): Boolean {
        val dir = currentDir ?: return false
        val root = currentRoot
        if (root != null && dir.absolutePath == root.absolutePath) {
            currentDir = null
            currentRoot = null
            loadCurrent()
            return true
        }
        val parent = dir.parentFile
        if (parent == null || (root != null && !parent.absolutePath.startsWith(root.absolutePath))) {
            currentDir = null
            currentRoot = null
        } else {
            currentDir = parent
        }
        loadCurrent()
        return true
    }

    private fun onEntryClicked(entry: TvLocalEntry) {
        val target = File(entry.path)
        if (entry.isDirectory) {
            if (entry.isRoot) {
                currentRoot = target
                currentDir = target
            } else {
                currentDir = target
            }
            loadCurrent()
            return
        }
        if (!target.exists() || !target.canRead()) {
            Toast.makeText(this, R.string.tv_local_picker_file_unreadable, Toast.LENGTH_SHORT).show()
            return
        }
        setResult(
            RESULT_OK,
            Intent().setData(Uri.fromFile(target))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
        finish()
    }

    private fun returnCurrentFolder() {
        val dir = currentDir ?: return
        setResult(
            RESULT_OK,
            Intent()
                .setData(Uri.fromFile(dir))
                .putExtra(EXTRA_PICK_FOLDER, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
        finish()
    }

    private fun showLoading() {
        tvFocusPending = false
        binding.tvLocalPickerLoading.isVisible = true
        binding.tvLocalPickerList.isVisible = false
        binding.tvLocalPickerEmpty.isVisible = false
        binding.tvLocalPickerFolderRow.isVisible = false
    }

    private fun loadCurrent() {
        val generation = ++loadGeneration
        showLoading()
        val dir = currentDir
        val root = currentRoot
        val pickMode = mode
        binding.tvLocalPickerUp.isVisible = dir != null
        binding.tvLocalPickerPath.text = if (dir == null) {
            getString(R.string.tv_local_picker_roots)
        } else {
            buildPathLabel(dir, root)
        }
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) {
                if (dir == null) {
                    ScanResult(entries = emptyList(), roots = scanStorageRoots())
                } else {
                    ScanResult(entries = scanDirectory(dir, pickMode), roots = emptyList())
                }
            }
            if (generation != loadGeneration || isFinishing || isDestroyed) return@launch
            binding.tvLocalPickerLoading.isVisible = false
            if (dir == null) {
                val rootEntries = data.roots.map { file ->
                    val isInternal =
                        file.absolutePath == Environment.getExternalStorageDirectory().absolutePath
                    TvLocalEntry(
                        name = if (isInternal) {
                            getString(R.string.tv_local_picker_internal_storage)
                        } else {
                            getString(R.string.tv_local_picker_external_storage, file.name)
                        },
                        path = file.absolutePath,
                        isDirectory = true,
                        isRoot = true,
                        subtitle = if (isInternal) {
                            getString(R.string.tv_local_picker_internal_desc)
                        } else {
                            getString(R.string.tv_local_picker_external_desc)
                        }
                    )
                }
                showEntries(rootEntries, isRootLevel = true)
            } else {
                showEntries(data.entries, isRootLevel = false)
            }
        }
    }

    private fun showEntries(entries: List<TvLocalEntry>, isRootLevel: Boolean) {
        val empty = entries.isEmpty()
        binding.tvLocalPickerList.isVisible = !empty
        binding.tvLocalPickerEmpty.isVisible = empty
        val dir = currentDir
        val root = currentRoot
        binding.tvLocalPickerFolderRow.isVisible =
            mode != TvMediaPickMode.SUBTITLE &&
                !isRootLevel &&
                !empty &&
                dir != null &&
                dir.absolutePath != root?.absolutePath
        if (empty) {
            adapter.submitList(entries)
            tvFocusPending = false
            if (isRootLevel) {
                showEmpty(
                    title = getString(R.string.tv_local_picker_empty_roots),
                    desc = "",
                    button = getString(R.string.tv_local_picker_rescan),
                    action = { loadCurrent() }
                )
            } else if (mode == TvMediaPickMode.VIDEO) {
                showEmpty(
                    title = getString(R.string.tv_local_picker_empty_video_title),
                    desc = getString(R.string.tv_local_picker_empty_video_desc),
                    button = getString(R.string.tv_local_picker_rescan),
                    action = { loadCurrent() }
                )
            } else if (mode == TvMediaPickMode.AUDIO) {
                showEmpty(
                    title = getString(R.string.tv_local_picker_empty_audio_title),
                    desc = getString(R.string.tv_local_picker_empty_audio_desc),
                    button = getString(R.string.tv_local_picker_rescan),
                    action = { loadCurrent() }
                )
            } else {
                showEmpty(
                    title = getString(R.string.tv_local_picker_empty_subtitle_title),
                    desc = getString(R.string.tv_local_picker_empty_subtitle_desc),
                    button = getString(R.string.tv_local_picker_rescan),
                    action = { loadCurrent() }
                )
            }
            return
        }
        tvFocusPending = false
        // 必须等 ListAdapter 真正应用完新列表再聚焦，否则会聚焦到即将被
        // 复用的旧目录行，随后旧行移除导致焦点掉回顶部返回键。
        adapter.submitList(entries) {
            if (isFinishing || isDestroyed) return@submitList
            binding.tvLocalPickerList.scrollToPosition(0)
            tvFocusPending = true
            tvFocusAttempts = 0
            binding.tvLocalPickerList.post { focusFirstEntry() }
        }
    }

    private fun showPermissionEmpty() {
        tvFocusPending = false
        binding.tvLocalPickerLoading.isVisible = false
        binding.tvLocalPickerList.isVisible = false
        binding.tvLocalPickerEmpty.isVisible = true
        showEmpty(
            title = getString(R.string.tv_local_picker_permission_title),
            desc = getString(R.string.tv_local_picker_permission_desc),
            button = getString(R.string.tv_local_picker_grant),
            action = { ensurePermissionAndLoad() }
        )
    }

    private fun showEmpty(title: String, desc: String, button: String, action: () -> Unit) {
        emptyAction = action
        binding.tvLocalPickerEmptyTitle.text = title
        binding.tvLocalPickerEmptyDesc.isVisible = desc.isNotBlank()
        binding.tvLocalPickerEmptyDesc.text = desc
        binding.tvLocalPickerRetry.text = button
        binding.tvLocalPickerRetry.post {
            if (!isFinishing && !isDestroyed && binding.tvLocalPickerRetry.isShown) {
                if (!binding.tvLocalPickerRetry.requestFocus()) {
                    binding.tvLocalPickerRetry.requestFocusFromTouch()
                }
            }
        }
    }

    private fun focusFirstEntry() {
        if (!tvFocusPending || isFinishing || isDestroyed) return
        val layoutManager = binding.tvLocalPickerList.layoutManager as? LinearLayoutManager ?: return
        val holder = binding.tvLocalPickerList.findViewHolderForAdapterPosition(0)
        val target = holder?.itemView ?: layoutManager.findViewByPosition(0)
            ?: binding.tvLocalPickerList.getChildAt(0)
        if (target != null && target.isShown) {
            if (!target.requestFocus()) target.requestFocusFromTouch()
            if (target.hasFocus()) {
                tvFocusPending = false
                return
            }
        }
        if (++tvFocusAttempts < 20) {
            binding.tvLocalPickerList.postDelayed({ focusFirstEntry() }, 80L)
        } else {
            tvFocusPending = false
        }
    }

    private fun scanStorageRoots(): List<File> {
        val roots = mutableListOf<File>()
        val seen = mutableSetOf<String>()
        fun add(file: File) {
            if (!file.exists() || !file.isDirectory || !file.canRead()) return
            val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (seen.add(key)) roots += file
        }
        val storage = File("/storage")
        storage.listFiles()
            ?.filter {
                it.isDirectory && it.name != "emulated" && it.name != "self" &&
                    it.name != "sdcard" && it.canRead()
            }
            ?.sortedBy { it.name }
            ?.forEach { add(it) }
        // /storage 本身对普通应用通常没有读权限，用系统给每个外部卷分配的
        // 应用专属目录反推卷根目录，可以稳定拿到外接硬盘/U 盘。
        runCatching {
            getExternalFilesDirs(null)
        }.getOrNull()
            ?.filterNotNull()
            ?.forEach { appDir ->
                var current: File? = appDir
                var top: File? = null
                while (current != null && current.absolutePath.startsWith("/storage/")) {
                    top = current
                    current = current.parentFile
                }
                top?.let(::add)
            }
        add(Environment.getExternalStorageDirectory())
        // 部分电视会把 U 盘挂在 /mnt/usb/<volume>。
        File("/mnt/usb").listFiles()
            ?.filter { it.isDirectory && it.canRead() }
            ?.sortedBy { it.name }
            ?.forEach { add(it) }
        return roots.sortedBy { it.absolutePath }
    }

    private fun scanDirectory(dir: File, pickMode: TvMediaPickMode): List<TvLocalEntry> {
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        val allowedExt = when (pickMode) {
            TvMediaPickMode.VIDEO -> VIDEO_EXTENSIONS
            TvMediaPickMode.SUBTITLE -> SUBTITLE_EXTENSIONS
            TvMediaPickMode.AUDIO -> AUDIO_EXTENSIONS
        }
        return files.asSequence()
            .filter { !isIgnoredName(it.name) }
            .filter { it.isDirectory || (it.isFile && extensionOf(it.name) in allowedExt) }
            .map { file ->
                TvLocalEntry(
                    name = file.name,
                    path = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L
                )
            }
            .sortedWith(
                Comparator { left, right ->
                    if (left.isDirectory != right.isDirectory) {
                        return@Comparator if (left.isDirectory) -1 else 1
                    }
                    NaturalNameComparator.compare(left.name, right.name)
                }
            )
            .toList()
    }

    private fun buildPathLabel(dir: File, root: File?): String {
        if (root == null) return dir.absolutePath
        val rootPath = root.absolutePath
        val relative = dir.absolutePath.removePrefix(rootPath).trim('/')
        val rootLabel = if (VOLUME_ID.matches(root.name)) {
            getString(R.string.tv_local_picker_external_storage, root.name)
        } else {
            getString(R.string.tv_local_picker_internal_storage)
        }
        return if (relative.isEmpty()) rootLabel else "$rootLabel / ${relative.replace('/', ' ')}"
    }

    private fun isIgnoredName(name: String): Boolean {
        if (name.startsWith(".")) return true
        if (name.startsWith("$")) return true
        val lower = name.lowercase(Locale.ROOT)
        return lower in IGNORED_NAMES
    }

    private fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    private data class ScanResult(val entries: List<TvLocalEntry>, val roots: List<File>)

    companion object {
        private const val EXTRA_MODE = "pick_mode"
        private const val EXTRA_PICK_FOLDER = "pick_folder"
        private val VOLUME_ID = Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")
        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "ts", "3gp", "flv", "avi", "wmv", "mpg", "mpeg"
        )
        private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt")
        private val AUDIO_EXTENSIONS = setOf(
            "mp3", "flac", "m4a", "aac", "wav", "ogg", "oga", "opus"
        )
        private val IGNORED_NAMES = setOf(
            "android", "lost.dir", "system volume information", "\$recycle.bin"
        )

        fun intent(context: Context, mode: TvMediaPickMode): Intent =
            Intent(context, TvLocalMediaPickerActivity::class.java)
                .putExtra(EXTRA_MODE, mode.name)

        fun isFolderPickResult(data: Intent?): Boolean =
            data?.getBooleanExtra(EXTRA_PICK_FOLDER, false) == true
    }
}
