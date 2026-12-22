package com.android.musicplayer.presentation.songplayer

import com.android.musicplayer.data.model.Song

/**
 * 进程内播放队列的权威快照。队列不再整包塞进 Intent，避免大文件夹触发
 * TransactionTooLargeException；小播放器展开时也读同一份队列，不会错误地替换成
 * 本地曲库。进程被杀后播放服务同样会结束，因此无需持久化。
 */
object PlaybackQueueStore {

    data class Snapshot(
        val songs: List<Song>,
        val queueSource: String,
        val queueName: String?
    )

    @Volatile
    private var snapshot: Snapshot? = null

    @Synchronized
    fun set(songs: List<Song>, queueSource: String, queueName: String?) {
        snapshot = Snapshot(songs.toList(), queueSource, queueName)
    }

    @Synchronized
    fun updateSongs(songs: List<Song>) {
        val current = snapshot ?: return
        snapshot = current.copy(songs = songs.toList())
    }

    @Synchronized
    fun current(): Snapshot? = snapshot

    @Synchronized
    fun clear() {
        snapshot = null
    }
}
