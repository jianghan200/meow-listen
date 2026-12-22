package com.android.musicplayer.presentation.artist

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.Observer
import com.android.musicplayer.presentation.bindCollection
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Artist
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityArtistBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.musicplayer.utils.StatusBarUtils
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.PlaylistRepository
import org.koin.android.ext.android.inject
import com.android.player.BaseSongPlayerActivity
import org.koin.androidx.viewmodel.ext.android.viewModel

class ArtistActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityArtistBinding
    private var adapter: PlaylistAdapter? = null
    private val viewModel: ArtistViewModel by viewModel()
    private val playlistRepository: PlaylistRepository by inject()
    private var artist: Artist? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityArtistBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Get artist from intent
        artist = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_ARTIST, Artist::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_ARTIST)
        }

        artist?.let {
            supportActionBar?.title = if (it.name == "Unknown Artist") getString(R.string.unknown_artist) else it.name
            viewModel.loadSongsByArtist(it.name)
        } ?: run {
            finish()
            return
        }

        adapter = PlaylistAdapter(this)
        adapter?.onSongLongClick = { song -> addToPlaylist(song) }
        adapter?.moreButtonClickListener = { song -> addToPlaylist(song) }
        binding.contentArtist.artistSongsRecyclerView.adapter = adapter

        viewModel.songs.observe(this, Observer { songs ->
            adapter?.songs = songs
            binding.contentArtist.collection.bindCollection(songs, ::playSong)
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
            SongPlayerActivity.QUEUE_SOURCE_ARTIST,
            supportActionBar?.title?.toString()
        )
    }

    override fun removeSongItem(song: Song) {
        // Not implemented for artist view
    }

    override fun addToPlaylist(song: Song) {
        PlaylistPickerHelper.showPlaylistPicker(this, this, playlistRepository, song)
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_detail, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_add_all_to_playlist -> {
                val songs = adapter?.songs ?: emptyList()
                if (songs.isNotEmpty()) {
                    PlaylistPickerHelper.addSongsToPlaylistByGroup(this, this, playlistRepository, songs, artist?.name ?: "Artist")
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    companion object {
        const val EXTRA_ARTIST = "extra_artist"

        fun start(context: android.content.Context, artist: Artist) {
            val intent = Intent(context, ArtistActivity::class.java)
            intent.putExtra(EXTRA_ARTIST, artist)
            context.startActivity(intent)
        }
    }
}

