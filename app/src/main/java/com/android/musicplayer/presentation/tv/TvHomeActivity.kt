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
import androidx.core.view.doOnPreDraw
import com.android.musicplayer.data.model.CloudException
import com.android.musicplayer.databinding.ViewTvWatchBinding
import com.android.musicplayer.databinding.ViewTvGrowthBinding
import com.android.musicplayer.databinding.ViewTvSettingsBinding
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.domain.WordbookRepository
import com.android.musicplayer.learning.progress.LearningProgressStore
import com.android.musicplayer.presentation.learning.VideoLessonActivity
import com.android.musicplayer.presentation.settings.FolderManageActivity
import com.android.musicplayer.utils.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.databinding.ActivityTvHomeBinding
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.learning.AccountActivity
import com.android.musicplayer.presentation.learning.LearningFormat
import com.android.musicplayer.presentation.learning.LearningHubActivity
import com.android.musicplayer.presentation.learning.ParentReportActivity
import com.android.musicplayer.presentation.learning.RewardsActivity
import com.android.musicplayer.presentation.learning.VideoFolder
import com.android.musicplayer.presentation.learning.VideoFolderAdapter
import com.android.musicplayer.presentation.learning.videoFolders
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.presentation.parent.ParentGate
import com.android.musicplayer.presentation.songplayer.PlaybackQueueStore
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.AppPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.android.player.BaseSongPlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import kotlin.math.roundToInt

private enum class TvSection { LISTEN, WATCH, GROWTH, SETTINGS }

/**
 * Android TV 专属首页：只用遥控器方向键 + 确认键就能完成两件事——
 * 直接熏听（按文件夹/歌曲一键播放）和看动画学英语（直接选集）。
 */
class TvHomeActivity : BaseSongPlayerActivity() {

    private lateinit var binding: ActivityTvHomeBinding
    private lateinit var watch: ViewTvWatchBinding
    private lateinit var growth: ViewTvGrowthBinding
    private lateinit var settings: ViewTvSettingsBinding
    private val library: TvHomeLibrary by inject()
    private val stats: ListeningStatsRepository by inject()
    private val lessons: LessonRepository by inject()
    private val wordbook: WordbookRepository by inject()
    private var shelf: TvShelf? = null
    private var loadFailed = false
    private var playWhenReady = false
    private var libraryJob: Job? = null
    private var queueJob: Job? = null
    private var sectionJob: Job? = null
    private var totalMillis = 0L
    private var lastSecond = -1L
    private var lastDuration = -1
    private var reported = false
    private val lastFocus = mutableMapOf<TvSection, View>()
    private val baiduAccountManager: BaiduAccountManager by inject()
    private val syncManager: LearningSyncManager by inject()
    private val cloudMusicRepository: CloudMusicRepository by inject()

    private lateinit var folderAdapter: TvFolderAdapter
    private lateinit var songRowAdapter: TvSongAdapter
    private lateinit var watchFolderAdapter: VideoFolderAdapter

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

    private val navItems by lazy(LazyThreadSafetyMode.NONE) {
        listOf(
            binding.tvNavListen to TvSection.LISTEN,
            binding.tvNavWatch to TvSection.WATCH,
            binding.tvNavGrowth to TvSection.GROWTH,
            binding.tvNavSettings to TvSection.SETTINGS
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTvHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // The opaque root replaces the starting window. Do not draw it behind every frame.
        window.setBackgroundDrawable(null)
        applyInsets()
        setupNavigation()
        setupListenSection()
        setupNowPlaying()
        updateVideoAvailability()
        val restored = TvSection.entries.firstOrNull { it.name == savedInstanceState?.getString("section") }
        selectSection(restored ?: TvSection.LISTEN, focusContent = true)
        binding.root.doOnPreDraw { root ->
            root.post {
                if (isDestroyed || isFinishing) return@post
                val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
                val art = if (night == android.content.res.Configuration.UI_MODE_NIGHT_YES) {
                    R.drawable.meow_story_moon
                } else R.drawable.meow_story_sunrise
                binding.tvListen.tvHeroArt.load(art) { crossfade(160) }
                observeHome()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("section", currentSection.name)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        updateVideoAvailability()
        if (::settings.isInitialized) updateQuizFrequencySummary()
        // A new service is created by play() only. Reattach to an existing queue on return.
        if (songPlayerViewModel.mediaItemData.value != null) bindPlayerService()
    }

    override fun onStop() {
        cancelPreparation()
        libraryJob?.cancel()
        super.onStop()
    }

    private fun updateVideoAvailability() {
        val allowed = UsageLimitController.isVideoPlaybackAllowed(this)
        binding.tvNavWatch.isVisible = allowed
        if (::settings.isInitialized) {
            settings.tvSettingManage.isVisible = allowed
            settings.tvSettingImport.isVisible = allowed
            settings.tvSettingQuiz.isVisible = allowed
        }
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
                if (queueJob?.isActive == true || playWhenReady) {
                    cancelPreparation()
                    return
                }
                val focused = binding.root.findFocus()
                if (focused != null && !isDescendantOf(focused, binding.tvNav)) {
                    focusSelectedNav()
                } else {
                    finish()
                }
            }
        })
    }

    private fun setupNavigation() {
        binding.root.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (old != null && new != null && isDescendantOf(old, binding.tvContent) &&
                isDescendantOf(new, binding.tvNav)
            ) lastFocus[currentSection] = old
        }
        navItems.forEach { (item, section) ->
            item.setOnClickListener {
                selectSection(section, focusContent = true)
            }
            item.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                ) {
                    if (event.repeatCount == 0) selectSection(section, focusContent = true)
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun selectSection(section: TvSection, focusContent: Boolean) {
        if (section == TvSection.WATCH && !binding.tvNavWatch.isVisible) {
            selectSection(TvSection.LISTEN, focusContent)
            return
        }
        when (section) {
            TvSection.WATCH -> if (!::watch.isInitialized) {
                watch = ViewTvWatchBinding.bind(binding.tvWatchStub.inflate())
                setupWatchSection()
            }
            TvSection.GROWTH -> if (!::growth.isInitialized) {
                growth = ViewTvGrowthBinding.bind(binding.tvGrowthStub.inflate())
                setupGrowthSection()
                updateGrowth()
            }
            TvSection.SETTINGS -> if (!::settings.isInitialized) {
                settings = ViewTvSettingsBinding.bind(binding.tvSettingsStub.inflate())
                setupSettingsSection()
                updateVideoAvailability()
            }
            TvSection.LISTEN -> Unit
        }
        val changed = currentSection != section
        currentSection = section
        binding.tvListen.root.isVisible = section == TvSection.LISTEN
        if (::watch.isInitialized) watch.root.isVisible = section == TvSection.WATCH
        if (::growth.isInitialized) growth.root.isVisible = section == TvSection.GROWTH
        if (::settings.isInitialized) settings.root.isVisible = section == TvSection.SETTINGS
        navItems.forEach { (item, target) -> item.isSelected = target == section }
        if (changed) {
            observeSection(section)
            val panel = sectionRoot(section)
            panel.animate().cancel()
            panel.alpha = 0.76f
            panel.animate().alpha(1f).setDuration(140L).start()
        }
        if (focusContent) {
            binding.root.post {
                if (currentSection == section) focusSectionDefault(section)
            }
        }
    }

    private fun sectionRoot(section: TvSection): View = when (section) {
        TvSection.LISTEN -> binding.tvListen.root
        TvSection.WATCH -> watch.root
        TvSection.GROWTH -> growth.root
        TvSection.SETTINGS -> settings.root
    }

    private fun focusSectionDefault(section: TvSection) {
        val last = lastFocus[section]
        if (last != null && last.isShown && isDescendantOf(last, sectionRoot(section)) &&
            focusView(last)
        ) return
        when (section) {
            TvSection.LISTEN -> focusView(binding.tvListen.tvHeroPlay)
            TvSection.WATCH -> {
                val grid = watch.tvLessonGrid
                val target = when {
                    watch.tvWatchResume.isVisible -> watch.tvWatchResume
                    watch.tvWatchEmpty.isVisible -> watch.tvWatchEmptyAction
                    else -> grid.getChildAt(0) ?: watch.tvWatchAddFolder
                }
                focusView(target)
            }
            TvSection.GROWTH -> focusView(growth.tvGrowthHub)
            TvSection.SETTINGS -> focusView(
                if (settings.tvSettingManage.isVisible) settings.tvSettingManage else settings.tvSettingMusicFolder
            )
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
        binding.tvListen.tvAddMusic.setOnClickListener { manageMusic() }
        binding.tvListen.tvConnectCloud.setOnClickListener { connectCloud() }
        TvFocusStyler.install(binding.tvListen.tvAddMusic, 1.025f)
        TvFocusStyler.install(binding.tvListen.tvConnectCloud, 1.025f)
        folderAdapter = TvFolderAdapter { item -> playFolder(item) }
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
        binding.tvListen.tvHeroShuffle.setOnClickListener {
            prepareQueue(SongPlayerActivity.QUEUE_SOURCE_ALL, getString(R.string.tv_listen_shuffle)) {
                library.shuffle()
            }
        }
        TvFocusStyler.install(
            binding.tvListen.tvHeroPlay,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
        TvFocusStyler.install(
            binding.tvListen.tvHeroShuffle,
            TvFocusStyler.BUTTON_FOCUS_SCALE
        )
    }

    private fun manageMusic() = ParentGate.require(this) {
        startActivity(Intent(this, FolderManageActivity::class.java))
    }

    private fun connectCloud() = ParentGate.require(this) {
        startActivity(Intent(this, TvCloudBindActivity::class.java))
    }

    private fun refreshShelf() {
        libraryJob?.cancel()
        loadFailed = false
        libraryJob = lifecycleScope.launch {
            val data = try {
                withContext(Dispatchers.IO) { library.read() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("TvHome", "Cannot read music library", failure)
                loadFailed = true
                playWhenReady = false
                updateHero()
                return@launch
            }
            shelf = data
            val listen = binding.tvListen
            folderAdapter.submitList(data.folders)
            listen.tvFolderList.isVisible = data.folders.isNotEmpty()
            listen.tvFolderHeader.isVisible = data.folders.isNotEmpty()
            listen.tvFolderCount.text = getString(R.string.tv_folder_total, data.folders.size)
            songRowItems = data.songs
            songRowTitle = getString(if (data.recent) R.string.tv_songs_recent else R.string.tv_songs_recommend)
            songRowAdapter.submitList(data.songs)
            listen.tvRecentTitle.text = songRowTitle
            listen.tvRecentTitle.isVisible = data.songs.isNotEmpty()
            listen.tvRecentList.isVisible = data.songs.isNotEmpty()
            listen.tvEmptyGuide.isVisible = data.empty
            if (data.empty && listen.tvSourceLocal.drawable == null) {
                listen.tvSourceLocal.load(R.drawable.meow_story_folder_forest)
                listen.tvSourceCloud.load(R.drawable.meow_story_folder_ocean)
            }
            listen.tvHeroShuffle.isVisible = data.hasLibrary
            val autoplay = playWhenReady
            playWhenReady = false
            updateHero()
            if (autoplay && !data.empty && !hasActivePlayback()) onHeroPlay()
            if (!reported) {
                listen.root.doOnPreDraw {
                    if (!reported) {
                        reported = true
                        reportFullyDrawn()
                    }
                }
            }
        }
    }

    private fun onHeroPlay(fromRemote: Boolean = false) {
        val data = shelf
        when {
            queueJob?.isActive == true || playWhenReady -> cancelPreparation()
            hasActivePlayback() -> toggle()
            loadFailed -> {
                refreshShelf()
                updateHero()
            }
            data == null -> {
                playWhenReady = true
                updateHero()
            }
            data.songs.isNotEmpty() ->
                playSongs(data.songs, 0, SongPlayerActivity.QUEUE_SOURCE_ALL, songRowTitle)
            data.folders.isNotEmpty() -> playFolder(data.folders.first())
            !fromRemote -> manageMusic()
            else -> Toast.makeText(this, R.string.tv_empty_music, Toast.LENGTH_SHORT).show()
        }
    }

    private fun playFolder(item: TvFolderItem) {
        val artist = getString(R.string.unknown_artist)
        val source = if (item is TvFolderItem.Cloud) SongPlayerActivity.QUEUE_SOURCE_CLOUD
            else SongPlayerActivity.QUEUE_SOURCE_FOLDER
        prepareQueue(source, item.displayName) {
            when (item) {
                is TvFolderItem.Local -> library.songsForFolder(item.folder, artist)
                is TvFolderItem.Cloud -> cloudSongs(item.profile, artist)
            }
        }
    }

    private suspend fun cloudSongs(profile: FolderProfile, artist: String): List<Song> =
        cloudMusicRepository.listAllTracksRecursive(profile.path)
            .sortedWith { a, b -> NaturalNameComparator.compare(a.fileName, b.fileName) }
            .map { track ->
                Song(
                    id = Song.cloudSongId(track.fsId),
                    title = track.title,
                    artist = artist,
                    path = track.path,
                    albumArt = null,
                    source = Song.SOURCE_BAIDU,
                    remoteFsId = track.fsId,
                    remotePath = track.path,
                    mimeType = track.mimeType
                )
            }

    private fun playSongs(songs: List<Song>, startIndex: Int, queueSource: String, queueName: String?) {
        prepareQueue(queueSource, queueName, startIndex) { songs }
    }

    private fun cancelPreparation() {
        if (!playWhenReady && queueJob == null) return
        playWhenReady = false
        queueJob?.cancel()
        queueJob = null
        updateHero()
    }

    // Only the latest selection may replace the current queue. Scanning a slow USB
    // drive or waiting for a cloud response must not block Back or the next selection.
    private fun prepareQueue(
        source: String,
        name: String?,
        startIndex: Int = 0,
        load: suspend () -> List<Song>
    ) {
        queueJob?.cancel()
        playWhenReady = false
        queueJob = lifecycleScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                updateHero()
                val (songs, media) = withContext(Dispatchers.IO) {
                    val songs = load()
                    val items = ArrayList<MediaItem>(songs.size)
                    for (song in songs) {
                        ensureActive()
                        items.add(song.createMediaItem())
                    }
                    songs to items
                }
                if (media.isEmpty()) {
                    Toast.makeText(this@TvHomeActivity, R.string.tv_folder_empty_toast, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val index = startIndex.coerceIn(media.indices)
                if (!requestPlayback(media, media[index])) return@launch
                PlaybackQueueStore.set(songs, source, name)
                val song = songs[index]
                pendingPlaybackTitle = song.title?.takeIf(String::isNotBlank) ?: getString(R.string.unknown_song)
                pendingPlaybackArtist = song.artist?.takeIf(String::isNotBlank) ?: getString(R.string.unknown_artist)
                binding.tvNowPlayingBar.isVisible = true
                binding.tvNowPlayingTitle.text = pendingPlaybackTitle
                binding.tvNowPlayingArtist.text = pendingPlaybackArtist
                binding.tvNowPlayingProgress.progress = 0
                binding.tvNowPlayingTime.text = getString(R.string.tv_now_playing_time, "0:00", "0:00")
                lastSecond = -1L
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val message = (failure as? CloudException)?.userMessage(this@TvHomeActivity)
                    ?: getString(R.string.tv_folder_failed)
                Toast.makeText(this@TvHomeActivity, message, Toast.LENGTH_LONG).show()
            } finally {
                if (queueJob === coroutineContext[Job]) {
                    queueJob = null
                    updateHero()
                }
            }
        }
        queueJob?.start()
    }

    private fun hasActivePlayback(): Boolean =
        songPlayerViewModel.mediaItemData.value != null || pendingPlaybackTitle != null

    private fun updateHero() = with(binding.tvListen) {
        val media = songPlayerViewModel.mediaItemData.value?.mediaMetadata
        val data = shelf
        val busy = queueJob?.isActive == true || playWhenReady
        val active = hasActivePlayback()
        val empty = !active && data?.empty == true
        val retry = !active && loadFailed
        val first = data?.songs?.firstOrNull()
        tvHeroChip.setText(when {
            busy -> R.string.tv_preparing
            active && playbackIsPlaying -> R.string.tv_listen_hero_chip_playing
            active -> R.string.tv_listen_hero_chip_continue
            data?.recent == true -> R.string.tv_hero_recent
            else -> R.string.tv_listen_hero_chip_ready
        })
        tvHeroTitle.text = when {
            active -> pendingPlaybackTitle ?: media?.title ?: getString(R.string.unknown_song)
            retry -> getString(R.string.tv_library_failed)
            empty -> getString(R.string.tv_library_empty)
            data?.recent == true -> first?.title ?: getString(R.string.unknown_song)
            data != null && first == null -> data.folders.first().displayName
            else -> getString(R.string.tv_listen_hero_title_idle)
        }
        tvHeroSubtitle.text = when {
            playWhenReady -> getString(R.string.tv_library_wait)
            active -> pendingPlaybackArtist ?: media?.artist ?: getString(R.string.unknown_artist)
            retry -> getString(R.string.tv_folder_failed)
            data == null -> getString(R.string.tv_library_loading)
            empty -> getString(R.string.tv_empty_subtitle)
            first == null -> getString(R.string.tv_hero_folder)
            data.recent -> first.artist ?: getString(R.string.tv_songs_recent)
            else -> getString(R.string.tv_library_small)
        }
        tvHeroPlay.setText(when {
            busy -> R.string.tv_cancel
            active && playbackIsPlaying -> R.string.tv_listen_pause
            active -> R.string.tv_listen_continue
            retry -> R.string.tv_retry
            empty -> R.string.tv_setup_music
            data?.recent == true -> R.string.tv_play_recent
            else -> R.string.tv_listen_play
        })
        tvHeroPlay.setIconResource(when {
            busy -> R.drawable.ic_arrow_back
            active && playbackIsPlaying -> R.drawable.baseline_pause_24
            empty && !retry -> R.drawable.ic_add_white_vector
            else -> R.drawable.baseline_play_arrow_24
        })
    }

    // ---------------------------------------------------------------- 看动画

    private fun setupWatchSection() {
        // 看动画与动画管理合并：这里只列「动画文件夹」卡片，点击进入文件夹内的
        // 视频列表（VideoLibraryActivity 文件夹模式自带换字幕/重命名/删除等
        // 管理能力），不再平铺所有视频。
        watchFolderAdapter = VideoFolderAdapter { folder -> openWatchFolder(folder) }
        watch.tvLessonGrid.apply {
            layoutManager = GridLayoutManager(this@TvHomeActivity, 2)
            adapter = watchFolderAdapter
            itemAnimator = null
        }
        watch.tvWatchAddFolder.setOnClickListener { importVideo() }
        watch.tvWatchEmptyAction.setOnClickListener { importVideo() }
        listOf(watch.tvWatchAddFolder, watch.tvWatchEmptyAction, watch.tvWatchResume)
            .forEach { TvFocusStyler.install(it, 1.03f) }
    }

    private fun importVideo() {
        ParentGate.require(this) {
            if (ensureVideoPlaybackAllowed()) {
                TvImportSourceDialog.show(this) { source ->
                    startActivity(VideoImportActivity.tvFolderIntent(this, source))
                }
            }
        }
    }

    private fun groupLessons(lessons: List<LessonSummary>): List<VideoFolder> {
        val folders = videoFolders(lessons, getString(R.string.video_library_folders_title))
        val standalone = lessons.filter { it.folderKey.isNullOrBlank() }
            .sortedWith { a, b -> NaturalNameComparator.compare(a.title, b.title) }
        val items = if (standalone.isNotEmpty()) {
            folders + VideoFolder(
                key = VideoLibraryActivity.STANDALONE_FOLDER_KEY,
                name = getString(R.string.tv_watch_standalone_folder),
                lessons = standalone
            )
        } else {
            folders
        }
        return items
    }

    private fun applyLessons(items: List<VideoFolder>, resume: LessonSummary?) {
        val empty = items.isEmpty()
        val enter = watch.tvWatchLoading.isVisible && watch.tvWatchAddFolder.hasFocus()
        watch.tvWatchLoading.isVisible = false
        watch.tvLessonGrid.isVisible = !empty
        watch.tvWatchAddFolder.isVisible = !empty
        if (empty && watch.tvCinemaScene.drawable == null) {
            watch.tvCinemaScene.load(R.drawable.meow_story_cinema) { crossfade(160) }
        }
        watch.tvWatchEmpty.isVisible = empty
        watch.tvWatchResume.isVisible = resume != null
        if (resume != null) {
            watch.tvWatchResume.text = getString(R.string.tv_watch_resume, resume.title)
            watch.tvWatchResume.setOnClickListener {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoLessonActivity::class.java)
                        .putExtra(VideoLessonActivity.EXTRA_LESSON_ID, resume.id))
                }
            }
        }
        watchFolderAdapter.submitList(items) {
            watch.root.doOnPreDraw {
                if (currentSection != TvSection.WATCH) return@doOnPreDraw
                val focus = binding.root.findFocus()
                if ((enter && (focus == watch.tvWatchAddFolder || empty)) ||
                    focus == null || !focus.isShown
                ) focusSectionDefault(TvSection.WATCH)
            }
        }
    }

    private fun openWatchFolder(folder: VideoFolder) {
        if (!ensureVideoPlaybackAllowed()) return
        startActivity(
            VideoLibraryActivity.folderIntent(this, folder.key, folder.name)
        )
    }

    private fun ensureVideoPlaybackAllowed(): Boolean {
        if (UsageLimitController.isVideoPlaybackAllowed(this)) return true
        Toast.makeText(this, R.string.usage_block_video_disabled, Toast.LENGTH_LONG).show()
        return false
    }

    // ---------------------------------------------------------------- 成长

    private fun setupGrowthSection() {
        growth.tvGrowthArt.load(R.drawable.meow_story_garden) { crossfade(160) }
        growth.tvGrowthHub.setOnClickListener {
            startActivity(Intent(this, LearningHubActivity::class.java))
        }
        growth.tvGrowthRewards.setOnClickListener {
            startActivity(Intent(this, RewardsActivity::class.java))
        }
        growth.tvGrowthReport.setOnClickListener {
            startActivity(Intent(this, ParentReportActivity::class.java))
        }
        growth.tvGrowthHistory.setOnClickListener {
            startActivity(Intent(this, ListeningHistoryActivity::class.java))
        }
        listOf(
            growth.tvGrowthHub,
            growth.tvGrowthRewards,
            growth.tvGrowthReport,
            growth.tvGrowthHistory
        ).forEach { TvFocusStyler.install(it, TvFocusStyler.BUTTON_FOCUS_SCALE) }
    }

    private fun updateGrowth() {
        if (!::binding.isInitialized) return
        val level = ListeningTimeFormatter.levelFor(totalMillis)
        val remaining = ListeningTimeFormatter.millisUntilNextLevel(totalMillis)
        binding.tvListen.tvListenLevelChip.text = getString(R.string.tv_growth_level, level)
        if (!::growth.isInitialized) return
        growth.tvGrowthProgress.progress = if (level >= 99) 100
            else ((3_600_000L - remaining) / 36_000L).toInt()
        growth.tvGrowthLevel.text = getString(R.string.tv_growth_level, level)
        growth.tvGrowthTotal.text = getString(
            R.string.tv_growth_total,
            ListeningTimeFormatter.format(totalMillis)
        )
        growth.tvGrowthNext.text = when {
            level >= 99 -> getString(R.string.tv_growth_max)
            remaining < 60_000L -> getString(R.string.tv_growth_less_minute)
            else -> getString(R.string.tv_growth_next, ListeningTimeFormatter.format(remaining))
        }
        growth.tvGrowthLessonsValue.text = getString(
            R.string.tv_growth_lessons_value,
            completedLessonCount,
            lessonCount
        )
        growth.tvGrowthStarsValue.text = getString(
            R.string.tv_growth_stars_value,
            totalStars
        )
        growth.tvGrowthWordsValue.text = getString(
            R.string.tv_growth_words_value,
            dueWords
        )
    }

    // ---------------------------------------------------------------- 家长设置

    private fun setupSettingsSection() {
        settings.tvSettingManage.setOnClickListener {
            ParentGate.require(this) {
                if (ensureVideoPlaybackAllowed()) {
                    startActivity(Intent(this, VideoLibraryActivity::class.java))
                }
            }
        }
        settings.tvSettingImport.setOnClickListener { importVideo() }
        settings.tvSettingQuiz.setOnClickListener {
            ParentGate.require(this) { showQuizFrequencyDialog() }
        }
        settings.tvSettingMusicFolder.setOnClickListener { manageMusic() }
        settings.tvSettingCloud.setOnClickListener { connectCloud() }
        settings.tvSettingAccount.setOnClickListener {
            ParentGate.require(this) {
                startActivity(Intent(this, AccountActivity::class.java))
            }
        }
        settings.tvSettingApp.setOnClickListener {
            ParentGate.require(this) {
                startActivity(
                    Intent(this, com.android.musicplayer.presentation.settings.SettingsActivity::class.java)
                )
            }
        }
        listOf(
            settings.tvSettingManage,
            settings.tvSettingImport,
            settings.tvSettingQuiz,
            settings.tvSettingMusicFolder,
            settings.tvSettingCloud,
            settings.tvSettingAccount,
            settings.tvSettingApp
        ).forEach {
            TvFocusStyler.install(it, 1.02f)
        }
        updateQuizFrequencySummary()
    }

    private fun updateQuizFrequencySummary() {
        if (!::settings.isInitialized) return
        val seconds = AppPreferences.getVideoQuizIntervalSeconds(this)
        settings.tvSettingQuizDesc.text = if (seconds <= 0) {
            getString(R.string.tv_setting_quiz_desc_off)
        } else {
            getString(
                R.string.tv_setting_quiz_desc_interval,
                ((seconds + 59) / 60).coerceAtLeast(1)
            )
        }
    }

    /**
     * 片中小考不是越多越好：默认约 3 分钟只在句末轻停一次。家长可以按孩子年龄调稀、
     * 调密，或完全关掉片中小考只保留片尾回顾。
     */
    private fun showQuizFrequencyDialog() {
        val values = intArrayOf(300, 180, 60, 0)
        val labels = arrayOf(
            getString(R.string.tv_setting_quiz_option_5),
            getString(R.string.tv_setting_quiz_option_3),
            getString(R.string.tv_setting_quiz_option_1),
            getString(R.string.tv_setting_quiz_option_off)
        )
        val current = AppPreferences.getVideoQuizIntervalSeconds(this)
        val checked = values.indexOf(current).let { if (it >= 0) it else 1 }
        MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.tv_setting_quiz_dialog_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AppPreferences.setVideoQuizIntervalSeconds(this, values[which])
                updateQuizFrequencySummary()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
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
        settings.tvSettingCloudDesc.text = summary
    }

    private fun setupNowPlaying() {
        binding.tvNowPlayingPlayPause.setOnClickListener {
            cancelPreparation()
            if (hasActivePlayback()) toggle() else onHeroPlay()
        }
        binding.tvNowPlayingPrevious.setOnClickListener {
            cancelPreparation()
            if (hasActivePlayback()) previous()
        }
        TvFocusStyler.install(binding.tvNowPlayingPrevious, TvFocusStyler.BUTTON_FOCUS_SCALE)
        binding.tvNowPlayingNext.setOnClickListener {
            cancelPreparation()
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
        binding.tvNowPlayingArt.load(mediaItem.mediaMetadata.artworkUri) {
            placeholder(R.drawable.meow_story_moon_thumb)
            fallback(R.drawable.meow_story_moon_thumb)
            error(R.drawable.meow_story_moon_thumb)
        }
        lastSecond = -1L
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
        if (!binding.tvNowPlayingBar.isVisible ||
            (lastSecond == position / 1000L && lastDuration == duration)
        ) return
        lastSecond = position / 1000L
        lastDuration = duration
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

    private suspend fun optionalData(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w("TvHome", "Supplementary data unavailable", failure)
        }
    }

    private fun observeHome() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                refreshShelf()
                launch(Dispatchers.IO) { optionalData { syncManager.requestSync() } }
                launch {
                    optionalData {
                        totalMillis = withContext(Dispatchers.IO) { stats.getTotalListeningMillis() }
                        updateGrowth()
                    }
                }
                LearningProgressStore.refresh(this@TvHomeActivity)
                LearningProgressStore.state.map {
                    Triple(it.englishLearningMs / 60_000L, it.englishGoalMinutes, it.goalProgress)
                }.distinctUntilChanged().collect { (minutes, goal, percent) ->
                    binding.tvDailyGoal.text = getString(R.string.tv_daily_goal, minutes, goal)
                    binding.tvDailyProgress.progress = percent
                }
            }
        }
    }

    private fun observeSection(section: TvSection) {
        sectionJob?.cancel()
        if (section == TvSection.LISTEN) return
        sectionJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                when (section) {
                    TvSection.WATCH -> {
                        lessons.observeSummaries().map { all ->
                            val resume = all.asSequence().filter {
                                it.unlocked && !it.completed && it.lastOpenedAt != null
                            }.maxByOrNull { it.lastOpenedAt ?: 0L }
                            groupLessons(all) to resume
                        }.flowOn(Dispatchers.Default).collect { (folders, resume) ->
                            applyLessons(folders, resume)
                        }
                    }
                    TvSection.GROWTH -> {
                        launch {
                            totalMillis = withContext(Dispatchers.IO) { stats.getTotalListeningMillis() }
                            updateGrowth()
                        }
                        launch {
                            lessons.observeSummaries().map { all -> all.size to all.count { it.completed } }
                                .flowOn(Dispatchers.Default).collect { (count, completed) ->
                                    lessonCount = count
                                    completedLessonCount = completed
                                    updateGrowth()
                                }
                        }
                        launch {
                            lessons.observeRewards().map { all -> all.sumOf { it.stars } }
                                .flowOn(Dispatchers.Default).collect {
                                    totalStars = it
                                    updateGrowth()
                                }
                        }
                        wordbook.observeDueCount().flowOn(Dispatchers.Default).collect {
                            dueWords = it
                            updateGrowth()
                        }
                    }
                    TvSection.SETTINGS -> {
                        val account = withContext(Dispatchers.IO) { baiduAccountManager }
                        account.state.collect { updateCloudBindingSummary() }
                    }
                    TvSection.LISTEN -> Unit
                }
            }
        }
    }

    override fun onUsageLimitReached(message: String) {
        clearPendingPlayback()
        super.onUsageLimitReached(message)
    }

    override fun onPlaybackError(mediaItem: MediaItem?, errorCode: Int, userMessage: String?) {
        clearPendingPlayback()
        super.onPlaybackError(mediaItem, errorCode, userMessage)
    }

    private fun clearPendingPlayback() {
        pendingPlaybackTitle = null
        pendingPlaybackArtist = null
        updateNowPlaying(songPlayerViewModel.mediaItemData.value)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                val focused = binding.root.findFocus()
                if (focused != null && isDescendantOf(focused, binding.tvContent)) {
                    // A RecyclerView focusSearch can itself scroll. Let the framework run
                    // it once, except for the first column which always goes to our rail.
                    val row = focused.parent as? RecyclerView
                    val atStart = if (row != null) {
                        val position = row.getChildAdapterPosition(focused)
                        val columns = (row.layoutManager as? GridLayoutManager)?.spanCount ?: 1
                        position >= 0 && position % columns == 0
                    } else {
                        val left = focused.focusSearch(View.FOCUS_LEFT)
                        left == null || isDescendantOf(left, binding.tvNav)
                    }
                    if (atStart) {
                        focusSelectedNav()
                        return true
                    }
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.repeatCount > 0) return true
                    val active = hasActivePlayback()
                    if (active || event.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) cancelPreparation()
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> if (active) pause()
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            if (active) {
                                if (!playbackIsPlaying) toggle()
                            } else {
                                onHeroPlay(fromRemote = true)
                            }
                        }
                        else -> if (active) toggle() else onHeroPlay(fromRemote = true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (hasActivePlayback()) {
                        cancelPreparation()
                        next()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (hasActivePlayback()) {
                        cancelPreparation()
                        previous()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
