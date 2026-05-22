package com.android.musicplayer.presentation.folder

import android.content.Intent
import android.os.Bundle
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ActivityFolderBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.player.BaseSongPlayerActivity
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.PlaylistPickerHelper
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupStatusBar()
        setSupportActionBar(binding.toolbar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Get folder path from intent
        currentPath = intent.getStringExtra(EXTRA_FOLDER_PATH) ?: ""
        currentFolderName = intent.getStringExtra(EXTRA_FOLDER_NAME) ?: File(currentPath).name

        if (currentPath.isEmpty()) {
            finish()
            return
        }

        supportActionBar?.title = currentFolderName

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
            toggleSection(binding.contentFolder.foldersRecyclerView, binding.contentFolder.foldersToggle)
        }
        binding.contentFolder.songsHeader.setOnClickListener {
            toggleSection(binding.contentFolder.songsRecyclerView, binding.contentFolder.songsToggle)
        }
    }

    private fun toggleSection(list: android.view.View, toggle: android.view.View) {
        val expanded = list.visibility == android.view.View.VISIBLE
        list.visibility = if (expanded) android.view.View.GONE else android.view.View.VISIBLE
        toggle.animate()
            .rotation(if (expanded) 0f else 180f)
            .setDuration(160L)
            .start()
    }

    private fun loadFolderContent() {
        val folder = File(currentPath)
        if (!folder.exists() || !folder.isDirectory) {
            return
        }

        // Load songs in this folder (non-recursive) - only list files, don't scan
        val audioFiles = folder.listFiles()
            ?.filter { it.isFile && isAudioFile(it) }
            ?.map { file ->
                // Create Song object from file without full scan
                val path = try {
                    file.canonicalPath
                } catch (e: Exception) {
                    file.absolutePath
                }
                val fileName = file.nameWithoutExtension
                val parts = fileName.split(" - ", limit = 2)
                val artist = if (parts.size > 1) parts[0].trim() else null
                val title = if (parts.size > 1) parts[1].trim() else parts[0].trim()
                
                Song(
                    id = path.hashCode().toString(),
                    title = title,
                    artist = artist ?: "Unknown Artist",
                    path = path,
                    albumArt = null,
                    album = null,
                    genre = null
                )
            }
            ?.sortedWith { left, right ->
                NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
            }
            ?: emptyList()
        songsAdapter?.songs = audioFiles.map { song ->
            song.copy(title = song.pathFileNameWithoutExtension())
        }
        // Show empty state if no songs
        binding.contentFolder.songsEmptyText.visibility = if (audioFiles.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        binding.contentFolder.songsRecyclerView.visibility = if (audioFiles.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE

        // Load subfolders
        val subfolders = folder.listFiles()
            // Only show directories not starting with '.'
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.map { it.path to it.name }
            ?.sortedWith { left, right ->
                NaturalNameComparator.compare(left.second, right.second)
            }
            ?: emptyList()
        foldersAdapter?.folders = subfolders
        // Hide folders section entirely if no subfolders
        val foldersSectionVisibility = if (subfolders.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        binding.contentFolder.foldersHeader.visibility = foldersSectionVisibility
        binding.contentFolder.foldersRecyclerView.visibility = foldersSectionVisibility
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

    private fun Song.pathFileNameWithoutExtension(): String {
        val fileName = try {
            File(path).name
        } catch (e: Exception) {
            path
        }
        return fileName.substringBeforeLast('.')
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
        supportActionBar?.title = folderName
        loadFolderContent()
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
                binding.folderName.text = folder.second
                binding.folderPath.text = folder.first
                binding.folderIcon.setImageResource(R.drawable.ic_meow_folder_cat)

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
            .setItems(arrayOf("添加到播放列表", "添加到快捷方式", "打开")) { _, which ->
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
                }
            }
            .show()
    }

    private fun addFolderSongsToPlaylist(folderPath: String, folderName: String) {
        val folder = File(folderPath)
        if (!folder.exists() || !folder.isDirectory) return

        // Recursively collect all audio files in this folder
        val songs = mutableListOf<com.android.musicplayer.data.model.Song>()
        fun collectSongs(dir: File) {
            dir.listFiles()?.forEach { file ->
                if (file.isDirectory && !file.name.startsWith(".")) {
                    collectSongs(file)
                } else if (file.isFile && isAudioFile(file)) {
                    val path = try { file.canonicalPath } catch (e: Exception) { file.absolutePath }
                    val fileName = file.nameWithoutExtension
                    val parts = fileName.split(" - ", limit = 2)
                    val artist = if (parts.size > 1) parts[0].trim() else null
                    val title = if (parts.size > 1) parts[1].trim() else parts[0].trim()
                    songs.add(
                        com.android.musicplayer.data.model.Song(
                            id = path.hashCode().toString(),
                            title = title,
                            artist = artist ?: "Unknown Artist",
                            path = path,
                            albumArt = null,
                            album = null,
                            genre = null
                        )
                    )
                }
            }
        }
        collectSongs(folder)
        songs.sortWith { left, right ->
            NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
        }

        if (songs.isNotEmpty()) {
            PlaylistPickerHelper.addSongsToPlaylistByGroup(
                this, this, playlistRepository, songs, folderName
            )
        } else {
            android.widget.Toast.makeText(this, "文件夹内没有歌曲", android.widget.Toast.LENGTH_SHORT).show()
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
                    android.widget.Toast.makeText(this@FolderActivity, "快捷方式已存在", android.widget.Toast.LENGTH_SHORT).show()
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
                
                android.widget.Toast.makeText(this@FolderActivity, "已添加到快捷方式", android.widget.Toast.LENGTH_SHORT).show()
                
                // Notify MainActivity to refresh folders immediately
                // Use LocalBroadcastManager for more reliable delivery if MainActivity is in foreground
                val refreshIntent = android.content.Intent("com.android.musicplayer.REFRESH_FOLDERS")
                sendBroadcast(refreshIntent)
                
                // Also send the general refresh broadcast as fallback
                sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA"))
            } catch (e: Exception) {
                android.widget.Toast.makeText(this@FolderActivity, "添加失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
