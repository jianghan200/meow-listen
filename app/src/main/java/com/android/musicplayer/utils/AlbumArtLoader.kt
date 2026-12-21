package com.android.musicplayer.utils

import android.content.ContentResolver
import android.content.Context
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
    private var appContext: Context? = null
    
    /**
     * 初始化 AlbumArtLoader，设置 Application Context 用于保存封面缓存
     */
    fun init(context: Context) {
        appContext = context.applicationContext
    }
    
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
        // 网盘歌曲不应按本地文件路径读取封面；界面使用品牌占位图。
        if (song.isCloud) {
            callback(song, null)
            return
        }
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
     * 注意：Android 10+ 不再使用此方法，因为 MediaStore 返回的文件路径可能无法访问
     * 保留此方法仅用于兼容旧版本
     */
    @Suppress("DEPRECATION")
    private fun getAlbumArtFromMediaStore(contentResolver: ContentResolver, song: Song): String? {
        // Android 10+ 不再从 MediaStore 获取文件路径，因为可能无法访问
        // 直接返回 null，让后续逻辑从文件提取
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            return null
        }
        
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
                                    // 检查文件是否可访问（Android 10+ 可能无法访问）
                                    try {
                                        val artFile = File(albumArt)
                                        if (artFile.exists() && artFile.canRead()) {
                                            return albumArt
                                        }
                                    } catch (e: Exception) {
                                        // 文件无法访问，返回 null
                                        return null
                                    }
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
     * 保存到 App 内部缓存目录，避免 Scoped Storage 权限问题（Android 10+）
     */
    private fun extractAlbumArtFromFile(file: File): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val picture = retriever.embeddedPicture
            
            if (picture != null && picture.isNotEmpty()) {
                val context = appContext
                if (context != null) {
                    // 保存到 App 内部缓存目录，避免 Scoped Storage 权限问题
                    val cacheDir = File(context.cacheDir, "album_art")
                    if (!cacheDir.exists()) {
                        cacheDir.mkdirs()
                    }
                    
                    // 使用文件路径的 hash 作为封面文件名，避免重复
                    val filePathHash = file.absolutePath.hashCode()
                    val artFileName = "${filePathHash}.jpg"
                    val artFile = File(cacheDir, artFileName)
                    
                    // 如果文件已存在，直接返回路径
                    if (artFile.exists()) {
                        return artFile.absolutePath
                    }
                    
                    // 保存封面图片到内部缓存目录
                    artFile.outputStream().use { output ->
                        output.write(picture)
                    }
                    
                    android.util.Log.d("AlbumArtLoader", "封面已保存到: ${artFile.absolutePath}")
                    return artFile.absolutePath
                } else {
                    android.util.Log.w("AlbumArtLoader", "App Context 未初始化，无法保存封面缓存")
                    // 如果没有 Context，返回音频文件路径，让 UI 层按需提取
                    return file.absolutePath
                }
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.w("AlbumArtLoader", "从文件提取专辑封面失败: ${file.path}", e)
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

