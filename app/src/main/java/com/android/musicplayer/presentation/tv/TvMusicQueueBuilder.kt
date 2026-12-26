package com.android.musicplayer.presentation.tv

import com.android.musicplayer.data.model.Song
import com.android.musicplayer.utils.AudioFormats
import com.android.musicplayer.utils.NaturalNameComparator
import java.io.File

/**
 * 电视首页按文件夹直接开始熏听。曲库里已有该文件夹的歌曲时沿用库内 ID（保证
 * 收藏、封面和统计一致）；曲库里没有的新文件夹则只读扫描本机音频，不改数据库。
 */
object TvMusicQueueBuilder {

    fun songsForFolder(
        folderPath: String,
        librarySongs: List<Song>,
        unknownArtist: String,
        checkActive: () -> Unit = {}
    ): List<Song> {
        if (folderPath.isBlank()) return emptyList()
        val folder = File(folderPath)
        if (!folder.isDirectory) return emptyList()
        val rootPath = canonicalPath(folder)
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator

        val fromLibrary = librarySongs
            .filter { song ->
                checkActive()
                if (song.path.substringAfterLast('/').startsWith("._")) return@filter false
                val path = canonicalPath(File(song.path))
                path == rootPath || path.startsWith(prefix)
            }
            .sortedWith { left, right ->
                NaturalNameComparator.compare(left.title.orEmpty(), right.title.orEmpty())
            }
        if (fromLibrary.isNotEmpty()) return fromLibrary

        val files = mutableListOf<File>()
        val pending = ArrayDeque<File>()
        val visited = hashSetOf<String>()
        pending.add(folder)
        while (pending.isNotEmpty()) {
            checkActive()
            val directory = pending.removeLast()
            val path = canonicalPath(directory)
            if ((path != rootPath && !path.startsWith(prefix)) || !visited.add(path)) continue
            for (child in directory.listFiles() ?: continue) {
                checkActive()
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    pending.add(child)
                } else if (AudioFormats.isSupported(child.name) && child.isFile) {
                    val audio = canonicalPath(child)
                    if (audio.startsWith(prefix)) files.add(File(audio))
                }
            }
        }
        return files
            .sortedWith { left, right ->
                NaturalNameComparator.compare(left.nameWithoutExtension, right.nameWithoutExtension)
            }
            .map { file ->
                val baseName = file.nameWithoutExtension
                val (artist, title) = splitArtistAndTitle(baseName)
                checkActive()
                val path = file.path
                Song(
                    id = path,
                    title = title.ifBlank { baseName },
                    artist = artist ?: unknownArtist,
                    path = path,
                    albumArt = null,
                    album = null,
                    genre = null
                )
            }
    }

    private fun splitArtistAndTitle(baseName: String): Pair<String?, String> {
        val parts = baseName.split(" - ", limit = 2)
        return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            parts[0].trim() to parts[1].trim()
        } else {
            null to baseName.trim()
        }
    }

    private fun canonicalPath(file: File): String =
        runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
}
