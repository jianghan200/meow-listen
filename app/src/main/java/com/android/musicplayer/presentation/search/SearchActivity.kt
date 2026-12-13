package com.android.musicplayer.presentation.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivitySearchBinding
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.utils.StatusBarUtils
import com.android.musicplayer.utils.ThemeManager
import com.android.player.BaseSongPlayerActivity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

private val SEARCH_SONG_DIFF = object : DiffUtil.ItemCallback<Song>() {
    override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean = oldItem.id == newItem.id
    override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean = oldItem == newItem
}

class SearchActivity : BaseSongPlayerActivity() {

    private lateinit var binding: ActivitySearchBinding
    private val getSongsUseCase: GetSongsUseCase by inject()
    private val adapter = SearchResultsAdapter { song ->
        SongPlayerActivity.start(
            this,
            song,
            ArrayList(allSongs.ifEmpty { listOf(song) }),
            SongPlayerActivity.QUEUE_SOURCE_ALL,
            getString(R.string.song_player_queue_source_all)
        )
    }
    private var allSongs: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySearchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )

        setupToolbar()
        setupSearchInput()
        setupResultsList()
        loadSongs()
    }

    override fun onResume() {
        super.onResume()
        focusSearchInput()
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayShowTitleEnabled(false)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }

    private fun setupResultsList() {
        binding.searchResultsRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.searchResultsRecyclerView.adapter = adapter
    }

    private fun setupSearchInput() {
        binding.searchClearButton.setOnClickListener {
            binding.searchEditText.text?.clear()
            focusSearchInput()
        }

        binding.searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateResults(s?.toString().orEmpty())
            }
        })

        binding.searchEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    private fun loadSongs() {
        lifecycleScope.launch {
            allSongs = withContext(Dispatchers.IO) {
                getSongsUseCase.getSongs()
            }.sortedWith(compareBy({ !it.isPinned }, { it.title.orEmpty() }))
            updateResults(binding.searchEditText.text?.toString().orEmpty())
        }
    }

    private fun updateResults(query: String) {
        val normalizedQuery = query.trim().lowercase()
        val results = if (normalizedQuery.isEmpty()) {
            allSongs
        } else {
            allSongs.filter { song ->
                song.title?.lowercase()?.contains(normalizedQuery) == true ||
                    song.artist?.lowercase()?.contains(normalizedQuery) == true ||
                    song.album?.lowercase()?.contains(normalizedQuery) == true
            }
        }

        adapter.submitList(results)
        binding.searchClearButton.visibility = if (query.isBlank()) View.GONE else View.VISIBLE
        binding.searchEmptyText.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE
        binding.searchEmptyText.text = if (allSongs.isEmpty()) {
            getString(R.string.no_songs)
        } else {
            getString(R.string.search_no_match)
        }
    }

    private fun focusSearchInput() {
        binding.searchEditText.post {
            binding.searchEditText.requestFocus()
            binding.searchEditText.setSelection(binding.searchEditText.text?.length ?: 0)
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(binding.searchEditText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(binding.searchEditText.windowToken, 0)
    }

    private class SearchResultsAdapter(
        private val onSongClick: (Song) -> Unit
    ) : ListAdapter<Song, SearchResultsAdapter.SearchViewHolder>(SEARCH_SONG_DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchViewHolder {
            val binding = HolderSongBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SearchViewHolder(binding, onSongClick)
        }

        override fun onBindViewHolder(holder: SearchViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        private class SearchViewHolder(
            private val binding: HolderSongBinding,
            private val onSongClick: (Song) -> Unit
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(song: Song) {
                binding.musicItemNameTextView.text = song.title.orEmpty()
                binding.musicItemArtistTextView.text = song.artist.orEmpty()
                binding.songMore.visibility = View.GONE

                if (!song.albumArt.isNullOrEmpty()) {
                    binding.musicItemAvatarImageView.load(File(song.albumArt ?: "")) {
                        placeholder(R.drawable.ic_launcher_cat_tile)
                        error(R.drawable.ic_launcher_cat_tile)
                    }
                } else {
                    binding.musicItemAvatarImageView.setImageResource(R.drawable.ic_launcher_cat_tile)
                }

                binding.root.setOnClickListener {
                    onSongClick(song)
                }
            }
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, SearchActivity::class.java))
        }
    }
}
