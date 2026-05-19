package com.android.musicplayer.presentation.settings

import android.Manifest
import android.app.AlertDialog
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivitySettingsBinding
import com.android.musicplayer.databinding.ItemFolderSettingsBinding
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.utils.MusicScanner
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.BackgroundMusicScanner
import com.android.musicplayer.databinding.DialogScanProgressBinding
import android.widget.Button
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.koin.android.ext.android.inject
import java.io.File
import java.util.concurrent.Executors
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicInteger

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var adapter: FolderListAdapter
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val saveSongDataUseCase: SaveSongDataUseCase by inject()
    private val executorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var progressDialog: AlertDialog? = null
    private var progressMessageView: TextView? = null
    private var backgroundScanner: BackgroundMusicScanner? = null
    private var progressDialogBinding: DialogScanProgressBinding? = null
    
    companion object {
        private const val PICK_FOLDER_KEY = 2018
        private const val REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE = 7031
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Apply theme before setting content view
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        setupRecyclerView()
        setupSectionActions()
        setupFolderActions()

        loadFolders()
    }

    private fun setupStatusBar() {
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = getColor(R.color.appBarBackground)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(
                view.paddingLeft,
                statusBarInsets.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode
    }

    private fun setupRecyclerView() {
        adapter = FolderListAdapter(
            onDeleteClick = { folder ->
                showDeleteConfirmDialog(folder)
            },
            onScanClick = { folder ->
                scanFolder(folder)
            }
        )
        binding.foldersRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.foldersRecyclerView.adapter = adapter
    }

    private fun setupFolderActions() {
        binding.btnAddFolder.setOnClickListener {
            openFolderPicker()
        }

        binding.btnScanFolders.setOnClickListener {
            scanAllFolders()
        }
    }

    private fun setupSectionActions() {
        binding.rowAppearance.setOnClickListener {
            showThemeSelectionDialog()
        }

        binding.rowBehavior.setOnClickListener {
            showFeaturePlaceholder(R.string.settings_behavior_summary)
        }

        binding.rowContent.setOnClickListener {
            showFeaturePlaceholder(R.string.settings_content_summary)
        }

        binding.rowAudio.setOnClickListener {
            showFeaturePlaceholder(R.string.settings_audio_summary)
        }

        binding.rowMusicSources.setOnClickListener {
            scrollToFolderSection()
        }

        binding.rowRefreshMusic.setOnClickListener {
            scanAllFolders()
        }

        binding.rowRescanMusic.setOnClickListener {
            confirmFullRescan()
        }
    }

    private fun showThemeSelectionDialog() {
        val themes = arrayOf(
            getString(R.string.theme_light),
            getString(R.string.theme_dark),
            getString(R.string.theme_system)
        )
        val currentMode = ThemeManager.getThemeMode(this)
        val selectedIndex = when (currentMode) {
            ThemeManager.ThemeMode.LIGHT -> 0
            ThemeManager.ThemeMode.DARK -> 1
            ThemeManager.ThemeMode.FOLLOW_SYSTEM -> 2
        }

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.select_theme)
            .setSingleChoiceItems(themes, selectedIndex) { dialog, which ->
                val mode = when (which) {
                    0 -> ThemeManager.ThemeMode.LIGHT
                    1 -> ThemeManager.ThemeMode.DARK
                    2 -> ThemeManager.ThemeMode.FOLLOW_SYSTEM
                    else -> ThemeManager.ThemeMode.FOLLOW_SYSTEM
                }
                ThemeManager.setThemeMode(this, mode)
                dialog.dismiss()
                // Recreate activity to apply theme
                recreate()
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun loadFolders() {
        lifecycleScope.launch {
            try {
                val folders = folderRepository.getAllFolders()
                adapter.folders = folders
                updateMusicSourcesSummary(folders.size)
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "加载文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateMusicSourcesSummary(count: Int) {
        binding.musicSourcesSummary.text = getString(
            R.string.settings_music_sources_summary_with_count,
            count
        )
    }

    private fun scrollToFolderSection() {
        binding.settingsScrollContainer.post {
            binding.settingsScrollContainer.smoothScrollTo(0, binding.folderSectionCard.top)
        }
    }

    private fun showFeaturePlaceholder(messageRes: Int) {
        Toast.makeText(this, getString(R.string.settings_feature_placeholder, getString(messageRes)), Toast.LENGTH_SHORT).show()
    }

    private fun confirmFullRescan() {
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.settings_rescan_dialog_title)
            .setMessage(R.string.settings_rescan_dialog_message)
            .setPositiveButton(R.string.settings_rescan_dialog_confirm) { _, _ ->
                performFullRescan()
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun performFullRescan() {
        lifecycleScope.launch {
            try {
                val folders = folderRepository.getAllFolders()
                if (folders.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, R.string.settings_rescan_no_folder, Toast.LENGTH_SHORT).show()
                    return@launch
                }

                showProgressDialog(getString(R.string.settings_rescan_progress_reset))

                executorService.execute {
                    try {
                        runBlocking {
                            playlistRepository.clearAllSongs()
                            folders.forEach { folder ->
                                folderRepository.insertFolder(folder.copy(songCount = 0))
                            }
                        }

                        mainHandler.post {
                            progressMessageView?.text = getString(R.string.settings_rescan_progress_scanning)
                        }

                        var totalScanned = 0
                        folders.forEachIndexed { index, folder ->
                            mainHandler.post {
                                progressMessageView?.text = getString(
                                    R.string.settings_scan_progress_format,
                                    folder.name,
                                    index + 1,
                                    folders.size
                                )
                            }
                            val scanned = scanFolderInBackground(folder)
                            totalScanned += scanned
                        }

                        mainHandler.post {
                            dismissProgressDialog()
                            Toast.makeText(
                                this@SettingsActivity,
                                getString(R.string.settings_rescan_finished, totalScanned),
                                Toast.LENGTH_SHORT
                            ).show()
                            sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA"))
                            loadFolders()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("SettingsActivity", "全量重新扫描失败", e)
                        mainHandler.post {
                            dismissProgressDialog()
                            Toast.makeText(
                                this@SettingsActivity,
                                getString(R.string.settings_rescan_failed, e.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "获取文件夹列表失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openFolderPicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // Use Storage Access Framework for Android 5.0+
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            folderPickerLauncher.launch(intent)
        } else {
            // Fallback to manual input for older versions
            showAddFolderDialog()
        }
    }

    private fun showAddFolderDialog() {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        input.hint = getString(R.string.folder_path)

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.add_folder)
            .setView(input)
            .setPositiveButton(R.string.yes) { _, _ ->
                val path = input.text.toString().trim()
                if (path.isNotEmpty()) {
                    addFolder(path)
                } else {
                    Toast.makeText(this, "请输入有效的路径", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun addFolder(path: String) {
        val folderFile = File(path)
        if (!folderFile.exists() || !folderFile.isDirectory) {
            Toast.makeText(this, "Folder does not exist or is not a directory", Toast.LENGTH_SHORT)
                .show()
            return
        }

        val folderName = folderFile.name
        val folder = MusicFolder(
            path = path,
            name = folderName,
            songCount = 0
        )

        lifecycleScope.launch {
            try {
                folderRepository.insertFolder(folder)
                loadFolders()
                Toast.makeText(this@SettingsActivity, "Folder added successfully", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "添加文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showDeleteConfirmDialog(folder: MusicFolder) {
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.delete_folder)
            .setMessage(R.string.confirm_delete_folder)
            .setPositiveButton(R.string.yes) { _, _ ->
                deleteFolder(folder)
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun deleteFolder(folder: MusicFolder) {
        lifecycleScope.launch {
            try {
                folderRepository.deleteFolder(folder)
                loadFolders()
                Toast.makeText(this@SettingsActivity, "Folder deleted", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "删除文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun isStoragePermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissions(
            arrayOf(permission),
            REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openFolderPicker()
            } else {
                Toast.makeText(this, getString(R.string.you_denied_permission), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val folderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                handleFolderSelection(uri)
            }
        }
    }

    private fun handleFolderSelection(uri: Uri) {
        try {
            // Get the actual path from URI
            val path = getPathFromUri(uri)
            if (path != null) {
                addFolder(path)
            } else {
                // If we can't get the path, try to use the URI directly
                // This might happen with some file managers
                Toast.makeText(this, "无法获取文件夹路径，请使用手动输入", Toast.LENGTH_LONG).show()
                showAddFolderDialog()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "选择文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getPathFromUri(uri: Uri): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // For Android 10+, we need to use DocumentFile
            val treeUri = uri
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            contentResolver.takePersistableUriPermission(treeUri, takeFlags)
            
            // Try to get the path from the URI
            val path = getPathFromTreeUri(uri)
            return path
        } else {
            // For older versions, try to get the path directly
            return getRealPathFromURI(uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun getRealPathFromURI(uri: Uri): String? {
        var result: String? = null
        val cursor = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val columnIndex = it.getColumnIndex(android.provider.MediaStore.Images.Media.DATA)
                if (columnIndex >= 0) {
                    result = it.getString(columnIndex)
                }
            }
        }
        return result
    }

    private fun getPathFromTreeUri(treeUri: Uri): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            var path = treeUri.path
            if (path != null) {
                // Handle content://com.android.externalstorage.documents/tree/primary%3AMusic format
                if (path.startsWith("/tree/")) {
                    path = path.replace("/tree/", "")
                    // Replace encoded colons and decode
                    path = path.replace("%3A", ":")
                    // For primary storage, prepend /storage/emulated/0
                    if (path.startsWith("primary:")) {
                        path = path.replace("primary:", "/storage/emulated/0/")
                    } else {
                        // For other storage, try to construct path
                        path = "/storage/$path"
                    }
                }
                return path
            }
        }
        return null
    }


    private fun scanAllFolders() {
        lifecycleScope.launch {
            try {
                val folders = folderRepository.getAllFolders()
                if (folders.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, "请先添加文件夹", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                if (!isStoragePermissionGranted()) {
                    Toast.makeText(this@SettingsActivity, "需要存储权限", Toast.LENGTH_SHORT).show()
                    requestStoragePermission()
                    return@launch
                }

                // Cancel previous scanner if exists
                backgroundScanner?.cancel()
                
                showProgressDialogWithControls(getString(R.string.settings_scan_all_progress_initial))
                
                val totalAddedCount = AtomicInteger(0)
                val existingPaths = mutableSetOf<String>()
                
                // Get existing songs first
                launch(Dispatchers.IO) {
                    try {
                        val existingSongs = playlistRepository.getSongs()
                        existingPaths.addAll(existingSongs.map { it.path })
                    } catch (e: Exception) {
                        android.util.Log.e("SettingsActivity", "获取现有歌曲列表失败", e)
                    }
                }
                
                backgroundScanner = BackgroundMusicScanner(
                    contentResolver = contentResolver,
                    onProgressUpdate = { current, total, currentFolder, currentSong ->
                        updateProgressDialog(current, total, currentFolder, currentSong)
                    },
                    onComplete = { totalScanned ->
                        dismissProgressDialog()
                        Toast.makeText(this@SettingsActivity, "扫描完成，共添加 ${totalAddedCount.get()} 首歌曲", Toast.LENGTH_SHORT).show()
                        sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA"))
                        loadFolders()
                        backgroundScanner = null
                    },
                    onError = { error ->
                        dismissProgressDialog()
                        Toast.makeText(this@SettingsActivity, "扫描失败: ${error.message}", Toast.LENGTH_LONG).show()
                        backgroundScanner = null
                    }
                )
                
                // Start scanning with song saving callback
                backgroundScanner?.startScan(folders) { song ->
                    // Save song in background
                    lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            // Check if path exists first (outside synchronized)
                            val shouldSave = synchronized(existingPaths) {
                                song.path !in existingPaths
                            }
                            
                            if (shouldSave) {
                                // Save song (suspend function, outside synchronized)
                                val result = saveSongDataUseCase.saveSongItem(song)
                                if (result > 0) {
                                    synchronized(existingPaths) {
                                        existingPaths.add(song.path)
                                    }
                                    totalAddedCount.incrementAndGet()
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("SettingsActivity", "保存歌曲失败: ${song.path}", e)
                        }
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "获取文件夹列表失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun scanFolder(folder: MusicFolder) {
        if (!isStoragePermissionGranted()) {
            Toast.makeText(this, "需要存储权限", Toast.LENGTH_SHORT).show()
            requestStoragePermission()
            return
        }

        // Cancel previous scanner if exists
        backgroundScanner?.cancel()
        
        showProgressDialogWithControls(getString(R.string.settings_scan_single_progress, folder.name))
        
        val addedCount = AtomicInteger(0)
        val existingPaths = mutableSetOf<String>()
        
        // Get existing songs first
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val existingSongs = playlistRepository.getSongs()
                existingPaths.addAll(existingSongs.map { it.path })
            } catch (e: Exception) {
                android.util.Log.e("SettingsActivity", "获取现有歌曲列表失败", e)
            }
        }
        
        backgroundScanner = BackgroundMusicScanner(
            contentResolver = contentResolver,
            onProgressUpdate = { current, total, currentFolder, currentSong ->
                updateProgressDialog(current, total, currentFolder, currentSong)
            },
            onComplete = { totalScanned ->
                dismissProgressDialog()
                val count = addedCount.get()
                if (count > 0) {
                    Toast.makeText(this@SettingsActivity, "扫描完成，添加了 $count 首歌曲", Toast.LENGTH_SHORT).show()
                    sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA"))
                    loadFolders()
                } else {
                    Toast.makeText(this@SettingsActivity, "未找到新歌曲", Toast.LENGTH_SHORT).show()
                }
                backgroundScanner = null
            },
            onError = { error ->
                dismissProgressDialog()
                Toast.makeText(this@SettingsActivity, "扫描失败: ${error.message}", Toast.LENGTH_LONG).show()
                backgroundScanner = null
            }
        )
        
        // Start scanning with song saving callback
        backgroundScanner?.startScanSingleFolder(folder) { song ->
            // Save song in background
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    // Check if path exists first (outside synchronized)
                    val shouldSave = synchronized(existingPaths) {
                        song.path !in existingPaths
                    }
                    
                    if (shouldSave) {
                        // Save song (suspend function, outside synchronized)
                        val result = saveSongDataUseCase.saveSongItem(song)
                        if (result > 0) {
                            synchronized(existingPaths) {
                                existingPaths.add(song.path)
                            }
                            addedCount.incrementAndGet()
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("SettingsActivity", "保存歌曲失败: ${song.path}", e)
                }
            }
        }
    }

    private fun scanFolderInBackground(folder: MusicFolder): Int {
        android.util.Log.d("SettingsActivity", "开始扫描文件夹: ${folder.path}")
        
        val songs = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Use MediaStore for Android 10+
                MusicScanner.scanWithMediaStore(contentResolver, folder.path)
            } else {
                // Use file system scanning for older versions, but try MediaStore first
                MusicScanner.scanFolder(folder.path, contentResolver)
            }
        } catch (e: Exception) {
            android.util.Log.e("SettingsActivity", "扫描文件夹失败: ${folder.path}", e)
            emptyList()
        }

        android.util.Log.d("SettingsActivity", "找到 ${songs.size} 首歌曲")

        if (songs.isEmpty()) {
            android.util.Log.d("SettingsActivity", "没有找到歌曲，返回0")
            return 0
        }

        // Get all existing songs once to avoid repeated database queries
        val existingSongs = try {
            // Note: This is called from executorService thread, so we need to use runBlocking
            // or make this function suspend. Since it's already in a background thread,
            // we'll use runBlocking here.
            kotlinx.coroutines.runBlocking {
                playlistRepository.getSongs()
            }
        } catch (e: Exception) {
            android.util.Log.e("SettingsActivity", "获取现有歌曲列表失败", e)
            emptyList()
        }
        
        android.util.Log.d("SettingsActivity", "数据库中现有 ${existingSongs.size} 首歌曲")
        
        // Create a mutable set of existing paths for faster lookup
        val existingPaths = existingSongs.map { it.path }.toMutableSet()
        android.util.Log.d("SettingsActivity", "现有路径集合大小: ${existingPaths.size}")

        var addedCount = 0
        var skippedCount = 0
        var errorCount = 0
        
        songs.forEach { song ->
            try {
                // Check if song already exists by path
                if (song.path in existingPaths) {
                    skippedCount++
                    android.util.Log.d("SettingsActivity", "跳过已存在的歌曲: ${song.path}")
                } else {
                    // Save the song to database
                    val result = try {
                        kotlinx.coroutines.runBlocking {
                            saveSongDataUseCase.saveSongItem(song)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("SettingsActivity", "保存歌曲失败: ${song.path}", e)
                        0L
                    }
                    if (result > 0) {
                        addedCount++
                        // Add to existing paths set to avoid duplicates in the same scan
                        existingPaths.add(song.path)
                        android.util.Log.d("SettingsActivity", "成功保存歌曲: ${song.title} (ID: $result)")
                    } else {
                        errorCount++
                        android.util.Log.w("SettingsActivity", "保存歌曲返回无效ID: ${song.path}")
                    }
                }
            } catch (e: Exception) {
                errorCount++
                android.util.Log.e("SettingsActivity", "保存歌曲失败: ${song.path}", e)
                // Continue with next song
            }
        }

        android.util.Log.d("SettingsActivity", "扫描完成 - 新增: $addedCount, 跳过: $skippedCount, 错误: $errorCount")

        // Update folder song count on main thread
        if (addedCount > 0) {
            mainHandler.post {
                val updatedFolder = folder.copy(songCount = folder.songCount + addedCount)
                lifecycleScope.launch {
                    try {
                        folderRepository.insertFolder(updatedFolder)
                        loadFolders()
                    } catch (e: Exception) {
                        android.util.Log.e("SettingsActivity", "更新文件夹计数失败", e)
                    }
                }
            }
        }

        return addedCount
    }

    private fun showProgressDialog(message: String) {
        mainHandler.post {
            if (progressDialog == null || !(progressDialog?.isShowing ?: false)) {
                val container = LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(48, 32, 48, 32)
                    gravity = Gravity.CENTER_VERTICAL
                }
                val progressBar = ProgressBar(this@SettingsActivity).apply {
                    isIndeterminate = true
                }
                val textView = TextView(this@SettingsActivity).apply {
                    text = message
                    setPadding(32, 0, 0, 0)
                }
                progressMessageView = textView
                container.addView(progressBar)
                container.addView(textView)

                progressDialog = AlertDialog.Builder(this@SettingsActivity, R.style.AppTheme_Dialog)
                    .setView(container)
                    .setCancelable(false)
                    .create()
                progressDialog?.show()
            } else {
                progressMessageView?.text = message
            }
        }
    }
    
    private fun showProgressDialogWithControls(initialMessage: String) {
        mainHandler.post {
            if (progressDialog == null || !(progressDialog?.isShowing ?: false)) {
                val binding = DialogScanProgressBinding.inflate(layoutInflater)
                progressDialogBinding = binding
                
                binding.scanProgressTitle.text = initialMessage
                binding.scanProgressMessage.text = ""
                binding.scanProgressBar.progress = 0
                binding.scanProgressPercent.text = "0%"
                
                binding.scanProgressPauseResume.setOnClickListener {
                    val scanner = backgroundScanner
                    if (scanner != null) {
                        if (scanner.isPaused()) {
                            scanner.resume()
                            binding.scanProgressPauseResume.text = getString(R.string.scan_pause)
                        } else {
                            scanner.pause()
                            binding.scanProgressPauseResume.text = getString(R.string.scan_resume)
                        }
                    }
                }
                
                binding.scanProgressCancel.setOnClickListener {
                    backgroundScanner?.cancel()
                    dismissProgressDialog()
                }

                progressDialog = AlertDialog.Builder(this@SettingsActivity, R.style.AppTheme_Dialog)
                    .setView(binding.root)
                    .setCancelable(false)
                    .create()
                progressDialog?.show()
            }
        }
    }
    
    private fun updateProgressDialog(current: Int, total: Int, currentFolder: String?, currentSong: String?) {
        mainHandler.post {
            val binding = progressDialogBinding
            if (binding != null && progressDialog?.isShowing == true) {
                val percent = if (total > 0) {
                    (current * 100 / total).coerceIn(0, 100)
                } else {
                    0
                }
                
                binding.scanProgressBar.max = total
                binding.scanProgressBar.progress = current
                binding.scanProgressPercent.text = getString(R.string.scan_progress_percent, percent)
                
                val message = buildString {
                    if (currentFolder != null) {
                        append(currentFolder)
                    }
                    if (currentSong != null) {
                        if (isNotEmpty()) append(" - ")
                        append(currentSong)
                    }
                    if (isEmpty()) {
                        append(getString(R.string.scan_progress_format, current, total))
                    }
                }
                binding.scanProgressMessage.text = message
            }
        }
    }

    private fun dismissProgressDialog() {
        mainHandler.post {
            progressDialog?.dismiss()
            progressDialog = null
            progressDialogBinding = null
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        backgroundScanner?.release()
        backgroundScanner = null
        executorService.shutdown()
        dismissProgressDialog()
    }

    inner class FolderListAdapter(
        private val onDeleteClick: (MusicFolder) -> Unit,
        private val onScanClick: (MusicFolder) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<FolderListAdapter.FolderViewHolder>() {

        var folders: List<MusicFolder> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(
            parent: android.view.ViewGroup,
            viewType: Int
        ): FolderViewHolder {
            val binding = ItemFolderSettingsBinding.inflate(
                android.view.LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(binding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(folders[position])
        }

        override fun getItemCount(): Int = folders.size

        inner class FolderViewHolder(private val binding: ItemFolderSettingsBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {

            fun bind(folder: MusicFolder) {
                binding.folderName.text = folder.name
                binding.folderPath.text = "${folder.path}\n${folder.songCount} 首歌曲"

                binding.root.setOnClickListener {
                    onScanClick(folder)
                }

                binding.folderDelete.setOnClickListener {
                    onDeleteClick(folder)
                }
            }
        }
    }
}
