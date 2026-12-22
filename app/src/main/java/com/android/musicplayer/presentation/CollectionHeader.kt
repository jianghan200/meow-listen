package com.android.musicplayer.presentation

import androidx.core.view.isVisible
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ViewCollectionBinding

fun ViewCollectionBinding.bindCollection(
    songs: List<Song>,
    play: (Song, ArrayList<Song>) -> Unit,
    artworkKey: String = songs.firstOrNull()?.album.orEmpty()
) {
    root.isVisible = songs.isNotEmpty()
    root.bindFolderIllustration(artworkKey)
    count.text = root.context.getString(R.string.songs_count, songs.size)
    playAll.setOnClickListener {
        songs.firstOrNull()?.let { first -> play(first, ArrayList(songs)) }
    }
}
