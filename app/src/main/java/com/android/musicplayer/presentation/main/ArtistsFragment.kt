package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Artist
import com.android.musicplayer.databinding.ItemArtistBinding
import coil.load
import java.io.File

class ArtistsFragment : BaseTabFragment() {

    private var adapter: ArtistsAdapter? = null

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = ArtistsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load artists from ViewModel
    }

    fun updateArtists(artists: List<Artist>) {
        adapter?.artists = artists
    }

    inner class ArtistsAdapter : RecyclerView.Adapter<ArtistsAdapter.ArtistViewHolder>() {

        var artists: List<Artist> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ArtistViewHolder {
            val binding = ItemArtistBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ArtistViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ArtistViewHolder, position: Int) {
            holder.bind(artists[position])
        }

        override fun getItemCount(): Int = artists.size

        inner class ArtistViewHolder(private val binding: ItemArtistBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(artist: Artist) {
                binding.artistName.text = artist.name
                
                val subtitle = when {
                    artist.albumCount > 0 && artist.songCount > 0 -> {
                        requireContext().getString(
                            com.android.musicplayer.R.string.albums_and_songs,
                            artist.albumCount,
                            artist.songCount
                        )
                    }
                    artist.albumCount > 0 && artist.songCount == 0 -> {
                        requireContext().getString(
                            com.android.musicplayer.R.string.albums_no_songs,
                            artist.albumCount
                        )
                    }
                    artist.albumCount == 0 && artist.songCount > 0 -> {
                        requireContext().getString(
                            com.android.musicplayer.R.string.no_albums_songs,
                            artist.songCount
                        )
                    }
                    else -> requireContext().getString(com.android.musicplayer.R.string.no_albums)
                }
                binding.artistSubtitle.text = subtitle

                artist.albumArt?.let { nonNullImage ->
                    binding.artistIcon.load(File(nonNullImage)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } ?: run {
                    binding.artistIcon.setImageResource(
                        com.android.musicplayer.R.drawable.placeholder
                    )
                }

                binding.root.setOnClickListener {
                    // Navigate to artist detail
                }
            }
        }
    }
}

