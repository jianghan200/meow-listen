package com.android.musicplayer.presentation.tv

import android.net.Uri
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemTvLocalEntryBinding
import com.android.musicplayer.utils.AudioFormats

enum class TvMediaPickMode { VIDEO, SUBTITLE, AUDIO }

data class TvLocalEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val isRoot: Boolean = false,
    val subtitle: String = "",
    val sizeBytes: Long = 0L
)

class TvLocalPickerAdapter(
    private val onClick: (TvLocalEntry) -> Unit
) : ListAdapter<TvLocalEntry, TvLocalPickerAdapter.EntryViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EntryViewHolder {
        val binding = ItemTvLocalEntryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return EntryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: EntryViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class EntryViewHolder(
        private val binding: ItemTvLocalEntryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            TvFocusStyler.install(binding.root, 1.02f)
        }

        fun bind(entry: TvLocalEntry) {
            val context = binding.root.context
            val ext = entry.name.substringAfterLast('.', "").lowercase()
            binding.localEntryIcon.setImageResource(
                when {
                    entry.isDirectory -> if (entry.isRoot) R.drawable.ic_nav_cloud else R.drawable.ic_nav_folder
                    ext == "srt" || ext == "vtt" -> R.drawable.ic_book
                    else -> R.drawable.ic_play_circle
                }
            )
            binding.localEntryTitle.text = entry.name
            val subtitle = when {
                entry.isRoot -> entry.subtitle
                entry.isDirectory -> context.getString(R.string.tv_local_picker_folder_desc)
                else -> {
                    val size = AudioFormats.formatBytes(entry.sizeBytes)
                    if (ext.isBlank()) size else "${ext.uppercase()} · $size"
                }
            }
            binding.localEntrySubtitle.text = subtitle
            binding.localEntryChevron.visibility =
                if (entry.isDirectory) android.view.View.VISIBLE else android.view.View.GONE
            binding.root.contentDescription = "${entry.name}，$subtitle"
            binding.root.setOnClickListener { onClick(entry) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<TvLocalEntry>() {
            override fun areItemsTheSame(oldItem: TvLocalEntry, newItem: TvLocalEntry): Boolean =
                oldItem.path == newItem.path

            override fun areContentsTheSame(oldItem: TvLocalEntry, newItem: TvLocalEntry): Boolean =
                oldItem == newItem
        }
    }
}
