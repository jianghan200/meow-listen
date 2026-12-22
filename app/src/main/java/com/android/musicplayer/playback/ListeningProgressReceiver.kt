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
        val isCloud = intent.getStringExtra(EXTRA_SONG_SOURCE) == Song.SOURCE_BAIDU ||
            songId.startsWith(Song.CLOUD_ID_PREFIX)
        val remotePath = intent.getStringExtra(EXTRA_SONG_REMOTE_PATH)?.takeIf { it.isNotBlank() }
        val localPath = intent.getStringExtra(EXTRA_SONG_LOCAL_PATH)?.takeIf { it.isNotBlank() }
        val cloudFsId = if (isCloud) {
            songId.removePrefix(Song.CLOUD_ID_PREFIX).toLongOrNull()
        } else {
            null
        }

        val song = Song(
            id = songId,
            title = intent.getStringExtra(EXTRA_SONG_TITLE),
            artist = intent.getStringExtra(EXTRA_SONG_ARTIST),
            path = if (isCloud) {
                localPath ?: remotePath ?: path
            } else {
                path
            },
            albumArt = intent.getStringExtra(EXTRA_SONG_ARTWORK),
            album = intent.getStringExtra(EXTRA_SONG_ALBUM),
            genre = intent.getStringExtra(EXTRA_SONG_GENRE),
            source = if (isCloud) Song.SOURCE_BAIDU else Song.SOURCE_LOCAL,
            remoteFsId = cloudFsId,
            remotePath = if (isCloud) remotePath else null,
            localFilePath = if (isCloud) localPath else null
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
        const val EXTRA_SONG_SOURCE = "extra_song_source"
        const val EXTRA_SONG_REMOTE_PATH = "extra_song_remote_path"
        const val EXTRA_SONG_LOCAL_PATH = "extra_song_local_path"
        const val EXTRA_SESSION_ID = "extra_session_id"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
