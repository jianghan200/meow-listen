package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Genre
import com.android.musicplayer.databinding.ItemGenreBinding
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject

class GenresFragment : BaseTabFragment() {

    private var adapter: GenresAdapter? = null
    private val playlistRepository: PlaylistRepository by inject()

    override fun emptyStateText(): Pair<Int, Int> =
        R.string.empty_genres_title to R.string.empty_genres_desc

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = GenresAdapter()
        return adapter!!
    }

    override fun loadData() {
        // Load genres from ViewModel
        val mainActivity = activity as? MainActivity
        val viewModel = mainActivity?.viewModel
        if (viewModel != null) {
            // 获取当前数据并更新
            val currentGenres = viewModel.genres.value ?: emptyList()
            updateGenres(currentGenres)
        }
    }

    fun updateGenres(genres: List<Genre>) {
        adapter?.submitList(genres)
    }

    private fun addGenreToPlaylist(genre: Genre) {
        val mainActivity = activity as? MainActivity
        val songs = mainActivity?.viewModel?.songs?.value
            ?.filter { it.genre == genre.name } ?: emptyList()
        if (songs.isNotEmpty()) {
            PlaylistPickerHelper.addSongsToPlaylistByGroup(
                requireContext(), this, playlistRepository, songs, genre.name
            )
        }
    }

    inner class GenresAdapter : ListAdapter<Genre, GenresAdapter.GenreViewHolder>(GenreDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GenreViewHolder {
            val binding = ItemGenreBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return GenreViewHolder(binding)
        }

        override fun onBindViewHolder(holder: GenreViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class GenreViewHolder(private val binding: ItemGenreBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(genre: Genre) {
                binding.genreName.text = if (genre.name == "Unknown Genre") {
                    itemView.context.getString(R.string.unknown_genre)
                } else genre.name
                binding.genreSubtitle.text = requireContext().getString(
                    R.string.songs_count,
                    genre.songCount
                )

                binding.genreIcon.bindStoryCover(genre.name)

                binding.root.setOnClickListener {
                    com.android.musicplayer.presentation.genre.GenreActivity.start(
                        requireContext(),
                        genre
                    )
                }

                binding.root.setOnLongClickListener {
                    addGenreToPlaylist(genre)
                    true
                }

                binding.genreMore.setOnClickListener {
                    addGenreToPlaylist(genre)
                }
            }
        }
    }

    private object GenreDiff : DiffUtil.ItemCallback<Genre>() {
        override fun areItemsTheSame(oldItem: Genre, newItem: Genre): Boolean =
            oldItem.name == newItem.name

        override fun areContentsTheSame(oldItem: Genre, newItem: Genre): Boolean =
            oldItem == newItem
    }
}
