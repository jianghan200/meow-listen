package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.displayArtist
import coil.load
import java.io.File

class SongsFragment : BaseTabFragment() {

    private var adapter: SongsAdapter? = null
    private var listener: OnPlaylistAdapterListener? = null
    private val playlistRepository: PlaylistRepository by inject()

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_songs_title to R.string.empty_songs_body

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
            if (mainActivity != null) {
                setListener(mainActivity)
            }
        }
    }

    fun updateSongs(songs: List<Song>) {
        adapter?.submitList(songs)
    }

    inner class SongsAdapter : ListAdapter<Song, SongsAdapter.SongViewHolder>(SongDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
            val binding = HolderSongBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SongViewHolder(binding)
        }

        override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class SongViewHolder(private val binding: HolderSongBinding) :
            RecyclerView.ViewHolder(binding.root) {

            /** 当前这一格绑定的歌曲 id，异步封面回调用它判断 ViewHolder 是否已被复用。 */
            private var boundSongId: String? = null

            fun bind(song: Song) {
                boundSongId = song.id
                binding.musicItemNameTextView.text = song.title ?: ""
                binding.musicItemArtistTextView.text = song.artist.displayArtist(binding.root.context)

                // 先显示占位符
                val cover = binding.musicItemAvatarImageView.bindStoryCover(song)

                // 如果有已存在的封面，直接显示
                if (!song.albumArt.isNullOrEmpty()) {
                    val nonNullAlbumArt: String = song.albumArt ?: ""
                    binding.musicItemAvatarImageView.load(File(nonNullAlbumArt)) {
                        placeholder(cover)
                        error(cover)
                    }
                } else {
                    // 异步加载专辑封面（只加载可见项）
                    val contentResolver: ContentResolver? = binding.root.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                        // 用 ViewHolder 记住的 id 比对，避免 RecyclerView 复用导致封面串行
                        if (boundSongId == loadedSong.id && !albumArtPath.isNullOrEmpty()) {
                            binding.musicItemAvatarImageView.load(File(albumArtPath)) {
                                placeholder(cover)
                                error(cover)
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    this@SongsFragment.listener?.playSong(song, ArrayList(currentList))
                }

                binding.root.setOnLongClickListener {
                    showSongOptionsMenu(song)
                    true
                }

                binding.songMore.setOnClickListener {
                    showSongOptionsMenu(song)
                }
            }
        }
    }

    private fun showSongOptionsMenu(song: Song) {
        val activity = activity as? MainActivity
        val viewModel = activity?.viewModel ?: return

        val menuItems = arrayOf(
            getString(if (song.isPinned) R.string.song_more_unpin else R.string.song_more_pin),
            getString(R.string.song_more_add_to_playlist),
            getString(R.string.song_more_delete)
        )

        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> viewModel.togglePinSong(song)
                    1 -> PlaylistPickerHelper.showPlaylistPicker(
                        requireContext(),
                        this,
                        playlistRepository,
                        song
                    )
                    2 -> confirmDeleteSong(song)
                }
            }
            .show()
    }

    private fun confirmDeleteSong(song: Song) {
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.song_delete_confirm_title)
            .setMessage(getString(R.string.song_delete_confirm_message, song.title ?: ""))
            .setPositiveButton(R.string.song_delete_confirm) { _, _ ->
                listener?.removeSongItem(song)
            }
            .setNegativeButton(R.string.song_delete_cancel, null)
            .show()
    }

    private object SongDiff : DiffUtil.ItemCallback<Song>() {
        override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem == newItem
    }
}
