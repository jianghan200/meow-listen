package com.android.musicplayer.presentation.tv

import android.view.LayoutInflater
import android.view.ViewGroup
import coil.load
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ItemTvFolderBinding
import com.android.musicplayer.databinding.ItemTvSongBinding
import com.android.musicplayer.presentation.loadStoryCover

/** 熏听文件夹卡片：本机曲库文件夹或收藏的网盘文件夹。 */
sealed interface TvFolderItem {
    data class Local(val folder: MusicFolder) : TvFolderItem
    data class Cloud(val profile: FolderProfile) : TvFolderItem

    val displayName: String
        get() = when (this) {
            is Local -> if (folder.isShortcut) "⭐ ${folder.name}" else folder.name
            is Cloud -> profile.name?.takeIf { it.isNotBlank() }
                ?: profile.path.trimEnd('/').substringAfterLast('/')
        }
}

class TvFolderAdapter(
    private val onClick: (TvFolderItem) -> Unit
) : ListAdapter<TvFolderItem, TvFolderAdapter.FolderViewHolder>(FOLDER_DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
        val binding = ItemTvFolderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FolderViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FolderViewHolder(
        private val binding: ItemTvFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            TvFocusStyler.install(binding.root)
        }

        fun bind(item: TvFolderItem) = with(binding) {
            val context = root.context
            val displayName = item.displayName
            val cover = when {
                "森林" in displayName || "自然" in displayName -> R.drawable.meow_story_folder_forest
                "晚安" in displayName || "睡" in displayName -> R.drawable.meow_story_folder_night
                "海" in displayName -> R.drawable.meow_story_folder_ocean
                "早" in displayName || "晨" in displayName -> R.drawable.meow_story_folder_dawn
                else -> when ((displayName.hashCode() and Int.MAX_VALUE) % 4) {
                    0 -> R.drawable.meow_story_folder_forest
                    1 -> R.drawable.meow_story_folder_ocean
                    2 -> R.drawable.meow_story_folder_dawn
                    else -> R.drawable.meow_story_folder_night
                }
            }
            tvFolderCover.load(cover) { placeholder(R.drawable.bg_tv_goal) }
            tvFolderName.text = displayName
            val meta = when (item) {
                is TvFolderItem.Local -> context.getString(
                    R.string.tv_folder_song_count,
                    item.folder.songCount
                )
                is TvFolderItem.Cloud ->
                    context.getString(R.string.tv_folder_cloud_badge)
            }
            tvFolderCount.text = meta
            root.contentDescription = "$displayName，$meta"
            root.setOnClickListener { onClick(item) }
        }
    }

    private companion object {
        val FOLDER_DIFF = object : DiffUtil.ItemCallback<TvFolderItem>() {
            override fun areItemsTheSame(oldItem: TvFolderItem, newItem: TvFolderItem): Boolean =
                when {
                    oldItem is TvFolderItem.Local && newItem is TvFolderItem.Local ->
                        oldItem.folder.path == newItem.folder.path
                    oldItem is TvFolderItem.Cloud && newItem is TvFolderItem.Cloud ->
                        oldItem.profile.path == newItem.profile.path
                    else -> false
                }

            override fun areContentsTheSame(oldItem: TvFolderItem, newItem: TvFolderItem): Boolean =
                oldItem == newItem
        }
    }
}

class TvSongAdapter(
    private val onClick: (Song) -> Unit
) : ListAdapter<Song, TvSongAdapter.SongViewHolder>(SONG_DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val binding = ItemTvSongBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SongViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class SongViewHolder(
        private val binding: ItemTvSongBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            TvFocusStyler.install(binding.root)
        }

        fun bind(song: Song) = with(binding) {
            val context = root.context
            tvSongTitle.text = song.title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.unknown_song)
            tvSongArtist.text = song.artist?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.unknown_artist)
            tvSongCover.loadStoryCover(song)
            root.setOnClickListener { onClick(song) }
        }
    }

    private companion object {
        val SONG_DIFF = object : DiffUtil.ItemCallback<Song>() {
            override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem == newItem
        }
    }
}
