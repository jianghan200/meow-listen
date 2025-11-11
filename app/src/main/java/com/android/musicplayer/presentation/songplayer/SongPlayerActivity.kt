package com.android.musicplayer.presentation.songplayer

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.SeekBar
import androidx.lifecycle.Observer
import coil.load
import coil.request.CachePolicy
import com.android.musicplayer.R
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.model.Song.Companion.createMediaItem
import com.android.musicplayer.databinding.ActivitySongPlayerBinding
import com.android.musicplayer.utils.AlbumArtLoader
import com.android.player.BaseSongPlayerActivity
import com.android.player.util.OnSwipeTouchListener
import com.google.android.exoplayer2.MediaItem
import com.google.gson.Gson
import java.io.File

class SongPlayerActivity : BaseSongPlayerActivity() {

    private lateinit var binding: ActivitySongPlayerBinding
    private var mSong: Song? = null
    private var mSongList: MutableList<Song>? = null

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.extras?.apply {
            if (containsKey(PLAY_LIST_KEY)) {
                mSongList = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    getParcelableArrayList(PLAY_LIST_KEY, Song::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    getParcelableArrayList(PLAY_LIST_KEY)
                }
            }

            if (containsKey(Song::class.java.name)) {
                mSong = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    getParcelable(Song::class.java.name, Song::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    getParcelable<Song>(Song::class.java.name)
                }
                setData(mSong)
            }

            if (containsKey(MEDIA_ITEM_KEY)) {
                mSong = Gson().fromJson (getString(MEDIA_ITEM_KEY), Song::class.java)
               setData(mSong)
            }
        }
    }

    fun setData(song : Song?){
        song?.let {song->
            // Check if this song is already playing
            val currentMediaItem = songPlayerViewModel.mediaItemData.value
            val isSameSong = currentMediaItem?.mediaId == song.id
            
            // Only play if it's a different song
            // If it's the same song, the service is already playing it, so we don't need to restart
            if (!isSameSong) {
                val mediaItems = ArrayList<MediaItem>()
                mSongList?.forEach {
                    mediaItems.add(it.createMediaItem())
                }
                play(mediaItems, song.createMediaItem())
            }
            // If it's the same song, do nothing - the service is already playing it
            // and the UI will be updated via the ViewModel observers
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySongPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onNewIntent(intent)
        
        // Ensure service is bound so we can receive player state updates
        // This is important even if the song is already playing
        // If service is not already bound, bind it now
        bindPlayerService()

        with(songPlayerViewModel) {
            songDurationData.observe(this@SongPlayerActivity, Observer {
                binding.songPlayerProgressSeekBar.max = it
            })

            songDurationTextData.observe(this@SongPlayerActivity,{
                binding.songPlayerTotalTimeTextView.text = it
            })

            songPositionTextData.observe(this@SongPlayerActivity,
                { t -> binding.songPlayerPassedTimeTextView.text = t })

            songPositionData.observe(this@SongPlayerActivity, {
                binding.songPlayerProgressSeekBar.progress = it.toInt()
            })

            isRepeatData.observe(this@SongPlayerActivity, {
                binding.songPlayerRepeatImageView.setImageResource(
                    if (it) R.drawable.ic_repeat_one_color_primary_vector
                    else R.drawable.ic_repeat_one_black_vector
                )
            })

            isShuffleData.observe(this@SongPlayerActivity, {
                binding.songPlayerShuffleImageView.setImageResource(
                    if (it) R.drawable.ic_shuffle_color_primary_vector
                    else R.drawable.ic_shuffle_black_vector
                )
            })

            isPlayingData.observe(this@SongPlayerActivity, {
                binding.songPlayerToggleImageView.setImageResource(if (it) R.drawable.ic_pause_vector else R.drawable.ic_play_vector)
            })

            mediaItemData.observe(this@SongPlayerActivity, {
                loadInitialData(Song(it))
            })
        }

        binding.songPlayerContainer.setOnTouchListener(object :
            OnSwipeTouchListener(this@SongPlayerActivity) {
            override fun onSwipeRight() {
                if (mSongList?.size ?: 0 > 1) previous()
            }

            override fun onSwipeLeft() {
                if (mSongList?.size ?: 0 > 1) next()
            }
        })

        binding.songPlayerProgressSeekBar.setOnSeekBarChangeListener(object :
            SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(p0: SeekBar?, p1: Int, p2: Boolean) {
                if (p2) seekTo(p1.toLong())
            }

            override fun onStartTrackingTouch(p0: SeekBar?) {
                //Nothing to do here
            }

            override fun onStopTrackingTouch(p0: SeekBar?) {
                //Nothing to do here
            }

        })

        binding.songPlayerSkipNextImageView.setOnClickListener {
            next()
        }

        binding.songPlayerSkipBackImageView.setOnClickListener {
            previous()
        }

        binding.songPlayerToggleImageView.setOnClickListener {
            toggle()
        }

        binding.songPlayerShuffleImageView.setOnClickListener {
            shuffle()
        }

        binding.songPlayerRepeatImageView.setOnClickListener {
            repeat()
        }
    }

    private fun loadInitialData(aSong: Song) {
        binding.songPlayerTitleTextView.text = aSong.title
        binding.songPlayerSingerNameTextView.text = aSong.artist

        // 先显示占位符
        binding.songPlayerImageView.setImageResource(R.drawable.placeholder)
        
        // 如果有已存在的封面，直接显示
        if (!aSong.albumArt.isNullOrEmpty()) {
            val nonNullAlbumArt: String = aSong.albumArt ?: ""
            binding.songPlayerImageView.load(File(nonNullAlbumArt)) {
                placeholder(R.drawable.placeholder)
                CachePolicy.ENABLED
                error(R.drawable.placeholder)
            }
        } else {
            // 异步加载专辑封面
            val contentResolver: ContentResolver? = contentResolver
            AlbumArtLoader.loadAlbumArtAsync(aSong, contentResolver) { song, albumArtPath ->
                // 确保还是当前播放的歌曲（防止切换歌曲后异步回调）
                if (song.id == aSong.id) {
                    if (!albumArtPath.isNullOrEmpty()) {
                        binding.songPlayerImageView.load(File(albumArtPath)) {
                            placeholder(R.drawable.placeholder)
                            CachePolicy.ENABLED
                            error(R.drawable.placeholder)
                        }
                    }
                }
            }
        }
    }

    companion object {
        fun start(context: Context, song: Song, songList: ArrayList<Song>) {
            val intent = Intent(context, SongPlayerActivity::class.java).apply {
                putExtra(Song::class.java.name, song)
                putExtra(PLAY_LIST_KEY, songList)
            }
            context.startActivity(intent)
        }
    }
}