package com.android.musicplayer.presentation.playlist

import android.Manifest
import android.content.Intent
import com.android.musicplayer.presentation.bindCollection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.NonNull
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Observer
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ActivityPlaylistBinding
import com.android.musicplayer.presentation.songplayer.SongPlayerActivity
import com.android.musicplayer.utils.StatusBarUtils
import com.android.player.BaseSongPlayerActivity
import com.google.android.material.snackbar.Snackbar
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

class PlaylistActivity : BaseSongPlayerActivity(), OnPlaylistAdapterListener {

    private lateinit var binding: ActivityPlaylistBinding
    private var adapter: PlaylistAdapter? = null
    private val viewModel: PlaylistViewModel by viewModel()
    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.data?.let { addSong(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        StatusBarUtils.setupStatusBar(this, binding.appBar)

        if (resources.getBoolean(R.bool.is_tablet)) {
            val contentMax = resources.getDimensionPixelSize(R.dimen.content_max_width)
            val sideMargin = ((resources.displayMetrics.widthPixels - contentMax) / 2).coerceAtLeast(0)
            (binding.fab.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams).apply {
                marginEnd = sideMargin + resources.getDimensionPixelSize(R.dimen.fab_margin)
                binding.fab.layoutParams = this
            }
        }

        adapter = PlaylistAdapter(this).apply {
            onSongLongClick = { song -> removeSongItem(song) }
            moreButtonClickListener = { song -> removeSongItem(song) }
        }
        binding.contentMain.playlistRecyclerView.adapter = adapter
        binding.contentMain.playlistEmpty.apply {
            emptyStateTitle.setText(R.string.playlist_empty_title)
            emptyStateDesc.setText(R.string.playlist_empty_message)
        }

        binding.fab.setOnClickListener { view ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (isStoragePermissionGranted()) {
                    openMusicList()
                } else {
                    requestStoragePermission()
                }
            } else {
                openMusicList()
            }
        }

        viewModel.playlistData.observe(this, {
            adapter?.songs = it
            binding.contentMain.collection.bindCollection(it.orEmpty(), ::playSong)
            binding.contentMain.playlistEmpty.root.visibility = if (it.isNullOrEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        })
    }

    override fun onStart() {
        super.onStart()
        viewModel.getSongsFromDb()
    }

    override fun onBackPressed() {
        supportFinishAfterTransition()
    }

    // Activity Result API handles the result; no override needed

    @Suppress("DEPRECATION")
    private fun addSong(musicData: Uri) {
        val cursor = contentResolver?.query(
            musicData,
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION
            ), null, null, null
        )
        while (cursor?.moveToNext() == true) {
            val id = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media._ID))
            val path = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media.DATA))
            val title = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media.TITLE))
            val artist = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST))
            val albumId = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID))
            val duration = cursor.getString(cursor.getColumnIndex(MediaStore.Audio.Media.DURATION))

            val cursorAlbums = contentResolver?.query(
                MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Albums._ID, MediaStore.Audio.Albums.ALBUM_ART),
                MediaStore.Audio.Albums._ID + "=?",
                arrayOf<String>(albumId),
                null
            )
            var albumArt: String? = null
            if (cursorAlbums?.moveToFirst() == true) {
                albumArt =
                    cursorAlbums.getString(cursorAlbums.getColumnIndex(MediaStore.Audio.Albums.ALBUM_ART))
            }

            val song = Song(
                id,
                title.toString(),
                artist,
                path,
                albumArt,
            )
            viewModel.saveSongData(song)
        }
        cursor?.close()
    }

    private fun isStoragePermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ (API 33+) uses READ_MEDIA_AUDIO
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            // Android 12 and below use READ_EXTERNAL_STORAGE
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ (API 33+)
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            // Android 12 and below
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissions(
            arrayOf(permission),
            REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE
        )
    }

    private fun showRemoveSongItemConfirmDialog(song: Song) {
        // setup the alert builder
        AlertDialog.Builder(this, R.style.AppTheme_Dialog)
            .setTitle(R.string.song_delete_confirm_title)
            .setMessage(getString(R.string.song_delete_confirm_message, song.title.orEmpty()))
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                removeMusicFromList(song)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    override fun removeSongItem(song: Song) {
        showRemoveSongItemConfirmDialog(song)
    }

    private fun removeMusicFromList(song: Song) {
        songPlayerViewModel.stop()
        viewModel.removeItemFromList(song)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        @NonNull permissions: Array<String>,
        @NonNull grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    // Permission Granted
                    openMusicList()
                } else {
                    // Permission Denied
                    Snackbar.make(
                        binding.contentMain.playlistRecyclerView,
                        getString(R.string.you_denied_permission),
                        Snackbar.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun openMusicList() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        pickAudioLauncher.launch(intent)
    }

    override fun playSong(song: Song, songs: ArrayList<Song>) {
        SongPlayerActivity.start(
            this,
            song,
            songs,
            SongPlayerActivity.QUEUE_SOURCE_PLAYLIST,
            getString(R.string.tab_playlists)
        )
    }

    companion object {
        const val REQUEST_PERMISSION_READ_EXTERNAL_STORAGE_CODE = 7031
        const val PICK_AUDIO_KEY = 2017
    }
}
