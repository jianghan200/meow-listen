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
import com.android.musicplayer.data.model.CloudFailureReason
import com.android.musicplayer.databinding.ItemCloudDownloadTaskBinding
import com.android.musicplayer.databinding.ItemCloudDownloadedTrackBinding
import com.android.musicplayer.databinding.ItemCloudSectionHeaderBinding
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.message

enum class OfflineSection { ACTIVE, COMPLETED }

enum class OfflineSectionAction { NONE, PAUSE_ALL, RESUME_ALL }

sealed interface OfflineItem {
    val key: String

    data class SectionHeader(
        val section: OfflineSection,
        val count: Int,
        val action: OfflineSectionAction
    ) : OfflineItem {
        override val key: String get() = "header:${section.name}"
    }

    data class ActiveTask(
        val download: CloudDownload,
        val wifiOnly: Boolean
    ) : OfflineItem {
        override val key: String get() = "task:${download.songId}"
    }

    data class CompletedTrack(val download: CloudDownload) : OfflineItem {
        override val key: String get() = "done:${download.songId}"
    }
}

class CloudOfflineAdapter(
    private val listener: Listener
) : ListAdapter<OfflineItem, RecyclerView.ViewHolder>(Diff) {

    interface Listener {
        fun onSectionAction(action: OfflineSectionAction)
        fun onTaskMore(download: CloudDownload, anchor: View)
        fun onCompletedClick(download: CloudDownload)
        fun onCompletedDelete(download: CloudDownload)
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is OfflineItem.SectionHeader -> TYPE_HEADER
        is OfflineItem.ActiveTask -> TYPE_ACTIVE
        is OfflineItem.CompletedTrack -> TYPE_COMPLETED
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderViewHolder(ItemCloudSectionHeaderBinding.inflate(inflater, parent, false))
            TYPE_ACTIVE -> ActiveViewHolder(ItemCloudDownloadTaskBinding.inflate(inflater, parent, false))
            else -> CompletedViewHolder(ItemCloudDownloadedTrackBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is OfflineItem.SectionHeader -> (holder as HeaderViewHolder).bind(item)
            is OfflineItem.ActiveTask -> (holder as ActiveViewHolder).bind(item)
            is OfflineItem.CompletedTrack -> (holder as CompletedViewHolder).bind(item)
        }
    }

    inner class HeaderViewHolder(
        private val binding: ItemCloudSectionHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: OfflineItem.SectionHeader) {
            val context = binding.root.context
            val titleRes = if (item.section == OfflineSection.ACTIVE) {
                R.string.cloud_offline_active_header
            } else {
                R.string.cloud_offline_completed_header
            }
            binding.sectionTitle.text = context.getString(
                R.string.cloud_offline_header_with_count,
                context.getString(titleRes),
                item.count
            )
            when (item.action) {
                OfflineSectionAction.NONE -> binding.sectionAction.visibility = View.GONE
                OfflineSectionAction.PAUSE_ALL -> {
                    binding.sectionAction.visibility = View.VISIBLE
                    binding.sectionAction.setText(R.string.cloud_offline_pause_all)
                    binding.sectionAction.setOnClickListener { listener.onSectionAction(item.action) }
                }
                OfflineSectionAction.RESUME_ALL -> {
                    binding.sectionAction.visibility = View.VISIBLE
                    binding.sectionAction.setText(R.string.cloud_offline_resume_all)
                    binding.sectionAction.setOnClickListener { listener.onSectionAction(item.action) }
                }
            }
        }
    }

    inner class ActiveViewHolder(
        private val binding: ItemCloudDownloadTaskBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: OfflineItem.ActiveTask) {
            val context = binding.root.context
            val download = item.download
            binding.taskTitle.text = download.title

            val total = download.sizeBytes
            val progressPercent = if (total > 0L) {
                ((download.downloadedBytes * 100L) / total).toInt().coerceIn(0, 100)
            } else {
                0
            }
            val subtitle = when (download.state) {
                CloudDownloadState.QUEUED -> context.getString(R.string.cloud_offline_queued)
                CloudDownloadState.DOWNLOADING -> if (total > 0L) {
                    context.getString(R.string.cloud_offline_downloading, progressPercent)
                } else {
                    context.getString(R.string.cloud_offline_downloading_unknown)
                }
                CloudDownloadState.WAITING -> context.getString(
                    if (item.wifiOnly) R.string.cloud_offline_waiting_wifi else R.string.cloud_offline_waiting_network
                )
                CloudDownloadState.PAUSED -> context.getString(R.string.cloud_offline_paused)
                CloudDownloadState.FAILED -> context.getString(
                    R.string.cloud_offline_failed_format,
                    (download.errorReason ?: CloudFailureReason.UNKNOWN).message(context)
                )
                CloudDownloadState.COMPLETED -> ""
            }
            binding.taskSubtitle.text = subtitle
            binding.taskSubtitle.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (download.state == CloudDownloadState.FAILED) R.color.destructive else R.color.colorTextSecondary
                )
            )
            val showProgress = download.state == CloudDownloadState.DOWNLOADING ||
                download.state == CloudDownloadState.WAITING ||
                download.downloadedBytes > 0L
            if (showProgress && (total > 0L || download.state == CloudDownloadState.DOWNLOADING)) {
                binding.taskProgress.visibility = View.VISIBLE
                if (total > 0L) {
                    binding.taskProgress.isIndeterminate = false
                    binding.taskProgress.progress = progressPercent
                } else {
                    binding.taskProgress.isIndeterminate = true
                }
            } else {
                binding.taskProgress.visibility = View.GONE
            }
            binding.taskMore.setOnClickListener { listener.onTaskMore(download, it) }
        }
    }

    inner class CompletedViewHolder(
        private val binding: ItemCloudDownloadedTrackBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: OfflineItem.CompletedTrack) {
            val context = binding.root.context
            val download = item.download
            binding.downloadedTitle.text = download.title
            val format = AudioFormats.infoForFileName(download.fileName)?.label ?: "AUDIO"
            binding.downloadedSubtitle.text = context.getString(
                R.string.cloud_track_subtitle_format,
                format,
                AudioFormats.formatBytes(download.sizeBytes)
            )
            binding.root.setOnClickListener { listener.onCompletedClick(download) }
            binding.downloadedDelete.setOnClickListener { listener.onCompletedDelete(download) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<OfflineItem>() {
        override fun areItemsTheSame(oldItem: OfflineItem, newItem: OfflineItem): Boolean =
            oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: OfflineItem, newItem: OfflineItem): Boolean =
            oldItem == newItem
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ACTIVE = 1
        private const val TYPE_COMPLETED = 2
    }
}
