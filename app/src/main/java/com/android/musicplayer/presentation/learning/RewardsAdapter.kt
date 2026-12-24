package com.android.musicplayer.presentation.learning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemRewardBinding
import com.android.musicplayer.learning.model.RewardItem

class RewardsAdapter : ListAdapter<RewardItem, RewardsAdapter.RewardViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RewardViewHolder {
        val binding = ItemRewardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return RewardViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RewardViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class RewardViewHolder(
        private val binding: ItemRewardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: RewardItem) = with(binding) {
            val context = root.context
            val isBadge = item.type == "BADGE"
            rewardIcon.setImageResource(if (isBadge) R.drawable.ic_sparkle else R.drawable.ic_star)
            rewardTitle.text = item.title
            rewardDetail.isVisible = !item.detail.isNullOrBlank()
            rewardDetail.text = item.detail
            rewardAmount.isVisible = !isBadge && item.stars != 0
            rewardAmount.text = if (item.stars < 0) {
                context.getString(R.string.rewards_spend_stars, -item.stars)
            } else {
                context.getString(R.string.rewards_more_stars, item.stars)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<RewardItem>() {
            override fun areItemsTheSame(oldItem: RewardItem, newItem: RewardItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: RewardItem, newItem: RewardItem): Boolean =
                oldItem == newItem
        }
    }
}
