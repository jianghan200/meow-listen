package com.android.musicplayer.utils

import android.content.ContentResolver
import android.os.Handler
import android.os.Looper
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 后台音乐扫描服务
 * 支持进度显示、暂停和恢复功能
 */
class BackgroundMusicScanner(
    private val contentResolver: ContentResolver?,
    private val onProgressUpdate: (current: Int, total: Int, currentFolder: String?, currentSong: String?) -> Unit,
    private val onComplete: (totalScanned: Int) -> Unit,
    private val onError: (Throwable) -> Unit
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var scanJob: Job? = null
    private val isPaused = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    
    private val currentProgress = AtomicInteger(0)
    private var totalItems = 0
    private var currentFolderName: String? = null
    private var currentSongName: String? = null
    
    /**
     * 开始扫描文件夹列表
     */
    fun startScan(folders: List<MusicFolder>, onSongFound: ((Song) -> Unit)? = null) {
        if (scanJob?.isActive == true) {
            return
        }
        
        isPaused.set(false)
        isCancelled.set(false)
        currentProgress.set(0)
        totalItems = folders.size
        currentFolderName = null
        currentSongName = null
        
        scanJob = scope.launch {
            try {
                var totalScanned = 0
                
                folders.forEachIndexed { index, folder ->
                    if (isCancelled.get()) {
                        return@launch
                    }
                    
                    // Wait if paused
                    while (isPaused.get() && !isCancelled.get()) {
                        delay(100)
                    }
                    
                    if (isCancelled.get()) {
                        return@launch
                    }
                    
                    currentFolderName = folder.name
                    currentProgress.set(index)
                    
                    // Update progress
                    mainHandler.post {
                        onProgressUpdate(index, totalItems, folder.name, null)
                    }
                    
                    // Scan folder
                    val songs = scanFolder(folder)
                    totalScanned += songs.size
                    
                    // Call onSongFound for each song
                    songs.forEach { song ->
                        if (isCancelled.get()) {
                            return@launch
                        }
                        onSongFound?.invoke(song)
                    }
                    
                    // Update progress after scanning
                    currentProgress.set(index + 1)
                    mainHandler.post {
                        onProgressUpdate(index + 1, totalItems, folder.name, null)
                    }
                }
                
                if (!isCancelled.get()) {
                    mainHandler.post {
                        onComplete(totalScanned)
                    }
                }
            } catch (e: Exception) {
                if (!isCancelled.get()) {
                    mainHandler.post {
                        onError(e)
                    }
                }
            }
        }
    }
    
    /**
     * 开始扫描单个文件夹
     */
    fun startScanSingleFolder(folder: MusicFolder, onSongScanned: ((Song) -> Unit)? = null) {
        if (scanJob?.isActive == true) {
            return
        }
        
        isPaused.set(false)
        isCancelled.set(false)
        currentProgress.set(0)
        currentFolderName = folder.name
        currentSongName = null
        
        scanJob = scope.launch {
            try {
                // First, count total files to get accurate progress
                val totalFiles = countAudioFiles(folder.path)
                totalItems = totalFiles
                
                if (totalFiles == 0) {
                    mainHandler.post {
                        onComplete(0)
                    }
                    return@launch
                }
                
                var scannedCount = 0
                
                // Scan folder with progress tracking
                val songs = scanFolderWithProgress(folder) { song ->
                    scannedCount++
                    currentProgress.set(scannedCount)
                    currentSongName = song.title
                    
                    mainHandler.post {
                        onProgressUpdate(scannedCount, totalItems, folder.name, song.title)
                        onSongScanned?.invoke(song)
                    }
                    
                    // Wait if paused
                    while (isPaused.get() && !isCancelled.get()) {
                        delay(100)
                    }
                }
                
                if (!isCancelled.get()) {
                    mainHandler.post {
                        onComplete(songs.size)
                    }
                }
            } catch (e: Exception) {
                if (!isCancelled.get()) {
                    mainHandler.post {
                        onError(e)
                    }
                }
            }
        }
    }
    
    /**
     * 暂停扫描
     */
    fun pause() {
        isPaused.set(true)
    }
    
    /**
     * 恢复扫描
     */
    fun resume() {
        isPaused.set(false)
    }
    
    /**
     * 取消扫描
     */
    fun cancel() {
        isCancelled.set(true)
        isPaused.set(false)
        scanJob?.cancel()
    }
    
    /**
     * 检查是否已取消
     */
    fun isCancelled(): Boolean {
        return isCancelled.get()
    }
    
    /**
     * 检查是否正在扫描
     */
    fun isScanning(): Boolean {
        return scanJob?.isActive == true
    }
    
    /**
     * 检查是否已暂停
     */
    fun isPaused(): Boolean {
        return isPaused.get()
    }
    
    /**
     * 获取当前进度
     */
    fun getCurrentProgress(): Int {
        return currentProgress.get()
    }
    
    /**
     * 获取总进度
     */
    fun getTotalProgress(): Int {
        return totalItems
    }
    
    /**
     * 释放资源
     */
    fun release() {
        cancel()
        scope.cancel()
    }
    
    private suspend fun scanFolder(folder: MusicFolder): List<Song> = withContext(Dispatchers.IO) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                MusicScanner.scanWithMediaStore(contentResolver!!, folder.path)
            } else {
                MusicScanner.scanFolder(folder.path, contentResolver)
            }
        } catch (e: Exception) {
            android.util.Log.e("BackgroundMusicScanner", "扫描文件夹失败: ${folder.path}", e)
            emptyList()
        }
    }
    
    private suspend fun scanFolderWithProgress(
        folder: MusicFolder,
        onSongFound: suspend (Song) -> Unit
    ): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        
        try {
            val scannedSongs = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                MusicScanner.scanWithMediaStore(contentResolver!!, folder.path)
            } else {
                MusicScanner.scanFolder(folder.path, contentResolver)
            }
            
            scannedSongs.forEach { song ->
                if (isCancelled.get()) {
                    return@withContext songs
                }
                
                songs.add(song)
                onSongFound(song)
            }
        } catch (e: Exception) {
            android.util.Log.e("BackgroundMusicScanner", "扫描文件夹失败: ${folder.path}", e)
        }
        
        songs
    }
    
    private suspend fun countAudioFiles(folderPath: String): Int = withContext(Dispatchers.IO) {
        try {
            val folder = java.io.File(folderPath)
            if (!folder.exists() || !folder.isDirectory) {
                return@withContext 0
            }
            
            var count = 0
            val audioExtensions = setOf(".mp3", ".mp4", ".m4a", ".aac", ".ogg", ".wav", ".flac", ".wma")
            
            fun countFiles(dir: java.io.File) {
                if (isCancelled.get()) {
                    return
                }
                
                val files = dir.listFiles() ?: return
                files.forEach { file ->
                    if (isCancelled.get()) {
                        return
                    }
                    
                    if (file.isDirectory) {
                        countFiles(file)
                    } else if (file.isFile) {
                        val fileName = file.name.lowercase()
                        if (audioExtensions.any { fileName.endsWith(it) }) {
                            count++
                        }
                    }
                }
            }
            
            countFiles(folder)
            count
        } catch (e: Exception) {
            android.util.Log.e("BackgroundMusicScanner", "统计音频文件数量失败: $folderPath", e)
            0
        }
    }
}

