package com.android.musicplayer.presentation.folder

import com.android.musicplayer.presentation.bindStoryCover
import com.android.musicplayer.presentation.bindFolderIllustration
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ActivityFolderBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.player.BaseSongPlayerActivity
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.presentation.cloud.FolderProfileUi
import org.koin.android.ext.android.inject
import java.io.File
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

class FolderActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityFolderBinding
    private var songsAdapter: PlaylistAdapter? = null
    private var foldersAdapter: FoldersAdapter? = null
    private var currentPath: String = ""
    private var currentFolderName: String = ""
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val folderProfileRepository: FolderProfileRepository by inject()

    /**
     * 曲库已经记录过的「路径 → songId」。
     * 文件夹页是按文件系统列出来的，若自己造 id（path.hashCode），
     * 同一个文件在曲库里就会变成两条记录（收藏/统计都会一分为二）。
     */
    private var knownIdsByPath: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupStatusBar()
        setSupportActionBar(binding.toolbar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Restore the folder the user was browsing, then fall back to the intent extras
        val rootPath = intent.getStringExtra(EXTRA_FOLDER_PATH) ?: ""
        currentPath = savedInstanceState?.getString(STATE_CURRENT_PATH) ?: rootPath
        currentFolderName = savedInstanceState?.getString(STATE_CURRENT_FOLDER_NAME)
            ?: intent.getStringExtra(EXTRA_FOLDER_NAME)
            ?: File(currentPath).name

        if (currentPath.isEmpty()) {
            finish()
            return
        }

        updateTitleBar()

        setupRecyclerViews()
        loadFolderContent()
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

    private fun setupRecyclerViews() {
        songsAdapter = PlaylistAdapter(this)
        songsAdapter?.onSongLongClick = { song -> addToPlaylist(song) }
        songsAdapter?.moreButtonClickListener = { song -> addToPlaylist(song) }
        binding.contentFolder.songsRecyclerView.adapter = songsAdapter
        binding.contentFolder.songsRecyclerView.isNestedScrollingEnabled = false

        foldersAdapter = FoldersAdapter(
            onFolderClick = { folderPath, folderName ->
                // Navigate to subfolder
                navigateToFolder(folderPath, folderName)
            },
            onFolderLongClick = { folderPath, folderName ->
                // Show menu to add shortcut
                showFolderOptionsMenu(folderPath, folderName)
            }
        )
        binding.contentFolder.foldersRecyclerView.adapter = foldersAdapter
        binding.contentFolder.foldersRecyclerView.isNestedScrollingEnabled = false
        binding.contentFolder.foldersToggle.rotation = 180f
        binding.contentFolder.songsToggle.rotation = 180f

        // Headers toggle expand/collapse
        binding.contentFolder.foldersHeader.setOnClickListener {
            toggleSection(
                binding.contentFolder.foldersRecyclerView,
                binding.contentFolder.foldersToggle,
                getString(R.string.folder_section_folders_collapse),
                getString(R.string.folder_section_folders_expand)
            )
        }
        binding.contentFolder.songsHeader.setOnClickListener {
            toggleSection(
                binding.contentFolder.songsRecyclerView,
                binding.contentFolder.songsToggle,
                getString(R.string.folder_section_songs_collapse),
                getString(R.string.folder_section_songs_expand)
            )
        }
    }

    private fun toggleSection(
        list: View,
        toggle: View,
        collapseDescription: CharSequence,
        expandDescription: CharSequence
    ) {
        val expanded = list.visibility == View.VISIBLE
        list.visibility = if (expanded) View.GONE else View.VISIBLE
        toggle.contentDescription = if (expanded) expandDescription else collapseDescription
        toggle.animate()
            .rotation(if (expanded) 0f else 180f)
            .setDuration(160L)
            .start()
    }

    private data class FolderContent(
        val songs: List<Song>,
        val folders: List<Pair<String, String>>
    )

    private fun loadFolderContent() {
        val requestedPath = currentPath
        val unknownArtist = getString(R.string.unknown_artist)
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                knownIdsByPath = runCatching { playlistRepository.getSongs() }
                    .getOrDefault(emptyList())
                    .associate { it.path to it.id }
                scanFolder(File(requestedPath), unknownArtist)
            }
            // 用户在加载期间又切换了目录，丢弃过期结果
            if (currentPath != requestedPath) return@launch
            renderFolderContent(content)
        }
    }

    private fun scanFolder(folder: File, unknownArtist: String): FolderContent {
        if (!folder.exists() || !folder.isDirectory) {
            return FolderContent(emptyList(), emptyList())
        }
        val children = folder.listFiles() ?: return FolderContent(emptyList(), emptyList())

        val songs = children
            .filter { it.isFile && isAudioFile(it) }
            .map { it.toFolderSong(unknownArtist) }
            .sortedWith { left, right ->
                NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
            }

        // Only show directories not starting with '.'
        val folders = children
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .map { it.path to it.name }
            .sortedWith { left, right ->
                NaturalNameComparator.compare(left.second, right.second)
            }

        return FolderContent(songs, folders)
    }

    private fun File.toFolderSong(unknownArtist: String): Song {
        val filePath = try {
            canonicalPath
        } catch (e: Exception) {
            absolutePath
        }
        val (artist, title) = splitArtistAndTitle(nameWithoutExtension)
        return Song(
            id = knownIdsByPath[filePath] ?: filePath.hashCode().toString(),
            title = title,
            artist = artist ?: unknownArtist,
            path = filePath,
            albumArt = null,
            album = null,
            genre = null
        )
    }

    /** 「艺术家 - 标题」式文件名解析一次，标题保持解析结果，不再被原始文件名覆盖 */
    private fun splitArtistAndTitle(fileName: String): Pair<String?, String> {
        val parts = fileName.split(" - ", limit = 2)
        return if (parts.size > 1) parts[0].trim() to parts[1].trim() else null to fileName.trim()
    }

    private fun renderFolderContent(content: FolderContent) {
        songsAdapter?.songs = content.songs
        val songsVisibility = if (content.songs.isEmpty()) View.GONE else View.VISIBLE
        binding.contentFolder.songsEmptyText.visibility = if (content.songs.isEmpty()) View.VISIBLE else View.GONE
        binding.contentFolder.songsRecyclerView.visibility = songsVisibility

        foldersAdapter?.folders = content.folders
        // Hide folders section entirely if no subfolders
        val foldersVisibility = if (content.folders.isEmpty()) View.GONE else View.VISIBLE
        binding.contentFolder.foldersHeader.visibility = foldersVisibility
        binding.contentFolder.foldersRecyclerView.visibility = foldersVisibility
    }

    private fun isAudioFile(file: File): Boolean {
        val audioExtensions = setOf(
            ".mp3", ".mp4", ".m4a", ".aac", ".ogg", ".wav", ".flac", ".wma"
        )
        val fileName = file.name.lowercase()
        return audioExtensions.any { fileName.endsWith(it) }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    override fun onBackPressed() {
        // Get the root folder path from the initial intent
        val rootPath = intent.getStringExtra(EXTRA_FOLDER_PATH) ?: ""
        
        // If we're in a subfolder and not at root, go back to parent
        val parentPath = File(currentPath).parent
        if (parentPath != null && parentPath != currentPath && currentPath != rootPath) {
            // Check if parent is still within the root folder or is the root folder itself
            if (parentPath == rootPath || parentPath.startsWith(rootPath)) {
                val parentFolder = File(parentPath)
                navigateToFolder(parentPath, parentFolder.name)
            } else {
                // If we've gone outside the root folder, finish the activity
                supportFinishAfterTransition()
            }
        } else {
            // We're at the root folder, finish the activity
            supportFinishAfterTransition()
        }
    }

    override fun playSong(song: Song, songs: ArrayList<Song>) {
        val sortedSongs = ArrayList(
            songs.sortedWith { left, right ->
                NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
            }
        )
        SongPlayerActivity.start(
            this,
            song,
            sortedSongs,
            SongPlayerActivity.QUEUE_SOURCE_FOLDER,
            currentFolderName.ifBlank { getString(R.string.song_player_queue_source_folder) }
        )
    }

    override fun removeSongItem(song: Song) {
        // Not implemented for folder view
    }

    override fun addToPlaylist(song: Song) {
        PlaylistPickerHelper.showPlaylistPicker(this, this, playlistRepository, song)
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_detail, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_add_all_to_playlist -> {
                val songs = songsAdapter?.songs ?: emptyList()
                if (songs.isNotEmpty()) {
                    val sortedSongs = songs.sortedWith { left, right ->
                        NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
                    }
                    PlaylistPickerHelper.addSongsToPlaylistByGroup(this, this, playlistRepository, sortedSongs, currentFolderName)
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun navigateToFolder(folderPath: String, folderName: String) {
        currentPath = folderPath
        currentFolderName = folderName
        updateTitleBar()
        loadFolderContent()
    }

    /**
     * 标题显示当前目录名，副标题显示上一级目录，让系统返回键「上一层」的行为可预期。
     */
    private fun updateTitleBar() {
        supportActionBar?.title = currentFolderName
        val rootPath = intent.getStringExtra(EXTRA_FOLDER_PATH).orEmpty()
        supportActionBar?.subtitle = if (currentPath != rootPath) {
            File(currentPath).parentFile?.name?.takeIf { it.isNotBlank() }
                ?.let { getString(R.string.folder_subtitle_parent, it) }
                ?: getString(R.string.folder_subtitle_depth, folderDepth(rootPath, currentPath) + 1)
        } else {
            null
        }
    }

    private fun folderDepth(rootPath: String, path: String): Int {
        val root = File(rootPath).absoluteFile
        val current = File(path).absoluteFile
        if (!current.path.startsWith(root.path)) return 0
        val relative = current.path.removePrefix(root.path).trim(File.separatorChar)
        return if (relative.isEmpty()) 0 else relative.count { it == File.separatorChar } + 1
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CURRENT_PATH, currentPath)
        outState.putString(STATE_CURRENT_FOLDER_NAME, currentFolderName)
    }

    private fun start(folderPath: String, folderName: String) {
        val intent = Intent(this, FolderActivity::class.java)
        intent.putExtra(EXTRA_FOLDER_PATH, folderPath)
        intent.putExtra(EXTRA_FOLDER_NAME, folderName)
        startActivity(intent)
        finish() // Replace current activity
    }

    companion object {
        const val EXTRA_FOLDER_PATH = "extra_folder_path"
        const val EXTRA_FOLDER_NAME = "extra_folder_name"
        private const val STATE_CURRENT_PATH = "state_current_path"
        private const val STATE_CURRENT_FOLDER_NAME = "state_current_folder_name"

        fun start(context: android.content.Context, folderPath: String, folderName: String) {
            val intent = Intent(context, FolderActivity::class.java)
            intent.putExtra(EXTRA_FOLDER_PATH, folderPath)
            intent.putExtra(EXTRA_FOLDER_NAME, folderName)
            context.startActivity(intent)
        }
    }

    inner class FoldersAdapter(
        private val onFolderClick: (String, String) -> Unit,
        private val onFolderLongClick: (String, String) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<FoldersAdapter.FolderViewHolder>() {

        var folders: List<Pair<String, String>> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): FolderViewHolder {
            val binding = com.android.musicplayer.databinding.ItemFolderBinding.inflate(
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

        inner class FolderViewHolder(private val binding: com.android.musicplayer.databinding.ItemFolderBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {

            fun bind(folder: Pair<String, String>) {
                binding.root.bindFolderIllustration(folder.second)
                binding.folderName.text = folder.second
                binding.folderPath.visibility = android.view.View.GONE
                binding.folderIcon.bindStoryCover(folder.second)

                binding.root.setOnClickListener {
                    onFolderClick(folder.first, folder.second)
                }

                binding.root.setOnLongClickListener {
                    onFolderLongClick(folder.first, folder.second)
                    true
                }

                binding.folderMore.setOnClickListener {
                    onFolderLongClick(folder.first, folder.second)
                }
            }
        }
    }

    private fun showFolderOptionsMenu(folderPath: String, folderName: String) {
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(folderName)
            .setItems(
                arrayOf(
                    getString(R.string.folder_action_add_to_playlist),
                    getString(R.string.folder_action_add_shortcut),
                    getString(R.string.folder_action_open),
                    getString(R.string.folder_action_mark)
                )
            ) { _, which ->
                when (which) {
                    0 -> {
                        // Add songs in this folder to playlist
                        addFolderSongsToPlaylist(folderPath, folderName)
                    }
                    1 -> {
                        // Add as shortcut
                        addFolderShortcut(folderPath, folderName)
                    }
                    2 -> {
                        // Open folder - navigate within same activity
                        navigateToFolder(folderPath, folderName)
                    }
                    3 -> editFolderProfile(folderPath, folderName)
                }
            }
            .show()
    }

    private fun editFolderProfile(folderPath: String, folderName: String) {
        lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) { folderProfileRepository.get(folderPath) }
            FolderProfileUi.showEditor(this@FolderActivity, folderName, profile) { category, tags ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        folderProfileRepository.setCategoryAndTags(folderPath, folderName, category, tags)
                    }
                    Toast.makeText(this@FolderActivity, R.string.cloud_folder_marked, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun addFolderSongsToPlaylist(folderPath: String, folderName: String) {
        val unknownArtist = getString(R.string.unknown_artist)
        lifecycleScope.launch {
            val songs = withContext(Dispatchers.IO) { collectFolderSongs(File(folderPath), unknownArtist) }
            if (songs.isEmpty()) {
                Toast.makeText(this@FolderActivity, R.string.folder_no_audio_files, Toast.LENGTH_SHORT).show()
                return@launch
            }
            PlaylistPickerHelper.addSongsToPlaylistByGroup(
                this@FolderActivity, this@FolderActivity, playlistRepository, songs, folderName
            )
        }
    }

    /** 递归收集目录下的音频文件；只在 IO 线程调用 */
    private fun collectFolderSongs(folder: File, unknownArtist: String): List<Song> {
        if (!folder.exists() || !folder.isDirectory) return emptyList()
        val songs = mutableListOf<Song>()

        fun collect(dir: File) {
            dir.listFiles()?.forEach { file ->
                if (file.isDirectory && !file.name.startsWith(".")) {
                    collect(file)
                } else if (file.isFile && isAudioFile(file)) {
                    songs.add(file.toFolderSong(unknownArtist))
                }
            }
        }

        collect(folder)
        return songs.sortedWith { left, right ->
            NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
        }
    }

    private fun addFolderShortcut(folderPath: String, folderName: String) {
        lifecycleScope.launch {
            try {
                // Check if shortcut already exists on IO thread
                val existingFolders = withContext(Dispatchers.IO) {
                    folderRepository.getAllFolders()
                }
                val existingShortcut = existingFolders.firstOrNull { folder: MusicFolder -> 
                    folder.path == folderPath && folder.isShortcut 
                }
                
                if (existingShortcut != null) {
                    Toast.makeText(this@FolderActivity, R.string.folder_shortcut_exists, Toast.LENGTH_SHORT).show()
                    return@launch
                }

                // Create shortcut folder
                val shortcut = MusicFolder(
                    path = folderPath,
                    name = folderName,
                    songCount = 0,
                    isShortcut = true,
                    parentPath = currentPath
                )
                
                // Insert folder on IO thread and wait for completion
                withContext(Dispatchers.IO) {
                    folderRepository.insertFolder(shortcut)
                }
                
                Toast.makeText(this@FolderActivity, R.string.folder_shortcut_added, Toast.LENGTH_SHORT).show()
                
                // Notify MainActivity to refresh folders immediately
                // Use LocalBroadcastManager for more reliable delivery if MainActivity is in foreground
                val refreshIntent = android.content.Intent("com.android.musicplayer.REFRESH_FOLDERS")
                sendBroadcast(refreshIntent)
                
                // Also send the general refresh broadcast as fallback
                sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA").setPackage(packageName))
            } catch (e: Exception) {
                Toast.makeText(
                    this@FolderActivity,
                    getString(R.string.folder_shortcut_failed, e.message.orEmpty()),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
