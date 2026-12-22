package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Album
import com.android.musicplayer.databinding.ItemAlbumBinding
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject
import coil.load
import java.io.File

class AlbumsFragment : BaseTabFragment() {

    private var adapter: AlbumsAdapter? = null
    private val playlistRepository: PlaylistRepository by inject()

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_albums_title to R.string.empty_albums_desc

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = AlbumsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load albums from ViewModel
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentAlbums = viewModel.albums.value ?: emptyList()
            updateAlbums(currentAlbums)
        }
    }

    fun updateAlbums(albums: List<Album>) {
        adapter?.submitList(albums)
    }

    private fun addAlbumToPlaylist(album: Album) {
        val mainActivity = activity as? MainActivity
        val songs = mainActivity?.viewModel?.songs?.value
            ?.filter { it.album == album.name } ?: emptyList()
        if (songs.isNotEmpty()) {
            PlaylistPickerHelper.addSongsToPlaylistByGroup(
                requireContext(), this, playlistRepository, songs, album.name
            )
        }
    }

    inner class AlbumsAdapter : ListAdapter<Album, AlbumsAdapter.AlbumViewHolder>(AlbumDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
            val binding = ItemAlbumBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return AlbumViewHolder(binding)
        }

        override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class AlbumViewHolder(private val binding: ItemAlbumBinding) :
            RecyclerView.ViewHolder(binding.root) {

            /** 当前这一格绑定的专辑名，异步封面回调用它判断 ViewHolder 是否已被复用。 */
            private var boundAlbumName: String? = null

            fun bind(album: Album) {
                boundAlbumName = album.name
                binding.albumName.text = if (album.name == "Unknown Album") {
                    itemView.context.getString(R.string.unknown_album)
                } else album.name
                binding.albumSubtitle.text = if (album.songCount > 0) {
                    requireContext().getString(R.string.songs_count, album.songCount)
                } else {
                    requireContext().getString(R.string.no_songs)
                }

                // 先显示缺省猫咪封面
                val cover = binding.albumArt.bindStoryCover(album.name)

                // 如果有已存在的封面，直接显示
                if (!album.albumArt.isNullOrEmpty()) {
                    binding.albumArt.load(File(album.albumArt)) {
                        placeholder(cover)
                        error(cover)
                    }
                } else {
                    // 异步加载专辑封面：获取该专辑的第一首歌曲并加载其封面
                    val mainActivity = activity as? MainActivity
                    val firstSong = mainActivity?.viewModel?.songs?.value
                        ?.firstOrNull { it.album == album.name }

                    if (firstSong != null) {
                        val contentResolver: ContentResolver? = binding.root.context.contentResolver
                        AlbumArtLoader.loadAlbumArtAsync(firstSong, contentResolver) { _, albumArtPath ->
                            // 用 ViewHolder 记住的专辑名比对，避免 RecyclerView 复用导致封面串行
                            if (boundAlbumName == album.name && !albumArtPath.isNullOrEmpty()) {
                                binding.albumArt.load(File(albumArtPath)) {
                                    placeholder(cover)
                                    error(cover)
                                }
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    com.android.musicplayer.presentation.album.AlbumActivity.start(
                        requireContext(),
                        album
                    )
                }

                binding.root.setOnLongClickListener {
                    addAlbumToPlaylist(album)
                    true
                }

                binding.albumMore.setOnClickListener {
                    addAlbumToPlaylist(album)
                }
            }
        }
    }

    private object AlbumDiff : DiffUtil.ItemCallback<Album>() {
        override fun areItemsTheSame(oldItem: Album, newItem: Album): Boolean =
            oldItem.name == newItem.name

        override fun areContentsTheSame(oldItem: Album, newItem: Album): Boolean =
            oldItem == newItem
    }
}
