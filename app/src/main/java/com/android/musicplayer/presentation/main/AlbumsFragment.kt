package com.android.musicplayer.presentation.main

import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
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
        adapter?.albums = albums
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

    inner class AlbumsAdapter : RecyclerView.Adapter<AlbumsAdapter.AlbumViewHolder>() {

        var albums: List<Album> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
            val binding = ItemAlbumBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return AlbumViewHolder(binding)
        }

        override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
            holder.bind(albums[position])
        }

        override fun getItemCount(): Int = albums.size

        inner class AlbumViewHolder(private val binding: ItemAlbumBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(album: Album) {
                binding.albumName.text = album.name
                binding.albumSubtitle.text = if (album.songCount > 0) {
                    requireContext().getString(
                        com.android.musicplayer.R.string.songs_count,
                        album.songCount
                    )
                } else {
                    requireContext().getString(com.android.musicplayer.R.string.no_songs)
                }

                // 先显示占位符
                binding.albumArt.setImageResource(
                    com.android.musicplayer.R.drawable.placeholder
                )

                // 如果有已存在的封面，直接显示
                if (!album.albumArt.isNullOrEmpty()) {
                    binding.albumArt.load(File(album.albumArt)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } else {
                    // 异步加载专辑封面：获取该专辑的第一首歌曲并加载其封面
                    val mainActivity = activity as? MainActivity
                    val firstSong = mainActivity?.viewModel?.songs?.value
                        ?.firstOrNull { it.album == album.name }
                    
                    if (firstSong != null) {
                        val contentResolver: ContentResolver? = binding.root.context.contentResolver
                        AlbumArtLoader.loadAlbumArtAsync(firstSong, contentResolver) { song, albumArtPath ->
                            // 确保还是当前绑定的专辑（防止 RecyclerView 复用导致的问题）
                            if (song.album == album.name && !albumArtPath.isNullOrEmpty()) {
                                binding.albumArt.load(File(albumArtPath)) {
                                    placeholder(com.android.musicplayer.R.drawable.placeholder)
                                    error(com.android.musicplayer.R.drawable.placeholder)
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
}

