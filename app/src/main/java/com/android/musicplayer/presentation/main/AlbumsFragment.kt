package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Album
import com.android.musicplayer.databinding.ItemAlbumBinding
import coil.load
import java.io.File

class AlbumsFragment : BaseTabFragment() {

    private var adapter: AlbumsAdapter? = null

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = AlbumsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load albums from ViewModel
    }

    fun updateAlbums(albums: List<Album>) {
        adapter?.albums = albums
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

                album.albumArt?.let { nonNullImage ->
                    binding.albumArt.load(File(nonNullImage)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } ?: run {
                    binding.albumArt.setImageResource(
                        com.android.musicplayer.R.drawable.placeholder
                    )
                }

                binding.root.setOnClickListener {
                    // Navigate to album detail
                }
            }
        }
    }
}

