package com.android.musicplayer.presentation.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudAccountState
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import com.android.musicplayer.databinding.ActivityTvHomeBinding
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.learning.AccountActivity
import com.android.musicplayer.presentation.learning.LearningFormat
import com.android.musicplayer.presentation.learning.LearningHubActivity
import com.android.musicplayer.presentation.learning.LessonUnlockDialog
import com.android.musicplayer.presentation.learning.ParentReportActivity
import com.android.musicplayer.presentation.learning.RewardsActivity
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.presentation.learning.VideoLibraryViewModel
import com.android.musicplayer.presentation.main.MainViewModel
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.songplayer.PlaybackQueueStore
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.ThemeManager
import com.android.player.BaseSongPlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import kotlin.math.roundToInt

private enum class TvSection { LISTEN, WATCH, GROWTH, SETTINGS }

/**
 * Android TV 专属首页：只用遥控器方向键 + 确认键就能完成两件事——
 * 直接熏听（按文件夹/歌曲一键播放）和看动画学英语（直接选集）。
 */
class TvHomeActivity : BaseSongPlayerActivity() {

    private lateinit var binding: ActivityTvHomeBinding
    internal val viewModel: MainViewModel by viewModel()
    private val videoViewModel: VideoLibraryViewModel by viewModel()
    private val baiduAccountManager: BaiduAccountManager by inject()
    private val lessonRepository: LessonRepository by inject()
    private val syncManager: LearningSyncManager by inject()

    private lateinit var folderAdapter: TvFolderAdapter
    private lateinit var songRowAdapter: TvSongAdapter
    private lateinit var lessonAdapter: TvLessonAdapter
    private var lessonLayoutManager: GridLayoutManager? = null

    private var currentSection = TvSection.LISTEN
    private var songRowItems: List<Song> = emptyList()
    private var songRowTitle: String = ""
    private var lessonCount = 0
    private var completedLessonCount = 0
    private var totalStars = 0
    private var dueWords = 0
    private var playbackIsPlaying = false
    private var pendingPlaybackTitle: String? = null
    private var pendingPlaybackArtist: String? = null

    private val navItems: List<Pair<View, TvSection>>
        get() = listOf(
            binding.tvNavListen to TvSection.LISTEN,
            binding.tvNavWatch to TvSection.WATCH,
            binding.tvNavGrowth to TvSection.GROWTH,
            binding.tvNavSettings to TvSection.SETTINGS
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityTvHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        setupNavigation()
        setupListenSection()
        setupWatchSection()
        setupGrowthSection()
        setupSettingsSection()
        setupNowPlaying()
        observeData()

        selectSection(TvSection.LISTEN, focusContent = true)
        updateVideoAvailability()
        updateCloudBindingSummary()
        viewModel.loadData()
        bindPlayerService()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            updateVideoAvailability()
            updateCloudBindingSummary()
            updateHero()
        }
        viewModel.loadData()
        syncManager.requestSync()
    }

    private fun updateVideoAvailability() {
        val allowed = UsageLimitController.isVideoPlaybackAllowed(this)
        binding.tvNavWatch.isVisible = allowed
        if (!allowed && currentSection == TvSection.WATCH) {
            selectSection(TvSection.LISTEN, focusContent = true)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !::binding.isInitialized) return
        val focused = binding.root.findFocus()
        if (focused == null || !focused.isShown) {
            binding.root.post {
                val current = binding.root.findFocus()
                if (current == null || !current.isShown) {
                    focusSectionDefault(currentSection)
                }
            }
        }
    }

    private fun applyInsets() {
        val baseLeft = binding.root.paddingLeft
        val baseTop = binding.root.paddingTop
        val baseRight = binding.root.paddingRight
        val baseBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val focused = currentFocus
                if (focused != null && !isDescendantOf(focused, binding.tvNav)) {
                    focusSelectedNav()
                } else {
                    finish()
                }
            }
        })
    }

    private fun setupNavigation() {
        navItems.forEach { (item, section) ->
            item.setOnClickListener {
                selectSection(section, focusContent = true)
            }
            item.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                ) {
                    selectSection(section, focusContent = true)
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun selectSection(section: TvSection, focusContent: Boolean) {
        currentSection = section
        binding.tvListen.root.isVisible = section == TvSection.LISTEN
        binding.tvWatch.root.isVisible = section == TvSection.WATCH
        binding.tvGrowth.root.isVisible = section == TvSection.GROWTH
        binding.tvSettings.root.isVisible = section == TvSection.SETTINGS
        navItems.forEach { (item, target) -> item.isSelected = target == section }
        if (focusContent) {
            binding.root.post {
                if (currentSection == section) focusSectionDefault(section)
            }
        }
    }

    private fun focusSectionDefault(section: TvSection) {
        when (section) {
            TvSection.LISTEN -> focusView(binding.tvListen.tvHeroPlay)
            TvSection.WATCH -> {
                if (lessonAdapter.itemCount > 0) {
                    focusFirstLesson()
                } else {
                    focusView(binding.tvWatch.tvWatchEmptyAction)
                }
            }
            TvSection.GROWTH -> focusView(binding.tvGrowth.tvGrowthHub)
            TvSection.SETTINGS -> focusView(binding.tvSettings.tvSettingManage)
        }
    }

    private fun focusFirstLesson() {
        val grid = binding.tvWatch.tvLessonGrid
        grid.post {
            grid.scrollToPosition(0)
            grid.post {
                val holder = grid.findViewHolderForAdapterPosition(0)
                if (holder != null) {
                    focusView(holder.itemView)
                } else {
                    focusView(binding.tvWatch.tvWatchManage)
                }
            }
        }
    }

    private fun focusSelectedNav() {
        val target = navItems.firstOrNull { it.second == currentSection }?.first ?: return
        focusView(target)
    }

    /** 电视/模拟器上都立即给出可见焦点；触屏设备上退回 requestFocusFromTouch。 */
    private fun focusView(view: View): Boolean =
        view.requestFocus() || view.requestFocusFromTouch()

    private fun isDescendantOf(view: View, parent: View): Boolean {
        var current: Any? = view
        while (current is View) {
            if (current === parent) return true
            current = current.parent
        }
        return false
    }

    // ---------------------------------------------------------------- 熏听

    private fun setupListenSection() {
        folderAdapter = TvFolderAdapter { folder -> playFolder(folder) }
        binding.tvListen.tvFolderList.apply {
            layoutManager = LinearLayoutManager(
                this@TvHomeActivity,
                RecyclerView.HORIZONTAL,
                false
            )
            adapter = folderAdapter
            itemAnimator = null
        }

        songRowAdapter = TvSongAdapter { song ->
            if (songRowItems.isNotEmpty()) {
                val index = songRowItems.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                playSongs(
                    songRowItems,
                    index,
                    SongPlayerActivity.QUEUE_SOURCE_ALL,
                    songRowTitle
                )
            }
        }
        binding.tvListen.tvRecentList.apply {
            layoutManager = LinearLayoutManager(
                this@TvHomeActivity,
                RecyclerView.HORIZONTAL,
                false
            )
            adapter = songRowAdapter
            itemAnimator = null
        }

        binding.tvListen.tvHeroPlay.setOnClickListener { onHeroPlay() }
        binding.tvListen.tvHeroShuffle.setOnClickListener { onHeroShuffle() }
        TvFocusStyler.install(
            binding.tvListen.tvHeroPlay,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.tvListen.tvHeroShuffle,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private fun updateListenData() {
        val folders = viewModel.folders.value.orEmpty()
        folderAdapter.submitList(folders)
        binding.tvListen.tvFolderList.isVisible = folders.isNotEmpty()
        binding.tvListen.tvFolderEmpty.isVisible = folders.isEmpty()
        binding.tvListen.tvFolderCount.text = if (folders.isEmpty()) {
            ""
        } else {
            getString(R.string.tv_folder_total, folders.size)
        }

        val recent = viewModel.recentlyPlayedSongs.value.orEmpty()
        val mostListened = viewModel.mostListenedSongs.value.orEmpty()
        val allSongs = viewModel.songs.value.orEmpty()
        val (titleRes, items) = when {
            recent.isNotEmpty() -> R.string.tv_songs_recent to recent
            mostListened.isNotEmpty() -> R.string.tv_songs_most to mostListened
            else -> R.string.tv_songs_recommend to allSongs.take(10)
        }
        songRowTitle = getString(titleRes)
        songRowItems = items
        binding.tvListen.tvRecentTitle.setText(titleRes)
        songRowAdapter.submitList(items)
        binding.tvListen.tvRecentList.isVisible = items.isNotEmpty()
        binding.tvListen.tvRecentEmpty.isVisible = items.isEmpty()
        binding.tvListen.tvRecentEmpty.setText(
            if (allSongs.isEmpty() && recent.isEmpty()) {
                R.string.tv_empty_music
            } else {
                R.string.tv_songs_empty
            }
        )
        updateHero()
        updateGrowth()
    }

    private fun onHeroPlay() {
        if (hasActivePlayback()) {
            toggle()
            return
        }
        val recent = viewModel.recentlyPlayedSongs.value.orEmpty()
        val allSongs = viewModel.songs.value.orEmpty()
        if (recent.isNotEmpty()) {
            playSongs(
                recent,
                0,
                SongPlayerActivity.QUEUE_SOURCE_ALL,
                getString(R.string.tv_songs_recent)
            )
        } else if (allSongs.isNotEmpty()) {
            playSongs(
                allSongs.shuffled(),
                0,
                SongPlayerActivity.QUEUE_SOURCE_ALL,
                getString(R.string.tv_songs_recommend)
            )
        } else {
            Toast.makeText(this, R.string.tv_empty_music, Toast.LENGTH_SHORT).show()
        }
    }

    private fun onHeroShuffle() {
        val allSongs = viewModel.songs.value.orEmpty()
        if (allSongs.isEmpty()) {
            Toast.makeText(this, R.string.tv_empty_music, Toast.LENGTH_SHORT).show()
            return
        }
        playSongs(
            allSongs.shuffled(),
            0,
            SongPlayerActivity.QUEUE_SOURCE_ALL,
            getString(R.string.tv_listen_shuffle)
        )
    }

    private fun playFolder(folder: MusicFolder) {
        val librarySongs = viewModel.songs.value.orEmpty()
        val unknownArtist = getString(R.string.unknown_artist)
        lifecycleScope.launch {
            val songs = withContext(Dispatchers.IO) {
                TvMusicQueueBuilder.songsForFolder(folder.path, librarySongs, unknownArtist)
            }
            if (songs.isEmpty()) {
                Toast.makeText(this@TvHomeActivity, R.string.tv_folder_empty_toast, Toast.LENGTH_SHORT)
                    .show()
                return@launch
            }
            playSongs(
                songs,
                0,
                SongPlayerActivity.QUEUE_SOURCE_FOLDER,
                folder.name
            )
        }
    }

    private fun playSongs(
        songs: List<Song>,
        startIndex: Int,
        queueSource: String,
        queueName: String?
    ) {
        if (songs.isEmpty()) return
        val index = startIndex.coerceIn(0, songs.lastIndex)
        val startSong = songs[index]
        val title = startSong.title?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown_song)
        val artist = startSong.artist?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown_artist)

        PlaybackQueueStore.set(songs, queueSource, queueName)
        val mediaItems = ArrayList<MediaItem>(songs.size)
        songs.forEach { mediaItems.add(it.createMediaItem()) }

        pendingPlaybackTitle = title
        pendingPlaybackArtist = artist
        binding.tvNowPlayingBar.isVisible = true
        binding.tvNowPlayingTitle.text = title
        binding.tvNowPlayingArtist.text = artist
        binding.tvNowPlayingProgress.progress = 0
        binding.tvNowPlayingTime.text = getString(
            R.string.tv_now_playing_time,
            LearningFormat.clock(0L),
            LearningFormat.clock(0L)
        )
        updatePlaybackUi(true)
        updateHero()
        play(mediaItems, mediaItems[index])
    }

    private fun hasActivePlayback(): Boolean =
        songPlayerViewModel.mediaItemData.value != null || pendingPlaybackTitle != null

    private fun updateHero() {
        if (!::binding.isInitialized) return
        val hero = binding.tvListen
        val mediaItem = songPlayerViewModel.mediaItemData.value
        val hasActive = mediaItem != null || pendingPlaybackTitle != null
        if (!hasActive) {
            hero.tvHeroChip.setText(R.string.tv_listen_hero_chip_ready)
            hero.tvHeroTitle.setText(R.string.tv_listen_hero_title_idle)
            hero.tvHeroSubtitle.setText(R.string.tv_listen_hero_subtitle_idle)
            hero.tvHeroPlay.setText(R.string.tv_listen_play)
            hero.tvHeroPlay.setIconResource(R.drawable.baseline_play_arrow_24)
            return
        }
        val title = mediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: pendingPlaybackTitle
            ?: getString(R.string.unknown_song)
        val artist = mediaItem?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: pendingPlaybackArtist
            ?: getString(R.string.unknown_artist)
        if (playbackIsPlaying) {
            hero.tvHeroChip.setText(R.string.tv_listen_hero_chip_playing)
            hero.tvHeroTitle.text = getString(R.string.tv_listen_hero_title_playing, title)
            hero.tvHeroSubtitle.text = getString(
                R.string.tv_listen_hero_subtitle_playing,
                artist
            )
            hero.tvHeroPlay.setText(R.string.tv_listen_pause)
            hero.tvHeroPlay.setIconResource(R.drawable.baseline_pause_24)
        } else {
            hero.tvHeroChip.setText(R.string.tv_listen_hero_chip_continue)
            hero.tvHeroTitle.text = getString(R.string.tv_listen_hero_title_continue, title)
            hero.tvHeroSubtitle.text = getString(R.string.tv_listen_hero_subtitle_continue, title)
            hero.tvHeroPlay.setText(R.string.tv_listen_continue)
            hero.tvHeroPlay.setIconResource(R.drawable.baseline_play_arrow_24)
        }
    }

    // ---------------------------------------------------------------- 看动画

    private fun setupWatchSection() {
        lessonAdapter = TvLessonAdapter(object : TvLessonAdapter.Listener {
            override fun onOpenLesson(lesson: LessonSummary) = openLesson(lesson)
            override fun onLockedLesson(lesson: LessonSummary) {
                LessonUnlockDialog.show(this@TvHomeActivity, lesson, lessonRepository)
            }
        })
        val manager = GridLayoutManager(this, initialLessonSpanCount())
        lessonLayoutManager = manager
        binding.tvWatch.tvLessonGrid.apply {
            layoutManager = manager
            adapter = lessonAdapter
            itemAnimator = null
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                val width = right - left
                if (width > 0 && width != oldRight - oldLeft) {
                    val spans = spanCountForWidth(width)
                    if (manager.spanCount != spans) manager.spanCount = spans
                }
            }
        }
        binding.tvWatch.tvWatchManage.setOnClickListener {
            ParentGate.require(this) {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoLibraryActivity::class.java))
                }
            }
        }
        binding.tvWatch.tvWatchEmptyAction.setOnClickListener {
            ParentGate.require(this) {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoImportActivity::class.java))
                }
            }
        }
        TvFocusStyler.install(
            binding.tvWatch.tvWatchManage,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.tvWatch.tvWatchEmptyAction,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private fun initialLessonSpanCount(): Int {
        val contentWidthDp = resources.configuration.screenWidthDp - 208 - 24 - 48
        return (contentWidthDp / 205).coerceIn(2, 5)
    }

    private fun spanCountForWidth(widthPx: Int): Int {
        val widthDp = widthPx / resources.displayMetrics.density.coerceAtLeast(1f)
        return (widthDp / 205f).toInt().coerceIn(2, 5)
    }

    private fun applyLessons(lessons: List<LessonSummary>) {
        lessonAdapter.submitList(lessons)
        lessonCount = lessons.size
        completedLessonCount = lessons.count { it.completed }
        val empty = lessons.isEmpty()
        binding.tvWatch.tvLessonGrid.isVisible = !empty
        binding.tvWatch.tvWatchEmpty.isVisible = empty
        videoViewModel.ensureMissingThumbnails(lessons)
        updateGrowth()
        if (currentSection == TvSection.WATCH) {
            binding.root.post {
                if (currentSection != TvSection.WATCH) return@post
                val focused = binding.root.findFocus()
                if (focused == null || !focused.isShown) {
                    focusSectionDefault(TvSection.WATCH)
                }
            }
        }
    }

    private fun openLesson(lesson: LessonSummary) {
        if (!ensureVideoPlaybackAllowed()) return
        startActivity(
            Intent(this, VideoLessonActivity::class.java)
                .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, lesson.id)
        )
    }

    private fun ensureVideoPlaybackAllowed(): Boolean {
        if (UsageLimitController.isVideoPlaybackAllowed(this)) return true
        Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
        return false
    }

    // ---------------------------------------------------------------- 成长

    private fun setupGrowthSection() {
        binding.tvGrowth.tvGrowthHub.setOnClickListener {
            startActivity(Intent(this, LearningHubActivity::class.java))
        }
        binding.tvGrowth.tvGrowthRewards.setOnClickListener {
            startActivity(Intent(this, RewardsActivity::class.java))
        }
        binding.tvGrowth.tvGrowthReport.setOnClickListener {
            startActivity(Intent(this, ParentReportActivity::class.java))
        }
        binding.tvGrowth.tvGrowthHistory.setOnClickListener {
            startActivity(Intent(this, ListeningHistoryActivity::class.java))
        }
        listOf(
            binding.tvGrowth.tvGrowthHub,
            binding.tvGrowth.tvGrowthRewards,
            binding.tvGrowth.tvGrowthReport,
            binding.tvGrowth.tvGrowthHistory
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private fun updateGrowth() {
        if (!::binding.isInitialized) return
        val totalMillis = viewModel.totalListeningMillis.value ?: 0L
        val level = ListeningTimeFormatter.levelFor(totalMillis)
        val remaining = ListeningTimeFormatter.millisUntilNextLevel(totalMillis)
        binding.tvListen.tvListenLevelChip.text = getString(R.string.tv_growth_level, level)
        binding.tvGrowth.tvGrowthLevel.text = getString(R.string.tv_growth_level, level)
        binding.tvGrowth.tvGrowthTotal.text = getString(
            R.string.tv_growth_total,
            ListeningTimeFormatter.format(totalMillis)
        )
        binding.tvGrowth.tvGrowthNext.text = getString(
            R.string.tv_growth_next,
            ListeningTimeFormatter.format(remaining)
        )
        binding.tvGrowth.tvGrowthLessonsValue.text = getString(
            R.string.tv_growth_lessons_value,
            completedLessonCount,
            lessonCount
        )
        binding.tvGrowth.tvGrowthStarsValue.text = getString(
            R.string.tv_growth_stars_value,
            totalStars
        )
        binding.tvGrowth.tvGrowthWordsValue.text = getString(
            R.string.tv_growth_words_value,
            dueWords
        )
    }

    // ---------------------------------------------------------------- 家长设置

    private fun setupSettingsSection() {
        binding.tvSettings.tvSettingManage.setOnClickListener {
            ParentGate.require(this) {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoLibraryActivity::class.java))
                }
            }
        }
        binding.tvSettings.tvSettingImport.setOnClickListener {
            ParentGate.require(this) {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoImportActivity::class.java))
                }
            }
        }
        binding.tvSettings.tvSettingCloud.setOnClickListener {
            ParentGate.require(this) {
                startActivity(Intent(this, TvCloudBindActivity::class.java))
            }
        }
        binding.tvSettings.tvSettingAccount.setOnClickListener {
            ParentGate.require(this) {
                startActivity(Intent(this, AccountActivity::class.java))
            }
        }
        binding.tvSettings.tvSettingApp.setOnClickListener {
            ParentGate.require(this) {
                startActivity(
                    Intent(this, com.android.musicplayer.presentation.settings.SettingsActivity::class.java)
                )
            }
        }
        listOf(
            binding.tvSettings.tvSettingManage,
            binding.tvSettings.tvSettingImport,
            binding.tvSettings.tvSettingCloud,
            binding.tvSettings.tvSettingAccount,
            binding.tvSettings.tvSettingApp
        ).forEach {
            TvFocusStyler.install(it, 1.02f)
        }
    }

    // ---------------------------------------------------------------- 播放条

    private fun updateCloudBindingSummary() {
        val account = baiduAccountManager.state.value
        val summary = when {
            !baiduAccountManager.isConfigured ->
                getString(R.string.tv_setting_cloud_unconfigured)
            account is CloudAccountState.Connected -> getString(
                R.string.tv_setting_cloud_connected,
                account.profile?.name?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.tv_cloud_profile_default)
            )
            account is CloudAccountState.Authorizing ->
                getString(R.string.tv_setting_cloud_waiting)
            (account as? CloudAccountState.Disconnected)?.failure ==
                CloudFailureReason.AUTH_REQUIRED ->
                getString(R.string.tv_setting_cloud_expired)
            else -> getString(R.string.tv_setting_cloud_desc)
        }
        binding.tvSettings.tvSettingCloudDesc.text = summary
    }

    private fun setupNowPlaying() {
        binding.tvNowPlayingPlayPause.setOnClickListener {
            if (hasActivePlayback()) toggle() else onHeroPlay()
        }
        binding.tvNowPlayingNext.setOnClickListener {
            if (hasActivePlayback()) next()
        }
        TvFocusStyler.install(
            binding.tvNowPlayingPlayPause,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.tvNowPlayingNext,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        songPlayerViewModel.mediaItemData.observe(this) { mediaItem ->
            updateNowPlaying(mediaItem)
        }
        songPlayerViewModel.isPlayingData.observe(this) { isPlaying ->
            if (isPlaying != null) {
                updatePlaybackUi(isPlaying)
                updateHero()
            }
        }
        songPlayerViewModel.songDurationData.observe(this) { updateNowPlayingProgress() }
        songPlayerViewModel.songPositionData.observe(this) { updateNowPlayingProgress() }
    }

    private fun updateNowPlaying(mediaItem: MediaItem?) {
        if (!::binding.isInitialized) return
        if (mediaItem == null) {
            if (pendingPlaybackTitle == null) {
                binding.tvNowPlayingBar.isVisible = false
            }
            updateHero()
            return
        }
        pendingPlaybackTitle = null
        pendingPlaybackArtist = null
        val title = mediaItem.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown_song)
        val artist = mediaItem.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown_artist)
        binding.tvNowPlayingBar.isVisible = true
        binding.tvNowPlayingTitle.text = title
        binding.tvNowPlayingArtist.text = artist
        val artwork = mediaItem.mediaMetadata.artworkUri
        if (artwork != null) {
            binding.tvNowPlayingArt.load(artwork) {
                crossfade(true)
                placeholder(R.drawable.meow_story_moon_thumb)
                error(R.drawable.meow_story_moon_thumb)
            }
        } else {
            binding.tvNowPlayingArt.setImageResource(R.drawable.meow_story_moon_thumb)
        }
        updateHero()
    }

    private fun updatePlaybackUi(isPlaying: Boolean) {
        playbackIsPlaying = isPlaying
        binding.tvNowPlayingPlayPause.setImageResource(
            if (isPlaying) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_24
        )
        binding.tvNowPlayingPlayPause.contentDescription = getString(
            if (isPlaying) R.string.tv_now_playing_pause else R.string.tv_now_playing_play
        )
    }

    private fun updateNowPlayingProgress() {
        if (!::binding.isInitialized) return
        val position = songPlayerViewModel.songPositionData.value ?: 0L
        val duration = songPlayerViewModel.songDurationData.value ?: 0
        val progress = if (duration > 0) {
            ((position.toDouble() * 100.0) / duration).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        binding.tvNowPlayingProgress.progress = progress
        binding.tvNowPlayingTime.text = getString(
            R.string.tv_now_playing_time,
            LearningFormat.clock(position),
            LearningFormat.clock(duration.toLong())
        )
    }

    // ---------------------------------------------------------------- 数据与按键

    private fun observeData() {
        viewModel.songs.observe(this) { updateListenData() }
        viewModel.folders.observe(this) { updateListenData() }
        viewModel.recentlyPlayedSongs.observe(this) { updateListenData() }
        viewModel.mostListenedSongs.observe(this) { updateListenData() }
        viewModel.totalListeningMillis.observe(this) { updateGrowth() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                videoViewModel.lessons.collect { applyLessons(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                videoViewModel.totalStars.collect {
                    totalStars = it
                    updateGrowth()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                videoViewModel.dueCount.collect {
                    dueWords = it
                    updateGrowth()
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    val active = hasActivePlayback()
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> if (active) pause()
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            if (active) {
                                if (!playbackIsPlaying) toggle()
                            } else {
                                onHeroPlay()
                            }
                        }
                        else -> if (active) toggle() else onHeroPlay()
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (hasActivePlayback()) {
                        next()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (hasActivePlayback()) {
                        previous()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
