package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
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

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_artists_title to R.string.empty_artists_desc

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
        adapter?.submitList(artists)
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

    inner class ArtistsAdapter : ListAdapter<Artist, ArtistsAdapter.ArtistViewHolder>(ArtistDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ArtistViewHolder {
            val binding = ItemArtistBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ArtistViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ArtistViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class ArtistViewHolder(private val binding: ItemArtistBinding) :
            RecyclerView.ViewHolder(binding.root) {

            /** 当前这一格绑定的艺术家名，异步封面回调用它判断 ViewHolder 是否已被复用。 */
            private var boundArtistName: String? = null

            fun bind(artist: Artist) {
                boundArtistName = artist.name
                binding.artistName.text = if (artist.name == "Unknown Artist") {
                    itemView.context.getString(R.string.unknown_artist)
                } else artist.name

                val subtitle = when {
                    artist.albumCount > 0 && artist.songCount > 0 -> {
                        requireContext().getString(
                            R.string.albums_and_songs,
                            artist.albumCount,
                            artist.songCount
                        )
                    }
                    artist.albumCount > 0 && artist.songCount == 0 -> {
                        requireContext().getString(
                            R.string.albums_no_songs,
                            artist.albumCount
                        )
                    }
                    artist.albumCount == 0 && artist.songCount > 0 -> {
                        requireContext().getString(
                            R.string.no_albums_songs,
                            artist.songCount
                        )
                    }
                    else -> requireContext().getString(R.string.no_albums)
                }
                binding.artistSubtitle.text = subtitle

                // 先显示缺省猫咪封面
                val cover = binding.artistIcon.bindStoryCover(artist.name)

                // 如果有已存在的封面，直接显示
                if (!artist.albumArt.isNullOrEmpty()) {
                    binding.artistIcon.load(File(artist.albumArt)) {
                        placeholder(cover)
                        error(cover)
                    }
                } else {
                    // 异步加载艺术家封面：获取该艺术家的第一首歌曲并加载其封面
                    val mainActivity = activity as? MainActivity
                    val firstSong = mainActivity?.viewModel?.songs?.value
                        ?.firstOrNull { it.artist == artist.name }

                    if (firstSong != null) {
                        val contentResolver: ContentResolver? = binding.root.context.contentResolver
                        AlbumArtLoader.loadAlbumArtAsync(firstSong, contentResolver) { _, albumArtPath ->
                            // 用 ViewHolder 记住的艺术家名比对，避免 RecyclerView 复用导致封面串行
                            if (boundArtistName == artist.name && !albumArtPath.isNullOrEmpty()) {
                                binding.artistIcon.load(File(albumArtPath)) {
                                    placeholder(cover)
                                    error(cover)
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

    private object ArtistDiff : DiffUtil.ItemCallback<Artist>() {
        override fun areItemsTheSame(oldItem: Artist, newItem: Artist): Boolean =
            oldItem.name == newItem.name

        override fun areContentsTheSame(oldItem: Artist, newItem: Artist): Boolean =
            oldItem == newItem
    }
}
