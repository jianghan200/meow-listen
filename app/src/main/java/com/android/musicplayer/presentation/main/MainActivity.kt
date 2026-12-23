package com.android.musicplayer.presentation.main

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.annotation.NonNull
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityMainBinding
import com.android.musicplayer.presentation.cloud.CloudFragment
import com.android.musicplayer.presentation.cloud.CloudSection
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.search.SearchActivity
import com.android.musicplayer.presentation.settings.SettingsActivity
import com.android.musicplayer.presentation.songplayer.PlaybackQueueStore
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.player.BaseSongPlayerActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.android.ext.android.inject
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.utils.MusicScanner
import com.android.musicplayer.utils.BackgroundMusicScanner
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import com.android.musicplayer.presentation.tv.TvHomeActivity
import com.android.musicplayer.utils.displayArtist
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.navigation.NavigationBarView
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
    LIBRARY(2),
    CLOUD(3),
    GROWTH(4);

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
    private val baiduAccountManager: BaiduAccountManager by inject()
    private val executorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingCloudSection: CloudSection? = null
    private var cloudAccountState: CloudAccountState? = null
    private var redirectedToTv = false
    
    companion object {
        const val EXTRA_OPEN_CLOUD = "extra_open_cloud"
        const val EXTRA_OPEN_CLOUD_OFFLINE = "extra_open_cloud_offline"
        const val EXTRA_CLOUD_AUTH_STATUS = "extra_cloud_auth_status"
        const val EXTRA_CLOUD_AUTH_REASON = "extra_cloud_auth_reason"
        private const val PICK_FOLDER_KEY = 2018
        private const val REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE = 7031
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Apply theme before setting content view
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        if (TvMode.isTelevision(this)) {
            redirectedToTv = true
            startActivity(Intent(this, TvHomeActivity::class.java))
            finish()
            return
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupTabletLayout()
        setupStatusBar()
        setupToolbar()
        setupNavigation()
        setupFAB()
        setupMiniPlayer()
        setupObservers()

        // Load data immediately in onCreate to ensure fragments can access cached data
        viewModel.loadData()
        com.android.musicplayer.playback.SleepTimerController.sync(this)
        ensureNotificationPermission()
        handleCloudIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCloudIntent(intent)
    }

    /**
     * 处理通知跳转与百度授权回调。所有敏感凭据只存在于本机加密存储和服务端；
     * Intent 里最多只有一个 status/reason，绝不含 token。
     */
    private fun handleCloudIntent(intent: Intent?) {
        intent ?: return
        val status = intent.getStringExtra(EXTRA_CLOUD_AUTH_STATUS)
        val reason = intent.getStringExtra(EXTRA_CLOUD_AUTH_REASON)
        if (status != null) {
            intent.removeExtra(EXTRA_CLOUD_AUTH_STATUS)
            intent.removeExtra(EXTRA_CLOUD_AUTH_REASON)
            lifecycleScope.launch { baiduAccountManager.onOAuthResult(status, reason) }
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_CLOUD, false)) {
            intent.removeExtra(EXTRA_OPEN_CLOUD)
            if (intent.getBooleanExtra(EXTRA_OPEN_CLOUD_OFFLINE, false)) {
                pendingCloudSection = CloudSection.OFFLINE
            }
            intent.removeExtra(EXTRA_OPEN_CLOUD_OFFLINE)
            selectTab(TabPosition.CLOUD)
            dispatchPendingCloudSection()
        }
    }

    private fun selectTab(tab: TabPosition) {
        if (binding.viewPager.currentItem != tab.position) {
            binding.viewPager.setCurrentItem(tab.position, false)
        }
        val itemId = navItemIdForTab(tab)
        updateNavSelection(itemId)
    }

    private fun navItemIdForTab(tab: TabPosition): Int = when (tab) {
        TabPosition.HOME -> R.id.nav_home_item
        TabPosition.FOLDERS -> R.id.nav_folders_item
        TabPosition.LIBRARY -> R.id.nav_library_item
        TabPosition.CLOUD -> R.id.nav_cloud_item
        TabPosition.GROWTH -> R.id.nav_growth_item
    }

    private fun updateNavSelection(itemId: Int) {
        if (binding.bottomNav.selectedItemId != itemId) {
            binding.bottomNav.selectedItemId = itemId
        }
        if (resources.getBoolean(R.bool.is_tablet) &&
            binding.navigationRail.selectedItemId != itemId
        ) {
            binding.navigationRail.selectedItemId = itemId
        }
    }

    /**
     * 平板（sw600dp+）使用左侧 NavigationRail，并把主内容限制在可读最大宽度内居中；
     * 手机保持底部导航与全宽内容。
     */
    private fun setupTabletLayout() {
        if (!resources.getBoolean(R.bool.is_tablet)) return

        binding.bottomNav.visibility = View.GONE
        binding.navigationRail.visibility = View.VISIBLE

        val screenWidth = resources.displayMetrics.widthPixels
        val railWidth = resources.getDimensionPixelSize(R.dimen.nav_rail_width)
        val maxContentWidth = resources.getDimensionPixelSize(R.dimen.content_max_width)
        val columnWidth = (screenWidth - railWidth).coerceAtLeast(0)
        val contentWidth = minOf(columnWidth, maxContentWidth)

        (binding.mainPagerContainer.layoutParams as LinearLayout.LayoutParams).apply {
            width = contentWidth
            gravity = Gravity.CENTER_HORIZONTAL
            binding.mainPagerContainer.layoutParams = this
        }
        (binding.miniPlayerHost.layoutParams as LinearLayout.LayoutParams).apply {
            width = contentWidth
            gravity = Gravity.CENTER_HORIZONTAL
            binding.miniPlayerHost.layoutParams = this
        }
        (binding.toolbarContent.layoutParams as androidx.appcompat.widget.Toolbar.LayoutParams).apply {
            width = contentWidth
            gravity = Gravity.CENTER_HORIZONTAL
            binding.toolbarContent.layoutParams = this
        }
    }

    /** 首页收藏的网盘文件夹直达：切到网盘页并打开对应目录。 */
    fun openCloudFolder(path: String, name: String?) {
        selectTab(TabPosition.CLOUD)
        val fragment = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment
        if (fragment != null) {
            fragment.openCloudFolder(path)
        } else {
            pendingCloudFolderPath = path
            binding.viewPager.post {
                val attached = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment
                val pending = pendingCloudFolderPath
                if (attached != null && pending != null) {
                    pendingCloudFolderPath = null
                    attached.openCloudFolder(pending)
                }
            }
        }
    }

    private var pendingCloudFolderPath: String? = null

    /** 由 CloudFragment 在 onResume 时取走通知带来的“打开离线页”请求。 */
    fun consumePendingCloudSection(): CloudSection? {
        val section = pendingCloudSection
        pendingCloudSection = null
        return section
    }

    private fun dispatchPendingCloudSection() {
        val fragment = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment ?: return
        val pendingPath = pendingCloudFolderPath
        if (fragment.isResumed && pendingPath != null) {
            pendingCloudFolderPath = null
            fragment.openCloudFolder(pendingPath)
        }
        val section = pendingCloudSection ?: return
        if (fragment.isResumed) {
            pendingCloudSection = null
            fragment.applySection(section)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.viewPager.currentItem == TabPosition.CLOUD.position) {
            val cloud = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment
            if (cloud != null && cloud.handleBackPressed()) return
        }
        super.onBackPressed()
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

        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNav) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bars.bottom)
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.navigationRail) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(view.paddingLeft, bars.top, view.paddingRight, bars.bottom)
            insets
        }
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
        if (redirectedToTv) return
        // Data is already loaded in onCreate, but refresh if needed
        // viewModel.loadData() // Commented out - data loaded in onCreate
        
        // Register broadcast receiver to listen for data refresh
        val filter = android.content.IntentFilter().apply {
            addAction("com.android.musicplayer.REFRESH_DATA")
            addAction("com.android.musicplayer.REFRESH_FOLDERS")
            addAction("com.android.musicplayer.LISTENING_PROGRESS")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(refreshReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(refreshReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        if (redirectedToTv) return
        viewModel.loadFolders()
        // 定时关闭可能在别处被设置过，回到前台时重新对表
        com.android.musicplayer.playback.SleepTimerController.sync(this)
        dispatchPendingCloudSection()
    }

    override fun onStop() {
        super.onStop()
        if (redirectedToTv) return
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
            if (binding.viewPager.currentItem == TabPosition.CLOUD.position) {
                val cloud = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment
                if (cloud?.handleToolbarSearch() == true) return@setOnClickListener
            }
            SearchActivity.start(this)
        }

        binding.moreOptionsButton.setOnClickListener {
            val intent = Intent(this, SettingsActivity::class.java)
            startActivity(intent)
        }

        binding.toolbarAccountCapsule.setOnClickListener {
            val cloud = getFragmentAt(TabPosition.CLOUD.position) as? CloudFragment
            cloud?.showAccountDetails()
        }
    }

    private fun updateToolbarAccountCapsule() {
        val state = cloudAccountState
        val connected = state is CloudAccountState.Connected
        val onCloudTab = binding.viewPager.currentItem == TabPosition.CLOUD.position
        binding.toolbarAccountCapsule.visibility = if (connected && onCloudTab) View.VISIBLE else View.GONE
        if (state is CloudAccountState.Connected) {
            val name = state.profile?.name?.takeIf { it.isNotBlank() }
                ?: getString(R.string.cloud_account_default_name)
            binding.toolbarAccountName.text = name
            val avatarUrl = state.profile?.avatarUrl
            if (!avatarUrl.isNullOrBlank()) {
                binding.toolbarAccountAvatar.load(avatarUrl) {
                    crossfade(true)
                    placeholder(R.drawable.meow_story_folder_cat)
                    error(R.drawable.meow_story_folder_cat)
                }
            } else {
                binding.toolbarAccountAvatar.setImageResource(R.drawable.meow_story_folder_cat)
            }
        }
    }

    /**
     * Android 13+ 必须运行时申请通知权限，否则前台服务通知（播放/暂停/停止）不会出现。
     */
    private val requestNotificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { /* 拒绝也不阻塞播放，通知栏只是少了控制入口 */ }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun setupNavigation() {
        pagerAdapter = MainPagerAdapter(this)
        binding.viewPager.adapter = pagerAdapter
        // 所有页面常驻，避免分页懒加载导致"数据推送时 fragment 还不在"的空白页
        binding.viewPager.offscreenPageLimit = TabPosition.values().size - 1

        val navItemListener = NavigationBarView.OnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_home_item -> TabPosition.HOME
                R.id.nav_folders_item -> TabPosition.FOLDERS
                R.id.nav_library_item -> TabPosition.LIBRARY
                R.id.nav_cloud_item -> TabPosition.CLOUD
                R.id.nav_growth_item -> TabPosition.GROWTH
                else -> TabPosition.HOME
            }
            if (binding.viewPager.currentItem != target.position) {
                binding.viewPager.setCurrentItem(target.position, false)
                binding.viewPager.startAnimation(android.view.animation.AnimationUtils.loadAnimation(this, R.anim.tab_enter))
            }
            true
        }
        binding.bottomNav.setOnItemSelectedListener(navItemListener)
        binding.navigationRail.setOnItemSelectedListener(navItemListener)

        binding.viewPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val itemId = navItemIdForTab(
                    TabPosition.fromPosition(position) ?: TabPosition.HOME
                )
                updateNavSelection(itemId)
                updateFragmentListeners()
                updateFABForTab(position)
                binding.viewPager.post { updateAllFragments() }
            }
        })

        updateNavSelection(navItemIdForTab(TabPosition.fromPosition(binding.viewPager.currentItem) ?: TabPosition.HOME))
        updateFragmentListeners()
        updateFABForTab(binding.viewPager.currentItem)
        binding.viewPager.post { updateAllFragments() }
    }

    /** 曲库二级页里的子页面（歌曲/专辑/艺术家/流派/歌单）。 */
    private fun libraryChild(section: LibraryFragment.Section): Fragment? =
        (getFragmentAt(TabPosition.LIBRARY.position) as? LibraryFragment)?.childAt(section)

    private fun updateFragmentListeners() {
        (libraryChild(LibraryFragment.Section.SONGS) as? SongsFragment)?.setListener(this)

        (getFragmentAt(TabPosition.FOLDERS.position) as? FoldersFragment)?.onFolderClick = { folder ->
            com.android.musicplayer.presentation.folder.FolderActivity.start(this, folder.path, folder.name)
        }
    }

    private fun setupFAB() {
        binding.fabShuffle.setOnClickListener {
            when (TabPosition.fromPosition(binding.viewPager.currentItem)) {
                TabPosition.FOLDERS -> openFolderPickerForAutoScan()
                else -> Unit
            }
        }
    }

    private fun updateFABForTab(position: Int) {
        val tab = TabPosition.fromPosition(position) ?: TabPosition.HOME
        binding.appNameText.setText(when (tab) {
            TabPosition.HOME -> R.string.app_name
            TabPosition.FOLDERS -> R.string.nav_folders
            TabPosition.LIBRARY -> R.string.nav_library
            TabPosition.CLOUD -> R.string.nav_cloud
            TabPosition.GROWTH -> R.string.nav_growth
        })
        if (tab == TabPosition.FOLDERS) binding.fabShuffle.show() else binding.fabShuffle.hide()
        updateToolbarAccountCapsule()
    }

    internal fun shuffleAllSongs() {
        val songs = viewModel.songs.value ?: emptyList()
        if (songs.isEmpty()) {
            Toast.makeText(this, R.string.main_no_songs, Toast.LENGTH_SHORT).show()
            return
        }
        val shuffled = ArrayList(songs.shuffled())
        SongPlayerActivity.start(
            this,
            shuffled.first(),
            shuffled,
            SongPlayerActivity.QUEUE_SOURCE_ALL,
            getString(R.string.song_player_queue_source_all)
        )
    }

    internal fun showCreatePlaylistDialog() {
        val input = EditText(this)
        input.hint = getString(R.string.main_playlist_name_hint)
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.setSingleLine()
        input.setBackgroundResource(R.drawable.bg_search_field)
        val padding = resources.getDimensionPixelSize(R.dimen.space_4)
        input.setPadding(padding, padding, padding, padding)
        val container = android.widget.FrameLayout(this).apply {
            setPadding(padding, padding, padding, 0)
            addView(input)
        }

        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.main_create_playlist)
            .setView(container)
            .setPositiveButton(R.string.main_create) { _, _ ->
                val playlistName = input.text.toString().trim()
                if (playlistName.isEmpty()) {
                    Toast.makeText(this, R.string.main_need_playlist_name, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    try {
                        playlistRepository.createPlaylist(playlistName)
                        (libraryChild(LibraryFragment.Section.PLAYLISTS) as? PlaylistsFragment)
                            ?.refreshPlaylists()
                        Toast.makeText(this@MainActivity, R.string.main_playlist_created, Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        android.util.Log.e("MainActivity", "创建歌单失败", e)
                        Toast.makeText(this@MainActivity, R.string.main_playlist_create_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.main_cancel, null)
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
            // 全屏播放器必须展开“正在播放的队列”。过去这里用本地曲库重建队列，
            // 会把相册/歌单/网盘队列错误替换掉，网盘歌曲尤其会因此无法续播。
            val snapshot = PlaybackQueueStore.current()
            val songList = snapshot?.songs?.toMutableList() ?: ArrayList(viewModel.songs.value.orEmpty())
            if (songList.none { it.id == currentSong.id }) {
                songList.add(currentSong)
            }
            val source = snapshot?.queueSource ?: SongPlayerActivity.QUEUE_SOURCE_ALL
            val queueName = snapshot?.queueName
                ?: if (source == SongPlayerActivity.QUEUE_SOURCE_ALL) {
                    getString(R.string.song_player_queue_source_all)
                } else {
                    snapshot?.queueSource
                }
            SongPlayerActivity.start(
                this,
                currentSong,
                ArrayList(songList),
                source,
                queueName
            )
        }
    }

    private fun setupObservers() {
        lifecycleScope.launch {
            baiduAccountManager.state.collect { state ->
                cloudAccountState = state
                updateToolbarAccountCapsule()
            }
        }
        viewModel.songs.observe(this, Observer { songs ->
            android.util.Log.d("MainActivity", "Songs updated: ${songs.size} songs")
            updateFragments(songs)
            // Albums, artists, and genres are automatically updated in ViewModel
            // when songs change, but we need to ensure fragments are updated
        })

        viewModel.albums.observe(this, Observer { albums ->
            android.util.Log.d("MainActivity", "Albums updated: ${albums.size} albums")
            val albumsFragment = libraryChild(LibraryFragment.Section.ALBUMS) as? AlbumsFragment
            if (albumsFragment != null) {
                albumsFragment.updateAlbums(albums)
            } else {
                // Fragment not created yet, will be updated in onResume
                android.util.Log.d("MainActivity", "AlbumsFragment not found, will update in onResume")
            }
        })

        viewModel.artists.observe(this, Observer { artists ->
            android.util.Log.d("MainActivity", "Artists updated: ${artists.size} artists")
            val artistsFragment = libraryChild(LibraryFragment.Section.ARTISTS) as? ArtistsFragment
            if (artistsFragment != null) {
                artistsFragment.updateArtists(artists)
            } else {
                android.util.Log.d("MainActivity", "ArtistsFragment not found, will update in onResume")
            }
        })

        viewModel.genres.observe(this, Observer { genres ->
            android.util.Log.d("MainActivity", "Genres updated: ${genres.size} genres")
            val genresFragment = libraryChild(LibraryFragment.Section.GENRES) as? GenresFragment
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
        (libraryChild(LibraryFragment.Section.SONGS) as? SongsFragment)?.updateSongs(songs)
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
                    if (frag is BaseTabFragment || frag is HomeFragment || frag is GrowthFragment || frag is CloudFragment) {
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
            
            val songsFragment = libraryChild(LibraryFragment.Section.SONGS) as? SongsFragment
            songsFragment?.setListener(this)
            songsFragment?.updateSongs(viewModel.songs.value ?: emptyList())

            (libraryChild(LibraryFragment.Section.ALBUMS) as? AlbumsFragment)
                ?.updateAlbums(viewModel.albums.value ?: emptyList())
            (libraryChild(LibraryFragment.Section.ARTISTS) as? ArtistsFragment)
                ?.updateArtists(viewModel.artists.value ?: emptyList())
            (libraryChild(LibraryFragment.Section.GENRES) as? GenresFragment)
                ?.updateGenres(viewModel.genres.value ?: emptyList())

            val growthFragment = getFragmentAt(TabPosition.GROWTH.position) as? GrowthFragment
            growthFragment?.refreshStats()
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error updating fragments", e)
        }
    }

    private fun updateMiniPlayer(mediaItem: androidx.media3.common.MediaItem?) {
        if (mediaItem != null) {
            if (binding.miniPlayer.miniPlayerContainer.visibility != View.VISIBLE) {
                binding.miniPlayer.miniPlayerContainer.visibility = View.VISIBLE
                binding.miniPlayer.miniPlayerContainer.startAnimation(
                    android.view.animation.AnimationUtils.loadAnimation(this, R.anim.tab_enter)
                )
            }
            
            // Convert MediaItem to Song to get full information
            val song = Song(mediaItem)
            
            // Update song title and artist
            binding.miniPlayer.miniPlayerTitle.text = song.title ?: mediaItem.mediaMetadata.title?.toString() ?: ""
            binding.miniPlayer.miniPlayerArtist.text =
                (song.artist ?: mediaItem.mediaMetadata.artist?.toString()).displayArtist(this)
            
            // Load album art
            loadMiniPlayerAlbumArt(song)
        } else {
            binding.miniPlayer.miniPlayerContainer.visibility = View.GONE
        }
    }
    
    private fun loadMiniPlayerAlbumArt(song: Song) {
        // Set placeholder first
        binding.miniPlayer.miniPlayerAlbumArt.setImageResource(R.drawable.meow_story_moon_thumb)
        if (song.isCloud) return
        
        // If album art path exists, load it directly
        if (!song.albumArt.isNullOrEmpty()) {
            val nonNullAlbumArt: String = song.albumArt ?: ""
            binding.miniPlayer.miniPlayerAlbumArt.load(File(nonNullAlbumArt)) {
                placeholder(R.drawable.meow_story_moon_thumb)
                error(R.drawable.meow_story_moon_thumb)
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
                            placeholder(R.drawable.meow_story_moon_thumb)
                            error(R.drawable.meow_story_moon_thumb)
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

    internal fun openFolderPickerForAutoScan() {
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
                    Toast.makeText(this, R.string.main_path_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun addFolder(path: String, autoScan: Boolean = false) {
        val folderFile = File(path)
        if (!folderFile.exists() || !folderFile.isDirectory) {
            Toast.makeText(this, R.string.main_folder_invalid, Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            try {
                // Check if folder already exists on background thread
                val existingFolders = withContext(Dispatchers.IO) {
                    folderRepository.getAllFolders()
                }
                
                if (existingFolders.any { it.path == path }) {
                    Toast.makeText(this@MainActivity, R.string.main_folder_exists, Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(this@MainActivity, R.string.main_folder_added, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "添加文件夹失败", e)
                Toast.makeText(this@MainActivity, R.string.main_folder_add_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun scanFolderAndAddSongs(folder: MusicFolder) {
        android.widget.Toast.makeText(this, getString(R.string.main_scan_running, folder.name), android.widget.Toast.LENGTH_SHORT).show()
        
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
                        android.widget.Toast.makeText(this@MainActivity, R.string.main_scan_empty, android.widget.Toast.LENGTH_SHORT).show()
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
                            sendBroadcast(android.content.Intent("com.android.musicplayer.REFRESH_DATA").setPackage(packageName))
                            android.widget.Toast.makeText(this@MainActivity, getString(R.string.main_scan_done, addedCount), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("MainActivity", "更新文件夹计数失败", e)
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(this@MainActivity, R.string.main_folder_add_failed, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(this@MainActivity, R.string.main_scan_empty, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "扫描文件夹失败: ${folder.path}", e)
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(this@MainActivity, R.string.main_folder_add_failed, android.widget.Toast.LENGTH_SHORT).show()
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
                if (pendingAutoScan) {
                    openFolderPickerForAutoScan()
                } else {
                    openFolderPicker()
                }
            } else {
                Toast.makeText(this, R.string.main_folder_need_permission, Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, R.string.main_path_unavailable, Toast.LENGTH_LONG).show()
                if (pendingAutoScan) {
                    showAddFolderDialogForAutoScan()
                } else {
                    showAddFolderDialog()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, R.string.main_folder_add_failed, Toast.LENGTH_SHORT).show()
            pendingAutoScan = false
        }
    }

    private fun getPathFromUri(uri: android.net.Uri): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            getPathFromTreeUri(uri)
        } else {
            getRealPathFromURI(uri)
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
        return try {
            val documentId = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            }.getOrNull() ?: return null
            val volume = documentId.substringBefore(":", "")
            val relative = documentId.substringAfter(":", "").trimStart('/')
            if (volume.isEmpty()) return null
            val base = if (volume.equals("primary", ignoreCase = true)) {
                "/storage/emulated/0"
            } else {
                "/storage/$volume"
            }
            if (relative.isEmpty()) base else "$base/$relative"
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "解析文件夹路径失败", e)
            null
        }
    }
}
