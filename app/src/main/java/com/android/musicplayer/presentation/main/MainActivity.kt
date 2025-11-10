package com.android.musicplayer.presentation.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityMainBinding
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.settings.SettingsActivity
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.player.BaseSongPlayerActivity
import com.google.android.material.tabs.TabLayoutMediator
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class MainActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var pagerAdapter: MainPagerAdapter
    private val viewModel: MainViewModel by viewModel()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupToolbar()
        setupViewPager()
        setupFAB()
        setupMiniPlayer()
        setupObservers()
    }

    private val refreshReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (intent?.action == "com.android.musicplayer.REFRESH_DATA") {
                viewModel.loadData()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.loadData()
        
        // Register broadcast receiver to listen for data refresh
        val filter = android.content.IntentFilter("com.android.musicplayer.REFRESH_DATA")
        registerReceiver(refreshReceiver, filter)
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(refreshReceiver)
        } catch (e: Exception) {
            // Receiver not registered, ignore
        }
    }

    private fun setupToolbar() {
        binding.toolbar.setTitle("")
        setSupportActionBar(binding.toolbar)

        binding.searchButton.setOnClickListener {
            showSearchDialog()
        }

        binding.menuButton.setOnClickListener {
            // TODO: Implement menu
        }

        binding.moreOptionsButton.setOnClickListener {
            val intent = Intent(this, SettingsActivity::class.java)
            startActivity(intent)
        }
    }

    private fun setupViewPager() {
        pagerAdapter = MainPagerAdapter(this)
        binding.viewPager.adapter = pagerAdapter

        TabLayoutMediator(binding.tabLayout, binding.viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> getString(R.string.tab_songs)
                1 -> getString(R.string.tab_albums)
                2 -> getString(R.string.tab_artists)
                3 -> getString(R.string.tab_genres)
                4 -> getString(R.string.tab_playlists)
                5 -> getString(R.string.tab_folders)
                else -> ""
            }
        }.attach()

        // Set listeners for fragments
        setupFragmentListeners()
    }

    private fun setupFragmentListeners() {
        // Listeners will be set when fragments are created
        binding.viewPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateFragmentListeners()
            }
        })
        updateFragmentListeners()
    }

    private fun updateFragmentListeners() {
        val currentPosition = binding.viewPager.currentItem
        // Set listener for SongsFragment
        if (currentPosition == 0 || true) {
            val songsFragment = getFragmentAt(0) as? SongsFragment
            songsFragment?.setListener(this)
        }

        // Set listener for PlaylistsFragment
        val playlistsFragment = getFragmentAt(4) as? PlaylistsFragment
        playlistsFragment?.setListener(this)

        // Set folder click listener
        val foldersFragment = getFragmentAt(5) as? FoldersFragment
        foldersFragment?.onFolderClick = { folder ->
            // Navigate to folder detail
            viewModel.loadFolderSongs(folder)
        }
    }

    private fun setupFAB() {
        binding.fabShuffle.setOnClickListener {
            viewModel.shuffleAllSongs()
        }
    }

    private fun setupMiniPlayer() {
        binding.miniPlayer.miniPlayerContainer.setOnClickListener {
            // Navigate to full player
            val currentSong = songPlayerViewModel.mediaItemData.value
            if (currentSong != null) {
                // TODO: Navigate to SongPlayerActivity with current song
            }
        }

        binding.miniPlayer.miniPlayerPlayPause.setOnClickListener {
            if (songPlayerViewModel.isPlayingData.value == true) {
                pause()
            } else {
                // Resume playing - toggle will handle this
                toggle()
            }
        }

        binding.miniPlayer.miniPlayerNext.setOnClickListener {
            next()
        }
    }

    private fun setupObservers() {
        viewModel.songs.observe(this, Observer { songs ->
            updateFragments(songs)
            // Albums, artists, and genres are automatically updated in ViewModel
            // when songs change, but we need to ensure fragments are updated
        })

        viewModel.albums.observe(this, Observer { albums ->
            val albumsFragment = getFragmentAt(1) as? AlbumsFragment
            albumsFragment?.updateAlbums(albums)
        })

        viewModel.artists.observe(this, Observer { artists ->
            val artistsFragment = getFragmentAt(2) as? ArtistsFragment
            artistsFragment?.updateArtists(artists)
        })

        viewModel.genres.observe(this, Observer { genres ->
            val genresFragment = getFragmentAt(3) as? GenresFragment
            genresFragment?.updateGenres(genres)
        })

        viewModel.folders.observe(this, Observer { folders ->
            val foldersFragment = getFragmentAt(5) as? FoldersFragment
            foldersFragment?.updateFolders(folders)
        })

        // Observe player state
        songPlayerViewModel.mediaItemData.observe(this, Observer { mediaItem ->
            updateMiniPlayer(mediaItem)
        })

        songPlayerViewModel.isPlayingData.observe(this, Observer { isPlaying ->
            updateMiniPlayerPlayButton(isPlaying)
        })

        songPlayerViewModel.songPositionData.observe(this, Observer { position ->
            songPlayerViewModel.songDurationData.value?.let { duration ->
                if (duration > 0) {
                    val progress = (position * 100 / duration).toInt()
                    binding.miniPlayer.miniPlayerProgress.progress = progress
                }
            }
        })
    }

    private fun updateFragments(songs: List<Song>) {
        val songsFragment = getFragmentAt(0) as? SongsFragment
        songsFragment?.updateSongs(songs)

        val playlistsFragment = getFragmentAt(4) as? PlaylistsFragment
        playlistsFragment?.updateSongs(songs)
    }

    private fun getFragmentAt(position: Int): BaseTabFragment? {
        // ViewPager2 creates fragments with tags like "f0", "f1", etc.
        return try {
            val fragment = supportFragmentManager.findFragmentByTag("f$position")
            fragment as? BaseTabFragment
        } catch (e: Exception) {
            null
        }
    }

    private fun updateMiniPlayer(mediaItem: com.google.android.exoplayer2.MediaItem?) {
        if (mediaItem != null) {
            binding.miniPlayer.miniPlayerContainer.visibility = View.VISIBLE
            binding.miniPlayer.miniPlayerTitle.text = mediaItem.mediaMetadata.albumTitle?.toString() ?: ""
            binding.miniPlayer.miniPlayerArtist.text = mediaItem.mediaMetadata.albumArtist?.toString() 
                ?: getString(R.string.unknown_artist)
        } else {
            binding.miniPlayer.miniPlayerContainer.visibility = View.GONE
        }
    }

    private fun updateMiniPlayerPlayButton(isPlaying: Boolean) {
        binding.miniPlayer.miniPlayerPlayPause.setImageResource(
            if (isPlaying) {
                R.drawable.baseline_pause_24
            } else {
                R.drawable.baseline_play_arrow_24
            }
        )
    }

    override fun playSong(song: Song, songs: ArrayList<Song>) {
        SongPlayerActivity.start(this, song, songs)
    }

    override fun removeSongItem(song: Song) {
        viewModel.removeSong(song)
    }

    private fun showSearchDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_search, null)
        val searchEditText = dialogView.findViewById<android.widget.EditText>(R.id.search_edit_text)
        val resultsRecyclerView = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.search_results_recycler_view)
        
        val searchAdapter = SearchResultsAdapter { song ->
            // Play the selected song
            val allSongs = viewModel.songs.value ?: emptyList()
            playSong(song, allSongs as ArrayList<Song>)
        }
        
        resultsRecyclerView.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        resultsRecyclerView.adapter = searchAdapter
        
        // Perform search as user types
        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val query = s?.toString()?.trim() ?: ""
                if (query.isNotEmpty()) {
                    val results = viewModel.searchSongs(query)
                    searchAdapter.songs = results
                } else {
                    searchAdapter.songs = emptyList()
                }
            }
        })
        
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("搜索歌曲")
            .setView(dialogView)
            .setNegativeButton("关闭", null)
            .create()
        
        dialog.show()
    }

    inner class SearchResultsAdapter(
        private val onSongClick: (Song) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<SearchResultsAdapter.SearchViewHolder>() {

        var songs: List<Song> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): SearchViewHolder {
            val binding = HolderSongBinding.inflate(
                android.view.LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SearchViewHolder(binding)
        }

        override fun onBindViewHolder(holder: SearchViewHolder, position: Int) {
            holder.bind(songs[position])
        }

        override fun getItemCount(): Int = songs.size

        inner class SearchViewHolder(private val binding: HolderSongBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {

            fun bind(song: Song) {
                binding.musicItemNameTextView.text = song.title ?: ""
                binding.musicItemArtistTextView.text = song.artist ?: ""

                song.albumArt?.let { nonNullImage ->
                    binding.musicItemAvatarImageView.load(File(nonNullImage)) {
                        placeholder(R.drawable.placeholder)
                        error(R.drawable.placeholder)
                    }
                } ?: run {
                    binding.musicItemAvatarImageView.setImageResource(
                        R.drawable.placeholder
                    )
                }

                binding.root.setOnClickListener {
                    onSongClick(song)
                }
            }
        }
    }
}

