package com.android.musicplayer.presentation.main

import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Artist
import com.android.musicplayer.databinding.ItemArtistBinding
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject
import coil.load
import java.io.File

class ArtistsFragment : BaseTabFragment() {

    private var adapter: ArtistsAdapter? = null
    private val playlistRepository: PlaylistRepository by inject()

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = ArtistsAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load artists from ViewModel
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentArtists = viewModel.artists.value ?: emptyList()
            updateArtists(currentArtists)
        }
    }

    fun updateArtists(artists: List<Artist>) {
        adapter?.artists = artists
    }

    private fun addArtistToPlaylist(artist: Artist) {
        val mainActivity = activity as? MainActivity
        val songs = mainActivity?.viewModel?.songs?.value
            ?.filter { it.artist == artist.name } ?: emptyList()
        if (songs.isNotEmpty()) {
            PlaylistPickerHelper.addSongsToPlaylistByGroup(
                requireContext(), this, playlistRepository, songs, artist.name
            )
        }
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

                // 先显示占位符
                binding.artistIcon.setImageResource(
                    com.android.musicplayer.R.drawable.placeholder
                )

                // 如果有已存在的封面，直接显示
                if (!artist.albumArt.isNullOrEmpty()) {
                    binding.artistIcon.load(File(artist.albumArt)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } else {
                    // 异步加载艺术家封面：获取该艺术家的第一首歌曲并加载其封面
                    val mainActivity = activity as? MainActivity
                    val firstSong = mainActivity?.viewModel?.songs?.value
                        ?.firstOrNull { it.artist == artist.name }
                    
                    if (firstSong != null) {
                        val contentResolver: ContentResolver? = binding.root.context.contentResolver
                        AlbumArtLoader.loadAlbumArtAsync(firstSong, contentResolver) { song, albumArtPath ->
                            // 确保还是当前绑定的艺术家（防止 RecyclerView 复用导致的问题）
                            if (song.artist == artist.name && !albumArtPath.isNullOrEmpty()) {
                                binding.artistIcon.load(File(albumArtPath)) {
                                    placeholder(com.android.musicplayer.R.drawable.placeholder)
                                    error(com.android.musicplayer.R.drawable.placeholder)
                                }
                            }
                        }
                    }
                }

                binding.root.setOnClickListener {
                    com.android.musicplayer.presentation.artist.ArtistActivity.start(
                        requireContext(),
                        artist
                    )
                }

                binding.root.setOnLongClickListener {
                    addArtistToPlaylist(artist)
                    true
                }

                binding.artistMore.setOnClickListener {
                    addArtistToPlaylist(artist)
                }
            }
        }
    }
}

