package com.android.musicplayer.presentation.cloud

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.CloudDownload
import com.android.musicplayer.data.model.CloudDownloadState
import com.android.musicplayer.data.model.CloudFolder
import com.android.musicplayer.data.model.FolderCategory
import com.android.musicplayer.data.model.FolderProfile
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ItemCloudFolderBinding
import com.android.musicplayer.databinding.ItemCloudTrackBinding
import com.android.musicplayer.utils.AudioFormats

class CloudEntriesAdapter(
    private val listener: Listener
) : ListAdapter<CloudRow, RecyclerView.ViewHolder>(Diff) {

    interface Listener {
        fun onFolderClick(folder: CloudFolder)
        fun onFolderLongClick(folder: CloudFolder)
        fun onFolderFavoriteClick(folder: CloudFolder)
        fun onTrackClick(row: CloudRow.Track)
        fun onTrackDownloadClick(row: CloudRow.Track)
    }

    private var downloads: Map<String, CloudDownload> = emptyMap()
    private var profiles: Map<String, FolderProfile> = emptyMap()

    init {
        setHasStableIds(false)
    }

    fun submitProfiles(newProfiles: Map<String, FolderProfile>) {
        val previous = profiles
        profiles = newProfiles
        val list = currentList
        for (index in list.indices) {
            val row = list[index] as? CloudRow.Folder ?: continue
            if (previous[row.folder.path] != newProfiles[row.folder.path]) {
                notifyItemChanged(index)
            }
        }
    }

    fun submitDownloads(newDownloads: Map<String, CloudDownload>) {
        val previous = downloads
        downloads = newDownloads
        val list = currentList
        for (index in list.indices) {
            val row = list[index] as? CloudRow.Track ?: continue
            val id = Song.cloudSongId(row.track.fsId)
            if (indicatorSignature(previous[id]) != indicatorSignature(newDownloads[id])) {
                notifyItemChanged(index)
            }
        }
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is CloudRow.Folder -> VIEW_TYPE_FOLDER
        is CloudRow.Track -> VIEW_TYPE_TRACK
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_FOLDER) {
            FolderViewHolder(ItemCloudFolderBinding.inflate(inflater, parent, false))
        } else {
            TrackViewHolder(ItemCloudTrackBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is CloudRow.Folder -> (holder as FolderViewHolder).bind(row)
            is CloudRow.Track -> (holder as TrackViewHolder).bind(row)
        }
    }

    inner class FolderViewHolder(
        private val binding: ItemCloudFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: CloudRow.Folder) {
            val context = binding.root.context
            binding.folderTitle.text = row.folder.name
            val profile = profiles[row.folder.path]
            val parts = mutableListOf<String>()
            parts += if (row.isAuthorizedRoot) {
                context.getString(R.string.cloud_folder_authorized_subtitle, row.folder.path)
            } else {
                context.getString(R.string.cloud_folder_label)
            }
            when (profile?.categoryValue) {
                FolderCategory.CHINESE -> parts += context.getString(R.string.folder_category_chinese)
                FolderCategory.ENGLISH -> parts += context.getString(R.string.folder_category_english)
                else -> Unit
            }
            val tags = profile?.tagList.orEmpty()
            if (tags.isNotEmpty()) parts += tags.joinToString(" · ")
            binding.folderSubtitle.text = parts.joinToString(" · ")
            binding.root.setOnClickListener { listener.onFolderClick(row.folder) }
            binding.root.setOnLongClickListener {
                listener.onFolderLongClick(row.folder)
                true
            }
            val favorite = profile?.isFavorite == true
            binding.folderFavorite.setImageResource(
                if (favorite) R.drawable.ic_star_filled_24 else R.drawable.ic_star_outline_24
            )
            binding.folderFavorite.setColorFilter(
                ContextCompat.getColor(
                    context,
                    if (favorite) R.color.colorTextAccent else R.color.colorTextSecondary
                )
            )
            binding.folderFavorite.contentDescription = context.getString(
                if (favorite) R.string.cloud_action_unfavorite else R.string.cloud_action_favorite
            )
            binding.folderFavorite.setOnClickListener { listener.onFolderFavoriteClick(row.folder) }
        }
    }

    inner class TrackViewHolder(
        private val binding: ItemCloudTrackBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: CloudRow.Track) {
            val context = binding.root.context
            val track = row.track
            binding.trackFormat.text = track.formatLabel
            binding.trackTitle.text = track.title
            binding.trackSubtitle.text = context.getString(
                R.string.cloud_track_subtitle_format,
                track.formatLabel,
                AudioFormats.formatBytes(track.sizeBytes)
            )
            binding.root.setOnClickListener { listener.onTrackClick(row) }

            val download = downloads[Song.cloudSongId(track.fsId)]
            bindDownloadIndicator(binding, download)
            binding.trackDownloadButton.setOnClickListener { listener.onTrackDownloadClick(row) }
        }
    }

    private fun bindDownloadIndicator(binding: ItemCloudTrackBinding, download: CloudDownload?) {
        val context = binding.root.context
        val icon = binding.trackDownloadIcon
        val progress = binding.trackDownloadProgress
        icon.visibility = View.VISIBLE
        progress.visibility = View.GONE
        val state = download?.state
        if (state == CloudDownloadState.DOWNLOADING) {
            icon.visibility = View.GONE
            progress.visibility = View.VISIBLE
            val total = download.sizeBytes
            if (total > 0L) {
                progress.isIndeterminate = false
                progress.max = 100
                progress.progress = ((download.downloadedBytes * 100L) / total).toInt().coerceIn(0, 100)
            } else {
                progress.isIndeterminate = true
            }
            binding.trackDownloadButton.contentDescription = context.getString(R.string.cloud_action_downloading)
            return
        }
        progress.isIndeterminate = true
        when (state) {
            null -> {
                icon.setImageResource(R.drawable.ic_cloud_download)
                icon.setColorFilter(ContextCompat.getColor(context, R.color.colorTextSecondary))
                binding.trackDownloadButton.contentDescription = context.getString(R.string.cloud_action_download)
            }
            CloudDownloadState.COMPLETED -> {
                icon.setImageResource(R.drawable.ic_cloud_done)
                icon.setColorFilter(ContextCompat.getColor(context, R.color.success))
                binding.trackDownloadButton.contentDescription = context.getString(R.string.cloud_action_downloaded)
            }
            CloudDownloadState.FAILED -> {
                icon.setImageResource(R.drawable.ic_cloud_error)
                icon.setColorFilter(ContextCompat.getColor(context, R.color.destructive))
                binding.trackDownloadButton.contentDescription = context.getString(R.string.cloud_action_failed)
            }
            CloudDownloadState.QUEUED,
            CloudDownloadState.WAITING,
            CloudDownloadState.PAUSED -> {
                icon.setImageResource(R.drawable.ic_cloud_wait)
                icon.setColorFilter(ContextCompat.getColor(context, R.color.colorTextAccent))
                binding.trackDownloadButton.contentDescription = context.getString(R.string.cloud_action_waiting)
            }
            CloudDownloadState.DOWNLOADING -> Unit
        }
    }

    private fun indicatorSignature(download: CloudDownload?): String {
        val state = download?.state ?: return "none"
        return if (state == CloudDownloadState.DOWNLOADING) {
            val total = download.sizeBytes
            val percent = if (total > 0L) ((download.downloadedBytes * 100L) / total).toInt() else -1
            "downloading:$percent"
        } else {
            state.name
        }
    }

    private object Diff : DiffUtil.ItemCallback<CloudRow>() {
        override fun areItemsTheSame(oldItem: CloudRow, newItem: CloudRow): Boolean =
            oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: CloudRow, newItem: CloudRow): Boolean =
            oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_FOLDER = 0
        private const val VIEW_TYPE_TRACK = 1
    }
}
