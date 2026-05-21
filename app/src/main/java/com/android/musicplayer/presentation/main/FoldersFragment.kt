package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ItemFolderBinding
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.utils.PlaylistPickerHelper
import org.koin.android.ext.android.inject
import android.content.ContentResolver
import coil.load

class FoldersFragment : BaseTabFragment() {

    private var adapter: FoldersAdapter? = null
    var onFolderClick: ((MusicFolder) -> Unit)? = null
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = FoldersAdapter(
            onFolderClick = { folder ->
                if (onFolderClick != null) {
                    onFolderClick?.invoke(folder)
                } else {
                    val context = this@FoldersFragment.context
                    if (context != null) {
                        com.android.musicplayer.presentation.folder.FolderActivity.start(
                            context,
                            folder.path,
                            folder.name
                        )
                    }
                }
            },
            onFolderLongClick = { folder ->
                val mainActivity = activity as? MainActivity
                val songs = mainActivity?.viewModel?.songs?.value?.filter { song ->
                    val songFile = java.io.File(song.path)
                    val folderFile = java.io.File(folder.path)
                    songFile.parent == folderFile.absolutePath ||
                        songFile.absolutePath.startsWith(folderFile.absolutePath)
                } ?: emptyList()
                if (songs.isNotEmpty()) {
                    PlaylistPickerHelper.addSongsToPlaylistByGroup(
                        requireContext(), this@FoldersFragment, playlistRepository, songs, folder.name
                    )
                }
            }
        )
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
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    inner class FoldersAdapter(
        private val onFolderClick: (MusicFolder) -> Unit,
        private val onFolderLongClick: ((MusicFolder) -> Unit)? = null
    ) :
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

                binding.root.setOnLongClickListener {
                    onFolderLongClick?.invoke(folder)
                    true
                }

                binding.folderMore.setOnClickListener {
                    // Route to long-click handler for add-to-playlist
                    onFolderLongClick?.invoke(folder)
                }
            }
        }
    }
}
