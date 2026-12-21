package com.android.musicplayer.presentation.cloud

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.databinding.ItemCloudLoadMoreBinding

/** 网盘目录底部的“加载更多/重试”单行适配器，与目录列表通过 ConcatAdapter 组合。 */
class CloudFooterAdapter(
    private val onClick: () -> Unit
) : RecyclerView.Adapter<CloudFooterAdapter.ViewHolder>() {

    enum class State { HIDDEN, READY, LOADING, FAILED }

    private var state: State = State.HIDDEN

    fun setState(newState: State) {
        if (state == newState) return
        val oldCount = itemCount
        state = newState
        val newCount = itemCount
        if (oldCount == 0 && newCount > 0) notifyItemInserted(0)
        else if (oldCount > 0 && newCount == 0) notifyItemRemoved(0)
        else if (newCount > 0) notifyItemChanged(0)
    }

    override fun getItemCount(): Int = if (state == State.HIDDEN) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ItemCloudLoadMoreBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(state)
    }

    inner class ViewHolder(private val binding: ItemCloudLoadMoreBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(currentState: State) {
            val context = binding.root.context
            val isLoading = currentState == State.LOADING
            binding.loadMoreProgress.visibility = if (isLoading) View.VISIBLE else View.GONE
            binding.loadMoreText.setText(
                when (currentState) {
                    State.FAILED -> R.string.cloud_load_more_failed
                    else -> R.string.cloud_load_more
                }
            )
            binding.root.isEnabled = !isLoading
            binding.root.alpha = if (isLoading) 0.7f else 1f
            binding.root.setOnClickListener {
                if (!isLoading) onClick()
            }
        }
    }
}
