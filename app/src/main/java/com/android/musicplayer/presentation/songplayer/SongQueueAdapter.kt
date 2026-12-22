package com.android.musicplayer.presentation.songplayer

import java.io.File
import coil.load
import com.android.musicplayer.presentation.bindStoryCover
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.android.musicplayer.R
import com.android.musicplayer.utils.displayArtist
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.ItemSongQueueBinding
import java.util.Locale

class SongQueueAdapter(
    private val onSongClick: (Song) -> Unit
) : RecyclerView.Adapter<SongQueueAdapter.QueueViewHolder>() {

    private var songs: List<Song> = emptyList()
    private var currentSongId: String? = null
    private var currentSongIndex: Int = -1

    fun submitSongs(newSongs: List<Song>) {
        songs = newSongs
        currentSongIndex = songs.indexOfFirst { it.id == currentSongId }
        notifyDataSetChanged()
    }

    fun setCurrentSong(songId: String?) {
        val previousIndex = currentSongIndex
        currentSongId = songId
        currentSongIndex = songs.indexOfFirst { it.id == currentSongId }

        if (previousIndex != -1 && previousIndex < songs.size) {
            notifyItemChanged(previousIndex)
        }
        if (currentSongIndex != -1 && currentSongIndex < songs.size) {
            notifyItemChanged(currentSongIndex)
        }
    }

    fun getCurrentIndex(): Int = currentSongIndex

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QueueViewHolder {
        val binding = ItemSongQueueBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return QueueViewHolder(binding)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int) {
        holder.bind(songs[position], position, currentSongIndex)
    }

    override fun getItemCount(): Int = songs.size

    inner class QueueViewHolder(
        private val binding: ItemSongQueueBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(song: Song, position: Int, currentIndex: Int) {
            val context = binding.root.context
            val isCurrent = currentIndex != -1 && position == currentIndex
            val isPlayed = currentIndex != -1 && position < currentIndex

            val titleColorRes = when {
                isCurrent -> R.color.colorTextAccent
                isPlayed -> R.color.song_player_queue_item_past_text
                else -> R.color.colorTextPrimary
            }

            val subtitleColorRes = if (isPlayed) {
                R.color.song_player_queue_item_past_text
            } else {
                R.color.colorTextSecondary
            }

            val indexColorRes = if (isPlayed) {
                R.color.song_player_queue_item_past_text
            } else {
                R.color.colorTextSecondary
            }

            val art = binding.songQueueItemArt
            val fallback = art.bindStoryCover(listOfNotNull(song.album, song.artist, song.title).joinToString(" "))
            val localArt = song.albumArt?.takeIf(String::isNotBlank)?.let(::File)
            // A null model also cancels outstanding work for a recycled ImageView.
            art.load(localArt) {
                placeholder(fallback)
                fallback(fallback)
                error(fallback)
            }

            binding.songQueueItemTitleTextView.text =
                song.title ?: context.getString(R.string.unknown_song)

            val subtitleParts = listOfNotNull(song.artist, song.album).filter { it.isNotBlank() }.distinct()
            binding.songQueueItemSubtitleTextView.text = if (subtitleParts.isNotEmpty()) {
                subtitleParts.joinToString(" • ")
            } else {
                song.artist.displayArtist(context)
            }

            binding.songQueueItemIndexTextView.text =
                String.format(Locale.getDefault(), "%02d", position + 1)
            binding.songQueueItemTitleTextView.setTextColor(
                ContextCompat.getColor(context, titleColorRes)
            )
            binding.songQueueItemSubtitleTextView.setTextColor(
                ContextCompat.getColor(context, subtitleColorRes)
            )
            binding.songQueueItemIndexTextView.setTextColor(
                ContextCompat.getColor(context, indexColorRes)
            )
            binding.songQueueItemCurrentIndicator.alpha = if (isCurrent) 1f else 0f

            binding.root.isSelected = isCurrent

            binding.root.setOnClickListener {
                onSongClick(song)
            }
        }
    }
}

