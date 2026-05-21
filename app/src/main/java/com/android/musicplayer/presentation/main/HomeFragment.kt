package com.android.musicplayer.presentation.main

import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.FragmentHomeBinding
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.OnPlaylistAdapterListener
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.ListeningTimeFormatter
import java.io.File

class HomeFragment : Fragment() {

    private var binding: FragmentHomeBinding? = null
    private var mostListenedAdapter: HomeSongsAdapter? = null
    private var recentlyPlayedAdapter: HomeSongsAdapter? = null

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

        binding?.homeTotalListeningCard?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        binding?.homeMostListenedMore?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        binding?.homeRecentlyPlayedMore?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }

        loadData()
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    fun updateMostListened(songs: List<Song>) {
        mostListenedAdapter?.songs = songs
    }

    fun updateRecentlyPlayed(songs: List<Song>) {
        recentlyPlayedAdapter?.songs = songs
    }

    fun updateListeningSummary(totalMillis: Long, topFolderName: String?) {
        val level = ListeningTimeFormatter.levelFor(totalMillis)
        binding?.homeLevelChip?.text = getString(R.string.home_growth_level, level)
        binding?.homeTotalTime?.text = ListeningTimeFormatter.format(totalMillis)
        binding?.homeTopFolder?.text = topFolderName ?: getString(R.string.home_folder_placeholder)
    }

    private fun loadData() {
        val mainActivity = activity as? MainActivity ?: return
        updateListeningSummary(
            mainActivity.viewModel.totalListeningMillis.value ?: 0L,
            mainActivity.viewModel.topFolderName.value
        )
        updateMostListened(mainActivity.viewModel.mostListenedSongs.value ?: emptyList())
        updateRecentlyPlayed(mainActivity.viewModel.recentlyPlayedSongs.value ?: emptyList())
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    private inner class HomeSongsAdapter : RecyclerView.Adapter<HomeSongsAdapter.SongViewHolder>() {

        var songs: List<Song> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
            val itemBinding = HolderSongBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SongViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
            holder.bind(songs[position])
        }

        override fun getItemCount(): Int = songs.size

        private inner class SongViewHolder(
            private val itemBinding: HolderSongBinding
        ) : RecyclerView.ViewHolder(itemBinding.root) {

            fun bind(song: Song) {
                itemBinding.musicItemNameTextView.text = song.title ?: ""
                itemBinding.musicItemArtistTextView.text = song.artist ?: ""

                itemBinding.musicItemAvatarImageView.setImageResource(R.drawable.ic_meow_cat)

                if (!song.albumArt.isNullOrEmpty()) {
                    val nonNullAlbumArt: String = song.albumArt ?: ""
                    itemBinding.musicItemAvatarImageView.load(File(nonNullAlbumArt)) {
                        placeholder(R.drawable.placeholder)
                        error(R.drawable.ic_meow_cat)
                    }
                } else {
                    val contentResolver: ContentResolver? = itemView.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                        if (loadedSong.id == song.id && !albumArtPath.isNullOrEmpty()) {
                            itemBinding.musicItemAvatarImageView.load(File(albumArtPath)) {
                                placeholder(R.drawable.placeholder)
                                error(R.drawable.ic_meow_cat)
                            }
                        }
                    }
                }

                itemBinding.root.setOnClickListener {
                    val mainActivity = activity as? MainActivity ?: return@setOnClickListener
                    val listener = mainActivity as? OnPlaylistAdapterListener ?: return@setOnClickListener
                    listener.playSong(song, ArrayList(songs))
                }
            }
        }
    }
}
