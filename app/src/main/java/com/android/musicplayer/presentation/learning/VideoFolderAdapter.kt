package com.android.musicplayer.presentation.learning

import coil.load
import java.io.File
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemVideoFolderBinding
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.TvMode
import com.android.musicplayer.utils.NaturalNameComparator

data class VideoFolder(
    val key: String,
    val name: String,
    val lessons: List<LessonSummary>
) {
    val videoCount: Int get() = lessons.size
    val completedCount: Int get() = lessons.count { it.completed }
    val subtitledCount: Int get() = lessons.count { it.status == LessonStatus.READY }
}

internal fun videoFolders(lessons: List<LessonSummary>, fallback: String): List<VideoFolder> =
    lessons.filter { !it.folderKey.isNullOrBlank() }
        .groupBy { it.folderKey!! }
        .map { (key, items) ->
            val sorted = items.sortedWith { a, b -> NaturalNameComparator.compare(a.title, b.title) }
            val name = sorted.firstNotNullOfOrNull { it.folderName?.takeIf(String::isNotBlank) }
            VideoFolder(key, name ?: fallback, sorted)
        }
        .sortedByDescending { folder -> folder.lessons.maxOf { it.createdAt } }

class VideoFolderAdapter(
    private val onClick: (VideoFolder) -> Unit
) : ListAdapter<VideoFolder, VideoFolderAdapter.FolderViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
        val binding = ItemVideoFolderBinding.inflate(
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
        private val binding: ItemVideoFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root, 1.03f)
            }
        }

        fun bind(folder: VideoFolder) = with(binding) {
            videoFolderTitle.text = folder.name
            val progress = videoFolderProgress
            val completed = folder.completedCount
            videoFolderSubtitle.text = root.context.getString(
                if (progress != null) R.string.tv_video_summary else R.string.video_library_folder_summary,
                folder.videoCount,
                completed,
                folder.subtitledCount
            )
            if (progress != null) {
                progress.max = folder.videoCount.coerceAtLeast(1)
                progress.progress = completed
                val path = folder.lessons.firstNotNullOfOrNull { it.thumbnailPath?.takeIf(String::isNotBlank) }
                val cover = when ((folder.key.hashCode() and Int.MAX_VALUE) % 4) {
                    0 -> R.drawable.meow_story_folder_ocean
                    1 -> R.drawable.meow_story_folder_dawn
                    2 -> R.drawable.meow_story_folder_forest
                    else -> R.drawable.meow_story_folder_night
                }
                if (path == null) {
                    videoFolderIcon.load(cover) { placeholder(R.drawable.bg_tv_goal) }
                } else {
                    videoFolderIcon.load(File(path)) {
                        placeholder(R.drawable.bg_tv_goal)
                        error(cover)
                    }
                }
            }
            root.contentDescription = "${folder.name}，${videoFolderSubtitle.text}"
            root.setOnClickListener { onClick(folder) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<VideoFolder>() {
            override fun areItemsTheSame(oldItem: VideoFolder, newItem: VideoFolder): Boolean =
                oldItem.key == newItem.key

            override fun areContentsTheSame(oldItem: VideoFolder, newItem: VideoFolder): Boolean =
                oldItem == newItem
        }
    }
}
