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
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.presentation.playlist.PlaylistDetailActivity
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class PlaylistsFragment : BaseTabFragment() {

    private var adapter: PlaylistsAdapter? = null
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
            adapter?.submitList(playlists)
        }
    }

    fun refreshPlaylists() {
        loadData()
    }

    inner class PlaylistsAdapter :
        ListAdapter<Playlist, PlaylistsAdapter.PlaylistViewHolder>(PlaylistDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
            val binding = ItemPlaylistBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return PlaylistViewHolder(binding)
        }

        override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
            holder.bind(getItem(position))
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

    private object PlaylistDiff : DiffUtil.ItemCallback<Playlist>() {
        override fun areItemsTheSame(oldItem: Playlist, newItem: Playlist): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Playlist, newItem: Playlist): Boolean =
            oldItem == newItem
    }
}
