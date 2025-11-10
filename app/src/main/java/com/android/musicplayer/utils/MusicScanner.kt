package com.android.musicplayer.utils

import android.content.ContentResolver
import android.media.MediaMetadataRetriever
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
                        MediaStore.Audio.Media.ALBUM_ID,
                        MediaStore.Audio.Media.GENRE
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
                            val genreColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.GENRE)
                            
                            val id = it.getString(idColumn)
                            val title = it.getString(titleColumn) ?: file.nameWithoutExtension
                            val artist = it.getString(artistColumn) ?: "Unknown Artist"
                            val album = it.getString(albumColumn)
                            var genre = it.getString(genreColumn)
                            
                            // If genre is null or empty, try to extract from file directly
                            if (genre.isNullOrEmpty()) {
                                genre = extractGenreFromFile(file)
                            }
                            
                            // Don't extract album art during scanning - it will be loaded on demand
                            return Song(
                                id = id,
                                title = title,
                                artist = artist,
                                path = path,
                                albumArt = null, // Will be loaded asynchronously when needed
                                album = album,
                                genre = genre
                            )
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("MusicScanner", "从 MediaStore 获取歌曲信息失败: ${file.path}", e)
                }
            }
            
            // Fallback to filename parsing and direct file metadata extraction
            val fileName = file.nameWithoutExtension
            val parts = fileName.split(" - ", limit = 2)
            val artist = if (parts.size > 1) parts[0].trim() else null
            val title = if (parts.size > 1) parts[1].trim() else parts[0].trim()
            
            // Try to extract metadata directly from file (excluding album art)
            val metadata = extractMetadataFromFile(file, includeAlbumArt = false)
            
            Song(
                id = path.hashCode().toString(),
                title = metadata.title ?: title,
                artist = metadata.artist ?: artist ?: "Unknown Artist",
                path = path,
                albumArt = null, // Will be loaded asynchronously when needed
                album = metadata.album,
                genre = metadata.genre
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
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.GENRE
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
                val genreColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.GENRE)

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
                        var genre = it.getString(genreColumn)

                        // If genre is null or empty, try to extract from file directly
                        if (genre.isNullOrEmpty()) {
                            genre = extractGenreFromFile(File(filePath))
                        }

                        // Don't extract album art during scanning - it will be loaded on demand
                        val song = Song(
                            id = id,
                            title = title,
                            artist = artist,
                            path = filePath, // Use canonical path
                            albumArt = null, // Will be loaded asynchronously when needed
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

    /**
     * 从音频文件直接提取元数据
     */
    private data class FileMetadata(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val genre: String? = null
    )

    /**
     * 从音频文件提取元数据（不包括专辑封面，以提高扫描速度）
     */
    private fun extractMetadataFromFile(file: File, includeAlbumArt: Boolean = false): FileMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
            
            FileMetadata(
                title = title?.takeIf { it.isNotEmpty() },
                artist = artist?.takeIf { it.isNotEmpty() },
                album = album?.takeIf { it.isNotEmpty() },
                genre = genre?.takeIf { it.isNotEmpty() }
            )
        } catch (e: Exception) {
            android.util.Log.w("MusicScanner", "从文件提取元数据失败: ${file.path}", e)
            FileMetadata()
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release errors
            }
        }
    }

    /**
     * 从音频文件提取流派信息
     */
    private fun extractGenreFromFile(file: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
            genre?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            android.util.Log.d("MusicScanner", "从文件提取流派失败: ${file.path}", e)
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release errors
            }
        }
    }

}

