package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.databinding.ItemPlaylistBinding
import com.android.musicplayer.databinding.ItemPlaylistHintBinding
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.presentation.playlist.PlaylistDetailActivity
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class PlaylistsFragment : BaseTabFragment() {

    private var adapter: PlaylistsAdapter? = null

    sealed interface PlaylistRow {
        data class Entry(val playlist: Playlist) : PlaylistRow
        data object Hint : PlaylistRow
    }
    private val playlistRepository: PlaylistRepository by inject()

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_playlists_title to R.string.empty_playlists_desc

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = PlaylistsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load playlists from repository
        lifecycleScope.launch {
            val playlists = playlistRepository.getAllPlaylists()
            val rows = buildList {
                playlists.forEach { add(PlaylistRow.Entry(it)) }
                if (playlists.isNotEmpty() && playlists.all { it.songCount == 0 }) {
                    add(PlaylistRow.Hint)
                }
            }
            adapter?.submitList(rows)
        }
    }

    fun refreshPlaylists() {
        loadData()
    }

    inner class PlaylistsAdapter :
        ListAdapter<PlaylistRow, RecyclerView.ViewHolder>(PlaylistDiff) {

        override fun getItemViewType(position: Int): Int = when (getItem(position)) {
            is PlaylistRow.Entry -> TYPE_ENTRY
            PlaylistRow.Hint -> TYPE_HINT
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HINT) {
                HintViewHolder(ItemPlaylistHintBinding.inflate(inflater, parent, false))
            } else {
                PlaylistViewHolder(ItemPlaylistBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = getItem(position)) {
                is PlaylistRow.Entry -> (holder as PlaylistViewHolder).bind(row.playlist)
                PlaylistRow.Hint -> (holder as HintViewHolder).bind()
            }
        }

        inner class PlaylistViewHolder(private val binding: ItemPlaylistBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(playlist: Playlist) {
                binding.playlistName.text = playlist.name
                binding.playlistSubtitle.text = if (playlist.songCount > 0) {
                    requireContext().getString(R.string.songs_count, playlist.songCount)
                } else {
                    requireContext().getString(R.string.empty_playlist_subtitle)
                }

                binding.playlistIcon.bindStoryCover(playlist.name)

                binding.root.setOnClickListener {
                    PlaylistDetailActivity.start(requireContext(), playlist)
                }

                binding.playlistMore.setOnClickListener {
                    showPlaylistOptionsMenu(playlist)
                }
            }
        }

        inner class HintViewHolder(private val binding: ItemPlaylistHintBinding) :
            RecyclerView.ViewHolder(binding.root) {
            fun bind() {
                binding.playlistHintRoot.setOnClickListener {
                    (activity as? MainActivity)?.showCreatePlaylistDialog()
                }
            }
        }
    }

    private fun showPlaylistOptionsMenu(playlist: Playlist) {
        val menuItems = arrayOf("重命名", "删除")

        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> showRenamePlaylistDialog(playlist)
                    1 -> showDeletePlaylistDialog(playlist)
                }
            }
            .show()
    }

    private fun showRenamePlaylistDialog(playlist: Playlist) {
        val input = android.widget.EditText(requireContext())
        input.setText(playlist.name)
        input.hint = "播放列表名称"

        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle("重命名播放列表")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    lifecycleScope.launch {
                        val updatedPlaylist = playlist.copy(name = newName)
                        playlistRepository.updatePlaylist(updatedPlaylist)
                        refreshPlaylists()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showDeletePlaylistDialog(playlist: Playlist) {
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle("删除播放列表")
            .setMessage("确定要删除播放列表 \"${playlist.name}\" 吗？")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    playlistRepository.deletePlaylist(playlist.id)
                    refreshPlaylists()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private object PlaylistDiff : DiffUtil.ItemCallback<PlaylistRow>() {
        override fun areItemsTheSame(oldItem: PlaylistRow, newItem: PlaylistRow): Boolean = when {
            oldItem is PlaylistRow.Entry && newItem is PlaylistRow.Entry -> oldItem.playlist.id == newItem.playlist.id
            oldItem is PlaylistRow.Hint && newItem is PlaylistRow.Hint -> true
            else -> false
        }

        override fun areContentsTheSame(oldItem: PlaylistRow, newItem: PlaylistRow): Boolean =
            oldItem == newItem
    }

    private companion object {
        const val TYPE_ENTRY = 0
        const val TYPE_HINT = 1
    }
}
