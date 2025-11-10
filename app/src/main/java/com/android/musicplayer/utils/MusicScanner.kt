package com.android.musicplayer.utils

import android.content.ContentResolver
import android.provider.MediaStore
import com.android.musicplayer.data.model.Song
import java.io.File

object MusicScanner {

    private val audioExtensions = setOf(
        ".mp3", ".mp4", ".m4a", ".aac", ".ogg", ".wav", ".flac", ".wma"
    )

    fun scanFolder(folderPath: String, contentResolver: ContentResolver? = null): List<Song> {
        android.util.Log.d("MusicScanner", "scanFolder: $folderPath")
        val songs = mutableListOf<Song>()
        
        try {
            val folder = File(folderPath)
            
            if (!folder.exists() || !folder.isDirectory) {
                android.util.Log.w("MusicScanner", "文件夹不存在或不是目录: $folderPath")
                return songs
            }

            // Try to use MediaStore first if available (for better metadata)
            // Note: For Android 10+, we should use MediaStore, but for older versions we can try both
            if (contentResolver != null) {
                try {
                    val mediaStoreSongs = scanWithMediaStore(contentResolver, folderPath)
                    if (mediaStoreSongs.isNotEmpty()) {
                        android.util.Log.d("MusicScanner", "从 MediaStore 找到 ${mediaStoreSongs.size} 首歌曲")
                        return mediaStoreSongs
                    }
                } catch (e: Exception) {
                    android.util.Log.w("MusicScanner", "MediaStore 扫描失败，回退到文件系统扫描", e)
                }
            }

            // Fallback to file system scanning
            android.util.Log.d("MusicScanner", "使用文件系统扫描")
            scanDirectory(folder, songs, contentResolver)
        } catch (e: Exception) {
            android.util.Log.e("MusicScanner", "扫描文件夹时出错: $folderPath", e)
        }
        
        android.util.Log.d("MusicScanner", "扫描完成，找到 ${songs.size} 首歌曲")
        return songs
    }

    private fun scanDirectory(directory: File, songs: MutableList<Song>, contentResolver: ContentResolver? = null) {
        try {
            val files = directory.listFiles()
            if (files == null) {
                android.util.Log.w("MusicScanner", "无法列出目录中的文件: ${directory.path}")
                return
            }
            
            files.forEach { file ->
                try {
                    if (file.isDirectory) {
                        // Recursively scan subdirectories
                        scanDirectory(file, songs, contentResolver)
                    } else if (file.isFile && isAudioFile(file)) {
                        val song = createSongFromFile(file, contentResolver)
                        if (song != null) {
                            songs.add(song)
                        }
                    }
                } catch (e: Exception) {
                    // Skip files that cause errors and continue
                    android.util.Log.w("MusicScanner", "处理文件时出错: ${file.path}", e)
                }
            }
        } catch (e: SecurityException) {
            android.util.Log.e("MusicScanner", "没有权限访问目录: ${directory.path}", e)
        } catch (e: Exception) {
            android.util.Log.e("MusicScanner", "扫描目录时出错: ${directory.path}", e)
        }
    }

    private fun isAudioFile(file: File): Boolean {
        val fileName = file.name.lowercase()
        return audioExtensions.any { fileName.endsWith(it) }
    }

    private fun createSongFromFile(file: File, contentResolver: ContentResolver? = null): Song? {
        return try {
            val path = try {
                file.canonicalPath
            } catch (e: Exception) {
                file.absolutePath
            }
            
            // Try to get metadata from MediaStore first
            if (contentResolver != null) {
                try {
                    val selection = "${MediaStore.Audio.Media.DATA} = ?"
                    val selectionArgs = arrayOf(path)
                    val projection = arrayOf(
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST,
                        MediaStore.Audio.Media.ALBUM,
                        MediaStore.Audio.Media.ALBUM_ID
                    )
                    
                    val cursor = contentResolver.query(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        selection,
                        selectionArgs,
                        null
                    )
                    
                    cursor?.use {
                        if (it.moveToFirst()) {
                            val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                            val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                            val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                            val albumColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                            val albumIdColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                            
                            val id = it.getString(idColumn)
                            val title = it.getString(titleColumn) ?: file.nameWithoutExtension
                            val artist = it.getString(artistColumn) ?: "Unknown Artist"
                            val album = it.getString(albumColumn)
                            val albumId = it.getString(albumIdColumn)
                            
                            // Get album art
                            var albumArt: String? = null
                            if (albumId != null && albumId.isNotEmpty()) {
                                try {
                                    val albumCursor = contentResolver.query(
                                        MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                                        arrayOf(MediaStore.Audio.Albums.ALBUM_ART),
                                        "${MediaStore.Audio.Albums._ID}=?",
                                        arrayOf(albumId),
                                        null
                                    )
                                    albumCursor?.use { ac ->
                                        if (ac.moveToFirst()) {
                                            val artColumn = ac.getColumnIndexOrThrow(MediaStore.Audio.Albums.ALBUM_ART)
                                            albumArt = ac.getString(artColumn)
                                        }
                                    }
                                } catch (e: Exception) {
                                    // Album art not available
                                }
                            }
                            
                            // Get genre
                            var genre: String? = null
                            if (albumId != null && albumId.isNotEmpty()) {
                                try {
                                    val genreUri = android.net.Uri.parse("content://media/external/audio/albums/$albumId/genres")
                                    val genreCursor = contentResolver.query(
                                        genreUri,
                                        arrayOf(MediaStore.Audio.Genres.NAME),
                                        null,
                                        null,
                                        null
                                    )
                                    genreCursor?.use { gc ->
                                        if (gc.moveToFirst()) {
                                            val genreNameColumn = gc.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
                                            genre = gc.getString(genreNameColumn)
                                        }
                                    }
                                } catch (e: Exception) {
                                    // Genre not available
                                }
                            }
                            
                            return Song(
                                id = id,
                                title = title,
                                artist = artist,
                                path = path,
                                albumArt = albumArt,
                                album = album,
                                genre = genre
                            )
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("MusicScanner", "从 MediaStore 获取歌曲信息失败: ${file.path}", e)
                }
            }
            
            // Fallback to filename parsing if MediaStore doesn't have the file
            val fileName = file.nameWithoutExtension
            val parts = fileName.split(" - ", limit = 2)
            val artist = if (parts.size > 1) parts[0].trim() else null
            val title = if (parts.size > 1) parts[1].trim() else parts[0].trim()
            
            Song(
                id = path.hashCode().toString(),
                title = title,
                artist = artist ?: "Unknown Artist",
                path = path,
                albumArt = null,
                album = null,
                genre = null
            )
        } catch (e: Exception) {
            android.util.Log.w("MusicScanner", "创建歌曲对象失败: ${file.path}", e)
            null
        }
    }

    fun scanWithMediaStore(contentResolver: ContentResolver, folderPath: String): List<Song> {
        android.util.Log.d("MusicScanner", "scanWithMediaStore started for folderPath: $folderPath")
        val songs = mutableListOf<Song>()
        
        try {
            // Normalize the folder path for comparison
            val normalizedPath = File(folderPath).canonicalPath
            android.util.Log.d("MusicScanner", "规范化路径: $normalizedPath")
            
            // For Android 10+, we need to use IS_MUSIC = 1 to filter audio files
            // Also need to handle path matching carefully
            val selection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                "${MediaStore.Audio.Media.IS_MUSIC} = ? AND ${MediaStore.Audio.Media.DATA} LIKE ?"
            } else {
                "${MediaStore.Audio.Media.DATA} LIKE ?"
            }
            
            val selectionArgs = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                arrayOf("1", "$normalizedPath%")
            } else {
                arrayOf("$normalizedPath%")
            }

            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION
            )

            val cursor = contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )

            if (cursor == null) {
                android.util.Log.w("MusicScanner", "MediaStore query returned null cursor")
                return songs
            }

            cursor.use {
                if (it.count == 0) {
                    android.util.Log.d("MusicScanner", "MediaStore 查询结果为空")
                    return songs
                }

                val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val dataColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)

                var count = 0

                while (it.moveToNext()) {
                    try {
                        count++
                        val id = it.getString(idColumn)
                        val path = it.getString(dataColumn)
                        
                        // Verify the path is actually in the requested folder
                        val filePath = File(path).canonicalPath
                        if (!filePath.startsWith(normalizedPath)) {
                            android.util.Log.d("MusicScanner", "跳过不在目标文件夹的歌曲: $filePath")
                            continue
                        }
                        
                        val title = it.getString(titleColumn) ?: File(path).nameWithoutExtension
                        val artist = it.getString(artistColumn) ?: "Unknown Artist"
                        val album = it.getString(albumColumn)
                        val albumId = it.getString(albumIdColumn)

                        // Get album art
                        var albumArt: String? = null
                        if (albumId != null && albumId.isNotEmpty()) {
                            try {
                                val albumCursor = contentResolver.query(
                                    MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                                    arrayOf(MediaStore.Audio.Albums.ALBUM_ART),
                                    "${MediaStore.Audio.Albums._ID}=?",
                                    arrayOf(albumId),
                                    null
                                )
                                albumCursor?.use { ac ->
                                    if (ac.moveToFirst()) {
                                        val artColumn = ac.getColumnIndexOrThrow(MediaStore.Audio.Albums.ALBUM_ART)
                                        albumArt = ac.getString(artColumn)
                                    }
                                }
                            } catch (e: Exception) {
                                android.util.Log.w("MusicScanner", "获取专辑封面失败", e)
                            }
                        }

                        // Get genre from MediaStore (may not work on all devices)
                        var genre: String? = null
                        if (albumId != null && albumId.isNotEmpty()) {
                            try {
                                val genreUri = android.net.Uri.parse("content://media/external/audio/albums/$albumId/genres")
                                val genreCursor = contentResolver.query(
                                    genreUri,
                                    arrayOf(MediaStore.Audio.Genres.NAME),
                                    null,
                                    null,
                                    null
                                )
                                genreCursor?.use { gc ->
                                    if (gc.moveToFirst()) {
                                        val genreNameColumn = gc.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
                                        genre = gc.getString(genreNameColumn)
                                    }
                                }
                            } catch (e: Exception) {
                                // Genre not available, continue without it
                                android.util.Log.d("MusicScanner", "无法获取流派信息", e)
                            }
                        }

                        val song = Song(
                            id = id,
                            title = title,
                            artist = artist,
                            path = filePath, // Use canonical path
                            albumArt = albumArt,
                            album = album,
                            genre = genre
                        )
                        songs.add(song)
                    } catch (e: Exception) {
                        android.util.Log.w("MusicScanner", "处理 MediaStore 记录时出错", e)
                        // Continue with next record
                    }
                }
                android.util.Log.d("MusicScanner", "MediaStore 查询找到 $count 条记录，成功处理 ${songs.size} 首歌曲")
            }
        } catch (e: SecurityException) {
            android.util.Log.e("MusicScanner", "没有权限访问 MediaStore", e)
        } catch (e: Exception) {
            android.util.Log.e("MusicScanner", "扫描 MediaStore 时出错", e)
        }

        android.util.Log.d("MusicScanner", "scanWithMediaStore 返回 ${songs.size} 首歌曲")
        return songs
    }
}

