package com.android.musicplayer.presentation.stats

import com.android.musicplayer.presentation.bindStoryCover
import android.content.Context
import android.content.Intent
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
import com.android.musicplayer.data.source.local.dao.SongListeningStat
import com.android.musicplayer.databinding.ActivityFolderListeningStatsBinding
import com.android.musicplayer.databinding.ItemSongListeningStatBinding
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import com.android.musicplayer.utils.ListeningTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class FolderListeningStatsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFolderListeningStatsBinding
    private val repository: ListeningStatsRepository by inject()
    private val adapter = SongStatsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderListeningStatsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupStatusBar()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        val folderPath = intent.getStringExtra(EXTRA_FOLDER_PATH)
        val folderName = intent.getStringExtra(EXTRA_FOLDER_NAME) ?: getString(R.string.home_folder_placeholder)
        if (folderPath.isNullOrEmpty()) {
            finish()
            return
        }

        binding.folderStatTitle.text = folderName
        binding.folderSongStatsRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.folderSongStatsRecyclerView.adapter = adapter
        loadStats(folderPath)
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

    private fun loadStats(folderPath: String) {
        lifecycleScope.launch {
            val stats = withContext(Dispatchers.IO) { repository.getSongStatsForFolder(folderPath) }
            val totalMillis = stats.sumOf { it.listenedMillis }
            val playCount = stats.sumOf { it.playCount }
            binding.folderStatSummary.text = getString(
                R.string.folder_listening_summary,
                stats.size,
                ListeningTimeFormatter.format(totalMillis),
                playCount
            )
            adapter.items = stats
            binding.folderStatEmptyText.visibility = if (stats.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    companion object {
        private const val EXTRA_FOLDER_PATH = "extra_folder_path"
        private const val EXTRA_FOLDER_NAME = "extra_folder_name"

        fun start(context: Context, folderPath: String, folderName: String?) {
            context.startActivity(Intent(context, FolderListeningStatsActivity::class.java).apply {
                putExtra(EXTRA_FOLDER_PATH, folderPath)
                putExtra(EXTRA_FOLDER_NAME, folderName)
            })
        }
    }

    private class SongStatsAdapter : RecyclerView.Adapter<SongStatsAdapter.ViewHolder>() {
        var items: List<SongListeningStat> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemSongListeningStatBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(private val binding: ItemSongListeningStatBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(item: SongListeningStat) {
                binding.songStatIcon.bindStoryCover(item.folderName ?: item.title)
                binding.songStatTitle.text = item.title ?: itemView.context.getString(R.string.unknown_song)
                binding.songStatSubtitle.text = itemView.context.getString(R.string.folder_listening_song_count, item.playCount)
                binding.songStatTime.text = ListeningTimeFormatter.format(item.listenedMillis)
            }
        }
    }
}
