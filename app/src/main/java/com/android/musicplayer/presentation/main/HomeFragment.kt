package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.FragmentHomeBinding
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.PlaylistPickerHelper
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.utils.NaturalNameComparator
import com.android.musicplayer.utils.displayArtist
import com.android.musicplayer.learning.account.LearningSyncManager
import com.android.musicplayer.learning.domain.LessonRepository
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.learning.VideoLibraryActivity
import com.android.musicplayer.usage.UsageLimitController
import com.android.musicplayer.utils.AppPreferences
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.io.File

class HomeFragment : Fragment() {

    private var binding: FragmentHomeBinding? = null
    private var mostListenedAdapter: HomeSongsAdapter? = null
    private var recentlyPlayedAdapter: HomeSongsAdapter? = null
    private var favoriteFoldersAdapter: HomeFavoriteFoldersAdapter? = null
    private val playlistRepository: PlaylistRepository by inject()
    private val folderProfileRepository: FolderProfileRepository by inject()
    private val lessonRepository: LessonRepository by inject()
    private val syncManager: LearningSyncManager by inject()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val viewBinding = FragmentHomeBinding.inflate(inflater, container, false)
        binding = viewBinding
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding?.homeHeroCard?.clipToOutline = true

        binding?.homeMostListenedEmpty?.apply {
            emptyStateTitle.setText(R.string.empty_home_most_title)
            emptyStateDesc.setText(R.string.empty_home_most_desc)
        }

        mostListenedAdapter = HomeSongsAdapter()
        binding?.homeMostListenedRecyclerView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@HomeFragment.mostListenedAdapter
            isNestedScrollingEnabled = false
        }

        recentlyPlayedAdapter = HomeSongsAdapter()
        binding?.homeRecentlyPlayedRecyclerView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@HomeFragment.recentlyPlayedAdapter
            isNestedScrollingEnabled = false
        }

        favoriteFoldersAdapter = HomeFavoriteFoldersAdapter(
            onClick = { profile ->
                val name = profile.name ?: profile.path.substringAfterLast('/')
                (activity as? MainActivity)?.openCloudFolder(profile.path, name)
            },
            onLongClick = { profile -> confirmUnfavoriteFolder(profile) }
        )
        binding?.homeFavoriteFolders?.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = this@HomeFragment.favoriteFoldersAdapter
            isNestedScrollingEnabled = false
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                folderProfileRepository.observeAll().collect { renderFavoriteFolders(it) }
            }
        }

        val host = activity as? MainActivity
        binding?.homeHeroPlay?.setOnClickListener {
            if (host?.viewModel?.songs?.value.isNullOrEmpty() &&
                host?.viewModel?.recentlyPlayedSongs?.value.isNullOrEmpty()
            ) host?.openFolderPickerForAutoScan() else playHeroEntry()
        }
        binding?.homeShuffle?.setOnClickListener { host?.shuffleAllSongs() }
        host?.viewModel?.songs?.observe(viewLifecycleOwner) { updateHeroButton() }

        binding?.homeTotalListeningCard?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        binding?.homeTopFolderCard?.setOnClickListener { openTopFolder() }

        binding?.homeVideoLearningCard?.setOnClickListener {
            if (!UsageLimitController.isVideoPlaybackAllowed(requireContext())) {
                android.widget.Toast.makeText(
                    requireContext(),
                    R.string.usage_block_video_disabled,
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            startActivity(Intent(requireContext(), VideoLibraryActivity::class.java))
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                lessonRepository.observeSummaries().collect { updateVideoLearningCard(it) }
            }
        }

        binding?.homeMostListenedMore?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        binding?.homeRecentlyPlayedMore?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        binding?.apply {
            homeCat.setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                homeNote.animate().cancel()
                homeNote.alpha = 1f
                homeNote.animate().alpha(0f).setDuration(520L).start()
                homeNote.startAnimation(android.view.animation.AnimationUtils.loadAnimation(requireContext(), R.anim.note_rise))
            }
        }
        loadData()
    }

    override fun onResume() {
        super.onResume()
        binding?.homeVideoLearningCard?.isVisible =
            AppPreferences.isVideoPlaybackAllowed(requireContext())
        loadData()
        syncManager.requestSync()
    }

    fun updateMostListened(songs: List<Song>) {
        binding?.homeMostListenedEmpty?.root?.isVisible = songs.isEmpty()
        mostListenedAdapter?.submitList(songs)
        updateHeroButton()
    }

    fun updateRecentlyPlayed(songs: List<Song>) {
        binding?.homeRecentHeader?.isVisible = songs.isNotEmpty()
        binding?.homeRecentlyPlayedRecyclerView?.isVisible = songs.isNotEmpty()
        updateHeroButton()
        recentlyPlayedAdapter?.submitList(songs)
    }

    fun updateListeningSummary(totalMillis: Long, topFolderName: String?) {
        val level = ListeningTimeFormatter.levelFor(totalMillis)
        binding?.homeLevelChip?.text = getString(R.string.home_growth_level, level)
        binding?.homeTotalTime?.text = ListeningTimeFormatter.format(totalMillis)
        binding?.homeTopFolder?.text = topFolderName ?: getString(R.string.pick_home_folder)
    }

    private fun updateVideoLearningCard(lessons: List<LessonSummary>) {
        val b = binding ?: return
        b.homeVideoLearningCard.isVisible =
            AppPreferences.isVideoPlaybackAllowed(requireContext())
        if (lessons.isEmpty()) {
            b.homeVideoLearningSubtitle.setText(R.string.video_home_entry_subtitle_default)
            b.homeVideoLearningBadge.isVisible = true
            return
        }
        b.homeVideoLearningBadge.isVisible = false
        val inProgress = lessons
            .filter { it.lastOpenedAt != null && !it.completed }
            .maxByOrNull { it.lastOpenedAt ?: 0L }
        if (inProgress != null) {
            b.homeVideoLearningSubtitle.text =
                getString(R.string.video_home_entry_subtitle_continue, inProgress.title)
        } else {
            b.homeVideoLearningSubtitle.text = getString(
                R.string.video_home_entry_subtitle_progress,
                lessons.count { it.completed },
                lessons.size
            )
        }
    }

    private fun loadData() {
        val mainActivity = activity as? MainActivity ?: return
        updateListeningSummary(
            mainActivity.viewModel.totalListeningMillis.value ?: 0L,
            mainActivity.viewModel.topFolderName.value
        )
        updateMostListened(mainActivity.viewModel.mostListenedSongs.value ?: emptyList())
        updateRecentlyPlayed(mainActivity.viewModel.recentlyPlayedSongs.value ?: emptyList())
        updateHeroButton()
    }

    private fun updateHeroButton() {
        val mainActivity = activity as? MainActivity ?: return
        val button = binding?.homeHeroPlay ?: return
        val hasRecent = !mainActivity.viewModel.recentlyPlayedSongs.value.isNullOrEmpty()
        val hasSongs = !mainActivity.viewModel.songs.value.isNullOrEmpty()
        binding?.homeShuffle?.isVisible = hasRecent && hasSongs
        button.setIconResource(if (hasRecent || hasSongs) R.drawable.baseline_play_arrow_24 else R.drawable.ic_add_white_vector)
        button.setText(when {
            hasRecent -> R.string.home_hero_cta_continue
            hasSongs -> R.string.home_hero_cta_shuffle
            else -> R.string.home_add
        })
    }

    private fun playHeroEntry() {
        val mainActivity = activity as? MainActivity ?: return
        val listener = mainActivity as? OnPlaylistAdapterListener ?: return
        val recent = mainActivity.viewModel.recentlyPlayedSongs.value.orEmpty()
        val queue = if (recent.isNotEmpty()) {
            recent
        } else {
            mainActivity.viewModel.songs.value.orEmpty().shuffled()
        }
        if (queue.isEmpty()) return
        listener.playSong(queue.first(), ArrayList(queue))
    }

    /** 「最常听」卡：优先按名字找到文件夹并进入，找不到就切到文件夹页。 */
    private fun openTopFolder() {
        val mainActivity = activity as? MainActivity ?: return
        val folderName = mainActivity.viewModel.topFolderName.value
        val folders = mainActivity.viewModel.folders.value.orEmpty()
        val folderPath = folders.firstOrNull { it.name == folderName }?.path
            ?: mainActivity.viewModel.songs.value.orEmpty()
                .firstOrNull { it.path.isNotEmpty() && File(it.path).parentFile?.name == folderName }
                ?.let { File(it.path).parent }
        if (folderPath != null) {
            com.android.musicplayer.presentation.folder.FolderActivity.start(
                requireContext(),
                folderPath,
                folderName ?: ""
            )
        } else {
            // 拿不到具体路径：切到「文件夹」页，让用户自己选
            activity?.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
                R.id.bottom_nav
            )?.selectedItemId = R.id.nav_folders_item
        }
    }

    private fun renderFavoriteFolders(profiles: List<FolderProfile>) {
        val exposedRoots = profiles.filter { it.isExposed }.map { it.path }
        val favorites = profiles.asSequence()
            .filter { it.isFavorite }
            .filter { profile ->
                exposedRoots.isEmpty() || exposedRoots.any { root ->
                    profile.path == root || profile.path.startsWith("$root/")
                }
            }
            .sortedWith { a, b ->
                NaturalNameComparator.compare(
                    a.name ?: a.path.substringAfterLast('/'),
                    b.name ?: b.path.substringAfterLast('/')
                )
            }
            .toList()
        favoriteFoldersAdapter?.submitList(favorites)
        binding?.homeFavoritesSection?.isVisible = favorites.isNotEmpty()
    }

    private fun confirmUnfavoriteFolder(profile: FolderProfile) {
        val name = profile.name ?: profile.path.substringAfterLast('/')
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.cloud_unfavorite_title)
            .setMessage(getString(R.string.cloud_unfavorite_message, name))
            .setPositiveButton(R.string.cloud_action_unfavorite) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    folderProfileRepository.toggleFavorite(profile.path, profile.name)
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    override fun onDestroyView() {
        favoriteFoldersAdapter = null
        binding = null
        super.onDestroyView()
    }

    private fun showSongOptionsMenu(song: Song) {
        val mainActivity = activity as? MainActivity ?: return
        val viewModel = mainActivity.viewModel
        val menuItems = arrayOf(
            getString(if (song.isPinned) R.string.song_more_unpin else R.string.song_more_pin),
            getString(R.string.song_more_add_to_playlist),
            getString(R.string.song_more_delete)
        )
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> viewModel.togglePinSong(song)
                    1 -> PlaylistPickerHelper.showPlaylistPicker(
                        requireContext(),
                        this,
                        playlistRepository,
                        song
                    )
                    2 -> confirmDeleteSong(song)
                }
            }
            .show()
    }

    private fun confirmDeleteSong(song: Song) {
        val listener = activity as? OnPlaylistAdapterListener ?: return
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.AppTheme_Dialog)
            .setTitle(R.string.song_delete_confirm_title)
            .setMessage(getString(R.string.song_delete_confirm_message, song.title ?: ""))
            .setPositiveButton(R.string.song_delete_confirm) { _, _ ->
                listener.removeSongItem(song)
            }
            .setNegativeButton(R.string.song_delete_cancel, null)
            .show()
    }

    private inner class HomeSongsAdapter :
        ListAdapter<Song, HomeSongsAdapter.SongViewHolder>(SongDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
            val itemBinding = HolderSongBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            (itemBinding.root.layoutParams as RecyclerView.LayoutParams).setMargins(0, 0, 0, 0)
            return SongViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        private inner class SongViewHolder(
            private val itemBinding: HolderSongBinding
        ) : RecyclerView.ViewHolder(itemBinding.root) {

            /** 当前这一格绑定的歌曲 id，异步封面回调用它判断 ViewHolder 是否已被复用。 */
            private var boundSongId: String? = null

            fun bind(song: Song) {
                boundSongId = song.id
                itemBinding.musicItemNameTextView.text = song.title ?: ""
                itemBinding.musicItemArtistTextView.text = song.artist.displayArtist(itemView.context)

                val cover = itemBinding.musicItemAvatarImageView.bindStoryCover(song)

                if (!song.albumArt.isNullOrEmpty()) {
                    val nonNullAlbumArt: String = song.albumArt ?: ""
                    itemBinding.musicItemAvatarImageView.load(File(nonNullAlbumArt)) {
                        placeholder(cover)
                        error(cover)
                    }
                } else {
                    val contentResolver: ContentResolver? = itemView.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                        // 用 ViewHolder 记住的 id 比对，避免 RecyclerView 复用导致封面串行
                        if (boundSongId == loadedSong.id && !albumArtPath.isNullOrEmpty()) {
                            itemBinding.musicItemAvatarImageView.load(File(albumArtPath)) {
                                placeholder(cover)
                                error(cover)
                            }
                        }
                    }
                }

                itemBinding.root.setOnClickListener {
                    val mainActivity = activity as? MainActivity ?: return@setOnClickListener
                    val listener = mainActivity as? OnPlaylistAdapterListener
                        ?: return@setOnClickListener
                    listener.playSong(song, ArrayList(currentList))
                }

                itemBinding.root.setOnLongClickListener {
                    showSongOptionsMenu(song)
                    true
                }

                itemBinding.songMore.setOnClickListener {
                    showSongOptionsMenu(song)
                }
            }
        }
    }

    private object SongDiff : DiffUtil.ItemCallback<Song>() {
        override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem == newItem
    }
}
