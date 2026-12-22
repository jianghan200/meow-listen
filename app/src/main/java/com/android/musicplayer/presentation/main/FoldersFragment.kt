package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindCover
import com.android.musicplayer.presentation.bindFolderIllustration
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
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

    // 文件夹页的浮动按钮会压住列表底部，留出 96dp 的呼吸空间
    override val listBottomInset: Int = R.dimen.list_bottom_inset

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_folders_title to R.string.empty_folders_body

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
        adapter?.submitList(folders)
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    inner class FoldersAdapter(
        private val onFolderClick: (MusicFolder) -> Unit,
        private val onFolderLongClick: ((MusicFolder) -> Unit)? = null
    ) : ListAdapter<MusicFolder, FoldersAdapter.FolderViewHolder>(FolderDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
            val binding = ItemFolderBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(binding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class FolderViewHolder(private val binding: ItemFolderBinding) :
            RecyclerView.ViewHolder(binding.root) {

            /** 当前这一格绑定的文件夹路径，异步封面回调用它判断 ViewHolder 是否已被复用。 */
            private var boundFolderPath: String? = null

            fun bind(folder: MusicFolder) {
                boundFolderPath = folder.path
                binding.root.bindFolderIllustration(folder.name)

                // Show folder name with shortcut indicator
                val displayName = if (folder.isShortcut) "⭐ ${folder.name}" else folder.name
                binding.folderName.text = displayName
                binding.folderPath.text = itemView.context.getString(R.string.songs_count, folder.songCount)

                // Load folder cover art (like album) - get first song in folder
                val cover = binding.folderIcon.bindCover(folder.name, folder = true)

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
                    ) { _, albumArtPath ->
                        // Ensure it's still the same folder
                        if (boundFolderPath == folder.path && !albumArtPath.isNullOrEmpty()) {
                            binding.folderIcon.load(java.io.File(albumArtPath)) {
                                placeholder(cover)
                                error(cover)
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

    private object FolderDiff : DiffUtil.ItemCallback<MusicFolder>() {
        override fun areItemsTheSame(oldItem: MusicFolder, newItem: MusicFolder): Boolean =
            oldItem.path == newItem.path

        override fun areContentsTheSame(oldItem: MusicFolder, newItem: MusicFolder): Boolean =
            oldItem == newItem
    }
}
