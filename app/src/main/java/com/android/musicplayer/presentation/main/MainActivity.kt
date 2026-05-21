package com.android.musicplayer.presentation.main

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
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
import org.koin.android.ext.android.inject
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.utils.MusicScanner
import com.android.musicplayer.utils.BackgroundMusicScanner
import com.android.musicplayer.utils.ThemeManager
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.util.concurrent.Executors
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class TabPosition(val position: Int) {
    HOME(0),
    FOLDERS(1),
    GROWTH(2),
    PLAYLISTS(3),
    SONGS(4),
    ALBUMS(5),
    ARTISTS(6),
    GENRES(7);
    
    companion object {
        fun fromPosition(position: Int): TabPosition? {
            return values().find { it.position == position }
        }
    }
}

class MainActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var pagerAdapter: MainPagerAdapter
    internal val viewModel: MainViewModel by viewModel()
    private val folderRepository: FolderRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()
    private val saveSongDataUseCase: SaveSongDataUseCase by inject()
    private val executorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    
    companion object {
        private const val PICK_FOLDER_KEY = 2018
        private const val REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE = 7031
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Apply theme before setting content view
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStatusBar()
        setupToolbar()
        setupViewPager()
        setupFAB()
        setupMiniPlayer()
        setupObservers()
        
        // Load data immediately in onCreate to ensure fragments can access cached data
        viewModel.loadData()
    }

    private fun setupStatusBar() {
        // Set status bar color to match AppBar background
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = getColor(R.color.appBarBackground)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(
                view.paddingLeft,
                statusBarInsets.top,
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        // Set status bar icon color based on theme using WindowInsetsControllerCompat
        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller?.isAppearanceLightStatusBars = !isDarkMode
    }

    private val refreshReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            when (intent?.action) {
                "com.android.musicplayer.REFRESH_FOLDERS" -> {
                    android.util.Log.d("MainActivity", "Received REFRESH_FOLDERS broadcast")
                    // Refresh only folders immediately
                    viewModel.loadFolders()
                    // Update folders fragment immediately when data is ready
                    // The observer will update the fragment automatically
                }
                "com.android.musicplayer.REFRESH_DATA" -> {
                    android.util.Log.d("MainActivity", "Received REFRESH_DATA broadcast")
                    viewModel.loadData()
                    // Update fragments after a delay to ensure data is loaded
                    // The observers will also update fragments when data changes
                    binding.viewPager.postDelayed({
                        updateAllFragments()
                    }, 200)
                }
                "com.android.musicplayer.LISTENING_PROGRESS" -> {
                    binding.root.postDelayed({
                        viewModel.loadListeningSummary()
                    }, 500)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Data is already loaded in onCreate, but refresh if needed
        // viewModel.loadData() // Commented out - data loaded in onCreate
        
        // Register broadcast receiver to listen for data refresh
        val filter = android.content.IntentFilter().apply {
            addAction("com.android.musicplayer.REFRESH_DATA")
            addAction("com.android.musicplayer.REFRESH_FOLDERS")
            addAction("com.android.musicplayer.LISTENING_PROGRESS")
        }
        registerReceiver(refreshReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        // Refresh folders data when returning from FolderActivity
        // This ensures shortcuts added in FolderActivity are visible immediately
        // Always refresh to ensure data is up-to-date (lightweight operation on background thread)
        viewModel.loadFolders()
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(refreshReceiver)
        } catch (e: Exception) {
            // Receiver not registered, ignore
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executorService.shutdown()
    }

    private fun setupToolbar() {
        binding.toolbar.setTitle("")
        setSupportActionBar(binding.toolbar)

        binding.searchButton.setOnClickListener {
            showSearchDialog()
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
            tab.text = when (TabPosition.fromPosition(position)) {
                TabPosition.HOME -> getString(R.string.tab_home)
                TabPosition.FOLDERS -> getString(R.string.tab_folders)
                TabPosition.GROWTH -> getString(R.string.tab_growth)
                TabPosition.ALBUMS -> getString(R.string.tab_albums)
                TabPosition.ARTISTS -> getString(R.string.tab_artists)
                TabPosition.GENRES -> getString(R.string.tab_genres)
                TabPosition.PLAYLISTS -> getString(R.string.tab_playlists)
                TabPosition.SONGS -> getString(R.string.tab_songs)
                else -> ""
            }
        }.attach()

        // Set listeners for fragments
        setupFragmentListeners()
        
        // Post a runnable to update fragments after ViewPager2 has created them
        binding.viewPager.post {
            updateAllFragments()
        }
    }

    private fun setupFragmentListeners() {
        // Listeners will be set when fragments are created
        binding.viewPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateFragmentListeners()
                updateFABForTab(position)
                // Update fragments when page is selected to ensure data is shown
                // Use post to ensure fragment is fully created, but don't delay too much
                binding.viewPager.post {
                    updateAllFragments()
                    // For folders tab, ensure click listener is set immediately
                    if (TabPosition.fromPosition(position) == TabPosition.FOLDERS) {
                        val foldersFragment = getFragmentAt(TabPosition.FOLDERS.position) as? FoldersFragment
                        foldersFragment?.onFolderClick = { folder ->
                            com.android.musicplayer.presentation.folder.FolderActivity.start(
                                this@MainActivity,
                                folder.path,
                                folder.name
                            )
                        }
                    }
                }
            }
        })
        updateFragmentListeners()
        updateFABForTab(binding.viewPager.currentItem)
    }

    private fun updateFragmentListeners() {
        val currentPosition = binding.viewPager.currentItem
        // Set listener for SongsFragment
        if (TabPosition.fromPosition(currentPosition) == TabPosition.SONGS || true) {
            val songsFragment = getFragmentAt(TabPosition.SONGS.position) as? SongsFragment
            songsFragment?.setListener(this)
        }

        // PlaylistsFragment now manages its own data, no need to set listener

        // Set folder click listener
        val foldersFragment = getFragmentAt(TabPosition.FOLDERS.position) as? FoldersFragment
        foldersFragment?.onFolderClick = { folder ->
            // Navigate to folder detail to view songs
            com.android.musicplayer.presentation.folder.FolderActivity.start(this, folder.path, folder.name)
        }
    }

    private fun setupFAB() {
        binding.fabShuffle.setOnClickListener {
            val currentPosition = binding.viewPager.currentItem
            when (TabPosition.fromPosition(currentPosition)) {
                TabPosition.PLAYLISTS -> {
                    // Playlists tab - create new playlist
                    showCreatePlaylistDialog()
                }
                TabPosition.FOLDERS -> {
                    // Folders tab - show add folder dialog with auto-scan
                    openFolderPickerForAutoScan()
                }
                else -> {
                    // Other tabs - shuffle songs
                    viewModel.shuffleAllSongs()
                }
            }
        }
    }

    private fun updateFABForTab(position: Int) {
        when (TabPosition.fromPosition(position)) {
            TabPosition.PLAYLISTS -> {
                // Playlists tab - show add icon
                binding.fabShuffle.setImageResource(R.drawable.ic_add_white_vector)
            }
            TabPosition.FOLDERS -> {
                // Folders tab - show add icon
                binding.fabShuffle.setImageResource(R.drawable.ic_add_white_vector)
            }
            TabPosition.HOME, TabPosition.GROWTH -> {
                binding.fabShuffle.setImageResource(R.drawable.ic_shuffle_white)
            }
            else -> {
                // Other tabs - show shuffle icon
                binding.fabShuffle.setImageResource(R.drawable.ic_shuffle_white)
            }
        }
    }

    private fun showCreatePlaylistDialog() {
        val input = EditText(this)
        input.hint = "播放列表名称"
        input.inputType = InputType.TYPE_CLASS_TEXT

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle("创建播放列表")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val playlistName = input.text.toString().trim()
                if (playlistName.isNotEmpty()) {
                    lifecycleScope.launch {
                        try {
                            playlistRepository.createPlaylist(playlistName)
                            // Refresh playlists fragment
                            val playlistsFragment = getFragmentAt(TabPosition.PLAYLISTS.position) as? PlaylistsFragment
                            playlistsFragment?.refreshPlaylists()
                            Toast.makeText(this@MainActivity, "播放列表创建成功", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            android.util.Log.e("MainActivity", "创建播放列表失败", e)
                            Toast.makeText(this@MainActivity, "创建播放列表失败: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    Toast.makeText(this, "请输入播放列表名称", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setupMiniPlayer() {
        // Swipe-up gesture to expand into full player
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            private val SWIPE_THRESHOLD = 100
            private val SWIPE_VELOCITY_THRESHOLD = 200

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val diffY = e2.y - e1.y
                if (abs(diffY) > SWIPE_THRESHOLD && abs(velocityY) > SWIPE_VELOCITY_THRESHOLD && diffY < 0) {
                    openFullPlayer()
                    return true
                }
                return false
            }
        })

        binding.miniPlayer.miniPlayerContainer.setOnTouchListener { v, event ->
            gestureDetector.onTouchEvent(event)
        }

        binding.miniPlayer.miniPlayerContainer.setOnClickListener {
            openFullPlayer()
        }

        binding.miniPlayer.miniPlayerPlayPause.setOnClickListener {
            if (songPlayerViewModel.isPlayingData.value == true) {
                pause()
            } else {
                toggle()
            }
        }

        binding.miniPlayer.miniPlayerNext.setOnClickListener {
            next()
        }
    }

    private fun openFullPlayer() {
        val currentMediaItem = songPlayerViewModel.mediaItemData.value
        if (currentMediaItem != null) {
            val currentSong = Song(currentMediaItem)
            val allSongs = viewModel.songs.value ?: emptyList()
            val songList = if (allSongs.any { it.id == currentSong.id }) {
                allSongs
            } else {
                listOf(currentSong)
            }
            SongPlayerActivity.start(
                this,
                currentSong,
                ArrayList(songList),
                SongPlayerActivity.QUEUE_SOURCE_ALL,
                getString(R.string.song_player_queue_source_all)
            )
        }
    }

    private fun setupObservers() {
        viewModel.songs.observe(this, Observer { songs ->
            android.util.Log.d("MainActivity", "Songs updated: ${songs.size} songs")
            updateFragments(songs)
            // Albums, artists, and genres are automatically updated in ViewModel
            // when songs change, but we need to ensure fragments are updated
        })

        viewModel.albums.observe(this, Observer { albums ->
            android.util.Log.d("MainActivity", "Albums updated: ${albums.size} albums")
            val albumsFragment = getFragmentAt(TabPosition.ALBUMS.position) as? AlbumsFragment
            if (albumsFragment != null) {
                albumsFragment.updateAlbums(albums)
            } else {
                // Fragment not created yet, will be updated in onResume
                android.util.Log.d("MainActivity", "AlbumsFragment not found, will update in onResume")
            }
        })

        viewModel.artists.observe(this, Observer { artists ->
            android.util.Log.d("MainActivity", "Artists updated: ${artists.size} artists")
            val artistsFragment = getFragmentAt(TabPosition.ARTISTS.position) as? ArtistsFragment
            if (artistsFragment != null) {
                artistsFragment.updateArtists(artists)
            } else {
                android.util.Log.d("MainActivity", "ArtistsFragment not found, will update in onResume")
            }
        })

        viewModel.genres.observe(this, Observer { genres ->
            android.util.Log.d("MainActivity", "Genres updated: ${genres.size} genres")
            val genresFragment = getFragmentAt(TabPosition.GENRES.position) as? GenresFragment
            if (genresFragment != null) {
                genresFragment.updateGenres(genres)
            } else {
                android.util.Log.d("MainActivity", "GenresFragment not found, will update in onResume")
            }
        })

        viewModel.folders.observe(this, Observer { folders ->
            android.util.Log.d("MainActivity", "Folders updated: ${folders.size} folders")
            val foldersFragment = getFragmentAt(TabPosition.FOLDERS.position) as? FoldersFragment
            if (foldersFragment != null) {
                android.util.Log.d("MainActivity", "Updating FoldersFragment with ${folders.size} folders")
                foldersFragment.updateFolders(folders)
                // Ensure click listener is set when folders are updated
                foldersFragment.onFolderClick = { folder ->
                    // Navigate to folder detail to view songs
                    com.android.musicplayer.presentation.folder.FolderActivity.start(this, folder.path, folder.name)
                }
            } else {
                android.util.Log.d("MainActivity", "FoldersFragment not found, will update in onResume")
            }
        })

        viewModel.totalListeningMillis.observe(this, Observer { totalMillis ->
            val topFolder = viewModel.topFolderName.value
            (getFragmentAt(TabPosition.HOME.position) as? HomeFragment)
                ?.updateListeningSummary(totalMillis, topFolder)
            (getFragmentAt(TabPosition.GROWTH.position) as? GrowthFragment)?.refreshStats()
        })

        viewModel.topFolderName.observe(this, Observer { topFolder ->
            val totalMillis = viewModel.totalListeningMillis.value ?: 0L
            (getFragmentAt(TabPosition.HOME.position) as? HomeFragment)
                ?.updateListeningSummary(totalMillis, topFolder)
        })

        viewModel.mostListenedSongs.observe(this, Observer { songs ->
            (getFragmentAt(TabPosition.HOME.position) as? HomeFragment)
                ?.updateMostListened(songs)
        })

        viewModel.recentlyPlayedSongs.observe(this, Observer { songs ->
            (getFragmentAt(TabPosition.HOME.position) as? HomeFragment)
                ?.updateRecentlyPlayed(songs)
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
                if (duration > 0 && position >= 0) {
                    val progress = if (duration > 0) {
                        ((position * 100L) / duration).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    binding.miniPlayer.miniPlayerProgress.progress = progress
                }
            }
        })
    }

    private fun updateFragments(songs: List<Song>) {
        val songsFragment = getFragmentAt(TabPosition.SONGS.position) as? SongsFragment
        songsFragment?.updateSongs(songs)
        // PlaylistsFragment now manages its own data, no need to update with songs
    }

    private fun getFragmentAt(position: Int): Fragment? {
        // ViewPager2 with FragmentStateAdapter - try to find fragment by tag
        // The tag format is typically "f" + position or "androidx:fragment:f" + position
        return try {
            // Method 1: Try standard tag format
            var fragment = supportFragmentManager.findFragmentByTag("f$position")
            
            // Method 2: Try androidx tag format
            if (fragment == null) {
                fragment = supportFragmentManager.findFragmentByTag("androidx:fragment:f$position")
            }
            
            // Method 3: Search through all fragments and match by type
            if (fragment == null) {
                supportFragmentManager.fragments.forEach { frag ->
                    if (frag is BaseTabFragment || frag is HomeFragment || frag is GrowthFragment) {
                        // Check if this fragment matches the position by checking its tag
                        val tag = frag.tag
                        if (tag != null && (tag.contains("f$position") || tag.endsWith(":$position"))) {
                            fragment = frag
                            return@forEach
                        }
                    }
                }
            }
            
            fragment
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error getting fragment at position $position", e)
            null
        }
    }
    
    private fun updateAllFragments() {
        // Update all fragments with current data from ViewModel
        // This ensures all fragments have the latest data even if they're not currently visible
        try {
            val homeFragment = getFragmentAt(TabPosition.HOME.position) as? HomeFragment
            homeFragment?.updateListeningSummary(
                viewModel.totalListeningMillis.value ?: 0L,
                viewModel.topFolderName.value
            )
            homeFragment?.updateMostListened(viewModel.mostListenedSongs.value ?: emptyList())
            homeFragment?.updateRecentlyPlayed(viewModel.recentlyPlayedSongs.value ?: emptyList())

            val foldersFragment = getFragmentAt(TabPosition.FOLDERS.position) as? FoldersFragment
            if (foldersFragment != null) {
                foldersFragment.updateFolders(viewModel.folders.value ?: emptyList())
                foldersFragment.onFolderClick = { folder ->
                    com.android.musicplayer.presentation.folder.FolderActivity.start(this, folder.path, folder.name)
                }
            }
            
            val songsFragment = getFragmentAt(TabPosition.SONGS.position) as? SongsFragment
            songsFragment?.setListener(this)
            songsFragment?.updateSongs(viewModel.songs.value ?: emptyList())
            
            val albumsFragment = getFragmentAt(TabPosition.ALBUMS.position) as? AlbumsFragment
            albumsFragment?.updateAlbums(viewModel.albums.value ?: emptyList())
            
            val artistsFragment = getFragmentAt(TabPosition.ARTISTS.position) as? ArtistsFragment
            artistsFragment?.updateArtists(viewModel.artists.value ?: emptyList())
            
            val genresFragment = getFragmentAt(TabPosition.GENRES.position) as? GenresFragment
            genresFragment?.updateGenres(viewModel.genres.value ?: emptyList())
            
            val playlistsFragment = getFragmentAt(TabPosition.PLAYLISTS.position) as? PlaylistsFragment
            // PlaylistsFragment now manages its own data, no need to set listener or update songs
            val growthFragment = getFragmentAt(TabPosition.GROWTH.position) as? GrowthFragment
            growthFragment?.refreshStats()
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error updating fragments", e)
        }
    }

    private fun updateMiniPlayer(mediaItem: androidx.media3.common.MediaItem?) {
        if (mediaItem != null) {
            binding.miniPlayer.miniPlayerContainer.visibility = View.VISIBLE
            
            // Convert MediaItem to Song to get full information
            val song = Song(mediaItem)
            
            // Update song title and artist
            binding.miniPlayer.miniPlayerTitle.text = song.title ?: mediaItem.mediaMetadata.title?.toString() ?: ""
            binding.miniPlayer.miniPlayerArtist.text = song.artist ?: mediaItem.mediaMetadata.artist?.toString() 
                ?: getString(R.string.unknown_artist)
            
            // Load album art
            loadMiniPlayerAlbumArt(song)
        } else {
            binding.miniPlayer.miniPlayerContainer.visibility = View.GONE
        }
    }
    
    private fun loadMiniPlayerAlbumArt(song: Song) {
        // Set placeholder first
        binding.miniPlayer.miniPlayerAlbumArt.setImageResource(R.drawable.ic_launcher_cat_tile)
        
        // If album art path exists, load it directly
        if (!song.albumArt.isNullOrEmpty()) {
            val nonNullAlbumArt: String = song.albumArt ?: ""
            binding.miniPlayer.miniPlayerAlbumArt.load(File(nonNullAlbumArt)) {
                placeholder(R.drawable.ic_launcher_cat_tile)
                error(R.drawable.ic_launcher_cat_tile)
            }
        } else {
            // Asynchronously load album art from MediaStore
            val contentResolver: android.content.ContentResolver? = contentResolver
            com.android.musicplayer.utils.AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                // Ensure this is still the current song
                val currentMediaItem = songPlayerViewModel.mediaItemData.value
                if (currentMediaItem != null && Song(currentMediaItem).id == loadedSong.id) {
                    if (!albumArtPath.isNullOrEmpty()) {
                        binding.miniPlayer.miniPlayerAlbumArt.load(File(albumArtPath)) {
                            placeholder(R.drawable.ic_launcher_cat_tile)
                            error(R.drawable.ic_launcher_cat_tile)
                        }
                    }
                }
            }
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
        SongPlayerActivity.start(
            this,
            song,
            songs,
            SongPlayerActivity.QUEUE_SOURCE_ALL,
            getString(R.string.song_player_queue_source_all)
        )
    }

    override fun removeSongItem(song: Song) {
        viewModel.removeSong(song)
    }

    private fun showSearchDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_search, null)
        val searchEditText = dialogView.findViewById<android.widget.EditText>(R.id.search_edit_text)
        val resultsRecyclerView = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.search_results_recycler_view)
        val closeButton = dialogView.findViewById<android.widget.ImageButton>(R.id.search_close_button)
        
        val searchAdapter = SearchResultsAdapter { song ->
            // Play the selected song
            val allSongs = viewModel.songs.value ?: emptyList()
            playSong(song, ArrayList(allSongs))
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
            .setView(dialogView)
            .create()

        closeButton.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        searchEditText.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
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
                        placeholder(R.drawable.ic_launcher_cat_tile)
                        error(R.drawable.ic_launcher_cat_tile)
                    }
                } ?: run {
                    binding.musicItemAvatarImageView.setImageResource(
                        R.drawable.ic_launcher_cat_tile
                    )
                }

                binding.root.setOnClickListener {
                    onSongClick(song)
                }
            }
        }
    }

    private var pendingAutoScan = false
    private val folderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { uri ->
                handleFolderSelection(uri)
            }
        }
    }
    
    private fun openFolderPicker() {
        if (!isStoragePermissionGranted()) {
            requestStoragePermission()
            return
        }

        pendingAutoScan = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // Use Storage Access Framework for Android 5.0+
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            folderPickerLauncher.launch(intent)
        } else {
            // Fallback to manual input for older versions
            showAddFolderDialog()
        }
    }

    private fun openFolderPickerForAutoScan() {
        if (!isStoragePermissionGranted()) {
            requestStoragePermission()
            return
        }

        pendingAutoScan = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // Use Storage Access Framework for Android 5.0+
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            folderPickerLauncher.launch(intent)
        } else {
            // Fallback to manual input for older versions
            showAddFolderDialogForAutoScan()
        }
    }

    private fun showAddFolderDialog() {
        showAddFolderDialogInternal(false)
    }

    private fun showAddFolderDialogForAutoScan() {
        showAddFolderDialogInternal(true)
    }

    private fun showAddFolderDialogInternal(autoScan: Boolean) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        input.hint = getString(R.string.folder_path)

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.add_folder)
            .setView(input)
            .setPositiveButton(R.string.yes) { _, _ ->
                val path = input.text.toString().trim()
                if (path.isNotEmpty()) {
                    addFolder(path, autoScan)
                } else {
                    Toast.makeText(this, "请输入有效的路径", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun addFolder(path: String, autoScan: Boolean = false) {
        val folderFile = File(path)
        if (!folderFile.exists() || !folderFile.isDirectory) {
            Toast.makeText(this, "文件夹不存在或不是目录", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            try {
                // Check if folder already exists on background thread
                val existingFolders = withContext(Dispatchers.IO) {
                    folderRepository.getAllFolders()
                }
                
                if (existingFolders.any { it.path == path }) {
                    Toast.makeText(this@MainActivity, "文件夹已存在", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                // Check if this folder is a subdirectory of an existing folder
                val isSubdirectory = existingFolders.any { existingFolder ->
                    path.startsWith(existingFolder.path + File.separator) || path == existingFolder.path
                }
                
                val folderName = folderFile.name
                val folder = MusicFolder(
                    path = path,
                    name = folderName,
                    songCount = 0
                )

                // Insert folder on background thread
                withContext(Dispatchers.IO) {
                    folderRepository.insertFolder(folder)
                }
                
                viewModel.loadData() // Refresh folders (async, won't block)
                
                // If autoScan is true and it's not a subdirectory, trigger scan
                if (autoScan && !isSubdirectory) {
                    // Auto-scan the folder
                    scanFolderAndAddSongs(folder)
                } else {
                    Toast.makeText(this@MainActivity, "文件夹添加成功", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "添加文件夹失败", e)
                Toast.makeText(this@MainActivity, "添加文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun scanFolderAndAddSongs(folder: MusicFolder) {
        android.widget.Toast.makeText(this, "正在扫描文件夹: ${folder.name}", android.widget.Toast.LENGTH_SHORT).show()
        
        // Use lifecycleScope to ensure coroutines are properly managed
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Scan folder for songs (I/O operation)
                val songs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MusicScanner.scanWithMediaStore(contentResolver, folder.path)
                } else {
                    MusicScanner.scanFolder(folder.path, contentResolver)
                }

                if (songs.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(this@MainActivity, "文件夹中没有找到歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                // Get all existing songs once to avoid repeated database queries
                val existingSongs = try {
                    playlistRepository.getSongs()
                } catch (e: Exception) {
                    android.util.Log.e("MainActivity", "获取现有歌曲列表失败", e)
                    emptyList()
                }
                
                // Create a set of existing paths for faster lookup
                val existingPaths = existingSongs.map { it.path }.toMutableSet()

                var addedCount = 0
                songs.forEach { song ->
                    try {
                        // Check if song already exists by path
                        if (song.path !in existingPaths) {
                            // Save the song to database
                            val result = saveSongDataUseCase.saveSongItem(song)
                            if (result > 0) {
                                addedCount++
                                // Add to existing paths set to avoid duplicates
                                existingPaths.add(song.path)
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("MainActivity", "保存歌曲失败: ${song.path}", e)
                    }
                }

                // Update folder song count
                if (addedCount > 0) {
                    val updatedFolder = folder.copy(songCount = folder.songCount + addedCount)
                    try {
                        folderRepository.insertFolder(updatedFolder)
                        withContext(Dispatchers.Main) {
                            viewModel.loadData() // Refresh all data including songs (async)
                            // Send broadcast to refresh data
                            sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA"))
                            android.widget.Toast.makeText(this@MainActivity, "扫描完成，添加了 $addedCount 首歌曲", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("MainActivity", "更新文件夹计数失败", e)
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(this@MainActivity, "更新文件夹计数失败", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(this@MainActivity, "没有找到新歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "扫描文件夹失败: ${folder.path}", e)
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(this@MainActivity, "扫描文件夹失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun isStoragePermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissions(
            arrayOf(permission),
            REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openFolderPicker()
            } else {
                Toast.makeText(this, "需要存储权限才能添加文件夹", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Activity Result API handles the folder picker result via folderPickerLauncher

    private fun handleFolderSelection(uri: android.net.Uri) {
        try {
            // Get the actual path from URI
            val path = getPathFromUri(uri)
            if (path != null) {
                addFolder(path, pendingAutoScan)
                pendingAutoScan = false
            } else {
                // If we can't get the path, try to use the URI directly
                Toast.makeText(this, "无法获取文件夹路径，请使用手动输入", Toast.LENGTH_LONG).show()
                if (pendingAutoScan) {
                    showAddFolderDialogForAutoScan()
                } else {
                    showAddFolderDialog()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "选择文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
            pendingAutoScan = false
        }
    }

    private fun getPathFromUri(uri: android.net.Uri): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // For Android 10+, we need to use DocumentFile
            val treeUri = uri
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            contentResolver.takePersistableUriPermission(treeUri, takeFlags)
            
            // Try to get the path from the URI
            val path = getPathFromTreeUri(uri)
            return path
        } else {
            // For older versions, try to get the path directly
            return getRealPathFromURI(uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun getRealPathFromURI(uri: android.net.Uri): String? {
        var result: String? = null
        val cursor = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val columnIndex = it.getColumnIndex(android.provider.MediaStore.Images.Media.DATA)
                if (columnIndex >= 0) {
                    result = it.getString(columnIndex)
                }
            }
        }
        return result
    }

    private fun getPathFromTreeUri(treeUri: android.net.Uri): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            var path = treeUri.path
            if (path != null) {
                // Handle content://com.android.externalstorage.documents/tree/primary%3AMusic format
                if (path.startsWith("/tree/")) {
                    path = path.replace("/tree/", "")
                    // Replace encoded colons and decode
                    path = path.replace("%3A", ":")
                    // For primary storage, prepend /storage/emulated/0
                    if (path.startsWith("primary:")) {
                        path = path.replace("primary:", "/storage/emulated/0/")
                    } else {
                        // For other storage, try to construct path
                        path = "/storage/$path"
                    }
                }
                return path
            }
        }
        return null
    }
}
