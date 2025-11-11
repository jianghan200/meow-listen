package com.android.musicplayer.utils

import android.content.ContentResolver
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import com.android.musicplayer.data.model.Song
import kotlinx.coroutines.*
import java.io.File

/**
 * 异步加载专辑封面的工具类
 * 用于在需要时（播放歌曲或显示列表）按需加载专辑封面，而不是在扫描时加载
 */
object AlbumArtLoader {
    
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cache = mutableMapOf<String, String?>() // path -> albumArt path
    
    /**
     * 异步加载单个歌曲的专辑封面
     * @param song 要加载封面的歌曲
     * @param contentResolver ContentResolver，用于从 MediaStore 获取封面
     * @param callback 加载完成后的回调，参数为歌曲和封面路径（如果加载失败则为null）
     */
    fun loadAlbumArtAsync(
        song: Song,
        contentResolver: ContentResolver? = null,
        callback: (Song, String?) -> Unit
    ) {
        // 如果已经有封面，直接返回
        if (!song.albumArt.isNullOrEmpty()) {
            callback(song, song.albumArt)
            return
        }
        
        // 检查缓存
        val cached = cache[song.path]
        if (cached != null) {
            callback(song, cached)
            return
        }
        
        // 异步加载
        scope.launch {
            try {
                val albumArt = loadAlbumArt(song, contentResolver)
                cache[song.path] = albumArt
                
                // 在主线程回调
                withContext(Dispatchers.Main) {
                    callback(song, albumArt)
                }
            } catch (e: Exception) {
                android.util.Log.w("AlbumArtLoader", "加载专辑封面失败: ${song.path}", e)
                cache[song.path] = null
                withContext(Dispatchers.Main) {
                    callback(song, null)
                }
            }
        }
    }
    
    /**
     * 批量异步加载多个歌曲的专辑封面
     * @param songs 要加载封面的歌曲列表
     * @param contentResolver ContentResolver，用于从 MediaStore 获取封面
     * @param callback 每加载完一首歌曲的封面后调用，参数为歌曲和封面路径（如果加载失败则为null）
     */
    fun loadAlbumArtsAsync(
        songs: List<Song>,
        contentResolver: ContentResolver? = null,
        callback: (Song, String?) -> Unit
    ) {
        songs.forEach { song ->
            loadAlbumArtAsync(song, contentResolver, callback)
        }
    }
    
    /**
     * 同步加载专辑封面（在后台线程调用）
     */
    private fun loadAlbumArt(song: Song, contentResolver: ContentResolver?): String? {
        val file = File(song.path)
        if (!file.exists()) {
            return null
        }
        
        // 首先尝试从 MediaStore 获取
        if (contentResolver != null) {
            try {
                val albumArt = getAlbumArtFromMediaStore(contentResolver, song)
                if (!albumArt.isNullOrEmpty()) {
                    return albumArt
                }
            } catch (e: Exception) {
                android.util.Log.d("AlbumArtLoader", "从 MediaStore 获取封面失败，尝试从文件提取", e)
            }
        }
        
        // 从文件直接提取
        return extractAlbumArtFromFile(file)
    }
    
    /**
     * 从 MediaStore 获取专辑封面
     */
    @Suppress("DEPRECATION")
    private fun getAlbumArtFromMediaStore(contentResolver: ContentResolver, song: Song): String? {
        return try {
            val selection = "${MediaStore.Audio.Media.DATA} = ?"
            val selectionArgs = arrayOf(song.path)
            val projection = arrayOf(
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
                    val albumIdColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val albumId = it.getString(albumIdColumn)
                    
                    if (!albumId.isNullOrEmpty()) {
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
                                val albumArt = ac.getString(artColumn)
                                if (!albumArt.isNullOrEmpty()) {
                                    return albumArt
                                }
                            }
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            android.util.Log.w("AlbumArtLoader", "从 MediaStore 获取专辑封面失败", e)
            null
        }
    }
    
    /**
     * 从音频文件提取专辑封面
     * 返回封面图片的文件路径，如果提取失败则返回null
     */
    private fun extractAlbumArtFromFile(file: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val picture = retriever.embeddedPicture
            
            if (picture != null && picture.isNotEmpty()) {
                // 将封面保存到与音频文件同目录下的隐藏文件夹
                val audioDir = file.parentFile
                if (audioDir != null && audioDir.exists()) {
                    val albumArtDir = File(audioDir, ".album_art")
                    if (!albumArtDir.exists()) {
                        albumArtDir.mkdirs()
                    }
                    
                    // 使用文件名的hash作为封面文件名，避免重复
                    val artFileName = "${file.nameWithoutExtension.hashCode()}.jpg"
                    val artFile = File(albumArtDir, artFileName)
                    
                    // 如果文件已存在，直接返回路径
                    if (artFile.exists()) {
                        return artFile.absolutePath
                    }
                    
                    // 保存封面图片
                    artFile.outputStream().use { output ->
                        output.write(picture)
                    }
                    
                    artFile.absolutePath
                } else {
                    null
                }
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.d("AlbumArtLoader", "从文件提取专辑封面失败: ${file.path}", e)
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release errors
            }
        }
    }
    
    /**
     * 清除缓存
     */
    fun clearCache() {
        cache.clear()
    }
    
    /**
     * 取消所有正在进行的加载任务
     */
    fun cancelAll() {
        scope.coroutineContext.cancelChildren()
    }
}

