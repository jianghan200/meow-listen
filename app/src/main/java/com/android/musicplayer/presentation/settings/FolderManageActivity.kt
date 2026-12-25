package com.android.musicplayer.presentation.settings

import com.android.musicplayer.presentation.bindStoryCover
import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ActivityFolderManageBinding
import com.android.musicplayer.databinding.ItemFolderManageBinding
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.presentation.learning.CloudFolderPick
import com.android.musicplayer.presentation.learning.CloudPickMode
import com.android.musicplayer.presentation.learning.CloudVideoPickerActivity
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.TvLocalMediaPickerActivity
import com.android.musicplayer.presentation.tv.TvMediaPickMode
import com.android.musicplayer.utils.BackgroundMusicScanner
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.util.concurrent.atomic.AtomicInteger

/**
 * 音乐文件夹管理。设置页只留一行入口，真正的增删改扫描都在这里完成。
 */
class FolderManageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFolderManageBinding
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val folderProfileRepository: FolderProfileRepository by inject()
    private val saveSongDataUseCase: SaveSongDataUseCase by inject()

    private val adapter = FolderAdapter()
    private var folders: List<MusicFolder> = emptyList()
    private var cloudFavorites: List<FolderProfile> = emptyList()
    private var scanner: BackgroundMusicScanner? = null
    private var progressDialog: AlertDialog? = null
    private var pendingScanFolder: MusicFolder? = null
    private var pendingAddPath: String? = null
    private var pendingAddName: String? = null
    private var progressMessageView: android.widget.TextView? = null

    private val createDocument = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                val path = resolveTreePath(uri)
                if (path == null) {
                    Toast.makeText(this, R.string.folder_manage_add_failed, Toast.LENGTH_LONG).show()
                } else {
                    addFolder(path)
                }
            }
        }
    }

    /** 电视端没有 DocumentsUI，改用内置本机/外接存储浏览器选音乐文件夹。 */
    private val pickTvAudioFolder = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val path = data.data?.path
            if (path != null && TvLocalMediaPickerActivity.isFolderPickResult(data)) {
                addFolder(path)
            }
        }
    }

    /** 从百度网盘选择一个文件夹，收藏后出现在电视熏听首页。 */
    private val pickCloudAudioFolder = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            CloudVideoPickerActivity.parseFolderResult(result.data)?.let(::saveCloudFavorite)
        }
    }

    private val requestAudioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.folder_manage_permission_needed, Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        val folder = pendingScanFolder
        val addPath = pendingAddPath
        val addName = pendingAddName
        pendingScanFolder = null
        pendingAddPath = null
        pendingAddName = null
        if (addPath != null) {
            insertFolder(addPath, addName ?: addPath.substringAfterLast('/'))
        } else if (folder != null) {
            scanFolder(folder)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityFolderManageBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.foldersBanner.clipToOutline = true
        binding.foldersList.layoutManager = LinearLayoutManager(this)
        binding.foldersList.adapter = adapter
        binding.btnAddFolder.setOnClickListener { openFolderPicker() }
        binding.btnAddCloudFolder.setOnClickListener { pickCloudAudioFolder.launch(
            CloudVideoPickerActivity.intentFor(this, CloudPickMode.AUDIO)
        ) }
        if (isTv) {
            TvFocusStyler.install(binding.btnAddFolder, TvFocusStyler.BUTTON_FOCUS_SCALE)
            TvFocusStyler.install(binding.btnAddCloudFolder, TvFocusStyler.BUTTON_FOCUS_SCALE)
            binding.btnAddCloudFolder.isVisible = true
            binding.btnAddFolder.setText(R.string.folder_manage_add_local)
        }

        loadFolders()
    }

    private fun setupStatusBar() {
        @Suppress("DEPRECATION")
        window.statusBarColor = getColor(R.color.appBarBackground)
        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(view.paddingLeft, bars.top, view.paddingRight, view.paddingBottom)
            insets
        }
        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            ?.isAppearanceLightStatusBars = !isDarkMode
    }

    private fun loadFolders() {
        lifecycleScope.launch {
            folders = runCatching { folderRepository.getAllFolders() }.getOrDefault(emptyList())
            cloudFavorites = runCatching { folderProfileRepository.getAll() }
                .getOrDefault(emptyList())
                .filter { it.isFavorite }
                .sortedWith { a, b ->
                    com.android.musicplayer.utils.NaturalNameComparator.compare(
                        a.name ?: a.path.substringAfterLast('/'),
                        b.name ?: b.path.substringAfterLast('/')
                    )
                }
            adapter.submit(folders, cloudFavorites)
            val isEmpty = folders.isEmpty() && cloudFavorites.isEmpty()
            binding.emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
            binding.foldersList.visibility = if (isEmpty) View.GONE else View.VISIBLE
            binding.foldersBanner.visibility = binding.foldersList.visibility
            if (TvMode.isTelevision(this@FolderManageActivity)) {
                binding.root.post {
                    if (isFinishing || isDestroyed) return@post
                    if (currentFocus != null && currentFocus!!.isShown) return@post
                    val target = if (isEmpty) {
                        binding.btnAddFolder
                    } else {
                        binding.foldersList.post {
                            val holder = binding.foldersList.findViewHolderForAdapterPosition(0)
                            val view = holder?.itemView ?: binding.foldersList.getChildAt(0)
                            if (view != null) {
                                if (!view.requestFocus()) view.requestFocusFromTouch()
                            } else {
                                if (!binding.btnAddFolder.requestFocus()) {
                                    binding.btnAddFolder.requestFocusFromTouch()
                                }
                            }
                        }
                        return@post
                    }
                    if (target.isShown && !target.hasFocus()) {
                        if (!target.requestFocus()) target.requestFocusFromTouch()
                    }
                }
            }
        }
    }

    // =====================================================================
    // 添加
    // =====================================================================

    private fun openFolderPicker() {
        if (TvMode.isTelevision(this)) {
            pickTvAudioFolder.launch(
                TvLocalMediaPickerActivity.intent(this, TvMediaPickMode.AUDIO)
            )
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        createDocument.launch(intent)
    }

    /** 只请求读权限，避免对只授予读的 URI 索要可持久化写权限而抛 SecurityException。 */
    private fun resolveTreePath(uri: Uri): String? {
        return try {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            val raw = documentId ?: uri.path?.substringAfter("/tree/")?.replace("%3A", ":") ?: return null
            val volume = raw.substringBefore(":", "")
            val relative = raw.substringAfter(":", "").trimStart('/')
            if (volume.isEmpty()) return null
            val base = if (volume.equals("primary", ignoreCase = true)) {
                "/storage/emulated/0"
            } else {
                "/storage/$volume"
            }
            if (relative.isEmpty()) base else "$base/$relative"
        } catch (e: Exception) {
            null
        }
    }

    private fun addFolder(path: String) {
        val normalized = path.trimEnd('/')
        lifecycleScope.launch {
            val existing = runCatching { folderRepository.getAllFolders() }.getOrDefault(emptyList())
            if (existing.any { it.path.trimEnd('/') == normalized }) {
                Toast.makeText(this@FolderManageActivity, R.string.folder_manage_duplicate, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val name = normalized.substringAfterLast('/').ifBlank { normalized }
            if (!isStoragePermissionGranted()) {
                pendingAddPath = normalized
                pendingAddName = name
                requestAudioPermission.launch(audioPermission())
                return@launch
            }
            insertFolder(normalized, name)
        }
    }

    private fun insertFolder(path: String, name: String) {
        lifecycleScope.launch {
            val folder = MusicFolder(path = path, name = name, songCount = 0)
            val id = runCatching { folderRepository.insertFolder(folder) }.getOrDefault(-1L)
            if (id <= 0L) {
                Toast.makeText(this@FolderManageActivity, R.string.folder_manage_add_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            loadFolders()
            Toast.makeText(
                this@FolderManageActivity,
                getString(R.string.folder_manage_added, name),
                Toast.LENGTH_SHORT
            ).show()
            scanFolder(folder.copy(id = id))
        }
    }

    // =====================================================================
    // 扫描单个文件夹
    // =====================================================================

    private fun isStoragePermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, audioPermission()) == PackageManager.PERMISSION_GRANTED

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun scanFolder(folder: MusicFolder) {
        if (!isStoragePermissionGranted()) {
            pendingScanFolder = folder
            requestAudioPermission.launch(audioPermission())
            return
        }
        scanner?.cancel()
        scanner = null
        showProgress(getString(R.string.folder_manage_scanning, folder.name))

        lifecycleScope.launch {
            val existingPaths = runCatching { playlistRepository.getSongs().map { it.path }.toMutableSet() }
                .getOrDefault(mutableSetOf())
            val added = AtomicInteger(0)
            val activeScanner = BackgroundMusicScanner(
                contentResolver = contentResolver,
                onProgressUpdate = { current, total, currentFolder, currentSong ->
                    updateProgress(current, total, currentFolder, currentSong)
                },
                onComplete = {
                    lifecycleScope.launch {
                        dismissProgress()
                        scanner = null
                        val addedCount = added.get()
                        recount(listOf(folder))
                        Toast.makeText(
                            this@FolderManageActivity,
                            getString(R.string.folder_manage_scan_done, addedCount),
                            Toast.LENGTH_SHORT
                        ).show()
                        loadFolders()
                        sendBroadcast(Intent(SettingsActivity.BROADCAST_REFRESH))
                    }
                },
                onError = { error ->
                    dismissProgress()
                    scanner = null
                    Toast.makeText(
                        this@FolderManageActivity,
                        getString(R.string.settings_sync_failed, error.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
            scanner = activeScanner
            activeScanner.startScanSingleFolder(folder) { song ->
                lifecycleScope.launch(Dispatchers.IO) {
                    synchronized(existingPaths) {
                        if (song.path in existingPaths) return@launch
                    }
                    val result = runCatching { saveSongDataUseCase.saveSongItem(song) }.getOrDefault(0L)
                    if (result > 0) {
                        synchronized(existingPaths) { existingPaths.add(song.path) }
                        added.incrementAndGet()
                    }
                }
            }
        }
    }

    private suspend fun recount(target: List<MusicFolder>) = withContext(Dispatchers.IO) {
        val songs = runCatching { playlistRepository.getSongs() }.getOrDefault(emptyList())
        target.forEach { folder ->
            val count = songs.count { it.path.startsWith(folder.path.trimEnd('/') + "/") }
            folderRepository.insertFolder(folder.copy(songCount = count))
        }
    }

    // =====================================================================
    // 网盘收藏文件夹（电视熏听）
    // =====================================================================

    private fun saveCloudFavorite(pick: CloudFolderPick) {
        lifecycleScope.launch {
            val existing = runCatching { folderProfileRepository.get(pick.path) }.getOrNull()
            val profile = (existing ?: FolderProfile(path = pick.path)).copy(
                name = pick.name,
                isFavorite = true,
                updatedAt = System.currentTimeMillis()
            )
            runCatching { folderProfileRepository.save(profile) }
            loadFolders()
            Toast.makeText(
                this@FolderManageActivity,
                getString(R.string.folder_manage_cloud_added, pick.name),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun removeCloudFavorite(profile: FolderProfile) {
        lifecycleScope.launch {
            runCatching { folderProfileRepository.save(profile.copy(isFavorite = false)) }
            loadFolders()
            Toast.makeText(this@FolderManageActivity, R.string.folder_manage_cloud_removed, Toast.LENGTH_SHORT)
                .show()
        }
    }

    // =====================================================================
    // 重命名 / 移除
    // =====================================================================

    private fun renameFolder(folder: MusicFolder) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = getString(R.string.folder_manage_rename_hint)
            setText(folder.name)
            setSelection(folder.name.length)
        }
        val container = FrameLayout(this)
        val padding = (resources.displayMetrics.density * 24).toInt()
        container.setPadding(padding, padding / 2, padding, 0)
        container.addView(input)

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.folder_manage_rename_title)
            .setView(container)
            .setPositiveButton(R.string.parental_lock_ok) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    folderRepository.insertFolder(folder.copy(name = newName))
                    loadFolders()
                    Toast.makeText(
                        this@FolderManageActivity,
                        R.string.folder_manage_renamed,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun confirmDeleteFolder(folder: MusicFolder) {
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(getString(R.string.folder_manage_delete_title, folder.name))
            .setMessage(getString(R.string.folder_manage_delete_message, folder.songCount))
            .setPositiveButton(R.string.folder_manage_delete_confirm) { _, _ -> deleteFolder(folder) }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun deleteFolder(folder: MusicFolder) {
        lifecycleScope.launch {
            val prefix = folder.path.trimEnd('/') + "/"
            val songs = runCatching { playlistRepository.getSongs() }.getOrDefault(emptyList())
                .filter { it.path.startsWith(prefix) }
            withContext(Dispatchers.IO) {
                songs.forEach { runCatching { playlistRepository.delete(it) } }
                runCatching { folderRepository.deleteFolder(folder) }
            }
            loadFolders()
            sendBroadcast(Intent(SettingsActivity.BROADCAST_REFRESH))
            Snackbar.make(binding.root, getString(R.string.folder_manage_deleted, folder.name, songs.size), Snackbar.LENGTH_LONG)
                .setAction(R.string.folder_manage_undo) {
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            folderRepository.insertFolder(folder)
                            songs.forEach { runCatching { playlistRepository.saveSongData(it) } }
                        }
                        loadFolders()
                        sendBroadcast(Intent(SettingsActivity.BROADCAST_REFRESH))
                    }
                }
                .show()
        }
    }

    // =====================================================================
    // 进度
    // =====================================================================

    private fun showProgress(title: String) {
        if (progressDialog?.isShowing == true) return
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val padding = (resources.displayMetrics.density * 24).toInt()
            setPadding(padding, padding, padding, padding)
        }
        val titleView = android.widget.TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(this@FolderManageActivity, R.color.colorTextPrimary))
            textSize = 16f
        }
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this@FolderManageActivity, R.color.progressBarColor)
            )
        }
        val messageView = android.widget.TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@FolderManageActivity, R.color.colorTextSecondary))
            textSize = 13f
            setPadding(0, (resources.displayMetrics.density * 8).toInt(), 0, 0)
        }
        container.addView(titleView)
        container.addView(bar)
        container.addView(messageView)
        progressMessageView = messageView

        progressDialog = AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setView(container)
            .setNegativeButton(R.string.settings_cancel) { _, _ ->
                scanner?.cancel()
                scanner = null
            }
            .setOnDismissListener { progressDialog = null }
            .create()
        progressDialog?.show()
    }

    private fun updateProgress(current: Int, total: Int, folderName: String?, songName: String?) {
        val view = progressMessageView ?: return
        view.text = listOfNotNull(folderName, songName).joinToString(" · ").ifBlank {
            getString(R.string.scan_progress_format, current, total)
        }
    }

    private fun dismissProgress() {
        if (progressDialog?.isShowing == true) progressDialog?.dismiss()
        progressDialog = null
        progressMessageView = null
    }

    override fun onSupportNavigateUp(): Boolean {
        @Suppress("DEPRECATION")
        onBackPressed()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        scanner?.release()
        scanner = null
        dismissProgress()
    }

    // =====================================================================
    // 适配器
    // =====================================================================

    /** 本机曲库文件夹与收藏的网盘文件夹共用一张列表。 */
    private sealed interface FolderRow {
        data class Local(val folder: MusicFolder) : FolderRow
        data class Cloud(val profile: FolderProfile) : FolderRow
    }

    private inner class FolderAdapter : RecyclerView.Adapter<FolderAdapter.Holder>() {

        private var items: List<FolderRow> = emptyList()

        fun submit(local: List<MusicFolder>, cloud: List<FolderProfile>) {
            items = local.map(FolderRow::Local) + cloud.map(FolderRow::Cloud)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val itemBinding = ItemFolderManageBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return Holder(itemBinding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        override fun getItemCount(): Int = items.size

        inner class Holder(private val itemBinding: ItemFolderManageBinding) : RecyclerView.ViewHolder(itemBinding.root) {

            init {
                if (TvMode.isTelevision(itemBinding.root.context)) {
                    TvFocusStyler.install(itemBinding.root, 1.015f)
                    TvFocusStyler.install(itemBinding.folderMore, TvFocusStyler.BUTTON_FOCUS_SCALE)
                }
            }

            fun bind(row: FolderRow) {
                when (row) {
                    is FolderRow.Local -> bindLocal(row.folder)
                    is FolderRow.Cloud -> bindCloud(row.profile)
                }
            }

            private fun bindCloud(profile: FolderProfile) {
                val name = profile.name?.takeIf { it.isNotBlank() }
                    ?: profile.path.trimEnd('/').substringAfterLast('/')
                itemBinding.folderName.text = name
                itemBinding.folderIcon.bindStoryCover(name)
                itemBinding.folderPath.text = profile.path
                itemBinding.folderSongCount.text =
                    getString(R.string.folder_manage_cloud_source)
                itemBinding.root.setOnClickListener { showCloudMenu(profile) }
                itemBinding.folderMore.setOnClickListener { showCloudMenu(profile) }
            }

            private fun showCloudMenu(profile: FolderProfile) {
                val name = profile.name?.takeIf { it.isNotBlank() }
                    ?: profile.path.trimEnd('/').substringAfterLast('/')
                AlertDialog.Builder(this@FolderManageActivity, R.style.AppTheme_Dialog)
                    .setTitle(name)
                    .setItems(
                        arrayOf(getString(R.string.folder_manage_unfavorite))
                    ) { _, _ -> removeCloudFavorite(profile) }
                    .setNegativeButton(R.string.settings_cancel, null)
                    .show()
            }

            private fun bindLocal(folder: MusicFolder) {
                itemBinding.folderName.text = folder.name
                itemBinding.folderIcon.bindStoryCover(folder.name)
                itemBinding.folderPath.text = folder.path
                itemBinding.folderSongCount.text =
                    getString(R.string.folder_manage_song_count, folder.songCount)

                itemBinding.root.setOnClickListener { scanFolder(folder) }

                itemBinding.folderMore.setOnClickListener { anchor ->
                    if (TvMode.isTelevision(this@FolderManageActivity)) {
                        val labels = arrayOf(
                            getString(R.string.folder_manage_scan_one),
                            getString(R.string.folder_manage_rename),
                            getString(R.string.folder_manage_delete)
                        )
                        AlertDialog.Builder(
                            this@FolderManageActivity,
                            R.style.AppTheme_Dialog
                        )
                            .setTitle(folder.name)
                            .setItems(labels) { _, which ->
                                when (which) {
                                    0 -> scanFolder(folder)
                                    1 -> renameFolder(folder)
                                    2 -> confirmDeleteFolder(folder)
                                }
                            }
                            .show()
                        return@setOnClickListener
                    }
                    val popup = androidx.appcompat.widget.PopupMenu(this@FolderManageActivity, anchor)
                    popup.menuInflater.inflate(R.menu.folder_manage_menu, popup.menu)
                    popup.setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            R.id.action_scan_folder -> {
                                scanFolder(folder)
                                true
                            }
                            R.id.action_rename_folder -> {
                                renameFolder(folder)
                                true
                            }
                            R.id.action_delete_folder -> {
                                confirmDeleteFolder(folder)
                                true
                            }
                            else -> false
                        }
                    }
                    popup.show()
                }
            }
        }
    }
}
