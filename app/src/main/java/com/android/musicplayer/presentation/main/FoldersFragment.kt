package com.android.musicplayer.presentation.main

import android.content.Intent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ItemFolderBinding
import com.android.musicplayer.presentation.settings.SettingsActivity
import com.android.musicplayer.domain.repository.FolderRepository
import org.koin.android.ext.android.inject
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.content.ContentResolver
import coil.load

class FoldersFragment : BaseTabFragment() {

    private var adapter: FoldersAdapter? = null
    var onFolderClick: ((MusicFolder) -> Unit)? = null
    private val folderRepository: FolderRepository by inject()

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = FoldersAdapter { folder ->
            // Always try to use the click listener
            if (onFolderClick != null) {
                onFolderClick?.invoke(folder)
            } else {
                // Fallback: directly navigate if listener not set yet
                // This can happen if adapter is created before listener is set
                val context = this@FoldersFragment.context
                if (context != null) {
                    com.android.musicplayer.presentation.folder.FolderActivity.start(
                        context,
                        folder.path,
                        folder.name
                    )
                }
            }
        }
        return adapter!!
    }

    override fun loadData() {
        // Load folders from ViewModel
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentFolders = viewModel.folders.value ?: emptyList()
            updateFolders(currentFolders)
        }
    }

    fun updateFolders(folders: List<MusicFolder>) {
        adapter?.folders = folders
        // Ensure click listener is set when folders are updated
        ensureClickListener()
    }
    
    private fun ensureClickListener() {
        // Set click listener if not already set
        if (onFolderClick == null) {
            val mainActivity = activity as? MainActivity
            if (mainActivity != null) {
                onFolderClick = { folder ->
                    // Navigate to folder detail to view songs
                    com.android.musicplayer.presentation.folder.FolderActivity.start(
                        requireContext(),
                        folder.path,
                        folder.name
                    )
                }
            }
        }
    }
    
    override fun onResume() {
        super.onResume()
        // Ensure click listener is set when fragment becomes visible
        ensureClickListener()
        // Also reload data to ensure everything is up to date
        loadData()
    }

    inner class FoldersAdapter(private val onFolderClick: (MusicFolder) -> Unit) :
        RecyclerView.Adapter<FoldersAdapter.FolderViewHolder>() {

        var folders: List<MusicFolder> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
            val binding = ItemFolderBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(binding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(folders[position])
        }

        override fun getItemCount(): Int = folders.size

        inner class FolderViewHolder(private val binding: ItemFolderBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(folder: MusicFolder) {
                // Show folder name with shortcut indicator
                val displayName = if (folder.isShortcut) "⭐ ${folder.name}" else folder.name
                binding.folderName.text = displayName
                binding.folderPath.text = folder.path

                // Load folder cover art (like album) - get first song in folder
                binding.folderIcon.setImageResource(
                    com.android.musicplayer.R.drawable.ic_launcher_cat_tile
                )

                // Try to load cover art from first song in folder
                val mainActivity = activity as? MainActivity
                val firstSong = mainActivity?.viewModel?.songs?.value
                    ?.firstOrNull { song ->
                        val songFile = java.io.File(song.path)
                        val folderFile = java.io.File(folder.path)
                        songFile.parent == folderFile.absolutePath || 
                        songFile.absolutePath.startsWith(folderFile.absolutePath)
                    }

                if (firstSong != null) {
                    val contentResolver: ContentResolver? = binding.root.context.contentResolver
                    com.android.musicplayer.utils.AlbumArtLoader.loadAlbumArtAsync(
                        firstSong, 
                        contentResolver
                    ) { song, albumArtPath ->
                        // Ensure it's still the same folder
                        if (!albumArtPath.isNullOrEmpty()) {
                            binding.folderIcon.load(java.io.File(albumArtPath)) {
                                placeholder(com.android.musicplayer.R.drawable.ic_launcher_cat_tile)
                                error(com.android.musicplayer.R.drawable.ic_launcher_cat_tile)
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    onFolderClick(folder)
                }

                binding.folderMore.setOnClickListener {
                    // Show folder options menu
                    showFolderOptionsMenu(folder)
                }
            }

            private fun showFolderOptionsMenu(folder: MusicFolder) {
                val menuItems = if (folder.isShortcut) {
                    arrayOf("移除快捷方式", "打开设置")
                } else {
                    arrayOf("打开设置")
                }

                androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
                    .setTitle(folder.name)
                    .setItems(menuItems) { _, which ->
                        when {
                            folder.isShortcut && which == 0 -> {
                                // Remove shortcut
                                removeShortcut(folder)
                            }
                            else -> {
                                // Open settings
                                val intent = Intent(requireContext(), SettingsActivity::class.java)
                                startActivity(intent)
                            }
                        }
                    }
                    .show()
            }

            private fun removeShortcut(folder: MusicFolder) {
                val activity = activity as? MainActivity
                val viewModel = activity?.viewModel ?: return
                
                lifecycleScope.launch {
                    try {
                        folderRepository.deleteFolder(folder)
                        
                        // Refresh folders
                        viewModel.loadData()
                        
                        android.widget.Toast.makeText(
                            requireContext(),
                            "已移除快捷方式",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            requireContext(),
                            "移除失败: ${e.message}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }
}
