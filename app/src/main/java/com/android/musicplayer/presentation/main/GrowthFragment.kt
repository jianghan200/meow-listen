package com.android.musicplayer.presentation.main

import com.android.musicplayer.presentation.bindStoryCover
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.source.local.dao.CategoryListeningStat
import com.android.musicplayer.data.source.local.dao.FolderListeningStat
import com.android.musicplayer.data.source.local.dao.TagListeningStat
import com.android.musicplayer.databinding.FragmentGrowthBinding
import com.android.musicplayer.databinding.ItemCategoryStatBinding
import com.android.musicplayer.databinding.ItemFolderStatBinding
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.presentation.stats.FolderListeningStatsActivity
import com.android.musicplayer.utils.ListeningTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class GrowthFragment : Fragment() {

    private val listeningStatsRepository: ListeningStatsRepository by inject()
    private var binding: FragmentGrowthBinding? = null
    private var adapter: FolderStatsAdapter? = null
    private var categoryAdapter: CategoryStatsAdapter? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val viewBinding = FragmentGrowthBinding.inflate(inflater, container, false)
        binding = viewBinding
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding?.growthScene?.clipToOutline = true
        binding?.growthLearningHubButton?.setOnClickListener {
            startActivity(Intent(requireContext(), com.android.musicplayer.presentation.learning.LearningHubActivity::class.java))
        }
        binding?.growthFolderStatsEmpty?.apply {
            emptyStateTitle.setText(R.string.empty_growth_title)
            emptyStateDesc.setText(R.string.empty_growth_desc)
        }
        adapter = FolderStatsAdapter { item ->
            val folderPath = item.folderPath ?: return@FolderStatsAdapter
            FolderListeningStatsActivity.start(
                requireContext(),
                folderPath,
                item.folderName ?: getString(R.string.home_folder_placeholder)
            )
        }
        binding?.growthFolderStatsRecyclerView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@GrowthFragment.adapter
            isNestedScrollingEnabled = false
        }
        categoryAdapter = CategoryStatsAdapter()
        binding?.growthCategoryStatsRecyclerView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@GrowthFragment.categoryAdapter
            isNestedScrollingEnabled = false
        }
        loadStats()
    }

    override fun onResume() {
        super.onResume()
        loadStats()
    }

    fun refreshStats() {
        loadStats()
    }

    private fun loadStats() {
        viewLifecycleOwner.lifecycleScope.launch {
            val totalMillis = withContext(Dispatchers.IO) {
                listeningStatsRepository.getTotalListeningMillis()
            }
            val folders = withContext(Dispatchers.IO) {
                listeningStatsRepository.getFolderStats()
            }
            val categories = withContext(Dispatchers.IO) {
                listeningStatsRepository.getCategoryStats()
            }
            val tagStats = withContext(Dispatchers.IO) {
                listeningStatsRepository.getTagStats()
            }
            val level = ListeningTimeFormatter.levelFor(totalMillis)
            binding?.growthLevelText?.text = getString(R.string.home_growth_level, level)
            binding?.growthTotalText?.text = getString(
                R.string.growth_total,
                ListeningTimeFormatter.format(totalMillis)
            )
            val remaining = ListeningTimeFormatter.millisUntilNextLevel(totalMillis)
            val levelDuration = 60L * 60_000L
            val progress = if (level >= 99) 1000 else ((levelDuration - remaining) * 1000 / levelDuration).toInt()
            binding?.growthProgress?.setProgress(progress, true)
            binding?.growthNextLevelText?.text = if (level >= 99) getString(R.string.growth_max) else getString(
                R.string.growth_next_level,
                ListeningTimeFormatter.format(((remaining + 59_999L) / 60_000L) * 60_000L)
            )
            binding?.growthFolderStatsEmpty?.root?.isVisible = folders.isEmpty()
            adapter?.submitList(folders)
            renderCategoryStats(categories, tagStats)
        }
    }

    private fun renderCategoryStats(
        categories: List<CategoryListeningStat>,
        tagStats: List<TagListeningStat>
    ) {
        val context = requireContext()
        val items = categories
            .filter { it.listenedMillis > 0L }
            .map { stat ->
                val label = when (stat.category) {
                    "CHINESE" -> context.getString(R.string.growth_category_chinese)
                    "ENGLISH" -> context.getString(R.string.growth_category_english)
                    else -> context.getString(R.string.growth_category_unspecified)
                }
                CategoryStatItem(label, stat.listenedMillis, stat.sessionCount)
            }
            .sortedByDescending { it.listenedMillis }
        binding?.growthCategoryStatsRecyclerView?.isVisible = items.isNotEmpty()
        binding?.growthCategoryEmpty?.isVisible = items.isEmpty()
        categoryAdapter?.submitList(items)
        val tagLines = tagStats.filter { it.listenedMillis > 0L }.map { stat ->
            context.getString(
                R.string.growth_tag_line,
                stat.tags,
                ListeningTimeFormatter.format(stat.listenedMillis)
            )
        }
        binding?.growthTagTitle?.isVisible = tagLines.isNotEmpty()
        binding?.growthTagStatsText?.isVisible = tagLines.isNotEmpty()
        binding?.growthTagStatsText?.text = tagLines.joinToString("\n")
    }

    override fun onDestroyView() {
        categoryAdapter = null
        binding = null
        super.onDestroyView()
    }

    private data class CategoryStatItem(
        val label: String,
        val listenedMillis: Long,
        val sessionCount: Int
    )

    private class CategoryStatsAdapter :
        ListAdapter<CategoryStatItem, CategoryStatsAdapter.ViewHolder>(CategoryDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
            ViewHolder(ItemCategoryStatBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        class ViewHolder(private val binding: ItemCategoryStatBinding) :
            RecyclerView.ViewHolder(binding.root) {
            fun bind(item: CategoryStatItem) {
                binding.categoryStatName.text = item.label
                binding.categoryStatSummary.text = itemView.context.getString(
                    R.string.growth_category_summary,
                    item.sessionCount
                )
                binding.categoryStatTime.text = ListeningTimeFormatter.format(item.listenedMillis)
            }
        }
    }

    private object CategoryDiff : DiffUtil.ItemCallback<CategoryStatItem>() {
        override fun areItemsTheSame(oldItem: CategoryStatItem, newItem: CategoryStatItem): Boolean =
            oldItem.label == newItem.label

        override fun areContentsTheSame(oldItem: CategoryStatItem, newItem: CategoryStatItem): Boolean =
            oldItem == newItem
    }

    private class FolderStatsAdapter(
        private val onItemClick: (FolderListeningStat) -> Unit
    ) : ListAdapter<FolderListeningStat, FolderStatsAdapter.StatViewHolder>(StatDiff) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StatViewHolder {
            val binding = ItemFolderStatBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return StatViewHolder(binding, onItemClick)
        }

        override fun onBindViewHolder(holder: StatViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        class StatViewHolder(
            private val binding: ItemFolderStatBinding,
            private val onItemClick: (FolderListeningStat) -> Unit
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(item: FolderListeningStat) {
                binding.folderStatIcon.bindStoryCover(item.folderName)
                binding.folderStatName.text = item.folderName
                    ?: itemView.context.getString(R.string.home_folder_placeholder)
                binding.folderStatCount.text = itemView.context.getString(
                    R.string.songs_count,
                    item.songCount
                )
                binding.folderStatTime.text = ListeningTimeFormatter.format(item.listenedMillis)
                binding.root.setOnClickListener { onItemClick(item) }
            }
        }
    }

    private object StatDiff : DiffUtil.ItemCallback<FolderListeningStat>() {
        override fun areItemsTheSame(
            oldItem: FolderListeningStat,
            newItem: FolderListeningStat
        ): Boolean = oldItem.folderPath == newItem.folderPath

        override fun areContentsTheSame(
            oldItem: FolderListeningStat,
            newItem: FolderListeningStat
        ): Boolean = oldItem == newItem
    }
}
