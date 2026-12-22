package com.android.musicplayer.presentation.main

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.databinding.ItemHomeFavoriteFolderBinding
import com.android.musicplayer.presentation.cloud.FolderProfileUi

class HomeFavoriteFoldersAdapter(
    private val onClick: (FolderProfile) -> Unit,
    private val onLongClick: (FolderProfile) -> Unit
) : ListAdapter<FolderProfile, HomeFavoriteFoldersAdapter.ViewHolder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ItemHomeFavoriteFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemHomeFavoriteFolderBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(profile: FolderProfile) {
            val context = binding.root.context
            val name = profile.name?.takeIf { it.isNotBlank() }
                ?: profile.path.substringAfterLast('/').ifBlank { profile.path }
            binding.favoriteFolderName.text = name
            val summary = FolderProfileUi.summary(context, profile)
            binding.favoriteFolderMeta.visibility = if (summary == null) View.GONE else View.VISIBLE
            binding.favoriteFolderMeta.text = summary ?: context.getString(R.string.cloud_folder_label)
            binding.root.setOnClickListener { onClick(profile) }
            binding.root.setOnLongClickListener {
                onLongClick(profile)
                true
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<FolderProfile>() {
        override fun areItemsTheSame(oldItem: FolderProfile, newItem: FolderProfile): Boolean =
            oldItem.path == newItem.path

        override fun areContentsTheSame(oldItem: FolderProfile, newItem: FolderProfile): Boolean =
            oldItem == newItem
    }
}
