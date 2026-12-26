package com.android.musicplayer.presentation.tv

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ItemTvFolderBinding
import com.android.musicplayer.databinding.ItemTvSongBinding
import java.io.File

/** Use the actual viewport on every layout, including after insets or library changes. */
internal class TvShelfLayout(context: Context) :
    LinearLayoutManager(context, HORIZONTAL, false) {
    override fun measureChildWithMargins(child: View, widthUsed: Int, heightUsed: Int) {
        val available = width - paddingLeft - paddingRight
        if (available > 0) {
            val params = child.layoutParams as ViewGroup.MarginLayoutParams
            val columns = (available / (child.resources.displayMetrics.density * 220))
                .toInt().coerceIn(1, itemCount.coerceAtLeast(2))
            params.width = available / columns - params.leftMargin - params.rightMargin
        }
        super.measureChildWithMargins(child, widthUsed, heightUsed)
    }
}

/** The parent gate is checked by the same action as the settings screen. */
internal class TvManageFoldersAdapter(private val onManage: () -> Unit) :
    RecyclerView.Adapter<TvManageFoldersAdapter.Holder>() {
    class Holder(val binding: ItemTvFolderBinding) : RecyclerView.ViewHolder(binding.root)

    override fun getItemCount() = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemTvFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
        tvFolderCover.setImageResource(R.drawable.tv_paper_plane)
        tvFolderName.setText(R.string.tv_manage_folders)
        tvFolderCount.setText(R.string.tv_manage_sources)
        tvFolderCount.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_tv_add, 0, 0, 0)
        TvFocusStyler.install(root)
        root.setOnClickListener { onManage() }
    }
}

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
            TvFocusStyler.install(binding.root) { binding.tvFolderName.isSelected = it }
        }

        fun bind(item: TvFolderItem) = with(binding) {
            val context = root.context
            val displayName = item.displayName
            val cover = tvScene(displayName)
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

    private var currentId: String? = null

    fun highlight(id: String?) {
        if (currentId == id) return
        val old = currentId
        currentId = id
        currentList.forEachIndexed { index, song ->
            if (song.id == old || song.id == id) notifyItemChanged(index, Unit)
        }
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) holder.bind(getItem(position))
        else holder.showCurrent(getItem(position).id == currentId)
    }

    inner class SongViewHolder(
        private val binding: ItemTvSongBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            TvFocusStyler.install(binding.root)
        }

        fun showCurrent(current: Boolean) = with(binding) {
            root.setBackgroundResource(if (current) R.drawable.bg_tv_nav_selected else R.drawable.bg_tv_card)
            tvSongStatus.setImageResource(if (current) R.drawable.ic_tv_headphones_24 else R.drawable.ic_play_circle)
            tvSongTitle.setTextColor(root.context.getColor(if (current) R.color.tv_nav_ink else R.color.colorTextPrimary))
        }

        fun bind(song: Song) = with(binding) {
            val context = root.context
            tvSongTitle.text = tvTrackTitle(song.title, context.getString(R.string.unknown_song))
            val artist = tvArtist(song.artist, context.getString(R.string.unknown_artist))
            tvSongArtist.text = artist
            tvSongArtist.visibility = if (artist == null) View.GONE else View.VISIBLE
            val cover = tvThumbnail(tvSongTitle.text.toString())
            tvSongCover.load(song.albumArt?.takeIf(String::isNotBlank)?.let(::File)) {
                placeholder(cover)
                fallback(cover)
                error(cover)
            }
            showCurrent(song.id == currentId)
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
