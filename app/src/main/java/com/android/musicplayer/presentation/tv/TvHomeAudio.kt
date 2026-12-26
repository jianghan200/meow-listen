package com.android.musicplayer.presentation.tv

import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.TextView
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.presentation.songplayer.PlaybackQueueStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder

private val fileSeparator = Regex("_+")

// Presentation only. Keep the original titles, paths and media IDs for playback and history.
internal fun tvTrackTitle(title: CharSequence?, fallback: String): String =
    title?.toString()?.replace(fileSeparator, " ")?.trim()?.takeIf(String::isNotEmpty) ?: fallback

internal fun tvArtist(artist: CharSequence?, unknown: String): String? =
    artist?.toString()?.trim()?.takeUnless {
        it.isEmpty() || it == unknown || it.equals("Unknown Artist", true) ||
            it.equals("<unknown>", true) || it.equals("unknown", true)
    }

/** ListView recycles rows even for a large USB folder. Only format titles as they appear. */
internal fun TvHomeActivity.showTvQueue(
    queue: PlaybackQueueStore.Snapshot,
    currentId: String?,
    onPick: (Int) -> Unit
) {
    val songs = queue.songs
    val current = songs.indexOfFirst { it.id == currentId }
    val unknown = getString(R.string.unknown_song)
    var highlighted = current.coerceAtLeast(0)
    val rows = object : ArrayAdapter<Song>(this, R.layout.item_tv_queue, songs) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? TextView ?: layoutInflater.inflate(
                R.layout.item_tv_queue, parent, false
            ) as TextView
            row.isActivated = position == highlighted
            row.text = getString(
                R.string.tv_queue_track, position + 1, tvTrackTitle(songs[position].title, unknown)
            )
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(
                0, 0, if (position == current) R.drawable.ic_tv_headphones_24 else 0, 0
            )
            return row
        }
    }
    val heading = layoutInflater.inflate(R.layout.view_tv_queue_heading, null) as TextView
    heading.text = getString(R.string.tv_queue_title, songs.size)
    val dialog = MaterialAlertDialogBuilder(this, R.style.AppTheme_Dialog)
        .setCustomTitle(heading)
        .setAdapter(rows) { _, position ->
            if (PlaybackQueueStore.current() === queue) onPick(position)
        }
        .show()
    val metrics = resources.displayMetrics
    val width = minOf((620 * metrics.density).toInt(), (metrics.widthPixels * 0.85f).toInt())
    dialog.window?.apply {
        setBackgroundDrawableResource(R.drawable.bg_tv_dialog_card)
        setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.listView.apply {
        val inset = (12 * metrics.density).toInt()
        setPadding(inset, 0, inset, inset)
        setSelector(android.R.color.transparent)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>) = Unit

            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                getChildAt(highlighted - firstVisiblePosition)?.isActivated = false
                highlighted = position
                view?.isActivated = true
            }
        }
        post {
            if (dialog.isShowing) {
                requestFocusFromTouch()
                setSelection(current.coerceAtLeast(0))
            }
        }
    }
}
