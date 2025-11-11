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
import org.koin.android.ext.android.inject
import java.io.File
import androidx.lifecycle.lifecycleScope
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderBinding.inflate(layoutInflater)
        setContentView(binding.root)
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

    private fun setupRecyclerViews() {
        songsAdapter = PlaylistAdapter(this)
        binding.contentFolder.songsRecyclerView.adapter = songsAdapter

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
        
        // Set maximum height for folders container dynamically based on screen size
        // Calculate max height as 40% of screen height, but not more than 400dp
        val displayMetrics = resources.displayMetrics
        val screenHeight = displayMetrics.heightPixels
        val maxHeightPx = (screenHeight * 0.4f).toInt().coerceAtMost(
            (400 * displayMetrics.density).toInt()
        )
        
        // Use ViewTreeObserver to set max height after layout
        binding.contentFolder.foldersContainer.viewTreeObserver.addOnGlobalLayoutListener(
            object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    binding.contentFolder.foldersContainer.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    val layoutParams = binding.contentFolder.foldersContainer.layoutParams
                    if (binding.contentFolder.foldersContainer.height > maxHeightPx) {
                        layoutParams.height = maxHeightPx
                        binding.contentFolder.foldersContainer.layoutParams = layoutParams
                    }
                }
            }
        )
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
            ?: emptyList()
        songsAdapter?.songs = audioFiles

        // Load subfolders
        val subfolders = folder.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.path to it.name }
            ?: emptyList()
        foldersAdapter?.folders = subfolders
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
        SongPlayerActivity.start(this, song, songs)
    }

    override fun removeSongItem(song: Song) {
        // Not implemented for folder view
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

                binding.root.setOnClickListener {
                    onFolderClick(folder.first, folder.second)
                }

                binding.root.setOnLongClickListener {
                    onFolderLongClick(folder.first, folder.second)
                    true
                }
            }
        }
    }

    private fun showFolderOptionsMenu(folderPath: String, folderName: String) {
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(folderName)
            .setItems(arrayOf("添加到快捷方式", "打开")) { _, which ->
                when (which) {
                    0 -> {
                        // Add as shortcut
                        addFolderShortcut(folderPath, folderName)
                    }
                    1 -> {
                        // Open folder - navigate within same activity
                        navigateToFolder(folderPath, folderName)
                    }
                }
            }
            .show()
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

