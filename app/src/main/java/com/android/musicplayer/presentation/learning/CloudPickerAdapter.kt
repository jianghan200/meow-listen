package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemCloudFolderBinding
import com.android.musicplayer.databinding.ItemCloudPickFileBinding
import com.android.musicplayer.learning.domain.CloudLearningFiles
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.TvMode

class CloudPickerAdapter(
    private val listener: Listener
) : ListAdapter<CloudPickerRow, RecyclerView.ViewHolder>(DIFF) {

    interface Listener {
        fun onFolderClick(row: CloudPickerRow.Folder)
        fun onFileClick(row: CloudPickerRow.File)
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is CloudPickerRow.Folder -> VIEW_TYPE_FOLDER
        is CloudPickerRow.File -> VIEW_TYPE_FILE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_FOLDER) {
            FolderViewHolder(ItemCloudFolderBinding.inflate(inflater, parent, false))
        } else {
            FileViewHolder(ItemCloudPickFileBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is CloudPickerRow.Folder -> (holder as FolderViewHolder).bind(row)
            is CloudPickerRow.File -> (holder as FileViewHolder).bind(row)
        }
    }

    inner class FolderViewHolder(
        private val binding: ItemCloudFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root)
            }
        }

        fun bind(row: CloudPickerRow.Folder) {
            val context = binding.root.context
            binding.folderTitle.text = row.folder.name
            binding.folderSubtitle.text = if (row.authorizedRoot) {
                context.getString(R.string.cloud_folder_authorized_subtitle, row.folder.path)
            } else {
                context.getString(R.string.cloud_folder_label)
            }
            binding.root.contentDescription =
                "${binding.folderTitle.text}，${binding.folderSubtitle.text}"
            binding.root.setOnClickListener { listener.onFolderClick(row) }
        }
    }

    inner class FileViewHolder(
        private val binding: ItemCloudPickFileBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root)
            }
        }

        fun bind(row: CloudPickerRow.File) {
            val context = binding.root.context
            val file = row.file
            val format = CloudLearningFiles.formatLabel(file)
            binding.cloudPickFileFormat.text = format
            binding.cloudPickFileTitle.text = file.fileName
            binding.cloudPickFileSubtitle.text = context.getString(
                R.string.cloud_picker_file_meta,
                format,
                AudioFormats.formatBytes(file.sizeBytes)
            )
            binding.root.contentDescription =
                "${binding.cloudPickFileTitle.text}，${binding.cloudPickFileSubtitle.text}"
            binding.root.setOnClickListener { listener.onFileClick(row) }
        }
    }

    companion object {
        private const val VIEW_TYPE_FOLDER = 0
        private const val VIEW_TYPE_FILE = 1

        private val DIFF = object : DiffUtil.ItemCallback<CloudPickerRow>() {
            override fun areItemsTheSame(oldItem: CloudPickerRow, newItem: CloudPickerRow): Boolean =
                oldItem.key == newItem.key

            override fun areContentsTheSame(oldItem: CloudPickerRow, newItem: CloudPickerRow): Boolean =
                oldItem == newItem
        }
    }
}
