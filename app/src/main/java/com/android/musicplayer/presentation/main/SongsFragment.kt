package com.android.musicplayer.presentation.main

import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject
import com.android.musicplayer.utils.AlbumArtLoader
import coil.load
import java.io.File

class SongsFragment : BaseTabFragment() {

    private var adapter: SongsAdapter? = null
    private var listener: OnPlaylistAdapterListener? = null
    private val playlistRepository: PlaylistRepository by inject()

    fun setListener(listener: OnPlaylistAdapterListener) {
        this.listener = listener
    }

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = SongsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load songs from ViewModel
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentSongs = viewModel.songs.value ?: emptyList()
            updateSongs(currentSongs)
        }
        // 确保 listener 被设置
        if (listener == null) {
            val mainActivity = activity as? MainActivity
            if (mainActivity != null) {
                setListener(mainActivity)
            }
        }
    }

    fun updateSongs(songs: List<Song>) {
        adapter?.songs = songs
    }

    inner class SongsAdapter() :
        RecyclerView.Adapter<SongsAdapter.SongViewHolder>() {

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
                    com.android.musicplayer.R.drawable.ic_meow_cat
                )

                // 如果有已存在的封面，直接显示
                if (!song.albumArt.isNullOrEmpty()) {
                    val nonNullAlbumArt: String = song.albumArt ?: ""
                    binding.musicItemAvatarImageView.load(File(nonNullAlbumArt)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.ic_meow_cat)
                    }
                } else {
                    // 异步加载专辑封面（只加载可见项）
                    val contentResolver: ContentResolver? = binding.root.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                        // 确保还是当前绑定的歌曲（防止 RecyclerView 复用导致的问题）
                        if (loadedSong.id == song.id && !albumArtPath.isNullOrEmpty()) {
                            binding.musicItemAvatarImageView.load(File(albumArtPath)) {
                                placeholder(com.android.musicplayer.R.drawable.placeholder)
                                error(com.android.musicplayer.R.drawable.ic_meow_cat)
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    this@SongsFragment.listener?.playSong(song, ArrayList(this@SongsAdapter.songs))
                }

                binding.root.setOnLongClickListener {
                    showSongOptionsMenu(song)
                    true
                }
            }
        }
    }

    private fun showSongOptionsMenu(song: Song) {
        val activity = activity as? com.android.musicplayer.presentation.main.MainActivity
        val viewModel = activity?.viewModel ?: return

        val menuItems = arrayOf(
            if (song.isPinned) "取消置顶" else "置顶",
            "添加到播放列表",
            "删除"
        )

        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> {
                        // Toggle pin
                        viewModel.togglePinSong(song)
                    }
                    1 -> {
                        // Add to playlist
                        PlaylistPickerHelper.showPlaylistPicker(requireContext(), this, playlistRepository, song)
                    }
                    2 -> {
                        // Delete
                        listener?.removeSongItem(song)
                    }
                }
            }
            .show()
    }
}
