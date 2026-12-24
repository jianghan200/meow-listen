package com.android.musicplayer.presentation.stats

import com.android.musicplayer.presentation.bindStoryCover
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.DailyListeningStat
import com.android.musicplayer.data.source.local.dao.HourlyListeningStat
import com.android.musicplayer.data.source.local.dao.ListeningHistoryItem
import com.android.musicplayer.databinding.ActivityListeningHistoryBinding
import com.android.musicplayer.databinding.ItemListeningBarBinding
import com.android.musicplayer.databinding.ItemListeningHistoryBinding
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.presentation.tv.TvScrollKeys
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.ListeningTimeFormatter
import com.android.musicplayer.utils.ThemeManager
import com.android.musicplayer.utils.TvMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ListeningHistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListeningHistoryBinding
    private val repository: ListeningStatsRepository by inject()
    private val hourlyAdapter = BarAdapter()
    private val weekAdapter = BarAdapter()
    private val monthAdapter = BarAdapter()
    private val historyAdapter = HistoryAdapter { item -> playHistoryItem(item) }
    private var historyItems: List<ListeningHistoryItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        val isTv = TvMode.isTelevision(this)
        if (isTv) setTheme(R.style.AppTheme_Tv)
        super.onCreate(savedInstanceState)
        binding = ActivityListeningHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        if (isTv) {
            TvScrollKeys.install(
                binding.root.findViewById<NestedScrollView>(R.id.history_scroll)
            )
        }

        binding.hourlyRecyclerView.setup(hourlyAdapter)
        binding.weekRecyclerView.setup(weekAdapter)
        binding.monthRecyclerView.setup(monthAdapter)
        binding.historyRecyclerView.setup(historyAdapter)
        loadStats()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    private fun setupStatusBar() {
        @Suppress("DEPRECATION")
        window.statusBarColor = getColor(R.color.appBarBackground)

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBar) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            view.setPadding(view.paddingLeft, statusBarInsets.top, view.paddingRight, view.paddingBottom)
            insets
        }

        val isDarkMode = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView)?.isAppearanceLightStatusBars = !isDarkMode
    }

    private fun RecyclerView.setup(adapter: RecyclerView.Adapter<*>) {
        layoutManager = LinearLayoutManager(this@ListeningHistoryActivity)
        this.adapter = adapter
        isNestedScrollingEnabled = false
    }

    private fun loadStats() {
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val todayStart = startOfDay(now)
            val tomorrowStart = addDays(todayStart, 1)
            val weekStart = addDays(todayStart, -6)
            val monthStart = addDays(todayStart, -29)

            val totalMillis = withContext(Dispatchers.IO) { repository.getTotalListeningMillis() }
            val hourly = withContext(Dispatchers.IO) { repository.getHourlyStats(todayStart, tomorrowStart) }
            val week = withContext(Dispatchers.IO) { repository.getDailyStats(weekStart, tomorrowStart) }
            val month = withContext(Dispatchers.IO) { repository.getDailyStats(monthStart, tomorrowStart) }
            val history = withContext(Dispatchers.IO) { repository.getListeningHistory().take(30) }

            val todayMillis = hourly.sumOf { it.listenedMillis }
            binding.historyTotalTime.text = ListeningTimeFormatter.format(totalMillis)
            binding.historyTodayTime.text = ListeningTimeFormatter.format(todayMillis)
            hourlyAdapter.submitList(buildHourlyItems(hourly))
            weekAdapter.submitList(buildDailyItems(week, weekStart, 7, "MM/dd"))
            monthAdapter.submitList(buildDailyItems(month, monthStart, 30, "MM/dd"))
            historyItems = history
            historyAdapter.submitList(history)
            binding.historyEmptyText.visibility = if (history.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    private fun playHistoryItem(item: ListeningHistoryItem) {
        val selectedSong = item.toSong()
        val queue = ArrayList<Song>()
        queue.addAll(historyItems.map { it.toSong() }.distinctBy { it.id })
        if (queue.none { it.id == selectedSong.id }) {
            queue.add(selectedSong)
        }
        SongPlayerActivity.start(
            this,
            selectedSong,
            queue,
            SongPlayerActivity.QUEUE_SOURCE_ALL,
            getString(R.string.song_player_queue_source_all)
        )
    }

    private fun ListeningHistoryItem.toSong(): Song {
        val isCloud = songId.startsWith(Song.CLOUD_ID_PREFIX)
        return Song(
            id = songId,
            title = title,
            artist = artist ?: getString(R.string.unknown_artist),
            path = path,
            albumArt = null,
            source = if (isCloud) Song.SOURCE_BAIDU else Song.SOURCE_LOCAL,
            remoteFsId = if (isCloud) songId.removePrefix(Song.CLOUD_ID_PREFIX).toLongOrNull() else null,
            remotePath = if (isCloud) path else null,
            mimeType = if (isCloud) AudioFormats.infoForFileName(path)?.mimeType else null
        )
    }

    private fun buildHourlyItems(stats: List<HourlyListeningStat>): List<BarItem> {
        val map = stats.associate { it.hour.toIntOrNull().orZero() to it.listenedMillis }
        return (0..23)
            .map { hour -> BarItem(String.format(Locale.getDefault(), "%02d:00", hour), map[hour] ?: 0L) }
            .filter { it.listenedMillis > 0L }
            .ifEmpty { listOf(BarItem(getString(R.string.listening_history_no_today), 0L)) }
    }

    private fun buildDailyItems(stats: List<DailyListeningStat>, startMillis: Long, days: Int, pattern: String): List<BarItem> {
        val map = stats.associate { it.day to it.listenedMillis }
        val formatter = SimpleDateFormat(pattern, Locale.getDefault())
        val keyFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return (0 until days).map { offset ->
            val dayMillis = addDays(startMillis, offset)
            BarItem(formatter.format(dayMillis), map[keyFormatter.format(dayMillis)] ?: 0L)
        }
    }

    private fun startOfDay(timeMillis: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timeMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun addDays(timeMillis: Long, days: Int): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timeMillis
            add(Calendar.DAY_OF_YEAR, days)
        }.timeInMillis
    }

    private fun Int?.orZero(): Int = this ?: 0

    private data class BarItem(val label: String, val listenedMillis: Long)

    private class BarAdapter : ListAdapter<BarItem, BarAdapter.ViewHolder>(BAR_ITEM_DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemListeningBarBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val maxMillis = currentList.maxOfOrNull { it.listenedMillis } ?: 0L
            holder.bind(getItem(position), maxMillis)
        }

        class ViewHolder(private val binding: ItemListeningBarBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(item: BarItem, maxMillis: Long) {
                binding.barLabel.text = item.label
                binding.barValue.text = ListeningTimeFormatter.format(item.listenedMillis)
                binding.barProgress.progress = if (maxMillis <= 0L || item.listenedMillis <= 0L) 0 else ((item.listenedMillis * 100) / maxMillis).toInt().coerceAtLeast(4)
            }
        }
    }

    private class HistoryAdapter(
        private val onItemClick: (ListeningHistoryItem) -> Unit
    ) : ListAdapter<ListeningHistoryItem, HistoryAdapter.ViewHolder>(HISTORY_ITEM_DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemListeningHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(getItem(position), onItemClick)
        }

        class ViewHolder(private val binding: ItemListeningHistoryBinding) : RecyclerView.ViewHolder(binding.root) {
            private val timeFormatter = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())

            fun bind(item: ListeningHistoryItem, onItemClick: (ListeningHistoryItem) -> Unit) {
                binding.historyIcon.bindStoryCover(item.folderName ?: item.title)
                binding.historyTitle.text = item.title ?: itemView.context.getString(R.string.unknown_song)
                binding.historySubtitle.text = itemView.context.getString(
                    R.string.listening_history_item_subtitle,
                    timeFormatter.format(item.endedAt),
                    item.folderName ?: itemView.context.getString(R.string.home_folder_placeholder)
                )
                binding.historyTime.text = ListeningTimeFormatter.format(item.listenedMillis)
                if (TvMode.isTelevision(itemView.context)) {
                    binding.root.isClickable = false
                    binding.root.isFocusable = false
                    binding.root.setOnClickListener(null)
                } else {
                    binding.root.setOnClickListener { onItemClick(item) }
                }
            }
        }
    }

    companion object {
        private val BAR_ITEM_DIFF = object : DiffUtil.ItemCallback<BarItem>() {
            override fun areItemsTheSame(oldItem: BarItem, newItem: BarItem): Boolean = oldItem.label == newItem.label
            override fun areContentsTheSame(oldItem: BarItem, newItem: BarItem): Boolean = oldItem == newItem
        }

        private val HISTORY_ITEM_DIFF = object : DiffUtil.ItemCallback<ListeningHistoryItem>() {
            override fun areItemsTheSame(oldItem: ListeningHistoryItem, newItem: ListeningHistoryItem): Boolean =
                oldItem.sessionId == newItem.sessionId
            override fun areContentsTheSame(oldItem: ListeningHistoryItem, newItem: ListeningHistoryItem): Boolean =
                oldItem == newItem
        }
    }
}
