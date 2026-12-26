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
import com.android.musicplayer.databinding.ItemVideoLessonRowBinding
import com.android.musicplayer.databinding.ItemVideoLessonTileBinding
import com.android.musicplayer.learning.model.LessonStatus
import com.android.musicplayer.learning.model.LessonSummary
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.presentation.tv.tvScene
import com.android.musicplayer.utils.TvMode
import java.io.File

/** 视频文件夹浏览方式：紧凑网格（一屏 12-20 个）或紧凑列表。 */
enum class VideoBrowseMode { GRID, LIST }

/**
 * 电视/手机视频文件夹的浏览适配器：网格使用紧凑封面卡片，列表使用单行条目。
 * 两种形态共用同一套学习进度/状态语义，避免列表与网格显示不一致。
 */
class VideoLessonBrowseAdapter(
    private val listener: Listener,
    initialMode: VideoBrowseMode = VideoBrowseMode.GRID
) : ListAdapter<LessonSummary, RecyclerView.ViewHolder>(DIFF) {

    interface Listener {
        fun onOpenLesson(lesson: LessonSummary)
        fun onLockedLesson(lesson: LessonSummary)
        fun onLessonMore(lesson: LessonSummary, anchor: View)
    }

    var mode: VideoBrowseMode = initialMode
        set(value) {
            if (field == value) return
            field = value
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

    override fun getItemViewType(position: Int): Int =
        if (mode == VideoBrowseMode.GRID) TYPE_TILE else TYPE_ROW

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_TILE) {
            TileHolder(ItemVideoLessonTileBinding.inflate(inflater, parent, false))
        } else {
            RowHolder(ItemVideoLessonRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when (holder) {
            is TileHolder -> holder.bind(item)
            is RowHolder -> holder.bind(item)
        }
    }

    private fun bindCommon(
        root: View,
        thumb: android.widget.ImageView,
        overlay: android.widget.ImageView,
        progressBar: android.widget.ProgressBar,
        item: LessonSummary
    ) {
        val context = root.context
        val locked = !item.unlocked
        val needsSubtitle = item.status == LessonStatus.NEEDS_SUBTITLE
        val tv = TvMode.isTelevision(context)
        val cover = if (tv) tvScene(item.title) else R.drawable.scene_sunrise
        val path = item.thumbnailPath?.takeIf { it.isNotBlank() }
        if (path != null) {
            thumb.load(File(path)) {
                if (tv) placeholder(cover)
                crossfade(!tv)
                error(cover)
            }
        } else {
            thumb.load(cover)
        }
        when {
            locked -> {
                overlay.setImageResource(R.drawable.ic_lock)
                thumb.alpha = 0.55f
                progressBar.isVisible = false
            }
            needsSubtitle -> {
                overlay.setImageResource(R.drawable.ic_play_circle)
                thumb.alpha = 1f
                progressBar.isVisible = false
            }
            else -> {
                overlay.setImageResource(R.drawable.ic_play_circle)
                thumb.alpha = 1f
                val segments = item.segmentCount.coerceAtLeast(1)
                val percent = ((item.completedSegments * 100) / segments).coerceIn(0, 100)
                progressBar.isVisible = item.completedSegments > 0
                progressBar.max = 100
                progressBar.progress = percent
            }
        }
        root.setOnClickListener {
            if (locked) listener.onLockedLesson(item) else listener.onOpenLesson(item)
        }
        if (tv) {
            root.setOnLongClickListener {
                listener.onLessonMore(item, it)
                true
            }
        }
        root.contentDescription = buildString {
            append(item.title)
            append("，")
            append(
                when {
                    locked -> context.getString(R.string.video_library_locked)
                    needsSubtitle -> context.getString(R.string.video_library_needs_subtitle)
                    item.completed -> context.getString(R.string.video_lesson_completed)
                    else -> context.getString(
                        R.string.video_library_segments_progress,
                        item.completedSegments,
                        item.segmentCount
                    )
                }
            )
        }
    }

    private fun compactMeta(context: android.content.Context, item: LessonSummary): String = when {
        !item.unlocked -> context.getString(R.string.video_library_locked)
        item.status == LessonStatus.NEEDS_SUBTITLE ->
            context.getString(R.string.video_library_needs_subtitle)
        item.completed -> context.getString(R.string.video_library_done_short)
        else -> context.getString(
            R.string.video_library_segments_progress,
            item.completedSegments,
            item.segmentCount
        )
    }

    private fun fullMeta(context: android.content.Context, item: LessonSummary): String = when {
        !item.unlocked -> context.getString(R.string.video_library_locked)
        item.status == LessonStatus.NEEDS_SUBTITLE ->
            context.getString(R.string.video_library_needs_subtitle)
        else -> buildString {
            append(
                if (item.completed) context.getString(R.string.video_lesson_completed)
                else context.getString(
                    R.string.video_library_segments_progress,
                    item.completedSegments,
                    item.segmentCount
                )
            )
            if (item.stars > 0) {
                append(" · ")
                append(context.getString(R.string.video_library_stars_plain, item.stars))
            }
        }
    }

    inner class TileHolder(
        private val binding: ItemVideoLessonTileBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root, 1.04f)
            }
        }

        fun bind(item: LessonSummary) = with(binding) {
            val context = root.context
            val tv = TvMode.isTelevision(context)
            lessonTileMore.contentDescription = context.getString(R.string.video_more)
            bindCommon(
                root = root,
                thumb = lessonTileThumb,
                overlay = lessonTileOverlay,
                progressBar = lessonTileProgress,
                item = item
            )
            lessonTileTitle.text = item.title
            val locked = !item.unlocked
            val needsSubtitle = item.status == LessonStatus.NEEDS_SUBTITLE
            val badge = when {
                locked -> context.getString(R.string.video_library_locked)
                needsSubtitle -> context.getString(R.string.video_library_needs_subtitle_short)
                tv && item.thumbnailPath.isNullOrBlank() && bindingAdapterPosition >= 0 ->
                    (bindingAdapterPosition + 1).toString().padStart(2, '0')
                else -> null
            }
            lessonTileBadge.isVisible = badge != null
            if (badge != null) lessonTileBadge.text = badge
            lessonTileDuration.isVisible = item.videoDurationMs > 0
            if (item.videoDurationMs > 0) {
                lessonTileDuration.text = LearningFormat.duration(item.videoDurationMs)
            }
            if (tv) {
                lessonTileMeta.text = when {
                    locked || needsSubtitle -> ""
                    item.completed -> context.getString(R.string.video_library_done_short)
                    item.completedSegments == 0 -> ""
                    else -> context.getString(
                        R.string.video_library_segments_progress_compact,
                        item.completedSegments,
                        item.segmentCount
                    )
                }
                lessonTileMeta.isVisible = lessonTileMeta.text.isNotEmpty()
            } else {
                lessonTileMeta.text = fullMeta(context, item)
                lessonTileMeta.isVisible = true
            }
            if (tv) lessonTileMore.isFocusable = false
            else lessonTileMore.setOnClickListener { listener.onLessonMore(item, it) }
        }
    }

    inner class RowHolder(
        private val binding: ItemVideoLessonRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root, 1.02f)
            }
        }

        fun bind(item: LessonSummary) = with(binding) {
            val context = root.context
            lessonRowMore.contentDescription = context.getString(R.string.video_more)
            bindCommon(
                root = root,
                thumb = lessonRowThumb,
                overlay = lessonRowOverlay,
                progressBar = lessonRowProgress,
                item = item
            )
            lessonRowTitle.text = item.title
            lessonRowMeta.text = fullMeta(context, item)
            if (TvMode.isTelevision(context)) lessonRowMore.isFocusable = false
            else lessonRowMore.setOnClickListener { listener.onLessonMore(item, it) }
        }
    }

    companion object {
        private const val TYPE_TILE = 0
        private const val TYPE_ROW = 1

        private val DIFF = object : DiffUtil.ItemCallback<LessonSummary>() {
            override fun areItemsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: LessonSummary, newItem: LessonSummary): Boolean =
                oldItem == newItem
        }
    }
}
