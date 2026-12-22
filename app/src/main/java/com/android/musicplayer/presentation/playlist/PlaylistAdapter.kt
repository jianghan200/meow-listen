package com.android.musicplayer.presentation.playlist

import com.android.musicplayer.presentation.bindStoryCover
import android.content.ContentResolver
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.databinding.HolderSongBinding
import com.android.musicplayer.presentation.playlist.PlaylistAdapter.SongViewHolder
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.musicplayer.utils.displayArtist
import java.io.File
import kotlin.properties.Delegates

/**
 * This class is responsible for converting each data entry [Song]
 * into [SongViewHolder] that can then be added to the AdapterView.
 *
 * Created by ZARA.
 */
internal class PlaylistAdapter(val mListener: OnPlaylistAdapterListener) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var songs: List<Song> by Delegates.observable(emptyList()) { _, _, _ ->
        notifyDataSetChanged()
    }

    var onSongLongClick: ((Song) -> Unit)? = null
    var moreButtonClickListener: ((Song) -> Unit)? = null

    /*
     * This method is called right when adapter is created &
     * is used to initialize ViewHolders
     * */
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val binding = HolderSongBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SongViewHolder(binding)
    }

    /* It is called for each ViewHolder to bind it to the adapter &
     * This is where we pass data to ViewHolder
     * */
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        (holder as SongViewHolder).onBind(getItem(position))
    }

    private fun getItem(position: Int): Song {
        return songs[position]
    }

    /*
     * This method returns the size of collection that contains the items we want to display
     * */
    override fun getItemCount(): Int {
        return songs.size
    }

    inner class SongViewHolder(private val binding: HolderSongBinding) : RecyclerView.ViewHolder(binding.root) {

        private var currentId: String? = null

        fun onBind(song: Song) {
            currentId = song.id
            binding.musicItemArtistTextView.text = song.artist.displayArtist(binding.root.context)
            binding.musicItemNameTextView.text = song.title ?: ""

            // 先显示占位符
            val cover = binding.musicItemAvatarImageView.bindStoryCover(song)

            // 如果有已存在的封面，直接显示
            if (!song.albumArt.isNullOrEmpty()) {
                val nonNullAlbumArt: String = song.albumArt ?: ""
                binding.musicItemAvatarImageView.load(File(nonNullAlbumArt)) {
                    crossfade(true)
                    placeholder(cover)
                    error(cover)
                    CachePolicy.ENABLED
                }
            } else {
                // 异步加载专辑封面（只加载可见项）
                val contentResolver: ContentResolver? = binding.root.context.contentResolver
                AlbumArtLoader.loadAlbumArtAsync(song, contentResolver) { loadedSong, albumArtPath ->
                    // 确保还是当前绑定的歌曲（防止 RecyclerView 复用导致的问题）
                    if (loadedSong.id == currentId && !albumArtPath.isNullOrEmpty()) {
                        binding.musicItemAvatarImageView.load(File(albumArtPath)) {
                            crossfade(true)
                            placeholder(cover)
                            error(cover)
                            CachePolicy.ENABLED
                        }
                    }
                }
            }

            binding.root.setOnLongClickListener {
                val longClick = onSongLongClick
                longClick?.invoke(song)
                longClick != null
            }

            binding.root.setOnClickListener {
                mListener.playSong(song, ArrayList(songs))
            }

            binding.songMore.setOnClickListener {
                moreButtonClickListener?.invoke(song)
            }
        }
    }
}
