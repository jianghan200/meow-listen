package com.android.musicplayer.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.domain.repository.ListeningStatsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class ListeningProgressReceiver : BroadcastReceiver(), KoinComponent {

    private val repository: ListeningStatsRepository by inject()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_LISTENING_PROGRESS) return

        val songId = intent.getStringExtra(EXTRA_SONG_ID) ?: return
        val path = intent.getStringExtra(EXTRA_SONG_PATH) ?: return
        val listenedMillis = intent.getLongExtra(EXTRA_LISTENED_MILLIS, 0L)
        if (listenedMillis <= 0L) return
        // v1 只统计本地曲库；网盘队列不会写入 Song 表，写入统计会让历史记录无法回放。
        if (songId.startsWith(Song.CLOUD_ID_PREFIX)) return

        val song = Song(
            id = songId,
            title = intent.getStringExtra(EXTRA_SONG_TITLE),
            artist = intent.getStringExtra(EXTRA_SONG_ARTIST),
            path = path,
            albumArt = intent.getStringExtra(EXTRA_SONG_ARTWORK),
            album = intent.getStringExtra(EXTRA_SONG_ALBUM),
            genre = intent.getStringExtra(EXTRA_SONG_GENRE)
        )

        scope.launch {
            repository.addListeningTime(song, listenedMillis, intent.getStringExtra(EXTRA_SESSION_ID))
        }
    }

    companion object {
        const val ACTION_LISTENING_PROGRESS = "com.android.musicplayer.LISTENING_PROGRESS"
        const val EXTRA_LISTENED_MILLIS = "extra_listened_millis"
        const val EXTRA_SONG_ID = "extra_song_id"
        const val EXTRA_SONG_TITLE = "extra_song_title"
        const val EXTRA_SONG_ARTIST = "extra_song_artist"
        const val EXTRA_SONG_PATH = "extra_song_path"
        const val EXTRA_SONG_ARTWORK = "extra_song_artwork"
        const val EXTRA_SONG_ALBUM = "extra_song_album"
        const val EXTRA_SONG_GENRE = "extra_song_genre"
        const val EXTRA_SESSION_ID = "extra_session_id"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
