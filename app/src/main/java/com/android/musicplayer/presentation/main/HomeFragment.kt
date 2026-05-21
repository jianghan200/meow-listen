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
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.FragmentHomeBinding
import com.android.musicplayer.databinding.ItemFolderBinding
import com.android.musicplayer.presentation.folder.FolderActivity
import com.android.musicplayer.presentation.settings.SettingsActivity
import com.android.musicplayer.presentation.stats.ListeningHistoryActivity
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.ListeningTimeFormatter
import java.io.File

class HomeFragment : Fragment() {

    private var binding: FragmentHomeBinding? = null
    private var adapter: HomeFoldersAdapter? = null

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
        adapter = HomeFoldersAdapter()
        binding?.homeFoldersRecyclerView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@HomeFragment.adapter
            isNestedScrollingEnabled = false
        }
        binding?.homeTotalListeningCard?.setOnClickListener {
            startActivity(Intent(requireContext(), ListeningHistoryActivity::class.java))
        }
        loadData()
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    fun updateFolders(folders: List<MusicFolder>) {
        adapter?.folders = folders.take(5)
    }

    fun updateListeningSummary(totalMillis: Long, topFolderName: String?) {
        val level = ListeningTimeFormatter.levelFor(totalMillis)
        binding?.homeLevelChip?.text = getString(R.string.home_growth_level, level)
        binding?.homeTotalTime?.text = ListeningTimeFormatter.format(totalMillis)
        binding?.homeTopFolder?.text = topFolderName ?: getString(R.string.home_folder_placeholder)
    }

    private fun loadData() {
        val mainActivity = activity as? MainActivity ?: return
        updateFolders(mainActivity.viewModel.folders.value ?: emptyList())
        updateListeningSummary(
            mainActivity.viewModel.totalListeningMillis.value ?: 0L,
            mainActivity.viewModel.topFolderName.value
        )
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    private inner class HomeFoldersAdapter : RecyclerView.Adapter<HomeFoldersAdapter.FolderViewHolder>() {

        var folders: List<MusicFolder> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
            val itemBinding = ItemFolderBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(folders[position])
        }

        override fun getItemCount(): Int = folders.size

        private inner class FolderViewHolder(
            private val itemBinding: ItemFolderBinding
        ) : RecyclerView.ViewHolder(itemBinding.root) {

            fun bind(folder: MusicFolder) {
                itemBinding.folderName.text = folder.name
                itemBinding.folderPath.text = itemView.context.getString(R.string.songs_count, folder.songCount)
                itemBinding.folderPath.visibility = View.VISIBLE
                itemBinding.folderIcon.setImageResource(R.drawable.ic_launcher_cat_tile)

                val mainActivity = activity as? MainActivity
                val firstSong = mainActivity?.viewModel?.songs?.value
                    ?.firstOrNull { song ->
                        val songFile = File(song.path)
                        val folderFile = File(folder.path)
                        songFile.parent == folderFile.absolutePath ||
                            songFile.absolutePath.startsWith(folderFile.absolutePath)
                    }
                if (firstSong != null) {
                    val contentResolver: ContentResolver? = itemView.context.contentResolver
                    AlbumArtLoader.loadAlbumArtAsync(firstSong, contentResolver) { song, albumArtPath ->
                        if (song.id == firstSong.id && !albumArtPath.isNullOrEmpty()) {
                            itemBinding.folderIcon.load(File(albumArtPath)) {
                                placeholder(R.drawable.ic_launcher_cat_tile)
                                error(R.drawable.ic_launcher_cat_tile)
                            }
                        }
                    }
                }

                itemBinding.root.setOnClickListener {
                    FolderActivity.start(requireContext(), folder.path, folder.name)
                }

                itemBinding.folderMore.setOnClickListener {
                    startActivity(Intent(requireContext(), SettingsActivity::class.java))
                }
            }
        }
    }
}
