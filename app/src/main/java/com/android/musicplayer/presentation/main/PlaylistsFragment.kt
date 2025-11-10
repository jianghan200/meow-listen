package com.android.musicplayer.presentation.main

import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.utils.AlbumArtLoader
import coil.load
import java.io.File

class PlaylistsFragment : BaseTabFragment() {

    private var adapter: PlaylistsAdapter? = null
    private var listener: OnPlaylistAdapterListener? = null

    fun setListener(listener: OnPlaylistAdapterListener) {
        this.listener = listener
    }

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = PlaylistsAdapter(listener)
        return adapter!!
    }

    override fun loadData() {
        // Load playlists from ViewModel
        // For now, show all songs as a playlist
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentSongs = viewModel.songs.value ?: emptyList()
            updateSongs(currentSongs)
        }
    }

    fun updateSongs(songs: List<Song>) {
        adapter?.songs = songs
    }

    inner class PlaylistsAdapter(private val listener: OnPlaylistAdapterListener?) :
        RecyclerView.Adapter<PlaylistsAdapter.SongViewHolder>() {

        var songs: List<Song> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
            val binding = HolderSongBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SongViewHolder(binding)
        }

        override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
            holder.bind(songs[position])
        }

        override fun getItemCount(): Int = songs.size

        inner class SongViewHolder(private val binding: HolderSongBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(song: Song) {
                binding.musicItemNameTextView.text = song.title ?: ""
                binding.musicItemArtistTextView.text = song.artist ?: ""

                // 先显示占位符
                binding.musicItemAvatarImageView.setImageResource(
                    com.android.musicplayer.R.drawable.placeholder
                )

                // 如果有已存在的封面，直接显示
                if (!song.albumArt.isNullOrEmpty()) {
                    binding.musicItemAvatarImageView.load(File(song.albumArt)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } else {
                    // 异步加载专辑封面（只加载可见项）
                    val contentResolver: ContentResolver? = binding.root.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                        // 确保还是当前绑定的歌曲（防止 RecyclerView 复用导致的问题）
                        if (loadedSong.id == song.id && !albumArtPath.isNullOrEmpty()) {
                            binding.musicItemAvatarImageView.load(File(albumArtPath)) {
                                placeholder(com.android.musicplayer.R.drawable.placeholder)
                                error(com.android.musicplayer.R.drawable.placeholder)
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    listener?.playSong(song, ArrayList(songs))
                }

                binding.root.setOnLongClickListener {
                    listener?.removeSongItem(song)
                    true
                }
            }
        }
    }
}

