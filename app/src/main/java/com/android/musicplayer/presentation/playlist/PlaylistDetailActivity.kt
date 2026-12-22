package com.android.musicplayer.presentation.playlist

import android.content.Intent
import com.android.musicplayer.presentation.bindCollection
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.android.musicplayer.presentation.bindCover
import coil.load
import com.android.musicplayer.R
import com.android.musicplayer.utils.displayArtist
import com.android.musicplayer.data.model.Playlist
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityPlaylistBinding
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.io.File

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

        val openedPlaylist = playlist
        if (openedPlaylist == null) {
            finish()
            return
        }
        supportActionBar?.title = openedPlaylist.name

        adapter = PlaylistAdapter(this).apply {
            onSongLongClick = { song -> showSongActions(song) }
            moreButtonClickListener = { song -> showSongActions(song) }
        }
        binding.contentMain.playlistRecyclerView.adapter = adapter
        binding.contentMain.playlistEmpty.apply {
            emptyStateTitle.setText(R.string.playlist_empty_title)
            emptyStateDesc.setText(R.string.playlist_empty_message)
        }
        loadPlaylistSongs(openedPlaylist.id)

        binding.fab.setOnClickListener {
            // Show dialog to add songs to playlist
            showAddSongsDialog()
        }
    }

    private fun loadPlaylistSongs(playlistId: Long) {
        lifecycleScope.launch {
            val songs = playlistRepository.getSongsForPlaylist(playlistId)
            adapter?.songs = songs
            binding.contentMain.collection.bindCollection(songs.orEmpty(), ::playSong)
            binding.contentMain.playlistEmpty.root.visibility = if (songs.isNullOrEmpty()) android.view.View.VISIBLE else android.view.View.GONE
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
                android.widget.Toast.makeText(
                    this@PlaylistDetailActivity,
                    com.android.musicplayer.R.string.playlist_no_addable_songs,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            
            // Show dialog with song list
            val dialogView = layoutInflater.inflate(com.android.musicplayer.R.layout.dialog_search, null)
            val searchEditText = dialogView.findViewById<android.widget.EditText>(com.android.musicplayer.R.id.search_edit_text)
            val resultsRecyclerView = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(com.android.musicplayer.R.id.search_results_recycler_view)
            val closeButton = dialogView.findViewById<android.widget.ImageButton>(com.android.musicplayer.R.id.search_close_button)
            dialogView.findViewById<android.widget.TextView>(com.android.musicplayer.R.id.search_dialog_title)
                .text = getString(com.android.musicplayer.R.string.playlist_add_songs_title)
            dialogView.findViewById<android.widget.TextView>(com.android.musicplayer.R.id.search_dialog_subtitle)
                .text = getString(com.android.musicplayer.R.string.playlist_add_songs_subtitle)
            
            val dialog = androidx.appcompat.app.AlertDialog.Builder(this@PlaylistDetailActivity)
                .setView(dialogView)
                .create()

            val searchAdapter = AddSongAdapter { song ->
                dialog.dismiss()
                // Add song to playlist
                playlist?.let { playlist ->
                    lifecycleScope.launch {
                        playlistRepository.addSongToPlaylist(playlist.id, song.id)
                        loadPlaylistSongs(playlist.id)
                        android.widget.Toast.makeText(
                            this@PlaylistDetailActivity,
                            com.android.musicplayer.R.string.playlist_song_added,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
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
            
            closeButton.setOnClickListener {
                dialog.dismiss()
            }

            dialog.show()
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            if (resources.getBoolean(com.android.musicplayer.R.bool.is_tablet)) {
                val maxWidth = resources.getDimensionPixelSize(com.android.musicplayer.R.dimen.search_dialog_max_width)
                val screenWidth = resources.displayMetrics.widthPixels
                dialog.window?.setLayout(
                    minOf(screenWidth, maxWidth),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT
                )
            }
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
            (binding.root.layoutParams as androidx.recyclerview.widget.RecyclerView.LayoutParams).setMargins(0, 0, 0, 0)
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
                binding.musicItemArtistTextView.text = song.artist.displayArtist(binding.root.context)
                
                val cover = binding.musicItemAvatarImageView.bindCover(song.title)
                song.albumArt?.let { path ->
                    binding.musicItemAvatarImageView.load(File(path)) {
                        placeholder(cover)
                        error(cover)
                    }
                }
                binding.songMore.apply {
                    setImageResource(R.drawable.ic_add_white_vector)
                    contentDescription = context.getString(R.string.playlist_add_songs_title)
                    setOnClickListener { onSongClick(song) }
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

    private fun showSongActions(song: Song) {
        val actions = arrayOf(
            getString(R.string.playlist_remove_song),
            getString(R.string.playlist_view_song_info)
        )
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.playlist_song_actions)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> confirmRemoveSong(song)
                    1 -> showSongInfo(song)
                }
            }
            .show()
    }

    private fun confirmRemoveSong(song: Song) {
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.playlist_remove_song)
            .setMessage(getString(R.string.playlist_remove_song_message, song.title.orEmpty()))
            .setPositiveButton(R.string.dialog_confirm) { _, _ -> removeSongWithUndo(song) }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showSongInfo(song: Song) {
        val unknown = getString(R.string.song_info_unknown)
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.song_detail)
            .setMessage(
                getString(
                    R.string.song_info_message,
                    song.title ?: unknown,
                    song.artist ?: unknown,
                    song.album ?: unknown,
                    File(song.path).name
                )
            )
            .setPositiveButton(R.string.dialog_confirm, null)
            .show()
    }

    private fun removeSongWithUndo(song: Song) {
        val currentPlaylist = playlist ?: return
        val removedIndex = adapter?.songs?.indexOfFirst { it.id == song.id } ?: -1
        lifecycleScope.launch {
            playlistRepository.removeSongFromPlaylist(currentPlaylist.id, song.id)
            loadPlaylistSongs(currentPlaylist.id)
            Snackbar.make(binding.root, R.string.playlist_song_removed, Snackbar.LENGTH_LONG)
                .setAction(R.string.action_undo) {
                    restoreSong(currentPlaylist.id, song, removedIndex)
                }
                .show()
        }
    }

    private fun restoreSong(playlistId: Long, song: Song, removedIndex: Int) {
        lifecycleScope.launch {
            playlistRepository.addSongToPlaylist(playlistId, song.id, removedIndex.coerceAtLeast(0))
            loadPlaylistSongs(playlistId)
            Snackbar.make(binding.root, R.string.playlist_song_restored, Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun removeSongItem(song: Song) {
        confirmRemoveSong(song)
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
