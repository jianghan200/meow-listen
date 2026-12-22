package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemReportLessonBinding
import com.android.musicplayer.learning.model.LessonSummary

class ReportLessonAdapter : ListAdapter<LessonSummary, ReportLessonAdapter.ReportLessonViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReportLessonViewHolder {
        val binding = ItemReportLessonBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ReportLessonViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ReportLessonViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ReportLessonViewHolder(
        private val binding: ItemReportLessonBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: LessonSummary) = with(binding) {
            val context = root.context
            reportLessonTitle.text = item.title
            reportLessonSubtitle.text = context.getString(
                R.string.video_library_segments_progress,
                item.completedSegments,
                item.segmentCount
            )
            reportLessonStars.isVisible = item.stars > 0
            reportLessonStars.text = context.getString(R.string.report_lesson_stars, item.stars)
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
