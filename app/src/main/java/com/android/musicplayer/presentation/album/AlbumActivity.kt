package com.android.musicplayer.presentation.album

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.Observer
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Album
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityAlbumBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.playlist.PlaylistAdapter
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import org.koin.androidx.viewmodel.ext.android.viewModel

class AlbumActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityAlbumBinding
    private var adapter: PlaylistAdapter? = null
    private val viewModel: AlbumViewModel by viewModel()
    private var album: Album? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAlbumBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Get album from intent
        album = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_ALBUM, Album::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_ALBUM)
        }

        album?.let {
            supportActionBar?.title = it.name
            viewModel.loadSongsByAlbum(it.name)
        } ?: run {
            finish()
            return
        }

        adapter = PlaylistAdapter(this)
        binding.contentAlbum.albumSongsRecyclerView.adapter = adapter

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
            SongPlayerActivity.QUEUE_SOURCE_ALBUM,
            album?.name
        )
    }

    override fun removeSongItem(song: Song) {
        // Not implemented for album view
    }

    companion object {
        const val EXTRA_ALBUM = "extra_album"

        fun start(context: android.content.Context, album: Album) {
            val intent = Intent(context, AlbumActivity::class.java)
            intent.putExtra(EXTRA_ALBUM, album)
            context.startActivity(intent)
        }
    }
}

