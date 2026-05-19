package com.android.musicplayer.presentation.stats

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.data.source.local.dao.DailyListeningStat
import com.android.musicplayer.data.source.local.dao.HourlyListeningStat
import com.android.musicplayer.data.source.local.dao.ListeningHistoryItem
import com.android.musicplayer.databinding.ActivityListeningHistoryBinding
import com.android.musicplayer.databinding.ItemListeningBarBinding
import com.android.musicplayer.databinding.ItemListeningHistoryBinding
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.utils.ListeningTimeFormatter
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
    private val historyAdapter = HistoryAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListeningHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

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
            hourlyAdapter.items = buildHourlyItems(hourly)
            weekAdapter.items = buildDailyItems(week, weekStart, 7, "MM/dd")
            monthAdapter.items = buildDailyItems(month, monthStart, 30, "MM/dd")
            historyAdapter.items = history
            binding.historyEmptyText.visibility = if (history.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        }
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

    private class BarAdapter : RecyclerView.Adapter<BarAdapter.ViewHolder>() {
        var items: List<BarItem> = emptyList()
            set(value) {
                field = value
                maxMillis = value.maxOfOrNull { it.listenedMillis } ?: 0L
                notifyDataSetChanged()
            }

        private var maxMillis: Long = 0L

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemListeningBarBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position], maxMillis)
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(private val binding: ItemListeningBarBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(item: BarItem, maxMillis: Long) {
                binding.barLabel.text = item.label
                binding.barValue.text = ListeningTimeFormatter.format(item.listenedMillis)
                binding.barProgress.progress = if (maxMillis <= 0L) 0 else ((item.listenedMillis * 100) / maxMillis).toInt().coerceAtLeast(4)
            }
        }
    }

    private class HistoryAdapter : RecyclerView.Adapter<HistoryAdapter.ViewHolder>() {
        var items: List<ListeningHistoryItem> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemListeningHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(private val binding: ItemListeningHistoryBinding) : RecyclerView.ViewHolder(binding.root) {
            private val timeFormatter = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())

            fun bind(item: ListeningHistoryItem) {
                binding.historyTitle.text = item.title ?: itemView.context.getString(R.string.unknown_song)
                binding.historySubtitle.text = itemView.context.getString(
                    R.string.listening_history_item_subtitle,
                    timeFormatter.format(item.endedAt),
                    item.folderName ?: itemView.context.getString(R.string.home_folder_placeholder)
                )
                binding.historyTime.text = ListeningTimeFormatter.format(item.listenedMillis)
            }
        }
    }
}
