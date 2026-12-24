package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemWordbookBinding
import com.android.musicplayer.learning.model.LessonSource
import com.android.musicplayer.presentation.tv.TvFocusStyler
import com.android.musicplayer.utils.TvMode

class WordbookAdapter(
    private val onOpenWord: (WordbookEntry) -> Unit
) : ListAdapter<WordbookEntry, WordbookAdapter.WordViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WordViewHolder {
        val binding = ItemWordbookBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return WordViewHolder(binding)
    }

    override fun onBindViewHolder(holder: WordViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class WordViewHolder(
        private val binding: ItemWordbookBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            if (TvMode.isTelevision(binding.root.context)) {
                TvFocusStyler.install(binding.root, 1.02f)
            }
        }

        fun bind(entry: WordbookEntry) = with(binding) {
            val item = entry.item
            val context = root.context
            wordbookEmoji.text = item.emoji?.takeIf { it.isNotBlank() } ?: item.word.take(1).uppercase()
            wordbookWord.text = item.word
            wordbookMeaning.text = item.meaningZh
            wordbookDueBadge.isVisible = item.due
            bindSourceBadge(entry)
            wordbookMasteryBar.max = 100
            wordbookMasteryBar.progress = item.mastery.coerceIn(0, 100)
            wordbookMasteryText.text = context.getString(R.string.wordbook_mastery_format, item.mastery)
            root.setOnClickListener { onOpenWord(entry) }
        }

        private fun bindSourceBadge(entry: WordbookEntry) = with(binding) {
            val context = root.context
            when {
                entry.sourceType == LessonSource.BAIDU -> {
                    wordbookSourceBadge.isVisible = true
                    wordbookSourceBadge.setText(R.string.wordbook_source_cloud)
                    wordbookSourceBadge.setTextColor(
                        ContextCompat.getColor(context, R.color.colorTextAccent)
                    )
                }
                entry.sourceType == LessonSource.LOCAL -> {
                    wordbookSourceBadge.isVisible = true
                    wordbookSourceBadge.setText(R.string.wordbook_source_local)
                    wordbookSourceBadge.setTextColor(
                        ContextCompat.getColor(context, R.color.colorTextSecondary)
                    )
                }
                entry.item.sourceLessonId != null && !entry.sourceLessonExists -> {
                    wordbookSourceBadge.isVisible = true
                    wordbookSourceBadge.setText(R.string.wordbook_source_missing)
                    wordbookSourceBadge.setTextColor(
                        ContextCompat.getColor(context, R.color.colorTextHint)
                    )
                }
                else -> wordbookSourceBadge.isVisible = false
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<WordbookEntry>() {
            override fun areItemsTheSame(oldItem: WordbookEntry, newItem: WordbookEntry): Boolean =
                oldItem.item.word == newItem.item.word

            override fun areContentsTheSame(oldItem: WordbookEntry, newItem: WordbookEntry): Boolean =
                oldItem == newItem
        }
    }
}
