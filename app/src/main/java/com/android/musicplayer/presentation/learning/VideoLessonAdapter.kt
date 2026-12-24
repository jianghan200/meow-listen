package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemVideoLessonBinding
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.TvMode
import java.io.File

class VideoLessonAdapter(
    private val listener: Listener
) : ListAdapter<LessonSummary, VideoLessonAdapter.LessonViewHolder>(DIFF) {

    interface Listener {
        fun onOpenLesson(lesson: LessonSummary)
        fun onLockedLesson(lesson: LessonSummary)
        fun onLessonMore(lesson: LessonSummary, anchor: View)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LessonViewHolder {
        val binding = ItemVideoLessonBinding.inflate(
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
        private val binding: ItemVideoLessonBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root, 1.03f)
                TvFocusStyler.install(binding.lessonMore, TvFocusStyler.BUTTON_FOCUS_SCALE)
            }
        }

        fun bind(item: LessonSummary) = with(binding) {
            val context = root.context
            val locked = !item.unlocked
            val needsSubtitle = item.status == LessonStatus.NEEDS_SUBTITLE
            val ready = !locked && !needsSubtitle
            lessonTitle.text = item.title
            lessonMore.contentDescription = context.getString(R.string.video_more)

            if (item.thumbnailPath != null) {
                lessonThumb.load(File(item.thumbnailPath)) {
                    crossfade(true)
                    fallback(R.drawable.scene_sunrise)
                    error(R.drawable.scene_sunrise)
                }
            } else {
                lessonThumb.load(R.drawable.scene_sunrise)
            }
            if (item.videoDurationMs > 0) {
                lessonDuration.isVisible = true
                lessonDuration.text = LearningFormat.duration(item.videoDurationMs)
            } else {
                lessonDuration.isVisible = false
            }

            when {
                locked -> {
                    lessonSubtitle.text = context.getString(R.string.video_library_locked)
                    lessonProgressRow.isVisible = false
                    lessonStarIcon.isVisible = false
                    lessonStars.isVisible = false
                    lessonLockIcon.isVisible = true
                    lessonLockedText.isVisible = true
                    lessonThumbOverlay.setImageResource(R.drawable.ic_lock)
                    lessonThumb.alpha = 0.55f
                }
                needsSubtitle -> {
                    lessonSubtitle.text = context.getString(R.string.video_library_needs_subtitle)
                    lessonProgressRow.isVisible = false
                    lessonStarIcon.isVisible = false
                    lessonStars.isVisible = false
                    lessonLockIcon.isVisible = false
                    lessonLockedText.isVisible = false
                    lessonThumbOverlay.setImageResource(R.drawable.ic_play_circle)
                    lessonThumb.alpha = 1f
                }
                else -> {
                    val subtitle = if (item.completed) {
                        context.getString(R.string.video_lesson_completed)
                    } else {
                        context.getString(R.string.video_library_segments_count, item.segmentCount)
                    }
                    lessonSubtitle.text = subtitle
                    lessonProgressRow.isVisible = true
                    val segmentCount = item.segmentCount.coerceAtLeast(1)
                    lessonProgress.max = 100
                    lessonProgress.progress = ((item.completedSegments * 100) / segmentCount).coerceIn(0, 100)
                    lessonProgressText.text = context.getString(
                        R.string.video_library_segments_progress,
                        item.completedSegments,
                        item.segmentCount
                    )
                    lessonStarIcon.isVisible = item.stars > 0
                    lessonStars.isVisible = item.stars > 0
                    lessonStars.text = context.getString(R.string.video_library_stars_plain, item.stars)
                    lessonLockIcon.isVisible = false
                    lessonLockedText.isVisible = false
                    lessonThumbOverlay.setImageResource(R.drawable.ic_play_circle)
                    lessonThumb.alpha = 1f
                }
            }

            root.setOnClickListener {
                if (locked) listener.onLockedLesson(item) else listener.onOpenLesson(item)
            }
            lessonMore.setOnClickListener { listener.onLessonMore(item, it) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<LessonSummary>() {
            override fun areItemsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem == newItem
        }
    }
}
