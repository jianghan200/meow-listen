package com.android.musicplayer.presentation.main

import android.content.Intent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ItemFolderBinding
import com.android.musicplayer.presentation.settings.SettingsActivity

class FoldersFragment : BaseTabFragment() {

    private var adapter: FoldersAdapter? = null
    var onFolderClick: ((MusicFolder) -> Unit)? = null

    override fun createAdapter(): RecyclerView.Adapter<*> {
        adapter = FoldersAdapter { folder ->
            onFolderClick?.invoke(folder)
        }
        return adapter!!
    }

    override fun loadData() {
        // Load folders from ViewModel
    }

    fun updateFolders(folders: List<MusicFolder>) {
        adapter?.folders = folders
    }

    inner class FoldersAdapter(private val onFolderClick: (MusicFolder) -> Unit) :
        RecyclerView.Adapter<FoldersAdapter.FolderViewHolder>() {

        var folders: List<MusicFolder> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
            val binding = ItemFolderBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(binding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(folders[position])
        }

        override fun getItemCount(): Int = folders.size

        inner class FolderViewHolder(private val binding: ItemFolderBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(folder: MusicFolder) {
                binding.folderName.text = folder.name
                binding.folderPath.text = folder.path

                binding.root.setOnClickListener {
                    onFolderClick(folder)
                }

                binding.folderMore.setOnClickListener {
                    // Open settings to manage folders
                    val intent = Intent(requireContext(), SettingsActivity::class.java)
                    startActivity(intent)
                }
            }
        }
    }
}

