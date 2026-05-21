package com.android.musicplayer.presentation.playlist

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import coil.load
import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityPlaylistBinding
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class PlaylistDetailActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityPlaylistBinding
    private var adapter: PlaylistAdapter? = null
    private val playlistRepository: PlaylistRepository by inject()
    private var playlist: Playlist? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        // Enable back button
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        // Get playlist from intent
        playlist = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PLAYLIST, Playlist::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_PLAYLIST)
        }

        playlist?.let {
            supportActionBar?.title = it.name
            loadPlaylistSongs(it.id)
        } ?: run {
            finish()
            return
        }

        adapter = PlaylistAdapter(this)
        binding.contentMain.playlistRecyclerView.adapter = adapter

        binding.fab.setOnClickListener {
            // Show dialog to add songs to playlist
            showAddSongsDialog()
        }
    }

    private fun loadPlaylistSongs(playlistId: Long) {
        lifecycleScope.launch {
            val songs = playlistRepository.getSongsForPlaylist(playlistId)
            adapter?.songs = songs
        }
    }

    private fun showAddSongsDialog() {
        lifecycleScope.launch {
            // Get all songs from repository
            val allSongs = playlistRepository.getSongs()
            // Get current playlist songs
            val playlistSongs = playlist?.let { playlistRepository.getSongsForPlaylist(it.id) } ?: emptyList()
            val playlistSongIds = playlistSongs.map { it.id }.toSet()
            // Filter out songs already in playlist
            val availableSongs = allSongs.filter { it.id !in playlistSongIds }
            
            if (availableSongs.isEmpty()) {
                android.widget.Toast.makeText(this@PlaylistDetailActivity, "没有可添加的歌曲", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            
            // Show dialog with song list
            val dialogView = layoutInflater.inflate(com.android.musicplayer.R.layout.dialog_search, null)
            val searchEditText = dialogView.findViewById<android.widget.EditText>(com.android.musicplayer.R.id.search_edit_text)
            val resultsRecyclerView = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(com.android.musicplayer.R.id.search_results_recycler_view)
            val closeButton = dialogView.findViewById<android.widget.ImageButton>(com.android.musicplayer.R.id.search_close_button)
            dialogView.findViewById<android.widget.TextView>(com.android.musicplayer.R.id.search_dialog_title).text = "添加歌曲"
            dialogView.findViewById<android.widget.TextView>(com.android.musicplayer.R.id.search_dialog_subtitle).text = "选一首加入播放列表"
            
            val searchAdapter = AddSongAdapter { song ->
                // Add song to playlist
                playlist?.let { playlist ->
                    lifecycleScope.launch {
                        playlistRepository.addSongToPlaylist(playlist.id, song.id)
                        loadPlaylistSongs(playlist.id)
                        android.widget.Toast.makeText(this@PlaylistDetailActivity, "已添加歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            
            resultsRecyclerView.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@PlaylistDetailActivity)
            resultsRecyclerView.adapter = searchAdapter
            searchAdapter.songs = availableSongs
            
            // Perform search as user types
            searchEditText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    val query = s?.toString()?.trim()?.lowercase() ?: ""
                    if (query.isEmpty()) {
                        searchAdapter.songs = availableSongs
                    } else {
                        val filtered = availableSongs.filter { song ->
                            (song.title?.lowercase()?.contains(query) == true) ||
                            (song.artist?.lowercase()?.contains(query) == true) ||
                            (song.album?.lowercase()?.contains(query) == true)
                        }
                        searchAdapter.songs = filtered
                    }
                }
            })
            
            val dialog = androidx.appcompat.app.AlertDialog.Builder(this@PlaylistDetailActivity)
                .setView(dialogView)
                .create()

            closeButton.setOnClickListener {
                dialog.dismiss()
            }

            dialog.show()
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            searchEditText.requestFocus()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }
    
    private class AddSongAdapter(
        private val onSongClick: (Song) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<AddSongAdapter.SongViewHolder>() {
        
        var songs: List<Song> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }
        
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): SongViewHolder {
            val binding = com.android.musicplayer.databinding.HolderSongBinding.inflate(
                android.view.LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SongViewHolder(binding)
        }
        
        override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
            holder.bind(songs[position])
        }
        
        override fun getItemCount(): Int = songs.size
        
        inner class SongViewHolder(private val binding: com.android.musicplayer.databinding.HolderSongBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {
            
            fun bind(song: Song) {
                binding.musicItemNameTextView.text = song.title ?: ""
                binding.musicItemArtistTextView.text = song.artist ?: ""
                
                song.albumArt?.let { nonNullImage ->
                    binding.musicItemAvatarImageView.load(java.io.File(nonNullImage)) {
                        placeholder(com.android.musicplayer.R.drawable.placeholder)
                        error(com.android.musicplayer.R.drawable.placeholder)
                    }
                } ?: run {
                    binding.musicItemAvatarImageView.setImageResource(
                        com.android.musicplayer.R.drawable.placeholder
                    )
                }
                
                binding.root.setOnClickListener {
                    onSongClick(song)
                }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    override fun onBackPressed() {
        supportFinishAfterTransition()
    }

    override fun playSong(song: Song, songs: ArrayList<Song>) {
        SongPlayerActivity.start(
            this,
            song,
            songs,
            SongPlayerActivity.QUEUE_SOURCE_PLAYLIST,
            playlist?.name
        )
    }

    override fun removeSongItem(song: Song) {
        playlist?.let { playlist ->
            lifecycleScope.launch {
                playlistRepository.removeSongFromPlaylist(playlist.id, song.id)
                loadPlaylistSongs(playlist.id)
            }
        }
    }

    companion object {
        const val EXTRA_PLAYLIST = "extra_playlist"

        fun start(context: android.content.Context, playlist: Playlist) {
            val intent = Intent(context, PlaylistDetailActivity::class.java)
            intent.putExtra(EXTRA_PLAYLIST, playlist)
            context.startActivity(intent)
        }
    }
}
