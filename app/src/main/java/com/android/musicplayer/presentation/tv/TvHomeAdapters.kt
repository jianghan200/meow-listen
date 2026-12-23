package com.android.musicplayer.presentation.tv

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ItemTvFolderBinding
import com.android.musicplayer.databinding.ItemTvLessonBinding
import com.android.musicplayer.databinding.ItemTvSongBinding
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.bindStoryCover
import com.android.musicplayer.presentation.loadStoryCover
import java.io.File

class TvFolderAdapter(
    private val onClick: (MusicFolder) -> Unit
) : ListAdapter<MusicFolder, TvFolderAdapter.FolderViewHolder>(FOLDER_DIFF) {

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

        fun bind(folder: MusicFolder) = with(binding) {
            val context = root.context
            tvFolderCover.bindStoryCover(folder.name)
            val displayName = if (folder.isShortcut) "⭐ ${folder.name}" else folder.name
            tvFolderName.text = displayName
            tvFolderCount.text = context.getString(R.string.tv_folder_song_count, folder.songCount)
            root.contentDescription = context.getString(
                R.string.tv_folder_song_count,
                folder.songCount
            ).let { count -> "$displayName，$count" }
            root.setOnClickListener { onClick(folder) }
        }
    }

    private companion object {
        val FOLDER_DIFF = object : DiffUtil.ItemCallback<MusicFolder>() {
            override fun areItemsTheSame(oldItem: MusicFolder, newItem: MusicFolder): Boolean =
                oldItem.path == newItem.path

            override fun areContentsTheSame(oldItem: MusicFolder, newItem: MusicFolder): Boolean =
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

class TvLessonAdapter(
    private val listener: Listener
) : ListAdapter<LessonSummary, TvLessonAdapter.LessonViewHolder>(LESSON_DIFF) {

    interface Listener {
        fun onOpenLesson(lesson: LessonSummary)
        fun onLockedLesson(lesson: LessonSummary)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LessonViewHolder {
        val binding = ItemTvLessonBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LessonViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LessonViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class LessonViewHolder(
        private val binding: ItemTvLessonBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            TvFocusStyler.install(binding.root, 1.035f)
        }

        fun bind(item: LessonSummary) = with(binding) {
            val context = root.context
            val locked = !item.unlocked
            val needsSubtitle = item.status == LessonStatus.NEEDS_SUBTITLE
            val ready = !locked && !needsSubtitle

            root.alpha = if (locked) 0.72f else 1f
            tvLessonTitle.text = item.title

            val thumbnail = item.thumbnailPath?.takeIf { it.isNotBlank() }
            if (thumbnail != null) {
                tvLessonThumb.load(File(thumbnail)) {
                    crossfade(true)
                    fallback(R.drawable.scene_sunrise)
                    error(R.drawable.scene_sunrise)
                }
            } else {
                tvLessonThumb.load(R.drawable.scene_sunrise)
            }

            if (item.videoDurationMs > 0L) {
                tvLessonDuration.isVisible = true
                tvLessonDuration.text = com.android.musicplayer.presentation.learning.LearningFormat
                    .duration(item.videoDurationMs)
            } else {
                tvLessonDuration.isVisible = false
            }

            tvLessonProgress.isVisible = ready
            tvLessonProgress.progress = if (ready) {
                ((item.completedSegments * 100) / item.segmentCount.coerceAtLeast(1))
                    .coerceIn(0, 100)
            } else {
                0
            }

            val badgeText = when {
                locked -> context.getString(R.string.tv_lesson_locked_badge)
                needsSubtitle -> context.getString(R.string.tv_lesson_needs_subtitle)
                item.completed -> context.getString(R.string.tv_lesson_completed)
                else -> null
            }
            tvLessonBadge.isVisible = badgeText != null
            if (badgeText != null) tvLessonBadge.text = badgeText

            tvLessonSubtitle.text = when {
                locked -> context.getString(R.string.video_library_locked)
                needsSubtitle -> context.getString(R.string.tv_lesson_needs_subtitle)
                item.completed -> context.getString(R.string.tv_lesson_completed)
                else -> context.getString(
                    R.string.tv_lesson_progress,
                    item.completedSegments,
                    item.segmentCount
                )
            }
            tvLessonPlayIcon.setImageResource(
                if (locked) R.drawable.ic_lock else R.drawable.ic_play_circle
            )
            root.contentDescription = "${item.title}，${tvLessonSubtitle.text}"
            root.setOnClickListener {
                if (locked) listener.onLockedLesson(item) else listener.onOpenLesson(item)
            }
        }
    }

    private companion object {
        val LESSON_DIFF = object : DiffUtil.ItemCallback<LessonSummary>() {
            override fun areItemsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem == newItem
        }
    }
}
