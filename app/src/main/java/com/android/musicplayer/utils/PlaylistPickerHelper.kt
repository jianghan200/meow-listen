package com.android.musicplayer.utils

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.PlaylistRepository
import kotlinx.coroutines.launch

object PlaylistPickerHelper {

    fun showPlaylistPicker(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        playlistRepository: PlaylistRepository,
        song: Song
    ) {
        lifecycleOwner.lifecycleScope.launch {
            try {
                val playlists = playlistRepository.getAllPlaylists()
                val names = playlists.map { it.name }.toTypedArray()
                val allOptions = names + context.getString(R.string.create_new_playlist)

                AlertDialog.Builder(context, R.style.AppTheme_Dialog)
                    .setTitle(context.getString(R.string.add_to_playlist))
                    .setItems(allOptions) { _, which ->
                        if (which < playlists.size) {
                            val selected = playlists[which]
                            lifecycleOwner.lifecycleScope.launch {
                                try {
                                    playlistRepository.addSongToPlaylist(selected.id, song.id)
                                    Toast.makeText(context, context.getString(R.string.song_added_to_playlist), Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            showCreatePlaylistAndAdd(context, lifecycleOwner, playlistRepository, song)
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCreatePlaylistAndAdd(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        playlistRepository: PlaylistRepository,
        song: Song
    ) {
        val input = EditText(context)
        input.hint = context.getString(R.string.playlist_name_hint)
        input.inputType = InputType.TYPE_CLASS_TEXT

        AlertDialog.Builder(context, R.style.AppTheme_Dialog)
            .setTitle(context.getString(R.string.create_new_playlist))
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    lifecycleOwner.lifecycleScope.launch {
                        try {
                            val playlistId = playlistRepository.createPlaylist(name)
                            playlistRepository.addSongToPlaylist(playlistId, song.id)
                            Toast.makeText(context, context.getString(R.string.song_added_to_playlist), Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    Toast.makeText(context, context.getString(R.string.playlist_name_hint), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun addSongsToPlaylistByGroup(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        playlistRepository: PlaylistRepository,
        songs: List<Song>,
        groupName: String
    ) {
        val sameNameOption = context.getString(R.string.add_to_same_name_playlist, groupName)
        val chooseOption = context.getString(R.string.choose_playlist)

        AlertDialog.Builder(context, R.style.AppTheme_Dialog)
            .setTitle(context.getString(R.string.add_all_to_playlist))
            .setItems(arrayOf(sameNameOption, chooseOption)) { _, which ->
                when (which) {
                    0 -> {
                        // Add to same-name playlist (create if not exists)
                        lifecycleOwner.lifecycleScope.launch {
                            try {
                                val playlistId = playlistRepository.getOrCreatePlaylist(groupName)
                                songs.forEach { song ->
                                    playlistRepository.addSongToPlaylist(playlistId, song.id)
                                }
                                Toast.makeText(context, context.getString(R.string.songs_added_to_playlist, songs.size), Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    1 -> {
                        // Choose from existing playlists
                        showPlaylistPickerForGroup(context, lifecycleOwner, playlistRepository, songs)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPlaylistPickerForGroup(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        playlistRepository: PlaylistRepository,
        songs: List<Song>
    ) {
        lifecycleOwner.lifecycleScope.launch {
            try {
                val playlists = playlistRepository.getAllPlaylists()
                val names = playlists.map { it.name }.toTypedArray()
                val allOptions = names + context.getString(R.string.create_new_playlist)

                AlertDialog.Builder(context, R.style.AppTheme_Dialog)
                    .setTitle(context.getString(R.string.choose_playlist))
                    .setItems(allOptions) { _, which ->
                        if (which < playlists.size) {
                            val selected = playlists[which]
                            lifecycleOwner.lifecycleScope.launch {
                                try {
                                    songs.forEach { song ->
                                        playlistRepository.addSongToPlaylist(selected.id, song.id)
                                    }
                                    Toast.makeText(context, context.getString(R.string.songs_added_to_playlist, songs.size), Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            showCreatePlaylistAndAddGroup(context, lifecycleOwner, playlistRepository, songs)
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCreatePlaylistAndAddGroup(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        playlistRepository: PlaylistRepository,
        songs: List<Song>
    ) {
        val input = EditText(context)
        input.hint = context.getString(R.string.playlist_name_hint)
        input.inputType = InputType.TYPE_CLASS_TEXT

        AlertDialog.Builder(context, R.style.AppTheme_Dialog)
            .setTitle(context.getString(R.string.create_new_playlist))
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    lifecycleOwner.lifecycleScope.launch {
                        try {
                            val playlistId = playlistRepository.createPlaylist(name)
                            songs.forEach { song ->
                                playlistRepository.addSongToPlaylist(playlistId, song.id)
                            }
                            Toast.makeText(context, context.getString(R.string.songs_added_to_playlist, songs.size), Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, e.message ?: "Error", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    Toast.makeText(context, context.getString(R.string.playlist_name_hint), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
