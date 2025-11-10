package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.Genre
import com.android.musicplayer.databinding.ItemGenreBinding

class GenresFragment : BaseTabFragment() {

    private var adapter: GenresAdapter? = null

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
        adapter?.genres = genres
    }

    inner class GenresAdapter : RecyclerView.Adapter<GenresAdapter.GenreViewHolder>() {

        var genres: List<Genre> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GenreViewHolder {
            val binding = ItemGenreBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return GenreViewHolder(binding)
        }

        override fun onBindViewHolder(holder: GenreViewHolder, position: Int) {
            holder.bind(genres[position])
        }

        override fun getItemCount(): Int = genres.size

        inner class GenreViewHolder(private val binding: ItemGenreBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(genre: Genre) {
                binding.genreName.text = genre.name
                binding.genreSubtitle.text = requireContext().getString(
                    com.android.musicplayer.R.string.songs_count,
                    genre.songCount
                )

                binding.genreIcon.setImageResource(
                    com.android.musicplayer.R.drawable.placeholder
                )

                binding.root.setOnClickListener {
                    com.android.musicplayer.presentation.genre.GenreActivity.start(
                        requireContext(),
                        genre
                    )
                }
            }
        }
    }
}

