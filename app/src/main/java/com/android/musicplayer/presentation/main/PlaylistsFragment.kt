package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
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

                song.albumArt?.let { nonNullImage ->
                    binding.musicItemAvatarImageView.load(File(nonNullImage)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } ?: run {
                    binding.musicItemAvatarImageView.setImageResource(
                        com.android.musicplayer.R.drawable.placeholder
                    )
                }

                binding.root.setOnClickListener {
                    listener?.playSong(song, songs as ArrayList<Song>)
                }

                binding.root.setOnLongClickListener {
                    listener?.removeSongItem(song)
                    true
                }
            }
        }
    }
}

