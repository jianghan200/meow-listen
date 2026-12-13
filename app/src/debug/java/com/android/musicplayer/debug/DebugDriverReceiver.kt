package com.android.musicplayer.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.data.model.Song
import com.android.musicplayer.data.source.local.dao.MusicFolderDao
import com.android.musicplayer.data.source.local.dao.SongDao
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Debug-only remote control used to verify UI on a device whose ROM blocks adb input injection.
 * Driven by: am broadcast -a com.android.musicplayer.DEBUG_CMD --es op <op> [...]
 * Not part of release builds (lives in src/debug).
 */
class DebugDriverReceiver : BroadcastReceiver(), KoinComponent {

    private val songDao: SongDao by inject()
    private val folderDao: MusicFolderDao by inject()

    override fun onReceive(context: Context, intent: Intent) {
        val op = intent.getStringExtra("op") ?: return
        Handler(Looper.getMainLooper()).post {
            try {
                handle(context, op, intent)
            } catch (t: Throwable) {
                Log.e(TAG, "DSH_EX $op :: $t", t)
            }
        }
    }

    private fun handle(context: Context, op: String, intent: Intent) {
        val roots = rootViews()
        when (op) {
            "click" -> {
                val idName = intent.getStringExtra("id") ?: return
                val view = findByIdName(roots, idName)
                if (view == null) {
                    Log.w(TAG, "DSH_MISS id=$idName")
                } else {
                    view.performClick()
                    Log.i(TAG, "DSH_OK click id=$idName")
                }
            }
            "clicktext" -> {
                val text = intent.getStringExtra("text") ?: return
                val view = findByText(roots, text)?.let { clickableAncestor(it) }
                if (view == null) {
                    Log.w(TAG, "DSH_MISS text=$text")
                } else {
                    view.performClick()
                    Log.i(TAG, "DSH_OK click text=$text")
                }
            }
            "tap" -> {
                val x = intent.getIntExtra("x", -1).toFloat()
                val y = intent.getIntExtra("y", -1).toFloat()
                tap(roots, x, y)
            }
            "swipe" -> {
                val x1 = intent.getIntExtra("x1", 0).toFloat()
                val y1 = intent.getIntExtra("y1", 0).toFloat()
                val x2 = intent.getIntExtra("x2", 0).toFloat()
                val y2 = intent.getIntExtra("y2", 0).toFloat()
                val ms = intent.getIntExtra("ms", 300).toLong()
                swipe(roots, x1, y1, x2, y2, ms)
            }
            "back", "finish" -> {
                val activity = activityFrom(roots)
                if (activity == null) {
                    Log.w(TAG, "DSH_MISS $op: no activity")
                } else {
                    if (op == "finish") {
                        activity.finish()
                    } else {
                        @Suppress("DEPRECATION")
                        activity.onBackPressed()
                    }
                    Log.i(TAG, "DSH_OK $op ${activity.javaClass.simpleName}")
                }
            }
            "dump" -> dump(roots)
            "scroll" -> {
                val idName = intent.getStringExtra("id") ?: return
                val dy = intent.getIntExtra("dy", 600)
                val view = findByIdName(roots, idName)
                if (view == null) {
                    Log.w(TAG, "DSH_MISS id=$idName")
                } else {
                    view.scrollBy(0, dy)
                    Log.i(TAG, "DSH_OK scroll id=$idName dy=$dy")
                }
            }
            "inputtext" -> {
                val value = intent.getStringExtra("value") ?: ""
                var target: android.widget.EditText? = null
                for (root in roots.asReversed()) {
                    target = walk(root) { it is android.widget.EditText } as? android.widget.EditText
                    if (target != null) break
                }
                if (target == null) {
                    Log.w(TAG, "DSH_MISS inputtext: no EditText")
                } else {
                    target.setText(value)
                    target.setSelection(target.text.length)
                    Log.i(TAG, "DSH_OK inputtext")
                }
            }
            "theme" -> {
                val mode = intent.getStringExtra("mode") ?: "system"
                val value = when (mode) {
                    "light" -> com.android.musicplayer.utils.ThemeManager.ThemeMode.LIGHT
                    "dark" -> com.android.musicplayer.utils.ThemeManager.ThemeMode.DARK
                    else -> com.android.musicplayer.utils.ThemeManager.ThemeMode.FOLLOW_SYSTEM
                }
                com.android.musicplayer.utils.ThemeManager.setThemeMode(context, value)
                Log.i(TAG, "DSH_OK theme=$mode")
            }
            "sleeptimer" -> {
                val minutes = intent.getIntExtra("minutes", 0)
                val deadline = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L
                com.android.musicplayer.utils.AppPreferences.setSleepDeadline(context, deadline)
                com.android.musicplayer.playback.SleepTimerController.sync(context)
                Log.i(TAG, "DSH_OK sleeptimer=$minutes")
            }
            "clearprefs" -> {
                context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
                Log.i(TAG, "DSH_OK clearprefs")
            }
            "seed" -> seed(context)
            "seedreal" -> seedRealFolder()
            "wipe" -> wipe(context)
            else -> Log.w(TAG, "DSH_UNKNOWN op=$op")
        }
    }


    private fun seed(context: Context) {
        val musicRoot = java.io.File(context.filesDir, "music")
        val folders = musicRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()
        kotlinx.coroutines.runBlocking {
            folderDao.loadAll().forEach { folderDao.delete(it) }
            songDao.deleteAll()
            var total = 0
            for (dir in folders) {
                val files = dir.listFiles()?.filter { it.extension == "mp3" }?.sortedBy { it.name } ?: emptyList()
                folderDao.insert(
                    MusicFolder(
                        path = dir.absolutePath,
                        name = dir.name,
                        songCount = files.size
                    )
                )
                for (file in files) {
                    val base = file.nameWithoutExtension
                    val title = if (base.contains(" - ")) base.substringAfter(" - ") else base
                    val artist = if (base.contains(" - ")) base.substringBefore(" - ") else "猫听听"
                    val duration = runCatching {
                        val retriever = android.media.MediaMetadataRetriever()
                        retriever.setDataSource(file.absolutePath)
                        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLong() ?: 0L
                    }.getOrDefault(0L)
                    songDao.insert(
                        Song(
                            id = file.absolutePath.hashCode().toString(),
                            title = title,
                            artist = artist,
                            path = file.absolutePath,
                            albumArt = null,
                            album = dir.name,
                            genre = null
                        )
                    )
                    total++
                }
            }
            Log.i(TAG, "DSH_OK seed folders=${folders.size} songs=$total")
        }
    }

    /** 插入一个指向真实共享存储的音乐文件夹，用来验证 MediaStore 扫描链路。 */
    private fun seedRealFolder() {
        kotlinx.coroutines.runBlocking {
            folderDao.insert(
                MusicFolder(
                    path = "/sdcard/Music/sampleaudio",
                    name = "示例音频",
                    songCount = 0
                )
            )
            Log.i(TAG, "DSH_OK seedreal")
        }
    }

    private fun wipe(context: Context) {
        kotlinx.coroutines.runBlocking {
            songDao.deleteAll()
            folderDao.loadAll().forEach { folderDao.delete(it) }
            Log.i(TAG, "DSH_OK wipe")
        }
    }

    /** 焦点窗口才是真正接收触摸的窗口（toast 之类的浮层会排在最后）。 */
    private fun touchTarget(roots: List<View>): View? =
        roots.lastOrNull { it.hasWindowFocus() } ?: roots.lastOrNull()

    private fun tap(roots: List<View>, x: Float, y: Float) {
        val target = touchTarget(roots) ?: return
        val down = SystemClock.uptimeMillis()
        dispatch(target, down, down, MotionEvent.ACTION_DOWN, x, y)
        Handler(Looper.getMainLooper()).postDelayed({
            val up = SystemClock.uptimeMillis()
            dispatch(target, down, up, MotionEvent.ACTION_UP, x, y)
            Log.i(TAG, "DSH_OK tap $x,$y")
        }, 70)
    }

    private fun swipe(roots: List<View>, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val target = touchTarget(roots) ?: return
        val down = SystemClock.uptimeMillis()
        dispatch(target, down, down, MotionEvent.ACTION_DOWN, x1, y1)
        val steps = 14
        for (i in 1..steps) {
            val f = i.toFloat() / steps
            val x = x1 + (x2 - x1) * f
            val y = y1 + (y2 - y1) * f
            Handler(Looper.getMainLooper()).postDelayed({
                dispatch(target, down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y)
            }, ms * i / steps)
        }
        Handler(Looper.getMainLooper()).postDelayed({
            dispatch(target, down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2, y2)
            Log.i(TAG, "DSH_OK swipe")
        }, ms + 20)
    }

    private fun dispatch(target: View, downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        target.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun activityFrom(roots: List<View>): Activity? {
        for (root in roots.asReversed()) {
            var context: android.content.Context? = root.context
            while (context is android.content.ContextWrapper) {
                if (context is Activity) return context
                context = context.baseContext
            }
            if (context is Activity) return context
        }
        return null
    }

    private fun rootViews(): List<View> {
        return try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmg = wmgClass.getMethod("getInstance").invoke(null)
            val field = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val views = field.get(wmg) as List<View>
            views.filter { it.isAttachedToWindow }
        } catch (t: Throwable) {
            Log.e(TAG, "DSH_EX rootViews $t")
            emptyList()
        }
    }

    private fun findByIdName(roots: List<View>, name: String): View? {
        val targetId = roots.firstOrNull()?.resources
            ?.getIdentifier(name, "id", roots.first().context.packageName)
            ?: 0
        if (targetId == 0) return null
        for (root in roots) {
            val found = walk(root) { view -> view.id == targetId }
            if (found != null) return found
        }
        return null
    }

    private fun findByText(roots: List<View>, text: String): View? {
        for (root in roots) {
            val found = walk(root) { view ->
                view is TextView && view.text?.toString()?.contains(text) == true
            }
            if (found != null) return found
        }
        return null
    }

    private fun clickableAncestor(view: View): View {
        var current: View? = view
        while (current != null) {
            if (current.isClickable) return current
            current = current.parent as? View
        }
        return view
    }

    private fun walk(root: View, predicate: (View) -> Boolean): View? {
        if (predicate(root)) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i) ?: continue
                val found = walk(child, predicate)
                if (found != null) return found
            }
        }
        return null
    }

    private fun dump(roots: List<View>) {
        Log.i(TAG, "DSH_DUMP_BEGIN windows=${roots.size}")
        roots.forEachIndexed { index, root ->
            Log.i(TAG, "DSH_WIN[$index] ${root.javaClass.simpleName}")
            dumpNode(root, 0)
        }
        Log.i(TAG, "DSH_DUMP_END")
    }

    private fun dumpNode(view: View, depth: Int) {
        val idName = if (view.id != View.NO_ID) {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("?")
        } else ""
        val text = (view as? TextView)?.text?.toString()?.replace("\n", " ")?.take(60) ?: ""
        val loc = IntArray(2).also { view.getLocationOnScreen(it) }
        val flags = buildString {
            if (view.isClickable) append("C")
            if (view.isEnabled) append("E")
            if (view.visibility != View.VISIBLE) append("H")
        }
        Log.i(
            TAG,
            "DSH_N $depth|${view.javaClass.simpleName}|$idName|${loc[0]},${loc[1]},${view.width}x${view.height}|$flags|$text"
        )
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                dumpNode(view.getChildAt(i), depth + 1)
            }
        }
    }

    companion object {
        private const val TAG = "DebugDriver"
    }
}
