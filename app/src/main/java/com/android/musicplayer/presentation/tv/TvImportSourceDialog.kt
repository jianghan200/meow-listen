package com.android.musicplayer.presentation.tv

import android.app.Activity
import com.android.musicplayer.R
import com.android.musicplayer.presentation.learning.VideoImportActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 电视端「选动画文件夹」的来源选择：家长按一次确认键选本机/外接硬盘，
 * 再按一次选百度网盘，随后直达对应的文件夹浏览器（不再经过逐个视频导入页）。
 */
object TvImportSourceDialog {

    fun show(activity: Activity, onPick: (source: String) -> Unit) {
        val labels = arrayOf(
            activity.getString(R.string.tv_import_source_local),
            activity.getString(R.string.tv_import_source_cloud)
        )
        MaterialAlertDialogBuilder(activity, R.style.AppTheme_Dialog)
            .setTitle(R.string.tv_import_source_title)
            .setItems(labels) { dialog, which ->
                val source = when (which) {
                    0 -> VideoImportActivity.TV_FOLDER_SOURCE_LOCAL
                    else -> VideoImportActivity.TV_FOLDER_SOURCE_CLOUD
                }
                dialog.dismiss()
                onPick(source)
            }
            .show()
    }
}
