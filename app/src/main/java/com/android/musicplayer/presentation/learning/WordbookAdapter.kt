package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemWordbookBinding
import com.android.musicplayer.learning.model.WordbookItem

class WordbookAdapter(
    private val onOpenWord: (WordbookItem) -> Unit
) : ListAdapter<WordbookItem, WordbookAdapter.WordViewHolder>(DIFF) {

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

        fun bind(item: WordbookItem) = with(binding) {
            val context = root.context
            wordbookEmoji.text = item.emoji?.takeIf { it.isNotBlank() } ?: item.word.take(1).uppercase()
            wordbookWord.text = item.word
            wordbookMeaning.text = item.meaningZh
            wordbookDueBadge.isVisible = item.due
            wordbookMasteryBar.max = 100
            wordbookMasteryBar.progress = item.mastery.coerceIn(0, 100)
            wordbookMasteryText.text = context.getString(R.string.wordbook_mastery_format, item.mastery)
            root.setOnClickListener { onOpenWord(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<WordbookItem>() {
            override fun areItemsTheSame(oldItem: WordbookItem, newItem: WordbookItem): Boolean =
                oldItem.word == newItem.word

            override fun areContentsTheSame(oldItem: WordbookItem, newItem: WordbookItem): Boolean =
                oldItem == newItem
        }
    }
}
