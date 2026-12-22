package com.android.musicplayer.presentation.songplayer

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.graphics.Color
import android.widget.SeekBar
import kotlin.math.abs
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import coil.request.CachePolicy
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import com.android.musicplayer.databinding.ActivitySongPlayerBinding
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import androidx.activity.OnBackPressedCallback
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.app.ActivityOptionsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.card.MaterialCardView
import androidx.media3.common.MediaItem
import com.google.gson.Gson
import org.koin.android.ext.android.inject
import kotlinx.coroutines.launch
import java.io.File

class SongPlayerActivity : BaseSongPlayerActivity() {

    private lateinit var binding: ActivitySongPlayerBinding
    private var mSong: Song? = null
    private var mSongList: MutableList<Song>? = null
    private lateinit var queueAdapter: SongQueueAdapter
    private var queueBottomSheetBehavior: BottomSheetBehavior<MaterialCardView>? = null
    private var queueSource: String = QUEUE_SOURCE_ALL
    private var queueName: String? = null
    private var displayedSongId: String? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private val playlistRepository: PlaylistRepository by inject()
    private var isFavorite = false
    private var favoritePlaylistId: Long = -1L

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, fromRecreation = false)
    }

    /**
     * 处理启动 / 新 Intent。屏幕旋转等重建场景只恢复队列快照，不按启动 Intent 里的
     * 原始歌曲重新播放：当前曲目与进度归 ViewModel / 播放服务所有。
     */
    private fun handleIntent(intent: Intent?, fromRecreation: Boolean) {
        intent?.extras?.apply {
            if (containsKey(EXTRA_QUEUE_READY)) {
                val snapshot = PlaybackQueueStore.current()
                if (snapshot != null) {
                    mSongList = snapshot.songs.toMutableList()
                    queueSource = snapshot.queueSource
                    queueName = snapshot.queueName
                    updateQueueSongs()
                    updateQueueMetadata()
                }
            }

            if (containsKey(PLAY_LIST_KEY)) {
                mSongList = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    getParcelableArrayList(PLAY_LIST_KEY, Song::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    getParcelableArrayList(PLAY_LIST_KEY)
                }
                updateQueueSongs()
            }

            if (containsKey(EXTRA_QUEUE_SOURCE)) {
                queueSource = getString(EXTRA_QUEUE_SOURCE) ?: QUEUE_SOURCE_ALL
                updateQueueMetadata()
            }

            if (containsKey(EXTRA_QUEUE_NAME)) {
                queueName = getString(EXTRA_QUEUE_NAME)
                updateQueueMetadata()
            }

            // 进程死亡重建时 ViewModel 里没有当前曲目，仍需要消费启动 Intent 恢复播放。
            val hasActiveMedia = songPlayerViewModel.mediaItemData.value != null
            if (!fromRecreation || !hasActiveMedia) {
                if (containsKey(Song::class.java.name)) {
                    mSong = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        getParcelable(Song::class.java.name, Song::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        getParcelable<Song>(Song::class.java.name)
                    }
                    setData(mSong)
                }

                if (containsKey(MEDIA_ITEM_KEY)) {
                    mSong = Gson().fromJson(getString(MEDIA_ITEM_KEY), Song::class.java)
                    setData(mSong)
                }
            }
        }
    }

    /** 平板：播放队列以居中悬浮面板显示，避免整行横跨 1280dp 屏幕。 */
    private fun setupTabletPlayerLayout() {
        if (!resources.getBoolean(R.bool.is_tablet)) return
        val maxWidth = resources.getDimensionPixelSize(R.dimen.queue_sheet_max_width)
        val screenWidth = resources.displayMetrics.widthPixels
        val sheet = binding.songPlayerQueueBottomSheet
        val lp = sheet.layoutParams as CoordinatorLayout.LayoutParams
        lp.width = minOf(screenWidth, maxWidth)
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        sheet.layoutParams = lp
    }

    fun setData(song : Song?){
        song?.let {song->
            // Check if this song is already playing
            val currentMediaItem = songPlayerViewModel.mediaItemData.value
            val isSameSong = currentMediaItem?.mediaId == song.id
            
            // Only play if it's a different song
            // If it's the same song, the service is already playing it, so we don't need to restart
            if (!isSameSong) {
                val mediaItems = ArrayList<MediaItem>()
                mSongList?.forEach {
                    mediaItems.add(it.createMediaItem())
                }
                play(mediaItems, song.createMediaItem())
            }
            // If it's the same song, do nothing - the service is already playing it
            // and the UI will be updated via the ViewModel observers
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        binding = ActivitySongPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        StatusBarUtils.setupStatusBarImmersive(this, binding.songPlayerContent)

        setSupportActionBar(binding.songPlayerToolbar)
        binding.songPlayerToolbar.setNavigationOnClickListener {
            finishWithSlideDown()
        }

        setupQueueUi()
        setupTabletPlayerLayout()
        handleIntent(intent, fromRecreation = savedInstanceState != null)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (queueBottomSheetBehavior?.state == BottomSheetBehavior.STATE_EXPANDED) {
                    queueBottomSheetBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
                } else {
                    finishWithSlideDown()
                }
            }
        })
        
        // Ensure service is bound so we can receive player state updates
        // This is important even if the song is already playing
        // If service is not already bound, bind it now
        bindPlayerService()

        with(songPlayerViewModel) {
            songDurationData.observe(this@SongPlayerActivity, Observer {
                binding.songPlayerProgressSeekBar.max = it
            })

            songDurationTextData.observe(this@SongPlayerActivity,{
                binding.songPlayerTotalTimeTextView.text = it
            })

            songPositionTextData.observe(this@SongPlayerActivity,
                { t -> if (!binding.songPlayerProgressSeekBar.isPressed) binding.songPlayerPassedTimeTextView.text = t })

            songPositionData.observe(this@SongPlayerActivity, {
                if (!binding.songPlayerProgressSeekBar.isPressed) binding.songPlayerProgressSeekBar.progress = it.toInt()
            })

            repeatModeData.observe(this@SongPlayerActivity, { mode ->
                // Kept for compatibility, but UI now uses playModeData
            })

            isShuffleData.observe(this@SongPlayerActivity, {
                // Kept for compatibility, but UI now uses playModeData
            })

            playModeData.observe(this@SongPlayerActivity, { mode ->
                binding.songPlayerShuffleImageView.setImageResource(
                    when (mode) {
                        2 -> R.drawable.ic_repeat_one_color_primary_vector
                        3 -> R.drawable.ic_shuffle_color_primary_vector
                        else -> R.drawable.ic_repeat_color_primary_vector
                    }
                )
            })

            isPlayingData.observe(this@SongPlayerActivity, {
                binding.songPlayerToggleImageView.setImageResource(
                    if (it) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_24
                )
                binding.stars.setPlaying(it)
            })

            mediaItemData.observe(this@SongPlayerActivity, {
                loadInitialData(Song(it))
            })
        }

        val threshold = 56 * resources.displayMetrics.density
        val artwork = binding.songPlayerArtworkCard
        binding.songPlayerContainer.setOnTouchListener { _, event ->
            if (queueBottomSheetBehavior?.state != BottomSheetBehavior.STATE_COLLAPSED) {
                return@setOnTouchListener false
            }
            val dx = event.rawX - downRawX
            val dy = event.rawY - downRawY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    artwork.animate().cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    artwork.translationX = dx * 0.28f
                    artwork.translationY = dy.coerceAtLeast(0f) * 0.32f
                    artwork.rotation = dx / artwork.width.coerceAtLeast(1) * 6
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    artwork.animate().translationX(0f).translationY(0f).rotation(0f)
                        .setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(0.65f)).start()
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (dy > threshold && dy > abs(dx) * 1.5f) {
                            finishWithSlideDown()
                        } else if (abs(dx) > threshold && abs(dx) > abs(dy) * 1.5f && (mSongList?.size ?: 0) > 1) {
                            if (dx > 0) previous() else next()
                        }
                    }
                }
            }
            true
        }

        binding.songPlayerProgressSeekBar.setOnSeekBarChangeListener(object :
            SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(p0: SeekBar?, p1: Int, p2: Boolean) {
                if (p2 && p0?.isPressed == true) {
                    binding.songPlayerPassedTimeTextView.text = android.text.format.DateUtils.formatElapsedTime(p1 / 1000L)
                } else if (p2) seekTo(p1.toLong())
            }

            override fun onStartTrackingTouch(p0: SeekBar?) {
                //Nothing to do here
            }

            override fun onStopTrackingTouch(p0: SeekBar?) {
                p0?.let { seekTo(it.progress.toLong()) }
            }

        })

        binding.songPlayerSkipNextImageView.setOnClickListener {
            next()
        }

        binding.songPlayerSkipBackImageView.setOnClickListener {
            previous()
        }

        binding.songPlayerToggleImageView.setOnClickListener {
            toggle()
        }

        binding.songPlayerShuffleImageView.setOnClickListener {
            togglePlayMode()
        }

        binding.songPlayerFavoriteImageView.setOnClickListener {
            toggleFavorite()
        }
    }

    override fun onStart() {
        super.onStart()
        binding.stars.setPlaying(songPlayerViewModel.isPlayingData.value == true)
    }

    override fun onStop() {
        binding.stars.setPlaying(false)
        super.onStop()
    }

    private fun setupQueueUi() {
        queueAdapter = SongQueueAdapter { song ->
            setData(song)
            updateQueueCurrentSong(song)
        }

        binding.songPlayerQueueRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@SongPlayerActivity)
            adapter = queueAdapter
            itemAnimator = null
        }

        queueBottomSheetBehavior = BottomSheetBehavior.from(binding.songPlayerQueueBottomSheet).apply {
            addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
                override fun onSlide(bottomSheet: View, slideOffset: Float) {
                    val progress = slideOffset.coerceIn(0f, 1f)
                    binding.songPlayerContent.apply {
                        scaleX = 1f - 0.06f * progress
                        scaleY = scaleX
                        alpha = 1f - 0.72f * progress
                    }
                }

                override fun onStateChanged(bottomSheet: View, newState: Int) {
                    binding.stars.setPlaying(newState != BottomSheetBehavior.STATE_EXPANDED &&
                        songPlayerViewModel.isPlayingData.value == true)
                }
            })
            isFitToContents = true
            skipCollapsed = false
            state = BottomSheetBehavior.STATE_COLLAPSED
            peekHeight = resources.getDimensionPixelSize(R.dimen.song_player_queue_peek_height)
        }

        binding.songPlayerQueueBottomSheet.post {
            queueBottomSheetBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
        }

        val toggleListener = View.OnClickListener { toggleQueueBottomSheet() }
        binding.songPlayerQueueHeader.setOnClickListener(toggleListener)
        binding.songPlayerQueueDragHandle.setOnClickListener(toggleListener)

        updateQueueMetadata()
    }

    private fun toggleQueueBottomSheet() {
        queueBottomSheetBehavior?.let { behavior ->
            behavior.state = if (behavior.state == BottomSheetBehavior.STATE_EXPANDED) {
                BottomSheetBehavior.STATE_COLLAPSED
            } else {
                BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    private fun updateQueueSongs() {
        if (!::queueAdapter.isInitialized) return
        val songs = (mSongList?.toList() ?: emptyList()).sortedWith { left, right ->
            NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
        }
        mSongList = songs.toMutableList()
        PlaybackQueueStore.updateSongs(songs)
        queueAdapter.submitSongs(songs)
        binding.songPlayerQueueCountTextView.text = getString(R.string.songs_count, songs.size)
        scrollQueueToCurrent(animated = false)
    }

    private fun updateQueueMetadata() {
        if (!this::binding.isInitialized) return
        val source = queueSource.ifEmpty { QUEUE_SOURCE_ALL }
        val sourceRes = when (source) {
            QUEUE_SOURCE_ALBUM -> R.string.song_player_queue_source_album
            QUEUE_SOURCE_ARTIST -> R.string.song_player_queue_source_artist
            QUEUE_SOURCE_GENRE -> R.string.song_player_queue_source_genre
            QUEUE_SOURCE_FOLDER -> R.string.song_player_queue_source_folder
            QUEUE_SOURCE_PLAYLIST -> R.string.song_player_queue_source_playlist
            QUEUE_SOURCE_CLOUD -> R.string.song_player_queue_source_cloud
            else -> R.string.song_player_queue_source_all
        }

        val displayName = when {
            source == QUEUE_SOURCE_CLOUD && !queueName.isNullOrBlank() ->
                getString(sourceRes) + " · " + queueName
            !queueName.isNullOrBlank() -> queueName
            else -> getString(sourceRes)
        }
        binding.songPlayerToolbar.subtitle = displayName
    }

    private fun updateQueueCurrentSong(song: Song) {
        if (!::queueAdapter.isInitialized) return
        queueAdapter.setCurrentSong(song.id)
        scrollQueueToCurrent(animated = true)
    }

    private fun scrollQueueToCurrent(animated: Boolean) {
        if (!::queueAdapter.isInitialized) return
        val index = queueAdapter.getCurrentIndex()
        if (index != -1) {
            binding.songPlayerQueueRecyclerView.post {
                if (animated) {
                    binding.songPlayerQueueRecyclerView.smoothScrollToPosition(index)
                } else {
                    binding.songPlayerQueueRecyclerView.scrollToPosition(index)
                }
            }
        }
    }

    private fun loadInitialData(aSong: Song) {
        mSong = mSongList?.firstOrNull { it.id == aSong.id } ?: aSong
        if (displayedSongId != aSong.id) {
            displayedSongId = aSong.id
            binding.songPlayerImageView.startAnimation(android.view.animation.AnimationUtils.loadAnimation(this, R.anim.cover_enter))
            binding.songPlayerTitleTextView.startAnimation(android.view.animation.AnimationUtils.loadAnimation(this, R.anim.tab_enter))
        }
        binding.songPlayerTitleTextView.text = aSong.title
        binding.songPlayerSingerNameTextView.text = aSong.artist
        // v1 网盘歌曲不写入本地歌曲表，因此不提供“喜欢”；避免把远程路径写入本地曲库。
        binding.songPlayerFavoriteImageView.visibility = if (aSong.isCloud) View.GONE else View.VISIBLE
        checkFavoriteStatus()

        // 先显示占位符
        binding.songPlayerImageView.setImageResource(R.drawable.meow_story_moon)
        
        // 如果有已存在的封面，直接显示
        if (!aSong.albumArt.isNullOrEmpty()) {
            val nonNullAlbumArt: String = aSong.albumArt ?: ""
            binding.songPlayerImageView.load(File(nonNullAlbumArt)) {
                crossfade(true)
                placeholder(R.drawable.meow_story_moon)
                CachePolicy.ENABLED
                error(R.drawable.meow_story_moon)
            }
        } else if (!aSong.isCloud) {
            // 异步加载专辑封面
            val contentResolver: ContentResolver? = contentResolver
            AlbumArtLoader.loadAlbumArtAsync(aSong, contentResolver) { song, albumArtPath ->
                // 确保还是当前播放的歌曲（防止切换歌曲后异步回调）
                if (song.id == displayedSongId && !isDestroyed) {
                    if (!albumArtPath.isNullOrEmpty()) {
                        binding.songPlayerImageView.load(File(albumArtPath)) {
                            crossfade(true)
                            placeholder(R.drawable.meow_story_moon)
                            CachePolicy.ENABLED
                            error(R.drawable.meow_story_moon)
                        }
                    }
                }
            }
        }

        updateQueueCurrentSong(aSong)
    }

    private fun finishWithSlideDown() {
        finish()
        overridePendingTransition(R.anim.no_animation, R.anim.slide_down)
    }

    companion object {
        fun start(
            context: Context,
            song: Song,
            songList: ArrayList<Song>,
            queueSource: String = QUEUE_SOURCE_ALL,
            queueName: String? = null
        ) {
            // 队列放在进程内快照，不进入 Intent；避免大文件夹触发 Binder 大小限制。
            PlaybackQueueStore.set(songList, queueSource, queueName)
            val intent = Intent(context, SongPlayerActivity::class.java).apply {
                putExtra(Song::class.java.name, song)
                putExtra(EXTRA_QUEUE_READY, true)
                putExtra(EXTRA_QUEUE_SOURCE, queueSource)
                queueName?.let { putExtra(EXTRA_QUEUE_NAME, it) }
            }
            if (context is android.app.Activity) {
                val options = ActivityOptionsCompat.makeCustomAnimation(
                    context,
                    R.anim.slide_up,
                    R.anim.no_animation
                )
                context.startActivity(intent, options.toBundle())
            } else {
                context.startActivity(intent)
            }
        }

        const val EXTRA_QUEUE_SOURCE = "EXTRA_QUEUE_SOURCE"
        const val EXTRA_QUEUE_NAME = "EXTRA_QUEUE_NAME"
        private const val EXTRA_QUEUE_READY = "EXTRA_QUEUE_READY"

        const val QUEUE_SOURCE_ALL = "ALL"
        const val QUEUE_SOURCE_ALBUM = "ALBUM"
        const val QUEUE_SOURCE_ARTIST = "ARTIST"
        const val QUEUE_SOURCE_GENRE = "GENRE"
        const val QUEUE_SOURCE_FOLDER = "FOLDER"
        const val QUEUE_SOURCE_PLAYLIST = "PLAYLIST"
        const val QUEUE_SOURCE_CLOUD = "CLOUD"
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_song_player, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_song_player_info -> {
                showSongDetail()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun toggleFavorite() {
        val song = mSong ?: return
        if (song.isCloud) return
        lifecycleScope.launch {
            try {
                if (favoritePlaylistId == -1L) {
                    favoritePlaylistId = playlistRepository.getOrCreatePlaylist("喜欢")
                }
                if (isFavorite) {
                    playlistRepository.removeSongFromPlaylist(favoritePlaylistId, song.id)
                    isFavorite = false
                    android.widget.Toast.makeText(this@SongPlayerActivity, R.string.unliked, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    // Ensure song exists in database (foreign key requirement)
                    playlistRepository.saveSongData(song)
                    playlistRepository.addSongToPlaylist(favoritePlaylistId, song.id)
                    isFavorite = true
                    android.widget.Toast.makeText(this@SongPlayerActivity, R.string.liked, android.widget.Toast.LENGTH_SHORT).show()
                }
                updateFavoriteIcon()
            } catch (e: Exception) {
                android.widget.Toast.makeText(this@SongPlayerActivity, e.message ?: "Error", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateFavoriteIcon() {
        binding.songPlayerFavoriteImageView.setColorFilter(getColor(if (isFavorite) R.color.meowPink else R.color.text_on_media))
        binding.songPlayerFavoriteImageView.setImageResource(
            if (isFavorite) R.drawable.ic_heart_24 else R.drawable.ic_heart_outline_24
        )
    }

    private fun checkFavoriteStatus() {
        val song = mSong ?: return
        if (song.isCloud) {
            isFavorite = false
            updateFavoriteIcon()
            return
        }
        lifecycleScope.launch {
            try {
                if (favoritePlaylistId == -1L) {
                    favoritePlaylistId = playlistRepository.getOrCreatePlaylist("喜欢")
                }
                val selected = playlistRepository.isSongInPlaylist(favoritePlaylistId, song.id)
                if (mSong?.id != song.id) return@launch
                isFavorite = selected
                updateFavoriteIcon()
            } catch (_: Exception) {}
        }
    }

    private fun showSongDetail() {
        val song = mSong ?: return
        SongPlayerDetailBottomSheet.show(supportFragmentManager, song, songPlayerViewModel)
    }
}
