package com.android.musicplayer.presentation.genre

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.Observer
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Genre
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityGenreBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import org.koin.androidx.viewmodel.ext.android.viewModel

class GenreActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityGenreBinding
    private var adapter: PlaylistAdapter? = null
    private val viewModel: GenreViewModel by viewModel()
    private var genre: Genre? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGenreBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Get genre from intent
        genre = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_GENRE, Genre::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_GENRE)
        }

        genre?.let {
            supportActionBar?.title = it.name
            viewModel.loadSongsByGenre(it.name)
        } ?: run {
            finish()
            return
        }

        adapter = PlaylistAdapter(this)
        binding.contentGenre.genreSongsRecyclerView.adapter = adapter

        viewModel.songs.observe(this, Observer { songs ->
            adapter?.songs = songs
        })
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    override fun onBackPressed() {
        supportFinishAfterTransition()
    }

    override fun playSong(song: Song, songs: ArrayList<Song>) {
        SongPlayerActivity.start(
            this,
            song,
            songs,
            SongPlayerActivity.QUEUE_SOURCE_GENRE,
            genre?.name
        )
    }

    override fun removeSongItem(song: Song) {
        // Not implemented for genre view
    }

    companion object {
        const val EXTRA_GENRE = "extra_genre"

        fun start(context: android.content.Context, genre: Genre) {
            val intent = Intent(context, GenreActivity::class.java)
            intent.putExtra(EXTRA_GENRE, genre)
            context.startActivity(intent)
        }
    }
}

